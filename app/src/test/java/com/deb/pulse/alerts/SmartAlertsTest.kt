package com.deb.pulse.alerts

import com.deb.pulse.log.MealType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Smart Alerts phase A (roadmap/alerts/SMART-ALERTS.md): the habit model, the meal reminder and its scheduling. */
class SmartAlertsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    /** Tuesday 1 Dec 2026. */
    private val today = LocalDate.of(2026, 12, 1)
    /** Saturday 31 Oct 2026 (the day the other alert tests use). */
    private val sat = LocalDate.of(2026, 10, 31)

    private fun ms(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun meal(d: LocalDate, h: Int, m: Int = 0, type: MealType = MealType.UNKNOWN) = MealIn(ms(d, h, m), type)
    private fun days(n: Int, end: LocalDate = today) = (1..n).map { end.minusDays(it.toLong()) }
    private fun at(h: Int, m: Int = 0, d: LocalDate = sat) = ZonedDateTime.of(d.atTime(h, m), zone)

    // ---------------------------------------------------------------- habit model
    @Test fun coldStartLearnsNothing() {
        val m = days(5).map { meal(it, 13, 10) }
        assertTrue(HabitModel.meals(m, today, zone).isEmpty())
    }

    @Test fun lunchWindowFromThreeWeeks() {
        val m = days(21).mapIndexed { i, d -> meal(d, 13, (i % 5) * 10) } // 13:00..13:40
        val h = HabitModel.meals(m, today, zone)
        assertNull(h[MealSlot.BREAKFAST]) // never logged → never reminded
        val lunch = h[MealSlot.LUNCH]!!.weekday
        assertEquals(13 * 60 + 20, lunch.centerMin)
        assertTrue(lunch.startMin in 12 * 60 + 50..13 * 60 + 5)
        assertTrue(lunch.endMin in 13 * 60 + 35..13 * 60 + 45)
        assertEquals(1.0, lunch.confidence, 0.001)
        assertFalse(lunch.relearning)
    }

    @Test fun mealTypeWinsOverTimeAndSnacksDontCount() {
        assertEquals(MealSlot.LUNCH, HabitModel.slotOf(MealType.LUNCH, 17 * 60))
        assertEquals(MealSlot.DINNER, HabitModel.slotOf(MealType.UNKNOWN, 19 * 60))
        assertEquals(MealSlot.BREAKFAST, HabitModel.slotOf(MealType.UNKNOWN, 9 * 60))
        assertNull(HabitModel.slotOf(MealType.UNKNOWN, 16 * 60 + 30)) // afternoon = snack
        assertNull(HabitModel.slotOf(MealType.SNACK, 13 * 60))
    }

    @Test fun rarelyLoggedMealIsNotReminded() {
        val lunch = days(21).map { meal(it, 13, 0) }
        val dinner = days(21).filterIndexed { i, _ -> i % 3 == 0 }.map { meal(it, 21, 0) } // 7 of 21 days
        val h = HabitModel.meals(lunch + dinner, today, zone)
        val d = h[MealSlot.DINNER]!!
        assertTrue(d.weekday.confidence < HabitModel.MIN_CONFIDENCE)
        assertNull(d.remindable(today))
        assertNotNull(h[MealSlot.LUNCH]!!.remindable(today))
    }

    @Test fun weekendsGetTheirOwnWindow() {
        val m = days(28).map { d -> if (HabitModel.weekendDay(d)) meal(d, 15, 0) else meal(d, 13, 0) }
        val lunch = HabitModel.meals(m, today, zone)[MealSlot.LUNCH]!!
        assertEquals(13 * 60, lunch.forDay(today).centerMin)
        assertEquals(15 * 60, lunch.forDay(LocalDate.of(2026, 12, 5)).centerMin) // Saturday
    }

    @Test fun recentDaysOutweighOlderOnes() {
        // 14 older days at 12:00, the 10 newest at 13:30: a plain median says 12:00, the weighted one follows the new habit
        val m = days(24).mapIndexed { i, d -> if (i < 10) meal(d, 13, 30) else meal(d, 12, 0) }
        val lunch = HabitModel.meals(m, today, zone)[MealSlot.LUNCH]!!
        assertEquals(13 * 60 + 30, lunch.weekday.centerMin)
    }

    @Test fun aShiftIsFollowedWithinThreeDays() {
        val thu = LocalDate.of(2026, 12, 3) // the 3 newest days are Mon–Wed
        val m = days(28, thu).mapIndexed { i, d -> if (i < 3) meal(d, 15, 0) else meal(d, 13, 0) }
        val lunch = HabitModel.meals(m, thu, zone)[MealSlot.LUNCH]!!.weekday
        assertTrue(lunch.relearning)
        assertEquals(15 * 60, lunch.centerMin)
    }

    @Test fun weekendNightsHaveTheirOwnBedtime() {
        fun night(d: LocalDate, bedH: Int): NightIn {
            val bedDay = if (bedH >= 12) d.minusDays(1) else d
            return NightIn(d, bedDay.atTime(bedH, 0).atZone(zone).toInstant(), d.atTime(8, 0).atZone(zone).toInstant(), 420.0, 450.0)
        }
        // night.date = the wake-up date; Friday and Saturday evenings → Saturday and Sunday mornings
        val n = days(21).map { d -> if (HabitModel.weekendEvening(d.minusDays(1))) night(d, 1) else night(d, 23) }
        val (wd, we) = HabitModel.sleep(n, today, zone)
        assertEquals(23 * 60, wd!!.bedMin)
        assertEquals(60, we!!.bedMin)
        val r = Routine(sleep = wd, sleepWeekday = wd, sleepWeekend = we)
        assertEquals(60, r.sleepFor(LocalDate.of(2026, 12, 4))!!.bedMin) // Friday evening
        assertEquals(23 * 60, r.sleepFor(LocalDate.of(2026, 12, 6))!!.bedMin) // Sunday evening
    }

    // ---------------------------------------------------------------- meal reminder rule
    private val lunchWin = MealWindow(12 * 60 + 45, 13 * 60 + 15, 13 * 60 + 40, 20, 21)
    private val routine = Routine(meals = mapOf(MealSlot.LUNCH to MealHabit(MealSlot.LUNCH, lunchWin, lunchWin)))
    private fun inputs(now: ZonedDateTime, f: (AlertInputs) -> AlertInputs = { it }) = f(AlertInputs(now = now, routine = routine))

    @Test fun mealReminderAfterTheWindowPlusGrace() {
        assertNull(MealLog.evaluate(inputs(at(13, 59)), emptySet()))
        val c = MealLog.evaluate(inputs(at(14, 0)), emptySet())!!
        assertEquals("meal:lunch:2026-10-31", c.key)
        assertEquals(MealSlot.LUNCH, c.meal)
        assertEquals("Log your lunch?", c.title)
        assertTrue("13:40" in c.body)
        assertNull(MealLog.evaluate(inputs(at(16, 1)), emptySet())) // too late to be useful
    }

    @Test fun mealReminderQuietWhenLoggedSentOrNotAHabit() {
        assertNull(MealLog.evaluate(inputs(at(14, 10)) { it.copy(mealsLoggedToday = setOf(MealSlot.LUNCH)) }, emptySet()))
        assertNull(MealLog.evaluate(inputs(at(14, 10)), setOf("meal:lunch:2026-10-31")))
        val rare = Routine(meals = mapOf(MealSlot.LUNCH to MealHabit(MealSlot.LUNCH, lunchWin.copy(days = 5), lunchWin.copy(days = 5))))
        assertNull(MealLog.evaluate(AlertInputs(now = at(14, 10), routine = rare), emptySet()))
    }

    @Test fun laterBringsItBackOnce() {
        val k = "meal:lunch:2026-10-31"
        val back = ms(sat, 14, 30)
        val seen = setOf(k)
        assertNull(MealLog.evaluate(inputs(at(14, 29)) { it.copy(snoozes = mapOf(k to back)) }, seen))
        val c = MealLog.evaluate(inputs(at(14, 30)) { it.copy(snoozes = mapOf(k to back)) }, seen)!!
        assertEquals("$k:later", c.key)
        assertNull(MealLog.evaluate(inputs(at(14, 45)) { it.copy(snoozes = mapOf(k to back)) }, seen + "$k:later"))
    }

    @Test fun mealRemindersHaveTheirOwnBudget() {
        val day = (1..3).map { Fired("wins", "w$it", ms(sat, 9 + it)) }
        val d = AlertEngine.decide(inputs(at(14, 0)), AlertSettings(), AlertState(fired = day))
        assertEquals(MealLog.id, d.fire?.ruleId)
        assertEquals(3, AlertEngine.firedOn(AlertState(fired = day + Fired(MealLog.id, "meal:x", ms(sat, 14))), sat, at(15)))
    }

    @Test fun snoozeIsStoredAndRoundTrips() {
        val s = AlertEngine.snooze(AlertState(), "meal:lunch:2026-10-31", ms(sat, 14))
        assertEquals(ms(sat, 14, 30), s.snoozes["meal:lunch:2026-10-31"])
        assertEquals(s.snoozes, AlertCodec.state(AlertCodec.encode(s)).snoozes)
    }

    // ---------------------------------------------------------------- scheduling and learned times
    @Test fun exactAlarmCoversMealReminders() {
        assertEquals(ms(sat, 14, 0), AlertEngine.nextAlarm(inputs(at(10)), AlertSettings(), AlertState()))
        // already sent today → tomorrow's lunch
        val sent = AlertState(fired = listOf(Fired(MealLog.id, "meal:lunch:2026-10-31", ms(sat, 14))))
        assertEquals(ms(sat.plusDays(1), 14, 0), AlertEngine.nextAlarm(inputs(at(15)), AlertSettings(), sent))
        // snoozed → the snooze time
        val snoozed = AlertEngine.snooze(sent, "meal:lunch:2026-10-31", ms(sat, 14, 5))
        assertEquals(ms(sat, 14, 35), AlertEngine.nextAlarm(inputs(at(14, 6)) { it.copy(snoozes = snoozed.snoozes) }, AlertSettings(), snoozed))
        assertNull(AlertEngine.nextAlarm(inputs(at(10)), AlertSettings(off = setOf(AlertCategory.NUDGES)), AlertState()))
    }

    @Test fun fuelGapOpensBeforeTheLearnedDinner() {
        fun dinnerAt(start: Int) = Routine(meals = mapOf(MealSlot.DINNER to MealWindow(start, start + 20, start + 40, 20, 21).let { MealHabit(MealSlot.DINNER, it, it) }))
        assertEquals(20 * 60, FuelGap.fromMin(AlertInputs(now = at(12), routine = dinnerAt(21 * 60))))
        assertEquals(17 * 60, FuelGap.fromMin(AlertInputs(now = at(12), routine = dinnerAt(17 * 60 + 30))))
        assertEquals(FuelGap.FROM_MIN, FuelGap.fromMin(AlertInputs(now = at(12))))
    }
}
