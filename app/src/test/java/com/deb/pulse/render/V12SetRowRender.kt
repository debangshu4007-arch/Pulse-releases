package com.deb.pulse.render

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.unit.Density
import com.deb.pulse.train.Exercise
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.PlannedSet
import com.deb.pulse.train.Routine
import com.deb.pulse.train.RoutineExercise
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutExercise
import com.deb.pulse.train.WorkoutOps
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.WorkoutActions
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.train.LiveWorkoutScreen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * v1.2 set-row inset fix (Deb's phone screenshot 31 Oct: set chip and done tick cut by the row's rounded tint).
 * Live workout with two ticked sets + one open set, Pulse / EVA / Barbie, default size and 360 dp × font 1.3.
 * Next to each PNG a <name>.txt lists the px bounds of every "Set type" chip box and "Complete set" tick.
 * → -Ppulse.renderOut=design/screens-v1.2/setrow
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h1400dp-xhdpi")
class V12SetRowRender : RenderBase() {
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private val rdl = "romanian_deadlift_barbell"
    private val ex1 get() = if (lib.any { it.id == rdl }) rdl else "bench_press_barbell"
    private val routine by lazy {
        Routine("r1", "Workout", exercises = listOf(RoutineExercise("x1", ex1, List(3) { PlannedSet(kg = 8.0, reps = 6) }, restSec = 90)))
    }
    private fun live(): Workout {
        val w = WorkoutOps.fromRoutine(routine, emptyList(), now - 60_000, 78.0)
        val b = w.exercises[0]
        return w.copy(exercises = listOf(b.copy(sets = listOf(
            b.sets[0].copy(kg = 8.0, reps = 3, done = true, doneAt = now - 120_000),
            b.sets[1].copy(kg = 8.0, reps = 6, done = true, doneAt = now - 60_000),
            b.sets[2]))))
    }

    private inner class Fake(start: Workout) : WorkoutActions {
        var w by mutableStateOf(start)
        override fun typeOf(id: String) = this@V12SetRowRender.typeOf(id)
        override fun name(id: String) = nameOf(id)
        override fun exercise(id: String) = lib.firstOrNull { it.id == id }
        override fun previous(exerciseId: String) = emptyList<LoggedSet>()
        override fun edit(f: (Workout, Long) -> Workout) { w = f(w, System.currentTimeMillis()) }
        override fun toggleSet(uid: String, index: Int, prev: LoggedSet?): Boolean {
            val (nw, d) = WorkoutOps.toggleDone(w, uid, index, prev, System.currentTimeMillis()); w = nw; return d
        }
        override fun addExercises(ids: List<String>) {}
        override fun swapExercise(uid: String, id: String) {}
        override fun saveCustomExercise(name: String, primary: String, secondary: List<String>, equipment: String, type: ExerciseType, onSaved: (Exercise) -> Unit) {}
        override fun setShowRpe(on: Boolean) {}
        override fun finishWorkout() {}
        override fun discard() {}
        override fun ensureService() {}
        override fun routine(id: String?) = if (id == "r1") routine else null
    }

    private fun render(t: PulseTokens, name: String, fontScale: Float? = null) {
        val f = Fake(live())
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme(tokens = t) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale ?: d.fontScale)) {
                    LiveWorkoutScreen(f, f.w, lib, emptyList(), true, onMinimize = {}, onOpenExercise = {})
                }
            }
        }
        rule.mainClock.advanceTimeBy(64)
        shot(name, 1500)
        val out = StringBuilder()
        for (desc in listOf("Set type", "Complete set")) {
            rule.onAllNodesWithContentDescription(desc).fetchSemanticsNodes().forEachIndexed { i, n ->
                val r = n.boundsInWindow
                out.append("$desc $i ${r.left.toInt()} ${r.top.toInt()} ${r.right.toInt()} ${r.bottom.toInt()}\n")
            }
        }
        File(renderRoot, "$name.txt").writeText(out.toString())
    }

    @Test fun a01Pulse() = render(Presets.PulseDefault, "01-setrows-pulse")
    @Test fun a02Eva() = render(Presets.Cyberpunk, "02-setrows-eva")
    @Test fun a03Barbie() = render(Presets.BarbiePink, "03-setrows-barbie")
    @Config(qualifiers = "w360dp-h1400dp-xhdpi") @Test fun b01Pulse360() = render(Presets.PulseDefault, "11-setrows-pulse-360-fs13", 1.3f)
    @Config(qualifiers = "w360dp-h1400dp-xhdpi") @Test fun b02Eva360() = render(Presets.Cyberpunk, "12-setrows-eva-360-fs13", 1.3f)
    @Config(qualifiers = "w360dp-h1400dp-xhdpi") @Test fun b03Barbie360() = render(Presets.BarbiePink, "13-setrows-barbie-360-fs13", 1.3f)
}
