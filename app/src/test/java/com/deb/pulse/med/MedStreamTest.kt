package com.deb.pulse.med

import com.deb.pulse.coach.Coach
import com.deb.pulse.coach.CoachHttp
import org.json.JSONArray
import org.json.JSONObject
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
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/** v1.0.1 meditation: streaming voice prep, phone-voice fallback, prepared sessions, recorded ambience, soft cues. */
class MedStreamTest {
    private val voice = TtsVoice(TtsProvider.GEMINI, "gemini-3.8-flash-lite-tts", "Achernar", "soft, slow")
    private val date = LocalDate.of(2026, 10, 29)
    private fun script(mode: MedMode = MedMode.CALM, min: Int = 10, id: String = "s1") = OfflineScripts.build(MedContext(mode, min, LocalTime.of(20, 0), date), id)

    private fun tone(ms: Int, rate: Int = 24_000): ShortArray { val n = rate * (ms + 200) / 1000; return ShortArray(n) { i -> if (i in rate / 10 until n - rate / 10) (8000 * sin(2 * PI * 220 * i / rate)).toInt().toShort() else 0 } }
    private fun le(pcm: ShortArray): ByteArray { val bb = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN); pcm.forEach { bb.putShort(it) }; return bb.array() }
    private fun geminiOk(pcm: ShortArray) = JSONObject().put("candidates", JSONArray().put(JSONObject().put("content", JSONObject().put("parts", JSONArray()
        .put(JSONObject().put("inlineData", JSONObject().put("mimeType", "audio/L16;codec=pcm;rate=24000").put("data", Base64.getEncoder().encodeToString(le(pcm))))))))).toString().toByteArray()
    private class FakeHttp(val handler: (Int, String) -> TtsHttp.Resp) : TtsHttp {
        var calls = 0
        override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): TtsHttp.Resp { calls++; return handler(calls, body) }
    }
    private fun textOf(body: String) = JSONObject(body).getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text")
    private fun tmp(name: String): File = Files.createTempDirectory(name).toFile()

    // ------------------------------------------------------------------------------------------- slots + gapless

    @Test fun slotTimelineStaysExactAndSlotsNeverReachTheNextVoiceEvent() {
        MedMode.entries.filter { it.voiced }.forEach { mode ->
            listOf(3, 10, 20).forEach { min ->
                val s = script(mode, min, "g-${mode.id}-$min")
                val est = TimelineBuilder.build(s).events.filterIsInstance<Ev.Speak>()
                val real = est.take(2).associate { it.key to it.durMs * 13 / 10 }        // the opening lines are voiced
                val t = SlotSizing.timeline(s, real, 1.2)
                assertTrue("$mode $min drops", t.droppedLines <= TimelineBuilder.build(s, real).droppedLines)
                // Never longer than the plain timeline (real head + estimates); exact whenever that one fits.
                val base = TimelineBuilder.build(s, real)
                assertTrue("$mode $min overrun ${t.overrunMs} vs ${base.overrunMs}", t.overrunMs <= base.overrunMs)
                if (base.overrunMs == 0L) assertEquals("$mode $min", min * 60_000L, t.totalMs)
                val slots = SlotPlan.slots(t)
                // (a slot squeezed to 0 ms, e.g. a breath word right on top of the next event, simply never plays)
                slots.zipWithNext().forEach { (a, b) -> if (a.maxMs > 0) assertTrue("$mode $min ${a.key}", a.startMs + a.maxMs + SlotPlan.MARGIN_MS <= b.startMs) }
                // A slot is at least its padded estimate (a clip of the estimated length always fits).
                t.events.filterIsInstance<Ev.Speak>().forEach { e -> val sl = slots.first { it.key == e.key }; assertTrue(sl.maxMs >= e.durMs - SlotPlan.MARGIN_MS) }
            }
        }
        assertEquals(SlotSizing.slotMs(1000, 1.0), 1000 * 112 / 100 + SlotSizing.PAD_MS)
        assertEquals(1.25, SlotSizing.learnedRatio(mapOf("a" to 1250L, "b" to 2500L, "c" to 900L), mapOf("a" to 1000L, "b" to 2000L, "c" to 1000L))!!, 1e-9)
        assertNull(SlotSizing.learnedRatio(emptyMap(), emptyMap()))
    }

    /** Clips arrive while the session plays: on time, late, never, or too long. The heard stream must never overlap. */
    @Test fun streamingTrackIsGaplessWithLateMissingAndTooLongClips() {
        val s = script(MedMode.CALM, 10, "stream1")
        val t = SlotSizing.timeline(s, emptyMap(), 1.15)
        val slots = SlotPlan.slots(t).filter { !it.cue }
        val clips = ConcurrentHashMap<String, Clip>()
        data class Arrival(val atMs: Long, val key: String, val ms: Long)
        val arrivals = ArrayList<Arrival>()
        val expectMissing = HashSet<String>(); val expectTooLong = HashSet<String>(); val expectLate = HashSet<String>()
        slots.forEachIndexed { i, sl ->
            val len = minOf(sl.maxMs - 200, 1500L + (i * 37 % 9) * 300)
            when (i % 5) {
                0, 1 -> arrivals += Arrival(sl.startMs - 8_000, sl.key, len)                                   // well ahead
                2 -> { arrivals += Arrival(sl.startMs + 900, sl.key, minOf(len, sl.maxMs - 1500)); expectLate += sl.key } // a moment late, still fits
                3 -> expectMissing += sl.key                                                                    // never arrives
                4 -> { arrivals += Arrival(sl.startMs - 5_000, sl.key, sl.maxMs + 1_000); expectTooLong += sl.key } // longer than its room
            }
        }
        arrivals.sortBy { it.atMs }
        val outcomes = HashMap<String, StreamVoiceTrack.SlotOutcome>()
        val track = StreamVoiceTrack(slots, clips, { c -> ShortArray((c.ms * 24).toInt()) { 1000 } }) { sl, o -> outcomes[sl.key] = o }
        val sr = 4_000
        var next = 0
        var frame = 0L
        val end = t.totalMs * sr / 1000
        val active = ArrayList<Pair<Long, Long>>()                 // heard voice intervals (ms)
        var runStart = -1L
        while (frame < end) {
            val ms = frame * 1000 / sr
            while (next < arrivals.size && arrivals[next].atMs <= ms) { val a = arrivals[next++]; clips[a.key] = Clip(File(a.key), a.ms) }
            val v = track.sample(frame, sr)
            if (v != 0.0 && runStart < 0) runStart = ms
            if (v == 0.0 && runStart >= 0) { active += runStart to ms; runStart = -1 }
            assertTrue("never two clips at once ($v at $ms)", abs(v) <= 1000 / 32768.0 + 1e-9)
            frame++
        }
        expectMissing.forEach { assertEquals(it, StreamVoiceTrack.SlotOutcome.MISSING, outcomes[it]) }
        expectTooLong.forEach { assertEquals(it, StreamVoiceTrack.SlotOutcome.TOO_LONG, outcomes[it]) }
        expectLate.forEach { assertEquals(it, StreamVoiceTrack.SlotOutcome.PLAYED_LATE, outcomes[it]) }
        val played = outcomes.filterValues { it == StreamVoiceTrack.SlotOutcome.PLAYED || it == StreamVoiceTrack.SlotOutcome.PLAYED_LATE }.keys
        assertEquals(slots.size - expectMissing.size - expectTooLong.size, played.size)
        // Every played clip ends before the next slot starts.
        played.forEach { k ->
            val i = slots.indexOfFirst { it.key == k }
            val st = track.playedAt[k]!!; val len = clips[k]!!.ms
            if (i + 1 < slots.size) assertTrue("$k ends ${st + len} next ${slots[i + 1].startMs}", st + len <= slots[i + 1].startMs)
        }
        assertTrue("voice was heard", active.size >= played.size / 2)
        // Duck look-ahead: a ready clip counts as active from its slot start.
        val fresh = StreamVoiceTrack(slots, clips, { c -> ShortArray((c.ms * 24).toInt()) { 1000 } })
        val firstPlayed = slots.first { it.key in played }
        assertTrue(fresh.activeAt(firstPlayed.startMs + 10))
    }

    // ------------------------------------------------------------------------------------------- prep + fallback

    @Test fun streamPrepSpacesRequestsBacksOffOn429AndFallsBackToThePhoneVoice() {
        val dir = tmp("medstream")
        try {
            val cache = TtsCache(dir)
            val cues = linkedMapOf("b0l0" to "Welcome.", "b1l0" to "Let the breath slow down.", "b2l0" to "Rest here.")
            val due = mapOf("b0l0" to 0L, "b1l0" to 30_000L, "b2l0" to 60_000L)
            val http = FakeHttp { n, body -> if (n <= 2) TtsHttp.Resp(429, "{}".toByteArray()) else TtsHttp.Resp(200, geminiOk(tone(600 + textOf(body).length * 20))) }
            var deviceCalls = 0
            val local = LocalVoice { deviceCalls++; tone(900) }
            val prep = StreamPrep("p1", voice, "AIza-k", TtsClient(http, sleep = {}), cache, cues, due, local = local)
            assertEquals(0L, prep.step(null, 0))                 // first request: 429, all requests pause 6 s
            assertEquals(1, http.calls); assertEquals(1, prep.stats.http429.get())
            assertEquals(0L, prep.step(null, 100))               // the opening line already failed once: phone voice
            assertEquals(1, deviceCalls)
            assertTrue(prep.clips.getValue("b0l0").file.name.startsWith("dev_"))
            assertTrue(prep.step(null, 200) in 1..250)            // still paused, no request
            assertEquals(1, http.calls)
            assertEquals(0L, prep.step(null, 6_000))             // second 429: paused 12 s
            assertEquals(2, http.calls)
            assertTrue(prep.step(null, 6_500) > 0); assertEquals(2, http.calls)
            assertEquals(0L, prep.step(null, 18_100))            // online voice works: replaces the phone voice before its slot
            assertFalse(prep.clips.getValue("b0l0").file.name.startsWith("dev_"))
            assertTrue("spacing", prep.step(null, 18_200) > 0)   // < minGapMs since the last request
            assertEquals(3, http.calls)
            assertEquals(0L, prep.step(null, 19_100)); assertEquals(4, http.calls)
            assertEquals(0L, prep.step(null, 20_100)); assertEquals(5, http.calls)
            assertEquals(-1L, prep.step(5_000, 21_000))          // everything voiced online
            assertEquals(3, prep.stats.remoteOk.get()); assertEquals(1, prep.stats.device.get())
            assertTrue(prep.finished)
            // A cached session needs no requests at all.
            val again = StreamPrep("p1", voice, "AIza-k", TtsClient(http, sleep = {}), cache, cues, due)
            assertEquals(-1L, again.step(null, 0)); assertEquals(5, http.calls); assertEquals(3, again.stats.cached.get())
        } finally { dir.deleteRecursively() }
    }

    @Test fun fatalKeyErrorLeavesThePhoneVoiceToCoverLinesJustInTime() {
        val dir = tmp("medstream2")
        try {
            val cues = linkedMapOf("b0l0" to "One.", "b1l0" to "Two.", "b2l0" to "Three.")
            val due = mapOf("b0l0" to 0L, "b1l0" to 40_000L, "b2l0" to 80_000L)
            val http = FakeHttp { _, _ -> TtsHttp.Resp(401, "{}".toByteArray()) }
            val spoken = ArrayList<String>()
            val prep = StreamPrep("p2", voice, "AIza-k", TtsClient(http, sleep = {}), TtsCache(dir), cues, due, local = { spoken += it; tone(700) })
            prep.step(null, 0)
            assertNotNull(prep.fatal); assertEquals(1, http.calls)
            prep.step(null, 10)                                   // pre-play: the opening line by phone voice
            assertEquals(listOf("One."), spoken)
            assertEquals(250L, prep.step(null, 20))               // nothing urgent yet, no more online requests
            assertEquals(250L, prep.step(20_000, 30))             // "Two." is 20 s away: not yet
            prep.step(32_000, 40)                                 // 8 s away: now
            assertEquals(listOf("One.", "Two."), spoken)
            prep.step(41_000, 50)
            prep.step(75_000, 60)
            assertEquals(listOf("One.", "Two.", "Three."), spoken)
            assertEquals(-1L, prep.step(81_000, 70))
            assertEquals(1, http.calls)
            // Missing line closes once its slot starts: no work left after the session passes it.
            val p3 = StreamPrep("p3", voice, "AIza-k", TtsClient(FakeHttp { _, _ -> TtsHttp.Resp(-2, null) }, sleep = {}), TtsCache(dir), mapOf("b0l0" to "Late."), mapOf("b0l0" to 5_000L))
            p3.step(0, 0)
            assertEquals(1, p3.stats.timeouts.get())
            assertEquals(-1L, p3.step(6_000, 10_000))
            assertTrue(p3.stats.reasons().keys.contains("timeout"))
        } finally { dir.deleteRecursively() }
    }

    // ------------------------------------------------------------------------------------------- prepared sessions

    @Test fun scriptJsonRoundTripsEveryMode() {
        MedMode.entries.forEach { m -> listOf(3, 12).forEach { min ->
            val s = script(m, min, "rt-${m.id}")
            assertEquals(s, MedScriptJson.decode(MedScriptJson.encode(s)))
        } }
        assertNull(MedScriptJson.decode(JSONObject().put("mode", "nope")))
    }

    @Test fun preparedSessionIsTakenOnlyWhenFreshAndMatching() {
        val dir = tmp("medprep")
        try {
            val cache = TtsCache(dir); val store = PreparedStore(cache)
            val now = 1_800_000_000_000L
            val s = script(MedMode.CALM, 10, "prep1")
            val t = TimelineBuilder.build(s)
            fun save(created: Long = now, d: LocalDate = date) = store.save(PreparedSession("prep1", created, d, MedMode.CALM, 10, voice.id, s, null, 3, 20))
            fun voiceHead() { PreparedStore.headKeys(t).forEach { k -> cache.write(cache.file("prep1", voice, t.cues().getValue(k)), tone(500)) } }
            // nothing prepared
            assertTrue(store.take(MedMode.CALM, 10, voice, date, now) is PreparedStore.Take.Miss)
            // opening lines not on disk → miss and discarded
            save(); assertTrue(store.take(MedMode.CALM, 10, voice, date, now) is PreparedStore.Take.Miss); assertNull(store.peek())
            // another length today → miss but kept for later
            voiceHead(); save()
            assertTrue(store.take(MedMode.CALM, 15, voice, date, now) is PreparedStore.Take.Miss); assertNotNull(store.peek())
            // another voice → miss and discarded (clips too)
            assertTrue(store.take(MedMode.CALM, 10, voice.copy(voice = "Sulafat"), date, now) is PreparedStore.Take.Miss); assertNull(store.peek())
            assertFalse(cache.sessionDir("prep1").exists())
            // yesterday / too old → stale
            voiceHead(); save(d = date.minusDays(1))
            assertTrue((store.take(MedMode.CALM, 10, voice, date, now) as PreparedStore.Take.Miss).why.startsWith("stale")); assertNull(store.peek())
            voiceHead(); save(created = now - PreparedSession.MAX_AGE_MS - 1)
            assertTrue(store.take(MedMode.CALM, 10, voice, date, now) is PreparedStore.Take.Miss)
            // fresh → hit, consumed
            voiceHead(); save(created = now - 60_000)
            val hit = store.take(MedMode.CALM, 10, voice, date, now)
            assertTrue(hit is PreparedStore.Take.Hit); assertEquals(s, (hit as PreparedStore.Take.Hit).p.script)
            assertNull(store.peek()); assertTrue(cache.sessionDir("prep1").isDirectory)
            // pruning never removes a prepared session's clips
            save(created = now); repeat(8) { i -> cache.sessionDir("old$i").mkdirs() }
            cache.prune(keepSessions = 1)
            assertTrue(cache.sessionDir("prep1").isDirectory)
            assertEquals(listOf(PreparedStore.headKeys(t).first()), PreparedStore.headKeys(t).take(1))
            assertTrue(PreparedStore.headKeys(t).isNotEmpty())
        } finally { dir.deleteRecursively() }
    }

    // ------------------------------------------------------------------------------------------- recorded ambience

    private fun noiseLoop(seconds: Double, ch: Int, rate: Int = 24_000): LoopPcm {
        val r = Rng(5); val n = (seconds * rate).toInt()
        return LoopPcm(ShortArray(n * ch) { (r.bi() * 6000).toInt().toShort() }, ch, rate)
    }

    @Test fun ambienceBankLoadsRecordingsAndFallsBackPerFile() {
        val bank = AmbienceBank()
        val decoded = ArrayList<String>()
        bank.load(listOf("rain.ogg", "ocean.ogg", "bowl1.ogg", "wind.ogg")) { n ->
            decoded += n
            when (n) { "rain.ogg" -> noiseLoop(4.0, 2); "bowl1.ogg" -> noiseLoop(2.0, 1); "ocean.ogg" -> throw IllegalStateException("bad file"); else -> null }
        }
        assertTrue(bank.has("rain.ogg")); assertFalse(bank.has("ocean.ogg")); assertFalse(bank.has("wind.ogg"))
        assertTrue(bank.failed.getValue("ocean.ogg").contains("IllegalStateException")); assertEquals("no audio", bank.failed["wind.ogg"])
        assertEquals(1, bank.bowls.size)
        // Failed files are not retried; loaded ones not decoded twice.
        bank.load(listOf("rain.ogg", "ocean.ogg"), { n -> decoded += n; null })
        assertEquals(4, decoded.size)
        assertEquals(4.0 - 0.04, bank.loop("rain.ogg")!!.seconds, 1e-3)                // sealed: the 40 ms tail folded into the head
        val desc = bank.describe(LayerGains(rain = 1.0, ocean = 1.0))
        assertTrue(desc, desc.contains("rain recorded") && desc.contains("ocean procedural (IllegalStateException") && desc.contains("bowls recorded"))
        assertEquals(listOf("rain.ogg", "drone.ogg") + AmbienceAssets.BOWLS, AmbienceAssets.needed(SoundPreset.NIGHT_RAIN.gains))
    }

    @Test fun soundscapeCrossfadesToTheRecordingAndKeepsProceduralForMissingFiles() {
        val sr = 48_000
        val bank = AmbienceBank()
        val gains = LayerGains(rain = 0.85, ocean = 0.6)
        val sc = Soundscape(sr, 9, gains, bank)
        val l = DoubleArray(sr); val r = DoubleArray(sr)
        sc.render(l, r, sr)
        assertTrue(sc.recordedLayers().isEmpty())                     // nothing decoded yet: procedural
        bank.put("rain.ogg", noiseLoop(3.0, 2))                       // arrives mid-session
        repeat(5) { sc.render(l, r, sr); assertTrue(l.all { it.isFinite() } && r.all { it.isFinite() }) }
        assertEquals(listOf("rain"), sc.recordedLayers())
        val peak = max(l.maxOf { abs(it) }, r.maxOf { abs(it) })
        assertTrue("bounded $peak", peak < 1.0)
        assertTrue("audible", MedMixer.rms(l) > 0.003)
        // Already decoded at the start: the loop plays from the first sample (no procedural rain).
        val sc2 = Soundscape(sr, 9, LayerGains(rain = 1.0), bank)
        sc2.render(l, r, 4800)
        assertEquals(listOf("rain"), sc2.recordedLayers())
        // Without a bank nothing changes for the procedural engine (deterministic per seed).
        val a = DoubleArray(4800); val b = DoubleArray(4800); val x = DoubleArray(4800); val y = DoubleArray(4800)
        Soundscape(sr, 3, gains).render(a, x, 4800); Soundscape(sr, 3, gains).render(b, y, 4800)
        assertTrue(a.contentEquals(b))
    }

    @Test fun recordedBowlsRingTheChimesAndSealedLoopsDoNotClick() {
        val sr = 48_000
        val bowl = LoopPcm(ShortArray(24_000 * 3) { i -> (12_000 * sin(2 * PI * 220 * i / 24_000.0) * (1 - i / 72_000.0)).toInt().toShort() }, 1, 24_000)
        val m = MedMixer(sr, null, null, listOf(Chime(0, ChimeKind.START), Chime(2_000, ChimeKind.SOFT)), totalMs = 4_000, fadeInMs = 1, tailMs = 500, bowlSamples = { listOf(bowl) })
        val out = ShortArray(2 * sr)
        m.render(out, sr)
        assertTrue("start bowl audible", out.take(2 * sr / 2).maxOf { abs(it.toInt()) } > 2000)
        // Seam: last and first samples of a sealed loop are close (a saw that jumps at the wrap gets smoothed).
        val saw = LoopPcm(ShortArray(24_000) { i -> ((i % 24_000) - 12_000).toShort() }, 1, 24_000)
        val sealed = saw.sealed()
        val jump = abs(sealed.data.last() - sealed.data.first())
        assertTrue("seam $jump", jump < 2_000)
        // Silence soft cue works without recordings too (procedural bowl).
        val m2 = MedMixer(sr, null, null, listOf(Chime(100, ChimeKind.SOFT)), totalMs = 2_000, fadeInMs = 1, tailMs = 200)
        m2.render(out, sr)
        assertTrue(out.maxOf { abs(it.toInt()) } > 200)
    }

    // ------------------------------------------------------------------------------------------- silences + coach

    @Test fun longSilencesInShortSessionsGetASoftBowl() {
        val s = MedScript("q1", MedMode.CALM, 10, "Quiet", null, listOf(Block.Talk(listOf("Welcome."), Phase.ARRIVE), Block.Silence(30),
            Block.Talk(listOf("Come back."), Phase.RETURN)), SoundPreset.NIGHT_RAIN, "soft", MedScript.Source.OFFLINE)
        val t = TimelineBuilder.build(s)
        val long = t.events.filterIsInstance<Ev.Gap>().filter { it.durMs > TimelineBuilder.SOFT_CUE_SILENCE_MS }
        assertTrue(long.isNotEmpty())
        val soft = t.chimes.filter { it.kind == ChimeKind.SOFT }
        assertTrue(soft.isNotEmpty())
        soft.forEach { c -> assertTrue(long.any { c.atMs > it.startMs && c.atMs < it.endMs }) }
        // no gap between soft cues longer than ~one cue interval
        long.forEach { g -> val inG = soft.filter { it.atMs in g.startMs..g.endMs }.map { it.atMs }; val pts = listOf(g.startMs) + inG + g.endMs
            pts.zipWithNext().forEach { (a, b) -> assertTrue(b - a <= TimelineBuilder.SOFT_CUE_EVERY_MS * 2) } }
        assertEquals(ChimeKind.END, t.chimes.last().kind); assertEquals(ChimeKind.START, t.chimes.first().kind)
        assertEquals(t.chimes.sortedBy { it.atMs }, t.chimes)
        // Sleep sessions and long sessions keep their deliberate silence.
        assertTrue(TimelineBuilder.build(s.copy(mode = MedMode.SLEEP)).chimes.none { it.kind == ChimeKind.SOFT })
        assertTrue(TimelineBuilder.build(s.copy(minutes = 25)).chimes.none { it.kind == ChimeKind.SOFT })
    }

    @Test fun calmerVoiceDefaults() {
        MedMode.entries.forEach { m -> val st = TtsVoices.defaultStyle(m); assertTrue(st, st.contains("soft") || st.contains("whisper")); assertTrue(st.length <= 80) }
        assertEquals("Achernar", TtsVoices.voiceName(TtsProvider.GEMINI, MedMode.CALM))
        assertEquals("Achernar", TtsVoices.voiceName(TtsProvider.GEMINI, MedMode.SLEEP))
        assertEquals("Sulafat", TtsVoices.voiceName(TtsProvider.GEMINI, MedMode.FOCUS))
    }

    @Test fun openCodeScriptRequestsCarryASessionHeader() {
        val seen = ArrayList<Map<String, String>>()
        val http = object : CoachHttp {
            override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): CoachHttp.Resp { seen += headers; return CoachHttp.Resp(500, "{}") }
            override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean) = CoachHttp.Resp(500, null)
        }
        val ctx = MedContext(MedMode.CALM, 10, LocalTime.of(20, 0), date)
        val r = MedCoach(http).write(ctx, "abc123", Coach.DEFAULT, "sk-oc-123456")
        assertNotNull(r.error)
        assertTrue(seen.isNotEmpty())
        seen.forEach { h -> assertEquals("pulse-med-abc123", h["x-opencode-session"]) }
        assertEquals("pulse-med-abc123", MedCoach.medSession("abc123"))
    }
}
