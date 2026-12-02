package com.deb.pulse.med

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process

/**
 * Streams a [MedMixer] to one AudioTrack on its own audio thread (voice + ambience + bowls in one stream, so there
 * are no gaps between clips). The foreground media service, focus handling and lock-screen controls are wave 2
 * (med-ui); this class only plays, pauses, seeks and reports position. [onEnd] runs on the audio thread.
 */
class MedPlayer(private val mixer: MedMixer, private val onEnd: () -> Unit = {}) {
    private val sr = mixer.sr
    private val bufFrames = 2048
    @Volatile private var running = false
    private var thread: Thread? = null
    private val track: AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(sr).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT), bufFrames * 4) * 2)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()

    val positionMs: Long get() = mixer.positionMs
    val playing: Boolean get() = running

    fun play() {
        if (running) return
        running = true
        track.play()
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val buf = ShortArray(bufFrames * 2)
            while (running) {
                val n = mixer.render(buf, bufFrames)
                if (n <= 0) { running = false; runCatching { track.stop() }; onEnd(); break }
                track.write(buf, 0, n * 2)
            }
        }, "pulse-med-audio").apply { start() }
    }

    fun pause() {
        running = false
        thread?.join(500); thread = null
        runCatching { track.pause(); track.flush() }
    }

    fun seek(ms: Long) { val was = running; if (was) pause(); mixer.seek(ms); if (was) play() }

    fun setGains(voice: Double? = null, ambience: Double? = null, chimes: Double? = null) {
        voice?.let { mixer.voiceGain = it.coerceIn(0.0, 1.5) }
        ambience?.let { mixer.ambienceGain = it.coerceIn(0.0, 1.0) }
        chimes?.let { mixer.chimeGain = it.coerceIn(0.0, 1.0) }
    }

    fun release() { pause(); runCatching { track.release() } }

    companion object { const val SAMPLE_RATE = 48_000 }
}
