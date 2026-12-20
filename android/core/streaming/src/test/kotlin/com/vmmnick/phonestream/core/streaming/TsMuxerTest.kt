package com.vmmnick.phonestream.core.streaming

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TsMuxerTest {
    private val keyFrame = byteArrayOf(0, 0, 0, 1, 0x67, 1, 2, 3, 0, 0, 0, 1, 0x68, 4, 0, 0, 0, 1, 0x65) + ByteArray(1000) { it.toByte() }
    private val deltaFrame = byteArrayOf(0, 0, 0, 1, 0x41) + ByteArray(300) { 7 }

    private fun packets(bytes: ByteArray) = bytes.toList().chunked(TsMuxer.PACKET_SIZE).map { it.toByteArray() }
    private fun pid(p: ByteArray) = ((p[1].toInt() and 0x1F) shl 8) or (p[2].toInt() and 0xFF)

    @Test
    fun `output is whole 188-byte packets with sync bytes`() {
        val out = TsMuxer().muxFrame(keyFrame, 0, isKey = true)
        assertEquals(0, out.size % TsMuxer.PACKET_SIZE)
        packets(out).forEach { assertEquals(0x47.toByte(), it[0]) }
    }

    @Test
    fun `key frame starts with PAT and PMT, delta frame does not`() {
        val muxer = TsMuxer()
        val key = packets(muxer.muxFrame(keyFrame, 0, isKey = true))
        assertEquals(listOf(0x0000, 0x1000, 0x0100), key.take(3).map(::pid))
        val delta = packets(muxer.muxFrame(deltaFrame, 33_333, isKey = false))
        assertTrue(delta.all { pid(it) == 0x0100 })
    }

    @Test
    fun `video continuity counter increments across frames`() {
        val muxer = TsMuxer()
        val all = packets(muxer.muxFrame(keyFrame, 0, true) + muxer.muxFrame(deltaFrame, 33_333, false))
            .filter { pid(it) == 0x0100 }
        all.forEachIndexed { i, p -> assertEquals(i and 0x0F, p[3].toInt() and 0x0F) }
    }

    @Test
    fun `PES carries the PTS with a 100 ms offset`() {
        val muxer = TsMuxer()
        muxer.muxFrame(keyFrame, 1_000_000, true)
        val first = packets(muxer.muxFrame(deltaFrame, 2_000_000, false)).first()
        val afLen = first[4].toInt() and 0xFF
        val pes = first.copyOfRange(5 + afLen, first.size)
        val b = pes.copyOfRange(9, 14).map { it.toLong() and 0xFF }
        val pts = ((b[0] shr 1) and 0x07 shl 30) or (b[1] shl 22) or ((b[2] shr 1) shl 15) or (b[3] shl 7) or (b[4] shr 1)
        assertEquals(90_000L + 9_000L, pts)
    }

    @Test
    fun `small frames carry an exact PES length, large ones use unbounded length`() {
        fun pesLength(frame: ByteArray): Int {
            val first = packets(TsMuxer().muxFrame(frame, 0, isKey = false)).first()
            val afLen = first[4].toInt() and 0xFF
            val pes = first.copyOfRange(5 + afLen, first.size)
            return ((pes[4].toInt() and 0xFF) shl 8) or (pes[5].toInt() and 0xFF)
        }
        // 3 header bytes + 5 PTS bytes + 6 AUD bytes + payload
        assertEquals(3 + 5 + 6 + deltaFrame.size, pesLength(deltaFrame))
        assertEquals(0, pesLength(ByteArray(70_000)))
    }

    @Test
    fun `PMT lists H264 video and AAC audio`() {
        val pmt = packets(TsMuxer().muxFrame(keyFrame, 0, isKey = true))[1]
        val section = pmt.copyOfRange(5, pmt.size)
        val sectionLength = ((section[1].toInt() and 0x0F) shl 8) or (section[2].toInt() and 0xFF)
        val body = section.copyOfRange(0, 3 + sectionLength)
        assertEquals(0x1B, body[12].toInt() and 0xFF)
        assertEquals(0x0F, body[17].toInt() and 0xFF)
        assertEquals(0x0101, ((body[18].toInt() and 0x1F) shl 8) or (body[19].toInt() and 0xFF))
        val crc = TsMuxer.crc32Mpeg(body.copyOfRange(0, body.size - 4))
        val stored = body.takeLast(4).fold(0) { acc, b -> (acc shl 8) or (b.toInt() and 0xFF) }
        assertEquals(crc, stored)
    }

    @Test
    fun `audio frames go to their own PID with an exact-length audio PES`() {
        val muxer = TsMuxer()
        muxer.muxFrame(keyFrame, 1_000_000, true)
        val adts = ByteArray(300) { 1 }
        val audio = packets(muxer.muxAudio(adts, 1_000_000) + muxer.muxAudio(adts, 1_021_333))
        assertTrue(audio.all { pid(it) == 0x0101 })
        audio.forEachIndexed { i, p -> assertEquals(i and 0x0F, p[3].toInt() and 0x0F) }
        val first = audio.first()
        val afLen = if (first[3].toInt() and 0x20 != 0) 1 + (first[4].toInt() and 0xFF) else 0
        val pes = first.copyOfRange(4 + afLen, first.size)
        assertEquals(0xC0, pes[3].toInt() and 0xFF)
        assertEquals(3 + 5 + adts.size, ((pes[4].toInt() and 0xFF) shl 8) or (pes[5].toInt() and 0xFF))
    }

    @Test
    fun `CRC32 MPEG-2 matches reference value`() {
        // Standard PAT for program 1 -> PMT PID 0x1000 has CRC 0x2AB104B2.
        val pat = byteArrayOf(0x00, 0xB0.toByte(), 0x0D, 0x00, 0x01, 0xC1.toByte(), 0x00, 0x00, 0x00, 0x01, 0xF0.toByte(), 0x00)
        assertEquals(0x2AB104B2, TsMuxer.crc32Mpeg(pat))
    }
}
