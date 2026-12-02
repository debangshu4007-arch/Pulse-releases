package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
import com.deb.pulse.ui.P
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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * v0.9 med-ui renders → design/screens-v0.9/med-ui (run with -Ppulse.render -Ppulse.renderOut=design/screens-v0.9/med-ui):
 * home (no voice key / voice + note), setup, preparing, player (ready, inhale, exhale, caption, body scan, mixer,
 * end confirm), end (HC written / permission), stats, voice settings (no key / saved).
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V09RenderMedUi : RenderBase() {
    private val today = LocalDate.of(2026, 10, 28)
    private val zone = ZoneId.of("Asia/Kolkata")

    private fun entries(): List<MedEntry> {
        val out = ArrayList<MedEntry>()
        val modes = listOf(MedMode.CALM, MedMode.SLEEP, MedMode.FOCUS, MedMode.RECOVERY, MedMode.BODY_SCAN, MedMode.BOX)
        // a 4-day streak ending today plus a few older sessions
        listOf(0, 1, 2, 3, 6, 9, 10, 13).forEachIndexed { i, back ->
            val end = today.minusDays(back.toLong()).atTime(21, 30).atZone(zone).toInstant().toEpochMilli()
            val m = modes[i % modes.size]
            val sec = listOf(600, 900, 480, 720, 600, 300, 600, 1200)[i]
            out += MedEntry("e$i", end - sec * 1000L, end, m, sec, if (i == 3) sec / 2 else sec, listOf("Settling the day", "Into sleep", "A clear start", "Easy exhales", "Head to toe", "Four sides")[i % 6], MedScript.Source.AI)
        }
        return out
    }
    private val summary get() = MedStats.summary(entries(), today, zone)
    private val shown = WeeklyNote.Note.Shown(
        "Over the last 4 weeks, on the 9 nights after you meditated you slept 7 h 24 min on average, 26 min longer than on the 12 nights you didn't. Sleep score averaged 81 vs 76.",
        WeeklyNote.CAVEAT, 9, 12, 444.0, 418.0, 81.0, 76.0)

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

    private fun player(s: MedSessionData, phase: RunPhase, posMs: Long, mixer: Boolean = false, confirm: Boolean = false, dnd: Boolean = false) = show {
        MedPlayerScreen(MedPlayerUi(s, phase, haptics = true, captions = true, gains = MedGains(), suggestDnd = dnd), mutableLongStateOf(posMs),
            {}, {}, {}, {}, {}, {}, mixerOpen = mixer, confirmEnd = confirm, forceBakedBody = true)
    }

    @Config(qualifiers = "w393dp-h1900dp-xhdpi")
    @Test fun home01NoVoice() {
        show {
            MedHomeScreen(MedHomeUi(MedMode.RECOVERY, 10, "Recovery is low today, so this one leans on long, easy exhales.", 28, 74, summary,
                WeeklyNote.Note.Suppressed("Meditate on 2 more days to compare your sleep.", 1, 9), voiceReady = false, coachWrites = true, today = today,
                greeting = "Good evening"), {}, {}, {}, {}, {})
        }
        shot("01-home-novoice", 1400)
    }

    @Config(qualifiers = "w393dp-h1900dp-xhdpi")
    @Test fun home02Voice() {
        show {
            MedHomeScreen(MedHomeUi(MedMode.SLEEP, 15, "It's late, so this one winds you down for sleep.", 71, 82, summary, shown, voiceReady = true,
                voiceLabel = "Google AI Studio · Achernar", coachWrites = true, today = today, greeting = "Time to wind down"), {}, {}, {}, {}, {})
        }
        shot("02-home-voice-note", 1400)
    }

    @Config(qualifiers = "w393dp-h1100dp-xhdpi")
    @Test fun setup03() {
        show { MedSetupScreen(MedSetupUi(MedMode.CALM, 12, MedMode.CALM.sound, true, "Google AI Studio · Sulafat", true), {}, {}, {}, {}, {}, {}) }
        shot("03-setup-calm", 1400)
    }

    @Test fun preparing04() {
        show { MedPreparingScreen(MedMode.RECOVERY, 10, "Long, easy exhales", PrepProgress(PrepStep.VOICE, 12, 34)) {} }
        shot("04-preparing-voice", 1400)
    }

    @Test fun player05Ready() {
        player(session(MedMode.RECOVERY, 10, voiced = false), RunPhase.READY, 0, dnd = true)
        shot("05-player-ready-novoice", 1400)
    }

    @Test fun player06Breath() {
        val s = session(MedMode.CALM, 10, voiced = true)
        val br = s.timeline.events.filterIsInstance<Ev.Breath>()
        val inh = br.first { it.phase == BreathPhase.INHALE && it.cycle >= 2 }
        player(s, RunPhase.PLAYING, inh.startMs + inh.durMs * 3 / 4)
        shot("06-player-inhale", 1400)
    }

    @Test fun player07Exhale() {
        val s = session(MedMode.CALM, 10, voiced = true)
        val ex = s.timeline.events.filterIsInstance<Ev.Breath>().first { it.phase == BreathPhase.EXHALE && it.cycle >= 2 }
        player(s, RunPhase.PLAYING, ex.startMs + ex.durMs * 4 / 5)
        shot("07-player-exhale", 1400)
    }

    @Test fun player08Caption() {
        val s = session(MedMode.SLEEP, 15, voiced = true)
        val sp = s.timeline.events.filterIsInstance<Ev.Speak>()[2]
        player(s, RunPhase.PLAYING, sp.startMs + sp.durMs / 2)
        shot("08-player-caption-sleep", 1400)
    }

    @Test fun player09BodyScan() {
        val s = session(MedMode.BODY_SCAN, 12, voiced = true)
        val f = s.timeline.focus[3]
        player(s, RunPhase.PLAYING, f.startMs + 1500)
        shot("09-player-bodyscan", 1400)
    }

    @Test fun player10BodyScanBack() {
        val s = session(MedMode.BODY_SCAN, 12, voiced = true)
        val f = s.timeline.focus.first { !it.region.front }
        player(s, RunPhase.PLAYING, f.startMs + 1500)
        shot("10-player-bodyscan-back", 1400)
    }

    @Test fun player11Mixer() {
        val s = session(MedMode.FOCUS, 8, voiced = true)
        player(s, RunPhase.PAUSED, 95_000, mixer = true)
        shot("11-player-mixer", 1400)
    }

    @Test fun player12Confirm() {
        val s = session(MedMode.CALM, 10, voiced = true)
        player(s, RunPhase.PAUSED, 245_000, confirm = true)
        shot("12-player-end-confirm", 1400)
    }

    @Test fun end13Written() {
        val e = entries().first()
        show { MedEndScreen(e, summary, HcSave.Written, "calmer", {}, {}, {}) }
        shot("13-end-written", 1600)
    }

    @Test fun end14Permission() {
        val e = entries()[1].copy(listenedSec = 420)
        show { MedEndScreen(e, summary, HcSave.NeedsPermission, null, {}, {}, {}) }
        shot("14-end-permission", 1600)
    }

    @Config(qualifiers = "w393dp-h2100dp-xhdpi")
    @Test fun stats15() {
        show { MedStatsScreen(summary, shown, entries(), mapOf("e0" to "calmer", "e2" to "same"), today, {}, zone) }
        shot("15-stats", 1600)
    }

    @Config(qualifiers = "w393dp-h1300dp-xhdpi")
    @Test fun voice16NoKey() {
        show { Column(Modifier.fillMaxSize().background(P.Bg).verticalScroll(rememberScrollState()).statusBarsPadding().padding(14.dp)) {
            VoiceSettingsCard(VoiceUi(), {}, {}, {}, {}, {}, {}, onLink = {})
        } }
        shot("16-voice-nokey", 1200)
    }

    @Config(qualifiers = "w393dp-h1300dp-xhdpi")
    @Test fun voice17Saved() {
        show { Column(Modifier.fillMaxSize().background(P.Bg).verticalScroll(rememberScrollState()).statusBarsPadding().padding(14.dp)) {
            VoiceSettingsCard(VoiceUi(TtsProvider.GEMINI, mapOf(TtsProvider.GEMINI to "•••• 7Qx2"), "Sulafat", true, testResult = "Sounds good · Google AI Studio · Sulafat", testOk = true),
                {}, {}, {}, {}, {}, {}, onLink = {})
        } }
        shot("17-voice-saved", 1200)
    }
}
