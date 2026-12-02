package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.DetailScreen
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.theme.CustomTheme
import com.deb.pulse.ui.theme.Seed
import androidx.compose.ui.graphics.Color
import com.deb.pulse.ui.theme.ImageTheme
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseTokens
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId

/**
 * v1.1 "Understand your Strain / Recovery / Sleep" + the rewritten overview card (rule-based fallback text) on the
 * three detail pages → -Ppulse.renderOut=design/screens-v1.1/understand. Pulse for all three, Strain in every other
 * preset + an image theme, and Sleep at 360 dp × font 1.3.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h1900dp-xhdpi")
class V11UnderstandRender : RenderBase() {
    private val zone = ZoneId.systemDefault()
    private val inputs by lazy { DemoData.generate(120, zone) }
    private val scores by lazy { ScoreEngine.computeAll(inputs, UserProfile(), zone).takeLast(90) }
    private val tls by lazy { DemoData.timelines(inputs, UserProfile(), zone) }
    private val sunset = listOf(Seed(Color(0xFF1B2A5A), 400), Seed(Color(0xFFFF8A4C), 380), Seed(Color(0xFFFFC46B), 300), Seed(Color(0xFF6B4FA0), 200))

    @Composable private fun themed(t: PulseTokens, fs: Float = 1f, content: @Composable () -> Unit) {
        val d = LocalDensity.current
        PulseTheme(tokens = t) {
            CompositionLocalProvider(LocalDensity provides Density(d.density, fs)) {
                Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) { content() }
            }
        }
    }

    private fun page(det: Detail, t: PulseTokens, name: String, fs: Float = 1f) {
        val note = RuleCoach.meanings(scores)[det.name.lowercase()]
        show { themed(t, fs) { DetailScreen(det, scores, DemoData.coverage, tls, UserProfile(), onBack = {}, palette = paletteOf(det, scores.lastOrNull()), coachNote = note, onAsk = {}) } }
        shot(name, 2400)
    }

    @Test fun u01StrainPulse() = page(Detail.STRAIN, Presets.PulseDefault, "01-strain-pulse")
    @Test fun u02RecoveryPulse() = page(Detail.RECOVERY, Presets.PulseDefault, "02-recovery-pulse")
    @Test fun u03SleepPulse() = page(Detail.SLEEP, Presets.PulseDefault, "03-sleep-pulse")
    @Test fun u04StrainSilver() = page(Detail.STRAIN, Presets.DarkSilver, "04-strain-dark-silver")
    @Test fun u05StrainBarbie() = page(Detail.STRAIN, Presets.BarbiePink, "05-strain-barbie")
    @Test fun u06SleepCitrus() = page(Detail.SLEEP, Presets.Citrus, "06-sleep-citrus")
    @Test fun u07RecoveryEva() = page(Detail.RECOVERY, Presets.Cyberpunk, "07-recovery-eva")
    @Test fun u08StrainAero() = page(Detail.STRAIN, Presets.FrutigerAero, "08-strain-aero")
    @Test fun u09SleepImage() = page(Detail.SLEEP, ImageTheme.build(CustomTheme(sunset)), "09-sleep-image")
    @Config(qualifiers = "w360dp-h2300dp-xhdpi") @Test fun u10Sleep360() = page(Detail.SLEEP, Presets.PulseDefault, "10-sleep-360-fs13", 1.3f)
}
