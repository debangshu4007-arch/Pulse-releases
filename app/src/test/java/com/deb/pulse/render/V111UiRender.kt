package com.deb.pulse.render

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.ActLayout
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.ImportedSession
import com.deb.pulse.train.Imported
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.dash.DashboardLayout
import com.deb.pulse.ui.dash.TodayFixtures
import com.deb.pulse.ui.dash.rememberStaticDash
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.shell.AskFab
import com.deb.pulse.ui.shell.AskPulseFab
import com.deb.pulse.ui.shell.BloomGrain
import com.deb.pulse.ui.shell.drawBloom
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.train.ActivitiesScreen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import androidx.health.connect.client.records.ExerciseSessionRecord as R

/**
 * v1.1.1 ui renders (-Ppulse.renderOut=design/screens-v1.1.1/ui): the Bloom Ask Pulse mark in all six themes (large,
 * thinking, actual size, in place), the Activities library + key metrics with the labelled 7-day trends, and Today /
 * Activities scrolled to the end with the button (nothing under it).
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V111UiRender : RenderBase() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val demo by lazy {
        CachedState(ScoreEngine.computeAll(DemoData.generate(60, zone), UserProfile(), zone).takeLast(30), DemoData.coverage, Instant.now(), loaded = true)
    }
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private val watch: List<ImportedSession> by lazy {
        listOf(9, 30, 54).map { h ->
            val st = now - h * 3_600_000L
            ImportedSession(Imported.keyOf(st), "Tennis", st, st + 55 * 60_000L, "Fitbit", R.EXERCISE_TYPE_TENNIS,
                avgHr = 128.0 + h % 9, maxHr = 166.0, strain = 8.0 + h % 5, sportId = "tennis")
        }
    }

    // ------------------------------------------------------------------ Bloom: every theme, large + thinking + actual + on a card
    @Config(qualifiers = "w393dp-h1500dp-xhdpi") @Test fun a01BloomThemes() {
        show {
            Column(Modifier.fillMaxSize().background(Color(0xFF111111)).padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Presets.all.forEach { t ->
                    PulseTheme(tokens = t) {
                        Row(Modifier.fillMaxWidth().height(236.dp).background(t.surface.page).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            val g = androidx.compose.runtime.remember { BloomGrain() }
                            Canvas(Modifier.size(170.dp)) { drawBloom(t, 0.35f, 0f, g) }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Canvas(Modifier.size(96.dp)) { drawBloom(t, 0.9f, 1f, g) }
                                Text("thinking", style = PulseTheme.type.small, maxLines = 1)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                // in place: over a glass card, actual size
                                Box(Modifier.size(84.dp).background(t.surface.tile), contentAlignment = Alignment.Center) { AskPulseFab(true) {} }
                                Text(t.name, style = PulseTheme.type.small, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
        shot("01-bloom-themes", 1500)
    }

    /** Spin frames: idle (several angles) and the thinking fan-out, Pulse theme, large. */
    @Config(qualifiers = "w393dp-h900dp-xhdpi") @Test fun a02BloomFrames() {
        val t = Presets.PulseDefault
        show {
            Column(Modifier.fillMaxSize().background(t.surface.page).padding(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val g = androidx.compose.runtime.remember { BloomGrain() }
                listOf(listOf(0f to 0f, 0.6f to 0f, 1.2f to 0f), listOf(0.3f to 0.35f, 0.9f to 0.7f, 1.5f to 1f)).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (a, s) -> Canvas(Modifier.size(118.dp)) { drawBloom(t, a, s, g) } }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(Presets.Cyberpunk, Presets.BarbiePink, Presets.FrutigerAero).forEach { tt ->
                        Box(Modifier.size(118.dp).background(tt.surface.page)) { Canvas(Modifier.fillMaxSize()) { drawBloom(tt, 0.35f, 0f, g) } }
                    }
                }
            }
        }
        shot("02-bloom-frames", 600)
    }

    // ------------------------------------------------------------------ Activities: library + key metrics, and its end with the FAB
    private fun activities(t: PulseTokens, name: String) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme(tokens = t) {
                Box(Modifier.fillMaxSize()) {
                    ActivitiesScreen(null, false, emptyList(), watch, demo.scores, lib, null, ActLayout(), ::nameOf, ::typeOf,
                        {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
                    AskPulseFab(true, Modifier.align(Alignment.BottomEnd).padding(end = AskFab.END, bottom = AskFab.ABOVE_DOCK)) {}
                }
            }
        }
        shot(name, 1500)
    }
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun b10ActivitiesPulse() = activities(Presets.PulseDefault, "10-activities-pulse")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun b11ActivitiesEva() = activities(Presets.Cyberpunk, "11-activities-eva")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun b12ActivitiesBarbie() = activities(Presets.BarbiePink, "12-activities-barbie")
    @Config(qualifiers = "w360dp-h2200dp-xhdpi") @Test fun b13Activities360() {
        rule.mainClock.autoAdvance = false
        rule.setContent { PulseTheme(tokens = Presets.Citrus) { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) {
            ActivitiesScreen(null, false, emptyList(), watch, demo.scores, lib, null, ActLayout(), ::nameOf, ::typeOf, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}) } } }
        shot("13-activities-360-fs13-citrus", 1500)
    }

    // ------------------------------------------------------------------ Today with the FAB (whole page: its end clears the button)
    private fun todayFab(t: PulseTokens, name: String) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme(tokens = t) {
                Box(Modifier.fillMaxSize()) {
                    HomeScreen(demo, true, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = {
                        CoachCard(CoachUi(hasKey = false, note = RuleCoach.note(demo.scores)), paletteOf(Detail.RECOVERY, demo.scores.lastOrNull()), onAsk = {}, onRefresh = {})
                    }, dash = rememberStaticDash(DashboardLayout.default(), TodayFixtures.logs(today, zone)))
                    AskPulseFab(true, Modifier.align(Alignment.BottomEnd).padding(end = AskFab.END, bottom = AskFab.ABOVE_DOCK)) {}
                }
            }
        }
        shot(name, 1500)
    }
    @Config(qualifiers = "w393dp-h3000dp-xhdpi") @Test fun c20TodayPulse() = todayFab(Presets.PulseDefault, "20-today-fab-pulse")
    @Config(qualifiers = "w393dp-h3000dp-xhdpi") @Test fun c21TodayEva() = todayFab(Presets.Cyberpunk, "21-today-fab-eva")
    @Config(qualifiers = "w393dp-h3000dp-xhdpi") @Test fun c22TodayAero() = todayFab(Presets.FrutigerAero, "22-today-fab-aero")
}
