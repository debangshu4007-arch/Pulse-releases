package com.deb.pulse.live

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Pure audio-device selection rules for Pulse Live voice playback: prefer any connected headset / earbud,
 * otherwise route to the phone's loudspeaker instead of the earpiece.
 */
object LiveAudioRouting {
    @SuppressLint("InlinedApi")
    val EXTERNAL_OUTPUT_TYPES: Set<Int> = setOf(
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_HEARING_AID,
    )

    fun pickCommunicationDeviceType(availableTypes: List<Int>): Int? =
        availableTypes.firstOrNull { it in EXTERNAL_OUTPUT_TYPES }
            ?: AudioDeviceInfo.TYPE_BUILTIN_SPEAKER.takeIf { it in availableTypes }

    fun shouldEnableSpeakerphone(outputTypes: List<Int>): Boolean =
        outputTypes.none { it in EXTERNAL_OUTPUT_TYPES || it == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
}

/**
 * Speaker out for the Gemini Live voice loop (Phase 2): 24 kHz mono PCM16 [AudioTrack] in streaming
 * mode with voice-communication attributes (so the platform's echo canceller lines up with [MicStream]).
 *
 * When [context] is provided, [start] puts [AudioManager] in `MODE_IN_COMMUNICATION` and routes voice
 * to the built-in loudspeaker (unless a headset / Bluetooth earpiece is connected), restoring the
 * previous audio state in [stop].
 *
 * A small bounded jitter buffer keeps writes ordered and off the main thread. [flush] is the barge-in
 * handler: on the server's `interrupted` signal it discards BOTH the app-side queue and the bytes already
 * written to (but not yet played by) the AudioTrack, so Pulse stops mid-sentence within ~300 ms
 * (docs' Best practices: "immediately discard your client-side audio buffer").
 *
 * Replaces the Phase 1 devtools `AudioTrack` stub — there is only one playback implementation.
 */
class SpeakerStream(private val context: Context? = null) {

    private data class Chunk(val gen: Long, val pcm: ByteArray)

    private val rate = LiveProtocol.AUDIO_OUT_RATE_HZ
    private val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        .coerceAtLeast(4096)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val flushGen = java.util.concurrent.atomic.AtomicLong(0L)
    /** Unbounded jitter buffer so burst audio chunks from Gemini Live never get dropped; [flush] drains it on barge-in. */
    private val queue = Channel<Chunk>(capacity = Channel.UNLIMITED)
    @Volatile private var track: AudioTrack? = null

    private fun buildTrack(): AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
        .setAudioFormat(
            AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .build()
        )
        .setBufferSizeInBytes(minBuf * 2)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()

    private val audioManager: AudioManager? = context?.applicationContext?.getSystemService(AudioManager::class.java)
    private var focusRequest: AudioFocusRequest? = null
    private var savedMode: Int? = null
    private var savedSpeakerphone: Boolean? = null

    @Volatile private var running = false

    private fun ensurePlayingTrack(): AudioTrack? {
        val current = track
        if (current != null && current.state == AudioTrack.STATE_INITIALIZED) {
            if (current.playState != AudioTrack.PLAYSTATE_PLAYING) {
                runCatching { current.play() }
            }
            return current
        }
        runCatching { current?.stop(); current?.release() }
        return runCatching {
            buildTrack().apply {
                setVolume(AudioTrack.getMaxVolume())
                play()
            }
        }.getOrNull()?.also { track = it }
    }

    fun start() {
        if (running) return
        running = true
        setupAudioRouting()
        ensurePlayingTrack()
        scope.launch {
            for (chunk in queue) {
                if (!running) break
                if (chunk.gen != flushGen.get()) continue
                val t = ensurePlayingTrack() ?: continue
                val written = runCatching { t.write(chunk.pcm, 0, chunk.pcm.size, AudioTrack.WRITE_BLOCKING) }.getOrDefault(-1)
                if (written < 0 && running && chunk.gen == flushGen.get()) {
                    // Recover silently if Android/HyperOS paused or invalidated the AudioTrack mid-session.
                    runCatching { t.stop(); t.release() }
                    track = null
                    ensurePlayingTrack()?.let { recovered ->
                        runCatching { recovered.write(chunk.pcm, 0, chunk.pcm.size, AudioTrack.WRITE_BLOCKING) }
                    }
                }
            }
        }
    }

    private fun setupAudioRouting() {
        val am = audioManager ?: return
        runCatching {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            am.requestAudioFocus(req)
            focusRequest = req
        }
        runCatching {
            savedMode = am.mode
            am.mode = AudioManager.MODE_IN_COMMUNICATION
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val devices = am.availableCommunicationDevices
                val targetType = LiveAudioRouting.pickCommunicationDeviceType(devices.map { it.type })
                val target = targetType?.let { t -> devices.firstOrNull { it.type == t } }
                if (target != null) am.setCommunicationDevice(target)
            }
        } else {
            runCatching {
                @Suppress("DEPRECATION")
                savedSpeakerphone = am.isSpeakerphoneOn
                val outTypes = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type }
                if (LiveAudioRouting.shouldEnableSpeakerphone(outTypes)) {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = true
                }
            }
        }
    }

    private fun restoreAudioRouting() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { am.clearCommunicationDevice() }
        } else {
            savedSpeakerphone?.let { prev ->
                runCatching {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = prev
                }
            }
            savedSpeakerphone = null
        }
        savedMode?.let { prev ->
            runCatching { am.mode = prev }
        }
        savedMode = null
        focusRequest?.let { req ->
            runCatching { am.abandonAudioFocusRequest(req) }
        }
        focusRequest = null
    }

    fun enqueue(pcm: ByteArray) {
        if (pcm.isNotEmpty()) queue.trySend(Chunk(flushGen.get(), pcm))
    }

    /** Barge-in: clear queued + pending audio at once so Pulse stops talking immediately. */
    fun flush() {
        flushGen.incrementAndGet()
        while (queue.tryReceive().isSuccess) { /* drain */ }
        track?.let { t ->
            runCatching {
                t.pause()
                t.flush()
                if (running) t.play()
            }
        }
    }

    fun stop() {
        running = false
        flushGen.incrementAndGet()
        queue.close()
        runCatching { track?.stop(); track?.release() }
        track = null
        restoreAudioRouting()
        scope.cancel()
    }
}
