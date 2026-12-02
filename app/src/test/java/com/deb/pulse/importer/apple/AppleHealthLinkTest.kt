package com.deb.pulse.importer.apple

import androidx.health.connect.client.records.ExerciseSessionRecord as R
import com.deb.pulse.log.Catalogue
import com.deb.pulse.log.LogHistory
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.Weight
import com.deb.pulse.score.Timed
import com.deb.pulse.train.Activities
import com.deb.pulse.train.Imported
import com.deb.pulse.train.ImportedSession
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutExercise
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** v1.3: Apple Health import → History sessions + Weight log entries, deduped against what is already there. */
class AppleHealthLinkTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val t0 = Instant.parse("2026-10-20T01:00:00Z") // 06:30 IST
    private val min = 60_000L
    private val now = Instant.parse("2026-10-31T12:00:00Z").toEpochMilli()

    private fun aw(startMin: Long, lenMin: Long, type: Int = R.EXERCISE_TYPE_WALKING, title: String = "Walk", km: Double? = 3.2) =
        ImportedWorkout(t0.plusSeconds(startMin * 60), t0.plusSeconds((startMin + lenMin) * 60), type, title, 150.0, km, "Deb's Apple Watch")

    private fun hc(startMin: Long, lenMin: Long, title: String = "Walk") = t0.toEpochMilli().let { b ->
        ImportedSession(Imported.keyOf(b + startMin * min), title, b + startMin * min, b + (startMin + lenMin) * min, "Fitbit")
    }

    // ------------------------------------------------------------------------------------------------ workouts

    @Test fun parsesTheStoredWorkouts() {
        val json = JSONObject().put("workouts", JSONArray()
            .put(JSONObject().put("key", "k1").put("start", t0.toEpochMilli()).put("end", t0.toEpochMilli() + 30 * min).put("type", R.EXERCISE_TYPE_WALKING)
                .put("title", "Walk").put("kcal", 120.5).put("km", 2.4).put("source", "Apple Watch"))
            .put(JSONObject().put("key", "k2").put("start", t0.toEpochMilli()).put("end", t0.toEpochMilli() + 60 * min).put("type", R.EXERCISE_TYPE_TENNIS)
                .put("title", "Tennis").put("kcal", JSONObject.NULL).put("km", JSONObject.NULL).put("source", "iPhone"))
            .put(JSONObject().put("key", "broken"))) // no start/end → skipped
            .toString()
        val ws = AppleHealthLink.parseWorkouts(json)
        assertEquals(2, ws.size)
        assertEquals(2.4, ws[0].distanceKm!!, 1e-9); assertEquals(120.5, ws[0].kcal!!, 1e-9)
        assertEquals(null, ws[1].distanceKm); assertEquals(null, ws[1].kcal)
        assertEquals(R.EXERCISE_TYPE_TENNIS, ws[1].hcType)
        assertTrue(AppleHealthLink.parseWorkouts("{}").isEmpty())
    }

    @Test fun workoutsBecomeHistorySessions() {
        val s = AppleHealthLink.sessions(listOf(aw(0, 40), aw(24 * 60, 60, R.EXERCISE_TYPE_TENNIS, "Tennis", null)))
        assertEquals(listOf("Tennis", "Walk"), s.map { it.title }) // newest first
        val walk = s[1]
        assertEquals("Apple Health", walk.source)
        assertEquals(Imported.keyOf(t0.toEpochMilli()), walk.key)
        assertEquals(3.2, walk.km!!, 1e-9)
        assertEquals(40 * min, walk.durationMs)
        // through the History merge: the walk gets the Walk sport, tennis its sport
        val merged = Imported.merge(listOf(emptyList(), emptyList(), s), emptyList(), emptyList())
        assertEquals(listOf("tennis", Activities.WALK), merged.map { it.sportId })
    }

    @Test fun dedupeAgainstOtherSourcesAndPulse() {
        val others = listOf(hc(1, 39))                          // same walk from the Android watch, 1 min later
        assertTrue(AppleHealthLink.sessions(listOf(aw(0, 40)), others).isEmpty())
        assertTrue(AppleHealthLink.sessions(listOf(aw(0, 40)), listOf(hc(-10, 40))).isEmpty()) // 75 % overlap, 10 min apart
        assertEquals(1, AppleHealthLink.sessions(listOf(aw(0, 40)), listOf(hc(35, 30))).size)  // 5 min overlap: a different session
        val b = t0.toEpochMilli()
        val pulse = Workout("w1", "Walk", startedAt = b + 3 * min, endedAt = b + 41 * min,
            exercises = listOf(WorkoutExercise("u", Activities.WALK, listOf(LoggedSet(sec = 38 * 60, km = 3.0, done = true)))))
        assertTrue(AppleHealthLink.sessions(listOf(aw(0, 40)), pulse = listOf(pulse)).isEmpty())
        assertEquals(1, AppleHealthLink.sessions(listOf(aw(0, 40)), pulse = listOf(pulse.copy(deleted = true))).size)
        // iPhone + Watch recorded the same walk: one row
        assertEquals(1, AppleHealthLink.sessions(listOf(aw(0, 40), aw(2, 36))).size)
        // zero-length entries are dropped
        assertTrue(AppleHealthLink.sessions(listOf(aw(0, 0))).isEmpty())
    }

    @Test fun hiddenAppleSessionStaysHidden() {
        val s = AppleHealthLink.sessions(listOf(aw(0, 40)))
        val edits = Imported.upsert(emptyList(), s.single(), now, hidden = true)
        assertTrue(Imported.merge(listOf(s), emptyList(), edits).isEmpty())
        assertEquals(1, Imported.merge(listOf(s), emptyList(), edits, includeHidden = true).size)
    }

    // ------------------------------------------------------------------------------------------------ weights

    @Test fun weightsBecomeAppleWeightLogEntries() {
        val series = listOf(Timed(t0, 72.36), Timed(t0.plusSeconds(86_400), 72.1), Timed(t0.plusSeconds(86_400), 72.1))
        val recs = AppleHealthLink.weightRecords(series, emptyList(), zone, now)
        assertEquals(2, recs.size) // same timestamp twice → once
        val r = recs.first()
        assertEquals(SourceType.IMPORTED_APPLE, r.sourceType)
        assertEquals("imp:apple:weight:${t0.toEpochMilli()}", r.id)
        assertEquals("Apple Health", r.sourceLabel)
        assertEquals(72.36, (r.payload as Weight).kg, 1e-9)
        assertEquals(19_800, r.zoneOffsetSec)
        assertFalse(r.needsHcWrite) // never written back to Health Connect
        assertTrue(com.deb.pulse.log.Validate.record(r, now).ok)
    }

    @Test fun weightsAlreadyInTheLogAreSkipped() {
        val manual = LogRecords.create(Weight(72.4), t0.toEpochMilli() + 60_000, now, zone)
        val hcCopy = LogRecords.imported(Weight(71.0), t0.toEpochMilli() + 86_400_000, null, 19_800, SourceType.IMPORTED_HC, "hc-1", "EufyLife", now)
        val deleted = LogRecords.create(Weight(70.0), t0.toEpochMilli() + 2 * 86_400_000, now, zone).softDelete(now)
        val series = listOf(
            Timed(t0, 72.4),                                   // manual entry 1 min later, same value → skip
            Timed(t0.plusSeconds(86_400), 71.02),              // HC copy within 0.05 kg → skip
            Timed(t0.plusSeconds(2 * 86_400), 70.0),           // only a deleted entry there → keep
            Timed(t0.plusSeconds(600), 72.4),                  // same value but 10 min away → keep
            Timed(t0.plusSeconds(3 * 86_400), 5.0),            // out of range → skip
            Timed(Instant.ofEpochMilli(now + 86_400_000), 72.0), // in the future → skip
        )
        val recs = AppleHealthLink.weightRecords(series, listOf(manual, hcCopy, deleted), zone, now)
        assertEquals(listOf(70.0, 72.4), recs.map { (it.payload as Weight).kg }.sorted())
        // a re-import is not "a duplicate of itself": earlier Apple rows don't block it (the store upserts them)
        assertEquals(recs.size, AppleHealthLink.weightRecords(series, listOf(manual, hcCopy, deleted) + recs, zone, now).size)
    }

    @Test fun appleIsAnImportSource() {
        assertTrue(SourceType.IMPORTED_APPLE.isImport)
        assertFalse(SourceType.IMPORTED_APPLE.isOwn)
        assertEquals(SourceType.IMPORTED_APPLE, SourceType.parse("IMPORTED_APPLE"))
        assertTrue(SourceType.IMPORTED_APPLE in Catalogue.WEIGHT.allowedSources)
        // the Weight history shows a manual reading and its Apple twin once ("also in Apple Health")
        val manual = LogRecords.create(Weight(72.4), t0.toEpochMilli(), now, zone)
        val apple = AppleHealthLink.weightRecords(listOf(Timed(t0.plusSeconds(30), 72.4)), emptyList(), zone, now).single()
        val h = LogHistory.collapse(listOf(manual, apple))
        assertEquals(1, h.size)
        assertEquals(listOf("Apple Health"), h.single().alsoIn)
    }
}
