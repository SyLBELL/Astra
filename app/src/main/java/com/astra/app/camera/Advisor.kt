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
        out += "Sources found: ${s.starCount} (${s.satStars} saturated)"
        if (s.starCount > 0 && s.satStars * 2 > s.starCount) {
            out += "Most sources are saturated: lower ISO or shutter before judging focus and trailing."
        }

        // focus
        val hfr = s.hfrPx
        out += if (hfr == null) "Focus: not enough unsaturated sources to judge. Aim at a star-rich area."
        else "Focus: HFR %.1f px -> %s (heuristic)".format(
            hfr, when { hfr <= 2.2f -> "sharp"; hfr <= 3.2f -> "slightly soft"; else -> "soft, refocus" })

        // trailing (only trusted when the sources are small and numerous enough to be stars)
        val plate = optics.pitchUm?.let { p -> optics.focalMm?.let { f -> 206.265f * p / f } }
        val expected = plate?.let { 15.04f * t.toFloat() / it }
        val trail = s.trailPx
        val trailTrusted = trail != null && s.starCount >= 5 && hfr != null && hfr <= 3.5f
        out += when {
            trail == null -> "Trailing: too few sources to measure."
            !trailTrusted -> "Trailing: %.1f px, not trusted (sources too soft, saturated or few). Focus first, then repeat.".format(trail)
            else -> "Trailing: %.1f px%s -> %s".format(
                trail, expected?.let { " (equator worst case %.1f px)".format(it) } ?: "",
                if (trail <= 1.5f) "no visible trailing" else "stars are trailing")
        }
        s.roundness?.let { out += "Roundness: %.2f (1.00 = round)".format(it) }

        // background, noise, clipping
        val bgFrac = s.bgDn / range
        out += "Sky level %.1f%% of range, pixel noise %.2f DN, SNR per pixel %.1f".format(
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
        if (trailTrusted && trail != null && trail > 1.5f && t > 0.0) recSec = min(recSec, t * 1.5 / trail)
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
        out += "ISO $iso. sig = sky level above black (DN), /s = sig per second."
        val pts = frames.filter { it.stats.clipFrac < 0.05f && it.stats.bgDn < 0.9f * range }

        // least-squares line through the usable frames
        var slope = 0.0
        var icpt = 0.0
        var r2 = 0.0
        if (pts.size >= 3) {
            val ts = pts.map { it.requestedExposureNs / 1e9 }
            val ss = pts.map { it.stats.bgDn.toDouble() }
            val n = pts.size.toDouble()
            val st = ts.sum()
            val ssum = ss.sum()
            val denom = n * ts.sumOf { it * it } - st * st
            slope = (n * ts.indices.sumOf { ts[it] * ss[it] } - st * ssum) / denom
            icpt = (ssum - slope * st) / n
            val mean = ssum / n
            val ssRes = ts.indices.sumOf { val e = ss[it] - (icpt + slope * ts[it]); e * e }
            val ssTot = ss.sumOf { (it - mean) * (it - mean) }
            r2 = if (ssTot > 1e-9) 1.0 - ssRes / ssTot else 0.0
        }
        for (f in frames) {
            val t = f.requestedExposureNs / 1e9
            val fit = icpt + slope * t
            out += "%4.0f s  sig %6.1f  %5.2f/s  fit %6.1f  clip %.1f%%  HAL %s  wall %.2f s".format(
                t, f.stats.bgDn, f.stats.bgDn / t, fit, f.stats.clipFrac * 100f,
                f.actualExposureNs?.let { "%.2f s".format(it / 1e9) } ?: "?", f.wallMs / 1000.0)
        }
        if (pts.size < 3) {
            out += "Too many saturated frames. Lower the ISO or aim at a darker scene."
            return Result(out)
        }

        val longPerSec = pts.filter { it.requestedExposureNs >= 4_000_000_000L }.map { it.stats.bgDn / (it.requestedExposureNs / 1e9) }
        val spread = if (longPerSec.size >= 2) (longPerSec.max() - longPerSec.min()) / longPerSec.average() else 0.0
        val span = slope * ((pts.last().requestedExposureNs - pts.first().requestedExposureNs) / 1e9)
        out += "Fit: %.2f DN/s, offset %.1f DN, R2 %.4f. Frames >= 4 s: sig/s spread %.1f%%.".format(slope, icpt, r2, spread * 100)
        out += when {
            span < max(3.0, 0.01 * range) -> "Inconclusive: the signal change is too small. Aim at a dim, evenly lit surface or sky glow."
            r2 >= 0.995 && spread <= 0.08 -> "Exposure is linear: shutter times are real, including the longest."
            else -> "NOT linear: the HAL may clamp or alter long exposures. Check the frames above."
        }

        // does star elongation grow with exposure? (sky motion) or stay constant? (optics / defocus / non-star sources)
        val tr = frames.filter { it.stats.trailPx != null }
        if (tr.size >= 3) {
            val ts = tr.map { it.requestedExposureNs / 1e9 }
            val xs = tr.map { it.stats.trailPx!!.toDouble() }
            val n = tr.size.toDouble()
            val d = n * ts.sumOf { it * it } - ts.sum() * ts.sum()
            val sl = (n * ts.indices.sumOf { ts[it] * xs[it] } - ts.sum() * xs.sum()) / d
            val grow = sl * (ts.max() - ts.min())
            out += if (abs(grow) < 1.0)
                "Elongation stays about %.1f px at every exposure: it comes from optics, defocus or non-star sources, not from sky motion.".format(xs.average())
            else "Elongation grows by %.1f px over the series: sky motion is trailing the stars.".format(grow)
        }

        val last = frames.last()
        val lt = last.requestedExposureNs / 1e9
        out += "Wall/exposure at %.0f s: %.3f".format(lt, last.wallMs / (lt * 1000.0))
        val off = frames.count { f -> f.actualExposureNs != null && abs(f.actualExposureNs - f.requestedExposureNs) > 0.02 * f.requestedExposureNs }
        if (off > 0) out += "$off frame(s) had an exposure that differs from the request by more than 2%."
        return Result(out)
    }
}
