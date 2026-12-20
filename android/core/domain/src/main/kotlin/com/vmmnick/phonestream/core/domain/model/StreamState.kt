package com.vmmnick.phonestream.core.domain.model

sealed interface StreamStatus {
    data object Idle : StreamStatus
    data object Starting : StreamStatus
    /** Server is running; [clients] is how many viewers (OBS instances) are connected. */
    data class Live(val clients: Int) : StreamStatus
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
