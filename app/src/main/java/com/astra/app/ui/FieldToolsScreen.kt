package com.astra.app.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.astra.app.CameraViewModel
import com.astra.app.astro.Astro
import com.astra.app.astro.PlateSolution
import com.astra.app.astro.PlateSolver
import com.astra.app.astro.Target
import com.astra.app.data.AstraDb
import com.astra.app.data.AstraPrefs
import com.astra.app.device.PublicStorage
import com.astra.app.field.*
import com.astra.app.session.SessionHub
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private object PlateCatalog {
    @Volatile private var solver: PlateSolver? = null
    @Synchronized fun get(ctx: android.content.Context): PlateSolver = solver ?: PlateSolver(
        ctx.assets.open("sky/stars.tsv"),ctx.assets.open("sky/triangles.bin"),
    ).also { solver=it }
}

@Composable
fun FieldToolsScreen(vm: CameraViewModel, onBack: () -> Unit) {
    val ctx=LocalContext.current
    val scope=rememberCoroutineScope()
    val sessions by remember { AstraDb.get(ctx).sessions().all() }.collectAsState(initial=emptyList())
    val image by FieldPreview.image.collectAsState()
    var live by remember { mutableStateOf(FieldPreview.live) }
    var status by remember { mutableStateOf("") }
    var solving by remember { mutableStateOf(false) }
    var solution by remember { mutableStateOf<PlateSolution?>(null) }
    var reportId by remember { mutableLongStateOf(0L) }
    val report by produceState<QualityReport?>(null,reportId) {
        value=if (reportId == 0L) null else withContext(Dispatchers.IO) { QualityReport.load(ctx,reportId) }
    }
    val darks by produceState(emptyList<DarkSet>()) {
        value=withContext(Dispatchers.IO) { DarkLibrary.entries(ctx) }
    }
    DisposableEffect(Unit) { onDispose { FieldPreview.stop() } }
    ScreenFrame("Field tools",onBack) {
        Section("Night vision") {
            SwitchRow("Red night vision",FieldSettings.nightVision,"Dims the app window and uses a red palette.") { FieldSettings.setNight(it) }
        }
        Section("Smart Capture Guard") {
            SwitchRow("Monitor capture quality",FieldSettings.guard,"Checks clipping, scene darkening, star count, HFR and image displacement when available.") { FieldSettings.updateGuard(it) }
            SwitchRow("Pause after repeated warnings",FieldSettings.autoPause,"Two consecutive abnormal frames trigger a pause. Resume manually in Sessions.") { FieldSettings.setPause(it) }
            Text("JPEG-only frames do not provide star or focus measurements. Natural sky motion can resemble a shift.", color=AstraColors.Dim)
        }
        Section("Live stacking") {
            SwitchRow("Live preview stack",live,"A low-resolution monochrome preview, sampled every two seconds.") {
                live=it; FieldPreview.live=it
                if (!it) FieldPreview.reset()
            }
            val current=image
            if (current != null && live) {
                val bitmap=remember(current) {
                    Bitmap.createBitmap(IntArray(current.pixels.size) { i ->
                        val v=current.pixels[i]; (0xff shl 24) or (v shl 16) or (v shl 8) or v
                    },current.width,current.height,Bitmap.Config.ARGB_8888)
                }
                Image(bitmap.asImageBitmap(),"Live stack preview",Modifier.fillMaxWidth().height(160.dp),contentScale=ContentScale.Fit)
                Text("${current.frames} aligned samples · ${current.skipped} skipped")
                OutlinedButton(onClick={ FieldPreview.reset() }) { Text("Reset preview") }
                OutlinedButton(onClick={ scope.launch {
                    status=withContext(Dispatchers.IO) { runCatching {
                        PublicStorage.saveToDownloads(ctx,"live_${System.currentTimeMillis()}.png","image/png") {
                            check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it))
                        }.path
                    }.getOrElse { "Save failed: ${it.message}" } }
                } }) { Text("Save preview PNG") }
            } else Text("Point at a star field. The preview needs at least three matching stars.",color=AstraColors.Dim)
            if (live) Text("Live stacking uses the camera preview. Capture and RAW files remain separate.",color=AstraColors.Dim)
        }
        Section("Plate solving") {
            OutlinedButton(enabled=!solving,onClick={ scope.launch {
                solving=true; FieldPreview.solving=true; status="Waiting for a star field…"; solution=null
                try {
                    val start=System.currentTimeMillis()
                    val field=withTimeoutOrNull(15000) { FieldPreview.field.filterNotNull().first { it.time > start && it.stars.size >= 5 } }
                    if (field == null) status="No usable star field. Check preview and focus."
                    else {
                        status="Matching offline catalog…"
                        solution=withContext(Dispatchers.Default) { PlateCatalog.get(ctx).solve(field.stars,field.width,field.height) }
                        status=if (solution == null) "No reliable match. Try a wider, sharper star field." else "Solution found. Verify against a known target."
                    }
                } catch (e: Exception) { status="Solve failed: ${e.message}" }
                finally { solving=false; FieldPreview.solving=false }
            } }) { Text(if (solving) "Solving…" else "Solve current preview") }
            solution?.let { Text("J2000 RA %.3f° · Dec %+.3f°\nRotation %.1f° · %d matches · RMS %.1f px".format(it.ra,it.dec,it.rotation,it.matches,it.rmsPx)) }
            Text("Offline HYG catalog. Wide-angle distortion and sparse fields can prevent a match.",color=AstraColors.Dim)
        }
        Section("Auto Star Focus") {
            OutlinedButton(enabled=!SessionHub.running && vm.engine.limits.manualFocus,onClick={ vm.startStarFocus(); onBack() }) { Text("Start star-only focus sweep") }
            Text("Aim at several unsaturated stars. The original focus is restored when measurements are weak.",color=AstraColors.Dim)
        }
        TargetFinder()
        Section("Dark frame library") {
            if (darks.isEmpty()) Text("No sessions with at least three dark RAWs.",color=AstraColors.Dim)
            darks.forEach { d ->
                val f=d.frames.first()
                Text("${d.name} · ${d.frames.size} darks · camera ${d.meta.cameraId} · ISO ${f.iso} · %.3f s".format(f.exposureNs/1e9))
            }
            Text("Choose a compatible set in Stacking. Temperature was not recorded, so thermal matching cannot be guaranteed.",color=AstraColors.Dim)
        }
        Section("Session quality report") {
            sessions.take(30).forEach { s ->
                OutlinedButton(onClick={ reportId=s.id }) { Text(if (reportId == s.id) "Selected ${s.name}" else s.name) }
            }
            report?.let { r ->
                Text(r.text())
                OutlinedButton(onClick={ scope.launch {
                    status=withContext(Dispatchers.IO) { runCatching {
                        PublicStorage.saveToDownloads(ctx,"quality_${reportId}_${System.currentTimeMillis()}.txt","text/plain","ASTRA/Reports") { it.write(r.text().toByteArray()) }.path
                    }.getOrElse { "Export failed: ${it.message}" } }
                } }) { Text("Export quality report") }
            }
        }
        if (status.isNotBlank()) Text(status,color=AstraColors.Amber)
        Text("Catalog data: HYG v4.1, David Nash / Astronexus, CC BY-SA 4.0.",color=AstraColors.Dim)
    }
}

@Composable
private fun TargetFinder() {
    val ctx=LocalContext.current
    val targets=listOf(Astro.GALACTIC_CENTER)+Astro.TARGETS
    var target by remember { mutableStateOf<Target>(targets.first()) }
    val lat=AstraPrefs.lat; val lon=AstraPrefs.lon
    var pointing by remember { mutableStateOf<Pointing?>(null) }
    var available by remember { mutableStateOf(true) }
    DisposableEffect(lat,lon) {
        val sensor=if (lat.isFinite() && lon.isFinite()) PointingSensor(ctx,lat,lon) { pointing=it } else null
        available=sensor?.start() ?: false
        onDispose { sensor?.stop() }
    }
    val altAz by produceState<Pair<Double,Double>?>(null,target,lat,lon) {
        if (lat.isFinite() && lon.isFinite()) while (true) {
            value=withContext(Dispatchers.Default) { Astro.altAz(2,System.currentTimeMillis(),lat,lon,target.ra,target.dec) }
            delay(5000)
        }
    }
    Section("Target finder") {
        targets.forEach { t -> OutlinedButton(onClick={ target=t }) { Text(if (target == t) "Selected ${t.name}" else t.name) } }
        val pos=altAz; val p=pointing
        if (!available) Text("Set Observatory location and check the rotation sensor.",color=AstraColors.Dim)
        if (pos != null) Text("Target altitude %.1f° · true azimuth %.1f°".format(pos.first,pos.second))
        if (pos != null && p != null) {
            val da=PointingSensor.azDifference(pos.second,p.azimuth); val dh=pos.first-p.altitude
            Text("Aim ${if (da >= 0) "right" else "left"} %.1f° · ${if (dh >= 0) "up" else "down"} %.1f°".format(kotlin.math.abs(da),kotlin.math.abs(dh)))
            Text("Compass accuracy ${p.accuracy}/3. Calibrate the compass away from metal. Guidance is approximate.",color=AstraColors.Dim)
        }
    }
}
