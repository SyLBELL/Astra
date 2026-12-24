package com.astra.app.camera

import kotlin.math.abs
import kotlin.math.ln

/** Selectable shutter/ISO values, always filtered through the real hardware limits. */
object Stops {
    private val SHUTTER_SEC = listOf(
        1 / 4000.0, 1 / 2000.0, 1 / 1000.0, 1 / 500.0, 1 / 250.0, 1 / 125.0, 1 / 60.0, 1 / 30.0, 1 / 15.0,
        1 / 8.0, 1 / 4.0, 1 / 2.0, 1.0, 2.0, 4.0, 8.0, 15.0, 20.0, 25.0, 30.0,
    )
    private val ISO = listOf(50, 100, 200, 400, 640, 800, 1000, 1250, 1600, 2000, 3200, 6400, 10240)

    fun shutterNs(lim: Limits): List<Long> =
        SHUTTER_SEC.map { (it * 1e9).toLong() }.filter { it in lim.exposureMinNs..lim.exposureMaxNs }
            .ifEmpty { listOf(lim.exposureMinNs, lim.exposureMaxNs).distinct() }

    fun iso(lim: Limits): List<Int> =
        ISO.filter { it in lim.isoMin..lim.isoMax }.ifEmpty { listOf(lim.isoMin, lim.isoMax).distinct() }

    /** Step from the current value even when a preset falls between listed stops. */
    fun stepShutter(stops: List<Long>, current: Long, direction: Int): Long {
        require(stops.isNotEmpty())
        return if (direction < 0) stops.lastOrNull { it < current } ?: stops.first()
        else stops.firstOrNull { it > current } ?: stops.last()
    }

    fun nearestIdx(stops: List<Long>, v: Long): Int =
        stops.indices.minByOrNull { abs(ln(stops[it].toDouble() / v)) } ?: 0

    fun nearestIdxI(stops: List<Int>, v: Int): Int =
        stops.indices.minByOrNull { abs(ln(stops[it].toDouble() / v)) } ?: 0
}
