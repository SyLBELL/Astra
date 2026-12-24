package com.astra.app.session

import kotlinx.serialization.Serializable

/** Camera facts needed later by the processing pipeline. */
@Serializable
data class SessionMeta(
    val cameraId: String = "0",
    val rawW: Int = 0,
    val rawH: Int = 0,
    val cfa: List<Int> = listOf(1, 2, 0, 1),
    val black: Int = 64,
    val white: Int = 1023,
    val lat: Double? = null,
    val lon: Double? = null,
    val target: String = "",
    val autoProcess: Boolean = false,
    val note: String = "",
    val preset: String = "",
    val deviceRotation: Int = 0,
) {
    fun geom(): IntArray = intArrayOf(rawW, rawH, cfa[0], cfa[1], cfa[2], cfa[3], black, white)
}

/** Light frames: astro presets, startrails and bracketing. */
@Serializable
data class LightsParams(
    val exposureNs: Long,
    val iso: Int,
    val intervalMs: Long,
    val frames: Int,                        // 0 = until the task end time
    val format: String = "RAW",             // RAW | JPEG | RAW_JPEG
    val focusDiopters: Float = 0f,
    val bracketEv: List<Float> = emptyList(),
    val adaptive: Boolean = false,          // sky-brightness controller (adaptive startrail)
    val skyTarget: Float = 0.12f,
    val isoMin: Int = 100,
    val isoMax: Int = 1600,
    val expMinNs: Long = 1_000_000_000L,
    val expMaxNs: Long = 8_000_000_000L,
    val analyzeEvery: Int = 1,
    val kindCode: String = "L",
    val stack: Int = 2,
)

/** Dark / flat / bias frames. The lens must be covered for dark and bias; flats need an evenly lit surface. */
@Serializable
data class CalibParams(
    val kind: String,                       // DARKS | FLATS | BIAS
    val count: Int,
    val exposureNs: Long,
    val iso: Int,
    val focusDiopters: Float = 0f,
    val waitMinutes: Int = 10,
)

@Serializable
data class TimelapseParams(
    val adaptive: Boolean,
    val preset: String = "MANUAL",          // MANUAL | SUNSET_NIGHT | NIGHT_SUNRISE | CUSTOM | MILKY_WAY
    val exposureNs: Long,
    val iso: Int,
    val focusDiopters: Float = 0f,
    val awbMode: Int = 5,
    val awbAdaptive: Boolean = false,
    val intervalMs: Long,
    val fps: Int = 30,
    val videoWidth: Int = 1920,
    val codec: String = "H264",
    val expMinNs: Long = 100_000L,
    val expMaxNs: Long = 8_000_000_000L,
    val isoMin: Int = 100,
    val isoMax: Int = 3200,
    val evComp: Float = 0f,
    val maxStepEv: Float = 0.33f,
    val keepRaw: Boolean = false,
    val deflicker: Boolean = true,
)

@Serializable
data class MonitorParams(
    val exposureNs: Long = 2_000_000_000L,
    val iso: Int = 800,
    val intervalMs: Long = 60_000L,
    val darkLevel: Float = 0.02f,
)
