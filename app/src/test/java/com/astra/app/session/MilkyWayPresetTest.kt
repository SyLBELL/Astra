package com.astra.app.session

import org.junit.Assert.assertEquals
import org.junit.Test

class MilkyWayPresetTest {
    private val stops = listOf(1_000_000_000L, 2_000_000_000L, 4_000_000_000L, 8_000_000_000L, 15_000_000_000L)

    @Test fun respectsOpticalAndPresetLimits() {
        assertEquals(4_000_000_000L, MilkyWayPreset.shutterLimit(stops, 6.0, 1L))
        assertEquals(8_000_000_000L, MilkyWayPreset.shutterLimit(stops, 20.0, 1L))
    }

    @Test fun handlesUnknownOpticsAndShortHardwareRanges() {
        assertEquals(4_000_000_000L, MilkyWayPreset.shutterLimit(stops, null, 1L))
        assertEquals(1L, MilkyWayPreset.shutterLimit(emptyList(), Double.NaN, 1L))
    }
}
