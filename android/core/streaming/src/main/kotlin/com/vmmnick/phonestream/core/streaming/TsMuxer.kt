package com.vmmnick.phonestream.core.streaming

import java.io.ByteArrayOutputStream

/**
 * Minimal MPEG-TS muxer for a single H.264 video stream.
 *
 * Input: one access unit per call, in Annex-B form (start codes), with SPS/PPS
 * included before every key frame. Output: 188-byte TS packets that FFmpeg
 * (and therefore OBS Media Source) can read with input format "mpegts".
 *
 * Pure Kotlin with no Android dependencies, so it can be unit-tested on the JVM.
 */
class TsMuxer {
    private var ccPat = 0
    private var ccPmt = 0
    private var ccVideo = 0
    private var firstPtsUs = -1L

    /** Returns the TS bytes for one frame. PAT/PMT are repeated before every key frame. */
    fun muxFrame(annexB: ByteArray, ptsUs: Long, isKey: Boolean): ByteArray {
        if (firstPtsUs < 0) firstPtsUs = ptsUs
        val out = ByteArrayOutputStream(annexB.size + annexB.size / 160 * 4 + 3 * PACKET_SIZE)
        if (isKey) {
            writePsi(out, PID_PAT, patSection()) { ccPat = (ccPat + 1) and 0x0F; ccPat }
            writePsi(out, PID_PMT, pmtSection()) { ccPmt = (ccPmt + 1) and 0x0F; ccPmt }
        }

        // 90 kHz clock. PCR runs PTS_DELAY behind PTS so the decoder has headroom.
        val t90 = (ptsUs - firstPtsUs) * 9 / 100
        val pcr = t90 and MASK_33
        val pts = (t90 + PTS_DELAY) and MASK_33

        val pes = buildPes(annexB, pts)
        var offset = 0
        var first = true
        while (offset < pes.size) {
            offset += writeVideoPacket(
                out, pes, offset,
                pusi = first,
                pcr = if (first) pcr else null,
                randomAccess = first && isKey,
            )
            first = false
        }
        return out.toByteArray()
    }

    private fun buildPes(annexB: ByteArray, pts: Long): ByteArray {
        val pes = ByteArray(14 + AUD.size + annexB.size)
        var i = 0
        pes[i++] = 0; pes[i++] = 0; pes[i++] = 1; pes[i++] = 0xE0.toByte() // video stream id
        // Bounded length lets the receiver hand the frame to the decoder as soon as its last byte arrives,
        // instead of waiting for the next frame. Frames over 64 KB fall back to 0 (unbounded, allowed for video).
        val pesLength = pes.size - 6
        val lengthField = if (pesLength <= 0xFFFF) pesLength else 0
        pes[i++] = (lengthField shr 8).toByte(); pes[i++] = lengthField.toByte()
        pes[i++] = 0x80.toByte() // marker bits '10'
        pes[i++] = 0x80.toByte() // PTS only
        pes[i++] = 5 // header data length
        pes[i++] = (0x20 or ((pts shr 29).toInt() and 0x0E) or 1).toByte()
        pes[i++] = (pts shr 22).toByte()
        pes[i++] = (((pts shr 14).toInt() and 0xFE) or 1).toByte()
        pes[i++] = (pts shr 7).toByte()
        pes[i++] = (((pts shl 1).toInt() and 0xFE) or 1).toByte()
        System.arraycopy(AUD, 0, pes, i, AUD.size); i += AUD.size
        System.arraycopy(annexB, 0, pes, i, annexB.size)
        return pes
    }

    /** Writes one TS packet for the video PID and returns how many payload bytes it consumed. */
    private fun writeVideoPacket(
        out: ByteArrayOutputStream, data: ByteArray, offset: Int,
        pusi: Boolean, pcr: Long?, randomAccess: Boolean,
    ): Int {
        val remaining = data.size - offset
        val baseAf = if (pcr != null || randomAccess) 2 + (if (pcr != null) 6 else 0) else 0
        val payloadLen = minOf(remaining, PAYLOAD_SIZE - baseAf)
        val afTotal = PAYLOAD_SIZE - payloadLen // includes the length byte; 0 = no AF

        val pkt = ByteArray(PACKET_SIZE)
        pkt[0] = SYNC
        pkt[1] = ((if (pusi) 0x40 else 0) or ((PID_VIDEO shr 8) and 0x1F)).toByte()
        pkt[2] = PID_VIDEO.toByte()
        val afc = if (afTotal > 0) 0x30 else 0x10
        pkt[3] = (afc or ccVideo).toByte()
        ccVideo = (ccVideo + 1) and 0x0F

        var i = 4
        if (afTotal > 0) {
            pkt[i++] = (afTotal - 1).toByte()
            if (afTotal > 1) {
                var flags = 0
                if (randomAccess) flags = flags or 0x40
                if (pcr != null) flags = flags or 0x10
                pkt[i++] = flags.toByte()
                if (pcr != null) {
                    pkt[i++] = (pcr shr 25).toByte()
                    pkt[i++] = (pcr shr 17).toByte()
                    pkt[i++] = (pcr shr 9).toByte()
                    pkt[i++] = (pcr shr 1).toByte()
                    pkt[i++] = (((pcr and 1L).toInt() shl 7) or 0x7E).toByte()
                    pkt[i++] = 0
                }
                while (i < 4 + afTotal) pkt[i++] = 0xFF.toByte()
            }
        }
        System.arraycopy(data, offset, pkt, i, payloadLen)
        out.write(pkt)
        return payloadLen
    }

    private inline fun writePsi(out: ByteArrayOutputStream, pid: Int, section: ByteArray, nextCc: () -> Int) {
        val pkt = ByteArray(PACKET_SIZE) { 0xFF.toByte() }
        pkt[0] = SYNC
        pkt[1] = (0x40 or ((pid shr 8) and 0x1F)).toByte()
        pkt[2] = pid.toByte()
        pkt[3] = (0x10 or nextCc()).toByte()
        pkt[4] = 0 // pointer field
        System.arraycopy(section, 0, pkt, 5, section.size)
        out.write(pkt)
    }

    private fun patSection(): ByteArray = withCrc(
        byteArrayOf(
            0x00, 0xB0.toByte(), 13, // table id, section length
            0x00, 0x01, 0xC1.toByte(), 0x00, 0x00, // ts id, version/current, section numbers
            0x00, 0x01, // program number 1
            (0xE0 or (PID_PMT shr 8)).toByte(), PID_PMT.toByte(),
        )
    )

    private fun pmtSection(): ByteArray = withCrc(
        byteArrayOf(
            0x02, 0xB0.toByte(), 18,
            0x00, 0x01, 0xC1.toByte(), 0x00, 0x00,
            (0xE0 or (PID_VIDEO shr 8)).toByte(), PID_VIDEO.toByte(), // PCR PID
            0xF0.toByte(), 0x00, // program info length
            0x1B, // stream type H.264
            (0xE0 or (PID_VIDEO shr 8)).toByte(), PID_VIDEO.toByte(),
            0xF0.toByte(), 0x00, // ES info length
        )
    )

    companion object {
        const val PACKET_SIZE = 188
        private const val PAYLOAD_SIZE = 184
        private const val SYNC = 0x47.toByte()
        private const val PID_PAT = 0x0000
        private const val PID_PMT = 0x1000
        private const val PID_VIDEO = 0x0100
        private const val MASK_33 = (1L shl 33) - 1
        private const val PTS_DELAY = 9000L // 100 ms at 90 kHz
        private val AUD = byteArrayOf(0, 0, 0, 1, 0x09, 0xF0.toByte())

        private fun withCrc(section: ByteArray): ByteArray {
            val crc = crc32Mpeg(section)
            return section + byteArrayOf((crc ushr 24).toByte(), (crc ushr 16).toByte(), (crc ushr 8).toByte(), crc.toByte())
        }

        fun crc32Mpeg(data: ByteArray): Int {
            var crc = -1
            for (b in data) {
                crc = crc xor ((b.toInt() and 0xFF) shl 24)
                repeat(8) { crc = if (crc < 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1 }
            }
            return crc
        }
    }
}
