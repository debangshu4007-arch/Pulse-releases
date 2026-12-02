package com.deb.pulse.score.insights

import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.Stage
import com.deb.pulse.score.StageSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class RegularityTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 10, 28) // a Wednesday

    /** A night waking on [wake] that went to bed at [bedH]:[bedM] the evening before (or after midnight when bedH < 12). */
    private fun night(wake: LocalDate, bedH: Int, bedM: Int, wakeH: Int, wakeM: Int, awake: List<Pair<Int, Int>> = emptyList()): NightTiming {
        val bedDay = if (bedH >= 12) wake.minusDays(1) else wake
        val s = bedDay.atTime(bedH, bedM).atZone(zone).toInstant()
        val e = wake.atTime(wakeH, wakeM).atZone(zone).toInstant()
        val st = awake.map { (h, m) -> val a = wake.atTime(h, m).atZone(zone).toInstant(); StageSpan(a, a.plusSeconds(1800), Stage.AWAKE) }
        return NightTiming(wake, SleepNight(s, e, st))
    }
    private fun nights(n: Int, f: (Int, LocalDate) -> NightTiming) = (0 until n).map { i -> today.minusDays((n - 1 - i).toLong()).let { f(i, it) } }

    @Test fun identicalNightsScore100() {
        val r = Regularity.compute(nights(14) { _, d -> night(d, 23, 0, 7, 0) }, today, zone)
        assertEquals(RegularityStatus.READY, r.status)
        assertEquals(13, r.pairs)
        assertEquals(100.0, r.sri!!, 1e-9)
        assertEquals(100, r.score)
        assertEquals(0.0, r.bedSdMin!!, 1e-6); assertEquals(0.0, r.wakeSdMin!!, 1e-6)
        assertEquals(23 * 60.0, r.bedMeanClock!!, 1e-6); assertEquals(7 * 60.0, r.wakeMeanClock!!, 1e-6)
        assertEquals(0.0, r.socialJetlagMin!!, 1e-6)
        assertEquals("Very regular", r.band)
    }

    @Test fun alternatingFourHourShiftHandComputed() {
        // 22:00-06:00 vs 02:00-10:00: they differ for 22-02 and 06-10 = 480 of 1440 minutes -> agreement 2/3, SRI 33.3
        val r = Regularity.compute(nights(14) { i, d -> if (i % 2 == 0) night(d, 22, 0, 6, 0) else night(d, 2, 0, 10, 0) }, today, zone)
        assertEquals(2.0 / 3, r.agreement!!, 1e-9)
        assertEquals(100.0 / 3, r.sri!!, 1e-9)
        assertEquals(33, r.score)
        assertEquals("Irregular", r.band)
        // bed 22:00 / 02:00 -> circular mean 00:00, every deviation 120 min -> sample SD sqrt(14*120^2/13)
        assertEquals(0.0, r.bedMeanClock!!.let { if (it > 720) it - 1440 else it }, 1e-6)
        assertEquals(kotlin.math.sqrt(14 * 14400.0 / 13), r.bedSdMin!!, 1e-6)
    }

    @Test fun sriBelowZeroIsClampedForTheScore() {
        // Fully opposite states on alternate days -> agreement 0 -> SRI -100, score 0. Day A sleeps 12:00-24:00, day B 00:00-12:00.
        val a = { d: LocalDate -> NightTiming(d, SleepNight(d.minusDays(1).atTime(12, 0).atZone(zone).toInstant(), d.atTime(0, 0).atZone(zone).toInstant())) }
        val b = { d: LocalDate -> NightTiming(d, SleepNight(d.atTime(0, 0).atZone(zone).toInstant(), d.atTime(12, 0).atZone(zone).toInstant())) }
        val r = Regularity.compute(nights(10) { i, d -> if (i % 2 == 0) a(d) else b(d) }, today, zone)
        assertEquals(-100.0, r.sri!!, 1e-9)
        assertEquals(0, r.score)
    }

    @Test fun awakeStagesCount() {
        val plain = Regularity.compute(nights(10) { _, d -> night(d, 23, 0, 7, 0) }, today, zone)
        val woke = Regularity.compute(nights(10) { i, d -> night(d, 23, 0, 7, 0, if (i % 2 == 0) listOf(3 to 0) else emptyList()) }, today, zone)
        assertTrue(woke.usedStages)
        assertEquals(1 - 30.0 / 1440, woke.agreement!!, 1e-9) // each pair differs for the 30 awake minutes
        assertTrue(woke.sri!! < plain.sri!!)
    }

    @Test fun missingNightsBreakPairsAndCalibrate() {
        val alt = (0 until 14 step 2).map { night(today.minusDays(it.toLong()), 23, 0, 7, 0) } // 7 nights, no two consecutive
        val r = Regularity.compute(alt, today, zone)
        assertEquals(RegularityStatus.CALIBRATING, r.status)
        assertEquals(7, r.nights); assertEquals(0, r.pairs)
        assertNull(r.score); assertNull(r.sri)
        assertNotNull(r.bedSdMin) // timing spread is still real data and shown
        assertTrue(Regularity.explain(r).first().contains("0 of 5"))
        val few = Regularity.compute(nights(5) { _, d -> night(d, 23, 0, 7, 0) }, today, zone)
        assertEquals(RegularityStatus.CALIBRATING, few.status); assertEquals(4, few.pairs)
    }

    @Test fun noData() {
        val r = Regularity.compute(emptyList(), today, zone)
        assertEquals(RegularityStatus.NO_DATA, r.status)
        assertNull(r.score)
        val old = Regularity.compute(nights(10) { _, d -> night(d.minusDays(30), 23, 0, 7, 0) }, today, zone)
        assertEquals(RegularityStatus.NO_DATA, old.status) // outside the 14-day window
    }

    @Test fun midnightWrapCircularStats() {
        assertEquals(0.0, Regularity.circMean(listOf(23 * 60 + 30.0, 30.0)).let { if (it > 720) it - 1440 else it }, 1e-6)
        assertEquals(kotlin.math.sqrt(1800.0), Regularity.circSd(listOf(23 * 60 + 30.0, 30.0))!!, 1e-6)
        assertEquals(-60.0, Regularity.clockDiff(23 * 60.0, 0.0), 1e-9)
        assertEquals(60.0, Regularity.clockDiff(30.0, 23 * 60 + 30.0), 1e-9)
        assertNull(Regularity.circSd(listOf(5.0)))
    }

    @Test fun socialJetlagWeekendVsWeekday() {
        // Weekday wake days: 23:00-07:00 (mid 03:00). Sat/Sun wake days: 01:00-09:00 (mid 05:00) -> 120 min.
        val r = Regularity.compute(nights(14) { _, d ->
            if (d.dayOfWeek == java.time.DayOfWeek.SATURDAY || d.dayOfWeek == java.time.DayOfWeek.SUNDAY) night(d, 1, 0, 9, 0) else night(d, 23, 0, 7, 0)
        }, today, zone)
        assertEquals(4, r.weekendNights); assertEquals(10, r.weekdayNights)
        assertEquals(120.0, r.socialJetlagMin!!, 1e-6)
        assertTrue(r.score!! < 100)
        assertTrue(Regularity.explain(r).any { it.contains("Weekend vs weekday") && it.contains("2 h 00 min") })
    }

    @Test fun weekOverWeek() {
        val r = Regularity.compute(nights(14) { i, d -> if (i < 7) (if (i % 2 == 0) night(d, 22, 0, 6, 0) else night(d, 2, 0, 10, 0)) else night(d, 23, 0, 7, 0) }, today, zone)
        assertEquals(100.0, r.sriThisWeek!!, 1e-9)
        assertTrue(r.sriLastWeek!! < 50)
        assertTrue(Regularity.explain(r).any { it.startsWith("More regular") })
    }

    @Test fun oneNightPerWakeDayLongestWins() {
        val base = nights(10) { _, d -> night(d, 23, 0, 7, 0) }
        val nap = NightTiming(today, SleepNight(today.atTime(9, 0).atZone(zone).toInstant(), today.atTime(9, 40).atZone(zone).toInstant()))
        val r = Regularity.compute(base + nap, today, zone)
        assertEquals(10, r.nights)
        assertEquals(100, r.score)
    }

    @Test fun bandsFollowUkBiobankDistribution() {
        assertEquals("Very regular", Regularity.band(87)); assertEquals("Regular", Regularity.band(86))
        assertEquals("Regular", Regularity.band(81)); assertEquals("Variable", Regularity.band(80))
        assertEquals("Variable", Regularity.band(72)); assertEquals("Irregular", Regularity.band(71))
        assertEquals("Irregular", Regularity.band(0))
    }

    @Test fun text() {
        assertEquals("23:05", Regularity.clockText(23 * 60 + 5.0))
        assertEquals("00:00", Regularity.clockText(1440.0))
        assertEquals("45 min", Regularity.minText(45.0))
        assertEquals("1 h 05 min", Regularity.minText(65.0))
    }
}
