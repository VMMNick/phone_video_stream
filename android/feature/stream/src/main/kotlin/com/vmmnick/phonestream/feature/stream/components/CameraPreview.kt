package com.vmmnick.phonestream.feature.stream.components

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vmmnick.phonestream.core.media.engine.CameraControls
import com.vmmnick.phonestream.core.media.engine.CameraPreviewController
import com.vmmnick.phonestream.core.media.engine.FocusPoint
import com.vmmnick.phonestream.feature.stream.R
import kotlin.math.abs

/**
 * Camera preview on a SurfaceView (lowest latency, no extra GPU copy).
 * The buffer size follows the stream size so the camera can feed preview and encoder together.
 * Pinch to zoom, tap to focus and lock focus there.
 */
@Composable
fun CameraPreview(
    controller: CameraPreviewController,
    controls: CameraControls,
    modifier: Modifier = Modifier,
) {
    val spec by controller.previewSpec.collectAsStateWithLifecycle()
    val state by controls.controlState.collectAsStateWithLifecycle()
    val caps by controls.capabilities.collectAsStateWithLifecycle()
    val zoom by rememberUpdatedState(state.zoom)
    val canFocus by rememberUpdatedState(caps.canFocus)

    Box(modifier.aspectRatio(spec.width.toFloat() / spec.height)) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                SurfaceView(context).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) = Unit
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                            controller.attachPreview(holder.surface, width, height)
                        }
                        override fun surfaceDestroyed(holder: SurfaceHolder) = controller.detachPreview()
                    })
                }
            },
            update = { view -> view.holder.setFixedSize(spec.width, spec.height) },
        )
        // Gestures go on a transparent layer: the SurfaceView itself doesn't pass touches to Compose.
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        if (canFocus && size.width > 0 && size.height > 0) {
                            controls.focusAt(FocusPoint(offset.x / size.width, offset.y / size.height))
                        }
                    }
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoomChange, _ ->
                        if (zoomChange != 1f) controls.setZoom(zoom * zoomChange)
                    }
                },
        ) {
            state.focusPoint?.let { p ->
                Box(
                    Modifier
                        .offset(maxWidth * p.x - MARKER / 2, maxHeight * p.y - MARKER / 2)
                        .size(MARKER)
                        .border(2.dp, Color(0xFFFFD54F), RoundedCornerShape(8.dp)),
                )
            }
            if (caps.canZoom && abs(state.zoom - 1f) > 0.05f) {
                Text(
                    text = stringResource(R.string.camera_zoom, state.zoom),
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .background(Color(0x99000000), RoundedCornerShape(6.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

private val MARKER = 56.dp
