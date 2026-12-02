package com.deb.pulse.ui.dash

/**
 * v1.0 today-edit: the pure model behind the "Customize Today" page (JVM-tested). The page has three sections:
 * - **On Today** ([visible]): the cards shown, pinned first, in render order. Reordered by dragging the handle only.
 * - **Hidden** ([hidden]): placed cards the user switched off (they keep their old slot when switched back on).
 * - **Add cards** ([addable]): catalogue cards never placed.
 *
 * A drag works on a local copy of [visible] ([reorder] per hover step, refused across the pinned boundary by
 * [canSwap]) and is committed once on release with [commit], so DataStore gets one write per drag.
 */
object Customize {

    fun visible(l: DashboardLayout, cat: CardCatalog = CardRegistry): List<CardId> = Layout.editList(l, cat)

    fun hidden(l: DashboardLayout, cat: CardCatalog = CardRegistry): List<CardId> = l.order.filter { it in l.hidden && cat.contains(it) }

    fun addable(l: DashboardLayout, cat: CardCatalog = CardRegistry): List<CardId> = cat.all.map { it.id }.filter { it !in l.order }

    /** A dragged card may only trade places with a card of its own group (pinned cards stay above the rest). */
    fun canSwap(l: DashboardLayout, dragged: CardId, target: CardId, list: List<CardId>): Boolean =
        dragged != target && dragged in list && target in list && (dragged in l.pinned) == (target in l.pinned)

    /** The local list after the dragged card hovers over [target] (what the library's onMove applies). */
    fun reorder(list: List<CardId>, dragged: CardId, target: CardId): List<CardId> {
        val from = list.indexOf(dragged); val to = list.indexOf(target)
        if (from < 0 || to < 0 || from == to) return list
        return list.toMutableList().apply { add(to, removeAt(from)) }
    }

    /** Commits a finished drag: [dragged] goes to its index in the local [list] (clamped to its group by [Layout.move]). */
    fun commit(l: DashboardLayout, dragged: CardId, list: List<CardId>, cat: CardCatalog = CardRegistry): DashboardLayout {
        val to = list.indexOf(dragged)
        return if (to < 0) l else Layout.move(l, dragged, to, cat = cat)
    }

    /** Whether the layout already looks like a fresh install (Reset is then disabled). */
    fun isDefault(l: DashboardLayout, cat: CardCatalog = CardRegistry): Boolean {
        val d = DashboardLayout.default(cat)
        return visible(l, cat) == visible(d, cat) && l.pinned.isEmpty() && l.sizes.isEmpty()
    }

    /** "12 cards · 1 pinned · 2 hidden" (the parts that are non-zero after the count). */
    fun summary(l: DashboardLayout, cat: CardCatalog = CardRegistry): String {
        val v = visible(l, cat).size
        val p = l.pinned.count { cat.contains(it) && l.isVisible(it) }
        val h = hidden(l, cat).size
        return listOfNotNull(
            if (v == 1) "1 card" else "$v cards",
            if (p > 0) "$p pinned" else null,
            if (h > 0) "$h hidden" else null,
        ).joinToString(" · ")
    }

    /** Mini-preview block height (dp) for a card: the card's own height scaled, content-sized cards use typical heights. */
    fun previewHeightDp(id: CardId, cat: CardCatalog = CardRegistry): Float {
        val base = cat[id]?.baseHeightDp?.takeIf { it > 0 } ?: when (id) {
            "coach" -> 110; "body_scan" -> 210; "pulse_age" -> 130; "meditation" -> 170; else -> 140
        }
        return (base * 0.13f).coerceAtLeast(12f)
    }
}
