package com.deb.pulse.ui.med

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.deb.pulse.ui.theme.controlLine
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.coach.KeyVault
import com.deb.pulse.coach.Redact
import com.deb.pulse.med.Clip
import com.deb.pulse.med.MedMixer
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.MedPlayer
import com.deb.pulse.med.TtsCache
import com.deb.pulse.med.TtsClient
import com.deb.pulse.med.TtsProvider
import com.deb.pulse.med.TtsRequests
import com.deb.pulse.med.TtsVoice
import com.deb.pulse.med.TtsVoices
import com.deb.pulse.med.UrlTtsHttp
import com.deb.pulse.med.VoiceItem
import com.deb.pulse.med.VoiceTrack
import com.deb.pulse.ui.components.TileTitle
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassChip
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.ButtonKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

// v1.0 wave B (v10b-medlog): theme tokens for this file (composable getters; capture into a local before a draw lambda).
private val tk: com.deb.pulse.ui.theme.PulseTokens
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.tokens
private val ty: com.deb.pulse.ui.PulseType
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.type

/** Settings → Meditation voice, as data (renders build it by hand). Masked keys only, never a plain key. */
data class VoiceUi(
    val provider: TtsProvider = TtsProvider.GEMINI,
    val savedKeys: Map<TtsProvider, String> = emptyMap(),
    val voiceName: String? = null,
    val voiceOn: Boolean = true,
    val testing: Boolean = false,
    val testResult: String? = null,
    val testOk: Boolean? = null,
) {
    val hasKey: Boolean get() = savedKeys.containsKey(provider)
    /** Any provider with a key can speak (the preferred one is used first). */
    val ready: Boolean get() = voiceOn && savedKeys.isNotEmpty()
}

/** Where to get a key for each provider (Deb: "Get a free key" for AI Studio). */
fun keyUrl(p: TtsProvider): String = when (p) {
    TtsProvider.GEMINI -> "https://aistudio.google.com/apikey"
    TtsProvider.OPENROUTER -> "https://openrouter.ai/keys"
    TtsProvider.OPENAI -> "https://platform.openai.com/api-keys"
}

fun keyLinkText(p: TtsProvider): String = when (p) {
    TtsProvider.GEMINI -> "Get a free key at aistudio.google.com/apikey"
    TtsProvider.OPENROUTER -> "Get a key at openrouter.ai/keys"
    TtsProvider.OPENAI -> "Get a key at platform.openai.com/api-keys"
}

private fun providerDetail(p: TtsProvider): String = when (p) {
    TtsProvider.GEMINI -> "Recommended · Gemini TTS · free tier"
    TtsProvider.OPENROUTER -> "Gemini TTS through OpenRouter credits"
    TtsProvider.OPENAI -> "gpt-4o-mini-tts · shuts down 6 Jan 2027"
}

/**
 * Settings → Meditation voice (for the integrator to place in Settings): provider (Google AI Studio preselected,
 * OpenRouter, OpenAI), the provider's API key (encrypted in the same KeyVault as the AI coach, so one key serves
 * both), voice, and a sample. Self-contained: reads and writes [MedPrefs] + [KeyVault].
 */
@Composable
fun VoiceSettings(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    if (LocalInspectionMode.current) { VoiceSettingsCard(VoiceUi(), {}, {}, {}, {}, {}, {}, modifier = modifier); return }
    val prefs = remember { MedPrefs(ctx) }
    val vault = remember { KeyVault(ctx) }
    val scope = rememberCoroutineScope()
    fun load(): VoiceUi = VoiceUi(prefs.provider, TtsProvider.entries.mapNotNull { p -> runCatching { vault.load(p.coach) }.getOrNull()?.let { p to Redact.mask(it) } }.toMap(),
        prefs.voiceName, prefs.voiceOn)
    var ui by remember { mutableStateOf(VoiceUi()) }
    androidx.compose.runtime.LaunchedEffect(Unit) { ui = withContext(Dispatchers.IO) { load() } }
    VoiceSettingsCard(
        ui,
        onProvider = { p -> prefs.provider = p; ui = ui.copy(provider = p, voiceName = prefs.voiceName, testResult = null, testOk = null) },
        onSaveKey = { k -> scope.launch(Dispatchers.IO) { runCatching { vault.save(ui.provider.coach, k) }; ui = load() } },
        onClearKey = { scope.launch(Dispatchers.IO) { runCatching { vault.save(ui.provider.coach, null) }; ui = load() } },
        onVoice = { v -> prefs.voiceName = v; ui = ui.copy(voiceName = v) },
        onVoiceOn = { on -> prefs.voiceOn = on; ui = ui.copy(voiceOn = on) },
        onTest = {
            ui = ui.copy(testing = true, testResult = null, testOk = null)
            scope.launch {
                val (ok, msg) = withContext(Dispatchers.IO) { sample(ctx, ui.provider, ui.voiceName, vault) }
                ui = ui.copy(testing = false, testOk = ok, testResult = msg)
            }
        },
        modifier = modifier,
    )
}

/** Synthesises one short line with the chosen voice and plays it. Returns (ok, message). */
private fun sample(ctx: Context, p: TtsProvider, voice: String?, vault: KeyVault): Pair<Boolean, String> {
    val key = runCatching { vault.load(p.coach) }.getOrNull() ?: return false to "Save a key first."
    val v = TtsVoice(p, p.defaultModel, voice ?: TtsVoices.voiceName(p, MedMode.CALM), TtsVoices.defaultStyle(MedMode.CALM))
    return when (val o = TtsClient(UrlTtsHttp()).synth(v, key, "Let your shoulders soften, and take one slow breath with me.")) {
        is TtsClient.Outcome.Ok -> {
            runCatching {
                val f = File(TtsCache(ctx.cacheDir).sessionDir("voice_test").apply { mkdirs() }, "sample.pcm")
                TtsCache(ctx.cacheDir).write(f, o.pcm)
                val ms = TtsRequests.durationMs(o.pcm.size)
                val mixer = MedMixer(MedPlayer.SAMPLE_RATE, null, VoiceTrack(listOf(VoiceItem(0, "t", Clip(f, ms)))) { o.pcm }, emptyList(), ms,
                    fadeInMs = 1, fadeOutMs = 1, tailMs = 300)
                lateinit var pl: MedPlayer
                pl = MedPlayer(mixer) { Thread { runCatching { pl.release() } }.start() }
                pl.play()
            }
            true to "Sounds good · ${p.label} · ${v.voice}"
        }
        is TtsClient.Outcome.Failed -> false to o.message
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceSettingsCard(
    ui: VoiceUi,
    onProvider: (TtsProvider) -> Unit,
    onSaveKey: (String) -> Unit,
    onClearKey: () -> Unit,
    onVoice: (String?) -> Unit,
    onVoiceOn: (Boolean) -> Unit,
    onTest: () -> Unit,
    modifier: Modifier = Modifier,
    onLink: ((String) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val a = tk.atmos.medHome
    val ac = tk.readable(a.hi)
    val pr = ui.provider
    var keyText by remember(pr) { mutableStateOf("") }
    val open: (String) -> Unit = onLink ?: { url -> runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    GlassCard(modifier.fillMaxWidth(), a = a, glow = 0.22f, padding = 16.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                MiniOrb(a, Modifier.width(22.dp).height(22.dp), breathe = false)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    TileTitle("Meditation voice", ac)
                    Text("A natural AI voice for guided sessions", style = ty.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
                com.deb.pulse.ui.theme.GlassToggle(ui.voiceOn, onVoiceOn, a = a)
            }

            Spacer(Modifier.height(16.dp))
            MedLabel("Provider")
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                TtsProvider.ORDER.forEach { p ->
                    MedRow(p.label, providerDetail(p), onClick = { if (p != pr) onProvider(p) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (ui.savedKeys.containsKey(p)) Text("Key saved", style = ty.bodyS.copy(color = tk.readable(tk.status.success)), maxLines = 1, softWrap = false)
                            Spacer(Modifier.width(8.dp))
                            RadioDot(p == pr, ac, tk.controlLine)
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            MedLabel("${pr.label} API key")
            Spacer(Modifier.height(8.dp))
            if (ui.hasKey) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(ui.savedKeys[pr].orEmpty(), style = ty.body.copy(fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
                    Spacer(Modifier.width(12.dp))
                    Text("Saved · encrypted", style = ty.bodyS.copy(color = tk.readable(tk.status.success)), modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    PulseButton("Remove", onClearKey, kind = ButtonKind.Secondary, height = 36.dp)
                }
            } else {
                com.deb.pulse.ui.train.TextInput(keyText, { keyText = it.trim() }, "Paste your key", Modifier.fillMaxWidth(), secret = true)
                Text(keyLinkText(pr), style = ty.bodyS.copy(color = ac, textDecoration = TextDecoration.Underline),
                    modifier = Modifier.padding(top = 4.dp).heightIn(min = 48.dp).clickable { open(keyUrl(pr)) }.wrapContentHeight(), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(12.dp))
                PulseButton("Save key", { onSaveKey(keyText); keyText = "" }, Modifier.fillMaxWidth(), a = a, enabled = keyText.isNotEmpty())
            }
            Text("Shared with the AI coach: one key per provider, stored with Android Keystore encryption on this phone.",
                style = ty.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = 6.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)

            Spacer(Modifier.height(16.dp))
            MedLabel("Voice")
            Spacer(Modifier.height(8.dp))
            val voices = if (pr.geminiVoices) TtsVoices.GEMINI_CALM else TtsVoices.OPENAI_CALM
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassChip("Auto", ui.voiceName == null, ac, upper = false) { onVoice(null) }
                voices.forEach { v -> GlassChip(v, ui.voiceName == v, ac, upper = false) { onVoice(v) } }
            }
            Text("Auto uses ${TtsVoices.voiceName(pr, MedMode.CALM)}, and ${TtsVoices.voiceName(pr, MedMode.SLEEP)} for sleep.",
                style = ty.bodyS, modifier = Modifier.padding(top = 6.dp), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)

            if (ui.hasKey) {
                Spacer(Modifier.height(12.dp))
                if (ui.testResult != null) Text(ui.testResult, style = ty.bodyS.copy(color = if (ui.testOk == true) tk.status.success else tk.status.warn), maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 8.dp))
                PulseButton(if (ui.testing) "Playing a sample…" else "Play a sample", { if (!ui.testing) onTest() }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
            }
            Spacer(Modifier.height(16.dp))
            Text(if (ui.ready) "Only the session's words are sent to ${pr.label}, never health numbers. Clips are cached on the phone so playback is gapless."
                else "Without a key, sessions still run: captions on screen, singing bowls at each section, and breath haptics.",
                style = ty.bodyS.copy(color = tk.text.secondary), maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun RadioDot(on: Boolean, c: Color, off: Color) {
    androidx.compose.foundation.Canvas(Modifier.width(18.dp).height(18.dp)) {
        val r = size.minDimension / 2
        drawCircle(if (on) c else off, r - 1.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
        if (on) drawCircle(c, r * 0.5f)
    }
}
