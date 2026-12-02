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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.AppSettings
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.data.Diagnostics
import com.deb.pulse.data.ProfileBody
import com.deb.pulse.log.BmiInputs
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.data.Account
import com.deb.pulse.train.data.AccountMode
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.dash.DashboardLayout
import com.deb.pulse.ui.dash.Layout
import com.deb.pulse.ui.dash.QuickSnack
import com.deb.pulse.ui.dash.TodayFixtures
import com.deb.pulse.ui.dash.rememberStaticDash
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.SettingsScreen
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.shell.AskFab
import com.deb.pulse.ui.shell.AskPulseFab
import com.deb.pulse.ui.shell.drawPip
import com.deb.pulse.ui.shell.drawPipEva
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * v1.1 shell renders (-Ppulse.renderOut=design/screens-v1.1/shell): Ask Pulse FAB in every theme, Today with the
 * FAB, quick-log tiles, BMI card and the Undo snackbar, Settings theme expand frames and the Profile height row.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V11ShellRender : RenderBase() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val demo by lazy {
        CachedState(ScoreEngine.computeAll(DemoData.generate(60, zone), UserProfile(), zone).takeLast(30), DemoData.coverage, Instant.now(), loaded = true)
    }
    private val logs by lazy {
        val base = TodayFixtures.logs(today, zone)
        val inputs = BmiInputs.resolve(emptyList(), hcWeight = BmiInputs.Reading(base.weight?.kg ?: 72.4, System.currentTimeMillis(), BmiInputs.Source.HEALTH_CONNECT, "EufyLife"),
            profileHeightCm = 178.0, profileHeightTs = 1L)
        base.copy(bmi = inputs.bmi(com.deb.pulse.log.BmiCutoffs.ASIA_PACIFIC), bmiInputs = inputs)
    }
    private val themes: List<Pair<String, PulseTokens>> get() = Presets.all.map { it.id to it }

    @Composable private fun themed(t: PulseTokens, fs: Float = 1f, content: @Composable () -> Unit) {
        val d = LocalDensity.current
        PulseTheme(tokens = t) {
            CompositionLocalProvider(LocalDensity provides Density(d.density, fs)) {
                Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) { content() }
            }
        }
    }

    // ------------------------------------------------------------------ FAB sheet (every theme, big + actual size)
    @Config(qualifiers = "w393dp-h1300dp-xhdpi") @Test fun a01FabSheet() {
        show {
            Column(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFF111111)).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                themes.forEach { (id, t) ->
                    PulseTheme(tokens = t) {
                        Row(Modifier.fillMaxWidth().height(190.dp).background(t.surface.page).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Canvas(Modifier.size(120.dp)) { if (id == Presets.CYBERPUNK) drawPipEva(t, 1f, 0) else drawPip(t, 1f, 0) }
                            Spacer(Modifier.width(18.dp))
                            Canvas(Modifier.size(AskFab.SIZE)) { if (id == Presets.CYBERPUNK) drawPipEva(t, 0.12f, 700) else drawPip(t, 0.12f, 700) }
                            Spacer(Modifier.width(18.dp))
                            Column {
                                AskPulseFab(true) {}
                                Text(t.name, style = PulseTheme.type.small, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
        shot("01-fab-themes", 1500)
    }

    // ------------------------------------------------------------------ Today: FAB + action tiles + BMI + snackbar
    private val withTiles get() = listOf("act_water", "act_meal", "weight", "bmi", "act_checkin", "act_meditate")
        .fold(DashboardLayout.default()) { l, id -> Layout.pin(l, id, true) }

    @Composable private fun todayWithFab(snack: Boolean) {
        val dash = rememberStaticDash(withTiles, logs)
        if (snack) LaunchedEffect(Unit) { dash.quick?.preview(QuickSnack("Logged 250 ml water", "x", 0L)) }
        Box(Modifier.fillMaxSize()) {
            HomeScreen(demo, true, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = {
                CoachCard(CoachUi(hasKey = false, note = RuleCoach.note(demo.scores)), paletteOf(Detail.RECOVERY, demo.scores.lastOrNull()), onAsk = {}, onRefresh = {})
            }, dash = dash)
            AskPulseFab(true, Modifier.align(Alignment.BottomEnd).padding(end = AskFab.END, bottom = AskFab.ABOVE_DOCK)) {}
        }
    }

    @Test fun b10TodayPulse() { show { themed(Presets.PulseDefault) { todayWithFab(true) } }; shot("10-today-tiles-fab-pulse", 1500) }
    @Test fun b11TodayBarbie() { show { themed(Presets.BarbiePink) { todayWithFab(true) } }; shot("11-today-tiles-fab-barbie", 1500) }
    @Test fun b12TodayEva() { show { themed(Presets.Cyberpunk) { todayWithFab(true) } }; shot("12-today-tiles-fab-eva", 1500) }
    @Test fun b13TodayCitrus() { show { themed(Presets.Citrus) { todayWithFab(false) } }; shot("13-today-tiles-fab-citrus", 1500) }
    @Test fun b14TodayAero() { show { themed(Presets.FrutigerAero) { todayWithFab(false) } }; shot("14-today-tiles-fab-aero", 1500) }
    @Test fun b15TodaySilver() { show { themed(Presets.DarkSilver) { todayWithFab(false) } }; shot("15-today-tiles-fab-silver", 1500) }
    @Config(qualifiers = "w360dp-h1100dp-xhdpi") @Test fun b16Today360() { show { themed(Presets.PulseDefault, 1.3f) { todayWithFab(true) } }; shot("16-today-tiles-360-fs13", 1500) }

    @Config(qualifiers = "w393dp-h2900dp-xhdpi") @Test fun b17AddTiles() {
        show { themed(Presets.PulseDefault) { HomeScreen(demo, true, false, null, null, emptyList(), null, {}, {}, {}, {}, dash = rememberStaticDash(DashboardLayout.default(), logs, startCatalogue = true)) } }
        shot("17-customize-add-tiles", 1200)
    }

    // ------------------------------------------------------------------ Settings: theme expand frames + profile height
    @Composable private fun settings(open: Boolean) {
        val vm = androidx.compose.runtime.remember { com.deb.pulse.ui.TrainViewModel(RuntimeEnvironment.getApplication()) }
        SettingsScreen(AppSettings(profile = UserProfile(28, Sex.MALE, null)), demo, emptySet(), Diagnostics(), {}, {}, {}, {}, {}, {}, showBack = false,
            onOpen = {}, account = { com.deb.pulse.ui.train.AccountSettings(vm, Account(AccountMode.LOCAL, "Deb", 72.4, loaded = true), 28, Sex.MALE) },
            themeOpenAtStart = open)
    }

    private fun settingsShot(name: String, preset: String, ms: List<Long>) {
        ThemeController.resetForTest(null, ThemeConfig(presetId = preset, basePresetId = preset))
        ProfileBody.resetForTest(ProfileBody.Height(178.0, 1L))
        show { settings(true) }
        var last = 0L
        ms.forEach { t -> shot("$name-${t}ms", t - last); last = t }
    }

    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun c20ThemeStaggerPulse() = settingsShot("20-theme-stagger-pulse", Presets.PULSE, listOf(80, 200, 1400))
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun c21ThemeStaggerEva() = settingsShot("21-theme-stagger-eva", Presets.CYBERPUNK, listOf(1400))
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun c22ThemeStaggerBarbie() = settingsShot("22-theme-stagger-barbie", Presets.BARBIE_PINK, listOf(1400))

    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun c23ProfileHeight() {
        ThemeController.resetForTest(null, ThemeConfig())
        ProfileBody.resetForTest(ProfileBody.Height(178.0, 1L))
        show { settings(false) }
        shot("23-settings-profile-height", 1400)
    }
    @Config(qualifiers = "w360dp-h3200dp-xhdpi") @Test fun c24ProfileHeight360() {
        ThemeController.resetForTest(null, ThemeConfig(presetId = Presets.CITRUS, basePresetId = Presets.CITRUS))
        ProfileBody.resetForTest(ProfileBody.Height(178.0, 1L))
        show { CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.3f)) { settings(false) } }
        shot("24-settings-profile-height-360-fs13-citrus", 1400)
    }
}
