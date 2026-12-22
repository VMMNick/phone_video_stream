package com.vmmnick.phonestream.core.media.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraControlMathTest {

    @Test
    fun `back camera in landscape is not rotated, front camera is mirrored`() {
        assertEquals(0, previewRotation(sensorOrientation = 90, displayRotationDegrees = 90, frontFacing = false))
        assertEquals(0, previewRotation(sensorOrientation = 270, displayRotationDegrees = 90, frontFacing = true))
        assertEquals(90, previewRotation(sensorOrientation = 90, displayRotationDegrees = 0, frontFacing = false))
        assertEquals(0.25f to 0.4f, previewToSensor(0.25f, 0.4f, 0, mirrored = false))
        assertEquals(0.75f to 0.4f, previewToSensor(0.25f, 0.4f, 0, mirrored = true))
    }

    @Test
    fun `rotation is undone`() {
        // Top-left of a preview rotated 90° clockwise is the sensor's bottom-left.
        assertEquals(0f to 1f, previewToSensor(0f, 0f, 90, mirrored = false))
        assertEquals(1f to 1f, previewToSensor(0f, 0f, 180, mirrored = false))
        assertEquals(1f to 0f, previewToSensor(0f, 0f, 270, mirrored = false))
    }

    @Test
    fun `16 by 9 output shows a centred band of a 4 by 3 sensor`() {
        val visible = visibleRect(PixelRect(0, 0, 4000, 3000), 1920, 1080)
        assertEquals(PixelRect(0, 375, 4000, 2625), visible)
    }

    @Test
    fun `metering region is centred on the point and stays inside the sensor`() {
        val bounds = PixelRect(0, 0, 4000, 3000)
        val visible = visibleRect(bounds, 1920, 1080)
        assertEquals(PixelRect(1888, 1388, 2112, 1612), meteringRect(visible, 0.5f, 0.5f, bounds))
        val corner = meteringRect(visible, 0f, 0f, bounds)
        assertEquals(0, corner.left)
        assertEquals(224, corner.width)
    }

    @Test
    fun `digital zoom crops the centre`() {
        assertEquals(PixelRect(1000, 750, 3000, 2250), cropForZoom(4000, 3000, 2f))
        assertEquals(PixelRect(0, 0, 4000, 3000), cropForZoom(4000, 3000, 0.5f))
    }
}
