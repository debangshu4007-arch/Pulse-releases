package com.deb.pulse.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.KeyVault
import com.deb.pulse.live.LiveProtocol
import com.deb.pulse.live.LiveSocket
import com.deb.pulse.live.ServerEvent
import com.deb.pulse.live.SpeakerStream
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.PulseSpace
import kotlinx.coroutines.launch

/** Route MainActivity shows for this screen (only reachable in -Ppulse.devtools builds). */
object LiveDebugRoute { const val HOME = "liveDebug" }

/**
 * Devtools smoke screen (Phase 1, kept behind -Ppulse.devtools): connects to the Gemini Live API with the
 * saved Google AI Studio key, sends a text "hello", and plays the audio reply. Phase 2 replaced the throwaway
 * AudioTrack stub with the real [SpeakerStream] (no parallel player). Reuses KeyVault and theme tokens.
 */
@Composable
fun LiveDebugScreen(onBack: () -> Unit) {
    val tk = PulseTheme.tokens
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val geminiKey = remember { KeyVault(ctx.applicationContext).load(CoachProvider.GEMINI) }

    var status by remember { mutableStateOf("Idle") }
    var last by remember { mutableStateOf("—") }
    var socket by remember { mutableStateOf<LiveSocket?>(null) }
    var audio by remember { mutableStateOf<SpeakerStream?>(null) }

    fun stop() {
        audio?.stop(); audio = null
        socket?.close(); socket = null
    }
    DisposableEffect(Unit) { onDispose { stop() } }

    fun connect() {
        val key = geminiKey
        if (key.isNullOrBlank()) {
            status = "No Gemini key saved"
            last = "Add a Google AI Studio key in Settings → AI coach."
            return
        }
        stop()
        val player = SpeakerStream(ctx.applicationContext).also { it.start() }
        audio = player
        val s = LiveSocket()
        socket = s

        scope.launch { s.state.collect { snap -> status = snap.state::class.simpleName ?: "?" } }
        scope.launch {
            s.events.collect { ev ->
                when (ev) {
                    is ServerEvent.SetupComplete -> {
                        last = "setup complete — sending 'hello'"
                        s.send(LiveProtocol.textInput("hello"))
                        Unit
                    }
                    is ServerEvent.Audio -> player.enqueue(ev.pcm16)
                    is ServerEvent.InputCaption -> last = "You: ${ev.text}"
                    is ServerEvent.OutputCaption -> last = "Pulse: ${ev.text}"
                    is ServerEvent.Interrupted -> last = "interrupted"
                    is ServerEvent.TurnComplete -> last = "turn complete"
                    is ServerEvent.GoAway -> last = "session ending — reconnecting"
                    is ServerEvent.SessionResumption -> Unit
                    is ServerEvent.ToolCall -> last = "tool call: ${ev.calls.joinToString { it.name }}"
                    is ServerEvent.ToolCallsCancelled -> last = "tool calls cancelled"
                    is ServerEvent.Error -> last = "Error: ${ev.message}"
                }
            }
        }
        s.connect(
            key,
            LiveProtocol.SetupConfig(
                systemInstruction = "You are Pulse, a friendly health coach. Reply out loud in one short sentence."
            )
        )
        status = "Connecting"
    }

    Column(
        Modifier.fillMaxSize().background(tk.surface.page)
            .verticalScroll(rememberScrollState())
            .statusBarsPadding().navigationBarsPadding()
    ) {
        SettingsHero(
            "Developer · Phase 1", "Pulse Live",
            "Connect, send \"hello\", play the spoken reply.",
            back = "Settings" to onBack
        )
        Column(Modifier.padding(horizontal = PulseSpace.edge)) {
            Spacer(Modifier.height(PulseSpace.x3))
            SettingsCard {
                CardEyebrow("STATE")
                Text(status, style = PulseTheme.type.labelL.copy(color = tk.text.primary))
                Spacer(Modifier.height(PulseSpace.x2))
                CardEyebrow("LAST EVENT")
                Text(last, style = PulseTheme.type.bodyS.copy(color = tk.text.secondary))
            }
            Spacer(Modifier.height(PulseSpace.x3))
            SettingsCard(padding = PulseSpace.x1) {
                SettingsNavRow("Connect & say hello", "Opens a Live session over your Gemini key.", onClick = { connect() })
                SettingsDivider()
                SettingsNavRow("End session", "Close the socket and stop playback.", onClick = {
                    stop(); status = "Idle"; last = "—"
                })
            }
            Spacer(Modifier.height(PulseSpace.x3))
            Text(
                "BYOK: uses the Google AI Studio key from Settings → AI coach. No backend, no server proxy. Debug builds (-Ppulse.devtools) only.",
                style = PulseTheme.type.bodyS.copy(color = tk.text.secondary),
                modifier = Modifier.padding(PulseSpace.x2)
            )
        }
    }
}
