package com.astra.app

import android.app.Application
import android.hardware.camera2.CameraMetadata
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.astra.app.camera.Advisor
import com.astra.app.camera.Analysis
import com.astra.app.camera.CameraEngine
import com.astra.app.camera.CaptureDelay
import com.astra.app.camera.CaptureFormat
import com.astra.app.camera.CapabilityProbe
import com.astra.app.camera.FrameReport
import com.astra.app.camera.ManualSettings
import com.astra.app.device.DeviceProfiles
import com.astra.app.device.ExperimentLog
import com.astra.app.device.RunLog
import com.astra.app.device.readDeviceInfo
import com.astra.app.session.SessionHub
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class Mode { SHOOT, FOCUS, CHECK }

data class FocusUi(
    val stars: Int = 0,
    val hfrPx: Float? = null,
    /** Current star sharpness relative to the best seen since the last reset (0..1). */
    val quality: Float = 0f,
    val bestDiopters: Float? = null,
    val history: List<Float> = emptyList(),
    val sweeping: Boolean = false,
    val message: String? = null,
)

data class CheckUi(
    val running: Boolean = false,
    val progress: String? = null,
    val lines: List<String> = emptyList(),
    val recExposureNs: Long? = null,
    val recIso: Int? = null,
)

private class FocusSample(val d: Float, val hfr: Float?, val sharp: Float, val stars: Int)

class CameraViewModel(app: Application) : AndroidViewModel(app) {
    val engine: CameraEngine

    private val _settings: MutableStateFlow<ManualSettings>
    val settings: StateFlow<ManualSettings>

    private val _mode = MutableStateFlow(Mode.SHOOT)
    val mode: StateFlow<Mode> = _mode.asStateFlow()
    private val _locked = MutableStateFlow(false)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()
    private val _format = MutableStateFlow(CaptureFormat.RAW)
    val format: StateFlow<CaptureFormat> = _format.asStateFlow()
    private val _focus = MutableStateFlow(FocusUi())
    val focus: StateFlow<FocusUi> = _focus.asStateFlow()
    private val _check = MutableStateFlow(CheckUi())
    val check: StateFlow<CheckUi> = _check.asStateFlow()

    private var showStars = false
    private var zoomBeforeFocus = 1f
    // best score per metric: [0] = star HFR (1/HFR), [1] = image sharpness fallback
    private val bestScore = FloatArray(2)
    private val bestDiop = FloatArray(2)
    private val history = ArrayDeque<Float>()
    private var sweepJob: Job? = null
    private var checkJob: Job? = null
    private var countdownJob: Job? = null
    private val _shootCountdown = MutableStateFlow(0)
    val shootCountdown: StateFlow<Int> = _shootCountdown.asStateFlow()

    init {
        val mainId = DeviceProfiles.selectMainCamera(CapabilityProbe(app).probeAll())?.cameraId ?: "0"
        engine = CameraEngine(app, mainId)
        SessionHub.previewEngine = engine
        val lim = engine.limits
        _settings = MutableStateFlow(
            ManualSettings(
                autoExposure = !lim.manualSensor && lim.autoExposure,
                exposureNs = 8_000_000_000L.coerceIn(lim.exposureMinNs, lim.exposureMaxNs),
                iso = 800.coerceIn(lim.isoMin, lim.isoMax),
                awbMode = if (CameraMetadata.CONTROL_AWB_MODE_AUTO in lim.awbModes)
                    CameraMetadata.CONTROL_AWB_MODE_AUTO else lim.awbModes.first(),
            )
        )
        settings = _settings.asStateFlow()
        engine.update(_settings.value)
        viewModelScope.launch { engine.analysis.collect { onAnalysis(it) } }
    }

    /** Changes are ignored while controls are locked, unless an automatic routine forces them. */
    fun update(force: Boolean = false, change: (ManualSettings) -> ManualSettings) {
        if (_locked.value && !force) return
        val current = _settings.value
        val requested = change(current)
        val next = if (current.focusLocked) requested.copy(focusDiopters = current.focusDiopters) else requested
        _settings.value = next
        engine.update(next)
    }

    fun toggleLock() { _locked.value = !_locked.value }

    fun setStarOverlay(on: Boolean) {
        showStars = on
        engine.setStarDetection(on || _mode.value == Mode.FOCUS)
    }

    fun cycleFormat() {
        if (!engine.state.value.jpegSupported) { _format.value = CaptureFormat.RAW; return }
        _format.value = when (_format.value) {
            CaptureFormat.RAW -> CaptureFormat.RAW_JPEG
            CaptureFormat.RAW_JPEG -> CaptureFormat.JPEG
            CaptureFormat.JPEG -> CaptureFormat.RAW
        }
    }

    fun capture() {
        val f = if (engine.state.value.jpegSupported) _format.value else CaptureFormat.RAW
        engine.captureUser(f)
    }

    fun startTimedCapture() {
        if (countdownJob?.isActive == true || !engine.state.value.ready || engine.state.value.capturing) return
        val deadline = SystemClock.elapsedRealtime() + CaptureDelay.DURATION_MS
        _shootCountdown.value = CaptureDelay.secondsRemaining(deadline, SystemClock.elapsedRealtime())
        countdownJob = viewModelScope.launch {
            while (true) {
                val remaining = CaptureDelay.secondsRemaining(deadline, SystemClock.elapsedRealtime())
                _shootCountdown.value = remaining
                if (remaining == 0) break
                delay(100)
            }
            countdownJob = null
            if (engine.state.value.ready && !engine.state.value.capturing) capture()
        }
    }

    fun cancelShootCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        _shootCountdown.value = 0
    }

    fun setMode(m: Mode) {
        val old = _mode.value
        if (m == old) return
        cancelShootCountdown()
        if (old == Mode.FOCUS) {
            sweepJob?.cancel()
            update(force = true) { it.copy(zoom = zoomBeforeFocus) }
        }
        if (m == Mode.FOCUS) {
            zoomBeforeFocus = _settings.value.zoom
            val z = minOf(3f, engine.limits.zoomMax)
            update(force = true) { it.copy(zoom = z) }
            resetPeak()
            _focus.update { it.copy(message = null) }
        }
        _mode.value = m
        engine.note("mode $m")
        engine.setStarDetection(showStars || m == Mode.FOCUS)
    }

    // ------------------------------------------------------------------ Star Focus Assistant

    fun resetPeak() {
        bestScore.fill(0f)
        history.clear()
        _focus.update { it.copy(quality = 0f, bestDiopters = null, history = emptyList()) }
    }

    fun setInfinity() {
        update(force = true) { it.copy(focusDiopters = 0f) }
        resetPeak()
    }

    /** Median HFR (analysis pixels) of the brightest unsaturated sources, or null if there are fewer than 3. */
    private fun starHfr(a: Analysis): Float? {
        val usable = a.stars.filter { !it.saturated }.sortedByDescending { it.peak }.take(8)
        return if (usable.size >= 3) usable.map { it.hfr }.sorted()[usable.size / 2] else null
    }

    private fun onAnalysis(a: Analysis?) {
        if (a == null || _mode.value != Mode.FOCUS) return
        val st = _settings.value
        val hfr = starHfr(a)
        val k = if (hfr != null) 0 else 1
        val score = if (hfr != null) 1f / hfr else a.sharpness
        if (score > bestScore[k]) {
            bestScore[k] = score
            bestDiop[k] = st.focusDiopters
        }
        val q = if (bestScore[k] > 0f) (score / bestScore[k]).coerceIn(0f, 1f) else 0f
        history.addLast(q)
        while (history.size > 60) history.removeFirst()
        val scale = engine.sensorPxPerAnalysisPx(st.zoom)
        _focus.update {
            it.copy(
                stars = a.stars.size,
                hfrPx = hfr?.times(scale),
                quality = q,
                bestDiopters = if (bestScore[k] > 0f) bestDiop[k] else null,
                history = history.toList(),
            )
        }
    }

    private suspend fun nextFrame(minId: Long, timeoutMs: Long): Analysis? =
        withTimeoutOrNull(timeoutMs) { engine.analysis.filterNotNull().first { it.frameId >= minId } }

    private suspend fun sampleAt(d: Float, log: RunLog, phase: String): FocusSample? {
        update(force = true) { it.copy(focusDiopters = d) }
        val start = engine.frameCounter
        val settled = nextFrame(start + 3, 8_000)
        if (settled == null) {
            log.log("%s d=%.3f D: no analysis frame within 8 s".format(phase, d))
            return null
        }
        val second = nextFrame(settled.frameId + 2, 5_000) ?: settled
        val h1 = starHfr(settled)
        val h2 = starHfr(second)
        val hfr = when { h1 != null && h2 != null -> (h1 + h2) / 2f; else -> h1 ?: h2 }
        val sample = FocusSample(d, hfr, (settled.sharpness + second.sharpness) / 2f, maxOf(settled.stars.size, second.stars.size))
        log.log("%s d=%.3f D hfr=%s sharp=%.1f sources=%d".format(phase, d, hfr?.let { "%.2f".format(it) } ?: "-", sample.sharp, sample.stars))
        return sample
    }

    fun startStarFocus() {
        if (SessionHub.running || !engine.limits.manualFocus) return
        setMode(Mode.FOCUS)
        viewModelScope.launch {
            delay(1000)
            autoFocusSweep(requireStars = true)
        }
    }

    /** Coarse sweep over the usable focus range, then a fine sweep around the best position. */
    fun autoFocusSweep(requireStars: Boolean = false) {
        if (_settings.value.focusLocked || !engine.limits.manualFocus) return
        if (sweepJob?.isActive == true || _mode.value != Mode.FOCUS) return
        sweepJob = viewModelScope.launch {
            val app = getApplication<Application>()
            val log = ExperimentLog.begin(app, "focus_sweep")
            val st0 = _settings.value
            log.log("Settings: shutter %.3f s, ISO %d, zoom %.1fx, start focus %.3f D".format(st0.exposureNs / 1e9, st0.iso, st0.zoom, st0.focusDiopters))
            log.log("Preview params: ${engine.previewParams(st0)}")
            log.log("Device: ${readDeviceInfo(app)}")
            var outcome = "UNKNOWN"
            _focus.update { it.copy(sweeping = true, message = "Sweeping focus. Keep the phone still.") }
            try {
                val maxD = minOf(engine.limits.minFocusDiopters, 1.0f)
                if (maxD <= 0f) {
                    outcome = "Fixed-focus lens"
                    _focus.update { it.copy(message = "Fixed-focus lens: nothing to sweep.") }
                    return@launch
                }
                val coarse = ArrayList<FocusSample>()
                for (i in 0..10) {
                    _focus.update { it.copy(message = "Coarse sweep ${i + 1}/11") }
                    sampleAt(maxD * i / 10f, log, "coarse")?.let { coarse.add(it) }
                }
                if (coarse.size < 4) {
                    update(force = true) { it.copy(focusDiopters = st0.focusDiopters) }
                    outcome = "FAILED: too few frames (${coarse.size})"
                    _focus.update { it.copy(message = "Sweep failed: the camera returned too few frames.") }
                    return@launch
                }
                val useStars = coarse.count { it.hfr != null } * 10 >= coarse.size * 7
                if (requireStars && !useStars) {
                    update(force = true) { it.copy(focusDiopters = st0.focusDiopters) }
                    outcome = "No reliable star measurements"
                    _focus.update { it.copy(message = "Too few usable stars. Original focus restored.") }
                    return@launch
                }
                log.log("Metric: ${if (useStars) "star HFR" else "image sharpness"} (HFR available in ${coarse.count { it.hfr != null }}/${coarse.size} coarse samples)")
                fun value(s: FocusSample): Float = if (useStars) (s.hfr?.let { 1f / it } ?: 0f) else s.sharp
                val c0 = coarse.maxByOrNull { value(it) }!!
                log.log("Coarse best: %.3f D".format(c0.d))
                val step = maxD / 10f
                val all = ArrayList<FocusSample>(coarse)
                for (i in 0..8) {
                    _focus.update { it.copy(message = "Fine sweep ${i + 1}/9") }
                    val d = (c0.d - step + step * 2f * i / 8f).coerceIn(0f, maxD)
                    sampleAt(d, log, "fine")?.let { all.add(it) }
                }
                val best = all.maxByOrNull { value(it) }!!
                val sortedVals = all.map { value(it) }.sorted()
                val median = sortedVals[sortedVals.size / 2]
                val contrast = if (median > 0f) value(best) / median else 0f
                if (requireStars && contrast < 1.2f) {
                    update(force = true) { it.copy(focusDiopters = st0.focusDiopters) }
                    outcome = "Weak star focus peak"
                    _focus.update { it.copy(message = "Weak star focus peak. Original focus restored.") }
                    return@launch
                }
                update(force = true) { it.copy(focusDiopters = best.d) }
                resetPeak()
                val noStars = !useStars
                val msg = when {
                    noStars -> "Too few unsaturated stars for HFR, used image sharpness: best %.3f D (contrast %.1fx). Aim at bright stars for a reliable result.".format(best.d, contrast)
                    contrast < 1.2f -> "Best focus %.3f D, but the peak is weak. Repeat on a brighter star.".format(best.d)
                    else -> "Best focus %.3f D (%s). Peak %.1fx the median.".format(best.d, if (useStars) "star HFR" else "sharpness", contrast)
                }
                outcome = "OK: $msg"
                _focus.update { it.copy(message = msg) }
            } catch (e: Exception) {
                log.log(e.stackTraceToString())
                outcome = "ERROR: ${e.message}"
                if (e is CancellationException) throw e
                _focus.update { it.copy(message = "Sweep error: ${e.message}") }
            } finally {
                log.finish(outcome)
                _focus.update { it.copy(sweeping = false) }
            }
        }
    }

    // ------------------------------------------------------------------ Exposure Validator

    private fun describe(r: FrameReport): String {
        val s = r.stats
        return "req %.2f s ISO %d | HAL %s s ISO %s | wall %d ms | bg %.1f DN, noise %.2f, clip %.3f%% | stars %d (sat %d), hfr %s, round %s, trail %s | file %s".format(
            r.requestedExposureNs / 1e9, r.requestedIso,
            r.actualExposureNs?.let { "%.3f".format(it / 1e9) } ?: "?", r.actualIso?.toString() ?: "?",
            r.wallMs, s.bgDn, s.noiseDn, s.clipFrac * 100f, s.starCount, s.satStars,
            s.hfrPx?.let { "%.2f".format(it) } ?: "-", s.roundness?.let { "%.2f".format(it) } ?: "-",
            s.trailPx?.let { "%.2f".format(it) } ?: "-", r.savedAs ?: "-",
        )
    }

    fun runExposureCheck() {
        if (!engine.limits.manualSensor) {
            _check.value = CheckUi(lines = listOf("Exposure validation requires manual sensor control."))
            return
        }
        if (checkJob?.isActive == true) return
        checkJob = viewModelScope.launch {
            val app = getApplication<Application>()
            val log = ExperimentLog.begin(app, "check_frame")
            val st = _settings.value.copy(autoExposure = false, exposureLocked = false)
            log.log("Settings: shutter %.3f s, ISO %d, focus %.3f D".format(st.exposureNs / 1e9, st.iso, st.focusDiopters))
            log.log("Device before: ${readDeviceInfo(app)}")
            _check.value = CheckUi(running = true, progress = "Capturing test frame (about ${st.exposureNs / 1_000_000_000L + 2} s)")
            var outcome = "UNKNOWN"
            try {
                val rep = engine.captureAnalyzed(st, saveDng = true, label = "Check frame. Keep the phone still.")
                log.log("Frame: ${describe(rep)}")
                val res = Advisor.exposureCheck(rep, st, engine.limits, engine.optics, engine.rawRange)
                res.lines.forEach { log.log("Advisor: $it") }
                val lines = res.lines + (rep.savedAs?.let { listOf("Saved: $it") } ?: emptyList())
                _check.value = CheckUi(lines = lines, recExposureNs = res.recExposureNs, recIso = res.recIso)
                outcome = "OK"
            } catch (e: Exception) {
                log.log(e.stackTraceToString())
                outcome = "FAILED: ${e.message}"
                _check.value = CheckUi(lines = listOf("Check failed: ${e.message}"))
            } finally {
                log.log("Device after: ${readDeviceInfo(app)}")
                log.finish(outcome)
            }
        }
    }

    /** Captures 1..30 s frames of the same scene and tests that signal grows linearly with exposure. */
    fun runLinearityTest() {
        if (!engine.limits.manualSensor) {
            _check.value = CheckUi(lines = listOf("Linearity testing requires manual sensor control."))
            return
        }
        if (checkJob?.isActive == true) return
        checkJob = viewModelScope.launch {
            val app = getApplication<Application>()
            val log = ExperimentLog.begin(app, "linearity")
            val lim = engine.limits
            val base = _settings.value.copy(autoExposure = false, exposureLocked = false)
            log.log("Base settings: ISO ${base.iso}, focus %.3f D, raw range %.0f DN".format(base.focusDiopters, engine.rawRange))
            log.log("Device before: ${readDeviceInfo(app)}")
            var outcome = "UNKNOWN"
            try {
                _check.value = CheckUi(running = true, progress = "Pre-frame")
                val oneS = 1_000_000_000L.coerceIn(lim.exposureMinNs, lim.exposureMaxNs)
                val pre = engine.captureAnalyzed(base.copy(exposureNs = oneS), false, "Linearity pre-frame")
                log.log("Pre-frame: ${describe(pre)}")
                val times = listOf(1L, 2L, 4L, 8L, 16L, 30L).map { it * 1_000_000_000L }.filter { it <= lim.exposureMaxNs }
                val sig1 = pre.stats.bgDn
                var iso = base.iso
                if (sig1 > 0.5f) {
                    // keep the longest frame near 60% of the range so nothing saturates
                    val tMax = times.last() / 1e9f
                    val fit = (base.iso * 0.6f * engine.rawRange * (oneS / 1e9f) / (tMax * sig1)).toInt()
                    iso = minOf(base.iso, fit).coerceAtLeast(lim.isoMin)
                }
                log.log("Test ISO chosen: $iso (user ISO ${base.iso})")
                val frames = ArrayList<FrameReport>()
                for ((i, t) in times.withIndex()) {
                    _check.value = CheckUi(running = true, progress = "Frame ${i + 1}/${times.size}: ${t / 1_000_000_000L} s at ISO $iso")
                    val f = engine.captureAnalyzed(base.copy(exposureNs = t, iso = iso), false, "Linearity ${t / 1_000_000_000L} s")
                    log.log("Frame ${i + 1}: ${describe(f)}")
                    frames.add(f)
                }
                val res = Advisor.linearity(frames, iso, engine.rawRange)
                res.lines.forEach { log.log("Advisor: $it") }
                _check.value = CheckUi(lines = res.lines)
                outcome = "OK"
            } catch (e: Exception) {
                log.log(e.stackTraceToString())
                outcome = "FAILED: ${e.message}"
                _check.value = CheckUi(lines = listOf("Linearity test failed: ${e.message}"))
            } finally {
                log.log("Device after: ${readDeviceInfo(app)}")
                log.finish(outcome)
            }
        }
    }

    fun applyRecommendation() {
        val c = _check.value
        if (!engine.limits.manualSensor) return
        update(force = true) { it.copy(autoExposure = false, exposureLocked = false, exposureNs = c.recExposureNs ?: it.exposureNs, iso = c.recIso ?: it.iso) }
    }

    override fun onCleared() {
        sweepJob?.cancel()
        checkJob?.cancel()
        engine.stop()
        if (SessionHub.previewEngine === engine) SessionHub.previewEngine = null
    }
}
