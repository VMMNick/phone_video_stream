package com.vmmnick.phonestream.core.media.engine

import kotlinx.coroutines.flow.StateFlow

/** What the open camera can do. All false/1× until a camera has been opened. */
data class CameraCapabilities(
    val minZoom: Float = 1f,
    val maxZoom: Float = 1f,
    /** Exposure compensation steps; each step is [exposureStepEv] EV. */
    val exposureRange: IntRange = 0..0,
    val exposureStepEv: Float = 0f,
    val canFocus: Boolean = false,
    val canLockExposure: Boolean = false,
    val canStabilize: Boolean = false,
) {
    val canZoom: Boolean get() = maxZoom > minZoom
    val canAdjustExposure: Boolean get() = exposureRange.first < exposureRange.last
}

/** A point on the preview, as fractions of its width and height (0..1, top-left is 0,0). */
data class FocusPoint(val x: Float, val y: Float)

/** Live camera adjustments. Changing them never restarts the stream. */
data class CameraControlState(
    val zoom: Float = 1f,
    /** Where focus was set and locked, or null for continuous autofocus. */
    val focusPoint: FocusPoint? = null,
    val exposure: Int = 0,
    val exposureLocked: Boolean = false,
    val stabilization: Boolean = false,
) {
    fun clampTo(caps: CameraCapabilities) = copy(
        zoom = zoom.coerceIn(caps.minZoom, caps.maxZoom),
        focusPoint = focusPoint.takeIf { caps.canFocus },
        exposure = exposure.coerceIn(caps.exposureRange.first, caps.exposureRange.last),
        exposureLocked = exposureLocked && caps.canLockExposure,
        stabilization = stabilization && caps.canStabilize,
    )
}

/** Zoom, focus, exposure and stabilization of the camera that is streaming. */
interface CameraControls {
    val capabilities: StateFlow<CameraCapabilities>
    val controlState: StateFlow<CameraControlState>

    fun setZoom(ratio: Float)

    /** Focuses (and meters exposure) at a point of the preview and keeps focus there. */
    fun focusAt(point: FocusPoint)

    /** Back to continuous autofocus. */
    fun resetFocus()

    fun setExposure(steps: Int)

    fun setExposureLocked(locked: Boolean)

    fun setStabilization(enabled: Boolean)
}
