package com.deb.pulse.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class ReadPlanTest {
    private val today = LocalDate.of(2026, 10, 25)
    private fun week() = (6 downTo 0).map { today.minusDays(it.toLong()) }

    @Test fun priorityOrderSleepFirstThenRhrThenHr() {
        val p = ReadPlanner.plan(week(), today)
        val types = p.map { it.type }.distinct()
        assertEquals(
            listOf(DataType.SLEEP, DataType.RESTING_HR, DataType.HEART_RATE, DataType.HEART_RATE_DAILY, DataType.STEPS,
                DataType.HRV, DataType.RESPIRATORY, DataType.SPO2, DataType.EXERCISE),
            types,
        )
        assertEquals(DataType.SLEEP, p.first().type)
        assertEquals(week().first(), p.first().first)
        assertEquals(today, p.first().last)
    }

    @Test fun rawHeartRateIsOneDayPerCallTodayFirst() {
        val raw = ReadPlanner.plan(week(), today).filter { it.type == DataType.HEART_RATE }
        assertEquals(listOf(today, today.minusDays(1)), raw.map { it.first })
        assertTrue(raw.all { it.first == it.last })
    }

    @Test fun noMinuteAggregationAndDailyChunksAreSmall() {
        val days = (59 downTo 0).map { today.minusDays(it.toLong()) }
        val p = ReadPlanner.plan(days, today)
        val daily = p.filter { it.type == DataType.HEART_RATE_DAILY }
        assertTrue(daily.all { it.days <= ReadPlanner.HR_DAILY_CHUNK })
        assertEquals(60L, daily.sumOf { it.days })
        assertEquals(today, daily.first().last) // newest chunk first
        assertEquals(60L, p.filter { it.type == DataType.STEPS }.sumOf { it.days })
        // 2 recent raw days only (no backfill requested)
        assertEquals(2, p.count { it.type == DataType.HEART_RATE })
    }

    @Test fun rawBackfillIsCappedNewestFirstAndLast() {
        val days = (59 downTo 0).map { today.minusDays(it.toLong()) }
        val p = ReadPlanner.plan(days, today, needsRawHr = days.toSet(), backfillBudget = 5)
        val raw = p.filter { it.type == DataType.HEART_RATE }
        assertEquals(7, raw.size)
        assertEquals((0..6).map { today.minusDays(it.toLong()) }, raw.map { it.first })
        // backfill calls come after every other type
        val firstBackfill = p.indexOfFirst { it.type == DataType.HEART_RATE && it.first == today.minusDays(2) }
        assertTrue(p.subList(0, firstBackfill).any { it.type == DataType.EXERCISE })
    }

    @Test fun oldPhaseHasNoRecentRawDays() {
        val old = (59 downTo 7).map { today.minusDays(it.toLong()) }
        val p = ReadPlanner.plan(old, today)
        assertEquals(0, p.count { it.type == DataType.HEART_RATE })
        assertTrue(ReadPlanner.plan(emptyList(), today).isEmpty())
    }

    @Test fun aggregatesCallOutcomes() {
        val t = DataType.HEART_RATE
        var s = StatusAggregator.add(null, t, CallResult(ReadState.OK, 100, Instant.ofEpochSecond(10), setOf("a"), 50))
        s = StatusAggregator.add(s, t, CallResult(ReadState.EMPTY, 0, null, emptySet(), 20))
        assertEquals(ReadState.OK, s.state); assertEquals(100, s.records); assertEquals(2, s.calls); assertEquals(70, s.ms)
        s = StatusAggregator.add(s, t, CallResult(ReadState.TIMEOUT, attempts = 2, message = "no answer"))
        assertEquals(ReadState.PARTIAL, s.state); assertEquals(1, s.failedCalls); assertEquals("no answer", s.message)
        assertTrue(s.answered)

        val e = StatusAggregator.add(null, DataType.SLEEP, CallResult(ReadState.EMPTY))
        assertEquals(ReadState.EMPTY, e.state); assertFalse(e.hasData)

        var f = StatusAggregator.add(null, DataType.STEPS, CallResult(ReadState.TIMEOUT))
        f = StatusAggregator.add(f, DataType.STEPS, CallResult(ReadState.SECURITY, message = "denied"))
        assertEquals(ReadState.SECURITY, f.state) // worst failure wins
        assertFalse(f.answered)
    }

    @Test fun completeFillsSkipped() {
        val m = mapOf(DataType.SLEEP to TypeStatus(DataType.SLEEP, ReadState.OK, 3))
        val all = StatusAggregator.complete(m)
        assertEquals(DataType.entries.size, all.size)
        assertEquals(ReadState.OK, all[0].state)
        assertTrue(all.drop(1).all { it.state == ReadState.SKIPPED })
    }

    @Test fun hangGuardTripsAfterThreeTimedOutTypes() {
        val g = HangGuard(3)
        g.record(DataType.SLEEP, CallResult(ReadState.TIMEOUT))
        g.record(DataType.RESTING_HR, CallResult(ReadState.TIMEOUT))
        assertFalse(g.tripped)
        g.record(DataType.HEART_RATE, CallResult(ReadState.TIMEOUT))
        assertTrue(g.tripped)
        val h = HangGuard(3)
        h.record(DataType.HEART_RATE, CallResult(ReadState.TIMEOUT)); h.record(DataType.HEART_RATE, CallResult(ReadState.TIMEOUT))
        h.record(DataType.HEART_RATE, CallResult(ReadState.TIMEOUT))
        assertFalse(h.tripped) // same type = one strike
        h.record(DataType.STEPS, CallResult(ReadState.OK)); h.record(DataType.HRV, CallResult(ReadState.TIMEOUT))
        assertFalse(h.tripped) // a success resets
    }

    @Test fun classifiesErrors() {
        assertEquals(ReadState.SECURITY, ErrorClassifier.classify(SecurityException("x")))
        assertEquals(ReadState.QUOTA, ErrorClassifier.classify(RuntimeException("Rate limited request quota has been exceeded")))
        assertEquals(ReadState.QUOTA, ErrorClassifier.classify(IllegalStateException("wrap", RuntimeException("API call quota exceeded"))))
        assertEquals(ReadState.ERROR, ErrorClassifier.classify(IllegalStateException("boom")))
        assertEquals(ReadState.QUOTA, ErrorClassifier.classify(IllegalStateException("x"), platformRateLimit = true))
        assertTrue(ErrorClassifier.message(IllegalStateException("a", IllegalArgumentException("root cause"))).startsWith("IllegalArgumentException: root cause"))
    }
}
