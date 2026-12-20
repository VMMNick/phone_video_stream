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
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.core.content.ContextCompat
import com.vmmnick.phonestream.core.domain.model.StreamError
import com.vmmnick.phonestream.core.domain.model.StreamSettings
import com.vmmnick.phonestream.core.domain.model.StreamStatus
import com.vmmnick.phonestream.core.media.camera.chooseFpsRange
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
) : CameraPreviewController {

    private val cameraManager = context.getSystemService(CameraManager::class.java)
    private val cameraThread = HandlerThread("StreamEngine").apply { start() }
    private val handler = Handler(cameraThread.looper)
    private val scope = CoroutineScope(SupervisorJob() + handler.asCoroutineDispatcher())
    private val mutex = Mutex()

    private val _status = MutableStateFlow<StreamStatus>(StreamStatus.Idle)
    val status: StateFlow<StreamStatus> = _status.asStateFlow()

    private val _previewSpec = MutableStateFlow(PreviewSpec(1280, 720))
    override val previewSpec: StateFlow<PreviewSpec> = _previewSpec.asStateFlow()

    // ---- Wanted state (changed by public calls, read by reconfigure) ----
    private var settings = StreamSettings()
    @Volatile private var streaming = false
    private var preview: Pair<Surface, Size>? = null

    // ---- Actual pipeline state (camera thread only) ----
    private var server: H264StreamServer? = null
    private var beacon: DiscoveryBeacon? = null
    private var serverPort = -1
    @Volatile private var encoder: H264Encoder? = null
    private var audioEncoder: AacEncoder? = null
    /** Added to camera timestamps to put them on the System.nanoTime clock that audio uses. */
    @Volatile private var videoPtsOffsetUs = 0L
    private var encoderConfig: EncoderConfig? = null
    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null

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
                val request = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                    targets.forEach(::addTarget)
                    set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, chars.chooseFpsRange(settings.frameRate.fps))
                    set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                    set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                }.build()
                s.setRepeatingRequest(request, null, handler)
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
        if (server != null && serverPort != wantPort) stopServer()
        if (wantPort > 0 && server == null) {
            val s = H264StreamServer(
                port = wantPort,
                onClientConnected = { encoder?.requestKeyFrame() },
                onClientCountChanged = { publishStatus() },
            )
            s.start() // throws BindException if the port is busy
            server = s
            serverPort = wantPort
            beacon = DiscoveryBeacon(deviceName(), wantPort).also { it.start() }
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
        audioEncoder?.stop(); audioEncoder = null
        beacon?.stop(); beacon = null
        server?.stop(); server = null
        serverPort = -1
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

    private fun publishStatus() {
        val current = _status.value
        _status.value = when {
            streaming -> StreamStatus.Live(server?.clientCount ?: 0)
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
    }
}
