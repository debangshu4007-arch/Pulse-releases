package com.deb.pulse.render

import androidx.compose.runtime.Composable
import com.deb.pulse.train.ActLayout
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.ImportedSession
import com.deb.pulse.train.Imported
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutExercise
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.train.ActivitiesScreen
import com.deb.pulse.ui.train.ActivityLogScreen
import com.deb.pulse.ui.train.ActivityPicker
import com.deb.pulse.ui.train.HistoryScreen
import com.deb.pulse.ui.train.ImportedDetailScreen
import com.deb.pulse.ui.train.WorkoutDetailScreen
import com.deb.pulse.train.ActivityCategory
import org.junit.Test
import androidx.compose.ui.test.performClick
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.health.connect.client.records.ExerciseSessionRecord as R

/**
 * v1.1 Activities renders → -Ppulse.renderOut=design/screens-v1.1/activities: the Activities tab in four themes,
 * Log activity (enter duration), the sport picker, History with three watch tennis sessions, a watch session's
 * detail and a timed workout's detail (no "Volume 0 kg").
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V11ActivitiesRender : RenderBase() {
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id

    private val watch: List<ImportedSession> by lazy {
        listOf(9, 6, 3).map { h ->
            val st = now - h * 3_600_000L
            ImportedSession(Imported.keyOf(st), "Tennis", st, st + 55 * 60_000L, "Fitbit", R.EXERCISE_TYPE_TENNIS,
                avgHr = 128.0 + h, maxHr = 166.0, strain = 8.0 + h / 3.0, sportId = "tennis")
        }
    }
    private val workouts by lazy {
        val day = 86_400_000L
        listOf(
            Workout("c1", "Cricket", startedAt = now - day - 7_200_000, endedAt = now - day, strain = 9.6, avgHr = 118.0, maxHr = 160.0, hcWritten = true,
                exercises = listOf(WorkoutExercise("a", "cricket", listOf(LoggedSet(sec = 7200, done = true))))),
            Workout("p1", "Push A", startedAt = now - 3 * day, endedAt = now - 3 * day + 3_900_000, strain = 10.1, avgHr = 125.0, hcWritten = true,
                exercises = listOf(WorkoutExercise("a", "bench_press_barbell", List(3) { LoggedSet(SetKind.NORMAL, 80.0, 8, done = true) }))),
        )
    }

    private fun home(t: com.deb.pulse.ui.theme.PulseTokens, name: String) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme(tokens = t) {
                ActivitiesScreen(null, false, workouts, watch, emptyList(), lib, null, ActLayout(), ::nameOf, ::typeOf,
                    {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
            }
        }
        shot(name, 1500)
    }

    @Config(qualifiers = "w393dp-h1900dp-xhdpi") @Test fun a1HomePulse() = home(Presets.PulseDefault, "01-activities-pulse")
    @Config(qualifiers = "w393dp-h1900dp-xhdpi") @Test fun a2HomeBarbie() = home(Presets.BarbiePink, "02-activities-barbie")
    @Config(qualifiers = "w393dp-h1900dp-xhdpi") @Test fun a3HomeEva() = home(Presets.Cyberpunk, "03-activities-eva")
    @Config(qualifiers = "w393dp-h1900dp-xhdpi") @Test fun a4HomeCitrus() = home(Presets.Citrus, "04-activities-citrus")
    @Config(qualifiers = "w360dp-h852dp-xhdpi") @Test fun a5Home360() { rule.mainClock.autoAdvance = false
        rule.setContent { PulseTheme { androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(2f, 1.3f)) {
            ActivitiesScreen(null, false, workouts, watch, emptyList(), lib, "tennis" to now - 754_000, ActLayout(), ::nameOf, ::typeOf, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}) } } }
        shot("05-activities-360-fs13", 1500)
    }

    @Test fun b1LogManual() {
        show { ActivityLogScreen(lib.first { it.id == "tennis" }, null, {}, {}, { _, _, _, _ -> }, {}) }
        rule.onNodeWithText("Enter duration").performClick()
        shot("06-log-tennis-duration", 1200)
    }

    @Test fun b2LogRunning() {
        show { ActivityLogScreen(lib.first { it.id == "running" }, "running" to now - 1_534_000, {}, {}, { _, _, _, _ -> }, {}) }
        shot("07-log-run-timer", 1200)
    }

    @Test fun b3Picker() {
        show { ActivityPicker(lib, ActivityCategory.SPORTS, "Sports", {}, {}) }
        shot("08-picker-sports", 1200)
    }

    @Test fun c1History() {
        show { HistoryScreen(workouts, ::nameOf, ::typeOf, {}, {}, imported = watch) }
        shot("09-history-watch-tennis", 1500)
    }

    @Test fun c2HistoryCalendar() {
        show { HistoryScreen(workouts, ::nameOf, ::typeOf, {}, {}, imported = watch, undo = watch[0]) }
        rule.onNodeWithText("Calendar").performClick()
        shot("10-history-calendar-undo", 1500)
    }

    @Test fun c3ImportedDetail() {
        show { ImportedDetailScreen(watch[2].copy(edited = true), {}, {}, {}, {}) }
        shot("11-watch-session-detail", 1200)
    }

    @Test fun c4TimedDetail() {
        show { WorkoutDetailScreen(workouts[0], workouts, ::nameOf, ::typeOf, {}, {}, {}, {}, {}, {}) }
        shot("12-cricket-detail-no-volume", 1200)
    }

    private fun androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, *>.onNodeWithText(t: String) =
        onNode(androidx.compose.ui.test.hasText(t), useUnmergedTree = true)
}
