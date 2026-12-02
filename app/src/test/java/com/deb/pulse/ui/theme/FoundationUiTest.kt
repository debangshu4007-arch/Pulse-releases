package com.deb.pulse.ui.theme

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.sentenceCase
import com.deb.pulse.ui.fx.GlassChip
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.GradientPill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** v1.0 wave B foundation primitives (Robolectric + Compose test): sentence case, toggle delegation, fade-through. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h851dp")
class FoundationUiTest {
    /** The ui-test-manifest activity isn't merged for unit tests; register it with Robolectric first (outer rule). */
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

    @Before fun setUp() { com.deb.pulse.ui.fx.FxClock.enabled = false; ThemeController.resetForTest() }

    // ------------------------------------------------------------------------------------------- sentence case

    @Test fun pillsDefaultToSentenceCase() {
        rule.setContent {
            PulseTheme {
                androidx.compose.foundation.layout.Column {
                    GradientPill("Save workout") {}
                    GlassPill("Add exercise") {}
                    GlassChip("Last 30 days", selected = true) {}
                    PulseButton("Keep going", {})
                    com.deb.pulse.ui.components.StatusChip("NO DATA", com.deb.pulse.ui.P.Grey)
                }
            }
        }
        rule.onNodeWithText("Save workout").assertExists()
        rule.onNodeWithText("Add exercise").assertExists()
        rule.onNodeWithText("Last 30 days").assertExists()
        rule.onNodeWithText("Keep going").assertExists()
        rule.onNodeWithText("No data").assertExists()
        assertEquals(0, rule.onAllNodesWithText("SAVE WORKOUT").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("ADD EXERCISE").fetchSemanticsNodes().size)
        assertEquals(0, rule.onAllNodesWithText("NO DATA").fetchSemanticsNodes().size)
    }

    @Test fun upperStillAvailableWhenAskedFor() {
        rule.setContent { PulseTheme { GlassPill("Plates", upper = true) {} } }
        rule.onNodeWithText("PLATES").assertExists()
    }

    @Test fun sentenceCaseHelper() {
        assertEquals("No data", sentenceCase("NO DATA"))
        assertEquals("Zone 2", sentenceCase("ZONE 2"))
        assertEquals("HRV low", sentenceCase("HRV LOW"))
        assertEquals("Rising", sentenceCase("RISING"))
        assertEquals("Already fine", sentenceCase("Already fine"))
        assertEquals("—", sentenceCase("—"))
    }

    // ------------------------------------------------------------------------------------------- disabled

    @Test fun disabledPillsAreNotClickable() {
        var clicks = 0
        rule.setContent {
            PulseTheme {
                androidx.compose.foundation.layout.Column {
                    GradientPill("Estimate", enabled = false, modifier = Modifier.testTag("g")) { clicks++ }
                    PulseButton("Delete", { clicks++ }, kind = ButtonKind.Destructive, enabled = false, modifier = Modifier.testTag("b"))
                }
            }
        }
        rule.onNodeWithTag("g").assertIsNotEnabled().performClick()
        rule.onNodeWithTag("b", useUnmergedTree = true).performClick()
        rule.waitForIdle()
        assertEquals(0, clicks)
    }

    // ------------------------------------------------------------------------------------------- toggle delegation

    @Suppress("DEPRECATION")
    @Test fun legacyToggleDelegatesToGlassToggle() {
        var on by mutableStateOf(false)
        rule.setContent { PulseTheme { com.deb.pulse.ui.fx.GlassToggle(on, modifier = Modifier.testTag("t")) { on = it } } }
        // the legacy API now has the shared toggle's Switch semantics and 48 dp target
        rule.onNodeWithTag("t").assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).assertIsOff()
        val b = rule.onNodeWithTag("t").fetchSemanticsNode().boundsInRoot
        val d = rule.density.density
        assertTrue("toggle target ${b.height / d} dp", b.height / d >= 47.9f && b.width / d >= 52f)
        rule.onNodeWithTag("t").performClick()
        rule.waitForIdle()
        assertTrue(on)
        rule.onNodeWithTag("t").assertIsOn()
    }

    // ------------------------------------------------------------------------------------------- fade-through

    /**
     * Drives the route spec with the manual clock: the outgoing tab is gone once its 90 ms fade-out is over and the
     * incoming tab lands at full size. (The pixel-level "never both visible" check runs in V10FoundationRender's
     * fade-through frames, which need native graphics.)
     */
    @Test fun tabSwitchIsFadeThrough() {
        var route by mutableStateOf("tab:TODAY")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme {
                AnimatedContent(route, transitionSpec = { RouteMotion.spec(this, reduce = false) }, label = "t") { r ->
                    Box(Modifier.size(100.dp).testTag(r)) { Text(r) }
                }
            }
        }
        rule.mainClock.advanceTimeBy(100)
        route = "tab:TRAIN"
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(50)
        // mid fade-out: the incoming tab is composed but scaled down (0.92 → 1 runs 90–300 ms)
        rule.onNodeWithText("tab:TODAY").assertExists()
        rule.mainClock.advanceTimeBy(400)
        assertEquals(0, rule.onAllNodesWithText("tab:TODAY").fetchSemanticsNodes().size)
        val b = rule.onNodeWithTag("tab:TRAIN").fetchSemanticsNode().boundsInRoot
        assertEquals(100f, b.width / rule.density.density, 0.5f)
    }

    @Test fun detailRoutesKeepTheContainerSpec() {
        // card → detail is not a fade-through (the container transform owns it); reduce-motion snaps both
        assertEquals(RouteMotion.Kind.Container, RouteMotion.kind("tab:TODAY", "detail:HRV"))
        assertEquals(androidx.compose.animation.EnterTransition.None, PulseMotion.fadeThroughIn(reduce = true))
        assertEquals(androidx.compose.animation.ExitTransition.None, PulseMotion.fadeThroughOut(reduce = true))
    }
}
