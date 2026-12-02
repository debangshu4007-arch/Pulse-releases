package com.deb.pulse.coach

import com.deb.pulse.data.DemoData
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** v10b-today: design review #11 (coach bedtime must agree with Bed & wake; consistency needs 3 nights). */
class BedtimeTest {
    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")

    private fun demo(): List<DailyScore> = ScoreEngine.computeAll(DemoData.generate(40, zone), UserProfile(), zone).takeLast(30)

    /** The last [n] days get bed [bed] (previous evening) / wake [wake]; [need] min of need tonight. */
    private fun withNights(src: List<DailyScore>, bed: LocalTime, wake: LocalTime, need: Double, n: Int = 7, consistency: Double? = 0.0): List<DailyScore> =
        src.mapIndexed { i, d ->
            if (i < src.size - n) d.copy(sleep = d.sleep.copy(inBedMin = 0.0, bedtime = null, wake = null))
            else {
                val b = (if (bed.hour >= 12) d.date.minusDays(1) else d.date).atTime(bed).atZone(zone).toInstant()
                val w = d.date.atTime(wake).atZone(zone).toInstant()
                d.copy(sleep = d.sleep.copy(inBedMin = 360.0, bedtime = b, wake = w, needMin = need, consistency = consistency))
            }
        }

    private fun mins(c: String) = c.split(':').let { it[0].toInt() * 60 + it[1].toInt() }
    private fun fromNoon(c: String) = SleepTiming.fromNoon(mins(c))

    @Test fun deviceCaseNeverSays2015() {
        // device v0.9: Bed & wake showed 23:28 / 05:17, need 8.8 h; the old rule said 20:15.
        val s = withNights(demo(), LocalTime.of(23, 28), LocalTime.of(5, 17), 528.0)
        val bed = RuleCoach.bedtime(s, zone)
        assertNotEquals("20:15", bed)
        val usual = fromNoon("23:28")
        assertTrue("$bed within usual −60/+30", fromNoon(bed) in (usual - 60)..(usual + 30))
        assertTrue(RuleCoach.note(s, zone).today.contains(bed))
        assertFalse(RuleCoach.note(s, zone).today.contains("20:15"))
    }

    @Test fun anchorsOnMedianWakeNotLastNight() {
        val s = withNights(demo(), LocalTime.of(23, 0), LocalTime.of(7, 0), 480.0)
        val last = s.last().let { it.copy(sleep = it.sleep.copy(wake = it.date.atTime(3, 0).atZone(zone).toInstant())) }
        val s2 = s.dropLast(1) + last
        // median wake 07:00 − 8 h − 15 min = 22:45 (inside 22:00–23:30)
        assertEquals("22:45", RuleCoach.bedtime(s2, zone))
    }

    @Test fun clampedEvenWithExtremeNeed() {
        val s = withNights(demo(), LocalTime.of(0, 30), LocalTime.of(8, 30), 2000.0)
        val bed = RuleCoach.bedtime(s, zone)
        assertTrue(bed, fromNoon(bed) >= fromNoon("00:30") - 60)
        val s2 = withNights(demo(), LocalTime.of(22, 0), LocalTime.of(9, 0), 10.0)
        val bed2 = RuleCoach.bedtime(s2, zone)
        assertTrue(bed2, fromNoon(bed2) <= fromNoon("22:00") + 30)
    }

    @Test fun neverEarlierThanNowPlus30AndLateAdvice() {
        val s = withNights(demo(), LocalTime.of(23, 0), LocalTime.of(7, 0), 480.0)
        val evening = s.last().date.atTime(22, 40)
        val a = RuleCoach.bedtimeAdvice(s, zone, evening)
        assertNotNull(a.time); assertTrue(a.time!!, fromNoon(a.time!!) >= SleepTiming.nowFromNoon(evening) + 30)
        val late = RuleCoach.bedtimeAdvice(s, zone, s.last().date.atTime(23, 50))
        assertNull(late.time); assertTrue(late.late)
    }

    @Test fun noWakeFallsBackTo2230() {
        val s = demo().map { it.copy(sleep = it.sleep.copy(inBedMin = 0.0, wake = null, bedtime = null)) }
        assertEquals("22:30", RuleCoach.bedtime(s, zone))
    }

    @Test fun clockRoundTrip() {
        for (c in listOf("12:00", "23:59", "00:00", "05:17", "21:45")) assertEquals(c, SleepTiming.clockOf(fromNoon(c)))
    }

    @Test fun consistencyNeedsThreeNights() {
        val two = withNights(demo(), LocalTime.of(23, 0), LocalTime.of(7, 0), 480.0, n = 2, consistency = 0.0)
        assertNull(SleepTiming.consistencyShown(two))
        val three = withNights(demo(), LocalTime.of(23, 0), LocalTime.of(7, 0), 480.0, n = 3, consistency = 0.9)
        assertEquals(0.9, SleepTiming.consistencyShown(three)!!, 1e-9)
        assertTrue(CoachSummary.build(two, zone = zone, now = two.last().date).getJSONObject("sleep").isNull("consistency_pct"))
    }
}
