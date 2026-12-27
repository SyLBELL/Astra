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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.astra.app.ui.PermissionSetup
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
import com.astra.app.ui.FeatureSheet
import com.astra.app.ui.CameraControlsScreen

enum class Screen { CAMERA, GALLERY, HARDWARE, LONG_EXPOS, OBSERVATORY, SESSIONS, STACKING, STARTRAIL, TIMELAPSE, ABOUT, CONTROLS, FIELD_TOOLS }
enum class CaptureMode(val label: String) { LONG_EXPOS("Long Expos"), STARTRAIL("Star trail"), TIMELAPSE("Timelapse") }

class MainActivity : ComponentActivity() {
    private var resumeVersion by mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        resumeVersion++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLogger()
        setContent {
            AstraTheme {
                Box(Modifier.fillMaxSize()) {
                com.astra.app.ui.NightVisionBrightness(window)
                val setupPrefs = remember { getSharedPreferences("permission_setup", MODE_PRIVATE) }
                var setupDone by remember { mutableStateOf(setupPrefs.getBoolean("completed", false)) }
                var showSetup by rememberSaveable { mutableStateOf(false) }
                val granted = remember(resumeVersion) {
                    ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                }
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    if (granted && setupDone && !showSetup) {
                        var screen by remember { mutableStateOf(Screen.CAMERA) }
                        var lastSheet by remember { mutableStateOf(Screen.CAMERA) }
                        val displayedScreen = if (screen == Screen.CAMERA) lastSheet else screen
                        SideEffect { if (screen != Screen.CAMERA) lastSheet = screen }
                        var captureMode by remember { mutableStateOf<CaptureMode?>(null) }
                        var recoveryDismissed by remember { mutableStateOf(false) }
                        val plan = viewModel<PlanViewModel>()
                        val proc = viewModel<ProcViewModel>()
                        val obs = viewModel<ObsViewModel>()
                        val cameraVm = viewModel<CameraViewModel>()
                        val startPlanned = rememberStarter({ screen = Screen.CAMERA }, { cameraVm.engine.start() }) {
                            plan.captureFocus = cameraVm.settings.value.focusDiopters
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
                        fun applyCaptureMode(mode: CaptureMode) {
                            val limits = cameraVm.engine.limits
                            val (exposure, iso) = when (mode) {
                                CaptureMode.LONG_EXPOS -> plan.aExp to plan.aIso
                                CaptureMode.STARTRAIL -> plan.tExp to plan.tIso
                                CaptureMode.TIMELAPSE -> plan.lExp to plan.lIso
                            }
                            cameraVm.update(force = true) { it.copy(autoExposure = false, exposureLocked = false, focusLocked = false,
                                exposureNs = exposure.coerceIn(limits.exposureMinNs, limits.exposureMaxNs),
                                iso = iso.coerceIn(limits.isoMin, limits.isoMax)) }
                            captureMode = mode
                            screen = Screen.CAMERA
                        }
                        val interrupted = if (recoveryDismissed) null else SessionRecovery.selectInterruptedSession(sessions, SessionHub.running)
                        BackHandler(enabled = screen != Screen.CAMERA) { screen = Screen.CAMERA }
                        Box(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                        // Keep the live texture out of an offscreen blur layer during sheet motion.
                        Box(Modifier.fillMaxSize()) {
                            CameraScreen(cameraVm, captureMode, startPlanned, { captureMode = null }) { screen = it }
                        }
                        FeatureSheet(
                            visible = screen != Screen.CAMERA,
                            title = when (displayedScreen) {
                                Screen.GALLERY -> "Gallery"
                                Screen.HARDWARE -> "Hardware profiles"
                                Screen.LONG_EXPOS -> "Long Expos"
                                Screen.OBSERVATORY -> "Observatory"
                                Screen.SESSIONS -> "Sessions"
                                Screen.STACKING -> "Stacking"
                                Screen.STARTRAIL -> "Star trail"
                                Screen.TIMELAPSE -> "Timelapse"
                                Screen.ABOUT -> "About"
                                Screen.CONTROLS -> "Camera controls"
                                Screen.FIELD_TOOLS -> "Field tools"
                                Screen.CAMERA -> "Camera"
                            }, onClose = { screen = Screen.CAMERA },
                        ) {
                        when (displayedScreen) {
                            Screen.CAMERA -> Unit
                            Screen.FIELD_TOOLS -> com.astra.app.ui.FieldToolsScreen(cameraVm) { screen = Screen.CAMERA }
                            Screen.CONTROLS -> CameraControlsScreen(cameraVm, captureMode != null)
                            Screen.ABOUT -> AboutScreen(
                                onBack = { screen = Screen.CAMERA },
                                onPermissions = { screen = Screen.CAMERA; showSetup = true },
                            )
                            Screen.GALLERY -> GalleryScreen({ screen = Screen.CAMERA }, { screen = Screen.STACKING })
                            Screen.HARDWARE -> ProbeScreen(viewModel<ProbeViewModel>()) { screen = Screen.CAMERA }
                            Screen.LONG_EXPOS -> AstroCaptureScreen(plan, { screen = Screen.CAMERA }) {
                                applyCaptureMode(CaptureMode.LONG_EXPOS)
                            }
                            Screen.OBSERVATORY -> ObservatoryScreen(obs, cameraVm.engine, { screen = Screen.CAMERA }) {
                                SessionSelection.id = it
                                screen = Screen.SESSIONS
                            }
                            Screen.SESSIONS -> SessionScreen(plan) { screen = Screen.CAMERA }
                            Screen.STACKING -> StackingScreen(plan, proc, { screen = Screen.CAMERA }, { screen = Screen.GALLERY })
                            Screen.STARTRAIL -> StartrailScreen(plan, proc, { screen = Screen.CAMERA }) {
                                applyCaptureMode(CaptureMode.STARTRAIL)
                            }
                            Screen.TIMELAPSE -> TimelapseScreen(plan, proc, { screen = Screen.CAMERA }) {
                                applyCaptureMode(CaptureMode.TIMELAPSE)
                            }
                        }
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
                        PermissionSetup(
                            resumeVersion = resumeVersion,
                            onContinue = {
                                setupPrefs.edit().putBoolean("completed", true).apply()
                                setupDone = true
                                showSetup = false
                            },
                            onClose = if (granted && setupDone) ({ showSetup = false }) else null,
                        )
                    }
                }
                com.astra.app.ui.OledProtection(window)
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
