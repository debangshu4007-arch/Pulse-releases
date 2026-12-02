package com.deb.pulse.train

import androidx.health.connect.client.records.ExerciseSessionRecord as R
import com.deb.pulse.data.store.RawCodec
import com.deb.pulse.score.ExerciseRaw
import com.deb.pulse.ui.train.filterExercises
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** v1.0.1 sports & activities: catalog completeness, Health Connect mapping both ways, body-scan load, METs. */
class ActivitiesTest {
    private val lib: List<Exercise> by lazy {
        val a = JSONArray(File("src/main/assets/exercises.json").readText())
        (0 until a.length()).map { i -> a.getJSONObject(i).let { o ->
            Exercise(o.getString("id"), o.getString("name"), o.getString("primary"),
                o.getJSONArray("secondary").let { s -> (0 until s.length()).map { s.getString(it) } }, o.getString("equipment"), ExerciseType.valueOf(o.getString("type")))
        } }
    }
    private fun ex(id: String) = lib.first { it.id == id }

    @Test fun everyRequestedActivityIsInTheLibrary() {
        // Swimming, Jump Rope (skipping) and the Rowing Machine were already there; the rest are new in v1.0.1.
        val wanted = listOf("Tennis", "Cricket", "Badminton", "Table Tennis", "Squash", "Pickleball", "Football", "Basketball", "Volleyball",
            "Kabaddi", "Hockey", "Golf", "Swimming", "Hiking", "Yoga", "Pilates", "Boxing", "Martial Arts", "Dance", "Rock Climbing",
            "Rowing Machine (Machine)", "Jump Rope", "Skating", "Frisbee", "Surfing")
        val names = lib.map { it.name.lowercase() }.toSet()
        val missing = wanted.filter { it.lowercase() !in names }
        assertTrue("missing: $missing", missing.isEmpty())
        assertEquals("ids unique", lib.size, lib.map { it.id }.toSet().size)
    }

    @Test fun catalogMatchesTheLibrary() {
        Activities.all.forEach { a ->
            val e = lib.firstOrNull { it.id == a.id }
            assertNotNull("${a.id} not in exercises.json", e)
            assertEquals(a.name, e!!.name)
            assertTrue("${a.id} must be timed", e.type.usesTime && !e.type.usesReps)
            assertTrue("${a.id} has a hand-picked figure", Moves.isExplicit(a.id))
        }
        // Distance only where it makes sense.
        assertEquals(setOf("hiking", "skating", "walk"), Activities.all.filter { ex(it.id).type == ExerciseType.DISTANCE }.map { it.id }.toSet())
        // Every library entry filed under Sports has catalog metadata.
        val orphans = lib.filter { it.primary == Activities.SPORTS && !Activities.isActivity(it.id) }
        assertTrue("orphans: $orphans", orphans.isEmpty())
        assertEquals(Activities.all.size, Activities.byId.size)
    }

    @Test fun metsAndRegionsAreSane() {
        Activities.all.forEach { a ->
            assertTrue("${a.id} MET ${a.met}", a.met in 2.0..10.0)
            assertTrue(a.intensity in 0.15..1.0)
            assertTrue("${a.id} regions", a.regions.isNotEmpty() && a.regions.all { it.first.muscle && it.second > 0 && it.second <= 1.0 })
            assertTrue("${a.id} strongest region weight", a.regions.maxOf { it.second } in 0.6..1.0) // light activities stay below 1
            assertEquals("${a.id} duplicate region", a.regions.size, a.regions.map { it.first }.toSet().size)
        }
        assertTrue(Activities.byId["squash"]!!.met > Activities.byId["table_tennis"]!!.met)
        assertTrue(Activities.byId["yoga"]!!.met < Activities.byId["football"]!!.met)
    }

    @Test fun healthConnectTypeToTitle() {
        // Every catalog activity with its own Health Connect type reads back under its own name.
        Activities.all.filter { it.hcType != R.EXERCISE_TYPE_OTHER_WORKOUT }.forEach { a -> assertEquals(a.id, a.name, Activities.hcName(a.hcType)) }
        assertEquals("Tennis", Activities.sessionTitle(null, R.EXERCISE_TYPE_TENNIS))
        assertEquals("Cricket", Activities.sessionTitle("Workout", R.EXERCISE_TYPE_CRICKET))
        assertEquals("Football", Activities.sessionTitle("  ", R.EXERCISE_TYPE_SOCCER))
        assertEquals("Table Tennis", Activities.sessionTitle("", R.EXERCISE_TYPE_TABLE_TENNIS))
        assertEquals("Evening hit", Activities.sessionTitle("Evening hit", R.EXERCISE_TYPE_TENNIS)) // a real title wins
        assertEquals("Workout", Activities.sessionTitle(null, R.EXERCISE_TYPE_OTHER_WORKOUT))
        assertEquals("Workout", Activities.sessionTitle(null, 9999))
        // Stored sessions from before v1.0.1 ("Workout" + type) read back with the type's name.
        val raw = listOf(ExerciseRaw(Instant.ofEpochSecond(1_000), Instant.ofEpochSecond(4_600), "Workout", R.EXERCISE_TYPE_BADMINTON, "com.fitbit"))
        assertEquals("Badminton", RawCodec.decodeExercise(RawCodec.encodeExercise(raw)).single().title)
        // Google Health cloud type strings.
        assertEquals("Tennis", Activities.cloudTypeName("TENNIS"))
        assertEquals("Table Tennis", Activities.cloudTypeName("TABLE_TENNIS"))
        assertEquals("Football", Activities.cloudTypeName("SOCCER"))
        assertEquals("Frisbee", Activities.cloudTypeName("FRISBEE_DISC"))
        assertNull(Activities.cloudTypeName("WALKING")) // non-catalog types keep their existing name
        assertEquals("Martial Arts", Activities.cloudTypeName("MARTIAL_ARTS"))
        assertNull(Activities.cloudTypeName("SOMETHING_NEW"))
    }

    @Test fun workoutToHealthConnectType() {
        assertEquals(R.EXERCISE_TYPE_TENNIS, Activities.hcTypeFor(listOf("tennis")))
        assertEquals(R.EXERCISE_TYPE_SOCCER, Activities.hcTypeFor(listOf("football")))
        assertEquals(R.EXERCISE_TYPE_YOGA, Activities.hcTypeFor(listOf("yoga", "yoga")))
        assertEquals(R.EXERCISE_TYPE_RUNNING, Activities.hcTypeFor(listOf("running")))
        assertEquals(R.EXERCISE_TYPE_OTHER_WORKOUT, Activities.hcTypeFor(listOf("kabaddi"))) // no HC type; title names it
        assertEquals(R.EXERCISE_TYPE_STRENGTH_TRAINING, Activities.hcTypeFor(listOf("bench_press_barbell", "tennis")))
        assertEquals(R.EXERCISE_TYPE_STRENGTH_TRAINING, Activities.hcTypeFor(listOf("tennis", "football")))
        assertEquals(R.EXERCISE_TYPE_STRENGTH_TRAINING, Activities.hcTypeFor(emptyList()))
        // Round trip: what Pulse writes reads back under the same name.
        Activities.all.filter { it.hcType != R.EXERCISE_TYPE_OTHER_WORKOUT }.forEach { a ->
            assertEquals(a.name, Activities.sessionTitle(null, Activities.hcTypeFor(listOf(a.id))))
        }
    }

    @Test fun quickWorkoutTakesTheSportsName() {
        val w = Workout("w", "Workout", startedAt = 0, endedAt = 3_600_000, exercises = listOf(WorkoutExercise("u", "cricket", listOf(LoggedSet(sec = 3600, done = true)))))
        assertEquals("Cricket", Activities.autoName(w) { ex(it).name }.name)
        assertEquals("Sunday nets", Activities.autoName(w.copy(name = "Sunday nets")) { ex(it).name }.name)
        val mixed = w.copy(exercises = w.exercises + WorkoutExercise("v", "bench_press_barbell", listOf(LoggedSet(kg = 60.0, reps = 8, done = true))))
        assertEquals("Workout", Activities.autoName(mixed) { ex(it).name }.name)
    }

    @Test fun watchTitlesMatchTheRightActivity() {
        assertEquals("tennis", Activities.match("Morning tennis")?.id)
        assertEquals("table_tennis", Activities.match("Table tennis")?.id)
        assertEquals("table_tennis", Activities.match("Ping pong")?.id)
        assertEquals("football", Activities.match("Soccer")?.id)
        assertEquals("martial_arts", Activities.match("Kickboxing")?.id)
        assertEquals("rock_climbing", Activities.match("Rock climbing")?.id)
        assertEquals("hiking", Activities.match("Hiking")?.id)
        assertNull(Activities.match("Stair climbing"))
        assertNull(Activities.match("Running"))
        assertNull(Activities.match("Strength training"))
    }

    @Test fun bodyLoadForSportsAndActivities() {
        assertEquals(Activities.byId["tennis"]!!.regions, BodyLoad.externalRegions("Tennis"))
        assertEquals(Region.CORE, BodyLoad.externalRegions("Pilates").maxBy { it.second }.first)
        assertTrue(BodyLoad.externalRegions("Rock climbing").any { it.first == Region.FOREARMS })
        assertTrue(BodyLoad.externalRegions("Kabaddi").isNotEmpty())
        // No heart rate: the activity's MET sets the intensity (tennis 7.3 MET → 6.3 / 11).
        val t0 = Instant.parse("2026-10-27T12:00:00Z")
        val tennis = ExternalSession("Tennis", t0, t0.plusSeconds(3600))
        assertEquals(60 * (6.3 / 11.0) * 40, BodyLoad.externalLoad(tennis, 60.0, 190.0), 1e-6)
        assertEquals(60 * 0.15 * 40, BodyLoad.externalLoad(ExternalSession("Yoga", t0, t0.plusSeconds(3600)), 60.0, 190.0), 1e-6)
        assertEquals(60 * 0.45 * 40, BodyLoad.externalLoad(ExternalSession("Workout", t0, t0.plusSeconds(3600)), 60.0, 190.0), 1e-6)

        // A logged hour of tennis loads its regions by weight, on the watch-session scale.
        val zone = ZoneId.of("Asia/Kolkata"); val today = LocalDate.of(2026, 10, 27)
        val start = today.atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        val w = Workout("w1", "Tennis", startedAt = start, endedAt = start + 3_600_000,
            exercises = listOf(WorkoutExercise("u", "tennis", listOf(LoggedSet(sec = 3600, done = true)))))
        val s = BodyLoad.scan(listOf(w), { id -> lib.firstOrNull { it.id == id } }, { id -> ex(id).type }, { id -> ex(id).name }, 70.0, today, zone, useSteps = false)
        val hour = 60 * (6.3 / 11.0) * 40
        assertEquals(hour, s.loads[Region.SHOULDERS]!!.daily30.last(), 1e-6)
        assertEquals(hour * 0.8, s.loads[Region.QUADS]!!.daily30.last(), 1e-6)
        assertEquals(0.0, s.loads[Region.CHEST]!!.daily30.last(), 1e-9)
        assertEquals(listOf("Tennis"), s.loads[Region.SHOULDERS]!!.topExercises.map { it.first })
        // Distance-only hiking set (no time) falls back to bodyweight × km.
        assertEquals(70.0 * 8, BodyLoad.activitySetLoad(LoggedSet(km = 8.0, done = true), Activities.byId["hiking"]!!, 70.0), 1e-9)
        assertEquals(0.0, BodyLoad.activitySetLoad(LoggedSet(sec = 600), Activities.byId["hiking"]!!, 70.0), 1e-9) // not done
        // Custom exercise filed under Sports still lands somewhere.
        assertTrue(BodyLoad.regionsFor(Activities.SPORTS).isNotEmpty())
    }

    @Test fun pickerFindsSports() {
        val sports = filterExercises(lib, "", Activities.SPORTS, null).map { it.id }.toSet()
        assertTrue(Activities.all.all { it.id in sports })
        assertEquals("football", filterExercises(lib, "soccer", null, null).single().id)
        assertEquals("table_tennis", filterExercises(lib, "ping pong", null, null).single().id)
        assertTrue(filterExercises(lib, "skipping", null, null).any { it.id == "jump_rope" })
        assertTrue(filterExercises(lib, "tennis", null, null).map { it.id }.containsAll(listOf("tennis", "table_tennis")))
    }

    @Test fun customSportGetsAFigure() {
        assertEquals(Activities.byId["badminton"]!!.spec, Moves.specFor("c_1", "Club badminton", "None", Activities.SPORTS))
        assertEquals(Move.ARM_ARC, Moves.specFor("c_2", "Sepak takraw", "None", Activities.SPORTS).move)
    }
}
