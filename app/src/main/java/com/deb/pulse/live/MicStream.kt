package com.deb.pulse.live

import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor

/**
 * Mic in for the Gemini Live voice loop (Phase 2): 16 kHz mono PCM16, ~40 ms chunks sent as
 * `LiveProtocol.audioInput`. Docs' Best practices: send small chunks (20-100 ms), don't buffer.
 *
 * Uses `VOICE_COMMUNICATION` and, when the device offers them, attaches [AcousticEchoCanceler] and
 * [NoiseSuppressor] to the record session. Echo cancelling is essential because [SpeakerStream] plays
 * Pulse's voice at the same time — without it the model hears itself and replies to itself (echo loop).
 * Requires `RECORD_AUDIO` (asked at runtime the first time Live opens).
 */
class MicStream(private val onChunk: (ByteArray) -> Unit) {

    private val rate = 16_000
    /** 40 ms of mono PCM16 = 16000 * 2 bytes/s * 0.04 s = 1280 bytes. */
    private val chunkBytes = rate * 2 * 40 / 1000
    private val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        .coerceAtLeast(chunkBytes)

    private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null
    private var thread: Thread? = null

    @Volatile private var running = false
    @Volatile private var muted = false

    fun start() {
        if (running) return
        val rec = AudioRecord.Builder()
            .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .build()
            )
            .setBufferSizeInBytes(minBuf * 2)
            .build()
        val sid = rec.audioSessionId
        aec = if (AcousticEchoCanceler.isAvailable()) runCatching {
            AcousticEchoCanceler.create(sid)?.apply { setEnabled(true) }
        }.getOrNull() else null
        ns = if (NoiseSuppressor.isAvailable()) runCatching {
            NoiseSuppressor.create(sid)?.apply { setEnabled(true) }
        }.getOrNull() else null
        record = rec
        rec.startRecording()
        running = true
        thread = Thread({ loop(rec) }, "pulse-live-mic").apply { start() }
    }

    private fun loop(rec: AudioRecord) {
        val buf = ByteArray(chunkBytes)
        while (running) {
            val n = rec.read(buf, 0, buf.size)
            // Keep draining while muted so the capture buffer never overflows; just stop sending.
            if (n > 0 && !muted) onChunk(buf.copyOf(n))
        }
    }

    fun setMuted(v: Boolean) { muted = v }

    fun stop() {
        running = false
        thread?.join(250)
        thread = null
        runCatching { aec?.release(); ns?.release() }
        aec = null; ns = null
        runCatching { record?.stop(); record?.release() }
        record = null
    }
}
