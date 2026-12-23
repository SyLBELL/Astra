package com.astra.app.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class CaptureDelayTest {
    @Test
    fun roundsUpUntilDeadline() {
        assertEquals(10, CaptureDelay.secondsRemaining(10_000L, 0L))
        assertEquals(10, CaptureDelay.secondsRemaining(10_000L, 1L))
        assertEquals(9, CaptureDelay.secondsRemaining(10_000L, 1_000L))
        assertEquals(1, CaptureDelay.secondsRemaining(10_000L, 9_999L))
        assertEquals(0, CaptureDelay.secondsRemaining(10_000L, 10_000L))
        assertEquals(0, CaptureDelay.secondsRemaining(10_000L, 11_000L))
    }
}
