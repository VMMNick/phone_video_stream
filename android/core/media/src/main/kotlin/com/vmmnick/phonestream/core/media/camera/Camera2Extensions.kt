package com.vmmnick.phonestream.core.media.camera

import android.annotation.SuppressLint
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.MediaCodec
import android.os.Handler
import android.util.Range
import android.util.Size
import android.view.Surface
import android.view.SurfaceHolder
import com.vmmnick.phonestream.core.domain.model.CameraFacing
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

internal class CameraException(message: String) : Exception(message)

internal fun CameraManager.findCameraId(facing: CameraFacing): String? {
    val wanted = when (facing) {
        CameraFacing.BACK -> CameraCharacteristics.LENS_FACING_BACK
        CameraFacing.FRONT -> CameraCharacteristics.LENS_FACING_FRONT
    }
    return cameraIdList.firstOrNull { getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == wanted }
        ?: cameraIdList.firstOrNull()
}

/**
 * Picks an output size the camera can deliver both to the encoder and to a SurfaceView:
 * the exact target if possible, otherwise the largest 16:9 size not above it.
 */
internal fun CameraCharacteristics.chooseStreamSize(targetWidth: Int, targetHeight: Int): Size {
    val map = get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        ?: throw CameraException("No stream configuration map")
    val encoderSizes = map.getOutputSizes(MediaCodec::class.java).orEmpty().toSet()
    val previewSizes = map.getOutputSizes(SurfaceHolder::class.java).orEmpty().toSet()
    val common = encoderSizes.intersect(previewSizes).ifEmpty { encoderSizes }
    if (common.isEmpty()) throw CameraException("Camera reports no encoder sizes")

    common.firstOrNull { it.width == targetWidth && it.height == targetHeight }?.let { return it }
    val sixteenByNine = common.filter { abs(it.width * 9 - it.height * 16) <= 16 && it.width <= targetWidth }
    sixteenByNine.maxByOrNull { it.width * it.height }?.let { return it }
    val targetArea = targetWidth * targetHeight
    return common.minBy { abs(it.width * it.height - targetArea) }
}

/** A fixed range (e.g. 30–30) keeps exposure from dropping the frame rate in dim light when possible. */
internal fun CameraCharacteristics.chooseFpsRange(fps: Int): Range<Int> {
    val ranges = get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty()
    return ranges.filter { it.upper == fps }.maxByOrNull { it.lower }
        ?: ranges.filter { it.upper <= fps }.maxWithOrNull(compareBy<Range<Int>>({ it.upper }, { it.lower }))
        ?: Range(fps, fps)
}

@SuppressLint("MissingPermission") // The caller checks CAMERA permission before starting.
internal suspend fun CameraManager.openDevice(
    cameraId: String,
    handler: Handler,
    onLost: (CameraDevice) -> Unit,
): CameraDevice = suspendCancellableCoroutine { cont ->
    openCamera(cameraId, object : CameraDevice.StateCallback() {
        override fun onOpened(device: CameraDevice) {
            if (cont.isActive) cont.resume(device) else device.close()
        }

        override fun onDisconnected(device: CameraDevice) {
            if (cont.isActive) cont.resumeWithException(CameraException("Camera $cameraId disconnected"))
            else onLost(device)
            device.close()
        }

        override fun onError(device: CameraDevice, error: Int) {
            if (cont.isActive) cont.resumeWithException(CameraException("Camera $cameraId error $error"))
            else onLost(device)
            device.close()
        }
    }, handler)
}

@Suppress("DEPRECATION") // SessionConfiguration needs API 28; this overload works on all supported levels.
internal suspend fun CameraDevice.createSession(
    surfaces: List<Surface>,
    handler: Handler,
): CameraCaptureSession = suspendCancellableCoroutine { cont ->
    createCaptureSession(surfaces, object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(session: CameraCaptureSession) {
            if (cont.isActive) cont.resume(session) else session.close()
        }

        override fun onConfigureFailed(session: CameraCaptureSession) {
            if (cont.isActive) cont.resumeWithException(CameraException("Capture session configuration failed"))
        }
    }, handler)
}
