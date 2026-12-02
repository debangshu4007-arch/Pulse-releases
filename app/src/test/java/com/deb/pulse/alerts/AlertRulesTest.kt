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
import java.time.ZonedDateTime

/** v1.3 alerts (roadmap/v1.3/alerts.md): each phase-1 rule fires when it should and stays quiet otherwise. */
class AlertRulesTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    /** Saturday 31 Oct 2026. */
    private val sat = LocalDate.of(2026, 10, 31)
    private fun at(h: Int, m: Int = 0, d: LocalDate = sat) = ZonedDateTime.of(d.atTime(h, m), zone)
    private val slot9 = mapOf(DayOfWeek.SATURDAY to WorkoutSlot(DayOfWeek.SATURDAY, 9 * 60, 4, 4))
    private val sleep = SleepWindow(23 * 60 + 30, 7 * 60, 10)
    private fun inputs(now: ZonedDateTime, routine: Routine = Routine(slots = slot9, sleep = sleep), f: (AlertInputs) -> AlertInputs = { it }) =
        f(AlertInputs(now = now, routine = routine))

    // ---------------------------------------------------------------- 1 missed session
    @Test fun missedSessionAfterSlotPlus90() {
        assertNull(MissedSession.evaluate(inputs(at(10, 29)), emptySet()))
        val c = MissedSession.evaluate(inputs(at(10, 30)), emptySet())!!
        assertEquals("missed:2026-10-31", c.key)
        assertTrue(c.replies)
        assertTrue("09:00" in c.body && "Saturdays" in c.body)
        assertNull(MissedSession.evaluate(inputs(at(15, 1)), emptySet())) // more than 6 h after the slot
    }

    @Test fun missedSessionQuietWhenTrainedRestingSickOrInjured() {
        assertNull(MissedSession.evaluate(inputs(at(11)) { it.copy(sessionsToday = 1) }, emptySet()))
        assertNull(MissedSession.evaluate(inputs(at(11)) { it.copy(workoutActive = true) }, emptySet()))
        assertNull(MissedSession.evaluate(inputs(at(11)) { it.copy(freshInjury = true) }, emptySet()))
        assertNull(MissedSession.evaluate(inputs(at(11)) { it.copy(replies = listOf(ReplyEntry(sat, AlertReason.REST_DAY))) }, emptySet()))
        assertNull(MissedSession.evaluate(inputs(at(11)) { it.copy(replies = listOf(ReplyEntry(sat.minusDays(2), AlertReason.SICK))) }, emptySet()))
        assertNotNull(MissedSession.evaluate(inputs(at(11)) { it.copy(replies = listOf(ReplyEntry(sat.minusDays(3), AlertReason.SICK))) }, emptySet()))
        assertNull(MissedSession.evaluate(inputs(at(11, d = sat.plusDays(1))), emptySet())) // no Sunday slot
    }

    // ---------------------------------------------------------------- 2 up late
    @Test fun upLateAfterShortNight() {
        val short = Routine(sleep = sleep, lastNightAsleepMin = 320.0)
        assertNull(UpLate.evaluate(inputs(at(0, 29, sat.plusDays(1)), short), emptySet()))
        val c = UpLate.evaluate(inputs(at(0, 30, sat.plusDays(1)), short), emptySet())!!
        assertEquals("late:2026-10-31", c.key) // after midnight still Saturday's evening
        assertTrue(c.quietExempt)
        assertTrue("5 h 20 min" in c.body)
        assertNull(UpLate.evaluate(inputs(at(4, 0, sat.plusDays(1)), short), emptySet())) // > bed + 4 h
    }

    @Test fun upLateNeedsShortSleepOrHighDebt() {
        assertNull(UpLate.evaluate(inputs(at(1, 0, sat.plusDays(1)), Routine(sleep = sleep, lastNightAsleepMin = 420.0)), emptySet()))
        val debt = UpLate.evaluate(inputs(at(1, 0, sat.plusDays(1)), Routine(sleep = sleep, lastNightAsleepMin = 420.0, debtMin = 150.0)), emptySet())!!
        assertTrue("sleep debt (2 h 30 min)" in debt.body)
        assertNull(UpLate.evaluate(inputs(at(1, 0, sat.plusDays(1)), Routine(lastNightAsleepMin = 300.0)), emptySet())) // no sleep window
    }

    // ---------------------------------------------------------------- 3 wind-down
    @Test fun windDownAtTargetMinus45() {
        val i = { h: Int, m: Int -> inputs(at(h, m), Routine(sleep = sleep)) { it.copy(targetBedMin = 23 * 60) } }
        assertNull(WindDown.evaluate(i(22, 14), emptySet()))
        val c = WindDown.evaluate(i(22, 15), emptySet())!!
        assertEquals("wind:2026-10-31", c.key)
        assertTrue("23:00" in c.body)
        assertNotNull(WindDown.evaluate(i(22, 55), emptySet()))
        assertNull(WindDown.evaluate(i(22, 56), emptySet()))
    }

    @Test fun windDownEarlierWhenRecoveryLowOrSessionTomorrow() {
        val low = inputs(at(21, 45), Routine(sleep = sleep)) { it.copy(targetBedMin = 23 * 60, recoveryToday = 25) }
        assertTrue(WindDown.evaluate(low, emptySet())!!.body.startsWith("Recovery was low"))
        val sun = mapOf(DayOfWeek.SUNDAY to WorkoutSlot(DayOfWeek.SUNDAY, 7 * 60, 3, 4))
        val tomorrow = inputs(at(21, 45), Routine(slots = sun, sleep = sleep)) { it.copy(targetBedMin = 23 * 60) }
        assertTrue("tomorrow around 07:00" in WindDown.evaluate(tomorrow, emptySet())!!.body)
        // normal lead → not yet at 21:45
        assertNull(WindDown.evaluate(inputs(at(21, 45), Routine(sleep = sleep)) { it.copy(targetBedMin = 23 * 60) }, emptySet()))
    }

    @Test fun windDownAfterMidnightTarget() {
        val i = inputs(at(23, 45), Routine(sleep = SleepWindow(30, 8 * 60, 7))) // usual bed 00:30, no advice
        assertNotNull(WindDown.evaluate(i, emptySet()))
        assertNull(WindDown.evaluate(inputs(at(13, 0), Routine()), emptySet())) // no sleep data at all
    }

    // ---------------------------------------------------------------- 4 fuel gap
    private val fuelLow = FuelPace(proteinG = 60.0, proteinTargetG = 130.0, kcal = 1500.0, kcalTarget = 2400.0, mealsToday = 2, mealDays7 = 5)

    @Test fun fuelGapAt19WhenProteinUnder60() {
        assertNull(FuelGap.evaluate(inputs(at(18, 59), Routine(fuel = fuelLow)), emptySet()))
        val c = FuelGap.evaluate(inputs(at(19, 0), Routine(fuel = fuelLow)), emptySet())!!
        assertTrue("60 g of about 130 g protein" in c.body)
        assertEquals("fuel:2026-10-31", c.key)
        assertNull(FuelGap.evaluate(inputs(at(21, 30), Routine(fuel = fuelLow)), emptySet()))
    }

    @Test fun fuelGapKcalOnlyAndGates() {
        val kcal = fuelLow.copy(proteinG = 100.0, kcal = 1200.0)
        assertTrue("kcal" in FuelGap.evaluate(inputs(at(19, 30), Routine(fuel = kcal)), emptySet())!!.body)
        assertNull(FuelGap.evaluate(inputs(at(19, 30), Routine(fuel = fuelLow.copy(proteinG = 100.0, kcal = 2000.0))), emptySet()))
        assertNull(FuelGap.evaluate(inputs(at(19, 30), Routine(fuel = fuelLow.copy(mealDays7 = 2))), emptySet())) // not a regular logger
        assertNull(FuelGap.evaluate(inputs(at(19, 30), Routine(fuel = fuelLow.copy(mealsToday = 0))), emptySet())) // nothing logged today
        assertNull(FuelGap.evaluate(inputs(at(19, 30), Routine(fuel = fuelLow.copy(proteinTargetG = null, kcalTarget = null))), emptySet()))
    }

    // ---------------------------------------------------------------- 5 readiness
    @Test fun readinessOnLowRecoveryMorning() {
        val r = Routine(slots = slot9, sleep = sleep)
        assertNull(Readiness.evaluate(inputs(at(7, 29), r) { it.copy(recoveryToday = 25) }, emptySet())) // before wake + 30
        val c = Readiness.evaluate(inputs(at(7, 30), r) { it.copy(recoveryToday = 25) }, emptySet())!!
        assertTrue("lighter session" in c.body && "09:00" in c.body)
        assertNull(Readiness.evaluate(inputs(at(9, 0), r) { it.copy(recoveryToday = 25) }, emptySet())) // slot reached
        assertNull(Readiness.evaluate(inputs(at(8, 0), r) { it.copy(recoveryToday = 34) }, emptySet()))
        assertNull(Readiness.evaluate(inputs(at(8, 0), r) { it.copy(recoveryToday = null) }, emptySet()))
        val rest = Readiness.evaluate(inputs(at(10, 0, sat.plusDays(1)), r) { it.copy(recoveryToday = 20) }, emptySet())!!
        assertTrue("easy day" in rest.body)
        assertNull(Readiness.evaluate(inputs(at(11, 30, sat.plusDays(1)), r) { it.copy(recoveryToday = 20) }, emptySet()))
    }

    // ---------------------------------------------------------------- 6 stale data
    @Test fun staleAfter12Hours() {
        val now = at(14)
        val ms = now.toInstant().toEpochMilli()
        assertNull(StaleData.evaluate(inputs(now) { it.copy(lastSyncAt = ms - 11 * 3_600_000) }, emptySet()))
        val c = StaleData.evaluate(inputs(now) { it.copy(lastSyncAt = ms - 13 * 3_600_000) }, emptySet())!!
        assertTrue("13 hours" in c.body)
        assertEquals("stale:${ms - 13 * 3_600_000}", c.key)
        assertNull(StaleData.evaluate(inputs(now) { it.copy(lastSyncAt = ms - 13 * 3_600_000, demo = true) }, emptySet()))
        assertNull(StaleData.evaluate(inputs(now) { it.copy(lastSyncAt = ms - 13 * 3_600_000, hasHistory = false) }, emptySet()))
        assertNull(StaleData.evaluate(inputs(now) { it.copy(lastSyncAt = null) }, emptySet()))
    }

    // ---------------------------------------------------------------- 7 wins
    @Test fun prWinOncePerWorkout() {
        val w = Wins.pr("w1", listOf("Bench press" to "Heaviest weight", "Bench press" to "Best 1RM", "Squat" to "Rep PR"))!!
        assertEquals("3 new personal records", w.title)
        assertTrue(w.body.startsWith("Bench press: heaviest weight, best 1rm and 1 more exercise"))
        assertNull(Wins.pr("w2", emptyList()))
        val i = inputs(at(12)) { it.copy(wins = listOf(w)) }
        assertEquals("pr:w1", Wins.evaluate(i, emptySet())!!.key)
        assertNull(Wins.evaluate(i, setOf("pr:w1")))
    }

    @Test fun weeklyStreakMilestone() {
        // 3 earlier weeks with 2 sessions each + this week: Wednesday and today (Saturday) = 4th week reached today
        val mon = sat.minusDays(5)
        val dates = (1L..3L).flatMap { listOf(mon.minusWeeks(it), mon.minusWeeks(it).plusDays(2)) } + listOf(mon.plusDays(2), sat)
        assertEquals(4, Streaks.weeks(dates, sat))
        val win = Streaks.win(dates, sat)!!
        assertEquals("4-week streak", win.title)
        // already reached earlier this week → no repeat; not a milestone → nothing
        assertNull(Streaks.win(dates + mon.plusDays(3), sat))
        assertNull(Streaks.win(dates.drop(2), sat))
        // current week not yet at 2 → streak counts the earlier weeks only
        assertEquals(3, Streaks.weeks(dates.dropLast(1), sat))
    }

    @Test fun replyParsing() {
        assertEquals(AlertReason.REST_DAY, AlertReason.parse("Rest day"))
        assertEquals(AlertReason.SICK, AlertReason.parse("Sick"))
        assertEquals(AlertReason.SORE, AlertReason.parse("legs are sore"))
        assertEquals(AlertReason.TIRED, AlertReason.parse("Tired"))
        assertEquals(AlertReason.BUSY, AlertReason.parse("stuck at work"))
        assertEquals(AlertReason.OTHER, AlertReason.parse("went hiking instead"))
        assertEquals(AlertReason.OTHER, AlertReason.parse(null))
    }

    @Test fun copyStaysSupportiveAndNonMedical() {
        val r = Routine(slots = slot9, sleep = sleep, lastNightAsleepMin = 300.0, debtMin = 200.0, fuel = fuelLow)
        val all = listOfNotNull(
            MissedSession.evaluate(inputs(at(11), r), emptySet()), UpLate.evaluate(inputs(at(1, 0, sat.plusDays(1)), r), emptySet()),
            WindDown.evaluate(inputs(at(22, 45), r) { it.copy(targetBedMin = 23 * 60 + 30) }, emptySet()),
            FuelGap.evaluate(inputs(at(19), r), emptySet()), Readiness.evaluate(inputs(at(8), r) { it.copy(recoveryToday = 20) }, emptySet()),
        )
        assertEquals(5, all.size)
        val banned = listOf("diagnos", "disease", "symptom", "doctor", "medical", "you failed", "lazy", "must", "warning")
        all.forEach { c -> banned.forEach { b -> assertFalse("${c.ruleId}: $b", c.body.lowercase().contains(b) || c.title.lowercase().contains(b)) } }
    }
}
