package com.deb.pulse.train

import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** v0.7 Body scan load math. */
class BodyLoadTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 10, 27)
    private val ex = mapOf(
        "squat" to Exercise("squat", "Back Squat", "Quads", listOf("Glutes", "Hamstrings"), "Barbell", ExerciseType.WEIGHT_REPS),
        "pullup" to Exercise("pullup", "Pull Up", "Lats", listOf("Biceps"), "Bodyweight", ExerciseType.BODYWEIGHT_REPS),
        "assist" to Exercise("assist", "Assisted Dip", "Chest", listOf("Triceps"), "Machine", ExerciseType.ASSISTED),
        "bench" to Exercise("bench", "Bench Press", "Chest", listOf("Triceps", "Shoulders"), "Barbell", ExerciseType.WEIGHT_REPS),
    )
    private fun typeOf(id: String) = ex[id]!!.type
    private fun w(daysAgo: Long, vararg sets: Pair<String, List<LoggedSet>>): Workout {
        val start = today.minusDays(daysAgo).atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        return Workout("w$daysAgo${sets.first().first}", "W", startedAt = start, endedAt = start + 3_600_000,
            exercises = sets.mapIndexed { i, (id, s) -> WorkoutExercise("u$i", id, s) })
    }
    private fun done(kg: Double?, reps: Int, kind: SetKind = SetKind.NORMAL) = LoggedSet(kind, kg, reps, done = true)

    private fun scan(ws: List<Workout>, window: Int = 7, ext: List<ExternalSession> = emptyList()) =
        BodyLoad.scan(ws, { ex[it] }, ::typeOf, { ex[it]!!.name }, 70.0, today, zone, ext, window = window)

    @Test fun setLoadByType() {
        assertEquals(500.0, BodyLoad.setLoad(done(100.0, 5), ExerciseType.WEIGHT_REPS, 70.0), 1e-9)
        assertEquals(0.0, BodyLoad.setLoad(done(100.0, 5, SetKind.WARMUP), ExerciseType.WEIGHT_REPS, 70.0), 1e-9) // warm-ups don't count
        assertEquals(0.0, BodyLoad.setLoad(LoggedSet(kg = 100.0, reps = 5), ExerciseType.WEIGHT_REPS, 70.0), 1e-9)  // not ticked
        assertEquals(10 * 80.0, BodyLoad.setLoad(done(10.0, 10), ExerciseType.BODYWEIGHT_REPS, 70.0), 1e-9)        // bodyweight + added kg
        assertEquals(8 * 50.0, BodyLoad.setLoad(done(20.0, 8), ExerciseType.ASSISTED, 70.0), 1e-9)                // bodyweight − assistance
        assertEquals(70.0 * 0.5 * 2, BodyLoad.setLoad(LoggedSet(sec = 120, done = true), ExerciseType.DURATION, 70.0), 1e-9)
    }

    @Test fun primaryCountsFullySecondaryHalf() {
        val s = scan(listOf(w(0, "squat" to listOf(done(100.0, 5)))))
        assertEquals(500.0, s.loads[Region.QUADS]!!.daily30.last(), 1e-9)
        assertEquals(250.0, s.loads[Region.GLUTES]!!.daily30.last(), 1e-9)
        assertEquals(250.0, s.loads[Region.HAMSTRINGS]!!.daily30.last(), 1e-9)
        assertEquals(0.0, s.loads[Region.CHEST]!!.daily30.sum(), 1e-9)
        assertEquals(0, s.loads[Region.QUADS]!!.daysSince)
        assertTrue(s.loads[Region.QUADS]!!.recovering)
        assertEquals(listOf("Back Squat"), s.loads[Region.QUADS]!!.topExercises.map { it.first })
        // A muscle listed as both primary and secondary isn't double-counted.
        val bench = scan(listOf(w(0, "bench" to listOf(done(60.0, 10)))))
        assertEquals(600.0, bench.loads[Region.CHEST]!!.daily30.last(), 1e-9)
        assertEquals(300.0, bench.loads[Region.TRICEPS]!!.daily30.last(), 1e-9)
    }

    @Test fun ewmaAndStatusThresholds() {
        assertEquals(0.0, BodyLoad.ewma(emptyList(), 7), 0.0)
        val steady = List(60) { 100.0 }
        assertEquals(100.0, BodyLoad.ewma(steady, 7), 0.5)
        assertEquals(100.0, BodyLoad.ewma(steady, 28), 3.0)
        assertEquals(null to LoadStatus.NONE, BodyLoad.status(0.0, 0.0))
        assertEquals(LoadStatus.UNDERTRAINED, BodyLoad.status(70.0, 100.0).second)
        assertEquals(LoadStatus.BALANCED, BodyLoad.status(100.0, 100.0).second)
        assertEquals(LoadStatus.HIGH, BodyLoad.status(140.0, 100.0).second)
        assertEquals(LoadStatus.OVERREACHED, BodyLoad.status(170.0, 100.0).second)
        assertEquals(1.7, BodyLoad.status(170.0, 100.0).first!!, 1e-9)
    }

    @Test fun steadyTrainingIsBalancedAndASpikeOverreaches() {
        val steady = (0L until 42L step 3).map { w(it, "squat" to listOf(done(100.0, 5), done(100.0, 5))) }
        val b = scan(steady).loads[Region.QUADS]!!
        assertTrue("${b.ratio}", b.status == LoadStatus.BALANCED || b.status == LoadStatus.HIGH)
        val spike = (0L until 42L step 7).map { w(it, "squat" to listOf(done(60.0, 5))) } + (0L..4L).map { w(it, "squat" to listOf(done(140.0, 5), done(140.0, 5), done(140.0, 5))) }
        assertEquals(LoadStatus.OVERREACHED, scan(spike).loads[Region.QUADS]!!.status)
        // Nothing for 3 weeks after a steady block → undertrained.
        val stopped = (21L until 42L step 2).map { w(it, "squat" to listOf(done(100.0, 5))) }
        val u = scan(stopped).loads[Region.QUADS]!!
        assertEquals(LoadStatus.UNDERTRAINED, u.status)
        assertEquals(21, u.daysSince)
        assertTrue(BodyLoad.coachLine(u).contains("21 days"))
    }

    @Test fun heavyLegMonthHeatsTheLegsNotTheArms() {
        val legs = (0L until 30L step 2).map { w(it, "squat" to listOf(done(120.0, 5), done(120.0, 5), done(120.0, 5))) } + listOf(w(10, "pullup" to listOf(done(null, 6))))
        val s30 = scan(legs, window = 30)
        assertTrue(s30.loads[Region.QUADS]!!.heat > 0.9f)
        assertTrue(s30.loads[Region.BICEPS]!!.heat < 0.2f)
        assertEquals(15, s30.loads[Region.QUADS]!!.sessions30)
        assertTrue(s30.anyTraining)
        assertTrue(BodyLoad.callout(s30.loads[Region.QUADS]!!).startsWith("QUADS · LOAD"))
        assertTrue(BodyLoad.callout(s30.loads[Region.QUADS]!!).contains("15 SESSIONS/30D"))
    }

    @Test fun watchSessionsMapByTypeWithLowerConfidence() {
        val start = today.atTime(7, 0).atZone(zone).toInstant()
        val run = ExternalSession("Morning run", start, start.plusSeconds(40 * 60), avgHr = 150.0)
        val s = scan(emptyList(), ext = listOf(run, ExternalSession("Strength training", start, start.plusSeconds(3600))))
        assertTrue(s.loads[Region.QUADS]!!.daily30.last() > 0)
        assertTrue(s.loads[Region.CALVES]!!.estimated)
        assertEquals(0.0, s.loads[Region.CHEST]!!.daily30.sum(), 0.0) // unknown / strength types aren't guessed
        assertTrue(BodyLoad.externalRegions("Rowing").any { it.first == Region.UPPER_BACK })
        assertTrue(BodyLoad.externalRegions("Indoor cycling").first().first == Region.QUADS)
        // Harder runs count more.
        assertTrue(BodyLoad.externalLoad(run, 60.0, 190.0) > BodyLoad.externalLoad(run.copy(avgHr = 100.0), 60.0, 190.0))
    }

    @Test fun emptyLogAndOrgans() {
        val s = scan(emptyList())
        assertFalse(s.anyTraining)
        assertTrue(s.loads.values.all { it.status == LoadStatus.NONE && it.heat == 0f })
        assertNull(s.loads[Region.QUADS]!!.daysSince)
        val scores = ScoreEngine.computeAll(DemoData.generate(40, zone), UserProfile(), zone)
        val o = BodyLoad.organs(scores)
        assertTrue(o.keys.containsAll(listOf(Region.HEAD, Region.HEART, Region.LUNGS)))
        assertTrue(o[Region.HEAD]!!.status.startsWith("RECOVERY "))
        assertTrue(BodyLoad.organs(emptyList()).isEmpty())
        val low = scores.map { it.copy(spo2 = 91.0) }
        assertEquals("CHECK SPO2", BodyLoad.organs(low)[Region.LUNGS]!!.status)
    }
}
