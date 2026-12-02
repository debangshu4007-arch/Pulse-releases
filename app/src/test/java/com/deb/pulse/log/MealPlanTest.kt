package com.deb.pulse.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** v1.3.2 (coach.md): meal-plan math (Mifflin-St Jeor, macros, meal split, attribution, history). */
class MealPlanTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val deb = PlanProfile(weightKg = 65.0, heightCm = 175.0, age = 28, male = true)

    @Test fun mifflinStJeor() {
        // 10*65 + 6.25*175 - 5*28 + 5 = 650 + 1093.75 - 140 + 5 = 1608.75
        assertEquals(1608.75, MealPlanMath.bmr(deb)!!, 1e-9)
        // female: same numbers - 161 instead of + 5
        assertEquals(1442.75, MealPlanMath.bmr(deb.copy(male = false))!!, 1e-9)
        assertNull(MealPlanMath.bmr(deb.copy(age = null)))
        assertNull(MealPlanMath.bmr(deb.copy(heightCm = 60.0)))
    }

    @Test fun formulaTargetsPerGoal() {
        val m = MealPlanMath.formula(deb, PlanActivity.LIGHT, PlanGoal.MAINTAIN)!!
        assertEquals(1609, m.bmr); assertEquals(2212, m.tdee)  // 1608.75 * 1.375 = 2212.03
        assertEquals(2210, m.target)
        assertEquals(1710, MealPlanMath.formula(deb, PlanActivity.LIGHT, PlanGoal.LOSE)!!.target)
        assertEquals(2510, MealPlanMath.formula(deb, PlanActivity.LIGHT, PlanGoal.GAIN)!!.target)
        assertTrue(m.line.contains("10 × 65 kg") && m.line.contains("+ 5") && m.line.contains("2210 kcal"))
        // floor: a small, sedentary woman losing weight never goes under 1,200
        val small = PlanProfile(45.0, 150.0, 60, false)
        val f = MealPlanMath.formula(small, PlanActivity.SEDENTARY, PlanGoal.LOSE)!!
        assertEquals(1200, f.target); assertTrue(f.floor)
    }

    @Test fun macrosBalanceToCalories() {
        val (p, c, f) = MealPlanMath.macros(2210, 65.0, PlanGoal.MAINTAIN)
        assertEquals(105, p)   // 1.6 g/kg × 65 = 104 → 105
        assertEquals(65, f)    // 27 % of 2210 / 9 = 66.3 → 65
        val kcal = p * 4 + c * 4 + f * 9
        assertTrue("macros ≈ calories ($kcal)", kotlin.math.abs(kcal - 2210) <= 25)
        // no bodyweight: protein falls back to 25 % of kcal
        assertEquals(140, MealPlanMath.macros(2240, null, PlanGoal.MAINTAIN).first)
    }

    @Test fun splitSumsToTotal() {
        val s = MealPlanMath.split(2210, MealPlanMath.DEFAULT_SPLIT)
        assertEquals(2210, s.values.sum())
        assertEquals(550, s[PlanMeal.BREAKFAST]); assertEquals(220, s[PlanMeal.SNACKS])
        // un-normalised percentages are normalised
        val t = MealPlanMath.split(2000, mapOf(PlanMeal.BREAKFAST to 30.0, PlanMeal.LUNCH to 30.0, PlanMeal.DINNER to 30.0, PlanMeal.SNACKS to 30.0))
        assertEquals(2000, t.values.sum()); assertEquals(500, t[PlanMeal.LUNCH])
        val plan = MealPlanMath.fromProfile(deb, PlanActivity.LIGHT, PlanGoal.MAINTAIN)!!
        assertEquals(plan.kcal, plan.meals.values.sum())
    }

    @Test fun customBlankMacroIsBalanced() {
        val base = MealPlanMath.fromProfile(deb, PlanActivity.LIGHT, PlanGoal.MAINTAIN)!!
        val c = MealPlanMath.custom(base, 2000, 150, null, 60, 65.0, 1L)
        assertEquals(MealPlan.SRC_CUSTOM, c.source)
        assertEquals(215, c.carbsG) // (2000 - 600 - 540) / 4 = 215
        assertEquals(2000, c.meals.values.sum())
    }

    @Test fun coachPlanKeepsMealsThatAddUp() {
        val p = MealPlanMath.fromCoach(2200, 140, 240, 70, mapOf("breakfast" to 550, "lunch" to 750, "dinner" to 700, "snacks" to 200), "Lose", null, 65.0, 1L)
        assertEquals(750, p.mealKcal(PlanMeal.LUNCH)); assertEquals(PlanGoal.LOSE, p.goal); assertEquals(MealPlan.SRC_COACH, p.source)
        // meals that don't add up (±15 %) are re-split by the default fractions
        val q = MealPlanMath.fromCoach(2000, 0, 0, 0, mapOf("breakfast" to 100), null, null, 65.0, 1L)
        assertEquals(500, q.mealKcal(PlanMeal.BREAKFAST)); assertTrue(q.proteinG > 0)
    }

    private fun at(d: LocalDate, h: Int, m: Int = 0) = ZonedDateTime.of(d.atTime(h, m), zone).toInstant().toEpochMilli()

    @Test fun dayVsPlanAttributesUnknownByClock() {
        val d = LocalDate.of(2026, 11, 1)
        val plan = MealPlanMath.fromProfile(deb, PlanActivity.LIGHT, PlanGoal.MAINTAIN)!!
        val meals = listOf(
            MealPlanMath.Logged(at(d, 8), MealType.UNKNOWN, 400.0, 20.0, 50.0, 10.0),
            MealPlanMath.Logged(at(d, 13), MealType.LUNCH, 650.0, 35.0, 70.0, 20.0),
            MealPlanMath.Logged(at(d, 16, 30), MealType.UNKNOWN, 150.0, 5.0, 20.0, 5.0),
            MealPlanMath.Logged(at(d, 21), MealType.UNKNOWN, 700.0, 40.0, 60.0, 25.0),
            MealPlanMath.Logged(at(d.minusDays(1), 21), MealType.DINNER, 900.0, null, null, null),
        )
        val day = MealPlanMath.day(d, plan, meals, zone)
        assertEquals(1900.0, day.kcal, 0.0); assertEquals(4, day.meals)
        assertEquals(400.0, day.slots.first { it.meal == PlanMeal.BREAKFAST }.loggedKcal, 0.0)
        assertEquals(150.0, day.slots.first { it.meal == PlanMeal.SNACKS }.loggedKcal, 0.0)
        assertEquals(700.0, day.slots.first { it.meal == PlanMeal.DINNER }.loggedKcal, 0.0)
        assertEquals(310, day.remainingKcal)
        assertEquals(900.0, MealPlanMath.day(d.minusDays(1), plan, meals, zone).kcal, 0.0)
    }

    @Test fun verdicts() {
        assertEquals("On plan", MealPlanMath.verdict(2100.0, 2210))
        assertEquals("410 under", MealPlanMath.verdict(1800.0, 2210))
        assertEquals("290 over", MealPlanMath.verdict(2500.0, 2210))
    }

    @Test fun historyKeepsYesterdaysPlan() {
        val d = LocalDate.of(2026, 11, 1)
        val a = MealPlanMath.fromProfile(deb, PlanActivity.LIGHT, PlanGoal.MAINTAIN)!!
        val b = MealPlanMath.fromProfile(deb, PlanActivity.LIGHT, PlanGoal.LOSE)!!
        val h = PlanHistory().with(d.minusDays(5), a).with(d, b)
        assertEquals(a.kcal, h.planFor(d.minusDays(1))!!.kcal)
        assertEquals(b.kcal, h.planFor(d)!!.kcal)
        assertNull(h.planFor(d.minusDays(9)))
        val back = PlanHistory.decode(h.encode())
        assertEquals(h.entries.map { it.first }, back.entries.map { it.first })
        assertEquals(b, back.current!!.copy())
        assertNotNull(PlanHistory.decode("garbage"))
        assertTrue(PlanHistory.decode("garbage").entries.isEmpty())
    }
}
