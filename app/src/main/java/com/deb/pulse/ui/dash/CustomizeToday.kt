package com.deb.pulse.ui.dash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.TileTitle
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.GradientPill
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/**
 * v1.0 today-edit: "Customize Today", a full-screen page in the pattern of iOS widget / launcher editors.
 *
 * - Opened only from the Edit Today pill (no long-press anywhere, Deb's v0.9 feedback).
 * - **On Today**: one row per shown card. Reorder by dragging the ≡ handle only (the rest of the row scrolls the
 *   page as usual); haptic tick per slot, confirm on drop. Each row has a show/hide switch, a Half / Full size
 *   control (resizable cards) and Pin. TalkBack: Move up / Move down / Pin / size actions on the handle.
 * - **Hidden**: switched-off cards, switch back on to restore them in their old slot.
 * - **Add cards**: the catalogue cards not placed yet.
 * - A live mini preview of the Today grid (pinned first, half cards paired) follows the drag as it happens.
 * - Reset to default asks first. Every change is saved as it is made (one [TodayDash.edit] per action, one per
 *   drag), so Done just closes.
 *
 * [inline] draws the page in place (renders); the app shows it in a full-screen Dialog so it covers the dock and
 * Back closes it (or the reset confirm first).
 */
@Composable
fun CustomizeToday(
    dash: TodayDash, available: (CardId) -> Boolean, onClose: () -> Unit, inline: Boolean = false, jumpToAdd: Boolean = false,
    /** Renders: open with the reset confirm showing. */
    initialConfirm: Boolean = false,
) {
    var confirm by rememberSaveable { mutableStateOf(initialConfirm) }
    if (inline) Box(Modifier.fillMaxSize().testTag("customize-today")) { CustomizeBody(dash, available, onClose, jumpToAdd, confirm, animate = false) { confirm = it } }
    else Dialog(
        onDismissRequest = { if (confirm) confirm = false else onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(Modifier.fillMaxSize().testTag("customize-today")) { CustomizeBody(dash, available, onClose, jumpToAdd, confirm, animate = true) { confirm = it } }
    }
}

@Composable
private fun CustomizeBody(
    dash: TodayDash, available: (CardId) -> Boolean, onClose: () -> Unit, jumpToAdd: Boolean,
    confirm: Boolean, animate: Boolean, setConfirm: (Boolean) -> Unit,
) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val l = dash.layout
    val h = rememberHaptics()
    val base = Customize.visible(l)
    // Drag works on a local copy, committed once on release. While the commit is on its way (DataStore is async in the
    // app) the local order stays on screen, so the row never jumps back for a frame.
    var local by remember { mutableStateOf<List<CardId>?>(null) }
    var stopBase by remember { mutableStateOf<List<CardId>?>(null) }
    var dragging by remember { mutableStateOf<CardId?>(null) }
    val items = when {
        local == null -> base
        dragging != null -> local!!
        base == stopBase -> local!!
        else -> base
    }
    SideEffect { if (local != null && dragging == null && base != stopBase) { local = null; stopBase = null } }
    val hidden = Customize.hidden(l)
    val addable = Customize.addable(l)

    val listState = rememberLazyListState()
    val reo = rememberReorderableLazyListState(listState) { from, to ->
        val d = (from.key as? String)?.removePrefix("v:") ?: return@rememberReorderableLazyListState
        val t = (to.key as? String)?.takeIf { it.startsWith("v:") }?.removePrefix("v:") ?: return@rememberReorderableLazyListState
        val cur = local ?: return@rememberReorderableLazyListState
        if (Customize.canSwap(dash.layout, d, t, cur)) { local = Customize.reorder(cur, d, t); h.tick() }
    }
    LaunchedEffect(Unit) {
        if (jumpToAdd && addable.isNotEmpty()) listState.scrollToItem(2 + items.size.coerceAtLeast(1) + (if (hidden.isEmpty()) 0 else 1 + hidden.size))
    }
    val reduce = LocalReduceMotion.current
    val enter = remember { Animatable(if (animate && !reduce) 0f else 1f) }
    LaunchedEffect(Unit) { if (enter.value < 1f) enter.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = 380f)) }
    val nav = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(Modifier.fillMaxSize().background(tk.surface.page).graphicsLayer { alpha = enter.value; translationY = (1f - enter.value) * 40.dp.toPx() }) {
        Column(Modifier.fillMaxSize()) {
            TopBar(scrolled = listState.canScrollBackward, onDone = onClose)
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().testTag("customize-list"),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = nav + 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(key = "preview") { PreviewCard(items.filter(available), l, dragging, Customize.summary(l)) }
                item(key = "sec-on") { SectionHeader("On Today", "Drag ≡ to reorder") }
                items(items, key = { "v:$it" }) { id ->
                    ReorderableItem(reo, key = "v:$id") { isDragging ->
                        val spec = CardRegistry[id] ?: return@ReorderableItem
                        val list = items
                        val i = list.indexOf(id)
                        VisibleRow(
                            spec, l, available(id), isDragging,
                            handle = Modifier.draggableHandle(
                                onDragStarted = { dragging = id; local = list; h.click() },
                                onDragStopped = {
                                    val fin = local
                                    stopBase = base
                                    dragging = null
                                    if (fin != null && fin != base) dash.edit { Customize.commit(it, id, fin) }
                                    h.confirm()
                                },
                            ),
                            onHide = { dash.edit { Layout.hide(it, id) } },
                            onPin = { dash.edit { Layout.pin(it, id, !it.isPinned(id)) } },
                            onSize = { s -> dash.edit { Layout.resize(it, id, s) } },
                            onUp = if (i > 0 && Layout.canMoveTo(l, id, i - 1)) ({ dash.edit { Layout.moveUp(it, id) }; h.tick() }) else null,
                            onDown = if (i in 0 until list.lastIndex && Layout.canMoveTo(l, id, i + 1)) ({ dash.edit { Layout.moveDown(it, id) }; h.tick() }) else null,
                        )
                    }
                }
                if (items.isEmpty()) item(key = "on-empty") { EmptyLine("Nothing on Today yet. Switch a card on below.") }
                if (hidden.isNotEmpty()) {
                    item(key = "sec-hidden") { SectionHeader("Hidden", "Data keeps syncing") }
                    items(hidden, key = { "h:$it" }) { id ->
                        CardRegistry[id]?.let { s -> HiddenRow(s, Modifier.animateItem()) { dash.edit { Layout.show(it, id) } } }
                    }
                }
                // v1.1: quick-log action tiles get their own section under the cards
                val addCards = addable.filter { !QuickAction.isAction(it) }
                val addActions = addable.filter { QuickAction.isAction(it) }
                if (addCards.isNotEmpty()) {
                    item(key = "sec-add") { SectionHeader("Add cards", null) }
                    items(addCards, key = { "a:$it" }) { id ->
                        CardRegistry[id]?.let { s -> AddRow(s, Modifier.animateItem()) { dash.edit { Layout.show(it, id) } } }
                    }
                }
                if (addActions.isNotEmpty()) {
                    item(key = "sec-actions") { SectionHeader("Quick-log tiles", "One tap from Today") }
                    items(addActions, key = { "a:$it" }) { id ->
                        CardRegistry[id]?.let { s -> AddRow(s, Modifier.animateItem()) { dash.edit { Layout.show(it, id) } } }
                    }
                }
                item(key = "reset") { ResetRow(enabled = !Customize.isDefault(l)) { setConfirm(true) } }
            }
        }
        if (confirm) ResetConfirm(onCancel = { setConfirm(false) }) {
            dash.edit { Layout.reset(now = System.currentTimeMillis()) }
            h.confirm(); setConfirm(false)
        }
    }
}

// ------------------------------------------------------------------------------------------------ top bar + sections

@Composable
private fun TopBar(scrolled: Boolean, onDone: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val line by animateFloatAsState(if (scrolled) 1f else 0f, spring(stiffness = 600f), label = "line")
    Column(Modifier.fillMaxWidth().background(tk.surface.page).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, top = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Customize Today", style = ty.big, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                Text("Changes save as you go", style = ty.small, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(10.dp))
            // v1.0.1: keep the recovery atmosphere where its label reaches AA, else the theme's primary (brand) one
            // (Pulse: white on the purple recovery glow was 3.8:1 → dark ink on the lilac/iris brand)
            val doneA = androidx.compose.runtime.remember(tk) { com.deb.pulse.ui.fx.aaPillAtmos(tk, tk.atmos.recovery, null) }
            GradientPill("Done", doneA, Modifier.width(92.dp).testTag("customize-done"), height = 40.dp, upper = false, onClick = onDone)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).graphicsLayer { alpha = line }.background(tk.glass.fill(0.10f)))
    }
}

@Composable
private fun SectionHeader(title: String, hint: String?) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Row(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 2.dp, start = 4.dp, end = 4.dp).semantics(mergeDescendants = true) { heading() }, verticalAlignment = Alignment.CenterVertically) {
        TileTitle(title, tk.text.primary.copy(alpha = 0.8f))
        if (hint != null) {
            Spacer(Modifier.weight(1f))
            Text(hint, style = ty.small, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun EmptyLine(text: String) {
    val ty = com.deb.pulse.ui.PulseTheme.type
    Text(text, style = ty.small, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp))
}

// ------------------------------------------------------------------------------------------------ preview

@Composable
private fun PreviewCard(ids: List<CardId>, l: DashboardLayout, dragging: CardId?, summary: String) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    GlassCard(Modifier.fillMaxWidth().testTag("customize-preview"), a = tk.atmos.recovery, glow = 0.22f, padding = 14.dp) {
        Row {
            MiniToday(ids, l, dragging, Modifier.width(88.dp))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f).padding(top = 2.dp)) {
                TileTitle("Preview")
                Spacer(Modifier.height(4.dp))
                // each part ("2 hidden") stays on one line when the summary wraps
                Text(summary.split(" · ").joinToString(" · ") { it.replace(' ', '\u00A0') }, style = ty.mid, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(10.dp))
                Hint("Drag the handle to move")
                Hint("Half cards pair up")
                Hint("Pinned ones stay on top", tk.hue.yellow)
                Hint("Hiding keeps your data")
            }
        }
    }
}

@Composable
private fun Hint(text: String, dot: Color = P.White.copy(alpha = 0.55f)) {
    val ty = com.deb.pulse.ui.PulseTheme.type
    Row(Modifier.padding(bottom = 6.dp)) {
        // dot centred on the first line (ty.small line height 16 sp)
        Box(Modifier.padding(top = with(LocalDensity.current) { 8.sp.toDp() } - 2.dp).size(4.dp).clip(RoundedCornerShape(50)).background(dot))
        Spacer(Modifier.width(9.dp))
        Text(text, style = ty.small)
    }
}

/** The Today grid in miniature: hero, then one block per card in render order, half cards paired. */
@Composable
private fun MiniToday(ids: List<CardId>, l: DashboardLayout, dragging: CardId?, modifier: Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val rows = Layout.pack(ids, { Layout.sizeOf(l, it) }, halvesFit = true)
    val pad = 6f; val gap = 3f; val hero = 24f
    val raw = rows.sumOf { r -> r.ids.maxOf { Customize.previewHeightDp(it) }.toDouble() }.toFloat() + gap * (rows.size - 1).coerceAtLeast(0)
    val k = if (raw > 190f) 190f / raw else 1f // keeps the preview about as tall as its text column
    val total = pad * 2 + hero + gap + raw * k
    val pulse by animateFloatAsState(if (dragging != null) 1f else 0f, spring(stiffness = 500f), label = "drag")
    Canvas(modifier.height(total.dp).clip(RoundedCornerShape(16.dp)).background(com.deb.pulse.ui.PulseTheme.tokens.surface.raised)
        .border(1.dp, Brush.verticalGradient(listOf(tk.glass.line(0.22f), tk.glass.line(0.05f))), RoundedCornerShape(16.dp))
        .semantics { contentDescription = "Preview of Today: " + ids.mapNotNull { CardRegistry[it]?.title }.joinToString(", ") }) {
        val u = 1.dp.toPx()
        val w = size.width - 2 * pad * u
        var y = pad * u
        val a = tk.atmos.recovery
        drawRoundRect(Brush.verticalGradient(listOf(a.hi.copy(alpha = 0.55f), a.mid.copy(alpha = 0.25f)), startY = y, endY = y + hero * u),
            Offset(pad * u, y), Size(w, hero * u), CornerRadius(5 * u))
        y += (hero + gap) * u
        val cr = CornerRadius(4 * u)
        rows.forEach { r ->
            val rh = r.ids.maxOf { Customize.previewHeightDp(it) } * k * u
            val cells: List<Pair<CardId, Float>> = when (r) {
                is DashRow.Full -> listOf(r.id to 0f)
                is DashRow.Pair -> listOf(r.left to 0f, r.right to 0.5f)
                is DashRow.LoneHalf -> listOf(r.id to 0f)
            }
            val cw = if (r is DashRow.Pair) (w - gap * u) / 2f else w // a lone half renders full width (design review #10)
            cells.forEach { (id, at) ->
                val x = pad * u + (if (at > 0f) cw + gap * u else 0f)
                val c = dashAccent(id, CardRegistry[id]?.category, tk)
                val hot = id == dragging
                val dim = if (dragging != null && !hot) 0.55f + 0.45f * (1f - pulse) else 1f
                drawRoundRect(Brush.verticalGradient(listOf(c.copy(alpha = (if (hot) 0.95f else 0.5f) * dim), c.copy(alpha = (if (hot) 0.6f else 0.18f) * dim)), startY = y, endY = y + rh),
                    Offset(x, y), Size(cw, rh), cr)
                if (hot) drawRoundRect(tk.text.primary, Offset(x, y), Size(cw, rh), cr, style = androidx.compose.ui.graphics.drawscope.Stroke(1.2f * u))
                if (id in l.pinned) drawCircle(tk.hue.yellow, 1.8f * u, Offset(x + cw - 4 * u, y + 4 * u))
            }
            y += rh + gap * u
        }
    }
}

// ------------------------------------------------------------------------------------------------ rows

private val RowShape = RoundedCornerShape(20.dp)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun VisibleRow(
    spec: CardSpec, l: DashboardLayout, hasContent: Boolean, dragging: Boolean, handle: Modifier,
    onHide: () -> Unit, onPin: () -> Unit, onSize: (CardSize) -> Unit, onUp: (() -> Unit)?, onDown: (() -> Unit)?,
) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val c = dashAccent(spec.id, spec.category, com.deb.pulse.ui.PulseTheme.tokens)
    val pinned = l.isPinned(spec.id)
    val size = Layout.sizeOf(l, spec.id)
    val lift by animateFloatAsState(if (dragging) 1f else 0f, spring(dampingRatio = 0.75f, stiffness = 420f), label = "lift")
    val actions = buildList {
        onUp?.let { f -> add(CustomAccessibilityAction("Move up") { f(); true }) }
        onDown?.let { f -> add(CustomAccessibilityAction("Move down") { f(); true }) }
        add(CustomAccessibilityAction(if (pinned) "Unpin" else "Pin to top") { onPin(); true })
        if (spec.resizable) add(CustomAccessibilityAction(if (size == CardSize.HALF) "Make full width" else "Make half width") {
            onSize(if (size == CardSize.HALF) CardSize.FULL else CardSize.HALF); true
        })
        add(CustomAccessibilityAction("Hide") { onHide(); true })
    }
    Row(
        Modifier.fillMaxWidth().testTag("edit-${spec.id}")
            .graphicsLayer { scaleX = 1f + 0.02f * lift; scaleY = 1f + 0.02f * lift; shadowElevation = 20f * lift; shape = RowShape; clip = false }
            .clip(RowShape)
            .background(com.deb.pulse.ui.PulseTheme.tokens.glass.base)
            // v1.0 wave B (review tell 9): rows are neutral glass; the card colour stays in the dot and only washes the row while it is lifted.
            .background(Brush.horizontalGradient(listOf(c.copy(alpha = 0.18f * lift), tk.glass.fill(0.045f), tk.glass.fill(0.03f))))
            .border(1.dp, Brush.verticalGradient(listOf(tk.glass.line(0.20f + 0.25f * lift), tk.glass.line(0.04f))), RowShape)
            .padding(end = 8.dp).heightIn(min = 72.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The only place a drag starts. Big target (48 × row height), TalkBack gets the move actions here.
        Box(
            handle.testTag("handle-${spec.id}").width(48.dp).heightIn(min = 72.dp)
                .semantics { contentDescription = "Reorder ${spec.title}"; customActions = actions },
            contentAlignment = Alignment.Center,
        ) { Grip(androidx.compose.ui.graphics.lerp(com.deb.pulse.ui.PulseTheme.tokens.text.secondary, com.deb.pulse.ui.PulseTheme.tokens.text.primary, lift)) }
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(Brush.radialGradient(listOf(tk.text.primary, c))))
                Spacer(Modifier.width(8.dp))
                Text(spec.title, style = ty.title, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(7.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (spec.resizable) SizeControl(spec, size, c, onSize) else Tag("Full width")
                PinChip(spec, pinned, onPin)
                if (!hasContent) Tag("No data yet")
            }
        }
        Spacer(Modifier.width(6.dp))
        PulseSwitch(true, c, "Show ${spec.title} on Today", Modifier.testTag("toggle-${spec.id}")) { if (!it) onHide() }
    }
}

@Composable
private fun HiddenRow(spec: CardSpec, modifier: Modifier, onShow: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val c = dashAccent(spec.id, spec.category, com.deb.pulse.ui.PulseTheme.tokens)
    Row(
        modifier.fillMaxWidth().testTag("hidden-${spec.id}").clip(RowShape).background(tk.glass.fill(0.03f))
            .border(1.dp, tk.glass.line(0.07f), RowShape).padding(end = 8.dp).heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(48.dp).height(64.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(22.dp)) { drawGlyph(Glyph.HIDE, tk.text.secondary.copy(alpha = 0.8f), size.minDimension / 2f / 0.42f * 0.55f) }
        }
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(c.copy(alpha = 0.45f)))
                Spacer(Modifier.width(8.dp))
                Text(spec.title, style = ty.title.copy(color = tk.textDim(0.72f)), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            // design review #18: the category only when it says something the title doesn't ("Coach · Coach")
            val sub = spec.category.label.takeIf { !it.equals(spec.title, ignoreCase = true) } ?: "Hidden"
            Text(sub, style = ty.small, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 16.dp, top = 2.dp))
        }
        Spacer(Modifier.width(6.dp))
        PulseSwitch(false, c, "Show ${spec.title} on Today", Modifier.testTag("toggle-${spec.id}")) { if (it) onShow() }
    }
}

@Composable
private fun AddRow(spec: CardSpec, modifier: Modifier, onAdd: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val c = dashAccent(spec.id, spec.category, com.deb.pulse.ui.PulseTheme.tokens)
    val h = rememberHaptics()
    Row(
        modifier.fillMaxWidth().testTag("add-${spec.id}").clip(RowShape).background(tk.glass.fill(0.035f))
            .border(1.dp, tk.glass.line(0.08f), RowShape)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button, onClickLabel = "Add to Today") { h.click(); onAdd() }
            .semantics(mergeDescendants = true) { contentDescription = "Add ${spec.title}" }
            .padding(start = 6.dp, end = 12.dp).heightIn(min = 64.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // design review #17: the card's own line glyph in a 36 dp raised circle (not a letter avatar)
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(50)).background(tk.glass.fill(0.07f))
            .border(1.dp, tk.glass.line(0.12f), RoundedCornerShape(50)), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(20.dp)) { drawCardGlyph(spec.id, spec.category, c) }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(vertical = 10.dp)) {
            Text(spec.title, style = ty.title, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(catalogueBlurb(spec), style = ty.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Canvas(Modifier.size(34.dp)) {
            val r = size.minDimension / 2
            drawCircle(c.copy(alpha = 0.16f), r)
            drawCircle(tk.glass.line(0.18f), r, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            drawGlyph(Glyph.PLUS, c, r)
        }
    }
}

// ------------------------------------------------------------------------------------------------ controls

private val ChipH = 28.dp

/** Half | Full segmented control (radio semantics). */
@Composable
private fun SizeControl(spec: CardSpec, size: CardSize, c: Color, onSize: (CardSize) -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val h = rememberHaptics()
    Row(
        Modifier.heightIn(min = ChipH).clip(RoundedCornerShape(50)).background(tk.glass.fill(0.06f))
            .border(1.dp, tk.glass.line(0.10f), RoundedCornerShape(50)).padding(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(CardSize.HALF to "Half", CardSize.FULL to "Full").forEach { (s, label) ->
            val on = s == size
            Box(
                Modifier.testTag("size-${spec.id}-${s.name.lowercase()}").heightIn(min = ChipH - 4.dp).clip(RoundedCornerShape(50))
                    .background(if (on) c.copy(alpha = 0.26f) else Color.Transparent)
                    .selectable(on, remember { MutableInteractionSource() }, indication = null, role = Role.RadioButton) { if (!on) { h.click(); onSize(s) } }
                    .semantics { contentDescription = "$label width" }
                    .padding(horizontal = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = ty.small.copy(color = if (on) tk.text.primary else tk.text.secondary, fontSize = 12.sp), maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun PinChip(spec: CardSpec, pinned: Boolean, onPin: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val h = rememberHaptics()
    val k by animateFloatAsState(if (pinned) 1f else 0f, spring(dampingRatio = 0.6f, stiffness = 500f), label = "pin")
    Row(
        Modifier.testTag("pin-${spec.id}").heightIn(min = ChipH).clip(RoundedCornerShape(50))
            .background(lerp(tk.glass.fill(0.06f), tk.hue.yellow.copy(alpha = 0.16f), k))
            .border(1.dp, lerp(tk.glass.line(0.10f), tk.hue.yellow.copy(alpha = 0.35f), k), RoundedCornerShape(50))
            .toggleable(pinned, remember { MutableInteractionSource() }, indication = null, role = Role.Switch) { h.click(); onPin() }
            .semantics { contentDescription = "Pin ${spec.title} to top"; stateDescription = if (pinned) "Pinned" else "Not pinned" }
            .padding(start = 8.dp, end = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(14.dp).graphicsLayer { scaleX = 1f + 0.1f * k; scaleY = 1f + 0.1f * k }) {
            drawGlyph(Glyph.PIN, lerp(tk.text.secondary, tk.hue.yellow, k), size.minDimension / 2f / 0.42f * 0.8f)
        }
        Spacer(Modifier.width(5.dp))
        Text(if (pinned) "Pinned" else "Pin", style = ty.small.copy(color = lerp(tk.text.secondary, tk.hue.yellow, k), fontSize = 12.sp), maxLines = 1, softWrap = false)
    }
}

@Composable
private fun Tag(text: String) {
    val ty = com.deb.pulse.ui.PulseTheme.type
    Box(Modifier.heightIn(min = ChipH).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        Text(text, style = ty.small.copy(fontSize = 12.sp), maxLines = 1, softWrap = false)
    }
}

/**
 * v1.0 wave B: the shared [com.deb.pulse.ui.theme.GlassToggle] (52 × 32 visual in a 48 dp target, brand track, ≥ 3:1
 * off outline, Role.Switch). This wrapper only adds the haptic click and the row's TalkBack label.
 */
@Composable
@Suppress("UNUSED_PARAMETER")
private fun PulseSwitch(checked: Boolean, accent: Color, label: String, modifier: Modifier = Modifier, w: Dp = 52.dp, onChange: (Boolean) -> Unit) {
    val h = rememberHaptics()
    com.deb.pulse.ui.theme.GlassToggle(checked, { h.click(); onChange(it) }, modifier.semantics { contentDescription = label })
}

@Composable
private fun ResetRow(enabled: Boolean, onClick: () -> Unit) {
    val ty = com.deb.pulse.ui.PulseTheme.type
    Column(Modifier.fillMaxWidth().padding(top = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // v1.0: the shared button (disabled recipe: no alpha-dimmed gradient, still readable and announced as disabled).
        com.deb.pulse.ui.theme.PulseButton("Reset to default", onClick = { if (enabled) onClick() }, modifier = Modifier.testTag("reset-today"),
            kind = com.deb.pulse.ui.theme.ButtonKind.Destructive, enabled = enabled, height = 48.dp)
        Spacer(Modifier.height(8.dp))
        Text(if (enabled) "Brings back the original cards, order and sizes" else "Today is already the default layout", style = ty.small, maxLines = 2,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(horizontal = 24.dp))
    }
}

@Composable
private fun ResetConfirm(onCancel: () -> Unit, onReset: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Box(
        Modifier.fillMaxSize().background(com.deb.pulse.ui.PulseTheme.tokens.surface.scrim)
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onCancel)
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        GlassCard(Modifier.fillMaxWidth().testTag("reset-dialog").clickable(remember { MutableInteractionSource() }, indication = null) {},
            a = tk.atmos.strain, glow = 0.28f, padding = 20.dp) {
            Column {
                Text("Reset Today?", style = ty.big.copy(fontSize = 22.sp), modifier = Modifier.semantics { heading() })
                Spacer(Modifier.height(8.dp))
                Text("Cards, order, sizes and pins go back to how Pulse ships. Cards you added are removed from Today. No data is deleted.",
                    style = ty.body.copy(color = tk.textDim(0.72f)))
                Spacer(Modifier.height(18.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GlassPill("Cancel", tk.text.primary, Modifier.weight(1f).testTag("reset-cancel"), height = 44.dp, upper = false, onClick = onCancel)
                    GradientPill("Reset", tk.atmos.strain, Modifier.weight(1f).testTag("reset-confirm"), height = 44.dp, upper = false, onClick = onReset)
                }
            }
        }
    }
}
