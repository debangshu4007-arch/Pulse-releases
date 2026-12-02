package com.deb.pulse.train

import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.3.2 Log activity timer estimates (Deb 1 Nov #7): MET calories, strain, heart-rate zone, honest labels. */
class ActivityLiveTest {
    private val min = 60_000L
    private val p = UserProfile(age = 28, sex = Sex.MALE) // max HR 188.4

    @Test fun caloriesAreMetTimesKgTimesHours() {
        // badminton 5.5 MET × 72 kg × 1 h = 396 kcal
        assertEquals(396.0, ActivityLive.kcal(5.5, 72.0, 60 * min), 0.01)
        assertEquals(198.0, ActivityLive.kcal(5.5, 72.0, 30 * min), 0.01)
        // no (or nonsense) bodyweight -> 70 kg
        assertEquals(385.0, ActivityLive.kcal(5.5, null, 60 * min), 0.01)
        assertEquals(385.0, ActivityLive.kcal(5.5, 3.0, 60 * min), 0.01)
        assertEquals(0.0, ActivityLive.kcal(5.5, 72.0, -5), 0.0)
    }

    @Test fun metComesFromTheCatalogThenLegacyThenType() {
        assertEquals(5.5, ActivityLive.metFor("badminton", ExerciseType.DURATION), 0.0)
        assertEquals(9.8, ActivityLive.metFor("running", ExerciseType.DISTANCE), 0.0)
        assertEquals(7.0, ActivityLive.metFor("custom_x", ExerciseType.DISTANCE), 0.0)
        assertEquals(5.0, ActivityLive.metFor("custom_y", ExerciseType.DURATION), 0.0)
    }

    @Test fun zonesUsePercentOfMaxHr() {
        val max = p.maxHr
        assertEquals(0, ActivityLive.zone(0.45 * max, max))
        assertEquals(1, ActivityLive.zone(0.55 * max, max))
        assertEquals(2, ActivityLive.zone(0.65 * max, max))
        assertEquals(3, ActivityLive.zone(0.75 * max, max))
        assertEquals(4, ActivityLive.zone(0.85 * max, max))
        assertEquals(5, ActivityLive.zone(0.95 * max, max))
        assertEquals("Zone 3 · aerobic", ActivityLive.zoneLabel(3))
    }

    @Test fun strainEstimateGrowsWithTimeAndEffortAndStaysOnTheScale() {
        val s30 = ActivityLive.strainFromMet(5.5, 30 * min, p)
        val s60 = ActivityLive.strainFromMet(5.5, 60 * min, p)
        val tennis60 = ActivityLive.strainFromMet(7.3, 60 * min, p)
        assertTrue(s30 > 0 && s60 > s30 && tennis60 > s60)
        assertTrue("an hour of badminton is a moderate day, not all-out: $s60", s60 in 6.0..12.0)
        assertTrue(ActivityLive.strainFromMet(12.0, 600 * min, p) <= 21.0)
        assertEquals(0.0, ActivityLive.strainFromMet(5.5, 0, p), 0.0)
    }

    @Test fun viewWithoutHeartRateIsAllEstimates() {
        val v = ActivityLive.view(5.5, null, p, startedAt = 0, now = 20 * min)
        assertNull(v.hr); assertTrue(v.kcalAssumedKg); assertFalse(v.strainMeasured)
        assertEquals(128, v.kcal) // 5.5 × 70 × 1/3 h = 128.3
        val note = ActivityLive.footnote("Badminton", 5.5, null, v)
        assertTrue(note, note.contains("estimate") && note.contains("70 kg") && note.contains("Profile"))
        assertTrue(note.contains("estimated from the activity"))
        assertFalse("device-neutral copy", ActivityLive.NO_HR.contains("Fitbit"))
        assertTrue(ActivityLive.NO_HR.contains("Health Connect"))
    }

    @Test fun viewWithHeartRateShowsLiveOrLatestAndMeasuredStrain() {
        val live = ActivityLive.view(5.5, 72.0, p, startedAt = 0, now = 40 * min, measuredStrain = 7.4, avg = 131.4, max = 162.0, lastBpm = 140.0, lastAt = 39 * min)
        assertEquals(140, live.hr!!.bpm); assertTrue(live.hr!!.live); assertEquals(3, live.hr!!.zone)
        assertTrue(live.strainMeasured); assertEquals(7.4, live.strain, 0.0); assertEquals(131, live.avgHr); assertFalse(live.kcalAssumedKg)
        assertTrue(ActivityLive.footnote("Badminton", 5.5, 72.0, live).contains("from your heart rate"))
        // a sample 12 min old is "latest", not live
        val old = ActivityLive.view(5.5, 72.0, p, startedAt = 0, now = 40 * min, lastBpm = 120.0, lastAt = 28 * min)
        assertFalse(old.hr!!.live); assertEquals(12, old.hr!!.ageMin); assertFalse(old.strainMeasured)
        // a sample from before the session started is ignored
        assertNull(ActivityLive.view(5.5, 72.0, p, startedAt = 10 * min, now = 40 * min, lastBpm = 120.0, lastAt = 5 * min).hr)
    }

    @Test fun previewIsLabelledAnEstimate() {
        val s = ActivityLive.preview(5.5, 72.0, 30 * min, p)
        assertTrue(s, s.startsWith("About 198 kcal") && s.endsWith("(estimate)."))
    }
}
