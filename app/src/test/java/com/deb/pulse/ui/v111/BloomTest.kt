package com.deb.pulse.ui.v111

import com.deb.pulse.ui.shell.AskFab
import com.deb.pulse.ui.shell.Bloom
import com.deb.pulse.ui.theme.Presets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.1.1 (ui): the Bloom Ask Pulse mark (roadmap/v1.1.1/ui.md §5). Pure logic; the look is checked in V111UiRender. */
class BloomTest {
    @Test fun sevenPetalsInThreeMaterials() {
        assertEquals(Bloom.PETALS, Bloom.kinds.size)
        assertEquals(Bloom.Kind.entries.toSet(), Bloom.kinds.toSet())
        assertEquals(Bloom.Kind.SOLID, Bloom.kinds.last()) // a flat petal on top, like the reference
    }

    @Test fun thinkingSpinsFasterAndFansOut() {
        val idle = Bloom.omega(0f); val think = Bloom.omega(1f)
        assertEquals(2 * Math.PI / Bloom.IDLE_PERIOD_S, idle.toDouble(), 1e-4)
        assertTrue(think > idle * 5)
        assertTrue(Bloom.omega(0.5f) in idle..think)
        assertTrue(Bloom.petalDistance(1f) > Bloom.petalDistance(0f))
        // at rest the petal tips stay inside the bloom radius (no clipping by the 54 dp button)
        assertTrue(Bloom.petalDistance(0f) + Bloom.SEMI_LONG <= 0.96f)
    }

    @Test fun petalsAreTintedPerTheme() {
        val sets = Presets.all.associate { it.id to Bloom.colors(it) }
        sets.forEach { (id, cs) ->
            assertEquals(id, Bloom.PETALS, cs.size)
            assertTrue("$id: opaque petals", cs.all { it.alpha == 1f })
            assertTrue("$id: at least 5 distinct colours", cs.toSet().size >= 5)
        }
        // every theme gets its own set
        assertEquals(sets.size, sets.values.toSet().size)
        // the top petal is the theme's brand glow (EVA: amber)
        Presets.all.forEach { assertEquals(it.id, it.brand.glow, Bloom.colors(it).let { c -> if (it.id == Presets.CYBERPUNK) c.first() else c.last() }) }
    }

    @Test fun fabKeepsItsSizeAndPress() {
        assertEquals(54f, AskFab.SIZE.value, 0f)
        assertEquals(0.96f, AskFab.PRESS_SCALE, 0f)
        // tab content leaves room for the button: lift + size + air
        assertEquals(AskFab.ABOVE_DOCK.value + AskFab.SIZE.value + 14f, AskFab.CONTENT_BOTTOM.value, 0f)
    }
}
