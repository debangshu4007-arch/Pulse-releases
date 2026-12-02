package com.deb.pulse.train

import com.deb.pulse.gh.ActivityInfo
import com.deb.pulse.score.ActivityStrain
import com.deb.pulse.score.DayTimeline
import com.deb.pulse.train.data.ImportedCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import androidx.health.connect.client.records.ExerciseSessionRecord as R

/** v1.1: watch / Health Connect sessions in History (merge, dedupe, edits that survive re-sync), timed workouts, Log activity. */
class ImportedTest {
    private val t0 = 1_761_700_000_000L // a fixed instant
    private fun min(m: Int) = m * 60_000L
    private fun s(startMin: Int, endMin: Int, title: String = "Tennis", src: String = "Fitbit", type: Int? = R.EXERCISE_TYPE_TENNIS, client: String? = null,
                  strain: Double? = null, hr: Double? = null) =
        ImportedSession(Imported.keyOf(t0 + min(startMin)), title, t0 + min(startMin), t0 + min(endMin), src, type, avgHr = hr, strain = strain, clientId = client)

    @Test fun threeTennisSessionsShowAndDuplicatesMerge() {
        val hc = listOf(s(0, 60), s(120, 170), s(300, 345))
        // the cloud timeline has the same sessions a few seconds later, with strain + HR
        val tl = listOf(s(0, 60, strain = 11.2, hr = 141.0).copy(start = t0 + 20_000), s(300, 345, strain = 9.0))
        val out = Imported.merge(listOf(hc, tl), emptyList(), emptyList())
        assertEquals(3, out.size)
        assertEquals(t0 + min(300), out.first().start) // newest first
        val first = out.last()
        assertEquals(11.2, first.strain!!, 1e-9); assertEquals(141.0, first.avgHr!!, 1e-9)
        assertEquals("tennis", first.sportId)
    }

    @Test fun pulseOwnSessionsAreNotDuplicated() {
        val own = s(0, 45, client = "pulse-w_abc", src = "Pulse")
        val copied = s(100, 150, src = "Google Health") // Google Health re-exported Pulse's session
        val w = Workout("w_x", "Tennis", startedAt = t0 + min(100) + 30_000, endedAt = t0 + min(150) - 20_000, hcWritten = true)
        val out = Imported.merge(listOf(listOf(own, copied, s(400, 420))), listOf(w), emptyList())
        assertEquals(listOf(t0 + min(400)), out.map { it.start })
        assertTrue(Imported.isPulse("Fitbit", "pulse-123"))
        assertFalse(Imported.isPulse("Fitbit", "abc"))
    }

    @Test fun renameSportAndHideSurviveResync() {
        val a = s(0, 60, title = "Workout", type = R.EXERCISE_TYPE_OTHER_WORKOUT)
        var edits = Imported.upsert(emptyList(), a, 1, name = "Morning hit")
        var out = Imported.merge(listOf(listOf(a)), emptyList(), edits)
        assertEquals("Morning hit", out.single().title); assertTrue(out.single().edited)
        // re-sync: same session read again with a slightly different start → the edit still applies
        val again = a.copy(start = a.start + 50_000, key = Imported.keyOf(a.start + 70_000))
        out = Imported.merge(listOf(listOf(again)), emptyList(), edits)
        assertEquals("Morning hit", out.single().title)
        // change sport keeps a typed name
        edits = Imported.withSport(edits, out.single(), "badminton", 2)
        out = Imported.merge(listOf(listOf(again)), emptyList(), edits)
        assertEquals("Morning hit", out.single().title); assertEquals("badminton", out.single().sportId)
        assertEquals(R.EXERCISE_TYPE_BADMINTON, Imported.hcTypeOf(out.single()))
        // hide, then undo
        edits = Imported.upsert(edits, out.single(), 3, hidden = true)
        assertTrue(Imported.merge(listOf(listOf(again)), emptyList(), edits).isEmpty())
        assertEquals(1, Imported.merge(listOf(listOf(again)), emptyList(), edits, includeHidden = true).size)
        edits = Imported.upsert(edits, a, 4, hidden = false)
        assertEquals(1, Imported.merge(listOf(listOf(again)), emptyList(), edits).size)
        assertEquals(1, edits.size) // one edit per session
    }

    @Test fun sportChangeRenamesWhenTitleWasTheSportName() {
        val a = s(0, 60, title = "Tennis")
        val edits = Imported.withSport(emptyList(), a, "table_tennis", 1)
        val out = Imported.merge(listOf(listOf(a)), emptyList(), edits).single()
        assertEquals("Table Tennis", out.title); assertEquals("table_tennis", out.sportId)
    }

    @Test fun ownHeartRateFillsGaps() {
        val a = s(0, 60)
        val out = Imported.merge(listOf(listOf(a)), emptyList(), emptyList(), mapOf(a.key to SessionHr(8.5, 132.0, 170.0))).single()
        assertEquals(8.5, out.strain!!, 1e-9); assertEquals(170.0, out.maxHr!!, 1e-9)
    }

    @Test fun timelinesBecomeSessions() {
        val tl = DayTimeline(LocalDate.of(2026, 10, 29), activities = listOf(
            ActivityStrain(ActivityInfo("Tennis", Instant.ofEpochMilli(t0), Instant.ofEpochMilli(t0 + min(50)), source = "Fitbit"), 10.1, 140.0, 175.0),
            ActivityStrain(ActivityInfo("Tennis", Instant.ofEpochMilli(t0 + min(90)), Instant.ofEpochMilli(t0 + min(130)), source = "Pulse"), 7.0, null, null),
        ))
        val out = Imported.merge(listOf(Imported.fromTimelines(listOf(tl))), emptyList(), emptyList())
        assertEquals(1, out.size); assertEquals(175.0, out.single().maxHr!!, 1e-9)
    }

    @Test fun codecRoundTrip() {
        val st = ImportedCodec.State(listOf(SessionEdit("imp_1", "A", null, true, 5)), mapOf("imp_2" to SessionHr(null, 120.0, 150.0)),
            listOf(s(0, 30, client = "x"), s(40, 50, type = null)), 99)
        val back = ImportedCodec.decode(ImportedCodec.encode(st))
        assertEquals(st, back)
    }

    @Test fun timedWorkoutsHaveNoVolume() {
        val typeOf = { id: String -> if (id == "bench_press_barbell") ExerciseType.WEIGHT_REPS else ExerciseType.DURATION }
        val tennis = ActivityLog.build("tennis", "Tennis", t0, t0 + min(75), null, " good ", 70.0, t0)!!
        assertTrue(TimedWorkout.isTimed(tennis, typeOf))
        assertEquals(75 * 60, tennis.exercises.single().sets.single().sec)
        assertEquals("good", tennis.notes)
        assertTrue(tennis.exercises.single().sets.single().done)
        assertNull(TimedWorkout.distanceKm(tennis))
        val lift = Workout("w", "Push", startedAt = t0, exercises = listOf(WorkoutExercise("x", "bench_press_barbell")))
        assertFalse(TimedWorkout.isTimed(lift, typeOf))
        assertFalse(TimedWorkout.isTimed(Workout("e", "Workout", startedAt = t0), typeOf)) // empty = strength default
        val run = ActivityLog.build("running", "Running", t0, t0 + min(30), 5.2, "", null, t0)!!
        assertEquals(5.2, TimedWorkout.distanceKm(run)!!, 1e-9)
        assertNull(ActivityLog.build("tennis", "Tennis", t0, t0 + 30_000, null, "", null, t0)) // under a minute
        assertEquals(R.EXERCISE_TYPE_TENNIS, Activities.hcTypeFor(tennis.exercises.map { it.exerciseId }))
        val (st, en) = ActivityLog.spanFor(45, t0)
        assertEquals(min(45), en - st)
    }

    @Test fun recentAndCategories() {
        val typeOf = { _: String -> ExerciseType.DURATION }
        val ws = listOf(ActivityLog.build("cricket", "Cricket", t0, t0 + min(60), null, "", null, t0)!!,
            ActivityLog.build("tennis", "Tennis", t0 + min(200), t0 + min(260), null, "", null, t0)!!)
        assertEquals(listOf("tennis", "cricket"), ActivityLog.recent(ws, typeOf))
        assertTrue("tennis" in ActivityCategory.ids(ActivityCategory.SPORTS)!!)
        assertFalse("yoga" in ActivityCategory.ids(ActivityCategory.SPORTS)!!)
        assertNull(ActivityCategory.ids(null))
        assertNotNull(ActivityCategory.of("cardio"))
    }

    @Test fun layoutReorderHideAndRoundTrip() {
        var l = ActLayout()
        l = l.move(ActSection.RECENT, -1).toggle(ActSection.METRICS)
        assertEquals(listOf(ActSection.QUICK, ActSection.LIBRARY, ActSection.RECENT, ActSection.METRICS), l.order)
        assertEquals(listOf(ActSection.QUICK, ActSection.LIBRARY, ActSection.RECENT), l.visible)
        assertEquals(l, ActLayout.decode(l.encode()))
        assertEquals(ActLayout(), ActLayout.decode(null))
        assertEquals(ActSection.entries.size, ActLayout.decode("RECENT|").order.size) // missing sections are appended
        assertEquals(l, l.move(ActSection.QUICK, -1).let { if (it == l) l else it })
    }
}
