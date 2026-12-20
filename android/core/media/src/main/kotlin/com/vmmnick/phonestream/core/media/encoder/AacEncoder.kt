package com.vmmnick.phonestream.core.media.encoder

import android.Manifest
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.util.Log
import androidx.annotation.RequiresPermission

/**
 * Records the microphone and encodes it to AAC-LC. Emits one ADTS frame (header included)
 * at a time, timestamped on the [System.nanoTime] clock in microseconds, the same clock the
 * video frames are converted to, so OBS can keep picture and sound in sync.
 */
internal class AacEncoder(
    private val onFrame: (adts: ByteArray, ptsUs: Long) -> Unit,
) {
    private var record: AudioRecord? = null
    private var codec: MediaCodec? = null
    private var feedThread: Thread? = null
    private var drainThread: Thread? = null
    @Volatile private var running = false

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun start() {
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_MASK, AudioFormat.ENCODING_PCM_16BIT)
        val bufSize = maxOf(minBuf, CHUNK_BYTES * 4)
        val r = openRecord(MediaRecorder.AudioSource.CAMCORDER, bufSize)
            ?: openRecord(MediaRecorder.AudioSource.MIC, bufSize)
            ?: throw IllegalStateException("Microphone unavailable")

        val format = MediaFormat.createAudioFormat(MIME, SAMPLE_RATE, CHANNELS).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_BYTES)
        }
        val c = MediaCodec.createEncoderByType(MIME)
        try {
            c.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            r.startRecording()
        } catch (e: Exception) {
            c.release()
            r.release()
            throw e
        }
        record = r
        codec = c
        running = true
        feedThread = Thread({ feedLoop(r, c) }, "AacEncoder-feed").also { it.start() }
        drainThread = Thread({ drainLoop(c) }, "AacEncoder-drain").also { it.start() }
    }

    fun stop() {
        running = false
        try { record?.stop() } catch (_: Exception) {} // unblocks read()
        feedThread?.join(1000)
        drainThread?.join(1000)
        feedThread = null
        drainThread = null
        codec?.let {
            try { it.stop() } catch (_: Exception) {}
            it.release()
        }
        codec = null
        record?.release()
        record = null
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun openRecord(source: Int, bufSize: Int): AudioRecord? = try {
        AudioRecord(source, SAMPLE_RATE, CHANNEL_MASK, AudioFormat.ENCODING_PCM_16BIT, bufSize)
            .takeIf { it.state == AudioRecord.STATE_INITIALIZED }
            .also { if (it == null) Log.w(TAG, "AudioRecord source $source not initialized") }
    } catch (e: Exception) {
        Log.w(TAG, "AudioRecord source $source failed", e)
        null
    }

    private fun feedLoop(r: AudioRecord, c: MediaCodec) {
        val pcm = ByteArray(CHUNK_BYTES)
        val ts = AudioTimestamp()
        var framesRead = 0L
        var frame0Ns = -1L // System.nanoTime() of the first recorded sample
        var chunks = 0
        while (running) {
            var filled = 0
            while (filled < pcm.size && running) {
                val n = r.read(pcm, filled, pcm.size - filled)
                if (n <= 0) break
                filled += n
            }
            if (!running || filled < pcm.size) break

            // Anchor sample positions to the system clock, and re-anchor every few seconds so the
            // microphone's clock can't drift away from the camera's over a long stream.
            if (frame0Ns < 0 || ++chunks % REANCHOR_CHUNKS == 0) {
                val anchored = r.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS
                frame0Ns = if (anchored) {
                    ts.nanoTime - ts.framePosition * 1_000_000_000L / SAMPLE_RATE
                } else if (frame0Ns < 0) {
                    System.nanoTime() - (framesRead + CHUNK_FRAMES) * 1_000_000_000L / SAMPLE_RATE
                } else {
                    frame0Ns
                }
            }
            val ptsUs = (frame0Ns + framesRead * 1_000_000_000L / SAMPLE_RATE) / 1000
            framesRead += CHUNK_FRAMES

            val index = try { c.dequeueInputBuffer(20_000) } catch (_: IllegalStateException) { break }
            if (index < 0) continue // encoder busy: drop this chunk rather than add delay
            val buf = c.getInputBuffer(index) ?: continue
            buf.clear()
            buf.put(pcm, 0, filled)
            try { c.queueInputBuffer(index, 0, filled, ptsUs, 0) } catch (_: IllegalStateException) { break }
        }
    }

    private fun drainLoop(c: MediaCodec) {
        val info = MediaCodec.BufferInfo()
        while (running) {
            val index = try { c.dequeueOutputBuffer(info, 10_000) } catch (_: IllegalStateException) { break }
            if (index < 0) continue
            val buf = c.getOutputBuffer(index)
            if (buf != null && info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val frame = ByteArray(ADTS_HEADER + info.size)
                writeAdtsHeader(frame, frame.size)
                buf.position(info.offset)
                buf.get(frame, ADTS_HEADER, info.size)
                try { onFrame(frame, info.presentationTimeUs) } catch (e: Exception) { Log.e(TAG, "onFrame", e) }
            }
            c.releaseOutputBuffer(index, false)
        }
    }

    companion object {
        private const val TAG = "AacEncoder"
        private const val MIME = MediaFormat.MIMETYPE_AUDIO_AAC
        const val SAMPLE_RATE = 48_000
        const val CHANNELS = 1
        private const val CHANNEL_MASK = AudioFormat.CHANNEL_IN_MONO
        private const val BITRATE = 128_000
        private const val CHUNK_FRAMES = 1024 // one AAC frame of samples
        private const val CHUNK_BYTES = CHUNK_FRAMES * CHANNELS * 2
        private const val REANCHOR_CHUNKS = 250 // ~5 s
        private const val ADTS_HEADER = 7
        private const val SAMPLE_RATE_INDEX = 3 // 48 kHz

        /** Fills the 7-byte ADTS header (AAC-LC, no CRC) for a frame of [frameLength] bytes, header included. */
        fun writeAdtsHeader(out: ByteArray, frameLength: Int) {
            val profile = 1 // AAC LC (object type 2) minus 1
            out[0] = 0xFF.toByte()
            out[1] = 0xF1.toByte() // MPEG-4, layer 0, no CRC
            out[2] = ((profile shl 6) or (SAMPLE_RATE_INDEX shl 2) or (CHANNELS shr 2)).toByte()
            out[3] = (((CHANNELS and 3) shl 6) or (frameLength shr 11)).toByte()
            out[4] = (frameLength shr 3).toByte()
            out[5] = (((frameLength and 7) shl 5) or 0x1F).toByte()
            out[6] = 0xFC.toByte()
        }
    }
}
