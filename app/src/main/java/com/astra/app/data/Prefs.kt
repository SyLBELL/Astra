package com.astra.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.json.Json

val AstraJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }

/** Small settings store (location, calibrated infinity focus, safety limits, last sky measurement). */
object AstraPrefs {
    private lateinit var sp: SharedPreferences
    fun init(ctx: Context) { sp = ctx.applicationContext.getSharedPreferences("astra", Context.MODE_PRIVATE) }

    var lat: Double
        get() = sp.getString("lat", null)?.toDoubleOrNull() ?: Double.NaN
        set(v) { sp.edit().putString("lat", v.toString()).apply() }
    var lon: Double
        get() = sp.getString("lon", null)?.toDoubleOrNull() ?: Double.NaN
        set(v) { sp.edit().putString("lon", v.toString()).apply() }
    val hasLocation: Boolean get() = !lat.isNaN() && !lon.isNaN()
    var locationName: String
        get() = sp.getString("locName", "") ?: ""
        set(v) { sp.edit().putString("locName", v).apply() }

    /** Focus value (diopters) that gives true infinity on this lens, saved from the Focus tab. */
    var infinityDiopters: Float
        get() = sp.getFloat("inf", 0f)
        set(v) { sp.edit().putFloat("inf", v).apply() }

    /** 0 = estimate from the camera, 1..9 = user value */
    var bortleOverride: Int
        get() = sp.getInt("bortle", 0)
        set(v) { sp.edit().putInt("bortle", v).apply() }
    var skyRate: Float   // sky level per (second * ISO/100), as a fraction of the raw range
        get() = sp.getFloat("skyRate", -1f)
        set(v) { sp.edit().putFloat("skyRate", v).apply() }
    var skyStars: Int
        get() = sp.getInt("skyStars", -1)
        set(v) { sp.edit().putInt("skyStars", v).apply() }
    var skyMeasuredMs: Long
        get() = sp.getLong("skyMs", 0L)
        set(v) { sp.edit().putLong("skyMs", v).apply() }

    var minFreeGb: Float
        get() = sp.getFloat("minFreeGb", 1.5f)
        set(v) { sp.edit().putFloat("minFreeGb", v).apply() }
    var pauseTempC: Float
        get() = sp.getFloat("pauseTemp", 44f)
        set(v) { sp.edit().putFloat("pauseTemp", v).apply() }
    var stopTempC: Float
        get() = sp.getFloat("stopTemp", 50f)
        set(v) { sp.edit().putFloat("stopTemp", v).apply() }
    var stopBatteryPct: Int
        get() = sp.getInt("stopBat", 7)
        set(v) { sp.edit().putInt("stopBat", v).apply() }
    var pauseBatteryPct: Int
        get() = sp.getInt("pauseBat", 12)
        set(v) { sp.edit().putInt("pauseBat", v).apply() }
    var autoProcess: Boolean
        get() = sp.getBoolean("autoProcess", false)
        set(v) { sp.edit().putBoolean("autoProcess", v).apply() }

    /** Non-zero while a capture session is actively running; cleared on clean exit, pause, or stop. */
    var activeSessionId: Long
        get() = sp.getLong("activeSessionId", 0L)
        set(v) { sp.edit().putLong("activeSessionId", v).apply() }
}
