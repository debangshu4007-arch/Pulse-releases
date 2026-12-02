package com.deb.pulse.log

import com.deb.pulse.log.LogFixtures.IST
import com.deb.pulse.log.LogFixtures.NOW
import com.deb.pulse.log.LogFixtures.T0
import com.deb.pulse.log.LogFixtures.full
import com.deb.pulse.log.LogFixtures.rec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class ModelTest {
    @Test fun catalogueCoversEveryKeyOnce() {
        MetricKey.entries.forEach { assertEquals(it, Catalogue.of(it).key) }
        assertEquals(Catalogue.all.size, Catalogue.all.map { it.id }.toSet().size)
        assertEquals(Catalogue.WATER, Catalogue.byId("water")); assertNull(Catalogue.byId("nope"))
        // HC writable set (AUDIT §B mapping + mindfulness)
        assertEquals(setOf(MetricKey.MEAL, MetricKey.WATER, MetricKey.WEIGHT, MetricKey.HEIGHT, MetricKey.BODY_FAT, MetricKey.BP, MetricKey.MINDFULNESS),
            MetricKey.entries.filter { Catalogue.of(it).hcWritable }.toSet())
        Catalogue.all.filter { !it.isDerived }.forEach { assertTrue(it.id, SourceType.MANUAL in it.allowedSources) }
        assertEquals(listOf(Catalogue.MEAL, Catalogue.WATER), Catalogue.inCategory(MetricCategory.NUTRITION))
    }

    @Test fun primaryValues() {
        val expect = mapOf(
            MetricKey.MEAL to (440.0 to "kcal"), MetricKey.WATER to (500.0 to "ml"), MetricKey.WEIGHT to (72.4 to "kg"),
            MetricKey.HEIGHT to (178.0 to "cm"), MetricKey.BODY_FAT to (18.2 to "%"), MetricKey.BP to (122.0 to "mmHg"),
            MetricKey.ECG to (66.0 to "bpm"), MetricKey.SUPPLEMENT to (1000.0 to "IU"), MetricKey.CHECKIN to (4.0 to null),
            MetricKey.MINDFULNESS to (10.0 to "min"),
        )
        full.forEach { p -> assertEquals(p.key.name, expect[p.key], p.primaryValue()); assertEquals(expect[p.key], rec(p).let { it.value to it.unit }) }
    }

    @Test fun createFillsDerivedFields() {
        val r = rec(Mindfulness(MeditationMode.CALM, 12.5, true))
        assertEquals(T0 + 750_000, r.endTs)
        assertEquals(19800, r.zoneOffsetSec)
        assertEquals(LocalDate.of(2026, 10, 28), r.localDate(ZoneOffset.UTC))
        assertEquals("Pulse", r.sourceName); assertEquals("Manual", r.sourceLabel)
        assertNull(rec(Water(1.0)).endTs)
        try { LogRecords.create(Water(1.0), T0, NOW, IST, SourceType.IMPORTED_HC); fail() } catch (e: IllegalArgumentException) {}
        try { r.copy(metricKey = MetricKey.WATER); fail() } catch (e: IllegalArgumentException) {}
        assertTrue(LogIds.newId() != LogIds.newId())
    }

    @Test fun hcBookkeeping() {
        val w = rec(Weight(70.0), id = "abc")
        assertEquals("pulse-log-abc", w.hcClientIdFor)
        assertTrue(w.needsHcWrite)
        val synced = w.copy(hcClientId = w.hcClientIdFor, hcSyncedVersion = w.updatedAt)
        assertFalse(synced.needsHcWrite)
        val edited = synced.edit(Weight(70.5), now = synced.updatedAt)   // same clock: still bumps
        assertTrue(edited.updatedAt > synced.updatedAt); assertTrue(edited.needsHcWrite)
        assertEquals(70.5, edited.value!!, 0.0)
        assertFalse(rec(Supplement("x")).needsHcWrite)                          // local only
        assertFalse(rec(Weight(70.0), src = SourceType.IMPORTED_HC).needsHcWrite) // never write imports back
        val del = synced.softDelete(NOW + 5)
        assertTrue(del.isDeleted && del.needsHcDelete && !del.needsHcWrite)
        assertFalse(rec(Weight(70.0)).softDelete(NOW).needsHcDelete)            // never written: hard delete at once
    }

    @Test fun ownHcRecordDetection() {
        assertTrue(LogIds.isOwnHcRecord("pulse-log-1", "com.google.android.apps.fitness"))
        assertTrue(LogIds.isOwnHcRecord(null, "com.deb.pulse"))
        assertFalse(LogIds.isOwnHcRecord("pulse-123", "com.fitbit"))   // workout ids are a different prefix
        assertFalse(LogIds.isOwnHcRecord(null, null))
        assertEquals("abc", LogIds.idFromHcClientId("pulse-log-abc")); assertNull(LogIds.idFromHcClientId("x"))
        assertEquals("imp:hc-9", LogRecords.imported(Water(1.0), T0, null, null, SourceType.IMPORTED_HC, "hc-9", "Fitbit", NOW).id)
    }

    @Test fun editShiftsEndWithTimeAndMindfulnessRecomputes() {
        val m = rec(Mindfulness(MeditationMode.FOCUS, 10.0, true))
        val moved = m.edit(Mindfulness(MeditationMode.FOCUS, 20.0, true), NOW + 1, ts = T0 + 60_000)
        assertEquals(T0 + 60_000 + 1_200_000, moved.endTs)
    }

    @Test fun forkImportAsManual() {
        val imp = rec(Weight(70.0), src = SourceType.IMPORTED_GH, id = "x")
        val fork = imp.forkAsManual(Weight(69.5), NOW + 10, newId = "m1")
        assertEquals("m1", fork.id); assertEquals(SourceType.MANUAL, fork.sourceType); assertEquals(imp.id, fork.supersedes)
        assertNull(fork.sourceRef); assertTrue(fork.needsHcWrite)
        try { rec(Weight(70.0)).forkAsManual(Weight(1.0), NOW); fail() } catch (e: IllegalStateException) {}
        val h = LogHistory.collapse(listOf(imp, fork))
        assertEquals(listOf("m1"), h.map { it.record.id })
    }

    @Test fun historyDedupe() {
        val own = rec(Weight(72.4), T0, id = "own")
        val impSame = rec(Weight(72.43), T0 + 90_000, SourceType.IMPORTED_HC, id = "i1")     // within 2 min, ~equal
        val impDiff = rec(Weight(74.0), T0 + 30_000, SourceType.IMPORTED_HC, id = "i2")      // different value: shown
        val impLate = rec(Weight(72.4), T0 + 5 * 60_000, SourceType.IMPORTED_HC, id = "i3")  // outside window: shown
        val water = rec(Water(250.0), T0, id = "w")                                            // other metric
        val deleted = rec(Weight(72.4), T0, id = "d").softDelete(NOW)
        val h = LogHistory.collapse(listOf(impSame, impDiff, own, impLate, water, deleted))
        assertEquals(listOf("imp:ref-i3", "imp:ref-i2", "own", "w"), h.map { it.record.id }.let { ids -> ids.take(2) + ids.drop(2).sorted() })
        assertEquals(listOf("Fitbit"), h.first { it.record.id == "own" }.alsoIn)
        assertTrue(h.first { it.record.id == "imp:ref-i2" }.alsoIn.isEmpty())
    }

    @Test fun historyBpAndImportsOnly() {
        val a = rec(Bp(120, 80, 60), T0, SourceType.IMPORTED_HC, id = "a")
        val b = rec(Bp(120, 80, 70), T0 + 1000, SourceType.IMPORTED_GH, id = "b")   // same reading (pulse ignored)
        val h = LogHistory.collapse(listOf(a, b))
        assertEquals(1, h.size)
    }

    @Test fun scheduleDue() {
        val s = SupplementSchedule("s", "Iron", daysOfWeek = setOf(1, 3, 5), startDate = "2026-10-01", endDate = "2026-12-31")
        assertTrue(s.dueOn(LocalDate.of(2026, 10, 28)))   // Wednesday
        assertFalse(s.dueOn(LocalDate.of(2026, 10, 29)))  // Thursday
        assertFalse(s.dueOn(LocalDate.of(2026, 9, 30)))
        assertFalse(s.dueOn(LocalDate.of(2027, 1, 4)))
        assertTrue(SupplementSchedule("d", "Daily").dueOn(LocalDate.of(2026, 10, 29)))
        assertFalse(SupplementSchedule("p", "Paused", active = false).dueOn(LocalDate.of(2026, 10, 29)))
    }

    @Test fun mealTotals() {
        val t = MealTotals.of(listOf(MealItem("a", kcal = 100.0, proteinG = 5.0), MealItem("b", kcal = 50.0)))
        assertEquals(MealTotals(kcal = 150.0, proteinG = 5.0), t)
        assertTrue(MealTotals.of(emptyList()).isEmpty)
        // explicit empty totals fall back to items
        assertEquals(150.0, Meal(items = listOf(MealItem("a", kcal = 150.0)), totals = MealTotals()).effectiveTotals.kcal!!, 0.0)
    }
}
