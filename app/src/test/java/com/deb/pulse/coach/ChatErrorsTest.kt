package com.deb.pulse.coach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.1.1 (chat.md): billing / credit errors in Ask Pulse read as one plain message; every other error is unchanged. */
class ChatErrorsTest {
    @Test fun billingErrorsMapToThePlainMessage() {
        val m = Coach.MSG_NO_CREDIT
        assertEquals("Your AI provider is out of credit. Top up or switch provider in Settings → AI coach.", m)
        // Any 402, any provider.
        assertEquals(m, Coach.chatFailure(402, Coach.errorText(402, null)))
        for (p in CoachProvider.entries) assertEquals("$p", m, Coach.chatFailure(402, Coach.errorText(402, null, "m", provider = p)))
        // Deb's bubble: "insufficient funds" behind a non-402 status (was "Couldn't reach the coach (… insufficient funds) … try again").
        assertEquals(m, Coach.chatFailure(500, Coach.errorText(500, """{"error":{"message":"Upstream request failed: Insufficient account funds"}}""")))
        assertEquals(m, Coach.chatFailure(400, "400 · insufficient_funds"))
        assertEquals(m, Coach.chatFailure(403, "403 · Insufficient credits on this key"))
        assertEquals(m, Coach.chatFailure(200, "Insufficient balance"))
        assertEquals(m, Coach.chatFailure(429, Coach.errorText(429, """{"error":{"message":"You exceeded your current quota","type":"insufficient_quota"}}""", provider = CoachProvider.OPENAI)))
        assertEquals(m, Coach.chatFailure(503, "503 · Your credit balance is too low"))
    }

    @Test fun otherErrorsAreUnchanged() {
        assertEquals(Coach.MSG_401, Coach.chatFailure(401, Coach.errorText(401, null)))
        assertTrue(Coach.chatFailure(429, Coach.errorText(429, null)).startsWith(Coach.MSG_429))
        assertEquals("Couldn't reach the coach (500 · upstream down). Your data stays on the phone; try again in a moment.",
            Coach.chatFailure(500, Coach.errorText(500, """{"error":{"message":"upstream down"}}""")))
        assertTrue(Coach.chatFailure(-1, Coach.errorText(-1, null)).contains("no connection"))
        assertFalse(Coach.isBilling(500, "provider error"))
        // Settings → Test key keeps the specific per-provider text.
        assertEquals("402 · " + Coach.MSG_402, Coach.errorText(402, null))
    }

    /** An "insufficient funds" error inside the SSE stream fails at once (no pointless non-streaming retry). */
    @Test fun streamBillingErrorIsNotRetried() {
        var posts = 0
        val http = object : CoachHttp {
            override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): CoachHttp.Resp { posts++; return CoachHttp.Resp(500, null) }
            override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean): CoachHttp.Resp {
                onLine("data: {\"error\":{\"message\":\"insufficient funds\"}}"); return CoachHttp.Resp(200, null)
            }
        }
        val o = CoachClient(http).chat(Coach.DEFAULT, "sk-oc-test-123456789", "{}", emptyList(), "q") {}
        o as CoachClient.Outcome.Failed
        assertEquals(0, posts)
        assertEquals(Coach.MSG_NO_CREDIT, Coach.chatFailure(o.code, o.message))
    }
}
