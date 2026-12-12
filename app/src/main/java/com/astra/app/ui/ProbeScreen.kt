package com.astra.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.astra.app.ProbeViewModel
import com.astra.app.camera.CameraReport
import com.astra.app.camera.DeviceInfo
import com.astra.app.camera.Dim
import com.astra.app.camera.RawTestResult

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProbeScreen(vm: ProbeViewModel, onBack: () -> Unit) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { if (s.cameras.isEmpty()) vm.probe() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Hardware profile") },
                navigationIcon = { TextButton(onClick = onBack) { Text("Camera") } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = AstraColors.Sky),
                actions = {
                    TextButton(onClick = { vm.probe() }) { Text("Rescan") }
                    TextButton(onClick = { vm.export() }, enabled = s.cameras.isNotEmpty()) { Text("Export report") }
                },
            )
        },
    ) { pad ->
        LazyColumn(
            modifier = Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (s.loading || s.busyMessage != null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            s.busyMessage?.let { item { Note(it, AstraColors.Ink) } }
            s.error?.let { item { Note(it, AstraColors.Amber) } }
            s.exportedPath?.let { item { Note("Report saved to $it", AstraColors.Dim) } }
            s.device?.let { d -> item { DeviceCard(d, s.profileId, s.mainCameraId) } }
            if (s.tests.isNotEmpty()) item { TestsCard(s.tests) }
            items(s.cameras, key = { "${it.parentLogicalId}/${it.cameraId}" }) { cam ->
                CameraCard(cam, cam.cameraId == s.mainCameraId, s.busyMessage != null) { exp, iso ->
                    vm.runRawTest(cam, exp, iso)
                }
            }
        }
    }
}

@Composable
private fun Panel(title: String, accent: Boolean = false, body: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = AstraColors.Panel)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = if (accent) AstraColors.Red else AstraColors.Ink)
            body()
        }
    }
}

@Composable
private fun KV(k: String, v: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(k, Modifier.weight(0.42f), color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
        Text(v, Modifier.weight(0.58f), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Note(text: String, color: Color) = Text(text, color = color, style = MaterialTheme.typography.bodyMedium)

private fun yn(b: Boolean) = if (b) "yes" else "no"
private fun mp(d: Dim?) = d?.let { "$it  (%.1f MP)".format(it.megapixels) } ?: "not reported"
private fun exposure(ns: Long): String = if (ns >= 1_000_000_000L) "%.2f s".format(ns / 1e9) else "1/%.0f s".format(1e9 / ns)

@Composable
private fun DeviceCard(d: DeviceInfo, profile: String?, mainId: String?) = Panel("${d.manufacturer} ${d.model}") {
    KV("Device / product", "${d.device} / ${d.product}")
    KV("Hardware / SoC", "${d.hardware} / ${d.socModel}")
    KV("Android", "${d.androidRelease} (SDK ${d.sdkInt})")
    KV("Hardware profile", profile ?: "none matched (generic)")
    KV("Main camera", mainId ?: "no openable back camera")
    KV("Thermal status", d.thermalStatus)
    KV("Battery", "${d.batteryPercent ?: "?"}%  ${d.batteryTempC?.let { "%.1f °C".format(it) } ?: ""}")
}

@Composable
private fun TestsCard(tests: List<RawTestResult>) = Panel("RAW test captures", accent = true) {
    tests.forEach { t ->
        KV("Camera / RAW size", "${t.cameraId} / ${t.rawSize}")
        KV("Exposure req → got", "${exposure(t.requestedExposureNs)} → ${t.actualExposureNs?.let(::exposure) ?: "?"}")
        KV("ISO req → got", "${t.requestedIso} → ${t.actualIso ?: "?"}")
        KV("Wall time", "${t.captureWallTimeMs} ms")
        KV("DNG size", "%.1f MB".format(t.dngBytes / 1e6))
        t.notes.forEach { Text(it, color = AstraColors.Amber, style = MaterialTheme.typography.bodySmall) }
        Text(t.dngPath, color = AstraColors.Dim, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun CameraCard(c: CameraReport, isMain: Boolean, busy: Boolean, onTest: (Long, Int) -> Unit) {
    val title = buildString {
        append("Camera ${c.cameraId}, ${c.facing.lowercase()}")
        c.parentLogicalId?.let { append(", physical of $it") }
        if (isMain) append(" — main")
    }
    Panel(title, accent = isMain) {
        KV("Hardware level", c.hardwareLevel)
        KV("RAW / manual sensor / manual post", "${yn(c.supportsRaw)} / ${yn(c.supportsManualSensor)} / ${yn(c.supportsManualPostProcessing)}")
        KV("Pixel array", mp(c.pixelArraySize))
        KV("Active array", mp(c.activeArraySize))
        KV("Max-res pixel array", mp(c.pixelArraySizeMaxRes))
        KV("Largest RAW", c.largestRaw?.let { mp(it.size) } ?: "not supported")
        KV("Max-res RAW", c.rawSizesMaxRes.firstOrNull()?.let { mp(it.size) } ?: "none")
        KV("Estimated DNG", c.estimatedDngBytes?.let { "%.1f MB".format(it / 1e6) } ?: "-")
        KV("Exposure", c.exposureRangeNs?.let { "${exposure(it.first)} – ${exposure(it.second)}" } ?: "not reported")
        KV("ISO", c.sensitivityRange?.let { "${it.first} – ${it.second} (analog ≤ ${c.maxAnalogSensitivity ?: "?"})" } ?: "not reported")
        KV("Focal length / aperture", "${c.focalLengthsMm.joinToString()} mm / f/${c.apertures.joinToString()}")
        KV("Sensor size", c.physicalSensorSizeMm?.let { "$it mm" } ?: "not reported")
        KV("Min focus", c.minFocusDistanceDiopters?.let { if (it == 0f) "fixed focus" else "%.2f D (%.1f cm)".format(it, 100f / it) } ?: "-")
        KV("Focus calibration", c.focusCalibration)
        KV("CFA / white level", "${c.cfaArrangement} / ${c.whiteLevel ?: "?"}")
        KV("Black level", c.blackLevelPattern.joinToString().ifEmpty { "-" })
        KV("JPEG / YUV max", "${c.jpegMaxSize ?: "-"} / ${c.yuvMaxSize ?: "-"}")
        KV("OIS", c.opticalStabilization.joinToString().ifEmpty { "-" })
        KV("Noise reduction", c.noiseReductionModes.joinToString())
        KV("Hot pixel", c.hotPixelModes.joinToString())
        KV("Physical cameras", c.physicalCameraIds.joinToString().ifEmpty { "-" })
        KV("Capabilities", c.capabilities.joinToString())
        KV("Guaranteed stream sets", "${c.mandatoryStreamCombinations.size} (full list in report)")
        c.warnings.forEach { Text(it, color = AstraColors.Amber, style = MaterialTheme.typography.bodySmall) }

        val exp = c.exposureRangeNs
        val iso = c.sensitivityRange
        if (c.openable && c.supportsRaw && c.supportsManualSensor && exp != null && iso != null) {
            val maxExp = minOf(exp.second, 30_000_000_000L)
            val testIso = 800.coerceIn(iso.first, iso.second)
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onTest(minOf(1_000_000_000L, maxExp), testIso) }, enabled = !busy) {
                    Text("Test RAW 1 s")
                }
                OutlinedButton(onClick = { onTest(maxExp, testIso) }, enabled = !busy) {
                    Text("Test RAW ${exposure(maxExp)}")
                }
            }
        } else if (c.openable) {
            Text("RAW test unavailable for this camera (see warnings).", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
        }
    }
}
