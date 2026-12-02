package com.deb.pulse.score

import com.deb.pulse.data.DemoData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.math.abs

class PulseAgeTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val profile = UserProfile(age = 28)
    private val days90 = ScoreEngine.computeAll(DemoData.generate(90, zone), profile, zone)

    @Test fun calibratesUntil21Days() {
        val r = PulseAge.compute(days90.takeLast(12), profile)
        assertTrue(r.calibrating)
        assertEquals("Calibrating 12/21 days", r.calibrationText)
        assertNull(r.pace)
    }

    @Test fun ninetyDaysGivesBoundedEstimate() {
        val r = PulseAge.compute(days90, profile)
        assertFalse(r.calibrating)
        val d = assertNotNull(r.deltaYears).let { r.deltaYears!! }
        assertTrue(abs(d) <= PulseAge.TOTAL_CAP)
        assertEquals(28 + d, r.pulseAge!!, 1e-9)
        r.factors.filter { it.hasData }.forEach { assertTrue(it.factor.name, abs(it.years!!) <= it.factor.cap + 1e-9) }
        assertNotNull(r.pace); assertTrue(r.pace!! in -1.0..3.0)
        // No VO2max source: that factor is missing, not invented.
        assertNull(r.factors.first { it.factor == PulseAge.Factor.VO2MAX }.years)
    }

    @Test fun hazardCurvesPointTheRightWay() {
        assertTrue(PulseAge.sleepHr(5.5) > PulseAge.sleepHr(7.5)); assertTrue(PulseAge.sleepHr(9.5) > PulseAge.sleepHr(7.5))
        assertTrue(PulseAge.interp(3000.0, PulseAge.STEPS) > 1.0); assertTrue(PulseAge.interp(10000.0, PulseAge.STEPS) < 1.0)
        assertEquals(1.0, PulseAge.interp(5801.0, PulseAge.STEPS), 1e-9)
        assertTrue(PulseAge.interp(150.0, PulseAge.MODERATE) < PulseAge.interp(0.0, PulseAge.MODERATE))
        assertTrue(PulseAge.interp(45.0, PulseAge.STRENGTH) < 1.0); assertTrue(PulseAge.interp(240.0, PulseAge.STRENGTH) > 1.0)
        assertTrue(PulseAge.rhrHr(80.0) > 1.0); assertTrue(PulseAge.rhrHr(50.0) < 1.0)
        assertTrue(PulseAge.vo2Hr(55.0, 28, Sex.MALE) < 1.0)
        // ~9 % risk per year of age.
        assertEquals(1.0, PulseAge.years(1.09), 1e-9)
    }

    @Test fun strengthMinutesLowerTheEstimate() {
        val none = PulseAge.compute(days90, profile)
        val some = PulseAge.compute(days90, profile, days90.filter { it.date.dayOfWeek.value in listOf(1, 4) }.associate { it.date to 30.0 })
        val s0 = none.factors.first { it.factor == PulseAge.Factor.STRENGTH }.years ?: 0.0
        val s1 = some.factors.first { it.factor == PulseAge.Factor.STRENGTH }.years!!
        assertTrue(s1 < s0)
    }

    @Test fun summaryIsNumbersOnly() {
        val j = PulseAge.summary(PulseAge.compute(days90, profile))
        assertEquals(28, j.getInt("chronological_age"))
        assertTrue(j.getString("note").contains("not medical advice"))
    }
}
