package com.astra.app.astro

import com.astra.app.data.AstraJson
import com.astra.app.session.CalibParams
import com.astra.app.session.LightsParams
import com.astra.app.session.MonitorParams
import com.astra.app.session.TimelapseParams
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlin.math.max
import kotlin.math.min

data class PlannedTask(
    val kind: String,
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val paramsJson: String,
    val enabled: Boolean = true,
)

data class HwLimits(val expMinNs: Long, val expMaxNs: Long, val isoMin: Int, val isoMax: Int, val infinity: Float, val jpeg: Boolean)

data class PlanOptions(
    val sunsetTimelapse: Boolean = true,
    val sunriseTimelapse: Boolean = true,
    val priorities: List<String> = listOf("MILKY_WAY", "TARGET", "STARTRAIL"),   // order = who gets the best windows
    val target: Target? = null,
    val avoidMoon: Boolean = true,
    val darks: Int = 0, val flats: Int = 0, val bias: Int = 0,
)

/** Builds an all-night schedule from the astronomical events of the chosen night. */
object NightPlanner {
    private fun mins(m: Int) = m * 60_000L

    fun plan(info: NightInfo, lat: Double, lon: Double, hw: HwLimits, o: PlanOptions): List<PlannedTask> {
        val tasks = ArrayList<PlannedTask>()
        val sunset = info.sunset
        val sunrise = info.sunrise
        val nautDusk = info.nautDusk()
        val dark = info.darkWindow

        fun exp(ns: Long) = ns.coerceIn(hw.expMinNs, hw.expMaxNs)
        fun iso(v: Int) = v.coerceIn(hw.isoMin, hw.isoMax)

        if (o.sunsetTimelapse && sunset != null) {
            val end = nautDusk ?: (sunset + mins(60))
            val p = TimelapseParams(
                adaptive = true, preset = "SUNSET_NIGHT", exposureNs = exp(4_000_000L), iso = iso(100), focusDiopters = hw.infinity,
                intervalMs = 12_000L, fps = 30, videoWidth = 1920, expMinNs = hw.expMinNs, expMaxNs = exp(4_000_000_000L),
                isoMin = hw.isoMin, isoMax = iso(3200),
            )
            tasks += PlannedTask("TIMELAPSE", "Sunset to night timelapse", sunset - mins(45), end, AstraJson.encodeToString(p))
        }
        if (dark != null && nautDusk != null && nautDusk < dark.startMs) {
            tasks += PlannedTask("MONITOR", "Astronomical twilight monitoring", nautDusk, dark.startMs + mins(5),
                AstraJson.encodeToString(MonitorParams(exposureNs = exp(2_000_000_000L), iso = iso(800))))
        }

        // dark time that is usable (no bright Moon when requested)
        val usable: List<Window> = when {
            dark == null -> emptyList()
            o.avoidMoon && info.moonFree.isNotEmpty() -> info.moonFree
            else -> listOf(dark)
        }.map { Window(it.startMs, if (info.astroDawn != null) min(it.endMs, info.astroDawn - mins(10)) else it.endMs) }.filter { it.minutes >= 10 }

        val taken = ArrayList<Window>()
        fun free(w: Window): List<Window> {
            var parts = listOf(w)
            for (t in taken) parts = parts.flatMap { p ->
                if (t.endMs <= p.startMs || t.startMs >= p.endMs) listOf(p)
                else listOfNotNull(
                    if (t.startMs > p.startMs) Window(p.startMs, t.startMs) else null,
                    if (t.endMs < p.endMs) Window(t.endMs, p.endMs) else null,
                )
            }
            return parts.filter { it.minutes >= 15 }
        }
        fun intersect(a: List<Window>, b: List<Window>): List<Window> =
            a.flatMap { x -> b.mapNotNull { y -> val s = max(x.startMs, y.startMs); val e = min(x.endMs, y.endMs); if (e - s >= mins(15)) Window(s, e) else null } }
        fun add(title: String, kind: String, w: Window, maxMin: Int, params: LightsParams) {
            val end = min(w.endMs, w.startMs + mins(maxMin))
            tasks += PlannedTask(kind, title, w.startMs, end, AstraJson.encodeToString(params))
            taken += Window(w.startMs, end)
        }
        val fmt = if (hw.jpeg) "RAW_JPEG" else "RAW"
        for (pr in o.priorities) {
            when (pr) {
                "MILKY_WAY" -> {
                    val gc = info.gcWindow
                    if (gc != null) {
                        val w = intersect(usable, listOf(gc)).flatMap { free(it) }.maxByOrNull { it.minutes }
                        if (w != null) {
                            val e = exp(8_000_000_000L)
                            add("Milky Way capture", "LIGHTS", w, 90,
                                LightsParams(e, iso(800), e / 1_000_000 + 1000, 0, "RAW", hw.infinity, stack = 2))
                        }
                    }
                }
                "TARGET" -> {
                    val t = o.target
                    if (t != null && dark != null) {
                        val vis = Astro.windows(dark.startMs, dark.endMs, 5, 15) { ms -> Astro.altAz(2, ms, lat, lon, t.ra, t.dec).first >= 25.0 }
                        val w = intersect(usable, vis).flatMap { free(it) }.maxByOrNull { it.minutes }
                        if (w != null) {
                            val e = exp(8_000_000_000L)
                            add("Deep sky: ${t.name}", "LIGHTS", w, 180,
                                LightsParams(e, iso(1600), e / 1_000_000 + 1000, 0, "RAW", hw.infinity, stack = 2))
                        }
                    }
                }
                "STARTRAIL" -> {
                    for (w in usable.flatMap { free(it) }.sortedByDescending { it.minutes }.take(2)) {
                        val e = exp(5_000_000_000L)
                        add("Startrail capture", "LIGHTS", w, 120,
                            LightsParams(e, iso(800), e / 1_000_000 + 1000, 0, fmt, hw.infinity, adaptive = true,
                                isoMin = hw.isoMin, isoMax = iso(1600), expMinNs = exp(2_000_000_000L), expMaxNs = exp(8_000_000_000L),
                                analyzeEvery = 3, kindCode = "L", stack = 4))
                    }
                }
            }
        }
        if (o.sunriseTimelapse && sunrise != null && info.astroDawn != null) {
            val p = TimelapseParams(
                adaptive = true, preset = "NIGHT_SUNRISE", exposureNs = exp(4_000_000_000L), iso = iso(1600), focusDiopters = hw.infinity,
                intervalMs = 12_000L, fps = 30, videoWidth = 1920, expMinNs = hw.expMinNs, expMaxNs = exp(4_000_000_000L),
                isoMin = hw.isoMin, isoMax = iso(3200),
            )
            tasks += PlannedTask("TIMELAPSE", "Night to sunrise timelapse", info.astroDawn - mins(10), sunrise + mins(20), AstraJson.encodeToString(p))
        }
        val lastLightEnd = tasks.filter { it.kind == "LIGHTS" }.maxOfOrNull { it.endMs }
        if (lastLightEnd != null) {
            var t: Long = lastLightEnd
            fun calib(kind: String, n: Int, e: Long, i: Int, title: String) {
                if (n <= 0) return
                tasks += PlannedTask("CALIB", title, t, t + mins(20), AstraJson.encodeToString(CalibParams(kind, n, e, i, hw.infinity)))
                t += mins(20)
            }
            calib("DARKS", o.darks, exp(8_000_000_000L), iso(800), "Dark frames (cover the lens)")
            calib("BIAS", o.bias, hw.expMinNs, iso(800), "Bias frames (cover the lens)")
            calib("FLATS", o.flats, exp(10_000_000L), iso(100), "Flat frames (even light source)")
        }
        // each light block gets its own frame set so blocks with different settings are never stacked together
        val sorted = tasks.sortedBy { it.startMs }
        val lightCount = sorted.count { it.kind == "LIGHTS" }
        if (lightCount <= 1) return sorted
        var k = 0
        return sorted.map { t ->
            if (t.kind != "LIGHTS") t
            else { k++; t.copy(paramsJson = AstraJson.encodeToString(AstraJson.decodeFromString<LightsParams>(t.paramsJson).copy(kindCode = "L$k"))) }
        }
    }

    private fun NightInfo.nautDusk(): Long? = this.nauticalDusk
}
