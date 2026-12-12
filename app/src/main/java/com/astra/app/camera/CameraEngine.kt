package com.astra.app.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import com.astra.app.device.PublicStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.max

data class ManualSettings(
    val exposureNs: Long = 8_000_000_000L,
    val iso: Int = 800,
    val focusDiopters: Float = 0f,
    val awbMode: Int = CameraMetadata.CONTROL_AWB_MODE_AUTO,
    val zoom: Float = 1f,
)

/** Everything the UI may offer comes from these hardware limits, never from constants. */
data class Limits(
    val exposureMinNs: Long,
    val exposureMaxNs: Long,
    val isoMin: Int,
    val isoMax: Int,
    val minFocusDiopters: Float,
    val awbModes: List<Int>,
    val zoomMax: Float,
    val aperture: Float?,
    val focalLengthMm: Float?,
)

/** Live statistics computed from the small YUV analysis stream. */
class Analysis(
    val histogram: IntArray,
    val clipHigh: Float,
    val clipLow: Float,
    val mean: Float,
    val sharpness: Float,
    val peak: BooleanArray,
    val gridW: Int,
    val gridH: Int,
)

data class EngineState(
    val ready: Boolean = false,
    val capturing: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val lastSaved: String? = null,
)

/**
 * Camera acquisition only (no stacking, no heavy processing). One camera, three streams:
 *  preview (PRIV) + analysis (YUV, small) + RAW_SENSOR. This combination is guaranteed by the
 *  mandatory stream list reported in Phase 1.
 * All camera callbacks run on one private HandlerThread.
 */
class CameraEngine(private val context: Context, val cameraId: String) {
    companion object {
        /** Long exposures make the preview crawl, so the preview is capped and compensated with ISO. */
        const val PREVIEW_MAX_EXPOSURE_NS = 250_000_000L
    }

    private val manager = context.getSystemService(CameraManager::class.java)
    private val ch = manager.getCameraCharacteristics(cameraId)
    private val map = ch.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        ?: error("Camera $cameraId has no stream configuration map")

    val sensorOrientation: Int = ch.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
    val rawSize: Size = map.getOutputSizes(ImageFormat.RAW_SENSOR)?.maxByOrNull { it.width.toLong() * it.height }
        ?: error("Camera $cameraId has no RAW_SENSOR output")
    val previewSize: Size = pickSize(map.getOutputSizes(SurfaceTexture::class.java), 1440, 1080)
    private val analysisSize: Size = pickSize(map.getOutputSizes(ImageFormat.YUV_420_888), 800, 600)

    /** Width / height of the preview as shown on a portrait-locked screen. */
    val displayAspect: Float =
        if (sensorOrientation % 180 == 90) previewSize.height.toFloat() / previewSize.width
        else previewSize.width.toFloat() / previewSize.height

    private val afModes = ch.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
    private val nrModes = ch.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: IntArray(0)
    private val hpModes = ch.get(CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES) ?: IntArray(0)
    private val rawMinFrameNs = map.getOutputMinFrameDuration(ImageFormat.RAW_SENSOR, rawSize)

    val limits: Limits = run {
        val exp = ch.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            ?: error("Camera $cameraId does not report an exposure range (no manual control)")
        val iso = ch.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            ?: error("Camera $cameraId does not report an ISO range")
        var zoomMax = 1f
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            ch.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE)?.let { zoomMax = minOf(it.upper, 10f) }
        }
        Limits(
            exposureMinNs = exp.lower, exposureMaxNs = exp.upper,
            isoMin = iso.lower, isoMax = iso.upper,
            minFocusDiopters = ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f,
            awbModes = ch.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.toList()
                ?: listOf(CameraMetadata.CONTROL_AWB_MODE_AUTO),
            zoomMax = zoomMax,
            aperture = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull(),
            focalLengthMm = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull(),
        )
    }

    val state = MutableStateFlow(EngineState())
    val analysis = MutableStateFlow<Analysis?>(null)

    private var thread: HandlerThread? = null
    @Volatile private var handler: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var rawReader: ImageReader? = null
    private var yuvReader: ImageReader? = null
    private var previewSurface: Surface? = null
    private var peakEma: FloatArray? = null

    @Volatile private var settings = ManualSettings()
    private var captureSettings = ManualSettings()
    private var capturing = false
    private var pendingImage: Image? = null
    private var pendingResult: TotalCaptureResult? = null
    private val timeoutRunnable = Runnable { abortCapture("Capture timed out: the HAL did not return the frame.") }

    private fun pickSize(sizes: Array<Size>?, maxW: Int, maxH: Int): Size {
        val ok = sizes?.filter { it.width <= maxW && it.height <= maxH } ?: emptyList()
        val fourThree = ok.filter { it.width * 3 == it.height * 4 }
        return (fourThree.ifEmpty { ok }).maxByOrNull { it.width.toLong() * it.height } ?: Size(640, 480)
    }

    /** Exposure/ISO actually used for the live preview (brightness-matched, exposure capped). */
    fun previewParams(st: ManualSettings): Pair<Long, Int> {
        val wanted = st.exposureNs.coerceIn(limits.exposureMinNs, limits.exposureMaxNs)
        val exp = minOf(wanted, PREVIEW_MAX_EXPOSURE_NS)
        val gain = wanted.toDouble() / exp
        val iso = (st.iso * gain).toInt().coerceIn(limits.isoMin, limits.isoMax)
        return exp to iso
    }

    // ---------------------------------------------------------------- lifecycle

    @SuppressLint("MissingPermission")
    fun start(surface: Surface) {
        val h: Handler
        synchronized(this) {
            if (thread != null) return
            val t = HandlerThread("astra-camera").also { it.start() }
            thread = t
            h = Handler(t.looper)
            handler = h
        }
        previewSurface = surface
        rawReader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 2).also { r ->
            r.setOnImageAvailableListener({ reader ->
                val im = try { reader.acquireNextImage() } catch (e: Exception) { null }
                if (im != null) {
                    if (capturing && pendingImage == null) { pendingImage = im; tryFinish() } else im.close()
                }
            }, h)
        }
        yuvReader = ImageReader.newInstance(analysisSize.width, analysisSize.height, ImageFormat.YUV_420_888, 3).also { r ->
            r.setOnImageAvailableListener({ reader -> analyze(reader) }, h)
        }
        state.update { it.copy(ready = false, error = null, message = "Opening camera $cameraId") }
        try {
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (handler == null) { d.close(); return }
                    device = d
                    createSession(d)
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); fail("Camera disconnected (another app may be using it).") }
                override fun onError(d: CameraDevice, error: Int) { d.close(); fail("Camera error $error") }
            }, h)
        } catch (e: Exception) {
            fail("Cannot open camera: ${e.message}")
        }
    }

    fun stop() {
        val t: HandlerThread?
        synchronized(this) { t = thread; thread = null; handler = null }
        if (t == null) return
        runCatching { session?.close() }; session = null
        runCatching { device?.close() }; device = null
        runCatching { rawReader?.close() }; rawReader = null
        runCatching { yuvReader?.close() }; yuvReader = null
        runCatching { pendingImage?.close() }; pendingImage = null
        pendingResult = null
        runCatching { previewSurface?.release() }; previewSurface = null
        t.quitSafely()
        capturing = false
        state.update { EngineState(lastSaved = it.lastSaved) }
        analysis.value = null
        peakEma = null
    }

    private fun fail(msg: String) {
        state.update { it.copy(ready = false, capturing = false, message = null, error = msg) }
    }

    private fun createSession(d: CameraDevice) {
        val h = handler ?: return
        val outputs = listOfNotNull(previewSurface, yuvReader?.surface, rawReader?.surface).map { OutputConfiguration(it) }
        val cfg = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR, outputs, Executor { r -> h.post(r) },
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (handler == null) { s.close(); return }
                    session = s
                    state.update { it.copy(ready = true, message = null, error = null) }
                    applyRepeating()
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    fail("The HAL rejected the preview + analysis + RAW stream combination.")
                }
            },
        )
        try { d.createCaptureSession(cfg) } catch (e: Exception) { fail("Session error: ${e.message}") }
    }

    // ---------------------------------------------------------------- requests

    fun update(newSettings: ManualSettings) {
        settings = newSettings
        handler?.post { applyRepeating() }
    }

    private fun applyManual(b: CaptureRequest.Builder, st: ManualSettings, preview: Boolean) {
        b.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
        if (CameraMetadata.CONTROL_AF_MODE_OFF in afModes) {
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
        }
        b.set(CaptureRequest.LENS_FOCUS_DISTANCE, st.focusDiopters.coerceIn(0f, limits.minFocusDiopters))
        b.set(CaptureRequest.CONTROL_AWB_MODE, st.awbMode)
        if (preview) {
            val (exp, iso) = previewParams(st)
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
            b.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, max(exp, 33_333_333L))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && limits.zoomMax > 1f) {
                b.set(CaptureRequest.CONTROL_ZOOM_RATIO, st.zoom.coerceIn(1f, limits.zoomMax))
            }
        } else {
            val exp = st.exposureNs.coerceIn(limits.exposureMinNs, limits.exposureMaxNs)
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
            b.set(CaptureRequest.SENSOR_SENSITIVITY, st.iso.coerceIn(limits.isoMin, limits.isoMax))
            b.set(CaptureRequest.SENSOR_FRAME_DURATION, max(exp, rawMinFrameNs))
            if (CameraMetadata.NOISE_REDUCTION_MODE_OFF in nrModes) {
                b.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_OFF)
            }
            if (CameraMetadata.HOT_PIXEL_MODE_OFF in hpModes) {
                b.set(CaptureRequest.HOT_PIXEL_MODE, CameraMetadata.HOT_PIXEL_MODE_OFF)
            }
        }
    }

    private fun applyRepeating() {
        val d = device ?: return
        val s = session ?: return
        val surf = previewSurface ?: return
        val yuv = yuvReader ?: return
        if (capturing) return
        try {
            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surf)
                addTarget(yuv.surface)
                applyManual(this, settings, preview = true)
            }.build()
            s.setRepeatingRequest(req, null, handler)
        } catch (e: Exception) {
            fail("Preview error: ${e.message}")
        }
    }

    // ---------------------------------------------------------------- RAW capture

    fun captureRaw() {
        val h = handler ?: return
        h.post {
            val d = device
            val s = session
            val rr = rawReader
            if (d == null || s == null || rr == null || capturing || !state.value.ready) return@post
            capturing = true
            pendingImage = null
            pendingResult = null
            captureSettings = settings
            val st = captureSettings
            state.update {
                it.copy(capturing = true, error = null,
                    message = "Capturing %.1f s RAW. Keep the phone still.".format(st.exposureNs / 1e9))
            }
            try {
                s.stopRepeating()
                val req = d.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    addTarget(rr.surface)
                    applyManual(this, st, preview = false)
                }.build()
                h.postDelayed(timeoutRunnable, st.exposureNs / 1_000_000L + 20_000L)
                s.capture(req, object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(sess: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                        pendingResult = result
                        tryFinish()
                    }
                    override fun onCaptureFailed(sess: CameraCaptureSession, r: CaptureRequest, f: CaptureFailure) {
                        abortCapture("Capture failed (reason ${f.reason}).")
                    }
                }, h)
            } catch (e: Exception) {
                abortCapture("Capture error: ${e.message}")
            }
        }
    }

    private fun tryFinish() {
        val img = pendingImage ?: return
        val res = pendingResult ?: return
        handler?.removeCallbacks(timeoutRunnable)
        pendingImage = null
        pendingResult = null
        val st = captureSettings
        try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val name = "ASTRA_${stamp}_${st.exposureNs / 1_000_000}ms_ISO${st.iso}.dng"
            // DNG orientation tag: 1 = normal, 6 = rotate 90, 3 = rotate 180, 8 = rotate 270
            val exif = when (sensorOrientation) { 90 -> 6; 180 -> 3; 270 -> 8; else -> 1 }
            val saved = img.use { im ->
                PublicStorage.saveToDownloads(context, name, "image/x-adobe-dng") { out ->
                    DngCreator(ch, res).setOrientation(exif).use { it.writeImage(out, im) }
                }
            }
            capturing = false
            state.update {
                it.copy(capturing = false, message = null, error = null,
                    lastSaved = "%s (%.1f MB)".format(saved.path, saved.bytes / 1e6))
            }
            applyRepeating()
        } catch (e: Exception) {
            abortCapture("Saving the DNG failed: ${e.message}")
        }
    }

    private fun abortCapture(msg: String) {
        handler?.removeCallbacks(timeoutRunnable)
        runCatching { pendingImage?.close() }
        pendingImage = null
        pendingResult = null
        capturing = false
        state.update { it.copy(capturing = false, message = null, error = msg) }
        applyRepeating()
    }

    // ---------------------------------------------------------------- analysis (histogram, peaking)

    private fun analyze(reader: ImageReader) {
        val img = try { reader.acquireLatestImage() } catch (e: Exception) { null } ?: return
        try {
            val plane = img.planes[0]
            val w = img.width
            val h = img.height
            val buf = plane.buffer
            val rs = plane.rowStride
            val ps = plane.pixelStride
            fun px(x: Int, y: Int): Int = buf.get(y * rs + x * ps).toInt() and 0xFF

            val hist = IntArray(64)
            var n = 0
            var sum = 0L
            var hi = 0
            var lo = 0
            var y = 0
            while (y < h) {
                var x = 0
                while (x < w) {
                    val v = px(x, y)
                    hist[v shr 2]++
                    sum += v
                    n++
                    if (v >= 250) hi++
                    if (v <= 5) lo++
                    x += 2
                }
                y += 2
            }

            // Laplacian on a coarse grid: bright, sharp structures (stars, edges) light up.
            val gw = 96
            val gh = (gw * h / w).coerceAtLeast(8)
            val lap = FloatArray(gw * gh)
            for (gy in 0 until gh) {
                for (gx in 0 until gw) {
                    val x = (gx * w / gw).coerceIn(3, w - 4)
                    val yy = (gy * h / gh).coerceIn(3, h - 4)
                    val c = px(x, yy)
                    lap[gy * gw + gx] = abs(4 * c - px(x - 2, yy) - px(x + 2, yy) - px(x, yy - 2) - px(x, yy + 2)).toFloat()
                }
            }
            val sorted = lap.sortedArray()
            val top = sorted.size - 1 - sorted.size / 50
            var acc = 0f
            for (i in top until sorted.size) acc += sorted[i]
            val sharp = acc / (sorted.size - top)
            // Calm peaking: only the sharpest ~2.5% of cells (and never below an absolute floor),
            // and a cell must stay sharp across consecutive frames before it is shown.
            val thr = max(90f, sorted[sorted.size - 1 - sorted.size / 40])
            val ema = peakEma?.takeIf { it.size == lap.size } ?: FloatArray(lap.size).also { peakEma = it }
            val peak = BooleanArray(lap.size)
            for (i in lap.indices) {
                ema[i] = ema[i] * 0.6f + (if (lap[i] >= thr) 0.4f else 0f)
                peak[i] = ema[i] > 0.55f
            }

            analysis.value = Analysis(
                histogram = hist,
                clipHigh = hi.toFloat() / n,
                clipLow = lo.toFloat() / n,
                mean = sum.toFloat() / n / 255f,
                sharpness = sharp,
                peak = peak,
                gridW = gw,
                gridH = gh,
            )
        } catch (e: Exception) {
            // stream closed while analysing: ignore
        } finally {
            img.close()
        }
    }
}
