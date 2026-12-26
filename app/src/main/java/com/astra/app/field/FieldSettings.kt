package com.astra.app.field

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** User-controlled field settings. Automatic pausing is opt-in. */
object FieldSettings {
    private lateinit var prefs: SharedPreferences
    var nightVision by mutableStateOf(false); private set
    var guard by mutableStateOf(false); private set
    var autoPause by mutableStateOf(false); private set
    fun init(ctx: Context) {
        prefs = ctx.applicationContext.getSharedPreferences("field_tools", Context.MODE_PRIVATE)
        nightVision = prefs.getBoolean("night", false)
        guard = prefs.getBoolean("guard", false)
        autoPause = prefs.getBoolean("pause", false)
    }
    fun setNight(v: Boolean) { nightVision=v; prefs.edit().putBoolean("night",v).apply() }
    fun updateGuard(v: Boolean) { guard=v; prefs.edit().putBoolean("guard",v).apply() }
    fun setPause(v: Boolean) { autoPause=v; prefs.edit().putBoolean("pause",v).apply() }
    fun guardEnabled() = prefs.getBoolean("guard", false)
    fun pauseEnabled() = prefs.getBoolean("pause", false)
}
