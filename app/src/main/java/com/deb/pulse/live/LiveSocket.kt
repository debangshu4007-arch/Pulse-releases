package com.deb.pulse.live

import com.deb.pulse.coach.CoachLog
import com.deb.pulse.coach.Redact
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * OkHttp WebSocket transport for the Gemini Live API (Phase 1).
 *
 * BYOK, local-first, no backend and no server proxy: the phone talks straight to Google with the user's own
 * key. The key is only ever placed in the WebSocket URL ([LiveProtocol.wsUrl]) and is scrubbed with
 * [Redact] before any URL reaches [CoachLog]. Raw audio/video and message bodies are never logged.
 *
 * Exposes a hot [Flow] of [ServerEvent] plus [send]; owns the small [LiveSessionMachine]. Reconnects
 * quietly on the server's go-away notice, resuming with the last session handle. (Reconnect-after-network-
 * error with a clear error state is Phase 5.)
 */
class LiveSocket(private val client: OkHttpClient = defaultClient()) {

    private val _events = Channel<ServerEvent>(Channel.UNLIMITED)
    val events: Flow<ServerEvent> = _events.receiveAsFlow()

    private val _state = MutableStateFlow(SessionSnapshot())
    val state: StateFlow<SessionSnapshot> = _state.asStateFlow()

    @Volatile private var ws: WebSocket? = null
    @Volatile private var apiKey: String? = null
    @Volatile private var config: LiveProtocol.SetupConfig? = null
    @Volatile private var wantsReconnect = false
    @Volatile private var closingByUser = false

    @Synchronized
    private fun drive(e: SessionEvent) {
        _state.value = LiveSessionMachine.reduce(_state.value, e)
    }

    /**
     * Phase 2: lets [LiveViewModel] drive the session-level events (key / permission gating,
     * listening ⇄ speaking, ending) into the same single state machine this socket owns.
     */
    fun onSessionEvent(e: SessionEvent) = drive(e)

    fun connect(apiKey: String, config: LiveProtocol.SetupConfig) {
        this.apiKey = apiKey
        this.config = config
        wantsReconnect = false
        closingByUser = false
        openSocket()
    }

    private fun openSocket() {
        val key = apiKey ?: return
        val cfg = config ?: return
        drive(SessionEvent.Connect)
        val url = LiveProtocol.wsUrl(key)
        CoachLog.line(Redact.scrub("Live ws opening $url", key))
        val request = Request.Builder().url(url).build()
        ws = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket !== ws) return
                drive(SessionEvent.Opened)
                // First message must be setup; clients wait for setupComplete before sending anything else.
                webSocket.send(LiveProtocol.setup(cfg, _state.value.resumptionHandle))
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket === ws) handleFrame(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) {
                if (webSocket === ws) handleFrame(bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket !== ws) return
                ws = null
                if (wantsReconnect) {
                    wantsReconnect = false
                    openSocket() // quiet go-away reconnect, setup carries the resumption handle
                } else if (closingByUser) {
                    drive(SessionEvent.Closed)
                } else if (_state.value.state !is SessionState.Failed) {
                    val detail = if (reason.isBlank()) "Connection closed ($code)" else "Connection closed ($code): $reason"
                    CoachLog.line(Redact.scrub("Live ws closed: $detail", apiKey))
                    drive(SessionEvent.Failure(friendlyError(code = code, reason = reason)))
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket !== ws) return
                ws = null
                val raw = t.message ?: t.javaClass.simpleName
                CoachLog.line(Redact.scrub("Live ws failure (${response?.code ?: "-"}): $raw", apiKey))
                val friendly = friendlyError(code = response?.code, reason = raw, throwable = t)
                _events.trySend(ServerEvent.Error(friendly))
                drive(SessionEvent.Failure(friendly))
            }
        })
    }

    /** Returns false if the socket is not open. Callers should wait for [ServerEvent.SetupComplete] first. */
    fun send(json: String): Boolean = ws?.send(json) ?: false

    /** End the session: closes the socket and stops any quiet reconnect. */
    fun close() {
        wantsReconnect = false
        closingByUser = true
        drive(SessionEvent.End)
        ws?.close(1000, "session ended")
        ws = null
        while (_events.tryReceive().isSuccess) { /* drop frames queued for a session that is ending */ }
    }

    private fun handleFrame(text: String) {
        if (!text.contains("inlineData") && !text.contains("inline_data")) {
            CoachLog.line(Redact.scrub("Live <- ${text.take(300)}", apiKey))
        }
        for (ev in LiveProtocol.parse(text)) {
            _events.trySend(ev)
            when (ev) {
                is ServerEvent.SetupComplete -> drive(SessionEvent.SetupComplete)
                is ServerEvent.SessionResumption -> drive(SessionEvent.Resumption(ev.handle, ev.resumable))
                is ServerEvent.GoAway -> {
                    wantsReconnect = true
                    drive(SessionEvent.GoAway)
                }
                is ServerEvent.Error -> drive(SessionEvent.Failure(ev.message))
                else -> Unit
            }
        }
    }

    companion object {
        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS) // streaming connection: no read timeout
            .pingInterval(15, TimeUnit.SECONDS)   // keep the session alive
            .build()

        internal fun friendlyError(code: Int? = null, reason: String? = null, throwable: Throwable? = null): String {
            val r = reason.orEmpty()
            return when {
                throwable is java.net.UnknownHostException || throwable is java.net.ConnectException ->
                    "No internet connection. Check your network and try again."
                throwable is java.net.SocketTimeoutException ->
                    "Connection timed out. Please try again."
                code == 401 || code == 403 || r.contains("API_KEY_INVALID", ignoreCase = true) || r.contains("invalid api key", ignoreCase = true) ->
                    "Your Google AI Studio key wasn't accepted. Check it in Settings → AI coach."
                code == 429 || r.contains("RESOURCE_EXHAUSTED", ignoreCase = true) || r.contains("quota", ignoreCase = true) ->
                    "Google AI Studio rate limit reached. Please wait a moment and try again."
                code == 503 || code == 1011 || r.contains("overloaded", ignoreCase = true) || r.contains("high demand", ignoreCase = true) || r.contains("unavailable", ignoreCase = true) ->
                    "Google Live is temporarily busy right now. Please try again in a moment."
                code == 1008 ->
                    "Live session was rejected by Google. Check your API key and model access in Settings."
                else ->
                    "Couldn't stay connected to Google Live. Please try again."
            }
        }
    }
}
