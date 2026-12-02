package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deb.pulse.data.sync.StaleData
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.screens.BackgroundSyncHelpCard
import com.deb.pulse.ui.screens.StaleDataBanner
import com.deb.pulse.ui.theme.PulseSpace
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant

/**
 * v1.1.1 sync renders (-Ppulse.renderOut=design/screens-v1.1.1/sync): the Today "data hasn't arrived" banner (missing /
 * stale / no tracker app) and the Settings › Data & sync background-sync help card, in Pulse, Frutiger Aero (light),
 * EVA Console and Pulse at 360 dp × 1.3.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h1200dp-xhdpi")
class V111SyncRender : RenderBase() {
    @After fun resetTheme() = ThemeController.resetForTest()

    private enum class V(val tag: String, val preset: Int, val fs: Float) {
        P("pulse", 0, 1f), F("aero", 3, 1f), E("eva", 2, 1f), S("pulse-360x1.3", 0, 1.3f)
    }

    private fun render(name: String, v: V, hgt: Int, content: @Composable () -> Unit) {
        val w = if (v == V.S) 360 else 393
        RuntimeEnvironment.setQualifiers("w${w}dp-h${if (v == V.S) (hgt * 1.35).toInt() else hgt}dp-xhdpi")
        ThemeController.resetForTest(null, ThemeConfig(presetId = Presets.ids[v.preset], basePresetId = Presets.ids[v.preset]))
        show {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, v.fs)) {
                val tk = PulseTheme.tokens
                Column(Modifier.fillMaxSize().background(tk.surface.page).statusBarsPadding().padding(horizontal = PulseSpace.edge, vertical = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
            }
        }
        shot("$name-${v.tag}", 1400)
    }

    @Composable private fun caption(t: String) = Text(t, style = PulseTheme.type.overline.copy(color = PulseTheme.tokens.text.secondary))

    private val stale = StaleData.State(StaleData.Kind.STALE, Instant.parse("2026-10-30T02:40:00Z"))
    private val missing = StaleData.State(StaleData.Kind.MISSING_TODAY, null)

    @Composable private fun banners() {
        caption("TODAY · MORNING, NOTHING YET")
        StaleDataBanner(missing, "Google Health", {}, {}, {})
        caption("TODAY · NOTHING NEW FOR HOURS")
        StaleDataBanner(stale, "Google Health", {}, {}, {}, newestText = { "08:10" })
        caption("NO TRACKER APP FOUND")
        StaleDataBanner(missing, null, {}, {}, {})
    }

    @Composable private fun help() {
        caption("SETTINGS · DATA & SYNC")
        BackgroundSyncHelpCard(true, "Google Health", {}, {}, {}, openAtStart = true)
        caption("COLLAPSED")
        BackgroundSyncHelpCard(true, "Google Health", {}, {}, {})
    }

    @Test fun s01p() = render("01-banner", V.P, 1100) { banners() }
    @Test fun s01f() = render("01-banner", V.F, 1100) { banners() }
    @Test fun s01e() = render("01-banner", V.E, 1100) { banners() }
    @Test fun s01s() = render("01-banner", V.S, 1100) { banners() }
    @Test fun s02p() = render("02-help", V.P, 1100) { help() }
    @Test fun s02f() = render("02-help", V.F, 1100) { help() }
    @Test fun s02e() = render("02-help", V.E, 1100) { help() }
    @Test fun s02s() = render("02-help", V.S, 1100) { help() }
}
