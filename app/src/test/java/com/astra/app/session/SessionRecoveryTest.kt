package com.astra.app.session

import com.astra.app.data.SessionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionRecoveryTest {

    @Test
    fun reconcileFramesDone_picksHighestConsistentIndex() {
        // Task row was stale (0), but 4 frames were already persisted (idx 0..3)
        assertEquals(4, SessionRecovery.reconcileFramesDone(persistedFramesDone = 0, recordedFrameCount = 4, lastFrameIdx = 3))
        // Task row was ahead or equal
        assertEquals(10, SessionRecovery.reconcileFramesDone(persistedFramesDone = 10, recordedFrameCount = 10, lastFrameIdx = 9))
        // Gap in frame rows where last idx is higher than count
        assertEquals(8, SessionRecovery.reconcileFramesDone(persistedFramesDone = 5, recordedFrameCount = 6, lastFrameIdx = 7))
        // Fresh task
        assertEquals(0, SessionRecovery.reconcileFramesDone(persistedFramesDone = 0, recordedFrameCount = 0, lastFrameIdx = null))
    }

    @Test
    fun restoreAdaptiveSettings_restoresAndClampsLastValues() {
        val (exp, iso) = SessionRecovery.restoreAdaptiveSettings(
            defaultExpNs = 1_000_000_000L,
            defaultIso = 200,
            minExpNs = 100_000L,
            maxExpNs = 8_000_000_000L,
            minIso = 100,
            maxIso = 3200,
            lastExpNs = 4_500_000_000L,
            lastIso = 1600,
        )
        assertEquals(4_500_000_000L, exp)
        assertEquals(1600, iso)
    }

    @Test
    fun restoreAdaptiveSettings_fallsBackToDefaultsWhenMissingOrZero() {
        val (exp, iso) = SessionRecovery.restoreAdaptiveSettings(
            defaultExpNs = 2_000_000_000L,
            defaultIso = 400,
            minExpNs = 100_000L,
            maxExpNs = 8_000_000_000L,
            minIso = 100,
            maxIso = 3200,
            lastExpNs = null,
            lastIso = 0,
        )
        assertEquals(2_000_000_000L, exp)
        assertEquals(400, iso)
    }

    @Test
    fun shouldSkipTaskOnResume_respectsStateAndTimeWindow() {
        assertTrue(SessionRecovery.shouldSkipTaskOnResume(enabled = false, state = "PLANNED", kind = "LIGHTS", endMs = 0L, nowMs = 1000L))
        assertTrue(SessionRecovery.shouldSkipTaskOnResume(enabled = true, state = "DONE", kind = "LIGHTS", endMs = 0L, nowMs = 1000L))
        assertTrue(SessionRecovery.shouldSkipTaskOnResume(enabled = true, state = "SKIPPED", kind = "LIGHTS", endMs = 0L, nowMs = 1000L))
        assertTrue(SessionRecovery.shouldSkipTaskOnResume(enabled = true, state = "RUNNING", kind = "TIMELAPSE", endMs = 1000L, nowMs = 1000L))
        assertFalse(SessionRecovery.shouldSkipTaskOnResume(enabled = true, state = "RUNNING", kind = "CALIB", endMs = 500L, nowMs = 1000L))
        assertFalse(SessionRecovery.shouldSkipTaskOnResume(enabled = true, state = "RUNNING", kind = "LIGHTS", endMs = 2000L, nowMs = 1000L))
    }

    @Test
    fun selectInterruptedSession_returnsMostRecentRunningWhenServiceInactive() {
        val sessions = listOf(
            SessionEntity(id = 1, name = "Old", kind = "ASTRO", state = "DONE", createdMs = 10, updatedMs = 100, folder = "f1", metaJson = "{}"),
            SessionEntity(id = 2, name = "Paused", kind = "ASTRO", state = "PAUSED", createdMs = 20, updatedMs = 200, folder = "f2", metaJson = "{}"),
            SessionEntity(id = 3, name = "Killed1", kind = "ASTRO", state = "RUNNING", createdMs = 30, updatedMs = 300, folder = "f3", metaJson = "{}"),
            SessionEntity(id = 4, name = "Killed2", kind = "TIMELAPSE", state = "RUNNING", createdMs = 40, updatedMs = 400, folder = "f4", metaJson = "{}"),
        )
        assertEquals(4L, SessionRecovery.selectInterruptedSession(sessions, isServiceRunning = false)?.id)
        assertNull(SessionRecovery.selectInterruptedSession(sessions, isServiceRunning = true))
    }

    @Test
    fun resolveServiceStartAction_handlesProcessDeathAndStaleActions() {
        // System restarts service with null intent after process death
        assertEquals(
            ServiceRecoveryDecision.StartSession(42L),
            SessionRecovery.resolveServiceStartAction(null, 0L, persistedActiveSessionId = 42L, isRunnerActive = false),
        )
        // System restarts service with null intent when no session was active
        assertEquals(
            ServiceRecoveryDecision.StopSelf,
            SessionRecovery.resolveServiceStartAction(null, 0L, persistedActiveSessionId = 0L, isRunnerActive = false),
        )
        // Stale ACTION_PAUSE after process death stops cleanly instead of hanging
        assertEquals(
            ServiceRecoveryDecision.StopSelf,
            SessionRecovery.resolveServiceStartAction(SessionService.ACTION_PAUSE, 0L, persistedActiveSessionId = 42L, isRunnerActive = false),
        )
        // Stale ACTION_RESUME after process death resumes the active session
        assertEquals(
            ServiceRecoveryDecision.StartSession(42L),
            SessionRecovery.resolveServiceStartAction(SessionService.ACTION_RESUME, 0L, persistedActiveSessionId = 42L, isRunnerActive = false),
        )
        // Active runner receives pause/resume/cancel
        assertEquals(
            ServiceRecoveryDecision.ForwardPause,
            SessionRecovery.resolveServiceStartAction(SessionService.ACTION_PAUSE, 0L, persistedActiveSessionId = 42L, isRunnerActive = true),
        )
    }
}
