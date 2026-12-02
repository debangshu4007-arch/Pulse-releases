package com.deb.pulse.ui.shell

import android.graphics.BlurMaskFilter
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.ForceMotion
import com.deb.pulse.ui.theme.PulseTokens
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * v1.1.1 "Bloom", the Ask Pulse mark (replaces Pip; Deb 30 Oct: "this icon looks a little bit cheesy", reference
 * roadmap/v1.1.1/refs/ai-button-ref.webp). A pinwheel of seven overlapping oval petals in three materials:
 * - SOLID: flat colour (the reference's yellow / green / red petals);
 * - GLASS: translucent gradient body, a refracted tint inside and a rainbow rim with a white specular arc;
 * - SOFT: motion-blurred (blur mask + two trailing copies against the spin), colour fading into its neighbour's.
 * Fine film grain over the petals on API 33+ (AGSL); none below. Every colour comes from the active theme's tokens
 * ([colors]); EVA Console draws chamfered petals in amber / red / mint / teal. Idle: one slow turn every
 * [IDLE_PERIOD_S]; thinking: faster spin and the petals fan out ([spread]). Pulse's Animations switch and
 * FxClock.enabled (JVM tests) stop the loop on a still frame.
 */
object Bloom {
    enum class Kind { SOLID, GLASS, SOFT }

    const val PETALS = 7
    /** Draw order (last = on top), the reference's rhythm: solid, glass, soft, glass, solid, soft, solid. */
    val kinds = listOf(Kind.SOLID, Kind.GLASS, Kind.SOFT, Kind.GLASS, Kind.SOLID, Kind.SOFT, Kind.SOLID)
    /** Pinwheel: each petal's long axis is turned this far from its radius. */
    const val TILT_DEG = 34f
    const val IDLE_PERIOD_S = 16f
    const val THINK_PERIOD_S = 2.2f
    /** Still frame (Animations off, tests): a pleasant angle, top petal at about 4 o'clock like the reference. */
    const val REST_RAD = 0.35f

    /** Spin speed (rad/s, clockwise) for a fan-out [spread] 0 (idle) … 1 (thinking). */
    fun omega(spread: Float): Float {
        val s = spread.coerceIn(0f, 1f)
        val idle = (2 * PI / IDLE_PERIOD_S).toFloat(); val think = (2 * PI / THINK_PERIOD_S).toFloat()
        return idle + (think - idle) * s
    }

    /** Petal centre distance from the middle, in units of the bloom radius. */
    fun petalDistance(spread: Float): Float = 0.34f * (1f + 0.26f * spread.coerceIn(0f, 1f))

    /** Semi-axes (long, short) of a petal, in units of the bloom radius (tip at distance + long ≈ 0.94 at rest). */
    const val SEMI_LONG = 0.60f
    const val SEMI_SHORT = 0.31f

    /**
     * The seven petal colours of a theme, in [kinds] order. Each hue is pulled ~20 % toward the theme's brand glow so
     * the set reads as that theme (Barbie pinks, Citrus leaf, Aero sky…); the top petal is the brand glow itself.
     */
    fun colors(tk: PulseTokens): List<Color> {
        val h = tk.hue
        if (com.deb.pulse.ui.theme.eva.EvaConsole.isEva(tk)) {
            val amber = tk.brand.glow
            return listOf(amber, h.teal, h.red, h.green, tk.brand.hi, h.orange, h.red)
        }
        val b = tk.brand.glow
        fun t(c: Color) = lerp(c, b, 0.2f)
        return listOf(t(h.yellow), t(h.purple), t(h.blue), t(h.cyan), t(h.pink), t(h.orange), b)
    }
}

/**
 * The Bloom mark, animated. [thinking] fans the petals out and spins faster; [live] = false draws a still frame.
 */
@Composable
fun BloomMark(modifier: Modifier, thinking: Boolean = false, live: Boolean = true) {
    val tk = PulseTheme.tokens
    val reduce = LocalReduceMotion.current
    val angle = remember { mutableFloatStateOf(Bloom.REST_RAD) }
    val spread = remember { Animatable(if (thinking) 1f else 0f) }
    LaunchedEffect(thinking, reduce) {
        val target = if (thinking) 1f else 0f
        if (reduce) spread.snapTo(target)
        else withContext(ForceMotion) { spread.animateTo(target, spring(dampingRatio = 0.72f, stiffness = 140f)) }
    }
    LaunchedEffect(reduce, live) {
        // FxClock.enabled: JVM tests switch endless frame loops off (Robolectric's looper must go idle; LaunchTest 1.1.0)
        if (reduce || !live || !com.deb.pulse.ui.fx.FxClock.enabled) return@LaunchedEffect
        withContext(ForceMotion) {
            var last = -1L
            while (isActive) androidx.compose.runtime.withFrameNanos { n ->
                if (last > 0) {
                    val dt = ((n - last) / 1e9f).coerceAtMost(0.1f)
                    angle.floatValue = (angle.floatValue + dt * Bloom.omega(spread.value)) % (2 * PI).toFloat()
                }
                last = n
            }
        }
    }
    val grain = remember { BloomGrain() }
    Canvas(modifier) { drawBloom(tk, angle.floatValue, spread.value, grain) }
}

/** API 33+ film grain (one AGSL shader per mark); null below 33, when shaders are off, or if it fails to build. */
class BloomGrain {
    private var shader: Any? = null
    private var failed = false
    internal fun brush(w: Float, h: Float, amount: Float): Brush? {
        if (failed || Build.VERSION.SDK_INT < 33 || !com.deb.pulse.ui.fx.shadersOn()) return null
        return runCatching {
            val s = (shader ?: android.graphics.RuntimeShader(GRAIN_AGSL).also { shader = it }) as android.graphics.RuntimeShader
            s.setFloatUniform("res", w, h)
            s.setFloatUniform("amt", amount)
            ShaderBrush(s)
        }.onFailure { failed = true }.getOrNull()
    }

    private companion object {
        // Hash noise per pixel, signed around zero: light grains add white, dark grains add black (premultiplied).
        const val GRAIN_AGSL = """
            uniform float2 res;
            uniform float amt;
            half4 main(float2 p) {
                float n = fract(sin(dot(floor(p), float2(12.9898, 78.233))) * 43758.5453);
                float v = (n - 0.5) * amt;
                float a = abs(v);
                half3 c = v > 0.0 ? half3(1.0) : half3(0.0);
                return half4(c * a, a);
            }
        """
    }
}

/** Draws the Bloom at the canvas centre, filling ~92 % of the smaller side. Also used by renders at any size. */
fun DrawScope.drawBloom(tk: PulseTokens, angle: Float, spread: Float, grain: BloomGrain? = null) {
    val c = center
    val r = size.minDimension / 2f * 0.92f
    val eva = com.deb.pulse.ui.theme.eva.EvaConsole.isEva(tk)
    val cols = Bloom.colors(tk)
    val dist = Bloom.petalDistance(spread) * r
    val la = Bloom.SEMI_LONG * r; val sb = Bloom.SEMI_SHORT * r
    val shape = petalShape(la, sb, eva)
    val step = (2 * PI / Bloom.PETALS).toFloat()
    // soft contact shadow so the mark separates from cards and heroes (light themes: ink tint, dark: black)
    val shadow = if (tk.dark) Color.Black.copy(alpha = 0.42f) else tk.text.primary.copy(alpha = 0.14f)
    drawCircle(Brush.radialGradient(0f to shadow, 0.62f to shadow.copy(alpha = shadow.alpha * 0.45f), 1f to Color.Transparent,
        center = c + Offset(0f, r * 0.06f), radius = r * 1.08f), r * 1.08f, c + Offset(0f, r * 0.06f))
    fun pc(i: Int): Pair<Offset, Float> {
        val th = angle + i * step
        return Offset(c.x + dist * cos(th), c.y + dist * sin(th)) to (th * 180f / PI.toFloat() + Bloom.TILT_DEG)
    }
    Bloom.kinds.forEachIndexed { i, kind ->
        val (p, deg) = pc(i)
        val col = cols[i]
        val next = cols[(i + 1) % cols.size]
        when (kind) {
            Bloom.Kind.SOLID -> withTransform({ translate(p.x, p.y); rotate(deg, Offset.Zero) }) { drawPath(shape, col) }
            Bloom.Kind.SOFT -> softPetal(c, p, deg, la, sb, col, next, eva, r)
            Bloom.Kind.GLASS -> withTransform({ translate(p.x, p.y); rotate(deg, Offset.Zero) }) { glassPetal(shape, la, sb, col, next, eva, tk) }
        }
    }
    // film grain over the petals only (API 33+)
    grain?.brush(size.width, size.height, if (tk.dark) 0.16f else 0.12f)?.let { g ->
        val union = Path()
        repeat(Bloom.PETALS) { i ->
            val (p, deg) = pc(i)
            val m = android.graphics.Matrix().apply { postRotate(deg); postTranslate(p.x, p.y) }
            val ap = android.graphics.Path(); ap.addPath(petalNative(la, sb, eva), m)
            union.addPath(ap.asComposePath())
        }
        clipPath(union) { drawRect(g) }
    }
}

/** A petal centred on (0, 0), long axis along x: an oval, or for EVA a chamfered capsule. */
private fun petalNative(a: Float, b: Float, eva: Boolean): android.graphics.Path = android.graphics.Path().apply {
    if (!eva) { addOval(android.graphics.RectF(-a, -b, a, b), android.graphics.Path.Direction.CW); return@apply }
    val k = 0.5f
    moveTo(-a, -b * k); lineTo(-a * 0.62f, -b); lineTo(a * 0.62f, -b); lineTo(a, -b * k)
    lineTo(a, b * k); lineTo(a * 0.62f, b); lineTo(-a * 0.62f, b); lineTo(-a, b * k); close()
}

private fun petalShape(a: Float, b: Float, eva: Boolean): Path = petalNative(a, b, eva).asComposePath()

/** Glass: translucent body (tint → clear → next tint across the short axis), a refracted inner tint, rainbow rim, specular arc. */
private fun DrawScope.glassPetal(shape: Path, a: Float, b: Float, tint: Color, next: Color, eva: Boolean, tk: PulseTokens) {
    // v1.1.1 (integrator): on light themes (Barbie, Citrus, Aero) a page-coloured "clear" stop made the glass petals vanish
    // into the page; there the clear stop keeps some of the tint and the body is more opaque. Dark themes unchanged.
    val clear = if (tk.dark) Color.White else lerp(tk.surface.page, tint, 0.30f)
    val k = if (tk.dark) 1f else 1.35f
    drawPath(shape, Brush.linearGradient(
        0f to tint.copy(alpha = (0.62f * k).coerceAtMost(0.9f)), 0.42f to lerp(tint, clear, 0.55f).copy(alpha = 0.40f * k), 0.62f to clear.copy(alpha = 0.30f * k), 1f to next.copy(alpha = (0.66f * k).coerceAtMost(0.9f)),
        start = Offset(-a * 0.2f, -b), end = Offset(a * 0.2f, b)))
    // refraction: a darker, offset tint inside the lower half (the reference's blue-green core)
    clipPath(shape) {
        drawOval(Brush.radialGradient(0f to next.copy(alpha = 0.55f), 1f to Color.Transparent, center = Offset(a * 0.18f, b * 0.35f), radius = a * 0.75f),
            topLeft = Offset(-a * 0.6f, -b * 0.2f), size = Size(a * 1.6f, b * 1.3f))
    }
    val rimW = b * 0.16f
    if (eva) {
        drawPath(shape, tint, style = Stroke(rimW * 0.8f))
    } else {
        val rainbow = listOf(Color(0xFFFF3B3B), Color(0xFFFFD23B), Color(0xFF3BFF7A), Color(0xFF3BD8FF), Color(0xFF5B5BFF), Color(0xFFFF3BD8), Color(0xFFFF3B3B))
        drawPath(shape, Brush.sweepGradient(rainbow.map { it.copy(alpha = 0.85f) }, Offset.Zero), style = Stroke(rimW))
        drawPath(shape, Color.White.copy(alpha = 0.35f), style = Stroke(rimW * 0.35f))
    }
    // specular arc along the upper-left edge
    drawArc(Color.White.copy(alpha = if (tk.dark) 0.75f else 0.9f), startAngle = 200f, sweepAngle = 70f, useCenter = false,
        topLeft = Offset(-a * 0.86f, -b * 0.80f), size = Size(a * 1.72f, b * 1.6f), style = Stroke(rimW * 0.6f, cap = androidx.compose.ui.graphics.StrokeCap.Round))
}

/** Soft: blurred petal with two trailing copies (against the clockwise spin) for a motion smear. */
private fun DrawScope.softPetal(c: Offset, p: Offset, deg: Float, a: Float, b: Float, col: Color, next: Color, eva: Boolean, r: Float) {
    val blur = r * 0.085f
    listOf(-16f to 0.22f, -8f to 0.42f, 0f to 1f).forEach { (lag, alpha) ->
        rotate(lag, c) {
            withTransform({ translate(p.x, p.y); rotate(deg, Offset.Zero) }) {
                drawIntoCanvas { cv ->
                    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        shader = android.graphics.LinearGradient(-a, 0f, a, 0f, intArrayOf(next.copy(alpha = alpha * 0.9f).toArgb(), col.copy(alpha = alpha).toArgb(),
                            col.copy(alpha = alpha).toArgb()), floatArrayOf(0f, 0.55f, 1f), android.graphics.Shader.TileMode.CLAMP)
                        maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
                    }
                    cv.nativeCanvas.drawPath(petalNative(a * 0.94f, b * 0.94f, eva), paint)
                }
            }
        }
    }
}

/** Bloom tint for a contrast check: the mean luminance of the petal colours (tests). */
internal fun bloomLuminance(tk: PulseTokens): Float = Bloom.colors(tk).map { it.luminance() }.average().toFloat()
