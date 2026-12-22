package com.vmmnick.phonestream.feature.stream.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vmmnick.phonestream.core.domain.model.BitrateLevel
import com.vmmnick.phonestream.core.domain.model.CameraFacing
import com.vmmnick.phonestream.core.domain.model.FrameRate
import com.vmmnick.phonestream.core.domain.model.Resolution
import com.vmmnick.phonestream.core.domain.model.StreamSettings
import com.vmmnick.phonestream.core.domain.usecase.SettingsChange
import com.vmmnick.phonestream.feature.stream.R

@Composable
fun SettingsPanel(
    settings: StreamSettings,
    onChange: (SettingsChange) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.settings_quality), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Resolution.entries.forEach { res ->
                FilterChip(
                    selected = settings.resolution == res,
                    onClick = { onChange(SettingsChange.SetResolution(res)) },
                    label = { Text(res.label) },
                )
            }
            FrameRate.entries.forEach { rate ->
                FilterChip(
                    selected = settings.frameRate == rate,
                    onClick = { onChange(SettingsChange.SetFrameRate(rate)) },
                    label = { Text(stringResource(R.string.settings_fps, rate.fps)) },
                )
            }
        }
        Text(
            stringResource(R.string.settings_bitrate, settings.bitrateBps / 1_000_000f),
            style = MaterialTheme.typography.labelLarge,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BitrateLevel.entries.forEach { level ->
                FilterChip(
                    selected = settings.bitrateLevel == level,
                    onClick = { onChange(SettingsChange.SetBitrateLevel(level)) },
                    label = { Text(stringResource(level.labelRes)) },
                )
            }
        }
        FilterChip(
            selected = settings.audioEnabled,
            onClick = { onChange(SettingsChange.ToggleAudio) },
            label = { Text(stringResource(if (settings.audioEnabled) R.string.settings_audio_on else R.string.settings_audio_off)) },
        )
        OutlinedButton(onClick = { onChange(SettingsChange.ToggleCamera) }) {
            Text(
                stringResource(
                    if (settings.cameraFacing == CameraFacing.BACK) R.string.settings_camera_back
                    else R.string.settings_camera_front,
                ),
            )
        }
        FilterChip(
            selected = settings.pinEnabled,
            onClick = { onChange(SettingsChange.TogglePin) },
            label = { Text(stringResource(if (settings.pinEnabled) R.string.pin_on else R.string.pin_off)) },
        )
        val pin = settings.activePin
        if (pin != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.pin_value, pin),
                    style = MaterialTheme.typography.titleLarge,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onChange(SettingsChange.NewPin) }) { Text(stringResource(R.string.pin_new)) }
            }
            Text(stringResource(R.string.pin_hint), style = MaterialTheme.typography.bodySmall)
        } else {
            Text(stringResource(R.string.pin_off_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private val BitrateLevel.labelRes: Int
    get() = when (this) {
        BitrateLevel.ECONOMY -> R.string.settings_bitrate_economy
        BitrateLevel.STANDARD -> R.string.settings_bitrate_standard
        BitrateLevel.HIGH -> R.string.settings_bitrate_high
    }
