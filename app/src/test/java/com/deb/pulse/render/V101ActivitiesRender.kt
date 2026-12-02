package com.deb.pulse.render

import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.performTextInput
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutExercise
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.ui.train.ExercisePicker
import com.deb.pulse.ui.train.HistoryScreen
import com.deb.pulse.ui.train.WorkoutDetailScreen
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.train.Activities
import com.deb.pulse.ui.fx.ExerciseFigure
import com.deb.pulse.ui.fx.moveSpec
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v1.0.1 sports & activities renders (default Pulse theme) → -Ppulse.renderOut=design/screens-v1.0.1/activities:
 * the exercise picker on the Sports chip, the library searched for "tennis", History with a logged tennis session on
 * top, and that session's detail.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V101ActivitiesRender : RenderBase() {
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id

    private val tennis by lazy {
        val start = now - 26 * 3_600_000L
        Workout("t1", "Tennis", startedAt = start, endedAt = start + 75 * 60_000L, strain = 11.4, avgHr = 138.0, maxHr = 172.0, hcWritten = true,
            exercises = listOf(WorkoutExercise("a", "tennis", listOf(LoggedSet(sec = 75 * 60, done = true)))))
    }
    private val history by lazy {
        val day = 86_400_000L
        listOf(tennis) + (1..4).map { i ->
            val start = now - (i * 2 + 1) * day - 3_600_000
            if (i == 2) Workout("h$i", "Hiking", startedAt = start, endedAt = start + 150 * 60_000L, strain = 10.2, avgHr = 121.0, maxHr = 151.0, hcWritten = true,
                exercises = listOf(WorkoutExercise("a", "hiking", listOf(LoggedSet(sec = 150 * 60, km = 9.4, done = true)))))
            else Workout("w$i", "Push A", startedAt = start, endedAt = start + 3_900_000, strain = 9.0 + i % 4, avgHr = 128.0, maxHr = 171.0, hcWritten = true,
                exercises = listOf(
                    WorkoutExercise("a", "bench_press_barbell", List(3) { LoggedSet(SetKind.NORMAL, 75.0 + i, 8, done = true) }),
                    WorkoutExercise("b", "pull_up", List(3) { LoggedSet(SetKind.NORMAL, null, 9, done = true) })))
        }
    }

    @Test fun pickerSports() {
        show { ExercisePicker(lib, "Add exercises", multi = true, onBack = {}, onPick = {}, onCreate = { _, _, _, _, _, _ -> }) }
        rule.mainClock.advanceTimeBy(300)
        // The Sports chip is at the end of the scrolling muscle row (off-screen): swipe the row to reveal it, then click via
        // semantics (performScrollTo never settles under the manual test clock).
        rule.onAllNodes(hasScrollAction() and hasAnyDescendant(hasText("Sports"))).onLast().performTouchInput { swipeLeft(durationMillis = 120) }
        rule.mainClock.advanceTimeBy(1200)
        rule.onNodeWithText("Sports").performSemanticsAction(SemanticsActions.OnClick)
        shot("01-picker-sports", 1500)
    }

    @Test fun librarySearchTennis() {
        show { ExercisePicker(lib, "Exercises", multi = false, onBack = {}, onPick = null, onCreate = { _, _, _, _, _, _ -> }, onOpen = {}) }
        rule.mainClock.advanceTimeBy(300)
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("tennis")
        shot("02-library-search-tennis", 1500)
    }

    @Test fun historyWithTennis() {
        show { HistoryScreen(history, ::nameOf, ::typeOf, {}, {}) }
        shot("03-history-tennis", 1500)
    }

    @Test fun tennisDetail() {
        show { WorkoutDetailScreen(tennis, history, ::nameOf, ::typeOf, {}, {}, {}, {}, {}, {}) }
        shot("04-tennis-detail", 1500)
    }

    /** Every sport & activity figure (catalog order, 4 per row) at one frame: checks the poses/props read and fit. */
    @Test fun sportFigures() {
        val acts = Activities.all.mapNotNull { a -> lib.firstOrNull { it.id == a.id } }
        show {
            Column(Modifier.fillMaxSize().background(Color.Black).padding(6.dp)) {
                acts.chunked(4).forEach { row ->
                    Row {
                        row.forEach { e ->
                            Column(Modifier.size(95.dp, 126.dp)) {
                                Box(Modifier.size(95.dp, 104.dp)) { ExerciseFigure(e.moveSpec(), Modifier.fillMaxSize(), large = true, phaseOffset = 0f) }
                                Text(e.name, color = Color.Gray, fontSize = 10.sp, lineHeight = 14.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
        shot("05-sport-figures", 10)
        shot("06-sport-figures-b", 700)
    }
}
