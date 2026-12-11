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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.astra.app.CameraViewModel
import com.astra.app.camera.Analysis
import com.astra.app.camera.Names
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

private fun fmtShutter(ns: Long): String {
    val s = ns / 1e9
    return if (s >= 1.0) {
        if (abs(s - s.roundToInt()) < 0.05) "${s.roundToInt()} s" else "%.1f s".format(s)
    } else "1/${(1.0 / s).roundToInt()} s"
}

@Composable
fun CameraScreen(vm: CameraViewModel) {
    val engine = vm.engine
    val lim = engine.limits
    val es by engine.state.collectAsStateWithLifecycle()
    val analysisState by engine.analysis.collectAsStateWithLifecycle()
    val s by vm.settings.collectAsStateWithLifecycle()
    val a = analysisState

    var showGrid by remember { mutableStateOf(true) }
    var showPeaking by remember { mutableStateOf(true) }
    var showLevel by remember { mutableStateOf(true) }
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
    val (pvExp, pvIso) = engine.previewParams(s)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        // ------------------------------------------------ preview + overlays
        Box(Modifier.fillMaxWidth().aspectRatio(engine.displayAspect).background(Color.Black)) {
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
                        drawLine(Color(0x66FFFFFF), Offset(size.width * i / 3f, 0f), Offset(size.width * i / 3f, size.height), 1f)
                        drawLine(Color(0x66FFFFFF), Offset(0f, size.height * i / 3f), Offset(size.width, size.height * i / 3f), 1f)
                    }
                }
                if (showPeaking && a != null) {
                    val rot = engine.sensorOrientation
                    val swap = rot % 180 == 90
                    val cols = if (swap) a.gridH else a.gridW
                    val rows = if (swap) a.gridW else a.gridH
                    val cw = size.width / cols
                    val chh = size.height / rows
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
                            drawRect(Color(0xCCFF4D4D), Offset(du * size.width - cw / 2, dv * size.height - chh / 2), Size(cw, chh))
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
            Column(Modifier.align(Alignment.TopStart).padding(8.dp)) {
                Text(
                    "${fmtShutter(s.exposureNs)}  ISO ${s.iso}  f/${lim.aperture ?: "?"}",
                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                )
                if (pvExp < s.exposureNs) {
                    Text(
                        "night preview: ${fmtShutter(pvExp)} at ISO $pvIso",
                        color = AstraColors.Amber, style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
            if (!es.ready && es.error == null) {
                Text(es.message ?: "Starting camera", Modifier.align(Alignment.Center), color = AstraColors.Dim)
            }
        }

        // ------------------------------------------------ histogram + stats
        Histogram(a)
        Text(
            if (a == null) "no frames yet" else
                "highlights clipped %.1f%%   blacks %.1f%%   mean %.0f%%   sharpness %.0f".format(
                    a.clipHigh * 100, a.clipLow * 100, a.mean * 100, a.sharpness),
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            color = if (a != null && a.clipHigh > 0.02f) AstraColors.Amber else AstraColors.Dim,
            style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
        )

        // ------------------------------------------------ controls
        Column(Modifier.padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val sIdx = shutterStops.indices.minByOrNull { abs(ln(shutterStops[it].toDouble() / s.exposureNs)) } ?: 0
            LabeledSlider("Shutter", fmtShutter(shutterStops[sIdx]), sIdx.toFloat(),
                0f..(shutterStops.size - 1).toFloat(), shutterStops.size - 2) { v ->
                vm.update { c -> c.copy(exposureNs = shutterStops[v.roundToInt()]) }
            }

            val iIdx = isoStops.indices.minByOrNull { abs(ln(isoStops[it].toDouble() / s.iso)) } ?: 0
            LabeledSlider("ISO", "${isoStops[iIdx]}", iIdx.toFloat(),
                0f..(isoStops.size - 1).toFloat(), isoStops.size - 2) { v ->
                vm.update { c -> c.copy(iso = isoStops[v.roundToInt()]) }
            }

            if (lim.minFocusDiopters > 0f) {
                val t = sqrt(s.focusDiopters / lim.minFocusDiopters).coerceIn(0f, 1f)
                val label = if (s.focusDiopters < 0.005f) "infinity (nominal)"
                else "%.2f D, %.0f cm".format(s.focusDiopters, 100f / s.focusDiopters)
                LabeledSlider("Focus", label, t, 0f..1f, 0) { v ->
                    vm.update { c -> c.copy(focusDiopters = lim.minFocusDiopters * v * v) }
                }
            } else {
                Text("Fixed-focus lens: manual focus unavailable.", color = AstraColors.Dim,
                    style = MaterialTheme.typography.bodySmall)
            }

            if (lim.zoomMax > 1.01f) {
                LabeledSlider("Zoom (preview)", "%.1fx".format(s.zoom), s.zoom, 1f..lim.zoomMax, 0) { v ->
                    vm.update { c -> c.copy(zoom = v) }
                }
            }

            Text("White balance (preview only; RAW stores neutral gains)", color = AstraColors.Dim,
                style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                lim.awbModes.forEach { m ->
                    FilterChip(selected = s.awbMode == m, onClick = { vm.update { c -> c.copy(awbMode = m) } },
                        label = { Text(Names.of(m, Names.AWB).lowercase().replace('_', ' ')) })
                }
            }

            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = showGrid, onClick = { showGrid = !showGrid }, label = { Text("Grid") })
                FilterChip(selected = showPeaking, onClick = { showPeaking = !showPeaking }, label = { Text("Peaking") })
                FilterChip(selected = showLevel, onClick = { showLevel = !showLevel }, label = { Text("Level") })
            }

            Spacer(Modifier.height(8.dp))
            if (es.capturing) LinearProgressIndicator(Modifier.fillMaxWidth())
            Button(
                onClick = { engine.captureRaw() },
                enabled = es.ready && !es.capturing,
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text(if (es.capturing) "Capturing" else "Capture RAW (DNG)") }

            es.message?.let { if (es.ready) Text(it, color = AstraColors.Ink, style = MaterialTheme.typography.bodyMedium) }
            es.error?.let { Text(it, color = AstraColors.Amber, style = MaterialTheme.typography.bodyMedium) }
            es.lastSaved?.let {
                Text("Saved: $it", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun LabeledSlider(
    label: String, value: String, pos: Float, range: ClosedFloatingPointRange<Float>, steps: Int,
    onChange: (Float) -> Unit,
) {
    Column {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
            Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
        }
        Slider(value = pos, onValueChange = onChange, valueRange = range, steps = steps.coerceAtLeast(0))
    }
}

@Composable
private fun Histogram(a: Analysis?) {
    Canvas(Modifier.fillMaxWidth().height(64.dp).background(AstraColors.Panel)) {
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
