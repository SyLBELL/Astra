package com.astra.app.session

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Rough scene illuminance from the Sun's altitude, used as a feed-forward term for twilight timelapses. */
object SceneModel {
    private val PTS = listOf(
        -18.0 to 0.0008, -12.0 to 0.01, -6.0 to 3.4, -3.0 to 40.0, 0.0 to 400.0,
        5.0 to 5000.0, 10.0 to 20000.0, 20.0 to 50000.0, 40.0 to 100000.0,
    )

    fun lux(altDeg: Double): Double {
        if (altDeg <= PTS.first().first) return PTS.first().second
        if (altDeg >= PTS.last().first) return PTS.last().second
        for (i in 0 until PTS.size - 1) {
            val (a0, l0) = PTS[i]
            val (a1, l1) = PTS[i + 1]
            if (altDeg in a0..a1) {
                val f = (altDeg - a0) / (a1 - a0)
                return 10.0.pow(log10(l0) + f * (log10(l1) - log10(l0)))
            }
        }
        return PTS.last().second
    }

    /** White balance preset by Sun altitude, with hysteresis so it does not flip back and forth. */
    class WbSelector {
        private var mode = 5
        private var lastChangeMs = 0L
        fun pick(altDeg: Double, nowMs: Long): Int {
            val want = when {
                altDeg > 10 -> 5      // daylight
                altDeg > -3 -> 6      // cloudy daylight (warmer)
                altDeg > -12 -> 7     // twilight
                else -> 1             // auto
            }
            if (want != mode && nowMs - lastChangeMs > 300_000L) { mode = want; lastChangeMs = nowMs }
            return mode
        }
    }
}

/**
 * Exposure ramping for adaptive timelapses. State = the exposure actually delivered (log2 of time*ISO/100), so there is no
 * wind-up at the limits. Each frame: feed-forward from the predicted illuminance change + damped feedback from the
 * histogram median, limited to maxStep EV per frame, with a dead band against oscillation and a highlight guard.
 * Shutter moves first, ISO second, so noise stays low as long as possible.
 */
class ExposureController(
    private val expMinNs: Long, private val expMaxNs: Long,
    private val isoMin: Int, private val isoMax: Int,
    private val evComp: Double, private val maxStep: Double,
) {
    var logE = 0.0
        private set
    private var ef = 0.0

    fun start(exposureNs: Long, iso: Int) {
        logE = log2(exposureNs / 1e9 * iso / 100.0)
        ef = 0.0
    }

    /** desired log2 linear median luma: mid grey in daylight, darker when the scene itself is dark */
    fun target(lux: Double): Double {
        val a = log10(max(lux, 1e-6)).coerceIn(-1.0, 1.0)
        return -4.5 + (a + 1.0) / 2.0 * 2.0 + evComp
    }

    fun current(): Pair<Long, Int> = apply()

    /** Quick convergence before the sequence starts: take the whole error in one step. */
    fun warmupStep(medianEv: Double, lux: Double): Pair<Long, Int> {
        logE += (target(lux) - medianEv).coerceIn(-4.0, 4.0)
        return apply()
    }

    fun next(medianEv: Double?, clipFrac: Double, luxNow: Double?, luxNext: Double?): Pair<Long, Int> {
        val ff = if (luxNow != null && luxNext != null) -(log2(luxNext) - log2(luxNow)) else 0.0
        val e = if (medianEv != null) target(luxNext ?: luxNow ?: 100.0) - medianEv else 0.0
        ef = 0.5 * ef + 0.5 * e
        var fb = if (abs(ef) < 0.15) 0.0 else 0.5 * ef
        if (clipFrac > 0.01) fb = min(fb, -0.5)
        logE += (ff + fb).coerceIn(-maxStep, maxStep)
        return apply()
    }

    private fun apply(): Pair<Long, Int> {
        val p = 2.0.pow(logE)
        val tMin = expMinNs / 1e9
        val tMax = expMaxNs / 1e9
        val t = (p * 100.0 / isoMin).coerceIn(tMin, tMax)
        val iso = (p * 100.0 / t).coerceIn(isoMin.toDouble(), isoMax.toDouble())
        logE = log2(t * iso / 100.0)
        return (t * 1e9).toLong() to iso.roundToInt()
    }
}

/**
 * Sky-brightness controller for adaptive startrails. Keeps the sky background near a target fraction of the raw range:
 * ISO first, then exposure inside its limits. Reacts slowly (clouds, Moon rise, dawn) and never oscillates inside the dead band.
 */
class SkyController(
    private val target: Double,
    private val userExpNs: Long, private val expMinNs: Long, private val expMaxNs: Long,
    private val isoMin: Int, private val isoMax: Int, private val maxStep: Double = 0.25,
) {
    private var logE = 0.0
    private var ready = false
    private var ef = 0.0

    fun next(bgFrac: Double, clipFrac: Double, exposureNs: Long, iso: Int): Pair<Long, Int> {
        if (!ready) { logE = log2(exposureNs / 1e9 * iso / 100.0); ready = true }
        val e = if (bgFrac > 0.002) log2(target / bgFrac) else 1.0     // an almost black frame: brighten gently
        ef = 0.6 * ef + 0.4 * e
        var step = if (abs(ef) < 0.25) 0.0 else 0.5 * ef
        if (clipFrac > 0.02) step = min(step, -0.5)
        logE += step.coerceIn(-maxStep, maxStep)
        val p = 2.0.pow(logE)
        val tUser = userExpNs / 1e9
        var iso2 = p * 100.0 / tUser
        var t = tUser
        if (iso2 > isoMax) { iso2 = isoMax.toDouble(); t = (p * 100.0 / isoMax).coerceIn(tUser, expMaxNs / 1e9) }
        else if (iso2 < isoMin) { iso2 = isoMin.toDouble(); t = (p * 100.0 / isoMin).coerceIn(expMinNs / 1e9, tUser) }
        logE = log2(t * iso2 / 100.0)
        return (t * 1e9).toLong() to iso2.roundToInt()
    }
}
