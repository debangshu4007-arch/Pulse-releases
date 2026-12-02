package com.deb.pulse.ui.settings

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.data.AppSettings
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DeleteOutcome
import com.deb.pulse.data.Diagnostics
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.screens.DataSummary
import com.deb.pulse.ui.screens.SettingsScreen
import com.deb.pulse.ui.screens.SleepNeedDraft
import com.deb.pulse.ui.screens.afterDelete
import com.deb.pulse.ui.screens.deleteLists
import com.deb.pulse.ui.screens.modelChipLabel
import com.deb.pulse.ui.theme.CustomTheme
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.Seed
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import com.deb.pulse.ui.train.ProfileDraft
import com.deb.pulse.ui.train.ProfileEdit
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * v1.0 Settings (v10b-settings): "Save & recompute" only when something changed, GlassToggle state round-trips
 * through the persisted AppSettings, the start-over theme reset path, Delete-all lists and the model chip formatter.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h4000dp")
class SettingsV10Test {
    @get:Rule(order = 0) val registerHost = org.junit.rules.TestRule { base, _ ->
        object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                val a = ApplicationProvider.getApplicationContext<android.app.Application>()
                org.robolectric.Shadows.shadowOf(a.packageManager).addActivityIfNotPresent(android.content.ComponentName(a, androidx.activity.ComponentActivity::class.java))
                base.evaluate()
            }
        }
    }
    @get:Rule(order = 1) val rule = createComposeRule()

    @Before fun setUp() { com.deb.pulse.ui.fx.FxClock.enabled = false; ThemeController.resetForTest() }
    @After fun tearDown() = ThemeController.resetForTest()

    // ------------------------------------------------------------------ save button logic (pure)

    @Test fun sleepNeedDirtyOnlyWhenChanged() {
        assertFalse(SleepNeedDraft.dirty(null, false, 7.5f))             // nothing saved, nothing set
        assertFalse(SleepNeedDraft.dirty(null, false, 9f))               // slider value ignored while override is off
        assertTrue(SleepNeedDraft.dirty(null, true, 7.5f))               // turning the override on is a change
        assertFalse(SleepNeedDraft.dirty(480.0, true, 8f))               // same as saved
        assertTrue(SleepNeedDraft.dirty(480.0, true, 8.25f))             // moved the slider
        assertTrue(SleepNeedDraft.dirty(480.0, false, 8f))               // turned the override off
        assertFalse(SleepNeedDraft.dirty(480.2, true, 8f))               // float noise under half a minute
        assertEquals(450.0, SleepNeedDraft.minutes(true, 7.5f)!!, 1e-6)
        assertNull(SleepNeedDraft.minutes(false, 7.5f))
        assertEquals(8.25f, SleepNeedDraft.snap(8.2f), 1e-6f)
        assertEquals(10f, SleepNeedDraft.snap(11f), 1e-6f)
        assertEquals(7.5f, SleepNeedDraft.hours(null), 1e-6f)
    }

    @Test fun profileSaveOnlyWhenEdited() {
        val saved = ProfileDraft("Deb", 28, Sex.MALE, 65.0)
        assertFalse(ProfileEdit.dirty(null, saved))
        assertFalse(ProfileEdit.dirty(saved.copy(name = "Deb  "), saved))
        assertTrue(ProfileEdit.dirty(saved.copy(age = 29), saved))
    }

    // ------------------------------------------------------------------ save button visibility (compose)

    private fun settingsScreen(state: androidx.compose.runtime.MutableState<AppSettings>, saved: MutableList<UserProfile> = mutableListOf(),
                               anim: MutableList<Boolean> = mutableListOf(), demo: MutableList<Boolean> = mutableListOf()) {
        rule.setContent {
            PulseTheme {
                SettingsScreen(state.value, CachedState(), emptySet(), Diagnostics(),
                    onSave = { saved += it; state.value = state.value.copy(profile = it) },
                    onDemo = { demo += it; state.value = state.value.copy(demoMode = it) },
                    onAnimations = { anim += it; state.value = state.value.copy(animations = it) },
                    onHaptics = { state.value = state.value.copy(haptics = it) },
                    onDataCheck = {}, onBack = {}, showBack = false, appearance = { androidx.compose.material3.Text("THEME-PICKER") })
            }
        }
    }

    @Test fun saveAndRecomputeAppearsOnlyWhenDirty() {
        val st = mutableStateOf(AppSettings(profile = UserProfile(28, Sex.MALE, null)))
        val saved = mutableListOf<UserProfile>()
        settingsScreen(st, saved)
        rule.onAllNodesWithText("Save & recompute").assertCountEquals(0)
        rule.onNodeWithTag("toggle:Sleep need override").performClick()
        rule.onNodeWithText("Save & recompute").assertExists()
        rule.onNodeWithTag("toggle:Sleep need override").performClick()            // back to the saved state
        rule.onAllNodesWithText("Save & recompute").assertCountEquals(0)
        rule.onNodeWithTag("toggle:Sleep need override").performClick()
        rule.onNodeWithText("Save & recompute").performClick()
        rule.waitForIdle()
        assertEquals(1, saved.size)
        assertEquals(450.0, saved.single().sleepNeedOverrideMin!!, 1e-6)
        rule.onAllNodesWithText("Save & recompute").assertCountEquals(0)          // saved = clean again
    }

    @Test fun themeRowNamesTheCurrentThemeAndOpensThePicker() {
        settingsScreen(mutableStateOf(AppSettings()))
        rule.onNodeWithText("Pulse").assertExists()                              // collapsed: current preset name
        rule.onAllNodesWithText("THEME-PICKER").assertCountEquals(0)
        rule.onNodeWithText("Change").performClick()
        rule.onNodeWithText("THEME-PICKER").assertExists()
        ThemeController.select(Presets.ids[4])                                    // Barbie Pink
        rule.onNodeWithText("Close").performClick()
        rule.onNodeWithText(Presets.byId(Presets.ids[4])!!.name).assertExists()
    }

    // ------------------------------------------------------------------ toggle state persistence

    @Test fun togglesReflectPersistedSettings() {
        val st = mutableStateOf(AppSettings(animations = true, demoMode = false))
        val anim = mutableListOf<Boolean>(); val demo = mutableListOf<Boolean>()
        settingsScreen(st, anim = anim, demo = demo)
        rule.onNodeWithTag("toggle:Animations").assertIsOn()
        rule.onNodeWithTag("toggle:Demo data").assertIsOff()
        rule.onNodeWithTag("toggle:Animations").performClick()
        rule.onNodeWithTag("toggle:Demo data").performClick()
        rule.waitForIdle()
        assertEquals(listOf(false), anim); assertEquals(listOf(true), demo)
        rule.onNodeWithTag("toggle:Animations").assertIsOff()
        rule.onNodeWithTag("toggle:Demo data").assertIsOn()
        // a settings reload (e.g. after process restart) with the stored values shows the same states
        st.value = AppSettings(animations = false, demoMode = true)
        rule.waitForIdle()
        rule.onNodeWithTag("toggle:Animations").assertIsOff()
        rule.onNodeWithTag("toggle:Demo data").assertIsOn()
    }

    // ------------------------------------------------------------------ theme reset path

    @Test fun startOverResetsThemeOnlyAfterACompletedDelete() = runBlocking {
        val custom = CustomTheme(listOf(Seed(androidx.compose.ui.graphics.Color(0xFFE91E63), 10), Seed(androidx.compose.ui.graphics.Color(0xFF101010), 20)))
        ThemeController.resetForTest(null, ThemeConfig(presetId = Presets.CUSTOM, custom = custom, basePresetId = Presets.ids[4], imageRef = "img.png", updatedAt = 5))
        var images = 0
        val reset: suspend () -> Unit = { ThemeController.startOver(null) { images++ } }

        assertFalse(afterDelete(DeleteOutcome.HcFailed("timeout"), reset))
        assertFalse(afterDelete(DeleteOutcome.Failed(com.deb.pulse.data.DeleteStep.LOGS, "io", emptyList()), reset))
        assertEquals(Presets.CUSTOM, ThemeController.config.presetId)             // nothing deleted = look kept
        assertEquals(0, images)

        assertTrue(afterDelete(DeleteOutcome.Done(emptyList(), false, emptyList()), reset))
        val c = ThemeController.config
        assertEquals(Presets.ids[0], c.presetId)
        assertEquals(Presets.ids[0], c.basePresetId)
        assertNull(c.custom); assertNull(c.imageRef)
        assertEquals(1, images)
        assertEquals(Presets.PulseDefault.id, ThemeController.tokens.id)
    }

    @Test fun resetFailureNeverBreaksTheDeleteResult() = runBlocking {
        assertTrue(afterDelete(DeleteOutcome.Done(emptyList(), true, emptyList())) { error("disk full") })
    }

    @Test fun deleteListNamesTheTheme() {
        val (gone, stays) = deleteLists(DataSummary(workouts = 3, routines = 1), keepWorkouts = true)
        assertTrue(gone.any { it.first == "Theme" })
        assertTrue(stays.any { it.first == "Workouts" })
        val (gone2, stays2) = deleteLists(DataSummary(), keepWorkouts = false)
        assertTrue(gone2.any { it.first == "Workouts" }); assertFalse(stays2.any { it.first == "Workouts" })
    }

    // ------------------------------------------------------------------ model chip label (review #7 "Claude Haiku 5 5")

    @Test fun modelChipJoinsDashedVersions() {
        assertEquals("Claude Haiku 5.5", modelChipLabel("anthropic/claude-haiku-5-5"))
        assertEquals("GPT 6 Luna", modelChipLabel("gpt-6-luna"))
        assertEquals("Gemini 3.8 Flash", modelChipLabel("gemini-3.8-flash"))
        assertEquals("Llama 4.1.2 Instruct", modelChipLabel("llama-4-1-2-instruct"))
    }

    // ------------------------------------------------------------------ AI note bedtime agrees with Bed & wake (review #11)

    @Test fun aiBedtimeOutsideUsualWindowIsReplaced() {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val scores = com.deb.pulse.score.ScoreEngine.computeAll(com.deb.pulse.data.DemoData.generate(30, zone), UserProfile(), zone)
        val usual = com.deb.pulse.coach.SleepTiming.medianBed(com.deb.pulse.coach.SleepTiming.lastNights(scores), zone)
        org.junit.Assume.assumeTrue(usual != null)
        val base = com.deb.pulse.coach.RuleCoach.note(scores, zone)
        val rule = com.deb.pulse.coach.RuleCoach.bedtime(scores, zone)
        val wild = base.copy(bedtime = com.deb.pulse.coach.SleepTiming.clockOf(usual!! - 180))   // 3 h before usual (the "20:15" bug)
        assertEquals(rule, com.deb.pulse.ui.CoachNoteSanity.bedtime(wild, scores, zone).bedtime)
        val fine = base.copy(bedtime = com.deb.pulse.coach.SleepTiming.clockOf(usual))
        assertEquals(fine, com.deb.pulse.ui.CoachNoteSanity.bedtime(fine, scores, zone))
        assertEquals(rule, com.deb.pulse.ui.CoachNoteSanity.bedtime(base.copy(bedtime = "around ten"), scores, zone).bedtime)
        assertEquals(wild, com.deb.pulse.ui.CoachNoteSanity.bedtime(wild, emptyList(), zone))        // no nights: untouched
    }
}
