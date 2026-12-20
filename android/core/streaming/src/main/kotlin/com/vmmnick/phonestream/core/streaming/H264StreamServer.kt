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
) {
    private val muxer = TsMuxer()
    private val server = TcpStreamServer(port, onClientConnected, onClientCountChanged)

    val clientCount: Int get() = server.clientCount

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
