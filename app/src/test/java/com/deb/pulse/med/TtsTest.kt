package com.deb.pulse.med

import com.deb.pulse.coach.CoachProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.time.LocalDate
import java.time.LocalTime
import java.util.Base64
import kotlin.math.PI
import kotlin.math.sin

class TtsTest {
    private val voice = TtsVoice(TtsProvider.GEMINI, "gemini-3.8-flash-lite-tts", "Sulafat", "soft, slow")

    private fun tone(ms: Int, lead: Int = 300, tail: Int = 300, rate: Int = 24_000): ShortArray {
        val n = rate * (lead + ms + tail) / 1000
        return ShortArray(n) { i -> val t = i * 1000 / rate; if (t in lead until lead + ms) (8000 * sin(2 * PI * 220 * i / rate)).toInt().toShort() else 0 }
    }
    private fun le(pcm: ShortArray): ByteArray { val bb = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN); pcm.forEach { bb.putShort(it) }; return bb.array() }
    private fun wav(pcm: ShortArray, rate: Int = 24_000): ByteArray {
        val data = le(pcm)
        val bb = ByteBuffer.allocate(44 + data.size).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray()).putInt(36 + data.size).put("WAVE".toByteArray()).put("fmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(data.size).put(data)
        return bb.array()
    }
    private fun geminiReply(bytes: ByteArray, mime: String) = JSONObject().put("candidates", JSONArray().put(JSONObject().put("content",
        JSONObject().put("parts", JSONArray().put(JSONObject().put("inlineData", JSONObject().put("mimeType", mime).put("data", Base64.getEncoder().encodeToString(bytes)))))))).toString().toByteArray()

    @Test fun picksProviderByKeyAndOrder() {
        assertNull(TtsVoices.pick({ false }, MedMode.CALM))
        assertEquals(TtsProvider.OPENAI, TtsVoices.pick({ it == CoachProvider.OPENAI }, MedMode.CALM)!!.provider)
        val all = TtsVoices.pick({ true }, MedMode.SLEEP)!!
        assertEquals(TtsProvider.GEMINI, all.provider); assertEquals("Achernar", all.voice)
        val pref = TtsVoices.pick({ true }, MedMode.CALM, preferred = TtsProvider.OPENROUTER, voice = "Kore")!!
        assertEquals(TtsProvider.OPENROUTER, pref.provider); assertEquals("Kore", pref.voice)
        // v1.0.1: calming modes use the soft narrators, Focus / Box the clearer ones.
        assertEquals("sage", TtsVoices.pick({ it == CoachProvider.OPENAI }, MedMode.CALM)!!.voice)
        assertEquals("marin", TtsVoices.pick({ it == CoachProvider.OPENAI }, MedMode.FOCUS)!!.voice)
        assertEquals("Achernar", TtsVoices.pick({ true }, MedMode.CALM)!!.voice)
        assertEquals("Sulafat", TtsVoices.pick({ true }, MedMode.BOX)!!.voice)
    }

    @Test fun requestShapes() {
        val g = TtsRequests.build(voice, "AIza-k", "Breathe in.")
        assertEquals("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash-lite-tts:generateContent", g.url)
        assertEquals("AIza-k", g.headers["x-goog-api-key"])
        val gb = JSONObject(g.body)
        val part = gb.getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0)
        assertEquals("Breathe in.", part.getString("text")); assertEquals("soft, slow", part.getJSONObject("speech_metadata").getString("style"))
        val gen = gb.getJSONObject("generationConfig")
        assertEquals("AUDIO", gen.getJSONArray("responseModalities").getString(0))
        assertEquals("AUDIO_L16", gen.getJSONObject("responseFormat").getJSONObject("audio").getString("mimeType"))
        assertEquals("Sulafat", gen.getJSONObject("speechConfig").getJSONObject("voiceConfig").getString("voice"))

        val or = TtsRequests.build(voice.copy(provider = TtsProvider.OPENROUTER, model = "google/gemini-3.8-flash-lite-tts"), "sk-or-k", "Hi")
        assertEquals(TtsRequests.OPENROUTER_URL, or.url)
        assertEquals("Bearer sk-or-k", or.headers["Authorization"]); assertNotNull(or.headers["HTTP-Referer"])
        val ob = JSONObject(or.body)
        assertEquals("pcm", ob.getString("response_format")); assertEquals("soft, slow", ob.getString("instructions")); assertEquals("Hi", ob.getString("input"))
        val oa = TtsRequests.build(TtsVoice(TtsProvider.OPENAI, "gpt-4o-mini-tts", "marin", ""), "sk-k", "x".repeat(5000))
        assertEquals(TtsRequests.OPENAI_URL, oa.url)
        assertEquals(4096, JSONObject(oa.body).getString("input").length); assertFalse(JSONObject(oa.body).has("instructions"))
    }

    @Test fun decodesWavRawAndRejectsMp3OrJson() {
        val pcm = tone(500)
        assertArrayEquals(pcm, TtsRequests.decodePcm(wav(pcm)))
        assertArrayEquals(pcm, TtsRequests.decodePcm(le(pcm)))
        val up = TtsRequests.decodePcm(wav(tone(500, rate = 16_000), 16_000))!!
        assertTrue(kotlin.math.abs(up.size - pcm.size) < 30)
        assertNull(TtsRequests.decodePcm("{\"error\":1}".toByteArray()))
        assertNull(TtsRequests.decodePcm(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 4, 0, 0)))
        assertEquals(24_000, TtsRequests.rateOf("audio/L16;codec=pcm;rate=24000"))
        val (bytes, mime) = TtsRequests.geminiAudio(geminiReply(le(pcm), "audio/L16;codec=pcm;rate=24000"))!!
        assertEquals("audio/L16;codec=pcm;rate=24000", mime); assertArrayEquals(le(pcm), bytes)
    }

    @Test fun tidyTrimsPaddingAndFades() {
        val t = TtsRequests.tidy(tone(1000, lead = 400, tail = 500))
        val ms = TtsRequests.durationMs(t.size)
        assertTrue("$ms", ms in 1000L..1200L)
        assertEquals(0, t.first().toInt()); assertTrue(kotlin.math.abs(t.last().toInt()) < 50)
        assertEquals(0, TtsRequests.tidy(ShortArray(24_000)).size)
    }

    private class FakeHttp(val handler: (String, String) -> TtsHttp.Resp) : TtsHttp {
        val calls = java.util.concurrent.atomic.AtomicInteger()
        override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): TtsHttp.Resp { calls.incrementAndGet(); return handler(url, body) }
    }

    @Test fun clientRetriesAndFormatsFallback() {
        val pcm = tone(800)
        var n = 0
        val http = FakeHttp { _, body ->
            n++
            when (n) {
                1 -> TtsHttp.Resp(429, "{}".toByteArray(), retryAfterMs = 1000)
                2 -> TtsHttp.Resp(400, "{\"error\":{\"message\":\"Invalid JSON payload: unknown field responseFormat\"}}".toByteArray())
                else -> { assertFalse(JSONObject(body).getJSONObject("generationConfig").has("responseFormat")); TtsHttp.Resp(200, geminiReply(wav(pcm), "audio/wav")) }
            }
        }
        val slept = mutableListOf<Long>()
        val o = TtsClient(http, sleep = { slept += it }).synth(voice, "AIza-k", "Hello")
        assertTrue(o is TtsClient.Outcome.Ok); assertEquals(listOf(1000L), slept)
        val bad = TtsClient(FakeHttp { _, _ -> TtsHttp.Resp(401, "{}".toByteArray()) }, sleep = {}).synth(voice, "AIza-k", "Hello")
        assertTrue(bad is TtsClient.Outcome.Failed && bad.fatal)
    }

    @Test fun cachePrepAndGaplessQueue() {
        val dir = Files.createTempDirectory("medtts").toFile()
        try {
            val cache = TtsCache(dir)
            val script = OfflineScripts.build(MedContext(MedMode.CALM, 10, LocalTime.of(20, 0), LocalDate.of(2026, 10, 28)), "sess1")
            val est = TimelineBuilder.build(script)
            val cues = est.cues()
            val http = FakeHttp { _, body ->
                val text = JSONObject(body).getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text")
                TtsHttp.Resp(200, geminiReply(le(tone(200 + text.length * 40)), "audio/L16;codec=pcm;rate=24000"))
            }
            val prep = TtsPrep(TtsClient(http, sleep = {}), cache)
            var last = 0
            val r = prep.prepare("sess1", voice, "AIza-k", cues) { d, _ -> last = maxOf(last, d) }
            assertTrue(r.failed.isEmpty()); assertEquals(cues.size, r.clips.size); assertEquals(cues.size, last)
            assertTrue(File(cache.phrases, r.clips.getValue(TimelineBuilder.cueKey("Breathe in")).file.name).isFile)
            // Second prepare is fully cached.
            val before = http.calls.get()
            prep.prepare("sess1", voice, "AIza-k", cues)
            assertEquals(before, http.calls.get())
            // Rebuild with the real lengths, plan the queue.
            val t = TimelineBuilder.build(script, QueuePlan.spokenMs(r.clips))
            assertEquals(600_000L, t.totalMs)
            val plan = QueuePlan.plan(t, r.clips)
            assertTrue(plan.gapless)
            assertTrue(plan.captions.all { it.voiced })
            val clip = r.clips.values.first()
            assertEquals(clip.ms, TtsRequests.durationMs(cache.read(clip.file)!!.size))
            cache.prune(keepSessions = 0, keep = "sess1")
            assertTrue(cache.sessionDir("sess1").isDirectory)
        } finally { dir.deleteRecursively() }
    }

    @Test fun fatalErrorStopsAndOfflinePlanUsesCaptionsAndChimes() {
        val dir = Files.createTempDirectory("medtts2").toFile()
        try {
            val script = OfflineScripts.build(MedContext(MedMode.RECOVERY, 8, LocalTime.of(9, 0), LocalDate.of(2026, 10, 28)), "s2")
            val t = TimelineBuilder.build(script)
            val http = FakeHttp { _, _ -> TtsHttp.Resp(403, "{}".toByteArray()) }
            val r = TtsPrep(TtsClient(http, sleep = {}), TtsCache(dir)).prepare("s2", voice, "AIza-k", t.cues(), concurrency = 1)
            assertTrue(r.offline); assertNotNull(r.fatal)
            assertTrue("stopped early", http.calls.get() < t.cues().size)
            val plan = QueuePlan.plan(t, r.clips)
            assertTrue(plan.items.isEmpty()); assertTrue(plan.captions.none { it.voiced })
            assertTrue(plan.extraChimes.isNotEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test fun costIsCentsPerSession() {
        val usd = TtsCost.usd(voice, speechSec = 200.0, chars = 2500)
        assertTrue("$usd", usd in 0.01..0.06)
    }
}
