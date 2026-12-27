package com.astra.app.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class ShutterStepTest {
    private val stops = listOf(250_000L, 500_000L, 250_000_000L, 500_000_000L, 4_000_000_000L, 8_000_000_000L)

    @Test fun stepsToEndpointsWithoutWrapping() {
        assertEquals(250_000L, Stops.stepShutter(stops, 500_000L, -1))
        assertEquals(250_000L, Stops.stepShutter(stops, 250_000L, -1))
        assertEquals(8_000_000_000L, Stops.stepShutter(stops, 8_000_000_000L, 1))
    }

    @Test fun stepsFromNonstandardPreset() {
        assertEquals(4_000_000_000L, Stops.stepShutter(stops, 5_000_000_000L, -1))
        assertEquals(8_000_000_000L, Stops.stepShutter(stops, 5_000_000_000L, 1))
    }
}
