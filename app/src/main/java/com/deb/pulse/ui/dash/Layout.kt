package com.deb.pulse.ui.dash

/**
 * v0.9 dash-model: the user-owned Today dashboard layout (pure, JVM-tested).
 *
 * - [order] holds every card the user has placed, visible or hidden, so un-hiding restores the old position.
 *   Catalogue-only cards (never added) are not in [order].
 * - [hidden] marks placed cards the user hid. Hiding never deletes data and never stops a sync.
 * - [pinned] cards render first (in [order] order), then the rest.
 * - [knownIds] = every catalogue id this layout has already seen; an id outside it is "new" and gets inserted once.
 * - [sizes] = the user's HALF/FULL choice per card (absent = the spec default).
 */
data class DashboardLayout(
    val schemaVersion: Int = SCHEMA_VERSION,
    val order: List<CardId>,
    val hidden: Set<CardId> = emptySet(),
    val pinned: Set<CardId> = emptySet(),
    val sizes: Map<CardId, CardSize> = emptyMap(),
    val knownIds: Set<CardId>,
    val updatedAt: Long = 0L,
) {
    companion object {
        const val SCHEMA_VERSION = 1

        /** Fresh install (or unreadable stored layout): every default-visible card in catalogue order. */
        fun default(cat: CardCatalog = CardRegistry, now: Long = 0L) = DashboardLayout(
            order = cat.all.filter { it.defaultVisible }.map { it.id },
            knownIds = cat.ids.toSet(),
            updatedAt = now,
        )
    }

    fun isVisible(id: CardId) = id in order && id !in hidden
    fun isPinned(id: CardId) = id in pinned
}

/** Where a card stands for the catalogue screen. */
enum class CardState { VISIBLE, HIDDEN, NOT_ADDED }

/** One packed row of the normal-mode grid. */
sealed interface DashRow {
    val ids: List<CardId>
    /** A FULL card, or a HALF card shown full width (fontScale / narrow screen / user choice). */
    data class Full(val id: CardId) : DashRow { override val ids get() = listOf(id) }
    data class Pair(val left: CardId, val right: CardId) : DashRow { override val ids get() = listOf(left, right) }
    /** A HALF card with no partner (next card is FULL, or it is last). v1.0: the UI renders it full width (no hole). */
    data class LoneHalf(val id: CardId) : DashRow { override val ids get() = listOf(id) }
}

object Layout {

    // ---------------------------------------------------------------- migration

    /**
     * Brings a stored layout in line with the catalogue:
     * 1. aliases are applied (renamed ids keep their place, pin, hide and size);
     * 2. unknown ids are dropped from every field (a card removed from the app);
     * 3. catalogue ids not in [DashboardLayout.knownIds] are new: a default-visible one is inserted after its
     *    [CardSpec.defaultAfter] (walking that chain if the anchor isn't placed; top for null; end if the chain runs
     *    out), a default-hidden one only becomes available in the catalogue. Both are then added to knownIds.
     * Idempotent: migrating a migrated layout changes nothing.
     */
    fun migrate(stored: DashboardLayout, cat: CardCatalog = CardRegistry): DashboardLayout {
        fun a(id: CardId) = cat.aliases[id] ?: id
        val order = stored.order.map(::a).filter(cat::contains).distinct().toMutableList()
        val hidden = stored.hidden.map(::a).filter { cat.contains(it) && it in order }.toSet()
        val pinned = stored.pinned.map(::a).filter { cat.contains(it) && it in order }.toSet()
        val sizes = stored.sizes.mapKeys { a(it.key) }.filterKeys(cat::contains)
            .filter { (id, _) -> cat[id]!!.resizable }
        val known = stored.knownIds.map(::a).filter(cat::contains).toMutableSet()
        known += order // a placed id is known even if an old writer forgot it

        for (spec in cat.all) {
            if (spec.id in known) continue
            known += spec.id
            if (!spec.defaultVisible || spec.id in order) continue
            order.add(insertIndex(spec, order, cat), spec.id)
        }
        return stored.copy(
            schemaVersion = DashboardLayout.SCHEMA_VERSION, order = order, hidden = hidden, pinned = pinned,
            sizes = sizes, knownIds = known,
        )
    }

    private fun insertIndex(spec: CardSpec, order: List<CardId>, cat: CardCatalog): Int {
        var anchor = spec.defaultAfter
        val seen = mutableSetOf(spec.id)
        while (anchor != null) {
            val at = order.indexOf(anchor)
            if (at >= 0) return at + 1
            if (!seen.add(anchor)) break // cycle guard
            anchor = cat[anchor]?.defaultAfter ?: return order.size
        }
        return if (spec.defaultAfter == null) 0 else order.size
    }

    // ---------------------------------------------------------------- render order + packing

    /**
     * Visible cards in render order: pinned (in [DashboardLayout.order] order), then the rest. [available] filters
     * cards with nothing to show right now (no renderer yet, body scan before a workout): they are skipped so their
     * HALF neighbours still pair up.
     */
    fun renderOrder(l: DashboardLayout, cat: CardCatalog = CardRegistry, available: (CardId) -> Boolean = { true }): List<CardId> {
        val vis = l.order.filter { it !in l.hidden && cat.contains(it) && available(it) }
        return vis.filter { it in l.pinned } + vis.filter { it !in l.pinned }
    }

    /** The size a card asks for: the user's choice if the card is resizable, else the spec default. */
    fun sizeOf(l: DashboardLayout, id: CardId, cat: CardCatalog = CardRegistry): CardSize {
        val spec = cat[id] ?: return CardSize.FULL
        return if (spec.resizable) l.sizes[id] ?: spec.defaultSize else spec.defaultSize
    }

    /**
     * Greedy packing in render order: two consecutive HALF cards share a row, a FULL card breaks the row (a HALF
     * waiting for a partner becomes a [DashRow.LoneHalf]). Order is never changed to fill gaps, so what the user
     * arranged in edit mode is what they see. With [halvesFit] false (big font / narrow screen, see [Sizing]) every
     * card is a full-width row.
     */
    fun pack(ids: List<CardId>, size: (CardId) -> CardSize, halvesFit: Boolean = true): List<DashRow> {
        val rows = mutableListOf<DashRow>()
        var pending: CardId? = null
        for (id in ids) {
            val half = halvesFit && size(id) == CardSize.HALF
            if (!half) {
                pending?.let { rows += DashRow.LoneHalf(it) }; pending = null
                rows += DashRow.Full(id)
            } else if (pending == null) pending = id
            else { rows += DashRow.Pair(pending, id); pending = null }
        }
        pending?.let { rows += DashRow.LoneHalf(it) }
        return rows
    }

    /** Convenience: render order + pack + font/width-aware halves in one call (what the Today screen uses). */
    fun rows(
        l: DashboardLayout, widthDp: Float, fontScale: Float, cat: CardCatalog = CardRegistry,
        available: (CardId) -> Boolean = { true },
    ): List<DashRow> = pack(renderOrder(l, cat, available), { sizeOf(l, it, cat) }, Sizing.halvesFit(widthDp, fontScale))

    // ---------------------------------------------------------------- edits (all return a new layout)

    /** Catalogue state of a card. */
    fun stateOf(l: DashboardLayout, id: CardId) = when {
        id !in l.order -> CardState.NOT_ADDED
        id in l.hidden -> CardState.HIDDEN
        else -> CardState.VISIBLE
    }

    fun hide(l: DashboardLayout, id: CardId, now: Long = l.updatedAt) =
        if (id !in l.order) l else l.copy(hidden = l.hidden + id, pinned = l.pinned - id, updatedAt = now)

    /**
     * Shows a card: a hidden card returns to its old place; a catalogue card is placed at the end of the unpinned
     * cards (or after its defaultAfter anchor with [atDefault]).
     */
    fun show(l: DashboardLayout, id: CardId, now: Long = l.updatedAt, atDefault: Boolean = false, cat: CardCatalog = CardRegistry): DashboardLayout {
        if (!cat.contains(id)) return l
        if (id in l.order) return if (id in l.hidden) l.copy(hidden = l.hidden - id, updatedAt = now) else l
        val spec = cat[id]!!
        val order = l.order.toMutableList()
        order.add(if (atDefault) insertIndex(spec, order, cat) else order.size, id)
        return l.copy(order = order, knownIds = l.knownIds + id, updatedAt = now)
    }

    /**
     * Pinning a hidden or catalogue card also shows it. A newly pinned card goes to the end of the pinned block;
     * an unpinned card becomes the first unpinned card (it stays where it was on screen).
     */
    fun pin(l: DashboardLayout, id: CardId, pinned: Boolean, now: Long = l.updatedAt, cat: CardCatalog = CardRegistry): DashboardLayout {
        if (!cat.contains(id)) return l
        if (pinned == (id in l.pinned)) return l
        val base = if (pinned) show(l, id, now, cat = cat) else l
        val list = editList(base, cat).toMutableList()
        list.remove(id)
        val newPinned = if (pinned) base.pinned + id else base.pinned - id
        list.add(list.count { it in newPinned }, id)
        return base.copy(order = mergeVisible(base.order, base.hidden, list), pinned = newPinned, updatedAt = now)
    }

    fun resize(l: DashboardLayout, id: CardId, size: CardSize, now: Long = l.updatedAt, cat: CardCatalog = CardRegistry): DashboardLayout {
        val spec = cat[id] ?: return l
        if (!spec.resizable) return l
        val sizes = if (size == spec.defaultSize) l.sizes - id else l.sizes + (id to size)
        return l.copy(sizes = sizes, updatedAt = now)
    }

    /**
     * Edit mode works on [editList] (visible cards, pinned first). [move] puts [id] at [toIndex] of that list, then
     * writes it back into [DashboardLayout.order] keeping hidden cards in their slots. Pinning is an explicit toggle,
     * so a move is clamped to the card's own group (pinned cards stay above unpinned ones); the drag UI should
     * reject a cross-boundary hover the same way.
     */
    fun editList(l: DashboardLayout, cat: CardCatalog = CardRegistry) = renderOrder(l, cat)

    fun move(l: DashboardLayout, id: CardId, toIndex: Int, now: Long = l.updatedAt, cat: CardCatalog = CardRegistry): DashboardLayout {
        val list = editList(l, cat).toMutableList()
        val from = list.indexOf(id)
        if (from < 0) return l
        val pinnedCount = list.count { it in l.pinned }
        val range = if (id in l.pinned) 0 until pinnedCount else pinnedCount..list.lastIndex
        val to = toIndex.coerceIn(range.first, range.last)
        if (from == to) return l
        list.removeAt(from); list.add(to, id)
        return l.copy(order = mergeVisible(l.order, l.hidden, list), updatedAt = now)
    }

    /** Whether [move] would accept [id] at [toIndex] (for the drag UI's onMove / a11y action availability). */
    fun canMoveTo(l: DashboardLayout, id: CardId, toIndex: Int, cat: CardCatalog = CardRegistry): Boolean {
        val list = editList(l, cat)
        if (id !in list || toIndex !in list.indices) return false
        val pinnedCount = list.count { it in l.pinned }
        return if (id in l.pinned) toIndex < pinnedCount else toIndex >= pinnedCount
    }

    fun moveUp(l: DashboardLayout, id: CardId, now: Long = l.updatedAt, cat: CardCatalog = CardRegistry): DashboardLayout {
        val i = editList(l, cat).indexOf(id)
        return if (i <= 0) l else move(l, id, i - 1, now, cat)
    }

    fun moveDown(l: DashboardLayout, id: CardId, now: Long = l.updatedAt, cat: CardCatalog = CardRegistry): DashboardLayout {
        val list = editList(l, cat)
        val i = list.indexOf(id)
        return if (i < 0 || i >= list.lastIndex) l else move(l, id, i + 1, now, cat)
    }

    /** Back to the shipped layout (data untouched). Keeps knownIds so nothing re-inserts afterwards. */
    fun reset(cat: CardCatalog = CardRegistry, now: Long = 0L) = DashboardLayout.default(cat, now)

    /**
     * Writes the new visible sequence into the full order: hidden cards keep their slots, visible slots are
     * refilled in the new sequence, so `order` minus hidden == [visible] afterwards.
     */
    private fun mergeVisible(order: List<CardId>, hidden: Set<CardId>, visible: List<CardId>): List<CardId> {
        val it = visible.iterator()
        val out = order.map { id -> if (id in hidden) id else if (it.hasNext()) it.next() else id }.toMutableList()
        while (it.hasNext()) out += it.next()
        return out.distinct()
    }
}

/**
 * Sizes that follow the system font scale and screen width (pure; the UI passes LocalDensity.fontScale and the
 * window width in dp).
 */
object Sizing {
    /** Today screen horizontal padding (HomeScreen: 14 dp each side) and the gap between two half cards. */
    const val SCREEN_PAD_DP = 14f
    const val GAP_DP = 10f
    /** Narrowest a half card may be at fontScale 1.0; scales linearly with font scale. */
    const val MIN_HALF_DP = 118f

    fun halfWidthDp(widthDp: Float) = (widthDp - 2 * SCREEN_PAD_DP - GAP_DP) / 2f

    /**
     * Whether two cards fit side by side. 360 dp phones keep halves up to fontScale ~1.36 (the 1.3 renders keep
     * today's look); bigger fonts or narrower screens stack every card full width so numerals never clip.
     */
    fun halvesFit(widthDp: Float, fontScale: Float) = halfWidthDp(widthDp) >= MIN_HALF_DP * fontScale.coerceAtLeast(1f)

    /** Tile height for a base height at fontScale 1.0: same curve as HomeScreen's th() (+50 % of the extra scale). */
    fun tileHeightDp(baseDp: Int, fontScale: Float): Float = baseDp + (fontScale - 1f).coerceAtLeast(0f) * baseDp * 0.5f

    /** Height for a card row: the taller of its cards (0 = content-sized, the UI measures it). */
    fun rowHeightDp(row: DashRow, fontScale: Float, cat: CardCatalog = CardRegistry): Float =
        row.ids.maxOf { tileHeightDp(cat[it]?.baseHeightDp ?: 0, fontScale) }
}
