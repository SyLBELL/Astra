package com.astra.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.astra.app.session.SessionService
import kotlinx.coroutines.launch

/** Creates a session, asks for the notification permission once, and starts the foreground service. */
@Composable
fun rememberStarter(onStarted: () -> Unit, onFailure: () -> Unit = {}, create: suspend () -> Long): () -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val createNow by rememberUpdatedState(create)
    val go: () -> Unit = {
        scope.launch {
            try {
                val id = createNow()
                SessionService.startSession(ctx, id)
                onStarted()
            } catch (e: Exception) {
                onFailure()
                Toast.makeText(ctx, "Could not start: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
    }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { go() }
    return {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            perm.launch(Manifest.permission.POST_NOTIFICATIONS)
        else go()
    }
}

fun <T> stepIn(list: List<T>, cur: T, d: Int): T {
    val i = list.indexOf(cur).let { if (it < 0) 0 else it }
    return list[(i + d).coerceIn(0, list.size - 1)]
}
