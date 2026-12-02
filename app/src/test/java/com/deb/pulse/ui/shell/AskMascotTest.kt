package com.deb.pulse.ui.shell

import com.deb.pulse.ui.theme.ColorMath
import com.deb.pulse.ui.theme.Presets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AskMascotTest {

    @Test fun paletteIsDistinctOpaqueAndAaReadablePerTheme() {
        val palettes = Presets.all.associate { it.id to AskMascot.palette(it) }
        palettes.forEach { (id, p) ->
            assertEquals("$id: hi opaque", 1f, p.hi.alpha, 0f)
            assertEquals("$id: mid opaque", 1f, p.mid.alpha, 0f)
            assertEquals("$id: deep opaque", 1f, p.deep.alpha, 0f)
            assertEquals("$id: ink opaque", 1f, p.ink.alpha, 0f)
            val contrast = ColorMath.contrast(p.ink, p.mid)
            assertTrue("$id: ink contrast on mid ($contrast) >= 4.5", contrast >= ColorMath.AA_TEXT)
        }
        // Each theme produces a distinct orb palette
        assertEquals(palettes.size, palettes.values.toSet().size)
    }

    @Test fun idlePoseBlinksSquintsAndBreathesWithinBounds() {
        val samples = (0L until 10_000L step 40L).map { AskMascot.idlePose(it, thinking = false) }
        assertTrue("blinks close eyes", samples.any { it.eyeOpen < 0.3f })
        assertTrue("eyes mostly open", samples.count { it.eyeOpen > 0.9f } > samples.size * 0.8)
        assertTrue("periodic happy squint occurs", samples.any { it.squint > 0.7f })
        assertTrue("tilt stays gentle", samples.all { it.tiltDeg in -10f..10f })
        assertTrue("breath stays subtle", samples.all { it.breathScale in 0.96f..1.04f })

        val thinkingSamples = (0L until 4_000L step 40L).map { AskMascot.idlePose(it, thinking = true) }
        val maxIdleBreath = samples.maxOf { kotlin.math.abs(it.breathScale - 1f) }
        val maxThinkBreath = thinkingSamples.maxOf { kotlin.math.abs(it.breathScale - 1f) }
        assertTrue("thinking breathes livelier than idle", maxThinkBreath > maxIdleBreath)
    }

    @Test fun interactivePoseDrivesTapSquintAndSwell() {
        val rest = AskMascot.REST_POSE
        val tapPose = AskMascot.interactivePose(rest, tapBurst = 0.85f)
        assertTrue("tap triggers happy squint", tapPose.squint >= 0.85f)
        assertTrue("tap swells orb", tapPose.breathScale > rest.breathScale)
    }
}
