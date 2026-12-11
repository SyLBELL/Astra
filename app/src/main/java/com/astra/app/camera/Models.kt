package com.astra.app.camera

import kotlinx.serialization.Serializable

@Serializable
data class Dim(val w: Int, val h: Int) {
    val megapixels: Double get() = w.toLong() * h / 1_000_000.0
    override fun toString() = "${w}x$h"
}

@Serializable
data class SizeInfo(
    val size: Dim,
    val minFrameDurationNs: Long? = null,
    val stallDurationNs: Long? = null,
)

/** Everything Camera2 tells us about one camera (logical or physical). Nothing here is assumed. */
@Serializable
data class CameraReport(
    val cameraId: String,
    val parentLogicalId: String? = null,
    val openable: Boolean,
    val facing: String,
    val hardwareLevel: String,
    val capabilities: List<String>,
    val physicalCameraIds: List<String>,
    val pixelArraySize: Dim?,
    val activeArraySize: Dim?,
    val physicalSensorSizeMm: String?,
    val pixelArraySizeMaxRes: Dim?,
    val exposureRangeNs: Pair<Long, Long>?,
    val sensitivityRange: Pair<Int, Int>?,
    val maxAnalogSensitivity: Int?,
    val maxFrameDurationNs: Long?,
    val focalLengthsMm: List<Float>,
    val apertures: List<Float>,
    val minFocusDistanceDiopters: Float?,
    val hyperfocalDistanceDiopters: Float?,
    val focusCalibration: String,
    val cfaArrangement: String,
    val whiteLevel: Int?,
    val blackLevelPattern: List<Int>,
    val rawSizes: List<SizeInfo>,
    val rawSizesMaxRes: List<SizeInfo>,
    val jpegMaxSize: Dim?,
    val yuvMaxSize: Dim?,
    val opticalStabilization: List<String>,
    val noiseReductionModes: List<String>,
    val hotPixelModes: List<String>,
    val afModes: List<String>,
    val aeModes: List<String>,
    val awbModes: List<String>,
    val mandatoryStreamCombinations: List<String>,
    val warnings: List<String> = emptyList(),
) {
    val supportsRaw: Boolean get() = "RAW" in capabilities
    val supportsManualSensor: Boolean get() = "MANUAL_SENSOR" in capabilities
    val supportsManualPostProcessing: Boolean get() = "MANUAL_POST_PROCESSING" in capabilities
    val maxExposureSeconds: Double? get() = exposureRangeNs?.second?.let { it / 1e9 }
    val largestRaw: SizeInfo? get() = rawSizes.maxByOrNull { it.size.w.toLong() * it.size.h }

    /** DngCreator writes uncompressed 16-bit samples (~2 bytes/px) + metadata. Real size is measured by RawTestCapture. */
    val estimatedDngBytes: Long? get() = largestRaw?.let { it.size.w.toLong() * it.size.h * 2 + 64 * 1024 }
}

@Serializable
data class RawTestResult(
    val cameraId: String,
    val rawSize: Dim,
    val requestedExposureNs: Long,
    val actualExposureNs: Long?,
    val requestedIso: Int,
    val actualIso: Int?,
    val actualFrameDurationNs: Long?,
    val captureWallTimeMs: Long,
    val dngPath: String,
    val dngBytes: Long,
    val notes: List<String>,
)

@Serializable
data class DeviceInfo(
    val manufacturer: String,
    val model: String,
    val device: String,
    val product: String,
    val hardware: String,
    val socModel: String,
    val androidRelease: String,
    val sdkInt: Int,
    val thermalStatus: String,
    val batteryTempC: Float?,
    val batteryPercent: Int?,
)

@Serializable
data class FullReport(
    val generatedAt: String,
    val device: DeviceInfo,
    val profileId: String?,
    val selectedMainCameraId: String?,
    val cameras: List<CameraReport>,
    val rawTests: List<RawTestResult>,
)
