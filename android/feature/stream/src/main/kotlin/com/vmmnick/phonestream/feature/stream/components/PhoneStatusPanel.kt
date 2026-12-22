package com.vmmnick.phonestream.feature.stream.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vmmnick.phonestream.core.domain.model.DeviceStatus
import com.vmmnick.phonestream.core.domain.model.LinkQuality
import com.vmmnick.phonestream.core.domain.model.StreamStatus
import com.vmmnick.phonestream.feature.stream.R

private val Warning = Color(0xFFB26A00)

/** Battery, heat and connection, so a long stream doesn't end by surprise. Never drawn into the video. */
@Composable
fun PhoneStatusPanel(status: StreamStatus, device: DeviceStatus, modifier: Modifier = Modifier) {
    val bad = MaterialTheme.colorScheme.error
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(stringResource(R.string.phone_title), style = MaterialTheme.typography.labelLarge)

        device.batteryPercent?.let { percent ->
            Line(
                stringResource(if (device.charging) R.string.phone_battery_charging else R.string.phone_battery, percent),
                if (device.batteryLow) bad else null,
            )
            if (device.batteryLow) Hint(stringResource(R.string.phone_battery_low), bad)
        }

        val color = when {
            device.overheating -> bad
            device.warm -> Warning
            else -> null
        }
        Line(
            device.batteryTempC?.let { stringResource(R.string.phone_temp, it) } ?: stringResource(R.string.phone_temp_unknown),
            color,
        )
        when {
            device.overheating -> Hint(stringResource(R.string.phone_hot), bad)
            device.warm -> Hint(stringResource(R.string.phone_warm), Warning)
        }

        val live = status as? StreamStatus.Live
        if (live != null) {
            val link = live.link
            val (text, linkColor) = when (link.quality) {
                LinkQuality.NONE -> stringResource(R.string.link_none) to null
                LinkQuality.GOOD -> stringResource(R.string.link_good) to null
                LinkQuality.WEAK -> stringResource(R.string.link_weak) to Warning
                LinkQuality.BAD -> stringResource(R.string.link_bad) to bad
            }
            Line(text, linkColor)
            if (link.usb) Hint(stringResource(R.string.link_usb), null)
            if (link.rejectedAttempts > 0) Hint(stringResource(R.string.link_rejected, link.rejectedAttempts), bad)
        }
        if (live?.link?.usb != true) {
            device.wifiSignalDbm?.let { dbm ->
                Line(stringResource(R.string.phone_wifi, dbm), if (device.weakWifi) Warning else null)
                if (device.weakWifi) Hint(stringResource(R.string.phone_wifi_weak), Warning)
            }
        }
    }
}

@Composable
private fun Line(text: String, color: Color?) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color ?: Color.Unspecified)
}

@Composable
private fun Hint(text: String, color: Color?) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color ?: Color.Unspecified)
}
