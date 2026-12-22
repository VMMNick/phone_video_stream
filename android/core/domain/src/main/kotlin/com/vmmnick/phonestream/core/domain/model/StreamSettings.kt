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

/** How much bandwidth the picture may use, relative to the default for the chosen resolution. */
enum class BitrateLevel(val percent: Int) {
    /** For weak Wi-Fi: less detail, but fewer stalls. */
    ECONOMY(60),
    STANDARD(100),
    /** For USB or strong Wi-Fi: more detail in motion. */
    HIGH(160),
}

/** User-chosen streaming parameters. Persisted by [com.vmmnick.phonestream.core.domain.repository.SettingsRepository]. */
data class StreamSettings(
    val resolution: Resolution = Resolution.HD_720,
    val frameRate: FrameRate = FrameRate.FPS_30,
    val cameraFacing: CameraFacing = CameraFacing.BACK,
    val port: Int = DEFAULT_PORT,
    /** Send the phone's microphone along with the picture. */
    val audioEnabled: Boolean = true,
    val bitrateLevel: BitrateLevel = BitrateLevel.STANDARD,
    /** Ask viewers for [pin] before sending the picture (see the PIN check in core:streaming). */
    val pinEnabled: Boolean = false,
    /** Four digits; generated when protection is first turned on. */
    val pin: String = "",
) {
    /** The PIN the stream server must check, or null for an open stream. */
    val activePin: String? get() = pin.takeIf { pinEnabled && isValidPin(it) }

    /** Bitrate for the chosen resolution and frame rate (good quality on home Wi-Fi), scaled by [bitrateLevel]. */
    val bitrateBps: Int
        get() {
            val base = when (resolution) {
                Resolution.HD_720 -> 4_000_000
                Resolution.FHD_1080 -> 8_000_000
            }
            val forRate = if (frameRate == FrameRate.FPS_60) base * 3 / 2 else base
            return forRate / 100 * bitrateLevel.percent
        }

    companion object {
        const val DEFAULT_PORT = 9000
        const val PIN_LENGTH = 4

        fun isValidPin(pin: String): Boolean = pin.length == PIN_LENGTH && pin.all { it in '0'..'9' }

        fun newPin(random: java.util.Random = java.security.SecureRandom()): String =
            (1..PIN_LENGTH).joinToString("") { random.nextInt(10).toString() }
    }
}
