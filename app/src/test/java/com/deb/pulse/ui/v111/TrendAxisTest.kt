package com.deb.pulse.ui.v111

import com.deb.pulse.ui.train.TrendAxis
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** v1.1.1 (ui): Activities › Key metrics sparklines are labelled "7-day trend", first day … Today. */
class TrendAxisTest {
    private val today = LocalDate.of(2026, 10, 30) // a Friday

    @Test fun labelsFirstDayAndToday() {
        val days = (6 downTo 0).map { today.minusDays(it.toLong()) }
        assertEquals("Sat" to "Today", TrendAxis.labels(days, today).let { (a, b) -> a.take(3) to b })
        assertTrue(TrendAxis.endsToday(days, today))
        assertEquals("7-day trend", TrendAxis.TITLE)
    }

    @Test fun noValueTodayEndsOnThatDay() {
        val days = listOf(today.minusDays(5), today.minusDays(3), today.minusDays(1))
        assertEquals("Yest.", TrendAxis.labels(days, today).second)
        assertFalse(TrendAxis.endsToday(days, today))
    }

    @Test fun xFollowsTheCalendar() {
        val days = listOf(today.minusDays(6), today.minusDays(5), today)
        val xs = TrendAxis.xs(days)
        assertEquals(0f, xs[0], 1e-6f); assertEquals(1f / 6f, xs[1], 1e-6f); assertEquals(1f, xs[2], 1e-6f)
    }
}
