package com.deb.pulse.coach

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.3.2 (coach.md): Deb's reply ended "...heavy hinging because your lower back is". Cause: max_tokens 600 (a thinking
 * model spends part of it) and the length stop was never noticed. Now: 1,600 / 2,400 tokens, finish_reason "length" /
 * stop_reason "max_tokens" is read, the reply is continued automatically once, and a still-cut reply says so.
 */
class ChatTruncationTest {
    private val key = "sk-oc-test-0123456789abcdef"

    /** Each stream call plays the next script; non-streaming posts answer [postBody]. */
    private class Scripted(val scripts: MutableList<List<String>>, val postBody: String? = null, val code: Int = 200) : CoachHttp {
        val streams = mutableListOf<String>()
        val posts = mutableListOf<String>()
        override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): CoachHttp.Resp { posts += body; return CoachHttp.Resp(200, postBody) }
        override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean): CoachHttp.Resp {
            streams += body
            val s = if (scripts.isEmpty()) emptyList() else scripts.removeAt(0)
            for (l in s) if (!onLine(l)) break
            return CoachHttp.Resp(code, null)
        }
    }

    private fun d(t: String) = "data: " + JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("delta", JSONObject().put("content", t)))).toString()
    private fun fin(r: String, t: String? = null) = "data: " + JSONObject().put("choices", org.json.JSONArray().put(JSONObject()
        .put("delta", if (t != null) JSONObject().put("content", t) else JSONObject()).put("finish_reason", r))).toString()

    @Test fun budgetIsLargerAndVisualLarger() {
        val plain = JSONObject(Coach.chatRequest(Coach.DEFAULT, key, "{}", emptyList(), "q", stream = true).body)
        val visual = JSONObject(Coach.chatRequest(Coach.DEFAULT, key, "{}", emptyList(), "q", stream = true, style = ReplyStyle.VISUAL).body)
        assertEquals(1600, plain.getInt("max_tokens")); assertEquals(2400, visual.getInt("max_tokens"))
        val sysPlain = plain.getJSONArray("messages").getJSONObject(0).getString("content")
        val sysVisual = visual.getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(sysPlain.contains("no markdown, no lists")); assertTrue(sysPlain.contains("Reply style: PLAIN"))
        assertFalse(sysVisual.contains("no markdown, no lists")); assertTrue(sysVisual.contains("```pulse"))
        assertTrue(sysPlain.contains("\"type\":\"routine\"") && sysPlain.contains("\"type\":\"mealplan\""))
    }

    @Test fun stopReasonsAreRead() {
        assertEquals("length", Sse.stopReason(fin("length"), WireFormat.OPENAI_CHAT))
        assertEquals("stop", Sse.stopReason(fin("stop"), WireFormat.OPENAI_CHAT))
        assertEquals(null, Sse.stopReason(d("hi"), WireFormat.OPENAI_CHAT))
        // the finish reason can ride on the chunk with the last text: parse() reports the text, stopReason() the stop
        assertEquals(Sse.Event.Delta("is"), Sse.parse(fin("length", "is"), WireFormat.OPENAI_CHAT))
        assertEquals("length", Sse.stopReason(fin("length", "is"), WireFormat.OPENAI_CHAT))
        assertEquals("length", Sse.stopReason("""data: {"type":"message_delta","delta":{"stop_reason":"max_tokens"}}""", WireFormat.ANTHROPIC))
        assertEquals("end_turn", Sse.stopReason("""data: {"type":"message_delta","delta":{"stop_reason":"end_turn"}}""", WireFormat.ANTHROPIC))
        assertEquals("length", Coach.replyStop(WireFormat.OPENAI_CHAT, """{"choices":[{"message":{"content":"x"},"finish_reason":"length"}]}"""))
        assertEquals("length", Coach.replyStop(WireFormat.ANTHROPIC, """{"content":[{"type":"text","text":"x"}],"stop_reason":"max_tokens"}"""))
    }

    @Test fun lengthStopIsContinuedAutomatically() {
        val http = Scripted(mutableListOf(
            listOf(d("Skip heavy hinging because your lower "), fin("length", "back is")),
            listOf(d("is still recovering from Thursday's deadlifts."), fin("stop"), "data: [DONE]"),
        ))
        val got = StringBuilder()
        val r = CoachClient(http).chatFull(Coach.DEFAULT, key, "{}", emptyList(), "How should I plan the day?") { got.append(it) }
        val v = (r as CoachClient.Outcome.Ok).value
        assertEquals("Skip heavy hinging because your lower back is still recovering from Thursday's deadlifts.", v.text)
        assertFalse(v.truncated)
        assertEquals(2, http.streams.size)
        // the continuation sends the partial answer back as an assistant turn plus the continue prompt
        val msgs = JSONObject(http.streams[1]).getJSONArray("messages")
        val n = msgs.length()
        assertEquals("assistant", msgs.getJSONObject(n - 2).getString("role"))
        // its possibly half-written last word is dropped first, so the model restarts on a word boundary
        assertEquals("Skip heavy hinging because your lower back", msgs.getJSONObject(n - 2).getString("content"))
        assertEquals(RichReply.CONTINUE_PROMPT, msgs.getJSONObject(n - 1).getString("content"))
        assertEquals("How should I plan the day?", msgs.getJSONObject(n - 3).getString("content"))
    }

    @Test fun stillCutAfterAutoContinueIsMarkedTruncated() {
        val http = Scripted(mutableListOf(listOf(d("Part one "), fin("length")), listOf(d("part two "), fin("length"))))
        val r = CoachClient(http).chatFull(Coach.DEFAULT, key, "{}", emptyList(), "q") {}
        val v = (r as CoachClient.Outcome.Ok).value
        assertTrue(v.truncated); assertEquals("Part one part two ", v.text)
        // the plain chat() wrapper still returns the text (callers before 1.3.2)
        val http2 = Scripted(mutableListOf(listOf(d("Done."), fin("stop"))))
        assertEquals("Done.", (CoachClient(http2).chat(Coach.DEFAULT, key, "{}", emptyList(), "q") {} as CoachClient.Outcome.Ok).value)
    }

    @Test fun manualContinueStartsFromPartial() {
        val http = Scripted(mutableListOf(listOf(d("is recovering."), fin("stop"))))
        val r = CoachClient(http).chatFull(Coach.DEFAULT, key, "{}", emptyList(), "q", partial = "Your lower back is", autoContinues = 0) {}
        assertEquals("Your lower back is recovering.", (r as CoachClient.Outcome.Ok).value.text)
        assertFalse(r.value.truncated)
    }

    @Test fun brokenStreamAfterTextIsIncompleteNotSilent() {
        // the stream drops (no finish reason, no [DONE], error status after some text)
        val http = Scripted(mutableListOf(listOf(d("Half an ans")), listOf(d("wer, now whole."), fin("stop"))), code = 200)
        val r = CoachClient(http).chatFull(Coach.DEFAULT, key, "{}", emptyList(), "q") {}
        // with HTTP 200 and no stop reason the text is accepted as is (some providers never send one)
        assertEquals("Half an ans", (r as CoachClient.Outcome.Ok).value.text)
        val broken = object : CoachHttp {
            var n = 0
            override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int) = CoachHttp.Resp(500, null)
            override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean): CoachHttp.Resp {
                n++
                return if (n == 1) { onLine(d("Half an ans")); CoachHttp.Resp(-2, null, "timeout") } else { onLine(d("answer, now whole.")); onLine(fin("stop")); CoachHttp.Resp(200, null) }
            }
        }
        val r2 = CoachClient(broken).chatFull(Coach.DEFAULT, key, "{}", emptyList(), "q") {}
        val v = (r2 as CoachClient.Outcome.Ok).value
        assertFalse(v.truncated); assertEquals("Half an answer, now whole.", v.text)
    }

    @Test fun nonStreamingFallbackReadsLength() {
        val http = Scripted(mutableListOf(), postBody = """{"choices":[{"message":{"content":"Cut here"},"finish_reason":"length"}]}""", code = 500)
        val r = CoachClient(http).chatFull(Coach.DEFAULT, key, "{}", emptyList(), "q", autoContinues = 0) {}
        assertTrue((r as CoachClient.Outcome.Ok).value.truncated)
    }

    @Test fun joinTrimsOverlap() {
        assertEquals("your lower back is tight.", ChatReply.join("your lower back is", "back is tight."))
        assertEquals("your lower back is tight.", ChatReply.join("your lower back is", "tight."))
        assertEquals("ends here. Next one.", ChatReply.join("ends here.", "Next one."))
        assertEquals("a\n\n## Plan", ChatReply.join("a\n\n", "## Plan"))
        assertEquals("x", ChatReply.join("", "x"))
        assertEquals("Half an answer", ChatReply.join("Half an", "answer"))
        assertEquals("Half an", ChatReply.trimForContinue("Half an ans"))
        assertEquals("Part one ", ChatReply.trimForContinue("Part one "))
        assertEquals("Done.", ChatReply.trimForContinue("Done."))
    }
}
