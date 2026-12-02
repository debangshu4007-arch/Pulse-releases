package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.data.Diagnostics
import com.deb.pulse.data.AppSettings
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.Folder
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
import com.deb.pulse.train.data.RestTimer
import com.deb.pulse.ui.FinishState
import com.deb.pulse.ui.T
import com.deb.pulse.ui.WorkoutActions
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.ArcSpinner
import com.deb.pulse.ui.fx.BouncingBall
import com.deb.pulse.ui.fx.BouncingDots
import com.deb.pulse.ui.fx.CheckBurst
import com.deb.pulse.ui.fx.DockIcon
import com.deb.pulse.ui.fx.DockItem
import com.deb.pulse.ui.fx.FadeRing
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassDock
import com.deb.pulse.ui.fx.GradientPill
import com.deb.pulse.ui.fx.Hourglass
import com.deb.pulse.ui.fx.Pendulum
import com.deb.pulse.ui.fx.Sparks
import com.deb.pulse.ui.fx.StripeBar
import com.deb.pulse.ui.fx.SyncBars
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.DetailScreen
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.SettingsScreen
import com.deb.pulse.ui.train.ExerciseDetailScreen
import com.deb.pulse.ui.train.ExercisePicker
import com.deb.pulse.ui.train.FinishScreen
import com.deb.pulse.ui.train.HistoryScreen
import com.deb.pulse.ui.train.LiveWorkoutScreen
import com.deb.pulse.ui.train.ResumePrompt
import com.deb.pulse.ui.train.RulerPickerContent
import com.deb.pulse.ui.train.SetField
import com.deb.pulse.ui.train.TrainScreen
import com.deb.pulse.ui.fx.moveSpec
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.ZoneId

/** Every main v0.5 screen, phone viewport (393×852 dp) plus tall variants of the long screens, several frames. */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class ScreenRender : RenderBase() {
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private val bench = "bench_press_barbell"
    private val day = 86_400_000L
    private val hist by lazy {
        listOf(
            Workout("w1", "Push A", startedAt = now - day * 9, endedAt = now - day * 9 + 3_900_000,
                exercises = listOf(WorkoutExercise("a", bench, listOf(LoggedSet(SetKind.WARMUP, 40.0, 10, done = true), LoggedSet(kg = 80.0, reps = 8, done = true), LoggedSet(kg = 80.0, reps = 7, done = true))),
                    WorkoutExercise("b", "overhead_press_barbell", listOf(LoggedSet(kg = 45.0, reps = 8, done = true))),
                    WorkoutExercise("c", "triceps_rope_pushdown_cable", listOf(LoggedSet(kg = 25.0, reps = 12, done = true)))), strain = 9.4, avgHr = 121.0, maxHr = 160.0),
            Workout("w2", "Legs", startedAt = now - day * 6, endedAt = now - day * 6 + 4_200_000,
                exercises = listOf(WorkoutExercise("a", "back_squat_barbell", listOf(LoggedSet(kg = 100.0, reps = 5, done = true), LoggedSet(kg = 100.0, reps = 5, done = true))),
                    WorkoutExercise("b", "romanian_deadlift_barbell", listOf(LoggedSet(kg = 80.0, reps = 8, done = true))), WorkoutExercise("c", "leg_press_machine", listOf(LoggedSet(kg = 160.0, reps = 10, done = true)))), strain = 11.2),
            Workout("w3", "Push A", startedAt = now - day * 2, endedAt = now - day * 2 + 3_600_000,
                exercises = listOf(WorkoutExercise("a", bench, listOf(LoggedSet(kg = 85.0, reps = 8, done = true, rpe = 8.0), LoggedSet(kg = 85.0, reps = 7, done = true))),
                    WorkoutExercise("b", "overhead_press_barbell", listOf(LoggedSet(kg = 47.5, reps = 8, done = true)))), strain = 10.1),
            Workout("w4", "Pull", startedAt = now - day, endedAt = now - day + 3_300_000,
                exercises = listOf(WorkoutExercise("a", "pull_up", listOf(LoggedSet(reps = 10, done = true), LoggedSet(reps = 8, done = true))),
                    WorkoutExercise("b", "bent_over_row_barbell", listOf(LoggedSet(kg = 70.0, reps = 10, done = true))), WorkoutExercise("c", "bicep_curl_dumbbell", listOf(LoggedSet(kg = 14.0, reps = 12, done = true))))),
        ).sortedByDescending { it.startedAt }
    }
    private val routines by lazy {
        listOf(
            Routine("r1", "Push A", "f", exercises = listOf(
                RoutineExercise("x1", bench, listOf(PlannedSet(SetKind.WARMUP, 40.0, 10), PlannedSet(reps = 8), PlannedSet(reps = 8)), 120),
                RoutineExercise("x2", "overhead_press_barbell", listOf(PlannedSet(), PlannedSet()), 90),
                RoutineExercise("x3", "lateral_raise_dumbbell", listOf(PlannedSet(), PlannedSet()), 60),
                RoutineExercise("x4", "triceps_rope_pushdown_cable", listOf(PlannedSet()), 60))),
            Routine("r2", "Legs", "f", exercises = listOf(
                RoutineExercise("y1", "back_squat_barbell", listOf(PlannedSet(), PlannedSet(), PlannedSet()), 150),
                RoutineExercise("y2", "romanian_deadlift_barbell", listOf(PlannedSet(), PlannedSet())), RoutineExercise("y3", "leg_press_machine"), RoutineExercise("y4", "standing_calf_raise_machine"))),
            Routine("r3", "Pull", null, exercises = listOf(RoutineExercise("z1", "pull_up"), RoutineExercise("z2", "bent_over_row_barbell"), RoutineExercise("z3", "bicep_curl_dumbbell"))),
        )
    }
    private fun spec(id: String) = lib.firstOrNull { it.id == id }?.moveSpec()

    private inner class Fake(var w: Workout) : WorkoutActions {
        override fun typeOf(id: String) = this@ScreenRender.typeOf(id)
        override fun name(id: String) = nameOf(id)
        override fun exercise(id: String) = lib.firstOrNull { it.id == id }
        override fun previous(exerciseId: String) = com.deb.pulse.train.TrainMath.previousSets(hist, exerciseId, w.startedAt)
        override fun edit(f: (Workout, Long) -> Workout) { w = f(w, System.currentTimeMillis()) }
        override fun toggleSet(uid: String, index: Int, prev: LoggedSet?) = false
        override fun addExercises(ids: List<String>) {}
        override fun swapExercise(uid: String, id: String) {}
        override fun saveCustomExercise(name: String, primary: String, secondary: List<String>, equipment: String, type: ExerciseType, onSaved: (com.deb.pulse.train.Exercise) -> Unit) {}
        override fun setShowRpe(on: Boolean) {}
        override fun finishWorkout() {}
        override fun discard() {}
        override fun ensureService() {}
    }

    private val live by lazy {
        Workout("live", "Push A", startedAt = now - 1_964_000, exercises = listOf(
            WorkoutExercise("a", bench, listOf(LoggedSet(SetKind.WARMUP, 40.0, 10, done = true, doneAt = now - 1_500_000), LoggedSet(kg = 87.5, reps = 8, done = true, doneAt = now - 60_000), LoggedSet(kg = 87.5), LoggedSet()), restSec = 120),
            WorkoutExercise("b", "overhead_press_barbell", listOf(LoggedSet(kg = 47.5, reps = 8), LoggedSet())),
            WorkoutExercise("c", "lateral_raise_dumbbell", listOf(LoggedSet(), LoggedSet())),
        ))
    }

    private fun cache(): CachedState {
        val zone = ZoneId.systemDefault()
        val scores = ScoreEngine.computeAll(DemoData.generate(35, zone), UserProfile(), zone).takeLast(30)
        return CachedState(scores, DemoData.coverage, Instant.now(), loaded = true)
    }

    @Test fun today() {
        val c = cache()
        show { HomeScreen(c, false, false, null, null, emptyList(), null, {}, {}, {}, {}) }
        shot("01-today-a", 300); shot("01-today-b", 1500); shot("01-today-c", 2500)
    }

    @Config(qualifiers = "w393dp-h1900dp-xhdpi")
    @Test fun todayTall() {
        val c = cache()
        show { HomeScreen(c, false, false, null, null, emptyList(), null, {}, {}, {}, {}) }
        shot("01-today-full", 2500)
    }

    @Test fun detailRecovery() { val c = cache(); show { DetailScreen(Detail.RECOVERY, c.scores, c.coverage, onBack = {}) }; shot("02-detail-recovery-a", 400); shot("02-detail-recovery-b", 2200) }
    @Test fun detailStrain() { val c = cache(); show { DetailScreen(Detail.STRAIN, c.scores, c.coverage, onBack = {}) }; shot("02-detail-strain", 2500) }
    @Test fun detailSleep() { val c = cache(); show { DetailScreen(Detail.SLEEP, c.scores, c.coverage, onBack = {}) }; shot("02-detail-sleep", 2500) }

    private fun train(active: Workout?, interrupted: Boolean = false) = show {
        Box(Modifier.fillMaxSize()) {
            TrainScreen(active, routines, listOf(Folder("f", "PPL")), hist.size, ::nameOf, {}, {}, {}, { _, _ -> }, {}, {}, { _, _ -> }, { _, _ -> }, {}, { _, _ -> }, {}, {}, {},
                interrupted = interrupted, specOf = ::spec)
            dock(1, active != null, Modifier.align(Alignment.BottomCenter))
        }
    }

    @Test fun trainTab() { train(null); shot("03-train-a", 400); shot("03-train-b", 1700) }
    @Test fun trainActive() { train(live); shot("03-train-active", 2000) }

    @Config(qualifiers = "w393dp-h1500dp-xhdpi")
    @Test fun trainTall() { train(live); shot("03-train-full", 2000) }

    @Test fun resumePrompt() {
        show {
            Box(Modifier.fillMaxSize()) {
                TrainScreen(live, routines, listOf(Folder("f", "PPL")), hist.size, ::nameOf, {}, {}, {}, { _, _ -> }, {}, {}, { _, _ -> }, { _, _ -> }, {}, { _, _ -> }, {}, {}, {}, interrupted = true, specOf = ::spec)
                ResumePrompt(live, now, {}, {})
            }
        }
        shot("09-resume-prompt-a", 120); shot("09-resume-prompt-b", 1500)
    }

    @Test fun trainInterrupted() { train(live, interrupted = true); shot("09-train-interrupted", 1500) }

    private fun liveScreen(rest: Boolean) {
        if (rest) RestTimer.start(120, "Bench Press (Barbell)") else RestTimer.skip()
        val f = Fake(live)
        show { LiveWorkoutScreen(f, f.w, lib, hist, false, {}, {}) }
    }

    @Test fun liveWorkout() { liveScreen(false); shot("04-live-a", 300); shot("04-live-b", 900); shot("04-live-c", 900) }
    @Test fun liveRest() { liveScreen(true); shot("05-rest-a", 400); shot("05-rest-b", 700); shot("05-rest-c", 700); RestTimer.skip() }

    @Config(qualifiers = "w393dp-h1900dp-xhdpi")
    @Test fun liveTall() { liveScreen(true); shot("04-live-full", 1500); RestTimer.skip() }

    @Test fun rulerPicker() {
        show {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.BottomCenter) {
                RulerPickerContent("Bench Press (Barbell)", "Set 2", ExerciseType.WEIGHT_REPS, LoggedSet(kg = 87.5, reps = 8), LoggedSet(kg = 85.0, reps = 8), SetField.KG, Modifier.padding(10.dp)) {}
            }
        }
        shot("06-ruler-a", 300); shot("06-ruler-b", 900)
    }

    @Test fun rulerReps() {
        show {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.BottomCenter) {
                RulerPickerContent("Pull-up", "Set 1", ExerciseType.BODYWEIGHT_REPS, LoggedSet(reps = 10), LoggedSet(reps = 9), SetField.REPS, Modifier.padding(10.dp)) {}
            }
        }
        shot("06-ruler-reps", 1200)
    }

    @Test fun history() { show { Box(Modifier.fillMaxSize()) { HistoryScreen(hist, ::nameOf, ::typeOf, {}, {}); dock(2, false, Modifier.align(Alignment.BottomCenter)) } }; shot("07-history-a", 300); shot("07-history-b", 1800) }

    @Test fun exerciseDetail() {
        show { ExerciseDetailScreen(bench, hist, ::nameOf, ::typeOf, lib.first { it.id == bench }, {}, {}) }
        shot("08-exercise-detail-a", 300); shot("08-exercise-detail-b", 900); shot("08-exercise-detail-c", 900)
    }

    @Test fun exerciseDetailSquat() {
        show { ExerciseDetailScreen("back_squat_barbell", hist, ::nameOf, ::typeOf, lib.first { it.id == "back_squat_barbell" }, {}, {}) }
        shot("08-exercise-detail-squat", 1600)
    }

    @Test fun library() { show { ExercisePicker(lib, "Exercises", false, {}, null, { _, _, _, _, _, _ -> }, onOpen = {}) }; shot("10-library-a", 300); shot("10-library-b", 900) }

    @Test fun settings() {
        show { Box(Modifier.fillMaxSize()) { SettingsScreen(AppSettings(), cache(), emptySet(), Diagnostics(), {}, {}, {}, {}, {}, {}, showBack = false); dock(3, false, Modifier.align(Alignment.BottomCenter)) } }
        shot("11-settings", 1800)
    }

    @Test fun finish() {
        val f = FinishState("w3", WorkoutSummary(3_600_000, 1342.5, 7, 2, listOf(PrHit(bench, PrKind.HEAVIEST, 85.0, 0, 85.0), PrHit(bench, PrKind.E1RM, 107.7, 0))), "", "Saved to Health Connect")
        // fixture matches the "Saved to Health Connect" state (HR read, session written), so Retry is hidden as in the app
        show { FinishScreen(f, hist.first { it.id == "w3" }.copy(hcWritten = true, avgHr = 128.0, maxHr = 171.0, hrCoverageMin = 58.0), ::nameOf, ::typeOf, {}, {}, {}) }
        shot("12-finish-a", 250); shot("12-finish-b", 500); shot("12-finish-c", 1800)
    }

    @Composable private fun dock(sel: Int, dot: Boolean, m: Modifier) {
        Box(m.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 14.dp)) {
            GlassDock(listOf(DockItem("Today", DockIcon.TODAY, Atmo.Recovery), DockItem("Train", DockIcon.TRAIN, Atmo.Train, dot), DockItem("History", DockIcon.HISTORY, Atmo.Dusk), DockItem("Settings", DockIcon.SETTINGS, Atmo.Graphite)), sel) {}
        }
    }

    /** Dock morph: selection jumps Today → History; frames mid-flight show the liquid stretch. */
    @Config(qualifiers = "w393dp-h300dp-xhdpi")
    @Test fun dockMorph() {
        val sel = mutableIntStateOf(0)
        show {
            Column(Modifier.fillMaxSize().background(Color.Black).padding(top = 40.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Box(Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
                    GlassDock(listOf(DockItem("Today", DockIcon.TODAY, Atmo.Recovery), DockItem("Train", DockIcon.TRAIN, Atmo.Train, true), DockItem("History", DockIcon.HISTORY, Atmo.Dusk), DockItem("Settings", DockIcon.SETTINGS, Atmo.Graphite)), sel.intValue) {}
                }
                Box(Modifier.padding(horizontal = 18.dp)) { StripeBar(0.62f, Atmo.Strain, label = "62% · 5 of 8 sets") }
                Box(Modifier.padding(horizontal = 18.dp)) { GradientPill("Start empty workout", Atmo.Train, Modifier.fillMaxWidth()) {} }
            }
        }
        shot("13-dock-0", 400)
        sel.intValue = 2
        shot("13-dock-1", 90); shot("13-dock-2", 90); shot("13-dock-3", 140); shot("13-dock-4", 700)
    }

    /** Ref 3 micro-animations at three times. */
    @Config(qualifiers = "w393dp-h420dp-xhdpi")
    @Test fun micro() {
        val done = mutableStateOf(false)
        val spark = mutableIntStateOf(0)
        show {
            Column(Modifier.fillMaxSize().background(Color.Black).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("MICRO-ANIMATIONS", style = T.Label)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    listOf<@Composable () -> Unit>(
                        { ArcSpinner(size = 30.dp) }, { BouncingDots() }, { BouncingBall() }, { FadeRing(size = 30.dp) },
                        { Pendulum() }, { Hourglass(0.4f) }, { SyncBars(true) },
                    ).forEach { c -> GlassCard(Modifier.size(44.dp), padding = 4.dp) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { c() } } }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(56.dp).background(Color(0xFFB9FF2C).copy(alpha = if (done.value) 1f else 0.08f), com.deb.pulse.ui.fx.SquircleShape(12.dp)), contentAlignment = Alignment.Center) { CheckBurst(done.value, size = 44.dp) }
                    Box(Modifier.size(90.dp), contentAlignment = Alignment.Center) { Text("PR", style = T.Mid); Sparks(spark.intValue, Modifier.size(80.dp)) }
                    com.deb.pulse.ui.fx.PulseDot(Color(0xFFB9FF2C))
                }
                Box(Modifier.fillMaxWidth().height(110.dp)) { com.deb.pulse.ui.fx.EmptyState("Nothing yet", "Bouncing dots empty state", a = Atmo.Dusk) }
            }
        }
        shot("14-micro-a", 300)
        done.value = true; spark.intValue = 1
        shot("14-micro-b", 160); shot("14-micro-c", 260); shot("14-micro-d", 900)
    }
}

