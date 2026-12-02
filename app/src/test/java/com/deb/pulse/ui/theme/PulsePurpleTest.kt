package com.deb.pulse.ui.theme

import androidx.compose.ui.graphics.Color
import com.deb.pulse.ui.fx.Atmo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.3.8: the base Pulse theme takes the onboarding welcome's sunset purple (Deb, 3 Nov). */
class PulsePurpleTest {
    private val p = Presets.PulseDefault
    private val v = Presets.PulseV09
    private val pp = Presets.PulsePurple
    private fun hue(c: Color) = ColorMath.toLch(c).h

    @Test fun onlyTheTealTokensChange() {
        // put the five recoloured tokens back and the preset is the v0.9 look exactly
        val back = p.copy(metric = p.metric.copy(coach = v.metric.coach, strain = v.metric.strain),
            atmos = p.atmos.copy(recovery = v.atmos.recovery, sky = p.atmos.sky.copy(recovery = v.atmos.sky.recovery)), brand = v.brand)
        assertEquals(v, back)
        assertNotEquals(v.atmos.recovery, p.atmos.recovery)
        assertNotEquals(v.brand, p.brand)
    }

    @Test fun recoveryStateColoursAreUntouched() {
        assertEquals(v.atmos.recoveryMid, p.atmos.recoveryMid)
        assertEquals(v.atmos.recoveryLow, p.atmos.recoveryLow)
        assertEquals(v.atmos.sky.recoveryLow, p.atmos.sky.recoveryLow)
        assertEquals(v.metric.recovery, p.metric.recovery)
        assertEquals(v.hue, p.hue)
        assertEquals(v.status, p.status)
    }

    @Test fun usesTheOnboardingColours() {
        assertEquals(com.deb.pulse.ui.onboard.OnboardBrand.stops[0].second, pp.Violet)
        assertEquals(com.deb.pulse.ui.onboard.OnboardBrand.stops[1].second, pp.Plum)
        assertEquals(com.deb.pulse.ui.onboard.GlassBreath.Violet, pp.GlassViolet)
        assertEquals(pp.Violet, p.atmos.recovery.mid)
        assertEquals(pp.Violet, p.brand.deep)
    }

    @Test fun mostlyPurpleWithASunsetAccent() {
        // purple family (OKLCH hue ~275-310) for the main fields, warm plum / rose (~320-360) for halos + lower band
        listOf(p.atmos.recovery.hi, p.atmos.recovery.mid, p.brand.hi, p.brand.mid, p.brand.deep, p.brand.glow, p.metric.coach, p.atmos.sky.recovery)
            .forEach { assertTrue("${ColorMath.hex(it)} hue ${hue(it)}", hue(it) in 270.0..312.0) }
        listOf(p.atmos.recovery.glow, p.atmos.recovery.deep).forEach { assertTrue("${ColorMath.hex(it)} hue ${hue(it)}", hue(it) in 320.0..360.0) }
        // and no teal left in the recoloured tokens (v0.9 teal sits at ~165-185)
        listOf(p.atmos.recovery.hi, p.atmos.recovery.mid, p.atmos.recovery.deep, p.atmos.recovery.glow, p.brand.hi, p.brand.mid, p.brand.glow, p.metric.coach, p.metric.strain)
            .forEach { assertTrue(ColorMath.hueDistance(hue(it), 175.0) > 60.0) }
    }

    @Test fun contrastHolds() {
        val page = p.surface.page; val tile = p.surface.tile
        // accents used as text reach AA on the page and tiles
        listOf(p.brand.glow, p.metric.coach, p.metric.strain).forEach {
            assertTrue(ColorMath.contrast(it, page) >= 4.5); assertTrue(ColorMath.contrast(it, tile) >= 4.5)
        }
        // primary buttons (brand hi → mid) keep a dark label at AA on every stop
        val stops = p.buttonStops(p.brand)
        assertTrue(stops.all { ColorMath.contrast(p.text.ink, it) >= 4.5 })
        // white hero numerals over the brightest hero field: large-text AA
        assertTrue(ColorMath.contrast(Color.White, p.atmos.recovery.hi) >= 3.0)
        // white label on the dock pill / card bottoms
        assertTrue(ColorMath.contrast(Color.White, p.atmos.recovery.mid) >= 4.5)
        assertTrue(ColorMath.contrast(Color.White, p.atmos.recovery.deep) >= 4.5)
    }

    @Test fun staticTealMapsToPurpleOnlyUnderPulse() {
        assertEquals(p.atmos.recovery, Presets.mapStatic(p, Atmo.Recovery))
        assertSame(Atmo.Strain, Presets.mapStatic(p, Atmo.Strain))
        Presets.all.filter { it.id != Presets.PULSE }.forEach { t -> assertSame(Atmo.Recovery, Presets.mapStatic(t, Atmo.Recovery)) }
        assertEquals(p.atmos.recovery, p.active(Atmo.Recovery))
        assertEquals(p.brand, p.active(null))
    }

    @Test fun derivedPresetsStillToneFromTheV09Look() {
        // ThemeFactory reads PulseV09, so none of the other presets picks up the purple
        Presets.all.filter { it.id != Presets.PULSE && it.id != Presets.CYBERPUNK && !it.look.saturatedPage && it.look.pageInk == null }.forEach { t ->
            assertTrue("${t.name}", ColorMath.hueDistance(hue(t.atmos.recovery.mid), hue(v.atmos.recovery.mid)) < 20.0)
        }
    }
}
