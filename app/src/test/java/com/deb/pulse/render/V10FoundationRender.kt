package com.deb.pulse.render

import android.graphics.Bitmap
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.StatusChip
import com.deb.pulse.ui.fx.AtmosHero
import com.deb.pulse.ui.fx.DockIcon
import com.deb.pulse.ui.fx.DockItem
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassChip
import com.deb.pulse.ui.fx.GlassDock
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.GradientPill
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.CustomTheme
import com.deb.pulse.ui.theme.DialogAction
import com.deb.pulse.ui.theme.GlassToggle
import com.deb.pulse.ui.theme.ImageTheme
import com.deb.pulse.ui.theme.MenuItem
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseDialogCard
import com.deb.pulse.ui.theme.PulseMenu
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.theme.RouteMotion
import com.deb.pulse.ui.theme.Seed
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import com.deb.pulse.ui.theme.ThemePicker
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * v1.0 wave B foundation renders → design/screens-v1.0/wave-b/v10b-foundation (-Ppulse.renderOut=…): per theme
 * (6 presets + a custom image theme) one sheet with the dock, button / toggle / chip states, a dialog and a menu;
 * the theme picker; and the tab fade-through frames (with a pixel check that the two tabs never mix).
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h1500dp-xhdpi")
class V10FoundationRender : RenderBase() {

    @After fun reset() = ThemeController.resetForTest()

    private val outDir get() = renderRoot
    private val sunset = listOf(Seed(Color(0xFF1B2A5A), 400), Seed(Color(0xFFFF8A4C), 380), Seed(Color(0xFFFFC46B), 300), Seed(Color(0xFF6B4FA0), 200))
    private val custom get() = ImageTheme.build(CustomTheme(sunset))

    /** Window capture incl. popups (PulseMenu) — same walk as V10BTrainRender.shotAll. */
    private fun shotAll(name: String, ms: Long = 900, save: Boolean = true): Bitmap {
        rule.mainClock.advanceTimeBy(ms)
        var bmp: Bitmap? = null
        rule.runOnUiThread {
            val root = rule.activity.window.decorView
            val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(b)
            root.draw(c)
            runCatching {
                val g = Class.forName("android.view.WindowManagerGlobal").getMethod("getInstance").invoke(null)
                @Suppress("UNCHECKED_CAST") val views = g.javaClass.getDeclaredField("mViews").apply { isAccessible = true }.get(g) as List<View>
                views.filter { it !== root && it.width > 0 && it.height > 0 && it.isShown }.forEach { v ->
                    val lp = v.layoutParams as? WindowManager.LayoutParams
                    val loc = IntArray(2); v.getLocationOnScreen(loc)
                    val x = if (loc[0] != 0 || loc[1] != 0) loc[0] else (lp?.x ?: 0)
                    val y = if (loc[0] != 0 || loc[1] != 0) loc[1] else (lp?.y ?: 0)
                    c.save(); c.translate(x.toFloat(), y.toFloat()); v.draw(c); c.restore()
                }
            }
            bmp = b
        }
        if (save) File(outDir, "$name.png").outputStream().use { bmp!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bmp!!
    }

    @Composable private fun Label(t: String) {
        Text(t.uppercase(), style = PulseTheme.type.overline.copy(color = PulseTheme.tokens.text.secondary), modifier = Modifier.padding(top = 24.dp, bottom = 12.dp))
    }

    @Composable private fun Dock(selected: Int, workout: Boolean = true) {
        val tk = PulseTheme.tokens
        GlassDock(listOf(
            DockItem("Today", DockIcon.TODAY, tk.atmos.recovery), DockItem("Train", DockIcon.TRAIN, tk.atmos.train, dot = workout),
            DockItem("History", DockIcon.HISTORY, tk.atmos.dusk), DockItem("Settings", DockIcon.SETTINGS, tk.atmos.graphite),
        ), selected) {}
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable private fun Sheet(menu: Boolean) {
        val tk = PulseTheme.tokens
        Box(Modifier.fillMaxSize().background(tk.surface.page)) {
            AtmosHero(tk.atmos.recovery, Modifier.fillMaxWidth().height(220.dp), sky = tk.atmos.sky.recovery, fadeTo = 1f) {}
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp)) {
                Spacer(Modifier.height(24.dp))
                Text(tk.name, style = PulseTheme.type.headline)
                Text("Foundation components", style = PulseTheme.type.body.copy(color = tk.text.secondary))
                Spacer(Modifier.height(64.dp))
                Label("Dock")
                Dock(0)
                Spacer(Modifier.height(12.dp))
                Dock(1, workout = false)
                Label("Buttons")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PulseButton("Save", {}, Modifier.weight(1f))
                    PulseButton("Cancel", {}, Modifier.weight(1f), kind = ButtonKind.Secondary)
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PulseButton("Delete", {}, Modifier.weight(1f), kind = ButtonKind.Destructive)
                    PulseButton("Estimate", {}, Modifier.weight(1f), enabled = false)
                }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GradientPill("Start workout", tk.atmos.train, Modifier.weight(1f), height = 48.dp) {}
                    GradientPill("Estimate", null, Modifier.weight(1f), height = 48.dp, enabled = false) {}
                }
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    GlassPill("Add exercise", height = 44.dp) {}
                    GlassPill("Plates", height = 44.dp, enabled = false) {}
                    GlassChip("Last 30 days", selected = true) {}
                    GlassChip("90 days", selected = false) {}
                }
                Label("Toggles and status")
                GlassCard(Modifier.fillMaxWidth(), padding = 16.dp) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        listOf(Triple("Haptics", true, true), Triple("Keep workouts", false, true), Triple("Cloud backup (signed out)", false, false)).forEach { (t, on, en) ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(t, style = PulseTheme.type.body, modifier = Modifier.weight(1f))
                                GlassToggle(on, {}, enabled = en)
                            }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Resting HR", style = PulseTheme.type.body, modifier = Modifier.weight(1f))
                            StatusChip("RISING", tk.status.warn)
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text("Sleep", style = PulseTheme.type.body, modifier = Modifier.weight(1f))
                            StatusChip("SHORT", tk.status.error)
                        }
                    }
                }
                Label("Dialog")
                PulseDialogCard("Finish workout?", DialogAction("Finish", {}), body = "2 sets with reps were not ticked. They will be saved.",
                    dismiss = DialogAction("Keep going", {}, ButtonKind.Secondary), a = tk.atmos.trainHero)
                Spacer(Modifier.height(12.dp))
                PulseDialogCard("Delete routine?", DialogAction("Delete", {}, ButtonKind.Destructive), body = "Push day A and its 6 exercises will be removed.",
                    dismiss = DialogAction("Cancel", {}, ButtonKind.Secondary))
                Label("Menu")
                Box {
                    GlassPill("More options", height = 44.dp) {}
                    PulseMenu(menu, {}, listOf(MenuItem("Rename", {}), MenuItem("Duplicate", {}), MenuItem("Move to folder", {}), MenuItem("Delete", {}, destructive = true)))
                }
                Spacer(Modifier.height(200.dp))
            }
        }
    }

    private fun sheet(t: PulseTokens, name: String) {
        ThemeController.resetForTest()
        rule.mainClock.autoAdvance = false
        rule.setContent { PulseTheme(tokens = t) { Sheet(menu = true) } }
        shotAll(name)
    }

    @Test fun s1Pulse() = sheet(Presets.PulseDefault, "a01-pulse")
    @Test fun s2DarkSilver() = sheet(Presets.DarkSilver, "a02-dark-silver")
    @Test fun s3Cyberpunk() = sheet(Presets.Cyberpunk, "a03-cyberpunk")
    @Test fun s4FrutigerAero() = sheet(Presets.FrutigerAero, "a04-frutiger-aero")
    @Test fun s5BarbiePink() = sheet(Presets.BarbiePink, "a05-barbie-pink")
    @Test fun s6Citrus() = sheet(Presets.Citrus, "a06-citrus")
    @Test fun s7Custom() = sheet(custom, "a07-custom-sunset")

    // ------------------------------------------------------------------------------------------- theme picker

    private fun picker(preset: String, name: String) {
        ThemeController.resetForTest(null, ThemeConfig(presetId = preset, basePresetId = preset))
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme {
                Column(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page).statusBarsPadding().padding(16.dp)) {
                    Text("Appearance", style = PulseTheme.type.headline, modifier = Modifier.padding(bottom = 16.dp))
                    ThemePicker()
                }
            }
        }
        shotAll(name, 700)
    }

    @Test fun p1Pulse() = picker(Presets.PULSE, "b10-picker-pulse")
    @Test fun p2DarkSilver() = picker(Presets.DARK_SILVER, "b11-picker-dark-silver")
    @Test fun p3Cyberpunk() = picker(Presets.CYBERPUNK, "b12-picker-cyberpunk")
    @Test fun p4Aero() = picker(Presets.FRUTIGER_AERO, "b13-picker-frutiger-aero")
    @Test fun p5Barbie() = picker(Presets.BARBIE_PINK, "b14-picker-barbie-pink")
    @Test fun p6Citrus() = picker(Presets.CITRUS, "b15-picker-citrus")

    // ------------------------------------------------------------------------------------------- fade-through

    @Composable private fun MockTab(name: String) {
        val tk = PulseTheme.tokens
        val a = if (name == "tab:TODAY") tk.atmos.recovery else tk.atmos.train
        Box(Modifier.fillMaxSize().background(tk.surface.page)) {
            AtmosHero(a, Modifier.fillMaxWidth().height(320.dp), sky = tk.atmos.sky.recovery) {}
            Column(Modifier.statusBarsPadding().padding(16.dp)) {
                Spacer(Modifier.height(60.dp))
                Text(if (name == "tab:TODAY") "82 %" else "Push day A", style = PulseTheme.type.headline)
                Spacer(Modifier.height(180.dp))
                repeat(3) { i ->
                    GlassCard(Modifier.fillMaxWidth().height(96.dp), a = a, glow = 0.3f) {
                        Text(if (name == "tab:TODAY") listOf("Strain", "Sleep", "Resting HR")[i] else listOf("Bench press", "Rows", "Squat")[i], style = PulseTheme.type.body)
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }

    private fun fadeFrames(t: PulseTokens, prefix: String) {
        var route by mutableStateOf("tab:TODAY")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme(tokens = t) {
                Box(Modifier.fillMaxSize()) {
                    AnimatedContent(route, transitionSpec = { RouteMotion.spec(this, false) }, label = "route") { r -> MockTab(r) }
                    Box(Modifier.align(Alignment.BottomCenter).padding(16.dp)) { Dock(if (route == "tab:TODAY") 0 else 1) }
                }
            }
        }
        rule.mainClock.advanceTimeBy(500)
        route = "tab:TRAIN"
        var last = 0L
        for (ms in listOf(0L, 45L, 90L, 135L, 180L, 240L, 330L)) {
            shotAll("$prefix-%03d".format(ms), ms - last); last = ms
        }
    }

    @Test fun f1FadeThroughPulse() = fadeFrames(Presets.PulseDefault, "c20-fade-pulse")
    @Test fun f2FadeThroughBarbie() = fadeFrames(Presets.BarbiePink, "c21-fade-barbie")

    /** Pixel check: a red tab and a blue tab; no frame of the tab switch shows both (no double exposure). */
    @Test fun f3NoDoubleExposure() {
        var route by mutableStateOf("tab:A")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            PulseTheme(tokens = Presets.PulseDefault) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    AnimatedContent(route, transitionSpec = { RouteMotion.spec(this, false) }, label = "route") { r ->
                        Box(Modifier.fillMaxSize().background(if (r == "tab:A") Color.Red else Color.Blue))
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(300)
        route = "tab:B"
        var mixed = 0
        var t = 0L
        while (t <= 400) {
            val b = shotAll("c22-mix-probe", 16, save = false); t += 16
            val p = b.getPixel(b.width / 2, b.height / 2)
            val r = (p shr 16) and 0xFF; val bl = p and 0xFF
            if (r > 24 && bl > 24) mixed++
        }
        assertTrue("frames with both tabs visible: $mixed", mixed == 0)
    }
}
