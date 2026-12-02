package com.deb.pulse.render

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.AppSettings
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.ActLayout
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.Imported
import com.deb.pulse.train.ImportedSession
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.MotionMemory
import com.deb.pulse.ui.fx.DockIcon
import com.deb.pulse.ui.fx.DockItem
import com.deb.pulse.ui.fx.GlassDock
import com.deb.pulse.ui.profile.LocalProfileAvatar
import com.deb.pulse.ui.profile.ProfileAvatar
import com.deb.pulse.ui.screens.AiCoachSettings
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.SettingsScreen
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import com.deb.pulse.ui.train.ActivitiesScreen
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.ZoneId
import androidx.health.connect.client.records.ExerciseSessionRecord as R

/**
 * v1.3.8 purple Pulse theme (Deb, 3 Nov): Today no-data (like his screenshot) and with data, the coach card,
 * Activities and Settings at 412 dp, in the new Pulse ("new") and, for the Today contact sheet, the frozen v0.9 look
 * ("old" = Presets.PulseV09). → -Ppulse.renderOut=design/screens-purple
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
class V138PurpleRender : RenderBase() {
    @After fun reset() { ThemeController.resetForTest() }

    private val zone = ZoneId.systemDefault()
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id

    private val demo by lazy {
        CachedState(ScoreEngine.computeAll(DemoData.generate(120, zone), UserProfile(), zone).takeLast(60), DemoData.coverage, Instant.now(), loaded = true)
    }
    /** Optimal-day data (score 78) for the with-data state. */
    private val withData by lazy {
        val s = demo.scores; val last = s.last()
        CachedState(s.dropLast(1) + last.copy(recovery = last.recovery.copy(score = 78, status = RecoveryStatus.OK)), demo.coverage, Instant.now(), loaded = true)
    }
    /** Today with nothing in yet (Deb's screenshot): no recovery, strain, sleep or HRV for the last day. */
    private val noData by lazy {
        val s = demo.scores; val last = s.last()
        val empty = last.copy(
            recovery = last.recovery.copy(score = null, status = RecoveryStatus.NO_DATA),
            strain = last.strain.copy(strain = null), hrvRmssd = null, restingHr = null, respRate = null, spo2 = null,
            sleep = last.sleep.copy(score = null, asleepMin = 0.0, inBedMin = 0.0, performance = null, efficiency = null, deepMin = 0.0,
                remMin = 0.0, lightMin = 0.0, awakeMin = 0.0, bedtime = null, wake = null, stagesAvailable = false),
        )
        CachedState(s.dropLast(1) + empty, demo.coverage, Instant.now(), loaded = true)
    }
    private val watch: List<ImportedSession> by lazy {
        listOf(9, 30, 54).map { h ->
            val st = now - h * 3_600_000L
            ImportedSession(Imported.keyOf(st), "Tennis", st, st + 55 * 60_000L, "Fitbit", R.EXERCISE_TYPE_TENNIS,
                avgHr = 128.0 + h % 9, maxHr = 166.0, strain = 8.0 + h % 5, sportId = "tennis")
        }
    }

    /** Controller on the Pulse preset (the theme picker in Settings reads it); [t] is provided explicitly to the screen. */
    @Suppress("UNUSED_PARAMETER") private fun preset(t: PulseTokens) { MotionMemory.clear(); ThemeController.resetForTest(null, ThemeConfig()) }

    @Composable private fun themed(t: PulseTokens, content: @Composable BoxScope.() -> Unit) {
        PulseTheme(tokens = t) {
            CompositionLocalProvider(LocalProfileAvatar provides { ProfileAvatar("Debangshu Singh", null, null, 40.dp) {} }) {
                Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) { content() }
            }
        }
    }

    /** The app's BottomBar (MainActivity, private): page fade + floating glass dock. */
    @Composable private fun BoxScope.dock(selected: Int) {
        val tk = PulseTheme.tokens
        val items = listOf(DockItem("Today", DockIcon.TODAY, tk.atmos.recovery), DockItem("Activities", DockIcon.TRAIN, tk.atmos.train),
            DockItem("History", DockIcon.HISTORY, tk.atmos.dusk), DockItem("Settings", DockIcon.SETTINGS, tk.atmos.graphite))
        val fade = tk.surface.page
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(fade.copy(alpha = 0f), fade.copy(alpha = 0.92f), fade)))
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)) {
            GlassDock(items, selected) {}
        }
    }

    @Composable private fun today(c: CachedState, refreshing: Boolean, info: String?, scroll: ScrollState = rememberScrollState()) {
        val note = RuleCoach.note(c.scores)
        HomeScreen(c, false, refreshing, null, null, emptyList(), null, {}, {}, {}, {}, scroll = scroll, coach = {
            CoachCard(CoachUi(hasKey = false, note = note, noteInfo = info), paletteOf(Detail.RECOVERY, c.scores.lastOrNull()), onAsk = {}, onRefresh = {})
        })
    }

    private fun todayShot(t: PulseTokens, c: CachedState, name: String, refreshing: Boolean) {
        preset(t)
        show { themed(t) { today(c, refreshing, "Rule-based note · no AI key yet"); dock(0) } }
        shot(name, 2600)
    }

    // ------------------------------------------------------------------ Today (phone viewport, dock on top)
    @Test fun a01TodayNoDataNew() = todayShot(Presets.PulseDefault, noData, "01-today-nodata-new", true)
    @Test fun a02TodayNoDataOld() = todayShot(Presets.PulseV09, noData, "02-today-nodata-old", true)
    @Test fun a03TodayDataNew() = todayShot(Presets.PulseDefault, withData, "03-today-data-new", false)
    @Test fun a04TodayDataOld() = todayShot(Presets.PulseV09, withData, "04-today-data-old", false)

    /** The whole with-data page (tiles below the fold). */
    @Config(qualifiers = "w412dp-h2600dp-xhdpi") @Test fun a05TodayDataFull() {
        preset(Presets.PulseDefault)
        show { themed(Presets.PulseDefault) { today(withData, false, null) } }
        shot("05-today-data-full-new", 2600)
    }

    // ------------------------------------------------------------------ Coach card on its own (no-data note + data note)
    @Config(qualifiers = "w412dp-h700dp-xhdpi") @Test fun b10CoachCard() {
        preset(Presets.PulseDefault)
        show {
            themed(Presets.PulseDefault) {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    CoachCard(CoachUi(hasKey = false, note = RuleCoach.note(noData.scores), noteInfo = "Rule-based note · no AI key yet"),
                        paletteOf(Detail.RECOVERY, noData.scores.last()), onAsk = {}, onRefresh = {})
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 16.dp))
                    CoachCard(CoachUi(hasKey = true, note = RuleCoach.note(withData.scores), generating = true),
                        paletteOf(Detail.RECOVERY, withData.scores.last()), onAsk = {}, onRefresh = {})
                }
            }
        }
        shot("10-coach-card-new", 1800)
    }

    // ------------------------------------------------------------------ Activities
    @Test fun c20Activities() {
        preset(Presets.PulseDefault)
        show {
            themed(Presets.PulseDefault) {
                ActivitiesScreen(null, false, emptyList(), watch, demo.scores, lib, null, ActLayout(), ::nameOf, ::typeOf,
                    {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
                dock(1)
            }
        }
        shot("20-activities-new", 1800)
    }

    // ------------------------------------------------------------------ Settings (top + AI coach + theme picker)
    @Config(qualifiers = "w412dp-h2600dp-xhdpi") @Test fun d30Settings() {
        preset(Presets.PulseDefault)
        show {
            themed(Presets.PulseDefault) {
                SettingsScreen(AppSettings(profile = UserProfile(28, Sex.MALE)), demo, emptySet(), com.deb.pulse.data.Diagnostics(), onSave = {}, onDemo = {},
                    onAnimations = {}, onHaptics = {}, onDataCheck = {}, onBack = {}, showBack = false, onOpen = {},
                    coach = { AiCoachSettings(CoachUi(hasKey = false), onSaveKey = {}, onClearKey = {}, onTest = {}, onEnabled = {}, onModel = {}, onBase = {}) })
            }
        }
        shot("30-settings-new", 1800)
    }
}
