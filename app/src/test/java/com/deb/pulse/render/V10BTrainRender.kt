package com.deb.pulse.render

import android.graphics.Bitmap
import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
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
import com.deb.pulse.train.WorkoutOps
import com.deb.pulse.train.WorkoutSummary
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.train.data.RestTimer
import com.deb.pulse.ui.FinishState
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.WorkoutActions
import com.deb.pulse.ui.fx.moveSpec
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.train.Confirm
import com.deb.pulse.ui.train.ExercisePicker
import com.deb.pulse.ui.train.ExerciseStatsList
import com.deb.pulse.ui.train.FinishScreen
import com.deb.pulse.ui.train.HistoryScreen
import com.deb.pulse.ui.train.LiveWorkoutRequests
import com.deb.pulse.ui.train.LiveWorkoutScreen
import com.deb.pulse.ui.train.PlateDialog
import com.deb.pulse.ui.train.ResumePrompt
import com.deb.pulse.ui.train.RoutineEditorScreen
import com.deb.pulse.ui.train.RulerPickerContent
import com.deb.pulse.ui.train.SetField
import com.deb.pulse.ui.train.TrainScreen
import com.deb.pulse.ui.train.WorkoutDetailScreen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * v1.0 wave B v10b-train renders → design/screens-v1.0/wave-b/v10b-train (-Ppulse.render -Ppulse.renderOut=…):
 * every owned Train screen, dialog and menu in Pulse, Barbie Pink (light), Cyberpunk, and Pulse at 360 dp × 1.3.
 * Dialog and popup windows (PulseDialog, PulseMenu, the ruler sheet) are composited onto the shot from
 * WindowManagerGlobal, so they render as on the phone.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V10BTrainRender : RenderBase() {
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private fun exOf(id: String) = lib.firstOrNull { it.id == id }
    private val bench = "bench_press_barbell"
    private val outDir get() = renderRoot

    private inner class Fake(var w: Workout) : WorkoutActions {
        override fun typeOf(id: String) = this@V10BTrainRender.typeOf(id)
        override fun name(id: String) = nameOf(id)
        override fun exercise(id: String) = exOf(id)
        override fun previous(exerciseId: String) = if (exerciseId == bench) listOf(LoggedSet(kg = 77.5, reps = 8), LoggedSet(kg = 77.5, reps = 8), LoggedSet(kg = 77.5, reps = 7)) else emptyList()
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

    private val filled by lazy {
        Workout("live", "Push A", startedAt = now - 1_964_000, exercises = listOf(
            WorkoutExercise("a", bench, listOf(LoggedSet(kg = 80.0, reps = 8, done = true, doneAt = now - 60_000), LoggedSet(kg = 80.0, reps = 8, entered = true),
                LoggedSet(kg = 80.0, reps = 7, entered = true)), restSec = 120),
            WorkoutExercise("b", "pull_up", listOf(LoggedSet(reps = 10, entered = true), LoggedSet(reps = 8))),
            WorkoutExercise("c", "lateral_raise_dumbbell", listOf(LoggedSet(kg = 10.0, reps = 12))),
        ))
    }
    private val untouched by lazy {
        WorkoutOps.fromRoutine(Routine("r", "New routine", exercises = listOf(
            RoutineExercise("x1", "ab_wheel_rollout", List(2) { PlannedSet(reps = 10) }),
            RoutineExercise("x2", "bent_over_row_barbell", List(2) { PlannedSet(kg = 60.0, reps = 8) }))), emptyList(), now - 47_000, null)
    }
    private val routines by lazy {
        listOf(
            Routine("r1", "Push A", folderId = "f1", exercises = listOf(RoutineExercise("e1", bench, List(3) { PlannedSet(kg = 80.0, reps = 8) }),
                RoutineExercise("e2", "overhead_press_barbell", List(3) { PlannedSet(kg = 45.0, reps = 8) }), RoutineExercise("e3", "lateral_raise_dumbbell", List(3) { PlannedSet(kg = 10.0, reps = 12) }))),
            Routine("r2", "Legs", folderId = "f1", exercises = listOf(RoutineExercise("e4", "back_squat_barbell", List(4) { PlannedSet(kg = 100.0, reps = 5) }),
                RoutineExercise("e5", "romanian_deadlift_barbell", List(3) { PlannedSet(kg = 90.0, reps = 8) }))),
        )
    }
    private val folders = listOf(Folder("f1", "Strength block"))
    private val history by lazy {
        val day = 86_400_000L
        (1..9).map { i ->
            val start = now - i * 2 * day - 3_600_000
            Workout("w$i", if (i % 2 == 0) "Legs" else "Push A", startedAt = start, endedAt = start + 3_900_000, strain = 9.0 + i % 4, avgHr = 128.0, maxHr = 171.0,
                hcWritten = true, exercises = if (i % 2 == 0) listOf(
                    WorkoutExercise("a", "back_squat_barbell", List(4) { LoggedSet(SetKind.NORMAL, 95.0 + (9 - i) * 1.25, 5, done = true) }),
                    WorkoutExercise("b", "romanian_deadlift_barbell", List(3) { LoggedSet(SetKind.NORMAL, 90.0, 8, done = true) }))
                else listOf(
                    WorkoutExercise("a", bench, List(3) { LoggedSet(SetKind.NORMAL, 75.0 + (9 - i) * 1.25, 8, done = true) }),
                    WorkoutExercise("b", "pull_up", List(3) { LoggedSet(SetKind.NORMAL, null, 9, done = true) }),
                    WorkoutExercise("c", "lateral_raise_dumbbell", List(3) { LoggedSet(SetKind.NORMAL, 10.0, 12, done = true) })))
        }
    }

    private fun showT(t: PulseTokens, content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent { PulseTheme(tokens = t) { content() } }
        rule.mainClock.advanceTimeBy(64)
    }

    /** Like [shot], plus every other window (dialogs, popups) drawn at its window position. */
    /** Secondary windows (Compose Popup / Dialog) that Robolectric left unmeasured get a measure + layout pass. */
    private fun layoutSecondaryWindows() = rule.runOnUiThread {
        val root = rule.activity.window.decorView
        runCatching {
            val g = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
            @Suppress("UNCHECKED_CAST") val views = g.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(g) as List<View>
            views.filter { it !== root && it.visibility == View.VISIBLE }.forEach { v ->
                val lp = v.layoutParams as? WindowManager.LayoutParams
                val mw = if (lp?.width == WindowManager.LayoutParams.MATCH_PARENT) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST
                val mh = if (lp?.height == WindowManager.LayoutParams.MATCH_PARENT) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST
                v.measure(View.MeasureSpec.makeMeasureSpec(root.width, mw), View.MeasureSpec.makeMeasureSpec(root.height, mh))
                v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            }
        }
    }

    private fun shotAll(name: String, ms: Long = 1200) {
        // A Compose Popup keeps its content at alpha 0 until it knows its own size (set in its layout pass), so the
        // popup windows are laid out first, then the clock runs so the menu recomposes visible and animates in.
        rule.mainClock.advanceTimeBy(64)
        layoutSecondaryWindows()
        rule.mainClock.advanceTimeBy(ms / 2)
        layoutSecondaryWindows()
        rule.mainClock.advanceTimeBy(ms / 2)
        var bmp: Bitmap? = null
        rule.runOnUiThread {
            val root = rule.activity.window.decorView
            val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(b)
            root.draw(c)
            runCatching {
                val g = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
                @Suppress("UNCHECKED_CAST") val views = g.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(g) as List<View>
                views.filter { it !== root && it.visibility == View.VISIBLE }.forEach { v ->
                    val lp = v.layoutParams as? WindowManager.LayoutParams
                    // Robolectric doesn't always lay out secondary windows (Compose Popup / Dialog): do it here.
                    if (v.width == 0 || v.height == 0 || v.isLayoutRequested) {
                        val mw = if (lp?.width == WindowManager.LayoutParams.MATCH_PARENT) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST
                        val mh = if (lp?.height == WindowManager.LayoutParams.MATCH_PARENT) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST
                        v.measure(View.MeasureSpec.makeMeasureSpec(root.width, mw), View.MeasureSpec.makeMeasureSpec(root.height, mh))
                        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
                    }
                    if (v.width == 0 || v.height == 0) return@forEach
                    val loc = IntArray(2); v.getLocationOnScreen(loc)
                    val g = lp?.gravity ?: 0
                    val hg = g and android.view.Gravity.HORIZONTAL_GRAVITY_MASK
                    val vg = g and android.view.Gravity.VERTICAL_GRAVITY_MASK
                    // Dialog windows: centred by gravity (the window manager would place them; Robolectric leaves 0,0).
                    val x = when {
                        loc[0] != 0 -> loc[0]
                        hg == android.view.Gravity.CENTER_HORIZONTAL -> (root.width - v.width) / 2 + (lp?.x ?: 0)
                        else -> lp?.x ?: 0
                    }
                    val y = when {
                        loc[1] != 0 -> loc[1]
                        vg == android.view.Gravity.CENTER_VERTICAL -> (root.height - v.height) / 2 + (lp?.y ?: 0)
                        vg == android.view.Gravity.BOTTOM -> root.height - v.height - (lp?.y ?: 0)
                        else -> lp?.y ?: 0
                    }
                    if (lp != null && (lp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0) {
                        c.drawColor(android.graphics.Color.argb((lp.dimAmount * 255).toInt().coerceIn(0, 255), 0, 0, 0))
                    }
                    c.save(); c.translate(x.toFloat(), y.toFloat()); v.draw(c); c.restore()
                }
            }
            bmp = b
        }
        File(outDir, "$name.png").outputStream().use { bmp!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val PULSE get() = Presets.PulseDefault
    private val BARBIE get() = Presets.BarbiePink
    private val CYBER get() = Presets.Cyberpunk

    // ---------------------------------------------------------------------------------------------- screens

    @Composable private fun train(active: Workout? = filled) = TrainScreen(active, routines, folders, 23, ::nameOf, {}, {}, {}, { _, _ -> }, {}, {}, { _, _ -> }, { _, _ -> }, {}, { _, _ -> }, {}, {}, {},
        specOf = { id -> exOf(id)?.moveSpec() })
    @Composable private fun live(w: Workout) { val f = Fake(w); LiveWorkoutScreen(f, f.w, lib, history, false, {}, {}) }
    private fun prepLive(finish: Boolean = false, rest: Boolean = false) {
        RestTimer.skip(); LiveWorkoutRequests.openFinish = finish
        if (rest) RestTimer.start(84, "Bench Press (Barbell)")
    }
    private val summary by lazy { FinishState("live", WorkoutSummary(3_720_000, 6240.0, 14, 3, listOf(PrHit(bench, PrKind.E1RM, 101.3, 0), PrHit(bench, PrKind.HEAVIEST, 82.5, 0))),
        strainState = "", hcState = "Saved to Health Connect") }

    private fun state(id: String, t: PulseTokens) {
        when (id) {
            "01-train-home" -> showT(t) { train() }
            "02-live-top" -> { prepLive(); showT(t) { live(filled) } }
            "03-live-rest" -> { prepLive(rest = true); showT(t) { live(filled) } }
            "04-finish-filled" -> { prepLive(finish = true); showT(t) { live(filled) } }
            "05-finish-nothing" -> { prepLive(finish = true); showT(t) { live(untouched) } }
            "06-live-overflow" -> { prepLive(); showT(t) { live(filled) }; rule.mainClock.advanceTimeBy(600); rule.onAllNodesWithContentDescription("Workout menu")[0].performClick() }
            "07-dialog-discard" -> showT(t) { Box(Modifier.fillMaxSize()) { train(); Confirm("Discard workout?", "Everything logged in this workout is deleted.", "Discard", {}, {}) } }
            "08-dialog-rest" -> { prepLive(); showT(t) { live(filled) }; rule.mainClock.advanceTimeBy(600)
                rule.onAllNodesWithContentDescription("Exercise menu")[0].performClick(); rule.mainClock.advanceTimeBy(400); rule.onNodeWithText("Rest timer…").performClick() }
            "09-dialog-plates" -> { prepLive(); showT(t) { Box(Modifier.fillMaxSize()) { live(filled); PlateDialog(82.5) {} } } }
            "10-routine-editor" -> showT(t) { RoutineEditorScreen(routines[0].copy(exercises = routines[0].exercises.mapIndexed { i, e -> if (i < 2) e.copy(supersetId = "s1") else e }), folders, lib, ::typeOf, ::nameOf, {}, {}, { _, _, _, _, _, _ -> }) }
            "11-exercise-picker" -> showT(t) { ExercisePicker(lib, "Add exercises", multi = true, onBack = {}, onPick = {}, onCreate = { _, _, _, _, _, _ -> }, recent = listOf(bench, "pull_up")) }
            "12-ruler-sheet" -> { prepLive(); showT(t) { Box(Modifier.fillMaxSize()) { live(filled)
                Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.scrim), contentAlignment = Alignment.BottomCenter) {
                    RulerPickerContent("Bench Press (Barbell)", "Set 2", ExerciseType.WEIGHT_REPS, LoggedSet(kg = 80.0, reps = 8), LoggedSet(kg = 77.5, reps = 8), SetField.KG,
                        Modifier.navigationBarsPadding().padding(12.dp)) {}
                } } } }
            "13-history" -> showT(t) { HistoryScreen(history, ::nameOf, ::typeOf, {}, {}) }
            "14-exercise-stats" -> showT(t) { ExerciseStatsList(history, ::nameOf, ::typeOf, {}, {}, ::exOf) }
            "15-workout-detail" -> showT(t) { WorkoutDetailScreen(history[0], history, ::nameOf, ::typeOf, {}, {}, {}, {}, {}, {}) }
            "16-resume-prompt" -> showT(t) { Box(Modifier.fillMaxSize()) { train(active = null); ResumePrompt(filled, now, {}, {}) } }
            "17-dialog-custom" -> { showT(t) { ExercisePicker(lib, "Add exercises", multi = true, onBack = {}, onPick = {}, onCreate = { _, _, _, _, _, _ -> }) }
                rule.mainClock.advanceTimeBy(600); rule.onNodeWithText("Custom").performClick() }
            "18-menu-routine" -> { showT(t) { train() }; rule.mainClock.advanceTimeBy(600); rule.onAllNodesWithContentDescription("Routine menu")[0].performClick() }
            "19-workout-done" -> showT(t) { FinishScreen(summary, history[0].copy(name = "Push A"), ::nameOf, ::typeOf, {}, {}, {}) }
            "20-exercise-detail" -> showT(t) { com.deb.pulse.ui.train.ExerciseDetailScreen(bench, history, ::nameOf, ::typeOf, exOf(bench), {}, {}) }
        }
        shotAll(pendingName ?: (id + "-" + tag(t)), 1400)
    }
    private fun tag(t: PulseTokens) = when (t) { PULSE -> "pulse"; BARBIE -> "barbie"; CYBER -> "cyber"; else -> t.id }

    @Test fun p01() = state("01-train-home", PULSE)
    @Test fun b01() = state("01-train-home", BARBIE)
    @Test fun p02() = state("02-live-top", PULSE)
    @Test fun b02() = state("02-live-top", BARBIE)
    @Test fun p03() = state("03-live-rest", PULSE)
    @Test fun b03() = state("03-live-rest", BARBIE)
    @Test fun p04() = state("04-finish-filled", PULSE)
    @Test fun b04() = state("04-finish-filled", BARBIE)
    @Test fun p05() = state("05-finish-nothing", PULSE)
    @Test fun b05() = state("05-finish-nothing", BARBIE)
    @Test fun p06() = state("06-live-overflow", PULSE)
    @Test fun b06() = state("06-live-overflow", BARBIE)
    @Test fun p07() = state("07-dialog-discard", PULSE)
    @Test fun b07() = state("07-dialog-discard", BARBIE)
    @Test fun p08() = state("08-dialog-rest", PULSE)
    @Test fun b08() = state("08-dialog-rest", BARBIE)
    @Test fun p09() = state("09-dialog-plates", PULSE)
    @Test fun b09() = state("09-dialog-plates", BARBIE)
    @Test fun p10() = state("10-routine-editor", PULSE)
    @Test fun b10() = state("10-routine-editor", BARBIE)
    @Test fun p11() = state("11-exercise-picker", PULSE)
    @Test fun b11() = state("11-exercise-picker", BARBIE)
    @Test fun p12() = state("12-ruler-sheet", PULSE)
    @Test fun b12() = state("12-ruler-sheet", BARBIE)
    @Test fun p13() = state("13-history", PULSE)
    @Test fun b13() = state("13-history", BARBIE)
    @Test fun p14() = state("14-exercise-stats", PULSE)
    @Test fun b14() = state("14-exercise-stats", BARBIE)
    @Test fun p15() = state("15-workout-detail", PULSE)
    @Test fun b15() = state("15-workout-detail", BARBIE)
    @Test fun p16() = state("16-resume-prompt", PULSE)
    @Test fun b16() = state("16-resume-prompt", BARBIE)
    @Test fun p17() = state("17-dialog-custom", PULSE)
    @Test fun b17() = state("17-dialog-custom", BARBIE)
    @Test fun p18() = state("18-menu-routine", PULSE)
    @Test fun b18() = state("18-menu-routine", BARBIE)
    @Test fun p19() = state("19-workout-done", PULSE)
    @Test fun b19() = state("19-workout-done", BARBIE)
    @Test fun p20() = state("20-exercise-detail", PULSE)
    @Test fun b20() = state("20-exercise-detail", BARBIE)
    @Test fun c01() = state("01-train-home", CYBER)
    @Test fun c02() = state("02-live-top", CYBER)
    @Test fun c04() = state("04-finish-filled", CYBER)
    @Test fun c07() = state("07-dialog-discard", CYBER)
    @Test fun c10() = state("10-routine-editor", CYBER)
    @Test fun c11() = state("11-exercise-picker", CYBER)
    @Test fun c13() = state("13-history", CYBER)
    @Test fun c14() = state("14-exercise-stats", CYBER)
    @Test fun c16() = state("16-resume-prompt", CYBER)
    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    @Test fun s01() = smallShot("01-train-home")
    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    @Test fun s02() = smallShot("02-live-top")
    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    @Test fun s04() = smallShot("04-finish-filled")
    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    @Test fun s08() = smallShot("08-dialog-rest")
    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    @Test fun s10() = smallShot("10-routine-editor")
    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    @Test fun s11() = smallShot("11-exercise-picker")
    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    @Test fun s12() = smallShot("12-ruler-sheet")
    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    @Test fun s13() = smallShot("13-history")
    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    @Test fun s14() = smallShot("14-exercise-stats")
    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    @Test fun s15() = smallShot("15-workout-detail")
    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    @Test fun s16() = smallShot("16-resume-prompt")
    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    @Test fun s19() = smallShot("19-workout-done")
    private fun smallShot(id: String) {
        // same state, Pulse, 360 dp × 1.3; saved as <id>-360x13
        val real = id
        stateNamed(real, PULSE, "$real-360x13")
    }
    private fun stateNamed(id: String, t: PulseTokens, file: String) { pendingName = file; state(id, t) }
    private var pendingName: String? = null

    // ------------------------------------------------------------------ v1.0.1 themes
    @Test fun v101TrainHomeBarbie() = stateNamed("01-train-home", BARBIE, "v101-train-home-barbie")
    @Test fun v101TrainHomeCitrus() = stateNamed("01-train-home", Presets.Citrus, "v101-train-home-citrus")
    @Test fun v101LiveBarbie() = stateNamed("02-live-top", BARBIE, "v101-live-workout-barbie")
    @Test fun v101LiveCitrus() = stateNamed("02-live-top", Presets.Citrus, "v101-live-workout-citrus")
    @Test fun v101HistoryBarbie() = stateNamed("13-history", BARBIE, "v101-history-barbie")
    @Test fun v101HistoryCitrus() = stateNamed("13-history", Presets.Citrus, "v101-history-citrus")
}
