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

/**
 * Figma export (roadmap/figma/FIGMA.md). Run with
 *   qrun.sh <abs log> testDebugUnitTest -Ppulse.render -Ppulse.x64java=… -Ppulse.renderOut=../figma/raw --tests 'com.deb.pulse.render.FigmaExport*'
 * Each test renders one screen in all six themes (one composition, theme swapped through state + key so every theme
 * starts fresh) and writes, per theme, raw/<theme>/<screen>.json (layout tree), .png (window) and -notext.png (the same
 * frame drawn through a canvas that drops text). t00Themes writes raw/themes.json (all six themes' tokens + type ramp).
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class FigmaExport : FigmaExportBase() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val demo by lazy {
        val inputs = DemoData.generate(120, zone)
        val scores = ScoreEngine.computeAll(inputs, UserProfile(), zone).takeLast(90)
        CachedState(scores, DemoData.coverage, Instant.now(), loaded = true) to DemoData.timelines(inputs, UserProfile(), zone)
    }

    private val aiNote by lazy {
        CoachNote("Recovery is 75 %, carried by HRV at 64 ms against your usual 53 ms; resting heart rate is steady at 55 bpm. You've already logged a strain of 18.2, so keep the evening easy, and be in bed by 22:45 to cover a 7 h 50 min need after a hard day.",
            "14–17", "22:45", RuleCoach.meanings(demo.first.scores), CoachNote.Source.AI, "claude-haiku-5-5")
    }

    // ------------------------------------------------------------------------------------------------ themes

    @Test fun t00Themes() {
        val out = JSONObject()
        val arr = JSONArray()
        for (t in Presets.all) {
            val o = JSONObject().put("id", t.id).put("name", t.name).put("dark", t.dark)
            val colors = JSONObject(); val numbers = JSONObject()
            flatten(t, "", colors, numbers, 0)
            // derived values the screens actually draw with
            colors.put("cardUnder", FigmaDump.hex(t.cardUnder))
            colors.put("glass.surfaceUnder", FigmaDump.hex(t.glass.surfaceUnder))
            colors.put("controlLine", FigmaDump.hex(t.controlLine))
            o.put("colors", colors).put("numbers", numbers)
            o.put("look", JSONObject().put("labelCase", t.look.type.labelCase.name).put("numeral", t.look.type.numeral.name)
                .put("panel", t.look.panel.style.name).put("button", t.look.button.name).put("skin", t.look.skin != null)
                .put("saturatedPage", t.look.saturatedPage).put("chamfer", t.look.panel.chamfer.toDouble()))
            val ty = PulseType.of(t)
            val roles = JSONObject()
            for (f in PulseType::class.java.declaredFields) {
                if (f.type != TextStyle::class.java) continue
                f.isAccessible = true
                roles.put(f.name, styleJson(f.get(ty) as TextStyle))
            }
            o.put("type", roles)
            arr.put(o)
        }
        out.put("themes", arr)
        out.put("radius", JSONObject().put("xs", PulseShapes.xsDp.value.toDouble()).put("s", PulseShapes.sDp.value.toDouble()).put("m", PulseShapes.mDp.value.toDouble())
            .put("l", PulseShapes.lDp.value.toDouble()).put("xl", PulseShapes.xlDp.value.toDouble()))
        out.put("space", JSONObject().put("x1", PulseSpace.x1.value.toDouble()).put("x2", PulseSpace.x2.value.toDouble()).put("x3", PulseSpace.x3.value.toDouble())
            .put("x4", PulseSpace.x4.value.toDouble()).put("x6", PulseSpace.x6.value.toDouble()).put("x8", PulseSpace.x8.value.toDouble()).put("x12", PulseSpace.x12.value.toDouble())
            .put("edge", PulseSpace.edge.value.toDouble()).put("cardPad", PulseSpace.cardPad.value.toDouble()).put("cardGap", PulseSpace.cardGap.value.toDouble())
            .put("section", PulseSpace.section.value.toDouble()).put("chipGap", PulseSpace.chipGap.value.toDouble()))
        File(renderRoot, "themes.json").writeText(out.toString(1))
    }

    private fun styleJson(s: TextStyle): JSONObject {
        FigmaDump.resName = { id -> runCatching { app.resources.getResourceEntryName(id) }.getOrDefault(id.toString()) }
        return JSONObject().put("family", FigmaDump.fam(s.fontFamily)).put("weight", s.fontWeight?.weight ?: 400)
            .put("size", if (s.fontSize.isSp) s.fontSize.value.toDouble() else JSONObject.NULL)
            .put("letterSpacingSp", if (s.letterSpacing.isSp) s.letterSpacing.value.toDouble() else JSONObject.NULL)
            .put("letterSpacingEm", if (s.letterSpacing.isEm) s.letterSpacing.value.toDouble() else JSONObject.NULL)
            .put("lineHeightSp", if (s.lineHeight.isSp) s.lineHeight.value.toDouble() else JSONObject.NULL)
            .put("lineHeightEm", if (s.lineHeight.isEm) s.lineHeight.value.toDouble() else JSONObject.NULL)
            .put("color", if (s.color != Color.Unspecified) FigmaDump.hex(s.color) else JSONObject.NULL)
            .put("features", s.fontFeatureSettings ?: JSONObject.NULL)
    }

    /** Colours (long-backed Color fields, boxed Colors in lists) and floats of a token tree, by dotted path. */
    private fun flatten(o: Any?, prefix: String, colors: JSONObject, numbers: JSONObject, depth: Int) {
        if (o == null || depth > 5) return
        when (o) {
            is Color -> { colors.put(prefix, FigmaDump.hex(o)); return }
            is List<*> -> { o.forEachIndexed { i, v -> flatten(v, "$prefix.$i", colors, numbers, depth + 1) }; return }
            is Pair<*, *> -> { flatten(o.second, prefix, colors, numbers, depth + 1); (o.first as? Float)?.let { numbers.put("$prefix.at", it.toDouble()) }; return }
            is Float -> { numbers.put(prefix, o.toDouble()); return }
        }
        val cls = o.javaClass
        if (!cls.name.startsWith("com.deb.pulse")) return
        if (cls.simpleName == "TypeSpec") return
        for (f in cls.declaredFields) {
            if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
            f.isAccessible = true
            val name = if (prefix.isEmpty()) f.name else "$prefix.${f.name}"
            when (f.type) {
                java.lang.Long.TYPE -> colors.put(name, FigmaDump.hex(Color(f.getLong(o).toULong())))
                java.lang.Float.TYPE -> numbers.put(name, f.getFloat(o).toDouble())
                else -> {
                    val v = f.get(o)
                    if (v != null && (v is Color || v is List<*> || v is Pair<*, *> || v.javaClass.name.startsWith("com.deb.pulse.ui.theme") || v.javaClass.name.startsWith("com.deb.pulse.ui.fx.Atmos")))
                        if (v.javaClass.simpleName !in setOf("Skin", "EvaSkin") && v !is Function<*>) flatten(v, name, colors, numbers, depth + 1)
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------ screens

    /** Today, full length, with the dock (fixed) and the Ask Pulse button as in the app. */
    @Config(qualifiers = "w393dp-h3000dp-xhdpi") @Test fun s01Today() = export("today") {
        val c = demo.first
        Box(Modifier.fillMaxSize()) {
            HomeScreen(c, true, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = {
                CoachCard(CoachUi(hasKey = true, note = aiNote, noteInfo = "AI note · claude-haiku-5-5"), paletteOf(Detail.RECOVERY, c.scores.lastOrNull()), onAsk = {}, onRefresh = {})
            }, dash = rememberStaticDash(DashboardLayout.default(), TodayFixtures.logs(today, zone)))
            AskPulseFab(true, Modifier.align(Alignment.BottomEnd).padding(end = AskFab.END, bottom = AskFab.ABOVE_DOCK)) {}
            dockBar(Modifier.align(Alignment.BottomCenter))
        }
    }

    private fun detail(det: Detail) {
        val (c, tl) = demo
        export("detail-" + det.name.lowercase()) {
            DetailScreen(det, c.scores, c.coverage, tl, UserProfile(), onBack = {}, palette = paletteOf(det, c.scores.lastOrNull()),
                coachNote = aiNote.meanings[com.deb.pulse.ui.CoachViewModel.keyOf(det)], onAsk = {})
        }
    }
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun s10DetailRecovery() = detail(Detail.RECOVERY)
}

