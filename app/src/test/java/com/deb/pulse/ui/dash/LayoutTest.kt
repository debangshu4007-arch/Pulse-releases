package com.deb.pulse.ui.dash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutTest {

    private fun spec(id: String, visible: Boolean = true, size: CardSize = CardSize.HALF, after: String? = null, resizable: Boolean = true, h: Int = 140) =
        CardSpec(id, id, CardCategory.SCORES, visible, size, after, null, emptyHint = "", baseHeightDp = h, resizable = resizable)

    private val v1 = CardCatalog(listOf(spec("a", size = CardSize.FULL), spec("b", after = "a"), spec("c", after = "b"), spec("d", size = CardSize.FULL, after = "c")))

    // ------------------------------------------------------------- registry

    @Test fun registryIdsAreTheAuditIdsPlusV09() {
        val expected = listOf("coach", "recovery", "strain", "sleep", "body_scan", "pulse_age", "meditation", "hr", "hrv", "rhr", "spo2",
            "breathing", "debt", "bedwake", "regularity", "steps", "water", "weight", "meals", "bp", "supplements", "checkin", "ecg", // v1.0 insights: regularity (catalogue only)
            "bmi", "act_water", "act_meal", "act_weight", "act_checkin", "act_meditate", // v1.1 shell: BMI card + quick-log tiles (catalogue only)
            "act_workout") // v1.3: Start workout tile (catalogue only)
        assertEquals(expected, CardRegistry.ids)
    }

    @Test fun registryAnchorsExistAndDetailTargetsResolve() {
        CardRegistry.all.forEach { s -> s.defaultAfter?.let { assertTrue("${s.id} -> $it", CardRegistry.contains(it)) } }
        CardRegistry.all.mapNotNull { it.target as? CardTarget.DetailPage }.forEach { com.deb.pulse.ui.screens.Detail.valueOf(it.detail) }
        val logKeys = setOf("MEAL", "WATER", "WEIGHT", "HEIGHT", "BODY_FAT", "BP", "ECG", "SUPPLEMENT", "CHECKIN", "MINDFULNESS")
        CardRegistry.all.mapNotNull { it.quickLog }.forEach { assertTrue(it, it in logKeys) }
    }

    @Test fun registryOrderMatchesItsAnchors() {
        // A layout that knows nothing must migrate into exactly the default layout: catalogue order and
        // defaultAfter chains never disagree, so an upgrade inserts cards where a fresh install shows them.
        assertEquals(DashboardLayout.default().order, Layout.migrate(DashboardLayout(order = emptyList(), knownIds = emptySet())).order)
    }

    @Test fun defaultLayoutPacksLikeV083Today() {
        val l = DashboardLayout.default()
        assertEquals(listOf("coach", "recovery", "strain", "sleep", "body_scan", "pulse_age", "meditation", "hr", "hrv", "rhr", "spo2",
            "breathing", "debt", "bedwake", "steps", "water", "weight", "meals"), l.order)
        val rows = Layout.rows(l, widthDp = 360f, fontScale = 1f)
        assertEquals(listOf(
            DashRow.Full("coach"), DashRow.Pair("recovery", "strain"), DashRow.Full("sleep"), DashRow.Full("body_scan"),
            DashRow.Full("pulse_age"), DashRow.Full("meditation"), DashRow.Pair("hr", "hrv"), DashRow.Pair("rhr", "spo2"),
            DashRow.Pair("breathing", "debt"), DashRow.Full("bedwake"), DashRow.Full("steps"), DashRow.Pair("water", "weight"),
            DashRow.Full("meals"),
        ), rows)
        assertEquals(CardRegistry.ids.toSet(), l.knownIds)
        listOf("bp", "supplements", "checkin", "ecg").forEach { assertEquals(CardState.NOT_ADDED, Layout.stateOf(l, it)) }
    }

    // ------------------------------------------------------------- migration

    @Test fun newVisibleIdInsertedAfterDefaultAfter() {
        val stored = DashboardLayout.default(v1).let { Layout.move(it, "c", 1, cat = v1) } // a c b d
        val v2 = CardCatalog(v1.all + spec("e", after = "b"))
        val m = Layout.migrate(stored, v2)
        assertEquals(listOf("a", "c", "b", "e", "d"), m.order)
        assertTrue("e" in m.knownIds)
        assertEquals(m, Layout.migrate(m, v2)) // idempotent
    }

    @Test fun newIdWalksAnchorChainWhenAnchorNotPlaced() {
        val v2 = CardCatalog(v1.all + spec("e", after = "c"))
        val stored = DashboardLayout(order = listOf("a", "b", "d"), knownIds = setOf("a", "b", "c", "d")) // user never had c placed
        assertEquals(listOf("a", "b", "e", "d"), Layout.migrate(stored, v2).order)
        val top = CardCatalog(v1.all + spec("z", after = null))
        assertEquals("z", Layout.migrate(DashboardLayout.default(v1), top).order.first())
        val orphan = CardCatalog(v1.all + spec("y", after = "gone"))
        assertEquals("y", Layout.migrate(DashboardLayout.default(v1), orphan).order.last())
    }

    @Test fun newHiddenIdGoesToCatalogueOnly() {
        val v2 = CardCatalog(v1.all + spec("e", visible = false, after = "a"))
        val m = Layout.migrate(DashboardLayout.default(v1), v2)
        assertFalse("e" in m.order)
        assertTrue("e" in m.knownIds)
        assertEquals(CardState.NOT_ADDED, Layout.stateOf(m, "e"))
    }

    @Test fun userRemovedCardIsNotReinserted() {
        val v2 = CardCatalog(v1.all + spec("e", after = "a"))
        val m = Layout.migrate(DashboardLayout.default(v1), v2)
        val hidden = Layout.hide(m, "e")
        assertEquals(hidden, Layout.migrate(hidden, v2))
        val stillHidden = Layout.migrate(hidden, CardCatalog(v2.all + spec("f")))
        assertTrue("e" in stillHidden.hidden)
    }

    @Test fun removedIdDroppedEverywhere() {
        val stored = DashboardLayout(order = listOf("a", "x", "b", "c", "d"), hidden = setOf("x", "c"), pinned = setOf("x", "b"),
            sizes = mapOf("x" to CardSize.FULL, "b" to CardSize.FULL), knownIds = setOf("a", "b", "c", "d", "x"))
        val m = Layout.migrate(stored, v1)
        assertEquals(listOf("a", "b", "c", "d"), m.order)
        assertEquals(setOf("c"), m.hidden)
        assertEquals(setOf("b"), m.pinned)
        assertEquals(mapOf("b" to CardSize.FULL), m.sizes)
        assertFalse("x" in m.knownIds)
    }

    @Test fun aliasKeepsPlacePinAndSize() {
        val stored = DashboardLayout(order = listOf("a", "old_b", "c", "d"), pinned = setOf("old_b"), sizes = mapOf("old_b" to CardSize.FULL),
            knownIds = setOf("a", "old_b", "c", "d"))
        val m = Layout.migrate(stored, CardCatalog(v1.all, aliases = mapOf("old_b" to "b")))
        assertEquals(listOf("a", "b", "c", "d"), m.order)
        assertEquals(setOf("b"), m.pinned)
        assertEquals(CardSize.FULL, m.sizes["b"])
    }

    @Test fun duplicateAndUnknownTolerated() {
        val stored = DashboardLayout(order = listOf("a", "a", "b"), knownIds = emptySet())
        val m = Layout.migrate(stored, v1)
        // knownIds was empty: a and b are placed (known), c and d count as new and are inserted by their anchors.
        assertEquals(listOf("a", "b", "c", "d"), m.order)
    }

    // ------------------------------------------------------------- render order + packing

    @Test fun pinnedRenderFirstInOrder() {
        var l = DashboardLayout.default(v1)
        l = Layout.pin(l, "d", true, cat = v1)
        l = Layout.pin(l, "c", true, cat = v1)
        assertEquals(listOf("d", "c", "a", "b"), Layout.renderOrder(l, v1)) // newly pinned goes to the end of the pinned block
        l = Layout.pin(l, "d", false, cat = v1)
        assertEquals(listOf("c", "d", "a", "b"), Layout.renderOrder(l, v1)) // unpinned = first unpinned card
    }

    @Test fun greedyPacking() {
        val size = mapOf("h1" to CardSize.HALF, "h2" to CardSize.HALF, "h3" to CardSize.HALF, "f1" to CardSize.FULL, "h4" to CardSize.HALF)
        val rows = Layout.pack(listOf("h1", "h2", "h3", "f1", "h4"), { size.getValue(it) })
        assertEquals(listOf(DashRow.Pair("h1", "h2"), DashRow.LoneHalf("h3"), DashRow.Full("f1"), DashRow.LoneHalf("h4")), rows)
        assertEquals(5, Layout.pack(listOf("h1", "h2", "h3", "f1", "h4"), { size.getValue(it) }, halvesFit = false).size)
    }

    @Test fun unavailableCardsAreSkippedSoNeighboursPair() {
        val l = DashboardLayout.default(v1)
        val rows = Layout.rows(l, 360f, 1f, v1) { it != "c" }
        assertEquals(listOf(DashRow.Full("a"), DashRow.LoneHalf("b"), DashRow.Full("d")), rows)
        val cat = CardCatalog(listOf(spec("p"), spec("q"), spec("r")))
        assertEquals(listOf(DashRow.Pair("p", "r")), Layout.rows(DashboardLayout.default(cat), 360f, 1f, cat) { it != "q" })
    }

    @Test fun hideShowRestoresPositionAndDropsPin() {
        var l = Layout.pin(DashboardLayout.default(v1), "c", true, cat = v1)
        l = Layout.hide(l, "c")
        assertEquals(listOf("a", "b", "d"), Layout.renderOrder(l, v1))
        assertFalse(l.isPinned("c"))
        assertEquals(CardState.HIDDEN, Layout.stateOf(l, "c"))
        l = Layout.show(l, "c", cat = v1)
        assertEquals(CardState.VISIBLE, Layout.stateOf(l, "c"))
        assertEquals(4, Layout.renderOrder(l, v1).size)
        assertEquals(listOf("c", "a", "b", "d"), l.order) // pin moved it to the front of the order; un-hide keeps that slot
    }

    @Test fun catalogueAddEndOrDefault() {
        val cat = CardCatalog(v1.all + spec("e", visible = false, after = "a"))
        val l = DashboardLayout.default(cat)
        assertEquals("e", Layout.show(l, "e", cat = cat).order.last())
        assertEquals(listOf("a", "e", "b", "c", "d"), Layout.show(l, "e", atDefault = true, cat = cat).order)
        assertEquals(l, Layout.show(l, "nope", cat = cat))
    }

    @Test fun pinShowsHiddenCard() {
        val l = Layout.pin(Layout.hide(DashboardLayout.default(v1), "d"), "d", true, cat = v1)
        assertEquals(listOf("d", "a", "b", "c"), Layout.renderOrder(l, v1))
    }

    @Test fun moveKeepsHiddenSlotsAndClampsToGroup() {
        var l = Layout.hide(DashboardLayout.default(v1), "b") // visible a c d
        l = Layout.move(l, "d", 0, cat = v1)
        assertEquals(listOf("d", "a", "c"), Layout.renderOrder(l, v1))
        assertEquals("b", l.order[1]) // hidden card kept its slot
        l = Layout.pin(l, "a", true, cat = v1) // a | d c
        assertEquals(listOf("a", "d", "c"), Layout.renderOrder(l, v1))
        assertEquals(listOf("a", "c", "d"), Layout.renderOrder(Layout.move(l, "c", 0, cat = v1), v1)) // clamped below the pin
        assertEquals(listOf("a", "d", "c"), Layout.renderOrder(Layout.moveDown(l, "a", cat = v1), v1)) // can't leave the pinned group
        assertFalse(Layout.canMoveTo(l, "c", 0, v1))
        assertTrue(Layout.canMoveTo(l, "c", 1, v1))
        assertEquals(listOf("a", "c", "d"), Layout.renderOrder(Layout.moveUp(l, "c", cat = v1), v1))
        assertEquals(l, Layout.moveUp(l, "a", cat = v1))
    }

    @Test fun resizeRespectsResizableAndDefault() {
        val cat = CardCatalog(listOf(spec("h"), spec("f", size = CardSize.FULL, resizable = false)))
        var l = DashboardLayout.default(cat)
        l = Layout.resize(l, "h", CardSize.FULL, cat = cat)
        assertEquals(CardSize.FULL, Layout.sizeOf(l, "h", cat))
        l = Layout.resize(l, "h", CardSize.HALF, cat = cat)
        assertTrue(l.sizes.isEmpty()) // back to default = no override stored
        assertEquals(l, Layout.resize(l, "f", CardSize.HALF, cat = cat))
        assertEquals(CardSize.FULL, Layout.sizeOf(l.copy(sizes = mapOf("f" to CardSize.HALF)), "f", cat))
    }

    @Test fun resetKeepsKnownIds() {
        val l = Layout.reset(v1, now = 5)
        assertEquals(DashboardLayout.default(v1, 5), l)
        assertEquals(l, Layout.migrate(l, v1))
    }

    // ------------------------------------------------------------- font scale / width

    @Test fun halvesFollowFontScaleAndWidth() {
        assertTrue(Sizing.halvesFit(360f, 1.0f))
        assertTrue(Sizing.halvesFit(360f, 1.3f)) // the 360 dp × 1.3 renders keep pairs
        assertFalse(Sizing.halvesFit(360f, 1.5f))
        assertTrue(Sizing.halvesFit(411f, 1.5f))
        assertFalse(Sizing.halvesFit(320f, 1.3f))
        assertFalse(Sizing.halvesFit(411f, 2.0f))
        assertTrue(Sizing.halvesFit(360f, 0.85f)) // small fonts never need more room than 1.0
        val rows = Layout.rows(DashboardLayout.default(), 360f, 1.6f)
        assertTrue(rows.all { it is DashRow.Full })
        assertEquals(CardRegistry.ids.count { CardRegistry[it]!!.defaultVisible }, rows.size)
    }

    @Test fun tileHeightsScaleLikeHomeScreen() {
        assertEquals(140f, Sizing.tileHeightDp(140, 1f), 0.001f)
        assertEquals(161f, Sizing.tileHeightDp(140, 1.3f), 0.001f)
        assertEquals(140f, Sizing.tileHeightDp(140, 0.85f), 0.001f)
        assertEquals(0f, Sizing.tileHeightDp(0, 2f), 0.001f)
        val cat = CardCatalog(listOf(spec("p", h = 140), spec("q", h = 156)))
        assertEquals(156f * 1.15f, Sizing.rowHeightDp(DashRow.Pair("p", "q"), 1.3f, cat), 0.01f)
    }
}
