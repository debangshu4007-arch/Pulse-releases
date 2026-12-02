package com.deb.pulse.render

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deb.pulse.log.Bmi
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.BodyPosition
import com.deb.pulse.log.Bp
import com.deb.pulse.log.BpLocation
import com.deb.pulse.log.CheckIn
import com.deb.pulse.log.DoseStatus
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.Height
import com.deb.pulse.log.LogHistory
import com.deb.pulse.log.LogPayload
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.Supplement
import com.deb.pulse.log.SupplementCategory
import com.deb.pulse.log.SupplementSchedule
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import com.deb.pulse.med.BreathPhase
import com.deb.pulse.med.Clip
import com.deb.pulse.med.Ev
import com.deb.pulse.med.MedContext
import com.deb.pulse.med.MedEntry
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.MedScript
import com.deb.pulse.med.MedStats
import com.deb.pulse.med.OfflineScripts
import com.deb.pulse.med.QueuePlan
import com.deb.pulse.med.TimelineBuilder
import com.deb.pulse.med.TtsProvider
import com.deb.pulse.med.TtsVoice
import com.deb.pulse.med.WeeklyNote
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.log.CheckInContent
import com.deb.pulse.ui.log.EcgAttachContent
import com.deb.pulse.ui.log.EcgFile
import com.deb.pulse.ui.log.MetricHistoryScreen
import com.deb.pulse.ui.log.QuickLogContent
import com.deb.pulse.ui.log.QuickLogContext
import com.deb.pulse.ui.log.ScheduleEditorContent
import com.deb.pulse.ui.log.SupplementsScreen
import com.deb.pulse.ui.med.HcSave
import com.deb.pulse.ui.med.MedEndScreen
import com.deb.pulse.ui.med.MedGains
import com.deb.pulse.ui.med.MedHomeScreen
import com.deb.pulse.ui.med.MedHomeUi
import com.deb.pulse.ui.med.MedPlayerScreen
import com.deb.pulse.ui.med.MedPlayerUi
import com.deb.pulse.ui.med.MedPreparingScreen
import com.deb.pulse.ui.med.MedSessionData
import com.deb.pulse.ui.med.MedSetupScreen
import com.deb.pulse.ui.med.MedSetupUi
import com.deb.pulse.ui.med.MedStatsScreen
import com.deb.pulse.ui.med.PrepProgress
import com.deb.pulse.ui.med.PrepStep
import com.deb.pulse.ui.med.RunPhase
import com.deb.pulse.ui.med.VoiceSettingsCard
import com.deb.pulse.ui.med.VoiceUi
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseTokens
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.TimeZone
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v1.0 wave B (v10b-medlog) renders → design/screens-v1.0/wave-b/v10b-medlog (-Ppulse.render -Ppulse.renderOut=…):
 * meditation home / setup / player (peak inhale, caption, ready, mixer) / end / voice, quick-log sheets (water, weight,
 * BP edit, check-in, ECG), weight history (with the baseline section), supplements and the schedule editor, each in
 * Pulse, Barbie Pink, Cyberpunk at 393 dp and Pulse at 360 dp × font 1.3. Fixed clock: Wed 28 Oct 2026 13:25 IST.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V10bMedLogRender : RenderBase() {
    private val now = 1_793_174_100_000L
    private val h = 3_600_000L
    private val d = 24 * h
    private val today = LocalDate.of(2026, 10, 28)
    private val zone = ZoneId.of("Asia/Kolkata")

    @Before fun tz() { TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata")) }

    private fun themed(t: PulseTokens, font: Float, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme(tokens = t) {
                val dd = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(dd.density, font)) { content() }
            }
        }
        rule.mainClock.advanceTimeBy(64)
    }

    private fun rec(p: LogPayload, ts: Long, src: SourceType = SourceType.MANUAL, notes: String? = null) =
        if (src.isImport) LogRecords.imported(p, ts, null, 19800, src, "ref-$ts", if (src == SourceType.IMPORTED_HC) "Health Connect" else "Google Health", now)
        else LogRecords.create(p, ts, now, sourceType = src, notes = notes)

    @Composable private fun sheet(content: @Composable (Modifier) -> Unit) {
        Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.scrim))
            content(Modifier.navigationBarsPadding().padding(8.dp))
        }
    }

    private fun entries(): List<MedEntry> {
        val out = ArrayList<MedEntry>()
        val modes = listOf(MedMode.CALM, MedMode.SLEEP, MedMode.FOCUS, MedMode.RECOVERY, MedMode.BODY_SCAN, MedMode.BOX)
        listOf(0, 1, 2, 3, 6, 9, 10, 13).forEachIndexed { i, back ->
            val end = today.minusDays(back.toLong()).atTime(21, 30).atZone(zone).toInstant().toEpochMilli()
            val m = modes[i % modes.size]
            val sec = listOf(600, 900, 480, 720, 600, 300, 600, 1200)[i]
            out += MedEntry("e$i", end - sec * 1000L, end, m, sec, if (i == 3) sec / 2 else sec, listOf("Settling the day", "Into sleep", "A clear start", "Easy exhales", "Head to toe", "Four sides")[i % 6], MedScript.Source.AI)
        }
        return out
    }
    private val summary get() = MedStats.summary(entries(), today, zone)

    private fun session(mode: MedMode, min: Int, voiced: Boolean): MedSessionData {
        val ctx = MedContext(mode, min, LocalTime.of(20, 30), today, recovery = 28)
        val script = OfflineScripts.build(ctx, "r-${mode.id}").copy(title = when (mode) {
            MedMode.BODY_SCAN -> "Head to toe, slowly"; MedMode.RECOVERY -> "Long, easy exhales"; else -> "Settling the evening" },
            why = "Recovery is low today, so this one leans on long, easy exhales.")
        val t0 = TimelineBuilder.build(script)
        val clips = if (voiced) t0.cues().mapValues { (k, v) -> Clip(File("none/$k"), TimelineBuilder.estimateMs(v, mode.pace.wpm)) } else emptyMap()
        val t = TimelineBuilder.build(script, QueuePlan.spokenMs(clips))
        val plan = QueuePlan.plan(t, clips)
        return MedSessionData(script.id, script, t, plan, if (voiced) TtsVoice(TtsProvider.GEMINI, TtsProvider.GEMINI.defaultModel, "Sulafat", "warm") else null,
            if (voiced) null else "No voice key yet", null, script.sound)
    }
    private fun inhale(s: MedSessionData) = s.timeline.events.filterIsInstance<Ev.Breath>().first { it.phase == BreathPhase.INHALE && it.cycle >= 2 }.let { it.startMs + it.durMs - 200 }
    private fun speaking(s: MedSessionData) = s.timeline.events.filterIsInstance<Ev.Speak>()[2].let { it.startMs + it.durMs / 2 }

    @Composable private fun player(s: MedSessionData, phase: RunPhase, posMs: Long, mixer: Boolean = false, dnd: Boolean = false) {
        MedPlayerScreen(MedPlayerUi(s, phase, haptics = true, captions = true, gains = MedGains(), suggestDnd = dnd), androidx.compose.runtime.remember { mutableLongStateOf(posMs) },
            {}, {}, {}, {}, {}, {}, mixerOpen = mixer, forceBakedBody = true)
    }

    @Composable private fun weightHistory() {
        val recs = listOf(
            rec(Weight(72.1, bodyFatPct = 18.4), now - 2 * h), rec(Weight(72.1), now - 2 * h + 60_000, SourceType.IMPORTED_HC),
            rec(Weight(72.6), now - d - 3 * h), rec(Weight(72.9), now - 3 * d, SourceType.IMPORTED_HC),
            rec(Weight(73.2, bodyFatPct = 18.9), now - 5 * d, notes = "After travel"),
        ) + (6..40 step 2).map { rec(Weight(73.0 + (it % 5) * 0.15 + it * 0.02), now - it * d) }
        val height = rec(Height(178.0), now - 40 * d)
        val bmi = Bmi.fromRecords(recs + height, BmiCutoffs.ASIA_PACIFIC)
        MetricHistoryScreen(MetricKey.WEIGHT, LogHistory.collapse(recs), UnitSystem.METRIC, now, {}, {}, {}, bmi = bmi, onRelated = {})
    }

    @Composable private fun supplements() {
        val vitD = SupplementSchedule("s1", "Vitamin D3", SupplementCategory.SUPPLEMENT, 1000.0, "IU", listOf("08:00"))
        val omega = SupplementSchedule("s2", "Omega-3", SupplementCategory.SUPPLEMENT, 1.0, "capsule", listOf("08:00", "20:00"))
        val mag = SupplementSchedule("s3", "Magnesium glycinate", SupplementCategory.SUPPLEMENT, 200.0, "mg", listOf("22:00"), setOf(1, 2, 3, 4, 5))
        val med = SupplementSchedule("s4", "Cetirizine", SupplementCategory.MEDICATION, 10.0, "mg", listOf("21:00"), active = false)
        val todays = listOf(
            rec(Supplement("Vitamin D3", dose = 1000.0, unit = "IU", status = DoseStatus.TAKEN, scheduleId = "s1"), now - 5 * h),
            rec(Supplement("Omega-3", dose = 1.0, unit = "capsule", status = DoseStatus.SKIPPED, scheduleId = "s2"), now - 5 * h),
            rec(Supplement("Electrolytes", dose = 1.0, unit = "tablet", status = DoseStatus.TAKEN), now - 2 * h),
        )
        SupplementsScreen(listOf(vitD, omega, mag, med), todays, now, {}, { _, _ -> }, {}, {}, {})
    }

    @Config(qualifiers = "w393dp-h1900dp-xhdpi")
    @Test fun t_m01_home_pulse() { themed(Presets.PulseDefault, 1.0f) { MedHomeScreen(MedHomeUi(MedMode.RECOVERY, 10, "Recovery is low today, so this one leans on long, easy exhales.", 28, 74, summary, WeeklyNote.Note.Suppressed("Meditate on 2 more days to compare your sleep.", 1, 9), voiceReady = false, coachWrites = true, today = today, greeting = "Good evening"), {}, {}, {}, {}, {}) }; shot("m01-home-pulse", 1400) }

    @Config(qualifiers = "w393dp-h1900dp-xhdpi")
    @Test fun t_m01_home_barbie() { themed(Presets.BarbiePink, 1.0f) { MedHomeScreen(MedHomeUi(MedMode.RECOVERY, 10, "Recovery is low today, so this one leans on long, easy exhales.", 28, 74, summary, WeeklyNote.Note.Suppressed("Meditate on 2 more days to compare your sleep.", 1, 9), voiceReady = false, coachWrites = true, today = today, greeting = "Good evening"), {}, {}, {}, {}, {}) }; shot("m01-home-barbie", 1400) }

    @Config(qualifiers = "w393dp-h1900dp-xhdpi")
    @Test fun t_m01_home_cyber() { themed(Presets.Cyberpunk, 1.0f) { MedHomeScreen(MedHomeUi(MedMode.RECOVERY, 10, "Recovery is low today, so this one leans on long, easy exhales.", 28, 74, summary, WeeklyNote.Note.Suppressed("Meditate on 2 more days to compare your sleep.", 1, 9), voiceReady = false, coachWrites = true, today = today, greeting = "Good evening"), {}, {}, {}, {}, {}) }; shot("m01-home-cyber", 1400) }

    @Config(qualifiers = "w360dp-h2375dp-xhdpi")
    @Test fun t_m01_home_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { MedHomeScreen(MedHomeUi(MedMode.RECOVERY, 10, "Recovery is low today, so this one leans on long, easy exhales.", 28, 74, summary, WeeklyNote.Note.Suppressed("Meditate on 2 more days to compare your sleep.", 1, 9), voiceReady = false, coachWrites = true, today = today, greeting = "Good evening"), {}, {}, {}, {}, {}) }; shot("m01-home-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h1100dp-xhdpi")
    @Test fun t_m02_setup_pulse() { themed(Presets.PulseDefault, 1.0f) { MedSetupScreen(MedSetupUi(MedMode.CALM, 12, MedMode.CALM.sound, true, "Google AI Studio · Sulafat", true), {}, {}, {}, {}, {}, {}) }; shot("m02-setup-pulse", 1400) }

    @Config(qualifiers = "w393dp-h1100dp-xhdpi")
    @Test fun t_m02_setup_barbie() { themed(Presets.BarbiePink, 1.0f) { MedSetupScreen(MedSetupUi(MedMode.CALM, 12, MedMode.CALM.sound, true, "Google AI Studio · Sulafat", true), {}, {}, {}, {}, {}, {}) }; shot("m02-setup-barbie", 1400) }

    @Config(qualifiers = "w393dp-h1100dp-xhdpi")
    @Test fun t_m02_setup_cyber() { themed(Presets.Cyberpunk, 1.0f) { MedSetupScreen(MedSetupUi(MedMode.CALM, 12, MedMode.CALM.sound, true, "Google AI Studio · Sulafat", true), {}, {}, {}, {}, {}, {}) }; shot("m02-setup-cyber", 1400) }

    @Config(qualifiers = "w360dp-h1375dp-xhdpi")
    @Test fun t_m02_setup_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { MedSetupScreen(MedSetupUi(MedMode.CALM, 12, MedMode.CALM.sound, true, "Google AI Studio · Sulafat", true), {}, {}, {}, {}, {}, {}) }; shot("m02-setup-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m03_player_inhale_recovery_pulse() { themed(Presets.PulseDefault, 1.0f) { run { val s = session(MedMode.RECOVERY, 10, true); player(s, RunPhase.PLAYING, inhale(s)) } }; shot("m03-player-inhale-recovery-pulse", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m03_player_inhale_recovery_barbie() { themed(Presets.BarbiePink, 1.0f) { run { val s = session(MedMode.RECOVERY, 10, true); player(s, RunPhase.PLAYING, inhale(s)) } }; shot("m03-player-inhale-recovery-barbie", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m03_player_inhale_recovery_cyber() { themed(Presets.Cyberpunk, 1.0f) { run { val s = session(MedMode.RECOVERY, 10, true); player(s, RunPhase.PLAYING, inhale(s)) } }; shot("m03-player-inhale-recovery-cyber", 1400) }

    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    @Test fun t_m03_player_inhale_recovery_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { run { val s = session(MedMode.RECOVERY, 10, true); player(s, RunPhase.PLAYING, inhale(s)) } }; shot("m03-player-inhale-recovery-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m04_player_caption_focus_pulse() { themed(Presets.PulseDefault, 1.0f) { run { val s = session(MedMode.FOCUS, 10, true); player(s, RunPhase.PLAYING, speaking(s)) } }; shot("m04-player-caption-focus-pulse", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m04_player_caption_focus_barbie() { themed(Presets.BarbiePink, 1.0f) { run { val s = session(MedMode.FOCUS, 10, true); player(s, RunPhase.PLAYING, speaking(s)) } }; shot("m04-player-caption-focus-barbie", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m04_player_caption_focus_cyber() { themed(Presets.Cyberpunk, 1.0f) { run { val s = session(MedMode.FOCUS, 10, true); player(s, RunPhase.PLAYING, speaking(s)) } }; shot("m04-player-caption-focus-cyber", 1400) }

    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    @Test fun t_m04_player_caption_focus_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { run { val s = session(MedMode.FOCUS, 10, true); player(s, RunPhase.PLAYING, speaking(s)) } }; shot("m04-player-caption-focus-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m05_player_ready_open_pulse() { themed(Presets.PulseDefault, 1.0f) { player(session(MedMode.OPEN, 10, false), RunPhase.READY, 0, dnd = true) }; shot("m05-player-ready-open-pulse", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m05_player_ready_open_barbie() { themed(Presets.BarbiePink, 1.0f) { player(session(MedMode.OPEN, 10, false), RunPhase.READY, 0, dnd = true) }; shot("m05-player-ready-open-barbie", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m05_player_ready_open_cyber() { themed(Presets.Cyberpunk, 1.0f) { player(session(MedMode.OPEN, 10, false), RunPhase.READY, 0, dnd = true) }; shot("m05-player-ready-open-cyber", 1400) }

    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    @Test fun t_m05_player_ready_open_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { player(session(MedMode.OPEN, 10, false), RunPhase.READY, 0, dnd = true) }; shot("m05-player-ready-open-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m06_player_mixer_pulse() { themed(Presets.PulseDefault, 1.0f) { player(session(MedMode.CALM, 8, true), RunPhase.PAUSED, 95_000, mixer = true) }; shot("m06-player-mixer-pulse", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m06_player_mixer_barbie() { themed(Presets.BarbiePink, 1.0f) { player(session(MedMode.CALM, 8, true), RunPhase.PAUSED, 95_000, mixer = true) }; shot("m06-player-mixer-barbie", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m06_player_mixer_cyber() { themed(Presets.Cyberpunk, 1.0f) { player(session(MedMode.CALM, 8, true), RunPhase.PAUSED, 95_000, mixer = true) }; shot("m06-player-mixer-cyber", 1400) }

    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    @Test fun t_m06_player_mixer_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { player(session(MedMode.CALM, 8, true), RunPhase.PAUSED, 95_000, mixer = true) }; shot("m06-player-mixer-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m07_end_pulse() { themed(Presets.PulseDefault, 1.0f) { MedEndScreen(entries().first(), summary, HcSave.Written, "calmer", {}, {}, {}) }; shot("m07-end-pulse", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m07_end_barbie() { themed(Presets.BarbiePink, 1.0f) { MedEndScreen(entries().first(), summary, HcSave.Written, "calmer", {}, {}, {}) }; shot("m07-end-barbie", 1400) }

    @Config(qualifiers = "w393dp-h852dp-xhdpi")
    @Test fun t_m07_end_cyber() { themed(Presets.Cyberpunk, 1.0f) { MedEndScreen(entries().first(), summary, HcSave.Written, "calmer", {}, {}, {}) }; shot("m07-end-cyber", 1400) }

    @Config(qualifiers = "w360dp-h780dp-xhdpi")
    @Test fun t_m07_end_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { MedEndScreen(entries().first(), summary, HcSave.Written, "calmer", {}, {}, {}) }; shot("m07-end-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h1300dp-xhdpi")
    @Test fun t_m08_voice_pulse() { themed(Presets.PulseDefault, 1.0f) { Column(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page).verticalScroll(rememberScrollState()).statusBarsPadding().padding(16.dp)) { VoiceSettingsCard(VoiceUi(), {}, {}, {}, {}, {}, {}, onLink = {}) } }; shot("m08-voice-pulse", 1400) }

    @Config(qualifiers = "w393dp-h1300dp-xhdpi")
    @Test fun t_m08_voice_barbie() { themed(Presets.BarbiePink, 1.0f) { Column(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page).verticalScroll(rememberScrollState()).statusBarsPadding().padding(16.dp)) { VoiceSettingsCard(VoiceUi(), {}, {}, {}, {}, {}, {}, onLink = {}) } }; shot("m08-voice-barbie", 1400) }

    @Config(qualifiers = "w393dp-h1300dp-xhdpi")
    @Test fun t_m08_voice_cyber() { themed(Presets.Cyberpunk, 1.0f) { Column(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page).verticalScroll(rememberScrollState()).statusBarsPadding().padding(16.dp)) { VoiceSettingsCard(VoiceUi(), {}, {}, {}, {}, {}, {}, onLink = {}) } }; shot("m08-voice-cyber", 1400) }

    @Config(qualifiers = "w360dp-h1625dp-xhdpi")
    @Test fun t_m08_voice_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { Column(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page).verticalScroll(rememberScrollState()).statusBarsPadding().padding(16.dp)) { VoiceSettingsCard(VoiceUi(), {}, {}, {}, {}, {}, {}, onLink = {}) } }; shot("m08-voice-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h1000dp-xhdpi")
    @Test fun t_l01_water_sheet_pulse() { themed(Presets.PulseDefault, 1.0f) { sheet { m -> QuickLogContent(MetricKey.WATER, null, UnitSystem.METRIC, now, { _, _, _ -> }, m, context = QuickLogContext(todayWaterMl = 1250.0)) } }; shot("l01-water-sheet-pulse", 1400) }

    @Config(qualifiers = "w393dp-h1000dp-xhdpi")
    @Test fun t_l01_water_sheet_barbie() { themed(Presets.BarbiePink, 1.0f) { sheet { m -> QuickLogContent(MetricKey.WATER, null, UnitSystem.METRIC, now, { _, _, _ -> }, m, context = QuickLogContext(todayWaterMl = 1250.0)) } }; shot("l01-water-sheet-barbie", 1400) }

    @Config(qualifiers = "w393dp-h1000dp-xhdpi")
    @Test fun t_l01_water_sheet_cyber() { themed(Presets.Cyberpunk, 1.0f) { sheet { m -> QuickLogContent(MetricKey.WATER, null, UnitSystem.METRIC, now, { _, _, _ -> }, m, context = QuickLogContext(todayWaterMl = 1250.0)) } }; shot("l01-water-sheet-cyber", 1400) }

    @Config(qualifiers = "w360dp-h1250dp-xhdpi")
    @Test fun t_l01_water_sheet_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { sheet { m -> QuickLogContent(MetricKey.WATER, null, UnitSystem.METRIC, now, { _, _, _ -> }, m, context = QuickLogContext(todayWaterMl = 1250.0)) } }; shot("l01-water-sheet-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h1000dp-xhdpi")
    @Test fun t_l02_weight_sheet_pulse() { themed(Presets.PulseDefault, 1.0f) { sheet { m -> QuickLogContent(MetricKey.WEIGHT, null, UnitSystem.METRIC, now, { _, _, _ -> }, m, context = QuickLogContext(last = rec(Weight(72.4), now - 2 * d))) } }; shot("l02-weight-sheet-pulse", 1400) }

    @Config(qualifiers = "w393dp-h1000dp-xhdpi")
    @Test fun t_l02_weight_sheet_barbie() { themed(Presets.BarbiePink, 1.0f) { sheet { m -> QuickLogContent(MetricKey.WEIGHT, null, UnitSystem.METRIC, now, { _, _, _ -> }, m, context = QuickLogContext(last = rec(Weight(72.4), now - 2 * d))) } }; shot("l02-weight-sheet-barbie", 1400) }

    @Config(qualifiers = "w393dp-h1000dp-xhdpi")
    @Test fun t_l02_weight_sheet_cyber() { themed(Presets.Cyberpunk, 1.0f) { sheet { m -> QuickLogContent(MetricKey.WEIGHT, null, UnitSystem.METRIC, now, { _, _, _ -> }, m, context = QuickLogContext(last = rec(Weight(72.4), now - 2 * d))) } }; shot("l02-weight-sheet-cyber", 1400) }

    @Config(qualifiers = "w360dp-h1250dp-xhdpi")
    @Test fun t_l02_weight_sheet_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { sheet { m -> QuickLogContent(MetricKey.WEIGHT, null, UnitSystem.METRIC, now, { _, _, _ -> }, m, context = QuickLogContext(last = rec(Weight(72.4), now - 2 * d))) } }; shot("l02-weight-sheet-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h1100dp-xhdpi")
    @Test fun t_l03_bp_sheet_edit_pulse() { themed(Presets.PulseDefault, 1.0f) { sheet { m -> QuickLogContent(MetricKey.BP, rec(Bp(128, 82, 68, BpLocation.LEFT_UPPER_ARM, BodyPosition.SITTING_DOWN), now - h), UnitSystem.METRIC, now, { _, _, _ -> }, m, onDelete = {}) } }; shot("l03-bp-sheet-edit-pulse", 1400) }

    @Config(qualifiers = "w393dp-h1100dp-xhdpi")
    @Test fun t_l03_bp_sheet_edit_barbie() { themed(Presets.BarbiePink, 1.0f) { sheet { m -> QuickLogContent(MetricKey.BP, rec(Bp(128, 82, 68, BpLocation.LEFT_UPPER_ARM, BodyPosition.SITTING_DOWN), now - h), UnitSystem.METRIC, now, { _, _, _ -> }, m, onDelete = {}) } }; shot("l03-bp-sheet-edit-barbie", 1400) }

    @Config(qualifiers = "w393dp-h1100dp-xhdpi")
    @Test fun t_l03_bp_sheet_edit_cyber() { themed(Presets.Cyberpunk, 1.0f) { sheet { m -> QuickLogContent(MetricKey.BP, rec(Bp(128, 82, 68, BpLocation.LEFT_UPPER_ARM, BodyPosition.SITTING_DOWN), now - h), UnitSystem.METRIC, now, { _, _, _ -> }, m, onDelete = {}) } }; shot("l03-bp-sheet-edit-cyber", 1400) }

    @Config(qualifiers = "w360dp-h1375dp-xhdpi")
    @Test fun t_l03_bp_sheet_edit_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { sheet { m -> QuickLogContent(MetricKey.BP, rec(Bp(128, 82, 68, BpLocation.LEFT_UPPER_ARM, BodyPosition.SITTING_DOWN), now - h), UnitSystem.METRIC, now, { _, _, _ -> }, m, onDelete = {}) } }; shot("l03-bp-sheet-edit-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h1200dp-xhdpi")
    @Test fun t_l04_checkin_sheet_pulse() { themed(Presets.PulseDefault, 1.0f) { sheet { m -> CheckInContent(rec(CheckIn(energy = 4, stress = 2, soreness = 3, alcoholUnits = 1.0, caffeineMg = 160.0, tags = listOf("travel", "late_screen")), now - h), now, { _, _, _ -> }, m) } }; shot("l04-checkin-sheet-pulse", 1400) }

    @Config(qualifiers = "w393dp-h1200dp-xhdpi")
    @Test fun t_l04_checkin_sheet_barbie() { themed(Presets.BarbiePink, 1.0f) { sheet { m -> CheckInContent(rec(CheckIn(energy = 4, stress = 2, soreness = 3, alcoholUnits = 1.0, caffeineMg = 160.0, tags = listOf("travel", "late_screen")), now - h), now, { _, _, _ -> }, m) } }; shot("l04-checkin-sheet-barbie", 1400) }

    @Config(qualifiers = "w393dp-h1200dp-xhdpi")
    @Test fun t_l04_checkin_sheet_cyber() { themed(Presets.Cyberpunk, 1.0f) { sheet { m -> CheckInContent(rec(CheckIn(energy = 4, stress = 2, soreness = 3, alcoholUnits = 1.0, caffeineMg = 160.0, tags = listOf("travel", "late_screen")), now - h), now, { _, _, _ -> }, m) } }; shot("l04-checkin-sheet-cyber", 1400) }

    @Config(qualifiers = "w360dp-h1500dp-xhdpi")
    @Test fun t_l04_checkin_sheet_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { sheet { m -> CheckInContent(rec(CheckIn(energy = 4, stress = 2, soreness = 3, alcoholUnits = 1.0, caffeineMg = 160.0, tags = listOf("travel", "late_screen")), now - h), now, { _, _, _ -> }, m) } }; shot("l04-checkin-sheet-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h1200dp-xhdpi")
    @Test fun t_l05_ecg_sheet_pulse() { themed(Presets.PulseDefault, 1.0f) { sheet { m -> EcgAttachContent(rec(Ecg("Fitbit", "Sinus rhythm", 64), now - 3 * h), listOf(EcgFile("fitbit-ecg-2026-10-27.pdf", "application/pdf", 182_000)), now, {}, {}, { _, _, _, _ -> }, m, onDelete = {}) } }; shot("l05-ecg-sheet-pulse", 1400) }

    @Config(qualifiers = "w393dp-h1200dp-xhdpi")
    @Test fun t_l05_ecg_sheet_barbie() { themed(Presets.BarbiePink, 1.0f) { sheet { m -> EcgAttachContent(rec(Ecg("Fitbit", "Sinus rhythm", 64), now - 3 * h), listOf(EcgFile("fitbit-ecg-2026-10-27.pdf", "application/pdf", 182_000)), now, {}, {}, { _, _, _, _ -> }, m, onDelete = {}) } }; shot("l05-ecg-sheet-barbie", 1400) }

    @Config(qualifiers = "w393dp-h1200dp-xhdpi")
    @Test fun t_l05_ecg_sheet_cyber() { themed(Presets.Cyberpunk, 1.0f) { sheet { m -> EcgAttachContent(rec(Ecg("Fitbit", "Sinus rhythm", 64), now - 3 * h), listOf(EcgFile("fitbit-ecg-2026-10-27.pdf", "application/pdf", 182_000)), now, {}, {}, { _, _, _, _ -> }, m, onDelete = {}) } }; shot("l05-ecg-sheet-cyber", 1400) }

    @Config(qualifiers = "w360dp-h1500dp-xhdpi")
    @Test fun t_l05_ecg_sheet_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { sheet { m -> EcgAttachContent(rec(Ecg("Fitbit", "Sinus rhythm", 64), now - 3 * h), listOf(EcgFile("fitbit-ecg-2026-10-27.pdf", "application/pdf", 182_000)), now, {}, {}, { _, _, _, _ -> }, m, onDelete = {}) } }; shot("l05-ecg-sheet-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h2000dp-xhdpi")
    @Test fun t_l06_weight_history_pulse() { themed(Presets.PulseDefault, 1.0f) { weightHistory() }; shot("l06-weight-history-pulse", 1400) }

    @Config(qualifiers = "w393dp-h2000dp-xhdpi")
    @Test fun t_l06_weight_history_barbie() { themed(Presets.BarbiePink, 1.0f) { weightHistory() }; shot("l06-weight-history-barbie", 1400) }

    @Config(qualifiers = "w393dp-h2000dp-xhdpi")
    @Test fun t_l06_weight_history_cyber() { themed(Presets.Cyberpunk, 1.0f) { weightHistory() }; shot("l06-weight-history-cyber", 1400) }

    @Config(qualifiers = "w360dp-h2500dp-xhdpi")
    @Test fun t_l06_weight_history_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { weightHistory() }; shot("l06-weight-history-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h1500dp-xhdpi")
    @Test fun t_l07_supplements_pulse() { themed(Presets.PulseDefault, 1.0f) { supplements() }; shot("l07-supplements-pulse", 1400) }

    @Config(qualifiers = "w393dp-h1500dp-xhdpi")
    @Test fun t_l07_supplements_barbie() { themed(Presets.BarbiePink, 1.0f) { supplements() }; shot("l07-supplements-barbie", 1400) }

    @Config(qualifiers = "w393dp-h1500dp-xhdpi")
    @Test fun t_l07_supplements_cyber() { themed(Presets.Cyberpunk, 1.0f) { supplements() }; shot("l07-supplements-cyber", 1400) }

    @Config(qualifiers = "w360dp-h1875dp-xhdpi")
    @Test fun t_l07_supplements_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { supplements() }; shot("l07-supplements-pulse360x13", 1400) }

    @Config(qualifiers = "w393dp-h1300dp-xhdpi")
    @Test fun t_l08_schedule_editor_pulse() { themed(Presets.PulseDefault, 1.0f) { sheet { m -> ScheduleEditorContent(SupplementSchedule("s2", "Omega-3", SupplementCategory.SUPPLEMENT, 1.0, "capsule", listOf("08:00", "20:00"), setOf(1, 2, 3, 4, 5)), "new", {}, {}, m) } }; shot("l08-schedule-editor-pulse", 1400) }

    @Config(qualifiers = "w393dp-h1300dp-xhdpi")
    @Test fun t_l08_schedule_editor_barbie() { themed(Presets.BarbiePink, 1.0f) { sheet { m -> ScheduleEditorContent(SupplementSchedule("s2", "Omega-3", SupplementCategory.SUPPLEMENT, 1.0, "capsule", listOf("08:00", "20:00"), setOf(1, 2, 3, 4, 5)), "new", {}, {}, m) } }; shot("l08-schedule-editor-barbie", 1400) }

    @Config(qualifiers = "w393dp-h1300dp-xhdpi")
    @Test fun t_l08_schedule_editor_cyber() { themed(Presets.Cyberpunk, 1.0f) { sheet { m -> ScheduleEditorContent(SupplementSchedule("s2", "Omega-3", SupplementCategory.SUPPLEMENT, 1.0, "capsule", listOf("08:00", "20:00"), setOf(1, 2, 3, 4, 5)), "new", {}, {}, m) } }; shot("l08-schedule-editor-cyber", 1400) }

    @Config(qualifiers = "w360dp-h1625dp-xhdpi")
    @Test fun t_l08_schedule_editor_pulse360x13() { themed(Presets.PulseDefault, 1.3f) { sheet { m -> ScheduleEditorContent(SupplementSchedule("s2", "Omega-3", SupplementCategory.SUPPLEMENT, 1.0, "capsule", listOf("08:00", "20:00"), setOf(1, 2, 3, 4, 5)), "new", {}, {}, m) } }; shot("l08-schedule-editor-pulse360x13", 1400) }

    // ------------------------------------------------------------------ v1.0.1 themes
    @Test fun v101MedHomeBarbie() { themed(Presets.BarbiePink, 1.0f) { MedHomeScreen(MedHomeUi(MedMode.RECOVERY, 10, "Recovery is low today, so this one leans on long, easy exhales.", 28, 74, summary, WeeklyNote.Note.Suppressed("Meditate on 2 more days to compare your sleep.", 1, 9), voiceReady = false, coachWrites = true, today = today, greeting = "Good evening"), {}, {}, {}, {}, {}) }; shot("v101-med-home-barbie", 1400) }
    @Test fun v101MedHomeCitrus() { themed(Presets.Citrus, 1.0f) { MedHomeScreen(MedHomeUi(MedMode.RECOVERY, 10, "Recovery is low today, so this one leans on long, easy exhales.", 28, 74, summary, WeeklyNote.Note.Suppressed("Meditate on 2 more days to compare your sleep.", 1, 9), voiceReady = false, coachWrites = true, today = today, greeting = "Good evening"), {}, {}, {}, {}, {}) }; shot("v101-med-home-citrus", 1400) }
}
