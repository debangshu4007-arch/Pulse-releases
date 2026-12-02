package com.deb.pulse.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.render.legacy.HomeScreen083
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
import com.deb.pulse.ui.dash.CardRegistry
import com.deb.pulse.ui.dash.DashboardLayout
import com.deb.pulse.ui.dash.Layout
import com.deb.pulse.ui.dash.TodayFixtures
import com.deb.pulse.ui.dash.TodayLogs
import com.deb.pulse.ui.dash.rememberStaticDash
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.DockIcon
import com.deb.pulse.ui.fx.DockItem
import com.deb.pulse.ui.fx.GlassDock
import com.deb.pulse.ui.screens.BodyScanCard
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.PulseAgeCard
import com.deb.pulse.ui.screens.container
import com.deb.pulse.ui.screens.paletteOf
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.foundation.ScrollState
import com.deb.pulse.data.AppSettings
import com.deb.pulse.data.Diagnostics
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.ui.log.LogSettings
import com.deb.pulse.ui.med.VoiceSettingsCard
import com.deb.pulse.ui.med.VoiceUi
import com.deb.pulse.ui.screens.SettingsScreen
import com.deb.pulse.ui.screens.SettingsSubPage
import com.deb.pulse.ui.screens.V09SettingsRows

/**
 * v0.9 integrator renders (design/screens-v0.9/integrated, -Ppulse.renderOut=design/screens-v0.9/integrated): the
 * pieces MainActivity now wires together (Today with the dash at 360 dp x font 1.3, Settings with the v0.9 rows,
 * Meditation voice + Logging sub-pages).
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V09RenderIntegrated : RenderBase() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val lib by lazy { BundledLibrary.load(app) }
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private fun exOf(id: String) = lib.firstOrNull { it.id == id }

    private val demo by lazy {
        val inputs = DemoData.generate(120, zone)
        CachedState(ScoreEngine.computeAll(inputs, UserProfile(), zone).takeLast(90), DemoData.coverage, Instant.now(), loaded = true)
    }
    private fun s(kg: Double?, reps: Int) = LoggedSet(SetKind.NORMAL, kg, reps, done = true)
    private fun w(id: String, name: String, daysAgo: Long, vararg ex: Pair<String, List<LoggedSet>>): Workout {
        val start = today.minusDays(daysAgo).atTime(18, 30).atZone(zone).toInstant().toEpochMilli()
        return Workout(id, name, startedAt = start, endedAt = start + 3_900_000, exercises = ex.mapIndexed { i, (e, sets) -> WorkoutExercise("u$i", e, sets) }, strain = 9.0 + (daysAgo % 4))
    }
    private val typical by lazy {
        (0 until 42 step 2).mapIndexed { i, d ->
            when (i % 3) {
                0 -> w("p$d", "Push A", d + 1L, "bench_press_barbell" to List(3) { s(80.0, 8) }, "overhead_press_barbell" to List(3) { s(45.0, 8) })
                1 -> w("u$d", "Pull", d + 1L, "pull_up" to List(3) { s(null, 9) }, "bent_over_row_barbell" to List(3) { s(70.0, 10) })
                else -> w("l$d", "Legs", d + 1L, "back_squat_barbell" to List(4) { s(100.0, 5) }, "romanian_deadlift_barbell" to List(3) { s(80.0, 8) })
            }
        }.sortedByDescending { it.startedAt }
    }
    private val scan: BodyScan by lazy { BodyLoad.scan(typical, ::exOf, ::typeOf, ::nameOf, 72.0, today, zone, emptyList(), demo.scores, UserProfile().maxHr, 7) }
    private val age by lazy {
        val strength = typical.groupBy { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() }.mapValues { (_, l) -> l.sumOf { (it.durationMs() / 60000).toDouble() } }
        PulseAge.compute(demo.scores.takeLast(90), UserProfile(age = 28, sex = Sex.MALE), strength)
    }
    private val coachUi get() = CoachUi(hasKey = false, note = RuleCoach.note(demo.scores), noteInfo = "Rule-based note")
    private val logs by lazy { TodayFixtures.logs(today, zone) }

    @Composable private fun coach() = CoachCard(coachUi, paletteOf(Detail.RECOVERY, demo.scores.lastOrNull()), onAsk = {}, onRefresh = {})

    @Composable private fun dock(m: Modifier) {
        Box(m) { GlassDock(listOf(DockItem("Today", DockIcon.TODAY, Atmo.Recovery), DockItem("Train", DockIcon.TRAIN, Atmo.Train), DockItem("History", DockIcon.HISTORY, Atmo.Dusk), DockItem("Settings", DockIcon.SETTINGS, Atmo.Graphite)), 0) {} }
    }
    private val dockM get() = Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 14.dp)


    @Composable private fun scaled(fs: Float, content: @Composable () -> Unit) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fs)) { content() }
    }

    @Composable private fun today(edit: Boolean = false) = Box(Modifier.fillMaxSize()) {
        val dash = rememberStaticDash(DashboardLayout.default(), logs,
            bodyScan = { m -> BodyScanCard(scan, m.container("BODY")) {} },
            pulseAge = { m -> PulseAgeCard(age, m.container("AGE")) {} },
            startEditing = edit)
        HomeScreen(demo, true, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = { coach() }, dash = dash)
        dock(Modifier.align(Alignment.BottomCenter).then(dockM))
    }

    @Composable private fun settings() = Box(Modifier.fillMaxSize()) {
        SettingsScreen(AppSettings(), demo, emptySet(), Diagnostics(), {}, {}, {}, {}, {}, {}, showBack = false, onOpen = {})
        Box(Modifier.align(Alignment.BottomCenter).then(dockM)) {
            GlassDock(listOf(DockItem("Today", DockIcon.TODAY, Atmo.Recovery), DockItem("Train", DockIcon.TRAIN, Atmo.Train), DockItem("History", DockIcon.HISTORY, Atmo.Dusk), DockItem("Settings", DockIcon.SETTINGS, Atmo.Graphite)), 3) {}
        }
    }

    @Composable private fun voice() = SettingsSubPage("Meditation voice",
        "The natural voice that guides your sessions. One Google AI Studio key works for the coach too.", onBack = {}) {
        VoiceSettingsCard(VoiceUi(), {}, {}, {}, {}, {}, {})
    }

    @Composable private fun logging() = SettingsSubPage("Logging", "How weight, height and water are shown, and which BMI bands to use.", onBack = {}) {
        LogSettings(UnitSystem.METRIC, BmiCutoffs.ASIA_PACIFIC, {}, {})
    }

    @Config(qualifiers = "w360dp-h1800dp-xhdpi")
    @Test fun aToday360() { show { scaled(1.3f) { today() } }; shot("01-today-360-fs13", 2400) }

    @Config(qualifiers = "w360dp-h1600dp-xhdpi")
    @Test fun bEdit360() { show { scaled(1.3f) { today(edit = true) } }; shot("02-today-edit-360-fs13", 1800) }

    @Config(qualifiers = "w393dp-h1300dp-xhdpi")
    @Test fun cSettingsRows() { show { settings() }; shot("10-settings-rows", 1600) }

    @Config(qualifiers = "w360dp-h1500dp-xhdpi")
    @Test fun dSettingsRows360() { show { scaled(1.3f) { Box(Modifier.fillMaxSize().padding(14.dp)) { V09SettingsRows({}) } } }; shot("11-settings-rows-360-fs13", 1200) }

    @Config(qualifiers = "w393dp-h1700dp-xhdpi")
    @Test fun eVoice() { show { voice() }; shot("12-settings-voice", 1400) }

    @Config(qualifiers = "w360dp-h2000dp-xhdpi")
    @Test fun fVoice360() { show { scaled(1.3f) { voice() } }; shot("13-settings-voice-360-fs13", 1400) }

    @Config(qualifiers = "w393dp-h900dp-xhdpi")
    @Test fun gLogging() { show { logging() }; shot("14-settings-logging", 1400) }

    @Config(qualifiers = "w360dp-h1000dp-xhdpi")
    @Test fun hLogging360() { show { scaled(1.3f) { logging() } }; shot("15-settings-logging-360-fs13", 1400) }
}
