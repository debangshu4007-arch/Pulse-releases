package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.CustomTheme
import com.deb.pulse.ui.theme.ImageMode
import com.deb.pulse.ui.theme.ImageTheme
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.theme.Seed
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import com.deb.pulse.ui.theme.ThemePicker
import com.deb.pulse.ui.theme.ThemeSheet
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.graphics.Color

/**
 * v1.0 theme renders (design/screens-v1.0/themes; run with -Ppulse.renderOut=design/screens-v1.0/themes): one token
 * sheet + sample card set per preset and two image themes, and the ThemePicker (with the custom editor open) in a
 * dark and a light theme.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h2500dp-xhdpi")
class V10ThemeRender : RenderBase() {

    @After fun reset() = ThemeController.resetForTest()

    private val sunset = listOf(Seed(Color(0xFF1B2A5A), 400), Seed(Color(0xFFFF8A4C), 380), Seed(Color(0xFFFFC46B), 300), Seed(Color(0xFF6B4FA0), 200))
    private val beach = listOf(Seed(Color(0xFFF7EDE0), 700), Seed(Color(0xFFAEDFF2), 500), Seed(Color(0xFFF4C9A8), 200), Seed(Color(0xFF7FC7B6), 100))

    private fun sheet(t: PulseTokens, name: String) {
        rule.mainClock.autoAdvance = false
        rule.setContent { PulseTheme(tokens = t) { ThemeSheet() } }
        shot(name, 600)
    }

    @Test fun t1Pulse() = sheet(Presets.PulseDefault, "01-pulse")
    @Test fun t2DarkSilver() = sheet(Presets.DarkSilver, "02-dark-silver")
    @Test fun t3Cyberpunk() = sheet(Presets.Cyberpunk, "03-cyberpunk")
    @Test fun t4FrutigerAero() = sheet(Presets.FrutigerAero, "04-frutiger-aero")
    @Test fun t5BarbiePink() = sheet(Presets.BarbiePink, "05-barbie-pink")
    @Test fun t6Citrus() = sheet(Presets.Citrus, "06-citrus")
    @Test fun t7CustomSunsetDark() = sheet(ImageTheme.build(CustomTheme(sunset)), "07-custom-sunset-auto")
    @Test fun t8CustomBeachLight() = sheet(ImageTheme.build(CustomTheme(beach)), "08-custom-beach-auto")

    private fun picker(preset: String, name: String) {
        ThemeController.resetForTest(null, ThemeConfig(presetId = preset, basePresetId = preset))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme {
                Column(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page).statusBarsPadding().padding(16.dp)) {
                    Text("Theme", style = PulseTheme.type.headline, modifier = Modifier.padding(bottom = 16.dp))
                    ThemePicker(pickImage = { CustomTheme(sunset, mode = ImageMode.AUTO) })
                }
            }
        }
        rule.mainClock.advanceTimeBy(300)
        rule.onNode(hasContentDescription("Create a theme from an image")).performClick()
        shot(name, 900)
    }

    @Test fun p1PickerPulse() = picker(Presets.PULSE, "10-picker-pulse")
    @Test fun p2PickerBarbie() = picker(Presets.BARBIE_PINK, "11-picker-barbie")

    // ------------------------------------------------------------------ v1.0.1 themes
    private fun pickerPlain(preset: String, name: String) {
        ThemeController.resetForTest(null, ThemeConfig(presetId = preset, basePresetId = preset))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme {
                Column(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page).statusBarsPadding().padding(16.dp)) {
                    com.deb.pulse.ui.theme.OnPage { Text("Theme", style = PulseTheme.type.headline, modifier = Modifier.padding(bottom = 16.dp)) }
                    ThemePicker(pickImage = { CustomTheme(sunset, mode = ImageMode.AUTO) })
                }
            }
        }
        shot(name, 900)
    }
    @Config(qualifiers = "w393dp-h1200dp-xhdpi") @Test fun v101PickerBarbie() = pickerPlain(Presets.BARBIE_PINK, "v101-theme-picker-barbie")
    @Config(qualifiers = "w393dp-h1200dp-xhdpi") @Test fun v101PickerCitrus() = pickerPlain(Presets.CITRUS, "v101-theme-picker-citrus")
    @Test fun v101SheetBarbie() = sheet(Presets.BarbiePink, "v101-sheet-barbie")
    @Test fun v101SheetCitrus() = sheet(Presets.Citrus, "v101-sheet-citrus")
}
