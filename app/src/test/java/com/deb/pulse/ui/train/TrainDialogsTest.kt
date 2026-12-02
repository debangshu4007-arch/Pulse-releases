package com.deb.pulse.ui.train

import com.deb.pulse.train.SetKind
import com.deb.pulse.train.WorkoutOps
import com.deb.pulse.ui.theme.ButtonKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v1.0 wave B (v10b-train, design review #3): the train dialogs and menus moved from stock Material to
 * PulseDialog / PulseDialogCard / PulseMenu. These pin the buttons' behaviour (unchanged from the AlertDialogs) and
 * scan ui/train so no stock AlertDialog / DropdownMenu comes back.
 */
class TrainDialogsTest {
    private val log = mutableListOf<String>()

    @Test fun confirmRunsTheActionThenCloses() {
        val (ok, cancel) = TrainDialogs.confirm("Discard", true, { log += "confirm" }, { log += "dismiss" })
        assertEquals("Discard", ok.text); assertEquals(ButtonKind.Destructive, ok.kind)
        assertEquals("Cancel", cancel.text); assertEquals(ButtonKind.Secondary, cancel.kind)
        ok.onClick(); assertEquals(listOf("confirm", "dismiss"), log)
    }

    @Test fun cancelOnlyCloses() {
        val (_, cancel) = TrainDialogs.confirm("Delete", true, { log += "confirm" }, { log += "dismiss" })
        cancel.onClick(); assertEquals(listOf("dismiss"), log)
    }

    @Test fun nonDestructiveConfirmIsPrimary() {
        val (ok, _) = TrainDialogs.confirm("Resume it", false, {}, {})
        assertEquals(ButtonKind.Primary, ok.kind)
    }

    @Test fun promptTrimsAndCloses() {
        var got: String? = null
        val (ok, cancel) = TrainDialogs.prompt("Save", { "  Push A  " }, { got = it; log += "confirm" }, { log += "dismiss" })
        ok.onClick(); assertEquals("Push A", got); assertEquals(listOf("confirm", "dismiss"), log)
        log.clear(); got = null; cancel.onClick(); assertEquals(null, got); assertEquals(listOf("dismiss"), log)
    }

    @Test fun restSetsTheChosenSecondsAtTapTime() {
        var sec = 90; var set: Int? = null
        val (ok, cancel) = TrainDialogs.rest({ sec }, { set = it }, { log += "dismiss" })
        sec = 120; ok.onClick(); assertEquals(120, set); assertEquals(listOf("dismiss"), log)
        set = null; log.clear(); cancel.onClick(); assertEquals(null, set); assertEquals(listOf("dismiss"), log)
    }

    @Test fun platesDoneCloses() { TrainDialogs.plates { log += "dismiss" }.onClick(); assertEquals(listOf("dismiss"), log) }

    @Test fun customSaveNeedsAName() {
        assertFalse(TrainDialogs.custom(" ", {}, {}).first.enabled)
        var saved = 0
        val (ok, cancel) = TrainDialogs.custom("Cable fly", { saved++ }, { log += "dismiss" })
        assertTrue(ok.enabled); ok.onClick(); assertEquals(1, saved)
        cancel.onClick(); assertEquals(1, saved); assertEquals(listOf("dismiss"), log)
    }

    @Test fun finishSheetButtons() {
        val nothing = WorkoutOps.FinishPlan(0, 0, 4)
        val (d, keep) = FinishActions.of(nothing, { log += "finish" }, { log += "discard" }, { log += "dismiss" })
        assertTrue(nothing.nothing)
        assertEquals("Discard workout", d.text); assertEquals(ButtonKind.Destructive, d.kind); assertEquals("Keep going", keep.text)
        d.onClick(); keep.onClick(); assertEquals(listOf("discard", "dismiss"), log)
        log.clear()
        val some = WorkoutOps.FinishPlan(3, 2, 1)
        val (f, c) = FinishActions.of(some, { log += "finish" }, { log += "discard" }, { log += "dismiss" })
        assertEquals("Finish", f.text); assertEquals(ButtonKind.Primary, f.kind); assertEquals("Cancel", c.text)
        f.onClick(); c.onClick(); assertEquals(listOf("finish", "dismiss"), log)
        log.clear()
        // v1.3.2: nothing ticked but sets show numbers -> Tick all & finish / Keep going, Discard as a text action
        val sugg = WorkoutOps.FinishPlan(0, 0, 4, suggested = 3)
        val (t, k) = FinishActions.of(sugg, { log += "finish" }, { log += "discard" }, { log += "dismiss" }, onTickAll = { log += "tickall" })
        assertEquals("Tick all 3 & finish", t.text); assertEquals(ButtonKind.Primary, t.kind); assertEquals("Keep going", k.text)
        assertTrue(FinishActions.extraDiscard(sugg) { })
        t.onClick(); assertEquals(listOf("tickall"), log)
        // without a tick-all handler it falls back to Discard
        assertEquals("Discard workout", FinishActions.of(sugg, {}, {}, {}).first.text)
    }

    @Test fun workoutMenuDiscardIsDestructiveAndLast() {
        val items = WorkoutMenuItems.items({ log += "rename" }, { log += "discard" })
        assertEquals(listOf("Rename", "Discard workout"), items.map { it.text })
        assertEquals(listOf(false, true), items.map { it.destructive })
        items.forEach { it.onClick() }; assertEquals(listOf("rename", "discard"), log)
    }

    @Test fun setKindMenuKeepsEveryType() {
        val kinds = mutableListOf<SetKind>()
        val items = SetKindMenu.items({ kinds += it }) { log += "delete" }
        assertEquals(listOf("Warm-up (W)", "Normal", "Drop set (D)", "Failure (F)", "Delete set"), items.map { it.text })
        assertTrue(items.last().destructive); assertTrue(items.dropLast(1).none { it.destructive })
        items.forEach { it.onClick() }
        assertEquals(listOf(SetKind.WARMUP, SetKind.NORMAL, SetKind.DROP, SetKind.FAILURE), kinds); assertEquals(listOf("delete"), log)
    }

    @Test fun noStockDialogsOrMenusInTrainUi() {
        val dir = listOf(File("src/main/java/com/deb/pulse/ui/train"), File("app/src/main/java/com/deb/pulse/ui/train")).first { it.isDirectory }
        // AccountScreen / AccountSettings belong to the settings migration (v10b-settings), not this agent.
        val files = dir.listFiles { f -> f.name.endsWith(".kt") }!!.filter { it.name !in setOf("AccountScreen.kt", "AccountSettings.kt") }
        assertTrue(files.size >= 8)
        val bad = files.flatMap { f -> f.readLines().mapIndexedNotNull { i, l ->
            val code = l.substringBefore("//")
            if (Regex("""\b(AlertDialog|DropdownMenu|DropdownMenuItem|TextButton)\b""").containsMatchIn(code) && !code.trimStart().startsWith("*") && !code.trimStart().startsWith("/**"))
                "${f.name}:${i + 1}: ${l.trim()}" else null
        } }
        assertTrue("stock Material widgets left:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun trainCardPillsAreSentenceCase() {
        val src = listOf(File("src/main/java/com/deb/pulse/ui/train/TrainScreen.kt"), File("app/src/main/java/com/deb/pulse/ui/train/TrainScreen.kt")).first { it.isFile }.readText()
        assertTrue(src.contains("SmallButton(\"End workout\"")); assertTrue(src.contains("SmallButton(\"Discard\""))
        val ui = listOf(File("src/main/java/com/deb/pulse/ui/train/TrainUi.kt"), File("app/src/main/java/com/deb/pulse/ui/train/TrainUi.kt")).first { it.isFile }.readText()
        val small = ui.substringAfter("fun SmallButton(").substringBefore("\n}\n")
        assertTrue("SmallButton pills must pass upper = false", Regex("upper = false").findAll(small).count() >= 2)
        TrainActionLabels.forEach { assertTrue(it, it != it.uppercase()) }
    }
}
