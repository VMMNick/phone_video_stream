package com.vmmnick.phonestream.core.media.engine

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.Settings
import android.graphics.Rect
import android.util.Log
import android.util.Range
import android.util.Size
import android.view.Display
import android.view.Surface
import androidx.core.content.ContextCompat
import com.vmmnick.phonestream.core.domain.model.StreamError
import com.vmmnick.phonestream.core.domain.model.StreamSettings
import com.vmmnick.phonestream.core.domain.model.StreamStatus
import com.vmmnick.phonestream.core.media.camera.PixelRect
import com.vmmnick.phonestream.core.media.camera.chooseFpsRange
import com.vmmnick.phonestream.core.media.camera.cropForZoom
import com.vmmnick.phonestream.core.media.camera.meteringRect
import com.vmmnick.phonestream.core.media.camera.previewRotation
import com.vmmnick.phonestream.core.media.camera.previewToSensor
import com.vmmnick.phonestream.core.media.camera.visibleRect
import com.vmmnick.phonestream.core.media.camera.chooseStreamSize
import com.vmmnick.phonestream.core.media.camera.createSession
import com.vmmnick.phonestream.core.media.camera.findCameraId
import com.vmmnick.phonestream.core.media.camera.openDevice
import com.vmmnick.phonestream.core.media.encoder.AacEncoder
import com.vmmnick.phonestream.core.media.encoder.H264Encoder
import com.vmmnick.phonestream.core.streaming.DiscoveryBeacon
import com.vmmnick.phonestream.core.streaming.H264StreamServer
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.net.BindException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the camera → encoder → TCP pipeline, plus the microphone → AAC encoder branch.
 *
 * All state lives on one camera thread and every change goes through [reconfigure],
 * which rebuilds the pipeline to match the wanted state: preview attached or not,
 * streaming or not, and the current settings. This keeps Camera2's callbacks simple
 * and makes switching camera or resolution during a stream safe.
 */
@Singleton
class StreamEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) : CameraPreviewController, CameraControls {

    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val cameraThread = HandlerThread("StreamEngine").apply { start() }
    private val handler = Handler(cameraThread.looper)
    private val scope = CoroutineScope(SupervisorJob() + handler.asCoroutineDispatcher())
    private val mutex = Mutex()

    private val _status = MutableStateFlow<StreamStatus>(StreamStatus.Idle)
    val status: StateFlow<StreamStatus> = _status.asStateFlow()

    private val _previewSpec = MutableStateFlow(PreviewSpec(1280, 720))
    override val previewSpec: StateFlow<PreviewSpec> = _previewSpec.asStateFlow()

    private val _capabilities = MutableStateFlow(CameraCapabilities())
    override val capabilities: StateFlow<CameraCapabilities> = _capabilities.asStateFlow()

    private val _controls = MutableStateFlow(CameraControlState())
    override val controlState: StateFlow<CameraControlState> = _controls.asStateFlow()

    // ---- Wanted state (changed by public calls, read by reconfigure) ----
    private var settings = StreamSettings()
    @Volatile private var streaming = false
    private var preview: Pair<Surface, Size>? = null

    // ---- Actual pipeline state (camera thread only) ----
    private var server: H264StreamServer? = null
    private var beacon: DiscoveryBeacon? = null
    private var serverPort = -1
    private var serverPin: String? = null
    private var linkJob: Job? = null
    private val linkMeter = LinkQualityMeter()
    @Volatile private var encoder: H264Encoder? = null
    private var audioEncoder: AacEncoder? = null
    /** Added to camera timestamps to put them on the System.nanoTime clock that audio uses. */
    @Volatile private var videoPtsOffsetUs = 0L
    private var encoderConfig: EncoderConfig? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    /** The running capture session and what [applyControls] needs to rebuild its request. */
    private var active: ActiveCamera? = null
    private var controlsCameraId: String? = null

    private class ActiveCamera(
        val device: CameraDevice,
        val session: CameraCaptureSession,
        val chars: CameraCharacteristics,
        val targets: List<Surface>,
        val size: Size,
        val fpsRange: Range<Int>,
        val front: Boolean,
    )

    private data class EncoderConfig(val size: Size, val fps: Int, val bitrate: Int)

    fun start(newSettings: StreamSettings) {
        _status.value = StreamStatus.Starting // synchronous, so observers never see a stale Idle
        launchReconfigure {
            settings = newSettings
            streaming = true
        }
    }

    fun stop() {
        launchReconfigure { streaming = false }
    }

    fun applySettings(newSettings: StreamSettings) {
        scope.launch {
            mutex.withLock {
                if (newSettings == settings) return@withLock
                settings = newSettings
                reconfigure()
            }
        }
    }

    override fun attachPreview(surface: Surface, width: Int, height: Int) {
        launchReconfigure { preview = surface to Size(width, height) }
    }

    override fun detachPreview() {
        runBlocking {
            withTimeoutOrNull(DETACH_TIMEOUT_MS) {
                launchReconfigure { preview = null }.join()
            }
        }
    }

    // ---- CameraControls: these only change the repeating request, the stream keeps going ----

    override fun setZoom(ratio: Float) = updateControls { it.copy(zoom = ratio) }

    override fun focusAt(point: FocusPoint) = updateControls(triggerFocus = true) { it.copy(focusPoint = point) }

    override fun resetFocus() = updateControls { it.copy(focusPoint = null) }

    override fun setExposure(steps: Int) = updateControls { it.copy(exposure = steps) }

    override fun setExposureLocked(locked: Boolean) = updateControls { it.copy(exposureLocked = locked) }

    override fun setStabilization(enabled: Boolean) = updateControls { it.copy(stabilization = enabled) }

    private fun updateControls(triggerFocus: Boolean = false, change: (CameraControlState) -> CameraControlState) {
        scope.launch {
            mutex.withLock {
                val next = change(_controls.value).clampTo(_capabilities.value)
                if (next == _controls.value && !triggerFocus) return@withLock
                _controls.value = next
                applyControls(triggerFocus)
            }
        }
    }

    /** Rebuilds the repeating request from [controlState]; optionally starts a focus scan at the focus point. */
    private fun applyControls(triggerFocus: Boolean) {
        val a = active ?: return
        val c = _controls.value
        val caps = _capabilities.value
        try {
            val builder = a.device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                a.targets.forEach(::addTarget)
                set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, a.fpsRange)
                set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                val visible = setZoom(a, c.zoom)
                val point = c.focusPoint
                if (point != null && caps.canFocus) {
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
                    val region = meteringRegion(a, visible, point)
                    if ((a.chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AF) ?: 0) > 0) {
                        set(CaptureRequest.CONTROL_AF_REGIONS, arrayOf(region))
                    }
                    if ((a.chars.get(CameraCharacteristics.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) {
                        set(CaptureRequest.CONTROL_AE_REGIONS, arrayOf(region))
                    }
                } else {
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                }
                set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION, c.exposure)
                if (caps.canLockExposure) set(CaptureRequest.CONTROL_AE_LOCK, c.exposureLocked)
                setStabilization(a.chars, c.stabilization)
            }
            a.session.setRepeatingRequest(builder.build(), null, handler)
            if (triggerFocus && c.focusPoint != null && caps.canFocus) {
                builder.set(CaptureRequest.CONTROL_AF_TRIGGER, CaptureRequest.CONTROL_AF_TRIGGER_START)
                a.session.capture(builder.build(), null, handler)
            }
        } catch (e: Exception) {
            // The session can close under us (camera switch, app in background); the next reconfigure retries.
            Log.w(TAG, "Could not apply camera controls", e)
        }
    }

    /** Sets the zoom and returns the sensor area the metering regions are measured in. */
    private fun CaptureRequest.Builder.setZoom(a: ActiveCamera, zoom: Float): PixelRect {
        val array = a.chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            ?: return PixelRect(0, 0, a.size.width, a.size.height)
        val full = PixelRect(0, 0, array.width(), array.height())
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            a.chars.get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) != null
        ) {
            set(CaptureRequest.CONTROL_ZOOM_RATIO, zoom)
            full // with a zoom ratio, regions are given in the zoomed field of view, scaled to the full array
        } else {
            val crop = cropForZoom(full.width, full.height, zoom)
            if (zoom > 1f) set(CaptureRequest.SCALER_CROP_REGION, Rect(crop.left, crop.top, crop.right, crop.bottom))
            crop
        }
    }

    private fun meteringRegion(a: ActiveCamera, base: PixelRect, point: FocusPoint): MeteringRectangle {
        val sensorOrientation = a.chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
        val rotation = previewRotation(sensorOrientation, displayRotationDegrees(), a.front)
        val (sx, sy) = previewToSensor(point.x, point.y, rotation, mirrored = a.front)
        val array = a.chars.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
        val bounds = array?.let { PixelRect(0, 0, it.width(), it.height()) } ?: base
        val r = meteringRect(visibleRect(base, a.size.width, a.size.height), sx, sy, bounds)
        return MeteringRectangle(Rect(r.left, r.top, r.right, r.bottom), MeteringRectangle.METERING_WEIGHT_MAX - 1)
    }

    private fun CaptureRequest.Builder.setStabilization(chars: CameraCharacteristics, on: Boolean) {
        val video = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: IntArray(0)
        if (CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON in video) {
            set(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                if (on) CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON else CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF,
            )
        }
        val optical = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION) ?: IntArray(0)
        if (on && CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON in optical) {
            set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON)
        }
    }

    private fun displayRotationDegrees(): Int {
        val display = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        return when (display?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
    }

    private fun CameraCharacteristics.toCapabilities(): CameraCapabilities {
        val zoomRange = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) get(CameraCharacteristics.CONTROL_ZOOM_RATIO_RANGE) else null
        val maxDigital = get(CameraCharacteristics.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f
        val ev = get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
        val afModes = get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: IntArray(0)
        val minFocus = get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        val video = get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: IntArray(0)
        val optical = get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION) ?: IntArray(0)
        return CameraCapabilities(
            minZoom = zoomRange?.lower ?: 1f,
            maxZoom = (zoomRange?.upper ?: maxDigital).coerceAtMost(MAX_ZOOM),
            exposureRange = ev?.let { it.lower..it.upper } ?: 0..0,
            exposureStepEv = get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f,
            canFocus = minFocus > 0f && CameraCharacteristics.CONTROL_AF_MODE_AUTO in afModes,
            canLockExposure = get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE) == true,
            canStabilize = CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON in video ||
                CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON in optical,
        )
    }

    private fun launchReconfigure(change: () -> Unit) = scope.launch {
        mutex.withLock {
            change()
            reconfigure()
        }
    }

    private suspend fun reconfigure() {
        closeCamera()
        try {
            val cameraId = cameraManager.findCameraId(settings.cameraFacing)
                ?: throw PipelineException(StreamError.CAMERA_UNAVAILABLE, "No camera")
            val chars = cameraManager.getCameraCharacteristics(cameraId)
            val size = chars.chooseStreamSize(settings.resolution.width, settings.resolution.height)
            videoPtsOffsetUs = if (
                chars.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
                CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
            ) {
                (System.nanoTime() - SystemClock.elapsedRealtimeNanos()) / 1000 // camera uses the boot-time clock
            } else {
                0L // "unknown" sources tick on the monotonic clock, like System.nanoTime()
            }
            _previewSpec.value = PreviewSpec(size.width, size.height)

            updateServer()
            updateAudio()
            updateEncoder(size)

            // A preview surface sized for a previous resolution would make the session fail; the
            // UI re-attaches it with the new size right after it sees the new previewSpec.
            val previewSurface = preview?.takeIf { it.second == size }?.first
            val targets = listOfNotNull(previewSurface, encoder?.inputSurface)
            if (targets.isNotEmpty()) {
                val device = cameraManager.openDevice(cameraId, handler, onLost = ::onCameraLost)
                camera = device
                val s = device.createSession(targets, handler)
                session = s
                val caps = chars.toCapabilities()
                _capabilities.value = caps
                if (cameraId != controlsCameraId) {
                    // Another lens: zoom, focus point and exposure no longer mean the same, start fresh.
                    _controls.value = CameraControlState(stabilization = _controls.value.stabilization)
                    controlsCameraId = cameraId
                }
                _controls.value = _controls.value.clampTo(caps)
                active = ActiveCamera(
                    device = device,
                    session = s,
                    chars = chars,
                    targets = targets,
                    size = size,
                    fpsRange = chars.chooseFpsRange(settings.frameRate.fps),
                    front = chars.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_FRONT,
                )
                applyControls(triggerFocus = _controls.value.focusPoint != null)
            }
            publishStatus()
        } catch (e: CancellationException) {
            throw e
        } catch (e: PipelineException) {
            fail(e.error, e)
        } catch (e: BindException) {
            fail(StreamError.PORT_IN_USE, e)
        } catch (e: Exception) {
            fail(if (camera == null) StreamError.CAMERA_UNAVAILABLE else StreamError.UNKNOWN, e)
        }
    }

    private fun updateServer() {
        val wantPort = if (streaming) settings.port else -1
        val wantPin = settings.activePin
        // A new PIN must apply to viewers already connected too, so the server restarts.
        if (server != null && (serverPort != wantPort || serverPin != wantPin)) stopServer()
        if (wantPort > 0 && server == null) {
            val s = H264StreamServer(
                port = wantPort,
                onClientConnected = { encoder?.requestKeyFrame() },
                onClientCountChanged = { publishStatus() },
                pin = wantPin,
            )
            s.start() // throws BindException if the port is busy
            server = s
            serverPort = wantPort
            serverPin = wantPin
            beacon = DiscoveryBeacon(deviceName(), wantPort).also { it.start() }
            linkJob = scope.launch {
                while (isActive) {
                    delay(LINK_POLL_MS)
                    publishStatus()
                }
            }
        }
    }

    @SuppressLint("MissingPermission") // checked just below
    private fun updateAudio() {
        val srv = server
        val want = srv != null && settings.audioEnabled &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!want) {
            audioEncoder?.stop(); audioEncoder = null
            return
        }
        if (audioEncoder != null || srv == null) return
        // Sound is optional: if the microphone is busy or missing, keep streaming the picture.
        audioEncoder = try {
            AacEncoder { adts, pts -> srv.sendAudio(adts, pts) }.also { it.start() }
        } catch (e: SecurityException) {
            Log.w(TAG, "No microphone permission", e); null
        } catch (e: Exception) {
            Log.w(TAG, "Audio start failed, streaming video only", e); null
        }
    }

    private fun stopServer() {
        linkJob?.cancel(); linkJob = null
        // The encoders write into this server, so they go with it.
        encoder?.stop(); encoder = null; encoderConfig = null
        audioEncoder?.stop(); audioEncoder = null
        beacon?.stop(); beacon = null
        server?.stop(); server = null
        serverPort = -1
        serverPin = null
    }

    /** The name the user gave the phone (Settings → About), or the model as a fallback. */
    private fun deviceName(): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() } ?: Build.MODEL

    private fun updateEncoder(size: Size) {
        val wanted = if (streaming) EncoderConfig(size, settings.frameRate.fps, settings.bitrateBps) else null
        if (wanted == encoderConfig) return
        encoder?.stop()
        encoder = null
        encoderConfig = null
        if (wanted != null) {
            val srv = server ?: return
            try {
                encoder = H264Encoder(wanted.size.width, wanted.size.height, wanted.fps, wanted.bitrate) { data, pts, key ->
                    srv.sendFrame(data, pts + videoPtsOffsetUs, key)
                }.also { it.start() }
                encoderConfig = wanted
            } catch (e: Exception) {
                throw PipelineException(StreamError.ENCODER_FAILED, "Encoder start failed", e)
            }
        }
    }

    @Synchronized // called from the camera thread and from the server's threads
    private fun publishStatus() {
        val current = _status.value
        val srv = server
        _status.value = when {
            streaming && srv != null -> {
                val stats = srv.stats()
                StreamStatus.Live(stats.clients, linkMeter.update(stats, SystemClock.elapsedRealtime()))
            }
            streaming -> StreamStatus.Live(0)
            current is StreamStatus.Failed -> current // keep the error visible until the next start
            else -> StreamStatus.Idle
        }
    }

    private fun fail(error: StreamError, cause: Exception) {
        Log.e(TAG, "Pipeline failed: $error", cause)
        streaming = false
        closeCamera()
        encoder?.stop(); encoder = null; encoderConfig = null
        stopServer()
        _status.value = StreamStatus.Failed(error)
    }

    private fun onCameraLost(device: CameraDevice) {
        scope.launch {
            mutex.withLock {
                if (camera === device) {
                    camera = null
                    if (streaming) fail(StreamError.CAMERA_UNAVAILABLE, IllegalStateException("Camera lost"))
                }
            }
        }
    }

    private fun closeCamera() {
        active = null
        try { session?.close() } catch (_: Exception) {}
        session = null
        try { camera?.close() } catch (_: Exception) {}
        camera = null
    }

    private class PipelineException(val error: StreamError, message: String, cause: Throwable? = null) :
        Exception(message, cause)

    private companion object {
        const val TAG = "StreamEngine"
        const val DETACH_TIMEOUT_MS = 2_000L
        const val LINK_POLL_MS = 1_000L
        /** Beyond this, digital zoom is only blur. */
        const val MAX_ZOOM = 10f
    }
}
