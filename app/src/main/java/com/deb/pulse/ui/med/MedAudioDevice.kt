package com.deb.pulse.ui.med

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.deb.pulse.med.AmbienceAssets
import com.deb.pulse.med.AmbienceBank
import com.deb.pulse.med.AmbienceDecoder
import com.deb.pulse.med.LocalVoice
import com.deb.pulse.med.LoopPcm
import com.deb.pulse.med.TtsRequests
import java.io.File
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.max

/*
 * v1.0.1 Android pieces of the meditation audio: the phone's own TextToSpeech as the fallback narrator, and the
 * MediaCodec decoder for the recorded ambience. Both feed Pulse's single mixer stream (24 kHz mono voice PCM / loop PCM).
 */

/**
 * Android TextToSpeech as a [LocalVoice]: synthesizeToFile → WAV → 24 kHz mono PCM (TtsRequests.decodePcm resamples),
 * trimmed and levelled. Slow rate and slightly low pitch to sit near the online narrator. Prefers an installed,
 * offline voice in the phone's language (English if none). Initialises in the background; [synth] waits up to 5 s.
 */
class DeviceVoice(ctx: Context) : LocalVoice {
    private val app = ctx.applicationContext
    private val ready = CountDownLatch(1)
    @Volatile private var ok = false
    private val waits = ConcurrentHashMap<String, CountDownLatch>()
    private val dir = File(app.cacheDir, "med/devtts").apply { mkdirs() }
    @Volatile var label: String? = null; private set

    private val tts: TextToSpeech = TextToSpeech(app) { status ->
        ok = status == TextToSpeech.SUCCESS
        if (ok) runCatching { configure() }.onFailure { Log.w(TAG, "device tts setup", it) }
        ready.countDown()
    }

    private fun configure() {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onDone(id: String?) { id?.let { waits.remove(it)?.countDown() } }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { id?.let { waits.remove(it)?.countDown() } }
            override fun onError(id: String?, errorCode: Int) { id?.let { waits.remove(it)?.countDown() } }
        })
        val lang = Locale.getDefault().language
        val voices = runCatching { tts.voices }.getOrNull().orEmpty().filter { v ->
            !v.isNetworkConnectionRequired && TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in v.features.orEmpty()
        }
        val pick = voices.filter { it.locale.language == lang }.ifEmpty { voices.filter { it.locale.language == "en" } }
            .maxWithOrNull(compareBy({ it.quality }, { -it.latency }))
        if (pick != null) { tts.voice = pick; label = pick.name }
        else runCatching { tts.language = Locale.getDefault() }
        tts.setSpeechRate(0.82f)
        tts.setPitch(0.94f)
    }

    override fun synth(text: String): ShortArray? {
        if (!ready.await(5, TimeUnit.SECONDS) || !ok) return null
        val id = UUID.randomUUID().toString()
        val f = File(dir, "$id.wav")
        val latch = CountDownLatch(1).also { waits[id] = it }
        return try {
            val r = tts.synthesizeToFile(text, Bundle(), f, id)
            if (r != TextToSpeech.SUCCESS) return null
            if (!latch.await(20, TimeUnit.SECONDS) || !f.isFile) return null
            val pcm = TtsRequests.decodePcm(f.readBytes()) ?: return null
            level(TtsRequests.tidy(pcm))
        } catch (e: Exception) { Log.w(TAG, "device tts", e); null } finally { waits.remove(id); f.delete() }
    }

    /** Peak-normalise to about -4 dBFS so the phone voice sits at the same loudness as the online one. */
    private fun level(x: ShortArray): ShortArray {
        if (x.isEmpty()) return x
        var peak = 1; for (s in x) peak = max(peak, abs(s.toInt()))
        val g = 21_000.0 / peak
        return ShortArray(x.size) { (x[it] * g).toInt().coerceIn(-32768, 32767).toShort() }
    }

    fun shutdown() { runCatching { tts.stop(); tts.shutdown() } }

    companion object { private const val TAG = "PulseMed" }
}

/** The process-wide recorded-ambience bank, decoded from assets/med/amb with MediaCodec. */
object MedAmbience {
    val bank = AmbienceBank()

    fun decoder(ctx: Context): AmbienceDecoder {
        val app = ctx.applicationContext
        return AmbienceDecoder { name -> decodeAsset(app, name) }
    }

    /** Blocking: decode what [names] need (call on Dispatchers.IO). */
    fun load(ctx: Context, names: Collection<String>) {
        val t0 = System.currentTimeMillis()
        bank.load(names, decoder(ctx))
        Log.d("PulseMed", "ambience loaded ${names.filter { bank.has(it) }} failed ${bank.failed} in ${System.currentTimeMillis() - t0} ms")
    }

    fun decodeAsset(ctx: Context, name: String): LoopPcm? {
        val path = "${AmbienceAssets.DIR}/$name"
        val ex = MediaExtractor()
        try {
            try {
                ctx.assets.openFd(path).use { afd -> ex.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length) }
            } catch (e: java.io.FileNotFoundException) {
                // Asset stored compressed (openFd needs it uncompressed): copy it out once.
                val f = File(ctx.cacheDir, "med/amb_$name")
                if (!f.isFile) { f.parentFile?.mkdirs(); ctx.assets.open(path).use { i -> f.outputStream().use { i.copyTo(it) } } }
                ex.setDataSource(f.path)
            }
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return null
            ex.selectTrack(track)
            val fmt = ex.getTrackFormat(track)
            var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var float = false
            val est = if (fmt.containsKey(MediaFormat.KEY_DURATION)) (fmt.getLong(MediaFormat.KEY_DURATION) / 1_000_000.0 * rate * ch).toInt() + rate else rate * ch * 60
            var out = ShortArray(est.coerceIn(rate, 12_000_000)); var n = 0
            val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            try {
                codec.configure(fmt, null, null, 0); codec.start()
                val info = MediaCodec.BufferInfo()
                var inDone = false; var outDone = false
                while (!outDone) {
                    if (!inDone) {
                        val ii = codec.dequeueInputBuffer(10_000)
                        if (ii >= 0) {
                            val buf = codec.getInputBuffer(ii)!!
                            val sz = ex.readSampleData(buf, 0)
                            if (sz < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true }
                            else { codec.queueInputBuffer(ii, 0, sz, ex.sampleTime, 0); ex.advance() }
                        }
                    }
                    val oi = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = codec.outputFormat
                            rate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            float = of.containsKey(MediaFormat.KEY_PCM_ENCODING) && of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                        }
                        oi >= 0 -> {
                            val b = codec.getOutputBuffer(oi)!!.order(ByteOrder.nativeOrder())
                            b.position(info.offset); b.limit(info.offset + info.size)
                            val count = if (float) info.size / 4 else info.size / 2
                            if (n + count > out.size) out = out.copyOf(max(out.size * 3 / 2, n + count))
                            if (float) { val fb = b.asFloatBuffer(); for (k in 0 until count) out[n + k] = (fb.get(k) * 32767f).toInt().coerceIn(-32768, 32767).toShort() }
                            else b.asShortBuffer().get(out, n, count)
                            n += count
                            codec.releaseOutputBuffer(oi, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                        }
                    }
                }
            } finally { runCatching { codec.stop() }; runCatching { codec.release() } }
            if (ch !in 1..2 || n < rate) return null
            return LoopPcm(out.copyOf(n - n % ch), ch, rate)
        } finally { ex.release() }
    }
}
