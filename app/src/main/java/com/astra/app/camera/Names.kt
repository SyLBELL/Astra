package com.astra.app.camera

import android.graphics.ImageFormat

/** Readable names for Camera2 integer constants (index = constant value). */
object Names {
    val CAPABILITIES = arrayOf(
        "BACKWARD_COMPATIBLE", "MANUAL_SENSOR", "MANUAL_POST_PROCESSING", "RAW",
        "PRIVATE_REPROCESSING", "READ_SENSOR_SETTINGS", "BURST_CAPTURE", "YUV_REPROCESSING",
        "DEPTH_OUTPUT", "CONSTRAINED_HIGH_SPEED_VIDEO", "MOTION_TRACKING", "LOGICAL_MULTI_CAMERA",
        "MONOCHROME", "SECURE_IMAGE_DATA", "SYSTEM_CAMERA", "OFFLINE_PROCESSING",
        "ULTRA_HIGH_RESOLUTION_SENSOR", "REMOSAIC_REPROCESSING", "DYNAMIC_RANGE_TEN_BIT",
        "STREAM_USE_CASE", "COLOR_SPACE_PROFILES",
    )
    val FACING = arrayOf("FRONT", "BACK", "EXTERNAL")
    val CFA = arrayOf("RGGB", "GRBG", "GBRG", "BGGR", "RGB", "MONO", "NIR")
    val FOCUS_CAL = arrayOf("UNCALIBRATED", "APPROXIMATE", "CALIBRATED")
    val AF = arrayOf("OFF", "AUTO", "MACRO", "CONTINUOUS_VIDEO", "CONTINUOUS_PICTURE", "EDOF")
    val AE = arrayOf("OFF", "ON", "ON_AUTO_FLASH", "ON_ALWAYS_FLASH", "ON_AUTO_FLASH_REDEYE",
        "ON_EXTERNAL_FLASH", "ON_LOW_LIGHT_BOOST")
    val AWB = arrayOf("OFF", "AUTO", "INCANDESCENT", "FLUORESCENT", "WARM_FLUORESCENT",
        "DAYLIGHT", "CLOUDY_DAYLIGHT", "TWILIGHT", "SHADE")
    val NR = arrayOf("OFF", "FAST", "HIGH_QUALITY", "MINIMAL", "ZERO_SHUTTER_LAG")
    val HOT_PIXEL = arrayOf("OFF", "FAST", "HIGH_QUALITY")
    val OIS = arrayOf("OFF", "ON")
    val THERMAL = arrayOf("NONE", "LIGHT", "MODERATE", "SEVERE", "CRITICAL", "EMERGENCY", "SHUTDOWN")

    fun of(v: Int?, table: Array<String>): String =
        if (v == null) "UNKNOWN" else table.getOrElse(v) { "UNKNOWN($v)" }

    fun list(values: IntArray?, table: Array<String>): List<String> =
        values?.map { of(it, table) } ?: emptyList()

    fun hardwareLevel(v: Int?): String = when (v) {
        0 -> "LIMITED"; 1 -> "FULL"; 2 -> "LEGACY"; 3 -> "LEVEL_3"; 4 -> "EXTERNAL"
        else -> "UNKNOWN($v)"
    }

    fun format(f: Int): String = when (f) {
        ImageFormat.RAW_SENSOR -> "RAW_SENSOR"
        ImageFormat.RAW10 -> "RAW10"
        ImageFormat.RAW12 -> "RAW12"
        ImageFormat.JPEG -> "JPEG"
        ImageFormat.YUV_420_888 -> "YUV"
        ImageFormat.PRIVATE -> "PRIV"
        else -> "0x%x".format(f)
    }
}
