package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.TimelineBuilder
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.HeroGaugeFlag
import com.deb.pulse.ui.components.HeroGaugeStyle
import com.deb.pulse.ui.components.MotionMemory
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.DetailScreen
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.ZoneId

/**
 * v1.1.1 hero meter renders (roadmap/v1.1.1/meter.md): Today hero + Recovery / Strain / Sleep detail heroes for the
 * ARC (ref #3) and TICKS (ref #4) styles in Pulse, EVA, Barbie, Citrus, plus 360 dp × font 1.3.
 * Run: -Ppulse.render -Ppulse.renderOut=design/screens-v1.1.1/meter --tests 'com.deb.pulse.render.V111MeterRender'.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V111MeterRender : RenderBase() {
    @After fun reset() { HeroGaugeFlag.override = null; ThemeController.resetForTest() }

    private val zone = ZoneId.systemDefault()
    private val demo by lazy {
        val raw = DemoData.generate(120, zone)
        CachedState(ScoreEngine.computeAll(raw, UserProfile(), zone).takeLast(90), DemoData.coverage, Instant.now(), loaded = true)
    }

    private val screens = listOf("today", "recovery", "strain", "sleep")

    private fun set(style: HeroGaugeStyle, preset: String, tag: String, fontScale: Float = 1f, only: List<Int> = screens.indices.toList(), frameA: Boolean = false) {
        HeroGaugeFlag.override = style
        MotionMemory.clear()
        ThemeController.resetForTest(null, ThemeConfig(presetId = preset, basePresetId = preset))
        val which = mutableIntStateOf(only.first())
        show {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale)) {
                Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) {
                    when (val i = which.intValue) {
                        0 -> HomeScreen(demo, false, false, null, null, emptyList(), null, {}, {}, {}, {}, scroll = rememberScrollState())
                        else -> DetailScreen(listOf(Detail.RECOVERY, Detail.STRAIN, Detail.SLEEP)[i - 1], demo.scores, demo.coverage, emptyMap(), UserProfile(), onBack = {})
                    }
                }
            }
        }
        val st = style.name.lowercase()
        only.forEachIndexed { k, i ->
            if (k > 0) { rule.runOnUiThread { which.intValue = i }; rule.mainClock.advanceTimeBy(32) }
            if (frameA && i == 0) shot("${screens[i]}-$st-$tag-a", 260)
            shot("${screens[i]}-$st-$tag", 2600)
        }
    }

    @Test fun arcPulse() = set(HeroGaugeStyle.ARC, Presets.PULSE, "pulse", frameA = true)
    @Test fun arcEva() = set(HeroGaugeStyle.ARC, Presets.CYBERPUNK, "eva")
    @Test fun arcBarbie() = set(HeroGaugeStyle.ARC, Presets.BARBIE_PINK, "barbie")
    @Test fun arcCitrus() = set(HeroGaugeStyle.ARC, Presets.CITRUS, "citrus")
    @Test fun ticksPulse() = set(HeroGaugeStyle.TICKS, Presets.PULSE, "pulse", frameA = true)
    @Test fun ticksEva() = set(HeroGaugeStyle.TICKS, Presets.CYBERPUNK, "eva")
    @Test fun ticksBarbie() = set(HeroGaugeStyle.TICKS, Presets.BARBIE_PINK, "barbie")
    @Test fun ticksCitrus() = set(HeroGaugeStyle.TICKS, Presets.CITRUS, "citrus")

    @Config(qualifiers = "w360dp-h852dp-xhdpi")
    @Test fun arc360fs13() = set(HeroGaugeStyle.ARC, Presets.PULSE, "360-fs13", 1.3f, listOf(0, 1, 2))
    @Config(qualifiers = "w360dp-h852dp-xhdpi")
    @Test fun ticks360fs13() = set(HeroGaugeStyle.TICKS, Presets.PULSE, "360-fs13", 1.3f, listOf(0, 1, 2))
}
