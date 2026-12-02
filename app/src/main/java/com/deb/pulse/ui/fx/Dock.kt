package com.deb.pulse.ui.fx

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.ForceMotion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DockIcon { TODAY, TRAIN, HISTORY, SETTINGS }

data class DockItem(val label: String, val icon: DockIcon, val a: Atmos, val dot: Boolean = false)

/**
 * Floating glass dock (ref 2). The active item sits on a gradient blob that slides to the new item with a liquid
 * stretch: the leading edge springs faster than the trailing one, so the blob elongates in flight and settles back.
 * Icons scale and tint with a spring; a faint sheen crosses the blob.
 */
@Composable
fun GlassDock(items: List<DockItem>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val reduce = LocalReduceMotion.current
    val t = fxTime()
    // v1.0: every colour from tk.dock (light themes get a white dock with dark icons); labels type.dock 11 sp Medium
    val tk = com.deb.pulse.ui.theme.cardTokens()
    val type = com.deb.pulse.ui.PulseTheme.type
    val dk = tk.dock
    BoxWithConstraints(modifier.fillMaxWidth().height(66.dp)) {
        val density = LocalDensity.current
        val pad = with(density) { 6.dp.toPx() }
        val slot = (with(density) { maxWidth.toPx() } - 2 * pad) / items.size
        val left = remember { Animatable(pad + selected * slot) }
        val right = remember { Animatable(pad + (selected + 1) * slot) }
        var last by remember { mutableIntStateOf(selected) }
        LaunchedEffect(selected, slot, reduce) {
            val l = pad + selected * slot; val r = l + slot
            if (reduce) { left.snapTo(l); right.snapTo(r); last = selected; return@LaunchedEffect }
            val forward = selected >= last
            last = selected
            withContext(ForceMotion) {
                coroutineScope {
                    launch { left.animateTo(l, spring(dampingRatio = 0.72f, stiffness = if (forward) 160f else 520f)) }
                    launch { right.animateTo(r, spring(dampingRatio = 0.72f, stiffness = if (forward) 520f else 160f)) }
                }
            }
        }
        val active = tk.look.tab ?: tk.active(items[selected].a)
        // dock body
        Box(Modifier.fillMaxWidth().fillMaxHeight().graphicsLayer().drawBehind {
            tk.look.skin?.run { if (dock(androidx.compose.ui.geometry.Rect(left.value + 2.dp.toPx(), 0f, right.value - 2.dp.toPx(), size.height), active)) return@drawBehind }
            val r = CornerRadius(size.height / 2)
            val body = Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, r)) }
            glowPath(body, dk.shadow.copy(alpha = 1f), size.height * 0.4f, size.height * 0.5f, alpha = dk.shadow.alpha)
            clipPath(body) {
                drawRect(dk.fill) // v0.5 critic: 90% let list text read through the dock (Pulse 0xF20C0C0F)
                drawRect(Brush.verticalGradient(0f to dk.sheenTop, 1f to dk.sheenBottom))
                // gradient blob
                val bl = left.value + 2.dp.toPx(); val br = right.value - 2.dp.toPx()
                val stretch = ((br - bl) / slot - 1f).coerceIn(0f, 1f)
                val inset = pad + stretch * 3.dp.toPx()
                val blob = Path().apply { addRoundRect(RoundRect(bl, inset, br, size.height - inset, CornerRadius((size.height - 2 * inset) / 2))) }
                glowPath(blob, active.glow, 10.dp.toPx(), 14.dp.toPx(), alpha = 0.45f * tk.glass.glowGain)
                clipPath(blob) {
                    drawRect(Brush.verticalGradient(listOf(active.mid.copy(alpha = 0.55f), active.deep.copy(alpha = 0.9f)), startY = 0f, endY = size.height))
                    drawRect(Brush.radialGradient(0f to active.hi.copy(alpha = 0.75f), 1f to Color.Transparent,
                        center = Offset((bl + br) / 2, size.height * 1.05f), radius = (br - bl) * 0.75f))
                    drawRect(Brush.verticalGradient(0f to tk.glass.shine(0.22f), 0.45f to Color.Transparent))
                    sheen(t.value, 5.5f, 0.16f * tk.glass.shineGain)
                }
                drawPath(blob, Brush.verticalGradient(0f to tk.glass.shine(0.45f), 1f to active.hi.copy(alpha = 0.25f)), style = Stroke(1.dp.toPx()))
            }
            drawPath(body, Brush.verticalGradient(0f to dk.borderTop, 1f to dk.borderBottom), style = Stroke(1.dp.toPx()))
        })
        Row(Modifier.fillMaxWidth().fillMaxHeight().padding(horizontal = 6.dp)) {
            items.forEachIndexed { i, it ->
                val on = i == selected
                val k = com.deb.pulse.ui.train.forced(if (on) 1f else 0f, stiffness = 420f, damping = 0.55f)
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(Capsule)
                        .semantics { role = androidx.compose.ui.semantics.Role.Tab; this.selected = on }
                        .clickable(remember { MutableInteractionSource() }, indication = null) { onSelect(i) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
                ) {
                    Box {
                        Canvas(Modifier.size(24.dp).graphicsLayer { val s = 0.92f + 0.16f * k; scaleX = s; scaleY = s; translationY = -1.5f * k * density.density }) {
                            drawDockIcon(it.icon, lerp(dk.iconIdle, dk.iconActive, k), t.value, k, hole = lerp(dk.fill.copy(alpha = 1f), active.mid, k))
                        }
                        if (it.dot) PulseDot(dk.badge, Modifier.align(Alignment.TopEnd).padding(start = 0.dp).graphicsLayer { translationX = 9f * density.density; translationY = -7f * density.density }, size = 6.dp)
                    }
                    // v1.0 #6: sentence case 11 sp Medium (was 9 sp tracked caps)
                    val sk = tk.look.skin   // v1.0.1 EVA: caps bold condensed tab labels
                    Text(sk?.controlLabel(it.label) ?: it.label, style = type.dock.copy(color = lerp(dk.iconIdle, dk.iconActive, k)).let { s -> sk?.controlStyle(s) ?: s }, maxLines = 1, softWrap = false,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                }
            }
        }
    }
}

/** Hand-drawn dock icons (1.8dp strokes, round caps). [k] = active amount, adds a tiny flourish. */
fun DrawScope.drawDockIcon(icon: DockIcon, c: Color, t: Float, k: Float, hole: Color = Color.Black) {
    val w = size.width; val h = size.height
    val s = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    when (icon) {
        DockIcon.TODAY -> {
            // ring + heartbeat line
            drawCircle(c, w * 0.42f, style = s)
            val beat = Path().apply {
                moveTo(w * 0.16f, h * 0.55f); lineTo(w * 0.36f, h * 0.55f); lineTo(w * 0.45f, h * 0.30f)
                lineTo(w * 0.56f, h * 0.74f); lineTo(w * 0.64f, h * 0.50f); lineTo(w * 0.84f, h * 0.50f)
            }
            drawPath(beat, c, style = s)
        }
        DockIcon.TRAIN -> {
            val wob = if (k > 0.5f) kotlin.math.sin(t * 4f) * 1.2f * k else 0f
            drawLine(c, Offset(w * 0.28f, h * 0.5f), Offset(w * 0.72f, h * 0.5f), 1.8.dp.toPx(), StrokeCap.Round)
            listOf(0.18f, 0.82f).forEach { x ->
                drawRoundRect(c, Offset(w * x - w * 0.07f, h * 0.27f + wob), Size(w * 0.14f, h * 0.46f), CornerRadius(w * 0.05f), style = s)
            }
            listOf(0.05f, 0.95f).forEach { x -> drawLine(c, Offset(w * x, h * 0.38f), Offset(w * x, h * 0.62f), 1.8.dp.toPx(), StrokeCap.Round) }
        }
        DockIcon.HISTORY -> {
            drawRoundRect(c, Offset(w * 0.12f, h * 0.2f), Size(w * 0.76f, h * 0.68f), CornerRadius(w * 0.14f), style = s)
            drawLine(c, Offset(w * 0.12f, h * 0.4f), Offset(w * 0.88f, h * 0.4f), 1.8.dp.toPx())
            drawLine(c, Offset(w * 0.34f, h * 0.1f), Offset(w * 0.34f, h * 0.26f), 1.8.dp.toPx(), StrokeCap.Round)
            drawLine(c, Offset(w * 0.66f, h * 0.1f), Offset(w * 0.66f, h * 0.26f), 1.8.dp.toPx(), StrokeCap.Round)
            drawCircle(c, w * 0.06f, Offset(w * 0.5f, h * 0.62f))
        }
        DockIcon.SETTINGS -> {
            val ys = listOf(0.28f, 0.5f, 0.72f)
            val xs = listOf(0.34f, 0.66f, 0.44f)
            ys.forEachIndexed { i, y ->
                drawLine(c, Offset(w * 0.12f, h * y), Offset(w * 0.88f, h * y), 1.8.dp.toPx(), StrokeCap.Round)
                val x = xs[i] + if (k > 0.5f) kotlin.math.sin(t * 1.7f + i) * 0.05f * k else 0f
                drawCircle(hole, w * 0.1f, Offset(w * x, h * y))
                drawCircle(c, w * 0.1f, Offset(w * x, h * y), style = s)
            }
        }
    }
}
