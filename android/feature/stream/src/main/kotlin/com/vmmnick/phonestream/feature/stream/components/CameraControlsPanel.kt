package com.vmmnick.phonestream.feature.stream.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vmmnick.phonestream.core.media.engine.CameraControls
import com.vmmnick.phonestream.feature.stream.R
import kotlin.math.roundToInt

/** Zoom, focus, exposure and stabilization; each control shows only if this camera has it. */
@Composable
fun CameraControlsPanel(controls: CameraControls, modifier: Modifier = Modifier) {
    val caps by controls.capabilities.collectAsStateWithLifecycle()
    val state by controls.controlState.collectAsStateWithLifecycle()
    if (!caps.canZoom && !caps.canFocus && !caps.canAdjustExposure && !caps.canStabilize) return

    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.camera_title), style = MaterialTheme.typography.labelLarge)
        if (caps.canZoom) {
            Text(stringResource(R.string.camera_zoom, state.zoom), style = MaterialTheme.typography.bodyMedium)
            Slider(
                value = state.zoom,
                onValueChange = controls::setZoom,
                valueRange = caps.minZoom..caps.maxZoom,
            )
        }
        if (caps.canFocus) {
            val locked = state.focusPoint != null
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(if (locked) R.string.camera_focus_locked else R.string.camera_focus_auto),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                if (locked) {
                    TextButton(onClick = controls::resetFocus) { Text(stringResource(R.string.camera_focus_reset)) }
                }
            }
            if (!locked) Text(stringResource(R.string.camera_focus_hint), style = MaterialTheme.typography.bodySmall)
        }
        if (caps.canAdjustExposure) {
            Text(
                stringResource(R.string.camera_exposure, state.exposure * caps.exposureStepEv),
                style = MaterialTheme.typography.bodyMedium,
            )
            val range = caps.exposureRange
            Slider(
                value = state.exposure.toFloat(),
                onValueChange = { controls.setExposure(it.roundToInt()) },
                valueRange = range.first.toFloat()..range.last.toFloat(),
                steps = (range.last - range.first - 1).coerceAtLeast(0),
            )
        }
        if (caps.canLockExposure) {
            SwitchRow(stringResource(R.string.camera_exposure_lock), state.exposureLocked, controls::setExposureLocked)
        }
        if (caps.canStabilize) {
            SwitchRow(stringResource(R.string.camera_stabilization), state.stabilization, controls::setStabilization)
            Text(stringResource(R.string.camera_stabilization_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
