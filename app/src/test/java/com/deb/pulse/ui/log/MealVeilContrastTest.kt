package com.deb.pulse.ui.log

import com.deb.pulse.ui.theme.ColorMath
import com.deb.pulse.ui.theme.Presets
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v1.0 integrator-2: the meal analysing status block and the pick title block sit on the hero's bright middle band
 * (Pulse sunset core 0xF59A45). Their inks must reach AA against every band colour composited under the veil,
 * on every preset (the old check left out the band: ~1.2:1 measured on the analysing render).
 */
class MealVeilContrastTest {
    @Test fun veiledInksReachAaOnEveryPresetAndBandColour() {
        for (tk in Presets.all) for (k in listOf(VEIL_PICK, VEIL_STATUS)) {
            val a = tk.atmos.sunset
            val band = tk.veiledBand(a, k * VEIL_MARGIN)
            for (base in listOf(tk.text.primary, tk.text.secondary)) {
                val ink = tk.veilInk(a, k, base)
                val worst = band.minOf { ColorMath.contrast(ink, it) }
                assertTrue("${tk.id} k=$k ink=$ink worst=$worst", worst >= ColorMath.AA_TEXT - 1e-6)
            }
        }
    }

    @Test fun veilDarkensTheBrightCoreOnPulse() {
        val tk = Presets.all.first()
        val raw = tk.atmos.sunset.hi
        val veiled = tk.veiledBand(tk.atmos.sunset, VEIL_STATUS).first()
        assertTrue(ColorMath.contrast(tk.text.primary, veiled) > ColorMath.contrast(tk.text.primary, raw) * 2)
    }
}
