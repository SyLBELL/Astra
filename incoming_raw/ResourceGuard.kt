package com.astra.app.session

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import com.astra.app.data.AstraPrefs

data class ResourceSnapshot(
    val freeBytes: Long, val batteryPct: Int, val charging: Boolean, val batteryTempC: Float, val thermal: Int,
)

sealed class Verdict {
    object Ok : Verdict()
    class Pause(val reason: String) : Verdict()
    class Stop(val reason: String) : Verdict()
}

/** Storage, battery and thermal safety for long sessions. Limits come from AstraPrefs. */
class ResourceGuard(private val ctx: Context) {
    fun snapshot(): ResourceSnapshot {
        val free = try { StatFs(Environment.getExternalStorageDirectory().path).availableBytes } catch (e: Exception) { Long.MAX_VALUE }
        val b: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else 100
        val plugged = (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val temp = (b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            ctx.getSystemService(PowerManager::class.java).currentThermalStatus else 0
        return ResourceSnapshot(free, pct, plugged, temp, thermal)
    }

    fun evaluate(s: ResourceSnapshot, bytesNeeded: Long): Verdict {
        val reserve = (AstraPrefs.minFreeGb * 1e9).toLong()
        if (s.freeBytes < reserve + bytesNeeded) return Verdict.Stop("Storage nearly full (%.1f GB free)".format(s.freeBytes / 1e9))
        if (s.thermal >= PowerManager.THERMAL_STATUS_CRITICAL || s.batteryTempC >= AstraPrefs.stopTempC)
            return Verdict.Stop("Device too hot (thermal ${s.thermal}, battery %.1f C)".format(s.batteryTempC))
        if (!s.charging && s.batteryPct <= AstraPrefs.stopBatteryPct) return Verdict.Stop("Battery critical (${s.batteryPct}%)")
        if (s.thermal >= PowerManager.THERMAL_STATUS_SEVERE || s.batteryTempC >= AstraPrefs.pauseTempC)
            return Verdict.Pause("Cooling down (thermal ${s.thermal}, battery %.1f C)".format(s.batteryTempC))
        return Verdict.Ok
    }

    fun canResume(s: ResourceSnapshot): Boolean =
        s.thermal <= PowerManager.THERMAL_STATUS_LIGHT && s.batteryTempC <= AstraPrefs.pauseTempC - 3f
}

object StorageEstimate {
    /** Uncompressed 16-bit DNG: 2 bytes per pixel plus about 30 KB of metadata (measured 24,030,460 bytes for 4000x3000). */
    fun rawBytes(w: Int, h: Int): Long = w.toLong() * h * 2 + 30_460L
    /** JPEG at quality 95 measured 2 to 6 MB on this phone. */
    const val JPEG_BYTES = 5_500_000L

    fun framesBytes(frames: Int, format: String, w: Int, h: Int): Long {
        val per = (if (format != "JPEG") rawBytes(w, h) else 0L) + (if (format != "RAW") JPEG_BYTES else 0L)
        return frames.toLong() * per
    }
}
