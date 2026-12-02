package com.deb.pulse.ui.onboard

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** v1.3.4 glass wordmark: Figma unit conversion, the breathing tint (periodic, bounded, subtle, sine-eased), and the glass ↔ flat blend. */
class GlassWordmarkTest {
    private fun close(a: Color, b: Color, eps: Float = 1e-3f) = abs(a.red - b.red) < eps && abs(a.green - b.green) < eps && abs(a.blue - b.blue) < eps

    @Test fun figmaUnitsMapOntoTheLogoViewport() {
        // letters span 359 Figma px (24…383) = the 1498-unit viewport; height 78 px ≈ 326 units
        assertEquals(LogoPaths.VIEW_W, 359f * GlassSpec.K, 1e-3f)
        assertEquals(LogoPaths.VIEW_H, 78f * GlassSpec.K, 2f)
        assertEquals(8f * GlassSpec.K, GlassSpec.DROP_DY, 1e-4f)
        assertEquals(0.25f, GlassSpec.DROP_A, 0f)
        assertTrue("drop shadow is dark violet, not white", GlassSpec.Drop.red < 0.06f && GlassSpec.Drop.blue > GlassSpec.Drop.red)
        // the gentle fill gradient: ~0.71 at the letters' top, ~0.62 at their bottom (before the 0.9 layer opacity)
        val t0 = (0f - GlassSpec.GRAD_Y0) / (GlassSpec.GRAD_Y1 - GlassSpec.GRAD_Y0)
        val t1 = (LogoPaths.VIEW_H - GlassSpec.GRAD_Y0) / (GlassSpec.GRAD_Y1 - GlassSpec.GRAD_Y0)
        assertEquals(0.714f, GlassSpec.GRAD_TOP_A + (GlassSpec.GRAD_BOT_A - GlassSpec.GRAD_TOP_A) * t0, 0.01f)
        assertEquals(0.615f, GlassSpec.GRAD_TOP_A + (GlassSpec.GRAD_BOT_A - GlassSpec.GRAD_TOP_A) * t1, 0.01f)
        assertTrue(GlassSpec.radiusFor(10f) > 15f && GlassSpec.radiusFor(0.1f) == 0.5f)
    }

    @Test fun breathingIsPeriodicBoundedAndSubtle() {
        assertTrue(GlassBreath.PERIOD in 6f..8f)
        val lo = listOf(GlassBreath.Lavender, GlassBreath.Violet, GlassBreath.Periwinkle)
        for (i in 0..400) {
            val t = i * 0.05f
            val c = GlassBreath.tint(t)
            assertTrue("periodic at $t", close(c, GlassBreath.tint(t + GlassBreath.PERIOD)))
            assertTrue("red bounded", c.red in lo.minOf { it.red } - 1e-4f..lo.maxOf { it.red } + 1e-4f)
            assertTrue("green bounded", c.green in lo.minOf { it.green } - 1e-4f..lo.maxOf { it.green } + 1e-4f)
            assertTrue("blue bounded", c.blue in lo.minOf { it.blue } - 1e-4f..lo.maxOf { it.blue } + 1e-4f)
            assertTrue("stays a pale purple (no flashing / no saturated colour)", c.blue >= c.red - 1e-4f && c.red > 0.75f && c.green > 0.75f)
            assertTrue(GlassBreath.depth(t) in 0f..1f && GlassBreath.hue(t) in 0f..1f)
        }
        assertTrue("starts at the lavender", close(GlassBreath.tint(0f), GlassBreath.Lavender))
        // sine ease: smooth, small steps per 16 ms frame
        var maxStep = 0f
        for (i in 0 until 7 * 60) { val a = GlassBreath.tint(i / 60f); val b = GlassBreath.tint((i + 1) / 60f); maxStep = maxOf(maxStep, abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue)) }
        assertTrue("max per-frame change $maxStep", maxStep < 0.006f)   // ≤ ~1 LSB per frame
    }

    @Test fun glassCrossFadesToFlatOverTheGlide() {
        assertEquals(1f, GlassBlend.amount(0f, 0f), 0f)                 // welcome
        assertEquals(0f, GlassBlend.amount(1f, 0f), 0f)                 // about you: flat
        assertEquals(0f, GlassBlend.amount(0f, 1f), 0f)                 // loader P: flat (unchanged)
        assertEquals(1f, GlassBlend.amount(1f, 0f, standalone = true), 0f)
        var prev = 1f
        for (i in 0..100) { val g = GlassBlend.amount(i / 100f, 0f); assertTrue(g <= prev + 1e-6f && g in 0f..1f); prev = g }
        val mid = GlassBlend.amount(0.4f, 0f); assertTrue("both visible mid-glide", mid in 0.3f..0.7f)
    }
}
