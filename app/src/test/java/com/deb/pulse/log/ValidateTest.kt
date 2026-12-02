package com.deb.pulse.log

import com.deb.pulse.log.LogFixtures.NOW
import com.deb.pulse.log.LogFixtures.T0
import com.deb.pulse.log.LogFixtures.full
import com.deb.pulse.log.LogFixtures.minimal
import com.deb.pulse.log.LogFixtures.rec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ValidateTest {
    private fun errs(p: LogPayload) = Validate.payload(p).errors.map { it.field }
    private fun warns(p: LogPayload) = Validate.payload(p).warnings.map { it.field }

    @Test fun fixturesAreValid() {
        (full + minimal).forEach { p ->
            if (p is Ecg && p.attachmentIds.isEmpty()) return@forEach
            assertEquals(p.toString(), emptyList<Issue>(), Validate.payload(p).errors)
            assertEquals(p.toString(), emptyList<Issue>(), Validate.record(rec(p), NOW).errors)
        }
    }

    @Test fun water() {
        assertEquals(listOf("ml"), errs(Water(0.0)))
        assertEquals(listOf("ml"), errs(Water(6000.0)))
        assertEquals(listOf("ml"), errs(Water(Double.NaN)))
        assertTrue(errs(Water(1.0)).isEmpty() && errs(Water(5000.0)).isEmpty())
        assertEquals(listOf("ml"), warns(Water(2500.0)))
    }

    @Test fun weightAndBody() {
        assertEquals(listOf("kg"), errs(Weight(19.9)))
        assertEquals(listOf("kg"), errs(Weight(351.0)))
        assertTrue(errs(Weight(20.0)).isEmpty())
        assertEquals(listOf("bodyFatPct"), errs(Weight(70.0, bodyFatPct = 80.0)))
        assertEquals(listOf("waterPct"), errs(Weight(70.0, waterPct = 10.0)))
        assertEquals(listOf("leanKg"), errs(Weight(70.0, leanKg = 70.0)))
        assertEquals(listOf("cm"), errs(Height(40.0)))
        assertEquals(listOf("cm"), errs(Height(300.0)))
        assertEquals(listOf("cm"), warns(Height(100.0)))
        assertEquals(listOf("pct"), errs(BodyFat(1.0)))
        assertEquals(listOf("pct"), errs(BodyFat(Double.POSITIVE_INFINITY)))
    }

    @Test fun bloodPressure() {
        assertTrue(errs(Bp(120, 80)).isEmpty())
        assertEquals(listOf("dia"), errs(Bp(80, 120)))     // swapped
        assertEquals(listOf("dia"), errs(Bp(90, 90)))
        assertEquals(listOf("sys"), errs(Bp(300, 90)))
        assertEquals(listOf("dia"), errs(Bp(120, 20)))
        assertEquals(listOf("pulse"), errs(Bp(120, 80, 300)))
        assertEquals(listOf("dia"), warns(Bp(100, 95)))
        assertEquals(listOf("sys"), warns(Bp(185, 100)))
        assertEquals(listOf("sys"), warns(Bp(170, 125)))
    }

    @Test fun meal() {
        assertEquals(listOf("items"), errs(Meal()))
        assertTrue(errs(Meal(totals = MealTotals(kcal = 400.0))).isEmpty())     // totals only is fine
        assertTrue(errs(Meal(items = listOf(MealItem(" ")))).contains("items[0].name"))
        assertTrue(errs(Meal(items = listOf(MealItem("x", kcal = 6000.0)))).contains("items[0].kcal"))
        assertTrue(errs(Meal(items = listOf(MealItem("x", proteinG = -1.0)))).contains("items[0].proteinG"))
        assertTrue(errs(Meal(items = listOf(MealItem("x", confidence = 1.2)))).contains("items[0].confidence"))
        assertTrue(errs(Meal(items = List(41) { MealItem("f$it") })).contains("items"))
        // macros 4/4/9 = 4*10+4*10+9*10 = 170 vs 600 kcal → warning
        assertEquals(listOf("totals.kcal"), warns(Meal(totals = MealTotals(600.0, 10.0, 10.0, 10.0))))
        assertTrue(warns(LogFixtures.fullMeal).isEmpty())
        // totals derived from items when not given
        assertEquals(440.0, Meal(items = listOf(MealItem("a", kcal = 230.0), MealItem("b", kcal = 210.0), MealItem("c"))).effectiveTotals.kcal!!, 0.0)
    }

    @Test fun supplementCheckInEcgMindfulness() {
        assertEquals(listOf("name"), errs(Supplement("")))
        assertEquals(listOf("unit"), errs(Supplement("Iron", dose = 65.0)))
        assertEquals(listOf("dose"), errs(Supplement("Iron", dose = 0.0, unit = "mg")))
        assertEquals(listOf("energy"), errs(CheckIn()))
        assertEquals(listOf("energy", "stress"), errs(CheckIn(energy = 0, stress = 6)))
        assertEquals(listOf("alcoholUnits"), errs(CheckIn(alcoholUnits = 50.0)))
        assertEquals(listOf("tags"), errs(CheckIn(tags = listOf("Jet Lag"))))
        assertTrue(errs(CheckIn(tags = listOf("jet_lag"))).isEmpty())
        assertTrue(errs(CheckIn(illness = false)).isEmpty())
        assertEquals(listOf("vendorResult"), warns(Ecg()))
        assertTrue(errs(Ecg()).isEmpty())
        assertEquals(listOf("minutes"), errs(Mindfulness(MeditationMode.CALM, 0.0, true)))
        assertEquals(listOf("minutes"), errs(Mindfulness(MeditationMode.CALM, 300.0, true)))
    }

    @Test fun tagNormalisation() {
        assertEquals("jet_lag", CheckIn.normalizeTag(" Jet  Lag! "))
        assertEquals(null, CheckIn.normalizeTag("  !! "))
        assertEquals(32, CheckIn.normalizeTag("a".repeat(50))!!.length)
        CheckIn.KNOWN_TAGS.forEach { assertEquals(it, CheckIn.normalizeTag(it)) }
    }

    @Test fun recordLevel() {
        val r = rec(Water(250.0))
        assertTrue(Validate.record(r, NOW).ok)
        assertFalse(Validate.record(r.copy(ts = NOW + 10 * 60_000), NOW).ok)
        assertTrue(Validate.record(r.copy(ts = NOW + 4 * 60_000), NOW).ok)       // clock slack
        assertFalse(Validate.record(r.copy(ts = 1000L), NOW).ok)
        assertFalse(Validate.record(r.copy(endTs = r.ts - 1), NOW).ok)
        assertFalse(Validate.record(r.copy(zoneOffsetSec = 20 * 3600), NOW).ok)
        assertFalse(Validate.record(r.copy(confidence = 2.0), NOW).ok)
        assertFalse(Validate.record(r.copy(notes = "x".repeat(2001)), NOW).ok)
        // AI estimates are only a meal source
        assertEquals(listOf("sourceType"), Validate.record(r.copy(sourceType = SourceType.AI_ESTIMATE_EDITED), NOW).errors.map { it.field })
        assertTrue(Validate.record(rec(LogFixtures.fullMeal, src = SourceType.AI_ESTIMATE_EDITED), NOW).ok)
        // supplements are local only, never imported
        assertFalse(Validate.record(rec(Supplement("x")).copy(sourceType = SourceType.IMPORTED_HC, sourceRef = "r"), NOW).ok)
        assertFalse(Validate.record(rec(Weight(70.0), src = SourceType.IMPORTED_HC).copy(sourceRef = null), NOW).ok)
        assertTrue(Validate.record(rec(Weight(70.0), T0, SourceType.IMPORTED_GH), NOW).ok)
    }
}
