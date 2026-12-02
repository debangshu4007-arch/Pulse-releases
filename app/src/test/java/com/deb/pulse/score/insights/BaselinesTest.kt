package com.deb.pulse.score.insights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import kotlin.math.abs

class BaselinesTest {
    private val today = LocalDate.of(2026, 10, 28)
    /** Values for the [n] days before today (oldest first), then optionally today. */
    private fun days(vals: List<Double>, todayV: Double? = null): List<DayValue> =
        vals.mapIndexed { i, v -> DayValue(today.minusDays((vals.size - i).toLong()), v) } + listOfNotNull(todayV?.let { DayValue(today, it) })

    @Test fun medianMadPercentile() {
        assertEquals(3.0, Baselines.median(listOf(5.0, 1.0, 3.0)), 1e-9)
        assertEquals(2.5, Baselines.median(listOf(4.0, 1.0, 3.0, 2.0)), 1e-9)
        // |x - 3| = 2,1,0,1,2,7 -> median 1.5
        assertEquals(1.5, Baselines.mad(listOf(1.0, 2.0, 3.0, 4.0, 5.0, 10.0)), 1e-9)
        val xs = (1..11).map { it.toDouble() }
        assertEquals(2.0, Baselines.percentile(xs, 0.10), 1e-9)
        assertEquals(10.0, Baselines.percentile(xs, 0.90), 1e-9)
        assertEquals(1.5, Baselines.percentile(listOf(1.0, 2.0), 0.5), 1e-9)
    }

    @Test fun ewmaAndCv() {
        assertEquals(60.0, Baselines.ewma(List(5) { 60.0 })!!, 1e-9) // bias-corrected: no pull toward 0
        assertNull(Baselines.ewma(emptyList()))
        val e = Baselines.ewma(listOf(50.0, 50.0, 50.0, 70.0))!!
        assertTrue(e > 50.0 && e < 70.0)
        assertEquals(0.0, Baselines.cvPct(List(4) { 10.0 })!!, 1e-9)
        // mean 10, sd sqrt(((-2)^2+0+2^2)/2)=2 -> 20 %
        assertEquals(20.0, Baselines.cvPct(listOf(8.0, 10.0, 12.0))!!, 1e-9)
        assertNull(Baselines.cvPct(listOf(5.0)))
    }

    @Test fun calibratingProvisionalReady() {
        val six = Baselines.compute(InsightMetric.RHR, days(List(6) { 55.0 }, 56.0), today)
        assertEquals(BaselineStatus.CALIBRATING, six.status)
        assertEquals(6, six.days); assertNull(six.median); assertNull(six.z)
        assertEquals(56.0, six.today!!, 0.0) // today's value is reported, nothing invented
        assertTrue(Baselines.explain(six).contains("day 6 of 14"))
        val ten = Baselines.compute(InsightMetric.RHR, days(List(10) { 55.0 + it % 3 }, 56.0), today)
        assertEquals(BaselineStatus.PROVISIONAL, ten.status)
        assertNotNull(ten.median)
        val twenty = Baselines.compute(InsightMetric.RHR, days(List(20) { 55.0 + it % 3 }, 56.0), today)
        assertEquals(BaselineStatus.READY, twenty.status)
        assertEquals(14, twenty.calibrationDay)
    }

    @Test fun todayIsNeverInItsOwnBaselineAndOldDaysDrop() {
        val vals = List(40) { if (it < 10) 90.0 else 55.0 } // 40 days: the 10 oldest are outside the 30-day window
        val r = Baselines.compute(InsightMetric.RHR, days(vals, 70.0), today)
        assertEquals(30, r.days)
        assertEquals(55.0, r.median!!, 1e-9)
        assertEquals(55.0, r.high!!, 1e-9) // the 90s are gone
        assertTrue(r.z!! > 10)
    }

    @Test fun missingDaysAreSkippedNotFilled() {
        val sparse = (1..30 step 2).map { DayValue(today.minusDays(it.toLong()), 60.0) } // 15 of 30 days
        val r = Baselines.compute(InsightMetric.RHR, sparse, today)
        assertEquals(15, r.days)
        assertNull(r.today); assertNull(r.z); assertEquals(Verdict.NONE, r.verdict)
    }

    @Test fun constantSeriesUsesSpreadFloor() {
        val r = Baselines.compute(InsightMetric.RHR, days(List(20) { 55.0 }, 56.0), today)
        assertEquals(1.0, r.robustSd!!, 1e-9) // MAD 0 -> floor 1 bpm
        assertEquals(1.0, r.z!!, 1e-9)
        assertEquals(Verdict.WORSE, r.verdict) // higher RHR is worse
    }

    @Test fun robustToOneOutlier() {
        val base = List(20) { 55.0 + (it % 5 - 2) } // 53..57
        val withSpike = base.toMutableList().also { it[10] = 120.0 }
        val a = Baselines.compute(InsightMetric.RHR, days(base, 55.0), today)
        val b = Baselines.compute(InsightMetric.RHR, days(withSpike, 55.0), today)
        assertEquals(a.median!!, b.median!!, 0.6)
        assertEquals(a.robustSd!!, b.robustSd!!, 0.8)
    }

    @Test fun verdictDirections() {
        val vals = List(20) { 50.0 + (it % 5 - 2) * 2 } // 46..54, MAD 2 -> sd ~2.97
        assertEquals(Verdict.TYPICAL, Baselines.compute(InsightMetric.SLEEP_PERFORMANCE, days(vals, 51.0), today).verdict)
        assertEquals(Verdict.BETTER, Baselines.compute(InsightMetric.SLEEP_PERFORMANCE, days(vals, 60.0), today).verdict)
        assertEquals(Verdict.WORSE, Baselines.compute(InsightMetric.SLEEP_PERFORMANCE, days(vals, 40.0), today).verdict)
        assertEquals(Verdict.WORSE, Baselines.compute(InsightMetric.RHR, days(vals, 60.0), today).verdict)
        assertEquals(Verdict.BETTER, Baselines.compute(InsightMetric.RHR, days(vals, 40.0), today).verdict)
        assertEquals(Verdict.HIGHER, Baselines.compute(InsightMetric.RESP_RATE, days(vals, 60.0), today).verdict)
        assertEquals(Verdict.LOWER, Baselines.compute(InsightMetric.WEIGHT, days(vals, 40.0), today).verdict)
    }

    @Test fun hrvIsComparedInLogSpace() {
        val vals = List(20) { listOf(40.0, 50.0, 60.0, 50.0)[it % 4] }
        val r = Baselines.compute(InsightMetric.HRV, days(vals, 50.0), today)
        assertEquals(50.0, r.median!!, 1e-6)
        assertEquals(0.0, r.z!!, 1e-9)
        val up = Baselines.compute(InsightMetric.HRV, days(vals, 75.0), today)
        val down = Baselines.compute(InsightMetric.HRV, days(vals, 50.0 * 50.0 / 75.0), today)
        assertEquals(up.z!!, -down.z!!, 1e-9) // ×1.5 and ÷1.5 are symmetric in log space
        assertTrue(r.robustSd!! > 0)
    }

    @Test fun cumulativeTodayInProgressHasNoVerdict() {
        val vals = List(20) { 8000.0 + it * 10 }
        val r = Baselines.compute(InsightMetric.STEPS, days(vals, 1200.0), today, todayInProgress = true)
        assertEquals(Verdict.IN_PROGRESS, r.verdict)
        assertNull(r.z)
        assertEquals(1200.0, r.today!!, 0.0)
        val done = Baselines.compute(InsightMetric.STEPS, days(vals, 1200.0), today, todayInProgress = false)
        assertEquals(Verdict.WORSE, done.verdict)
        val txt = Baselines.explain(r, { "%.0f".format(it) }, { "%.0f steps".format(it) })
        assertTrue(txt, txt.matches(Regex("Day in progress\\. Your usual full day is \\d+–\\d+ steps\\.")))
    }

    @Test fun cumulativeUsesOnlyFullDaysAndIgnoresZeros() {
        val vals = List(20) { if (it % 2 == 0) 9000.0 else 1500.0 }
        val dv = days(vals)
        val full = dv.filter { it.value > 5000 }.map { it.date }.toSet()
        val r = Baselines.compute(InsightMetric.STEPS, dv, today, fullDays = full)
        assertEquals(10, r.days)
        assertEquals(9000.0, r.median!!, 1e-9)
        val zeros = Baselines.compute(InsightMetric.STEPS, days(List(20) { if (it < 10) 0.0 else 7000.0 }), today)
        assertEquals(10, zeros.days) // 0 steps = not worn, not a real reading
    }

    @Test fun trendSevenVsThirty() {
        val vals = List(30) { if (it >= 24) 62.0 else 55.0 + (it % 3 - 1) } // last 6 days + today elevated
        val r = Baselines.compute(InsightMetric.RHR, days(vals, 62.0), today)
        assertEquals(Trend.UP, r.trend)
        assertEquals(62.0, r.recent7!!, 1e-9)
        assertTrue(r.trendDelta!! > 5)
        assertTrue(r.sustained)
        assertEquals(7, r.streak); assertEquals(1, r.streakSide)
        val flat = Baselines.compute(InsightMetric.RHR, days(List(30) { 55.0 + (it % 3 - 1) }, 55.0), today)
        assertEquals(Trend.FLAT, flat.trend)
        assertFalse(flat.sustained)
        assertTrue(Baselines.explain(r).contains("days running"))
        assertTrue(Baselines.explain(r, { "%.0f".format(it) }, { "%.0f bpm".format(it) }).contains("(median 55 bpm, 30 days)"))
    }

    @Test fun trendNeedsFourRecentValues() {
        val vals = (8..30).map { DayValue(today.minusDays(it.toLong()), 55.0) } + DayValue(today.minusDays(2), 60.0)
        val r = Baselines.compute(InsightMetric.RHR, vals, today)
        assertNull(r.trend); assertNull(r.recent7)
    }

    @Test fun streakBreaksOnSideChangeOrGap() {
        val vals = List(20) { 55.0 }.toMutableList().also { it[19] = 50.0 /* yesterday low */ }
        val r = Baselines.compute(InsightMetric.RHR, days(vals, 60.0), today) // today high
        assertEquals(1, r.streak)
        val gap = days(List(20) { 55.0 }).filter { it.date != today.minusDays(1) } + DayValue(today, 60.0) + DayValue(today.minusDays(2), 60.0)
        assertEquals(1, Baselines.compute(InsightMetric.RHR, gap, today).streak)
    }

    @Test fun weightUsesNinetyDaysAndLastReadingOfTheDay() {
        val readings = (0 until 12).map { today.minusDays(5L + it * 6) to 70.0 + it * 0.1 } +
            listOf(today to 71.0, today to 72.0)
        val s = Baselines.weightSeries(readings)
        assertEquals(72.0, s.last { it.date == today }.value, 0.0)
        val r = Baselines.compute(InsightMetric.WEIGHT, s, today)
        assertEquals(12, r.days) // spread over ~70 days, all inside the 90-day window
        assertEquals(BaselineStatus.PROVISIONAL, r.status)
        assertEquals(72.0, r.today!!, 0.0)
    }

    @Test fun nonFiniteIgnored() {
        val r = Baselines.compute(InsightMetric.RHR, days(List(10) { 55.0 } + listOf(Double.NaN)), today)
        assertEquals(10, r.days)
    }
}
