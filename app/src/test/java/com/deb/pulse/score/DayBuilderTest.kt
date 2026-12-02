package com.deb.pulse.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DayBuilderTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 10, 25)

    @Test fun buildsDayFromPartialPhaseData() {
        val p = PhaseData()
        val bed = today.minusDays(1).atTime(23, 0).atZone(zone).toInstant()
        val wake = today.atTime(7, 0).atZone(zone).toInstant()
        p.sleeps = listOf(SleepNight(bed, wake))
        // Raw HR overnight (yesterday evening + this morning), 1 sample / 10 s, lowest stretch 50 bpm.
        val samples = (0 until 8 * 360).map { i ->
            val t = bed.plusSeconds(i * 10L)
            HrSample(t, if (i in 1000..1200) 50.0 else 62.0)
        }
        p.hrRaw[today.minusDays(1)] = samples.filter { it.time.atZone(zone).toLocalDate() == today.minusDays(1) }
        p.hrRaw[today] = samples.filter { it.time.atZone(zone).toLocalDate() == today }
        p.hrDaily[today] = HrDaily(64.0, 48.0, 140.0); p.hrDailyDays += today
        val days = DayBuilder.build(today.minusDays(1), today, zone, p)
        assertEquals(2, days.size)
        val d = days.last()
        assertNotNull(d.sleep)
        assertEquals(50.0, d.restingHr!!, 0.01)
        assertTrue(d.restingHrEstimated)
        assertEquals(140.0, d.hrDayMax!!, 0.0)
        assertTrue(d.hrSamples.isNotEmpty())
        assertNull(d.hrvRmssd)
        // Done kinds per day
        assertEquals(setOf(Kind.SLEEP, Kind.HR_DAILY, Kind.HR), p.doneFor(today))
        assertEquals(setOf(Kind.SLEEP, Kind.HR), p.doneFor(today.minusDays(1)))
        assertTrue(p.anythingDone)
    }

    @Test fun recordedRhrWinsOverEstimate() {
        val p = PhaseData()
        p.rhr = listOf(Timed(today.atTime(8, 0).atZone(zone).toInstant(), 54.0))
        val d = DayBuilder.build(today, today, zone, p).single()
        assertEquals(54.0, d.restingHr!!, 0.0)
        assertTrue(!d.restingHrEstimated)
        assertTrue(!PhaseData().anythingDone)
    }

    @Test fun mergeKeepsDailyHrUntilItsReadFinishes() {
        val old = DailyInputs(today, hrDayMax = 150.0)
        val m = Incremental.mergeDay(old, DailyInputs(today, hrDayMax = null), setOf(Kind.SLEEP), hrDone = false)
        assertEquals(150.0, m.inputs.hrDayMax!!, 0.0)
        val m2 = Incremental.mergeDay(old, DailyInputs(today, hrDayMax = 160.0), setOf(Kind.HR_DAILY), hrDone = false)
        assertEquals(160.0, m2.inputs.hrDayMax!!, 0.0)
    }
}
