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
import android.os.Looper
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import com.astra.app.device.ExperimentLog
import com.astra.app.device.PublicStorage
import com.astra.app.device.RunLog
import com.astra.app.device.readDeviceInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.max

enum class CaptureFormat { RAW, JPEG, RAW_JPEG }

data class ManualSettings(
    val exposureNs: Long = 8_000_000_000L,
    val iso: Int = 800,
    val focusDiopters: Float = 0f,
    val awbMode: Int = CameraMetadata.CONTROL_AWB_MODE_AUTO,
    val zoom: Float = 1f,
    val autoExposure: Boolean = false,
    val exposureCompensation: Int = 0,
    val exposureLocked: Boolean = false,
    val whiteBalanceLocked: Boolean = false,
    val focusLocked: Boolean = false,
)

/** Everything the UI may offer comes from these hardware limits, never from constants. */
data class Limits(
    val exposureMinNs: Long,
    val exposureMaxNs: Long,
    val isoMin: Int,
    val isoMax: Int,
    val maxAnalogIso: Int?,
    val minFocusDiopters: Float,
    val awbModes: List<Int>,
    val zoomMax: Float,
    val aperture: Float?,
    val focalLengthMm: Float?,
    val manualSensor: Boolean = true,
    val autoExposure: Boolean = true,
    val compensationMin: Int = 0,
    val compensationMax: Int = 0,
    val compensationStep: Float = 0f,
    val aeLockAvailable: Boolean = false,
    val awbLockAvailable: Boolean = false,
    val manualFocus: Boolean = true,
)

class Optics(val pitchUm: Float?, val focalMm: Float?, val aperture: Float?, val activeWidth: Int)

/** Live statistics computed from the YUV analysis stream. */
class Analysis(
    val histogram: IntArray,
    val clipHigh: Float,
    val clipLow: Float,
    val mean: Float,
    val sharpness: Float,
    val peak: BooleanArray,
    val gridW: Int,
    val gridH: Int,
    val stars: List<Star>,
    val energy: Float,
    val frameId: Long,
    val frameW: Int,
    val frameH: Int,
)

data class EngineState(
    val ready: Boolean = false,
    val capturing: Boolean = false,
    val message: String? = null,
    val error: String? = null,
    val lastSaved: String? = null,
    val jpegSupported: Boolean = false,
    /** True while a file is being written after the exposure finished (the sensor is free again). */
    val saving: Boolean = false,
    val captureStartMs: Long = 0L,
    val captureDurationMs: Long = 0L,
)

/** Images are valid only inside the callback; the engine closes them afterwards. */
data class SessionFrame(
    val rawPath: String?, val jpegPath: String?, val rawStats: RawStats?, val luma: LumaStats?,
    val actualExposureNs: Long?, val actualIso: Int?, val rawBytes: Long,
)

class CaptureOutputs(val raw: Image?, val jpeg: Image?, val result: TotalCaptureResult, val wallMs: Long)

private class CaptureJob(
    val st: ManualSettings,
    val wantRaw: Boolean,
    val wantJpeg: Boolean,
    val onDone: (CaptureOutputs?, String?) -> Unit,
)

/**
 * Camera acquisition only (no stacking). Streams: preview (PRIV) + analysis (YUV) + RAW_SENSOR,
 * plus JPEG when the HAL accepts that 4-stream combination (otherwise it falls back to 3 streams).
 * All camera callbacks run on one private HandlerThread.
 */
class CameraEngine(private val context: Context, val cameraId: String) {
    companion object {
        /** Long exposures make the preview crawl, so it is capped and compensated with ISO. */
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
    private val analysisSize: Size = pickSize(map.getOutputSizes(ImageFormat.YUV_420_888), 1440, 1080)
    private val jpegSize: Size? = map.getOutputSizes(ImageFormat.JPEG)?.maxByOrNull { it.width.toLong() * it.height }

    val displayAspect: Float =
        if (sensorOrientation % 180 == 90) previewSize.height.toFloat() / previewSize.width
        else previewSize.width.toFloat() / previewSize.height

    private val afModes = ch.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
    private val nrModes = ch.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES) ?: IntArray(0)
    private val hpModes = ch.get(CameraCharacteristics.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES) ?: IntArray(0)
    private val rawMinFrameNs = map.getOutputMinFrameDuration(ImageFormat.RAW_SENSOR, rawSize)

    private val blackLevel: Float = ch.get(CameraCharacteristics.SENSOR_BLACK_LEVEL_PATTERN)?.let { p ->
        val a = IntArray(4)
        p.copyTo(a, 0)
        a.average().toFloat()
    } ?: 64f
    private val whiteLevel: Float = ch.get(CameraCharacteristics.SENSOR_INFO_WHITE_LEVEL)?.toFloat() ?: 1023f
    val rawRange: Float = whiteLevel - blackLevel
    val geomInts: IntArray = run {
        val cfa = when (ch.get(CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT)) {
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_RGGB -> intArrayOf(0, 1, 1, 2)
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GRBG -> intArrayOf(1, 0, 2, 1)
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_GBRG -> intArrayOf(1, 2, 0, 1)
            CameraCharacteristics.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT_BGGR -> intArrayOf(2, 1, 1, 0)
            else -> error("Unsupported RAW color filter arrangement")
        }
        intArrayOf(rawSize.width, rawSize.height, cfa[0], cfa[1], cfa[2], cfa[3], blackLevel.toInt(), whiteLevel.toInt())
    }
    private val rawAnalyzer = RawAnalyzer(blackLevel, whiteLevel)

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
            maxAnalogIso = ch.get(CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY),
            minFocusDiopters = ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f,
            awbModes = ch.get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)?.toList()
                ?: listOf(CameraMetadata.CONTROL_AWB_MODE_AUTO),
            zoomMax = zoomMax,
            aperture = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.firstOrNull(),
            focalLengthMm = ch.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull(),
            manualSensor = CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR in
                (ch.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: intArrayOf()),
            autoExposure = CameraMetadata.CONTROL_AE_MODE_ON in
                (ch.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES) ?: intArrayOf()),
            compensationMin = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)?.lower ?: 0,
            compensationMax = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)?.upper ?: 0,
            compensationStep = ch.get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f,
            aeLockAvailable = ch.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true,
            awbLockAvailable = ch.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE) == true,
            manualFocus = CameraMetadata.CONTROL_AF_MODE_OFF in afModes &&
                (ch.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f) > 0f,
        )
    }

    val optics: Optics = run {
        val active = ch.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val phys = ch.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        val aw = active?.width() ?: rawSize.width
        Optics(
            pitchUm = phys?.let { it.width * 1000f / aw },
            focalMm = limits.focalLengthMm,
            aperture = limits.aperture,
            activeWidth = aw,
        )
    }

    val state = MutableStateFlow(EngineState())
    val analysis = MutableStateFlow<Analysis?>(null)
    @Volatile var frameCounter = 0L

    @Volatile private var thread: HandlerThread? = null
    @Volatile private var handler: Handler? = null
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var rawReader: ImageReader? = null
    private var yuvReader: ImageReader? = null
    private var jpegReader: ImageReader? = null
    private var previewSurface: Surface? = null
    private var previewHasAnalysis = false
    private var previewInSession = false
    private var sessionGeneration = 0L
    @Volatile var previewConfigured: ((Boolean) -> Unit)? = null
    @Volatile private var captureStreamPriority = false
    private var peakEma: FloatArray? = null
    private var lumaBuf = FloatArray(0)

    @Volatile private var settings = ManualSettings()
    @Volatile private var starDetection = false

    private var job: CaptureJob? = null
    private var pendingRaw: Image? = null
    private var pendingJpeg: Image? = null
    private var pendingResult: TotalCaptureResult? = null
    private var captureT0 = 0L
    @Volatile private var sensorBusy = false
    private var ioExecutor: ExecutorService? = null
    private var sessionLog: RunLog? = null
    private var sessionLogged = false
    private var errorLogs = 0
    @Volatile private var texture: SurfaceTexture? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var analysisThread: HandlerThread? = null
    private var analysisHandler: Handler? = null
    @Volatile private var lastAnalysisMs = 0L
    @Volatile private var applyScheduled = false
    private var autoRestarts = 0
    private var lastRestartMs = 0L
    private val createdAt = SystemClock.elapsedRealtime()
    private val events = java.util.ArrayDeque<String>()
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

    /** Sensor pixels covered by one analysis-frame pixel at the given digital zoom. */
    fun sensorPxPerAnalysisPx(zoom: Float): Float =
        optics.activeWidth / (analysisSize.width * zoom.coerceAtLeast(1f))

    fun setStarDetection(on: Boolean) { starDetection = on }

    // ---------------------------------------------------------------- lifecycle

    /** Short breadcrumb trail (settings changes, lifecycle, captures) written into error logs. */
    fun note(msg: String) {
        synchronized(events) {
            events.addLast("t=%d %s".format(SystemClock.elapsedRealtime() - createdAt, msg))
            while (events.size > 40) events.removeFirst()
        }
    }

    fun attach(st: SurfaceTexture) {
        texture = st
        st.setDefaultBufferSize(previewSize.width, previewSize.height)
        if (thread != null) {
            replacePreview(Surface(st))
            return
        }
        start()
    }

    /** Add the live preview output to an already-running capture-only session. */
    fun attachPreview(st: SurfaceTexture) {
        captureStreamPriority = true
        attach(st)
    }

    /** Remove only the UI preview output; keep the camera open for the foreground capture session. */
    fun detachPreview(st: SurfaceTexture) {
        if (texture !== st) return
        texture = null
        if (thread != null) replacePreview(null)
    }

    private fun replacePreview(surface: Surface?) {
        val h = handler
        if (h == null) { surface?.release(); return }
        fun configure() {
            if (handler !== h) { surface?.release(); return }
            if (state.value.capturing) {
                h.postDelayed({ configure() }, 150)
                return
            }
            val d = device
            sessionGeneration++
            runCatching { session?.close() }; session = null
            previewInSession = false
            runCatching { previewSurface?.release() }
            previewSurface = surface
            state.update { it.copy(ready = false) }
            if (d != null) createSession(d, jpegReader != null)
        }
        h.post { configure() }
    }

    fun detach() {
        texture = null
        stop()
    }

    fun restart() {
        note("restart requested")
        stop()
        start()
    }

    /** Starts the camera on the attached preview texture. Safe to call repeatedly. */
    fun start() {
        val t = texture ?: return
        t.setDefaultBufferSize(previewSize.width, previewSize.height)
        startWith(Surface(t))
    }

    /** Capture-only session for foreground jobs. No preview surface is required. */
    fun startHeadless() { startWith(null) }

    fun restartHeadless() {
        stop()
        startHeadless()
    }

    suspend fun awaitReady(timeoutMs: Long): Boolean = withTimeoutOrNull(timeoutMs) {
        while (!state.value.ready && state.value.error == null) delay(50)
        state.value.ready
    } ?: false

    @SuppressLint("MissingPermission")
    private fun startWith(surface: Surface?) {
        val h: Handler
        synchronized(this) {
            if (thread != null) return
            val t = HandlerThread("astra-camera").also { it.start() }
            thread = t
            h = Handler(t.looper)
            handler = h
        }
        previewSurface = surface
        ioExecutor = Executors.newSingleThreadExecutor()
        sessionLog = ExperimentLog.begin(context, "camera_session").also { l ->
            l.log("Camera $cameraId, sensor orientation $sensorOrientation")
            l.log("Sizes: preview ${previewSize.width}x${previewSize.height}, analysis ${analysisSize.width}x${analysisSize.height}, " +
                "RAW ${rawSize.width}x${rawSize.height}, JPEG ${jpegSize?.let { "${it.width}x${it.height}" } ?: "none"}")
            l.log("Limits: $limits")
            l.log("Optics: pitch ${optics.pitchUm} um, focal ${optics.focalMm} mm, f/${optics.aperture}, black $blackLevel, white $whiteLevel")
        }
        rawReader = ImageReader.newInstance(rawSize.width, rawSize.height, ImageFormat.RAW_SENSOR, 2).also { r ->
            r.setOnImageAvailableListener({ reader ->
                val im = try { reader.acquireNextImage() } catch (e: Exception) { null }
                if (im != null) {
                    if (job?.wantRaw == true && pendingRaw == null) { pendingRaw = im; tryFinish() } else im.close()
                }
            }, h)
        }
        jpegSize?.let { js ->
            jpegReader = ImageReader.newInstance(js.width, js.height, ImageFormat.JPEG, 2).also { r ->
                r.setOnImageAvailableListener({ reader ->
                    val im = try { reader.acquireNextImage() } catch (e: Exception) { null }
                    if (im != null) {
                        if (job?.wantJpeg == true && pendingJpeg == null) { pendingJpeg = im; tryFinish() } else im.close()
                    }
                }, h)
            }
        }
        val at = HandlerThread("astra-analysis").also { it.start() }
        analysisThread = at
        analysisHandler = Handler(at.looper)
        yuvReader = ImageReader.newInstance(analysisSize.width, analysisSize.height, ImageFormat.YUV_420_888, 3).also { r ->
            // Analysis runs on its own thread and at most ~10 fps, so camera callbacks never queue up behind it.
            r.setOnImageAvailableListener({ reader ->
                try {
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastAnalysisMs < 100) {
                        reader.acquireLatestImage()?.close()
                    } else {
                        lastAnalysisMs = now
                        analyze(reader)
                    }
                } catch (e: Exception) {
                    // reader closed while analysing
                }
            }, analysisHandler)
        }
        note("start camera $cameraId")
        state.update { it.copy(ready = false, error = null, message = "Opening camera $cameraId") }
        try {
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) {
                    if (handler == null) { d.close(); return }
                    device = d
                    createSession(d, withJpeg = true)
                }
                override fun onDisconnected(d: CameraDevice) { d.close(); fail("Camera disconnected (another app may be using it).") }
                override fun onError(d: CameraDevice, error: Int) {
                    d.close()
                    val name = when (error) {
                        CameraDevice.StateCallback.ERROR_CAMERA_IN_USE -> "CAMERA_IN_USE"
                        CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE -> "MAX_CAMERAS_IN_USE"
                        CameraDevice.StateCallback.ERROR_CAMERA_DISABLED -> "CAMERA_DISABLED (policy, or the app lost the foreground)"
                        CameraDevice.StateCallback.ERROR_CAMERA_DEVICE -> "CAMERA_DEVICE (HAL error)"
                        CameraDevice.StateCallback.ERROR_CAMERA_SERVICE -> "CAMERA_SERVICE"
                        else -> "unknown"
                    }
                    fail("Camera error $error: $name")
                }
            }, h)
        } catch (e: Exception) {
            fail("Cannot open camera: ${e.message}")
        }
    }

    fun stop() {
        com.astra.app.field.FieldPreview.stop()
        val t: HandlerThread?
        synchronized(this) { t = thread; thread = null; handler = null }
        if (t == null) return
        val j = job
        job = null
        runCatching { j?.onDone?.invoke(null, "Camera stopped") }
        runCatching { session?.close() }; session = null
        runCatching { device?.close() }; device = null
        runCatching { rawReader?.close() }; rawReader = null
        runCatching { jpegReader?.close() }; jpegReader = null
        runCatching { yuvReader?.close() }; yuvReader = null
        runCatching { pendingRaw?.close() }; pendingRaw = null
        runCatching { pendingJpeg?.close() }; pendingJpeg = null
        pendingResult = null
        runCatching { previewSurface?.release() }; previewSurface = null
        previewInSession = false
        runCatching { ioExecutor?.shutdown() }; ioExecutor = null
        runCatching { analysisThread?.quitSafely() }; analysisThread = null; analysisHandler = null
        note("stop camera")
        sensorBusy = false
        sessionLog = null
        t.quitSafely()
        state.update { EngineState(lastSaved = it.lastSaved) }
        analysis.value = null
        peakEma = null
    }

    private fun fail(msg: String) {
        state.update { it.copy(ready = false, capturing = false, message = null, error = msg) }
        note("FAIL: $msg")
        runCatching { session?.close() }
        session = null
        device = null
        sensorBusy = false
        if (errorLogs++ < 5) {
            val l = sessionLog ?: ExperimentLog.begin(context, "camera_error")
            l.log(msg)
            l.log("Engine clock now: t=${SystemClock.elapsedRealtime() - createdAt}. Recent events:")
            synchronized(events) { events.forEach { l.log("  $it") } }
            l.finish("FAILED")
            sessionLog = null
        }
        // One automatic retry (at most twice per 30 s) while the preview surface still exists.
        val now = SystemClock.elapsedRealtime()
        if (now - lastRestartMs > 30_000) autoRestarts = 0
        if (texture != null && thread != null && autoRestarts < 2) {
            autoRestarts++
            lastRestartMs = now
            mainHandler.postDelayed({
                if (texture != null) {
                    note("auto restart $autoRestarts")
                    stop()
                    start()
                }
            }, 700)
        }
    }

    private fun createSession(d: CameraDevice, withJpeg: Boolean, withAnalysis: Boolean = true, withPreview: Boolean = true) {
        val h = handler ?: return
        val generation = ++sessionGeneration
        val jr = if (withJpeg) jpegReader else null
        val preview = if (withPreview) previewSurface else null
        val analysisOutput = preview != null && withAnalysis
        val outputs = listOfNotNull(preview, if (analysisOutput) yuvReader?.surface else null, rawReader?.surface, jr?.surface)
            .map { OutputConfiguration(it) }
        val cfg = SessionConfiguration(
            SessionConfiguration.SESSION_REGULAR, outputs, Executor { r -> h.post(r) },
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(s: CameraCaptureSession) {
                    if (handler !== h || generation != sessionGeneration) { s.close(); return }
                    session = s
                    previewHasAnalysis = analysisOutput
                    previewInSession = preview != null
                    previewConfigured?.invoke(preview != null)
                    state.update { it.copy(ready = true, message = null, error = null, jpegSupported = jr != null) }
                    sessionLog?.let { l ->
                        l.log("Session configured. JPEG stream: ${jr != null}")
                        if (!sessionLogged) { sessionLogged = true; l.finish("OK") }
                    }
                    sessionLog = null
                    applyRepeating()
                }
                override fun onConfigureFailed(s: CameraCaptureSession) {
                    if (handler !== h || generation != sessionGeneration) { s.close(); return }
                    s.close()
                    if (captureStreamPriority && jr != null && preview != null && withAnalysis) {
                        createSession(d, withJpeg = true, withAnalysis = false)
                    } else if (captureStreamPriority && jr != null && preview != null) {
                        // Preserve the requested capture streams if the HAL cannot also provide preview.
                        createSession(d, withJpeg = true, withAnalysis = false, withPreview = false)
                    } else if (jr != null) {
                        sessionLog?.log("HAL rejected the 4-stream combination with JPEG; retrying with 3 streams")
                        createSession(d, withJpeg = false, withAnalysis = withAnalysis, withPreview = withPreview)
                    }
                    else fail("The HAL rejected the preview + analysis + RAW stream combination.")
                }
            },
        )
        try { d.createCaptureSession(cfg) } catch (e: Exception) { fail("Session error: ${e.message}") }
    }

    // ---------------------------------------------------------------- requests

    fun updateFocus(diopters: Float) = update(settings.copy(focusDiopters = diopters.coerceIn(0f, limits.minFocusDiopters)))

    fun update(newSettings: ManualSettings) {
        val old = settings
        settings = newSettings
        if (old.exposureNs != newSettings.exposureNs || old.iso != newSettings.iso || old.zoom != newSettings.zoom ||
            abs(old.focusDiopters - newSettings.focusDiopters) > 0.05f
        ) {
            note("settings exp=%.3fs iso=%d focus=%.2fD zoom=%.1f".format(
                newSettings.exposureNs / 1e9, newSettings.iso, newSettings.focusDiopters, newSettings.zoom))
        }
        val h = handler ?: return
        if (!applyScheduled) {
            applyScheduled = true
            h.postDelayed({
                applyScheduled = false
                applyRepeating()
            }, 50) // coalesces slider drags into at most ~20 request updates per second
        }
    }

    private fun applyManual(b: CaptureRequest.Builder, st: ManualSettings, preview: Boolean, rawQuality: Boolean = false) {
        val auto = (st.autoExposure || !limits.manualSensor) && limits.autoExposure
        b.set(CaptureRequest.CONTROL_AE_MODE, if (auto) CameraMetadata.CONTROL_AE_MODE_ON else CameraMetadata.CONTROL_AE_MODE_OFF)
        if (auto) {
            b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,
                st.exposureCompensation.coerceIn(limits.compensationMin, limits.compensationMax))
            if (limits.aeLockAvailable) b.set(CaptureRequest.CONTROL_AE_LOCK, st.exposureLocked)
        }
        if (CameraMetadata.CONTROL_AF_MODE_OFF in afModes) {
            b.set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            if (limits.manualFocus) b.set(CaptureRequest.LENS_FOCUS_DISTANCE, st.focusDiopters.coerceIn(0f, limits.minFocusDiopters))
        }
        if (st.awbMode in limits.awbModes) b.set(CaptureRequest.CONTROL_AWB_MODE, st.awbMode)
        if (limits.awbLockAvailable && st.awbMode == CameraMetadata.CONTROL_AWB_MODE_AUTO) {
            b.set(CaptureRequest.CONTROL_AWB_LOCK, st.whiteBalanceLocked)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && limits.zoomMax > 1f) {
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO, st.zoom.coerceIn(1f, limits.zoomMax))
        }
        if (!auto && limits.manualSensor) {
            if (preview) {
                val (exp, iso) = previewParams(st)
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
                b.set(CaptureRequest.SENSOR_SENSITIVITY, iso)
                b.set(CaptureRequest.SENSOR_FRAME_DURATION, max(exp, 33_333_333L))
            } else {
                val exp = st.exposureNs.coerceIn(limits.exposureMinNs, limits.exposureMaxNs)
                b.set(CaptureRequest.SENSOR_EXPOSURE_TIME, exp)
                b.set(CaptureRequest.SENSOR_SENSITIVITY, st.iso.coerceIn(limits.isoMin, limits.isoMax))
                b.set(CaptureRequest.SENSOR_FRAME_DURATION, max(exp, rawMinFrameNs))
            }
        }
        if (!preview && rawQuality) {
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
        val surf = if (previewInSession) previewSurface ?: return else return
        if (sensorBusy) return
        try {
            val req = d.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surf)
                if (previewHasAnalysis) yuvReader?.let { addTarget(it.surface) }
                applyManual(this, settings, preview = true)
            }.build()
            s.setRepeatingRequest(req, null, handler)
        } catch (e: Exception) {
            fail("Preview error: ${e.message}")
        }
    }

    // ---------------------------------------------------------------- capture pipeline

    private fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun startCapture(
        st: ManualSettings, wantRaw: Boolean, wantJpeg: Boolean, label: String,
        onDone: (CaptureOutputs?, String?) -> Unit,
    ) {
        val h = handler
        if (h == null) { onDone(null, "Camera is not running."); return }
        h.post {
            val d = device
            val s = session
            val rr = rawReader
            val jr = jpegReader
            when {
                d == null || s == null || !state.value.ready -> { onDone(null, "Camera is not ready."); return@post }
                job != null -> { onDone(null, "Another capture is in progress."); return@post }
                wantRaw && rr == null -> { onDone(null, "RAW stream unavailable."); return@post }
                wantJpeg && (jr == null || !state.value.jpegSupported) -> { onDone(null, "JPEG is not supported together with the other streams."); return@post }
            }
            job = CaptureJob(st, wantRaw, wantJpeg, onDone)
            note("capture %s exp=%.3fs iso=%d".format(label.take(24), st.exposureNs / 1e9, st.iso))
            pendingRaw = null
            pendingJpeg = null
            pendingResult = null
            sensorBusy = true
            captureT0 = SystemClock.elapsedRealtime()
            state.update {
                it.copy(capturing = true, error = null, message = label,
                    captureStartMs = captureT0, captureDurationMs = if (st.autoExposure || !limits.manualSensor) 0L else st.exposureNs / 1_000_000L)
            }
            try {
                // The preview keeps running: the still request is queued ahead of it and the preview
                // resumes by itself, so there is no stop/restart gap after the shot.
                val req = d!!.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                    if (wantRaw) addTarget(rr!!.surface)
                    if (wantJpeg) {
                        addTarget(jr!!.surface)
                        set(CaptureRequest.JPEG_QUALITY, 95.toByte())
                        set(CaptureRequest.JPEG_ORIENTATION, sensorOrientation)
                    }
                    applyManual(this, st, preview = false, rawQuality = wantRaw)
                }.build()
                h.postDelayed(timeoutRunnable, (if (st.autoExposure || !limits.manualSensor) limits.exposureMaxNs else st.exposureNs) / 1_000_000L + 20_000L)
                s!!.capture(req, object : CameraCaptureSession.CaptureCallback() {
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
        val j = job ?: return
        val res = pendingResult ?: return
        if (j.wantRaw && pendingRaw == null) return
        if (j.wantJpeg && pendingJpeg == null) return
        handler?.removeCallbacks(timeoutRunnable)
        val out = CaptureOutputs(pendingRaw, pendingJpeg, res, SystemClock.elapsedRealtime() - captureT0)
        pendingRaw = null
        pendingJpeg = null
        pendingResult = null
        job = null
        sensorBusy = false
        state.update { it.copy(capturing = false, saving = true, message = null) }
        applyRepeating() // preview resumes immediately; the file is written on a separate thread
        val work = Runnable {
            try {
                j.onDone(out, null)
            } catch (e: Exception) {
                state.update { it.copy(error = "Processing failed: ${e.message}") }
            }
            runCatching { out.raw?.close() }
            runCatching { out.jpeg?.close() }
            state.update { it.copy(saving = false) }
        }
        val ex = ioExecutor
        if (ex != null) {
            try { ex.execute(work) } catch (e: Exception) { work.run() }
        } else work.run()
    }

    fun cancelSessionCapture() {
        handler?.post {
            if (job != null) {
                runCatching { session?.abortCaptures() }
                abortCapture("Canceled by user")
            }
        }
    }

    private fun abortCapture(msg: String) {
        handler?.removeCallbacks(timeoutRunnable)
        runCatching { pendingRaw?.close() }
        runCatching { pendingJpeg?.close() }
        pendingRaw = null
        pendingJpeg = null
        pendingResult = null
        val j = job
        job = null
        sensorBusy = false
        state.update { it.copy(capturing = false, message = null, error = msg) }
        applyRepeating()
        runCatching { j?.onDone?.invoke(null, msg) }
    }

    private fun saveDng(img: Image, res: TotalCaptureResult, name: String): String {
        // DNG orientation tag: 1 = normal, 6 = rotate 90, 3 = rotate 180, 8 = rotate 270
        val exif = when (sensorOrientation) { 90 -> 6; 180 -> 3; 270 -> 8; else -> 1 }
        val saved = PublicStorage.saveToDownloads(context, name, "image/x-adobe-dng") { out ->
            DngCreator(ch, res).setOrientation(exif).use { it.writeImage(out, img) }
        }
        return "%s (%.1f MB)".format(saved.path, saved.bytes / 1e6)
    }

    private fun saveJpeg(img: Image, name: String): String {
        val buf = img.planes[0].buffer
        val bytes = ByteArray(buf.remaining())
        buf.get(bytes)
        val saved = PublicStorage.saveToDownloads(context, name, "image/jpeg") { out -> out.write(bytes) }
        return "%s (%.1f MB)".format(saved.path, saved.bytes / 1e6)
    }

    /** User capture: RAW (DNG), JPEG, or both from the same exposure. */
    fun captureUser(format: CaptureFormat) {
        val st = settings
        val wantRaw = format != CaptureFormat.JPEG
        val wantJpeg = format != CaptureFormat.RAW
        val label = if (st.autoExposure || !limits.manualSensor) "Auto exposure. Keep the phone still."
            else "Exposing %.1f s (%s). Keep the phone still.".format(st.exposureNs / 1e9, format.name.replace('_', '+'))
        val log = ExperimentLog.begin(context, "capture")
        log.log("Request: ${format.name}, shutter %.3f s, ISO %d, focus %.3f D, preview zoom %.1fx".format(
            st.exposureNs / 1e9, st.iso, st.focusDiopters, st.zoom))
        log.log("Device before: ${readDeviceInfo(context)}")
        startCapture(st, wantRaw, wantJpeg, label) { out, err ->
            if (out == null) {
                state.update { it.copy(error = err) }
                log.log("Capture did not complete: $err")
                log.finish("FAILED")
                return@startCapture
            }
            try {
                val r = out.result
                log.log("HAL result: exposure ${r.get(CaptureResult.SENSOR_EXPOSURE_TIME)} ns, ISO ${r.get(CaptureResult.SENSOR_SENSITIVITY)}, " +
                    "frame duration ${r.get(CaptureResult.SENSOR_FRAME_DURATION)} ns, focus ${r.get(CaptureResult.LENS_FOCUS_DISTANCE)} D, wall ${out.wallMs} ms")
                val actualExp = r.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: st.exposureNs
                val actualIso = r.get(CaptureResult.SENSOR_SENSITIVITY) ?: st.iso
                val base = "ASTRA_${stamp()}_${actualExp / 1_000_000}ms_ISO$actualIso"
                val saved = ArrayList<String>()
                out.raw?.let { saved += saveDng(it, r, "$base.dng") }
                out.jpeg?.let { saved += saveJpeg(it, "$base.jpg") }
                state.update { it.copy(lastSaved = saved.joinToString("  +  ")) }
                log.log("Saved: ${saved.joinToString(" | ")}")
                log.log("Device after: ${readDeviceInfo(context)}")
                log.finish("OK")
            } catch (e: Exception) {
                log.log(e.stackTraceToString())
                log.finish("FAILED: ${e.message}")
                throw e
            }
        }
    }

    /** Captures one RAW frame and analyses it (stars, noise, clipping). Optionally keeps the DNG. */
    suspend fun captureAnalyzed(st: ManualSettings, saveDng: Boolean, label: String): FrameReport =
        suspendCancellableCoroutine { cont ->
            startCapture(st, true, false, label) { out, err ->
                val raw = out?.raw
                if (out == null || raw == null) {
                    if (cont.isActive) cont.resumeWithException(IllegalStateException(err ?: "No RAW frame returned."))
                    return@startCapture
                }
                try {
                    val stats = rawAnalyzer.analyze(raw)
                    val saved = if (saveDng)
                        saveDng(raw, out.result, "ASTRA_check_${stamp()}_${st.exposureNs / 1_000_000}ms_ISO${st.iso}.dng")
                    else null
                    val rep = FrameReport(
                        stats = stats,
                        requestedExposureNs = st.exposureNs,
                        actualExposureNs = out.result.get(CaptureResult.SENSOR_EXPOSURE_TIME),
                        requestedIso = st.iso,
                        actualIso = out.result.get(CaptureResult.SENSOR_SENSITIVITY),
                        wallMs = out.wallMs,
                        savedAs = saved,
                    )
                    if (cont.isActive) cont.resume(rep)
                } catch (e: Exception) {
                    if (cont.isActive) cont.resumeWithException(e)
                }
            }
        }

    /** Save and analyze while the camera owns the image buffers. */
    suspend fun captureSession(
        st: ManualSettings, raw: Boolean, jpeg: Boolean, folder: String?, base: String,
        analyzeRaw: Boolean, luma: Boolean, label: String,
    ): SessionFrame = suspendCancellableCoroutine { cont ->
        startCapture(st, raw, jpeg, label) { out, err ->
            if (out == null) {
                if (cont.isActive) cont.resumeWithException(IllegalStateException(err ?: "Capture failed"))
                return@startCapture
            }
            try {
                val stats = if (analyzeRaw && out.raw != null) rawAnalyzer.analyze(out.raw) else null
                var rawPath: String? = null
                var jpegPath: String? = null
                var rawBytes = 0L
                if (folder != null && out.raw != null) {
                    val exif = when (sensorOrientation) { 90 -> 6; 180 -> 3; 270 -> 8; else -> 1 }
                    val saved = PublicStorage.saveToDownloads(context, "$base.dng", "image/x-adobe-dng", folder) { stream ->
                        DngCreator(ch, out.result).setOrientation(exif).use { it.writeImage(stream, out.raw) }
                    }
                    rawPath = saved.path
                    rawBytes = saved.bytes
                }
                var ls: LumaStats? = null
                if (out.jpeg != null) {
                    val buf = out.jpeg.planes[0].buffer
                    val bytes = ByteArray(buf.remaining())
                    buf.get(bytes)
                    if (luma) ls = LumaStats.fromJpeg(bytes)
                    if (folder != null) jpegPath = PublicStorage.saveToDownloads(context, "$base.jpg", "image/jpeg", folder) { it.write(bytes) }.path
                }
                val frame = SessionFrame(rawPath, jpegPath, stats, ls,
                    out.result.get(CaptureResult.SENSOR_EXPOSURE_TIME), out.result.get(CaptureResult.SENSOR_SENSITIVITY), rawBytes)
                if (cont.isActive) cont.resume(frame)
            } catch (e: Exception) {
                if (cont.isActive) cont.resumeWithException(e)
            }
        }
    }

    // ---------------------------------------------------------------- live analysis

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

            // Calm peaking: only the sharpest ~2.5% of cells, stable across consecutive frames.
            val thr = max(90f, sorted[sorted.size - 1 - sorted.size / 40])
            val ema = peakEma?.takeIf { it.size == lap.size } ?: FloatArray(lap.size).also { peakEma = it }
            val peak = BooleanArray(lap.size)
            for (i in lap.indices) {
                ema[i] = ema[i] * 0.6f + (if (lap[i] >= thr) 0.4f else 0f)
                peak[i] = ema[i] > 0.55f
            }

            var stars: List<Star> = emptyList()
            var energy = 0f
            val fieldSample = com.astra.app.field.FieldPreview.due()
            if (starDetection || fieldSample) {
                if (lumaBuf.size != w * h) lumaBuf = FloatArray(w * h)
                var i = 0
                for (yy in 0 until h) {
                    val base = yy * rs
                    for (xx in 0 until w) {
                        lumaBuf[i++] = (buf.get(base + xx * ps).toInt() and 0xFF).toFloat()
                    }
                }
                val field = StarDetector.detect(lumaBuf, w, h, satLevel = 250f, minPeakAbove = 18f, maxStars = 30, radius = 6, withEnergy = starDetection)
                stars = field.stars
                energy = field.energy
            }
            if (fieldSample) {
                val pw = 256.coerceAtMost(w)
                val ph = (pw * h / w).coerceAtLeast(1)
                val pixels = IntArray(pw * ph) { i -> px((i % pw) * w / pw, (i / pw) * h / ph) }
                com.astra.app.field.FieldPreview.submit(stars, w, h, pixels, pw, ph)
            }
            frameCounter++
            analysis.value = Analysis(
                histogram = hist,
                clipHigh = hi.toFloat() / n,
                clipLow = lo.toFloat() / n,
                mean = sum.toFloat() / n / 255f,
                sharpness = sharp,
                peak = peak,
                gridW = gw,
                gridH = gh,
                stars = stars,
                energy = energy,
                frameId = frameCounter,
                frameW = w,
                frameH = h,
            )
        } catch (e: Exception) {
            // stream closed while analysing: ignore
        } finally {
            img.close()
        }
    }
}
