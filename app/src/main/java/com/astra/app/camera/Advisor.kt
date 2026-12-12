package com.astra.app.camera

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Turns measured frame statistics into plain-language verdicts and a recommended shutter/ISO. */
object Advisor {
    class Result(val lines: List<String>, val recExposureNs: Long? = null, val recIso: Int? = null)

    private fun fmtSec(t: Double): String =
        if (t >= 1.0) "%.2f s".format(t) else "1/${(1.0 / t).roundToInt()} s"

    fun exposureCheck(r: FrameReport, st: ManualSettings, lim: Limits, optics: Optics, range: Float): Result {
        val s = r.stats
        val t = st.exposureNs / 1e9
        val out = ArrayList<String>()
        out += "Frame ${fmtSec(t)} ISO ${st.iso}. HAL reports ${r.actualExposureNs?.let { fmtSec(it / 1e9) } ?: "?"}, ISO ${r.actualIso ?: "?"}. Wall %.1f s.".format(r.wallMs / 1000.0)
        out += "Stars found: ${s.starCount} (${s.satStars} saturated)"

        // focus
        val hfr = s.hfrPx
        out += if (hfr == null) "Focus: not enough stars to judge. Aim at a star-rich area."
        else "Focus: star HFR %.1f px -> %s (heuristic)".format(
            hfr, when { hfr <= 2.2f -> "sharp"; hfr <= 3.2f -> "slightly soft"; else -> "soft, refocus" })

        // trailing
        val plate = optics.pitchUm?.let { p -> optics.focalMm?.let { f -> 206.265f * p / f } }
        val expected = plate?.let { 15.04f * t.toFloat() / it }
        val trail = s.trailPx
        out += if (trail == null) "Trailing: too few stars to measure."
        else "Trailing: %.1f px%s -> %s".format(
            trail, expected?.let { " (equator worst case %.1f px)".format(it) } ?: "",
            if (trail <= 1.5f) "no visible trailing" else "stars are trailing")
        s.roundness?.let { out += "Star roundness: %.2f (1.00 = round)".format(it) }

        // background, noise, clipping
        val bgFrac = s.bgDn / range
        out += "Sky level %.1f%% of range, noise %.1f DN, SNR %.1f".format(
            bgFrac * 100f, s.noiseDn, if (s.noiseDn > 0f) s.bgDn / s.noiseDn else 0f)
        out += "Clipped pixels %.2f%%. %s".format(
            s.clipFrac * 100f,
            when {
                bgFrac < 0.03f -> "Underexposed sky."
                bgFrac > 0.40f -> "Bright sky or light pollution."
                else -> "Sky level in a good range."
            })

        // recommendation
        val npfSec = if (optics.pitchUm != null && optics.focalMm != null && lim.aperture != null)
            ((35f * lim.aperture + 30f * optics.pitchUm) / optics.focalMm).toDouble() else null
        var recSec = npfSec ?: t
        if (trail != null && trail > 1.5f && t > 0.0) recSec = min(recSec, t * 1.5 / trail)
        val stops = Stops.shutterNs(lim)
        val recNs = stops.lastOrNull { it <= recSec * 1e9 } ?: stops.first()
        val recT = recNs / 1e9

        var recIso: Int? = null
        if (bgFrac > 0.001f) {
            val wanted = st.iso.toDouble() * (0.12 / bgFrac) * (t / recT)
            val cap = (lim.maxAnalogIso ?: lim.isoMax).toDouble()
            val isoStops = Stops.iso(lim)
            recIso = isoStops[Stops.nearestIdxI(isoStops, wanted.coerceIn(lim.isoMin.toDouble(), cap).roundToInt())]
            if (wanted > cap) out += "Sky is dark: ISO capped at the analog limit (${cap.toInt()}). Gain more by stacking frames."
        } else {
            out += "No sky signal measured (lens covered or too dark): ISO not recommended."
        }
        out += "Recommended: ${fmtSec(recT)}" + (recIso?.let { " ISO $it" } ?: "") +
            (npfSec?.let { " (NPF limit %.0f s)".format(it) } ?: "")
        out += "These values are guidelines. Confirm with a real frame."
        return Result(out, recNs, recIso)
    }

    fun linearity(frames: List<FrameReport>, iso: Int, range: Float): Result {
        val out = ArrayList<String>()
        out += "ISO $iso. Signal = sky level above black (DN)."
        for (f in frames) {
            val t = f.requestedExposureNs / 1e9
            out += "%5.0f s  sig %7.1f  clip %.1f%%  HAL %s  wall %.2f s".format(
                t, f.stats.bgDn, f.stats.clipFrac * 100f,
                f.actualExposureNs?.let { "%.2f s".format(it / 1e9) } ?: "?", f.wallMs / 1000.0)
        }
        val pts = frames.filter { it.stats.clipFrac < 0.05f && it.stats.bgDn < 0.9f * range }
        if (pts.size < 3) {
            out += "Too many saturated frames. Lower the ISO or aim at a darker scene."
            return Result(out)
        }
        val ts = pts.map { it.requestedExposureNs / 1e9 }
        val ss = pts.map { it.stats.bgDn.toDouble() }
        val n = pts.size.toDouble()
        val st = ts.sum()
        val ssum = ss.sum()
        val stt = ts.sumOf { it * it }
        val sts = ts.indices.sumOf { ts[it] * ss[it] }
        val denom = n * stt - st * st
        val slope = (n * sts - st * ssum) / denom
        val icpt = (ssum - slope * st) / n
        val mean = ssum / n
        val ssRes = ts.indices.sumOf { val e = ss[it] - (icpt + slope * ts[it]); e * e }
        val ssTot = ss.sumOf { (it - mean) * (it - mean) }
        val r2 = if (ssTot > 1e-9) 1.0 - ssRes / ssTot else 0.0
        val noise = pts.map { it.stats.noiseDn.toDouble() }.average()
        val span = slope * (ts.last() - ts.first())
        out += "Fit: %.2f DN/s, offset %.1f DN, R2 %.4f".format(slope, icpt, r2)
        out += when {
            span < 6.0 * max(noise, 0.5) -> "Inconclusive: signal change is too small. Aim at a dim, evenly lit surface or sky glow."
            r2 >= 0.995 -> "Exposure is linear: shutter times are real, including the longest."
            else -> "NOT linear: the HAL may clamp or alter long exposures. Check the frames above."
        }
        val last = frames.last()
        val lt = last.requestedExposureNs / 1e9
        out += "Wall/exposure at %.0f s: %.3f".format(lt, last.wallMs / (lt * 1000.0))
        val off = frames.count { f -> f.actualExposureNs != null && abs(f.actualExposureNs - f.requestedExposureNs) > 0.02 * f.requestedExposureNs }
        if (off > 0) out += "$off frame(s) had an exposure that differs from the request by more than 2%."
        return Result(out)
    }
}
