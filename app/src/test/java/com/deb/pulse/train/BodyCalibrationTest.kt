package com.deb.pulse.train

import com.deb.pulse.data.DemoData
import com.deb.pulse.gh.ActivityInfo
import com.deb.pulse.score.ActivityStrain
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.DayTimeline
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** v0.8.2 Body scan: estimate while calibrating (< 7 data days), full model after, and never any sample data. */
class BodyCalibrationTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.now(zone)
    private val demoScores by lazy { ScoreEngine.computeAll(DemoData.generate(60, zone), UserProfile(), zone) }

    /** Real-shaped scores: only [stepsFor] decides which days have steps. */
    private fun scores(days: Int, stepsFor: (Int) -> Long?): List<DailyScore> =
        demoScores.takeLast(days).mapIndexed { i, s -> s.copy(date = today.minusDays((days - 1 - i).toLong()), steps = stepsFor(days - 1 - i)) }

    private fun scan(scores: List<DailyScore> = emptyList(), ext: List<ExternalSession> = emptyList(), window: Int = 7) =
        BodyLoad.scan(emptyList(), { null }, { ExerciseType.WEIGHT_REPS }, { it }, null, today, zone, ext, scores, 190.0, window)

    @Test fun nothingLoggedMeansNoDataNeverSampleValues() {
        val s = scan()
        assertTrue(s.calibration.none)
        assertNull(s.calibration.label)
        assertFalse(s.anyTraining); assertFalse(s.workouts)
        assertTrue(s.loads.values.all { it.status == LoadStatus.NONE && it.heat == 0f && it.daily30.all { v -> v == 0.0 } && it.topExercises.isEmpty() })
        assertTrue(s.organs.isEmpty())
        for (w in listOf(7, 30)) assertTrue(scan(window = w).loads.values.all { it.status == LoadStatus.NONE })
        assertEquals("No data for chest yet. Log a workout that trains it and it shows up here.", BodyLoad.coachLine(s.loads[Region.CHEST]!!))
    }

    @Test fun demoLeftoversAreDroppedWhenDemoIsOff() {
        val start = today.atTime(8, 10).atZone(zone).toInstant()
        fun act(name: String, src: String) = ActivityStrain(ActivityInfo(name, start, start.plusSeconds(1800), source = src), null, 110.0, null)
        val tl = listOf(DayTimeline(today, activities = listOf(act("Walk", "demo"), act("Strength training", "demo"), act("Strength", "com.deb.pulse"), act("Run", "com.google.android.apps.fitness"))))
        val real = BodyInputs.sessions(tl, demoMode = false)
        assertEquals(listOf("Run"), real.map { it.title })
        assertEquals(3, BodyInputs.sessions(tl, demoMode = true).size) // demo on: demo shows, Pulse's own still skipped
        // A demo score cache never feeds the body when demo is off.
        assertTrue(BodyInputs.scores(demoScores, setOf("demo"), demoMode = false).isEmpty())
        assertEquals(demoScores.size, BodyInputs.scores(demoScores, setOf("demo"), demoMode = true).size)
        assertEquals(demoScores.size, BodyInputs.scores(demoScores, setOf("com.google.android.apps.fitness"), demoMode = false).size)
        // With the demo walks filtered out, nothing lights up.
        assertTrue(scan(ext = BodyInputs.sessions(tl.map { it.copy(activities = it.activities.take(2)) }, false)).loads.values.all { it.status == LoadStatus.NONE })
    }

    @Test fun twoDaysOfStepsIsAnEstimateOnDayTwo() {
        val s = scan(scores(20) { d -> if (d <= 1) 8000L else null })
        assertEquals(2, s.calibration.dataDays)
        assertFalse(s.calibration.calibrated)
        assertEquals("Estimate · calibrating, day 2 of 7", s.calibration.label)
        val q = s.loads[Region.QUADS]!!
        assertTrue(q.calibrating); assertNull(q.ratio); assertTrue(q.estimated)
        assertEquals(LoadStatus.MODERATE, q.status) // 8,000 steps ≈ 400 kg-eq a day
        assertTrue(BodyLoad.callout(q).contains("EST."))
        assertEquals("Steps (watch)", q.topExercises.first().first)
        // Upper body has no signal → no data, not a guess.
        for (r in listOf(Region.CHEST, Region.BICEPS, Region.UPPER_BACK, Region.SHOULDERS)) assertEquals(LoadStatus.NONE, s.loads[r]!!.status)
        assertTrue(s.anyTraining); assertFalse(s.workouts)
    }

    @Test fun sevenDaysCalibratesAndSteadyStepsReadBalanced() {
        val s = scan(scores(30) { 8000L })
        assertTrue(s.calibration.calibrated)
        assertNull(s.calibration.label)
        val q = s.loads[Region.QUADS]!!
        assertFalse(q.calibrating)
        assertEquals(LoadStatus.BALANCED, q.status)
        assertEquals(1.0, q.ratio!!, 0.02)
        // Exactly 7 days: calibrated, and a short steady history isn't read as a spike (bias-corrected EWMA).
        val seven = scan(scores(30) { d -> if (d < 7) 8000L else null })
        assertEquals(7, seven.calibration.dataDays)
        assertEquals(LoadStatus.BALANCED, seven.loads[Region.QUADS]!!.status)
        // Six days is still calibrating.
        assertEquals("Estimate · calibrating, day 6 of 7", scan(scores(30) { d -> if (d < 6) 8000L else null }).calibration.label)
    }

    @Test fun aQuietMorningDoesNotReadAsUndertrained() {
        val s = scan(scores(30) { d -> if (d == 0) 600L else 8000L })
        assertEquals(LoadStatus.BALANCED, s.loads[Region.QUADS]!!.status)
        assertEquals(100.0, BodyLoad.ewmaFrom(listOf(100.0, 100.0, 100.0, 5.0), 7, 0), 1e-9)
        assertEquals(100.0, BodyLoad.ewmaFrom(listOf(0.0, 0.0, 100.0, 100.0, 100.0), 28, 2, partialLast = false), 1e-9)
        assertTrue(BodyLoad.ewmaFrom(listOf(100.0, 100.0, 300.0), 7, 0) > 100.0) // today can still raise it
    }

    @Test fun walkAndStepsOnTheSameDayAreNotDoubleCounted() {
        val start = today.atTime(9, 0).atZone(zone).toInstant()
        val walk = ExternalSession("Walk", start, start.plusSeconds(30 * 60)) // no HR: 30 × 0.45 × 40 = 540
        val s = scan(scores(3) { d -> if (d == 0) 6000L else null }, ext = listOf(walk))
        assertEquals(540.0, s.loads[Region.QUADS]!!.daily30.last(), 1e-6)
        assertEquals(1, s.calibration.dataDays)
        val stepsOnly = scan(scores(3) { d -> if (d == 0) 20000L else null }, ext = listOf(walk))
        assertEquals(1000.0, stepsOnly.loads[Region.QUADS]!!.daily30.last(), 1e-6)
        // A ride adds to the legs on top of the day's steps.
        val ride = ExternalSession("Cycling", start, start.plusSeconds(30 * 60))
        assertEquals(540.0 + 300.0, scan(scores(3) { d -> if (d == 0) 6000L else null }, ext = listOf(ride)).loads[Region.QUADS]!!.daily30.last(), 1e-6)
    }

    @Test fun organsWithoutABaselineSayLearningNotTypical() {
        val two = demoScores.takeLast(2)
        val o = BodyLoad.organs(two)
        assertEquals("LEARNING", o[Region.HEART]!!.status)
        assertTrue(o[Region.HEART]!!.estimated)
        assertEquals("LEARNING", o[Region.LUNGS]?.status ?: "LEARNING")
        assertTrue(o[Region.HEAD]!!.estimated)
        val full = BodyLoad.organs(demoScores.takeLast(40))
        assertFalse(full[Region.HEART]!!.estimated)
        assertFalse(full[Region.HEAD]!!.estimated)
        assertTrue(full[Region.HEART]!!.status != "LEARNING")
    }
}
