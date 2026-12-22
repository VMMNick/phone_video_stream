package com.vmmnick.phonestream.core.streaming

/**
 * Facade used by the media layer: takes encoded H.264 frames and AAC audio, wraps
 * them into one MPEG-TS stream and sends it to every connected viewer.
 *
 * One muxer lives for the whole server lifetime, so timestamps stay continuous
 * when the encoder is restarted (e.g. after switching the camera).
 */
class H264StreamServer(
    port: Int,
    onClientConnected: () -> Unit,
    onClientCountChanged: (Int) -> Unit,
    /** PIN viewers must know (see [PinAuth]), or null for an open stream. */
    pin: String? = null,
) {
    private val muxer = TsMuxer()
    private val server = TcpStreamServer(port, onClientConnected, onClientCountChanged, pin)

    val clientCount: Int get() = server.clientCount

    fun stats(): LinkStats = server.stats()

    fun start() = server.start()

    fun stop() = server.stop()

    /** [annexB] is one access unit with start codes; key frames must include SPS/PPS. */
    fun sendFrame(annexB: ByteArray, ptsUs: Long, isKey: Boolean) {
        if (server.clientCount == 0) return
        val ts = synchronized(muxer) { muxer.muxFrame(annexB, ptsUs, isKey) }
        server.broadcast(ts, isKey)
    }

    /** [adts] is one AAC frame with its ADTS header; [ptsUs] uses the same clock as the video frames. */
    fun sendAudio(adts: ByteArray, ptsUs: Long) {
        if (server.clientCount == 0) return
        val ts = synchronized(muxer) { muxer.muxAudio(adts, ptsUs) }
        server.broadcast(ts, isKey = false)
    }
}
