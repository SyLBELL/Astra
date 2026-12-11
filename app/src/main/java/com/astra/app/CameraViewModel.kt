package com.astra.app

import android.app.Application
import android.hardware.camera2.CameraMetadata
import androidx.lifecycle.AndroidViewModel
import com.astra.app.camera.CameraEngine
import com.astra.app.camera.CapabilityProbe
import com.astra.app.camera.ManualSettings
import com.astra.app.device.DeviceProfiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class CameraViewModel(app: Application) : AndroidViewModel(app) {
    val engine: CameraEngine

    private val _settings: MutableStateFlow<ManualSettings>
    val settings: StateFlow<ManualSettings>

    init {
        val mainId = DeviceProfiles.selectMainCamera(CapabilityProbe(app).probeAll())?.cameraId ?: "0"
        engine = CameraEngine(app, mainId)
        val lim = engine.limits
        _settings = MutableStateFlow(
            ManualSettings(
                exposureNs = 8_000_000_000L.coerceIn(lim.exposureMinNs, lim.exposureMaxNs),
                iso = 800.coerceIn(lim.isoMin, lim.isoMax),
                awbMode = if (CameraMetadata.CONTROL_AWB_MODE_AUTO in lim.awbModes)
                    CameraMetadata.CONTROL_AWB_MODE_AUTO else lim.awbModes.first(),
            )
        )
        settings = _settings.asStateFlow()
        engine.update(_settings.value)
    }

    fun update(change: (ManualSettings) -> ManualSettings) {
        val next = change(_settings.value)
        _settings.value = next
        engine.update(next)
    }

    override fun onCleared() {
        engine.stop()
    }
}
