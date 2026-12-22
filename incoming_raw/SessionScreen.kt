package com.astra.app.ui

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.astra.app.PlanViewModel
import com.astra.app.astro.Astro
import com.astra.app.data.SessionEntity
import com.astra.app.session.SessionHub
import com.astra.app.session.SessionService
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object SessionSelection { var id by mutableLongStateOf(0L) }

@Composable
fun SessionScreen(vm: PlanViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val ui by SessionHub.ui.collectAsState()
    val sessions by vm.sessions.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var delete by remember { mutableStateOf<SessionEntity?>(null) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    val running = SessionHub.running
    val ignoring = remember { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }

    ScreenFrame("Sessions", onBack) {
        if (running) {
            Section("Running: ${ui.name}") {
                Text("${ui.state}   task ${ui.taskIndex}/${ui.taskCount}: ${ui.taskTitle}", style = MaterialTheme.typography.bodyMedium)
                if (ui.framesPlanned > 0) LinearProgressIndicator(progress = { (ui.framesDone.toFloat() / ui.framesPlanned).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                InfoLines(listOf(
                    "Frames: ${ui.framesDone}" + if (ui.framesPlanned > 0) " of ${ui.framesPlanned}" else "",
                    if (ui.nextAtMs > 0) "Next: in ${fmtDur(maxOf(0L, ui.nextAtMs - now))} (${Astro.fmt(ui.nextAtMs)})" else "",
                    "Setting: ${fmtSecs(ui.exposureNs)}  ISO ${ui.iso}   sky/scene level %.3f".format(ui.level),
                    "Free %.1f GB   battery ${ui.batteryPct}%%   %.1f C   thermal ${ui.thermal}".format(ui.freeGb, ui.tempC),
                    "Last file: ${ui.lastFrame}",
                ).filter { it.isNotEmpty() }, mono = true)
                if (ui.status.isNotEmpty()) Text(ui.status, color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
                if (ui.warning.isNotEmpty()) Text(ui.warning, color = AstraColors.Amber, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (ui.state == "PAUSED") OutlinedButton(onClick = { SessionService.send(ctx, SessionService.ACTION_RESUME) }) { Text("Resume") }
                    else OutlinedButton(onClick = { SessionService.send(ctx, SessionService.ACTION_PAUSE) }) { Text("Pause") }
                    OutlinedButton(onClick = { SessionService.send(ctx, SessionService.ACTION_CANCEL) }) { Text("Stop") }
                }
                Text("Log", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
                InfoLines(ui.log.takeLast(10), AstraColors.Dim, mono = true)
            }
        }
        if (!ignoring) Section("Reliability") {
            Text("For all-night sessions, exempt ASTRA from battery optimisation so Android does not stop it, and keep the phone charging.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")))
            }) { Text("Allow background use") }
        }
        if (sessions.isEmpty()) Text("No sessions yet. Create one from Astro capture, Startrail, Timelapse or Observatory.", color = AstraColors.Dim)
        sessions.forEach { s ->
            val interrupted = !running && (s.state == "RUNNING" || s.state == "PAUSED")
            val open = SessionSelection.id == s.id
            Section(s.name) {
                val t = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(s.createdMs))
                Text("${s.kind.lowercase()}, created $t", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
                Text((if (interrupted) "INTERRUPTED (was ${s.state})" else s.state) + if (s.message.isNotEmpty()) ": ${s.message}" else "",
                    color = if (s.state == "FAILED" || s.state == "STOPPED" || interrupted) AstraColors.Amber else AstraColors.Ink, style = MaterialTheme.typography.bodySmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val canStart = !running && s.state != "DONE" && s.state != "CANCELED"
                    if (canStart) OutlinedButton(onClick = { vm.startSession(s.id) }) { Text(if (interrupted || s.state == "PAUSED" || s.state == "STOPPED" || s.state == "FAILED") "Resume" else "Start") }
                    OutlinedButton(onClick = { SessionSelection.id = if (open) 0L else s.id }) { Text(if (open) "Hide tasks" else "Tasks") }
                    TextButton(enabled = !(running && ui.sessionId == s.id), onClick = { delete = s }) { Text("Delete", color = AstraColors.Amber) }
                }
                if (open) {
                    val tasks by remember(s.id) { vm.tasksOf(s.id) }.collectAsState(initial = emptyList())
                    val editable = !(running && ui.sessionId == s.id)
                    tasks.forEach { tk ->
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(tk.title, style = MaterialTheme.typography.bodyMedium)
                                    Text(
                                        (if (tk.startMs > 0) "${Astro.fmt(tk.startMs)} to ${if (tk.endMs > 0) Astro.fmt(tk.endMs) else "end of frames"}" else "right after the previous task") +
                                            "   ${tk.state.lowercase()}   ${tk.framesDone}" + if (tk.framesPlanned > 0) "/${tk.framesPlanned}" else "",
                                        color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
                                    if (tk.message.isNotEmpty()) Text(tk.message, color = AstraColors.Amber, style = MaterialTheme.typography.bodySmall)
                                }
                                Switch(checked = tk.enabled, onCheckedChange = { vm.toggleTask(tk) }, enabled = editable)
                            }
                            if (editable && tk.startMs > 0 && tk.state == "PLANNED") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { vm.shiftTask(tk, -15) }) { Text("-15 min") }
                                OutlinedButton(onClick = { vm.shiftTask(tk, 15) }) { Text("+15 min") }
                            }
                        }
                    }
                }
            }
        }
    }
    delete?.let { s ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text("Delete ${s.name}?") },
            text = { Text("Removes the session from the app. You can also delete its photos and RAW files from the phone.") },
            confirmButton = { TextButton(onClick = { vm.deleteSession(s, true); delete = null }) { Text("Delete with files") } },
            dismissButton = {
                Row {
                    TextButton(onClick = { vm.deleteSession(s, false); delete = null }) { Text("Record only") }
                    TextButton(onClick = { delete = null }) { Text("Cancel") }
                }
            },
        )
    }
}
