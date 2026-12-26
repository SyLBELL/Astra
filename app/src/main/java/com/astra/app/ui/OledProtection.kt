package com.astra.app.ui

import android.view.Window
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.astra.app.session.SessionHub
import kotlinx.coroutines.delay

internal const val OLED_PROTECTION_DELAY_MS = 60_000L

@Composable
fun NightVisionBrightness(window: Window) {
    if (com.astra.app.field.FieldSettings.nightVision) DisposableEffect(window) {
        val previous = window.attributes.screenBrightness
        val attrs = window.attributes
        attrs.screenBrightness = 0.12f
        window.attributes = attrs
        onDispose {
            val restored = window.attributes
            restored.screenBrightness = previous
            window.attributes = restored
        }
    }
}

/** Covers the foreground activity during sustained capture without stopping the session. */
@Composable
fun OledProtection(window: Window) {
    val session by SessionHub.ui.collectAsStateWithLifecycle()
    val shooting = session.serviceActive && session.shooting && session.state == "RUNNING"
    var wakeCount by remember { mutableIntStateOf(0) }
    var protected by remember { mutableStateOf(false) }
    LaunchedEffect(session.sessionId, shooting, wakeCount) {
        protected = false
        if (shooting) {
            delay(OLED_PROTECTION_DELAY_MS)
            protected = true
        }
    }
    if (shooting && protected) {
        DisposableEffect(window) {
            val view = window.decorView
            val insets = ViewCompat.getRootWindowInsets(view)
            val statusVisible = insets?.isVisible(WindowInsetsCompat.Type.statusBars()) ?: true
            val navigationVisible = insets?.isVisible(WindowInsetsCompat.Type.navigationBars()) ?: true
            val attributes = window.attributes
            val previousBrightness = attributes.screenBrightness
            val controller = WindowCompat.getInsetsController(window, view)
            val previousBehavior = controller.systemBarsBehavior
            controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            attributes.screenBrightness = 0.05f
            window.attributes = attributes
            onDispose {
                val restored = window.attributes
                restored.screenBrightness = previousBrightness
                window.attributes = restored
                controller.systemBarsBehavior = previousBehavior
                if (statusVisible) controller.show(WindowInsetsCompat.Type.statusBars())
                if (navigationVisible) controller.show(WindowInsetsCompat.Type.navigationBars())
            }
        }
        val wake: () -> Unit = { protected = false; wakeCount++ }
        BackHandler(onBack = wake)
        Box(
            Modifier.fillMaxSize().background(Color.Black)
                .semantics { contentDescription = "OLED protection. Tap to show camera controls." }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null, role = Role.Button, onClick = wake,
                ),
        )
    }
}
