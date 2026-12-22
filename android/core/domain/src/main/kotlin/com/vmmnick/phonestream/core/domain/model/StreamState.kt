package com.vmmnick.phonestream.core.domain.model

sealed interface StreamStatus {
    data object Idle : StreamStatus
    data object Starting : StreamStatus
    /** Server is running; [clients] is how many viewers (OBS instances) are connected. */
    data class Live(val clients: Int, val link: StreamLink = StreamLink()) : StreamStatus
    data class Failed(val reason: StreamError) : StreamStatus
}

enum class StreamError {
    CAMERA_UNAVAILABLE,
    ENCODER_FAILED,
    PORT_IN_USE,
    UNKNOWN,
}

/** A network address of the phone that OBS can connect to. */
data class NetworkEndpoint(
    val kind: Kind,
    val host: String,
    val port: Int,
) {
    enum class Kind { USB, WIFI, OTHER }

    val url: String get() = "tcp://$host:$port"
}

/** How well the picture reaches OBS, judged from the phone's send queue. */
enum class LinkQuality {
    /** No viewer yet. */
    NONE,
    GOOD,
    /** The network barely keeps up; a stutter is likely. */
    WEAK,
    /** Frames were dropped recently: lower the quality or move closer to the router / use USB. */
    BAD,
}

data class StreamLink(
    val quality: LinkQuality = LinkQuality.NONE,
    /** All viewers are connected through the USB cable. */
    val usb: Boolean = false,
    /** Connection attempts refused because of a wrong PIN since the stream started. */
    val rejectedAttempts: Int = 0,
)
