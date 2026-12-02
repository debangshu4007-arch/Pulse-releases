package com.deb.pulse.ui.onboard

import android.graphics.BlurMaskFilter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * v1.3.4 glass PULSE wordmark (Deb's Figma "Pulse logo glass", work/onboard-v2/pulse-logo-glass.svg, 407 × 126).
 * Rebuilt natively from the Figma values instead of the SVG filter (browsers render that filter with a white halo,
 * glass-reference.webp bottom; the true look is the top one):
 *  - fill: white 20 % + a top→bottom white 90 % → 45 % gradient at 0.9 opacity, so the purple shows through;
 *  - edge: a 2 px stroke with a diagonal white 80 % → 0 % gradient at 50 %, masked to the shape (inner stroke);
 *  - inner shadow: white 70 %, y 2, blur σ 3 (the bright top inner edge);
 *  - drop shadow: deep violet rgba(13,6,40,0.25), y 8, blur σ 12, only outside the letters (no white glow).
 * All Figma px are in the export's units; the letters span x 24…383 / y 16…94 there, which is the 1498 × 326 viewport
 * of [LogoPaths] (same shape), so [GlassSpec.K] converts. Blur = BlurMaskFilter on the native paint (hardware
 * accelerated on every supported API, 28+), so no RenderEffect / API 31 split is needed.
 */
object GlassSpec {
    /** Viewport units per Figma px. */
    const val K = LogoPaths.VIEW_W / 359f
    const val BASE_A = 0.20f
    const val FILL_A = 0.90f
    const val GRAD_TOP_A = 0.90f
    const val GRAD_BOT_A = 0.45f
    /** The fill gradient runs y −130.5 → 224 in the export (much taller than the letters, so it is gentle on them). */
    const val GRAD_Y0 = (-130.5f - 16f) * K
    const val GRAD_Y1 = (224f - 16f) * K
    /** Centre-aligned 2 px stroke clipped to the shape = 1 px inside edge. */
    const val EDGE_W = 2f * K
    const val EDGE_A = 0.5f
    const val EDGE_TOP_A = 0.8f
    const val EDGE_X0 = (-56f - 24f) * K
    const val EDGE_Y0 = 0f
    const val EDGE_X1 = (383f - 24f) * K
    const val EDGE_Y1 = (92.8833f - 16f) * K
    const val INNER_A = 0.70f
    const val INNER_DY = 2f * K
    const val INNER_SIGMA = 3f * K
    val Drop = Color(red = 13, green = 6, blue = 40)
    const val DROP_A = 0.25f
    const val DROP_DY = 8f * K
    const val DROP_SIGMA = 12f * K

    /** Skia blur radius for a gaussian σ (inverse of SkBlurMask::ConvertRadiusToSigma). */
    fun radiusFor(sigmaPx: Float): Float = ((sigmaPx - 0.5f) / 0.57735f).coerceAtLeast(0.5f)
}

/**
 * Deb's "breathe" fill: the glass tint eases between a near-white lavender and soft violet / periwinkle on one sine
 * loop ([PERIOD] s). Pure + periodic + bounded (unit-tested); read inside draw lambdas only.
 */
object GlassBreath {
    const val PERIOD = 7f
    val Lavender = Color(0xFFF4F0FF)
    val Violet = Color(0xFFD7C8FF)
    val Periwinkle = Color(0xFFC8CFFF)
    /** How far the tint leaves the lavender at the top of the breath (subtle: never a flat purple). */
    const val DEPTH = 1f

    /** 0 … 1 … 0 over one period (sine ease). */
    fun depth(t: Float): Float = 0.5f - 0.5f * cos(2f * PI.toFloat() * t / PERIOD)
    /** 0 = violet … 1 = periwinkle, a quarter period out of step so the hue drifts as it breathes. */
    fun hue(t: Float): Float = 0.5f - 0.5f * sin(2f * PI.toFloat() * t / PERIOD)

    fun tint(t: Float): Color = lerp(Lavender, lerp(Violet, Periwinkle, hue(t)), depth(t) * DEPTH)
}

/**
 * Draws the glass letters. Callers place each letter ([set]: top-left of its 1498 × 326 viewport box in px, the
 * viewport → px scale and an alpha), then [draw] paints all drop shadows first (outside every letter, like Figma's
 * group shadow) and the glass bodies on top. Paths and blur filters are cached per scale.
 */
class GlassRenderer(private val shapes: LogoShapes) {
    private val n = shapes.letters.size
    private val xs = FloatArray(n); private val ys = FloatArray(n); private val ss = FloatArray(n); private val al = FloatArray(n)
    private val scaled = Array(n) { Path() }
    private val inverse = Array(n) { Path() }
    private val cachedS = FloatArray(n) { -1f }
    private val dropPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val innerPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private var blurS = -1f

    fun set(i: Int, x: Float, y: Float, s: Float, alpha: Float) { xs[i] = x; ys[i] = y; ss[i] = s; al[i] = alpha.coerceIn(0f, 1f) }
    fun hide(i: Int) { al[i] = 0f }

    private fun ensure(i: Int) {
        val s = ss[i]
        if (abs(cachedS[i] - s) < 1e-5f) return
        cachedS[i] = s
        val src = shapes.letters[i]
        val p = scaled[i]
        p.reset(); p.addPath(src); p.transform(Matrix().apply { scale(s, s) }); p.fillType = src.fillType
        val pad = 200f * s
        val r = Path().apply { addRect(Rect(-pad, -pad, LogoPaths.VIEW_W * s + pad, LogoPaths.VIEW_H * s + pad)) }
        inverse[i].reset(); inverse[i].op(r, p, PathOperation.Difference)
    }

    private fun ensureBlur(s: Float) {
        if (abs(blurS - s) < 1e-4f) return
        blurS = s
        dropPaint.maskFilter = BlurMaskFilter(GlassSpec.radiusFor(GlassSpec.DROP_SIGMA * s), BlurMaskFilter.Blur.NORMAL)
        innerPaint.maskFilter = BlurMaskFilter(GlassSpec.radiusFor(GlassSpec.INNER_SIGMA * s), BlurMaskFilter.Blur.NORMAL)
    }

    /** [tint] = the breathing fill colour (white = the plain Figma glass). */
    fun draw(scope: DrawScope, tint: Color) = with(scope) {
        var sMax = 0f
        for (i in 0 until n) if (al[i] > 0.002f) { ensure(i); if (ss[i] > sMax) sMax = ss[i] }
        if (sMax <= 0f) return@with
        ensureBlur(sMax)
        // 1 · drop shadows, never under any glass body
        clipOutLetters(0) {
            for (i in 0 until n) {
                if (al[i] <= 0.002f) continue
                dropPaint.color = GlassSpec.Drop.copy(alpha = GlassSpec.DROP_A * al[i]).toArgb()
                drawIntoCanvas { c ->
                    c.save(); c.translate(xs[i], ys[i] + GlassSpec.DROP_DY * ss[i])
                    c.nativeCanvas.drawPath(scaled[i].asAndroidPath(), dropPaint)
                    c.restore()
                }
            }
        }
        // 2 · bodies
        for (i in 0 until n) {
            val a = al[i]
            if (a <= 0.002f) continue
            val s = ss[i]; val p = scaled[i]
            translate(xs[i], ys[i]) {
                drawPath(p, Color.White.copy(alpha = GlassSpec.BASE_A * a))
                drawPath(p, Brush.verticalGradient(0f to tint.copy(alpha = GlassSpec.GRAD_TOP_A), 1f to tint.copy(alpha = GlassSpec.GRAD_BOT_A),
                    startY = GlassSpec.GRAD_Y0 * s, endY = GlassSpec.GRAD_Y1 * s), alpha = GlassSpec.FILL_A * a)
                clipPath(p) {
                    innerPaint.color = Color.White.copy(alpha = GlassSpec.INNER_A * a).toArgb()
                    drawIntoCanvas { c ->
                        c.save(); c.translate(0f, GlassSpec.INNER_DY * s)
                        c.nativeCanvas.drawPath(inverse[i].asAndroidPath(), innerPaint)
                        c.restore()
                    }
                    drawPath(p, Brush.linearGradient(0f to Color.White.copy(alpha = GlassSpec.EDGE_TOP_A), 1f to Color.White.copy(alpha = 0f),
                        start = Offset(GlassSpec.EDGE_X0 * s, GlassSpec.EDGE_Y0 * s), end = Offset(GlassSpec.EDGE_X1 * s, GlassSpec.EDGE_Y1 * s)),
                        alpha = GlassSpec.EDGE_A * a, style = Stroke(GlassSpec.EDGE_W * s))
                }
            }
        }
    }

    /** Clips out every visible letter (nested difference clips), then runs [block]. */
    private fun DrawScope.clipOutLetters(from: Int, block: DrawScope.() -> Unit) {
        var i = from
        while (i < n && al[i] <= 0.002f) i++
        if (i >= n) { block(); return }
        translate(xs[i], ys[i]) {
            clipPath(scaled[i], ClipOp.Difference) { translate(-xs[i], -ys[i]) { clipOutLetters(i + 1, block) } }
        }
    }
}

/**
 * Reusable glass wordmark ([breathe] = Deb's breathing tint on the shared fx clock; off = the plain white glass).
 * The box keeps the wordmark's 1498 : 326 ratio; shadows draw outside it.
 */
@Composable
fun GlassWordmark(modifier: Modifier = Modifier, breathe: Boolean = true) {
    val shapes = rememberLogoShapes()
    val r = remember(shapes) { GlassRenderer(shapes) }
    val t = com.deb.pulse.ui.fx.fxTime()
    Canvas(modifier.aspectRatio(LogoPaths.VIEW_W / LogoPaths.VIEW_H)) {
        val s = size.width / LogoPaths.VIEW_W
        for (i in 0 until shapes.letters.size) r.set(i, 0f, 0f, s, 1f)
        r.draw(this, if (breathe) GlassBreath.tint(t.value) else Color.White)
    }
}
