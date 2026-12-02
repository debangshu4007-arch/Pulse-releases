package com.deb.pulse.render

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import com.deb.pulse.data.DeleteAll
import com.deb.pulse.data.DeleteOptions
import com.deb.pulse.data.DeleteStep
import com.deb.pulse.data.ExportCounts
import com.deb.pulse.data.ExportStep
import com.deb.pulse.ui.screens.DataControlsScreen
import com.deb.pulse.ui.screens.DataControlsUi
import com.deb.pulse.ui.screens.DataSummary
import com.deb.pulse.ui.screens.DeleteAllScreen
import com.deb.pulse.ui.screens.DeleteUi
import com.deb.pulse.ui.screens.ExportUi
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v0.9 data-controls renders (design/screens-v0.9/data-controls, run with -Ppulse.renderOut=design/screens-v0.9/data-controls).
 * Main screen: idle / exporting / ready / failed. Delete all: confirm (empty, typed + workouts off, live-workout block),
 * running, Health Connect failed, done. Plus 360 dp x font 1.3 checks that assert no label is ellipsized.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h1500dp-xhdpi")
class V09RenderDataControls : RenderBase() {
    private val sum = DataSummary(logs = 1284, attachments = 6, attachmentBytes = 3_460_000, inHealthConnect = 1102, workouts = 87, routines = 9,
        scoreDays = 412, medSessions = 23)
    private val counts = ExportCounts(logs = 1284, schedules = 3, mealItems = 1730, attachments = 6, trainDocs = 140, scoreDays = 412, medSessions = 23)

    @Composable private fun scaled(fs: Float, content: @Composable () -> Unit) {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fs)) { content() }
    }

    private fun main(ui: DataControlsUi, fs: Float = 1f) = show {
        scaled(fs) { DataControlsScreen(ui, {}, {}, {}, {}, {}, scroll = ScrollState(0)) }
    }

    private fun del(ui: DataControlsUi, fs: Float = 1f) = show {
        scaled(fs) { DeleteAllScreen(ui, {}, {}, {}, {}, {}, {}, scroll = ScrollState(0)) }
    }

    private fun noEllipsis(name: String) {
        val bad = rule.onAllNodes(SemanticsMatcher("has text") { it.config.getOrNull(SemanticsProperties.Text) != null }, useUnmergedTree = true)
            .fetchSemanticsNodes().mapNotNull { n ->
                val out = mutableListOf<TextLayoutResult>()
                n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(out)
                val l = out.firstOrNull() ?: return@mapNotNull null
                val txt = l.layoutInput.text.text
                if (!txt.endsWith(".zip") && ((0 until l.lineCount).any { l.isLineEllipsized(it) } || l.didOverflowWidth))
                    "$txt[w=${l.size.width} mp=${l.multiParagraph.width} max=${l.layoutInput.constraints.maxWidth} lines=${l.lineCount} ell=${(0 until l.lineCount).any { l.isLineEllipsized(it) }}]" else null
            }
        assertTrue("$name: clipped/ellipsized labels $bad", bad.isEmpty())
    }

    @Test fun mainIdle() { main(DataControlsUi(sum)); shot("01-data-main", 1400) }
    @Test fun mainExporting() { main(DataControlsUi(sum, ExportUi.Running(ExportStep.ATTACHMENTS, 0.42f))); shot("02-data-exporting", 1400) }
    @Test fun mainReady() {
        main(DataControlsUi(sum, ExportUi.Ready("/x", "pulse-export-2026-10-28-1431.zip", 4_812_000, counts, emptyList())))
        shot("03-data-export-ready-a", 120); shot("03-data-export-ready", 1300)
    }
    @Test fun mainFailed() {
        main(DataControlsUi(sum, ExportUi.Ready("/x", "pulse-export-2026-10-28-1431.zip", 1_220_000, counts.copy(attachments = 0), listOf("Attachments"))))
        shot("04-data-export-partial", 1400)
    }
    @Test fun mainEmpty() { main(DataControlsUi(DataSummary())); shot("05-data-main-empty", 1400) }

    @Test fun confirmEmpty() { del(DataControlsUi(sum, delete = DeleteUi.Confirm())); shot("10-delete-confirm", 1400) }
    @Test fun confirmTyped() {
        del(DataControlsUi(sum, delete = DeleteUi.Confirm(typed = "DELETE", keepWorkouts = false)))
        shot("11-delete-typed-a", 120); shot("11-delete-typed-workouts-off", 1300)
    }
    @Test fun confirmPartial() { del(DataControlsUi(sum, delete = DeleteUi.Confirm(typed = "DEL"))); shot("12-delete-partial-typing", 1400) }
    @Test fun confirmLiveWorkout() {
        del(DataControlsUi(sum.copy(liveWorkout = true), delete = DeleteUi.Confirm(typed = "DELETE", keepWorkouts = false))); shot("13-delete-live-workout", 1400)
    }
    @Test fun running() {
        val plan = DeleteAll.plan(DeleteOptions(keepWorkouts = false))
        del(DataControlsUi(sum, delete = DeleteUi.Running(plan, 3, false))); shot("14-delete-running", 1400)
    }
    @Test fun hcFailed() { del(DataControlsUi(sum, delete = DeleteUi.HcFailed("Health Connect didn't answer", true))); shot("15-delete-hc-failed", 1400) }
    @Test fun done() {
        val plan = DeleteAll.plan(DeleteOptions(keepWorkouts = true))
        del(DataControlsUi(DataSummary(workouts = 87, routines = 9), delete = DeleteUi.Done(plan, false, true)))
        shot("16-delete-done-a", 150); shot("16-delete-done", 1400)
    }
    @Test fun failedLocal() { del(DataControlsUi(sum, delete = DeleteUi.Failed(DeleteStep.LAYOUT, "DataStore write failed", true))); shot("17-delete-failed", 1400) }

    @Config(qualifiers = "w360dp-h1700dp-xhdpi") @Test fun main360fs13() { main(DataControlsUi(sum, ExportUi.Ready("/x", "pulse-export-2026-10-28-1431.zip", 4_812_000, counts, emptyList())), 1.3f); shot("20-data-main-360-fs13", 1400); noEllipsis("main") }
    @Config(qualifiers = "w360dp-h2000dp-xhdpi") @Test fun confirm360fs13() { del(DataControlsUi(sum, delete = DeleteUi.Confirm(typed = "DELETE", keepWorkouts = false)), 1.3f); shot("21-delete-confirm-360-fs13", 1400); noEllipsis("confirm") }
    @Config(qualifiers = "w360dp-h1700dp-xhdpi") @Test fun hc360fs13() { del(DataControlsUi(sum, delete = DeleteUi.HcFailed("Health Connect didn't answer", true)), 1.3f); shot("22-delete-hc-failed-360-fs13", 1400); noEllipsis("hc") }
}
