package com.vmmnick.phonestream.core.streaming

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Manual check, skipped unless PS_H264, PS_AAC and PS_TS_OUT are set: muxes an Annex-B H.264 file
 * (30 fps) and an ADTS AAC file (48 kHz) into one TS file for ffprobe / the OBS plugin harness.
 */
class MuxFileCheck {
    @Test
    fun muxFiles() {
        val h264 = System.getenv("PS_H264"); val aac = System.getenv("PS_AAC"); val out = System.getenv("PS_TS_OUT")
        assumeTrue(h264 != null && aac != null && out != null)
        val video = splitAccessUnits(File(h264!!).readBytes())
        val audio = splitAdts(File(aac!!).readBytes())
        val muxer = TsMuxer()
        val base = 5_000_000_000L
        File(out!!).outputStream().use { o ->
            var v = 0; var a = 0
            while (v < video.size || a < audio.size) {
                val vPts = base + v * 1_000_000L / 30
                val aPts = base + a * 1024L * 1_000_000L / 48_000
                if (a >= audio.size || (v < video.size && vPts <= aPts)) {
                    val au = video[v++]
                    o.write(muxer.muxFrame(au, vPts, isKey = au.containsNal(5)))
                } else {
                    o.write(muxer.muxAudio(audio[a++], aPts))
                }
            }
        }
    }

    private fun ByteArray.containsNal(type: Int): Boolean =
        (0 until size - 3).any { this[it] == 0.toByte() && this[it + 1] == 0.toByte() && this[it + 2] == 1.toByte() && (this[it + 3].toInt() and 0x1F) == type }

    /** Splits at each start code that begins a slice (or SPS), keeping SPS/PPS with the following key frame. */
    private fun splitAccessUnits(data: ByteArray): List<ByteArray> {
        val starts = (0 until data.size - 3).filter { data[it] == 0.toByte() && data[it + 1] == 0.toByte() && data[it + 2] == 1.toByte() }
        val auStarts = mutableListOf<Int>()
        var prevWasSlice = true
        for (s in starts) {
            val type = data[s + 3].toInt() and 0x1F
            val begin = if (s > 0 && data[s - 1] == 0.toByte()) s - 1 else s
            if ((type == 7 || type == 1 || type == 5 || type == 9) && prevWasSlice) auStarts.add(begin)
            prevWasSlice = type == 1 || type == 5
            if (type == 9) prevWasSlice = false
        }
        return auStarts.mapIndexed { i, b -> data.copyOfRange(b, if (i + 1 < auStarts.size) auStarts[i + 1] else data.size) }
    }

    private fun splitAdts(data: ByteArray): List<ByteArray> {
        val frames = mutableListOf<ByteArray>()
        var i = 0
        while (i + 7 <= data.size) {
            val len = ((data[i + 3].toInt() and 0x03) shl 11) or ((data[i + 4].toInt() and 0xFF) shl 3) or ((data[i + 5].toInt() and 0xE0) ushr 5)
            frames.add(data.copyOfRange(i, i + len)); i += len
        }
        return frames
    }
}
