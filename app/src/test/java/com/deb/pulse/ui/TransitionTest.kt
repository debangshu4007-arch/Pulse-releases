package com.deb.pulse.ui

import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.DetailRoute
import com.deb.pulse.ui.screens.inProgress
import com.deb.pulse.ui.screens.metricSpec
import com.deb.pulse.ui.screens.paletteName
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.screens.todayValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** v0.7: the detail page opens in exactly the tapped card's palette, and both show one value. */
class TransitionTest {
    private val zone = ZoneId.systemDefault()
    private val scores = ScoreEngine.computeAll(DemoData.generate(40, zone), UserProfile(), zone).takeLast(30)
    private val d = scores.last()

    @Test fun routeCarriesThePaletteOfTheCard() {
        Detail.entries.forEach { det ->
            val name = paletteName(det, d)
            val r = DetailRoute.encode(det, name)
            val (back, pal) = DetailRoute.decode(r)!!
            assertEquals(det, back)
            assertEquals(name, pal)
            // What the page draws (hero + shared container) is exactly the card's palette.
            assertEquals(paletteOf(det, d), Atmo.byName(pal))
        }
        assertNull(DetailRoute.decode("w:123"))
        assertEquals(Detail.STRAIN to null, DetailRoute.decode("detail:STRAIN")) // old route still opens
    }

    @Test fun recoveryPaletteFollowsTheScoreBand() {
        assertEquals(Atmo.Recovery, paletteOf(Detail.RECOVERY, d.copy(recovery = d.recovery.copy(score = 80))))
        assertEquals(Atmo.RecoveryMid, paletteOf(Detail.DRIVERS, d.copy(recovery = d.recovery.copy(score = 43))))
        assertEquals(Atmo.RecoveryLow, paletteOf(Detail.RECOVERY, d.copy(recovery = d.recovery.copy(score = 12))))
        listOf(Atmo.Recovery, Atmo.Strain, Atmo.Sleep, Atmo.Dusk, Atmo.Rest, Atmo.Sunset, Atmo.Train, Atmo.Age, Atmo.Xray)
            .forEach { assertEquals(it, Atmo.byName(Atmo.nameOf(it))) }
    }

    @Test fun pageOverridesItsDefaultPaletteWithTheCards() {
        val spec = metricSpec(Detail.HRV, d, scores, null, DemoData.coverage, UserProfile())
        spec.atmos = paletteOf(Detail.HRV, d)
        assertEquals(Atmo.Dusk, spec.atmos)
    }

    @Test fun cardAndDetailShareOneValue() {
        Detail.entries.forEach { det ->
            val spec = metricSpec(det, d, scores, null, DemoData.coverage, UserProfile())
            val v = todayValue(det, d)
            if (det != Detail.DEBT) assertEquals("$det", v, spec.value)
            v?.let { assertTrue("$det must never show 0 or less as a value", it > 0 || det == Detail.DEBT || det == Detail.STRAIN) }
        }
        // 0 bpm counts as missing.
        assertNull(todayValue(Detail.HR, d.copy(strain = d.strain.copy(maxHr = 0.0), hrDayMax = null)))
        assertNotNull(todayValue(Detail.HR, d.copy(strain = d.strain.copy(maxHr = 0.0), hrDayMax = 131.0)))
    }

    @Test fun dayInProgressHasNoVerdictAndFullDayBaselines() {
        val now = d.date.atTime(10, 50)
        assertTrue(inProgress(d, now))
        assertFalse(inProgress(d, d.date.plusDays(1).atTime(8, 0)))
        listOf(Detail.STRAIN, Detail.HR, Detail.STEPS).forEach { assertTrue(metricSpec(it, d, scores, null, DemoData.coverage, UserProfile()).cumulative) }
        assertFalse(metricSpec(Detail.HRV, d, scores, null, DemoData.coverage, UserProfile()).cumulative)
        // Partial earlier days (< 16 h HR) are left out of the cumulative baselines.
        val partial = scores.mapIndexed { i, s -> if (i % 2 == 0) s.copy(strain = s.strain.copy(coverageMin = 120.0, maxHr = 90.0)) else s.copy(strain = s.strain.copy(coverageMin = 1000.0)) }
        val b = com.deb.pulse.ui.screens.baselineOf(partial, partial.last(), fullDay = true) { todayValue(Detail.HR, it) }
        assertNotNull(b)
        assertTrue(b!!.n <= partial.size / 2)
    }
}
