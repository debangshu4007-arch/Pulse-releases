package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.BodyLoad
import com.deb.pulse.train.BodyScan
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutExercise
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.ui.P
import com.deb.pulse.ui.screens.BodyScanCard
import com.deb.pulse.ui.screens.BodyScanScreen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

/**
 * v0.8.2 Body scan states (baked figure; live GL can't run on the JVM): no data at all, calibrating day 2 of 7
 * (two days of steps, no workouts), calibrated (six weeks of workouts + steps). -Ppulse.renderOut=design/screens-v0.8.2
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h1900dp-xhdpi")
class V082BodyRender : RenderBase() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val lib by lazy { BundledLibrary.load(app) }
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private fun exOf(id: String) = lib.firstOrNull { it.id == id }
    private val demoScores by lazy { ScoreEngine.computeAll(DemoData.generate(120, zone), UserProfile(), zone).takeLast(90) }

    private fun s(kg: Double?, reps: Int) = LoggedSet(SetKind.NORMAL, kg, reps, done = true)
    private fun w(id: String, daysAgo: Long, vararg ex: Pair<String, List<LoggedSet>>): Workout {
        val start = today.minusDays(daysAgo).atTime(18, 30).atZone(zone).toInstant().toEpochMilli()
        return Workout(id, "W", startedAt = start, endedAt = start + 3_900_000, exercises = ex.mapIndexed { i, (e, sets) -> WorkoutExercise("u$i", e, sets) })
    }
    private val typical by lazy {
        (0 until 42 step 2).mapIndexed { i, d ->
            when (i % 3) {
                0 -> w("p$d", d + 1L, "bench_press_barbell" to List(3) { s(80.0, 8) }, "overhead_press_barbell" to List(3) { s(45.0, 8) })
                1 -> w("u$d", d + 1L, "pull_up" to List(3) { s(null, 9) }, "bent_over_row_barbell" to List(3) { s(70.0, 10) }, "bicep_curl_dumbbell" to List(3) { s(14.0, 12) })
                else -> w("l$d", d + 1L, "back_squat_barbell" to List(4) { s(100.0, 5) }, "romanian_deadlift_barbell" to List(3) { s(80.0, 8) })
            }
        }
    }

    private fun scans(ws: List<Workout>, scores: List<DailyScore>): Map<Int, BodyScan> = listOf(7, 30).associateWith { win ->
        BodyLoad.scan(ws, ::exOf, ::typeOf, ::nameOf, 72.0, today, zone, emptyList(), scores, UserProfile().maxHr, win)
    }
    /** Two days of real-looking data (steps + sleep + heart) for a new user. */
    private val day2 by lazy { demoScores.takeLast(2).mapIndexed { i, sc -> sc.copy(steps = if (i == 0) 9400L else 4200L) } }
    private val states by lazy {
        listOf("none" to scans(emptyList(), emptyList()), "day2" to scans(emptyList(), day2), "calibrated" to scans(typical, demoScores))
    }

    private fun page(key: String) {
        val sc = states.first { it.first == key }.second
        show { BodyScanScreen(sc, {}, {}, { BodyLoad.coachLine(it) }, {}, forceBaked = true) }
        shot("70-body-$key", 1900)
    }
    @Test fun pageNone() = page("none")
    @Test fun pageDay2() = page("day2")
    @Test fun pageCalibrated() = page("calibrated")

    @Config(qualifiers = "w393dp-h1100dp-xhdpi")
    @Test fun cards() {
        show {
            Column(Modifier.fillMaxSize().background(P.Bg).statusBarsPadding().padding(14.dp)) {
                states.forEach { (_, sc) -> BodyScanCard(sc.getValue(7), forceBaked = true) {}; Spacer(Modifier.height(14.dp)) }
            }
        }
        shot("71-body-cards", 2000)
    }
}
