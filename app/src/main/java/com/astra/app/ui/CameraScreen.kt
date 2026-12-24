package com.astra.app.ui

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.astra.app.CameraViewModel
import com.astra.app.CaptureMode
import com.astra.app.CheckUi
import com.astra.app.FocusUi
import com.astra.app.Mode
import com.astra.app.Screen
import com.astra.app.camera.Analysis
import com.astra.app.camera.CaptureFormat
import com.astra.app.camera.Stops
import com.astra.app.session.SessionHub
import com.astra.app.session.SessionService
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

private enum class Param(val title: String) {
    SHUTTER("Shutter"), ISO("ISO"), FOCUS("Focus"), ZOOM("Zoom"), FORMAT("Format")
}

private class SliderSpec(
    val pos: Float,
    val range: ClosedFloatingPointRange<Float>,
    val steps: Int,
    val onChange: (Float) -> Unit,
    val onStep: (Int) -> Unit,
)

private fun fmtShutter(ns: Long): String {
    val s = ns / 1e9
    return if (s >= 1.0) {
        if (abs(s - s.roundToInt()) < 0.05) "${s.roundToInt()} s" else "%.1f s".format(s)
    } else "1/${(1.0 / s).roundToInt()}"
}

/** Maps a normalised position in the sensor buffer to the rotated on-screen preview. */
private fun mapRot(u: Float, v: Float, rot: Int): Pair<Float, Float> = when (rot) {
    90 -> (1f - v) to u
    180 -> (1f - u) to (1f - v)
    270 -> v to (1f - u)
    else -> u to v
}

@Composable
fun CameraScreen(
    vm: CameraViewModel, captureMode: CaptureMode?, onStartPlanned: () -> Unit,
    onClearCaptureMode: () -> Unit, onNavigate: (Screen) -> Unit,
) {
    val engine = vm.engine
    val lim = engine.limits
    val es by engine.state.collectAsStateWithLifecycle()
    val sessionEngine by SessionHub.sessionEngine.collectAsStateWithLifecycle()
    val analysisState by (sessionEngine?.analysis ?: engine.analysis).collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val locked by vm.locked.collectAsStateWithLifecycle()
    val countdown by vm.shootCountdown.collectAsStateWithLifecycle()
    val format by vm.format.collectAsStateWithLifecycle()
    val focus by vm.focus.collectAsStateWithLifecycle()
    val check by vm.check.collectAsStateWithLifecycle()
    val session by SessionHub.ui.collectAsStateWithLifecycle()
    val sessionActive = session.serviceActive
    val a = analysisState

    var showGrid by remember { mutableStateOf(false) }
    var showPeaking by remember { mutableStateOf(true) }
    var showLevel by remember { mutableStateOf(true) }
    var showStars by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(Param.SHUTTER) }
    LaunchedEffect(sessionEngine, showStars, mode) {
        sessionEngine?.setStarDetection(showStars || mode == Mode.FOCUS)
    }
    val roll = rememberRoll()
    val textPaint = remember {
        android.graphics.Paint().apply { isAntiAlias = true; color = 0xFFD9D4CF.toInt() }
    }

    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            vm.cancelShootCountdown()
            engine.stop()
            engine.detach()
        }
    }
    // The camera must be released when the app is not visible and re-opened when it comes back.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.cancelShootCountdown(); engine.note("lifecycle ON_STOP"); engine.stop() }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { engine.note("lifecycle ON_START"); if (!sessionActive) engine.start() }
    LaunchedEffect(sessionActive) {
        if (sessionActive) engine.stop() else engine.start()
    }

    // exposure countdown
    var nowMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(es.capturing, es.captureStartMs) {
        while (es.capturing) {
            nowMs = SystemClock.elapsedRealtime()
            delay(100)
        }
    }
    val elapsedMs = (nowMs - es.captureStartMs).coerceAtLeast(0L)
    val remainingS = (es.captureDurationMs - elapsedMs) / 1000f
    val progress = if (es.captureDurationMs > 0) (elapsedMs.toFloat() / es.captureDurationMs).coerceIn(0f, 1f) else 0f

    val haptic = LocalHapticFeedback.current
    var wasCapturing by remember { mutableStateOf(false) }
    LaunchedEffect(es.capturing) {
        if (wasCapturing && !es.capturing && es.error == null) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        wasCapturing = es.capturing
    }

    val shutterStops = remember { Stops.shutterNs(lim) }
    val isoStops = remember { Stops.iso(lim) }
    val params = remember(es.jpegSupported) {
        buildList {
            add(Param.SHUTTER)
            add(Param.ISO)
            if (lim.manualFocus) add(Param.FOCUS)
            if (lim.zoomMax > 1.01f) add(Param.ZOOM)
            if (es.jpegSupported) add(Param.FORMAT)
        }
    }
    LaunchedEffect(mode) {
        if (mode == Mode.FOCUS && lim.minFocusDiopters > 0f) selected = Param.FOCUS
    }
    val exposureFixed = captureMode != null || sessionActive
    LaunchedEffect(captureMode, sessionActive) {
        if (exposureFixed && lim.manualFocus) selected = Param.FOCUS
    }
    fun changeFocus(change: (com.astra.app.camera.ManualSettings) -> com.astra.app.camera.ManualSettings) {
        vm.update(force = exposureFixed) { change(if (exposureFixed) it.copy(focusLocked = false) else it) }
        if (sessionActive) SessionHub.runner?.setFocus(vm.settings.value.focusDiopters)
    }
    val sIdx = Stops.nearestIdx(shutterStops, s.exposureNs)
    val iIdx = Stops.nearestIdxI(isoStops, s.iso)
    val focusT = if (lim.minFocusDiopters > 0f) sqrt(s.focusDiopters / lim.minFocusDiopters).coerceIn(0f, 1f) else 0f

    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFF242936), Color(0xFF10121A))))) {
        Column(Modifier.weight(1f).fillMaxWidth().background(Color.Black)) {
            // ============================================================ preview (constant size in every mode)
            Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.BottomCenter) {
                Box(Modifier.aspectRatio(engine.displayAspect)) {
                    if (!sessionActive) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                TextureView(ctx).apply {
                                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { engine.attach(st) }
                                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { engine.detach(); return true }
                                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                    }
                                }
                            },
                        )
                    } else {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                TextureView(ctx).apply {
                                    var owner = SessionHub.runner
                                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                        override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                            owner = SessionHub.runner
                                            owner?.attachPreview(st)
                                        }
                                        override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                                        override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                            owner?.detachPreview(st)
                                            return true
                                        }
                                        override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                                    }
                                }
                            },
                        )
                        if (session.previewUnavailable) Text(
                            "Live preview unavailable with these capture streams. Capture continues.",
                            Modifier.align(Alignment.Center).padding(16.dp), color = AstraColors.Amber, textAlign = TextAlign.Center,
                        )
                    }
                    Canvas(Modifier.fillMaxSize()) {
                        val rot = engine.sensorOrientation
                        if (showGrid) {
                            for (i in 1..2) {
                                drawLine(Color(0x55FFFFFF), Offset(size.width * i / 3f, 0f), Offset(size.width * i / 3f, size.height), 1f)
                                drawLine(Color(0x55FFFFFF), Offset(0f, size.height * i / 3f), Offset(size.width, size.height * i / 3f), 1f)
                            }
                        }
                        if (showPeaking && mode != Mode.FOCUS && a != null) {
                            val swap = rot % 180 == 90
                            val cols = if (swap) a.gridH else a.gridW
                            val rows = if (swap) a.gridW else a.gridH
                            val radius = minOf(size.width / cols, size.height / rows) * 0.3f
                            for (gy in 0 until a.gridH) {
                                for (gx in 0 until a.gridW) {
                                    if (!a.peak[gy * a.gridW + gx]) continue
                                    val (du, dv) = mapRot((gx + 0.5f) / a.gridW, (gy + 0.5f) / a.gridH, rot)
                                    drawCircle(Color(0x88FF5A5A), radius, Offset(du * size.width, dv * size.height))
                                }
                            }
                        }
                        if ((showStars || mode == Mode.FOCUS) && a != null && a.stars.isNotEmpty()) {
                            textPaint.textSize = 11.dp.toPx()
                            val scale = engine.sensorPxPerAnalysisPx(s.zoom)
                            val shown = a.stars.sortedByDescending { it.peak }.take(if (mode == Mode.FOCUS) 12 else 40)
                            shown.forEachIndexed { i, star ->
                                val (du, dv) = mapRot(star.x / a.frameW, star.y / a.frameH, rot)
                                val c = Offset(du * size.width, dv * size.height)
                                drawCircle(if (star.saturated) AstraColors.Amber else AstraColors.Ink, 9.dp.toPx(), c, style = Stroke(width = 1.5f))
                                if (mode == Mode.FOCUS && i < 3) {
                                    drawContext.canvas.nativeCanvas.drawText(
                                        "%.1f".format(star.hfr * scale), c.x + 12.dp.toPx(), c.y + 4.dp.toPx(), textPaint)
                                }
                            }
                        }
                        if (showLevel) {
                            val c = center
                            val level = abs(roll) < 0.5f
                            drawLine(Color(0x55FFFFFF), Offset(c.x - 24.dp.toPx(), c.y), Offset(c.x + 24.dp.toPx(), c.y), 2f)
                            rotate(roll, pivot = c) {
                                drawLine(
                                    if (level) AstraColors.Ink else AstraColors.Amber,
                                    Offset(c.x - size.width * 0.28f, c.y), Offset(c.x + size.width * 0.28f, c.y), 4f,
                                )
                            }
                        }
                    }

                    // ---- exposure countdown (the preview is physically paused while the sensor exposes)
                    if (countdown > 0) {
                        Box(Modifier.fillMaxSize().background(Color(0x33000000)), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("$countdown", fontSize = 48.sp, fontFamily = FontFamily.Monospace, color = AstraColors.Ink)
                                Text("Keep still · tap shutter to cancel", color = AstraColors.Ink, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    if (es.capturing) {
                        Box(Modifier.fillMaxSize().background(Color(0x55000000)), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    if (remainingS > 0f) "%.1f".format(remainingS) else "finishing",
                                    fontSize = 44.sp, fontFamily = FontFamily.Monospace, color = AstraColors.Ink,
                                )
                                Text(
                                    if (remainingS > 0f) "seconds left, keep still" else "reading the sensor",
                                    color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }

                    if (!sessionActive && captureMode != null) {
                        Column(
                            Modifier.align(Alignment.TopEnd).padding(8.dp).clip(RoundedCornerShape(8.dp))
                                .background(Color(0xCC101117)).padding(8.dp),
                            horizontalAlignment = Alignment.End,
                        ) {
                            Text("${captureMode.label} ready", color = AstraColors.Amber, style = MaterialTheme.typography.labelMedium)
                            Text("Tap shutter to start", color = AstraColors.Ink, style = MaterialTheme.typography.labelSmall)
                            OutlinedButton(
                                onClick = onClearCaptureMode, shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) { Text("Exit sessions", style = MaterialTheme.typography.labelMedium) }
                        }
                    }

                    // ---- bottom overlays: different content per mode, but the preview never resizes
                    when (mode) {
                        Mode.SHOOT -> {
                            Column(
                                Modifier.align(Alignment.BottomStart).padding(8.dp)
                                    .clip(RoundedCornerShape(6.dp)).background(Color(0x77000000)).padding(6.dp),
                            ) {
                                Histogram(a, Modifier.width(120.dp).height(34.dp))
                                Text(
                                    if (a == null) "no frames" else "clip %.1f%%  sharp %.0f".format(a.clipHigh * 100, a.sharpness),
                                    color = if (a != null && a.clipHigh > 0.02f) AstraColors.Amber else AstraColors.Dim,
                                    style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                                )
                            }
                            val status = (if (es.saving) "Saving... " else "") +
                                (es.error ?: es.message ?: es.lastSaved?.let { "Saved: $it" } ?: "")
                            if (status.isNotBlank()) {
                                Text(
                                    status,
                                    Modifier.align(Alignment.BottomEnd).fillMaxWidth(0.5f).padding(8.dp)
                                        .clip(RoundedCornerShape(6.dp)).background(Color(0x77000000)).padding(6.dp),
                                    color = if (es.error != null) AstraColors.Amber else AstraColors.Ink,
                                    style = MaterialTheme.typography.labelSmall, maxLines = 4, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Mode.FOCUS -> FocusOverlay(focus, s.zoom, vm, Modifier.align(Alignment.BottomCenter), sessionActive) {
                            changeFocus { it.copy(focusDiopters = 0f) }
                            vm.resetPeak()
                        }
                        Mode.CHECK -> CheckOverlay(
                            vm, check, busy = check.running || es.capturing, ready = es.ready,
                            current = "${fmtShutter(s.exposureNs)}  ISO ${s.iso}", modifier = Modifier.align(Alignment.BottomCenter),
                        )
                    }
                    if (!sessionActive && !es.ready) {
                        Column(
                            Modifier.align(Alignment.Center).padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                es.error ?: es.message ?: "Starting camera",
                                color = if (es.error != null) AstraColors.Amber else AstraColors.Dim,
                                textAlign = TextAlign.Center,
                            )
                            if (es.error != null) OutlinedButton(onClick = { engine.restart() }) { Text("Restart camera") }
                        }
                    }

                    SessionVisibility(sessionActive, Modifier.align(Alignment.BottomCenter)) {
                        var sessionNow by remember { mutableLongStateOf(System.currentTimeMillis()) }
                        LaunchedEffect(session.sessionId, sessionActive, session.captureEndAtMs) {
                            while (sessionActive) {
                                sessionNow = System.currentTimeMillis()
                                delay(if (session.captureEndAtMs > 0) 100 else 1000)
                            }
                        }
                        val exposureLeftMs = (session.captureEndAtMs - sessionNow).coerceAtLeast(0L)
                        val exposureTotalMs = (session.captureEndAtMs - session.captureStartAtMs).coerceAtLeast(1L)
                        val exposureProgress = if (session.captureEndAtMs > 0) 1f - exposureLeftMs.toFloat() / exposureTotalMs else 0f
                        val taskLeftMs = (session.taskEndAtMs - sessionNow).coerceAtLeast(0L)
                        Column(
                            Modifier.fillMaxWidth().heightIn(max = 145.dp)
                                .padding(horizontal = 8.dp, vertical = 6.dp).glassPanel(16)
                                .verticalScroll(rememberScrollState()).padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(session.name.ifBlank { "Starting session" }, Modifier.weight(1f), color = AstraColors.Ink, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Button(
                                    onClick = { SessionService.send(view.context, SessionService.ACTION_CANCEL) },
                                    shape = RoundedCornerShape(12.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF9D343C), contentColor = Color.White),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) { Text("Abort session and stop", style = MaterialTheme.typography.labelSmall) }
                            }
                            Text(if (session.framesPlanned > 0) "Frames ${session.framesDone}/${session.framesPlanned}" else "Frames ${session.framesDone}",
                                color = AstraColors.Ink, style = MaterialTheme.typography.labelMedium)
                            when {
                                session.captureEndAtMs > 0 -> {
                                    Text("Shutter · ${(exposureLeftMs / 1000f).coerceAtLeast(0f).let { "%.1f s left".format(it) }}", color = AstraColors.Amber, style = MaterialTheme.typography.bodySmall)
                                    LinearProgressIndicator(progress = { exposureProgress.coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                                }
                                session.nextAtMs > sessionNow -> {
                                    Text("Wait · ${((session.nextAtMs - sessionNow + 999) / 1000)} s left · ${session.status}", color = AstraColors.Amber, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                                    val waitTotal = (session.nextAtMs - session.waitStartAtMs).coerceAtLeast(1L)
                                    LinearProgressIndicator(
                                        progress = { (1f - (session.nextAtMs - sessionNow).toFloat() / waitTotal).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                else -> Text(session.status.ifBlank { "Preparing next frame…" }, color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                            }
                            if (session.taskEndAtMs > 0) Text("Est. ${((taskLeftMs + 59_999) / 60_000)} min remaining", color = AstraColors.Dim, style = MaterialTheme.typography.labelSmall)
                            if (session.state == "PAUSED") Text("PAUSED · ${session.warning}", color = AstraColors.Amber, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf(
                    FeatureAction("Grid", showGrid) { showGrid = !showGrid },
                    FeatureAction("Peak", showPeaking) { showPeaking = !showPeaking },
                    FeatureAction("Stars", showStars) { showStars = !showStars; vm.setStarOverlay(showStars) },
                    FeatureAction("Level", showLevel) { showLevel = !showLevel },
                    FeatureAction(if (locked) "Locked" else "Lock", locked) { vm.toggleLock() },
                ).forEach { action -> FeatureButton(action, Modifier.weight(1f), compact = true) }
            }
            FeatureNavigationBar(
                actions = listOf(
                    FeatureAction("Long Expos") { onNavigate(Screen.LONG_EXPOS) },
                    FeatureAction("Star trail") { onNavigate(Screen.STARTRAIL) },
                    FeatureAction("Timelapse") { onNavigate(Screen.TIMELAPSE) },
                    FeatureAction("Sessions") { onNavigate(Screen.SESSIONS) },
                    FeatureAction("Observatory") { onNavigate(Screen.OBSERVATORY) },
                    FeatureAction("Camera controls") { onNavigate(Screen.CONTROLS) },
                    FeatureAction("Hardware profiles") { onNavigate(Screen.HARDWARE) },
                    FeatureAction("About") { onNavigate(Screen.ABOUT) },

                ),
            )
        }

        // ============================================================ fixed-height control panel
        val values = mapOf(
            Param.SHUTTER to fmtShutter(if (sessionActive && session.exposureNs > 0) session.exposureNs else s.exposureNs),
            Param.ISO to "${if (sessionActive && session.iso > 0) session.iso else s.iso}",
            Param.FOCUS to (if (s.focusDiopters < 0.005f) "inf" else "%.0f cm".format(100f / s.focusDiopters)),
            Param.ZOOM to "%.1fx".format(s.zoom),
            Param.FORMAT to when (format) {
                CaptureFormat.RAW -> "RAW"
                CaptureFormat.JPEG -> "JPEG"
                CaptureFormat.RAW_JPEG -> "R+J"
            },
        )
        TileRow(params, selected, values, locked, exposureFixed) { p ->
            if (p == Param.FORMAT) vm.cycleFormat() else selected = p
        }

        val spec: SliderSpec = when (selected) {
            Param.SHUTTER, Param.FORMAT -> SliderSpec(sIdx.toFloat(), 0f..(shutterStops.size - 1).toFloat(), shutterStops.size - 2,
                { v -> vm.update { c -> c.copy(exposureNs = shutterStops[v.roundToInt()]) } },
                { d ->
                    vm.update { c ->
                        val i = (Stops.nearestIdx(shutterStops, c.exposureNs) + d).coerceIn(0, shutterStops.size - 1)
                        c.copy(exposureNs = shutterStops[i])
                    }
                })
            Param.ISO -> SliderSpec(iIdx.toFloat(), 0f..(isoStops.size - 1).toFloat(), isoStops.size - 2,
                { v -> vm.update { c -> c.copy(iso = isoStops[v.roundToInt()]) } },
                { d ->
                    vm.update { c ->
                        val i = (Stops.nearestIdxI(isoStops, c.iso) + d).coerceIn(0, isoStops.size - 1)
                        c.copy(iso = isoStops[i])
                    }
                })
            Param.FOCUS -> SliderSpec(focusT, 0f..1f, 0,
                { v -> changeFocus { c -> c.copy(focusDiopters = lim.minFocusDiopters * v * v) } },
                { d ->
                    changeFocus { c ->
                        val t = (sqrt(c.focusDiopters / lim.minFocusDiopters) + d * 0.01f).coerceIn(0f, 1f)
                        c.copy(focusDiopters = lim.minFocusDiopters * t * t)
                    }
                })
            Param.ZOOM -> SliderSpec(s.zoom, 1f..lim.zoomMax, 0,
                { v -> vm.update { c -> c.copy(zoom = v) } },
                { d -> vm.update { c -> c.copy(zoom = (c.zoom + d * 0.5f).coerceIn(1f, lim.zoomMax)) } })
        }
        val adjustmentEnabled = (!locked || (exposureFixed && selected == Param.FOCUS)) &&
            (!exposureFixed || (selected != Param.SHUTTER && selected != Param.ISO && selected != Param.FORMAT)) &&
            (!(selected == Param.SHUTTER || selected == Param.ISO || selected == Param.FORMAT) || (lim.manualSensor && !s.autoExposure)) &&
            (selected != Param.FOCUS || !s.focusLocked || exposureFixed)
        Box(Modifier.fillMaxWidth().height(44.dp), contentAlignment = Alignment.Center) {
            Row(
                Modifier.fillMaxWidth(0.82f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                StepButton("\u2212", adjustmentEnabled) { spec.onStep(-1) }
                Slider(
                    value = spec.pos, onValueChange = spec.onChange, valueRange = spec.range,
                    steps = spec.steps.coerceAtLeast(0), enabled = adjustmentEnabled, modifier = Modifier.weight(1f),
                )
                StepButton("+", adjustmentEnabled) { spec.onStep(1) }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModeTabs(mode, Modifier.weight(1f), onSelect = { vm.setMode(it) }, onGallery = { onNavigate(Screen.GALLERY) })
            Spacer(Modifier.width(12.dp))
            ShutterButton(
                enabled = !sessionActive && (countdown > 0 || (es.ready && !es.capturing)),
                capturing = es.capturing || countdown > 0,
                progress = progress,
                label = if (countdown > 0) "$countdown" else if (remainingS > 0f) "%.0f".format(remainingS) else "..",
            ) {
                when {
                    countdown > 0 -> vm.cancelShootCountdown()
                    captureMode != null -> onStartPlanned()
                    else -> vm.startTimedCapture()
                }
            }
        }
    }
}

@Composable
private fun SessionVisibility(visible: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(
        visible = visible, modifier = modifier,
        enter = slideInVertically(tween(230, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(160)),
        exit = slideOutVertically(tween(190, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(150)),
    ) { content() }
}

// ====================================================================== building blocks

@Composable
private fun ModeTabs(mode: Mode, modifier: Modifier, onSelect: (Mode) -> Unit, onGallery: () -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            "Gallery",
            Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(Color(0xFF12141C))
                .border(1.dp, Color(0x557D8395), RoundedCornerShape(14.dp))
                .clickable(onClick = onGallery).padding(vertical = 12.dp),
            textAlign = TextAlign.Center, color = AstraColors.Dim, style = MaterialTheme.typography.labelLarge,
        )
        listOf(Mode.SHOOT to "Shoot", Mode.FOCUS to "Focus", Mode.CHECK to "Check").forEach { (m, title) ->
            val on = m == mode
            Text(
                title,
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                    .background(if (on) Color(0xFF2A1416) else Color(0xFF12141C))
                    .border(1.dp, if (on) AstraColors.Red else Color(0xFF2A2C36), RoundedCornerShape(8.dp))
                    .clickable { onSelect(m) }.padding(vertical = 12.dp),
                textAlign = TextAlign.Center,
                color = if (on) AstraColors.Red else AstraColors.Dim,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun ShutterButton(enabled: Boolean, capturing: Boolean, progress: Float, label: String, onClick: () -> Unit) {
    Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
        if (capturing) {
            CircularProgressIndicator(
                progress = { progress }, modifier = Modifier.fillMaxSize(),
                color = AstraColors.Red, trackColor = Color(0xFF2A2C36), strokeWidth = 5.dp,
            )
        } else {
            Box(Modifier.fillMaxSize().border(3.dp, AstraColors.Ink, CircleShape))
        }
        Box(
            Modifier.size(54.dp).clip(CircleShape)
                .background(if (enabled) AstraColors.Red else Color(0xFF3A2224))
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (capturing) Text(label, color = Color.Black, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun TileRow(
    params: List<Param>, selected: Param, values: Map<Param, String>, locked: Boolean, exposureFixed: Boolean, onTap: (Param) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        params.forEach { p ->
            val on = p == selected
            val disabled = (locked && p != Param.FORMAT && !(exposureFixed && p == Param.FOCUS)) || (exposureFixed && (p == Param.SHUTTER || p == Param.ISO || p == Param.FORMAT))
            Column(
                Modifier.weight(1f).alpha(if (disabled) 0.45f else 1f)
                    .clip(RoundedCornerShape(14.dp)).background(Color(0x66343A49))
                    .border(1.dp, if (on) AstraColors.Red else Color(0x557D8395), RoundedCornerShape(14.dp))
                    .clickable(enabled = !disabled) { onTap(p) }.padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(p.title, color = if (on) AstraColors.Red else AstraColors.Dim, style = MaterialTheme.typography.labelSmall)
                Text(values[p] ?: "", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
        }
    }
}

@Composable
private fun FocusOverlay(f: FocusUi, zoom: Float, vm: CameraViewModel, modifier: Modifier, sessionActive: Boolean, onInfinity: () -> Unit) {
    Column(
        modifier.fillMaxWidth().padding(8.dp).clip(RoundedCornerShape(10.dp))
            .background(Color(0xCC000000)).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            buildString {
                append("HFR ").append(f.hfrPx?.let { "%.1f px".format(it) } ?: "--")
                append("  stars ").append(f.stars)
                append("  zoom %.1fx".format(zoom))
                f.bestDiopters?.let { append("  best %.3f D".format(it)) }
            },
            fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Canvas(Modifier.weight(1f).height(12.dp).clip(RoundedCornerShape(4.dp))) {
                drawRect(Color(0xFF1E2029), size = size)
                drawRect(
                    when { f.quality >= 0.9f -> AstraColors.Ink; f.quality >= 0.6f -> AstraColors.Amber; else -> AstraColors.Red },
                    size = Size(size.width * f.quality, size.height),
                )
            }
            Sparkline(f.history, Modifier.width(100.dp).height(24.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { vm.autoFocusSweep() }, enabled = !f.sweeping && !sessionActive, modifier = Modifier.weight(1f)) { Text("Auto sweep") }
            OutlinedButton(onClick = onInfinity, enabled = !f.sweeping, modifier = Modifier.weight(1f)) { Text("Infinity") }
            OutlinedButton(onClick = { vm.resetPeak() }, modifier = Modifier.weight(1f)) { Text("Reset") }
        }
        if (f.sweeping) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(
            f.message ?: "Aim at a bright star, planet or distant light. The bar shows sharpness against the best seen.",
            color = AstraColors.Dim, style = MaterialTheme.typography.labelSmall,
            maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CheckOverlay(vm: CameraViewModel, ck: CheckUi, busy: Boolean, ready: Boolean, current: String, modifier: Modifier) {
    Column(
        modifier.fillMaxWidth().padding(8.dp).clip(RoundedCornerShape(10.dp))
            .background(Color(0xCC000000)).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text("Uses the current setting: $current", color = AstraColors.Dim, style = MaterialTheme.typography.labelSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { vm.runExposureCheck() }, enabled = ready && !busy, modifier = Modifier.weight(1f)) { Text("Test frame") }
            OutlinedButton(onClick = { vm.runLinearityTest() }, enabled = ready && !busy, modifier = Modifier.weight(1f)) { Text("Linearity") }
            OutlinedButton(onClick = { vm.applyRecommendation() }, enabled = !busy && ck.recExposureNs != null, modifier = Modifier.weight(1f)) { Text("Apply") }
        }
        if (ck.running) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(ck.progress ?: "", color = AstraColors.Amber, style = MaterialTheme.typography.labelSmall)
        }
        Column(Modifier.heightIn(max = 170.dp).verticalScroll(rememberScrollState())) {
            if (ck.lines.isEmpty() && !ck.running) {
                Text(
                    "Test frame: one RAW analysed for stars, focus, trailing, sky level, noise and clipping (aim at the night sky).\n" +
                        "Linearity: 1 to 30 s frames (about 75 s) proving that long exposures are real (dim lit surface or sky glow).",
                    color = AstraColors.Dim, style = MaterialTheme.typography.labelSmall,
                )
            }
            ck.lines.forEach {
                Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** Outlined stepper button: one tap = one step, press and hold = keeps stepping. */
@Composable
private fun StepButton(label: String, enabled: Boolean, onStep: () -> Unit) {
    val current by rememberUpdatedState(onStep)
    val scope = rememberCoroutineScope()
    Box(
        Modifier.size(width = 56.dp, height = 40.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF151823))
            .border(1.5.dp, Color(0xFF6B7080), RoundedCornerShape(12.dp))
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    current()
                    val repeat = scope.launch {
                        delay(400)
                        while (true) {
                            current()
                            delay(80)
                        }
                    }
                    tryAwaitRelease()
                    repeat.cancel()
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.titleLarge, color = AstraColors.Ink)
    }
}

@Composable
private fun Sparkline(values: List<Float>, modifier: Modifier) {
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val mx = (values.maxOrNull() ?: 1f).coerceAtLeast(1e-6f)
        val dx = size.width / (values.size - 1)
        for (i in 1 until values.size) {
            drawLine(
                AstraColors.Ink,
                Offset((i - 1) * dx, size.height - values[i - 1] / mx * size.height),
                Offset(i * dx, size.height - values[i] / mx * size.height), 2f,
            )
        }
    }
}

@Composable
private fun Histogram(a: Analysis?, modifier: Modifier) {
    Canvas(modifier) {
        if (a == null) return@Canvas
        val mx = (a.histogram.maxOrNull() ?: 1).coerceAtLeast(1).toFloat()
        val bw = size.width / a.histogram.size
        a.histogram.forEachIndexed { i, c ->
            val h = sqrt(c / mx) * size.height
            drawRect(
                if (i >= a.histogram.size - 2) AstraColors.Amber else AstraColors.Ink,
                Offset(i * bw, size.height - h), Size(bw * 0.85f, h),
            )
        }
    }
}

/** Roll angle (degrees) of the horizon relative to the screen, from the accelerometer. */
@Composable
private fun rememberRoll(): Float {
    val ctx = LocalContext.current
    var roll by remember { mutableFloatStateOf(0f) }
    DisposableEffect(Unit) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val r = Math.toDegrees(atan2(e.values[0].toDouble(), e.values[1].toDouble())).toFloat()
                roll = roll * 0.85f + r * 0.15f
            }
            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) {}
        }
        if (sensor != null) sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }
    return roll
}
