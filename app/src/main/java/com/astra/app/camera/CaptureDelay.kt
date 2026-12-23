package com.astra.app.camera

/** Delay applied once before a user-triggered exposure or a new session. */
object CaptureDelay {
    const val DURATION_MS = 10_000L

    fun secondsRemaining(deadlineMs: Long, nowMs: Long): Int =
        ((deadlineMs - nowMs).coerceAtLeast(0L) + 999L).div(1000L).toInt()
}
