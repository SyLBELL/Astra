package com.astra.app.camera

import android.media.Image
import java.nio.ByteOrder
import kotlin.math.max

class RawStats(
    val bgDn: Float,
    val noiseDn: Float,
    val clipFrac: Float,
    val starCount: Int,
    val satStars: Int,
    /** Median star HFR in sensor pixels. */
    val hfrPx: Float?,
    val roundness: Float?,
    /** Median elongation (major minus minor FWHM) in sensor pixels. */
    val trailPx: Float?,
    val positions: List<Pair<Float, Float>> = emptyList(),
)

class FrameReport(
    val stats: RawStats,
    val requestedExposureNs: Long,
    val actualExposureNs: Long?,
    val requestedIso: Int,
    val actualIso: Int?,
    val wallMs: Long,
    val savedAs: String?,
)

/**
 * Analyses one full RAW frame: 2x2 binned luminance (stars are only a few pixels wide),
 * then background, noise, clipping and star shape statistics. Works on the Image directly;
 * only one binned float buffer (about 12 MB for 12 MP) is kept.
 */
class RawAnalyzer(private val black: Float, private val white: Float) {
    private var buf = FloatArray(0)

    fun analyze(image: Image): RawStats {
        val plane = image.planes[0]
        val w = image.width
        val h = image.height
        val sb = plane.buffer.order(ByteOrder.nativeOrder()).asShortBuffer()
        val stride = plane.rowStride / 2
        val bw = w / 2
        val bh = h / 2
        if (buf.size != bw * bh) buf = FloatArray(bw * bh)
        val range = white - black
        val clipLevel = black + 0.97f * range
        var clip = 0L
        for (by in 0 until bh) {
            val r0 = (2 * by) * stride
            val r1 = r0 + stride
            val o = by * bw
            for (bx in 0 until bw) {
                val x = 2 * bx
                val a = sb.get(r0 + x).toInt() and 0xFFFF
                val b = sb.get(r0 + x + 1).toInt() and 0xFFFF
                val c = sb.get(r1 + x).toInt() and 0xFFFF
                val d = sb.get(r1 + x + 1).toInt() and 0xFFFF
                if (a > clipLevel) clip++
                if (b > clipLevel) clip++
                if (c > clipLevel) clip++
                if (d > clipLevel) clip++
                buf[o + bx] = (a + b + c + d) * 0.25f - black
            }
        }
        val field = StarDetector.detect(
            buf, bw, bh,
            satLevel = 0.97f * range, minPeakAbove = max(8f, 0.01f * range),
            maxStars = 60, sigmaK = 6f, radius = 8, withEnergy = false,
        )
        val good = field.stars.filter { !it.saturated }
        fun med(v: List<Float>): Float? = if (v.isEmpty()) null else v.sorted()[v.size / 2]
        return RawStats(
            bgDn = field.background,
            noiseDn = field.noise,
            clipFrac = clip.toFloat() / (w.toLong() * h).toFloat(),
            starCount = field.stars.size,
            satStars = field.stars.count { it.saturated },
            hfrPx = med(good.map { it.hfr })?.times(2f),
            roundness = med(good.map { it.sigmaMinor / it.sigmaMajor }),
            trailPx = if (good.size >= 3) med(good.map { (it.sigmaMajor - it.sigmaMinor) * 2.355f * 2f }) else null,
            positions = good.sortedByDescending { it.peak }.take(15).map { it.x / bw to it.y / bh },
        )
    }
}
