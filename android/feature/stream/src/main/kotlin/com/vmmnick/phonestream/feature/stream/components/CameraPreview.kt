package com.vmmnick.phonestream.feature.stream.components

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vmmnick.phonestream.core.media.engine.CameraPreviewController

/**
 * Camera preview on a SurfaceView (lowest latency, no extra GPU copy).
 * The buffer size follows the stream size so the camera can feed preview and encoder together.
 */
@Composable
fun CameraPreview(controller: CameraPreviewController, modifier: Modifier = Modifier) {
    val spec by controller.previewSpec.collectAsStateWithLifecycle()
    AndroidView(
        modifier = modifier.aspectRatio(spec.width.toFloat() / spec.height),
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
}
