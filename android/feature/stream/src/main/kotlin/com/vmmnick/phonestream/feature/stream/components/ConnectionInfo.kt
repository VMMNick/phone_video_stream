package com.vmmnick.phonestream.feature.stream.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.vmmnick.phonestream.core.domain.model.NetworkEndpoint
import com.vmmnick.phonestream.feature.stream.R

/** Addresses to paste into OBS. Tapping one copies it. */
@Suppress("DEPRECATION") // LocalClipboard is suspend-based; the simple manager is enough here.
@Composable
fun ConnectionInfo(endpoints: List<NetworkEndpoint>, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboardManager.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.connection_title), style = MaterialTheme.typography.labelLarge)
        endpoints.forEach { endpoint ->
            val label = when (endpoint.kind) {
                NetworkEndpoint.Kind.USB -> stringResource(R.string.connection_usb)
                NetworkEndpoint.Kind.WIFI -> stringResource(R.string.connection_wifi)
                NetworkEndpoint.Kind.OTHER -> stringResource(R.string.connection_other)
            }
            Column(Modifier.clickable { clipboard.setText(AnnotatedString(endpoint.url)) }) {
                Text(label, style = MaterialTheme.typography.bodySmall)
                Text(endpoint.url, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace)
            }
        }
        Text(stringResource(R.string.connection_obs_hint), style = MaterialTheme.typography.bodySmall)
    }
}
