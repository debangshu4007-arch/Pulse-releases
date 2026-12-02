package com.deb.pulse.live

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.deb.pulse.R
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.KeyVault
import com.deb.pulse.data.hcwrite.HcLogWriter
import com.deb.pulse.data.store.LogStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Phase 2 state machine + stream owner. Drives the single [LiveSessionMachine] owned by [LiveSocket]
 * (via [LiveSocket.onSessionEvent]), owns [MicStream] / [SpeakerStream] / the socket, and tears everything
 * down in [onCleared] (also when the app backgrounds — see [isActive] and the screen's lifecycle observer).
 *
 * BYOK, local-first: reads the Gemini key from the existing [KeyVault] (no second key store), and the
 * phone talks straight to Google. Nothing is logged with the key or raw audio (see LiveSocket / Redact).
 */
class LiveViewModel(app: Application) : AndroidViewModel(app) {

    private val appCtx = app.applicationContext
    private val vault = KeyVault(appCtx)
    private val socket = LiveSocket()

    /** Idle → NeedsKey / NeedsPermission → Connecting → Listening ⇄ Speaking → Ending, Failed(reason). */
    val state: StateFlow<SessionSnapshot> = socket.state

    data class Captions(val user: String = "", val pulse: String = "")
    private val _captions = MutableStateFlow(Captions())
    val captions: StateFlow<Captions> = _captions.asStateFlow()

    private var mic: MicStream? = null
    private var speaker: SpeakerStream? = null
    private var collectJob: Job? = null
    private var timeoutJob: Job? = null
    private var contextJob: Job? = null
    private var captionFadeJob: Job? = null
    private var begun = false
    private var greeted = false
    private var userTurnDone = true
    private var pulseTurnDone = true
    private var activeName: String? = null
    private var contextProvider: (suspend () -> LiveContext.LiveUserData)? = null

    /** True once the server acknowledged setup; only then may we send mic audio or camera frames. */
    @Volatile private var ready = false

    /** Whether a session is live and should be torn down when the app goes to the background. */
    val isActive: Boolean
        get() = state.value.state.let {
            it is SessionState.Connecting || it is SessionState.SettingUp || it is SessionState.Ready ||
                it is SessionState.Listening || it is SessionState.Speaking || it is SessionState.Reconnecting ||
                it is SessionState.Paused
        }

    private var micMuted = false

    /** Confirmation for a meal Pulse just saved; the screen shows it with Undo for a few seconds. */
    data class LogToast(val recordId: String, val summary: String)
    private val _toast = MutableStateFlow<LogToast?>(null)
    val toast: StateFlow<LogToast?> = _toast.asStateFlow()
    private var toastJob: Job? = null

    private fun chime(resId: Int) {
        runCatching {
            MediaPlayer.create(appCtx, resId)?.apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setOnCompletionListener { it.release() }
                start()
            }
        }
    }

    /** Runs the model's tool calls against the real stores and sends the results back so it can answer truthfully. */
    private fun handleToolCalls(calls: List<LiveProtocol.FunctionCall>) {
        viewModelScope.launch {
            val responses = calls.map { call ->
                when (call.name) {
                    LiveTools.LOG_MEAL -> {
                        val (result, logged) = withContext(Dispatchers.IO) { LiveTools.logMeal(appCtx, call.args) }
                        if (logged != null) showToast(LogToast(logged.recordId, logged.summary))
                        LiveProtocol.FunctionResponse(call.id, call.name, result)
                    }
                    LiveTools.REMEMBER_FACT -> {
                        val result = withContext(Dispatchers.IO) { LiveTools.rememberFact(appCtx, call.args) }
                        LiveProtocol.FunctionResponse(call.id, call.name, result)
                    }
                    LiveTools.FORGET_FACT -> {
                        val result = withContext(Dispatchers.IO) { LiveTools.forgetFact(appCtx, call.args) }
                        LiveProtocol.FunctionResponse(call.id, call.name, result)
                    }
                    else -> LiveProtocol.FunctionResponse(call.id, call.name, LiveTools.unknownTool(call.name))
                }
            }
            if (ready) socket.send(LiveProtocol.toolResponse(responses))
        }
    }

    private fun showToast(t: LogToast) {
        _toast.value = t
        chime(R.raw.alert_win)
        toastJob?.cancel()
        toastJob = viewModelScope.launch {
            delay(6_000)
            _toast.value = null
        }
    }

    /** Undo the last meal from the confirmation card: removes it locally and from Health Connect on the next sync. */
    fun undoLastLog() {
        val t = _toast.value ?: return
        _toast.value = null
        toastJob?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                LogStore.get(appCtx).delete(t.recordId)
                HcLogWriter.get(appCtx).syncPending()
            }
        }
    }

    /** Entry point from LiveScreen. Idempotent; re-callable after the key is saved by the setup sheet. */
    fun start() {
        if (collectJob == null) collectJob = viewModelScope.launch { socket.events.collect { ev -> onEvent(ev) } }
        val st = state.value.state
        if (begun || isActive || st is SessionState.NeedsPermission || st is SessionState.Ending ||
            st is SessionState.Ended || st is SessionState.Failed) return
        if (st !is SessionState.NeedsKey) _captions.value = Captions()
        if (!vault.has(CoachProvider.GEMINI)) {
            socket.onSessionEvent(SessionEvent.RequireKey)
            return
        }
        if (ContextCompat.checkSelfPermission(appCtx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            socket.onSessionEvent(SessionEvent.RequirePermission)
            return
        }
        begin()
    }

    fun onPermissionResult(granted: Boolean) {
        if (!granted) {
            socket.onSessionEvent(SessionEvent.PermissionDenied)
            return
        }
        socket.onSessionEvent(SessionEvent.PermissionGranted)
        if (!begun) begin()
    }

    private fun begin() {
        val key = vault.load(CoachProvider.GEMINI)
        if (key.isNullOrBlank()) {
            socket.onSessionEvent(SessionEvent.RequireKey)
            return
        }
        begun = true
        greeted = false
        userTurnDone = true
        pulseTurnDone = true
        captionFadeJob?.cancel()
        _captions.value = Captions()
        speaker = runCatching { SpeakerStream(appCtx).also { it.start() } }.getOrElse {
            socket.onSessionEvent(SessionEvent.Failure("Couldn't start audio playback on this device."))
            begun = false
            return
        }
        contextJob?.cancel()
        contextJob = viewModelScope.launch {
            val clk = java.time.Clock.systemDefaultZone()
            val baseData = runCatching { contextProvider?.invoke() }.getOrNull() ?: LiveContext.LiveUserData()
            val mergedData = withContext(Dispatchers.IO) {
                val ex = baseData.extras.toMutableMap()
                runCatching {
                    val n = com.deb.pulse.ui.CoachNutritionSource.read(getApplication(), clk)
                    ex["profile"] = com.deb.pulse.coach.CoachPlans.profileJson(n.profile)
                    ex["nutrition"] = com.deb.pulse.coach.CoachPlans.nutritionJson(n.profile, n.plan, n.today, n.yesterday)
                }
                val mems = runCatching {
                    com.deb.pulse.coach.CoachMemory.load(com.deb.pulse.coach.CoachPrefs(getApplication()).kv).map { it.fact }
                }.getOrDefault(emptyList())
                baseData.copy(extras = ex, memories = mems)
            }
            if (!begun) return@launch
            activeName = mergedData.name
            val instruction = LiveContext.systemInstruction(mergedData, clk)
            socket.connect(
                key,
                LiveProtocol.SetupConfig(systemInstruction = instruction, tools = listOf(LiveTools.declarations()))
            )
        }
        timeoutJob?.cancel()
        timeoutJob = viewModelScope.launch {
            delay(15_000)
            val s = state.value.state
            if (s is SessionState.Connecting || s is SessionState.SettingUp) {
                socket.onSessionEvent(
                    SessionEvent.Failure(
                        "Couldn't reach Google Live in 15 s. Check your connection and that your Google AI Studio key is valid."
                    )
                )
            }
        }
    }

    private fun startMic() {
        if (mic != null) return
        runCatching { MicStream { pcm -> if (ready) socket.send(LiveProtocol.audioInput(pcm)) }.also { it.start() } }
            .onSuccess { mic = it; applyMic() }
            .onFailure {
                socket.onSessionEvent(SessionEvent.Failure("Couldn't start the microphone on this device."))
            }
    }

    /** Camera frames (JPEG, <=1 FPS): only forwarded after setup and while not paused. */
    fun sendVideo(jpeg: ByteArray) {
        if (ready && !isPaused && jpeg.isNotEmpty()) socket.send(LiveProtocol.videoInput(jpeg))
    }

    private val isPaused: Boolean get() = state.value.state is SessionState.Paused

    /** Mic is silent while muted or paused; the mic keeps draining so the capture buffer never overflows. */
    private fun applyMic() {
        mic?.setMuted(micMuted || isPaused)
    }

    fun pause() {
        socket.onSessionEvent(SessionEvent.Pause)
        applyMic()
    }

    fun resume() {
        if (state.value.state is SessionState.Failed) {
            retry()
            return
        }
        socket.onSessionEvent(SessionEvent.Resume)
        applyMic()
    }

    private fun onEvent(ev: ServerEvent) {
        if (!begun) return
        when (ev) {
            is ServerEvent.SetupComplete -> {
                timeoutJob?.cancel()
                ready = true
                startMic()
                socket.onSessionEvent(SessionEvent.StartListening)
                chime(R.raw.alert_readiness)
                if (!greeted) {
                    greeted = true
                    socket.send(LiveProtocol.clientText(LiveContext.greetingPrompt(activeName)))
                }
            }
            is ServerEvent.Audio -> {
                speaker?.enqueue(ev.pcm16)
                socket.onSessionEvent(SessionEvent.ModelAudio)
            }
            // Barge-in: flush the playback buffer at once, then back to listening.
            is ServerEvent.Interrupted -> {
                speaker?.flush()
                pulseTurnDone = true
                captionFadeJob?.cancel()
                _captions.value = _captions.value.copy(pulse = "")
                socket.onSessionEvent(SessionEvent.TurnEnd)
            }
            is ServerEvent.TurnComplete -> {
                pulseTurnDone = true
                userTurnDone = true
                captionFadeJob?.cancel()
                captionFadeJob = viewModelScope.launch {
                    delay(2_800L)
                    _captions.value = Captions()
                }
                socket.onSessionEvent(SessionEvent.TurnEnd)
            }
            is ServerEvent.InputCaption -> {
                captionFadeJob?.cancel()
                if (userTurnDone) {
                    userTurnDone = false
                    pulseTurnDone = true
                    _captions.value = _captions.value.copy(user = ev.text.trimStart())
                } else {
                    _captions.value = _captions.value.copy(user = CaptionMerger.append(_captions.value.user, ev.text))
                }
            }
            is ServerEvent.OutputCaption -> {
                captionFadeJob?.cancel()
                if (pulseTurnDone) {
                    pulseTurnDone = false
                    userTurnDone = true
                    _captions.value = Captions(user = "", pulse = ev.text.trimStart())
                } else {
                    _captions.value = _captions.value.copy(pulse = CaptionMerger.append(_captions.value.pulse, ev.text))
                }
            }
            // GoAway / SessionResumption / Error are already driven by LiveSocket (reconnect + Failed(reason)).
            is ServerEvent.GoAway -> Unit
            is ServerEvent.SessionResumption -> Unit
            is ServerEvent.Error -> Unit
            is ServerEvent.ToolCall -> handleToolCalls(ev.calls)
            is ServerEvent.ToolCallsCancelled -> Unit
        }
    }

    fun setMuted(v: Boolean) {
        micMuted = v
        applyMic()
    }

    /**
     * Entry point when the Live screen is opened. This ViewModel is activity-scoped, so a previous session can
     * still be in a terminal state; reset it first, then start.
     */
    fun beginSession(contextProvider: (suspend () -> LiveContext.LiveUserData)? = null) {
        if (contextProvider != null) this.contextProvider = contextProvider
        val st = state.value.state
        if (st is SessionState.Ended || st is SessionState.Ending || st is SessionState.Failed ||
            st is SessionState.NeedsPermission) {
            socket.onSessionEvent(SessionEvent.Reset)
            begun = false
            ready = false
            greeted = false
        }
        start()
    }

    /** Restart after a failure or a finished session without leaving the screen. */
    fun retry() {
        end()
        socket.onSessionEvent(SessionEvent.Reset)
        begun = false
        ready = false
        greeted = false
        _captions.value = Captions()
        start()
    }

    fun end() {
        captionFadeJob?.cancel(); captionFadeJob = null
        contextJob?.cancel(); contextJob = null
        timeoutJob?.cancel(); timeoutJob = null
        ready = false
        greeted = false
        userTurnDone = true
        pulseTurnDone = true
        micMuted = false
        if (isActive) socket.onSessionEvent(SessionEvent.EndSession)
        mic?.stop(); mic = null
        speaker?.stop(); speaker = null
        socket.close()
        begun = false
    }

    override fun onCleared() {
        end()
        super.onCleared()
    }

    companion object {
        const val SYSTEM_INSTRUCTION =
            "You are Pulse, a friendly health coach. Speak in short replies (1 to 2 sentences). " +
                "Never claim medical certainty. Say plainly when you are unsure. " +
                "Give portion estimates as ranges. " +
                "When the user asks you to log, save or add food or a drink, call the log_meal tool with your best " +
                "single estimate. Only say it is logged after the tool result says ok. If the result is an error, " +
                "say so plainly and offer to try again."
    }
}

/** Merges incremental Live transcription chunks into a complete spoken sentence. */
object CaptionMerger {
    fun append(existing: String, delta: String): String {
        if (delta.isEmpty()) return existing
        if (existing.isEmpty()) return delta.trimStart()
        val dt = delta.trimStart()
        if (dt.startsWith(existing, ignoreCase = false)) return dt
        val needSpace = !existing.last().isWhitespace() && !delta.first().isWhitespace() &&
            delta.first() !in ".,!?;:'\"-)]" && existing.last() !in "(['\"-"
        return if (needSpace) "$existing $delta" else existing + delta
    }
}
