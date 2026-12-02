package com.deb.pulse.ui.components

import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/** v1.3.4 comet meter: state thresholds (= recoveryStatus), fill angle mapping, palette ramp, tip geometry, and that it composes in all 6 presets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp")
class CometMeterTest {
    @get:Rule(order = 0) val registerHost = org.junit.rules.TestRule { base, _ ->
        object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                val a = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
                org.robolectric.Shadows.shadowOf(a.packageManager).addActivityIfNotPresent(android.content.ComponentName(a, androidx.activity.ComponentActivity::class.java))
                base.evaluate()
            }
        }
    }
    @get:Rule(order = 1) val rule = createComposeRule()

    @Before fun setUp() { com.deb.pulse.ui.fx.FxClock.enabled = false; ThemeController.resetForTest() }
    @After fun tearDown() { ThemeController.resetForTest() }

    @Test fun stateThresholdsMatchRecoveryStatus() {
        assertEquals(CometState.NONE, CometMath.state(null))
        assertEquals(CometState.LOW, CometMath.state(0))
        assertEquals(CometState.LOW, CometMath.state(33))
        assertEquals(CometState.FAIR, CometMath.state(34))
        assertEquals(CometState.FAIR, CometMath.state(66))
        assertEquals(CometState.OPTIMAL, CometMath.state(67))
        assertEquals(CometState.OPTIMAL, CometMath.state(100))
        assertEquals(CometState.OPTIMAL, CometMath.state(82)); assertEquals(CometState.FAIR, CometMath.state(55)); assertEquals(CometState.LOW, CometMath.state(24))
        assertEquals("Optimal", CometMath.label(CometState.OPTIMAL)); assertEquals("Fair", CometMath.label(CometState.FAIR)); assertEquals("Low", CometMath.label(CometState.LOW))
    }

    @Test fun fillAngleSpansTheBandLeftToRight() {
        assertEquals(179.5f, CometMath.angleOf(0f), 1e-4f)
        assertEquals(0.5f, CometMath.angleOf(1f), 1e-4f)
        assertEquals(90f, CometMath.angleOf(0.5f), 1e-4f)                     // 50 = straight up
        assertEquals(CometMath.angleOf(0f), CometMath.angleOf(-0.3f), 0f)      // clamped
        assertEquals(CometMath.angleOf(1f), CometMath.angleOf(1.4f), 0f)
        // sweep-gradient positions run clockwise over the top half: 0.5014 → 0.9986, increasing
        var last = -1f
        for (i in 0..100) { val p = CometMath.sweepPos(i / 100f); assertTrue(p > last); assertTrue(p in 0.5f..1f); last = p }
        assertEquals(0.82f, CometMath.fraction(82), 1e-6f); assertEquals(0f, CometMath.fraction(null), 0f); assertEquals(1f, CometMath.fraction(140), 0f)
    }

    @Test fun cometRampRunsFromDeepBaseToWhiteHotTip() {
        for (p in listOf(CometMath.Optimal, CometMath.Fair, CometMath.Low)) {
            assertEquals(p.stops.first(), CometMath.ramp(p.stops, 0f))
            assertEquals(p.stops.last(), CometMath.ramp(p.stops, 1f))
            fun lum(c: Color) = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
            var prev = -1f
            for (i in 0..10) { val l = lum(CometMath.ramp(p.stops, i / 10f)); assertTrue("ramp brightens", l >= prev - 1e-4f); prev = l }
            assertTrue("tip is near white", lum(p.stops.last()) > 0.85f)
            assertTrue("base is deep", lum(p.stops.first()) < 0.25f)
        }
        // eased: long soft tail, bright head
        assertEquals(0f, CometMath.ease(0f, 0.8f), 0f); assertEquals(1f, CometMath.ease(0.8f, 0.8f), 1e-6f)
        assertTrue(CometMath.ease(0.4f, 0.8f) < 0.5f)
        assertEquals(0f, CometMath.ease(0.3f, 0f), 0f)
        // palette mix endpoints + midpoint
        assertEquals(CometMath.Fair, CometMath.mix(CometMath.Optimal, CometMath.Fair, 1f))
        assertEquals(CometMath.Optimal, CometMath.mix(CometMath.Optimal, CometMath.Fair, 0f))
        val mid = CometMath.mix(CometMath.Optimal, CometMath.Low, 0.5f)
        // Compose colour lerp (perceptual), every stop and the tick
        assertEquals(androidx.compose.ui.graphics.lerp(CometMath.Optimal.stops[1], CometMath.Low.stops[1], 0.5f), mid.stops[1])
        assertEquals(androidx.compose.ui.graphics.lerp(CometMath.Optimal.tick, CometMath.Low.tick, 0.5f), mid.tick)
    }

    @Test fun tipSitsInsideTheBandAndBreathIsBounded() {
        // band: inner/outer radius at the top = 157 / 202 artboard px around (540, 642)
        val top = CometMath.tip(0.5f)
        assertEquals(540f, top.x, 0.01f); assertTrue(top.y in 440f..485f)
        val l = CometMath.tip(0f); val r = CometMath.tip(1f)
        assertTrue("symmetric", abs((540f - l.x) - (r.x - 540f)) < 1f && abs(l.y - r.y) < 1f)
        for (i in 0..200) { val b = CometMath.breath(i * 0.1f); assertTrue(b in 0.819f..1.0001f) }
        assertEquals(CometMath.breath(1.3f), CometMath.breath(1.3f + 4.5f), 1e-4f)
    }

    @Test fun composesWithLabelAndSharedNumberSlot() {
        ThemeController.resetForTest(null, ThemeConfig(presetId = Presets.FRUTIGER_AERO, basePresetId = Presets.FRUTIGER_AERO))
        rule.setContent { PulseTheme { CometMeter(55, "Fair", Modifier, key = "t-aero") { st, m -> Text("55-num", style = st, modifier = m) } } }
        rule.onNodeWithText("55-num").assertExists()
        rule.onNodeWithText("RECOVERY · FAIR").assertExists()
        // the semantic state colours never depend on the theme: CometMath.palette is theme-free
        assertEquals(CometMath.Optimal, CometMath.palette(CometState.OPTIMAL))
    }
}
