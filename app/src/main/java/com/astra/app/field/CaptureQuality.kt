package com.astra.app.field

import android.content.Context
import com.astra.app.camera.RawStats
import com.astra.app.camera.LumaStats
import kotlin.math.abs
import kotlin.math.hypot

data class QualitySample(val level: Float, val clip: Float, val stars: Int?, val hfr: Float?, val positions: List<Pair<Float,Float>> = emptyList())
data class QualityAlert(val reason: String, val consecutive: Int)

/** Relative checks require a stable initial scene. Motion is image displacement, not proof of tripod movement. */
class CaptureQualityGuard {
    private var baseline: QualitySample? = null
    private var bad = 0
    private var lastReason = ""
    fun inspect(s: QualitySample): QualityAlert? {
        val b = baseline
        if (b == null) { baseline = s; return null }
        val shift = displacement(b.positions, s.positions)
        val reason = when {
            s.clip > .05f -> "High clipping"
            b.level > .015f && s.level < b.level * .25f -> "Scene darkened or lens covered"
            b.stars != null && b.stars >= 6 && s.stars != null && s.stars < b.stars * .4f -> "Star count dropped (clouds or obstruction possible)"
            b.hfr != null && b.hfr > 0 && s.hfr != null && s.hfr > b.hfr * 1.6f -> "Star focus or trailing worsened"
            shift != null && shift > .035f -> "Image shifted; check tripod or tracking"
            else -> ""
        }
        bad = if (reason.isEmpty()) 0 else if (reason == lastReason) bad+1 else 1
        lastReason=reason
        if (bad >= 2) {
            baseline = s; bad = 0; lastReason = ""
            return QualityAlert(reason, 2)
        }
        return null
    }
    private fun displacement(a: List<Pair<Float,Float>>, b: List<Pair<Float,Float>>): Float? {
        if (a.size < 4 || b.size < 4) return null
        var best = 0; var result: Float? = null
        for (p in a.take(8)) for (q in b.take(8)) {
            val dx=q.first-p.first; val dy=q.second-p.second
            val count = a.count { x -> b.any { y -> hypot((x.first+dx-y.first).toDouble(), (x.second+dy-y.second).toDouble()) < .012 } }
            if (count > best) { best=count; result=hypot(dx,dy) }
        }
        return result.takeIf { best >= 4 }
    }
    companion object {
        fun sample(raw: RawStats?, jpeg: LumaStats?, range: Float): QualitySample? = when {
            raw != null -> QualitySample(raw.bgDn/range,raw.clipFrac,raw.starCount,raw.hfrPx,raw.positions)
            jpeg != null -> QualitySample(jpeg.level,jpeg.clipFrac,null,null)
            else -> null
        }
    }
}

object QualityEvents {
    fun add(ctx: Context, session: Long, message: String) {
        val p=ctx.getSharedPreferences("quality_events",Context.MODE_PRIVATE)
        val lines=p.getString("$session", "")!!.lineSequence().filter { it.isNotBlank() }.toList().takeLast(99)
        p.edit().putString("$session",(lines + "${System.currentTimeMillis()}: $message").joinToString("\n")).apply()
    }
    fun read(ctx: Context, session: Long) = ctx.getSharedPreferences("quality_events",Context.MODE_PRIVATE).getString("$session", "").orEmpty().lines().filter { it.isNotBlank() }
}
