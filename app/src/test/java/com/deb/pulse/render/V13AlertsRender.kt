package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deb.pulse.alerts.AlertSettings
import com.deb.pulse.alerts.Routine
import com.deb.pulse.alerts.SleepWindow
import com.deb.pulse.alerts.WorkoutSlot
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.alerts.AlertsSettingsContent
import com.deb.pulse.ui.alerts.OemActions
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseSpace
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.DayOfWeek

/**
 * v1.3 alerts renders (-Ppulse.renderOut=design/screens-v1.3/alerts): Settings › Alerts content in all 6 presets, the
 * blocked-notifications + no-exact-alarm + muted state, manual quiet hours, and Pulse at 360 dp × 1.3.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h2000dp-xhdpi")
class V13AlertsRender : RenderBase() {
    @After fun resetTheme() = ThemeController.resetForTest()

    private val routine = Routine(
        slots = mapOf(DayOfWeek.MONDAY to WorkoutSlot(DayOfWeek.MONDAY, 7 * 60, 4, 4), DayOfWeek.WEDNESDAY to WorkoutSlot(DayOfWeek.WEDNESDAY, 7 * 60 + 15, 3, 4),
            DayOfWeek.SATURDAY to WorkoutSlot(DayOfWeek.SATURDAY, 9 * 60, 3, 4)),
        sleep = SleepWindow(23 * 60 + 40, 7 * 60 + 10, 12),
    )

    private fun render(name: String, preset: Int, s: AlertSettings = AlertSettings(), canPost: Boolean = true, exact: Boolean = true,
                       muted: List<Pair<String, String>> = emptyList(), w: Int = 393, fs: Float = 1f, tag: String = Presets.ids[preset],
                       oem: Boolean = false, tested: Boolean? = null, hint: String? = null, sound: Boolean = false, played: Boolean = false, diag: String? = null) {
        RuntimeEnvironment.setQualifiers("w${w}dp-h${if (fs > 1f) 2600 else 2000}dp-xhdpi")
        ThemeController.resetForTest(null, ThemeConfig(presetId = Presets.ids[preset], basePresetId = Presets.ids[preset]))
        show {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, fs)) {
                Column(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page).statusBarsPadding().padding(horizontal = PulseSpace.edge, vertical = 24.dp)) {
                    AlertsSettingsContent(s, routine, canPost, exact, muted, tested, {}, {}, {}, {}, {}, testHint = hint, oem = if (oem) OemActions({}, {}, {}) else null,
                        sound = if (sound) com.deb.pulse.ui.alerts.SoundActions(true, if (played) "Diagnostics copied. Paste them into a message." else null, {}, {}, {}) else null,
                        testPlayedByPulse = played, diagnostics = diag)
                }
            }
        }
        shot("$name-$tag", 2600)
    }

    @Test fun a01pulse() = render("01-alerts", 0)
    @Test fun a01silver() = render("01-alerts", 1)
    @Test fun a01eva() = render("01-alerts", 2)
    @Test fun a01aero() = render("01-alerts", 3)
    @Test fun a01barbie() = render("01-alerts", 4)
    @Test fun a01citrus() = render("01-alerts", 5)
    @Test fun a02blocked() = render("02-blocked", 0, canPost = false, exact = false, muted = listOf("fuel_gap" to "Fuel gap"),
        s = AlertSettings(quietAuto = false, quietStartMin = 22 * 60 + 30, quietEndMin = 6 * 60 + 45))
    @Test fun a02blockedEva() = render("02-blocked", 2, canPost = false, exact = false, muted = listOf("fuel_gap" to "Fuel gap"),
        s = AlertSettings(quietAuto = false, quietStartMin = 22 * 60 + 30, quietEndMin = 6 * 60 + 45))
    @Test fun a03small() = render("03-alerts", 0, w = 360, fs = 1.3f, tag = "pulse-360x1.3")
    @Test fun a04off() = render("04-off", 4, s = AlertSettings(enabled = false))
    // 1.3.6 HyperOS "Make sure alerts arrive" + the silent-test hint
    @Test fun a05hyperos() = render("05-hyperos", 0, exact = false, oem = true, tested = true, hint = "Nudges are set to silent in Android settings. Open Notification settings › Nudges and allow sound.")
    @Test fun a05hyperosEva() = render("05-hyperos", 2, oem = true, tested = true)
    @Test fun a05hyperosSmall() = render("05-hyperos", 0, w = 360, fs = 1.3f, tag = "pulse-360x1.3", oem = true, tested = true, hint = "Do Not Disturb is on, so alerts arrive silently.")
    // 1.3.7-dev Sound card (Pulse-played sounds, Play sound only, Copy alert diagnostics)
    private val diagSample = "Pulse alert diagnostics\napp=1.3.7-dev device=Xiaomi/Redmi 23090RA98I android=14 (sdk 34)\nhyperos=OS1.0.5.0 miui=V816 xiaomi=true\n- pulse_alert_nudges_s2 [ok] imp=DEFAULT(3) sound=android.resource://com.deb.pulse/raw/alert_nudge usage=NOTIFICATION(5) vib=false bypassDnd=false lock=NO_OVERRIDE"
    @Test fun a06sound() = render("06-sound", 0, oem = true, sound = true, tested = true, played = true, diag = diagSample)
    @Test fun a06soundEva() = render("06-sound", 2, oem = true, sound = true, tested = true, played = true, diag = diagSample)
    @Test fun a06soundSmall() = render("06-sound", 0, w = 360, fs = 1.3f, tag = "pulse-360x1.3", oem = true, sound = true, tested = true, played = true, diag = diagSample)
}
