package com.deb.pulse.live

import com.deb.pulse.coach.Redact
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/** Pure-JVM tests for the Gemini Live wire protocol (encode + decode). */
class LiveProtocolTest {

    private fun obj(s: String) = JSONObject(s)

    // ---- constants / model id (re-checked against the docs' model list on 2026-11-14) --------------------

    @Test fun modelIdIsTheDocsDefaultLiveModel() {
        assertEquals("gemini-3.8-live", LiveProtocol.MODEL_ID)
        assertEquals("models/gemini-3.8-live", LiveProtocol.MODEL)
        assertTrue(LiveProtocol.WS_ENDPOINT.startsWith("wss://generativelanguage.googleapis.com/ws/"))
        assertTrue(LiveProtocol.WS_ENDPOINT.endsWith("GenerativeService.BidiGenerateContent"))
        assertEquals("audio/pcm;rate=16000", LiveProtocol.AUDIO_IN_MIME)
        assertEquals("image/jpeg", LiveProtocol.VIDEO_MIME)
        assertEquals(24_000, LiveProtocol.AUDIO_OUT_RATE_HZ)
        assertEquals(1, LiveProtocol.VIDEO_FPS)
    }

    // ---- key handling -------------------------------------------------------------------------------

    @Test fun keyLivesOnlyInTheUrl() {
        val key = "AIzaSyFAKEKEYforTesting1234567890"
        val url = LiveProtocol.wsUrl(key)
        assertEquals("${LiveProtocol.WS_ENDPOINT}?key=$key", url)
        // Every outgoing message body is built without a key parameter at all.
        val bodies = listOf(
            LiveProtocol.setup(LiveProtocol.SetupConfig("hi")),
            LiveProtocol.audioInput(byteArrayOf(1, 2, 3)),
            LiveProtocol.videoInput(byteArrayOf(1, 2, 3)),
            LiveProtocol.textInput("hello"),
            LiveProtocol.toolResponse(emptyList()),
        )
        bodies.forEach { assertFalse("no body may carry the key", it.contains(key)) }
    }

    @Test fun urlIsScrubbedBeforeLogging() {
        // Ground rule: strip the key from any URL that goes into CoachLog, using the existing Redact helper.
        val key = "AIzaSyFAKEKEYforTesting1234567890"
        val scrubbed = Redact.scrub(LiveProtocol.wsUrl(key), key)
        assertFalse(scrubbed.contains(key))
        assertFalse(scrubbed.contains("AIzaSy"))
        assertTrue(scrubbed.contains("key="))
    }

    // ---- setup ------------------------------------------------------------------------------------------

    @Test fun setupShapeMatchesDocs() {
        val s = obj(LiveProtocol.setup(LiveProtocol.SetupConfig("You are Pulse."))).getJSONObject("setup")
        assertEquals("models/gemini-3.8-live", s.getString("model"))
        assertFalse(s.has("responseModalities"))
        assertEquals("AUDIO", s.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0))
        assertEquals(
            "You are Pulse.",
            s.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        )
        assertTrue(s.has("inputAudioTranscription"))
        assertTrue(s.has("outputAudioTranscription"))
        assertFalse(s.has("tools"))
        assertFalse(s.has("sessionResumption"))
    }

    @Test fun setupUsesOnlyDocumentedTopLevelFields() {
        val setup = obj(LiveProtocol.setup(LiveProtocol.SetupConfig("x"))).getJSONObject("setup")
        val documented = setOf(
            "model", "generationConfig", "systemInstruction", "tools", "sessionResumption",
            "inputAudioTranscription", "outputAudioTranscription", "realtimeInputConfig"
        )
        for (key in setup.keys()) assertTrue("$key is not a BidiGenerateContentSetup field", key in documented)
    }

    @Test fun setupOmitsTranscriptionWhenDisabled() {
        val s = obj(LiveProtocol.setup(LiveProtocol.SetupConfig("x", inputTranscription = false, outputTranscription = false)))
            .getJSONObject("setup")
        assertFalse(s.has("inputAudioTranscription"))
        assertFalse(s.has("outputAudioTranscription"))
    }

    @Test fun setupIncludesToolsAndResumptionHandle() {
        val tool = JSONObject().put("functionDeclarations", JSONArray().put(JSONObject().put("name", "get_today")))
        val s = obj(LiveProtocol.setup(LiveProtocol.SetupConfig("x", tools = listOf(tool)), resumptionHandle = "handle-42"))
            .getJSONObject("setup")
        assertEquals("get_today", s.getJSONArray("tools").getJSONObject(0)
            .getJSONArray("functionDeclarations").getJSONObject(0).getString("name"))
        assertEquals("handle-42", s.getJSONObject("sessionResumption").getString("handle"))
    }

    // ---- client messages -----------------------------------------------------------------------------

    @Test fun audioInputEncodesPcmAndSets16kMime() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        val blob = obj(LiveProtocol.audioInput(bytes)).getJSONObject("realtimeInput").getJSONObject("audio")
        assertEquals("AQIDBA==", blob.getString("data")) // strict base64, not just re-encoding
        assertEquals("audio/pcm;rate=16000", blob.getString("mimeType"))
    }

    @Test fun videoInputUsesJpegMime() {
        val blob = obj(LiveProtocol.videoInput(byteArrayOf(9, 9))).getJSONObject("realtimeInput").getJSONObject("video")
        assertEquals("image/jpeg", blob.getString("mimeType"))
        assertEquals(Base64.getEncoder().encodeToString(byteArrayOf(9, 9)), blob.getString("data"))
    }

    @Test fun videoInputHonoursCustomMime() {
        val blob = obj(LiveProtocol.videoInput(byteArrayOf(1), "image/png"))
            .getJSONObject("realtimeInput").getJSONObject("video")
        assertEquals("image/png", blob.getString("mimeType"))
    }

    @Test fun textInputShape() {
        val ri = obj(LiveProtocol.textInput("hello")).getJSONObject("realtimeInput")
        assertEquals("hello", ri.getString("text"))
    }

    @Test fun audioStreamEndShape() {
        val ri = obj(LiveProtocol.audioStreamEnd()).getJSONObject("realtimeInput")
        assertTrue(ri.getBoolean("audioStreamEnd"))
    }

    @Test fun toolResponseShape() {
        val responses = listOf(
            LiveProtocol.FunctionResponse("id-1", "get_today", JSONObject().put("kcal_left", 1130)),
            LiveProtocol.FunctionResponse(null, "log_meal", JSONObject().put("ok", true)),
        )
        val arr = obj(LiveProtocol.toolResponse(responses)).getJSONObject("toolResponse").getJSONArray("functionResponses")
        assertEquals(2, arr.length())
        assertEquals("id-1", arr.getJSONObject(0).getString("id"))
        assertEquals("get_today", arr.getJSONObject(0).getString("name"))
        assertEquals(1130, arr.getJSONObject(0).getJSONObject("response").getInt("kcal_left"))
        assertFalse(arr.getJSONObject(1).has("id"))
        assertEquals("log_meal", arr.getJSONObject(1).getString("name"))
    }

    // ---- server message parsing -----------------------------------------------------------------------

    @Test fun parseSetupComplete() {
        assertEquals(listOf(ServerEvent.SetupComplete), LiveProtocol.parse("{\"setupComplete\":{}}"))
    }

    @Test fun parseAudioDecodesBase64() {
        val ev = LiveProtocol.parse(
            """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"data":"AQIDBA==","mimeType":"audio/pcm;rate=24000"}}]}}}"""
        ).single() as ServerEvent.Audio
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), ev.pcm16)
        assertEquals("audio/pcm;rate=24000", ev.mimeType)
    }

    @Test fun parseAudioSnakeCaseAndMultipleParts() {
        val json = """{"serverContent":{"modelTurn":{"parts":[
            {"inline_data":{"data":"AQID"}},
            {"inlineData":{"data":"BAUG"}}
        ]}}}"""
        val events = LiveProtocol.parse(json)
        assertEquals(2, events.size)
        assertArrayEquals(byteArrayOf(1, 2, 3), (events[0] as ServerEvent.Audio).pcm16)
        assertArrayEquals(byteArrayOf(4, 5, 6), (events[1] as ServerEvent.Audio).pcm16)
    }

    @Test fun parseCaptions() {
        val evs = LiveProtocol.parse(
            """{"serverContent":{"inputTranscription":{"text":"should I have this?"},"outputTranscription":{"text":"Go for it."}}}"""
        )
        assertEquals(ServerEvent.InputCaption("should I have this?"), evs[0])
        assertEquals(ServerEvent.OutputCaption("Go for it."), evs[1])
    }

    @Test fun parseToolCall() {
        val ev = LiveProtocol.parse(
            """{"toolCall":{"functionCalls":[{"id":"fc-1","name":"log_meal","args":{"name":"salad","kcal":320}}]}}"""
        ).single() as ServerEvent.ToolCall
        assertEquals(1, ev.calls.size)
        assertEquals("fc-1", ev.calls[0].id)
        assertEquals("log_meal", ev.calls[0].name)
        assertEquals("salad", ev.calls[0].args.getString("name"))
    }

    @Test fun parseToolCallCancellation() {
        val ev = LiveProtocol.parse("""{"toolCallCancellation":{"ids":["fc-1","fc-2"]}}""").single()
        assertEquals(ServerEvent.ToolCallsCancelled(listOf("fc-1", "fc-2")), ev)
    }

    @Test fun parseInterruptedAndTurnComplete() {
        val evs = LiveProtocol.parse("""{"serverContent":{"interrupted":true,"turnComplete":true}}""")
        assertTrue(evs.contains(ServerEvent.Interrupted))
        assertTrue(evs.contains(ServerEvent.TurnComplete))
    }

    @Test fun parseGoAwayDurationString() {
        val ev = LiveProtocol.parse("""{"goAway":{"timeLeft":"30s"}}""").single()
        assertEquals(ServerEvent.GoAway(30L), ev)
    }

    @Test fun parseGoAwayDurationObject() {
        val ev = LiveProtocol.parse("""{"goAway":{"timeLeft":{"seconds":12}}}""").single()
        assertEquals(ServerEvent.GoAway(12L), ev)
    }

    @Test fun parseGoAwayEmpty() {
        assertEquals(ServerEvent.GoAway(null), LiveProtocol.parse("""{"goAway":{}}""").single())
    }

    @Test fun parseSessionResumption() {
        val ev = LiveProtocol.parse("""{"sessionResumptionUpdate":{"newHandle":"h-9","resumable":true}}""").single()
        assertEquals(ServerEvent.SessionResumption("h-9", true), ev)
    }

    @Test fun parseErrorObject() {
        val ev = LiveProtocol.parse("""{"error":{"message":"bad key","code":401}}""").single()
        assertEquals(ServerEvent.Error("bad key"), ev)
    }

    @Test fun parseBadJsonReturnsError() {
        assertTrue(LiveProtocol.parse("not json").single() is ServerEvent.Error)
    }

    @Test fun parseBadAudioBase64ReturnsError() {
        val evs = LiveProtocol.parse("""{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"data":"%%%"}}]}}}""")
        assertTrue(evs.any { it is ServerEvent.Error })
    }

    @Test fun parseUnknownFrameReturnsEmpty() {
        // usageMetadata-only frames are normal; nothing actionable is emitted.
        assertTrue(LiveProtocol.parse("""{"usageMetadata":{"totalTokenCount":7}}""").isEmpty())
    }

    @Test fun parseMultiPartFrameYieldsAllEvents() {
        val json = """{"serverContent":{
            "modelTurn":{"parts":[{"inlineData":{"data":"AQID"}}]},
            "outputTranscription":{"text":"Hi!"},
            "turnComplete":true
        }}"""
        val evs = LiveProtocol.parse(json)
        assertEquals(3, evs.size)
        assertTrue(evs.any { it is ServerEvent.Audio })
        assertTrue(evs.contains(ServerEvent.OutputCaption("Hi!")))
        assertTrue(evs.contains(ServerEvent.TurnComplete))
    }
}
