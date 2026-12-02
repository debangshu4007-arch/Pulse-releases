package com.deb.pulse.ui.med

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.deb.pulse.coach.CoachPrefs
import com.deb.pulse.coach.KeyVault
import com.deb.pulse.data.hcwrite.HcLogPermissionPrefs
import com.deb.pulse.data.hcwrite.HcLogPermissions
import com.deb.pulse.data.store.HealthStore
import com.deb.pulse.log.MetricKey
import com.deb.pulse.med.MedAdvisor
import com.deb.pulse.med.MedEntry
import com.deb.pulse.med.MedLogStore
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.MedStats
import com.deb.pulse.med.MedSummary
import com.deb.pulse.med.SoundPreset
import com.deb.pulse.med.TtsProvider
import com.deb.pulse.med.TtsVoices
import com.deb.pulse.med.WeeklyNote
import com.deb.pulse.score.DailyScore
import com.deb.pulse.ui.fx.BackPill
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

// v1.0 wave B (v10b-medlog): theme tokens for this file (composable getters; capture into a local before a draw lambda).
private val tk: com.deb.pulse.ui.theme.PulseTokens
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.tokens
private val ty: com.deb.pulse.ui.PulseType
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.type

/** Route names for the integrator (MainActivity). [HOME] is the entry; the others are internal to [MeditationRoute]. */
object MedRoutes {
    const val HOME = "meditation"
    const val SETUP = "meditation/setup"
    const val SESSION = "meditation/session"
    const val STATS = "meditation/stats"
    const val VOICE = "meditation/voice"
    /** Intent extra MedService's notification sets on MainActivity ("pulse_route" = [HOME]). */
    const val EXTRA = "pulse_route"
}

data class MedData(
    val entries: List<MedEntry> = emptyList(),
    val summary: MedSummary = MedStats.summary(emptyList(), LocalDate.now(), ZoneId.systemDefault()),
    val note: WeeklyNote.Note? = null,
    val voice: VoiceUi = VoiceUi(),
    val coachWrites: Boolean = false,
    val checkIns: Map<String, String> = emptyMap(),
)

/** Loads history, stats, the weekly note and voice readiness (IO), and keeps setup choices in [MedPrefs]. */
class MedViewModel(app: Application) : AndroidViewModel(app) {
    val prefs = MedPrefs(app)
    private val _data = MutableStateFlow(MedData())
    val data = _data.asStateFlow()

    init { reload() }

    fun reload() = viewModelScope.launch(Dispatchers.IO) {
        val app = getApplication<Application>()
        val zone = ZoneId.systemDefault(); val today = LocalDate.now()
        val entries = runCatching { MedLogStore(app.filesDir).all() }.getOrDefault(emptyList())
        val vault = KeyVault(app)
        val saved = TtsProvider.entries.filter { runCatching { vault.has(it.coach) }.getOrDefault(false) }.associateWith { "••••" }
        val coach = CoachPrefs(app).let { cp -> cp.enabled && runCatching { vault.has(cp.provider) }.getOrDefault(false) }
        val summary = MedStats.summary(entries, today, zone)
        _data.value = _data.value.copy(entries = entries, summary = summary, voice = VoiceUi(prefs.provider, saved, prefs.voiceName, prefs.voiceOn),
            coachWrites = coach, checkIns = prefs.checkIns())
        val note = runCatching { WeeklyNote.load(HealthStore(app), entries, today, zone) }.getOrNull()
        _data.value = _data.value.copy(note = note)
    }

    fun voiceLabel(v: VoiceUi, mode: MedMode): String? {
        if (!v.ready) return null
        val p = (listOf(v.provider) + TtsProvider.ORDER).firstOrNull { v.savedKeys.containsKey(it) } ?: return null
        return "${p.label} · ${if (p == v.provider) v.voiceName ?: TtsVoices.voiceName(p, mode) else TtsVoices.voiceName(p, mode)}"
    }

    fun checkIn(id: String, v: String?) { prefs.setCheckIn(id, v); _data.value = _data.value.copy(checkIns = prefs.checkIns()) }
}

/**
 * Entry composable for the integrator: the whole meditation feature behind one route ([MedRoutes.HOME]).
 * [scores] = the cached daily scores (PulseViewModel.cache.value.scores), newest used for today's suggestion and the
 * coach's script. [onOpenVoiceSettings]: open Settings' voice section instead of the built-in voice page.
 * While a session is preparing, playing, paused or on its end screen, this always shows the session (so the
 * notification's tap lands on the player).
 */
@Composable
fun MeditationRoute(scores: List<DailyScore>, onBack: () -> Unit, onOpenVoiceSettings: (() -> Unit)? = null, startMode: MedMode? = null) {
    val ctx = LocalContext.current
    val vm: MedViewModel = viewModel()
    val data by vm.data.collectAsState()
    val run by MedRuntime.state.collectAsState()
    var screen by rememberSaveable { mutableStateOf(if (startMode != null) MedRoutes.SETUP else MedRoutes.HOME) }
    var mode by rememberSaveable { mutableStateOf(startMode ?: MedMode.CALM) }
    var minutes by rememberSaveable { mutableStateOf(vm.prefs.minutes(startMode ?: MedMode.CALM)) }
    var sound by remember { mutableStateOf(vm.prefs.sound(startMode ?: MedMode.CALM)) }
    var haptics by remember { mutableStateOf(vm.prefs.haptics) }
    var dndOff by remember { mutableStateOf(vm.prefs.dndHintDismissed) }

    val latest = remember(scores) { scores.maxByOrNull { it.date } }
    val now = LocalTime.now()
    val suggested = MedAdvisor.suggest(latest?.recovery?.score, latest?.sleep?.debtMin?.toInt(), now)
    val reason = MedAdvisor.reason(suggested, latest?.recovery?.score, now)

    val inSession = run.phase != RunPhase.IDLE
    // v1.0.1: keep a session for the last-used setup prepared in the background (unmetered network only).
    LaunchedEffect(Unit) { MedPrefetch.onOpen(ctx) }
    LaunchedEffect(run.phase) { if (run.phase == RunPhase.ENDED || run.phase == RunPhase.IDLE) vm.reload() }

    fun choose(m: MedMode) { mode = m; minutes = vm.prefs.minutes(m); sound = vm.prefs.sound(m); screen = MedRoutes.SETUP }
    fun begin() {
        vm.prefs.setMinutes(mode, minutes); vm.prefs.setSound(mode, sound)
        MedRuntime.prepare(ctx, MedRequest(mode, minutes, sound, latest, data.entries.sortedByDescending { it.endMs }.take(5).map { it.title }))
    }
    val voiceOpen: () -> Unit = { if (onOpenVoiceSettings != null) onOpenVoiceSettings() else screen = MedRoutes.VOICE }

    val hcLauncher = rememberLauncherForActivityResult(HcLogPermissions.contract()) { granted ->
        if (HcLogPermissions.canWrite(MetricKey.MINDFULNESS, granted)) MedRuntime.retryHealth(ctx)
    }

    BackHandler(enabled = true) {
        when {
            run.phase == RunPhase.PREPARING -> MedRuntime.cancelPrepare()
            run.phase == RunPhase.READY || run.phase == RunPhase.ENDED -> MedRuntime.close()
            run.phase == RunPhase.PLAYING || run.phase == RunPhase.PAUSED -> onBack() // keeps playing; the notification has controls
            screen != MedRoutes.HOME -> { if (screen == MedRoutes.VOICE) vm.reload(); screen = MedRoutes.HOME }
            else -> onBack()
        }
    }

    val key = if (inSession) MedRoutes.SESSION else screen
    AnimatedContent(key, transitionSpec = { fadeIn(androidx.compose.animation.core.tween(320)) togetherWith fadeOut(androidx.compose.animation.core.tween(220)) }, label = "med") { k ->
        when (k) {
            MedRoutes.SESSION -> SessionHost(run, data, vm, hcLauncher = { HcLogPermissionPrefs(ctx).markAsked(MetricKey.MINDFULNESS); hcLauncher.launch(HcLogPermissions.forMetric(MetricKey.MINDFULNESS)) },
                dndOff = dndOff, onDismissDnd = { dndOff = true; vm.prefs.dndHintDismissed = true })
            MedRoutes.SETUP -> MedSetupScreen(
                MedSetupUi(mode, minutes, sound, data.voice.ready, vm.voiceLabel(data.voice, mode), haptics, if (mode == suggested) reason else null),
                onMinutes = { minutes = it }, onSound = { sound = it },
                onHaptics = { haptics = it; vm.prefs.haptics = it }, onVoice = voiceOpen, onBegin = { begin() }, onBack = { screen = MedRoutes.HOME })
            MedRoutes.STATS -> MedStatsScreen(data.summary, data.note, data.entries, data.checkIns, LocalDate.now(), onBack = { screen = MedRoutes.HOME })
            MedRoutes.VOICE -> Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(14.dp)) {
                BackPill("Meditate") { vm.reload(); screen = MedRoutes.HOME }
                Spacer(Modifier.height(14.dp))
                VoiceSettings()
            }
            else -> MedHomeScreen(
                MedHomeUi(suggested, vm.prefs.minutes(suggested), reason, latest?.recovery?.score, latest?.sleep?.score, data.summary, data.note,
                    data.voice.ready, vm.voiceLabel(data.voice, suggested), data.coachWrites, data.entries, LocalDate.now(), greeting(now)),
                onBack = onBack, onMode = { choose(it) }, onBeginSuggested = { choose(suggested) }, onStats = { screen = MedRoutes.STATS }, onVoice = voiceOpen)
        }
    }
}

fun greeting(t: LocalTime): String = when (t.hour) {
    in 4..10 -> "Good morning"
    in 11..16 -> "Take a breath"
    in 17..20 -> "Good evening"
    else -> "Time to wind down"
}

@Composable
private fun SessionHost(run: MedRun, data: MedData, vm: MedViewModel, hcLauncher: () -> Unit, dndOff: Boolean, onDismissDnd: () -> Unit) {
    val ctx = LocalContext.current
    val s = run.session
    when {
        run.phase == RunPhase.PREPARING || s == null && run.phase != RunPhase.ENDED ->
            MedPreparingScreen(run.mode ?: MedMode.CALM, run.minutes, run.prepTitle, run.prep, onCancel = { MedRuntime.cancelPrepare() })
        run.phase == RunPhase.ENDED && run.entry != null -> {
            val e = run.entry
            val summary = remember(data.entries, e) { MedStats.summary((data.entries.filter { it.id != e.id } + e), LocalDate.now(), ZoneId.systemDefault()) }
            MedEndScreen(e, summary, run.hc, data.checkIns[e.id], onCheckIn = { vm.checkIn(e.id, it) }, onAllowHc = hcLauncher, onDone = { MedRuntime.close() })
        }
        s != null -> {
            val pos = remember { mutableLongStateOf(0L) }
            LaunchedEffect(run.phase) {
                pos.longValue = MedRuntime.positionMs()
                if (run.phase == RunPhase.PLAYING) while (true) withFrameMillis { pos.longValue = MedRuntime.positionMs() }
            }
            val nm = remember { ctx.getSystemService(NotificationManager::class.java) }
            val dnd = !dndOff && runCatching { nm?.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL }.getOrDefault(false)
            MedPlayerScreen(
                MedPlayerUi(s, run.phase, run.haptics, run.captions, run.gains, suggestDnd = dnd),
                pos, onPlayPause = { MedRuntime.toggle(ctx) }, onEnd = { MedRuntime.close() }, onHaptics = { MedRuntime.setHaptics(it) },
                onGains = { MedRuntime.setGains(it) }, onSound = { MedRuntime.setSound(it) }, onCaptions = { MedRuntime.setCaptions(it) },
                onDnd = {
                    runCatching { ctx.startActivity(Intent("android.settings.ZEN_MODE_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_SOUND_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                },
                onDismissDnd = onDismissDnd,
            )
        }
    }
}

@Suppress("unused") private val keepBox: @Composable () -> Unit = { Box(Modifier) {} }
@Suppress("unused") private val keepSound = SoundPreset.SILENCE
