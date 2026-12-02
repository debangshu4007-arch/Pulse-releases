package com.deb.pulse.render

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.CoachNote
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.PulseType
import com.deb.pulse.ui.dash.DashboardLayout
import com.deb.pulse.ui.dash.TodayFixtures
import com.deb.pulse.ui.dash.rememberStaticDash
import com.deb.pulse.ui.fx.DockIcon
import com.deb.pulse.ui.fx.DockItem
import com.deb.pulse.ui.fx.GlassDock
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.DetailScreen
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.shell.AskFab
import com.deb.pulse.ui.shell.AskPulseFab
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseTokens
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Shared Figma export harness (roadmap/figma/FIGMA.md): one composition per screen, six themes swapped through state. */
abstract class FigmaExportBase : RenderBase() {
    // ------------------------------------------------------------------------------------------------ harness

    protected fun export(screen: String, settleMs: Long = 1600, content: @Composable () -> Unit) {
        // Resume support: a theme whose json + png + notext png already exist is not rendered again (delete them to redo).
        fun done(t: PulseTokens) = File(renderRoot, t.id).let { d -> listOf("$screen.json", "$screen.png", "$screen-notext.png").all { File(d, it).length() > 0 } }
        if (Presets.all.all { done(it) }) { println("figma: $screen already exported, skipped"); return }
        androidx.compose.ui.platform.isDebugInspectorInfoEnabled = true
        FigmaDump.resName = { id -> runCatching { app.resources.getResourceEntryName(id) }.getOrDefault(id.toString()) }
        val theme = mutableStateOf(Presets.PulseDefault)
        var density: Density? = null
        rule.mainClock.autoAdvance = false
        rule.setContent {
            density = LocalDensity.current
            val t = theme.value
            PulseTheme(tokens = t) { key(t.id) { content() } }
        }
        val log = StringBuilder()
        for (t in Presets.all) {
            if (done(t)) continue
            val t0 = System.currentTimeMillis()
            rule.runOnIdle { theme.value = t }
            rule.mainClock.advanceTimeBy(settleMs)
            val dir = File(renderRoot, t.id).also { it.mkdirs() }
            var json: JSONObject? = null
            var bmp: Bitmap? = null
            var plate: Bitmap? = null
            rule.runOnUiThread {
                val root = rule.activity.window.decorView
                bmp = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(android.graphics.Canvas(it)) }
                plate = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(FigmaDump.NoTextCanvas(it)) }
            }
            val sem = rule.onRoot(useUnmergedTree = true).fetchSemanticsNode()
            rule.runOnUiThread { json = FigmaDump.dump(sem.layoutInfo, density!!, bmp!!.width, bmp!!.height) }
            json!!.put("screen", screen).put("theme", t.id)
            File(dir, "$screen.json").writeText(json.toString())
            FigmaDump.save(bmp!!, File(dir, "$screen.png"))
            FigmaDump.save(plate!!, File(dir, "$screen-notext.png"))
            log.append("${t.id} $screen nodes=${json.optInt("nodes")} ${System.currentTimeMillis() - t0}ms\n")
        }
        File(renderRoot, "log-$screen.txt").appendText(log.toString())
    }

    @Composable protected fun dockBar(m: Modifier, sel: Int = 0) {
        val tk = PulseTheme.tokens
        val items = listOf(DockItem("Today", DockIcon.TODAY, tk.atmos.recovery), DockItem("Activities", DockIcon.TRAIN, tk.atmos.train),
            DockItem("History", DockIcon.HISTORY, tk.atmos.dusk), DockItem("Settings", DockIcon.SETTINGS, tk.atmos.graphite))
        val fade = tk.surface.page
        Box(m.fillMaxWidth().background(Brush.verticalGradient(listOf(fade.copy(alpha = 0f), fade.copy(alpha = 0.92f), fade)))
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)) { GlassDock(items, sel) {} }
    }

}
