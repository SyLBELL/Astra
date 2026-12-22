package com.astra.app.camera

import android.graphics.BitmapFactory
import kotlin.math.log2
import kotlin.math.max
import kotlin.math.pow

/** Histogram statistics of a JPEG (luma 0..255), computed on a 1/8 size decode. Used for exposure metering. */
class LumaStats(
    val p5: Float, val p50: Float, val p95: Float, val p99: Float,
    val mean: Float, val clipFrac: Float, val blackFrac: Float,
) {
    /** log2 of the linear median luma (display gamma 2.2); 0.18 grey is about -2.5 */
    val medianEv: Float get() = log2(max(1e-4, (p50 / 255.0).pow(2.2))).toFloat()
    /** median as a 0..1 display level */
    val level: Float get() = p50 / 255f

    companion object {
        fun fromJpeg(bytes: ByteArray): LumaStats? {
            val o = BitmapFactory.Options().apply { inSampleSize = 8 }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) ?: return null
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            bmp.recycle()
            val hist = IntArray(256)
            var sum = 0L
            for (c in px) {
                val y = (0.299f * ((c shr 16) and 255) + 0.587f * ((c shr 8) and 255) + 0.114f * (c and 255)).toInt().coerceIn(0, 255)
                hist[y]++
                sum += y
            }
            val n = px.size.toFloat()
            fun pct(p: Float): Float {
                var acc = 0
                val target = p * n
                for (i in 0..255) { acc += hist[i]; if (acc >= target) return i.toFloat() }
                return 255f
            }
            var clip = 0
            var dark = 0
            for (i in 250..255) clip += hist[i]
            for (i in 0..5) dark += hist[i]
            return LumaStats(pct(0.05f), pct(0.5f), pct(0.95f), pct(0.99f), sum / n, clip / n, dark / n)
        }
    }
}
