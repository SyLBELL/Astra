package com.astra.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.astra.app.device.ExperimentLog
import com.astra.app.session.SessionHub
import com.astra.app.session.SessionRecovery
import com.astra.app.ui.AboutScreen
import com.astra.app.ui.AstraTheme
import com.astra.app.ui.CameraScreen
import com.astra.app.ui.GalleryScreen
import com.astra.app.ui.ProbeScreen
import com.astra.app.ui.AstroCaptureScreen
import com.astra.app.ui.ObservatoryScreen
import com.astra.app.ui.SessionScreen
import com.astra.app.ui.SessionSelection
import com.astra.app.ui.StackingScreen
import com.astra.app.ui.StartrailScreen
import com.astra.app.ui.TimelapseScreen
import com.astra.app.ui.rememberStarter

enum class Screen { CAMERA, GALLERY, HARDWARE, LONG_EXPOS, OBSERVATORY, SESSIONS, STACKING, STARTRAIL, TIMELAPSE, ABOUT }
enum class CaptureMode(val label: String) { LONG_EXPOS("Long Expos"), STARTRAIL("Star trail"), TIMELAPSE("Timelapse") }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        setContent {
            AstraTheme {
                var granted by remember {
                    mutableStateOf(
                        ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) ==
                            PackageManager.PERMISSION_GRANTED
                    )
                }
                val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (granted) {
                        var screen by remember { mutableStateOf(Screen.CAMERA) }
                        var captureMode by remember { mutableStateOf<CaptureMode?>(null) }
                        var recoveryDismissed by remember { mutableStateOf(false) }
                        val plan = viewModel<PlanViewModel>()
                        val proc = viewModel<ProcViewModel>()
                        val obs = viewModel<ObsViewModel>()
                        val cameraVm = viewModel<CameraViewModel>()
                        val startPlanned = rememberStarter({ screen = Screen.CAMERA }, { cameraVm.engine.start() }) {
                            val id = when (captureMode) {
                                CaptureMode.LONG_EXPOS -> plan.createAstro()
                                CaptureMode.STARTRAIL -> plan.createTrail()
                                CaptureMode.TIMELAPSE -> plan.createLapse()
                                null -> error("Choose a capture mode first")
                            }
                            cameraVm.engine.stop()
                            id
                        }
                        val sessions by plan.sessions.collectAsState()
                        val interrupted = if (recoveryDismissed) null else SessionRecovery.selectInterruptedSession(sessions, SessionHub.running)
                        BackHandler(enabled = screen != Screen.CAMERA) { screen = Screen.CAMERA }
                        when (screen) {
                            Screen.CAMERA -> CameraScreen(
                                cameraVm, captureMode, startPlanned, { captureMode = null },
                            ) { screen = it }
                            Screen.ABOUT -> AboutScreen { screen = Screen.CAMERA }
                            Screen.GALLERY -> GalleryScreen({ screen = Screen.CAMERA }, { screen = Screen.STACKING })
                            Screen.HARDWARE -> ProbeScreen(viewModel<ProbeViewModel>()) { screen = Screen.CAMERA }
                            Screen.LONG_EXPOS -> AstroCaptureScreen(plan, { screen = Screen.CAMERA }) {
                                captureMode = CaptureMode.LONG_EXPOS; screen = Screen.CAMERA
                            }
                            Screen.OBSERVATORY -> ObservatoryScreen(obs, { screen = Screen.CAMERA }) {
                                SessionSelection.id = it
                                screen = Screen.SESSIONS
                            }
                            Screen.SESSIONS -> SessionScreen(plan) { screen = Screen.CAMERA }
                            Screen.STACKING -> StackingScreen(plan, proc, { screen = Screen.CAMERA }, { screen = Screen.GALLERY })
                            Screen.STARTRAIL -> StartrailScreen(plan, proc, { screen = Screen.CAMERA }) {
                                captureMode = CaptureMode.STARTRAIL; screen = Screen.CAMERA
                            }
                            Screen.TIMELAPSE -> TimelapseScreen(plan, proc, { screen = Screen.CAMERA }) {
                                captureMode = CaptureMode.TIMELAPSE; screen = Screen.CAMERA
                            }
                        }
                        interrupted?.let { s ->
                            AlertDialog(
                                onDismissRequest = { recoveryDismissed = true },
                                title = { Text("Interrupted session") },
                                text = { Text("Session '${s.name}' stopped unexpectedly while running. Resume from the last saved frame?") },
                                confirmButton = {
                                    TextButton(onClick = {
                                        recoveryDismissed = true
                                        SessionSelection.id = s.id
                                        plan.startSession(s.id)
                                        screen = Screen.SESSIONS
                                    }) { Text("Resume") }
                                },
                                dismissButton = {
                                    TextButton(onClick = { recoveryDismissed = true }) { Text("Later") }
                                },
                            )
                        }
                    } else {
                        Column(
                            Modifier.fillMaxSize().padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("ASTRA needs camera access to read the sensor's real capabilities. Without it, Android hides sensor and lens data.")
                            Button(onClick = { launcher.launch(Manifest.permission.CAMERA) }, modifier = Modifier.padding(top = 16.dp)) {
                                Text("Allow camera access")
                            }
                        }
                    }
                }
            }
        }
    }

    /** Development aid: an uncaught crash leaves a log in Download/ASTRA experimental log/. */
    private fun installCrashLogger() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val l = ExperimentLog.begin(applicationContext, "crash")
                l.log("Thread: ${thread.name}")
                l.log(error.stackTraceToString())
                l.finish("CRASH")
            } catch (ex: Throwable) {
                // never block the original handler
            }
            previous?.uncaughtException(thread, error)
        }
    }
}
