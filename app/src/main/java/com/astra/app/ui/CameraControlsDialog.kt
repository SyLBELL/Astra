package com.astra.app.ui

import android.hardware.camera2.CameraMetadata
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.astra.app.CameraViewModel
import com.astra.app.camera.ManualSettings
import com.astra.app.camera.Names
import kotlin.math.roundToInt

@Composable
fun CameraControlsScreen(vm: CameraViewModel, planned: Boolean) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val session by com.astra.app.session.SessionHub.ui.collectAsStateWithLifecycle()
    val limits = vm.engine.limits
    val editable = !vm.locked.value
    val exposureEditable = editable && !planned && !session.serviceActive
    ScreenFrame("Camera controls", {}) {
            Section("Exposure and focus") {
                ControlSwitch("Automatic exposure", settings.autoExposure,
                    exposureEditable && limits.autoExposure && limits.manualSensor) {
                    vm.update { s -> s.copy(autoExposure = it, exposureLocked = false) }
                }
                if (!limits.manualSensor) Text("Manual sensor control is unavailable on this camera.")
                if (settings.autoExposure) {
                    if (limits.compensationMin < limits.compensationMax && limits.compensationStep > 0f) {
                        Text("Exposure compensation %.1f EV".format(settings.exposureCompensation * limits.compensationStep))
                        Slider(
                            value = settings.exposureCompensation.toFloat(),
                            onValueChange = { v -> vm.update { it.copy(exposureCompensation = v.roundToInt()) } },
                            valueRange = limits.compensationMin.toFloat()..limits.compensationMax.toFloat(),
                            steps = (limits.compensationMax - limits.compensationMin - 1).coerceAtLeast(0),
                            enabled = exposureEditable && !settings.exposureLocked,
                        )
                    } else Text("Exposure compensation is unavailable.")
                    ControlSwitch("Lock automatic exposure", settings.exposureLocked, exposureEditable && limits.aeLockAvailable) {
                        vm.update { s -> s.copy(exposureLocked = it) }
                    }
                } else Text("Manual shutter and ISO remain fixed for each capture.")

                ControlSwitch("Lock manual focus", settings.focusLocked, editable && !planned && !session.serviceActive && limits.manualFocus) {
                    vm.update { s -> s.copy(focusLocked = it) }
                }
                if (!limits.manualFocus) Text("Manual focus is unavailable.")

            }
            Section("White balance") {
                limits.awbModes.filter { it != CameraMetadata.CONTROL_AWB_MODE_OFF }.forEach { mode ->
                    FilterChip(
                        selected = settings.awbMode == mode,
                        onClick = { vm.update { it.copy(awbMode = mode, whiteBalanceLocked = false) } },
                        enabled = editable && !settings.whiteBalanceLocked,
                        label = { Text(Names.of(mode, Names.AWB).replace('_', ' ')) },
                    )
                }
                ControlSwitch("Lock automatic white balance", settings.whiteBalanceLocked,
                    editable && limits.awbLockAvailable && settings.awbMode == CameraMetadata.CONTROL_AWB_MODE_AUTO) {
                    vm.update { s -> s.copy(whiteBalanceLocked = it) }
                }
            }
    }
}

@Composable
private fun ControlSwitch(label: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}
