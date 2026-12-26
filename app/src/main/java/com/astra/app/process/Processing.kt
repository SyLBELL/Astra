package com.astra.app.process

import android.content.Context
import android.graphics.Bitmap
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import android.app.Notification
import android.content.pm.ServiceInfo
import androidx.core.app.NotificationCompat
import com.astra.app.AstraApp
import com.astra.app.data.AstraDb
import com.astra.app.data.AstraJson
import com.astra.app.data.FrameEntity
import com.astra.app.data.OutputEntity
import com.astra.app.data.SessionEntity
import com.astra.app.device.ExperimentLog
import com.astra.app.device.PublicStorage
import com.astra.app.device.RunLog
import com.astra.app.nat.Native
import com.astra.app.session.ResourceGuard
import com.astra.app.session.SessionHub
import com.astra.app.session.SessionMeta
import com.astra.app.session.Verdict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Post-capture work: calibration masters, stacking, startrails and video rendering. Runs in a WorkManager worker. */
object Processing {
    private fun stamp() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    private val METHODS = listOf("average", "median", "sigma", "weighted", "max")

    private fun hub(change: (ProcState) -> ProcState) = ProcessHub.state.update(change)

    /** Polls the native job: progress, stage, thermal safety and "a capture session is running" pauses. */
    private suspend fun <T> native(ctx: Context, title: String, block: () -> T): T = coroutineScope {
        val guard = ResourceGuard(ctx)
        var paused = false
        val poll = launch {
            while (isActive) {
                val snap = guard.snapshot()
                val v = guard.evaluate(snap, 0)
                val wantPause = SessionHub.running || v is Verdict.Pause || (paused && !guard.canResume(snap))
                if (v is Verdict.Stop) { Native.cancel(true); hub { it.copy(message = v.reason) } }
                if (ProcessHub.cancelRequested) Native.cancel(true)
                if (wantPause != paused) { paused = wantPause; Native.pause(paused) }
                val stage = Native.stage() + if (paused) " (paused: ${if (SessionHub.running) "capture running" else "cooling down"})" else ""
                hub { it.copy(title = title, stage = stage, percent = Native.progress() / 10) }
                delay(700)
            }
        }
        try {
            withContext(Dispatchers.Default) { block() }
        } finally {
            poll.cancel()
            Native.pause(false)
        }
    }

    suspend fun run(ctx: Context, job: ProcessJob): ProcResult {
        ProcessHub.cancelRequested = false
        Native.reset()
        val db = AstraDb.get(ctx)
        val session = db.sessions().get(job.sessionId) ?: return ProcResult(false, "Session not found")
        val meta = try { AstraJson.decodeFromString<SessionMeta>(session.metaJson) } catch (e: Exception) { SessionMeta() }
        val log = ExperimentLog.begin(ctx, "process_${job.type.lowercase()}")
        log.log("Job ${job.type} on session ${session.name} (id ${session.id})")
        hub { ProcState(running = true, title = "${job.type.lowercase()} ${session.name}", stage = "Starting") }
        val files = Files(ctx)
        return try {
            val r = when (job.type) {
                "STACK" -> stack(ctx, db, session, meta, job.stack, files, log)
                "TRAIL" -> trail(ctx, db, session, meta, job.trail, files, log)
                "VIDEO" -> video(ctx, db, session, meta, job.video, files, log)
                else -> ProcResult(false, "Unknown job ${job.type}")
            }
            log.finish(if (r.ok) "OK ${r.message}" else "FAILED ${r.message}")
            hub { it.copy(running = false, ok = r.ok, message = r.message, percent = if (r.ok) 100 else it.percent, finishedMs = System.currentTimeMillis()) }
            r
        } catch (e: CancellationException) {
            Native.cancel(true)
            log.finish("CANCELED")
            hub { it.copy(running = false, ok = false, message = "Canceled", finishedMs = System.currentTimeMillis()) }
            throw e
        } catch (e: Exception) {
            log.log(e.stackTraceToString())
            log.finish("FAILED ${e.message}")
            hub { it.copy(running = false, ok = false, message = e.message ?: "failed", finishedMs = System.currentTimeMillis()) }
            ProcResult(false, e.message ?: "failed")
        } finally {
            files.cleanup()
        }
    }

    // ------------------------------------------------------------------------------------------- stacking

    private suspend fun fingerprint(frames: List<FrameEntity>, files: Files): String? {
        var total = 0L
        for (f in frames) total += files.readable(f.rawPath ?: return null)?.length() ?: return null
        return "${frames.size}:$total:${frames.joinToString(",") { it.rawPath.orEmpty() }.hashCode()}"
    }

    private suspend fun master(
        ctx: Context, db: AstraDb, sid: Long, kind: Int, code: String, wd: File, meta: SessionMeta, files: Files, log: RunLog, bias: String,
    ): String {
        val fr = db.frames().byKind(sid, code).filter { it.rawPath != null }
        if (fr.size < 3) return ""
        val out = File(wd, "master_$code.astm")
        val fp = File(wd, "master_$code.fp")
        val cur = fingerprint(fr, files) ?: return ""
        if (out.exists() && fp.exists() && fp.readText() == cur) { log.log("Reusing master $code ($cur)"); return out.path }
        val paths = fr.mapNotNull { files.readable(it.rawPath!!)?.path }.toTypedArray()
        hub { it.copy(stage = "Building master $code") }
        val rc = native(ctx, "Master $code") { Native.buildMaster(paths, kind, bias, out.path, meta.geom(), 2) }
        log.log("Master $code from ${paths.size} frames: code $rc")
        if (rc != 0) return ""
        fp.writeText(cur)
        return out.path
    }

    private suspend fun stack(ctx: Context, db: AstraDb, s: SessionEntity, meta: SessionMeta, o: StackOpts, files: Files, log: RunLog): ProcResult {
        val lights = db.frames().byKind(s.id, o.kind).filter { it.rawPath != null }
        if (lights.size < 2) return ProcResult(false, "Need at least 2 light frames with RAW files (found ${lights.size}).")
        val wd = Files.workDir(ctx, s.id)
        val geom = meta.geom()
        var dark = ""; var bias = ""; var flat = ""
        if (o.useBias) bias = master(ctx, db, s.id, 1, "B", wd, meta, files, log, "")
        if (o.useDark) {
            val darkId = if (o.libraryDarkSessionId != 0L) {
                val entry = com.astra.app.field.DarkLibrary.entries(ctx).firstOrNull { it.sessionId == o.libraryDarkSessionId }
                    ?: return ProcResult(false, "Selected dark library entry is unavailable.")
                if (!com.astra.app.field.DarkLibrary.compatible(entry, meta, lights))
                    return ProcResult(false, "Dark library camera, geometry, ISO or exposure does not match these lights.")
                entry.sessionId
            } else s.id
            dark = master(ctx, db, darkId, 0, "D", wd, meta, files, log, "")
            if (o.libraryDarkSessionId != 0L && dark.isEmpty())
                return ProcResult(false, "Could not build the selected dark library master. Check that its RAW files are available.")
        }
        if (o.useFlat) flat = master(ctx, db, s.id, 2, "F", wd, meta, files, log, bias)
        log.log("Calibration: dark=${dark.isNotEmpty()} bias=${bias.isNotEmpty()} flat=${flat.isNotEmpty()}")
        val paths = lights.map { files.readable(it.rawPath!!)?.path ?: return ProcResult(false, "Cannot read ${it.rawPath}") }.toTypedArray()
        val tiff = File(wd, "stack.tif"); val prv = File(wd, "stack.prv")
        val ints = intArrayOf(o.method, o.iterations, if (o.align) 1 else 0, if (o.rejectBad) 1 else 0, if (o.hotPixel) 1 else 0,
            if (o.bgExtract) 1 else 0, if (o.colorCal) 1 else 0, o.denoise, o.threads, 150)
        val floats = floatArrayOf(o.kappa, 0.4f, 0.01f, 1f)
        val report = native(ctx, "Stacking ${lights.size} frames") {
            Native.stackRun(paths, geom, ints, floats, dark, flat, bias, File(wd, "registration.txt").path, tiff.path, prv.path)
        }
        log.log("Report: ${report.take(2000)}")
        if (report.startsWith("ERROR")) return ProcResult(false, report)
        val name = "stack_${METHODS.getOrElse(o.method) { "x" }}_${stamp()}"
        val note = org.json.JSONObject(report).let { "${it.getInt("used")} of ${it.getInt("frames")} frames used, ${it.getInt("rejected")} rejected, ${it.getInt("failedReg")} failed registration" }
        val jpg = savePreview(ctx, prv, "$name.jpg", s.folder) ?: return ProcResult(false, "Stack finished but the preview could not be saved")
        val tif = PublicStorage.copyIn(ctx, tiff, "$name.tif", "image/tiff", s.folder)
        db.outputs().insert(OutputEntity(sessionId = s.id, kind = "STACK", path = jpg, createdMs = System.currentTimeMillis(), note = "$note. 16-bit TIFF: ${tif.path}"))
        File(wd, "stack_report.json").writeText(report)
        return ProcResult(true, "$note. Saved $jpg and TIFF.")
    }

    private fun savePreview(ctx: Context, prv: File, name: String, folder: String): String? {
        val px = Native.readPreview(prv.path)
        if (px.size < 3) return null
        val w = px[0]; val h = px[1]
        val bmp = Bitmap.createBitmap(px, 2, w, w, h, Bitmap.Config.ARGB_8888)
        val bos = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 95, bos)
        bmp.recycle()
        return PublicStorage.saveToDownloads(ctx, name, "image/jpeg", folder) { it.write(bos.toByteArray()) }.path
    }

    // ------------------------------------------------------------------------------------------- startrail

    private suspend fun trail(ctx: Context, db: AstraDb, s: SessionEntity, meta: SessionMeta, o: TrailOpts, files: Files, log: RunLog): ProcResult {
        val lights = db.frames().byKind(s.id, o.kind).filter { it.rawPath != null }
        if (lights.size < 2) return ProcResult(false, "Need at least 2 RAW frames (found ${lights.size}).")
        val wd = Files.workDir(ctx, s.id)
        val dark = master(ctx, db, s.id, 0, "D", wd, meta, files, log, "")
        val paths = lights.map { files.readable(it.rawPath!!)?.path ?: return ProcResult(false, "Cannot read ${it.rawPath}") }.toTypedArray()
        val ints = intArrayOf(o.mode, if (o.hotPixel) 1 else 0, if (o.stabilize) 1 else 0, o.threads)
        val rep = native(ctx, "Startrail ${lights.size} frames") {
            Native.trailStack(paths, meta.geom(), ints, floatArrayOf(o.decay, o.horizon), dark, File(wd, "trail_max.f3").path, File(wd, "trail_mean.f3").path)
        }
        log.log("Trail stack: $rep")
        if (rep.startsWith("ERROR")) return ProcResult(false, rep)
        val j = org.json.JSONObject(rep)
        val hours = (lights.last().tsMs - lights.first().tsMs) / 3.6e6
        File(wd, "trail_info.txt").writeText("${j.getInt("width")} ${j.getInt("height")} ${15.041 * hours}")
        // first rendering with default finishing options, saved as the session's trail result
        val r = finishTrail(ctx, s, FinishOpts(), save = true)
        return if (r != null) ProcResult(true, "Startrail of ${lights.size} frames built. ${r}") else ProcResult(false, "Trail finishing failed")
    }

    /** Fast second stage: renders the trail with circular extension / foreground / enhancement. save=false only returns a preview. */
    suspend fun finishTrail(ctx: Context, s: SessionEntity, o: FinishOpts, save: Boolean): String? = withContext(Dispatchers.Default) {
        val wd = Files.workDir(ctx, s.id)
        val info = File(wd, "trail_info.txt").takeIf { it.exists() }?.readText()?.trim()?.split(" ") ?: return@withContext null
        val w = info[0].toInt(); val h = info[1].toInt(); val arc = info[2].toFloat()
        val tiff = if (save) File(wd, "trail.tif").path else ""
        val prv = File(wd, "trail.prv").path
        val ints = intArrayOf(if (o.circular) 1 else 0, o.dir, if (o.fgMask) 1 else 0, if (o.fgBelow) 1 else 0, if (o.bgExtract) 1 else 0)
        val floats = floatArrayOf(o.poleX * w, o.poleY * h, max1(arc), o.extendDeg, o.x1 * w, o.y1 * h, o.x2 * w, o.y2 * h,
            o.feather * h, o.saturation, o.boost)
        val rep = Native.trailFinish(File(wd, "trail_max.f3").path, File(wd, "trail_mean.f3").path, ints, floats, tiff, prv)
        if (rep.startsWith("ERROR")) return@withContext null
        if (!save) return@withContext prv
        val name = "startrail_${stamp()}"
        val jpg = savePreview(ctx, File(prv), "$name.jpg", s.folder) ?: return@withContext null
        val tif = PublicStorage.copyIn(ctx, File(tiff), "$name.tif", "image/tiff", s.folder)
        AstraDb.get(ctx).outputs().insert(OutputEntity(sessionId = s.id, kind = "TRAIL", path = jpg, createdMs = System.currentTimeMillis(), note = "16-bit TIFF: ${tif.path}"))
        "Saved $jpg"
    }
    private fun max1(v: Float) = if (v < 0.01f) 0.01f else v

    // ------------------------------------------------------------------------------------------- video

    private suspend fun video(ctx: Context, db: AstraDb, s: SessionEntity, meta: SessionMeta, o: VideoOpts, files: Files, log: RunLog): ProcResult {
        val frames = db.frames().byKind(s.id, "T").filter { it.jpegPath != null }
        if (frames.size < 2) return ProcResult(false, "Need at least 2 JPEG timelapse frames (found ${frames.size}).")
        val jpgs = ArrayList<File>(); val levels = ArrayList<Float>()
        for (f in frames) { val file = files.readable(f.jpegPath!!) ?: continue; jpgs.add(file); levels.add(f.level) }
        val name = "timelapse_${stamp()}.mp4"
        val rotation = (90 + meta.deviceRotation) % 360   // JPEG data is stored in sensor orientation
        val out = withContext(Dispatchers.Default) {
            VideoEncoder.render(ctx, jpgs, levels, name, s.folder, o.fps, o.width, o.hevc, o.deflicker, rotation,
                { done, total -> hub { it.copy(title = "Rendering video", stage = "Frame $done/$total", percent = done * 100 / total) } },
                { ProcessHub.cancelRequested })
        }
        log.log("Video: ${out.path} ${out.message}")
        db.outputs().insert(OutputEntity(sessionId = s.id, kind = "VIDEO", path = out.path, createdMs = System.currentTimeMillis(), note = out.message))
        return ProcResult(true, "${out.message}. Saved ${out.path}")
    }
}

// ------------------------------------------------------------------------------------------- scheduling

object ProcessScheduler {
    fun enqueue(ctx: Context, job: ProcessJob) {
        val req = OneTimeWorkRequestBuilder<ProcessWorker>()
            .setInputData(workDataOf("job" to AstraJson.encodeToString(job)))
            .addTag("astra_process").build()
        WorkManager.getInstance(ctx).enqueueUniqueWork("process_${job.sessionId}_${job.type}", ExistingWorkPolicy.REPLACE, req)
    }

    suspend fun enqueueAuto(ctx: Context, sessionId: Long) {
        val s = AstraDb.get(ctx).sessions().get(sessionId) ?: return
        when (s.kind) {
            "ASTRO" -> enqueue(ctx, ProcessJob("STACK", sessionId))
            "STARTRAIL" -> enqueue(ctx, ProcessJob("TRAIL", sessionId))
            "TIMELAPSE" -> enqueue(ctx, ProcessJob("VIDEO", sessionId))
            else -> {}
        }
    }

    fun cancel(ctx: Context) {
        ProcessHub.cancelRequested = true
        WorkManager.getInstance(ctx).cancelAllWorkByTag("astra_process")
    }
}

class ProcessWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private fun info(text: String): ForegroundInfo {
        val n: Notification = NotificationCompat.Builder(applicationContext, AstraApp.CH_PROCESS)
            .setSmallIcon(android.R.drawable.ic_popup_sync).setContentTitle("ASTRA processing").setContentText(text).setOngoing(true).build()
        return ForegroundInfo(4201, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = info("Preparing")

    override suspend fun doWork(): Result {
        val job = AstraJson.decodeFromString<ProcessJob>(inputData.getString("job") ?: return Result.failure())
        try { setForeground(info("Processing")) } catch (e: Exception) { /* background start not allowed: still run */ }
        // never compete with a running capture session for CPU, storage and heat
        while (SessionHub.running) { ProcessHub.state.update { it.copy(running = true, stage = "Waiting for the capture session to finish") }; delay(10_000) }
        val r = Processing.run(applicationContext, job)
        return if (r.ok) Result.success(workDataOf("msg" to r.message)) else Result.failure(workDataOf("msg" to r.message))
    }
}
