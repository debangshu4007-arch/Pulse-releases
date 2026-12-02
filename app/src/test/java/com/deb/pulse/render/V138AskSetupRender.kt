package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.MotionMemory
import com.deb.pulse.ui.screens.AskSetupCard
import com.deb.pulse.ui.screens.AskSetupSheet
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import android.graphics.Bitmap
import android.view.View
import android.view.WindowManager
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * v1.3.8 Ask Pulse no-key setup sheet in the purple Pulse theme, 412 dp: over Today (as tapped from the coach card),
 * the empty sheet, a pasted key while testing, a failed test and the connected state.
 * → -Ppulse.renderOut=design/screens-purple
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
class V138AskSetupRender : RenderBase() {
    @After fun reset() { ThemeController.resetForTest() }
    private val zone = ZoneId.systemDefault()
    /** An Optimal day (78), so the purple Pulse hero shows behind the sheet. */
    private val demo by lazy {
        val s = ScoreEngine.computeAll(DemoData.generate(90, zone), UserProfile(), zone).takeLast(40); val last = s.last()
        CachedState(s.dropLast(1) + last.copy(recovery = last.recovery.copy(score = 78, status = com.deb.pulse.score.RecoveryStatus.OK)), DemoData.coverage, Instant.now(), loaded = true)
    }
    private val noKey = CoachUi(hasKey = false, keysLoaded = true)

    @Composable private fun pulse(content: @Composable () -> Unit) =
        PulseTheme(tokens = Presets.PulseDefault) { Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) { content() } }

    private fun prep() { MotionMemory.clear(); ThemeController.resetForTest(null, ThemeConfig()) }

    /** The sheet over Today, as it opens from the coach card's Ask Pulse. */
    @Test fun e40SheetOverToday() {
        prep()
        show {
            pulse {
                HomeScreen(demo, false, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = {
                    CoachCard(CoachUi(hasKey = false, note = RuleCoach.note(demo.scores), noteInfo = "Rule-based note · no AI key yet"),
                        paletteOf(Detail.RECOVERY, demo.scores.lastOrNull()), onAsk = {}, onRefresh = {})
                })
                AskSetupSheet(noKey, {}, {}, { _, _, _, _ -> }, {}, {}, {})
            }
        }
        shot("55-byok-over-today", 1600)
    }

    private fun card(name: String, ui: CoachUi, key: String = "", submitted: Boolean = false, picker: Boolean = false) {
        prep()
        show { pulse { Box(Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.BottomCenter) {
            AskSetupCard(ui, Modifier.padding(8.dp), initialKey = key, submittedAtStart = submitted, pickerOpen = picker)
        } } }
        if (picker) shotAll(name, 1100) else shot(name, 1100)
    }

    /** Window capture incl. popup windows (the provider dropdown): same as V10BTrainRender.shotAll. */
    private fun layoutSecondaryWindows() = rule.runOnUiThread {
        val root = rule.activity.window.decorView
        runCatching {
            val g = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
            @Suppress("UNCHECKED_CAST") val views = g.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(g) as List<View>
            views.filter { it !== root && it.visibility == View.VISIBLE }.forEach { v ->
                val lp = v.layoutParams as? WindowManager.LayoutParams
                val mw = if (lp?.width == WindowManager.LayoutParams.MATCH_PARENT) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST
                val mh = if (lp?.height == WindowManager.LayoutParams.MATCH_PARENT) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST
                v.measure(View.MeasureSpec.makeMeasureSpec(root.width, mw), View.MeasureSpec.makeMeasureSpec(root.height, mh))
                v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            }
        }
    }

    private fun shotAll(name: String, ms: Long) {
        // A Compose Popup keeps its content at alpha 0 until it knows its own size (set in its layout pass), so the
        // popup windows are laid out first, then the clock runs so the menu recomposes visible and animates in.
        rule.mainClock.advanceTimeBy(64)
        layoutSecondaryWindows()
        rule.mainClock.advanceTimeBy(ms / 2)
        layoutSecondaryWindows()
        rule.mainClock.advanceTimeBy(ms / 2)
        var bmp: Bitmap? = null
        rule.runOnUiThread {
            val root = rule.activity.window.decorView
            val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(b)
            root.draw(c)
            runCatching {
                val g = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
                @Suppress("UNCHECKED_CAST") val views = g.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(g) as List<View>
                views.filter { it !== root && it.visibility == View.VISIBLE }.forEach { v ->
                    val lp = v.layoutParams as? WindowManager.LayoutParams
                    // Robolectric doesn't always lay out secondary windows (Compose Popup / Dialog): do it here.
                    if (v.width == 0 || v.height == 0 || v.isLayoutRequested) {
                        val mw = if (lp?.width == WindowManager.LayoutParams.MATCH_PARENT) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST
                        val mh = if (lp?.height == WindowManager.LayoutParams.MATCH_PARENT) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST
                        v.measure(View.MeasureSpec.makeMeasureSpec(root.width, mw), View.MeasureSpec.makeMeasureSpec(root.height, mh))
                        v.layout(0, 0, v.measuredWidth, v.measuredHeight)
                    }
                    if (v.width == 0 || v.height == 0) return@forEach
                    val loc = IntArray(2); v.getLocationOnScreen(loc)
                    val g = lp?.gravity ?: 0
                    val hg = g and android.view.Gravity.HORIZONTAL_GRAVITY_MASK
                    val vg = g and android.view.Gravity.VERTICAL_GRAVITY_MASK
                    // Dialog windows: centred by gravity (the window manager would place them; Robolectric leaves 0,0).
                    val x = when {
                        loc[0] != 0 -> loc[0]
                        hg == android.view.Gravity.CENTER_HORIZONTAL -> (root.width - v.width) / 2 + (lp?.x ?: 0)
                        else -> lp?.x ?: 0
                    }
                    val y = when {
                        loc[1] != 0 -> loc[1]
                        vg == android.view.Gravity.CENTER_VERTICAL -> (root.height - v.height) / 2 + (lp?.y ?: 0)
                        vg == android.view.Gravity.BOTTOM -> root.height - v.height - (lp?.y ?: 0)
                        else -> lp?.y ?: 0
                    }
                    if (lp != null && (lp.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0) {
                        c.drawColor(android.graphics.Color.argb((lp.dimAmount * 255).toInt().coerceIn(0, 255), 0, 0, 0))
                    }
                    c.save(); c.translate(x.toFloat(), y.toFloat()); v.draw(c); c.restore()
                }
            }
            bmp = b
        }
        File(renderRoot, "$name.png").outputStream().use { bmp!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // v1.0 bring-your-own-key sheet → 50-byok-*
    private val gem = noKey.copy(provider = CoachProvider.GEMINI, modelId = "gemini-3.8-flash")
    @Test fun e50Picker() = card("50-byok-empty-picker", noKey)
    // v1.0 (3 Nov): compact provider dropdown, closed and open
    @Test fun e56DropdownClosed() = card("51-byok-dropdown-closed", noKey)
    @Test fun e57DropdownOpen() = card("52-byok-dropdown-open", noKey, picker = true)
    @Test fun e51Selected() = card("51-byok-provider-selected", noKey.copy(provider = CoachProvider.OPENAI, modelId = "gpt-6-luna",
        savedKeys = mapOf(CoachProvider.OPENROUTER to "sk-or-…3f9a")), "sk-proj-d3m0k3yf0rrender0nly", picker = false)
    @Test fun e52Custom() = card("52-byok-custom", noKey.copy(provider = CoachProvider.CUSTOM, modelId = "", base = "https://llm.example.com/v1"), picker = false)
    @Test fun e53Failed() = card("53-byok-failed", gem.copy(hasKey = true, testOk = false, testResult = "HTTP 400 · API key not valid"), "AIzaSyD3m0-k3y-f0r-render-0nly12345", true, picker = false)
    @Test fun e54Connected() = card("54-byok-connected", gem.copy(hasKey = true, testOk = true, testResult = "OK · gemini-3.8-flash"), "AIzaSyD3m0-k3y-f0r-render-0nly12345", true, picker = false)
}
