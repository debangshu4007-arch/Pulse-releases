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

/**
 * v0.9 today-dash renders (design/screens-v0.9/today-dash, -Ppulse.renderOut=design/screens-v0.9/today-dash):
 * the frozen v0.8.3 Today next to the registry-driven one with the same data (00-*: tools/today_diff.py compares
 * them), the default v0.9 layout, edit mode, the Add-card catalogue, the catalogue-only cards, and the empty states.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V09RenderTodayDash : RenderBase() {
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

    @Composable private fun legacy083() = Box(Modifier.fillMaxSize()) {
        HomeScreen083(demo, true, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = { coach() }, middle = {
            BodyScanCard(scan, Modifier.container("BODY")) {}
            Spacer(Modifier.height(10.dp))
            PulseAgeCard(age, Modifier.container("AGE")) {}
        })
    }

    @Composable private fun legacyNew() = Box(Modifier.fillMaxSize()) {
        HomeScreen(demo, true, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = { coach() }, middle = {
            BodyScanCard(scan, Modifier.container("BODY")) {}
            Spacer(Modifier.height(10.dp))
            PulseAgeCard(age, Modifier.container("AGE")) {}
        })
    }

    @Composable private fun dashed(layout: DashboardLayout, l: TodayLogs = logs, state: CachedState = demo, edit: Boolean = false, cat: Boolean = false, withDock: Boolean = true) =
        Box(Modifier.fillMaxSize()) {
            val dash = rememberStaticDash(layout, l,
                bodyScan = { m -> BodyScanCard(scan, m.container("BODY")) {} },
                pulseAge = { m -> PulseAgeCard(age, m.container("AGE")) {} },
                startEditing = edit, startCatalogue = cat)
            HomeScreen(state, true, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = { coach() }, dash = dash)
            if (withDock && !cat) dock(Modifier.align(Alignment.BottomCenter).then(dockM))
        }

    private val v09 = listOf("meditation", "water", "weight", "meals", "bp", "supplements", "checkin", "ecg")
    private val default get() = DashboardLayout.default()
    private val v083Only get() = v09.fold(default) { l, id -> Layout.hide(l, id) }

    // ------------------------------------------------------------------ identity with v0.8.3 (same data, same clock)

    @Config(qualifiers = "w393dp-h3000dp-xhdpi")
    @Test fun a083Baseline() { show { legacy083() }; shot("00-v083-baseline-full", 2600) }

    @Config(qualifiers = "w393dp-h3000dp-xhdpi")
    @Test fun a083NewNoDash() { show { legacyNew() }; shot("00-v09-nodash-full", 2600) }

    /** Registry layout with the v0.9 cards hidden + the separate body / age slots: identical down to the Edit button. */
    @Config(qualifiers = "w393dp-h3000dp-xhdpi")
    @Test fun a083NewDashHidden() { show { dashed(v083Only, withDock = false) }; shot("00-v09-dash-v083cards-full", 2600) }

    // ------------------------------------------------------------------ v0.9 default

    @Test fun bDefaultTop() { show { dashed(default) }; shot("01-default-a", 300); shot("01-default-b", 2400) }

    @Config(qualifiers = "w393dp-h3400dp-xhdpi")
    @Test fun bDefaultFull() { show { dashed(default, withDock = false) }; shot("02-default-full", 2600) }

    @Test fun cEditMode() { show { dashed(Layout.pin(Layout.hide(default, "debt"), "water", true), edit = true, withDock = false) }; shot("03-edit", 1800) }

    @Config(qualifiers = "w393dp-h2000dp-xhdpi")
    @Test fun cEditModeFull() { show { dashed(Layout.pin(Layout.hide(default, "debt"), "water", true), edit = true, withDock = false) }; shot("03-edit-full", 1800) }

    /** v1.0: the catalogue is the Add cards section of Customize Today (startCatalogue scrolls there). */
    @Test fun dCatalogue() { show { dashed(Layout.hide(default, "debt"), edit = true, cat = true) }; shot("04-catalogue", 1800) }

    /** The four catalogue-only cards added (BP + Pills pair, Check-in full, ECG lone half), scrolled to them. */
    @Config(qualifiers = "w393dp-h3800dp-xhdpi")
    @Test fun eCatalogueCards() {
        val l = listOf("bp", "supplements", "checkin", "ecg").fold(default) { acc, id -> Layout.show(acc, id) }
        show { dashed(l, withDock = false) }; shot("05-all-cards-full", 2600)
    }

    @Config(qualifiers = "w393dp-h3800dp-xhdpi")
    @Test fun fEmptyLogs() {
        val l = listOf("bp", "supplements", "checkin", "ecg").fold(default) { acc, id -> Layout.show(acc, id) }
        show { dashed(l, TodayLogs.empty(today), withDock = false) }; shot("06-empty-cards-full", 2600)
    }

    @Test fun gAllHidden() {
        val l = CardRegistry.ids.fold(default) { acc, id -> Layout.hide(acc, id) }
        show { dashed(l) }; shot("07-all-hidden", 1800)
    }

    @Config(qualifiers = "w393dp-h1800dp-xhdpi")
    @Test fun hNoHealthData() {
        show { dashed(default, TodayLogs.empty(today), CachedState(emptyList(), DemoData.coverage, null, loaded = true), withDock = false) }; shot("08-no-health-data", 1800)
    }

}
