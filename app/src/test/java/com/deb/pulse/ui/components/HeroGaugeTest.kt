package com.deb.pulse.ui.components

import androidx.compose.material3.Text
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsDisplayed
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/** v1.1.1 hero meter: flag defaults, geometry, colour progression, and that both styles compose in every preset. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp")
class HeroGaugeTest {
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

    @Before fun setUp() { com.deb.pulse.ui.fx.FxClock.enabled = false; HeroGaugeFlag.override = null; ThemeController.resetForTest() }
    @After fun tearDown() { HeroGaugeFlag.override = null; ThemeController.resetForTest() }

    @Test fun shippedDefaultIsArc() {
        assertEquals(HeroGaugeStyle.ARC, HeroGaugeFlag.DEFAULT)
        assertEquals(HeroGaugeStyle.ARC, HeroGaugeFlag.resolve(null))
        assertEquals(HeroGaugeStyle.ARC, HeroGaugeFlag.resolve("garbage"))
        assertEquals(HeroGaugeStyle.NONE, HeroGaugeFlag.resolve("none"))   // the v1.1 hero stays reachable
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        assertEquals(HeroGaugeStyle.ARC, HeroGaugeFlag.read(ctx))
    }

    @Test fun prefsAndOverrideFlipTheStyle() {
        assertEquals(HeroGaugeStyle.ARC, HeroGaugeFlag.resolve("arc"))
        assertEquals(HeroGaugeStyle.TICKS, HeroGaugeFlag.resolve(" TICKS "))
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        ctx.getSharedPreferences(HeroGaugeFlag.PREFS, 0).edit().putString(HeroGaugeFlag.KEY, "ticks").commit()
        assertEquals(HeroGaugeStyle.TICKS, HeroGaugeFlag.read(ctx))
        HeroGaugeFlag.override = HeroGaugeStyle.ARC
        assertEquals(HeroGaugeStyle.ARC, HeroGaugeFlag.read(ctx))
        ctx.getSharedPreferences(HeroGaugeFlag.PREFS, 0).edit().clear().commit()
    }

    @Test fun geometryOpensBelowTheHorizonAndFits() {
        val c = Offset(100f, 100f)
        val p0 = HeroGaugeMath.point(c, 50f, 0f); val p1 = HeroGaugeMath.point(c, 50f, 1f); val mid = HeroGaugeMath.point(c, 50f, 0.5f)
        assertTrue("ends sit below the centre", p0.y > c.y && p1.y > c.y)
        assertTrue("symmetric ends", abs(p0.y - p1.y) < 0.01f && abs((c.x - p0.x) - (p1.x - c.x)) < 0.01f)
        assertTrue("middle of the scale is straight up", abs(mid.x - c.x) < 0.01f && abs(mid.y - 50f) < 0.01f)
        val (r, cc) = HeroGaugeMath.fit(800f, 400f, 20f, 4f, 40f)
        assertTrue("fits the height", cc.y + r * 0.1737f + 40f <= 400.5f && cc.y - r - 20f >= 3.9f)
        assertTrue("fits the width", 2 * (r + 20f) <= 800f)
    }

    @Test fun numeralFitsInsideTheMeter() {
        assertEquals(1f, HeroGaugeMath.fitScale(100f, 200f), 0f)
        assertEquals(0.5f, HeroGaugeMath.fitScale(400f, 200f), 1e-4f)
        // 393 dp hero, 214 dp gauge at 1 px/dp: ARC leaves more room than the bar fan
        val arc = HeroGaugeMath.innerSpan(HeroGaugeStyle.ARC, 361f, 214f, 1f)
        val ticks = HeroGaugeMath.innerSpan(HeroGaugeStyle.TICKS, 361f, 214f, 1f)
        assertTrue("arc $arc > ticks $ticks", arc > ticks && ticks > 150f && arc < 361f)
    }

    @Test fun barsSwellAtTheNeedleAndArcBrightensTowardTheValue() {
        assertEquals(1f, HeroGaugeMath.barSwell(0.6f, 0.6f), 1e-4f)
        assertTrue(HeroGaugeMath.barSwell(0.1f, 0.6f) < 0.3f)
        assertTrue(HeroGaugeMath.litAlpha(0f, 0.7f) < HeroGaugeMath.litAlpha(0.35f, 0.7f))
        assertEquals(1f, HeroGaugeMath.litAlpha(0.7f, 0.7f), 1e-4f)
        assertEquals(0f, HeroGaugeMath.heatT(GaugeMetric.RECOVERY, 1f), 0f)   // high recovery = the good end of a skin ramp
        assertEquals(1f, HeroGaugeMath.heatT(GaugeMetric.STRAIN, 1f), 0f)
    }

    @Test fun recoveryRunsRedToGreenInEveryPreset() {
        listOf(Presets.PULSE, Presets.DARK_SILVER, Presets.FRUTIGER_AERO, Presets.BARBIE_PINK, Presets.CITRUS, Presets.CYBERPUNK).forEach { id ->
            ThemeController.resetForTest(null, ThemeConfig(presetId = id, basePresetId = id))
            val cols = gaugeColors(ThemeController.tokens, GaugeMetric.RECOVERY)
            assertTrue("$id has a progression", cols.size >= 3)
            val lo = cols.first(); val hi = cols.last()
            assertTrue("$id: low end is warm (red > green) $lo", lo.red > lo.green)
            assertTrue("$id: high end is green-ish $hi", hi.green > hi.red)
            assertNotEquals(lo, hi)
        }
    }

    @Test fun bothStylesComposeWithTheirNumeral() {
        ThemeController.resetForTest(null, ThemeConfig(presetId = Presets.CYBERPUNK, basePresetId = Presets.CYBERPUNK))
        rule.setContent { PulseTheme { androidx.compose.foundation.layout.Column {
            HeroGauge(0.62f, GaugeMetric.STRAIN, HeroGaugeStyle.ARC, endLabel = "21") { Text("13.0-ARC") }
            HeroGauge(0.8f, GaugeMetric.SLEEP, HeroGaugeStyle.TICKS) { Text("80-TICKS") }
        } } }
        rule.onNodeWithText("13.0-ARC").assertIsDisplayed()
        rule.onNodeWithText("80-TICKS").assertIsDisplayed()
    }
}
