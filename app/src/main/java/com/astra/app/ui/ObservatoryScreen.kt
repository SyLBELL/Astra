package com.astra.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.astra.app.ObsViewModel
import com.astra.app.astro.Astro
import com.astra.app.astro.NightInfo
import com.astra.app.data.AstraPrefs
import com.astra.app.session.SessionHub
import kotlinx.coroutines.launch

@Composable
fun ObservatoryScreen(vm: ObsViewModel, camera: com.astra.app.camera.CameraEngine, onBack: () -> Unit, onPlanned: (Long) -> Unit) {
    val scope = rememberCoroutineScope()
    val gps = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.useGps() }
    val info = vm.info
    val rec = vm.recommendation()

    ScreenFrame("Observatory", onBack) {
        Section("Location") {
            OutlinedTextField(vm.latText, { vm.latText = it }, label = { Text("Latitude (north positive)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(vm.lonText, { vm.lonText = it }, label = { Text("Longitude (east positive)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth())
            OutlinedTextField(vm.locName, { vm.locName = it }, label = { Text("Name (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { gps.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) }) { Text("Use GPS") }
                OutlinedButton(onClick = { vm.saveLocation() }) { Text("Save") }
            }
            if (vm.message.isNotEmpty()) Text(vm.message, color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
        }
        if (!AstraPrefs.hasLocation) { Text("Enter your location to see sun, Moon, twilight and Galactic Center times.", color = AstraColors.Amber); return@ScreenFrame }
        if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Section("Night") {
            ChoiceRow(options = listOf("Tonight", "Tomorrow", "In 2 days"), selected = vm.dayOffset) { vm.dayOffset = it; vm.refresh() }
            if (info != null) {
                InfoLines(listOf(
                    "Sunset ${Astro.fmt(info.sunset)}    Sunrise ${Astro.fmt(info.sunrise)}",
                    "Civil dusk ${Astro.fmt(info.civilDusk)}    Civil dawn ${Astro.fmt(info.civilDawn)}",
                    "Nautical dusk ${Astro.fmt(info.nauticalDusk)}    Nautical dawn ${Astro.fmt(info.nauticalDawn)}",
                    "Astronomical dusk ${Astro.fmt(info.astroDusk)}    Astronomical dawn ${Astro.fmt(info.astroDawn)}",
                    "Moonrise ${Astro.fmt(info.moonrise)}    Moonset ${Astro.fmt(info.moonset)}",
                    "Moon: ${info.moon.name}, %d%% illuminated, age %.1f days".format((info.moon.illum * 100).toInt(), info.moon.ageDays),
                    "Galactic Center: " + (info.gcWindow?.let { "above 15 degrees ${Astro.fmt(it.startMs)} to ${Astro.fmt(it.endMs)}, peak %.0f degrees".format(info.gcPeakAlt) } ?: "not above 15 degrees in the dark (peak %.0f)".format(info.gcPeakAlt)),
                ), mono = true)
                AltitudeChart(info, vm.targetIdx)
            }
        }
        Section("Target") {
            ChoiceRow(options = listOf("None") + Astro.TARGETS.map { it.name }, selected = vm.targetIdx + 1) { vm.targetIdx = it - 1 }
            if (info != null && vm.targetIdx >= 0) {
                val t = Astro.TARGETS[vm.targetIdx]
                val dark = info.darkWindow
                if (dark != null) {
                    val w = Astro.windows(dark.startMs, dark.endMs, 5, 15) { ms -> Astro.altAz(2, ms, AstraPrefs.lat, AstraPrefs.lon, t.ra, t.dec).first >= 25.0 }
                    Text(if (w.isEmpty()) "${t.name} is never above 25 degrees during the dark hours." else "${t.name} above 25 degrees: " + w.joinToString { "${Astro.fmt(it.startMs)}-${Astro.fmt(it.endMs)}" }, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        Section("Weather") {
            OutlinedButton(onClick = { vm.loadWeather() }) { Text("Load cloud forecast (online)") }
            if (vm.cloudStatus.isNotEmpty()) Text(vm.cloudStatus, color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall)
            vm.cloudAverage()?.let { Text("Average cloud cover during the night: $it%", style = MaterialTheme.typography.bodyMedium) }
        }
        Section("Light pollution") {
            Text("Bortle class ${vm.bortle()} (${vm.bortleSource()})", style = MaterialTheme.typography.bodyMedium)
            StepRow("Set Bortle", if (vm.bortleOverride == 0) "auto" else "${vm.bortleOverride}", { vm.setBortle(vm.bortleOverride - 1) }, { vm.setBortle(vm.bortleOverride + 1) })
            OutlinedButton(onClick = { vm.measureSky(camera) }, enabled = !vm.busy && !SessionHub.running) { Text("Measure sky with the camera") }
            InfoLines(vm.skyLines, AstraColors.Dim)
        }
        if (rec != null) Section("Capture recommendation") {
            InfoLines(rec.lines)
            Text(rec.verdict, style = MaterialTheme.typography.bodyMedium)
            rec.bestWindow?.let { Text("Recommended observation window: ${Astro.fmt(it.startMs)} to ${Astro.fmt(it.endMs)}", color = AstraColors.Ink, style = MaterialTheme.typography.bodyMedium) }
        }
        Section("Plan the whole night") {
            SwitchRow("Sunset to night timelapse", vm.optSunset) { vm.optSunset = it }
            SwitchRow("Milky Way block", vm.optMilkyWay, "When the Galactic Center is high in the dark") { vm.optMilkyWay = it }
            SwitchRow("Deep-sky block on the chosen target", vm.optTarget, "Needs a target above") { vm.optTarget = it }
            SwitchRow("Startrail blocks in the remaining dark time", vm.optTrail) { vm.optTrail = it }
            SwitchRow("Night to sunrise timelapse", vm.optSunrise) { vm.optSunrise = it }
            SwitchRow("Avoid the bright Moon", vm.optAvoidMoon, "Keeps lights frames to Moon-free time") { vm.optAvoidMoon = it }
            StepRow("Darks at the end", "${vm.optDarks}", { vm.optDarks = maxOf(0, vm.optDarks - 5) }, { vm.optDarks = minOf(40, vm.optDarks + 5) })
            StepRow("Bias at the end", "${vm.optBias}", { vm.optBias = maxOf(0, vm.optBias - 5) }, { vm.optBias = minOf(40, vm.optBias + 5) })
            StepRow("Flats at the end", "${vm.optFlats}", { vm.optFlats = maxOf(0, vm.optFlats - 5) }, { vm.optFlats = minOf(40, vm.optFlats + 5) })
            Primary("Create the schedule (you can edit it before starting)", enabled = info != null) {
                scope.launch { try { onPlanned(vm.planNight()) } catch (e: Exception) { vm.message = e.message ?: "Could not plan" } }
            }
        }
    }
}

@Composable
private fun AltitudeChart(info: NightInfo, targetIdx: Int) {
    val lat = AstraPrefs.lat; val lon = AstraPrefs.lon
    val from = info.windowStartMs
    val to = info.windowEndMs.coerceAtLeast(from + 1)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(60_000) } }
    val series = remember(info, targetIdx, lat, lon, from, to) {
        val sun = Astro.altitudeSeries(0, 0.0, 0.0, lat, lon, from, to, 10)
        val moon = Astro.altitudeSeries(1, 0.0, 0.0, lat, lon, from, to, 10)
        val gc = Astro.altitudeSeries(2, Astro.GC_RA, Astro.GC_DEC, lat, lon, from, to, 10)
        val t = Astro.TARGETS.getOrNull(targetIdx)?.let { Astro.altitudeSeries(2, it.ra, it.dec, lat, lon, from, to, 10) }
        listOf(sun to Color(0xFFE0A040), moon to Color(0xFFD9D4CF), gc to Color(0xFFD23B3B)) + (if (t != null) listOf(t to Color(0xFF7FB3FF)) else emptyList())
    }
    Canvas(Modifier.fillMaxWidth().height(180.dp).clipToBounds()) {
        val w = size.width; val h = size.height
        val inset = 4.dp.toPx()
        fun y(a: Double) = (inset + (h - 2 * inset) * (90.0 - a) / 180.0).toFloat()
        fun x(t: Long) = (w * (t - from).toFloat() / (to - from).toFloat())
        val sun = series.first().first
        for (i in 1 until sun.size) {
            val altitude = (sun[i - 1].second + sun[i].second) / 2
            val shade = when {
                altitude >= -0.833 -> Color(0x554F718E)
                altitude >= -18 -> Color(0x554F416F)
                else -> Color(0x88202442)
            }
            val left = x(sun[i - 1].first).coerceIn(0f, w)
            val right = x(sun[i].first).coerceIn(0f, w)
            drawRect(shade, Offset(left, 0f), androidx.compose.ui.geometry.Size((right - left).coerceAtLeast(0f) + 1f, h))
        }
        for (alt in listOf(-45.0, 0.0, 45.0)) {
            drawLine(if (alt == 0.0) Color(0x66FFFFFF) else Color(0x22FFFFFF),
                Offset(0f, y(alt)), Offset(w, y(alt)), 1f)
        }
        for ((s, c) in series) {
            for (i in 1 until s.size) drawLine(c, Offset(x(s[i - 1].first), y(s[i - 1].second)), Offset(x(s[i].first), y(s[i].second)), 2.5f)
        }
        if (now in from..to) drawLine(AstraColors.Mint, Offset(x(now), 0f), Offset(x(now), h), 3.dp.toPx())
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
        for (i in 0..4) Text(Astro.fmt(from + (to - from) * i / 4), style = MaterialTheme.typography.labelSmall, color = AstraColors.Dim)
    }
    Text(
        "Green line · phone time ${Astro.fmt(now)}" + (if (now !in from..to) " (outside this date range)" else ""),
        color = AstraColors.Mint, style = MaterialTheme.typography.bodySmall,
    )
    Text(
        "Background · blue daylight, violet twilight, dark blue astronomical night. Horizon is 0°. Sun amber, Moon white, Galactic Center red" +
            (if (targetIdx >= 0) ", target blue" else "") + ".",
        modifier = Modifier.padding(top = 4.dp),
        color = AstraColors.Dim, style = MaterialTheme.typography.bodySmall,
    )
}
