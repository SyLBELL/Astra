package com.astra.app.session

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import com.astra.app.astro.HwLimits
import com.astra.app.astro.PlannedTask
import com.astra.app.camera.CameraEngine
import com.astra.app.camera.CapabilityProbe
import com.astra.app.camera.Limits
import com.astra.app.data.AstraDb
import com.astra.app.data.AstraJson
import com.astra.app.data.AstraPrefs
import com.astra.app.data.SessionEntity
import com.astra.app.data.TaskEntity
import com.astra.app.device.DeviceProfiles
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.hypot

data class HwInfo(
    val cameraId: String, val geom: IntArray, val expMinNs: Long, val expMaxNs: Long, val isoMin: Int, val isoMax: Int,
    val maxAnalog: Int?, val rawW: Int, val rawH: Int, val npfSec: Double?, val aperture: Float?, val zoomMax: Float, val minFocus: Float,
) {
    fun limits(): HwLimits = HwLimits(expMinNs, expMaxNs, isoMin, isoMax, AstraPrefs.infinityDiopters, true)
    fun asLimits(): Limits = Limits(expMinNs, expMaxNs, isoMin, isoMax, maxAnalog, minFocus, listOf(1), zoomMax, aperture, null)
}

/** Hardware facts read once from Camera2 (never assumed). */
object Hw {
    @Volatile private var cache: HwInfo? = null

    fun get(ctx: Context): HwInfo = cache ?: synchronized(this) { cache ?: build(ctx.applicationContext).also { cache = it } }

    private fun build(ctx: Context): HwInfo {
        val id = DeviceProfiles.selectMainCamera(CapabilityProbe(ctx).probeAll())?.cameraId ?: "0"
        val e = CameraEngine(ctx, id)
        val l = e.limits
        val o = e.optics
        val npf = if (o.pitchUm != null && o.focalMm != null && l.aperture != null) ((35f * l.aperture + 30f * o.pitchUm) / o.focalMm).toDouble() else null
        return HwInfo(id, e.geomInts, l.exposureMinNs, l.exposureMaxNs, l.isoMin, l.isoMax, l.maxAnalogIso, e.rawSize.width, e.rawSize.height,
            npf, l.aperture, l.zoomMax, l.minFocusDiopters)
    }

    fun meta(ctx: Context, hw: HwInfo, target: String, preset: String, autoProcess: Boolean, rotation: Int): SessionMeta =
        SessionMeta(hw.cameraId, hw.rawW, hw.rawH, listOf(hw.geom[2], hw.geom[3], hw.geom[4], hw.geom[5]), hw.geom[6], hw.geom[7],
            AstraPrefs.lat.takeIf { it.isFinite() }, AstraPrefs.lon.takeIf { it.isFinite() }, target, autoProcess, "", preset, rotation)
}

object Orientation {
    /** Device rotation clockwise from upright (0, 90, 180, 270) from gravity; pointing at the sky keeps the last value. */
    fun fromGravity(ax: Float, ay: Float): Int =
        if (hypot(ax, ay) < 3f) 0 else if (abs(ay) >= abs(ax)) (if (ay > 0) 0 else 180) else (if (ax < 0) 90 else 270)

    suspend fun sample(ctx: Context): Int = withTimeoutOrNull(1500) {
        suspendCancellableCoroutine<Int> { cont ->
            val sm = ctx.getSystemService(SensorManager::class.java)
            val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
            if (sensor == null) { cont.resume(0); return@suspendCancellableCoroutine }
            val l = object : SensorEventListener {
                var n = 0; var ax = 0f; var ay = 0f
                override fun onSensorChanged(e: SensorEvent) {
                    ax += e.values[0]; ay += e.values[1]; n++
                    if (n >= 8) { sm.unregisterListener(this); if (cont.isActive) cont.resume(fromGravity(ax / n, ay / n)) }
                }
                override fun onAccuracyChanged(s: Sensor?, a: Int) {}
            }
            sm.registerListener(l, sensor, SensorManager.SENSOR_DELAY_GAME)
            cont.invokeOnCancellation { sm.unregisterListener(l) }
        }
    } ?: 0
}

object SessionFactory {
    fun plannedFrames(kind: String, json: String, startMs: Long, endMs: Long): Int = try {
        when (kind) {
            "LIGHTS" -> AstraJson.decodeFromString<LightsParams>(json).let { p -> if (p.frames > 0) p.frames else if (endMs > startMs) ((endMs - startMs) / p.intervalMs).toInt() else 0 }
            "CALIB" -> AstraJson.decodeFromString<CalibParams>(json).count
            "TIMELAPSE" -> AstraJson.decodeFromString<TimelapseParams>(json).let { p -> if (endMs > startMs) ((endMs - startMs) / p.intervalMs).toInt() else 0 }
            else -> 0
        }
    } catch (e: Exception) { 0 }

    suspend fun create(ctx: Context, name: String, kind: String, meta: SessionMeta, tasks: List<PlannedTask>): Long {
        val db = AstraDb.get(ctx)
        val now = System.currentTimeMillis()
        val safe = name.replace(Regex("[^A-Za-z0-9_-]"), "_").take(40)
        val folder = "ASTRA/Sessions/${safe}_${SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date(now))}"
        val id = db.sessions().insert(SessionEntity(name = name, kind = kind, state = "PLANNED", createdMs = now, updatedMs = now, folder = folder, metaJson = AstraJson.encodeToString(meta)))
        tasks.forEachIndexed { i, t ->
            db.tasks().insert(TaskEntity(sessionId = id, idx = i, kind = t.kind, title = t.title, startMs = t.startMs, endMs = t.endMs, state = "PLANNED",
                paramsJson = t.paramsJson, enabled = t.enabled, framesPlanned = plannedFrames(t.kind, t.paramsJson, t.startMs, t.endMs)))
        }
        return id
    }
}
