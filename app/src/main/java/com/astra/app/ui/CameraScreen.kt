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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.astra.app.CameraViewModel
import com.astra.app.camera.Analysis
import com.astra.app.camera.Names
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sqrt

private val SHUTTER_SEC = listOf(
    1 / 4000.0, 1 / 2000.0, 1 / 1000.0, 1 / 500.0, 1 / 250.0, 1 / 125.0, 1 / 60.0, 1 / 30.0, 1 / 15.0,
    1 / 8.0, 1 / 4.0, 1 / 2.0, 1.0, 2.0, 4.0, 8.0, 15.0, 20.0, 25.0, 30.0,
)
private val ISO_STOPS = listOf(50, 100, 200, 400, 640, 800, 1000, 1250, 1600, 2000, 3200, 6400, 10240)

private enum class Param(val title: String) {
    SHUTTER("Shutter"), ISO("ISO"), FOCUS("Focus"), ZOOM("Zoom")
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

private fun nearestIdx(stops: List<Long>, v: Long): Int =
    stops.indices.minByOrNull { abs(ln(stops[it].toDouble() / v)) } ?: 0

private fun nearestIdxI(stops: List<Int>, v: Int): Int =
    stops.indices.minByOrNull { abs(ln(stops[it].toDouble() / v)) } ?: 0

@Composable
fun CameraScreen(vm: CameraViewModel) {
    val engine = vm.engine
    val lim = engine.limits
    val es by engine.state.collectAsStateWithLifecycle()
    val analysisState by engine.analysis.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val a = analysisState

    var showGrid by remember { mutableStateOf(false) }
    var showPeaking by remember { mutableStateOf(true) }
    var showLevel by remember { mutableStateOf(true) }
    var selected by remember { mutableStateOf(Param.SHUTTER) }
    val roll = rememberRoll()

    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose {
            view.keepScreenOn = false
            engine.stop()
        }
    }

    val shutterStops = remember {
        SHUTTER_SEC.map { (it * 1e9).toLong() }.filter { it in lim.exposureMinNs..lim.exposureMaxNs }
    }
    val isoStops = remember { ISO_STOPS.filter { it in lim.isoMin..lim.isoMax } }
    val params = remember {
        buildList {
            add(Param.SHUTTER)
            add(Param.ISO)
            if (lim.minFocusDiopters > 0f) add(Param.FOCUS)
            if (lim.zoomMax > 1.01f) add(Param.ZOOM)
        }
    }
    val (pvExp, pvIso) = engine.previewParams(s)
    val sIdx = nearestIdx(shutterStops, s.exposureNs)
    val iIdx = nearestIdxI(isoStops, s.iso)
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
                    if (showGrid) {
                        for (i in 1..2) {
                            drawLine(Color(0x55FFFFFF), Offset(size.width * i / 3f, 0f), Offset(size.width * i / 3f, size.height), 1f)
                            drawLine(Color(0x55FFFFFF), Offset(0f, size.height * i / 3f), Offset(size.width, size.height * i / 3f), 1f)
                        }
                    }
                    if (showPeaking && a != null) {
                        val rot = engine.sensorOrientation
                        val swap = rot % 180 == 90
                        val cols = if (swap) a.gridH else a.gridW
                        val rows = if (swap) a.gridW else a.gridH
                        val radius = minOf(size.width / cols, size.height / rows) * 0.3f
                        for (gy in 0 until a.gridH) {
                            for (gx in 0 until a.gridW) {
                                if (!a.peak[gy * a.gridW + gx]) continue
                                val u = (gx + 0.5f) / a.gridW
                                val v = (gy + 0.5f) / a.gridH
                                val (du, dv) = when (rot) {
                                    90 -> (1f - v) to u
                                    180 -> (1f - u) to (1f - v)
                                    270 -> v to (1f - u)
                                    else -> u to v
                                }
                                drawCircle(Color(0x88FF5A5A), radius, Offset(du * size.width, dv * size.height))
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

                // top-left: current exposure triangle, plus a note when the preview is compensated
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
                // top-right: overlay switches
                Row(Modifier.align(Alignment.TopEnd).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OverlayToggle("Grid", showGrid) { showGrid = !showGrid }
                    OverlayToggle("Focus", showPeaking) { showPeaking = !showPeaking }
                    OverlayToggle("Level", showLevel) { showLevel = !showLevel }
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

        // ============================================================ controls (no scrolling)
        // 1) pick what to adjust
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            params.forEach { p ->
                val on = p == selected
                val value = when (p) {
                    Param.SHUTTER -> fmtShutter(shutterStops[sIdx])
                    Param.ISO -> "${isoStops[iIdx]}"
                    Param.FOCUS -> if (s.focusDiopters < 0.005f) "inf" else "%.0f cm".format(100f / s.focusDiopters)
                    Param.ZOOM -> "%.1fx".format(s.zoom)
                }
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                        .border(1.dp, if (on) AstraColors.Red else Color(0xFF2A2C36), RoundedCornerShape(8.dp))
                        .clickable { selected = p }.padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(p.title, color = if (on) AstraColors.Red else AstraColors.Dim, style = MaterialTheme.typography.labelSmall)
                    Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                }
            }
        }

        // 2) one slider with big outlined -/+ buttons (hold to repeat), grouped toward the centre
        val spec: SliderSpec = when (selected) {
            Param.SHUTTER -> SliderSpec(sIdx.toFloat(), 0f..(shutterStops.size - 1).toFloat(), shutterStops.size - 2,
                { v -> vm.update { c -> c.copy(exposureNs = shutterStops[v.roundToInt()]) } },
                { d ->
                    vm.update { c ->
                        val i = (nearestIdx(shutterStops, c.exposureNs) + d).coerceIn(0, shutterStops.size - 1)
                        c.copy(exposureNs = shutterStops[i])
                    }
                })
            Param.ISO -> SliderSpec(iIdx.toFloat(), 0f..(isoStops.size - 1).toFloat(), isoStops.size - 2,
                { v -> vm.update { c -> c.copy(iso = isoStops[v.roundToInt()]) } },
                { d ->
                    vm.update { c ->
                        val i = (nearestIdxI(isoStops, c.iso) + d).coerceIn(0, isoStops.size - 1)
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
                StepButton("\u2212") { spec.onStep(-1) }
                Slider(
                    value = spec.pos, onValueChange = spec.onChange, valueRange = spec.range,
                    steps = spec.steps.coerceAtLeast(0), modifier = Modifier.weight(1f),
                )
                StepButton("+") { spec.onStep(1) }
            }
        }

        // 3) status line (fixed height so nothing jumps), progress, capture button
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
        Button(
            onClick = { engine.captureRaw() },
            enabled = es.ready && !es.capturing,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).height(56.dp),
        ) {
            Text(if (es.capturing) "Capturing" else "Capture RAW  ${fmtShutter(s.exposureNs)}  ISO ${s.iso}")
        }
    }
}

/** Outlined stepper button: one tap = one step, press and hold = keeps stepping. */
@Composable
private fun StepButton(label: String, onStep: () -> Unit) {
    val current by rememberUpdatedState(onStep)
    val scope = rememberCoroutineScope()
    Box(
        Modifier.size(width = 56.dp, height = 46.dp)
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
private fun OverlayToggle(label: String, on: Boolean, onClick: () -> Unit) {
    Text(
        label,
        Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0x88000000))
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp),
        color = if (on) AstraColors.Ink else AstraColors.Dim,
        style = MaterialTheme.typography.labelMedium,
    )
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
