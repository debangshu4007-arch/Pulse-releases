package com.deb.pulse.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.CoachPlan
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.AppSettings
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.data.Diagnostics
import com.deb.pulse.diag.DataType
import com.deb.pulse.diag.ReadState
import com.deb.pulse.diag.SetupInfo
import com.deb.pulse.diag.TypeStatus
import com.deb.pulse.gh.CloudReport
import com.deb.pulse.gh.CloudState
import com.deb.pulse.gh.GhKind
import com.deb.pulse.gh.GhStatus
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.data.Account
import com.deb.pulse.train.data.AccountMode
import com.deb.pulse.ui.ChatMsg
import com.deb.pulse.ui.ChatUi
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.Gate
import com.deb.pulse.ui.screens.AiCoachSettings
import com.deb.pulse.ui.screens.AskPulseScreen
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.DataCheckScreen
import com.deb.pulse.ui.screens.DataControlsScreen
import com.deb.pulse.ui.screens.DataControlsUi
import com.deb.pulse.ui.screens.DataSourceTile
import com.deb.pulse.ui.screens.DataSummary
import com.deb.pulse.ui.screens.DeleteAllScreen
import com.deb.pulse.ui.screens.DeleteUi
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.OnboardingScreen
import com.deb.pulse.ui.screens.SettingsScreen
import com.deb.pulse.ui.screens.SettingsSubPage
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import com.deb.pulse.ui.train.AccountScreen
import com.deb.pulse.ui.train.ProfileDraft
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * v10b-settings renders (-Ppulse.renderOut=design/screens-v1.0/wave-b/v10b-settings): every owned screen in
 * Pulse 393 dp (p), Barbie Pink 393 dp (b), Cyberpunk 393 dp (c) and Pulse 360 dp × font 1.3 (s).
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h2400dp-xhdpi")
class V10bSettingsRender : RenderBase() {
    @After fun resetTheme() = ThemeController.resetForTest()

    private val zone = ZoneId.systemDefault()
    private val demo by lazy { CachedState(ScoreEngine.computeAll(DemoData.generate(60, zone), UserProfile(), zone).takeLast(30), DemoData.coverage, Instant.now(), loaded = true) }
    private val statuses = DataType.entries.map {
        when (it) {
            DataType.STEPS -> TypeStatus(it, ReadState.OK, 59, Instant.now(), setOf("com.google.android.apps.fitness"), 500, 3)
            DataType.EXERCISE -> TypeStatus(it, ReadState.PARTIAL, 0, null, emptySet(), 16300, 2, 1, 3, "no answer within 8 s (2 tries)")
            DataType.HEART_RATE, DataType.SLEEP -> TypeStatus(it, ReadState.OK, 1240, Instant.now(), setOf("com.google.android.apps.fitness"), 900, 2)
            else -> TypeStatus(it, ReadState.EMPTY, 0, null, emptySet(), 20, 2)
        }
    }
    private val setup = SetupInfo("1.0", "Xiaomi 2312DRA50I", 34, "HyperOS OS1.0", "AVAILABLE", "built into Android", "17 (37) · U-ext 23", "5.10.1.health-mobile-1104127814", null, emptyList(), emptyList())
    private val diag get() = Diagnostics(Instant.now(), 18200, null, "incremental", 120, types = statuses, setup = setup, cloud = null)
    private val cloudOk get() = CloudReport("you@example.com", CloudState.OK, null, Instant.now(), 2300, LocalDate.now().minusDays(2), LocalDate.now(),
        GhKind.entries.map { GhStatus(it, ReadState.OK, 200, 30, 1) })
    private val coachKey = CoachUi(hasKey = true, maskedKey = "•••• 9f2c", provider = CoachProvider.OPENCODE, plan = CoachPlan.GO,
        savedKeys = mapOf(CoachProvider.OPENCODE to "•••• 9f2c"), testResult = "OK · OpenCode Go · glm-5.3-flash", testOk = true)

    private enum class V(val tag: String, val preset: Int, val fs: Float) { P("p", 0, 1f), B("b", 4, 1f), C("c", 2, 1f), S("s", 0, 1.3f), BB("barbie", 4, 1f), CC("citrus", 5, 1f) }

    @Composable private fun scaled(fs: Float, content: @Composable () -> Unit) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fs)) { content() }
    }

    /** Sets theme + size for [v], shows [content], shoots `<name>-<v>`. [h] = page height at 393 dp (360 × 1.3 gets +35 %). */
    private fun render(name: String, v: V, h: Int, ms: Long = 1400, after: (() -> Unit)? = null, content: @Composable () -> Unit) {
        val w = if (v == V.S) 360 else 393
        val hh = if (v == V.S) (h * 1.35).toInt() else h
        RuntimeEnvironment.setQualifiers("w${w}dp-h${hh}dp-xhdpi")
        ThemeController.resetForTest(null, ThemeConfig(presetId = Presets.ids[v.preset], basePresetId = Presets.ids[v.preset]))
        show { scaled(v.fs) { content() } }
        after?.invoke()
        shot("$name-${v.tag}", ms)
    }

    // ------------------------------------------------------------------ Settings main

    @Composable private fun settingsMain(themeOpen: Boolean = false) {
        val vm = remember { com.deb.pulse.ui.TrainViewModel(app) }
        SettingsScreen(AppSettings(profile = UserProfile(28, Sex.MALE, null), ghAccount = "you@example.com"), demo, emptySet(), diag, {}, {}, {}, {}, {}, {}, showBack = false,
            onOpen = {},
            account = { com.deb.pulse.ui.train.AccountSettings(vm, Account(AccountMode.LOCAL, "Deb", 65.0, loaded = true), 28, Sex.MALE) },
            coach = { AiCoachSettings(coachKey, {}, {}, {}, {}, {}, {}) },
            dataSource = { DataSourceTile(AppSettings(ghAccount = "you@example.com"), cloudOk, false, null, {}, {}, {}, {}) },
            themeOpenAtStart = themeOpen)
    }
    @Composable private fun <T> remember(f: () -> T): T = androidx.compose.runtime.remember { f() }

    @Test fun s01p() = render("01-settings", V.P, 4600) { settingsMain() }
    @Test fun s01b() = render("01-settings", V.B, 4600) { settingsMain() }
    @Test fun s01c() = render("01-settings", V.C, 4600) { settingsMain() }
    @Test fun s01s() = render("01-settings", V.S, 4600) { settingsMain() }
    /** Top of Settings at phone height, plus the dirty sleep-need state (Save & recompute visible). */
    @Test fun s02top() = render("02-settings-top", V.P, 852) { settingsMain() }
    @Test fun s03dirty() = render("03-settings-sleep-dirty", V.P, 4600, after = {
        rule.mainClock.advanceTimeBy(400); rule.onNodeWithTag("toggle:Sleep need override").performClick() }) { settingsMain() }

    @Test fun s05p() = render("05-settings-theme-open", V.P, 2400) { settingsMain(themeOpen = true) }
    @Test fun s05b() = render("05-settings-theme-open", V.B, 2400) { settingsMain(themeOpen = true) }
    @Test fun s05s() = render("05-settings-theme-open", V.S, 2400) { settingsMain(themeOpen = true) }

    // ------------------------------------------------------------------ AI coach (no key, Custom provider list open)

    @Composable private fun coachNoKey() = Box(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
        AiCoachSettings(CoachUi(provider = CoachProvider.OPENROUTER), {}, {}, {}, {}, {}, {}, pickerOpen = true)
    }
    @Test fun s04p() = render("04-coach-settings-nokey", V.P, 1500) { coachNoKey() }
    @Test fun s04s() = render("04-coach-settings-nokey", V.S, 1500) { coachNoKey() }

    // ------------------------------------------------------------------ Data check

    @Composable private fun dataCheck() = DataCheckScreen(diag.copy(cloud = cloudOk), null, false, {}, {}, ghAccount = "you@example.com")
    @Test fun s10p() = render("10-datacheck", V.P, 3600) { dataCheck() }
    @Test fun s10b() = render("10-datacheck", V.B, 3600) { dataCheck() }
    @Test fun s10c() = render("10-datacheck", V.C, 3600) { dataCheck() }
    @Test fun s10s() = render("10-datacheck", V.S, 3600) { dataCheck() }

    // ------------------------------------------------------------------ Your data / Delete all

    private val summary = DataSummary(logs = 412, attachments = 6, attachmentBytes = 2_400_000, inHealthConnect = 120, workouts = 38, routines = 5, scoreDays = 96, medSessions = 21)
    @Composable private fun yourData() = DataControlsScreen(DataControlsUi(summary), {}, {}, {}, {}, {})
    @Test fun s20p() = render("20-your-data", V.P, 1700) { yourData() }
    @Test fun s20b() = render("20-your-data", V.B, 1700) { yourData() }
    @Test fun s20c() = render("20-your-data", V.C, 1700) { yourData() }
    @Test fun s20s() = render("20-your-data", V.S, 1700) { yourData() }

    @Composable private fun deleteAll(typed: String) = DeleteAllScreen(DataControlsUi(summary, delete = DeleteUi.Confirm(typed = typed)), {}, {}, {}, {}, {}, {})
    @Test fun s21p() = render("21-delete-all", V.P, 2000) { deleteAll("DEL") }
    @Test fun s21b() = render("21-delete-all", V.B, 2000) { deleteAll("DEL") }
    @Test fun s21c() = render("21-delete-all", V.C, 2000) { deleteAll("DEL") }
    @Test fun s21s() = render("21-delete-all", V.S, 2000) { deleteAll("DEL") }
    @Test fun s22confirmed() = render("22-delete-all-confirmed", V.P, 2000) { deleteAll("DELETE") }

    // ------------------------------------------------------------------ Onboarding / Account

    @Composable private fun onboarding() = OnboardingScreen(Gate.NEEDS_PERMISSION, {}, {}, {})
    @Test fun s30p() = render("30-onboarding", V.P, 1500) { onboarding() }
    @Test fun s30b() = render("30-onboarding", V.B, 1500) { onboarding() }
    @Test fun s30c() = render("30-onboarding", V.C, 1500) { onboarding() }
    @Test fun s30s() = render("30-onboarding", V.S, 1500) { onboarding() }

    @Composable private fun accountChoose() = AccountScreen(ProfileDraft("Deb", 28, Sex.MALE, 65.0), false, false, {}, { _, _, _ -> })
    @Test fun s31p() = render("31-account-choose", V.P, 1000) { accountChoose() }
    @Test fun s31s() = render("31-account-choose", V.S, 1000) { accountChoose() }

    /** The profile form (tap "Local profile"). */
    private fun accountForm(v: V) = render("32-account-profile", v, 1300, after = {
        rule.mainClock.advanceTimeBy(600)
        rule.onNode(androidx.compose.ui.test.hasText("Local profile")).performClick()
    }) { accountChoose() }
    @Test fun s32p() = accountForm(V.P)
    @Test fun s32b() = accountForm(V.B)
    @Test fun s32c() = accountForm(V.C)
    @Test fun s32s() = accountForm(V.S)

    // ------------------------------------------------------------------ Ask Pulse / Coach card

    private val chat = ChatUi(listOf(
        ChatMsg(1, "user", "Why is my recovery lower today?"),
        ChatMsg(2, "assistant", "Mostly HRV: 52 ms last night against your 30-day norm of 61 ms. Resting HR (56 bpm) and sleep (7 h 12 min) were normal, so it's likely yesterday's 14.2 strain leg session rather than illness."),
        ChatMsg(3, "user", "Should I train legs again?"),
        ChatMsg(4, "assistant", "Not hard. Keep it to zone 2 or upper body today and let HRV come back toward 60 ms first."),
    ))
    private val coachAi = CoachUi(hasKey = true, maskedKey = "•••• 9f2c")
    @Composable private fun ask() = AskPulseScreen(chat, coachAi, Detail.RECOVERY, {}, {}, {}, {})
    @Test fun s40p() = render("40-ask-pulse", V.P, 852) { ask() }
    @Test fun s40b() = render("40-ask-pulse", V.B, 852) { ask() }
    @Test fun s40c() = render("40-ask-pulse", V.C, 852) { ask() }
    @Test fun s40s() = render("40-ask-pulse", V.S, 800) { ask() }
    @Test fun s41p() = render("41-ask-empty", V.P, 852) { AskPulseScreen(ChatUi(), coachAi, Detail.HRV, {}, {}, {}, {}) }
    @Test fun s42s() = render("42-ask-nokey", V.S, 800) { AskPulseScreen(ChatUi(), CoachUi(), null, {}, {}, {}, {}) }

    @Composable private fun coachCard() = Box(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
        CoachCard(CoachUi(note = RuleCoach.note(demo.scores), noteInfo = "Rule-based note"), paletteOf(Detail.RECOVERY, demo.scores.lastOrNull()), onAsk = {}, onRefresh = {})
    }
    @Test fun s43p() = render("43-coach-card", V.P, 600) { coachCard() }
    @Test fun s43s() = render("43-coach-card", V.S, 600) { coachCard() }

    // ------------------------------------------------------------------ Settings sub-page (Logging, content owned by meal-fix)

    @Test fun s50s() = render("50-subpage-logging", V.S, 1300) {
        SettingsSubPage("Logging", "How weight, height and water are shown, and which BMI bands to use.", {}) {
            com.deb.pulse.ui.log.LogSettings(com.deb.pulse.log.UnitSystem.METRIC, com.deb.pulse.log.BmiCutoffs.ASIA_PACIFIC, {}, {})
        }
    }

    // ------------------------------------------------------------------ v1.0.1 themes
    @Test fun v101SettingsBarbie() = render("v101-settings", V.BB, 852) { settingsMain() }
    @Test fun v101SettingsCitrus() = render("v101-settings", V.CC, 852) { settingsMain() }
    @Test fun v101SettingsFullBarbie() = render("v101-settings-full", V.BB, 4600) { settingsMain() }
    @Test fun v101SettingsFullCitrus() = render("v101-settings-full", V.CC, 4600) { settingsMain() }
}
