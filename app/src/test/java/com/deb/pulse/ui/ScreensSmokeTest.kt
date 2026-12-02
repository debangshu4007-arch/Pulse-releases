package com.deb.pulse.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.score.Sex
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.PlannedSet
import com.deb.pulse.train.PrHit
import com.deb.pulse.train.PrKind
import com.deb.pulse.train.Routine
import com.deb.pulse.train.RoutineExercise
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutExercise
import com.deb.pulse.train.WorkoutSummary
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.ui.train.AccountScreen
import com.deb.pulse.ui.train.ExerciseDetailScreen
import com.deb.pulse.ui.train.ExercisePicker
import com.deb.pulse.ui.train.FinishScreen
import com.deb.pulse.ui.train.HistoryScreen
import com.deb.pulse.ui.train.LiveWorkoutScreen
import com.deb.pulse.ui.train.ProfileDraft
import com.deb.pulse.ui.train.RoutineEditorScreen
import com.deb.pulse.ui.train.TrainScreen
import com.deb.pulse.ui.train.WorkoutDetailScreen
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Renders every v0.4 screen once on Robolectric so layout/composition crashes show up before the phone does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp")
class ScreensSmokeTest {
    /** The ui-test-manifest activity isn't merged for unit tests; register it with Robolectric first (outer rule). */
    @get:Rule(order = 0) val registerHost = org.junit.rules.TestRule { base, _ ->
        object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                val a = ApplicationProvider.getApplicationContext<android.app.Application>()
                org.robolectric.Shadows.shadowOf(a.packageManager).addActivityIfNotPresent(android.content.ComponentName(a, androidx.activity.ComponentActivity::class.java))
                base.evaluate()
            }
        }
    }
    @get:Rule(order = 1) val rule = createComposeRule()

    @org.junit.Before fun noFxLoop() { com.deb.pulse.ui.fx.FxClock.enabled = false; com.deb.pulse.train.data.RestTimer.skip() }

    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private val bench = "bench_press_barbell"
    private val hist = listOf(
        Workout("w1", "Push", startedAt = now - 86_400_000L * 3, endedAt = now - 86_400_000L * 3 + 3_600_000,
            exercises = listOf(WorkoutExercise("a", bench, listOf(LoggedSet(SetKind.WARMUP, 40.0, 10, done = true), LoggedSet(kg = 80.0, reps = 8, done = true))),
                WorkoutExercise("b", "plank", listOf(LoggedSet(sec = 60, done = true)))), strain = 8.2, avgHr = 121.0, maxHr = 160.0),
        Workout("w2", "Push", startedAt = now - 86_400_000L, endedAt = now - 86_400_000L + 3_000_000,
            exercises = listOf(WorkoutExercise("a", bench, listOf(LoggedSet(kg = 85.0, reps = 8, done = true, rpe = 8.0))))),
    ).sortedByDescending { it.startedAt }

    @Test fun libraryLoads() {
        assertTrue(lib.size >= 150)
        assertTrue(lib.map { it.id }.toSet().size == lib.size)
        assertTrue(lib.any { it.type == ExerciseType.DISTANCE } && lib.any { it.type == ExerciseType.ASSISTED } && lib.any { it.type == ExerciseType.DURATION })
    }

    @Test fun accountScreen() {
        rule.setContent { PulseTheme { AccountScreen(ProfileDraft("", 28, Sex.MALE, null), false, false, {}, { _, _, _ -> }) } }
        // v0.7: no orange "cloud setup pending" error; a calm local-only state.
        rule.onNodeWithText("Not available yet, use a local profile").assertExists().performClick()
        rule.onNodeWithText("Local only").assertExists()
        rule.onNodeWithText("Start using Pulse").assertExists()
    }

    private val routine = Routine("r", "Push A", exercises = listOf(
        RoutineExercise("x1", bench, listOf(PlannedSet(SetKind.WARMUP, 40.0, 10), PlannedSet(reps = 8)), 120, "s1"),
        RoutineExercise("x2", "incline_bench_press_dumbbell", listOf(PlannedSet()), 90, "s1"),
        RoutineExercise("x3", "plank", listOf(PlannedSet(sec = 60)), 60),
        RoutineExercise("x4", "running", listOf(PlannedSet(km = 5.0, sec = 1500)), 60),
    ))

    @Test fun trainTab() {
        val active = Workout("live", "Legs", startedAt = now - 60_000, exercises = listOf(WorkoutExercise("a", bench)))
        rule.setContent {
            PulseTheme {
                TrainScreen(active, listOf(routine), listOf(com.deb.pulse.train.Folder("f", "PPL")), 2, ::nameOf, {}, {}, {}, { _, _ -> }, {}, {}, { _, _ -> }, { _, _ -> }, {}, { _, _ -> }, {}, {}, {})
            }
        }
        rule.onNodeWithText("Push A").assertExists()
        rule.onNodeWithText("WORKOUT IN PROGRESS").assertExists()
    }

    @Test fun routineEditor() {
        rule.setContent { PulseTheme { RoutineEditorScreen(routine, emptyList(), lib, ::typeOf, ::nameOf, {}, {}, { _, _, _, _, _, _ -> }) } }
        assertTrue(rule.onAllNodesWithText("SUPERSET").fetchSemanticsNodes().size == 2)
        rule.onNodeWithText("Add exercise").performScrollTo().performClick()
        rule.onNodeWithText("Add exercises").assertExists()
        rule.onNodeWithText("Bench Press (Barbell)").performClick()
        rule.onNodeWithText("Add 1 exercise").performClick()
        rule.onNodeWithText("Edit routine").assertExists()
    }

    @Test fun pickerFilters() {
        rule.setContent { PulseTheme { ExercisePicker(lib, "Exercises", true, {}, { }, { _, _, _, _, _, _ -> }) } }
        rule.onNodeWithText("Chest").performClick()
        rule.onNodeWithText("Bench Press (Barbell)").assertExists()
    }

    /** In-memory stand-in for the ViewModel (Room's SQLite has no aarch64 natives under Robolectric). */
    private inner class Fake(var w: Workout) : WorkoutActions {
        val state = androidx.compose.runtime.mutableStateOf(w)
        override fun typeOf(id: String) = this@ScreensSmokeTest.typeOf(id)
        override fun name(id: String) = nameOf(id)
        override fun exercise(id: String) = lib.firstOrNull { it.id == id }
        override fun previous(exerciseId: String) = com.deb.pulse.train.TrainMath.previousSets(hist, exerciseId, w.startedAt)
        override fun edit(f: (Workout, Long) -> Workout) { w = f(w, System.currentTimeMillis()); state.value = w }
        override fun toggleSet(uid: String, index: Int, prev: LoggedSet?): Boolean {
            val (n, d) = com.deb.pulse.train.WorkoutOps.toggleDone(w, uid, index, prev, System.currentTimeMillis()); w = n; state.value = n
            if (d) com.deb.pulse.train.data.RestTimer.start(com.deb.pulse.train.WorkoutOps.restAfter(n, uid), "x"); return d
        }
        override fun addExercises(ids: List<String>) = edit { x, t -> ids.fold(x) { a, id -> com.deb.pulse.train.WorkoutOps.addExercise(a, id, hist, t) } }
        override fun swapExercise(uid: String, id: String) = edit { x, t -> com.deb.pulse.train.WorkoutOps.swapExercise(x, uid, id, hist, t) }
        override fun saveCustomExercise(name: String, primary: String, secondary: List<String>, equipment: String, type: ExerciseType, onSaved: (com.deb.pulse.train.Exercise) -> Unit) {}
        override fun setShowRpe(on: Boolean) {}
        override fun finishWorkout() {}
        override fun discard() {}
        override fun ensureService() {}
    }

    @Test fun liveWorkout() {
        val fake = Fake(Workout("live", "Push", startedAt = now - 600_000, exercises = listOf(
            WorkoutExercise("a", bench, listOf(LoggedSet(SetKind.WARMUP, 40.0, 10), LoggedSet(kg = 85.0, reps = 8), LoggedSet()), restSec = 90),
            WorkoutExercise("b", "plank", listOf(LoggedSet(sec = 45)), supersetId = "s"),
            WorkoutExercise("c", "running", listOf(LoggedSet(km = 3.0, sec = 900)), supersetId = "s"),
            WorkoutExercise("d", "assisted_pull_up_machine", listOf(LoggedSet(kg = 20.0, reps = 8))),
        )))
        rule.setContent { PulseTheme { LiveWorkoutScreen(fake, fake.state.value, lib, hist, true, {}, {}) } }
        rule.onAllNodesWithText("Previous")[0].assertExists()
        assertTrue(rule.onAllNodesWithText("85 kg × 8").fetchSemanticsNodes().isNotEmpty()) // previous session, set 1 (warm-up excluded? no: by position)
        rule.onAllNodesWithContentDescription("Complete set")[1].performClick()
        rule.waitForIdle()
        assertTrue(fake.w.exercises[0].sets[1].done)
        assertTrue(com.deb.pulse.train.data.RestTimer.state.value != null)
        rule.onNodeWithText("REST", substring = true).assertExists()
        com.deb.pulse.train.data.RestTimer.skip()
        // tick the empty third set: copies the previous value
        rule.onAllNodesWithContentDescription("Complete set")[2].performClick()
        rule.waitForIdle()
        assertTrue(fake.w.exercises[0].sets[2].done)
        com.deb.pulse.train.data.RestTimer.skip()
    }

    @Test fun history() {
        rule.setContent { PulseTheme { HistoryScreen(hist, ::nameOf, ::typeOf, {}, {}) } }
        assertTrue(rule.onAllNodesWithText("Push").fetchSemanticsNodes().size == 2)
        rule.onNodeWithText("4 PRs").assertExists() // heaviest, e1RM, set volume, session volume
        rule.onNodeWithText("Calendar").performClick()
        rule.onNodeWithText("workout day", substring = true).assertExists() // "1 workout day" early in a month (fixture is relative to now)
    }

    @Test fun workoutDetail() {
        rule.setContent { PulseTheme { WorkoutDetailScreen(hist[0], hist, ::nameOf, ::typeOf, {}, {}, {}, {}, {}, {}) } }
        rule.onNodeWithText("Heaviest weight").assertExists()
        rule.onNodeWithText("Session volume PR").assertExists()
    }

    @Test fun exerciseDetail() {
        rule.setContent { PulseTheme { ExerciseDetailScreen(bench, hist, ::nameOf, ::typeOf, lib.first { it.id == bench }, {}, {}) } }
        rule.onNodeWithText("Heaviest weight").assertExists()
        rule.onNodeWithText("Volume").performClick()
    }

    @Test fun finishSummary() {
        val f = FinishState("w2", WorkoutSummary(3_000_000, 680.0, 1, 1, listOf(PrHit(bench, PrKind.HEAVIEST, 85.0, 0, 85.0))), "", "Saved to Health Connect")
        rule.setContent { PulseTheme { FinishScreen(f, hist[0], ::nameOf, ::typeOf, {}, {}, {}) } }
        rule.onNodeWithText("Heaviest 85 kg", substring = true).assertExists()
        rule.onNodeWithText("WORKOUT STRAIN").assertExists()
    }
}


/** Phone-sized window (the custom-exercise dialog is checked here; the tall test window above loops on dialogs). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PickerDialogSmokeTest {
    @get:Rule(order = 0) val registerHost = org.junit.rules.TestRule { base, _ ->
        object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                val a = ApplicationProvider.getApplicationContext<android.app.Application>()
                org.robolectric.Shadows.shadowOf(a.packageManager).addActivityIfNotPresent(android.content.ComponentName(a, androidx.activity.ComponentActivity::class.java))
                base.evaluate()
            }
        }
    }
    @get:Rule(order = 1) val rule = createComposeRule()

    @org.junit.Before fun noFxLoop() { com.deb.pulse.ui.fx.FxClock.enabled = false }

    @Test fun customExerciseDialog() {
        val lib = BundledLibrary.load(ApplicationProvider.getApplicationContext())
        rule.setContent { PulseTheme { ExercisePicker(lib, "Exercises", true, {}, { }, { _, _, _, _, _, _ -> }) } }
        rule.onNodeWithText("Custom").performClick()
        rule.onNodeWithText("Custom exercise").assertExists()
        rule.onNodeWithText("Save").assertExists()
    }
}
