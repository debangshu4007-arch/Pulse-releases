package com.deb.pulse.ui.dash

import com.deb.pulse.log.BmiBand
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.Water
import com.deb.pulse.med.MedMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class TodayLogsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 10, 28)
    private val t = TodayFixtures.logs(today, zone)

    @Test fun waterSumsTodayAndKeepsAWeek() {
        assertEquals(1500.0, t.water.ml, 1e-9)
        assertEquals(5, t.water.glasses)
        assertEquals(7, t.water.last7.size)
        assertEquals(1500.0, t.water.last7.last(), 1e-9)
        assertEquals(2100.0, t.water.last7.first(), 1e-9)
        assertEquals(0.6f, t.water.fraction, 1e-6f)
    }

    @Test fun weightTrendAndBmiUseAsiaPacificByDefault() {
        val w = t.weight!!
        assertEquals(72.4, w.kg, 1e-9) // a slow cut: 73.4 three weeks ago -> 72.4 today
        assertEquals(-0.3, w.delta7!!, 1e-6) // vs 6 days ago (72.7), the reading closest to 7 days back
        assertEquals(7, w.series.size)
        assertNotNull(w.bmi)
        assertEquals(22.9, w.bmi!!.rounded, 1e-9)
        assertEquals(BmiCutoffs.ASIA_PACIFIC, w.bmi!!.cutoffs)
        assertEquals(BmiBand.HEALTHY, w.bmi!!.band)
        // 74 kg at 178 cm = 23.4: above range in Asia-Pacific (>= 23), in range for WHO (< 25)
        val heavier = TodayFixtures.records(today, zone) + LogRecords.create(com.deb.pulse.log.Weight(74.0), TodayFixtures.at(today, 9, 0, zone), 0L, id = "w74")
        val ap = TodayLogs.from(heavier, emptyList(), emptyList(), today, zone)
        val who = TodayLogs.from(heavier, emptyList(), emptyList(), today, zone, bmiCutoffs = BmiCutoffs.WHO)
        assertEquals(BmiBand.OVER, ap.weight!!.bmi!!.band)
        assertEquals(BmiBand.HEALTHY, who.weight!!.bmi!!.band)
    }

    @Test fun mealsTotalsAndOrder() {
        assertEquals(3, t.meals.entries.size)
        assertEquals(1405.0, t.meals.kcal!!, 1e-9)
        assertEquals(69.3, t.meals.proteinG!!, 1e-9)
        assertEquals("Masala oats, Banana", t.meals.entries.first().title)
    }

    @Test fun supplementsDueTakenOpen() {
        assertEquals(3, t.supplements.due)
        assertEquals(2, t.supplements.taken)
        assertEquals(listOf("Magnesium"), t.supplements.open)
        assertTrue(t.supplements.hasSchedules)
    }

    @Test fun latestReadings() {
        assertEquals(118, t.bp!!.value.sys)
        assertEquals("Sinus rhythm", t.ecg!!.value.vendorResult)
        assertEquals(4, t.checkin!!.value.energy)
    }

    @Test fun meditationStreakAndSuggestion() {
        val m = t.med!!
        assertEquals(5, m.currentStreak)
        assertTrue(m.doneToday)
        assertEquals(47, m.weekMinutes)
        assertEquals(MedMode.CALM, t.medSuggest)
        assertEquals(MedMode.SLEEP, TodayLogs.suggestMode(LocalTime.of(22, 30), 80))
        assertEquals(MedMode.RECOVERY, TodayLogs.suggestMode(LocalTime.of(15, 0), 20))
        assertEquals(MedMode.FOCUS, TodayLogs.suggestMode(LocalTime.of(8, 0), 80))
    }

    @Test fun emptyEverything() {
        val e = TodayLogs.from(emptyList(), emptyList(), emptyList(), today, zone)
        assertEquals(0.0, e.water.ml, 0.0)
        assertNull(e.weight); assertNull(e.bp); assertNull(e.ecg); assertNull(e.checkin); assertNull(e.med)
        assertTrue(e.meals.entries.isEmpty())
        assertEquals(0, e.supplements.due)
    }

    @Test fun deletedAndYesterdayIgnoredForToday() {
        val now = TodayFixtures.at(today, 12, 0, zone)
        val gone = LogRecords.create(Water(900.0), now, now, id = "x").softDelete(now + 1)
        val y = LogRecords.create(Water(400.0), TodayFixtures.at(today.minusDays(1), 23, 50, zone), now, id = "y")
        val e = TodayLogs.from(listOf(gone, y), emptyList(), emptyList(), today, zone)
        assertEquals(0.0, e.water.ml, 0.0)
        assertEquals(400.0, e.water.last7[5], 1e-9)
    }

    @Test fun routes() {
        assertEquals("quicklog:WATER", DashRoutes.quickLog("WATER"))
        assertEquals("log:WATER", DashRoutes.of(CardRegistry["water"]!!))
        assertNull(DashRoutes.of(CardRegistry["hr"]!!))
        assertEquals("meditation:start:calm", DashRoutes.startMeditation(MedMode.CALM.id))
    }
}
