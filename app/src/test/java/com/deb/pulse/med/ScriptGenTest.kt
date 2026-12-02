package com.deb.pulse.med

import com.deb.pulse.coach.Coach
import com.deb.pulse.coach.CoachHttp
import com.deb.pulse.coach.CoachModel
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.WireFormat
import com.deb.pulse.train.Region
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** Prompt, schema, request shapes, parser, offline fallback and the coach call with a fake HTTP seam. */
class ScriptGenTest {
    private val date = LocalDate.of(2026, 10, 28)
    private val ctx = MedContext(MedMode.CALM, 10, LocalTime.of(21, 30), date, recovery = 45, strain = 9.1, sleepScore = 70, sleptMin = 390, sleepDebtMin = 60, hrvVsBaselinePct = -8)
    private val key = "AIza-test-key-123456"

    private fun reply(blocks: JSONArray, extra: JSONObject.() -> Unit = {}) = JSONObject().put("title", "Evening reset").put("why", "A slower evening after a long day.")
        .put("mode", "calm").put("minutes", 10).put("voice_style", "soft, slow, warm").put("soundscape", "night_rain").put("blocks", blocks).apply(extra).toString()

    private fun talk(phase: String, vararg lines: String) = JSONObject().put("type", "talk").put("phase", phase).put("lines", JSONArray(lines.toList()))
        .put("pattern", "").put("cycles", 0).put("seconds", 0).put("regions", JSONArray())
    private fun breathe(p: String, c: Int) = JSONObject().put("type", "breathe").put("phase", "").put("lines", JSONArray()).put("pattern", p).put("cycles", c).put("seconds", 0).put("regions", JSONArray())

    private val good = JSONArray().put(talk("arrive", "Welcome, settle in.", "Let your eyes close.", "Feel the ground under you."))
        .put(breathe("calm46", 0)).put(talk("practice", "Rest with the breath.")).put(JSONObject().put("type", "silence").put("seconds", 90))
        .put(talk("return", "Begin to come back.", "Open your eyes when ready."))

    @Test fun contextHasNoIdentifiersAndNoRawData() {
        val j = ctx.toJson()
        assertEquals("night", j.getString("time_of_day"))
        assertEquals(45, j.getInt("recovery_pct"))
        val keys = j.keys().asSequence().toSet()
        assertTrue(keys.none { it.contains("name") || it.contains("email") || it.contains("id") })
    }

    @Test fun advisorSuggestsRecoveryWhenLow() {
        assertEquals(MedMode.RECOVERY, MedAdvisor.suggest(20, 0, LocalTime.of(10, 0)))
        assertEquals(MedMode.SLEEP, MedAdvisor.suggest(60, 0, LocalTime.of(22, 30)))
        assertEquals(MedMode.FOCUS, MedAdvisor.suggest(80, 0, LocalTime.of(9, 0)))
        assertEquals(MedMode.CALM, MedAdvisor.suggest(55, 0, LocalTime.of(17, 0)))
        assertNotNull(MedAdvisor.reason(MedMode.RECOVERY, 20, LocalTime.NOON))
    }

    @Test fun schemaIsStrictCompatible() {
        fun check(o: JSONObject) {
            if (o.optString("type") == "object") {
                val props = o.getJSONObject("properties"); val req = o.getJSONArray("required")
                assertEquals(props.length(), req.length()); assertFalse(o.getBoolean("additionalProperties"))
                props.keys().forEach { check(props.getJSONObject(it)) }
            }
            if (o.optString("type") == "array") check(o.getJSONObject("items"))
        }
        check(ScriptGen.schema())
    }

    @Test fun requestShapes() {
        val m = CoachModel("gemini-3.8-flash", "g", WireFormat.OPENAI_CHAT, null, null)
        val t = Coach.Target(provider = CoachProvider.GEMINI)
        val r = ScriptGen.request(m, key, ctx, 2, t)
        val b = JSONObject(r.body)
        assertTrue(r.url.endsWith("/chat/completions"))
        assertEquals("pulse_med_session", b.getJSONObject("response_format").getJSONObject("json_schema").getString("name"))
        assertTrue(b.getJSONArray("messages").getJSONObject(1).getString("content").contains("\"recovery_pct\":45"))
        val oa = JSONObject(ScriptGen.request(m, key, ctx, 0, Coach.Target(provider = CoachProvider.OPENAI)).body)
        assertTrue(oa.has("max_completion_tokens") && !oa.has("temperature") && !oa.has("response_format"))
        val anth = CoachModel("claude-x", "c", WireFormat.ANTHROPIC, null, null)
        val a = JSONObject(ScriptGen.request(anth, key, ctx, 1, Coach.Target(provider = CoachProvider.OPENCODE)).body)
        assertTrue(a.getString("system").contains("JSON schema"))
        assertTrue(ScriptGen.task(ctx).contains("at most ${ScriptGen.wordBudget(MedMode.CALM, 10)}"))
    }

    @Test fun parsesAValidReplyAndFencedJson() {
        val s = ScriptGen.parse("```json\n" + reply(good) + "\n```", ctx, "s1", "m")!!
        assertEquals(MedScript.Source.AI, s.source)
        assertEquals("Evening reset", s.title)
        assertEquals(SoundPreset.NIGHT_RAIN, s.sound)
        assertEquals(5, s.blocks.size)
        assertEquals(Phase.ARRIVE, (s.blocks.first() as Block.Talk).phase)
        assertEquals(0, (s.blocks[1] as Block.Breathe).cycles)
        assertEquals(600_000L, TimelineBuilder.build(s).totalMs)
    }

    @Test fun rejectsBadShapes() {
        assertNull(ScriptGen.parse("not json at all", ctx, "s"))
        assertNull(ScriptGen.parse(reply(JSONArray().put(talk("practice", "hi there"))), ctx, "s"))
        // Missing return.
        assertNull(ScriptGen.parse(reply(JSONArray().put(talk("arrive", "Welcome.")).put(breathe("calm46", 0))), ctx, "s"))
        // Body scan without a valid scan block.
        val bs = ctx.copy(mode = MedMode.BODY_SCAN, minutes = 12)
        assertNull(ScriptGen.parse(reply(good), bs, "s"))
    }

    @Test fun cleansLinesAndClampsValues() {
        assertEquals("Breathe in slowly.", ScriptGen.cleanLine("[softly] Breathe in <breath> slowly. 🙂"))
        assertNull(ScriptGen.cleanLine("(pause)"))
        assertNull(ScriptGen.cleanLine("This will cure your anxiety."))
        assertEquals("Treat yourself kindly.", ScriptGen.cleanLine("Treat yourself kindly."))
        assertTrue(ScriptGen.cleanLine("word ".repeat(80))!!.length <= ScriptGen.MAX_LINE + 1)
        val wild = JSONArray().put(talk("arrive", "Welcome.")).put(breathe("sleep478", 50)).put(breathe("nonsense", 40))
            .put(JSONObject().put("type", "silence").put("seconds", 99999)).put(talk("return", "Back."))
        val s = ScriptGen.parse(reply(wild), ctx, "s")!!
        val br = s.blocks.filterIsInstance<Block.Breathe>()
        assertTrue(br.all { it.patternId in MedMode.CALM.patterns })           // 4-7-8 isn't a Calm pattern
        assertTrue(br.all { it.cycles in 3..12 })
        assertEquals(600, s.blocks.filterIsInstance<Block.Silence>().single().minSec)
    }

    @Test fun overBudgetTrimsPracticeLines() {
        val many = (1..30).map { "Notice the breath moving gently in and out of the body, without changing it at all." }.toTypedArray()
        val r = JSONArray().put(talk("arrive", "Welcome.")).put(talk("practice", *many.take(5).toTypedArray())).put(talk("practice", *many.take(5).toTypedArray()))
            .put(talk("practice", *many.take(5).toTypedArray())).put(talk("return", "Back."))
        val s = ScriptGen.parse(reply(r), ctx.copy(minutes = 3), "s")!!
        val words = s.lines.sumOf { l -> l.split(' ').size }
        assertTrue(words <= ScriptGen.wordBudget(MedMode.CALM, 3))
        assertTrue(s.blocks.any { it is Block.Breathe })                      // a breath block is added when missing
    }

    @Test fun bodyScanRegionsValidatedAndOrdered() {
        val regs = JSONArray()
        listOf("CALVES", "HEAD", "SHOULDERS", "HEART", "CORE", "QUADS", "HEAD", "CHEST").forEach { regs.put(JSONObject().put("region", it).put("line", "Notice this area and let it soften.")) }
        val scan = JSONObject().put("type", "scan").put("phase", "practice").put("lines", JSONArray()).put("pattern", "").put("cycles", 0).put("seconds", 0).put("regions", regs)
        val bs = ctx.copy(mode = MedMode.BODY_SCAN, minutes = 12)
        val s = ScriptGen.parse(reply(JSONArray().put(talk("arrive", "Welcome.")).put(scan).put(talk("return", "Back."))), bs, "s")!!
        val steps = s.blocks.filterIsInstance<Block.Scan>().single().steps.map { it.region }
        assertEquals(listOf(Region.HEAD, Region.SHOULDERS, Region.CHEST, Region.CORE, Region.QUADS, Region.CALVES), steps)
    }

    @Test fun offlineScriptsAreValidForEveryMode() {
        MedMode.entries.forEach { m ->
            val s = OfflineScripts.build(ctx.copy(mode = m), "o")
            assertTrue(m.name, s.source != MedScript.Source.AI)
            if (m.voiced) {
                assertEquals(Phase.ARRIVE, (s.blocks.first() as Block.Talk).phase)
                assertEquals(Phase.RETURN, (s.blocks.last() as Block.Talk).phase)
                assertTrue(s.lines.all { ScriptGen.cleanLine(it) == it })
            }
        }
        // Different days → different wording somewhere.
        val a = OfflineScripts.build(ctx, "a").lines; val b = OfflineScripts.build(ctx.copy(date = date.plusDays(1)), "b").lines
        assertTrue(a != b)
    }

    private class Fake(val replies: MutableList<CoachHttp.Resp>) : CoachHttp {
        val bodies = mutableListOf<Pair<String, String>>()
        override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): CoachHttp.Resp { bodies += url to body; return replies.removeAt(0) }
        override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean) = CoachHttp.Resp(500, null)
    }
    private fun chat(content: String) = JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("role", "assistant").put("content", content)))).toString()

    @Test fun coachSuccessStepDownAndFallback() {
        val m = CoachModel("gemini-3.8-flash", "g", WireFormat.OPENAI_CHAT, null, null)
        val f = Fake(mutableListOf(CoachHttp.Resp(400, "{\"error\":{\"message\":\"response_format not supported\"}}"), CoachHttp.Resp(200, chat(reply(good)))))
        val ok = MedCoach(f).write(ctx, "id1", m, key, provider = CoachProvider.GEMINI)
        assertNull(ok.error); assertEquals(MedScript.Source.AI, ok.script.source)
        assertEquals(2, f.bodies.size)
        assertTrue(JSONObject(f.bodies[1].second).getJSONObject("response_format").getString("type") == "json_object")

        val bad = MedCoach(Fake(mutableListOf(CoachHttp.Resp(200, chat("sorry, I can't"))))).write(ctx, "id2", m, key, provider = CoachProvider.GEMINI)
        assertEquals(MedScript.Source.OFFLINE, bad.script.source); assertNotNull(bad.error)

        val noKey = MedCoach(Fake(mutableListOf())).write(ctx, "id3", m, null)
        assertEquals(MedScript.Source.OFFLINE, noKey.script.source)

        val f402 = Fake(mutableListOf(CoachHttp.Resp(402, "{}"), CoachHttp.Resp(200, chat(reply(good)))))
        val oc = MedCoach(f402).write(ctx, "id4", Coach.DEFAULT, "sk-oc-123456")
        assertEquals(MedScript.Source.AI, oc.script.source)
        assertTrue(f402.bodies[0].first != f402.bodies[1].first)            // the other OpenCode plan

        val timer = MedCoach(Fake(mutableListOf())).write(ctx.copy(mode = MedMode.OPEN), "id5", m, key)
        assertEquals(MedScript.Source.TIMER, timer.script.source)
    }
}
