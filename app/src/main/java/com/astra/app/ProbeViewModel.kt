package com.astra.app

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.astra.app.camera.CameraReport
import com.astra.app.camera.CapabilityProbe
import com.astra.app.camera.DeviceInfo
import com.astra.app.camera.FullReport
import com.astra.app.camera.RawTestCapture
import com.astra.app.camera.RawTestResult
import com.astra.app.device.DeviceProfiles
import com.astra.app.device.PublicStorage
import com.astra.app.device.ExperimentLog
import com.astra.app.device.LogCategory
import com.astra.app.device.readDeviceInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant

data class UiState(
    val loading: Boolean = false,
    val device: DeviceInfo? = null,
    val cameras: List<CameraReport> = emptyList(),
    val mainCameraId: String? = null,
    val profileId: String? = null,
    val tests: List<RawTestResult> = emptyList(),
    val busyMessage: String? = null,
    val error: String? = null,
    val exportedPath: String? = null,
)

class ProbeViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()
    private val json = Json { prettyPrint = true; encodeDefaults = true }

    fun probe() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            runCatching {
                withContext(Dispatchers.Default) { CapabilityProbe(getApplication()).probeAll() }
            }.onSuccess { cams ->
                val main = DeviceProfiles.selectMainCamera(cams)
                _state.update {
                    it.copy(
                        loading = false,
                        device = readDeviceInfo(getApplication()),
                        cameras = cams,
                        mainCameraId = main?.cameraId,
                        profileId = DeviceProfiles.profileFor(main),
                    )
                }
            }.onFailure { e -> _state.update { it.copy(loading = false, error = "Probe failed: ${e.message}") } }
        }
    }

    fun runRawTest(cam: CameraReport, exposureNs: Long, iso: Int) {
        if (_state.value.busyMessage != null) return
        viewModelScope.launch {
            _state.update {
                it.copy(busyMessage = "Capturing %.1f s RAW on camera %s. Keep the phone still.".format(exposureNs / 1e9, cam.cameraId), error = null)
            }
            runCatching { RawTestCapture(getApplication()).run(cam.cameraId, exposureNs, iso) }
                .onSuccess { r ->
                    _state.update { it.copy(busyMessage = null, tests = it.tests + r, device = readDeviceInfo(getApplication())) }
                }
                .onFailure { e -> _state.update { it.copy(busyMessage = null, error = "RAW test failed: ${e.message}") } }
        }
    }

    fun export() {
        viewModelScope.launch(Dispatchers.IO) {
            val s = _state.value
            val report = FullReport(
                generatedAt = Instant.now().toString(),
                device = readDeviceInfo(getApplication()),
                profileId = s.profileId,
                selectedMainCameraId = s.mainCameraId,
                cameras = s.cameras,
                rawTests = s.tests,
            )
            val name = "astra_hardware_report_${System.currentTimeMillis()}.json"
            runCatching {
                val text = json.encodeToString(report)
                PublicStorage.saveToDownloads(getApplication(), name, "application/json", "${ExperimentLog.FOLDER}/${LogCategory.HARDWARE.folder}") { it.write(text.toByteArray()) }
            }
                .onSuccess { saved -> _state.update { it.copy(exportedPath = saved.path) } }
                .onFailure { e -> _state.update { it.copy(error = "Export failed: ${e.message}") } }
        }
    }
}
