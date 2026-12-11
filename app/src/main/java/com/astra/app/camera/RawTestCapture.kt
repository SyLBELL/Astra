package com.astra.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.DngCreator
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/**
 * Captures ONE manual RAW frame and writes it as DNG. This verifies, on real hardware:
 *  - the RAW + YUV stream combination is accepted,
 *  - the HAL really applies the requested exposure/ISO (read back from CaptureResult),
 *  - the true DNG file size and capture latency.
 */
class RawTestCapture(private val context: Context) {
    private val manager = context.getSystemService(CameraManager::class.java)

    @SuppressLint("MissingPermission")
    suspend fun run(cameraId: String, exposureNs: Long, iso: Int): RawTestResult = withContext(Dispatchers.IO) {
        val ch = manager.getCameraCharacteristics(cameraId)
        val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: error("Camera $cameraId has no stream configuration map")
        val rawSize = map.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width.toLong() * it.height }
            ?: error("Camera $cameraId has no RAW_SENSOR output")
        val expRange = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            ?: error("Exposure range unknown")
        val isoRange = ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            ?: error("ISO range unknown")

        val notes = mutableListOf<String>()
        val exp = exposureNs.coerceIn(expRange.lower, expRange.upper)
        val isoC = iso.coerceIn(isoRange.lower, isoRange.upper)
        if (exp != exposureNs) notes += "Exposure clamped to hardware range."
        if (isoC != iso) notes += "ISO clamped to hardware range."

        val minFd = map.getOutputMinFrameDuration(ImageFormat.RAW_SENSOR, rawSize)
        ch.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION)?.let {
            if (exp > it) notes += "Exposure exceeds max frame duration (%.1f s); expect clamping.".format(it / 1e9)
        }

        val thread = HandlerThread("astra-raw-test").apply { start() }
        val handler = Handler(thread.looper)
        val rawReader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 2)
        val previewSize = map.getOutputSizes(ImageFormat.YUV_420_888)
            ?.filter { it.width <= 1280 && it.height <= 720 }
            ?.maxByOrNull { it.width.toLong() * it.height } ?: Size(640, 480)
        val yuvReader = ImageReader.newInstance(previewSize.width, previewSize.height, ImageFormat.YUV_420_888, 3)
        yuvReader.setOnImageAvailableListener({ r -> r.acquireLatestImage()?.close() }, handler)

        var device: CameraDevice? = null
        var session: CameraCaptureSession? = null
        try {
            val dev = openCamera(cameraId, handler).also { device = it }
            val sess = createSession(dev, listOf(rawReader.surface, yuvReader.surface), handler, rawSize)
                .also { session = it }

            // Warm-up: some HALs (incl. MediaTek) misbehave if the first request is a long manual still.
            val warm = dev.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(yuvReader.surface)
            }.build()
            sess.setRepeatingRequest(warm, null, handler)
            delay(1500)
            sess.stopRepeating()

            val imageDeferred = CompletableDeferred<Image>()
            rawReader.setOnImageAvailableListener({ r ->
                r.acquireNextImage()?.let { if (!imageDeferred.complete(it)) it.close() }
            }, handler)
            val resultDeferred = CompletableDeferred<TotalCaptureResult>()

            val afModes = ch.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
            val minFocus = ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            val nrModes = ch.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: IntArray(0)
            val hpModes = ch.get(CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES) ?: IntArray(0)

            val request = dev.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(rawReader.surface)
                set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
                set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
                set(CaptureRequest.SENSOR_SENSITIVITY, isoC)
                set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(exp, minFd))
                if (CameraMetadata.CONTROL_AF_MODE_OFF in afModes && minFocus > 0f) {
                    set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                    set(CaptureRequest.LENS_FOCUS_DISTANCE, 0f) // nominal infinity
                    notes += "Focus set to nominal infinity (0 diopters)."
                } else notes += "Manual focus unavailable; HAL default focus used."
                if (CameraMetadata.NOISE_REDUCTION_MODE_OFF in nrModes)
                    set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_OFF)
                if (CameraMetadata.HOT_PIXEL_MODE_OFF in hpModes)
                    set(CaptureRequest.HOT_PIXEL_MODE, CameraMetadata.HOT_PIXEL_MODE_OFF)
            }.build()

            val t0 = SystemClock.elapsedRealtime()
            sess.capture(request, object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                    resultDeferred.complete(result)
                }
                override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, f: CaptureFailure) {
                    resultDeferred.completeExceptionally(IllegalStateException("Capture failed (reason ${f.reason})"))
                }
            }, handler)

            val timeoutMs = exp / 1_000_000L + 20_000L
            val result = withTimeout(timeoutMs) { resultDeferred.await() }
            val image = withTimeout(timeoutMs) { imageDeferred.await() }
            val wallMs = SystemClock.elapsedRealtime() - t0

            val dir = File(context.getExternalFilesDir(null), "phase1").apply { mkdirs() }
            val file = File(dir, "rawtest_cam${cameraId}_${exp / 1_000_000}ms_iso${isoC}_${System.currentTimeMillis()}.dng")
            image.use { img ->
                FileOutputStream(file).use { out -> DngCreator(ch, result).use { it.writeImage(out, img) } }
            }

            val actualExp = result.get(CaptureResult.SENSOR_EXPOSURE_TIME)
            val actualIso = result.get(CaptureResult.SENSOR_SENSITIVITY)
            if (actualExp != null && abs(actualExp - exp) > exp * 0.02)
                notes += "HAL changed exposure: requested %.3f s, got %.3f s.".format(exp / 1e9, actualExp / 1e9)
            if (actualIso != null && actualIso != isoC)
                notes += "HAL changed ISO: requested $isoC, got $actualIso."
            if (wallMs < exp / 1_000_000L * 0.9)
                notes += "Frame returned faster than the exposure time; the long exposure was probably not applied."

            RawTestResult(
                cameraId = cameraId,
                rawSize = Dim(rawSize.width, rawSize.height),
                requestedExposureNs = exp,
                actualExposureNs = actualExp,
                requestedIso = isoC,
                actualIso = actualIso,
                actualFrameDurationNs = result.get(CaptureResult.SENSOR_FRAME_DURATION),
                captureWallTimeMs = wallMs,
                dngPath = file.absolutePath,
                dngBytes = file.length(),
                notes = notes,
            )
        } finally {
            runCatching { session?.close() }
            runCatching { device?.close() }
            rawReader.close()
            yuvReader.close()
            thread.quitSafely()
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun openCamera(id: String, handler: Handler): CameraDevice =
        suspendCancellableCoroutine { cont ->
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (cont.isActive) cont.resume(d) else d.close()
                }
                override fun onDisconnected(d: CameraDevice) {
                    d.close()
                    if (cont.isActive) cont.resumeWithException(IllegalStateException("Camera $id disconnected"))
                }
                override fun onError(d: CameraDevice, error: Int) {
                    d.close()
                    if (cont.isActive) cont.resumeWithException(IllegalStateException("Camera $id error $error"))
                }
            }, handler)
        }

    private suspend fun createSession(
        device: CameraDevice, surfaces: List<Surface>, handler: Handler, rawSize: Size,
    ): CameraCaptureSession = suspendCancellableCoroutine { cont ->
        val config = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR,
            surfaces.map { OutputConfiguration(it) },
            Executor { handler.post(it) },
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (cont.isActive) cont.resume(s) else s.close()
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (cont.isActive) cont.resumeWithException(
                        IllegalStateException("HAL rejected stream combination RAW ${rawSize.width}x${rawSize.height} + YUV preview")
                    )
                }
            },
        )
        device.createCaptureSession(config)
    }
}
