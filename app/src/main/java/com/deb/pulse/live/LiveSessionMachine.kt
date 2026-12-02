package com.deb.pulse.live

/**
 * Pure-Kotlin session state machine for Pulse Live (no Android / OkHttp types, so it is JVM-unit-testable).
 *
 * One machine is owned by [LiveSocket]; [LiveSocket] drives the connection-level events from its WebSocket
 * callbacks, and [LiveViewModel] drives the session-level events (key / permission gating, listening ⇄
 * speaking, ending) through [LiveSocket.onSessionEvent]. The resumption handle lives in [SessionSnapshot]
 * so a quiet go-away reconnect can resume the same session.
 *
 * Phase 1: Idle → Connecting → SettingUp → Ready, GoAway → Reconnecting, Closed / Failed / Ended terminal.
 * Phase 2 adds: NeedsKey / NeedsPermission gating, Listening ⇄ Speaking loop, Ending.
 * (Failed(reason) is this machine's Error(reason); network-reconnect error states are Phase 5.)
 */
sealed class SessionState {
    object Idle : SessionState()
    /** No Gemini key saved — open the Ask setup sheet preselected to Google AI Studio. */
    object NeedsKey : SessionState()
    /** RECORD_AUDIO not granted — ask at runtime with a one-line reason. */
    object NeedsPermission : SessionState()
    object Connecting : SessionState()
    object SettingUp : SessionState()
    object Ready : SessionState()
    /** Mic streaming, Pulse listening / user talking. */
    object Listening : SessionState()
    /** Pulse audio is playing. */
    object Speaking : SessionState()
    /** User paused: mic and camera frames stop, the connection stays open. */
    object Paused : SessionState()
    object Reconnecting : SessionState()
    object Ending : SessionState()
    object Ended : SessionState()
    data class Failed(val reason: String) : SessionState()
}

sealed class SessionEvent {
    // connection level (driven by LiveSocket)
    object Connect : SessionEvent()
    object Opened : SessionEvent()
    object SetupComplete : SessionEvent()
    data class Resumption(val handle: String?, val resumable: Boolean) : SessionEvent()
    object GoAway : SessionEvent()
    data class Failure(val reason: String) : SessionEvent()
    object Closed : SessionEvent()
    object End : SessionEvent()
    /** Back to Idle so a failed/ended session can be retried in place. */
    object Reset : SessionEvent()

    // session level (driven by LiveViewModel, Phase 2)
    object RequireKey : SessionEvent()
    object RequirePermission : SessionEvent()
    object PermissionGranted : SessionEvent()
    object PermissionDenied : SessionEvent()
    object StartListening : SessionEvent()
    object ModelAudio : SessionEvent()
    object TurnEnd : SessionEvent()
    object EndSession : SessionEvent()
    object Pause : SessionEvent()
    object Resume : SessionEvent()
}

data class SessionSnapshot(
    val state: SessionState = SessionState.Idle,
    val resumptionHandle: String? = null,
)

object LiveSessionMachine {
    fun reduce(s: SessionSnapshot, e: SessionEvent): SessionSnapshot = when (e) {
        SessionEvent.Connect -> s.copy(state = SessionState.Connecting)
        SessionEvent.Opened ->
            if (s.state is SessionState.Connecting || s.state is SessionState.Reconnecting)
                s.copy(state = SessionState.SettingUp) else s
        SessionEvent.SetupComplete ->
            if (s.state is SessionState.SettingUp) s.copy(state = SessionState.Ready) else s
        is SessionEvent.Resumption ->
            if (e.resumable && !e.handle.isNullOrBlank()) s.copy(resumptionHandle = e.handle) else s
        SessionEvent.GoAway -> s.copy(state = SessionState.Reconnecting)
        is SessionEvent.Failure -> s.copy(state = SessionState.Failed(e.reason))
        // A close while Reconnecting is the expected go-away disconnect; LiveSocket reopens the socket
        // (Connect) with the captured handle, so do not overwrite the state here.
        SessionEvent.Closed ->
            if (s.state is SessionState.Reconnecting) s else s.copy(state = SessionState.Ended)
        SessionEvent.End -> s.copy(state = SessionState.Ended)
        SessionEvent.Reset -> SessionSnapshot()

        // ---- Phase 2 ---------------------------------------------------------------------------------
        SessionEvent.RequireKey -> s.copy(state = SessionState.NeedsKey)
        SessionEvent.RequirePermission -> s.copy(state = SessionState.NeedsPermission)
        SessionEvent.PermissionGranted -> s.copy(state = SessionState.Connecting)
        SessionEvent.PermissionDenied -> s.copy(state = SessionState.Failed("Microphone permission denied"))
        // Driven on setupComplete; the socket may have just set Ready, so accept the active states too.
        SessionEvent.StartListening ->
            if (s.state is SessionState.Ended || s.state is SessionState.Ending ||
                s.state is SessionState.Failed || s.state is SessionState.NeedsKey ||
                s.state is SessionState.NeedsPermission || s.state is SessionState.Paused) s
            else s.copy(state = SessionState.Listening)
        SessionEvent.ModelAudio ->
            if (s.state is SessionState.Listening || s.state is SessionState.Speaking ||
                s.state is SessionState.Ready) s.copy(state = SessionState.Speaking) else s
        // Interrupted (barge-in) or turnComplete both return to listening.
        SessionEvent.TurnEnd ->
            if (s.state is SessionState.Speaking || s.state is SessionState.Listening ||
                s.state is SessionState.Ready) s.copy(state = SessionState.Listening) else s
        SessionEvent.EndSession -> s.copy(state = SessionState.Ending)
        SessionEvent.Pause ->
            if (s.state is SessionState.Listening || s.state is SessionState.Speaking ||
                s.state is SessionState.Ready) s.copy(state = SessionState.Paused) else s
        SessionEvent.Resume -> if (s.state is SessionState.Paused) s.copy(state = SessionState.Listening) else s
    }
}
