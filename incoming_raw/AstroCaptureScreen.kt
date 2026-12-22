package com.astra.app.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.astra.app.PlanViewModel
import com.astra.app.Presets
import com.astra.app.astro.Astro
import com.astra.app.camera.Stops
import com.astra.app.data.AstraPrefs
import com.astra.app.session.SessionHub
import kotlin.math.max

@Composable
fun AstroCaptureScreen(vm: PlanViewModel, onBack: () -> Unit, onSession: () -> Unit) {
    val stops = remember { Stops.shutterNs(vm.hw.asLimits()).filter { it >= 250_000_000L }.ifEmpty { Stops.shutterNs(vm.hw.asLimits()) } }
    val isos = remember { Stops.iso(vm.hw.asLimits()) }
    val start = rememberStarter(onSession) { vm.createAstro() }
    val (info, warn) = vm.astroLines()
    val custom = Presets.ASTRO.size
    ScreenFrame("Astro capture", onBack) {
        Section("Preset") {
            ChoiceRow(options = Presets.ASTRO.map { it.name.lowercase().split(' ').joinToString(" ") { w -> w.replaceFirstChar { c -> c.uppercase() } } } + "Custom",
                selected = vm.aPreset, onSelect = { vm.applyAstroPreset(it) })
            Text(Presets.ASTRO.getOrNull(vm.aPreset)?.note ?: "Your own settings", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
        }
        Section("Exposure") {
            StepRow("Shutter", fmtSecs(vm.aExp), { vm.aExp = stepIn(stops, vm.aExp, -1); vm.aPreset = custom }, { vm.aExp = stepIn(stops, vm.aExp, 1); vm.aPreset = custom })
            StepRow("ISO", "${vm.aIso}", { vm.aIso = stepIn(isos, vm.aIso, -1); vm.aPreset = custom }, { vm.aIso = stepIn(isos, vm.aIso, 1); vm.aPreset = custom })
            StepRow("Interval", "${vm.aIntervalS} s", { vm.aIntervalS = max(1, vm.aIntervalS - 1); vm.aPreset = custom }, { vm.aIntervalS += 1; vm.aPreset = custom })
            StepRow("Frames", "${vm.aFrames}", { vm.aFrames = max(10, vm.aFrames - 10); vm.aPreset = custom }, { vm.aFrames = minOf(3000, vm.aFrames + 10); vm.aPreset = custom })
            ChoiceRow("Format", listOf("RAW (DNG)", "RAW + JPEG"), vm.aFormat) { vm.aFormat = it }
            ChoiceRow("Stacking method for later", listOf("Average", "Median", "Sigma clipping", "Weighted", "Maximum"), vm.aStack) { vm.aStack = it; vm.aPreset = custom }
            SwitchRow("Exposure bracketing", vm.aBracket, "Each interval also shoots -1 EV and +1 EV (kept out of the stack)") { vm.aBracket = it }
        }
        Section("Calibration frames (taken after the lights)") {
            StepRow("Darks", "${vm.aDarks}", { vm.aDarks = max(0, vm.aDarks - 5) }, { vm.aDarks = minOf(60, vm.aDarks + 5) })
            StepRow("Bias", "${vm.aBias}", { vm.aBias = max(0, vm.aBias - 5) }, { vm.aBias = minOf(60, vm.aBias + 5) })
            StepRow("Flats", "${vm.aFlats}", { vm.aFlats = max(0, vm.aFlats - 5) }, { vm.aFlats = minOf(60, vm.aFlats + 5) })
            Text("Darks and bias need the lens covered (ASTRA waits and detects the cover, with an alert). Flats need an evenly lit surface.", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
        }
        Section("Schedule and target") {
            StepRow("Start in", if (vm.aDelayMin == 0) "now" else "${vm.aDelayMin} min", { vm.aDelayMin = max(0, vm.aDelayMin - 5) }, { vm.aDelayMin = minOf(720, vm.aDelayMin + 5) })
            val names = listOf("None") + Astro.TARGETS.map { it.name }
            ChoiceRow("Target", names, vm.aTarget + 1) { vm.aTarget = it - 1 }
            if (AstraPrefs.hasLocation && vm.aTarget >= 0) {
                val t = Astro.TARGETS[vm.aTarget]
                val alt = Astro.altAz(2, System.currentTimeMillis(), AstraPrefs.lat, AstraPrefs.lon, t.ra, t.dec).first
                Text("${t.name} is at %.0f degrees altitude now%s.".format(alt, if (alt < 20) " (low: poor transparency)" else ""), color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
            }
            SwitchRow("Process automatically when finished", vm.aAuto, "Starts stacking in the background after the session") { vm.aAuto = it }
        }
        Section("Check") {
            InfoLines(info)
            Warn(warn)
        }
        if (SessionHub.running) Text("A session is already running. Stop it before starting another.", color = AstraColors.Amber)
        Primary("Start capture session", enabled = !SessionHub.running, onClick = start)
    }
}
