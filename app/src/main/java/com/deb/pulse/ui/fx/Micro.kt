package com.deb.pulse.ui.fx

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.ForceMotion
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// Small monochrome micro-animations in the spirit of ref 3. All continuous ones read the shared fx clock in the
// draw phase only; one-shot ones (check, burst, sparks) run an Animatable when their trigger changes.

/** Arc spinner: rotating arc whose sweep breathes (loading, refresh, sync in progress). */
@Composable
fun ArcSpinner(modifier: Modifier = Modifier, size: Dp = 22.dp, color: Color = Color.White, stroke: Dp = 2.2.dp) {
    val t = fxTime()
    Canvas(modifier.graphicsLayer().size(size)) {
        val s = stroke.toPx(); val tt = t.value
        drawCircle(color.copy(alpha = 0.16f), style = Stroke(s), radius = this.size.minDimension / 2 - s)
        val sweep = 40f + 220f * (0.5f + 0.5f * sin(tt * 2.6f))
        rotate(tt * 300f % 360f) {
            drawArc(color, 0f, sweep, false, topLeft = Offset(s, s), size = Size(this.size.width - 2 * s, this.size.height - 2 * s), style = Stroke(s, cap = StrokeCap.Round))
        }
    }
}

/** Three bouncing dots with squash (empty states, waiting for data). */
@Composable
fun BouncingDots(modifier: Modifier = Modifier, color: Color = Color.White, dot: Dp = 7.dp) {
    val t = fxTime()
    Canvas(modifier.graphicsLayer().size(dot * 6, dot * 3.4f)) {
        val d = dot.toPx(); val tt = t.value
        repeat(3) { i ->
            val ph = ((tt * 1.6f - i * 0.16f) % 1f + 1f) % 1f
            val up = if (ph < 0.5f) sin(ph * 2 * PI.toFloat() / 2) else 0f
            val squash = if (ph > 0.92f || ph < 0.04f) 0.78f else 1f
            val cx = d + i * d * 2f
            val cy = size.height - d / 2 - up * d * 1.6f
            drawOval(color.copy(alpha = 0.55f + 0.45f * up), topLeft = Offset(cx - d / 2 / squash, cy - d / 2 * squash), size = Size(d / squash, d * squash))
        }
    }
}

/** Ball bouncing with a shadow that shrinks (ref 3 "BALL"). */
@Composable
fun BouncingBall(modifier: Modifier = Modifier, color: Color = Color.White, size: Dp = 44.dp) {
    val t = fxTime()
    Canvas(modifier.graphicsLayer().size(size)) {
        val ph = (t.value * 1.15f) % 1f
        val h = abs(sin(ph * PI.toFloat()))
        val r = this.size.minDimension * 0.09f
        val floor = this.size.height * 0.84f
        val y = floor - r - h * this.size.height * 0.55f
        val sq = if (h < 0.08f) 0.75f else 1f
        drawOval(color.copy(alpha = 0.18f + 0.25f * (1 - h)), topLeft = Offset(center.x - r * (1.6f - h), floor - r * 0.18f), size = Size(r * 2 * (1.6f - h), r * 0.36f))
        drawOval(color, topLeft = Offset(center.x - r / sq, y - r * sq + r), size = Size(2 * r / sq, 2 * r * sq))
    }
}

/** Pendulum (rest timer accent). */
@Composable
fun Pendulum(modifier: Modifier = Modifier, color: Color = Color.White, size: Dp = 34.dp) {
    val t = fxTime()
    Canvas(modifier.graphicsLayer().size(size)) {
        val a = 0.6f * sin(t.value * 3.1f)
        val pivot = Offset(center.x, this.size.height * 0.08f)
        val len = this.size.height * 0.72f
        val bob = Offset(pivot.x + sin(a) * len, pivot.y + cos(a) * len)
        drawLine(color.copy(alpha = 0.5f), Offset(center.x - 6.dp.toPx(), pivot.y), Offset(center.x + 6.dp.toPx(), pivot.y), 1.6.dp.toPx(), StrokeCap.Round)
        drawLine(color, pivot, bob, 1.4.dp.toPx(), StrokeCap.Round)
        drawCircle(color, this.size.minDimension * 0.11f, bob, style = Stroke(1.6.dp.toPx()))
    }
}

/** Hourglass whose sand follows [progress] (0 = full top); it flips with a spring when a new rest starts. */
@Composable
fun Hourglass(progress: Float, modifier: Modifier = Modifier, color: Color = Color.White, size: Dp = 30.dp) {
    val t = fxTime()
    Canvas(modifier.graphicsLayer().size(size)) {
        val w = this.size.width; val h = this.size.height
        val s = 1.7.dp.toPx()
        val p = progress.coerceIn(0f, 1f)
        val top = Path().apply { moveTo(w * 0.22f, h * 0.1f); lineTo(w * 0.78f, h * 0.1f); lineTo(w * 0.5f, h * 0.5f); close() }
        val bot = Path().apply { moveTo(w * 0.5f, h * 0.5f); lineTo(w * 0.78f, h * 0.9f); lineTo(w * 0.22f, h * 0.9f); close() }
        // sand
        val ty = h * 0.1f + (h * 0.4f) * p
        val tw = (w * 0.56f) * (1 - p)
        if (p < 1f) drawPath(Path().apply { moveTo(w * 0.5f - tw / 2, ty); lineTo(w * 0.5f + tw / 2, ty); lineTo(w * 0.5f, h * 0.5f); close() }, color.copy(alpha = 0.8f))
        val by = h * 0.9f - h * 0.4f * p * 0.6f
        drawPath(Path().apply { moveTo(w * 0.22f + (w * 0.28f) * (1 - p) * 0.0f, h * 0.9f); lineTo(w * 0.78f, h * 0.9f); lineTo(w * 0.5f, by); close() }, color.copy(alpha = 0.8f * p.coerceAtLeast(0.15f)))
        if (p in 0.01f..0.99f) {
            val drip = (t.value * 4f) % 1f
            drawCircle(color, s * 0.5f, Offset(w * 0.5f, h * 0.5f + drip * (by - h * 0.5f)))
        }
        drawPath(top, color, style = Stroke(s, join = StrokeJoin.Round)); drawPath(bot, color, style = Stroke(s, join = StrokeJoin.Round))
        drawLine(color, Offset(w * 0.14f, h * 0.1f), Offset(w * 0.86f, h * 0.1f), s * 1.3f, StrokeCap.Round)
        drawLine(color, Offset(w * 0.14f, h * 0.9f), Offset(w * 0.86f, h * 0.9f), s * 1.3f, StrokeCap.Round)
    }
}

/** Wifi-style arcs filling in turn (syncing). [active] false = static dim. */
@Composable
fun SyncBars(active: Boolean, modifier: Modifier = Modifier, color: Color = Color.White, size: Dp = 24.dp) {
    val t = fxTime()
    Canvas(modifier.graphicsLayer().size(size)) {
        val s = 2.dp.toPx()
        val c = Offset(center.x, this.size.height * 0.86f)
        val step = ((t.value * 2.4f) % 4f).toInt()
        drawCircle(color, s * 0.9f, c)
        for (i in 1..3) {
            val r = this.size.minDimension * 0.24f * i
            val on = !active || step >= i
            drawArc(color.copy(alpha = if (on) 1f else 0.22f), 225f, 90f, false, topLeft = Offset(c.x - r, c.y - r), size = Size(2 * r, 2 * r), style = Stroke(s, cap = StrokeCap.Round))
        }
    }
}

/** Breathing ring (quiet "working" indicator, ref 3 fade circles). */
@Composable
fun FadeRing(modifier: Modifier = Modifier, color: Color = Color.White, size: Dp = 22.dp) {
    val t = fxTime()
    Canvas(modifier.graphicsLayer().size(size)) {
        val k = 0.5f + 0.5f * sin(t.value * 3f)
        drawCircle(color.copy(alpha = 0.25f + 0.5f * k), radius = this.size.minDimension * (0.18f + 0.22f * k))
        drawCircle(color.copy(alpha = 0.9f - 0.5f * k), radius = this.size.minDimension * 0.46f, style = Stroke(1.6.dp.toPx()))
    }
}

/** Pulsing dot (workout in progress). */
@Composable
fun PulseDot(color: Color, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    val t = fxTime()
    Canvas(modifier.graphicsLayer().size(size * 2.2f)) {
        val ph = (t.value * 0.9f) % 1f
        drawCircle(color.copy(alpha = 0.45f * (1 - ph)), radius = size.toPx() / 2 * (1f + ph * 1.2f))
        glowDot(center, size.toPx() / 2, color.copy(alpha = 0.7f), size.toPx() * 0.6f)
        drawCircle(color, size.toPx() / 2)
    }
}

/**
 * Set tick: the check mark draws itself and a ring of dots bursts out when [done] turns true; it un-draws when
 * the set is un-ticked. Plain check when Animations are off.
 */
@Composable
fun CheckBurst(done: Boolean, modifier: Modifier = Modifier, color: Color = Color(0xFF0A1402), burst: Color = P.Lime, size: Dp = 34.dp) {
    val reduce = LocalReduceMotion.current
    val draw = remember { Animatable(if (done) 1f else 0f) }
    val boom = remember { Animatable(if (done) 1f else 0f) }
    var first by remember { mutableStateOf(true) }
    LaunchedEffect(done, reduce) {
        if (reduce || first) { draw.snapTo(if (done) 1f else 0f); boom.snapTo(1f); first = false; return@LaunchedEffect }
        withContext(ForceMotion) {
            if (done) {
                boom.snapTo(0f)
                kotlinx.coroutines.coroutineScope {
                    launch { draw.animateTo(1f, tween(320, easing = FastOutSlowInEasing)) }
                    launch { boom.animateTo(1f, tween(560, easing = LinearEasing)) }
                }
            } else draw.animateTo(0f, tween(160))
        }
    }
    val pm = remember { PathMeasure() }
    Canvas(modifier.graphicsLayer().size(size)) {
        val w = this.size.width; val h = this.size.height
        val b = boom.value
        if (b < 1f && done) {
            repeat(8) { i ->
                val a = (i / 8f) * 2 * PI.toFloat() + 0.3f
                val r = w * (0.38f + 0.5f * b)
                drawCircle(burst.copy(alpha = (1 - b)), w * 0.05f * (1 - b * 0.6f), Offset(center.x + cos(a) * r, center.y + sin(a) * r))
            }
        }
        val p = Path().apply { moveTo(w * 0.27f, h * 0.52f); lineTo(w * 0.44f, h * 0.68f); lineTo(w * 0.74f, h * 0.34f) }
        val d = draw.value
        if (d > 0f) {
            pm.setPath(p, false)
            val seg = Path(); pm.getSegment(0f, pm.length * d, seg, true)
            drawPath(seg, color, style = Stroke(w * 0.1f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        } else drawPath(p, Color.White.copy(alpha = 0.35f), style = Stroke(w * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** PR confetti: sparks fly up and fall with gravity whenever [trigger] changes (and once on first show if [onShow]). */
@Composable
fun Sparks(trigger: Any?, modifier: Modifier = Modifier, colors: List<Color> = listOf(P.Yellow, P.Orange, P.Lime, Color.White), count: Int = 22, onShow: Boolean = true) {
    val reduce = LocalReduceMotion.current
    val k = remember { Animatable(if (onShow) 0f else 1f) }
    LaunchedEffect(trigger, reduce) {
        if (reduce) { k.snapTo(1f); return@LaunchedEffect }
        k.snapTo(0f)
        withContext(ForceMotion) { k.animateTo(1f, tween(1400, easing = LinearEasing)) }
    }
    val seeds = remember(trigger) { val r = java.util.Random((trigger?.hashCode() ?: 1).toLong()); List(count) { floatArrayOf(r.nextFloat(), r.nextFloat(), r.nextFloat()) } }
    Canvas(modifier) {
        val p = k.value
        if (p >= 1f) return@Canvas
        seeds.forEachIndexed { i, s ->
            val ang = (-PI / 2 + (s[0] - 0.5) * 2.2).toFloat()
            val v = size.minDimension * (0.55f + 0.6f * s[1])
            val x = center.x + cos(ang) * v * p
            val y = center.y + sin(ang) * v * p + size.minDimension * 1.1f * p * p
            val c = colors[i % colors.size]
            val a = (1f - p).coerceIn(0f, 1f)
            if (s[2] > 0.5f) drawCircle(c.copy(alpha = a), 2.2.dp.toPx(), Offset(x, y))
            else rotate(p * 540f * (s[2] - 0.25f), Offset(x, y)) { drawRect(c.copy(alpha = a), Offset(x - 3.dp.toPx(), y - 1.dp.toPx()), Size(6.dp.toPx(), 2.dp.toPx())) }
        }
    }
}

enum class EmptyGlyph { DOTS, BALL, RING, HOURGLASS }

/** Empty state: a small glass card with a quiet micro-animation, a title and one helpful line. */
@Composable
fun EmptyState(title: String, body: String, modifier: Modifier = Modifier, a: Atmos? = null, glyph: EmptyGlyph = EmptyGlyph.DOTS, action: (@Composable () -> Unit)? = null) {
    GlassCard(modifier.fillMaxWidth(), a = a, glow = 0.35f, padding = 22.dp) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                when (glyph) {
                    EmptyGlyph.DOTS -> BouncingDots(color = a?.hi ?: Color.White)
                    EmptyGlyph.BALL -> BouncingBall(color = a?.hi ?: Color.White)
                    EmptyGlyph.RING -> FadeRing(color = a?.hi ?: Color.White, size = 30.dp)
                    EmptyGlyph.HOURGLASS -> Hourglass(0.4f, color = a?.hi ?: Color.White)
                }
            }
            Text(title, style = T.Title, textAlign = TextAlign.Center)
            Text(body, style = T.Small, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = 6.dp))
            action?.invoke()
        }
    }
}

@Suppress("unused") private fun DrawScope.unused() = Unit

/** v0.7 coach glyph: a four-point spark that slowly breathes and turns (coach card, chat, "What this means"). */
@Composable
fun CoachGlyph(color: Color = Color.White, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    val t = fxTime()
    Canvas(modifier.graphicsLayer().size(size)) {
        val tt = t.value
        val c = Offset(this.size.width / 2, this.size.height / 2)
        val r = this.size.minDimension / 2 * (0.86f + 0.14f * sin(tt * 1.7f))
        rotate(tt * 18f % 360f, c) {
            val p = Path().apply {
                moveTo(c.x, c.y - r)
                quadraticTo(c.x + r * 0.16f, c.y - r * 0.16f, c.x + r, c.y)
                quadraticTo(c.x + r * 0.16f, c.y + r * 0.16f, c.x, c.y + r)
                quadraticTo(c.x - r * 0.16f, c.y + r * 0.16f, c.x - r, c.y)
                quadraticTo(c.x - r * 0.16f, c.y - r * 0.16f, c.x, c.y - r)
                close()
            }
            glowPath(p, color, r * 0.25f, r * 0.6f, alpha = 0.5f)
            drawPath(p, color)
        }
        drawCircle(color.copy(alpha = 0.7f), r * 0.16f, Offset(c.x + r * 0.95f, c.y - r * 0.85f))
    }
}

/** v0.7 typing indicator for the chat: three dots rising in sequence. */
@Composable
fun TypingDots(color: Color = Color.White, modifier: Modifier = Modifier) {
    val t = fxTime()
    Canvas(modifier.graphicsLayer().size(34.dp, 14.dp)) {
        val d = 5.dp.toPx(); val tt = t.value
        repeat(3) { i ->
            val ph = ((tt * 1.4f - i * 0.18f) % 1f + 1f) % 1f
            val up = if (ph < 0.4f) sin(ph / 0.4f * PI.toFloat()) else 0f
            drawCircle(color.copy(alpha = 0.35f + 0.65f * up), d / 2, Offset(d + i * d * 2.2f, size.height / 2 + 3.dp.toPx() - up * 5.dp.toPx()))
        }
    }
}

/** v0.7 empty-state glyph for training: a barbell that lifts and settles, with plates, a glow and a floor shadow. */
@Composable
fun BarbellLift(color: Color = Color.White, modifier: Modifier = Modifier, width: Dp = 92.dp) {
    val t = fxTime()
    Canvas(modifier.graphicsLayer().size(width, width * 0.55f)) {
        val w = size.width; val h = size.height; val tt = t.value
        val ph = (tt * 0.55f) % 1f
        val lift = if (ph < 0.45f) sin(ph / 0.45f * PI.toFloat() / 2) else if (ph < 0.6f) 1f else cos((ph - 0.6f) / 0.4f * PI.toFloat() / 2)
        val y = h * 0.78f - lift * h * 0.42f
        val shadow = 1f - lift * 0.55f
        drawOval(color.copy(alpha = 0.18f * shadow), topLeft = Offset(w * 0.18f, h * 0.9f), size = Size(w * 0.64f * shadow, h * 0.07f))
        val bar = Path().apply { moveTo(w * 0.06f, y); lineTo(w * 0.94f, y) }
        glowPath(bar, color, 3.dp.toPx(), 6.dp.toPx(), alpha = 0.45f)
        drawLine(color, Offset(w * 0.06f, y), Offset(w * 0.94f, y), 2.4.dp.toPx(), cap = StrokeCap.Round)
        fun plate(x: Float, ph: Float, pw: Float) = drawRoundRect(color.copy(alpha = 0.92f), topLeft = Offset(x - pw / 2, y - ph / 2), size = Size(pw, ph), cornerRadius = androidx.compose.ui.geometry.CornerRadius(pw / 2))
        plate(w * 0.16f, h * 0.42f, 5.dp.toPx()); plate(w * 0.84f, h * 0.42f, 5.dp.toPx())
        plate(w * 0.22f, h * 0.30f, 4.dp.toPx()); plate(w * 0.78f, h * 0.30f, 4.dp.toPx())
        if (lift > 0.97f) { val k = (1f - (ph - 0.45f) / 0.15f).coerceIn(0f, 1f); drawCircle(color.copy(alpha = 0.35f * k), w * 0.08f * (2f - k), Offset(w * 0.5f, y)) }
    }
}
