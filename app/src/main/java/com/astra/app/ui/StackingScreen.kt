package com.astra.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.astra.app.field.DarkLibrary
import com.astra.app.field.DarkSet
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.astra.app.PlanViewModel
import com.astra.app.ProcViewModel
import com.astra.app.process.ProcessHub
import kotlin.math.max

@Composable
fun StackingScreen(vm: PlanViewModel, pv: ProcViewModel, onBack: () -> Unit, onGallery: () -> Unit) {
    val ctx = LocalContext.current
    val library by produceState(emptyList<DarkSet>()) { value=withContext(Dispatchers.IO) { DarkLibrary.entries(ctx) } }
    val sessions by vm.sessions.collectAsState()
    val proc by ProcessHub.state.collectAsState()
    val outs by remember(pv.selectedId) { pv.outputs(pv.selectedId) }.collectAsState(initial = emptyList())
    var confirm by remember { mutableStateOf(false) }
    val o = pv.st
    val cand = sessions.filter { it.kind != "TIMELAPSE" }

    ScreenFrame("Stacking", onBack) {
        Section("Session") {
            if (cand.isEmpty()) Text("No capture sessions yet.", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
            cand.take(12).forEach { s ->
                val c by produceState(listOf(0, 0, 0, 0, 0), s.id, s.state) { value = vm.counts(s.id) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(s.name, style = MaterialTheme.typography.bodyMedium)
                        Text("${c[0]} lights, ${c[1]} darks, ${c[3]} bias, ${c[2]} flats (${s.state.lowercase()})", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(onClick = { pv.select(s.id) }) { Text(if (pv.selectedId == s.id) "Selected" else "Select") }
                }
            }
        }
        if (pv.selectedId != 0L) {
            Section("Method") {
                if (pv.lightKinds.size > 1) ChoiceRow("Frame set", pv.lightKinds.map { "${it.first} (${it.second})" }, pv.lightKinds.indexOfFirst { it.first == o.kind }.coerceAtLeast(0)) { pv.st = o.copy(kind = pv.lightKinds[it].first) }
                ChoiceRow(options = listOf("Average", "Median", "Sigma clipping", "Weighted average", "Maximum"), selected = o.method) { pv.st = o.copy(method = it) }
                Text(
                    when (o.method) {
                        0 -> "Mean of all aligned frames. Fast, lowest noise, but satellites and hot pixels stay."
                        1 -> "Per-pixel median. Robust against outliers, slightly more noise than the mean. Slowest."
                        2 -> "Rejects pixels more than kappa sigma from the mean, then averages. Best general choice."
                        3 -> "Better frames (sharper, less noise) count more."
                        else -> "Keeps the brightest value: use for trails, not for deep stacking."
                    }, color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
                if (o.method == 2) {
                    StepRow("Kappa", "%.1f".format(o.kappa), { pv.st = o.copy(kappa = max(1.5f, o.kappa - 0.25f)) }, { pv.st = o.copy(kappa = minOf(5f, o.kappa + 0.25f)) })
                    StepRow("Clipping passes", "${o.iterations}", { pv.st = o.copy(iterations = max(1, o.iterations - 1)) }, { pv.st = o.copy(iterations = minOf(3, o.iterations + 1)) })
                }
            }
            Section("Pipeline") {
                SwitchRow("Align frames (star registration, sub-pixel)", o.align) { pv.st = o.copy(align = it) }
                SwitchRow("Reject bad frames", o.rejectBad, "Drops clouded, trailed or badly registered frames") { pv.st = o.copy(rejectBad = it) }
                SwitchRow("Hot pixel correction", o.hotPixel) { pv.st = o.copy(hotPixel = it) }
                SwitchRow("Dark frame subtraction", o.useDark, "${pv.counts[1]} darks available (3 or more are used)") { pv.st = o.copy(useDark = it) }
                if (o.useDark && library.isNotEmpty()) {
                    OutlinedButton(onClick = { pv.st = o.copy(libraryDarkSessionId=0L) }) { Text(if (o.libraryDarkSessionId == 0L) "Selected: session darks" else "Use session darks") }
                    library.forEach { d ->
                        OutlinedButton(onClick = { pv.st = o.copy(libraryDarkSessionId=d.sessionId) }) {
                            Text((if (o.libraryDarkSessionId == d.sessionId) "Selected: " else "Library: ") + "${d.name} · ISO ${d.frames.first().iso}")
                        }
                    }
                    Text("Library selection is checked against camera, geometry, ISO and exposure before stacking.", color=AstraColors.Dim)
                }
                SwitchRow("Bias frames", o.useBias, "${pv.counts[3]} available") { pv.st = o.copy(useBias = it) }
                SwitchRow("Flat field correction", o.useFlat, "${pv.counts[2]} available") { pv.st = o.copy(useFlat = it) }
                SwitchRow("Remove background gradient", o.bgExtract, "Fits a smooth surface to the sky background and subtracts it") { pv.st = o.copy(bgExtract = it) }
                SwitchRow("Colour calibration", o.colorCal, "Neutral background, star-based white balance") { pv.st = o.copy(colorCal = it) }
                ChoiceRow("Noise reduction", listOf("Off", "Light", "Medium", "Strong"), o.denoise) { pv.st = o.copy(denoise = it) }
                ChoiceRow("CPU threads (more = faster and hotter)", listOf("1", "2", "3"), o.threads - 1) { pv.st = o.copy(threads = it + 1) }
                Text("Output: 16-bit linear TIFF plus a stretched JPEG, at half the sensor resolution (2x2 superpixel, no demosaic interpolation). The original RAW files are never touched.", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
            }
            Primary("Stack ${pv.lightKinds.firstOrNull { it.first == o.kind }?.second ?: pv.counts[0]} frames", enabled = !proc.running && (pv.lightKinds.firstOrNull { it.first == o.kind }?.second ?: pv.counts[0]) >= 2) { pv.enqueue("STACK") }
        }
        ProcessStatus()
        if (pv.selectedId != 0L) {
            Section("Results of this session") {
                if (outs.isEmpty()) Text("Nothing yet.", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
                outs.forEach { Text("${it.kind}: ${it.path.substringAfterLast('/')}\n${it.note}", style = MaterialTheme.typography.bodySmall) }
                OutlinedButton(onClick = onGallery) { Text("Open the gallery") }
                OutlinedButton(onClick = { confirm = true }) { Text("Delete the RAW files to free space") }
            }
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete RAW files?") },
            text = { Text("The DNG files of this session are deleted. JPEGs and stacked results stay. This cannot be undone, and the session cannot be stacked again.") },
            confirmButton = { TextButton(onClick = { confirm = false; vm.deleteRaw(pv.selectedId); pv.select(pv.selectedId) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
    }
}
