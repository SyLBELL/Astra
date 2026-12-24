package com.astra.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import com.astra.app.PlanViewModel
import com.astra.app.ProcViewModel
import com.astra.app.camera.Stops
import com.astra.app.process.VideoOpts
import com.astra.app.session.SessionHub
import kotlin.math.max

@Composable
fun TimelapseScreen(vm: PlanViewModel, pv: ProcViewModel, onBack: () -> Unit, onReady: () -> Unit) {
    val lim = remember { vm.hw.asLimits() }
    val stops = remember { Stops.shutterNs(lim) }
    val isos = remember { Stops.iso(lim) }
    val (info, warn) = vm.lapseLines()
    val sessions by vm.sessions.collectAsState()
    val adaptive = vm.lMode != 0
    fun setMode(m: Int) {
        if (m == 4) { vm.applyMilkyWayPreset(); return }
        vm.lMode = m
        when (m) {
            1 -> { vm.lExp = 4_000_000L.coerceAtLeast(vm.hw.expMinNs); vm.lIso = 100.coerceAtLeast(vm.hw.isoMin); vm.lExpMax = 4_000_000_000L; vm.lIsoMax = 3200; vm.lIntervalS = 12; vm.lDurationMin = 120 }
            2 -> { vm.lExp = 4_000_000_000L; vm.lIso = 1600.coerceIn(vm.hw.isoMin, vm.hw.isoMax); vm.lExpMax = 4_000_000_000L; vm.lIsoMax = 3200; vm.lIntervalS = 12; vm.lDurationMin = 120 }
            3 -> { vm.lExp = 8_000_000_000L.coerceAtMost(vm.hw.expMaxNs); vm.lIso = 1600.coerceIn(vm.hw.isoMin, vm.hw.isoMax); vm.lExpMax = 8_000_000_000L.coerceAtMost(vm.hw.expMaxNs); vm.lIsoMax = 3200; vm.lIntervalS = 10; vm.lDurationMin = 90 }
            else -> { vm.lExp = 1_000_000_000L; vm.lIso = 200; vm.lIntervalS = 10; vm.lDurationMin = 60 }
        }
    }
    ScreenFrame("Timelapse", onBack) {
        Section("Mode") {
            ChoiceRow(options = listOf("Manual", "Sunset to night", "Night to sunrise", "Custom adaptive", "Milky Way"), selected = vm.lMode) { setMode(it) }
            Text(
                when (vm.lMode) {
                    1 -> "Follows sunset, golden hour, blue hour and the three twilights into the night. Exposure ramps smoothly."
                    2 -> "Follows the night into dawn: astronomical, nautical, civil twilight and sunrise."
                    3 -> "Adaptive ramp for any astro timelapse (for example the Milky Way): you set the limits."
                    4 -> "Night-sky preset with a conservative shutter limit and slow exposure adjustments. Check focus on a bright star before starting."
                    else -> "Fixed exposure, ISO and interval."
                }, color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
        }
        if (!adaptive) {
            Section("Exposure") {
                StepRow("Shutter", fmtSecs(vm.lExp), { vm.lExp = stepIn(stops, vm.lExp, -1) }, { vm.lExp = stepIn(stops, vm.lExp, 1) })
                StepRow("ISO", "${vm.lIso}", { vm.lIso = stepIn(isos, vm.lIso, -1) }, { vm.lIso = stepIn(isos, vm.lIso, 1) })
            }
        } else {
            Section("Exposure limits") {
                StepRow("Longest shutter", fmtSecs(vm.lExpMax), { vm.lExpMax = stepIn(stops, vm.lExpMax, -1) }, { vm.lExpMax = stepIn(stops, vm.lExpMax, 1) })
                StepRow("Lowest ISO", "${vm.lIsoMin}", { vm.lIsoMin = stepIn(isos, vm.lIsoMin, -1) }, { vm.lIsoMin = stepIn(isos, vm.lIsoMin, 1) })
                StepRow("Highest ISO", "${vm.lIsoMax}", { vm.lIsoMax = stepIn(isos, vm.lIsoMax, -1) }, { vm.lIsoMax = stepIn(isos, vm.lIsoMax, 1) })
                StepRow("Exposure compensation", "%+.1f EV".format(vm.lEvTenths / 3f), { vm.lEvTenths = (vm.lEvTenths - 1).coerceAtLeast(-6) }, { vm.lEvTenths = (vm.lEvTenths + 1).coerceAtMost(6) })
                StepRow("Max change per frame", "%.2f EV".format(vm.lMaxStepThirds / 3f), { vm.lMaxStepThirds = (vm.lMaxStepThirds - 1).coerceAtLeast(1) }, { vm.lMaxStepThirds = (vm.lMaxStepThirds + 1).coerceAtMost(6) })
                ChoiceRow("White balance", listOf("Daylight (locked)", "Auto", "Adaptive by sun height"), vm.lAwb) { vm.lAwb = it }
                Text("Exposure follows the predicted light level of the sun plus the histogram of each frame (median and highlights), changing at most the step above per frame, shutter first and ISO second.", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
            }
        }
        Section("Capture") {
            StepRow("Interval", "${vm.lIntervalS} s", { vm.lIntervalS = max(1, vm.lIntervalS - 1) }, { vm.lIntervalS += 1 })
            StepRow("Duration", fmtDur(vm.lDurationMin * 60_000L), { vm.lDurationMin = max(5, vm.lDurationMin - 5) }, { vm.lDurationMin = minOf(720, vm.lDurationMin + 5) })
            if (vm.lMode in 1..2) SwitchRow("Use the recommended time window", vm.lStartRecommended, "From the sun and twilight times of your location") { vm.lStartRecommended = it }
            SwitchRow("Keep RAW as well", vm.lKeepRaw, "Large: about 24 MB per frame in addition to the JPEG") { vm.lKeepRaw = it }
        }
        Section("Video") {
            ChoiceRow("Frame rate", listOf("24 fps", "30 fps", "60 fps"), vm.lFps) { vm.lFps = it }
            ChoiceRow("Resolution", listOf("720p", "1080p", "4K"), vm.lRes) { vm.lRes = it }
            ChoiceRow("Codec", listOf("H.264", "HEVC"), if (vm.lHevc) 1 else 0) { vm.lHevc = it == 1 }
            SwitchRow("Deflicker", vm.lDeflicker, "Evens out small brightness steps between frames") { vm.lDeflicker = it }
            SwitchRow("Render automatically when finished", vm.lAuto) { vm.lAuto = it }
        }
        Section("Check") { InfoLines(info); Warn(warn) }
        if (SessionHub.running) Text("A session is already running. Stop it before starting another.", color = AstraColors.Amber)
        Primary("Use Timelapse settings", enabled = !SessionHub.running, onClick = onReady)

        val lapses = sessions.filter { it.kind == "TIMELAPSE" || it.kind == "NIGHT" }
        Section("Render a video from captured frames") {
            if (lapses.isEmpty()) Text("No timelapse sessions yet.", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
            lapses.take(8).forEach { s ->
                val counts by produceState(listOf(0, 0, 0, 0, 0), s.id, s.state) { value = vm.counts(s.id) }
                androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.weight(1f)) {
                        Text(s.name, style = MaterialTheme.typography.bodyMedium)
                        Text("${counts[4]} frames, ${s.state.lowercase()}", color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(enabled = counts[4] >= 2, onClick = {
                        pv.vid = VideoOpts(vm.fpsValue, vm.widthValue, vm.lHevc, vm.lDeflicker)
                        pv.selectedId = s.id
                        pv.enqueue("VIDEO")
                    }) { Text("Render") }
                }
            }
        }
        ProcessStatus()
    }
}
