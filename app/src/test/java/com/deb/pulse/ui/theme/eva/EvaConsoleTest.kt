package com.deb.pulse.ui.theme.eva

import androidx.compose.ui.graphics.Color
import com.deb.pulse.ui.theme.ColorMath
import com.deb.pulse.ui.theme.ContrastAudit
import com.deb.pulse.ui.theme.LabelCase
import com.deb.pulse.ui.theme.NumeralStyle
import com.deb.pulse.ui.theme.PanelStyle
import com.deb.pulse.ui.theme.Presets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.0.1 EVA Console: preset identity, palette discipline + contrast, and the pure geometry of the console pieces. */
class EvaConsoleTest {

    private val eva get() = Presets.Cyberpunk

    // ------------------------------------------------------------------------------------------- preset

    @Test fun storedIdIsKeptAndDisplayNameIsEva() {
        assertEquals("cyberpunk", Presets.CYBERPUNK)
        assertEquals(Presets.CYBERPUNK, eva.id)
        assertEquals("EVA Console", eva.name)
        assertEquals(eva, Presets.byId("cyberpunk"))
        assertTrue(eva.dark)
    }

    @Test fun tokensAreTheBriefsSix() {
        assertEquals(Color(0xFF050706), eva.surface.page)
        assertEquals(Color(0xFFFF7A18), eva.text.primary)
        assertEquals(Color(0xFFB8C7C4), eva.text.secondary)
        assertEquals(Color(0xFFFF2D38), eva.status.error)
        assertEquals(Color(0xFF42E8BF), eva.status.success)
        assertEquals(Color(0xFF00A98B), eva.hue.teal)
        assertEquals(Color(0xFFFF7A18), eva.brand.glow)
    }

    @Test fun passesTheContrastAuditWithAaaPrimary() {
        val f = ContrastAudit.failures(eva)
        assertTrue(f.joinToString("\n"), f.isEmpty())
        ContrastAudit.surfaces(eva).forEach { (n, s) ->
            assertTrue("primary/$n ${ColorMath.contrast(eva.text.primary, s)}", ColorMath.contrast(eva.text.primary, s) >= 7.0)
        }
        // telemetry + alert colours read as text on the panel fill
        for (c in listOf(EvaPalette.Mint, EvaPalette.Teal, EvaPalette.Red, EvaPalette.Muted)) {
            assertTrue(ColorMath.hex(c), ColorMath.contrast(c, eva.glass.base) >= 4.5)
        }
        assertTrue(ColorMath.contrast(EvaPalette.Dim, eva.surface.raised) >= 3.0)
    }

    /** No purple, no stray hues: every accent is amber-family, red, or mint/teal-family (OKLCH hue). */
    @Test fun noPurpleAnywhere() {
        fun family(c: Color): Boolean {
            val h = ColorMath.toLch(c).h
            return h in 15.0..80.0 || h in 150.0..200.0
        }
        val accents = eva.metric.all.map { it.second } + listOf(eva.hue.green, eva.hue.lime, eva.hue.yellow, eva.hue.orange, eva.hue.red,
            eva.hue.cyan, eva.hue.teal, eva.hue.blue, eva.hue.purple, eva.hue.pink, eva.brand.glow, eva.dock.iconActive, eva.dock.iconIdle) +
            eva.atmos.all.flatMap { listOf(it.second.hi, it.second.glow) } + eva.chart.heat.map { it.second }
        accents.forEach { assertTrue("${ColorMath.hex(it)} hue ${ColorMath.toLch(it).h}", family(it)) }
        // red is reserved: no metric card uses it as its accent
        assertFalse(eva.metric.all.any { it.second == EvaPalette.Red })
    }

    @Test fun flatLook() {
        assertEquals(0f, eva.atmos.vignette); assertEquals(0f, eva.atmos.grain)
        assertEquals(0f, eva.glass.shineGain)
        assertTrue(eva.glass.glowGain <= 0.15f)
        val l = eva.look
        assertEquals(PanelStyle.Console, l.panel.style)
        assertNotNull(l.panel.painter)
        assertEquals(LabelCase.Upper, l.type.labelCase)
        assertEquals(NumeralStyle.Segmented, l.type.numeral)
        assertEquals(EvaPalette.Amber, eva.active(null).glow)
        assertSame(EvaSkin, l.skin)
    }

    @Test fun otherPresetsHaveNoSkin() {
        com.deb.pulse.ui.theme.Presets.all.filter { it.id != eva.id }.forEach { assertNull(it.id, it.look.skin) }
        assertNull(com.deb.pulse.ui.theme.LookTokens().skin)
    }

    // ------------------------------------------------------------------------------------------- geometry

    @Test fun chamferPolygonStaysInsideBounds() {
        for ((w, h) in listOf(361f to 220f, 170f to 160f, 60f to 24f, 10f to 10f)) {
            val pts = chamferPoints(w, h, 24f, 1f)
            assertTrue(pts.size in 4..8)
            pts.forEach { assertTrue("$it in $w x $h", it.x in 0f..w && it.y in 0f..h) }
        }
        // default chamfers: top-left and bottom-right → 6 vertices
        assertEquals(6, chamferPoints(200f, 100f, 10f).size)
        assertEquals(4, chamferPoints(200f, 100f, 10f, corners = emptySet()).size)
    }

    @Test fun calibrationTicksAreEvenWithMajors() {
        val t = calibrationTicks(0f, 100f, 10f, 5)
        assertEquals(11, t.size)
        assertEquals(listOf(0f, 50f, 100f), t.filter { it.second }.map { it.first })
        assertTrue(calibrationTicks(10f, 5f, 2f).isEmpty())
    }

    @Test fun panelTiers() {
        assertEquals(EvaPanel.Tier.Large, EvaPanel.tier(176f, 160f))
        assertEquals(EvaPanel.Tier.Medium, EvaPanel.tier(361f, 56f))
        assertEquals(EvaPanel.Tier.Small, EvaPanel.tier(90f, 32f))
    }

    // ------------------------------------------------------------------------------------------- numerals

    @Test fun sevenSegmentDigits() {
        val count = (0..9).map { Integer.bitCount(Seg7.mask(('0' + it))!!) }
        assertEquals(listOf(6, 2, 5, 5, 4, 5, 6, 3, 7, 6), count)
        assertEquals(Seg7.ALL, Seg7.mask('8'))
        assertTrue(Seg7.supports("22.7")); assertTrue(Seg7.supports("1:56")); assertTrue(Seg7.supports("-1.3"))
        assertFalse(Seg7.supports("82 ms")); assertFalse(Seg7.supports(""))
        assertTrue(Seg7.width("22.7", 100f) > Seg7.width("22", 100f))
        assertEquals(Seg7.width("1", 50f) * 2, Seg7.width("1", 100f), 0.001f)
    }

    // ------------------------------------------------------------------------------------------- bars

    @Test fun blockStepFills() {
        assertEquals(listOf(1f, 1f, 1f, 0f, 0f), BlockStep.fills(0.6f, 5))
        val p = BlockStep.fills(0.5f, 7)
        assertEquals(7, p.size); assertEquals(3, p.count { it == 1f }); assertEquals(0.5f, p[3], 0.001f)
        assertEquals(List(4) { 0f }, BlockStep.fills(Float.NaN, 4))
        assertEquals(List(3) { 1f }, BlockStep.fills(1.4f, 3))
        assertTrue(BlockStep.fills(0.5f, 0).isEmpty())
    }

    @Test fun stepBarNormalisation() {
        assertEquals(listOf(0.5f, 1f, 0f), BlockStep.normalise(listOf(2f, 4f, 0f)))
        assertEquals(listOf(0f, 0f), BlockStep.normalise(listOf(0f, 0f)))
        assertTrue(BlockStep.normalise(emptyList()).isEmpty())
        assertEquals(0.08f, BlockStep.normalise(listOf(0.01f, 10f))[0], 0.0001f)
    }

    @Test fun statusLevels() {
        assertEquals(EvaPalette.Red, EvaStatus.color(EvaLevel.Alert))
        assertEquals(EvaPalette.Red, EvaStatus.color(EvaLevel.Warn))
        assertEquals(EvaPalette.Mint, EvaStatus.color(EvaLevel.Stable))
        assertFalse(EvaStatus.glows(EvaLevel.Stable))
        assertTrue(EvaStatus.glows(EvaLevel.Alert))
        // status chip colours map onto banner levels: red = alert, mint/green = stable, grey = info, other hues = amber notice
        assertEquals(EvaLevel.Alert, EvaSkin.levelOf(EvaPalette.Red))
        assertEquals(EvaLevel.Alert, EvaSkin.levelOf(Color(0xFFFF3B4E)))
        assertEquals(EvaLevel.Stable, EvaSkin.levelOf(EvaPalette.Mint))
        assertEquals(EvaLevel.Info, EvaSkin.levelOf(EvaPalette.Muted))
        assertEquals(EvaLevel.Notice, EvaSkin.levelOf(Color(0xFFB45CFF)))
        assertEquals(EvaLevel.Notice, EvaSkin.levelOf(EvaPalette.AmberHi))
    }
}
