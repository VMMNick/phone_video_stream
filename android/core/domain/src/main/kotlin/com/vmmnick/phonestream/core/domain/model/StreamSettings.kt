package com.vmmnick.phonestream.core.domain.model

enum class Resolution(val width: Int, val height: Int, val label: String) {
    HD_720(1280, 720, "720p"),
    FHD_1080(1920, 1080, "1080p"),
}

enum class FrameRate(val fps: Int) {
    FPS_30(30),
    FPS_60(60),
}

enum class CameraFacing { BACK, FRONT }

/** User-chosen streaming parameters. Persisted by [com.vmmnick.phonestream.core.domain.repository.SettingsRepository]. */
data class StreamSettings(
    val resolution: Resolution = Resolution.HD_720,
    val frameRate: FrameRate = FrameRate.FPS_30,
    val cameraFacing: CameraFacing = CameraFacing.BACK,
    val port: Int = DEFAULT_PORT,
    /** Send the phone's microphone along with the picture. */
    val audioEnabled: Boolean = true,
) {
    /** Bitrate picked for good quality on home Wi-Fi without adding delay. */
    val bitrateBps: Int
        get() {
            val base = when (resolution) {
                Resolution.HD_720 -> 4_000_000
                Resolution.FHD_1080 -> 8_000_000
            }
            return if (frameRate == FrameRate.FPS_60) base * 3 / 2 else base
        }

    companion object {
        const val DEFAULT_PORT = 9000
    }
}
