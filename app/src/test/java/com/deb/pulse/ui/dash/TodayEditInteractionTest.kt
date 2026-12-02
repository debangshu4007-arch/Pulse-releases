package com.deb.pulse.ui.dash

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performCustomAccessibilityActionWithLabel
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.screens.HomeScreen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * v1.0 today-edit interaction tests (Robolectric, legacy graphics, so they run on any host in the normal suite):
 * - no accidental entry: long press / a resting finger / scrolling on cards never opens Customize Today;
 * - the Edit Today pill is the way in, Done (and the Dialog) the way out;
 * - drag starts only from the ≡ handle (a drag on the row body scrolls the page, order unchanged);
 * - TalkBack move actions, switch / size / pin / add controls, reset with confirm;
 * - persistence through a real [LayoutStore] (temp DataStore), the same wiring the app uses ([rememberStoreDash]).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h4200dp")
@OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
class TodayEditInteractionTest {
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

    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val demo by lazy {
        CachedState(ScoreEngine.computeAll(DemoData.generate(40, zone), UserProfile(), zone).takeLast(30), DemoData.coverage, Instant.now(), loaded = true)
    }
    private val logs by lazy { TodayFixtures.logs(today, zone) }
    private val routes = mutableListOf<String>()
    private var dash: TodayDash? = null

    private val dir: File = Files.createTempDirectory("pulse_layout_ui").toFile()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @Before fun noLoops() { com.deb.pulse.ui.fx.FxClock.enabled = false }
    @After fun tearDown() { com.deb.pulse.ui.fx.FxClock.enabled = true; scope.cancel(); dir.deleteRecursively() }

    @Composable private fun today(d: TodayDash) =
        HomeScreen(demo, true, false, null, null, emptyList(), null, {}, {}, {}, {}, dash = d)

    /** In-memory dash (edits apply synchronously). animations = false also stops the waveform frame loops. */
    private fun showStatic(initial: DashboardLayout = DashboardLayout.default()) {
        rule.setContent {
            PulseTheme(animations = false) {
                val d = rememberStaticDash(initial, logs, onRoute = { routes += it })
                dash = d
                today(d)
            }
        }
        rule.waitForIdle()
    }

    private fun store() = LayoutStore(PreferenceDataStoreFactory.create(scope = scope) { File(dir, "pulse_layout.preferences_pb") })

    private fun showStore(store: LayoutStore) {
        rule.setContent {
            PulseTheme(animations = false) {
                val d = rememberStoreDash(store, logs, onRoute = { routes += it })
                dash = d
                if (d != null) today(d)
            }
        }
        rule.waitUntil(5_000) { dash != null }
        rule.waitForIdle()
    }

    private val layout get() = dash!!.layout
    private fun visible() = Customize.visible(layout)
    private fun editOpen() = rule.onAllNodes(androidx.compose.ui.test.hasTestTag("customize-today")).fetchSemanticsNodes().isNotEmpty()
    private fun open() { rule.onNodeWithTag("edit-today").performClick(); rule.waitForIdle(); assertTrue(editOpen()) }
    private fun top(tag: String) = rule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot.top

    /** A real drag on a node, split into frames so the reorder library sees every step (down, moves, up). */
    private fun drag(tag: String, dy: Float, steps: Int = 24, at: (androidx.compose.ui.test.TouchInjectionScope) -> Offset = { it.center }) {
        val n = rule.onNodeWithTag(tag)
        n.performTouchInput { down(at(this)) }
        rule.mainClock.advanceTimeBy(32)
        repeat(steps) {
            rule.onNodeWithTag("customize-list").performTouchInput { moveBy(Offset(0f, dy / steps)) }
            rule.mainClock.advanceTimeBy(16)
            rule.waitForIdle()
        }
        rule.onNodeWithTag("customize-list").performTouchInput { up() }
        rule.waitForIdle()
    }

    // ------------------------------------------------------------------ no accidental entry

    @Test fun longPressOnCardsNeverOpensEdit() {
        showStatic()
        listOf("card-DRIVERS", "card-STRAIN", "card-SLEEP", "card-water", "card-weight", "card-meals", "card-meditation", "card-STEPS").forEach { tag ->
            rule.onNodeWithTag(tag).performTouchInput { longClick(durationMillis = 1_500) }
            rule.waitForIdle()
            assertFalse("long press on $tag opened edit", editOpen())
        }
    }

    @Test fun restingFingerAndScrollingNeverOpenEdit() {
        showStatic()
        // finger resting still on a card for 3 s (the Xiaomi report), then lifting
        rule.onNodeWithTag("card-water").performTouchInput { down(center); advanceEventTime(3_000); up() }
        rule.waitForIdle()
        assertFalse(editOpen())
        // a slow scroll that starts with a hold on a card
        rule.onNodeWithTag("card-HRV").performTouchInput { down(center); advanceEventTime(900); moveBy(Offset(0f, -300f), 400); up() }
        rule.waitForIdle()
        assertFalse(editOpen())
        rule.onNodeWithTag("card-meals").performTouchInput { swipeUp() }
        rule.onNodeWithTag("card-meals").performTouchInput { swipeDown() }
        rule.waitForIdle()
        assertFalse(editOpen())
        assertEquals(DashboardLayout.default(), layout)
    }

    @Test fun editPillOpensAndDoneCloses() {
        showStatic()
        assertFalse(editOpen())
        open()
        rule.onNodeWithTag("customize-preview").assertExists()
        rule.onNodeWithTag("customize-done").performClick()
        rule.waitForIdle()
        assertFalse(editOpen())
    }

    @Test fun cardTapStillOpensItsPage() {
        showStatic()
        rule.onNodeWithTag("card-water").performClick()
        rule.waitForIdle()
        assertEquals(listOf("log:WATER"), routes)
        assertFalse(editOpen())
    }

    /** Design review #10: a half card without a partner takes the whole row (no empty column). */
    @Test fun loneHalfCardFillsTheRow() {
        showStatic(Layout.hide(DashboardLayout.default(), "weight"))
        val water = rule.onNodeWithTag("card-water").fetchSemanticsNode().boundsInRoot
        val steps = rule.onNodeWithTag("card-STEPS").fetchSemanticsNode().boundsInRoot
        assertEquals(steps.width, water.width, 1f)
        // a real pair still splits the row
        val hr = rule.onNodeWithTag("card-HR").fetchSemanticsNode().boundsInRoot
        assertTrue(hr.width < steps.width * 0.6f)
    }

    // ------------------------------------------------------------------ drag only from the handle

    @Test fun dragOnRowBodyDoesNotReorder() {
        showStatic()
        open()
        val before = visible()
        // middle of the row = title / chips area, not the handle
        drag("edit-recovery", 260f)
        assertEquals(before, visible())
        drag("edit-steps", -260f) { Offset(it.width * 0.55f, it.height / 2f) }
        assertEquals(before, visible())
    }

    @Test fun dragFromHandleReorders() {
        showStatic()
        open()
        val before = visible()
        assertEquals(1, before.indexOf("recovery"))
        drag("handle-recovery", 200f)
        val after = visible()
        assertNotEquals(before, after)
        assertTrue("recovery moved down: $after", after.indexOf("recovery") > 1)
        assertEquals(before.toSet(), after.toSet())
        // the list on screen shows the committed order
        assertTrue(top("edit-strain") < top("edit-recovery"))
    }

    @Test fun dragNeverCrossesThePinnedBoundary() {
        showStatic(Layout.pin(DashboardLayout.default(), "water", true))
        open()
        assertEquals("water", visible().first())
        drag("handle-water", 600f)
        assertEquals("water", visible().first())
        drag("handle-coach", -400f)
        assertEquals("water", visible().first())
    }

    // ------------------------------------------------------------------ controls + accessibility

    @Test fun accessibilityMoveActions() {
        showStatic()
        open()
        rule.onNodeWithTag("handle-recovery").performCustomAccessibilityActionWithLabel("Move down")
        rule.waitForIdle()
        assertEquals(listOf("coach", "strain", "recovery"), visible().take(3))
        rule.onNodeWithTag("handle-recovery").performCustomAccessibilityActionWithLabel("Move up")
        rule.waitForIdle()
        assertEquals(listOf("coach", "recovery", "strain"), visible().take(3))
        rule.onNodeWithTag("handle-recovery").performCustomAccessibilityActionWithLabel("Pin to top")
        rule.waitForIdle()
        assertTrue(layout.isPinned("recovery"))
        assertEquals("recovery", visible().first())
    }

    @Test fun switchSizePinAndAdd() {
        showStatic()
        open()
        rule.onNodeWithTag("toggle-water").performClick(); rule.waitForIdle()
        assertTrue("water" in layout.hidden)
        rule.onNodeWithTag("hidden-water").assertExists()
        rule.onNodeWithTag("toggle-water").performClick(); rule.waitForIdle()
        assertTrue(layout.isVisible("water"))
        rule.onNodeWithTag("size-water-full").performClick(); rule.waitForIdle()
        assertEquals(CardSize.FULL, Layout.sizeOf(layout, "water"))
        rule.onNodeWithTag("size-water-half").performClick(); rule.waitForIdle()
        assertEquals(CardSize.HALF, Layout.sizeOf(layout, "water"))
        rule.onNodeWithTag("pin-steps").performClick(); rule.waitForIdle()
        assertEquals("steps", visible().first())
        rule.onNodeWithTag("add-bp").performClick(); rule.waitForIdle()
        assertTrue(layout.isVisible("bp"))
        rule.onNodeWithTag("edit-bp").assertExists()
    }

    @Test fun resetAsksFirst() {
        showStatic(Layout.pin(Layout.hide(DashboardLayout.default(), "debt"), "water", true))
        open()
        val changed = layout
        rule.onNodeWithTag("reset-today").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("reset-dialog").assertExists()
        rule.onNodeWithTag("reset-cancel").performClick(); rule.waitForIdle()
        assertEquals(changed, layout)
        assertFalse(rule.onAllNodes(androidx.compose.ui.test.hasTestTag("reset-dialog")).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("reset-today").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("reset-confirm").performClick(); rule.waitForIdle()
        assertTrue(Customize.isDefault(layout))
        assertTrue(layout.hidden.isEmpty() && layout.pinned.isEmpty())
        assertTrue(editOpen()) // reset keeps the page open
    }

    // ------------------------------------------------------------------ persistence (real LayoutStore)

    @Test fun editsPersistThroughLayoutStore() {
        val s = store()
        showStore(s)
        open()
        rule.onNodeWithTag("toggle-debt").performClick()
        rule.waitUntil(5_000) { runBlocking { s.current() }.hidden.contains("debt") }
        rule.onNodeWithTag("size-water-full").performClick()
        rule.waitUntil(5_000) { Layout.sizeOf(runBlocking { s.current() }, "water") == CardSize.FULL }
        rule.onNodeWithTag("pin-steps").performClick()
        rule.waitUntil(5_000) { runBlocking { s.current() }.isPinned("steps") }
        // one drag = one committed move, and the screen keeps the new order (no snap back while DataStore writes)
        val before = Customize.visible(runBlocking { s.current() })
        drag("handle-recovery", 200f)
        rule.waitUntil(5_000) { Customize.visible(runBlocking { s.current() }) != before }
        rule.waitForIdle()
        val stored = runBlocking { s.current() }
        assertEquals(Customize.visible(stored), visible())
        assertTrue(Customize.visible(stored).indexOf("recovery") > before.indexOf("recovery"))
        assertTrue(top("edit-strain") < top("edit-recovery"))
        // the raw stored JSON round-trips to the same layout (what the next app start reads)
        assertEquals(stored, Layout.migrate(LayoutCodec.decode(LayoutCodec.encode(stored))))
        // reset persists too
        rule.onNodeWithTag("reset-today").performClick(); rule.waitForIdle()
        rule.onNodeWithTag("reset-confirm").performClick()
        rule.waitUntil(5_000) { Customize.isDefault(runBlocking { s.current() }) }
    }
}
