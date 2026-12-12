package com.astra.app.ui

import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.astra.app.CameraViewModel
import com.astra.app.CheckUi
import com.astra.app.FocusUi
import com.astra.app.Mode
import com.astra.app.camera.Analysis
import com.astra.app.camera.CaptureFormat
import com.astra.app.camera.Stops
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
fun CameraScreen(vm: CameraViewModel) {
    val engine = vm.engine
    val lim = engine.limits
    val es by engine.state.collectAsStateWithLifecycle()
    val analysisState by engine.analysis.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val mode by vm.mode.collectAsStateWithLifecycle()
    val locked by vm.locked.collectAsStateWithLifecycle()
    val format by vm.format.collectAsStateWithLifecycle()
    val focus by vm.focus.collectAsStateWithLifecycle()
    val check by vm.check.collectAsStateWithLifecycle()
    val a = analysisState

    var showGrid by remember { mutableStateOf(false) }
    var showPeaking by remember { mutableStateOf(true) }
    var showLevel by remember { mutableStateOf(true) }
    var showStars by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(Param.SHUTTER) }
    val roll = rememberRoll()
    val textPaint = remember {
        android.graphics.Paint().apply { isAntiAlias = true; color = 0xFFD9D4CF.toInt() }
    }

    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            engine.stop()
        }
    }

    val shutterStops = remember { Stops.shutterNs(lim) }
    val isoStops = remember { Stops.iso(lim) }
    val params = remember(mode, es.jpegSupported) {
        buildList {
            add(Param.SHUTTER)
            add(Param.ISO)
            if (lim.minFocusDiopters > 0f) add(Param.FOCUS)
            if (lim.zoomMax > 1.01f) add(Param.ZOOM)
            if (mode == Mode.SHOOT && es.jpegSupported) add(Param.FORMAT)
        }
    }
    LaunchedEffect(mode) {
        if (mode == Mode.FOCUS && lim.minFocusDiopters > 0f) selected = Param.FOCUS
    }
    val (pvExp, pvIso) = engine.previewParams(s)
    val sIdx = Stops.nearestIdx(shutterStops, s.exposureNs)
    val iIdx = Stops.nearestIdxI(isoStops, s.iso)
    val focusT = if (lim.minFocusDiopters > 0f) sqrt(s.focusDiopters / lim.minFocusDiopters).coerceIn(0f, 1f) else 0f

    Column(Modifier.fillMaxSize()) {
        // ============================================================ preview area
        Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
            Box(Modifier.aspectRatio(engine.displayAspect)) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        TextureView(ctx).apply {
                            surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                                override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                    st.setDefaultBufferSize(engine.previewSize.width, engine.previewSize.height)
                                    engine.start(Surface(st))
                                }
                                override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                                override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                    engine.stop()
                                    return true
                                }
                                override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                            }
                        }
                    },
                )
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
                            val ring = if (star.saturated) AstraColors.Amber else AstraColors.Ink
                            drawCircle(ring, 9.dp.toPx(), c, style = Stroke(width = 1.5f))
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

                // top-left: exposure triangle, plus a note when the preview is compensated
                Column(Modifier.align(Alignment.TopStart).padding(8.dp)) {
                    Text(
                        "${fmtShutter(s.exposureNs)}  ISO ${s.iso}  f/${lim.aperture ?: "?"}",
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                    )
                    if (pvExp < s.exposureNs) {
                        Text(
                            "night preview ${fmtShutter(pvExp)} ISO $pvIso",
                            color = AstraColors.Amber, style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
                // right edge: overlay switches
                Column(Modifier.align(Alignment.TopEnd).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    OverlayToggle("Grid", showGrid) { showGrid = !showGrid }
                    OverlayToggle("Peak", showPeaking) { showPeaking = !showPeaking }
                    OverlayToggle("Stars", showStars) { showStars = !showStars; vm.setStarOverlay(showStars) }
                    OverlayToggle("Level", showLevel) { showLevel = !showLevel }
                    OverlayToggle(if (locked) "Locked" else "Lock", locked, onColor = AstraColors.Amber) { vm.toggleLock() }
                }
                // bottom-left: histogram and numbers
                Column(
                    Modifier.align(Alignment.BottomStart).padding(8.dp)
                        .clip(RoundedCornerShape(6.dp)).background(Color(0x77000000)).padding(6.dp),
                ) {
                    Histogram(a, Modifier.width(120.dp).height(34.dp))
                    Text(
                        if (a == null) "no frames" else
                            "clip %.1f%%  sharp %.0f".format(a.clipHigh * 100, a.sharpness),
                        color = if (a != null && a.clipHigh > 0.02f) AstraColors.Amber else AstraColors.Dim,
                        style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace,
                    )
                }
                if (!es.ready && es.error == null) {
                    Text(es.message ?: "Starting camera", Modifier.align(Alignment.Center), color = AstraColors.Dim)
                }
            }
        }

        // ============================================================ mode tabs
        ModeTabs(mode) { vm.setMode(it) }

        // ============================================================ mode-specific controls
        if (mode != Mode.CHECK) {
            val values = mapOf(
                Param.SHUTTER to fmtShutter(shutterStops[sIdx]),
                Param.ISO to "${isoStops[iIdx]}",
                Param.FOCUS to (if (s.focusDiopters < 0.005f) "inf" else "%.0f cm".format(100f / s.focusDiopters)),
                Param.ZOOM to "%.1fx".format(s.zoom),
                Param.FORMAT to when (format) {
                    CaptureFormat.RAW -> "RAW"
                    CaptureFormat.JPEG -> "JPEG"
                    CaptureFormat.RAW_JPEG -> "R+J"
                },
            )
            TileRow(params, selected, values, locked) { p ->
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
                    { v -> vm.update { c -> c.copy(focusDiopters = lim.minFocusDiopters * v * v) } },
                    { d ->
                        vm.update { c ->
                            val t = (sqrt(c.focusDiopters / lim.minFocusDiopters) + d * 0.01f).coerceIn(0f, 1f)
                            c.copy(focusDiopters = lim.minFocusDiopters * t * t)
                        }
                    })
                Param.ZOOM -> SliderSpec(s.zoom, 1f..lim.zoomMax, 0,
                    { v -> vm.update { c -> c.copy(zoom = v) } },
                    { d -> vm.update { c -> c.copy(zoom = (c.zoom + d * 0.5f).coerceIn(1f, lim.zoomMax)) } })
            }
            Box(Modifier.fillMaxWidth().height(56.dp), contentAlignment = Alignment.Center) {
                Row(
                    Modifier.fillMaxWidth(0.82f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    StepButton("\u2212", !locked) { spec.onStep(-1) }
                    Slider(
                        value = spec.pos, onValueChange = spec.onChange, valueRange = spec.range,
                        steps = spec.steps.coerceAtLeast(0), enabled = !locked, modifier = Modifier.weight(1f),
                    )
                    StepButton("+", !locked) { spec.onStep(1) }
                }
            }
        }

        when (mode) {
            Mode.SHOOT -> {
                val status = es.error ?: es.message ?: es.lastSaved?.let { "Saved: $it" } ?: ""
                Text(
                    status,
                    color = if (es.error != null) AstraColors.Amber else AstraColors.Dim,
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().height(34.dp).padding(horizontal = 12.dp),
                )
                Box(Modifier.fillMaxWidth().height(4.dp)) {
                    if (es.capturing) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                val fmtLabel = when (if (es.jpegSupported) format else CaptureFormat.RAW) {
                    CaptureFormat.RAW -> "RAW"
                    CaptureFormat.JPEG -> "JPEG"
                    CaptureFormat.RAW_JPEG -> "RAW+JPEG"
                }
                Button(
                    onClick = { vm.capture() },
                    enabled = es.ready && !es.capturing,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).height(56.dp),
                ) {
                    Text(if (es.capturing) "Capturing" else "Capture $fmtLabel  ${fmtShutter(s.exposureNs)}  ISO ${s.iso}")
                }
            }
            Mode.FOCUS -> FocusBottom(focus, s.zoom, vm)
            Mode.CHECK -> CheckPanel(vm, check, busy = check.running || es.capturing, ready = es.ready,
                current = "${fmtShutter(s.exposureNs)}  ISO ${s.iso}")
        }
    }
}

// ====================================================================== building blocks

@Composable
private fun ModeTabs(mode: Mode, onSelect: (Mode) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        listOf(Mode.SHOOT to "Shoot", Mode.FOCUS to "Focus", Mode.CHECK to "Check").forEach { (m, title) ->
            val on = m == mode
            Text(
                title,
                Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                    .background(if (on) Color(0xFF2A1416) else Color(0xFF12141C))
                    .border(1.dp, if (on) AstraColors.Red else Color(0xFF2A2C36), RoundedCornerShape(8.dp))
                    .clickable { onSelect(m) }.padding(vertical = 8.dp),
                textAlign = TextAlign.Center,
                color = if (on) AstraColors.Red else AstraColors.Dim,
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

@Composable
private fun TileRow(
    params: List<Param>, selected: Param, values: Map<Param, String>, locked: Boolean, onTap: (Param) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        params.forEach { p ->
            val on = p == selected
            Column(
                Modifier.weight(1f).alpha(if (locked && p != Param.FORMAT) 0.55f else 1f)
                    .clip(RoundedCornerShape(8.dp))
                    .border(1.dp, if (on) AstraColors.Red else Color(0xFF2A2C36), RoundedCornerShape(8.dp))
                    .clickable { onTap(p) }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(p.title, color = if (on) AstraColors.Red else AstraColors.Dim, style = MaterialTheme.typography.labelSmall)
                Text(values[p] ?: "", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            }
        }
    }
}

@Composable
private fun FocusBottom(f: FocusUi, zoom: Float, vm: CameraViewModel) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            buildString {
                append("HFR ").append(f.hfrPx?.let { "%.1f px".format(it) } ?: "--")
                append("   stars ").append(f.stars)
                append("   zoom %.1fx".format(zoom))
                f.bestDiopters?.let { append("   best %.3f D".format(it)) }
            },
            fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Canvas(Modifier.weight(1f).height(14.dp).clip(RoundedCornerShape(4.dp))) {
                drawRect(Color(0xFF1E2029), size = size)
                drawRect(
                    when { f.quality >= 0.9f -> AstraColors.Ink; f.quality >= 0.6f -> AstraColors.Amber; else -> AstraColors.Red },
                    size = Size(size.width * f.quality, size.height),
                )
            }
            Sparkline(f.history, Modifier.width(110.dp).height(28.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { vm.autoFocusSweep() }, enabled = !f.sweeping, modifier = Modifier.weight(1f)) { Text("Auto sweep") }
            OutlinedButton(onClick = { vm.setInfinity() }, enabled = !f.sweeping, modifier = Modifier.weight(1f)) { Text("Infinity") }
            OutlinedButton(onClick = { vm.resetPeak() }, modifier = Modifier.weight(1f)) { Text("Reset peak") }
        }
        if (f.sweeping) LinearProgressIndicator(Modifier.fillMaxWidth())
        Text(
            f.message ?: "Aim at a bright star, planet or distant light. Bar = sharpness vs best seen.",
            color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.height(34.dp),
        )
    }
}

@Composable
private fun CheckPanel(vm: CameraViewModel, ck: CheckUi, busy: Boolean, ready: Boolean, current: String) {
    Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Tests use the current setting: $current (change it in Shoot or Focus).",
            color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { vm.runExposureCheck() }, enabled = ready && !busy, modifier = Modifier.weight(1f)) { Text("Test frame") }
            OutlinedButton(onClick = { vm.runLinearityTest() }, enabled = ready && !busy, modifier = Modifier.weight(1f)) { Text("Linearity") }
            Button(onClick = { vm.applyRecommendation() }, enabled = !busy && ck.recExposureNs != null, modifier = Modifier.weight(1f)) { Text("Apply") }
        }
        if (ck.running) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(ck.progress ?: "", color = AstraColors.Amber, style = MaterialTheme.typography.bodySmall)
        }
        Column(Modifier.heightIn(max = 230.dp).verticalScroll(rememberScrollState())) {
            if (ck.lines.isEmpty() && !ck.running) {
                Text(
                    "Test frame: one RAW at the current shutter/ISO, analysed for stars, focus, trailing, sky level, noise and clipping (night sky).\n" +
                        "Linearity: frames from 1 to 30 s (about 75 s total) to prove that long exposures are real (dim lit surface or sky glow).",
                    color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall,
                )
            }
            ck.lines.forEach {
                Text(it, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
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
        Modifier.size(width = 56.dp, height = 46.dp)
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
private fun OverlayToggle(label: String, on: Boolean, onColor: Color = AstraColors.Ink, onClick: () -> Unit) {
    Text(
        label,
        Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0x88000000))
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
        color = if (on) onColor else AstraColors.Dim,
        style = MaterialTheme.typography.labelMedium,
    )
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
