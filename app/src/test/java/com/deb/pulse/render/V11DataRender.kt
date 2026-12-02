package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.deb.pulse.backup.BackupState
import com.deb.pulse.ble.FoundStrap
import com.deb.pulse.ble.HrmState
import com.deb.pulse.ble.HrmStatus
import com.deb.pulse.ble.SavedStrap
import com.deb.pulse.importer.apple.AppleImportMeta
import com.deb.pulse.importer.apple.AppleImportState
import com.deb.pulse.importer.apple.AppleRange
import com.deb.pulse.sources.Seen
import com.deb.pulse.sources.SourceMetric
import com.deb.pulse.sources.SourceOverrides
import com.deb.pulse.sources.SourcesState
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.screens.SettingsHero
import com.deb.pulse.ui.sources.AppleImportContent
import com.deb.pulse.ui.sources.CloudBackupContent
import com.deb.pulse.ui.sources.DevicesContent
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
import java.time.LocalDate

/**
 * v1.1 data renders (-Ppulse.renderOut=design/screens-v1.1/data): Devices & sources (all 6 presets + 360 dp × 1.3),
 * chest strap live, Cloud backup, Apple Health import (running / done).
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h2400dp-xhdpi")
class V11DataRender : RenderBase() {
    @After fun resetTheme() = ThemeController.resetForTest()

    private val now = System.currentTimeMillis()
    private val h = 3_600_000L
    private val GARMIN = "com.garmin.android.apps.connectmobile"; private val OURA = "com.ouraring.oura"; private val EUFY = "com.eufylife.smarthome"
    private val FITBIT = "com.fitbit.FitbitMobile"; private val PHONE = "com.android.healthconnect.controller"

    private val sources = SourcesState(
        seen = mapOf(
            SourceMetric.SLEEP to mapOf(OURA to Seen(now - 5 * h, 40), FITBIT to Seen(now - 6 * h, 38)),
            SourceMetric.HEART_RATE to mapOf(FITBIT to Seen(now - 600_000, 9000), GARMIN to Seen(now - 30 * h, 3000), "com.deb.pulse" to Seen(now - 50 * h, 900)),
            SourceMetric.HRV to mapOf(OURA to Seen(now - 5 * h, 30), FITBIT to Seen(now - 6 * h, 30)),
            SourceMetric.RESTING_HR to mapOf(OURA to Seen(now - 5 * h, 30)),
            SourceMetric.STEPS to mapOf(FITBIT to Seen(now - 600_000, 90), PHONE to Seen(now - 300_000, 90)),
            SourceMetric.CALORIES to mapOf(FITBIT to Seen(now - 600_000, 90)),
            SourceMetric.EXERCISE to mapOf(GARMIN to Seen(now - 30 * h, 9), FITBIT to Seen(now - 20 * h, 14)),
            SourceMetric.WEIGHT to mapOf(EUFY to Seen(now - 26 * h, 12), "com.deb.pulse" to Seen(now - 400 * h, 3)),
            SourceMetric.BODY_FAT to mapOf(EUFY to Seen(now - 26 * h, 12)),
            SourceMetric.HEIGHT to mapOf(EUFY to Seen(now - 26 * h, 1)),
        ),
        active = mapOf(SourceMetric.SLEEP to OURA, SourceMetric.HEART_RATE to FITBIT, SourceMetric.STEPS to FITBIT, SourceMetric.WEIGHT to EUFY,
            SourceMetric.HRV to OURA, SourceMetric.EXERCISE to FITBIT),
        overrides = SourceOverrides(mapOf(SourceMetric.STEPS to PHONE)),
        probedAt = now - 2 * h,
    )
    private val strapIdle = HrmState(HrmStatus.IDLE, saved = SavedStrap("AA:BB", "Polar H10 9F2C1A"))
    private val strapScan = HrmState(HrmStatus.SCANNING, found = listOf(FoundStrap("AA:BB", "Polar H10 9F2C1A", -58), FoundStrap("CC:DD", "COOSPO H6 0412", -71)))
    private val strapLive = HrmState(HrmStatus.CONNECTED, saved = SavedStrap("AA:BB", "Polar H10 9F2C1A"), bpm = 142, contact = true, rmssd = 38.4, rrSupported = true, lastAt = now)

    private enum class V(val tag: String, val preset: Int, val fs: Float) {
        P("pulse", 0, 1f), D("silver", 1, 1f), E("eva", 2, 1f), F("aero", 3, 1f), B("barbie", 4, 1f), C("citrus", 5, 1f), S("pulse-360x1.3", 0, 1.3f)
    }

    private fun render(name: String, v: V, hgt: Int, scroll: Int = 0, content: @Composable () -> Unit) {
        val w = if (v == V.S) 360 else 393
        RuntimeEnvironment.setQualifiers("w${w}dp-h${if (v == V.S) (hgt * 1.35).toInt() else hgt}dp-xhdpi")
        ThemeController.resetForTest(null, ThemeConfig(presetId = Presets.ids[v.preset], basePresetId = Presets.ids[v.preset]))
        show {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, v.fs)) { page(content) }
        }
        shot("$name-${v.tag}", 1400)
    }

    @Composable private fun page(content: @Composable () -> Unit) {
        val tk = PulseTheme.tokens
        Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(rememberScrollState())) {
            SettingsHero("Settings", "Devices & sources", "Every app and device writing to Health Connect, and which one Pulse uses for each metric.", back = "Settings" to {})
            Column(Modifier.padding(horizontal = PulseSpace.edge)) { content() }
        }
    }

    @Composable private fun devices(hrm: HrmState, open: SourceMetric? = SourceMetric.STEPS) = DevicesContent(sources, hrm, now, { _, _ -> }, {}, false,
        {}, {}, {}, {}, {}, {}, {}, installed = setOf(EUFY, FITBIT), expandedAtStart = open,
        body = listOf(com.deb.pulse.sources.BodyLatest(SourceMetric.WEIGHT, 72.4, now - 26 * h), com.deb.pulse.sources.BodyLatest(SourceMetric.BODY_FAT, 18.2, now - 26 * h),
            com.deb.pulse.sources.BodyLatest(SourceMetric.BMR, 1642.0, now - 26 * h), com.deb.pulse.sources.BodyLatest(SourceMetric.HEIGHT, 1.78, now - 26 * h)))

    @Test fun d01p() = render("01-devices", V.P, 3600) { devices(strapIdle) }
    @Test fun d01d() = render("01-devices", V.D, 3600) { devices(strapIdle) }
    @Test fun d01e() = render("01-devices", V.E, 3600) { devices(strapIdle) }
    @Test fun d01f() = render("01-devices", V.F, 3600) { devices(strapIdle) }
    @Test fun d01b() = render("01-devices", V.B, 3600) { devices(strapIdle) }
    @Test fun d01c() = render("01-devices", V.C, 3600) { devices(strapIdle) }
    @Test fun d01s() = render("01-devices", V.S, 3600) { devices(strapIdle) }
    @Test fun d02live() = render("02-strap-live", V.P, 1100) { devices(strapLive, null) }
    @Test fun d02liveEva() = render("02-strap-live", V.E, 1100) { devices(strapLive, null) }
    @Test fun d03scan() = render("03-strap-scan", V.B, 1100) { devices(strapScan, null) }
    @Test fun d04empty() = render("04-devices-empty", V.P, 2400) {
        DevicesContent(SourcesState(), HrmState(HrmStatus.BT_OFF), now, { _, _ -> }, {}, true, {}, {}, {}, {}, {}, {}, {})
    }

    private val backup = BackupState(enabled = true, account = "you@example.com", lastAt = now - 5 * h, lastBytes = 184_320)
    @Test fun b01p() = render("05-backup", V.P, 1300) { CloudBackupContent(backup, now, {}, {}, {}, {}) }
    @Test fun b01e() = render("05-backup", V.E, 1300) { CloudBackupContent(backup, now, {}, {}, {}, {}) }
    @Test fun b01c() = render("05-backup", V.C, 1300) { CloudBackupContent(BackupState(), now, {}, {}, {}, {}) }

    private val meta = AppleImportMeta(now - h, 1342, 418, LocalDate.of(2022, 12, 1), LocalDate.of(2026, 10, 28), emptyMap(), listOf("Ravi’s Apple Watch", "Ravi’s iPhone", "Withings"))
    @Test fun a01running() = render("06-apple-running", V.P, 1500) { AppleImportContent(AppleImportState.Running(0.43f, 1_284_311, 212, "Reading"), meta, AppleRange.ALL, now, {}, {}, {}) }
    @Test fun a01runningAero() = render("06-apple-running", V.F, 1500) { AppleImportContent(AppleImportState.Running(0.43f, 1_284_311, 212, "Reading"), meta, AppleRange.ALL, now, {}, {}, {}) }
    @Test fun a02done() = render("07-apple-done", V.E, 1700) { AppleImportContent(AppleImportState.Done(meta, 1200, 4), meta, AppleRange.TWO_YEARS, now, {}, {}, {}) }
    @Test fun a02idleS() = render("07-apple-idle", V.S, 1500) { AppleImportContent(AppleImportState.Idle, null, AppleRange.ALL, now, {}, {}, {}) }

}
