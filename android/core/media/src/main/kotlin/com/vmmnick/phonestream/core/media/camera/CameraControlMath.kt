package com.vmmnick.phonestream.core.media.camera

import kotlin.math.roundToInt

/** A rectangle in sensor pixels; plain JVM type so the math is unit-testable. */
internal data class PixelRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/**
 * Clockwise rotation (0, 90, 180, 270) the preview applies to the sensor image so that it
 * looks upright on a display turned by [displayRotationDegrees].
 */
internal fun previewRotation(sensorOrientation: Int, displayRotationDegrees: Int, frontFacing: Boolean): Int =
    if (frontFacing) (sensorOrientation + displayRotationDegrees) % 360
    else (sensorOrientation - displayRotationDegrees + 360) % 360

/**
 * Turns a point on the preview (fractions, 0..1) into the same point on the sensor image
 * (fractions in sensor orientation), undoing the preview's rotation and the front camera's mirroring.
 */
internal fun previewToSensor(x: Float, y: Float, rotationDegrees: Int, mirrored: Boolean): Pair<Float, Float> {
    val px = if (mirrored) 1f - x else x
    return when (rotationDegrees) {
        90 -> y to 1f - px
        180 -> 1f - px to 1f - y
        270 -> 1f - y to px
        else -> px to y
    }
}

/** The part of [base] that an output of [outWidth]×[outHeight] shows: the camera crops it centrally. */
internal fun visibleRect(base: PixelRect, outWidth: Int, outHeight: Int): PixelRect {
    val outAspect = outWidth.toFloat() / outHeight
    val baseAspect = base.width.toFloat() / base.height
    return if (baseAspect > outAspect) {
        val w = (base.height * outAspect).roundToInt()
        val left = base.left + (base.width - w) / 2
        PixelRect(left, base.top, left + w, base.bottom)
    } else {
        val h = (base.width / outAspect).roundToInt()
        val top = base.top + (base.height - h) / 2
        PixelRect(base.left, top, base.right, top + h)
    }
}

/** A square region around ([sx], [sy]) of [visible], a tenth of its short side, kept inside [bounds]. */
internal fun meteringRect(visible: PixelRect, sx: Float, sy: Float, bounds: PixelRect): PixelRect {
    val half = maxOf(minOf(visible.width, visible.height) / 20, 1)
    val cx = visible.left + (sx.coerceIn(0f, 1f) * visible.width).roundToInt()
    val cy = visible.top + (sy.coerceIn(0f, 1f) * visible.height).roundToInt()
    val left = (cx - half).coerceIn(bounds.left, bounds.right - 2 * half)
    val top = (cy - half).coerceIn(bounds.top, bounds.bottom - 2 * half)
    return PixelRect(left, top, left + 2 * half, top + 2 * half)
}

/** Digital zoom for cameras without a zoom ratio control (before Android 11): a centred crop. */
internal fun cropForZoom(arrayWidth: Int, arrayHeight: Int, zoom: Float): PixelRect {
    val z = zoom.coerceAtLeast(1f)
    val w = (arrayWidth / z).roundToInt()
    val h = (arrayHeight / z).roundToInt()
    val left = (arrayWidth - w) / 2
    val top = (arrayHeight - h) / 2
    return PixelRect(left, top, left + w, top + h)
}
