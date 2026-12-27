package com.astra.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.astra.app.astro.Astro
import com.astra.app.astro.PlannedTask
import com.astra.app.camera.CameraEngine
import com.astra.app.camera.ManualSettings
import com.astra.app.camera.Stops
import com.astra.app.data.AstraDb
import com.astra.app.data.AstraJson
import com.astra.app.data.AstraPrefs
import com.astra.app.data.SessionEntity
import com.astra.app.data.TaskEntity
import com.astra.app.session.CalibParams
import com.astra.app.session.Hw
import com.astra.app.session.HwInfo
import com.astra.app.session.MilkyWayPreset
import com.astra.app.session.LightsParams
import com.astra.app.session.Orientation
import com.astra.app.session.SessionFactory
import com.astra.app.session.SessionService
import com.astra.app.session.StorageEstimate
import com.astra.app.session.TimelapseParams
import com.astra.app.astro.SkyQuality
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import java.io.File
import kotlin.math.max
import kotlin.math.min

data class Preset(val name: String, val expNs: Long, val iso: Int, val intervalS: Int, val frames: Int, val stack: Int, val note: String)

object Presets {
    private const val S = 1_000_000_000L
    val ASTRO = listOf(
        Preset("MILKY WAY BASIC", 8 * S, 800, 9, 120, 0, "16 min integration, average stack"),
        Preset("MILKY WAY DETAIL", 8 * S, 800, 9, 240, 2, "32 min, sigma clipping"),
        Preset("DEEP SKY ENTRY", 8 * S, 1600, 9, 300, 2, "40 min, sigma clipping"),
        Preset("DEEP SKY LONG", 8 * S, 1600, 9, 600, 3, "80 min, weighted average"),
        Preset("DEEP SKY LOW NOISE", 5 * S, 800, 9, 600, 2, "50 min, sigma clipping"),
    )
    val STARTRAIL = listOf(
        Preset("STARTRAIL BASIC", 5 * S, 800, 6, 600, 4, "60 min, 600 frames"),
        Preset("STARTRAIL EXTENDED", 5 * S, 800, 6, 1200, 4, "120 min, 1200 frames"),
        Preset("ADAPTIVE STARTRAIL", 5 * S, 800, 6, 0, 4, "until the time you set, exposure follows the sky"),
    )
}

/** Drafts for the capture screens, session creation, and session/task editing. */
class PlanViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx = app
    private val db = AstraDb.get(app)
    val hw: HwInfo = Hw.get(app)
    val sessions = db.sessions().all().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    var captureFocus by mutableStateOf(AstraPrefs.infinityDiopters)

    // ------------------------------------------------------------------ astro capture draft
    var aPreset by mutableIntStateOf(0)
    var aExp by mutableLongStateOf(8_000_000_000L)
    var aIso by mutableIntStateOf(800)
    var aIntervalS by mutableIntStateOf(9)
    var aFrames by mutableIntStateOf(120)
    var aStack by mutableIntStateOf(0)
    var aFormat by mutableIntStateOf(0)
    var aDarks by mutableIntStateOf(0)
    var aFlats by mutableIntStateOf(0)
    var aBias by mutableIntStateOf(0)
    var aBracket by mutableStateOf(false)
    var aDelayMin by mutableIntStateOf(0)
    var aTarget by mutableIntStateOf(-1)
    var aAuto by mutableStateOf(false)

    fun applyAstroPreset(i: Int) {
        aPreset = i
        if (i in Presets.ASTRO.indices) {
            val p = Presets.ASTRO[i]
            aExp = p.expNs.coerceIn(hw.expMinNs, hw.expMaxNs); aIso = p.iso.coerceIn(hw.isoMin, hw.isoMax)
            aIntervalS = p.intervalS; aFrames = p.frames; aStack = p.stack
        }
    }

    private fun intervalMs(expNs: Long, s: Int) = max(s * 1000L, expNs / 1_000_000L + 500L)

    fun astroLines(): Pair<List<String>, List<String>> {
        val warn = ArrayList<String>()
        val exp = aExp.coerceIn(hw.expMinNs, hw.expMaxNs)
        if (exp != aExp) warn += "Exposure limited to the hardware range."
        hw.npfSec?.let { if (exp / 1e9 > it * 1.15) warn += "Exposure is above the NPF limit of %.0f s: stars will trail without a tracker.".format(it) }
        if (aIntervalS * 1000L < exp / 1_000_000L + 500L) warn += "Interval is shorter than exposure + 0.5 s: it will be lengthened automatically."
        if (aTarget >= 0 && aFrames * exp / 1e9 < 600) warn += "Under 10 minutes of integration: faint targets will barely show."
        warn += "Without tracking, deep-sky detail is limited: expect bright clusters and the Milky Way, not nebula detail."
        val perFrame = intervalMs(exp, aIntervalS)
        val frames = aFrames * (if (aBracket) 3 else 1)
        val bytes = StorageEstimate.framesBytes(frames, if (aFormat == 0) "RAW" else "RAW_JPEG", hw.rawW, hw.rawH) +
            (aDarks + aFlats + aBias) * StorageEstimate.rawBytes(hw.rawW, hw.rawH)
        val free = try { android.os.StatFs(android.os.Environment.getExternalStorageDirectory().path).availableBytes } catch (e: Exception) { 0L }
        if (bytes > free - (AstraPrefs.minFreeGb * 1e9).toLong()) warn += "Not enough free storage: needs %.1f GB, %.1f GB free.".format(bytes / 1e9, free / 1e9)
        val info = listOf(
            "Integration: %.0f min".format(aFrames * exp / 60e9),
            "Capture time: ${com.astra.app.ui.fmtDur(aFrames * perFrame)} (${aFrames} frames, interval %.1f s)".format(perFrame / 1000f),
            "Storage: %.1f GB".format(bytes / 1e9),
        )
        return info to warn
    }

    suspend fun createAstro(): Long {
        val exp = aExp.coerceIn(hw.expMinNs, hw.expMaxNs)
        val iso = aIso.coerceIn(hw.isoMin, hw.isoMax)
        val start = System.currentTimeMillis() + aDelayMin * 60_000L
        val name = if (aPreset in Presets.ASTRO.indices) Presets.ASTRO[aPreset].name else "ASTRO CUSTOM"
        val tgt = Astro.TARGETS.getOrNull(aTarget)
        val p = LightsParams(exp, iso, intervalMs(exp, aIntervalS), aFrames, if (aFormat == 0) "RAW" else "RAW_JPEG", captureFocus,
            if (aBracket) listOf(-1f, 0f, 1f) else emptyList(), stack = aStack, expMinNs = hw.expMinNs, expMaxNs = hw.expMaxNs)
        val tasks = ArrayList<PlannedTask>()
        tasks += PlannedTask("LIGHTS", name + (tgt?.let { " - ${it.name}" } ?: ""), start, 0, AstraJson.encodeToString(p))
        fun calib(kind: String, n: Int, e: Long, i: Int, title: String) {
            if (n > 0) tasks += PlannedTask("CALIB", title, 0, 0, AstraJson.encodeToString(CalibParams(kind, n, e, i, AstraPrefs.infinityDiopters)))
        }
        calib("DARKS", aDarks, exp, iso, "Dark frames (cover the lens)")
        calib("BIAS", aBias, hw.expMinNs, iso, "Bias frames (cover the lens)")
        calib("FLATS", aFlats, 10_000_000L, 100.coerceAtLeast(hw.isoMin), "Flat frames (even light)")
        val meta = Hw.meta(ctx, hw, tgt?.name ?: "", name, aAuto, Orientation.sample(ctx))
        return SessionFactory.create(ctx, name, "ASTRO", meta, tasks)
    }

    // ------------------------------------------------------------------ startrail draft
    var tPreset by mutableIntStateOf(0)
    var tExp by mutableLongStateOf(5_000_000_000L)
    var tIso by mutableIntStateOf(800)
    var tIntervalS by mutableIntStateOf(6)
    var tFrames by mutableIntStateOf(600)
    var tDurationMin by mutableIntStateOf(120)
    var tAdaptive by mutableStateOf(false)
    var tFormat by mutableIntStateOf(0)
    var tDelayMin by mutableIntStateOf(0)
    var tDarks by mutableIntStateOf(0)
    var tAuto by mutableStateOf(false)
    var tIsoMax by mutableIntStateOf(1600)

    fun applyTrailPreset(i: Int) {
        tPreset = i
        if (i in Presets.STARTRAIL.indices) {
            val p = Presets.STARTRAIL[i]
            tExp = p.expNs.coerceIn(hw.expMinNs, hw.expMaxNs); tIso = p.iso.coerceIn(hw.isoMin, hw.isoMax)
            tIntervalS = p.intervalS; tFrames = p.frames; tAdaptive = i == 2
        }
    }

    /** Recommendation from the last measured sky brightness and the Moon (needs a location for the Moon). */
    fun trailAdvice(): List<String> {
        val out = ArrayList<String>()
        val rate = AstraPrefs.skyRate
        if (rate > 0f) {
            val t = tExp / 1e9
            val iso = (0.12 / (rate * t) * 100).coerceIn(hw.isoMin.toDouble(), (hw.maxAnalog ?: hw.isoMax).toDouble())
            out += "Last sky measurement: Bortle %d (%s). For a 12%% sky level at %.0f s, use about ISO %.0f.".format(
                SkyQuality.bortleFromRate(rate), SkyQuality.describe(SkyQuality.bortleFromRate(rate)), t, iso)
        } else out += "No sky measurement yet: run 'Measure sky' in Observatory (or let the adaptive mode find the level)."
        if (AstraPrefs.hasLocation) {
            val m = Astro.moonInfo(System.currentTimeMillis())
            val alt = Astro.moonAlt(System.currentTimeMillis(), AstraPrefs.lat, AstraPrefs.lon)
            out += "Moon: %d%% (%s), %s now.".format((m.illum * 100).toInt(), m.name, if (alt > 0) "above the horizon (brighter sky, lower ISO)" else "below the horizon")
        }
        return out
    }

    suspend fun createTrail(): Long {
        val exp = tExp.coerceIn(hw.expMinNs, hw.expMaxNs)
        val iso = tIso.coerceIn(hw.isoMin, hw.isoMax)
        val start = System.currentTimeMillis() + tDelayMin * 60_000L
        val name = if (tPreset in Presets.STARTRAIL.indices) Presets.STARTRAIL[tPreset].name else "STARTRAIL CUSTOM"
        val untilEnd = tAdaptive && tFrames == 0
        val p = LightsParams(exp, iso, intervalMs(exp, tIntervalS), if (untilEnd) 0 else tFrames, if (tFormat == 0) "RAW" else "RAW_JPEG", captureFocus,
            adaptive = tAdaptive, isoMin = hw.isoMin, isoMax = tIsoMax.coerceIn(hw.isoMin, hw.isoMax),
            expMinNs = max(hw.expMinNs, exp / 2), expMaxNs = min(hw.expMaxNs, exp * 2), analyzeEvery = 3, stack = 4)
        val end = if (untilEnd) start + tDurationMin * 60_000L else 0L
        val tasks = arrayListOf(PlannedTask("LIGHTS", name, start, end, AstraJson.encodeToString(p)))
        if (tDarks > 0) tasks += PlannedTask("CALIB", "Dark frames (cover the lens)", 0, 0, AstraJson.encodeToString(CalibParams("DARKS", tDarks, exp, iso, AstraPrefs.infinityDiopters)))
        val meta = Hw.meta(ctx, hw, "", name, tAuto, Orientation.sample(ctx))
        return SessionFactory.create(ctx, name, "STARTRAIL", meta, tasks)
    }

    // ------------------------------------------------------------------ timelapse draft
    var lMode by mutableIntStateOf(0)            // 0 manual, 1 sunset->night, 2 night->sunrise, 3 custom adaptive, 4 Milky Way
    var lExp by mutableLongStateOf(1_000_000_000L)
    var lIso by mutableIntStateOf(200)
    var lIntervalS by mutableIntStateOf(10)
    var lDurationMin by mutableIntStateOf(60)
    var lFps by mutableIntStateOf(1)             // 0 = 24, 1 = 30, 2 = 60
    var lRes by mutableIntStateOf(1)             // 0 = 720p, 1 = 1080p, 2 = 4K
    var lHevc by mutableStateOf(false)
    var lExpMax by mutableLongStateOf(4_000_000_000L)
    var lIsoMax by mutableIntStateOf(3200)
    var lIsoMin by mutableIntStateOf(100)
    var lEvTenths by mutableIntStateOf(0)        // exposure compensation in 1/3 EV steps
    var lMaxStepThirds by mutableIntStateOf(1)
    var lAwb by mutableIntStateOf(0)             // 0 daylight, 1 auto, 2 adaptive
    var lKeepRaw by mutableStateOf(false)
    var lDeflicker by mutableStateOf(true)
    var lStartRecommended by mutableStateOf(true)
    var lAuto by mutableStateOf(false)

    val fpsValue get() = intArrayOf(24, 30, 60)[lFps]
    val widthValue get() = intArrayOf(1280, 1920, 3840)[lRes]

    /** Conservative starting values for an untracked Milky Way sequence. */
    fun applyMilkyWayPreset() {
        lMode = 4
        val shutters = Stops.shutterNs(hw.asLimits())
        lExpMax = MilkyWayPreset.shutterLimit(shutters, hw.npfSec, hw.expMinNs)
        lExp = lExpMax
        val isoStops = Stops.iso(hw.asLimits())
        lIsoMin = isoStops.firstOrNull { it >= 100 } ?: isoStops.first()
        lIsoMax = isoStops.lastOrNull { it in lIsoMin..3200 } ?: lIsoMin
        lIso = isoStops.filter { it in lIsoMin..lIsoMax }.minByOrNull { kotlin.math.abs(it - 1600) } ?: lIsoMin
        lIntervalS = max(12, (lExpMax / 1_000_000_000L + 2).toInt())
        lDurationMin = 60
        lEvTenths = -1
        lMaxStepThirds = 1
        lAwb = 0
    }

    /** (start, end) in ms for the chosen mode. */
    fun lapseWindow(): Pair<Long, Long> {
        val now = System.currentTimeMillis()
        val dur = lDurationMin * 60_000L
        if (lMode !in 1..2 || !AstraPrefs.hasLocation || !lStartRecommended) return now to now + dur
        val n = Astro.nightInfo(now, AstraPrefs.lat, AstraPrefs.lon)
        return if (lMode == 1) {
            val s = n.sunset?.let { it - 30 * 60_000L } ?: now
            val e = (n.astroDusk ?: n.nauticalDusk)?.let { it + 20 * 60_000L } ?: (s + dur)
            max(now, s) to max(e, now + 10 * 60_000L)
        } else {
            val s = n.astroDawn?.let { it - 60 * 60_000L } ?: now
            val e = n.sunrise?.let { it + 20 * 60_000L } ?: (s + dur)
            max(now, s) to max(e, now + 10 * 60_000L)
        }
    }

    fun lapseLines(): Pair<List<String>, List<String>> {
        val (s, e) = lapseWindow()
        val intervalMs = max(lIntervalS * 1000L, lExp / 1_000_000L + 1500L)
        val frames = ((e - s) / intervalMs).toInt()
        val warn = ArrayList<String>()
        if (lMode in 1..2 && !AstraPrefs.hasLocation) warn += "No location set: the sun-based feed-forward is off. Set it in Observatory for smoother ramps."
        if (lFps == 2) warn += "60 fps needs encoder support; ASTRA falls back to 30 fps if the encoder refuses."
        val bytes = StorageEstimate.framesBytes(frames, "JPEG", hw.rawW, hw.rawH) + if (lKeepRaw) frames * StorageEstimate.rawBytes(hw.rawW, hw.rawH) else 0L
        val free = try { android.os.StatFs(android.os.Environment.getExternalStorageDirectory().path).availableBytes } catch (ex: Exception) { 0L }
        if (bytes > free - (AstraPrefs.minFreeGb * 1e9).toLong()) warn += "Not enough free storage: needs %.1f GB, %.1f GB free.".format(bytes / 1e9, free / 1e9)
        val info = listOf(
            "Window: ${Astro.fmt(s)} to ${Astro.fmt(e)} (${com.astra.app.ui.fmtDur(e - s)})",
            "Frames: $frames at %.0f s intervals".format(intervalMs / 1000f),
            "Video length: %.1f s at %d fps".format(frames.toFloat() / fpsValue, fpsValue),
            "Storage: %.1f GB".format(bytes / 1e9),
        )
        return info to warn
    }

    suspend fun createLapse(): Long {
        val (s, e) = lapseWindow()
        val adaptive = lMode != 0
        val preset = arrayOf("MANUAL", "SUNSET_NIGHT", "NIGHT_SUNRISE", "CUSTOM", "MILKY_WAY")[lMode]
        val p = TimelapseParams(
            adaptive = adaptive, preset = preset, exposureNs = lExp.coerceIn(hw.expMinNs, hw.expMaxNs), iso = lIso.coerceIn(hw.isoMin, hw.isoMax),
            focusDiopters = captureFocus, awbMode = if (lAwb == 1) 1 else 5, awbAdaptive = lAwb == 2,
            intervalMs = lIntervalS * 1000L, fps = fpsValue, videoWidth = widthValue, codec = if (lHevc) "HEVC" else "H264",
            expMinNs = hw.expMinNs, expMaxNs = min(lExpMax, hw.expMaxNs), isoMin = lIsoMin.coerceAtLeast(hw.isoMin), isoMax = lIsoMax.coerceAtMost(hw.isoMax),
            evComp = lEvTenths / 3f, maxStepEv = lMaxStepThirds / 3f, keepRaw = lKeepRaw, deflicker = lDeflicker,
        )
        val name = when (lMode) { 1 -> "Sunset to night"; 2 -> "Night to sunrise"; 3 -> "Astro timelapse"; 4 -> "Milky Way"; else -> "Timelapse" }
        val meta = Hw.meta(ctx, hw, "", preset, lAuto, Orientation.sample(ctx))
        return SessionFactory.create(ctx, name, "TIMELAPSE", meta, listOf(PlannedTask("TIMELAPSE", name, s, e, AstraJson.encodeToString(p))))
    }

    // ------------------------------------------------------------------ sessions and tasks
    fun tasksOf(id: Long) = db.tasks().watch(id)

    fun toggleTask(t: TaskEntity) { viewModelScope.launch { db.tasks().update(t.copy(enabled = !t.enabled)) } }

    fun shiftTask(t: TaskEntity, minutes: Int) {
        viewModelScope.launch {
            val d = minutes * 60_000L
            db.tasks().update(t.copy(startMs = if (t.startMs > 0) t.startMs + d else 0, endMs = if (t.endMs > 0) t.endMs + d else 0))
        }
    }

    fun startSession(id: Long) { SessionService.startSession(ctx, id) }

    fun deleteSession(s: SessionEntity, deleteFiles: Boolean) {
        viewModelScope.launch {
            if (deleteFiles) withContext(Dispatchers.IO) {
                val fr = db.frames().allFor(s.id)
                for (f in fr) for (p in listOfNotNull(f.rawPath, f.jpegPath)) deletePublic(p)
            }
            db.frames().deleteFor(s.id); db.tasks().deleteFor(s.id); db.outputs().deleteFor(s.id); db.sessions().delete(s.id)
            File(ctx.filesDir, "proc/${s.id}").deleteRecursively()
        }
    }

    /** Frees space: deletes the RAW (DNG) files of a session but keeps JPEGs and results. */
    fun deleteRaw(sessionId: Long) {
        viewModelScope.launch(Dispatchers.IO) {
            db.frames().allFor(sessionId).forEach { f -> f.rawPath?.let { deletePublic(it) } }
            db.frames().forgetRaw(sessionId)
        }
    }

    private fun deletePublic(rel: String) {
        val dir = rel.substringBeforeLast('/') + "/"
        val name = rel.substringAfterLast('/')
        try {
            ctx.contentResolver.delete(
                android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                "${android.provider.MediaStore.Downloads.RELATIVE_PATH} = ? AND ${android.provider.MediaStore.Downloads.DISPLAY_NAME} = ?", arrayOf(dir, name),
            )
        } catch (e: Exception) { }
    }

    suspend fun counts(id: Long): List<Int> =
        listOf("L", "D", "F", "B", "T").map { db.frames().count(id, it) }
}
