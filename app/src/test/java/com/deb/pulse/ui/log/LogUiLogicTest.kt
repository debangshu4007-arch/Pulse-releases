package com.deb.pulse.ui.log

import com.deb.pulse.coach.MealEstimate
import com.deb.pulse.coach.MealItemEstimate
import com.deb.pulse.coach.MealTotals
import com.deb.pulse.log.Bp
import com.deb.pulse.log.DoseStatus
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.Meal
import com.deb.pulse.log.MealItem
import com.deb.pulse.log.MealType
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.Supplement
import com.deb.pulse.log.SupplementSchedule
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.log.Validate
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Pure logic behind the v0.9 log UI (meal review draft, routes, dose slots, display text). */
class LogUiLogicTest {
    private val ist = ZoneId.of("Asia/Kolkata")
    private val now = 1_793_174_100_000L // Wed 2026-10-28 13:25 IST

    private fun est() = MealEstimate(
        listOf(
            MealItemEstimate("Curry", "1 bowl", 250.0, 400.0, 30.0, 12.0, 25.0, confidence = 0.8),
            MealItemEstimate("Rice", "1 cup", 180.0, 300.0, 6.0, 60.0, 4.0, confidence = 0.6),
        ),
        MealTotals(9999.0, 1.0, 1.0, 1.0), 0.7, "oil unclear", partial = true, model = "glm-5.3-flash",
    )

    @Test fun draftFromEstimateSavesAsEditedAiWithDerivedTotals() {
        val d = MealDraft.fromEstimate(est(), MealType.LUNCH)
        assertTrue(d.fromAi); assertTrue(d.partial)
        assertEquals(SourceType.AI_ESTIMATE_EDITED, d.sourceType)
        assertEquals("high", MealDraft.fromEstimate(est().copy(overallConfidence = 0.8), MealType.LUNCH).confidenceWord)
        // totals are the items' sum, never the model's own (possibly inconsistent) total
        assertEquals(700.0, d.totals.kcal!!, 1e-9)
        val p = d.toPayload()
        assertEquals(MealType.LUNCH, p.mealType)
        assertNull(p.totals)
        assertEquals("glm-5.3-flash", p.aiModel)
        assertEquals(700.0, p.effectiveTotals.kcal!!, 1e-9)
        assertTrue(Validate.payload(p).errors.isEmpty())
    }

    @Test fun draftEditsAddRemoveAndUpdate() {
        var d = MealDraft.fromEstimate(est(), MealType.DINNER)
        val rice = d.items[1]
        d = d.update(rice.copy(kcal = 200.0, name = "Brown rice"))
        assertEquals(600.0, d.totals.kcal!!, 1e-9)
        d = d.remove(d.items[0].key)
        assertEquals(listOf("Brown rice"), d.toPayload().items.map { it.name })
        d = d.add()
        assertEquals(2, d.items.size)
        assertTrue(d.items.last().isBlank)
        assertEquals(1, d.toPayload().items.size) // blank rows are dropped on save
        // keys stay unique after remove + add
        assertEquals(d.items.size, d.items.map { it.key }.toSet().size)
        d = d.add(); assertEquals(3, d.items.map { it.key }.toSet().size)
    }

    @Test fun manualDraftNeedsAFoodBeforeSaving() {
        val d = MealDraft.manual(MealType.SNACK)
        assertFalse(d.canSave)
        assertEquals(SourceType.MANUAL, d.sourceType)
        val filled = d.update(d.items.first().copy(name = "Chai", kcal = 110.0))
        assertTrue(filled.canSave)
        assertNull(filled.toPayload().aiModel)
    }

    @Test fun draftOfExistingRecordRoundTrips() {
        val meal = Meal(MealType.BREAKFAST, listOf(MealItem("Idli", "3", kcal = 180.0), MealItem("Sambar", kcal = 120.0)), aiModel = "m")
        val d = MealDraft.of("id1", meal, SourceType.AI_ESTIMATE_EDITED, 0.5, "note")
        assertEquals("id1", d.recordId); assertTrue(d.fromAi); assertEquals("note", d.notes)
        assertEquals(meal.items, d.toPayload().items)
        assertEquals(3L, d.add().items.last().key)
    }

    @Test fun guessMealTypeByLocalTime() {
        fun at(h: Int, m: Int = 0) = LocalDate.of(2026, 10, 28).atTime(h, m).atZone(ist).toInstant().toEpochMilli()
        assertEquals(MealType.BREAKFAST, MealDraft.guessType(at(8), ist))
        assertEquals(MealType.LUNCH, MealDraft.guessType(at(13, 25), ist))
        assertEquals(MealType.SNACK, MealDraft.guessType(at(17), ist))
        assertEquals(MealType.DINNER, MealDraft.guessType(at(20, 30), ist))
        assertEquals(MealType.SNACK, MealDraft.guessType(at(1), ist))
    }

    @Test fun routesMatchDashboardTargets() {
        assertEquals("log:WATER", LogRoutes.history(MetricKey.WATER))
        assertEquals(MetricKey.WEIGHT, LogRoutes.keyOf("log:WEIGHT"))
        assertEquals(MetricKey.WEIGHT, LogRoutes.keyOf(LogRoutes.BMI))
        assertEquals(MetricKey.SUPPLEMENT, LogRoutes.keyOf(LogRoutes.SUPPLEMENTS))
        assertNull(LogRoutes.keyOf(LogRoutes.MEAL_PHOTO))
        assertNull(LogRoutes.keyOf("log:NOPE"))
        assertTrue(LogRoutes.isLog(LogRoutes.MEAL_MANUAL)); assertFalse(LogRoutes.isLog("chat"))
        // every dash-model quickLog key resolves to a route
        listOf("MEAL", "WATER", "WEIGHT", "BP", "SUPPLEMENT", "CHECKIN", "ECG").forEach { assertEquals(it, LogRoutes.keyOf("log:$it")!!.name) }
    }

    @Test fun doseSlotsFillInTimeOrderAndRespectDays() {
        val wed = LocalDate.of(2026, 10, 28)
        val omega = SupplementSchedule("s2", "Omega-3", times = listOf("20:00", "08:00"))
        val weekend = SupplementSchedule("s3", "Zinc", times = listOf("09:00"), daysOfWeek = setOf(6, 7))
        val paused = SupplementSchedule("s4", "Iron", times = listOf("10:00"), active = false)
        val anytime = SupplementSchedule("s5", "Creatine")
        val taken = LogRecords.create(Supplement("Omega-3", status = DoseStatus.TAKEN, scheduleId = "s2"), now - 3_600_000, now, ist)
        val slots = Doses.slots(listOf(omega, weekend, paused, anytime), listOf(taken), wed)
        assertEquals(listOf("08:00", "20:00", ""), slots.map { it.time })
        assertEquals(DoseStatus.TAKEN, slots[0].status)
        assertNull(slots[1].status)
        assertEquals("Creatine", slots[2].schedule.name)
    }

    @Test fun daysTextNamesCommonSets() {
        assertEquals("Daily", daysText(emptySet()))
        assertEquals("Weekdays", daysText(setOf(1, 2, 3, 4, 5)))
        assertEquals("Weekends", daysText(setOf(6, 7)))
        assertEquals("Mon Wed", daysText(setOf(3, 1)))
    }

    @Test fun displayTextUsesUnitsAndSources() {
        assertEquals("72.4" to "kg", LogText.value(Weight(72.4), UnitSystem.METRIC))
        assertEquals("159.6" to "lb", LogText.value(Weight(72.4), UnitSystem.IMPERIAL))
        assertEquals("128/82" to "mmHg", LogText.value(Bp(128, 82), UnitSystem.METRIC))
        assertEquals("Pulse 68", LogText.detail(Bp(128, 82, 68)))
        assertEquals("Coffee", LogText.detail(Water(250.0, "coffee")))
        val today = LocalDate.of(2026, 10, 28)
        val recs = listOf(LogRecords.create(Water(500.0), now - 3_600_000, now, ist), LogRecords.create(Water(750.0), now - 7_200_000, now, ist),
            LogRecords.create(Water(900.0), now - 30 * 3_600_000L, now, ist))
        assertEquals(Triple("1.25", "L", "today"), LogText.hero(MetricKey.WATER, recs, UnitSystem.METRIC, today, ist))
        assertEquals("1.25 L", LogText.dayTotal(MetricKey.WATER, recs.take(2), UnitSystem.METRIC))
        assertEquals(listOf(900.0, 1250.0), LogText.trend(MetricKey.WATER, recs, ist))
        assertEquals("Health Connect", LogRecords.imported(Water(250.0), now, null, 19800, SourceType.IMPORTED_HC, "r", "Health Connect", now).sourceLabel)
    }

    @Test fun formattingHelpers() {
        assertEquals("72.4", LogFmt.num(72.40, 1)); assertEquals("72", LogFmt.num(72.0, 1)); assertEquals("—", LogFmt.num(null))
        assertEquals("Jet lag", LogFmt.tag("jet_lag"))
        val f = RulerField("v", "KG", "kg", 0.1, 10, 30.0, 200.0, 1)
        assertEquals(72.5, f.snap(72.46), 1e-9); assertEquals(30.0, f.snap(5.0), 1e-9); assertEquals("72.5", f.show(72.5))
        assertTrue(LogFmt.whenText(now, now, ist).startsWith("Today "))
        assertTrue(LogFmt.whenText(now - 86_400_000L, now, ist).startsWith("Yesterday "))
    }
}
