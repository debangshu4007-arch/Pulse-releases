package com.deb.pulse.ui.fx

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import com.deb.pulse.train.Disc
import com.deb.pulse.train.Exercise
import com.deb.pulse.train.MoveSpec
import com.deb.pulse.train.Moves
import com.deb.pulse.train.Seg
import com.deb.pulse.train.Shape
import com.deb.pulse.train.V
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

val FigureLime = Color(0xFFB9FF2C)

private val specCache = ConcurrentHashMap<String, MoveSpec>()
fun Exercise.moveSpec(): MoveSpec = specCache.getOrPut(id) { Moves.specFor(id, name, equipment, primary) }

/**
 * Ref 4 style exercise animation: the lifter's limbs are thick strokes rendered through vertical scanlines (a
 * halftone shimmer drifts across them), with a lime bloom on pure black. Equipment is drawn faint; the held
 * implement shares the scanline look. [large] = detail/live-workout size (finer lines, stronger bloom).
 */
@Composable
fun ExerciseFigure(spec: MoveSpec, modifier: Modifier = Modifier, large: Boolean = false, color: Color = Color.Unspecified, phaseOffset: Float? = null) {
    val t = fxTime()
    // v1.0: theme-aware neon. Dark themes keep the figure token as is (Pulse = FigureLime); light themes tone it until
    // it reads at 4.5:1 on the page/tiles (the scanline mask removes up to ~28 % of the ink, so aim above 3:1 UI).
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val light = !tk.dark
    val color = if (color != Color.Unspecified) color else if (light) com.deb.pulse.ui.theme.ColorMath.ensureContrast(tk.metric.figure, listOf(tk.surface.page, tk.surface.tile, tk.surface.media), 4.5) else tk.metric.figure
    val bounds = remember(spec) { Moves.bounds(spec) }
    val tpl = remember(spec) { Moves.templates.getValue(spec.move) }
    val offset = phaseOffset ?: remember(spec) { ((spec.hashCode() and 0xffff) / 65535f) }
    Canvas(modifier.graphicsLayer()) {
        val phase = (t.value / tpl.period + offset) % 1f
        val (sk, shapes) = Moves.frame(spec, phase)
        val bw = bounds[2] - bounds[0]; val bh = bounds[3] - bounds[1]
        val m = if (large) 0.10f else 0.05f
        val sc = min(size.width * (1 - 2 * m) / bw, size.height * (1 - 2 * m) / bh)
        val ox = size.width / 2 - (bounds[0] + bw / 2) * sc
        val oy = size.height * (1 - m) - bounds[3] * sc
        fun p(v: V) = Offset(ox + v.x * sc, oy + v.y * sc)

        // floor + soft shadow
        if (tpl.ground) {
            val gy = oy + 0.012f * sc
            drawLine(Brush.horizontalGradient(0f to Color.Transparent, 0.5f to color.copy(alpha = 0.32f), 1f to Color.Transparent), Offset(size.width * 0.06f, gy), Offset(size.width * 0.94f, gy), max(1f, sc * 0.006f))
            val fx = (p(sk.ankleN).x + p(sk.ankleF).x) / 2
            drawOval(Brush.radialGradient(listOf(color.copy(alpha = 0.22f), Color.Transparent), center = Offset(fx, gy), radius = sc * 0.22f), topLeft = Offset(fx - sc * 0.22f, gy - sc * 0.03f), size = Size(sc * 0.44f, sc * 0.06f))
        }
        // equipment
        shapes.filter { it.dim }.forEach { drawShape(it, ::p, sc, color.copy(alpha = 0.30f)) }

        // v0.5 critic: at list size (40-64 dp) the limbs read as hairlines, so small figures get ~1.4x strokes.
        val k = if (large) 1f else 1.4f
        val wT = 0.072f * sc * k; val wTh = 0.062f * sc * k; val wSh = 0.05f * sc * k; val wU = 0.046f * sc * k; val wF = 0.04f * sc * k
        val far = listOf(
            Triple(sk.hipF, sk.kneeF, wTh), Triple(sk.kneeF, sk.ankleF, wSh), Triple(sk.ankleF, sk.toeF, wSh * 0.7f),
            Triple(sk.shF, sk.elbowF, wU), Triple(sk.elbowF, sk.wristF, wF),
        )
        val near = listOf(
            Triple(sk.hipN, sk.kneeN, wTh), Triple(sk.kneeN, sk.ankleN, wSh), Triple(sk.ankleN, sk.toeN, wSh * 0.7f),
            Triple(sk.hip, sk.neck, wT), Triple(sk.shN, sk.elbowN, wU), Triple(sk.elbowN, sk.wristN, wF),
        )
        val all = Path().apply { (far + near).forEach { (a, b, _) -> moveTo(p(a).x, p(a).y); lineTo(p(b).x, p(b).y) } }
        val headC = p(sk.head); val headR = sk.headR * sc

        // bloom
        val bloom = (if (large) 1f else 0.75f) * (if (light) 0.35f else 1f)
        glowPath(all, color, wT * 1.5f, wT * 1.3f * bloom, alpha = if (light) 0.25f else 0.55f)
        glowDot(headC, headR * 1.15f, color.copy(alpha = if (light) 0.22f else 0.5f), headR * 1.1f * bloom)

        drawIntoCanvas { c ->
            val rect = Rect(Offset.Zero, size)
            c.saveLayer(rect, Paint())
            far.forEach { (a, b, w) -> drawLine(color.copy(alpha = 0.55f), p(a), p(b), w, StrokeCap.Round) }
            near.forEach { (a, b, w) -> drawLine(color, p(a), p(b), w, StrokeCap.Round) }
            drawLine(color, p(sk.neck), headC, wU * 0.8f, StrokeCap.Round)
            drawCircle(color, headR, headC)
            shapes.filter { !it.dim }.forEach { drawShape(it, ::p, sc, color) }
            // scanline / halftone mask
            c.saveLayer(rect, Paint().apply { blendMode = BlendMode.DstIn })
            drawRect(Color.White.copy(alpha = if (light) 0.55f else if (large) 0.10f else 0.22f))
            val pitch = max(2.2f, sc * if (large) 0.016f else 0.022f)
            val lw = pitch * if (large) 0.6f else 0.74f
            var x = (t.value * pitch * 1.5f) % pitch
            val tt = t.value
            while (x < size.width) {
                val a = (if (light) 0.9f else 0.72f) + (if (light) 0.1f else 0.28f) * sin(x * 0.045f + tt * 2.2f)
                drawRect(Color.White.copy(alpha = if (large) a else (a + 0.12f).coerceAtMost(1f)), Offset(x, 0f), Size(lw, size.height))
                x += pitch
            }
            c.restore()
            c.restore()
        }
    }
}

private fun DrawScope.drawShape(s: Shape, p: (V) -> Offset, sc: Float, color: Color) {
    when (s) {
        is Seg -> drawLine(color, p(s.a), p(s.b), max(1.2f, s.w * sc), if (s.round) StrokeCap.Round else StrokeCap.Butt)
        is Disc -> if (s.ring) drawCircle(color, s.r * sc, p(s.c), style = Stroke(max(1.5f, s.r * sc * 0.42f))) else drawCircle(color, s.r * sc, p(s.c))
    }
}
