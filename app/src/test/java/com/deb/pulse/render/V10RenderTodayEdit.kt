package com.deb.pulse.render

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.dash.CardRegistry
import com.deb.pulse.ui.dash.CardSize
import com.deb.pulse.ui.dash.CustomizeToday
import com.deb.pulse.ui.dash.DashboardLayout
import com.deb.pulse.ui.dash.Layout
import com.deb.pulse.ui.dash.TodayFixtures
import com.deb.pulse.ui.dash.rememberStaticDash
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.DockIcon
import com.deb.pulse.ui.fx.DockItem
import com.deb.pulse.ui.fx.GlassDock
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.paletteOf
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * v1.0 today-edit renders (-Ppulse.renderOut=design/screens-v1.0/today-edit): Customize Today at 393 dp and at
 * 360 dp × font 1.3 (default, customised full page, Add cards, reset confirm, mid-drag, all hidden), plus the Today
 * bottom with the Edit Today pill. (Today outside edit: re-run V09RenderTodayDash 00-/02- and diff against v0.9.)
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V10RenderTodayEdit : RenderBase() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val demo by lazy {
        CachedState(ScoreEngine.computeAll(DemoData.generate(120, zone), UserProfile(), zone).takeLast(90), DemoData.coverage, Instant.now(), loaded = true)
    }
    private val logs by lazy { TodayFixtures.logs(today, zone) }
    private val coachUi get() = CoachUi(hasKey = false, note = RuleCoach.note(demo.scores), noteInfo = "Rule-based note")
    @Composable private fun coach() = CoachCard(coachUi, paletteOf(Detail.RECOVERY, demo.scores.lastOrNull()), onAsk = {}, onRefresh = {})

    private val default get() = DashboardLayout.default()
    /** A lived-in layout: Water pinned, Weight full width, Sleep debt + Breathing hidden, Blood pressure added. */
    private val custom get() = Layout.show(Layout.resize(Layout.hide(Layout.hide(Layout.pin(default, "water", true), "debt"), "breathing"), "weight", CardSize.FULL), "bp")

    @Composable private fun scaled(fs: Float, content: @Composable () -> Unit) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fs)) { content() }
    }

    @Composable private fun page(l: DashboardLayout, edit: Boolean = true, add: Boolean = false, confirm: Boolean = false, dock: Boolean = false) = Box(Modifier.fillMaxSize()) {
        val dash = rememberStaticDash(l, logs, startEditing = edit && !confirm, startCatalogue = add)
        if (confirm) {
            HomeScreen(demo, true, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = { coach() }, dash = rememberStaticDash(l, logs))
            CustomizeToday(dash, available = { CardRegistry.contains(it) && it !in setOf("body_scan", "pulse_age") }, onClose = {}, inline = true, initialConfirm = true)
        } else HomeScreen(demo, true, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = { coach() }, dash = dash)
        if (dock) Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 14.dp)) {
            GlassDock(listOf(DockItem("Today", DockIcon.TODAY, Atmo.Recovery), DockItem("Train", DockIcon.TRAIN, Atmo.Train), DockItem("History", DockIcon.HISTORY, Atmo.Dusk), DockItem("Settings", DockIcon.SETTINGS, Atmo.Graphite)), 0) {}
        }
    }

    /** Press the handle and drag it [dy] px in frames, then shoot while the finger is still down. */
    private fun midDrag(tag: String, dy: Float, name: String) {
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithTag(tag).performTouchInput { down(center) }
        rule.mainClock.advanceTimeBy(48)
        repeat(18) {
            rule.onNodeWithTag("customize-list").performTouchInput { moveBy(Offset(0f, dy / 18)) }
            rule.mainClock.advanceTimeBy(24)
        }
        shot(name, 300)
        rule.onNodeWithTag("customize-list").performTouchInput { up() }
    }

    // ------------------------------------------------------------------ 393 dp

    @Test fun a10Default() { show { page(default) }; shot("10-customize-default", 900) }

    @Config(qualifiers = "w393dp-h2900dp-xhdpi")
    @Test fun a11CustomFull() { show { page(custom) }; shot("11-customize-full", 900) }

    @Test fun a12Add() { show { page(custom, add = true) }; shot("12-customize-add", 900) }

    @Test fun a13Confirm() { show { page(custom, confirm = true) }; shot("13-reset-confirm", 900) }

    @Test fun a14Dragging() { show { page(default) }; midDrag("handle-recovery", 260f, "14-dragging") }

    @Test fun a15AllHidden() {
        val l = CardRegistry.ids.fold(default) { acc, id -> Layout.hide(acc, id) }
        show { page(l) }; shot("15-customize-all-hidden", 900)
    }

    /** Bottom of Today: the Edit Today pill (the only way in) above the footer and dock. */
    @Test fun a16TodayPill() {
        val s = androidx.compose.foundation.ScrollState(0)
        show { Box(Modifier.fillMaxSize()) {
            HomeScreen(demo, true, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = { coach() }, scroll = s, dash = rememberStaticDash(default, logs))
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 14.dp)) {
                GlassDock(listOf(DockItem("Today", DockIcon.TODAY, Atmo.Recovery), DockItem("Train", DockIcon.TRAIN, Atmo.Train), DockItem("History", DockIcon.HISTORY, Atmo.Dusk), DockItem("Settings", DockIcon.SETTINGS, Atmo.Graphite)), 0) {}
            }
        } }
        rule.mainClock.advanceTimeBy(2400)
        rule.runOnIdle { kotlinx.coroutines.runBlocking { s.scrollTo(s.maxValue) } }
        shot("16-today-edit-pill", 600)
    }

    // ------------------------------------------------------------------ 360 dp × 1.3

    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    @Test fun b10Default360() { show { scaled(1.3f) { page(default) } }; shot("20-customize-default-360-fs13", 900) }

    @Config(qualifiers = "w360dp-h3600dp-xhdpi")
    @Test fun b11CustomFull360() { show { scaled(1.3f) { page(custom) } }; shot("21-customize-full-360-fs13", 900) }

    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    @Test fun b12Add360() { show { scaled(1.3f) { page(custom, add = true) } }; shot("22-customize-add-360-fs13", 900) }

    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    @Test fun b13Confirm360() { show { scaled(1.3f) { page(custom, confirm = true) } }; shot("23-reset-confirm-360-fs13", 900) }

    @Config(qualifiers = "w360dp-h800dp-xhdpi")
    @Test fun b14Dragging360() { show { scaled(1.3f) { page(default) } }; midDrag("handle-recovery", 300f, "24-dragging-360-fs13") }
}
