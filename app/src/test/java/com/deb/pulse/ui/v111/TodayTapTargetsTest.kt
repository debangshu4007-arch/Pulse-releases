package com.deb.pulse.ui.v111

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.dash.DashboardLayout
import com.deb.pulse.ui.dash.Layout
import com.deb.pulse.ui.dash.TodayFixtures
import com.deb.pulse.ui.dash.rememberStaticDash
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.HomeScreen
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * v1.1.1 (ui, Deb 30 Oct: "Recovery only opens when I tap some specific place"): every Today surface opens on a tap
 * anywhere on it: corners (inset past the squircle), edge midpoints and the middle of the Recovery hero (arc, numeral,
 * label), each hero stat (including the stats card's padding), the Sleep performance meter, every card in the grid and
 * the quick-log tiles.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h5200dp")
class TodayTapTargetsTest {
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
    private val opened = mutableListOf<Detail>()
    private val routes = mutableListOf<String>()

    @Before fun noLoops() { com.deb.pulse.ui.fx.FxClock.enabled = false }
    @After fun loops() { com.deb.pulse.ui.fx.FxClock.enabled = true }

    private fun show() {
        // default cards + the quick-log tiles pinned, so every kind of Today card is on screen
        val layout = listOf("act_meal", "weight", "bmi", "act_checkin", "act_meditate") // act_water logs in place (no route), see QuickActionsTest
            .fold(DashboardLayout.default()) { l, id -> Layout.pin(l, id, true) }
        rule.setContent {
            PulseTheme(animations = false) {
                val d = rememberStaticDash(layout, logs, onRoute = { routes += it })
                HomeScreen(demo, true, false, null, null, emptyList(), null, {}, { opened += it }, {}, {}, dash = d)
            }
        }
        rule.waitForIdle()
    }

    private fun bounds(tag: String): Rect = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    /** Points to tap on [r]: four corners [corner] px inside, four edge midpoints [edge] px inside, the centre. */
    private fun points(r: Rect, corner: Float, edge: Float): List<Pair<String, Offset>> = listOf(
        "top-left" to Offset(r.left + corner, r.top + corner), "top-right" to Offset(r.right - corner, r.top + corner),
        "bottom-left" to Offset(r.left + corner, r.bottom - corner), "bottom-right" to Offset(r.right - corner, r.bottom - corner),
        "top" to Offset(r.center.x, r.top + edge), "bottom" to Offset(r.center.x, r.bottom - edge),
        "left" to Offset(r.left + edge, r.center.y), "right" to Offset(r.right - edge, r.center.y), "centre" to r.center,
    )

    private fun tapRoot(at: Offset) { rule.onRoot().performTouchInput { click(at) }; rule.waitForIdle() }

    private val dp get() = rule.density.density

    @Test fun recoveryHeroOpensFromEverywhere() {
        show()
        val r = bounds("hero-RECOVERY")
        points(r, 6 * dp, 3 * dp).forEach { (name, p) ->
            opened.clear(); tapRoot(p)
            assertEquals("hero $name", listOf(Detail.RECOVERY), opened)
        }
    }

    @Test fun heroStatsAndSleepMeterHaveNoDeadStrips() {
        show()
        mapOf("hero-stat-Strain" to Detail.STRAIN, "hero-stat-Asleep" to Detail.SLEEP, "hero-stat-HRV" to Detail.HRV).forEach { (tag, det) ->
            val r = bounds(tag)
            // the cell's target covers the card padding: 2 dp inside its widened bounds still opens it
            points(r, 10 * dp, 2 * dp).forEach { (name, p) ->
                opened.clear(); tapRoot(p)
                assertEquals("$tag $name", listOf(det), opened)
            }
        }
        points(bounds("hero-SLEEPPERF"), 8 * dp, 3 * dp).forEach { (name, p) ->
            opened.clear(); tapRoot(p)
            assertEquals("sleep performance $name", listOf(Detail.SLEEP), opened)
        }
    }

    @Test fun everyCardOpensFromCornersAndEdges() {
        show()
        val cardTag = SemanticsMatcher("Today card") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("card-") == true }
        val tags = rule.onAllNodes(cardTag, useUnmergedTree = true).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }.distinct()
        assertTrue("cards found: $tags", tags.size >= 12)
        tags.forEach { tag ->
            val r = bounds(tag)
            // 14 dp in from a corner clears the 26–28 dp squircle; 3 dp in from an edge
            points(r, 14 * dp, 3 * dp).forEach { (name, p) ->
                opened.clear(); routes.clear(); tapRoot(p)
                assertTrue("$tag $name did nothing", opened.isNotEmpty() || routes.isNotEmpty())
            }
        }
    }
}
