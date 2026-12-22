package com.astra.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.astra.app.PlanViewModel
import com.astra.app.ProcViewModel
import com.astra.app.Presets
import com.astra.app.camera.Stops
import com.astra.app.process.ProcessHub
import com.astra.app.session.SessionHub
import kotlinx.coroutines.delay
import kotlin.math.max

@Composable
fun StartrailScreen(vm: PlanViewModel, pv: ProcViewModel, onBack: () -> Unit, onSession: () -> Unit) {
    val stops = remember { Stops.shutterNs(vm.hw.asLimits()) }
    val isos = remember { Stops.iso(vm.hw.asLimits()) }
    val start = rememberStarter(onSession) { vm.createTrail() }
    val sessions by vm.sessions.collectAsState()
    val proc by ProcessHub.state.collectAsState()
    val custom = Presets.STARTRAIL.size
    val trails = sessions.filter { it.kind == "STARTRAIL" || it.kind == "NIGHT" || it.kind == "ASTRO" }
    var tapMode by remember { mutableIntStateOf(0) }

    // Rebuild the preview shortly after any finishing option changes (fast second stage)
    LaunchedEffect(pv.fin, pv.selectedId, pv.trailReady) {
        if (pv.trailReady && pv.selectedId != 0L) { delay(350); pv.renderTrailPreview() }
    }
    LaunchedEffect(proc.finishedMs) { if (proc.ok) pv.refreshTrail() }

    ScreenFrame("Startrail", onBack) {
        Section("Capture preset") {
            ChoiceRow(options = listOf("Basic (60 min)", "Extended (120 min)", "Adaptive", "Custom"), selected = vm.tPreset) { vm.applyTrailPreset(it) }
            Text(Presets.STARTRAIL.getOrNull(vm.tPreset)?.note ?: "Your own settings", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
        }
        Section("Settings") {
            StepRow("Shutter", fmtSecs(vm.tExp), { vm.tExp = stepIn(stops, vm.tExp, -1); vm.tPreset = custom }, { vm.tExp = stepIn(stops, vm.tExp, 1); vm.tPreset = custom })
            StepRow("ISO", "${vm.tIso}", { vm.tIso = stepIn(isos, vm.tIso, -1); vm.tPreset = custom }, { vm.tIso = stepIn(isos, vm.tIso, 1); vm.tPreset = custom })
            StepRow("Interval", "${vm.tIntervalS} s", { vm.tIntervalS = max(1, vm.tIntervalS - 1); vm.tPreset = custom }, { vm.tIntervalS += 1; vm.tPreset = custom })
            if (vm.tAdaptive) StepRow("Duration", fmtDur(vm.tDurationMin * 60_000L), { vm.tDurationMin = max(10, vm.tDurationMin - 10) }, { vm.tDurationMin = minOf(720, vm.tDurationMin + 10) })
            else StepRow("Frames", "${vm.tFrames}", { vm.tFrames = max(20, vm.tFrames - 20); vm.tPreset = custom }, { vm.tFrames = minOf(3000, vm.tFrames + 20); vm.tPreset = custom })
            SwitchRow("Adaptive exposure", vm.tAdaptive, "Keeps the sky near a target level as clouds, the Moon or dawn change it; stops on severe overexposure") { vm.tAdaptive = it; vm.tFrames = if (it) 0 else if (vm.tFrames == 0) 600 else vm.tFrames }
            if (vm.tAdaptive) StepRow("Highest ISO", "${vm.tIsoMax}", { vm.tIsoMax = stepIn(isos, vm.tIsoMax, -1) }, { vm.tIsoMax = stepIn(isos, vm.tIsoMax, 1) })
            ChoiceRow("Format", listOf("RAW (DNG)", "RAW + JPEG"), vm.tFormat) { vm.tFormat = it }
            StepRow("Darks afterwards", "${vm.tDarks}", { vm.tDarks = max(0, vm.tDarks - 5) }, { vm.tDarks = minOf(40, vm.tDarks + 5) })
            StepRow("Start in", if (vm.tDelayMin == 0) "now" else "${vm.tDelayMin} min", { vm.tDelayMin = max(0, vm.tDelayMin - 5) }, { vm.tDelayMin = minOf(720, vm.tDelayMin + 5) })
            SwitchRow("Build the trail automatically when finished", vm.tAuto) { vm.tAuto = it }
        }
        Section("Sky advice") { InfoLines(vm.trailAdvice()) }
        if (SessionHub.running) Text("A session is already running. Stop it before starting another.", color = AstraColors.Amber)
        Primary("Start startrail session", enabled = !SessionHub.running, onClick = start)

        // ------------------------------------------------------------------ processing
        Section("Build a startrail image") {
            if (trails.isEmpty()) Text("No sessions yet.", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
            trails.take(10).forEach { s ->
                val c by produceState(listOf(0, 0, 0, 0, 0), s.id, s.state) { value = vm.counts(s.id) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.name, style = MaterialTheme.typography.bodyMedium)
                        Text("${c[0]} RAW frames, ${s.state.lowercase()}", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(onClick = { pv.select(s.id) }) { Text(if (pv.selectedId == s.id) "Selected" else "Select") }
                }
            }
            if (pv.selectedId != 0L) {
                if (pv.lightKinds.size > 1) ChoiceRow("Frame set", pv.lightKinds.map { "${it.first} (${it.second})" }, pv.lightKinds.indexOfFirst { it.first == pv.tr.kind }.coerceAtLeast(0)) { pv.tr = pv.tr.copy(kind = pv.lightKinds[it].first) }
                ChoiceRow("Blend", listOf("Maximum", "Lighten (keeps colour)", "Comet"), pv.tr.mode) { pv.tr = pv.tr.copy(mode = it) }
                if (pv.tr.mode == 2) StepRow("Tail length", "%.3f".format(pv.tr.decay), { pv.tr = pv.tr.copy(decay = max(0.90f, pv.tr.decay - 0.005f)) }, { pv.tr = pv.tr.copy(decay = minOf(0.999f, pv.tr.decay + 0.005f)) })
                SwitchRow("Stabilize against tripod drift", pv.tr.stabilize, "Aligns the foreground (below the horizon) frame by frame; stars keep moving") { pv.tr = pv.tr.copy(stabilize = it) }
                if (pv.tr.stabilize) {
                    Text("Foreground starts at %.0f%% of the image height".format(pv.tr.horizon * 100), style = MaterialTheme.typography.bodySmall)
                    Slider(value = pv.tr.horizon, onValueChange = { pv.tr = pv.tr.copy(horizon = it) }, valueRange = 0.3f..0.95f)
                }
                SwitchRow("Hot pixel correction", pv.tr.hotPixel) { pv.tr = pv.tr.copy(hotPixel = it) }
                Primary("Build trail from selected session", enabled = !proc.running && pv.counts[0] >= 2) { pv.enqueue("TRAIL") }
            }
        }
        ProcessStatus()

        if (pv.selectedId != 0L && pv.trailReady) {
            Section("Finish: circular trails, foreground and colour") {
                val bmp = pv.preview
                if (bmp != null) {
                    val f = pv.fin
                    Box(Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height).pointerInput(tapMode) {
                        detectTapGestures { off ->
                            val fx = off.x / size.width; val fy = off.y / size.height
                            val cur = pv.fin
                            pv.fin = when (tapMode) {
                                0 -> cur.copy(poleX = fx, poleY = fy)
                                1 -> cur.copy(x1 = fx, y1 = fy)
                                else -> cur.copy(x2 = fx, y2 = fy)
                            }
                        }
                    }) {
                        Image(bitmap = bmp.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth())
                        Canvas(Modifier.fillMaxWidth().aspectRatio(bmp.width.toFloat() / bmp.height)) {
                            if (f.circular) drawCircle(AstraColors.Red, 8.dp.toPx(), Offset(f.poleX * size.width, f.poleY * size.height), style = androidx.compose.ui.graphics.drawscope.Stroke(2f))
                            if (f.fgMask) {
                                drawLine(AstraColors.Amber, Offset(f.x1 * size.width, f.y1 * size.height), Offset(f.x2 * size.width, f.y2 * size.height), 2f)
                            }
                        }
                    }
                    if (pv.previewBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
                } else Text(if (pv.previewBusy) "Rendering..." else "Preview appears here.", color = AstraColors.Dim)
                SwitchRow("Circular trails", pv.fin.circular, "Extends the arcs around the celestial pole (tap the picture to place it)") { pv.fin = pv.fin.copy(circular = it); tapMode = 0 }
                if (pv.fin.circular) {
                    Text("Arc length to reach: ${pv.fin.extendDeg.toInt()} degrees", style = MaterialTheme.typography.bodySmall)
                    Slider(value = pv.fin.extendDeg, onValueChange = { pv.fin = pv.fin.copy(extendDeg = it) }, valueRange = 20f..360f)
                    ChoiceRow("Rotation direction", listOf("Counter-clockwise", "Clockwise"), if (pv.fin.dir > 0) 0 else 1) { pv.fin = pv.fin.copy(dir = if (it == 0) 1 else -1) }
                }
                SwitchRow("Foreground mask", pv.fin.fgMask, "Foreground from the clean average of all frames; sky from the trails. Tap two points on the horizon.") { pv.fin = pv.fin.copy(fgMask = it); tapMode = 1 }
                if (pv.fin.fgMask) {
                    ChoiceRow("Tap sets", listOf("Pole", "Horizon left", "Horizon right"), tapMode) { tapMode = it }
                    ChoiceRow("Foreground is", listOf("Below the line", "Above the line"), if (pv.fin.fgBelow) 0 else 1) { pv.fin = pv.fin.copy(fgBelow = it == 0) }
                    Text("Edge softness", style = MaterialTheme.typography.bodySmall)
                    Slider(value = pv.fin.feather, onValueChange = { pv.fin = pv.fin.copy(feather = it) }, valueRange = 0.005f..0.12f)
                }
                SwitchRow("Remove sky glow gradient", pv.fin.bgExtract) { pv.fin = pv.fin.copy(bgExtract = it) }
                Text("Colour enhancement: saturation %.2f".format(pv.fin.saturation), style = MaterialTheme.typography.bodySmall)
                Slider(value = pv.fin.saturation, onValueChange = { pv.fin = pv.fin.copy(saturation = it) }, valueRange = 0.6f..2.5f)
                Text("Trail brightness boost %.2f".format(pv.fin.boost), style = MaterialTheme.typography.bodySmall)
                Slider(value = pv.fin.boost, onValueChange = { pv.fin = pv.fin.copy(boost = it) }, valueRange = 0.7f..2.0f)
                Primary("Save image (16-bit TIFF + JPEG)", enabled = !pv.previewBusy) { pv.saveTrail() }
                if (pv.message.isNotEmpty()) Text(pv.message, color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
