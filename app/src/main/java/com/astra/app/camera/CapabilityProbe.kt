package com.astra.app.camera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.MandatoryStreamCombination
import android.hardware.camera2.params.StreamConfigurationMap
import androidx.annotation.RequiresApi
import android.os.Build
import android.hardware.camera2.CameraCharacteristics as CC

/**
 * Reads CameraCharacteristics for every camera the HAL exposes, including physical
 * sub-cameras hidden behind logical multi-cameras. Requires CAMERA permission:
 * since Android 10 several keys (sensor/lens info) return null without it.
 */
class CapabilityProbe(context: Context) {
    private val manager = context.getSystemService(CameraManager::class.java)

    fun probeAll(): List<CameraReport> {
        val openableIds = manager.cameraIdList.toSet()
        val seen = mutableSetOf<String>()
        val reports = mutableListOf<CameraReport>()
        for (id in manager.cameraIdList) {
            if (id in seen) continue
            val ch = manager.getCameraCharacteristics(id)
            reports += probe(id, ch, parent = null, openable = true)
            seen += id
            for (pid in ch.physicalCameraIds) {
                if (pid in seen) continue
                runCatching { manager.getCameraCharacteristics(pid) }.onSuccess {
                    reports += probe(pid, it, parent = id, openable = pid in openableIds)
                    seen += pid
                }
            }
        }
        return reports
    }

    private fun probe(id: String, ch: CC, parent: String?, openable: Boolean): CameraReport {
        val map = ch.get(CC.SCALER_STREAM_CONFIGURATION_MAP)

        var pixelArrayMax: Dim? = null
        var rawMax = emptyList<SizeInfo>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            pixelArrayMax = ch.get(CC.SENSOR_INFO_PIXEL_ARRAY_SIZE_MAXIMUM_RESOLUTION)?.let { Dim(it.width, it.height) }
            rawMax = sizes(ch.get(CC.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION), ImageFormat.RAW_SENSOR)
        }

        val combos: List<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) mandatoryCombos(ch) else emptyList()

        val black = ch.get(CC.SENSOR_BLACK_LEVEL_PATTERN)?.let { p ->
            IntArray(4).also { p.copyTo(it, 0) }.toList()
        } ?: emptyList()

        val report = CameraReport(
            cameraId = id,
            parentLogicalId = parent,
            openable = openable,
            facing = Names.of(ch.get(CC.LENS_FACING), Names.FACING),
            hardwareLevel = Names.hardwareLevel(ch.get(CC.INFO_SUPPORTED_HARDWARE_LEVEL)),
            capabilities = Names.list(ch.get(CC.REQUEST_AVAILABLE_CAPABILITIES), Names.CAPABILITIES),
            physicalCameraIds = ch.physicalCameraIds.toList(),
            pixelArraySize = ch.get(CC.SENSOR_INFO_PIXEL_ARRAY_SIZE)?.let { Dim(it.width, it.height) },
            activeArraySize = ch.get(CC.SENSOR_INFO_ACTIVE_ARRAY_SIZE)?.let { Dim(it.width(), it.height()) },
            physicalSensorSizeMm = ch.get(CC.SENSOR_INFO_PHYSICAL_SIZE)?.let { "%.2f x %.2f".format(it.width, it.height) },
            pixelArraySizeMaxRes = pixelArrayMax,
            exposureRangeNs = ch.get(CC.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.let { it.lower to it.upper },
            sensitivityRange = ch.get(CC.SENSOR_INFO_SENSITIVITY_RANGE)?.let { it.lower to it.upper },
            maxAnalogSensitivity = ch.get(CC.SENSOR_MAX_ANALOG_SENSITIVITY),
            maxFrameDurationNs = ch.get(CC.SENSOR_INFO_MAX_FRAME_DURATION),
            focalLengthsMm = ch.get(CC.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.toList() ?: emptyList(),
            apertures = ch.get(CC.LENS_INFO_AVAILABLE_APERTURES)?.toList() ?: emptyList(),
            minFocusDistanceDiopters = ch.get(CC.LENS_INFO_MINIMUM_FOCUS_DISTANCE),
            hyperfocalDistanceDiopters = ch.get(CC.LENS_INFO_HYPERFOCAL_DISTANCE),
            focusCalibration = Names.of(ch.get(CC.LENS_INFO_FOCUS_DISTANCE_CALIBRATION), Names.FOCUS_CAL),
            cfaArrangement = Names.of(ch.get(CC.SENSOR_INFO_COLOR_FILTER_ARRANGEMENT), Names.CFA),
            whiteLevel = ch.get(CC.SENSOR_INFO_WHITE_LEVEL),
            blackLevelPattern = black,
            rawSizes = sizes(map, ImageFormat.RAW_SENSOR),
            rawSizesMaxRes = rawMax,
            jpegMaxSize = sizes(map, ImageFormat.JPEG).firstOrNull()?.size,
            yuvMaxSize = sizes(map, ImageFormat.YUV_420_888).firstOrNull()?.size,
            opticalStabilization = Names.list(ch.get(CC.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION), Names.OIS),
            noiseReductionModes = Names.list(ch.get(CC.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES), Names.NR),
            hotPixelModes = Names.list(ch.get(CC.HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES), Names.HOT_PIXEL),
            afModes = Names.list(ch.get(CC.CONTROL_AF_AVAILABLE_MODES), Names.AF),
            aeModes = Names.list(ch.get(CC.CONTROL_AE_AVAILABLE_MODES), Names.AE),
            awbModes = Names.list(ch.get(CC.CONTROL_AWB_AVAILABLE_MODES), Names.AWB),
            mandatoryStreamCombinations = combos,
        )
        return report.copy(warnings = warningsFor(report))
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun mandatoryCombos(ch: CC): List<String> {
        val arr: Array<MandatoryStreamCombination> =
            ch.get(CC.SCALER_MANDATORY_STREAM_COMBINATIONS) ?: return emptyList()
        val out = ArrayList<String>()
        for (c in arr) {
            val streams = c.streamsInformation.joinToString(" + ") { si -> Names.format(si.format) }
            out.add(c.description.toString() + " => " + streams)
        }
        return out
    }

    private fun sizes(map: StreamConfigurationMap?, fmt: Int): List<SizeInfo> {
        if (map == null) return emptyList()
        val out = runCatching { map.getOutputSizes(fmt) }.getOrNull() ?: return emptyList()
        return out.sortedByDescending { it.width.toLong() * it.height }.map { s ->
            SizeInfo(
                Dim(s.width, s.height),
                runCatching { map.getOutputMinFrameDuration(fmt, s) }.getOrNull(),
                runCatching { map.getOutputStallDuration(fmt, s) }.getOrNull(),
            )
        }
    }

    /** Every limitation becomes a user-visible explanation; features get disabled from these flags. */
    private fun warningsFor(r: CameraReport): List<String> = buildList {
        if (r.hardwareLevel == "LEGACY")
            add("LEGACY hardware level: manual control is emulated or missing; most ASTRA features are disabled for this camera.")
        if (!r.supportsRaw)
            add("RAW capability not advertised: RAW/DNG capture is disabled for this camera.")
        if (!r.supportsManualSensor)
            add("MANUAL_SENSOR not advertised: manual shutter and ISO cannot be guaranteed, so they are disabled.")
        r.maxExposureSeconds?.let {
            if (it < 1.0) add("Longest exposure is only %.3f s; long integrations must be built by stacking short frames.".format(it))
        }
        val maxFd = r.maxFrameDurationNs
        val maxExp = r.exposureRangeNs?.second
        if (maxFd != null && maxExp != null && maxFd < maxExp)
            add("Max frame duration (%.1f s) is shorter than max exposure (%.1f s); the HAL may clamp long exposures.".format(maxFd / 1e9, maxExp / 1e9))
        val pa = r.pixelArraySize
        val raw = r.largestRaw?.size
        if (pa != null && raw != null && pa.megapixels > raw.megapixels * 1.5)
            add("Sensor array is %.1f MP but the largest default RAW is %.1f MP (binned). The advertised resolution is not the RAW resolution.".format(pa.megapixels, raw.megapixels))
        if ("ULTRA_HIGH_RESOLUTION_SENSOR" in r.capabilities)
            add("Ultra-high-resolution sensor: full-res RAW (${r.rawSizesMaxRes.firstOrNull()?.size ?: "none listed"}) needs SENSOR_PIXEL_MODE=MAXIMUM_RESOLUTION and has smaller, noisier pixels.")
        if (r.minFocusDistanceDiopters == 0f)
            add("Fixed-focus lens: manual focus is disabled.")
        if (r.focusCalibration == "UNCALIBRATED")
            add("Focus distance is UNCALIBRATED: focus distance 0 may not be true infinity; the Star Focus Assistant (Phase 2) is required.")
        if (r.parentLogicalId != null && !r.openable)
            add("Hidden physical camera of logical camera ${r.parentLogicalId}: reachable only through that logical camera.")
    }
}
