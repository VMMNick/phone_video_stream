package com.vmmnick.phonestream.core.media.engine

import android.view.Surface
import kotlinx.coroutines.flow.StateFlow

/** Buffer size the preview SurfaceView must use so the camera can draw into it. */
data class PreviewSpec(val width: Int, val height: Int)

/** Lets the UI show the camera picture without knowing about Camera2. */
interface CameraPreviewController {
    val previewSpec: StateFlow<PreviewSpec>

    /** Call from SurfaceHolder.Callback.surfaceChanged. */
    fun attachPreview(surface: Surface, width: Int, height: Int)

    /** Call from SurfaceHolder.Callback.surfaceDestroyed; blocks until the camera stops drawing. */
    fun detachPreview()
}
