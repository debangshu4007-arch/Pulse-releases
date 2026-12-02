package com.deb.pulse.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.data.AppSettings
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.Diagnostics
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.screens.SettingsScreen
import com.deb.pulse.ui.screens.SettingsStage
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

/**
 * v1.3.2 Settings jank (Deb 1 Nov #8): scrolling never recomposes the screen, a toggle moves on tap even before the
 * store answers, the staged lower half arrives a couple of frames after entry, and the Profile row replaces the form.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h900dp")
class SettingsPerfTest {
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

    private val scroll = ScrollState(0)
    private val haptics = mutableListOf<Boolean>()

    /** onHaptics does NOT write back (a slow store): the toggle must still show the tap. */
    private fun show(st: androidx.compose.runtime.MutableState<AppSettings>, staged: Boolean = false) = rule.setContent {
        PulseTheme {
            SettingsScreen(st.value, CachedState(), emptySet(), Diagnostics(), onSave = {}, onDemo = {}, onAnimations = {},
                onHaptics = { haptics += it }, onDataCheck = {}, onBack = {}, showBack = false, scroll = scroll,
                appearance = { androidx.compose.material3.Text("THEME-PICKER") }, staged = staged)
        }
    }

    @Test fun scrollingDoesNotRecomposeTheScreen() {
        show(mutableStateOf(AppSettings()))
        rule.waitForIdle()
        val before = SettingsStage.compositions
        repeat(30) { i -> rule.runOnIdle { scroll.dispatchRawDelta(if (i < 20) 40f else -25f) } }
        rule.waitForIdle()
        assertTrue("scrolled", scroll.value > 0)
        assertEquals("root recompositions while scrolling", before, SettingsStage.compositions)
    }

    @Test fun toggleMovesOnTapBeforeTheStoreAnswers() {
        val st = mutableStateOf(AppSettings(haptics = false))
        show(st)
        rule.onNodeWithTag("toggle:Haptics").assertIsOff().performClick()
        rule.onNodeWithTag("toggle:Haptics").assertIsOn()          // optimistic: the store has not written back
        assertEquals(listOf(true), haptics)
        st.value = st.value.copy(haptics = true); rule.waitForIdle() // the store catches up
        st.value = st.value.copy(haptics = false)                   // a later store value (reload / other device) wins
        rule.waitForIdle()
        rule.onNodeWithTag("toggle:Haptics").assertIsOff()
    }

    @Test fun stagedLowerHalfArrivesAfterEntry() {
        show(mutableStateOf(AppSettings()), staged = true)
        rule.waitForIdle()
        rule.onNodeWithText("Data check").assertExists()
    }
}
