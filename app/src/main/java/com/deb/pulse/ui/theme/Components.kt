package com.deb.pulse.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.ForceMotion
import com.deb.pulse.ui.fx.Atmos
import kotlinx.coroutines.withContext

/**
 * v1.0 shared components (design-review.md items 2, 3, 8, 14 and the StatusChip rule of 5), built only on tokens.
 * They live in ui/theme so they exist before wave B; the review's target home is ui/fx, and wave B may move or
 * re-export them there (theme-migration.md › Shared components). Every one reads `PulseTheme.tokens`, so it is
 * correct in all six themes and the custom one.
 */

// ------------------------------------------------------------------------------------------- buttons

enum class ButtonKind { Primary, Secondary, Destructive }

/** Ink for a label on a gradient: the one of [dark] / white with the best worst-case contrast across [stops]. */
fun inkOnAll(stops: List<Color>, dark: Color): Color {
    fun worst(c: Color) = stops.minOf { ColorMath.contrast(c, it) }
    return listOf(dark, Color.White, Color.Black).firstOrNull { worst(it) >= ColorMath.AA_TEXT } ?: listOf(dark, Color.White, Color.Black).maxBy { worst(it) }
}

/** The gradient a primary button draws for [a] (also the GlassToggle "on" track). Same as the member [PulseTokens.buttonStops]. */
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
fun PulseTokens.buttonStops(a: Atmos): List<Color> = this.buttonStops(a)

/** Outline for unselected controls; same as the member [PulseTokens.controlLine] (kept so existing imports compile). */
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
val PulseTokens.controlLine: Color
    get() = this.controlLine

/**
 * One button for every job (dialogs, sheets, CTAs). Sentence-case 15 sp Medium label, capsule, ≥ 48 dp touch.
 *  - Primary: the screen atmosphere's gradient [a] (default: the theme brand) with a soft top gloss.
 *  - Secondary: glass (fill + hairline), primary text.
 *  - Destructive: `status.error` tint fill + hairline, readable error text.
 * Disabled (review #14): fill 8 %, hairline, `text.tertiary` label, no gradient, glow, sheen or ripple, and never a
 * `Modifier.alpha` over a gradient.
 */
@Composable
fun PulseButton(
    text: String, onClick: () -> Unit, modifier: Modifier = Modifier, kind: ButtonKind = ButtonKind.Primary,
    a: Atmos? = null, enabled: Boolean = true, height: Dp = 48.dp,
) {
    val tk = cardTokens()
    val type = cardType()
    val shape = PulseShapes.full
    val atm = tk.active(a)
    val stops = tk.buttonStops(atm)
    val gloss = when (tk.look.button) { ButtonFinish.Glossy -> 1.6f; ButtonFinish.Flat -> 0f; else -> 1f }
    val bg: Modifier
    val label: Color
    val skin = tk.look.skin
    when {
        skin != null && (kind == ButtonKind.Primary || !enabled) -> {
            bg = Modifier.drawBehind { with(skin) { button(atm, enabled, false) } }; label = skin.buttonInk(atm, enabled) ?: tk.text.primary
        }
        skin != null && kind == ButtonKind.Secondary -> {
            bg = Modifier.drawBehind { if (!with(skin) { pill(0f, true, atm.glow) }) drawRect(tk.glass.fill(0.07f)) }; label = tk.text.primary
        }
        !enabled -> { bg = Modifier.background(tk.glass.fill(0.08f), shape).border(1.dp, tk.glass.line(0.16f), shape); label = tk.text.tertiary }
        kind == ButtonKind.Primary -> {
            bg = Modifier.background(Brush.horizontalGradient(stops), shape).drawBehind {
                if (gloss > 0f) drawRect(Brush.verticalGradient(0f to tk.glass.shine(0.22f * gloss), 0.5f to Color.Transparent))
            }
            label = inkOnAll(stops, tk.text.ink)
        }
        kind == ButtonKind.Destructive -> {
            bg = Modifier.background(tk.status.error.copy(alpha = 0.14f), shape).border(1.dp, tk.status.error.copy(alpha = 0.45f), shape)
            label = ColorMath.ensureContrast(tk.status.error, listOf(ColorMath.over(tk.status.error.copy(alpha = 0.14f), tk.surface.sheet),
                ColorMath.over(tk.status.error.copy(alpha = 0.14f), tk.surface.page)), ColorMath.AA_TEXT)
        }
        else -> { bg = Modifier.background(tk.glass.fill(0.07f), shape).border(1.dp, tk.glass.line(0.22f), shape); label = tk.text.primary }
    }
    Box(
        modifier.heightIn(min = 48.dp).widthIn(min = 64.dp)
            .semantics { role = Role.Button; if (!enabled) disabled() },
        contentAlignment = Alignment.Center,
        // a weighted / fixed-width caller's width reaches the capsule (it fills its slot); otherwise it wraps the label
        propagateMinConstraints = true,
    ) {
        Box(Modifier.requiredHeight(height.coerceAtMost(54.dp)).clip(if (skin != null) androidx.compose.ui.graphics.RectangleShape else shape).then(bg)
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
            val primarySkin = if (kind == ButtonKind.Primary) skin else null   // v1.0.1 EVA: caps bold condensed primary label
            Text(primarySkin?.controlLabel(text) ?: text, style = primarySkin?.controlStyle(type.button.copy(color = label)) ?: type.button.copy(color = label),
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

// ------------------------------------------------------------------------------------------- toggle

/**
 * The one toggle (review #8): 52×32 dp visual inside a ≥ 48 dp target, knob 26 dp on a spring. On = the theme
 * brand gradient (or [a]); off = fill 8 % + hairline. Replaces every "ON / OFF" pill and the ad-hoc switches.
 */
@Composable
fun GlassToggle(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, a: Atmos? = null) {
    val tk = cardTokens()
    val reduce = LocalReduceMotion.current
    // v1.3.2 (Settings jank): the knob follows the tap at once (optimistic [shown]) instead of waiting for the
    // DataStore round trip to hand back [checked]; a later [checked] from the store still wins.
    var shown by remember { androidx.compose.runtime.mutableStateOf(checked) }
    LaunchedEffect(checked) { shown = checked }
    val pos = remember { Animatable(if (checked) 1f else 0f) }
    LaunchedEffect(shown, reduce) {
        val target = if (shown) 1f else 0f
        if (reduce) pos.snapTo(target) else withContext(ForceMotion) { pos.animateTo(target, PulseMotion.springUi()) }
    }
    val stops = tk.buttonStops(tk.active(a))
    val haptics = com.deb.pulse.ui.components.rememberHaptics()
    Box(
        modifier.size(width = 60.dp, height = 48.dp)
            .toggleable(shown, enabled = enabled, role = Role.Switch, interactionSource = remember { MutableInteractionSource() }, indication = null,
                onValueChange = { haptics.tick(); shown = it; onCheckedChange(it) }),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 52.dp, height = 32.dp).graphicsLayer { alpha = if (enabled) 1f else 0.5f }.drawBehind {
            tk.look.skin?.run { if (toggle(pos.value, enabled, a)) return@drawBehind }
            val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
            val k = pos.value
            drawRoundRect(tk.glass.fill(0.08f), cornerRadius = r)
            if (k > 0f) drawRoundRect(Brush.horizontalGradient(stops), cornerRadius = r, alpha = k)
            // off: a ≥ 3:1 outline so the control's boundary is identifiable (light themes too); fades out as it turns on
            if (k < 1f) drawRoundRect(tk.controlLine, cornerRadius = r, alpha = 1f - k, style = androidx.compose.ui.graphics.drawscope.Stroke(1.5.dp.toPx()))
            val knob = 26.dp.toPx(); val pad = (size.height - knob) / 2
            val cx = pad + knob / 2 + (size.width - knob - pad * 2) * k
            val c = Offset(cx, size.height / 2)
            drawCircle(tk.glass.shadow.copy(alpha = 0.25f), knob / 2 + 1.dp.toPx(), c + Offset(0f, 1.dp.toPx()))
            drawCircle(Brush.verticalGradient(listOf(tk.glass.knobTop, tk.glass.knobBottom), startY = c.y - knob / 2, endY = c.y + knob / 2), knob / 2, c)
            if (k < 1f) drawCircle(tk.controlLine, knob / 2, c, alpha = 1f - k, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        })
    }
}

// ------------------------------------------------------------------------------------------- status chip

/**
 * Review #5: one chip per card at most, only for non-normal states. 20 dp tall, 8 dp padding, 11 sp Medium +0.2
 * sentence case, fill `color` α 0.14, text `readable(color)`.
 */
@Composable
fun StatusChip(text: String, color: Color, modifier: Modifier = Modifier) {
    val tk = cardTokens()
    if (tk.look.skin?.statusChip(text, color, modifier) == true) return
    val type = cardType()
    val fill = color.copy(alpha = 0.14f)
    val ink = ColorMath.ensureContrast(color, listOf(ColorMath.over(fill, tk.surface.tile), ColorMath.over(fill, tk.glass.surfaceUnder)), ColorMath.AA_TEXT)
    Box(modifier.height(20.dp).background(fill, PulseShapes.full).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, style = type.labelM.copy(fontSize = 11.sp, letterSpacing = 0.2.sp, color = ink),
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

// ------------------------------------------------------------------------------------------- status-bar scrim

/**
 * Review #2: protects the status-bar icons from scrolled content. Height = status bar + 24 dp, page colour α0.92 →
 * 0. [scrolled] (px, read in draw only) fades it in over 0–32 dp so heroes stay clean at rest; null = always on.
 * Place it once above the scrolling content (the MainActivity root over AnimatedContent, or per scroll screen).
 */
@Composable
fun StatusScrim(modifier: Modifier = Modifier, scrolled: State<Float>? = null) {
    val tk = cardTokens()
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val fadePx = with(LocalDensity.current) { 32.dp.toPx() }
    Box(modifier.fillMaxWidth().height(top + 24.dp).drawBehind {
        val k = scrolled?.let { (it.value / fadePx).coerceIn(0f, 1f) } ?: 1f
        if (k <= 0f) return@drawBehind
        val p = tk.surface.page
        drawRect(Brush.verticalGradient(0f to p.copy(alpha = 0.92f), (top.toPx() / size.height).coerceIn(0f, 1f) to p.copy(alpha = 0.80f), 1f to p.copy(alpha = 0f)), alpha = k)
    })
}

// ------------------------------------------------------------------------------------------- dialog

data class DialogAction(val text: String, val onClick: () -> Unit, val kind: ButtonKind = ButtonKind.Primary, val enabled: Boolean = true)

/**
 * Review #3: container `surface.sheet`, 1 dp hairline, 28 dp radius, 24 dp padding, title 20 sp Medium sentence
 * case, body 14/20 secondary, buttons right-aligned 8 dp apart (secondary glass, primary gradient in [a], or a
 * destructive tint), scrim from `surface.scrim` (the platform dim is turned off so it is exactly the token).
 * [content] goes between body and buttons (e.g. the Finish sheet's list of unticked sets).
 */
@Composable
fun PulseDialog(
    title: String, onDismiss: () -> Unit, confirm: DialogAction, modifier: Modifier = Modifier, body: String? = null,
    dismiss: DialogAction? = null, a: Atmos? = null, content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val tk = cardTokens()
    val type = cardType()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val view = LocalView.current
        SideEffect { (view.parent as? DialogWindowProvider)?.window?.setDimAmount(0f) }
        Box(Modifier.fillMaxSize().background(tk.surface.scrim.let { if (it.alpha < 0.5f) it.copy(alpha = 0.6f) else it })
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss), contentAlignment = Alignment.Center) {
            PulseDialogCard(title, confirm, modifier.padding(horizontal = 24.dp).clickable(remember { MutableInteractionSource() }, indication = null) {},
                body, dismiss, a, content)
        }
    }
}

/** The dialog's card on its own (PulseDialog draws it over the scrim; renders and previews draw it inline). */
@Composable
fun PulseDialogCard(
    title: String, confirm: DialogAction, modifier: Modifier = Modifier, body: String? = null, dismiss: DialogAction? = null,
    a: Atmos? = null, content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val tk = cardTokens()
    val type = cardType()
    Column(
        modifier.widthIn(max = 420.dp).fillMaxWidth()
            .clip(PulseShapes.xl).background(tk.surface.sheet).border(1.dp, tk.glass.hairline, PulseShapes.xl)
            .padding(24.dp).semantics { paneTitle = title },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(title, style = type.headline)
        body?.let { Text(it, style = type.body.copy(color = tk.text.secondary)) }
        content?.invoke(this)
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            dismiss?.let { d -> PulseButton(d.text, d.onClick, kind = d.kind.takeIf { it != ButtonKind.Primary } ?: ButtonKind.Secondary, enabled = d.enabled, height = 44.dp) }
            PulseButton(confirm.text, confirm.onClick, kind = confirm.kind, a = a, enabled = confirm.enabled, height = 44.dp)
        }
    }
}

// ------------------------------------------------------------------------------------------- menu

data class MenuItem(val text: String, val onClick: () -> Unit, val destructive: Boolean = false, val icon: (@Composable (Color) -> Unit)? = null)

/**
 * Review #3: radius 16, `surface.raised` + hairline, 48 dp items, 16 dp horizontal padding, 14 sp, optional 20 dp
 * leading glyph (drawn in the given colour); destructive items (status.error) go last, after a divider.
 * v1.0 wave B: no stock Material `DropdownMenu` underneath any more — a focusable [Popup] placed below its anchor
 * (flipped above when there is no room, clamped to the window), fading / scaling in from the top over 150 ms.
 */
@Composable
fun PulseMenu(expanded: Boolean, onDismiss: () -> Unit, items: List<MenuItem>, modifier: Modifier = Modifier, offset: DpOffset = DpOffset(0.dp, 4.dp)) {
    val tk = cardTokens()
    val type = cardType()
    val reduce = LocalReduceMotion.current
    val state = remember { androidx.compose.animation.core.MutableTransitionState(false) }
    state.targetState = expanded
    if (!state.currentState && !state.targetState) return
    val (normal, destructive) = items.partition { !it.destructive }
    val density = LocalDensity.current
    val off = with(density) { androidx.compose.ui.unit.IntOffset(offset.x.roundToPx(), offset.y.roundToPx()) }
    val margin = with(density) { 8.dp.roundToPx() }
    androidx.compose.ui.window.Popup(
        popupPositionProvider = remember(off, margin) { MenuPosition(off, margin) },
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.PopupProperties(focusable = true),
    ) {
        androidx.compose.animation.AnimatedVisibility(
            visibleState = state,
            enter = if (reduce) androidx.compose.animation.EnterTransition.None else androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(120)) +
                androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(150), initialScale = 0.92f, transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)),
            exit = if (reduce) androidx.compose.animation.ExitTransition.None else androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(90)),
        ) {
            Column(
                modifier.widthIn(min = 180.dp, max = 280.dp).padding(bottom = 8.dp)
                    .clip(PulseShapes.m).background(tk.surface.raised).border(1.dp, tk.glass.hairline, PulseShapes.m)
                    .padding(vertical = 4.dp).semantics { paneTitle = "Menu" },
            ) {
                @Composable fun item(m: MenuItem) {
                    val c = if (m.destructive) tk.readable(tk.status.error) else tk.text.primary
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable(role = Role.Button) { onDismiss(); m.onClick() }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        m.icon?.let { ic -> Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { ic(c) } }
                        Text(m.text, style = type.labelL.copy(color = c), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                }
                normal.forEach { item(it) }
                if (destructive.isNotEmpty()) {
                    if (normal.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = 4.dp), thickness = 1.dp, color = tk.glass.hairline)
                    destructive.forEach { item(it) }
                }
            }
        }
    }
}

/** Below the anchor (start-aligned), flipped above when it would leave the window, clamped [margin] from its edges. */
private class MenuPosition(private val off: androidx.compose.ui.unit.IntOffset, private val margin: Int) : androidx.compose.ui.window.PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: androidx.compose.ui.unit.IntRect, windowSize: androidx.compose.ui.unit.IntSize,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection, popupContentSize: androidx.compose.ui.unit.IntSize,
    ): androidx.compose.ui.unit.IntOffset {
        val maxX = (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin)
        val x = (anchorBounds.left + off.x).coerceIn(margin, maxX)
        var y = anchorBounds.bottom + off.y
        if (y + popupContentSize.height > windowSize.height - margin) y = (anchorBounds.top - off.y - popupContentSize.height).coerceAtLeast(margin)
        return androidx.compose.ui.unit.IntOffset(x, y)
    }
}
