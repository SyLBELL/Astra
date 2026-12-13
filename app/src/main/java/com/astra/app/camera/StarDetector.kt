package com.astra.app.camera

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

class Star(
    val x: Float,
    val y: Float,
    /** Peak height above the background. */
    val peak: Float,
    val flux: Float,
    /** Half-flux radius in pixels of the analysed frame. */
    val hfr: Float,
    val sigmaMajor: Float,
    val sigmaMinor: Float,
    val saturated: Boolean,
)

class StarField(val stars: List<Star>, val background: Float, val noise: Float, val energy: Float)

/**
 * Small, dependency-free star finder: local maxima above a robust noise threshold,
 * then flux-weighted centroid, HFR and second moments (roundness / trailing).
 */
object StarDetector {
    fun detect(
        luma: FloatArray, w: Int, h: Int,
        satLevel: Float, minPeakAbove: Float,
        maxStars: Int = 40, sigmaK: Float = 6f, radius: Int = 7, withEnergy: Boolean = true,
    ): StarField {
        // Background (median) and noise (MAD) from a sparse sample.
        val step = 4
        val cols = (w + step - 1) / step
        val rows = (h + step - 1) / step
        val sample = FloatArray(cols * rows)
        var k = 0
        var sy = 0
        while (sy < h) {
            var sx = 0
            while (sx < w) {
                sample[k++] = luma[sy * w + sx]
                sx += step
            }
            sy += step
        }
        sample.sort()
        val bg = sample[k / 2]
        // Noise from differences of neighbouring pixels: smooth scene structure cancels out, so this
        // measures pixel noise instead of scene contrast. MAD of a difference of two samples = 0.9539 sigma.
        var m = 0
        var ny = 0
        while (ny < h) {
            var nx = 0
            while (nx + 1 < w) {
                sample[m++] = abs(luma[ny * w + nx] - luma[ny * w + nx + 1])
                nx += step
            }
            ny += step
        }
        java.util.Arrays.sort(sample, 0, m)
        val sigma = max(1.0485f * sample[m / 2], 0.5f)
        val thr = bg + max(sigmaK * sigma, minPeakAbove)

        // Local maxima (strict against earlier neighbours, non-strict against later ones).
        val margin = radius + 1
        val cand = ArrayList<Int>()
        scan@ for (y in margin until h - margin) {
            val row = y * w
            for (x in margin until w - margin) {
                val v = luma[row + x]
                if (v <= thr) continue
                if (v <= luma[row + x - 1] || v <= luma[row - w + x - 1] || v <= luma[row - w + x] || v <= luma[row - w + x + 1]) continue
                if (v < luma[row + x + 1] || v < luma[row + w + x - 1] || v < luma[row + w + x] || v < luma[row + w + x + 1]) continue
                cand.add(row + x)
                if (cand.size >= 600) break@scan
            }
        }
        cand.sortByDescending { luma[it] }

        val stars = ArrayList<Star>()
        val minSep2 = (radius * radius).toFloat()
        val r2 = radius * radius
        for (idx in cand) {
            if (stars.size >= maxStars) break
            val cx = idx % w
            val cy = idx / w
            var near = false
            for (s in stars) {
                val dx = s.x - cx
                val dy = s.y - cy
                if (dx * dx + dy * dy < minSep2) { near = true; break }
            }
            if (near) continue
            val peakV = luma[idx] - bg
            val nb = (luma[idx - 1] + luma[idx + 1] + luma[idx - w] + luma[idx + w]) * 0.25f - bg
            if (nb < 0.12f * peakV) continue // single hot pixel, not a star

            var f = 0.0
            var sumX = 0.0
            var sumY = 0.0
            for (dy in -radius..radius) {
                for (dx in -radius..radius) {
                    if (dx * dx + dy * dy > r2) continue
                    val d = luma[(cy + dy) * w + cx + dx] - bg - sigma
                    if (d > 0f) {
                        f += d
                        sumX += d * dx
                        sumY += d * dy
                    }
                }
            }
            if (f <= 0.0) continue
            val mx = (sumX / f).toFloat()
            val my = (sumY / f).toFloat()
            var hr = 0.0
            var ixx = 0.0
            var iyy = 0.0
            var ixy = 0.0
            for (dy in -radius..radius) {
                for (dx in -radius..radius) {
                    if (dx * dx + dy * dy > r2) continue
                    val d = luma[(cy + dy) * w + cx + dx] - bg - sigma
                    if (d > 0f) {
                        val ex = dx - mx
                        val ey = dy - my
                        hr += d * sqrt(ex * ex + ey * ey)
                        ixx += d * ex * ex
                        iyy += d * ey * ey
                        ixy += d * ex * ey
                    }
                }
            }
            val vxx = (ixx / f).toFloat()
            val vyy = (iyy / f).toFloat()
            val vxy = (ixy / f).toFloat()
            val mean = (vxx + vyy) / 2f
            val diff = sqrt(((vxx - vyy) / 2f) * ((vxx - vyy) / 2f) + vxy * vxy)
            val l1 = mean + diff
            val l2 = max(mean - diff, 0.05f)
            stars.add(
                Star(
                    x = cx + mx, y = cy + my, peak = peakV, flux = f.toFloat(),
                    hfr = (hr / f).toFloat(),
                    sigmaMajor = sqrt(max(l1, 0.05f)), sigmaMinor = sqrt(l2),
                    saturated = luma[idx] >= satLevel,
                )
            )
        }

        // "Star energy": sum of squared excess above the noise floor. It grows when star light
        // concentrates into fewer pixels, so it peaks at best focus even if blobs are too big to resolve.
        var energy = 0.0
        if (withEnergy) {
            val t = bg + 3f * sigma
            for (i in 0 until w * h) {
                val d = luma[i] - t
                if (d > 0f) energy += (d * d).toDouble()
            }
        }
        return StarField(stars, bg, sigma, (energy / 1000.0).toFloat())
    }
}
