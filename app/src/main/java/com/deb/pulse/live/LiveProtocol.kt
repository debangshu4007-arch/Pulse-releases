package com.deb.pulse.live

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/**
 * Pure-Kotlin wire protocol for the Gemini Live API (`BidiGenerateContent` over a WebSocket).
 *
 * Verified against the two docs linked in docs/PULSE-LIVE.md §3 on 2026-11-14:
 *   https://ai.google.dev/gemini-api/docs/live
 *   https://aistudio.google.com/docs/live-api/get-started-websocket
 * plus the Live API WebSockets reference (https://ai.google.dev/api-reference/live) for the server-message
 * fields (`setupComplete`, `interrupted`, `turnComplete`, `input/outputTranscription`, `toolCall`, `goAway`,
 * `sessionResumptionUpdate`, `toolCallCancellation`) and the setup transcription keys.
 *
 * No Android or network types live here: plain JSON + java.util.Base64, so it runs in JVM unit tests.
 * The API key is never part of any message body — it is only ever placed in the WebSocket URL ([wsUrl]).
 * BYOK / sideloaded: Google recommends ephemeral tokens for production, but sending the user's own key
 * directly is acceptable here; the URL is scrubbed with Redact before it ever reaches CoachLog.
 */
object LiveProtocol {

    /** One constant for the model id. Docs' model list (2026-11-14): gemini-3.8-live is the default Live model. */
    const val MODEL_ID = "gemini-3.8-live"
    val MODEL: String = "models/$MODEL_ID"

    const val WS_ENDPOINT =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    const val AUDIO_IN_MIME = "audio/pcm;rate=16000"
    const val VIDEO_MIME = "image/jpeg"
    const val AUDIO_OUT_RATE_HZ = 24_000
    const val VIDEO_FPS = 1

    /** The key lives only here. Any log line that includes this URL must be [com.deb.pulse.coach.Redact]ed first. */
    fun wsUrl(apiKey: String): String = "$WS_ENDPOINT?key=$apiKey"

    /** First message on the socket. Wait for [ServerEvent.SetupComplete] before sending anything else. */
    fun setup(config: SetupConfig, resumptionHandle: String? = null): String {
        val s = JSONObject()
            .put("model", MODEL)
            .put("generationConfig", JSONObject().put("responseModalities", JSONArray().put("AUDIO")))
            .put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", config.systemInstruction)))
            )
        // Turn-taking: reduce false echo barge-ins with START_SENSITIVITY_LOW and give users 700 ms before ending their turn.
        s.put(
            "realtimeInputConfig",
            JSONObject().put(
                "automaticActivityDetection",
                JSONObject()
                    .put("startOfSpeechSensitivity", "START_SENSITIVITY_LOW")
                    .put("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
                    .put("silenceDurationMs", 700)
                    .put("prefixPaddingMs", 20)
            )
        )
        // Captions (§3): turn on input + output audio transcription in setup.
        if (config.inputTranscription) s.put("inputAudioTranscription", JSONObject())
        if (config.outputTranscription) s.put("outputAudioTranscription", JSONObject())
        if (config.tools.isNotEmpty()) {
            val arr = JSONArray()
            config.tools.forEach { arr.put(it) }
            s.put("tools", arr)
        }
        // Session management: resume a previous session after a quiet go-away reconnect.
        if (!resumptionHandle.isNullOrBlank()) s.put("sessionResumption", JSONObject().put("handle", resumptionHandle))
        return JSONObject().put("setup", s).toString()
    }

    /** Mic in: raw 16-bit PCM, 16 kHz, mono, little-endian, base64. */
    fun audioInput(pcm16: ByteArray): String = realtimeBlob("audio", pcm16, AUDIO_IN_MIME)

    /** Camera in: JPEG frames, at most 1 FPS (throttling is done by the camera layer, Phase 3). */
    fun videoInput(jpeg: ByteArray, mimeType: String = VIDEO_MIME): String = realtimeBlob("video", jpeg, mimeType)

    private fun realtimeBlob(field: String, bytes: ByteArray, mime: String): String {
        val blob = JSONObject()
            .put("data", Base64.getEncoder().encodeToString(bytes))
            .put("mimeType", mime)
        return JSONObject().put("realtimeInput", JSONObject().put(field, blob)).toString()
    }

    /** Text in (optional). */
    fun textInput(text: String): String =
        JSONObject().put("realtimeInput", JSONObject().put("text", text)).toString()

    /** Client turn text (e.g. hidden opening greeting prompt after setupComplete). */
    fun clientText(text: String): String =
        JSONObject().put(
            "clientContent",
            JSONObject()
                .put(
                    "turns",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", text)))
                    )
                )
                .put("turnComplete", true)
        ).toString()

    /** Automatic VAD: mic paused for >1s, flush the server's cached audio. */
    fun audioStreamEnd(): String =
        JSONObject().put("realtimeInput", JSONObject().put("audioStreamEnd", true)).toString()

    /** Reply to a [ServerEvent.ToolCall]; id must match the FunctionCall.id. */
    fun toolResponse(responses: List<FunctionResponse>): String {
        val arr = JSONArray()
        responses.forEach { r ->
            val fr = JSONObject().put("name", r.name).put("response", r.response)
            if (r.id != null) fr.put("id", r.id)
            arr.put(fr)
        }
        return JSONObject().put("toolResponse", JSONObject().put("functionResponses", arr)).toString()
    }

    /**
     * Parse one server frame into zero or more events. A single frame can carry several content parts at once
     * (modelTurn audio + transcript + interrupted + turnComplete), so this returns a list.
     */
    fun parse(text: String): List<ServerEvent> {
        val root = try {
            JSONObject(text)
        } catch (e: Exception) {
            return listOf(ServerEvent.Error("bad JSON: ${e.javaClass.simpleName}"))
        }
        val out = mutableListOf<ServerEvent>()

        root.optJSONObject("error")?.let {
            out += ServerEvent.Error(it.optString("message", it.optString("status", "server error")))
        }

        if (root.has("setupComplete")) out += ServerEvent.SetupComplete

        if (root.has("goAway")) {
            out += ServerEvent.GoAway(parseDuration(root.optJSONObject("goAway")?.opt("timeLeft")))
        }

        root.optJSONObject("sessionResumptionUpdate")?.let {
            out += ServerEvent.SessionResumption(
                it.optString("newHandle").takeIf { h -> h.isNotEmpty() },
                it.optBoolean("resumable")
            )
        }

        root.optJSONObject("toolCall")?.let { tc ->
            val calls = mutableListOf<FunctionCall>()
            tc.optJSONArray("functionCalls")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val fc = arr.optJSONObject(i) ?: continue
                    calls += FunctionCall(
                        fc.optString("id").takeIf { it.isNotEmpty() },
                        fc.optString("name"),
                        fc.optJSONObject("args") ?: JSONObject()
                    )
                }
            }
            out += ServerEvent.ToolCall(calls)
        }

        root.optJSONObject("toolCallCancellation")?.let { c ->
            val ids = mutableListOf<String>()
            c.optJSONArray("ids")?.let { arr -> for (i in 0 until arr.length()) ids += arr.optString(i) }
            out += ServerEvent.ToolCallsCancelled(ids)
        }

        root.optJSONObject("serverContent")?.let { sc ->
            if (sc.optBoolean("interrupted")) out += ServerEvent.Interrupted
            if (sc.optBoolean("turnComplete")) out += ServerEvent.TurnComplete
            sc.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data") ?: continue
                    val b64 = inline.optString("data")
                    if (b64.isEmpty()) continue
                    val pcm = try {
                        Base64.getDecoder().decode(b64)
                    } catch (e: Exception) {
                        out += ServerEvent.Error("bad audio base64")
                        continue
                    }
                    out += ServerEvent.Audio(pcm, inline.optString("mimeType").takeIf { it.isNotEmpty() })
                }
            }
            sc.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }
                ?.let { out += ServerEvent.InputCaption(it) }
            sc.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }
                ?.let { out += ServerEvent.OutputCaption(it) }
        }
        return out
    }

    /** protobuf Duration may arrive as "30s", a bare number, or {"seconds":30}. */
    private fun parseDuration(v: Any?): Long? = when (v) {
        is Number -> v.toLong()
        is String -> Regex("\\d+").find(v)?.value?.toLongOrNull()
        is JSONObject -> v.optLong("seconds", -1L).takeIf { it >= 0 }
        else -> null
    }

    data class SetupConfig(
        val systemInstruction: String,
        val tools: List<JSONObject> = emptyList(),
        val inputTranscription: Boolean = true,
        val outputTranscription: Boolean = true,
    )

    data class FunctionCall(val id: String?, val name: String, val args: JSONObject)
    data class FunctionResponse(val id: String?, val name: String, val response: JSONObject)
}

/** Server → client messages, parsed by [LiveProtocol.parse]. */
sealed class ServerEvent {
    /** Delivered after setup; safe to start sending realtimeInput / clientContent now. */
    object SetupComplete : ServerEvent()

    /** 24 kHz, 16-bit PCM, mono, little-endian — already base64-decoded into raw bytes. */
    data class Audio(val pcm16: ByteArray, val mimeType: String?) : ServerEvent()
    data class InputCaption(val text: String) : ServerEvent()
    data class OutputCaption(val text: String) : ServerEvent()
    data class ToolCall(val calls: List<LiveProtocol.FunctionCall>) : ServerEvent()
    data class ToolCallsCancelled(val ids: List<String>) : ServerEvent()

    /** Barge-in: flush the playback buffer immediately. */
    object Interrupted : ServerEvent()
    object TurnComplete : ServerEvent()

    /** Server will disconnect soon; reconnect quietly using the resumption handle. */
    data class GoAway(val timeLeftSeconds: Long?) : ServerEvent()
    data class SessionResumption(val handle: String?, val resumable: Boolean) : ServerEvent()
    data class Error(val message: String) : ServerEvent()
}
