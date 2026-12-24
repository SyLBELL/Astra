package com.astra.app.session

/** Starting shutter limit for a stationary camera. Optical estimates are approximate. */
object MilkyWayPreset {
    fun shutterLimit(stops: List<Long>, opticalSeconds: Double?, hardwareMinNs: Long): Long {
        val opticalCap = opticalSeconds?.takeIf { it.isFinite() && it > 0 } ?: 6.0
        val capNs = (minOf(8.0, opticalCap) * 1e9).toLong()
        return stops.filter { it <= capNs }.maxOrNull() ?: hardwareMinNs
    }
}
