package com.deb.pulse.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeRevealTest {
    @Test fun overlayFadesOutMonotonically() {
        assertEquals(1f, ThemeReveal.overlayAlpha(0), 0f)
        assertEquals(0f, ThemeReveal.overlayAlpha(ThemeReveal.CROSSFADE_MS), 0f)
        assertEquals(0f, ThemeReveal.overlayAlpha(10_000), 0f)
        var last = 1f
        for (ms in 0..ThemeReveal.CROSSFADE_MS step 10) { val a = ThemeReveal.overlayAlpha(ms); assertTrue(a <= last); last = a }
        assertTrue("ease-out: past half-way by a third of the time", ThemeReveal.overlayAlpha(ThemeReveal.CROSSFADE_MS / 3) < 0.5f)
    }

    @Test fun staggerIsCapped() {
        assertEquals(0L, ThemeReveal.staggerDelay(0))
        assertEquals(90L, ThemeReveal.staggerDelay(2))
        assertEquals(8 * ThemeReveal.STAGGER_MS, ThemeReveal.staggerDelay(40))
    }

    @Test fun snapIsOneShotAndExpires() {
        ThemeSwitch.requestSnap(1_000)
        assertTrue(ThemeSwitch.consumeSnap(1_200))
        assertFalse(ThemeSwitch.consumeSnap(1_300))
        ThemeSwitch.requestSnap(1_000)
        assertFalse(ThemeSwitch.consumeSnap(2_500))
        assertFalse(ThemeSwitch.consumeSnap(2_600))
    }
}
