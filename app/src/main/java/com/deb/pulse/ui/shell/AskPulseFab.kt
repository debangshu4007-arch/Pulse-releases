package com.deb.pulse.ui.shell

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.ForceMotion
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.theme.PulseTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v1.1 Ask Pulse floating button (Deb, 29 Oct: "like Google Health's Ask coach", small round FAB with a cute icon).
 *
 * The button IS the character, "Pip": a little glowing pulse-drop with two eyes that blink now and then, a heartbeat
 * line for a smile and a spark that twinkles above it. Theme-tinted from the brand atmosphere; EVA Console gets a
 * chamfered instrument-plate variant (amber rim, block eyes). Entrance is a soft spring pop (scale + fade) that plays
 * even at HyperOS animator scale 0 (ForceMotion); the in-app Animations switch turns every motion off.
 */
object AskFab {
    /** Visual size and the lift above the floating dock (dock = 8 dp bottom pad + 66 dp bar). */
    val SIZE: Dp = 54.dp
    val ABOVE_DOCK: Dp = 88.dp
    val END: Dp = 18.dp
    /**
     * v1.1.1 (ui): bottom space a tab screen leaves under its last row (on top of the navigation bar inset) so nothing
     * ends under the button: lift + button + 14 dp air (was 118–120 dp, which left the last row's value under it).
     */
    val CONTENT_BOTTOM: Dp = ABOVE_DOCK + SIZE + 14.dp
    /** v1.1.1: press scale (skill: press = 0.96). */
    const val PRESS_SCALE = 0.96f

    /**
     * Shown on the four tabs only: no pushed route (detail pages, live workout, meditation player, meal camera, chat
     * itself…), no sheet / dialog over the tab, and no keyboard.
     */
    fun visible(topRoute: String?, overlay: Boolean, imeVisible: Boolean): Boolean = topRoute == null && !overlay && !imeVisible

    /** Blink schedule: closed for 120 ms every [periodMs] (with a double blink every third time). */
    fun eyeOpen(tMs: Long, periodMs: Long = 4200L): Float {
        val k = tMs % (periodMs * 3)
        val inCycle = k % periodMs
        val closed = inCycle < 120 || (k >= periodMs * 2 && inCycle in 220L until 340L)
        return if (closed) 0.12f else 1f
    }
}

/**
 * v1.1.1: the button is the Bloom mark ([BloomMark], replaces Pip). [thinking] (the coach writing today's note, or a
 * chat answer still streaming) fans the petals out and spins faster.
 */
@Composable
fun AskPulseFab(
    visible: Boolean,
    modifier: Modifier = Modifier,
    thinking: Boolean = false,
    onClick: () -> Unit,
) {
    val tk = PulseTheme.tokens
    val reduce = LocalReduceMotion.current
    val h = rememberHaptics()
    val show = remember { Animatable(if (visible && reduce) 1f else 0f) }
    LaunchedEffect(visible, reduce) {
        val t = if (visible) 1f else 0f
        if (reduce) { show.snapTo(t); return@LaunchedEffect }
        withContext(ForceMotion) {
            if (visible) { delay(180); show.animateTo(1f, spring(dampingRatio = 0.55f, stiffness = 420f)) }
            else show.animateTo(0f, tween(90))
        }
    }
    if (show.value <= 0.001f && !visible) return
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val press = remember { Animatable(1f) }
    val tapBurst = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(pressed, reduce) {
        if (reduce) {
            press.snapTo(1f)
        } else {
            withContext(ForceMotion) {
                press.animateTo(if (pressed) AskFab.PRESS_SCALE else 1f, spring(dampingRatio = 0.6f, stiffness = 700f))
            }
        }
    }
    // Single-tap opens Ask Pulse chat; Live mode lives inside the Ask Pulse screen.
    val clickMod = if (visible) Modifier.clickable(
        interactionSource = src,
        indication = null,
    ) {
        h.click()
        if (!reduce) {
            scope.launch {
                withContext(ForceMotion) {
                    tapBurst.snapTo(1f)
                    tapBurst.animateTo(0f, tween(260))
                }
            }
        }
        onClick()
    } else Modifier
    Box(
        modifier.size(AskFab.SIZE)
            .graphicsLayer {
                val s = show.value.coerceAtLeast(0f) * press.value
                scaleX = s; scaleY = s; alpha = show.value.coerceIn(0f, 1f)
                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.75f)
            }
            .then(clickMod)
            .semantics { role = Role.Button; contentDescription = "Ask Pulse" },
    ) {
        AskMascotMark(
            modifier = Modifier.size(AskFab.SIZE),
            thinking = thinking,
            live = visible,
            tapBurst = tapBurst.value,
        )
    }
}

/** v1.1 Pip (glass-lit brand orb with a face). Retired from the button in v1.1.1 (Bloom); kept for the v1.1 renders. */
fun DrawScope.drawPip(tk: PulseTokens, eye: Float, tMs: Long, lit: Boolean = false) {
    val r = size.minDimension / 2f
    val c = center
    val a = tk.brand
    // soft halo under the orb
    drawCircle(Brush.radialGradient(listOf(a.glow.copy(alpha = if (lit) 0.55f else 0.38f), Color.Transparent), c, r * 1.25f), r * 1.25f, c)
    // orb body: top-left highlight, deep bottom
    drawCircle(Brush.radialGradient(listOf(a.hi, a.mid, a.deep), Offset(c.x - r * 0.35f, c.y - r * 0.45f), r * 1.7f), r * 0.92f, c)
    // glass rim + specular
    drawCircle(Brush.verticalGradient(listOf(tk.glass.shine(0.65f), tk.glass.line(0.10f)), c.y - r, c.y + r), r * 0.92f, c, style = Stroke(1.2.dp.toPx()))
    drawOval(Color.White.copy(alpha = 0.22f), Offset(c.x - r * 0.52f, c.y - r * 0.74f), Size(r * 0.62f, r * 0.30f))
    val ink = tk.inkOn(a.mid)
    // eyes (blink = squash) with a tiny highlight
    val ew = r * 0.16f; val eh = r * 0.25f * eye
    listOf(-1f, 1f).forEach { s ->
        val ex = c.x + s * r * 0.27f; val ey = c.y - r * 0.15f
        drawRoundRect(ink, Offset(ex - ew / 2, ey - eh / 2), Size(ew, eh.coerceAtLeast(r * 0.04f)), androidx.compose.ui.geometry.CornerRadius(ew / 2))
        if (eye > 0.5f) drawCircle(Color.White.copy(alpha = 0.9f), ew * 0.22f, Offset(ex + ew * 0.18f, ey - eh * 0.22f))
    }
    // smile with a heartbeat blip in the middle
    val y = c.y + r * 0.24f
    val p = Path().apply {
        moveTo(c.x - r * 0.36f, y - r * 0.05f)
        quadraticTo(c.x - r * 0.24f, y + r * 0.12f, c.x - r * 0.11f, y + r * 0.08f)
        lineTo(c.x - r * 0.04f, y - r * 0.09f); lineTo(c.x + r * 0.05f, y + r * 0.17f); lineTo(c.x + r * 0.11f, y + r * 0.07f)
        quadraticTo(c.x + r * 0.24f, y + r * 0.12f, c.x + r * 0.36f, y - r * 0.05f)
    }
    drawPath(p, ink, style = Stroke(r * 0.08f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    // cheeks
    drawCircle(tk.hue.pink.copy(alpha = 0.45f), r * 0.09f, Offset(c.x - r * 0.50f, c.y + r * 0.10f))
    drawCircle(tk.hue.pink.copy(alpha = 0.45f), r * 0.09f, Offset(c.x + r * 0.50f, c.y + r * 0.10f))
    // spark (twinkles)
    val tw = 0.75f + 0.25f * kotlin.math.sin(tMs / 380.0).toFloat()
    drawSpark(Offset(c.x + r * 0.70f, c.y - r * 0.70f), r * 0.24f * tw, tk.text.primary.copy(alpha = 0.95f), a.glow)
}

/** EVA Console: chamfered plate, amber rim, block eyes and a segment heartbeat. */
fun DrawScope.drawPipEva(tk: PulseTokens, eye: Float, tMs: Long) {
    val w = size.width; val hgt = size.height
    val cut = w * 0.24f
    val plate = Path().apply {
        moveTo(cut, 0f); lineTo(w, 0f); lineTo(w, hgt - cut); lineTo(w - cut, hgt); lineTo(0f, hgt); lineTo(0f, cut); close()
    }
    val amber = tk.brand.glow
    drawPath(plate, tk.surface.tile)
    drawPath(plate, Brush.verticalGradient(listOf(amber.copy(alpha = 0.22f), amber.copy(alpha = 0.06f))))
    drawPath(plate, amber, style = Stroke(2.dp.toPx()))
    val c = center; val r = w / 2f
    val ink = tk.readable(amber)
    val ew = r * 0.18f; val eh = r * 0.22f * eye
    listOf(-1f, 1f).forEach { s -> drawRect(ink, Offset(c.x + s * r * 0.28f - ew / 2, c.y - r * 0.18f - eh / 2), Size(ew, eh.coerceAtLeast(r * 0.05f))) }
    val y = c.y + r * 0.28f
    val p = Path().apply {
        moveTo(c.x - r * 0.46f, y); lineTo(c.x - r * 0.14f, y); lineTo(c.x - r * 0.04f, y - r * 0.18f)
        lineTo(c.x + r * 0.08f, y + r * 0.14f); lineTo(c.x + r * 0.18f, y); lineTo(c.x + r * 0.46f, y)
    }
    drawPath(p, ink, style = Stroke(r * 0.09f, cap = StrokeCap.Square, join = StrokeJoin.Miter))
    val on = (tMs / 600) % 2 == 0L
    drawRect(if (on) ink else ink.copy(alpha = 0.35f), Offset(w - r * 0.42f, r * 0.22f), Size(r * 0.16f, r * 0.16f))
}

private fun DrawScope.drawSpark(at: Offset, s: Float, core: Color, glow: Color) {
    drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = 0.55f), Color.Transparent), at, s * 1.6f), s * 1.6f, at)
    val p = Path().apply {
        moveTo(at.x, at.y - s); quadraticTo(at.x + s * 0.18f, at.y - s * 0.18f, at.x + s, at.y)
        quadraticTo(at.x + s * 0.18f, at.y + s * 0.18f, at.x, at.y + s)
        quadraticTo(at.x - s * 0.18f, at.y + s * 0.18f, at.x - s, at.y)
        quadraticTo(at.x - s * 0.18f, at.y - s * 0.18f, at.x, at.y - s); close()
    }
    drawPath(p, core)
}
