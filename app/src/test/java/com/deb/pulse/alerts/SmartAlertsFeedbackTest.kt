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
import java.util.Random

/** Smart Alerts phases B & E (roadmap/alerts/SMART-ALERTS.md): feedback loop, timing learner, back-off, pins, 30-day replay. */
class SmartAlertsFeedbackTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val day0 = LocalDate.of(2026, 11, 1)

    private fun ms(d: LocalDate, h: Int, m: Int = 0) = d.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private fun at(d: LocalDate, h: Int, m: Int = 0) = ZonedDateTime.of(d.atTime(h, m), zone)

    @Test fun reconcileResolvesMealAndSleepOutcomesAndIgnoresStale() {
        val pingMeal = PingOutcome(MealLog.id, "meal:lunch:2026-11-01", ms(day0, 14, 0), 20, Outcome.PENDING)
        val pingWind = PingOutcome(WindDown.id, "wind:2026-11-01", ms(day0, 22, 15), 45, Outcome.PENDING)
        val pingFuel = PingOutcome(FuelGap.id, "fuel:2026-11-01", ms(day0, 19, 0), 0, Outcome.PENDING)
        val st = AlertState(outcomes = listOf(pingMeal, pingWind, pingFuel))

        val mealAt = ms(day0, 14, 25) // within 45 min
        val bedAt = ms(day0, 23, 0) // within 60 min
        val reconciled = Feedback.reconcile(st, ms(day0, 23, 30), listOf(mealAt), listOf(bedAt))

        assertEquals(Outcome.ACTED, reconciled.outcomes[0].outcome)
        assertEquals(mealAt, reconciled.outcomes[0].resolvedAt)
        assertEquals(Outcome.ACTED, reconciled.outcomes[1].outcome)
        assertEquals(bedAt, reconciled.outcomes[1].resolvedAt)
        assertEquals(Outcome.IGNORED, reconciled.outcomes[2].outcome)
    }

    @Test fun backoffEveryOtherDayAfterThreeIgnoresAndPausesAfterFive() {
        var st = AlertState()
        for (i in 0 until 3) {
            val d = day0.plusDays(i.toLong())
            val c = Candidate(FuelGap.id, AlertCategory.NUDGES, 50, "t", "b", "fuel:$d")
            st = AlertEngine.record(st, c, ms(d, 19, 0))
            st = Feedback.mark(st, FuelGap.id, c.key, Outcome.IGNORED, ms(d, 21, 0))
        }
        assertEquals(BackoffStage.EVERY_OTHER_DAY, Feedback.backoff(st, FuelGap.id))

        val routine = Routine(fuel = FuelPace(10.0, 100.0, 500.0, 2000.0, 1, 5))
        // day 3 (1 day after last fired on day 2) is skipped by backing off; day 4 is allowed
        val d3 = AlertEngine.decide(AlertInputs(now = at(day0.plusDays(3), 19, 10), routine = routine), AlertSettings(), st)
        assertEquals("backing off", d3.skipped[FuelGap.id])
        val d4 = AlertEngine.decide(AlertInputs(now = at(day0.plusDays(4), 19, 10), routine = routine), AlertSettings(), st)
        assertEquals(FuelGap.id, d4.fire?.ruleId)

        // two more ignores → PAUSED (5 consecutive)
        for (i in 4..5) {
            val d = day0.plusDays(i.toLong())
            val c = Candidate(FuelGap.id, AlertCategory.NUDGES, 50, "t", "b", "fuel:$d")
            st = AlertEngine.record(st, c, ms(d, 19, 0))
            st = Feedback.mark(st, FuelGap.id, c.key, Outcome.IGNORED, ms(d, 21, 0))
        }
        assertEquals(BackoffStage.PAUSED, Feedback.backoff(st, FuelGap.id))
        assertTrue(st.paused(FuelGap.id))
        val d6 = AlertEngine.decide(AlertInputs(now = at(day0.plusDays(6), 19, 10), routine = routine), AlertSettings(), st)
        assertEquals("paused", d6.skipped[FuelGap.id])

        // unpause restores normal
        val resumed = Feedback.unpause(st, FuelGap.id)
        assertEquals(BackoffStage.NORMAL, Feedback.backoff(resumed, FuelGap.id))
        assertFalse(resumed.paused(FuelGap.id))
    }

    @Test fun thompsonSamplingPrefersActedOffset() {
        val outcomes = mutableListOf<PingOutcome>()
        // +0 min works 12/12 times; +20 and +40 are ignored 10/10 times
        repeat(12) { i -> outcomes += PingOutcome(MealLog.id, "k0:$i", ms(day0.plusDays(i.toLong()), 13), 0, Outcome.ACTED) }
        repeat(10) { i -> outcomes += PingOutcome(MealLog.id, "k20:$i", ms(day0.plusDays(i.toLong()), 13), 20, Outcome.IGNORED) }
        repeat(10) { i -> outcomes += PingOutcome(MealLog.id, "k40:$i", ms(day0.plusDays(i.toLong()), 13), 40, Outcome.IGNORED) }
        val st = AlertState(outcomes = outcomes)

        val rng = Random(42L)
        val picks = (1..20).map { Feedback.pickOffset(st, MealLog.id, Feedback.MEAL_OFFSETS, MealLog.GRACE_MIN, rng) }
        assertTrue(picks.count { it == 0 } >= 16)
    }

    @Test fun manualPinsAndDisabledMealsRoundTripAndDriveRules() {
        val s = AlertSettings(
            disabledMeals = setOf(MealSlot.BREAKFAST),
            pinnedMeals = mapOf(MealSlot.LUNCH to 13 * 60 + 45),
            pinnedBedMin = 23 * 60 + 15,
        )
        val decoded = AlertCodec.settings(AlertCodec.encode(s))
        assertEquals(s, decoded)

        val inputs = AlertInputs(
            now = at(day0, 13, 45),
            routine = Routine(), // cold start: no learned habits yet, but lunch is pinned
            disabledMeals = decoded.disabledMeals,
            pinnedMeals = decoded.pinnedMeals,
            pinnedBedMin = decoded.pinnedBedMin,
        )
        val c = MealLog.evaluate(inputs, emptySet())!!
        assertEquals(MealSlot.LUNCH, c.meal)
        assertTrue("13:45" in c.body)
        assertEquals(23 * 60 + 15, WindDown.target(inputs))
    }

    @Test fun outcomesRoundTripInCodec() {
        val st = AlertState(outcomes = listOf(PingOutcome(MealLog.id, "meal:lunch:2026-11-01", ms(day0, 14), 20, Outcome.ACTED, ms(day0, 14, 15))))
        val decoded = AlertCodec.state(AlertCodec.encode(st))
        assertEquals(st.outcomes, decoded.outcomes)
    }

    @Test fun thirtyDayReplayFollowsScheduleShiftLearnsOffsetAndBacksOffIgnoredRule() {
        val history = mutableListOf<MealIn>()
        // 10 days of baseline lunch at 13:15 ± 10 before day 0
        for (i in 1..10) {
            val d = day0.minusDays(i.toLong())
            history += MealIn(ms(d, 13, 10 + (i % 3) * 5), MealType.LUNCH)
        }
        var state = AlertState()
        val settings = AlertSettings()
        val lunchPingHours = mutableListOf<Pair<Int, Int>>() // (dayIndex, dueMin)

        // Pre-seed timing observations: +0 min acted, +40 min ignored
        repeat(6) { i ->
            state = state.copy(outcomes = state.outcomes + PingOutcome(MealLog.id, "pre0:$i", ms(day0.minusDays(1), 13), 0, Outcome.ACTED))
            state = state.copy(outcomes = state.outcomes + PingOutcome(MealLog.id, "pre40:$i", ms(day0.minusDays(1), 13), 40, Outcome.IGNORED))
        }

        for (dayIdx in 0 until 30) {
            val d = day0.plusDays(dayIdx.toLong())
            // Day 15+: user shifts lunch from 13:15 to 14:30
            val lunchMin = if (dayIdx < 15) 13 * 60 + 15 else 14 * 60 + 30
            val habits = HabitModel.meals(history, d, zone)
            val routine = Routine(
                meals = habits,
                fuel = FuelPace(20.0, 120.0, 600.0, 2200.0, 1, 7),
            )
            val offset = Feedback.mealOffset(state, d)
            val dueMin = MealLog.dueMin(routine, MealSlot.LUNCH, d, offset)
            if (dueMin != null) lunchPingHours += dayIdx to dueMin

            // Simulate user ignoring fuel_gap whenever it fires across days 0..7 (3 ignores → every other day → 5th ignore pauses)
            if (dayIdx < 8) {
                val fuelInputs = AlertInputs(now = at(d, 19, 10), routine = routine)
                val fuelDec = AlertEngine.decide(fuelInputs, settings, state)
                if (fuelDec.fire?.ruleId == FuelGap.id) {
                    val f = fuelDec.fire!!
                    state = AlertEngine.record(state, f, ms(d, 19, 10))
                    state = Feedback.mark(state, FuelGap.id, f.key, Outcome.IGNORED, ms(d, 21, 10))
                }
            }

            // Simulate user eating lunch at lunchMin (after the ping if ping fired before lunchMin, or before)
            history += MealIn(ms(d, lunchMin / 60, lunchMin % 60), MealType.LUNCH)
            state = Feedback.reconcile(state, ms(d, 23, 0), history.map { it.ts }, emptyList())
        }

        // 1. Meal ping followed the 14:30 shift within 5 days (by day 19, dueMin is >= 14:30)
        val day19Due = lunchPingHours.first { it.first == 19 }.second
        assertTrue("Expected lunch ping >= 14:30 by day 19, was $day19Due", day19Due >= 14 * 60 + 30)

        // 2. Timing learner preferred +0 over +40
        assertEquals(0, Feedback.mealOffset(state, day0.plusDays(29)))

        // 3. FuelGap paused after 5 ignores
        assertTrue(state.paused(FuelGap.id))
        assertNotNull(lunchPingHours.lastOrNull())
    }
}
