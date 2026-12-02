package com.deb.pulse.ui.theme

import androidx.compose.ui.graphics.Color
import com.deb.pulse.ui.PulseType
import com.deb.pulse.ui.T
import com.deb.pulse.ui.TBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.0.1 theme hooks + Barbie Pink / Citrus Calm. */
class V101ThemeTest {

    private fun cr(a: Color, b: Color) = ColorMath.contrast(a, b)
    private fun hex(c: Color) = ColorMath.hex(c)

    /** Every preset's text tokens pass AA on every surface its text can sit on (page / page ink, tile, card incl. pearl, sheet, plates). */
    @Test fun everyPresetTextPassesAaOnItsSurfaces() {
        val fails = ArrayList<String>()
        Presets.all.filter { it.id != Presets.PULSE }.forEach { t ->
            val card = listOf("tile" to t.surface.tile, "card" to t.cardUnder, "raised" to t.surface.raised, "sheet" to t.surface.sheet,
                "plate" to t.glass.plate, "chipPlate" to t.glass.chipPlate) +
                (if (t.look.pageInk == null) listOf("page" to t.surface.page) else emptyList())
            card.forEach { (n, s) ->
                listOf("primary" to t.text.primary, "secondary" to t.text.secondary, "muted" to t.text.muted, "soft" to t.text.soft).forEach { (tn, c) ->
                    if (cr(c, s) < 4.5) fails += "${t.name} text.$tn ${hex(c)} on $n ${hex(s)} = ${"%.2f".format(cr(c, s))}"
                }
                if (cr(t.text.tertiary, s) < 3.0) fails += "${t.name} text.tertiary on $n = ${"%.2f".format(cr(t.text.tertiary, s))}"
            }
            t.look.pageInk?.let { pi ->
                listOf(pi.primary, pi.secondary, pi.muted, pi.soft).forEach { c ->
                    if (cr(c, t.surface.page) < 4.5) fails += "${t.name} pageInk ${hex(c)} on page = ${"%.2f".format(cr(c, t.surface.page))}"
                }
                t.atmos.all.forEach { (n, a) -> listOf(a.hi, a.mid, a.deep).forEach { b ->
                    if (cr(pi.secondary, b) < 4.5) fails += "${t.name} pageInk on hero $n ${hex(b)} = ${"%.2f".format(cr(pi.secondary, b))}"
                } }
            }
            // dock labels (idle + active) on the dock body, and on the active tab blob
            val dockBg = ColorMath.over(t.dock.fill, t.surface.page)
            if (cr(t.dock.iconIdle, dockBg) < 4.5) fails += "${t.name} dock idle"
            t.look.tab?.let { tab -> if (cr(t.dock.iconActive, ColorMath.over(tab.deep.copy(alpha = 0.9f), dockBg)) < 4.5) fails += "${t.name} dock active on tab" }
        }
        assertTrue(fails.joinToString("\n"), fails.isEmpty())
    }

    @Test fun defaultLookIsTheV10Look() {
        listOf(Presets.PulseDefault, Presets.DarkSilver, Presets.FrutigerAero).forEach { assertEquals(it.name, LookTokens.Default, it.look) }
        val d = TypeSpec()
        assertSame(TBase.Display, d.apply(TBase.Display, TypeSpec.Role.Numeral))
        assertSame(TBase.Label, d.apply(TBase.Label, TypeSpec.Role.Label))
        T.spec = TypeSpec()
        assertSame(TBase.Small, T.Small)
        val ty = PulseType.of(Presets.PulseDefault)
        assertEquals(TBase.Display.copy(color = Presets.PulseDefault.text.primary), ty.display)
        assertEquals(TBase.Overline.copy(color = Presets.PulseDefault.text.secondary), ty.overline)
        assertEquals(Presets.PulseDefault.brand, Presets.PulseDefault.active(null))
        assertEquals(Presets.PulseDefault.atmos.sleep, Presets.PulseDefault.active(Presets.PulseDefault.atmos.sleep))
        assertEquals("STRAIN", LookTokens.Default.label("Strain"))
    }

    @Test fun citrusIsRenamedButKeepsItsStoredId() {
        assertEquals("citrus", Presets.CITRUS)
        assertEquals("Citrus Calm", Presets.byId("citrus")!!.name)
        val c = Presets.Citrus
        assertEquals(Color(0xFFFFFBEA), c.surface.page)
        assertEquals(Color(0xFF173F2C), c.text.primary)
        assertEquals(Color(0xFFFF8A32), c.look.data!!.highlight)
        // green leads: the active accent and the brand are leaf green, not orange
        assertTrue(ColorMath.hueDistance(ColorMath.toLch(c.look.accent!!.mid).h, ColorMath.toLch(Color(0xFF62B94B)).h) < 5)
        // no neon-yellow surfaces
        listOf(c.surface.page, c.surface.tile, c.surface.raised, c.surface.sheet, c.cardUnder).forEach { s -> assertTrue(ColorMath.toLch(s).c < 0.05) }
    }

    @Test fun barbieIsSaturatedHotPinkWithPearlCards() {
        val b = Presets.BarbiePink
        val page = ColorMath.toLch(b.surface.page)
        assertTrue("saturated page", page.c > 0.15 && page.l < 0.8 && ColorMath.hueDistance(page.h, ColorMath.toLch(Color(0xFFF5008F)).h) < 10)
        assertEquals(PanelStyle.Pearl, b.look.panel.style)
        assertTrue("pearl cards are light", ColorMath.luminance(b.cardUnder) > 0.6)
        assertEquals(Color(0xFF4A0B33), b.text.primary)   // v101-themes 11:33: primary a shade deeper than the brief berry
        assertEquals(Color(0xFF5B123F), b.text.secondary)
        assertEquals(LabelCase.Upper, b.look.type.labelCase)
        assertEquals(ButtonFinish.Glossy, b.look.button)
        // glossy primary button: white label at AA on every stop
        val a = b.active(null)
        listOf(a.hi, a.mid).forEach { assertTrue(cr(Color.White, it) >= 4.5) }
    }

    /** v1.0.0 leftovers: lit meditation week dots ≥ 3:1 and the meal chip's solid selected fill with AA ink, in every light preset. */
    @Test fun medDotsAndMealChipReadOnLightThemes() {
        Presets.all.filter { !it.dark }.forEach { t ->
            t.atmos.all.forEach { (n, a) ->
                val lit = t.readable(a.deep, ColorMath.AA_UI)
                t.textSurfaces.forEach { s -> assertTrue("${t.name} $n dot ${"%.2f".format(cr(lit, s))}", cr(lit, s) >= 3.0) }
                val solid = t.readable((t.look.accent ?: a).glow, ColorMath.AA_UI)
                assertTrue("${t.name} $n chip ink", cr(t.inkOn(solid), solid) >= 4.5)
            }
        }
    }
}
