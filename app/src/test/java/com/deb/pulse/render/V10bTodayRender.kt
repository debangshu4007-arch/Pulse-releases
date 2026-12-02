package com.deb.pulse.render

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.PulseAge
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.BodyLoad
import com.deb.pulse.train.BodyScan
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutExercise
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.dash.CardSize
import com.deb.pulse.ui.dash.DashboardLayout
import com.deb.pulse.ui.dash.Layout
import com.deb.pulse.ui.dash.TodayFixtures
import com.deb.pulse.ui.dash.rememberStaticDash
import com.deb.pulse.ui.insights.RegularityScreen
import com.deb.pulse.ui.insights.regularityOf
import com.deb.pulse.ui.screens.BodyScanScreen
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.DetailScreen
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.PulseAgeScreen
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.theme.Presets
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * v10b-today renders (-Ppulse.renderOut=design/screens-v1.0/wave-b/v10b-today): every owned screen in Pulse 393 dp,
 * Barbie Pink 393 dp, Cyberpunk 393 dp and Pulse 360 dp × font 1.3.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V10bTodayRender : RenderBase() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val inputs by lazy { DemoData.generate(120, zone) }
    private val demo by lazy {
        CachedState(ScoreEngine.computeAll(inputs, UserProfile(), zone).takeLast(90), DemoData.coverage, Instant.now(), loaded = true)
    }
    private val tls by lazy { DemoData.timelines(inputs, UserProfile(), zone) }
    private val logs by lazy { TodayFixtures.logs(today, zone) }
    private val coachUi get() = CoachUi(hasKey = false, note = RuleCoach.note(demo.scores), noteInfo = "Rule-based note")

    private val lib by lazy { BundledLibrary.load(RuntimeEnvironment.getApplication()) }
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private fun exOf(id: String) = lib.firstOrNull { it.id == id }
    private val scans: Map<Int, BodyScan> by lazy {
        val ws = (1..20 step 2).map { i ->
            val start = today.minusDays(i.toLong()).atTime(18, 30).atZone(zone).toInstant().toEpochMilli()
            Workout("w$i", "W", startedAt = start, endedAt = start + 3_600_000, exercises = listOf(
                WorkoutExercise("a", "bench_press_barbell", List(3) { LoggedSet(SetKind.NORMAL, 80.0, 8, done = true) }),
                WorkoutExercise("b", "back_squat_barbell", List(3) { LoggedSet(SetKind.NORMAL, 100.0, 5, done = true) })))
        }
        listOf(7, 30).associateWith { win -> BodyLoad.scan(ws, ::exOf, ::typeOf, ::nameOf, 72.0, today, zone, emptyList(), demo.scores.takeLast(30), UserProfile().maxHr, win) }
    }

    @Composable private fun themed(t: PulseTokens, fs: Float = 1f, content: @Composable () -> Unit) {
        val d = LocalDensity.current
        PulseTheme(tokens = t) {
            CompositionLocalProvider(LocalDensity provides Density(d.density, fs)) {
                Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) { content() }
            }
        }
    }

    private val withReg get() = Layout.show(DashboardLayout.default(), "regularity")

    @Composable private fun todayPage(l: DashboardLayout = withReg, edit: Boolean = false, add: Boolean = false, scroll: androidx.compose.foundation.ScrollState? = null) {
        val dash = rememberStaticDash(l, logs, startEditing = edit, startCatalogue = add)
        val s = scroll ?: androidx.compose.foundation.rememberScrollState()
        HomeScreen(demo, true, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = {
            CoachCard(coachUi, paletteOf(Detail.RECOVERY, demo.scores.lastOrNull()), onAsk = {}, onRefresh = {})
        }, scroll = s, dash = dash)
    }


    // ------------------------------------------------------------------ Today (full height)
    @Config(qualifiers = "w393dp-h3200dp-xhdpi") @Test fun a01TodayPulse() { show { themed(Presets.PulseDefault) { todayPage() } }; shot("01-today-pulse", 2600) }
    @Config(qualifiers = "w393dp-h3200dp-xhdpi") @Test fun a02TodayBarbie() { show { themed(Presets.BarbiePink) { todayPage() } }; shot("02-today-barbie", 2600) }
    @Config(qualifiers = "w393dp-h3200dp-xhdpi") @Test fun a03TodayCyber() { show { themed(Presets.Cyberpunk) { todayPage() } }; shot("03-today-cyberpunk", 2600) }
    @Config(qualifiers = "w360dp-h4200dp-xhdpi") @Test fun a04Today360() { show { themed(Presets.PulseDefault, 1.3f) { todayPage() } }; shot("04-today-360-fs13", 2600) }

    // ------------------------------------------------------------------ Customize Today + Add cards
    private val custom get() = Layout.show(Layout.resize(Layout.hide(Layout.pin(DashboardLayout.default(), "water", true), "debt"), "weight", CardSize.FULL), "bp")
    @Config(qualifiers = "w393dp-h2900dp-xhdpi") @Test fun b10CustomizePulse() { show { themed(Presets.PulseDefault) { todayPage(custom, edit = true) } }; shot("10-customize-pulse", 1200) }
    @Config(qualifiers = "w393dp-h2900dp-xhdpi") @Test fun b11CustomizeBarbie() { show { themed(Presets.BarbiePink) { todayPage(custom, edit = true) } }; shot("11-customize-barbie", 1200) }
    @Config(qualifiers = "w393dp-h2900dp-xhdpi") @Test fun b12CustomizeCyber() { show { themed(Presets.Cyberpunk) { todayPage(custom, edit = true) } }; shot("12-customize-cyberpunk", 1200) }
    @Config(qualifiers = "w360dp-h3600dp-xhdpi") @Test fun b13Customize360() { show { themed(Presets.PulseDefault, 1.3f) { todayPage(custom, edit = true) } }; shot("13-customize-360-fs13", 1200) }
    @Test fun b14AddPulse() { show { themed(Presets.PulseDefault) { todayPage(custom, add = true) } }; shot("14-add-pulse", 1200) }
    @Test fun b15AddBarbie() { show { themed(Presets.BarbiePink) { todayPage(custom, add = true) } }; shot("15-add-barbie", 1200) }

    // ------------------------------------------------------------------ Metric detail
    private fun detail(det: Detail, t: PulseTokens, name: String, fs: Float = 1f) {
        show { themed(t, fs) { DetailScreen(det, demo.scores, demo.coverage, tls, UserProfile(), onBack = {}, palette = paletteOf(det, demo.scores.lastOrNull())) } }
        shot(name, 2400)
    }
    @Config(qualifiers = "w393dp-h2600dp-xhdpi") @Test fun c20HrvPulse() = detail(Detail.HRV, Presets.PulseDefault, "20-detail-hrv-pulse")
    @Config(qualifiers = "w393dp-h2600dp-xhdpi") @Test fun c21HrvBarbie() = detail(Detail.HRV, Presets.BarbiePink, "21-detail-hrv-barbie")
    @Config(qualifiers = "w393dp-h2600dp-xhdpi") @Test fun c22HrvCyber() = detail(Detail.HRV, Presets.Cyberpunk, "22-detail-hrv-cyberpunk")
    @Config(qualifiers = "w360dp-h3400dp-xhdpi") @Test fun c23Hrv360() = detail(Detail.HRV, Presets.PulseDefault, "23-detail-hrv-360-fs13", 1.3f)
    @Config(qualifiers = "w393dp-h2600dp-xhdpi") @Test fun c24BedwakePulse() = detail(Detail.BEDWAKE, Presets.PulseDefault, "24-detail-bedwake-pulse")
    @Config(qualifiers = "w393dp-h2600dp-xhdpi") @Test fun c25SleepBarbie() = detail(Detail.SLEEP, Presets.BarbiePink, "25-detail-sleep-barbie")
    @Config(qualifiers = "w393dp-h2600dp-xhdpi") @Test fun c26StepsCyber() = detail(Detail.STEPS, Presets.Cyberpunk, "26-detail-steps-cyberpunk")

    // ------------------------------------------------------------------ Body scan, Pulse Age, Regularity
    private fun body(t: PulseTokens, name: String, fs: Float = 1f) {
        show { themed(t, fs) { BodyScanScreen(scans, {}, {}, { BodyLoad.coachLine(it) }, {}, forceBaked = true) } }
        shot(name, 2400)
    }
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun d30BodyPulse() = body(Presets.PulseDefault, "30-body-pulse")
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun d31BodyBarbie() = body(Presets.BarbiePink, "31-body-barbie")
    @Config(qualifiers = "w360dp-h3000dp-xhdpi") @Test fun d33Body360() = body(Presets.PulseDefault, "33-body-360-fs13", 1.3f)
    @Test fun d34BodySkeleton() { show { themed(Presets.PulseDefault) { Column(Modifier.statusBarsPadding().padding(16.dp)) { com.deb.pulse.ui.body.BodySkeleton(Modifier.padding(top = 8.dp).fillMaxSize()) } } }; shot("34-body-skeleton", 700) }

    private fun age(t: PulseTokens, name: String, fs: Float = 1f) {
        val r = PulseAge.compute(demo.scores, UserProfile(age = 28, sex = Sex.MALE), emptyMap())
        show { themed(t, fs) { PulseAgeScreen(r, {}, {}) } }
        shot(name, 2400)
    }
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun e40AgePulse() = age(Presets.PulseDefault, "40-age-pulse")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun e41AgeBarbie() = age(Presets.BarbiePink, "41-age-barbie")
    @Config(qualifiers = "w360dp-h2600dp-xhdpi") @Test fun e42Age360() = age(Presets.PulseDefault, "42-age-360-fs13", 1.3f)

    private fun reg(t: PulseTokens, name: String, fs: Float = 1f) {
        val r = regularityOf(demo.scores, null, demo.scores.last().date, zone)
        show { themed(t, fs) { RegularityScreen(r.result, r.nights, r.today, r.zone, onBack = {}) } }
        shot(name, 2000)
    }
    @Config(qualifiers = "w393dp-h2200dp-xhdpi") @Test fun f50RegPulse() = reg(Presets.PulseDefault, "50-regularity-pulse")
    @Config(qualifiers = "w393dp-h2200dp-xhdpi") @Test fun f51RegBarbie() = reg(Presets.BarbiePink, "51-regularity-barbie")
    @Config(qualifiers = "w360dp-h2800dp-xhdpi") @Test fun f52Reg360() = reg(Presets.PulseDefault, "52-regularity-360-fs13", 1.3f)

    @Test fun g60Sync() {
        show { themed(Presets.BarbiePink) { Column(Modifier.statusBarsPadding().padding(16.dp)) {
            com.deb.pulse.ui.screens.SyncTile(com.deb.pulse.data.sync.SyncInterval.entries.first(), com.deb.pulse.data.SyncStatus(lastSyncAt = Instant.now()), com.deb.pulse.ui.screens.BgAccess.NOT_ALLOWED, {}, {})
        } } }
        shot("60-sync-barbie", 900)
    }

    // ------------------------------------------------------------------ v1.0.1 themes (phone frame + dock)
    @Composable private fun v101Dock(m: Modifier) {
        val tk = PulseTheme.tokens
        val items = listOf(com.deb.pulse.ui.fx.DockItem("Today", com.deb.pulse.ui.fx.DockIcon.TODAY, tk.atmos.recovery),
            com.deb.pulse.ui.fx.DockItem("Train", com.deb.pulse.ui.fx.DockIcon.TRAIN, tk.atmos.train),
            com.deb.pulse.ui.fx.DockItem("History", com.deb.pulse.ui.fx.DockIcon.HISTORY, tk.atmos.dusk),
            com.deb.pulse.ui.fx.DockItem("Settings", com.deb.pulse.ui.fx.DockIcon.SETTINGS, tk.atmos.graphite))
        val fade = tk.surface.page
        Box(m.fillMaxWidth().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(fade.copy(alpha = 0f), fade.copy(alpha = 0.92f), fade)))
            .navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)) {
            com.deb.pulse.ui.fx.GlassDock(items, 0) {}
        }
    }
    private fun v101Today(t: PulseTokens, tag: String) {
        var s: androidx.compose.foundation.ScrollState? = null
        show { themed(t) { val st = androidx.compose.foundation.rememberScrollState(); s = st
            Box(Modifier.fillMaxSize()) { todayPage(scroll = st); v101Dock(Modifier.align(androidx.compose.ui.Alignment.BottomCenter)) } } }
        shot("v101-today-top-$tag", 2600)
        rule.runOnUiThread { s!!.dispatchRawDelta(1500f) }
        shot("v101-today-scrolled-$tag", 1200)
        rule.runOnUiThread { s!!.dispatchRawDelta(1700f) }
        shot("v101-today-scrolled2-$tag", 1200)
    }
    @Config(qualifiers = "w393dp-h852dp-xhdpi") @Test fun v101TodayBarbie() = v101Today(Presets.BarbiePink, "barbie")
    @Config(qualifiers = "w393dp-h852dp-xhdpi") @Test fun v101TodayCitrus() = v101Today(Presets.Citrus, "citrus")
    @Config(qualifiers = "w393dp-h852dp-xhdpi") @Test fun v101TodayPulse() = v101Today(Presets.PulseDefault, "pulse")
}
