package com.deb.pulse.train

import androidx.health.connect.client.records.ExerciseSessionRecord as R
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** v1.3 leftovers: outdoor Walk activity (+ pace) and "no 0 kg volume" for timed / lift-free sessions. */
class WalkAndTimedTest {
    private val lib: List<Exercise> by lazy {
        val a = JSONArray(File("src/main/assets/exercises.json").readText())
        (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            Exercise(o.getString("id"), o.getString("name"), o.getString("primary"),
                o.getJSONArray("secondary").let { s -> (0 until s.length()).map { s.getString(it) } }, o.getString("equipment"), ExerciseType.valueOf(o.getString("type")))
        } }
    }
    private fun ex(id: String) = lib.first { it.id == id }
    private val typeOf: (String) -> ExerciseType = { id -> lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS }

    // ------------------------------------------------------------------------------------------------ Walk

    @Test fun walkIsADistanceActivityWithItsOwnHealthConnectType() {
        val e = ex(Activities.WALK)
        assertEquals("Walk", e.name)
        assertEquals(ExerciseType.DISTANCE, e.type)
        assertEquals("Cardio", e.primary)
        val a = Activities.byId[Activities.WALK]!!
        assertEquals(R.EXERCISE_TYPE_WALKING, a.hcType)
        assertTrue(a.onFoot)
        assertTrue(Moves.isExplicit(Activities.WALK))
        assertTrue(ActivityLog.loggable(e))
        assertTrue(ActivityLog.usesDistance(e.type)) // Log activity asks for distance
        assertEquals(R.EXERCISE_TYPE_WALKING, Activities.hcTypeFor(listOf(Activities.WALK)))
        assertEquals("Walk", Activities.sessionTitle(null, Activities.hcTypeFor(listOf(Activities.WALK))))
    }

    @Test fun walkSitsInCardioAndMobilityNotSports() {
        assertTrue(Activities.WALK in ActivityCategory.ids(ActivityCategory.CARDIO)!!)
        assertTrue(Activities.WALK in ActivityCategory.ids(ActivityCategory.MOBILITY)!!)
        assertFalse(Activities.WALK in ActivityCategory.ids(ActivityCategory.SPORTS)!!)
        // indoor walks keep their own entries
        assertTrue("treadmill_walk_machine" in ActivityCategory.ids(ActivityCategory.CARDIO)!!)
    }

    @Test fun walkTitlesMatchButIndoorWalksDont() {
        assertEquals(Activities.WALK, Activities.match("Walk")?.id)
        assertEquals(Activities.WALK, Activities.match("Evening walk")?.id)
        assertEquals(Activities.WALK, Activities.match("WALKING")?.id)
        assertNull(Activities.match("Treadmill walk"))
        assertNull(Activities.match("Incline walking"))
        assertEquals("hiking", Activities.match("Hiking")?.id)
        assertNull(Activities.match("Running"))
        // the cloud's "WALKING" keeps its stored display name ("Walking")
        assertNull(Activities.cloudTypeName("WALKING"))
    }

    @Test fun healthConnectWalkIsAWalkInHistory() {
        val t = 1_761_900_000_000L
        val s = ImportedSession(Imported.keyOf(t), Activities.sessionTitle(null, R.EXERCISE_TYPE_WALKING), t, t + 40 * 60_000, "Fitbit", hcType = R.EXERCISE_TYPE_WALKING)
        val out = Imported.merge(listOf(listOf(s)), emptyList(), emptyList())
        assertEquals(Activities.WALK, out.single().sportId)
        assertEquals("Walk", out.single().title)
        assertEquals(R.EXERCISE_TYPE_WALKING, Imported.hcTypeOf(out.single()))
    }

    @Test fun watchWalkBodyLoadIsUnchangedByTheNewActivity() {
        val t0 = Instant.parse("2026-10-27T12:00:00Z")
        val walk = ExternalSession("Walk", t0, t0.plusSeconds(3600))
        // no heart rate: still the pre-v1.3 0.45 default, not Walk's MET
        assertEquals(60 * 0.45 * 40, BodyLoad.externalLoad(walk, 60.0, 190.0), 1e-6)
        // same regions as the old on-foot substring rule
        assertEquals(BodyLoad.externalRegions("Brisk run"), BodyLoad.externalRegions("Walk"))
    }

    @Test fun loggedWalkLoadsTheLegsOnTheOnFootScale() {
        val zone = ZoneId.of("Asia/Kolkata"); val today = LocalDate.of(2026, 10, 27)
        val start = today.atTime(7, 0).atZone(zone).toInstant().toEpochMilli()
        val w = ActivityLog.build(Activities.WALK, "Walk", start, start + 3_600_000, 5.0, "", 70.0, start + 3_600_000)!!
        val s = BodyLoad.scan(listOf(w), { id -> lib.firstOrNull { it.id == id } }, typeOf, { id -> ex(id).name }, 70.0, today, zone, useSteps = false)
        val hour = 60 * (2.5 / 11.0) * 40
        assertEquals(hour, s.loads[Region.QUADS]!!.daily30.last(), 1e-6)
        assertEquals(hour * 0.6, s.loads[Region.GLUTES]!!.daily30.last(), 1e-6)
        assertEquals(0.0, s.loads[Region.CHEST]!!.daily30.last(), 1e-9)
        assertEquals(listOf("Walk"), s.loads[Region.QUADS]!!.topExercises.map { it.first })
        assertTrue(s.workouts)
    }

    // ------------------------------------------------------------------------------------------------ pace

    @Test fun paceFromTimeAndDistance() {
        val start = 1_761_900_000_000L
        val w = ActivityLog.build(Activities.WALK, "Walk", start, start + 50 * 60_000, 5.0, "", null, start)!!
        assertTrue(TimedWorkout.isTimed(w, typeOf))
        assertEquals(5.0, TimedWorkout.distanceKm(w)!!, 1e-9)
        assertEquals(600.0, TimedWorkout.paceSecPerKm(w)!!, 1e-9)
        assertEquals("10:00 /km", TimedWorkout.formatPace(600.0))
        assertEquals("10:05 /km", TimedWorkout.formatPace(605.4))
        assertEquals("5:30", TimedWorkout.paceClock(330.0))
        // no distance → no pace; typo-sized values → no pace
        assertNull(TimedWorkout.paceOf(listOf(LoggedSet(sec = 1800, done = true))))
        assertNull(TimedWorkout.paceOf(listOf(LoggedSet(sec = 60, km = 5.0, done = true))))       // 12 s/km
        assertNull(TimedWorkout.paceOf(listOf(LoggedSet(sec = 36_000, km = 1.0, done = true))))   // 10 h per km
        // several sets: total time / total km over the sets that have both
        assertEquals(400.0, TimedWorkout.paceOf(listOf(LoggedSet(sec = 1200, km = 3.0), LoggedSet(sec = 800, km = 2.0), LoggedSet(sec = 500)))!!, 1e-9)
    }

    // ------------------------------------------------------------------------------------------------ no "0 kg"

    @Test fun volumeOnlyWhereThereIsALift() {
        val t = 1_761_900_000_000L
        fun w(vararg ex: WorkoutExercise) = Workout("w", "Workout", startedAt = t, endedAt = t + 3_600_000, exercises = ex.toList())
        val tennis = w(WorkoutExercise("a", "tennis", listOf(LoggedSet(sec = 3600, done = true))))
        val walk = w(WorkoutExercise("b", Activities.WALK, listOf(LoggedSet(sec = 1800, km = 2.5, done = true))))
        val bench = w(WorkoutExercise("c", "bench_press_barbell", listOf(LoggedSet(kg = 60.0, reps = 8, done = true))))
        val benchNothingDone = w(WorkoutExercise("d", "bench_press_barbell", listOf(LoggedSet(kg = 60.0, reps = 8, done = false))))
        assertFalse(TimedWorkout.showsVolume(tennis, typeOf))
        assertFalse(TimedWorkout.showsVolume(walk, typeOf))
        assertTrue(TimedWorkout.showsVolume(bench, typeOf))
        assertFalse(TimedWorkout.showsVolume(benchNothingDone, typeOf)) // 0 kg is never shown
        assertFalse(TimedWorkout.showsVolume(w(), typeOf))
        // a strength session with a cardio finisher still shows its lifting volume
        val mixed = w(bench.exercises.single(), walk.exercises.single())
        assertFalse(TimedWorkout.isTimed(mixed, typeOf))
        assertTrue(TimedWorkout.showsVolume(mixed, typeOf))
    }
}
