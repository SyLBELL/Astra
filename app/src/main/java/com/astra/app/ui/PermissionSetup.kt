package com.astra.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

internal fun Context.hasPermission(permission: String): Boolean =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

internal fun Context.batteryUnrestricted(): Boolean =
    getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

internal fun Context.openAppSettings() {
    try {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    } catch (_: Exception) { }
}

/** Opens the system confirmation only after an explicit user action. */
internal fun Context.requestBatteryExemption() {
    try {
        startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    } catch (_: Exception) {
        try {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: Exception) { openAppSettings() }
    }
}

@Composable
fun PermissionSetup(resumeVersion: Int, onContinue: () -> Unit, onClose: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++ }
    // Re-read system state after permission dialogs. The activity also recomposes on resume.
    val cameraGranted = remember(refresh, resumeVersion) { ctx.hasPermission(Manifest.permission.CAMERA) }
    val notificationGranted = remember(refresh, resumeVersion) {
        Build.VERSION.SDK_INT < 33 || ctx.hasPermission(Manifest.permission.POST_NOTIFICATIONS)
    }
    val locationGranted = remember(refresh, resumeVersion) {
        ctx.hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) || ctx.hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    val batteryGranted = remember(refresh, resumeVersion) { ctx.batteryUnrestricted() }

    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Set up ASTRA", style = MaterialTheme.typography.headlineMedium)
        Text("Review access for camera capture and long sessions. You can change these settings later in About.")
        PermissionItem("Camera", "Required to preview and capture images.", cameraGranted) {
            camera.launch(Manifest.permission.CAMERA)
        }
        if (Build.VERSION.SDK_INT >= 33) PermissionItem(
            "Notifications", "Optional. Shows session status while capture runs.", notificationGranted
        ) { notifications.launch(Manifest.permission.POST_NOTIFICATIONS) }
        PermissionItem("Location", "Optional. Use GPS for Observatory planning. Approximate location is accepted.", locationGranted) {
            location.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        }
        PermissionItem("Background battery use", "Optional. Allow unrestricted battery use for long sessions. Android may still stop background work.", batteryGranted) {
            ctx.requestBatteryExemption()
        }
        OutlinedButton(onClick = { ctx.openAppSettings() }) { Text("Open app settings") }
        Button(onClick = onContinue, enabled = cameraGranted, modifier = Modifier.fillMaxWidth()) { Text("Continue to camera") }
        if (onClose != null) TextButton(onClick = onClose) { Text("Close setup") }
    }
}

@Composable
private fun PermissionItem(title: String, description: String, granted: Boolean, onRequest: () -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(description, style = MaterialTheme.typography.bodyMedium)
            if (granted) Text("Enabled", color = MaterialTheme.colorScheme.primary)
            else OutlinedButton(onClick = onRequest) { Text("Allow") }
        }
    }
}
