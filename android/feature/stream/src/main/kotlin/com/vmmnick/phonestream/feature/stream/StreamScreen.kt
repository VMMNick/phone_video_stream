package com.vmmnick.phonestream.feature.stream

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vmmnick.phonestream.core.domain.model.StreamError
import com.vmmnick.phonestream.core.domain.model.StreamStatus
import com.vmmnick.phonestream.core.media.engine.CameraControls
import com.vmmnick.phonestream.core.media.engine.CameraPreviewController
import com.vmmnick.phonestream.feature.stream.components.CameraControlsPanel
import com.vmmnick.phonestream.feature.stream.components.PhoneStatusPanel
import com.vmmnick.phonestream.feature.stream.components.UpdateBanner
import com.vmmnick.phonestream.feature.stream.components.CameraPreview
import com.vmmnick.phonestream.feature.stream.components.ConnectionInfo
import com.vmmnick.phonestream.feature.stream.components.SettingsPanel

@Composable
fun StreamRoute(viewModel: StreamViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    StreamScreen(state, viewModel.previewController, viewModel.cameraControls, viewModel::onAction)
}

@Composable
fun StreamScreen(
    state: StreamUiState,
    previewController: CameraPreviewController,
    cameraControls: CameraControls,
    onAction: (StreamAction) -> Unit,
) {
    val context = LocalContext.current
    var hasCamera by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasCamera = it[Manifest.permission.CAMERA] == true || hasCamera
    }
    // Asked right before the first start, so streaming begins whatever the answer is (no sound if refused).
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        onAction(StreamAction.Start)
    }
    val startOrStop = {
        val needMic = state.settings.audioEnabled &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        when {
            state.isActive -> onAction(StreamAction.Stop)
            needMic -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            else -> onAction(StreamAction.Start)
        }
    }
    val requestPermissions = {
        val perms = buildList {
            add(Manifest.permission.CAMERA)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Row(Modifier.safeDrawingPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier.weight(1f).fillMaxHeight().background(Color.Black, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (hasCamera) {
                    CameraPreview(previewController, cameraControls)
                } else {
                    Button(onClick = requestPermissions) { Text(stringResource(R.string.permission_grant)) }
                }
                StatusBadge(state.status, Modifier.align(Alignment.TopStart).padding(8.dp))
            }
            Column(
                Modifier.width(300.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.app_title), style = MaterialTheme.typography.titleLarge)
                state.update?.let { UpdateBanner(it) }
                StartStopButton(
                    active = state.isActive,
                    enabled = hasCamera,
                    onClick = startOrStop,
                )
                (state.status as? StreamStatus.Failed)?.let {
                    Text(stringResource(it.reason.messageRes()), color = MaterialTheme.colorScheme.error)
                }
                HorizontalDivider()
                PhoneStatusPanel(state.status, state.device)
                HorizontalDivider()
                ConnectionInfo(state.endpoints)
                HorizontalDivider()
                if (hasCamera) {
                    CameraControlsPanel(cameraControls)
                }
                SettingsPanel(state.settings, onChange = { onAction(StreamAction.ChangeSettings(it)) })
            }
        }
    }
}

@Composable
private fun StartStopButton(active: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        colors = if (active) {
            ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
        } else {
            ButtonDefaults.buttonColors()
        },
    ) {
        Text(stringResource(if (active) R.string.action_stop else R.string.action_start))
    }
}

@Composable
private fun StatusBadge(status: StreamStatus, modifier: Modifier = Modifier) {
    val (text, color) = when (status) {
        StreamStatus.Idle -> stringResource(R.string.status_idle) to Color.DarkGray
        StreamStatus.Starting -> stringResource(R.string.status_starting) to Color(0xFFB26A00)
        is StreamStatus.Live -> stringResource(R.string.status_live, status.clients) to Color(0xFFC62828)
        is StreamStatus.Failed -> stringResource(R.string.status_failed) to Color(0xFF6A1B9A)
    }
    Text(
        text = text,
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        modifier = modifier.background(color, RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

private fun StreamError.messageRes(): Int = when (this) {
    StreamError.CAMERA_UNAVAILABLE -> R.string.error_camera
    StreamError.ENCODER_FAILED -> R.string.error_encoder
    StreamError.PORT_IN_USE -> R.string.error_port
    StreamError.UNKNOWN -> R.string.error_unknown
}
