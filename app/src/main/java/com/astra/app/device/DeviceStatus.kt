package com.astra.app.device

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import com.astra.app.camera.CameraReport
import com.astra.app.camera.DeviceInfo
import com.astra.app.camera.Names

object DeviceProfiles {
    const val INFINIX_GT30_PRO_MAIN_108MP = "INFINIX_GT30_PRO_MAIN_108MP"

    /** Model strings are not verified yet: check Build.MODEL in the exported report and adjust. */
    fun isInfinixGt30Pro(): Boolean =
        Build.MANUFACTURER.equals("INFINIX", ignoreCase = true) &&
            listOf("GT 30 PRO", "GT30 PRO", "GT30PRO").any { Build.MODEL.contains(it, ignoreCase = true) }

    /** Main = openable back camera, preferring RAW support, then the largest pixel array. */
    fun selectMainCamera(cams: List<CameraReport>): CameraReport? =
        cams.filter { it.openable && it.facing == "BACK" }
            .maxWithOrNull(compareBy<CameraReport>({ it.supportsRaw }, { it.pixelArraySize?.megapixels ?: 0.0 }))

    fun profileFor(main: CameraReport?): String? =
        if (main != null && isInfinixGt30Pro()) INFINIX_GT30_PRO_MAIN_108MP else null
}

fun readDeviceInfo(ctx: Context): DeviceInfo {
    val pm = ctx.getSystemService(PowerManager::class.java)
    val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Names.of(pm.currentThermalStatus, Names.THERMAL) else "N/A"
    val battery: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val temp = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1)?.takeIf { it >= 0 }?.let { it / 10f }
    val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    return DeviceInfo(
        manufacturer = Build.MANUFACTURER,
        model = Build.MODEL,
        device = Build.DEVICE,
        product = Build.PRODUCT,
        hardware = Build.HARDWARE,
        socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Build.SOC_MODEL else "N/A",
        androidRelease = Build.VERSION.RELEASE,
        sdkInt = Build.VERSION.SDK_INT,
        thermalStatus = thermal,
        batteryTempC = temp,
        batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else null,
    )
}
