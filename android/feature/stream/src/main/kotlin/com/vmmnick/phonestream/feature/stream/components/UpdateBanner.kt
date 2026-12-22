package com.vmmnick.phonestream.feature.stream.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vmmnick.phonestream.core.domain.model.AppUpdate
import com.vmmnick.phonestream.feature.stream.R

/** Tells about a newer release and opens its download page. */
@Composable
fun UpdateBanner(update: AppUpdate, modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            Text(stringResource(R.string.update_available, update.version), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.update_hint), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { runCatching { uriHandler.openUri(update.pageUrl) } }) {
                Text(stringResource(R.string.update_download))
            }
        }
    }
}
