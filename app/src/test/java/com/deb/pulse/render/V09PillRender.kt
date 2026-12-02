package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.GradientPill
import com.deb.pulse.ui.fx.PillMinScale
import com.deb.pulse.ui.train.TrainActionLabels
import com.deb.pulse.ui.train.TrainScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * v0.9 "fix-pill" (design/screens-v0.9/fix-pill, run with -Ppulse.renderOut=design/screens-v0.9/fix-pill).
 * Device bug (Xiaomi, v0.8.3): the Train tab's "+ ROUTINE" pill showed only a lime "+". Root cause: pill labels were
 * `maxLines = 1` with the default softWrap = true, so a label wider than its pill wrapped ("+" / "ROUTINE",
 * "EXERCISE" / "S") and the clipped second line vanished. [rootCauseRepro] reproduces it; the other tests render the
 * Train screen at 360/393/412 dp x font 1.0/1.15/1.3 and assert every pill label is one full line with no visual
 * overflow or ellipsis, then do the same for the other narrow GlassPill/GradientPill call sites.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h900dp-xhdpi")
class V09PillRender : RenderBase() {
    private val dir get() = File(System.getProperty("pulse.renderDir") ?: "build/renders")

    @Composable private fun scaled(fs: Float, content: @Composable () -> Unit) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fs)) { content() }
    }

    private fun textNodes(): List<SemanticsNode> =
        rule.onAllNodes(SemanticsMatcher("has text") { it.config.getOrNull(SemanticsProperties.Text) != null }, useUnmergedTree = true)
            .fetchSemanticsNodes()

    private fun layoutOf(n: SemanticsNode): TextLayoutResult? {
        val out = mutableListOf<TextLayoutResult>()
        n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
        return out.firstOrNull()
    }

    /** Problems with the label inside the node tagged [tag] (expected text [want]); empty when it shows in full. */
    private fun labelProblems(tag: String, want: String, baseSp: Float): List<String> {
        val pill = rule.onNode(androidx.compose.ui.test.hasTestTag(tag), useUnmergedTree = true).fetchSemanticsNode()
        val pb = pill.boundsInRoot
        val label = textNodes().firstOrNull { n ->
            val b = n.boundsInRoot
            b.center.x in pb.left..pb.right && b.center.y in pb.top..pb.bottom && n.config[SemanticsProperties.Text].joinToString("") == want
        } ?: return listOf("$tag: no text node \"$want\" inside the pill")
        val l = layoutOf(label) ?: return listOf("$tag: no text layout")
        val bad = mutableListOf<String>()
        if (l.lineCount != 1) bad += "$tag \"$want\": ${l.lineCount} lines"
        if (l.hasVisualOverflow) bad += "$tag \"$want\": visual overflow (${l.size.width}px in ${label.boundsInRoot.width}px)"
        if (l.isLineEllipsized(0)) bad += "$tag \"$want\": ellipsized"
        if (l.getLineEnd(0, visibleEnd = true) < want.length) bad += "$tag \"$want\": only ${l.getLineEnd(0, visibleEnd = true)} chars visible"
        val lb = label.boundsInRoot
        if (lb.left < pb.left - 1 || lb.right > pb.right + 1) bad += "$tag \"$want\": label ${lb.left}..${lb.right} outside pill ${pb.left}..${pb.right}"
        val scale = l.layoutInput.style.fontSize.value / baseSp
        if (scale < PillMinScale - 0.01f) bad += "$tag \"$want\": shrunk to $scale"
        return bad
    }

    private fun report(name: String, bad: List<String>, extra: String = "") {
        dir.mkdirs()
        File(dir, "$name.txt").writeText((if (bad.isEmpty()) "all labels full, one line\n" else bad.joinToString("\n") + "\n") + extra)
        assertTrue("$name:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    private fun train(fs: Float, name: String) {
        show {
            scaled(fs) {
                Box(Modifier.fillMaxSize().background(P.Bg)) {
                    TrainScreen(null, emptyList(), emptyList(), 0, { it }, {}, {}, {}, { _, _ -> }, {}, {}, { _, _ -> }, { _, _ -> }, {}, { _, _ -> }, {}, {}, {})
                }
            }
        }
        shot(name, 1500)
        val bad = TrainActionLabels.flatMapIndexed { i, s -> labelProblems("train-action-$i", s.uppercase(), T.Label.fontSize.value) }
        val rows = TrainActionLabels.indices.map { rule.onNode(androidx.compose.ui.test.hasTestTag("train-action-$it"), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top }.distinct().size
        report(name, bad, "layout: ${if (rows == 1) "one row" else "2 x 2 grid"}\n")
    }

    // ---- root cause: the v0.8.3 label (maxLines = 1, softWrap default) inside a Train-sized pill
    @Test fun rootCauseRepro() {
        show {
            Column(Modifier.fillMaxSize().background(P.Bg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("v0.8.3 label (maxLines 1, softWrap true) in an 85 dp pill", style = T.Small)
                Box(Modifier.width(85.dp).height(40.dp).background(P.Tile).padding(horizontal = 14.dp)) {
                    Text("+ ROUTINE", Modifier.testTag("old"), style = T.Label.copy(color = P.Lime), maxLines = 1)
                }
                Text("v0.9 GlassPill, same width", style = T.Small)
                GlassPill("+ Routine", P.Lime, Modifier.width(85.dp).testTag("new")) {}
            }
        }
        shot("00-root-cause-repro", 600)
        val old = textNodes().first { it.config[SemanticsProperties.Text].joinToString("") == "+ ROUTINE" && it.boundsInRoot.top < 200 }
        val l = layoutOf(old)!!
        val oldLines = l.lineCount
        val firstLine = "+ ROUTINE".substring(0, l.getLineEnd(0, visibleEnd = true))
        dir.mkdirs()
        File(dir, "00-root-cause-repro.txt").writeText("v0.8.3 style: $oldLines laid-out line (maxLines 1), visible text = \"$firstLine\" of \"+ ROUTINE\"\n" + labelProblems("new", "+ ROUTINE", T.Label.fontSize.value).ifEmpty { listOf("v0.9: full label") }.joinToString("\n") + "\n")
        // maxLines = 1 cuts the wrapped layout to its first line, so only "+" (the text before the soft-wrap) is visible
        assertEquals("v0.8.3 style should show only the \"+\"", "+", firstLine.trim())
        assertEquals(emptyList<String>(), labelProblems("new", "+ ROUTINE", T.Label.fontSize.value))
    }

    // ---- Train tab, 3 widths x 3 font scales
    @Config(qualifiers = "w360dp-h900dp-xhdpi") @Test fun train360fs10() = train(1.0f, "10-train-360-fs10")
    @Config(qualifiers = "w360dp-h900dp-xhdpi") @Test fun train360fs115() = train(1.15f, "11-train-360-fs115")
    @Config(qualifiers = "w360dp-h900dp-xhdpi") @Test fun train360fs13() = train(1.3f, "12-train-360-fs13")
    @Test fun train393fs10() = train(1.0f, "13-train-393-fs10")
    @Test fun train393fs115() = train(1.15f, "14-train-393-fs115")
    @Test fun train393fs13() = train(1.3f, "15-train-393-fs13")
    @Config(qualifiers = "w412dp-h900dp-xhdpi") @Test fun train412fs10() = train(1.0f, "16-train-412-fs10")
    @Config(qualifiers = "w412dp-h900dp-xhdpi") @Test fun train412fs115() = train(1.15f, "17-train-412-fs115")
    @Config(qualifiers = "w412dp-h900dp-xhdpi") @Test fun train412fs13() = train(1.3f, "18-train-412-fs13")

    // ---- other fixed-width / weighted pill call sites (Coach "Test again" 96 dp, RulerSheet steppers, Resume, Send)
    private fun others(fs: Float, name: String) {
        val glass = listOf("Test again" to false, "−20" to true, "−2.5" to true, "+2.5" to true, "+20" to true)
        show {
            scaled(fs) {
                Column(Modifier.fillMaxSize().background(P.Bg).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    GlassPill("Test again", P.White.copy(alpha = 0.75f), Modifier.width(96.dp).testTag("o0"), height = 30.dp, upper = false) {}
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (i in 1..4) GlassPill(glass[i].first, P.White, Modifier.weight(1f).testTag("o$i")) {}
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GradientPill("Resume workout", Atmo.Train, Modifier.weight(1f).testTag("g0")) {}
                        GlassPill("Discard", P.Red, Modifier.weight(1f).testTag("o5"), height = 46.dp) {}
                    }
                    GradientPill("Send", Atmo.Dusk, Modifier.width(76.dp).testTag("g1"), height = 44.dp) {}
                }
            }
        }
        shot(name, 800)
        val bad = glass.flatMapIndexed { i, (s, up) -> labelProblems("o$i", if (up) s.uppercase() else s, if (up) T.Label.fontSize.value else 13f) } +
            labelProblems("o5", "DISCARD", T.Label.fontSize.value) +
            labelProblems("g0", "RESUME WORKOUT", T.Label.fontSize.value * 1.12f) +
            labelProblems("g1", "SEND", T.Label.fontSize.value * 1.12f)
        report(name, bad)
    }
    @Config(qualifiers = "w360dp-h700dp-xhdpi") @Test fun others360fs13() = others(1.3f, "20-other-pills-360-fs13")
    @Config(qualifiers = "w412dp-h700dp-xhdpi") @Test fun others412fs10() = others(1.0f, "21-other-pills-412-fs10")
}
