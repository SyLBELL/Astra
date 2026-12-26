package com.astra.app.session

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.PowerManager
import com.astra.app.astro.Astro
import com.astra.app.camera.CameraEngine
import com.astra.app.camera.CaptureDelay
import com.astra.app.camera.ManualSettings
import com.astra.app.camera.SessionFrame
import com.astra.app.data.AstraDb
import com.astra.app.data.AstraJson
import com.astra.app.data.AstraPrefs
import com.astra.app.data.FrameEntity
import com.astra.app.data.SessionEntity
import com.astra.app.data.TaskEntity
import com.astra.app.astro.SkyQuality
import com.astra.app.device.ExperimentLog
import com.astra.app.device.RunLog
import com.astra.app.device.readDeviceInfo
import com.astra.app.field.CaptureQualityGuard
import com.astra.app.field.FieldSettings
import com.astra.app.field.QualityEvents
import com.astra.app.process.ProcessScheduler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.decodeFromString
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class StopSession(val reason: String, val state: String) : Exception(reason)

data class RunnerUi(
    val sessionId: Long = 0,
    val serviceActive: Boolean = false,
    val shooting: Boolean = false,
    val name: String = "",
    val state: String = "IDLE",             // IDLE | RUNNING | PAUSED | DONE | CANCELED | FAILED | STOPPED
    val taskTitle: String = "",
    val taskIndex: Int = 0,
    val taskCount: Int = 0,
    val framesDone: Int = 0,
    val framesPlanned: Int = 0,
    val nextAtMs: Long = 0,
    val waitStartAtMs: Long = 0,
    val taskEndAtMs: Long = 0,
    val captureStartAtMs: Long = 0,
    val captureEndAtMs: Long = 0,
    val previewUnavailable: Boolean = false,
    val status: String = "",
    val warning: String = "",
    val freeGb: Float = 0f,
    val batteryPct: Int = 0,
    val tempC: Float = 0f,
    val thermal: Int = 0,
    val exposureNs: Long = 0,
    val iso: Int = 0,
    val level: Float = 0f,
    val lastFrame: String = "",
    val log: List<String> = emptyList(),
)

/** UI-facing state of the session that is running in the foreground service. */
object SessionHub {
    val ui = MutableStateFlow(RunnerUi())
    val sessionEngine = MutableStateFlow<CameraEngine?>(null)
    @Volatile var previewEngine: CameraEngine? = null
    @Volatile var runner: SessionRunner? = null
    @Volatile var alert: ((String, String) -> Unit)? = null
    val running: Boolean get() = runner != null
}

/**
 * Executes the tasks of a session in order: waits for each start time, captures frames headlessly, keeps the DB
 * up to date, and obeys the resource guard. Everything is persisted per frame, so an interrupted session resumes
 * where it stopped.
 */
class SessionRunner(private val app: Context, private val sessionId: Long) {
    private val db = AstraDb.get(app)
    private val guard = ResourceGuard(app)
    private var engine: CameraEngine? = null
    private val previewLock = Any()
    private var previewTexture: SurfaceTexture? = null
    @Volatile private var focusOverride: Float? = null
    @Volatile private var focusEditable = false
    @Volatile var pauseReq = false
    @Volatile var cancelReq = false
    private var guardPaused = false
    private var session: SessionEntity? = null
    private var meta = SessionMeta()
    private var runLog: RunLog? = null
    private var consecutiveErrors = 0
    private var overexposed = 0
    private var wake: PowerManager.WakeLock? = null
    private var lastBeat = 0L

    private fun eng(): CameraEngine = engine ?: throw StopSession("camera not running", "FAILED")

    fun setFocus(diopters: Float) {
        if (!focusEditable) return
        focusOverride = diopters
        synchronized(previewLock) { engine?.updateFocus(diopters) }
    }

    fun requestCancel() {
        cancelReq = true
        synchronized(previewLock) { engine?.cancelSessionCapture() }
    }

    fun attachPreview(texture: SurfaceTexture) = synchronized(previewLock) {
        previewTexture = texture
        ui { it.copy(previewUnavailable = false) }
        engine?.attachPreview(texture)
        Unit
    }

    fun detachPreview(texture: SurfaceTexture) = synchronized(previewLock) {
        if (previewTexture === texture) {
            previewTexture = null
            engine?.detachPreview(texture)
        }
        Unit
    }
    private fun now() = System.currentTimeMillis()

    private fun ui(change: (RunnerUi) -> RunnerUi) { SessionHub.ui.update(change) }
    private fun log(msg: String) {
        runLog?.log(msg)
        ui { it.copy(log = (it.log + "${Astro.fmt(now())} $msg").takeLast(60)) }
    }
    private fun alertUser(title: String, text: String) { SessionHub.alert?.invoke(title, text) }

    private suspend fun setState(state: String, message: String = "") {
        val s = session ?: return
        session = s.copy(state = state, updatedMs = now(), message = message)
        db.sessions().update(session!!)
        ui { it.copy(state = state, warning = if (state == "PAUSED") message else "") }
    }

    private fun updateResources(s: ResourceSnapshot) =
        ui { it.copy(freeGb = s.freeBytes / 1e9f, batteryPct = s.batteryPct, tempC = s.batteryTempC, thermal = s.thermal) }

    /** Called before every frame and while waiting: handles cancel, user pause and the safety guard. */
    private suspend fun checkpoint(bytesNeeded: Long = 0) {
        while (true) {
            if (cancelReq) throw StopSession("Canceled by user", "CANCELED")
            val snap = guard.snapshot()
            updateResources(snap)
            when (val v = guard.evaluate(snap, bytesNeeded)) {
                is Verdict.Stop -> throw StopSession(v.reason, "STOPPED")
                is Verdict.Pause -> if (!guardPaused) { guardPaused = true; log("Paused: ${v.reason}"); setState("PAUSED", v.reason) }
                else -> {}
            }
            if (guardPaused && guard.canResume(snap)) { guardPaused = false; log("Resumed after cooling") }
            if (pauseReq && session?.state != "PAUSED") setState("PAUSED", "Paused by user")
            if (pauseReq || guardPaused) { delay(1000); continue }
            if (session?.state == "PAUSED") setState("RUNNING")
            if (now() - lastBeat > 30_000L) { lastBeat = now(); session = session?.copy(updatedMs = now())?.also { db.sessions().update(it) } }
            return
        }
    }

    private suspend fun waitUntil(ms: Long, label: String) {
        ui { it.copy(nextAtMs = ms, waitStartAtMs = now(), status = label) }
        while (now() < ms) {
            checkpoint()
            delay(min(1000L, max(50L, ms - now())))
        }
        ui { it.copy(nextAtMs = 0, waitStartAtMs = 0) }
    }

    // ------------------------------------------------------------------------------------------ main

    suspend fun run(): String {
        val s0 = db.sessions().get(sessionId) ?: run {
            AstraPrefs.activeSessionId = 0L
            return "FAILED"
        }
        if (s0.state == "DONE" || s0.state == "CANCELED") {
            AstraPrefs.activeSessionId = 0L
            return s0.state
        }
        val wasRunning = s0.state == "RUNNING"
        AstraPrefs.activeSessionId = sessionId
        session = s0
        meta = try { AstraJson.decodeFromString<SessionMeta>(s0.metaJson) } catch (e: Exception) { SessionMeta() }
        runLog = ExperimentLog.begin(app, "session")
        runLog?.log("Session ${s0.name} (${s0.kind}) id=$sessionId, folder ${s0.folder}")
        if (wasRunning) runLog?.log("Resuming interrupted session '${s0.name}' after process stop")
        runLog?.log("Device: ${readDeviceInfo(app)}")
        wake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ASTRA:session")
            .apply { setReferenceCounted(false); acquire(12 * 3600_000L) }
        val tasks = db.tasks().forSession(sessionId)
        ui { RunnerUi(sessionId = sessionId, serviceActive = true, name = s0.name, state = "RUNNING", taskCount = tasks.size) }
        setState("RUNNING")
        var finalState = "DONE"
        var finalMsg = ""
        try {
            val e = CameraEngine(app, meta.cameraId)
            e.previewConfigured = { available ->
                synchronized(previewLock) {
                    if (previewTexture != null) ui { it.copy(previewUnavailable = !available) }
                }
            }
            synchronized(previewLock) {
                engine = e
                SessionHub.sessionEngine.value = e
                e.startHeadless()
                previewTexture?.let(e::attachPreview)
            }
            if (!e.awaitReady(20_000)) throw StopSession("Camera not available: ${e.state.value.error ?: "timeout"}. Open ASTRA and press Resume.", "PAUSED")
            log("Camera ready. JPEG stream: ${e.state.value.jpegSupported}")
            delay(1500) // warm-up of the pipeline
            var startDelayPending = tasks.none { it.framesDone > 0 }
            for ((i, t0) in tasks.withIndex()) {
                var t = t0
                focusEditable = t.kind == "LIGHTS" || t.kind == "TIMELAPSE"
                ui { it.copy(taskIndex = i + 1, taskTitle = t.title, framesDone = t.framesDone, framesPlanned = t.framesPlanned, taskEndAtMs = t.endMs) }
                if (SessionRecovery.shouldSkipTaskOnResume(t.enabled, t.state, t.kind, t.endMs, now())) {
                    if (t.enabled && t.state != "DONE" && t.state != "SKIPPED") {
                        t = t.copy(state = "SKIPPED", message = "its time window had already passed"); db.tasks().update(t)
                        log("Skipped '${t.title}': window passed")
                    }
                    continue
                }
                if (t.startMs > now()) waitUntil(t.startMs, "Waiting for ${Astro.fmt(t.startMs)}: ${t.title}")
                if (startDelayPending) {
                    startDelayPending = false
                    waitUntil(now() + CaptureDelay.DURATION_MS, "Starting session after 10 s delay")
                }
                t = t.copy(state = "RUNNING"); db.tasks().update(t)
                log("Task started: ${t.title}")
                ui { it.copy(shooting = t.kind in setOf("LIGHTS", "TIMELAPSE", "CALIB")) }
                try {
                    t = when (t.kind) {
                        "LIGHTS" -> runLights(t)
                        "CALIB" -> runCalib(t)
                        "TIMELAPSE" -> runTimelapse(t)
                        "MONITOR" -> runMonitor(t)
                        else -> t
                    }
                    if (t.state != "SKIPPED") t = t.copy(state = "DONE")
                    db.tasks().update(t)
                    log("Task finished: ${t.title} (${t.framesDone} frames)")
                } catch (ex: StopSession) {
                    db.tasks().update(t.copy(state = if (ex.state == "FAILED") "FAILED" else "PLANNED", message = ex.reason))
                    throw ex
                } finally {
                    ui { it.copy(shooting = false) }
                }
            }
        } catch (ex: StopSession) {
            finalState = ex.state; finalMsg = ex.reason
            log("Session ended early: ${ex.reason}")
        } catch (ex: CancellationException) {
            finalState = "PAUSED"; finalMsg = "Service stopped"
            log("Service stopped")
            throw ex
        } catch (ex: Exception) {
            finalState = "FAILED"; finalMsg = ex.message ?: "error"
            runLog?.log(ex.stackTraceToString())
        } finally {
            AstraPrefs.activeSessionId = 0L
            withContext(NonCancellable) {
                synchronized(previewLock) {
                    runCatching { engine?.stop() }
                    engine = null
                    SessionHub.sessionEngine.value = null
                    previewTexture = null
                }
                runCatching { wake?.release() }
                val fs = finalState
                setState(fs, finalMsg)
                ui { it.copy(state = fs, status = if (finalMsg.isEmpty()) "Finished" else finalMsg, nextAtMs = 0) }
                runLog?.finish("$fs $finalMsg")
            }
        }
        if (finalState == "DONE" && (meta.autoProcess || AstraPrefs.autoProcess)) {
            runCatching { ProcessScheduler.enqueueAuto(app, sessionId) }
        }
        return finalState
    }

    // ------------------------------------------------------------------------------------------ capture helper

    private suspend fun shoot(
        st: ManualSettings, raw: Boolean, jpeg: Boolean, base: String, analyzeRaw: Boolean, luma: Boolean, label: String, save: Boolean = true,
    ): SessionFrame {
        var attempt = 0
        while (true) {
            checkpoint()
            val e = eng()
            if (!e.awaitReady(20_000)) throw StopSession("Camera did not become ready: ${e.state.value.error ?: "timeout"}", "FAILED")
            if (jpeg && !e.state.value.jpegSupported) throw StopSession("JPEG capture is unavailable with this camera configuration", "FAILED")
            val wantJpeg = jpeg
            try {
                val effective = if (focusEditable) st.copy(focusDiopters = focusOverride ?: st.focusDiopters) else st
                e.update(effective)
                val startedAt = now()
                ui { it.copy(captureStartAtMs = startedAt, captureEndAtMs = startedAt + (effective.exposureNs / 1_000_000L).coerceAtLeast(1L), status = label, exposureNs = effective.exposureNs, iso = effective.iso) }
                val f = e.captureSession(effective, raw, wantJpeg, if (save) session?.folder else null, base, analyzeRaw, luma, label)
                ui { it.copy(captureStartAtMs = 0, captureEndAtMs = 0) }
                consecutiveErrors = 0
                return f
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: StopSession) {
                throw ex
            } catch (ex: Exception) {
                if (cancelReq) throw StopSession("Canceled by user", "CANCELED")
                consecutiveErrors++
                ui { it.copy(captureStartAtMs = 0, captureEndAtMs = 0) }
                log("Capture error ($consecutiveErrors): ${ex.message}")
                if (consecutiveErrors >= 5) throw StopSession("Capture errors persist: ${ex.message}", "FAILED")
                attempt++
                if (attempt >= 2) {
                    e.restartHeadless()
                    if (!e.awaitReady(20_000)) throw StopSession("Camera did not come back after a restart", "FAILED")
                }
                delay(2000)
            }
        }
    }

    private suspend fun record(t: TaskEntity, idx: Int, kind: String, f: SessionFrame, exposureNs: Long, iso: Int) {
        val e = eng()
        val level = f.rawStats?.let { it.bgDn / e.rawRange } ?: f.luma?.level ?: 0f
        db.frames().insert(
            FrameEntity(
                sessionId = sessionId, taskId = t.id, idx = idx, kind = kind, rawPath = f.rawPath, jpegPath = f.jpegPath,
                exposureNs = f.actualExposureNs ?: exposureNs, iso = f.actualIso ?: iso, tsMs = now(), level = level,
                stars = f.rawStats?.starCount ?: 0, hfr = f.rawStats?.hfrPx ?: 0f, clip = f.rawStats?.clipFrac ?: f.luma?.clipFrac ?: 0f,
                rawBytes = f.rawBytes,
            )
        )
        ui { it.copy(level = level, lastFrame = (f.rawPath ?: f.jpegPath ?: "").substringAfterLast('/'), exposureNs = exposureNs, iso = iso) }
    }

    private fun inspectQuality(guard: CaptureQualityGuard, frame: SessionFrame) {
        if (!FieldSettings.guardEnabled()) return
        val sample = CaptureQualityGuard.sample(frame.rawStats, frame.luma, eng().rawRange) ?: return
        val alert = guard.inspect(sample) ?: return
        val message = "Capture guard: ${alert.reason}"
        log(message)
        QualityEvents.add(app, sessionId, message)
        ui { it.copy(warning = message) }
        if (FieldSettings.pauseEnabled()) pauseReq = true
    }

    private fun framesPlanned(total: Int, startMs: Long, endMs: Long, intervalMs: Long): Int =
        if (total > 0) total else if (endMs > startMs && intervalMs > 0) ((endMs - max(startMs, now())) / intervalMs).toInt().coerceAtLeast(0) else 0

    // ------------------------------------------------------------------------------------------ lights

    private suspend fun runLights(t0: TaskEntity): TaskEntity {
        var t = t0
        val p = AstraJson.decodeFromString<LightsParams>(t.paramsJson)
        val qualityGuard = CaptureQualityGuard()
        val wantRaw = p.format != "JPEG"
        val wantJpeg = p.format != "RAW"
        var exp = p.exposureNs
        var iso = p.iso
        val sky = if (p.adaptive) SkyController(p.skyTarget.toDouble(), p.exposureNs, p.expMinNs, p.expMaxNs, p.isoMin, p.isoMax) else null
        val planned = framesPlanned(p.frames, t.startMs, t.endMs, p.intervalMs)
        val recorded = db.frames().countTask(t.id)
        val lastAny = db.frames().lastForTask(t.id)
        var i = SessionRecovery.reconcileFramesDone(t.framesDone, recorded, lastAny?.idx)
        if (i > 0) {
            if (p.adaptive) {
                val lastMain = db.frames().lastForTaskByKind(t.id, p.kindCode) ?: lastAny
                val restored = SessionRecovery.restoreAdaptiveSettings(p.exposureNs, p.iso, p.expMinNs, p.expMaxNs, p.isoMin, p.isoMax, lastMain?.exposureNs, lastMain?.iso)
                exp = restored.first; iso = restored.second
            }
            log("Resumed '${t.title}' at frame $i (%.1f s, ISO $iso)".format(exp / 1e9))
        }
        t = t.copy(framesDone = i, framesPlanned = planned)
        db.tasks().update(t)
        fun estimatedEnd(): Long = if (t.endMs > 0) t.endMs else if (planned > 0) {
            now() + (planned - i).coerceAtLeast(0).toLong() * max(p.intervalMs, exp / 1_000_000L + 200L)
        } else 0L
        ui { it.copy(framesDone = i, framesPlanned = planned, taskEndAtMs = estimatedEnd()) }
        val perFrame = (if (wantRaw) com.astra.app.session.StorageEstimate.rawBytes(meta.rawW, meta.rawH) else 0L) +
            (if (wantJpeg) com.astra.app.session.StorageEstimate.JPEG_BYTES else 0L)
        var nextAt = now()
        while (true) {
            if (t.endMs > 0 && now() >= t.endMs) break
            if (p.frames > 0 && i >= p.frames) break
            val brackets = if (p.bracketEv.isEmpty()) listOf(0f) else p.bracketEv
            var lastStats: SessionFrame? = null
            for (ev in brackets) {
                checkpoint(perFrame)
                val e = (exp * 2.0.pow(ev.toDouble())).toLong().coerceIn(p.expMinNs.coerceAtMost(exp), max(p.expMaxNs, exp))
                val st = ManualSettings(e, iso, p.focusDiopters, 1, 1f)
                val code = if (ev == 0f) p.kindCode else "X"
                val guardOn = FieldSettings.guardEnabled()
                val analyze = guardOn || sky != null || (p.analyzeEvery > 0 && i % p.analyzeEvery == 0)
                val f = shoot(st, wantRaw, wantJpeg, "%s_%04d%s".format(code, i + 1, if (ev == 0f) "" else "_ev%+.0f".format(ev)),
                    analyze && wantRaw, guardOn && !wantRaw, "Frame ${i + 1}")
                record(t, i, code, f, e, iso)
                if (ev == 0f) inspectQuality(qualityGuard, f)
                if (ev == 0f) lastStats = f
                i++
                t = t.copy(framesDone = i, framesPlanned = planned)
                ui { it.copy(framesDone = i, framesPlanned = planned, taskEndAtMs = estimatedEnd(), status = "Capturing ${t.title}") }
                db.tasks().update(t)
            }
            val rs = lastStats?.rawStats
            if (rs != null) {
                overexposed = if (rs.clipFrac > 0.05f) overexposed + 1 else 0
                if (overexposed >= 5) throw StopSession("Severe overexposure for 5 frames in a row (clipped %.0f%%)".format(rs.clipFrac * 100), "STOPPED")
                if (sky != null) {
                    val (ne, ni) = sky.next((rs.bgDn / eng().rawRange).toDouble(), rs.clipFrac.toDouble(), exp, iso)
                    if (ne != exp || ni != iso) log("Adaptive: %.1f s ISO %d -> %.1f s ISO %d (sky %.1f%%)".format(exp / 1e9, iso, ne / 1e9, ni, rs.bgDn / eng().rawRange * 100))
                    exp = ne; iso = ni
                }
            }
            nextAt = max(nextAt + p.intervalMs, now() + 200)
            if (t.endMs > 0 && nextAt >= t.endMs) break
            waitUntil(nextAt, "Next frame at ${Astro.fmt(nextAt)}")
        }
        return t.copy(framesDone = i, framesPlanned = planned)
    }

    // ------------------------------------------------------------------------------------------ calibration

    private suspend fun runCalib(t0: TaskEntity): TaskEntity {
        var t = t0
        val p = AstraJson.decodeFromString<CalibParams>(t.paramsJson)
        val code = when (p.kind) { "DARKS" -> "D"; "BIAS" -> "B"; else -> "F" }
        var exp = p.exposureNs
        val range = eng().rawRange
        val recorded = db.frames().countTask(t.id)
        val last = db.frames().lastForTask(t.id)
        var i = SessionRecovery.reconcileFramesDone(t.framesDone, recorded, last?.idx)
        t = t.copy(framesDone = i, framesPlanned = p.count)
        db.tasks().update(t)
        val deadline = now() + p.waitMinutes * 60_000L
        if (p.kind == "FLATS") {
            if (i > 0 && last != null && last.exposureNs > 0L) {
                exp = last.exposureNs.coerceIn(eng().limits.exposureMinNs, eng().limits.exposureMaxNs)
                log("Resumed '${t.title}' at frame $i (%.1f ms)".format(exp / 1e6))
            } else {
                // find an exposure that puts an evenly lit surface at about 45% of the range
                var ok = false
                for (tryNo in 0 until 10) {
                    val f = shoot(ManualSettings(exp, p.iso, p.focusDiopters, 1, 1f), true, false, "probe", true, false, "Flat metering", save = false)
                    val lvl = (f.rawStats?.bgDn ?: 0f) / range
                    log("Flat metering: %.1f ms -> level %.2f".format(exp / 1e6, lvl))
                    if (lvl in 0.30f..0.62f) { ok = true; break }
                    exp = (exp * (0.45f / max(lvl, 0.01f)).coerceIn(0.1f, 8f)).toLong().coerceIn(eng().limits.exposureMinNs, eng().limits.exposureMaxNs)
                    if (now() > deadline) break
                }
                if (!ok) {
                    log("Flats skipped: no evenly lit surface found")
                    return t.copy(state = "SKIPPED", message = "no even light source found")
                }
            }
        } else {
            alertUser("Cover the lens", "${t.title}: cover the camera lens completely now.")
            var okCount = 0
            while (okCount < 2) {
                if (now() > deadline) {
                    log("${t.title} skipped: the lens was not covered within ${p.waitMinutes} min")
                    return t.copy(state = "SKIPPED", message = "lens not covered")
                }
                val f = shoot(ManualSettings(min(p.exposureNs, 1_000_000_000L), p.iso, p.focusDiopters, 1, 1f), true, false, "probe", true, false, "Waiting for the lens cap", save = false)
                val lvl = (f.rawStats?.bgDn ?: 1f) / range
                ui { it.copy(status = "Waiting for the lens to be covered (level %.3f)".format(lvl)) }
                if (lvl < 0.015f && (f.rawStats?.starCount ?: 0) == 0) okCount++ else { okCount = 0; delay(4000) }
            }
            log("Lens cover detected")
        }
        while (i < p.count) {
            checkpoint(StorageEstimate.rawBytes(meta.rawW, meta.rawH))
            val f = shoot(ManualSettings(exp, p.iso, p.focusDiopters, 1, 1f), true, false, "%s_%03d".format(code, i + 1), true, false, "${t.title} ${i + 1}/${p.count}")
            record(t, i, code, f, exp, p.iso)
            i++
            t = t.copy(framesDone = i)
            ui { it.copy(framesDone = i, framesPlanned = p.count, status = t.title) }
            db.tasks().update(t)
        }
        return t
    }

    // ------------------------------------------------------------------------------------------ timelapse

    private suspend fun runTimelapse(t0: TaskEntity): TaskEntity {
        var t = t0
        val p = AstraJson.decodeFromString<TimelapseParams>(t.paramsJson)
        val qualityGuard = CaptureQualityGuard()
        val lat = meta.lat ?: AstraPrefs.lat
        val lon = meta.lon ?: AstraPrefs.lon
        val haveLoc = !lat.isNaN() && !lon.isNaN()
        val ctl = if (p.adaptive) ExposureController(p.expMinNs, p.expMaxNs, p.isoMin, p.isoMax, p.evComp.toDouble(), p.maxStepEv.toDouble()) else null
        val wb = SceneModel.WbSelector()
        var exp = p.exposureNs
        var iso = p.iso
        val recorded = db.frames().countTask(t.id)
        val last = db.frames().lastForTask(t.id)
        var i = SessionRecovery.reconcileFramesDone(t.framesDone, recorded, last?.idx)
        if (i > 0) {
            val restored = SessionRecovery.restoreAdaptiveSettings(p.exposureNs, p.iso, p.expMinNs, p.expMaxNs, p.isoMin, p.isoMax, last?.exposureNs, last?.iso)
            exp = restored.first; iso = restored.second
            log("Resumed '${t.title}' at frame $i (%.3f s, ISO $iso)".format(exp / 1e9))
        }
        ctl?.start(exp, iso)
        // The Milky Way preset uses a stable night target even without location.
        fun luxAt(ms: Long): Double? = if (p.preset == "MILKY_WAY") 0.0008
            else if (haveLoc) SceneModel.lux(Astro.sunAlt(ms, lat, lon)) else null
        val planned = framesPlanned(0, t.startMs, t.endMs, p.intervalMs)
        t = t.copy(framesDone = i, framesPlanned = planned)
        db.tasks().update(t)
        // quick metering so the sequence starts at the right exposure (skip if resuming)
        if (ctl != null && i == 0) {
            for (k in 0 until 8) {
                val f = shoot(ManualSettings(exp, iso, p.focusDiopters, p.awbMode, 1f), false, true, "meter", false, true, "Metering", save = false)
                val l = f.luma ?: break
                val err = ctl.target(luxAt(now()) ?: 100.0) - l.medianEv
                log("Metering %d: %.3f s ISO %d, median %.2f EV (error %+.2f)".format(k + 1, exp / 1e9, iso, l.medianEv, err))
                if (kotlin.math.abs(err) < 0.4 && l.clipFrac < 0.01) break
                val n = ctl.warmupStep(l.medianEv.toDouble(), luxAt(now()) ?: 100.0)
                exp = n.first; iso = n.second
            }
        }
        var nextAt = now()
        while (true) {
            if (t.endMs > 0 && now() >= t.endMs) break
            checkpoint(StorageEstimate.JPEG_BYTES + if (p.keepRaw) StorageEstimate.rawBytes(meta.rawW, meta.rawH) else 0L)
            val awb = if (p.awbAdaptive && haveLoc) wb.pick(Astro.sunAlt(now(), lat, lon), now()) else p.awbMode
            val st = ManualSettings(exp, iso, p.focusDiopters, awb, 1f)
            val f = shoot(st, p.keepRaw, true, "T_%05d".format(i + 1), false, true, "Timelapse ${i + 1}")
            record(t, i, "T", f, exp, iso)
            inspectQuality(qualityGuard, f)
            i++
            t = t.copy(framesDone = i)
            ui { it.copy(framesDone = i, framesPlanned = planned, status = "Timelapse: %.3f s ISO %d".format(exp / 1e9, iso)) }
            db.tasks().update(t)
            val l = f.luma
            if (ctl != null && l != null) {
                val n0 = now()
                val (ne, ni) = ctl.next(l.medianEv.toDouble(), l.clipFrac.toDouble(), luxAt(n0), luxAt(n0 + p.intervalMs))
                if (i % 10 == 0) log("Frame %d: median %.2f EV -> %.3f s ISO %d".format(i, l.medianEv, ne / 1e9, ni))
                exp = ne; iso = ni
            }
            val interval = max(p.intervalMs, exp / 1_000_000L + 1500L)
            nextAt = max(nextAt + interval, now() + 200)
            if (t.endMs > 0 && nextAt >= t.endMs) break
            waitUntil(nextAt, "Next frame at ${Astro.fmt(nextAt)}")
        }
        return t.copy(framesDone = i)
    }

    // ------------------------------------------------------------------------------------------ twilight monitor

    private suspend fun runMonitor(t0: TaskEntity): TaskEntity {
        val t = t0
        val p = AstraJson.decodeFromString<MonitorParams>(t.paramsJson)
        val lat = meta.lat ?: AstraPrefs.lat
        val lon = meta.lon ?: AstraPrefs.lon
        val range = eng().rawRange
        val rates = ArrayList<Float>()
        var n = 0
        var nextAt = now()
        while (t.endMs <= 0 || now() < t.endMs) {
            val f = shoot(ManualSettings(p.exposureNs, p.iso, AstraPrefs.infinityDiopters, 1, 1f), true, false, "monitor", true, false, "Sky check", save = false)
            val rs = f.rawStats
            val sunAlt = if (!lat.isNaN() && !lon.isNaN()) Astro.sunAlt(now(), lat, lon) else Double.NaN
            if (rs != null) {
                val level = rs.bgDn / range
                n++
                log("Twilight: sun %.1f deg, sky level %.3f, stars %d".format(sunAlt, level, rs.starCount))
                ui { it.copy(level = level, status = "Sky level %.3f (sun %.1f deg)".format(level, sunAlt), framesDone = n) }
                if (!sunAlt.isNaN() && sunAlt < -17.0) {
                    rates.add(SkyQuality.rate(rs.bgDn, range, p.exposureNs, p.iso))
                    AstraPrefs.skyStars = rs.starCount
                }
                if (rates.size >= 3) break
                if (level < p.darkLevel && !sunAlt.isNaN() && sunAlt < -17.0) break
            }
            nextAt = max(nextAt + p.intervalMs, now() + 200)
            waitUntil(nextAt, "Next sky check at ${Astro.fmt(nextAt)}")
        }
        if (rates.isNotEmpty()) {
            val r = rates.sorted()[rates.size / 2]
            AstraPrefs.skyRate = r
            AstraPrefs.skyMeasuredMs = now()
            log("Measured sky brightness rate %.5f -> Bortle estimate %d (uncalibrated)".format(r, SkyQuality.bortleFromRate(r)))
        }
        return t.copy(framesDone = n)
    }
}
