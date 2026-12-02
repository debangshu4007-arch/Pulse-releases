package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import com.deb.pulse.coach.CoachNote
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.ChatMsg
import com.deb.pulse.ui.ChatUi
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.MotionMemory
import com.deb.pulse.ui.screens.AskPulseScreen
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.DetailScreen
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * v1.0.1 (roadmap/v1.0.1/integrator.md): Recovery page calibrating ("CALIBRATING · DAY 2 OF 4" in the comet bowl) and
 * scored ("Baseline: 30 days" under the meter), Today calibrating with a stale "No recovery yet today" coach note
 * (the card must show the rule note for the hero instead), and an Ask Pulse thread whose plain replies carry
 * **bold**, *italic* and `code`, plus one cut off mid-bold. → -Ppulse.renderOut=design/screens-v1.0.1
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V1001Render : RenderBase() {
    @After fun reset() = ThemeController.resetForTest()

    private val zone = ZoneId.systemDefault()
    private val base by lazy {
        val raw = DemoData.generate(120, zone)
        CachedState(ScoreEngine.computeAll(raw, UserProfile(), zone).takeLast(90), DemoData.coverage, Instant.now(), loaded = true)
    }
    private fun calibrating(days: Int): CachedState {
        val s = base.scores; val last = s.last()
        return base.copy(scores = s.dropLast(1) + last.copy(recovery = last.recovery.copy(score = null, status = RecoveryStatus.CALIBRATING, baselineDays = days,
            zHrv = null, zRhr = null, zSleep = null, zResp = null)))
    }
    private fun pulse() { MotionMemory.clear(); ThemeController.resetForTest(null, ThemeConfig(presetId = Presets.PULSE, basePresetId = Presets.PULSE)) }

    @Test fun r1RecoveryCalibrating() {
        pulse(); val c = calibrating(1)
        show { Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) { DetailScreen(Detail.RECOVERY, c.scores, c.coverage, emptyMap(), UserProfile(), onBack = {}) } }
        shot("01-recovery-calibrating", 1800)
    }

    @Test fun r2RecoveryBaseline() {
        pulse(); val c = base
        show { Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) { DetailScreen(Detail.RECOVERY, c.scores, c.coverage, emptyMap(), UserProfile(), onBack = {}) } }
        shot("02-recovery-baseline", 1800)
    }

    /** Today with a score while the cached AI note still says "No recovery yet today" (the 1.0 bug): the card shows the rule note. */
    @Test fun r3TodayStaleCoach() {
        pulse(); val c = base
        val stale = CoachNote("No recovery yet today. It needs last night's resting heart rate or HRV. Wear your watch to bed and sync in the morning.",
            "8–11", "22:30", emptyMap(), CoachNote.Source.AI, "gemini").withBasis(null)
        show {
            Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) {
                HomeScreen(c, false, true, null, null, emptyList(), null, {}, {}, {}, {}, scroll = rememberScrollState(), coach = {
                    CoachCard(CoachUi(hasKey = true, note = stale, noteInfo = "AI note · gemini"), paletteOf(Detail.RECOVERY, c.scores.lastOrNull()), scores = c.scores, onAsk = {}, onRefresh = {})
                })
            }
        }
        shot("03-today-stale-coach-fixed", 1800)
    }

    @Test fun r4TodayCalibrating() {
        pulse(); val c = calibrating(2)
        show { Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) { HomeScreen(c, false, false, null, null, emptyList(), null, {}, {}, {}, {}, scroll = rememberScrollState()) } }
        shot("04-today-calibrating", 1800)
    }

    private val ist = ZoneId.of("Asia/Calcutta")
    private val now = Clock.fixed(LocalDateTime.of(2026, 11, 5, 8, 53).atZone(ist).toInstant(), ist)
    private fun t(h: Int, m: Int) = LocalDateTime.of(2026, 11, 5, h, m).atZone(ist).toInstant().toEpochMilli()

    @Test fun c1ChatMarkdown() {
        pulse()
        val ui = ChatUi(listOf(
            ChatMsg(1, "user", "What strain should I aim for today?", at = t(8, 50)),
            ChatMsg(2, "assistant", "Aim for a strain of **4.0** today. Recovery is **38%** and your HRV is *below* your normal, so keep it to an easy walk or `Zone 2` spin and be in bed by **22:30**.", at = t(8, 51)),
            ChatMsg(3, "user", "And tomorrow?", at = t(8, 52)),
            ChatMsg(4, "assistant", "If tonight's sleep covers your need, tomorrow can go up to **10–12**. Keep the hardest efforts *short* and check recovery first: the number that matters is **", at = t(8, 53)),
        ), streaming = "Short version: **easy today**, push *tomor")
        show { AskPulseScreen(ui, CoachUi(hasKey = true, maskedKey = "•••• 9f2c"), null, {}, {}, {}, {}, clock = now) }
        shot("05-chat-markdown", 1800)
    }
}
