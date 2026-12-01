package com.castv.app.mirror

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi

/**
 * Captures what other apps are playing (Android 10+, AudioPlaybackCapture) and emits
 * 40 ms PCM packets:  [0x02][channels:u8][sampleRate:u32 LE][int16 LE interleaved samples].
 * The same packet format is produced by the iOS broadcast extension.
 *
 * Apps that opt out of capture (e.g. some DRM streaming apps) will be silent.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class AudioCapturer(
    private val projection: MediaProjection,
    private val onPacket: (ByteArray) -> Unit,
) {
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    @SuppressLint("MissingPermission") // caller checks RECORD_AUDIO
    fun start(): Boolean = try {
        val config = AudioPlaybackCaptureConfiguration.Builder(projection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()
        val format = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(SAMPLE_RATE)
            .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
            .build()
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord.Builder()
            .setAudioFormat(format)
            .setBufferSizeInBytes(maxOf(minBuf, CHUNK_BYTES) * 4)
            .setAudioPlaybackCaptureConfig(config)
            .build()
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            r.release()
            false
        } else {
            r.startRecording()
            record = r
            running = true
            thread = Thread(::loop, "castv-audio").apply { start() }
            true
        }
    } catch (e: Exception) {
        Log.w(TAG, "Audio capture unavailable", e)
        false
    }

    private fun loop() {
        val buf = ByteArray(CHUNK_BYTES)
        while (running) {
            val r = record ?: break
            val n = r.read(buf, 0, buf.size)
            if (n < 0) break
            if (n == 0) continue
            val pkt = ByteArray(HEADER + n)
            pkt[0] = AUDIO_PACKET
            pkt[1] = CHANNELS.toByte()
            pkt[2] = (SAMPLE_RATE and 0xFF).toByte()
            pkt[3] = ((SAMPLE_RATE shr 8) and 0xFF).toByte()
            pkt[4] = ((SAMPLE_RATE shr 16) and 0xFF).toByte()
            pkt[5] = ((SAMPLE_RATE shr 24) and 0xFF).toByte()
            System.arraycopy(buf, 0, pkt, HEADER, n)
            onPacket(pkt)
        }
    }

    fun stop() {
        running = false
        runCatching { record?.stop() }
        runCatching { thread?.join(500) }
        runCatching { record?.release() }
        record = null
        thread = null
    }

    companion object {
        private const val TAG = "AudioCapturer"
        const val AUDIO_PACKET: Byte = 2
        private const val SAMPLE_RATE = 48_000
        private const val CHANNELS = 2
        private const val HEADER = 6
        private const val CHUNK_BYTES = SAMPLE_RATE / 25 * CHANNELS * 2 // 40 ms
    }
}
