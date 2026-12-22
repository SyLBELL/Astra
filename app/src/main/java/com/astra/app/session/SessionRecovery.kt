package com.astra.app.session

import com.astra.app.data.SessionEntity

sealed class ServiceRecoveryDecision {
    data class StartSession(val sessionId: Long) : ServiceRecoveryDecision()
    data object ForwardPause : ServiceRecoveryDecision()
    data object ForwardResume : ServiceRecoveryDecision()
    data object ForwardCancel : ServiceRecoveryDecision()
    data object StopSelf : ServiceRecoveryDecision()
}

/**
 * Pure recovery helpers for resuming an interrupted capture session after Android process death.
 */
object SessionRecovery {

    /**
     * Reconciles the task's persisted [persistedFramesDone] with the actual rows in the frames table
     * so an interrupted task never overwrites or duplicates already-saved frames.
     */
    fun reconcileFramesDone(
        persistedFramesDone: Int,
        recordedFrameCount: Int,
        lastFrameIdx: Int?,
    ): Int {
        val fromIdx = if (lastFrameIdx != null && lastFrameIdx >= 0) lastFrameIdx + 1 else 0
        return maxOf(0, persistedFramesDone, recordedFrameCount, fromIdx)
    }

    /**
     * Restores adapted exposure and ISO from the last captured frame when resuming an adaptive task.
     */
    fun restoreAdaptiveSettings(
        defaultExpNs: Long,
        defaultIso: Int,
        minExpNs: Long,
        maxExpNs: Long,
        minIso: Int,
        maxIso: Int,
        lastExpNs: Long?,
        lastIso: Int?,
    ): Pair<Long, Int> {
        val loExp = minOf(minExpNs, maxExpNs)
        val hiExp = maxOf(minExpNs, maxExpNs)
        val loIso = minOf(minIso, maxIso)
        val hiIso = maxOf(minIso, maxIso)
        val exp = (lastExpNs?.takeIf { it > 0L } ?: defaultExpNs).coerceIn(loExp, hiExp)
        val iso = (lastIso?.takeIf { it > 0 } ?: defaultIso).coerceIn(loIso, hiIso)
        return exp to iso
    }

    /**
     * Determines whether a task should be skipped when resuming a session.
     */
    fun shouldSkipTaskOnResume(
        enabled: Boolean,
        state: String,
        kind: String,
        endMs: Long,
        nowMs: Long,
    ): Boolean {
        if (!enabled || state == "DONE" || state == "SKIPPED") return true
        return kind != "CALIB" && endMs > 0L && nowMs >= endMs
    }

    /**
     * Finds the most recent session that was killed mid-run (state == "RUNNING" while the service is not active).
     */
    fun selectInterruptedSession(
        sessions: List<SessionEntity>,
        isServiceRunning: Boolean,
    ): SessionEntity? {
        if (isServiceRunning) return null
        return sessions
            .filter { it.state == "RUNNING" }
            .maxByOrNull { it.updatedMs }
    }

    /**
     * Resolves what [SessionService.onStartCommand] should do for incoming or system-restarted intents.
     */
    fun resolveServiceStartAction(
        action: String?,
        intentSessionId: Long,
        persistedActiveSessionId: Long,
        isRunnerActive: Boolean,
    ): ServiceRecoveryDecision = when (action) {
        SessionService.ACTION_START -> {
            val targetId = if (intentSessionId > 0L) intentSessionId else persistedActiveSessionId
            if (targetId > 0L) ServiceRecoveryDecision.StartSession(targetId) else ServiceRecoveryDecision.StopSelf
        }
        SessionService.ACTION_PAUSE -> {
            if (isRunnerActive) ServiceRecoveryDecision.ForwardPause else ServiceRecoveryDecision.StopSelf
        }
        SessionService.ACTION_RESUME -> {
            when {
                isRunnerActive -> ServiceRecoveryDecision.ForwardResume
                persistedActiveSessionId > 0L -> ServiceRecoveryDecision.StartSession(persistedActiveSessionId)
                else -> ServiceRecoveryDecision.StopSelf
            }
        }
        SessionService.ACTION_CANCEL -> {
            if (isRunnerActive) ServiceRecoveryDecision.ForwardCancel else ServiceRecoveryDecision.StopSelf
        }
        null -> {
            if (persistedActiveSessionId > 0L) ServiceRecoveryDecision.StartSession(persistedActiveSessionId)
            else ServiceRecoveryDecision.StopSelf
        }
        else -> if (isRunnerActive) ServiceRecoveryDecision.ForwardResume else ServiceRecoveryDecision.StopSelf
    }
}
