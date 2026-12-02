package com.deb.pulse.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

/** v1.3 alerts (roadmap/v1.3/alerts.md): the routine model. */
class RoutineModelTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    /** Saturday 31 Oct 2026. */
    private val today = LocalDate.of(2026, 10, 31)

    private fun at(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun session(d: LocalDate, h: Int, m: Int = 0, min: Long = 60) = at(d, h, m) to at(d, h, m) + min * 60_000
    private fun sat(weeksAgo: Long) = today.minusWeeks(weeksAgo)

    @Test fun slotNeedsThreeOfLastFourWithinAnHour() {
        val s = listOf(session(sat(1), 9, 0), session(sat(2), 9, 10), session(sat(3), 9, 20), session(sat(4), 18, 0))
        val slot = RoutineModel.slots(s, today, zone)[DayOfWeek.SATURDAY]
        assertNotNull(slot)
        assertEquals(9 * 60 + 10, slot!!.startMin)
        assertEquals(3, slot.hits)
        assertEquals(4, slot.of)
    }

    @Test fun twoOfFourIsNotASlot() {
        val s = listOf(session(sat(1), 9), session(sat(2), 9), session(sat(3), 18), session(sat(4), 19))
        assertNull(RoutineModel.slots(s, today, zone)[DayOfWeek.SATURDAY])
    }

    @Test fun aSkippedWeekCountsAsAMiss() {
        // only 2 Saturdays trained in the last 4 → no slot even though both are at 9:00
        val s = listOf(session(sat(1), 9), session(sat(3), 9))
        assertTrue(RoutineModel.slots(s, today, zone).isEmpty())
    }

    @Test fun threeOfFourWithAMissingWeekIsASlot() {
        val s = listOf(session(sat(1), 7, 0), session(sat(2), 7, 30), session(sat(4), 6, 45))
        assertEquals(7 * 60, RoutineModel.slots(s, today, zone)[DayOfWeek.SATURDAY]?.startMin)
    }

    @Test fun todayAndOldSessionsAreIgnored() {
        val s = listOf(session(today, 9), session(sat(1), 9), session(sat(2), 9), session(sat(5), 9), session(sat(6), 9))
        assertNull(RoutineModel.slots(s, today, zone)[DayOfWeek.SATURDAY])
    }

    @Test fun shortSessionsDontDefineASlotAndEarliestPerDayCounts() {
        val short = listOf(session(sat(1), 9, min = 5), session(sat(2), 9, min = 5), session(sat(3), 9, min = 5))
        assertTrue(RoutineModel.slots(short, today, zone).isEmpty())
        val two = listOf(session(sat(1), 7), session(sat(1), 19), session(sat(2), 7), session(sat(3), 7, 20))
        assertEquals(7 * 60, RoutineModel.slots(two, today, zone)[DayOfWeek.SATURDAY]?.startMin)
    }

    @Test fun eachWeekdayIndependent() {
        val mon = today.with(java.time.temporal.TemporalAdjusters.previous(DayOfWeek.MONDAY))
        val s = (0L..3L).map { session(mon.minusWeeks(it), 18) } + (1L..4L).map { session(sat(it), 8) }
        val slots = RoutineModel.slots(s, today, zone)
        assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.SATURDAY), slots.keys)
        assertEquals(18 * 60, slots[DayOfWeek.MONDAY]!!.startMin)
    }

    private fun night(d: LocalDate, bedH: Int, bedM: Int, wakeH: Int, wakeM: Int, asleep: Double = 420.0, debt: Double = 0.0): NightIn {
        val bedDay = if (bedH >= 12) d.minusDays(1) else d
        return NightIn(d, bedDay.atTime(bedH, bedM).atZone(zone).toInstant(), d.atTime(wakeH, wakeM).atZone(zone).toInstant(), asleep, asleep + 30, debt)
    }

    @Test fun sleepWindowMedianAcrossMidnight() {
        val n = listOf(night(today.minusDays(2), 23, 30, 7, 0), night(today.minusDays(1), 0, 30, 7, 30), night(today, 0, 0, 7, 15))
        val w = RoutineModel.sleepWindow(n, zone)!!
        assertEquals(0, w.bedMin) // 23:30, 00:00, 00:30 → 00:00
        assertEquals(7 * 60 + 15, w.wakeMin)
        assertEquals(3, w.nights)
        assertEquals(720, w.bedNb)
    }

    @Test fun sleepWindowNeedsThreeNights() {
        assertNull(RoutineModel.sleepWindow(listOf(night(today, 23, 0, 7, 0), night(today.minusDays(1), 23, 0, 7, 0)), zone))
        assertNull(RoutineModel.sleepWindow(listOf(NightIn(today, null, null, 0.0, 0.0)), zone))
    }

    @Test fun lastNightUsesTheEveningDay() {
        val n = listOf(night(today.minusDays(1), 23, 0, 7, 0, asleep = 480.0), night(today, 1, 0, 6, 0, asleep = 300.0, debt = 150.0))
        val r = RoutineModel.build(emptyList(), n, today, today, zone)
        assertEquals(300.0, r.lastNightAsleepMin!!, 0.0)
        assertEquals(150.0, r.debtMin!!, 0.0)
        // just after midnight the evening still belongs to yesterday: last night = the one that ended yesterday
        val r2 = RoutineModel.build(emptyList(), n, today, today.minusDays(1), zone)
        assertEquals(480.0, r2.lastNightAsleepMin!!, 0.0)
    }

    @Test fun fuelTargets() {
        val f = RoutineModel.fuel(FuelGoal.MAINTAIN, 75.0, listOf(2400.0, 2500.0, 2300.0, 2400.0, 2400.0), 50.0, 900.0, 2, 5)
        assertEquals(120.0, f.proteinTargetG!!, 0.0)
        assertEquals(2400.0, f.kcalTarget!!, 0.0)
        assertEquals(50.0 / 120.0, f.proteinShare!!, 1e-9)
        val cut = RoutineModel.fuel(FuelGoal.CUT, 75.0, listOf(2400.0, 2400.0, 2400.0, 2400.0, 2400.0), 0.0, 0.0, 0, 0)
        assertEquals(150.0, cut.proteinTargetG!!, 0.0)
        assertEquals(2040.0, cut.kcalTarget!!, 0.0)
        val none = RoutineModel.fuel(FuelGoal.BUILD, null, listOf(2400.0), 10.0, 10.0, 1, 1)
        assertNull(none.proteinTargetG); assertNull(none.kcalTarget); assertNull(none.proteinShare)
    }

    @Test fun noonBasedMinutes() {
        assertEquals(0, RoutineModel.nb(12 * 60))
        assertEquals(720, RoutineModel.nb(0))
        assertEquals(1080, RoutineModel.nb(6 * 60))
        assertEquals(23 * 60, RoutineModel.clockOfNb(RoutineModel.nb(23 * 60)))
        assertFalse(RoutineModel.clock(-15) != "23:45")
    }
}
