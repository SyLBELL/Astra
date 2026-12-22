package com.astra.app.astro

import com.astra.app.nat.Native
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.max
import kotlin.math.min

data class Target(val name: String, val ra: Double, val dec: Double)

data class MoonInfo(val illum: Double, val ageDays: Double, val name: String)

/** One continuous interval (epoch ms). */
data class Window(val startMs: Long, val endMs: Long) {
    val minutes: Long get() = (endMs - startMs) / 60_000L
}

data class NightInfo(
    val windowStartMs: Long, val windowEndMs: Long,
    val sunset: Long?, val sunrise: Long?,
    val civilDusk: Long?, val nauticalDusk: Long?, val astroDusk: Long?,
    val astroDawn: Long?, val nauticalDawn: Long?, val civilDawn: Long?,
    val moonrise: Long?, val moonset: Long?,
    val moon: MoonInfo,
    val darkWindow: Window?,          // astronomical night
    val moonFree: List<Window>,       // part of the dark window without a bright Moon
    val gcWindow: Window?,            // Galactic Center above 15 degrees during the dark window
    val gcPeakAlt: Double,
)

object Astro {
    const val GC_RA = 266.405
    const val GC_DEC = -28.936
    val TARGETS = listOf(
        Target("Pleiades (M45)", 56.75, 24.117),
        Target("Orion Nebula (M42)", 83.82, -5.39),
        Target("Hyades", 66.75, 15.87),
        Target("Beehive Cluster (M44)", 130.1, 19.67),
        Target("Andromeda Galaxy (M31)", 10.685, 41.27),
        Target("Lagoon Nebula (M8)", 270.92, -24.38),
        Target("Omega Centauri (NGC 5139)", 201.70, -47.48),
    )
    val GALACTIC_CENTER = Target("Galactic Center", GC_RA, GC_DEC)

    fun jd(ms: Long): Double = ms / 86400000.0 + 2440587.5
    fun ms(jd: Double): Long = ((jd - 2440587.5) * 86400000.0).toLong()

    /** body: 0 Sun, 1 Moon, 2 fixed point. Returns (altitude, azimuth) in degrees. */
    fun altAz(body: Int, ms: Long, lat: Double, lon: Double, ra: Double = 0.0, dec: Double = 0.0): Pair<Double, Double> {
        val r = Native.astroBodyAltAz(body, jd(ms), lat, lon, ra, dec)
        return r[0] to r[1]
    }
    fun sunAlt(ms: Long, lat: Double, lon: Double): Double = altAz(0, ms, lat, lon).first
    fun moonAlt(ms: Long, lat: Double, lon: Double): Double = altAz(1, ms, lat, lon).first

    fun moonInfo(ms: Long): MoonInfo {
        val r = Native.astroMoonInfo(jd(ms))
        val age = r[2]
        val name = when {
            age < 1.0 || age > 28.5 -> "New Moon"
            age < 6.4 -> "Waxing Crescent"
            age < 8.4 -> "First Quarter"
            age < 13.8 -> "Waxing Gibbous"
            age < 15.8 -> "Full Moon"
            age < 21.1 -> "Waning Gibbous"
            age < 23.1 -> "Last Quarter"
            else -> "Waning Crescent"
        }
        return MoonInfo(r[0], age, name)
    }

    /** (time, +1 rising / -1 falling) crossings of an altitude threshold. */
    fun crossings(body: Int, ra: Double, dec: Double, lat: Double, lon: Double, fromMs: Long, toMs: Long, altDeg: Double): List<Pair<Long, Int>> {
        val a = Native.astroCrossings(body, ra, dec, lat, lon, jd(fromMs), jd(toMs), altDeg)
        return (0 until a.size / 2).map { ms(a[2 * it]) to a[2 * it + 1].toInt() }
    }

    fun altitudeSeries(body: Int, ra: Double, dec: Double, lat: Double, lon: Double, fromMs: Long, toMs: Long, stepMin: Int): List<Pair<Long, Double>> {
        val out = ArrayList<Pair<Long, Double>>()
        var t = fromMs
        while (t <= toMs) { out.add(t to altAz(body, t, lat, lon, ra, dec).first); t += stepMin * 60_000L }
        return out
    }

    /** Intervals (>= minMinutes) where the predicate holds, sampled every stepMin minutes. */
    fun windows(fromMs: Long, toMs: Long, stepMin: Int, minMinutes: Int, ok: (Long) -> Boolean): List<Window> {
        val out = ArrayList<Window>()
        var start = -1L
        var t = fromMs
        while (t <= toMs) {
            val v = ok(t)
            if (v && start < 0) start = t
            if (!v && start >= 0) { if ((t - start) / 60_000L >= minMinutes) out.add(Window(start, t)); start = -1 }
            t += stepMin * 60_000L
        }
        if (start >= 0 && (toMs - start) / 60_000L >= minMinutes) out.add(Window(start, toMs))
        return out
    }

    /** The observing night that contains (or follows) refMs: local noon to the next local noon. */
    fun nightInfo(refMs: Long, lat: Double, lon: Double, zone: ZoneId = ZoneId.systemDefault()): NightInfo {
        val z = ZonedDateTime.ofInstant(Instant.ofEpochMilli(refMs), zone)
        val base = if (z.hour < 12) z.minusDays(1) else z
        val start = base.withHour(12).withMinute(0).withSecond(0).withNano(0).toInstant().toEpochMilli()
        val end = start + 24 * 3600_000L
        fun sun(alt: Double) = crossings(0, 0.0, 0.0, lat, lon, start, end, alt)
        fun first(list: List<Pair<Long, Int>>, dir: Int, after: Long = 0L): Long? = list.firstOrNull { it.second == dir && it.first >= after }?.first
        val s0 = sun(-0.833); val c6 = sun(-6.0); val n12 = sun(-12.0); val a18 = sun(-18.0)
        val sunset = first(s0, -1); val sunrise = first(s0, 1, sunset ?: 0L)
        val civilDusk = first(c6, -1); val civilDawn = first(c6, 1, civilDusk ?: 0L)
        val nautDusk = first(n12, -1); val nautDawn = first(n12, 1, nautDusk ?: 0L)
        val astroDusk = first(a18, -1); val astroDawn = first(a18, 1, astroDusk ?: 0L)
        val moonX = crossings(1, 0.0, 0.0, lat, lon, start, end, -0.5667)
        val moonrise = first(moonX, 1); val moonset = first(moonX, -1)
        val dark = if (astroDusk != null && astroDawn != null) Window(astroDusk, astroDawn) else null
        val mid = dark?.let { (it.startMs + it.endMs) / 2 } ?: (start + 18 * 3600_000L)
        val moon = moonInfo(mid)
        val free = dark?.let { d ->
            windows(d.startMs, d.endMs, 5, 10) { t -> moonAlt(t, lat, lon) < -1.0 || moonInfo(t).illum < 0.25 }
        } ?: emptyList()
        val gcAll = dark?.let { d -> windows(d.startMs, d.endMs, 5, 10) { t -> altAz(2, t, lat, lon, GC_RA, GC_DEC).first >= 15.0 } } ?: emptyList()
        val gc = gcAll.maxByOrNull { it.minutes }
        var peak = -90.0
        if (dark != null) {
            var t = dark.startMs
            while (t <= dark.endMs) { peak = max(peak, altAz(2, t, lat, lon, GC_RA, GC_DEC).first); t += 10 * 60_000L }
        }
        return NightInfo(start, end, sunset, sunrise, civilDusk, nautDusk, astroDusk, astroDawn, nautDawn, civilDawn, moonrise, moonset, moon, dark, free, gc, peak)
    }

    fun fmt(ms: Long?, zone: ZoneId = ZoneId.systemDefault()): String =
        if (ms == null) "--:--" else DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(ms).atZone(zone))
}

// ------------------------------------------------------------------------------------------------ sky quality

object SkyQuality {
    /** Sky level per (second * ISO/100) as a fraction of the raw range -> Bortle class. Heuristic, to be calibrated with real logs. */
    fun bortleFromRate(rate: Float): Int = when {
        rate < 0.0003f -> 2
        rate < 0.0008f -> 3
        rate < 0.002f -> 4
        rate < 0.005f -> 5
        rate < 0.012f -> 6
        rate < 0.03f -> 7
        rate < 0.08f -> 8
        else -> 9
    }

    fun rate(bgDn: Float, range: Float, exposureNs: Long, iso: Int): Float {
        val t = exposureNs / 1e9f
        val k = t * iso / 100f
        return if (k > 0f && range > 0f) bgDn / range / k else -1f
    }

    fun describe(b: Int): String = when (b) {
        1, 2 -> "excellent dark site"
        3 -> "rural sky"
        4 -> "rural/suburban transition"
        5 -> "suburban sky"
        6 -> "bright suburban sky"
        7 -> "suburban/urban transition"
        8 -> "city sky"
        else -> "inner-city sky"
    }
}

// ------------------------------------------------------------------------------------------------ weather

data class CloudSample(val timeMs: Long, val percent: Int)

object Weather {
    /** Hourly total cloud cover from Open-Meteo (free, no key). Returns null when offline. */
    fun cloudCover(lat: Double, lon: Double): List<CloudSample>? = try {
        val url = URL("https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&hourly=cloud_cover&forecast_days=3&timezone=UTC".format(lat, lon))
        val c = url.openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        val body = c.inputStream.bufferedReader().use { it.readText() }
        c.disconnect()
        val j = org.json.JSONObject(body).getJSONObject("hourly")
        val times = j.getJSONArray("time"); val cc = j.getJSONArray("cloud_cover")
        (0 until times.length()).mapNotNull { i ->
            if (cc.isNull(i)) null
            else CloudSample(LocalDateTime.parse(times.getString(i)).toInstant(ZoneOffset.UTC).toEpochMilli(), cc.getInt(i))
        }
    } catch (e: Exception) {
        null
    }

    fun average(s: List<CloudSample>, fromMs: Long, toMs: Long): Int? {
        val v = s.filter { it.timeMs in (fromMs - 1800_000L)..(toMs + 1800_000L) }.map { it.percent }
        return if (v.isEmpty()) null else v.average().toInt()
    }
}

// ------------------------------------------------------------------------------------------------ recommendation

data class Recommendation(val lines: List<String>, val verdict: String, val bestWindow: Window?)

object Advice {
    fun recommend(info: NightInfo, bortle: Int, cloudPct: Int?, lat: Double, lon: Double): Recommendation {
        val moonPct = (info.moon.illum * 100).toInt()
        val moonFreeMin = info.moonFree.sumOf { it.minutes }
        val darkness = when {
            info.darkWindow == null -> "No astronomical night"
            bortle >= 8 -> "Poor (city sky)"
            bortle >= 6 -> "Fair"
            moonPct < 30 || moonFreeMin > 180 -> if (bortle <= 4) "Excellent" else "Good"
            else -> "Fair (Moon)"
        }
        val clouds = cloudPct?.let { "$it%" } ?: "unknown (offline)"
        val gcGood = info.gcWindow != null && bortle <= 5 && (info.moonFree.any { f -> info.gcWindow.let { it.startMs < f.endMs && f.startMs < it.endMs } })
        val mw = when {
            info.gcWindow == null -> "Galactic Center not above 15 degrees tonight"
            bortle >= 7 -> "Not visible (light pollution)"
            gcGood -> "Good"
            else -> "Marginal"
        }
        val lines = listOf(
            "SKY CONDITIONS:",
            "Darkness: $darkness",
            "Cloud coverage: $clouds",
            "Moon illumination: $moonPct% (${info.moon.name})",
            "Bortle class: $bortle (${SkyQuality.describe(bortle)})",
            "Milky Way visibility: $mw",
        )
        val best = info.gcWindow?.takeIf { gcGood } ?: info.moonFree.maxByOrNull { it.minutes } ?: info.darkWindow
        val verdict = when {
            cloudPct != null && cloudPct > 70 -> "Mostly cloudy. Timelapse of clouds and twilight is possible, astrophotography is not."
            info.darkWindow == null -> "No true darkness tonight. Twilight timelapse only."
            bortle >= 8 -> "City sky: suitable for Moon, planets, bright star trails (short exposures) and sunset timelapse. The Milky Way will not show."
            gcGood && (cloudPct ?: 0) < 40 -> "Suitable for Milky Way photography."
            moonPct > 60 && moonFreeMin < 60 -> "Bright Moon most of the night: favour star trails, the Moon, or bright clusters."
            else -> "Suitable for star trails and wide-field deep-sky stacks."
        }
        return Recommendation(lines, verdict, best)
    }
}
