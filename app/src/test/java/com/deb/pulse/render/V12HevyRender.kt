package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.deb.pulse.train.BodyArea
import com.deb.pulse.train.Exercise
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.Pinboard
import com.deb.pulse.train.PlannedSet
import com.deb.pulse.train.Routine
import com.deb.pulse.train.RoutineExercise
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.Side
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutExercise
import com.deb.pulse.train.WorkoutOps
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.WorkoutActions
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.train.ExercisePicker
import com.deb.pulse.ui.train.InjuriesCard
import com.deb.pulse.ui.train.LiveWorkoutScreen
import com.deb.pulse.ui.train.RoutineEditorScreen
import com.deb.pulse.ui.train.SwapChoiceSheet
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v1.2 Hevy features (roadmap/v1.2/hevy.md) → -Ppulse.renderOut=design/screens-v1.2: workout keypad open in the live
 * workout (all six themes), pinned notes on a card + the note editor, the swap "Just today / Update routine" sheet,
 * injury cautions in the exercise picker + the safer-swap sheet, Settings › Injuries, and the routine editor keypad.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V12HevyRender : RenderBase() {
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private val bench = "bench_press_barbell"
    private val routine by lazy {
        Routine("r1", "Push A", exercises = listOf(
            RoutineExercise("x1", bench, List(3) { PlannedSet(kg = 80.0, reps = 8) }, restSec = 120, note = "3 s down, pause on chest"),
            RoutineExercise("x2", "overhead_press_barbell", List(3) { PlannedSet(kg = 45.0, reps = 8) }),
            RoutineExercise("x3", "lateral_raise_dumbbell", List(3) { PlannedSet(kg = 10.0, reps = 12) })))
    }
    private val history by lazy {
        listOf(Workout("h1", "Push A", routineId = "r1", startedAt = now - 3 * 86_400_000L, endedAt = now - 3 * 86_400_000L + 3_600_000,
            exercises = listOf(WorkoutExercise("a", bench, List(3) { LoggedSet(SetKind.NORMAL, 77.5, 8, done = true) }, note = "left wrist a bit sore"))))
    }
    private fun live(): Workout {
        val w = WorkoutOps.fromRoutine(routine, history, now - 1_964_000, 78.0)
        val b = w.exercises[0]
        return w.copy(exercises = listOf(b.copy(sets = listOf(b.sets[0].copy(kg = 80.0, reps = 8, done = true, doneAt = now - 90_000, rpe = 8.0),
            b.sets[1].copy(kg = 80.0, reps = 8), b.sets[2]))) + w.exercises.drop(1))
    }

    private inner class Fake(start: Workout) : WorkoutActions {
        var w by mutableStateOf(start)
        override fun typeOf(id: String) = this@V12HevyRender.typeOf(id)
        override fun name(id: String) = nameOf(id)
        override fun exercise(id: String) = lib.firstOrNull { it.id == id }
        override fun previous(exerciseId: String) = if (exerciseId == bench) List(3) { LoggedSet(kg = 77.5, reps = 8) } else emptyList()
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

    @After fun clearPins() = Pinboard.reset()

    private fun setUp(t: PulseTokens, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent { PulseTheme(tokens = t) { content() } }
        rule.mainClock.advanceTimeBy(64)
    }

    private fun liveScreen(t: PulseTokens, f: Fake, rpe: Boolean = true) = setUp(t) {
        LiveWorkoutScreen(f, f.w, lib, history, rpe, onMinimize = {}, onOpenExercise = {})
    }

    private fun click(desc: String, i: Int = 0) { rule.onAllNodesWithContentDescription(desc)[i].performClick(); rule.mainClock.advanceTimeBy(32) }

    // ------------------------------------------------------------------ 1. keypad open in the live workout
    private fun keypad(t: PulseTokens, name: String) {
        Pinboard.load(listOf(com.deb.pulse.train.ExercisePref(bench, "bench on 4, pulley 12")), emptyList())
        val f = Fake(live())
        liveScreen(t, f)
        click("kg, set 2")
        rule.mainClock.advanceTimeBy(500)
        click("8"); click("2"); click("Decimal point"); click("5") // fresh value is replaced: 82.5
        shot(name, 1200)
    }
    @Test fun k01KeypadPulse() = keypad(Presets.PulseDefault, "01-keypad-pulse")
    @Test fun k02KeypadEva() = keypad(Presets.Cyberpunk, "02-keypad-eva")
    @Test fun k03KeypadBarbie() = keypad(Presets.BarbiePink, "03-keypad-barbie")
    @Test fun k04KeypadSilver() = keypad(Presets.DarkSilver, "04-keypad-silver")
    @Test fun k05KeypadAero() = keypad(Presets.FrutigerAero, "05-keypad-aero")
    @Test fun k06KeypadCitrus() = keypad(Presets.Citrus, "06-keypad-citrus")

    /** Next on reps completes the set (tick) and jumps to the next set's kg. */
    @Test fun k07KeypadNextCompletes() {
        val f = Fake(live())
        liveScreen(Presets.PulseDefault, f, rpe = false)
        click("Reps, set 2")
        rule.mainClock.advanceTimeBy(500)
        click("Keypad: log set")
        shot("07-keypad-next-completes-pulse", 1200)
    }

    // ------------------------------------------------------------------ 2. pinned notes on a card + the note editor
    private fun notes(t: PulseTokens, name: String, editor: Boolean) {
        Pinboard.load(listOf(com.deb.pulse.train.ExercisePref(bench, "bench on 4, pulley 12")), emptyList())
        val f = Fake(live())
        liveScreen(t, f, rpe = false)
        if (editor) { click("Exercise notes"); rule.mainClock.advanceTimeBy(400) }
        shot(name, 1200)
    }
    @Test fun n10NotesPulse() = notes(Presets.PulseDefault, "10-notes-card-pulse", false)
    @Test fun n11NotesEva() = notes(Presets.Cyberpunk, "11-notes-card-eva", false)
    @Test fun n12NotesBarbie() = notes(Presets.BarbiePink, "12-notes-card-barbie", false)
    @Test fun n13EditorPulse() = notes(Presets.PulseDefault, "13-note-editor-pulse", true)
    @Test fun n14EditorEva() = notes(Presets.Cyberpunk, "14-note-editor-eva", true)
    @Test fun n15EditorBarbie() = notes(Presets.BarbiePink, "15-note-editor-barbie", true)

    // ------------------------------------------------------------------ 3. swap: today or for good
    private fun swap(t: PulseTokens, name: String) {
        val f = Fake(live())
        setUp(t) {
            Box(Modifier.fillMaxSize()) {
                LiveWorkoutScreen(f, f.w, lib, history, false, onMinimize = {}, onOpenExercise = {})
                SwapChoiceSheet(nameOf(bench), nameOf("bench_press_dumbbell"), "Push A", {}, {}, {})
            }
        }
        shot(name, 1200)
    }
    @Test fun s20SwapPulse() = swap(Presets.PulseDefault, "20-swap-sheet-pulse")
    @Test fun s21SwapEva() = swap(Presets.Cyberpunk, "21-swap-sheet-eva")
    @Test fun s22SwapBarbie() = swap(Presets.BarbiePink, "22-swap-sheet-barbie")

    // ------------------------------------------------------------------ 4. injury caution in the picker + safer swaps
    private fun picker(t: PulseTokens, name: String, sheet: Boolean) {
        Pinboard.load(emptyList(), listOf(com.deb.pulse.train.Injury(BodyArea.SHOULDER, Side.LEFT)))
        val chest = lib.filter { it.primary == "Chest" || it.primary == "Shoulders" }
        setUp(t) {
            ExercisePicker(chest, "Swap exercise", multi = false, onBack = {}, onPick = {}, onCreate = { _, _, _, _, _, _ -> })
        }
        if (sheet) { click("Loads your left shoulder. Swap for safer"); rule.mainClock.advanceTimeBy(400) }
        shot(name, 1200)
    }
    @Test fun p30PickerPulse() = picker(Presets.PulseDefault, "30-picker-caution-pulse", false)
    @Test fun p31PickerEva() = picker(Presets.Cyberpunk, "31-picker-caution-eva", false)
    @Test fun p32PickerBarbie() = picker(Presets.BarbiePink, "32-picker-caution-barbie", false)
    @Test fun p33SaferPulse() = picker(Presets.PulseDefault, "33-safer-swaps-pulse", true)
    @Test fun p34SaferEva() = picker(Presets.Cyberpunk, "34-safer-swaps-eva", true)
    @Test fun p35SaferBarbie() = picker(Presets.BarbiePink, "35-safer-swaps-barbie", true)

    /** The caution on a live card (left shoulder tagged) next to the pinned notes. */
    @Test fun p36LiveCautionPulse() {
        Pinboard.load(emptyList(), listOf(com.deb.pulse.train.Injury(BodyArea.SHOULDER, Side.LEFT)))
        val f = Fake(live())
        liveScreen(Presets.PulseDefault, f, rpe = false)
        shot("36-live-caution-pulse", 1200)
    }

    // ------------------------------------------------------------------ 5. Settings › Injuries
    private fun injuries(t: PulseTokens, name: String) {
        val list = listOf(com.deb.pulse.train.Injury(BodyArea.SHOULDER, Side.LEFT), com.deb.pulse.train.Injury(BodyArea.LOWER_BACK))
        setUp(t) {
            Column(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page).statusBarsPadding().padding(16.dp)) {
                Text("Settings", style = PulseTheme.type.big)
                androidx.compose.foundation.layout.Spacer(Modifier.padding(top = 12.dp))
                InjuriesCard(list, { _, _ -> }, {})
            }
        }
        shot(name, 1200)
    }
    @Test fun i40InjuriesPulse() = injuries(Presets.PulseDefault, "40-injuries-settings-pulse")
    @Test fun i41InjuriesEva() = injuries(Presets.Cyberpunk, "41-injuries-settings-eva")
    @Test fun i42InjuriesBarbie() = injuries(Presets.BarbiePink, "42-injuries-settings-barbie")

    // ------------------------------------------------------------------ 6. routine editor: keypad + pinned notes
    @Test fun r50RoutineKeypadPulse() {
        Pinboard.load(listOf(com.deb.pulse.train.ExercisePref(bench, "bench on 4, pulley 12")), listOf(com.deb.pulse.train.Injury(BodyArea.SHOULDER, Side.LEFT)))
        setUp(Presets.PulseDefault) {
            RoutineEditorScreen(routine, emptyList(), lib, ::typeOf, ::nameOf, onSave = {}, onBack = {}, onCreateExercise = { _, _, _, _, _, _ -> })
        }
        click("kg target, set 1")
        rule.mainClock.advanceTimeBy(500)
        shot("50-routine-keypad-pulse", 1200)
    }
}
