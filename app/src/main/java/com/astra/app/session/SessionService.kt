package com.astra.app.session

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.astra.app.AstraApp
import com.astra.app.MainActivity
import com.astra.app.astro.Astro
import com.astra.app.data.AstraDb
import com.astra.app.data.AstraPrefs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Foreground service (type camera) that owns the camera and runs a session while the screen is off. */
class SessionService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var notifier: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (val decision = SessionRecovery.resolveServiceStartAction(
            action = intent?.action,
            intentSessionId = intent?.getLongExtra(EXTRA_ID, 0L) ?: 0L,
            persistedActiveSessionId = AstraPrefs.activeSessionId,
            isRunnerActive = SessionHub.runner != null,
        )) {
            is ServiceRecoveryDecision.StartSession -> start(decision.sessionId)
            ServiceRecoveryDecision.ForwardPause -> SessionHub.runner?.pauseReq = true
            ServiceRecoveryDecision.ForwardResume -> SessionHub.runner?.pauseReq = false
            ServiceRecoveryDecision.ForwardCancel -> SessionHub.runner?.requestCancel()
            ServiceRecoveryDecision.StopSelf -> if (job == null) stopSelf()
        }
        return START_STICKY
    }

    private fun start(id: Long) {
        if (job?.isActive == true || id == 0L) return
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, build("Starting session", "", 0), ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
        } catch (e: Exception) {
            AstraPrefs.activeSessionId = 0L
            val pending = SessionHub.ui.value
            if (pending.sessionId == id) SessionHub.ui.value = pending.copy(serviceActive = false, state = "PAUSED", status = "Could not start camera service")
            scope.launch {
                val db = AstraDb.get(applicationContext)
                db.sessions().get(id)?.let { db.sessions().update(it.copy(state = "PAUSED", message = "Could not start the camera service: ${e.message}. Open ASTRA and press Resume.")) }
            }
            stopSelf()
            return
        }
        SessionHub.alert = { title, text -> alert(title, text) }
        SessionHub.previewEngine?.stop()
        // Publish ownership before switching the UI back to Camera. This prevents the preview
        // engine and the foreground session engine from racing to open Camera2.
        SessionHub.ui.value = RunnerUi(sessionId = id, serviceActive = true, state = "RUNNING", status = "Starting camera…")
        val runner = SessionRunner(applicationContext, id)
        SessionHub.runner = runner
        notifier = scope.launch {
            while (true) {
                val u = SessionHub.ui.value
                val line = buildString {
                    append(u.taskTitle)
                    if (u.framesPlanned > 0) append("  ${u.framesDone}/${u.framesPlanned}") else if (u.framesDone > 0) append("  ${u.framesDone} frames")
                }
                getSystemService(NotificationManager::class.java).notify(NOTIF_ID, build(u.name.ifEmpty { "ASTRA session" } + if (u.state == "PAUSED") " (paused)" else "", line + "\n" + u.status, u.framesDone))
                delay(4000)
            }
        }
        job = scope.launch {
            var result = "FAILED"
            try {
                result = runner.run()
            } catch (e: CancellationException) {
                result = "PAUSED"
            } finally {
                val last = SessionHub.ui.value
                if (last.sessionId == id) SessionHub.ui.value = last.copy(
                    serviceActive = false,
                    state = if (last.state == "RUNNING") result else last.state,
                )
                SessionHub.runner = null
                SessionHub.alert = null
                notifier?.cancel()
                val nm = getSystemService(NotificationManager::class.java)
                nm.notify(NOTIF_DONE, NotificationCompat.Builder(applicationContext, AstraApp.CH_ALERT)
                    .setSmallIcon(android.R.drawable.ic_menu_camera)
                    .setContentTitle("ASTRA session $result")
                    .setContentText(SessionHub.ui.value.name + " " + SessionHub.ui.value.status)
                    .setContentIntent(openApp()).setAutoCancel(true).build())
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun openApp(): PendingIntent =
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun action(act: String, label: String): NotificationCompat.Action {
        val pi = PendingIntent.getService(this, act.hashCode(), Intent(this, SessionService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Action.Builder(0, label, pi).build()
    }

    private fun build(title: String, text: String, progress: Int): Notification =
        NotificationCompat.Builder(this, AstraApp.CH_SESSION)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(title)
            .setContentText(text.lineSequence().firstOrNull() ?: "")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(openApp())
            .addAction(action(ACTION_PAUSE, "Pause")).addAction(action(ACTION_RESUME, "Resume")).addAction(action(ACTION_CANCEL, "Stop"))
            .build()

    private fun alert(title: String, text: String) {
        getSystemService(NotificationManager::class.java).notify(
            NOTIF_ALERT,
            NotificationCompat.Builder(applicationContext, AstraApp.CH_ALERT).setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle(title).setContentText(text).setContentIntent(openApp()).setAutoCancel(true).build(),
        )
    }

    override fun onDestroy() {
        SessionHub.runner?.pauseReq = false
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "astra.START"
        const val ACTION_PAUSE = "astra.PAUSE"
        const val ACTION_RESUME = "astra.RESUME"
        const val ACTION_CANCEL = "astra.CANCEL"
        const val EXTRA_ID = "sessionId"
        private const val NOTIF_ID = 4101
        private const val NOTIF_DONE = 4102
        private const val NOTIF_ALERT = 4103

        fun startSession(ctx: Context, sessionId: Long) {
            val previous = SessionHub.ui.value
            if (previous.serviceActive) return
            SessionHub.ui.value = RunnerUi(sessionId = sessionId, serviceActive = true, state = "RUNNING", status = "Starting camera…")
            val i = Intent(ctx, SessionService::class.java).setAction(ACTION_START).putExtra(EXTRA_ID, sessionId)
            try {
                ctx.startForegroundService(i)
            } catch (e: Exception) {
                SessionHub.ui.value = previous
                throw e
            }
        }
        fun send(ctx: Context, action: String) {
            if (SessionHub.running) ctx.startService(Intent(ctx, SessionService::class.java).setAction(action))
        }
    }
}
