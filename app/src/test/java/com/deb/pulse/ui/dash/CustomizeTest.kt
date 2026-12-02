package com.deb.pulse.ui.dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.0 today-edit: the pure model behind Customize Today (sections, drag rules, commit, reset state). */
class CustomizeTest {
    private val d get() = DashboardLayout.default()

    @Test fun sectionsPartitionTheCatalogue() {
        val l = Layout.show(Layout.hide(d, "debt"), "bp")
        val v = Customize.visible(l); val h = Customize.hidden(l); val a = Customize.addable(l)
        assertEquals(listOf("debt"), h)
        assertTrue("bp" in v && "debt" !in v)
        assertTrue(a.containsAll(listOf("supplements", "checkin", "ecg")) && "bp" !in a)
        // every catalogue card is in exactly one section
        assertEquals(CardRegistry.ids.toSet(), (v + h + a).toSet())
        assertEquals(CardRegistry.ids.size, v.size + h.size + a.size)
    }

    @Test fun dragStaysInsideItsPinGroup() {
        val l = Layout.pin(d, "water", true)
        val list = Customize.visible(l)
        assertEquals("water", list.first())
        assertFalse(Customize.canSwap(l, "water", "coach", list))   // pinned -> unpinned refused
        assertFalse(Customize.canSwap(l, "coach", "water", list))   // unpinned -> pinned refused
        assertTrue(Customize.canSwap(l, "coach", "recovery", list))
        assertFalse(Customize.canSwap(l, "coach", "coach", list))
        assertFalse(Customize.canSwap(l, "coach", "bp", list))      // not on Today
    }

    @Test fun reorderThenCommitMatchesLayoutMove() {
        val list = Customize.visible(d)
        // drag Recovery down over Strain, then over Sleep (two hover steps, one commit)
        val step1 = Customize.reorder(list, "recovery", "strain")
        val step2 = Customize.reorder(step1, "recovery", "sleep")
        assertEquals(listOf("coach", "strain", "sleep", "recovery"), step2.take(4))
        val committed = Customize.commit(d, "recovery", step2)
        assertEquals(step2, Customize.visible(committed))
        assertEquals(Layout.move(d, "recovery", step2.indexOf("recovery")), committed)
        // hidden cards keep their slots through a commit
        val withHidden = Layout.hide(d, "strain")
        val l2 = Customize.commit(withHidden, "recovery", Customize.reorder(Customize.visible(withHidden), "recovery", "sleep"))
        assertEquals(withHidden.order.indexOf("strain"), l2.order.indexOf("strain"))
        assertTrue("strain" in l2.hidden)
    }

    @Test fun reorderIgnoresUnknownIds() {
        val list = Customize.visible(d)
        assertEquals(list, Customize.reorder(list, "nope", "coach"))
        assertEquals(list, Customize.reorder(list, "coach", "coach"))
        assertEquals(d, Customize.commit(d, "nope", list))
    }

    @Test fun defaultStateAndSummary() {
        assertTrue(Customize.isDefault(d))
        assertFalse(Customize.isDefault(Layout.hide(d, "water")))
        assertFalse(Customize.isDefault(Layout.pin(d, "steps", true)))
        assertFalse(Customize.isDefault(Layout.resize(d, "water", CardSize.FULL)))
        assertFalse(Customize.isDefault(Layout.moveDown(d, "recovery")))
        assertTrue(Customize.isDefault(Layout.reset()))
        val n = Customize.visible(d).size
        assertEquals("$n cards", Customize.summary(d))
        val l = Layout.pin(Layout.hide(Layout.hide(d, "water"), "debt"), "steps", true)
        assertEquals("${n - 2} cards · 1 pinned · 2 hidden", Customize.summary(l))
    }

    @Test fun previewHeightsArePositive() {
        CardRegistry.ids.forEach { assertTrue(it, Customize.previewHeightDp(it) >= 12f) }
    }

    @Test fun statusPillRule() {
        listOf("NORMAL", "Stable", "SUFFICIENT", "MODERATE", "LIGHT", "CLEAR", "In range", "NEW", " typical ", "OPTIMAL", "FAIR").forEach { assertFalse(it, StatusRule.notable(it)) }
        listOf("HIGH", "LOW", "ELEVATED", "RISING", "POOR", "NO DATA", "CALIBRATING 3/14", "Goal met", "Above range", "ALL OUT").forEach { assertTrue(it, StatusRule.notable(it)) }
        assertFalse(StatusRule.notable(null)); assertFalse(StatusRule.notable(" "))
        assertEquals("All out", StatusRule.sentence("ALL OUT"))
        assertEquals("No data", StatusRule.sentence("NO DATA"))
        assertEquals("Calibrating 3/14", StatusRule.sentence("CALIBRATING 3/14"))
        assertEquals("Above range", StatusRule.sentence("Above range"))
        assertEquals("2 logged", StatusRule.sentence("2 logged"))
    }
}
