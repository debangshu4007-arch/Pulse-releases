package com.deb.pulse.ui.med

import androidx.compose.ui.graphics.Color
import com.deb.pulse.med.MedMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.0 fix 2 + design review #9: the player's circle buttons use the meditation cards' gradient (lit = the session
 * card's Begin gradient, unlit = the card glass in the mode palette) with readable icons and a pressed state, and the
 * player keeps its text at AA on light palettes.
 */
class MedButtonTest {
    @Test fun glowLevelsAndPress() {
        val idle = MedButton.glow(lit = false, pressed = false)
        val lit = MedButton.glow(lit = true, pressed = false)
        assertTrue("unlit glass at card strength", idle in 0.3f..0.5f)
        assertTrue(lit > idle)
        for (l in listOf(false, true)) {
            assertTrue(MedButton.glow(l, true) > MedButton.glow(l, false))
            assertTrue(MedButton.glow(l, true) <= 1.35f)
        }
        assertEquals(MedButton.IDLE + MedButton.PRESS, MedButton.glow(false, true), 1e-6f)
    }

    /** Non-text UI needs 3:1 (WCAG 1.4.11): the icon on a lit button vs the gradient's centre, every mode. */
    @Test fun litIconContrastEveryMode() {
        MedMode.entries.forEach { m ->
            val a = MedTheme.of(m)
            val c = MedButton.contrast(MedButton.ink(a), MedButton.centre(a))
            assertTrue("${m.name}: ink on gradient = $c", c >= 3.0f)
        }
    }

    @Test fun glassIconContrastOnTheGlowAtPress() {
        // brightest the unlit glass gets under the icon: palette mid at 0.85 x press-boosted glow over the fill
        val base = Color(0xFF0B0B0D)
        MedMode.entries.forEach { m ->
            val a = MedTheme.of(m)
            val k = (0.85f * MedButton.glow(false, true)).coerceAtMost(1f) * 0.6f // the centre sits ~60 % up the radial
            val bg = Color(a.mid.red * k + base.red * (1 - k), a.mid.green * k + base.green * (1 - k), a.mid.blue * k + base.blue * (1 - k))
            val icon = MedButton.glassIcon(false)
            val ic = Color(icon.red * icon.alpha + bg.red * (1 - icon.alpha), icon.green * icon.alpha + bg.green * (1 - icon.alpha), icon.blue * icon.alpha + bg.blue * (1 - icon.alpha))
            assertTrue("${m.name}", MedButton.contrast(ic, bg) >= 3.0f)
        }
    }

    @Test fun lightPalettesAreDimmed() {
        assertTrue(MedPlayerLook.light(MedTheme.Recovery)); assertTrue(MedPlayerLook.light(MedTheme.Focus))
        val rec = MedPlayerLook.dim(MedTheme.Recovery, MedMode.RECOVERY, playing = true)
        assertEquals(0.68f * 0.55f, rec, 1e-5f)
        // dark palettes keep their look
        if (!MedPlayerLook.light(MedTheme.Sleep)) assertEquals(0.5f, MedPlayerLook.dim(MedTheme.Sleep, MedMode.SLEEP, true), 1e-5f)
        MedMode.entries.forEach { m -> assertTrue(MedPlayerLook.dim(MedTheme.of(m), m, false) <= 0.85f) }
    }

    @Test fun scrimsMatchTheReview() {
        assertEquals(120f, MedPlayerLook.TopScrim.value, 0f); assertEquals(300f, MedPlayerLook.BottomScrim.value, 0f)
        assertEquals(0.45f, MedPlayerLook.TOP_ALPHA, 0f); assertEquals(0.55f, MedPlayerLook.BOTTOM_ALPHA, 0f)
    }
}
