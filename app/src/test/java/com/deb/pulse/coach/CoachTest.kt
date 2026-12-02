package com.deb.pulse.coach

import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.screens.Detail
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** v0.7 AI coach + Ask Pulse with a fake HTTP client: request shapes, redaction, parsing, fallback, caching, SSE. */
class CoachTest {
    private val key = "sk-oc-test-9f8e7d6c5b4a3210"
    private val zone = ZoneId.systemDefault()
    private val scores = ScoreEngine.computeAll(DemoData.generate(40, zone), UserProfile(), zone).takeLast(30)

    private class Fake(val replies: MutableList<CoachHttp.Resp>, val streamLines: List<String>? = null, val streamCode: Int = 200) : CoachHttp {
        val posts = mutableListOf<Triple<String, Map<String, String>, String>>()
        val streams = mutableListOf<Triple<String, Map<String, String>, String>>()
        override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): CoachHttp.Resp {
            posts += Triple(url, headers, body); return replies.removeAt(0)
        }
        override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean): CoachHttp.Resp {
            streams += Triple(url, headers, body)
            if (streamCode !in 200..299) return CoachHttp.Resp(streamCode, "{\"error\":{\"message\":\"bad\"}}")
            for (l in streamLines.orEmpty()) if (!onLine(l)) break
            return CoachHttp.Resp(200, null)
        }
    }

    /** Answers by URL: [byUrl] maps a base URL to the status it returns (200 = a valid reply). */
    private class Router(val byUrl: Map<String, Int>, val okBody: String, val streamLines: List<String> = emptyList()) : CoachHttp {
        val calls = mutableListOf<Pair<String, Map<String, String>>>()
        private fun code(url: String) = byUrl[url] ?: 404
        private val e402 = "{\"error\":{\"type\":\"server_error\",\"message\":\"Upstream request failed: Insufficient account funds\"}}"
        override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): CoachHttp.Resp {
            calls += url to headers; val c = code(url); return CoachHttp.Resp(c, if (c == 200) okBody else e402)
        }
        override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean): CoachHttp.Resp {
            calls += url to headers; val c = code(url)
            if (c != 200) return CoachHttp.Resp(c, e402)
            for (l in streamLines) if (!onLine(l)) break
            return CoachHttp.Resp(200, null)
        }
    }

    private fun chatReply(content: String) = CoachHttp.Resp(200, JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("role", "assistant").put("content", content)))).toString())
    private val goodNote = """{"today":"Recovery is 62 % thanks to an HRV of 58 ms above your 52 ms baseline. Aim for a strain of 10-13 today and be in bed by 22:45.","strain_target":"10-13","bedtime":"22:45","meanings":{"hrv":"HRV 58 ms is above your usual 52 ms, a good sign.","bogus":"ignored"}}"""

    @Test fun openAiRequestShape() {
        val summary = CoachSummary.build(scores).toString()
        val r = Coach.noteRequest(Coach.DEFAULT, key, summary)
        assertEquals("https://opencode.ai/inference/go/openai/v1/chat/completions", r.url) // Go is the default plan
        assertEquals("https://opencode.ai/inference/openai/v1/chat/completions", Coach.noteRequest(Coach.DEFAULT, key, summary, t = Coach.Target(CoachPlan.ZEN)).url)
        assertEquals("Bearer $key", r.headers["Authorization"])
        val b = JSONObject(r.body)
        assertEquals("glm-5.3-flash", b.getString("model"))
        assertEquals(400, b.getInt("max_tokens"))
        val msgs = b.getJSONArray("messages")
        assertEquals("system", msgs.getJSONObject(0).getString("role"))
        val sys = msgs.getJSONObject(0).getString("content")
        assertTrue(sys.contains("not medical advice")); assertTrue(sys.contains("approximations")); assertTrue(sys.contains("never invent"))
        assertTrue(msgs.getJSONObject(1).getString("content").contains("\"recovery\""))
        val rf = b.getJSONObject("response_format")
        assertEquals("json_schema", rf.getString("type"))
        assertTrue(rf.getJSONObject("json_schema").getBoolean("strict"))
        assertFalse(r.body.contains(key)) // the key is a header, never in the body
    }

    @Test fun onlyPaidModelsOffered() {
        assertEquals(listOf("glm-5.3-flash", "deepseek-v4.1-flash"), Coach.MODELS.map { it.id })
        assertEquals("glm-5.3-flash", Coach.model("big-pickle").id)
        assertEquals("glm-5.3-flash", Coach.model("kimi-k2-free").id)
        assertEquals("kimi-k2.6", Coach.model(" kimi-k2.6 ").id)
        assertEquals(WireFormat.OPENAI_CHAT, Coach.model("kimi-k2.6").format)
        assertEquals("https://opencode.ai/inference/go/openai/v1/chat/completions", Coach.model(null).url())
        assertEquals("https://opencode.ai/inference/go/openai/v1/chat/completions", Coach.model("deepseek-v4.1-flash").url(CoachPlan.GO))
        assertEquals("https://opencode.ai/inference/openai/v1/chat/completions", Coach.model(null).url(CoachPlan.ZEN))
    }

    @Test fun anthropicRequestShapeForCustomAnthropicModel() {
        val m = Coach.model("qwen3.8-flash", WireFormat.ANTHROPIC)
        assertEquals(WireFormat.ANTHROPIC, m.format)
        val r = Coach.noteRequest(m, key, "{}", jsonMode = 1)
        assertEquals("https://opencode.ai/inference/go/anthropic/v1/messages", r.url)
        assertEquals("https://opencode.ai/inference/anthropic/v1/messages", Coach.noteRequest(m, key, "{}", jsonMode = 1, t = Coach.Target(CoachPlan.ZEN)).url)
        assertEquals(key, r.headers["x-api-key"]); assertNull(r.headers["Authorization"]); assertEquals("2023-06-01", r.headers["anthropic-version"])
        val b = JSONObject(r.body)
        assertTrue(b.getString("system").contains("not medical advice"))
        assertTrue(b.getString("system").contains("JSON schema"))
        assertEquals("user", b.getJSONArray("messages").getJSONObject(0).getString("role"))
        assertFalse(b.has("response_format"))
        // Anthropic reply text is joined from text blocks.
        assertEquals("hi there", Coach.replyText(WireFormat.ANTHROPIC, """{"content":[{"type":"text","text":"hi "},{"type":"text","text":"there"}]}"""))
        // Custom ids use chat/completions; DeepSeek too.
        assertEquals(WireFormat.OPENAI_CHAT, Coach.model("kimi-k2.6").format)
        assertEquals(WireFormat.OPENAI_CHAT, Coach.model("deepseek-v4.1-flash").format)
        assertEquals(Coach.DEFAULT, Coach.model("  "))
    }

    @Test fun keyNeverReachesLogsEvenWhenTheServerEchoesIt() {
        val logs = mutableListOf<String>()
        val fake = Fake(mutableListOf(CoachHttp.Resp(401, """{"error":{"type":"server_error","message":"Upstream request failed: Invalid credential $key"}}""")))
        val r = CoachClient(fake) { logs += it }.testKey(Coach.DEFAULT, key)
        assertTrue(r is CoachClient.Outcome.Failed)
        r as CoachClient.Outcome.Failed
        assertEquals(401, r.code)
        assertTrue(r.message.startsWith("401"))
        assertFalse(r.message.contains(key))
        assertTrue(logs.isNotEmpty())
        logs.forEach { assertFalse(it, it.contains(key)); assertFalse(it.contains("9f8e7d6c")) }
        assertEquals("Bearer ••••", Redact.scrub("Bearer abcdefghijkl", null))
        assertEquals("•••• 3210", Redact.mask(key))
        // The test call is tiny.
        assertEquals(5, JSONObject(fake.posts.single().third).getInt("max_tokens"))
    }

    @Test fun parsesAndValidatesTheNote() {
        val n = Coach.parseNote("```json\n$goodNote\n```")!!
        assertEquals("10-13", n.strainTarget); assertEquals("22:45", n.bedtime)
        assertEquals(setOf("hrv"), n.meanings.keys) // unknown keys dropped
        assertNull(Coach.parseNote("""{"today":"short","strain_target":"1","bedtime":"22:00","meanings":{}}"""))
        assertNull(Coach.parseNote(goodNote.replace("22:45\",\"meanings", "late tonight\",\"meanings")))
        assertNull(Coach.parseNote("not json at all"))
        val ok = CoachClient(Fake(mutableListOf(chatReply(goodNote)))).dailyNote(Coach.DEFAULT, key, "{}")
        assertEquals(CoachNote.Source.AI, (ok as CoachClient.Outcome.Ok).value.source)
        assertEquals("glm-5.3-flash", ok.value.model)
    }

    @Test fun stepsDownWhenStrictSchemaIsRejected() {
        val fake = Fake(mutableListOf(CoachHttp.Resp(400, """{"error":{"message":"response_format json_schema not supported"}}"""), chatReply(goodNote)))
        val r = CoachClient(fake).dailyNote(Coach.DEFAULT, key, "{}")
        assertTrue(r is CoachClient.Outcome.Ok)
        assertEquals("json_schema", JSONObject(fake.posts[0].third).getJSONObject("response_format").getString("type"))
        assertEquals("json_object", JSONObject(fake.posts[1].third).getJSONObject("response_format").getString("type"))
    }

    @Test fun fallsBackToRulesOnErrorOrNoKey() {
        listOf(CoachHttp.Resp(500, null), CoachHttp.Resp(-1, null, "UnknownHostException"), CoachHttp.Resp(-2, null, "timeout"), chatReply("I can't do JSON")).forEach { resp ->
            val r = CoachClient(Fake(mutableListOf(resp))).dailyNote(Coach.DEFAULT, key, "{}")
            assertTrue(r is CoachClient.Outcome.Failed)
        }
        assertEquals("timed out", Coach.errorText(-2, null)); assertEquals("no connection", Coach.errorText(-1, null))
        val rules = RuleCoach.note(scores)
        assertEquals(CoachNote.Source.RULES, rules.source)
        assertTrue(rules.today.contains(rules.strainTarget)); assertTrue(rules.today.contains(rules.bedtime))
        assertTrue(Regex("""\d{2}:\d{2}""").matches(rules.bedtime))
        assertEquals("14–17", RuleCoach.strainTarget(80)); assertEquals("10–13", RuleCoach.strainTarget(50)); assertEquals("5–9", RuleCoach.strainTarget(20))
        assertTrue(RuleCoach.meanings(scores).keys.containsAll(listOf("recovery", "sleep", "steps")))
        // No key: the client doesn't even try.
        assertTrue(CoachClient(Fake(mutableListOf())).testKey(Coach.DEFAULT, "") is CoachClient.Outcome.Failed)
    }

    @Test fun cachingRules() {
        val ai = Coach.parseNote(goodNote)!!
        val rules = RuleCoach.note(scores)
        assertEquals(CoachPolicy.Action.USE_CACHED, CoachPolicy.decide(ai, aiReady = true, refreshing = false, force = false, msSinceLastAttempt = Long.MAX_VALUE))
        assertEquals(CoachPolicy.Action.GENERATE, CoachPolicy.decide(ai, true, false, force = true, msSinceLastAttempt = 0))
        assertEquals(CoachPolicy.Action.GENERATE, CoachPolicy.decide(rules, true, false, false, Long.MAX_VALUE)) // upgrade a rule note once a key works
        assertEquals(CoachPolicy.Action.RULES, CoachPolicy.decide(null, aiReady = false, refreshing = false, force = false, msSinceLastAttempt = Long.MAX_VALUE))
        assertEquals(CoachPolicy.Action.RULES, CoachPolicy.decide(null, true, refreshing = true, force = false, msSinceLastAttempt = Long.MAX_VALUE)) // scores not final
        assertEquals(CoachPolicy.Action.RULES, CoachPolicy.decide(null, true, false, false, msSinceLastAttempt = 60_000)) // a failure retries only every 30 min
        // Room row codec + input hash (keyed by date + hash).
        assertEquals(ai.copy(model = null), CoachNote.fromJson(ai.toJson()))
        val s1 = CoachSummary.build(scores).toString(); val s2 = CoachSummary.build(scores).toString()
        assertEquals(CoachSummary.hash(s1), CoachSummary.hash(s2))
        assertFalse(CoachSummary.hash(s1) == CoachSummary.hash(CoachSummary.build(scores.dropLast(1)).toString()))
    }

    @Test fun summaryIsCompactAndAnonymous() {
        val w = listOf(WorkoutBrief(scores.last().date, "Push day", 55, 18, 6400.0, 9.1))
        val s = CoachSummary.build(scores, w, extras = mapOf("pulse_age" to JSONObject().put("age", 26.4))).toString()
        listOf("Debangshu", "@", "gmail", "account", "deviceId").forEach { assertFalse(it, s.contains(it)) }
        val o = JSONObject(s)
        listOf("recovery", "hrv_ms", "resting_hr_bpm", "sleep", "strain", "steps", "trend_7d", "workouts_7d", "pulse_age").forEach { assertTrue(it, o.has(it)) }
        assertEquals(7, o.getJSONObject("trend_7d").getJSONArray("hrv_ms").length())
        assertTrue(s.length < 4000)
        // Missing values are null, never invented.
        val empty = CoachSummary.build(scores.map { it.copy(spo2 = null) }).toString()
        assertTrue(JSONObject(empty).isNull("spo2_pct"))
        val ctx = CoachSummary.chatContext(scores, w, Detail.STRAIN)
        assertEquals("strain", ctx.getString("focus"))
        assertEquals(30, ctx.getJSONArray("days_30").length())
    }

    @Test fun chatRequestCarriesHistoryAndContext() {
        val hist = listOf(Coach.Msg("user", "How did I sleep?"), Coach.Msg("assistant", "9:06 asleep."))
        val r = Coach.chatRequest(Coach.DEFAULT, key, """{"focus":"sleep"}""", hist, "And HRV?", stream = true)
        val b = JSONObject(r.body)
        assertTrue(b.getBoolean("stream"))
        assertEquals(Coach.CHAT_MAX_TOKENS, b.getInt("max_tokens")) // v1.3.2: 1600 (was 600, cut replies off)
        val m = b.getJSONArray("messages")
        assertEquals(4, m.length())
        assertTrue(m.getJSONObject(0).getString("content").contains("\"focus\":\"sleep\""))
        assertTrue(m.getJSONObject(0).getString("content").contains("not medical advice"))
        assertEquals(listOf("system", "user", "assistant", "user"), (0 until 4).map { m.getJSONObject(it).getString("role") })
        assertEquals("And HRV?", m.getJSONObject(3).getString("content"))
        // Long histories are trimmed to the last 16 turns.
        val long = (1..40).map { Coach.Msg(if (it % 2 == 0) "assistant" else "user", "m$it") }
        assertEquals(18, JSONObject(Coach.chatRequest(Coach.DEFAULT, key, "{}", long, "q", false).body).getJSONArray("messages").length())
    }

    @Test fun sseParsing() {
        assertEquals(Sse.Event.Delta("Hel"), Sse.parse("""data: {"choices":[{"delta":{"content":"Hel"}}]}""", WireFormat.OPENAI_CHAT))
        assertEquals(Sse.Event.Done, Sse.parse("data: [DONE]", WireFormat.OPENAI_CHAT))
        assertEquals(Sse.Event.Skip, Sse.parse(": keep-alive", WireFormat.OPENAI_CHAT))
        assertEquals(Sse.Event.Skip, Sse.parse("""data: {"choices":[{"delta":{"role":"assistant"}}]}""", WireFormat.OPENAI_CHAT))
        assertEquals(Sse.Event.Done, Sse.parse("""data: {"choices":[{"delta":{},"finish_reason":"stop"}]}""", WireFormat.OPENAI_CHAT))
        assertTrue(Sse.parse("""data: {"error":{"message":"overloaded"}}""", WireFormat.OPENAI_CHAT) is Sse.Event.Error)
        assertEquals(Sse.Event.Delta("lo"), Sse.parse("""data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"lo"}}""", WireFormat.ANTHROPIC))
        assertEquals(Sse.Event.Done, Sse.parse("""data: {"type":"message_stop"}""", WireFormat.ANTHROPIC))
        assertEquals(Sse.Event.Skip, Sse.parse("event: content_block_delta", WireFormat.ANTHROPIC))
    }

    @Test fun chatStreamsAndFallsBackToNonStreaming() {
        val lines = listOf("data: {\"choices\":[{\"delta\":{\"content\":\"Your sleep \"}}]}", "", "data: {\"choices\":[{\"delta\":{\"content\":\"was steady.\"}}]}", "data: [DONE]")
        val got = StringBuilder()
        val logs = mutableListOf<String>()
        val ok = CoachClient(Fake(mutableListOf(), lines)) { logs += it }.chat(Coach.DEFAULT, key, "{}", emptyList(), "q") { got.append(it) }
        assertEquals("Your sleep was steady.", (ok as CoachClient.Outcome.Ok).value)
        assertEquals("Your sleep was steady.", got.toString())
        // Stream rejected (e.g. a proxy without SSE) → one plain call.
        val fake = Fake(mutableListOf(chatReply("Plain answer.")), streamCode = 500)
        val r = CoachClient(fake) { logs += it }.chat(Coach.DEFAULT, key, "{}", emptyList(), "q") {}
        assertEquals("Plain answer.", (r as CoachClient.Outcome.Ok).value)
        assertFalse(JSONObject(fake.posts.single().third).optBoolean("stream", false))
        logs.forEach { assertFalse(it.contains(key)) }
        // A rejected key isn't retried.
        val bad = Fake(mutableListOf(), streamCode = 401)
        assertTrue(CoachClient(bad).chat(Coach.DEFAULT, key, "{}", emptyList(), "q") {} is CoachClient.Outcome.Failed)
        assertTrue(bad.posts.isEmpty())
        assertNotNull(Coach.costCents(Coach.DEFAULT, 1500, 300))
    }

    // ------------------------------------------------------------------------------------------- v0.7.1 OpenCode Go

    private val go = CoachPlan.GO.chatUrl
    private val zen = CoachPlan.ZEN.chatUrl
    private val okTest = """{"model":"glm-5.3-flash","choices":[{"message":{"role":"assistant","content":"OK"}}]}"""

    @Test fun planDefaultsAndStoredIds() {
        assertEquals(CoachPlan.GO, CoachPlan.DEFAULT)
        assertEquals(CoachPlan.GO, CoachPlan.of(null))       // 0.7.0 installs never stored a plan → Go
        assertEquals(CoachPlan.GO, CoachPlan.of("garbage"))
        assertEquals(CoachPlan.ZEN, CoachPlan.of("zen"))
        assertEquals(CoachPlan.ZEN, CoachPlan.GO.other); assertEquals(CoachPlan.GO, CoachPlan.ZEN.other)
        assertEquals("https://opencode.ai/inference/go/openai/v1/chat/completions", Coach.GO_CHAT_URL)
        assertEquals("https://opencode.ai/inference/go/v1/models", Coach.GO_MODELS_URL)
    }

    @Test fun planRoutesChatNotesStreamingAndTest() {
        for (plan in CoachPlan.entries) {
            val r = Router(mapOf(plan.chatUrl to 200), okTest)
            assertTrue(CoachClient(r).testKey(Coach.DEFAULT, key, plan) is CoachClient.Outcome.Ok)
            val rn = Router(mapOf(plan.chatUrl to 200), chatReply(goodNote).body!!)
            assertTrue(CoachClient(rn).dailyNote(Coach.DEFAULT, key, "{}", plan) is CoachClient.Outcome.Ok)
            val rc = Router(mapOf(plan.chatUrl to 200), okTest, listOf("data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}", "data: [DONE]"))
            val c = CoachClient(rc).chat(Coach.DEFAULT, key, "{}", emptyList(), "q", plan) {}
            assertEquals(plan, (c as CoachClient.Outcome.Ok).plan); assertFalse(c.switched)
            (r.calls + rn.calls + rc.calls).forEach { assertEquals(plan.chatUrl, it.first) }
        }
    }

    @Test fun a402FallsBackOnceToTheOtherPlanAndSaysSo() {
        // Deb's case: Go subscription, but the app called the Zen endpoint (no Console balance) → 402, then Go answers.
        val r = Router(mapOf(zen to 402, go to 200), okTest)
        val o = CoachClient(r).testKey(Coach.DEFAULT, key, CoachPlan.ZEN)
        o as CoachClient.Outcome.Ok
        assertEquals(CoachPlan.GO, o.plan); assertTrue(o.switched)
        assertEquals("OK · OpenCode Go · glm-5.3-flash (switched plan)", o.value)
        assertEquals(listOf(zen, go), r.calls.map { it.first })
        // Streaming chat: 402 on the stream → straight to the other plan's stream, no non-streaming retry on the 402 plan.
        val rc = Router(mapOf(zen to 402, go to 200), okTest, listOf("data: {\"choices\":[{\"delta\":{\"content\":\"Fine.\"}}]}", "data: [DONE]"))
        val c = CoachClient(rc).chat(Coach.DEFAULT, key, "{}", emptyList(), "q", CoachPlan.ZEN) {}
        assertEquals("Fine.", (c as CoachClient.Outcome.Ok).value); assertEquals(CoachPlan.GO, c.plan); assertTrue(c.switched)
        assertEquals(listOf(zen, go), rc.calls.map { it.first })
        // Notes too.
        val rn = Router(mapOf(go to 402, zen to 200), chatReply(goodNote).body!!)
        val n = CoachClient(rn).dailyNote(Coach.DEFAULT, key, "{}", CoachPlan.GO)
        assertEquals(CoachPlan.ZEN, (n as CoachClient.Outcome.Ok).plan)
        // Both 402 → exactly one retry, and the user sees the plan hint (no "try again in a moment").
        val both = Router(mapOf(zen to 402, go to 402), okTest)
        val f = CoachClient(both).testKey(Coach.DEFAULT, key, CoachPlan.GO)
        f as CoachClient.Outcome.Failed
        assertEquals(402, f.code); assertEquals(2, both.calls.size)
        assertEquals("402 · " + Coach.MSG_402, f.message)
        // v1.1.1 (chat.md): Ask Pulse shows one plain message for every billing / credit error (was MSG_402 here).
        assertEquals(Coach.MSG_NO_CREDIT, Coach.chatFailure(f.code, f.message))
        assertFalse(Coach.chatFailure(f.code, f.message).contains("try again"))
        // Other errors are not retried on the other plan.
        val e401 = Router(mapOf(go to 401), okTest)
        assertTrue(CoachClient(e401).testKey(Coach.DEFAULT, key, CoachPlan.GO) is CoachClient.Outcome.Failed)
        assertEquals(1, e401.calls.size)
    }

    @Test fun sendsUserAgentAndSessionHeaders() {
        val r = Router(mapOf(go to 200), okTest, listOf("data: [DONE]"))
        val cl = CoachClient(r, Coach.userAgent("0.8.0"))
        cl.testKey(Coach.DEFAULT, key, CoachPlan.GO, "pulse-test-1")
        cl.chat(Coach.DEFAULT, key, "{}", emptyList(), "q", CoachPlan.GO, Coach.chatSession("abc")) {}
        cl.dailyNote(Coach.DEFAULT, key, "{}", CoachPlan.GO, Coach.noteSession("2026-10-27", "0123456789abcdef"))
        r.calls.forEach { (_, h) -> assertEquals("Pulse/0.8.0 (Android)", h["User-Agent"]) }
        assertEquals("pulse-test-1", r.calls[0].second["x-opencode-session"])
        // The chat thread keeps one session across the stream and its non-streaming fallback.
        assertEquals(setOf("pulse-chat-abc"), r.calls.filter { it.second["x-opencode-session"]?.startsWith("pulse-chat") == true }.map { it.second["x-opencode-session"] }.toSet())
        assertTrue(r.calls.count { it.second["x-opencode-session"] == "pulse-chat-abc" } >= 2)
        assertEquals("pulse-note-2026-10-27-01234567", r.calls.last().second["x-opencode-session"])
        // Anthropic format too; a null session sends no header.
        val h = Coach.headers(Coach.model("qwen3.8-flash", WireFormat.ANTHROPIC), key, Coach.Target(CoachPlan.GO, null))
        assertEquals("Pulse/1.0.1 (Android)", h["User-Agent"]); assertNull(h["x-opencode-session"])
        assertEquals("Pulse/1.0.1 (Android)", Coach.userAgent())
    }

    @Test fun friendlierErrors() {
        assertEquals("401 · " + Coach.MSG_401, Coach.errorText(401, """{"error":{"message":"Invalid credential"}}"""))
        assertEquals("402 · " + Coach.MSG_402, Coach.errorText(402, """{"error":{"message":"Upstream request failed: Insufficient account funds"}}"""))
        assertEquals("403 · " + Coach.MSG_403_REGION, Coach.errorText(403, """{"error":{"message":"Model not available in your allowed regions"}}""", "deepseek-v4.1-flash"))
        assertEquals("403 · " + Coach.MSG_403_REGION, Coach.errorText(403, null, "deepseek-v4.1-flash"))
        assertEquals("403 · " + Coach.MSG_403, Coach.errorText(403, null, "glm-5.3-flash"))
        // 429: reset time from Retry-After (seconds) or the body.
        val now = 1_793_094_722_000L
        assertEquals("resets in 2 h 10 min", Coach.resetHint(mapOf("Retry-After" to "7800"), null, now))
        assertEquals("resets in 5 min", Coach.resetHint(emptyMap(), """{"error":{"message":"limit","reset_at":${now / 1000 + 300}}}""", now))
        assertNull(Coach.resetHint(emptyMap(), """{"error":{"message":"limit"}}""", now))
        assertTrue(Coach.errorText(429, null, headers = mapOf("retry-after" to "600")).startsWith("429 · OpenCode Go usage limit reached. It resets in 10 min"))
        assertTrue(Coach.errorText(429, null).contains("5-hour"))
        listOf(401, 402, 403, 429).forEach { c -> assertFalse(Coach.chatFailure(c, Coach.errorText(c, null)).contains("try again")) }
        assertTrue(Coach.chatFailure(500, Coach.errorText(500, null)).contains("try again in a moment"))
        assertTrue(Coach.chatFailure(-1, Coach.errorText(-1, null)).contains("no connection"))
    }

    @Test fun keyNeverInErrorsOrLogsAcrossTheFallback() {
        val logs = mutableListOf<String>()
        val echo = object : CoachHttp {
            override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int) =
                CoachHttp.Resp(402, """{"error":{"message":"Insufficient account funds for key $key (${headers["Authorization"]})"}}""")
            override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean) =
                CoachHttp.Resp(402, """{"error":{"message":"no funds ${headers["Authorization"]}"}}""")
        }
        val cl = CoachClient(echo) { logs += it }
        val outs = listOf(cl.testKey(Coach.DEFAULT, key, CoachPlan.GO), cl.dailyNote(Coach.DEFAULT, key, "{}", CoachPlan.ZEN), cl.chat(Coach.DEFAULT, key, "{}", emptyList(), "q", CoachPlan.GO) {})
        outs.forEach { o -> o as CoachClient.Outcome.Failed; assertEquals(402, o.code); assertFalse(o.message.contains(key)); assertFalse(o.message.contains("9f8e7d6c")) }
        assertTrue(logs.any { it.contains("retrying once") })
        logs.forEach { assertFalse(it, it.contains(key)); assertFalse(it, it.contains("9f8e7d6c")); assertFalse(it, it.contains("Bearer sk")) }
        assertEquals("•••• 3210", Redact.mask(key))
    }
}
