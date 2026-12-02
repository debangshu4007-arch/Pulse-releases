package com.deb.pulse.med

import com.deb.pulse.coach.Coach
import com.deb.pulse.coach.CoachProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Online AI voice for meditation (PLAN item 5). Three providers reachable with keys Pulse already stores for the coach
 * (see roadmap/wave1/med-research.md §2): Google AI Studio Gemini TTS (native generateContent), OpenRouter
 * /audio/speech, OpenAI /audio/speech. Every provider is asked for 24 kHz mono 16-bit PCM, so clips drop straight into
 * Pulse's own mixer (one AudioTrack stream for voice + ambience = gapless by construction). Only the line text and a
 * short style string are sent, never health data.
 */

/** A TTS-capable provider and the coach key it uses. */
enum class TtsProvider(val id: String, val label: String, val coach: CoachProvider, val defaultModel: String, val models: List<String>) {
    GEMINI("gemini", "Google AI Studio", CoachProvider.GEMINI, "gemini-3.8-flash-lite-tts", listOf("gemini-3.8-flash-lite-tts", "gemini-3.8-flash-tts")),
    OPENROUTER("openrouter", "OpenRouter", CoachProvider.OPENROUTER, "google/gemini-3.8-flash-lite-tts", listOf("google/gemini-3.8-flash-lite-tts", "google/gemini-3.8-flash-tts")),
    /** gpt-4o-mini-tts shuts down 2027-01-06 (OpenAI deprecations); kept as the third choice until then. */
    OPENAI("openai", "OpenAI", CoachProvider.OPENAI, "gpt-4o-mini-tts", listOf("gpt-4o-mini-tts"));

    val geminiVoices: Boolean get() = this == GEMINI || defaultModel.contains("gemini")

    companion object {
        /** Preference order: cheapest with the best style control first. */
        val ORDER = listOf(GEMINI, OPENROUTER, OPENAI)
        fun of(id: String?): TtsProvider? = entries.firstOrNull { it.id == id?.trim()?.lowercase() }
        fun forCoach(p: CoachProvider): TtsProvider? = entries.firstOrNull { it.coach == p }
        const val SAMPLE_RATE = 24_000
    }
}

/** Who speaks: provider, model, voice name, and a short constant style (Gemini speech_metadata.style / OpenAI instructions). */
data class TtsVoice(val provider: TtsProvider, val model: String, val voice: String, val style: String) {
    /** Cache identity: a new voice / style / model never reuses another's audio. */
    val id: String get() = "${provider.id}|$model|$voice|$style"
}

object TtsVoices {
    /**
     * One narrator per provider and mode family (consistency is the product). v1.0.1 (Deb: "not as calming as
     * expected"): the calming modes use Gemini's "Soft" prebuilt (Achernar), only Focus / Box keep the clearer "Warm"
     * one (Sulafat). OpenAI: sage (soft) for the calming modes, marin for Focus / Box.
     */
    fun voiceName(p: TtsProvider, mode: MedMode): String {
        val clear = mode == MedMode.FOCUS || mode == MedMode.BOX
        return if (p.geminiVoices) { if (clear) "Sulafat" else "Achernar" } else { if (clear) "marin" else "sage" }
    }

    /** Gemini voices offered in settings (wave 2): calm-leaning prebuilts. */
    val GEMINI_CALM = listOf("Sulafat", "Achernar", "Vindemiatrix", "Enceladus", "Despina", "Algieba", "Schedar", "Umbriel", "Achird")
    val OPENAI_CALM = listOf("marin", "cedar", "sage", "shimmer", "coral", "ballad")

    /**
     * Short constant delivery style (Gemini speech_metadata.style / OpenAI instructions). v1.0.1: softer and slower
     * across the board, with room between phrases. The session always uses this string, not the coach's per-script
     * voice_style, so the narrator sounds the same every day (and breath-word clips are reused across sessions).
     */
    fun defaultStyle(mode: MedMode): String = when (mode) {
        MedMode.SLEEP -> "whispery, very soft and slow, low, drowsy, long pauses"
        MedMode.FOCUS -> "calm, soft, steady, slow, unhurried"
        MedMode.RECOVERY -> "soft, warm, very slow, soothing, relaxed pauses"
        MedMode.BOX -> "calm, soft, even, slow"
        MedMode.BODY_SCAN -> "soft, slow, warm, hushed, relaxed pauses"
        MedMode.CALM, MedMode.OPEN -> "soft, warm, very slow, soothing, relaxed pauses"
    }

    /**
     * The voice to use: [preferred] provider if its key exists, else the first in [TtsProvider.ORDER] with a key.
     * [hasKey] answers for a coach provider. Null = no TTS-capable key (sessions run text + chimes).
     */
    fun pick(hasKey: (CoachProvider) -> Boolean, mode: MedMode, style: String = defaultStyle(mode),
             preferred: TtsProvider? = null, model: String? = null, voice: String? = null): TtsVoice? {
        val p = (listOfNotNull(preferred) + TtsProvider.ORDER).firstOrNull { hasKey(it.coach) } ?: return null
        val m = model?.takeIf { it.isNotBlank() && p == preferred } ?: p.defaultModel
        return TtsVoice(p, m, voice?.takeIf { it.isNotBlank() && p == preferred } ?: voiceName(p, mode), style.take(80))
    }
}

/** Binary HTTP seam (fake in tests, HttpURLConnection on the phone). */
interface TtsHttp {
    data class Resp(val code: Int, val bytes: ByteArray?, val contentType: String? = null, val error: String? = null, val retryAfterMs: Long? = null)
    fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): Resp
}

class UrlTtsHttp : TtsHttp {
    override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): TtsHttp.Resp = try {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"; doOutput = true; connectTimeout = timeoutMs; readTimeout = timeoutMs
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        c.outputStream.use { it.write(body.toByteArray()) }
        val code = c.responseCode
        val bytes = if (code in 200..299) c.inputStream.use { it.readBytes() } else runCatching { c.errorStream?.use { it.readBytes() } }.getOrNull()
        val ra = c.getHeaderField("retry-after")?.trim()?.toLongOrNull()?.times(1000)
        val ct = c.contentType
        c.disconnect()
        TtsHttp.Resp(code, bytes, ct, retryAfterMs = ra)
    } catch (e: SocketTimeoutException) { TtsHttp.Resp(-2, null, error = "timeout") } catch (e: Exception) { TtsHttp.Resp(-1, null, error = e.javaClass.simpleName) }
}

/** Request shapes and response decoding (pure). */
object TtsRequests {
    const val GEMINI_BASE = "https://generativelanguage.googleapis.com/v1beta/models/"
    const val OPENROUTER_URL = "https://openrouter.ai/api/v1/audio/speech"
    const val OPENAI_URL = "https://api.openai.com/v1/audio/speech"
    const val OPENAI_MAX_CHARS = 4096

    data class Req(val url: String, val headers: Map<String, String>, val body: String)

    fun build(v: TtsVoice, key: String, text: String, userAgent: String = Coach.userAgent(), pcmFormat: Boolean = true): Req = when (v.provider) {
        TtsProvider.GEMINI -> {
            val part = JSONObject().put("text", text)
            if (v.style.isNotBlank()) part.put("speech_metadata", JSONObject().put("style", v.style))
            val gen = JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("voice", v.voice)))
            if (pcmFormat) gen.put("responseFormat", JSONObject().put("audio", JSONObject().put("mimeType", "AUDIO_L16").put("sampleRate", TtsProvider.SAMPLE_RATE)))
            val body = JSONObject().put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(part)))).put("generationConfig", gen)
            Req(GEMINI_BASE + v.model + ":generateContent",
                mapOf("x-goog-api-key" to key, "Content-Type" to "application/json", "User-Agent" to userAgent), body.toString())
        }
        TtsProvider.OPENROUTER, TtsProvider.OPENAI -> {
            val body = JSONObject().put("model", v.model).put("input", text.take(OPENAI_MAX_CHARS)).put("voice", v.voice).put("response_format", "pcm")
            if (v.style.isNotBlank()) body.put("instructions", v.style)
            val h = mutableMapOf("Authorization" to "Bearer $key", "Content-Type" to "application/json", "User-Agent" to userAgent)
            if (v.provider == TtsProvider.OPENROUTER) { h["HTTP-Referer"] = Coach.OPENROUTER_REFERER; h["X-Title"] = Coach.OPENROUTER_TITLE }
            Req(if (v.provider == TtsProvider.OPENAI) OPENAI_URL else OPENROUTER_URL, h, body.toString())
        }
    }

    /** Gemini JSON → audio bytes + mime type (inlineData or inline_data, first audio part). */
    fun geminiAudio(body: ByteArray): Pair<ByteArray, String?>? = runCatching {
        val o = JSONObject(String(body))
        val parts = o.getJSONArray("candidates").getJSONObject(0).getJSONObject("content").getJSONArray("parts")
        for (i in 0 until parts.length()) {
            val p = parts.getJSONObject(i)
            val d = p.optJSONObject("inlineData") ?: p.optJSONObject("inline_data") ?: continue
            val data = d.optString("data").takeIf { it.isNotEmpty() } ?: continue
            return@runCatching Base64.getDecoder().decode(data) to (d.optString("mimeType").ifEmpty { d.optString("mime_type") }.ifEmpty { null })
        }
        null
    }.getOrNull()

    /** Sample rate from a mime type like "audio/L16;codec=pcm;rate=24000". */
    fun rateOf(mime: String?): Int? = mime?.let { Regex("""rate=(\d+)""").find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /**
     * Bytes → mono 16-bit PCM at [TtsProvider.SAMPLE_RATE]. Accepts a RIFF/WAV container (reads fmt + data chunks,
     * downmixes stereo) or raw little-endian PCM at [rawRate]. Null for anything else (e.g. an MP3 or a JSON error).
     */
    fun decodePcm(bytes: ByteArray, rawRate: Int = TtsProvider.SAMPLE_RATE, contentType: String? = null): ShortArray? {
        if (contentType != null && (contentType.contains("mpeg", true) || contentType.contains("mp3", true) || contentType.contains("json", true))) return null
        if (bytes.size < 4) return null
        val head = String(bytes, 0, 4, Charsets.US_ASCII)
        if (head == "RIFF") {
            if (bytes.size < 12) return null
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var pos = 12; var rate = rawRate; var ch = 1; var bits = 16
            while (pos + 8 <= bytes.size) {
                val id = String(bytes, pos, 4, Charsets.US_ASCII); val size = bb.getInt(pos + 4)
                val start = pos + 8
                if (id == "fmt " && start + 16 <= bytes.size) {
                    if (bb.getShort(start).toInt() != 1) return null // not PCM
                    ch = bb.getShort(start + 2).toInt(); rate = bb.getInt(start + 4); bits = bb.getShort(start + 14).toInt()
                } else if (id == "data") {
                    if (bits != 16 || ch !in 1..2) return null
                    val end = if (size <= 0 || start + size > bytes.size) bytes.size else start + size // streamed WAVs may say 0 / 0xFFFFFFFF
                    val n = (end - start) / 2 / ch
                    val out = ShortArray(n)
                    for (i in 0 until n) {
                        var acc = 0
                        for (c in 0 until ch) acc += bb.getShort(start + (i * ch + c) * 2).toInt()
                        out[i] = (acc / ch).toShort()
                    }
                    return resample(out, rate, TtsProvider.SAMPLE_RATE)
                }
                pos = start + size + (size and 1)
                if (size < 0) return null
            }
            return null
        }
        // Raw PCM can start with any bytes, so only obvious non-audio is rejected (JSON error body, MP3 ID3 tag).
        if (bytes[0] == '{'.code.toByte() || head.startsWith("ID3")) return null
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val out = ShortArray(bytes.size / 2) { bb.getShort(it * 2) }
        return resample(out, rawRate, TtsProvider.SAMPLE_RATE)
    }

    /** Linear resampler (TTS voice only; ambience is synthesised at the output rate). */
    fun resample(x: ShortArray, from: Int, to: Int): ShortArray {
        if (from == to || x.isEmpty() || from <= 0) return x
        val n = (x.size.toLong() * to / from).toInt()
        return ShortArray(n) { i ->
            val pos = i.toDouble() * from / to; val i0 = pos.toInt().coerceAtMost(x.lastIndex); val i1 = min(i0 + 1, x.lastIndex)
            val f = pos - i0
            (x[i0] * (1 - f) + x[i1] * f).roundToInt().toShort()
        }
    }

    /**
     * Trims leading / trailing silence (TTS pads clips) down to [keepMs], and adds 6 ms fades so clips never click.
     * The timeline places pauses itself, so the clip should be just the voice.
     */
    fun tidy(pcm: ShortArray, rate: Int = TtsProvider.SAMPLE_RATE, threshold: Int = 300, keepMs: Int = 60): ShortArray {
        if (pcm.isEmpty()) return pcm
        val win = rate / 100 // 10 ms windows
        fun loud(from: Int): Boolean { var m = 0; for (i in from until min(pcm.size, from + win)) m = max(m, abs(pcm[i].toInt())); return m > threshold }
        var s = 0; while (s < pcm.size && !loud(s)) s += win
        var e = pcm.size; while (e > s && !loud(max(s, e - win))) e -= win
        if (s >= e) return ShortArray(0)
        val keep = rate * keepMs / 1000
        val a = max(0, s - keep); val b = min(pcm.size, e + keep)
        val out = pcm.copyOfRange(a, b)
        val fade = min(out.size / 2, rate * 6 / 1000)
        for (i in 0 until fade) {
            val g = i.toDouble() / fade
            out[i] = (out[i] * g).roundToInt().toShort(); out[out.size - 1 - i] = (out[out.size - 1 - i] * g).roundToInt().toShort()
        }
        return out
    }

    fun durationMs(samples: Int, rate: Int = TtsProvider.SAMPLE_RATE): Long = samples * 1000L / rate
}

/** Rough cost (USD) of the speech in a session: prices checked 2026-10-28, valid to 2026-12-31 (Gemini doubles in 2027). */
object TtsCost {
    fun usd(v: TtsVoice, speechSec: Double, chars: Int): Double {
        val flash = v.model.contains("flash-tts") && !v.model.contains("lite")
        return when (v.provider) {
            TtsProvider.GEMINI, TtsProvider.OPENROUTER -> speechSec * 25 * (if (flash) 9.0 else 6.0) / 1e6 + chars / 4.0 * 0.5 / 1e6
            TtsProvider.OPENAI -> speechSec / 60.0 * 0.015
        }
    }
}

/**
 * One synth call with retries: 429 / 5xx / timeout back off ([retryAfterMs] when given, else 2 s then 5 s); a
 * Gemini 400 that rejects responseFormat is retried once without it (the WAV default is decoded the same way).
 */
class TtsClient(private val http: TtsHttp, private val userAgent: String = Coach.userAgent(),
                private val sleep: (Long) -> Unit = { Thread.sleep(it) }, private val log: (String) -> Unit = {}) {
    sealed class Outcome {
        class Ok(val pcm: ShortArray) : Outcome()
        data class Failed(val code: Int, val message: String, val fatal: Boolean, val retryAfterMs: Long? = null) : Outcome()
    }
    companion object { const val TIMEOUT_MS = 45_000; const val MAX_TRIES = 3 }

    /** v1.0.1: tries per [synth] call (the streaming prep uses 1 and runs its own spaced backoff). */
    var maxTries: Int = MAX_TRIES
    /** v1.0.1: per-request timeout (the streaming prep uses a shorter one so one stuck request can't hold the queue). */
    var timeoutMs: Int = TIMEOUT_MS

    fun synth(v: TtsVoice, key: String, text: String): Outcome {
        if (key.isBlank()) return Outcome.Failed(0, "no key", fatal = true)
        var pcmFormat = true
        var tries = 0
        while (true) {
            tries++
            val r = TtsRequests.build(v, key, text, userAgent, pcmFormat)
            log("TTS ${v.provider.id} ${v.model} chars=${text.length} try=$tries")
            val resp = runCatching { http.post(r.url, r.headers, r.body, timeoutMs) }.getOrElse { TtsHttp.Resp(-1, null, error = it.javaClass.simpleName) }
            log("-> ${resp.code}")
            if (resp.code in 200..299 && resp.bytes != null) {
                val pcm = when (v.provider) {
                    TtsProvider.GEMINI -> TtsRequests.geminiAudio(resp.bytes)?.let { (b, mime) -> TtsRequests.decodePcm(b, TtsRequests.rateOf(mime) ?: TtsProvider.SAMPLE_RATE) }
                    else -> TtsRequests.decodePcm(resp.bytes, TtsRequests.rateOf(resp.contentType) ?: TtsProvider.SAMPLE_RATE, resp.contentType)
                }
                val tidy = pcm?.let { TtsRequests.tidy(it) }
                return if (tidy != null && tidy.isNotEmpty()) Outcome.Ok(tidy) else Outcome.Failed(resp.code, "no audio in the reply", fatal = false)
            }
            val err = resp.bytes?.let { String(it).take(400) }
            if (resp.code == 400 && pcmFormat && v.provider == TtsProvider.GEMINI && err?.contains("responseFormat", true) == true) { pcmFormat = false; tries--; continue }
            val fatal = resp.code == 401 || resp.code == 402 || resp.code == 403 || resp.code == 404
            val retry = !fatal && (resp.code == 429 || resp.code >= 500 || resp.code < 0) && tries < maxTries
            if (retry) { sleep((resp.retryAfterMs ?: if (tries == 1) 2_000L else 5_000L).coerceIn(500, 30_000)); continue }
            val msg = when (resp.code) {
                401, 403 -> "${v.provider.label} rejected the key for speech."
                402 -> "${v.provider.label} has no balance for speech."
                404 -> "${v.provider.label} doesn't offer ${v.model}."
                429 -> "${v.provider.label} speech rate limit reached."
                -1, -2 -> "No connection for the voice."
                else -> "Voice failed (${resp.code})."
            }
            return Outcome.Failed(resp.code, msg, fatal, resp.retryAfterMs)
        }
    }
}

/**
 * Per-session audio cache in cacheDir/med/: s_<sessionId>/<hash>.pcm for a session's lines, phrases/<hash>.pcm for the
 * short breath words shared by every session. Files are raw 24 kHz mono 16-bit LE. Old sessions are pruned.
 */
class TtsCache(cacheDir: File) {
    val root = File(cacheDir, "med")
    val phrases = File(root, "phrases")

    fun sessionDir(sessionId: String) = File(root, "s_" + sessionId.replace(Regex("[^A-Za-z0-9_-]"), "_"))

    fun file(sessionId: String?, v: TtsVoice, text: String): File =
        File(if (sessionId == null) phrases else sessionDir(sessionId), hash(v.id + "\n" + text) + ".pcm")

    fun read(f: File): ShortArray? = runCatching {
        if (!f.isFile) return null
        val b = f.readBytes(); val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
        ShortArray(b.size / 2) { bb.getShort(it * 2) }
    }.getOrNull()

    fun write(f: File, pcm: ShortArray) {
        f.parentFile?.mkdirs()
        val bb = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        pcm.forEach { bb.putShort(it) }
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeBytes(bb.array())
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    fun durationMs(f: File): Long = TtsRequests.durationMs((f.length() / 2).toInt())

    /** Keeps the newest [keepSessions] session folders and a phrase folder under [maxPhraseBytes]. */
    fun prune(keepSessions: Int = 6, maxPhraseBytes: Long = 8L shl 20, keep: String? = null) {
        val dirs = root.listFiles { f -> f.isDirectory && f.name.startsWith("s_") }.orEmpty().sortedByDescending { it.lastModified() }
        // v1.0.1: never prune the pre-prepared session (PreparedStore) waiting for the next Start.
        val prepared = runCatching { org.json.JSONObject(File(root, "prepared.json").readText()).getString("id") }.getOrNull()
        dirs.drop(keepSessions).filter { (keep == null || it != sessionDir(keep)) && (prepared == null || it != sessionDir(prepared)) }.forEach { it.deleteRecursively() }
        val ph = phrases.listFiles().orEmpty().sortedBy { it.lastModified() }
        var total = ph.sumOf { it.length() }
        for (f in ph) { if (total <= maxPhraseBytes) break; total -= f.length(); f.delete() }
    }

    fun clearAll() { root.deleteRecursively() }

    companion object {
        fun hash(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    }
}

/** A ready voice clip on disk. */
data class Clip(val file: File, val ms: Long)

/**
 * Synthesises every cue of a session before Play, so playback never waits on the network: cached clips are reused,
 * missing ones are fetched [concurrency] at a time. A fatal error (bad key, no balance) stops the rest. Cue keys that
 * start with "cue:" (breath words) go to the shared phrase cache.
 */
class TtsPrep(private val client: TtsClient, private val cache: TtsCache) {
    data class Result(val clips: Map<String, Clip>, val failed: Map<String, String>, val fatal: String?) {
        /** No voice at all: run text + chimes. */
        val offline: Boolean get() = clips.isEmpty()
    }

    fun prepare(sessionId: String, v: TtsVoice, key: String, cues: Map<String, String>, concurrency: Int = 1,
                cancelled: () -> Boolean = { false }, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> }): Result {
        val clips = java.util.concurrent.ConcurrentHashMap<String, Clip>()
        val failed = java.util.concurrent.ConcurrentHashMap<String, String>()
        val stop = AtomicBoolean(false)
        var fatal: String? = null
        val done = AtomicInteger(0)
        val todo = ArrayList<Pair<String, String>>()
        cues.forEach { (k, text) ->
            val f = cache.file(if (k.startsWith("cue:")) null else sessionId, v, text)
            if (f.isFile && f.length() > 0) { clips[k] = Clip(f, cache.durationMs(f)); done.incrementAndGet() } else todo += k to text
        }
        onProgress(done.get(), cues.size)
        if (todo.isNotEmpty()) {
            val pool = Executors.newFixedThreadPool(concurrency.coerceIn(1, 4))
            val lock = Any()
            todo.forEach { (k, text) ->
                pool.execute {
                    if (stop.get() || cancelled()) { failed[k] = "cancelled"; return@execute }
                    when (val o = client.synth(v, key, text)) {
                        is TtsClient.Outcome.Ok -> {
                            val f = cache.file(if (k.startsWith("cue:")) null else sessionId, v, text)
                            runCatching { cache.write(f, o.pcm) }.onSuccess { clips[k] = Clip(f, TtsRequests.durationMs(o.pcm.size)) }.onFailure { failed[k] = "cache write failed" }
                        }
                        is TtsClient.Outcome.Failed -> { failed[k] = o.message; if (o.fatal) { stop.set(true); synchronized(lock) { if (fatal == null) fatal = o.message } } }
                    }
                    onProgress(done.incrementAndGet(), cues.size)
                }
            }
            pool.shutdown()
            pool.awaitTermination(30, TimeUnit.MINUTES)
        }
        cache.sessionDir(sessionId).takeIf { it.isDirectory }?.setLastModified(System.currentTimeMillis())
        return Result(clips.toMap(), failed.toMap(), fatal)
    }
}

/** A clip scheduled on the mixer clock, and what the screen shows. */
data class VoiceItem(val startMs: Long, val key: String, val clip: Clip)
data class Caption(val startMs: Long, val endMs: Long, val text: String, val voiced: Boolean)

data class VoicePlan(val items: List<VoiceItem>, val captions: List<Caption>, val extraChimes: List<Chime>) {
    /** True when no two voice clips overlap (the timeline was built with the real clip lengths). */
    val gapless: Boolean get() = items.sortedBy { it.startMs }.zipWithNext().all { (a, b) -> a.startMs + a.clip.ms <= b.startMs }
}

/**
 * The gapless queue: every line clip starts at its Speak event; breath words start with their phase. Lines without a
 * clip become text-only captions, and the first unvoiced line of each block gets a soft section chime (offline mode).
 */
object QueuePlan {
    fun plan(t: Timeline, clips: Map<String, Clip>): VoicePlan {
        val items = ArrayList<VoiceItem>(); val caps = ArrayList<Caption>(); val chimes = ArrayList<Chime>()
        var lastPhase: Phase? = null
        t.events.forEach { e ->
            when (e) {
                is Ev.Speak -> {
                    val c = clips[e.key]
                    if (c != null) items += VoiceItem(e.startMs, e.key, c)
                    else if (e.phase != lastPhase && t.chimes.none { abs(it.atMs - e.startMs) < 1500 }) chimes += Chime(e.startMs, ChimeKind.SECTION)
                    caps += Caption(e.startMs, e.endMs, e.text, c != null)
                    lastPhase = e.phase
                }
                is Ev.Breath -> e.cue?.let { w ->
                    clips[TimelineBuilder.cueKey(w)]?.takeIf { it.ms <= e.durMs + 400 }?.let { items += VoiceItem(e.startMs, TimelineBuilder.cueKey(w), it) }
                }
                else -> {}
            }
        }
        return VoicePlan(items, caps, chimes)
    }

    /** Real clip lengths by line key, to rebuild the timeline after [TtsPrep]. */
    fun spokenMs(clips: Map<String, Clip>): Map<String, Long> = clips.filterKeys { !it.startsWith("cue:") }.mapValues { it.value.ms }
}
