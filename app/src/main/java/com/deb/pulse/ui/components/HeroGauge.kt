package com.deb.pulse.ui.components

import androidx.compose.animation.core.Spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.fx.glowDot
import com.deb.pulse.ui.theme.PulseTokens
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/**
 * v1.1.1 hero meter (Deb 30 Oct video, refs/gauges-ref.png rows 3 and 4). Two styles behind one switch:
 *  - [HeroGaugeStyle.ARC]   (ref #3): a thin glowing gradient arc over 200°, fading in from its start and brightest at
 *    the value, a bright tick across the arc at the value, scale end labels; the big numeral sits inside the arc.
 *  - [HeroGaugeStyle.TICKS] (ref #4): a fan of dense radial bars rising in the metric gradient toward a needle at the
 *    value (bars swell around the needle), dim bars past it, a thin base arc; numeral inside.
 * [HeroGaugeStyle.NONE] = the shipped v1.1 hero (dashed arc + glass orb on Today, plain numeral on detail pages).
 * Draw-only: no state, no infinite loop of its own. Motion = springs via [sweep] (arc sweeps in, the value/needle
 * settles with a small overshoot) and the shared fx clock for the glow breath, so the in-app Animations switch and
 * FxClock.enabled stop everything. EVA (tk.look.skin != null) draws crisp: no glow, the skin's heat ramp, flat ticks.
 */
enum class HeroGaugeStyle { NONE, ARC, TICKS;
    companion object { fun parse(s: String?): HeroGaugeStyle? = entries.firstOrNull { it.name.equals(s?.trim(), ignoreCase = true) } }
}

/** Which metric the gauge shows: decides its colour progression and which end of the scale is "good". */
enum class GaugeMetric(val higherBetter: Boolean) { RECOVERY(true), STRAIN(false), SLEEP(true) }

/**
 * Hidden switch for the hero meter. [DEFAULT] = ARC (shipped in 1.1.1). A build can be flipped without code via the "pulse_flags" prefs key "hero_gauge" (NONE|ARC|TICKS),
 * and renders/tests set [override].
 */
object HeroGaugeFlag {
    /** The shipped default. Deb picked ARC (30 Oct 12:10); TICKS stays behind the flag, NONE = the v1.1 arc + orb. */
    val DEFAULT: HeroGaugeStyle = HeroGaugeStyle.ARC
    const val PREFS = "pulse_flags"
    const val KEY = "hero_gauge"
    /** Renders / tests / a debug menu: wins over prefs and [DEFAULT]. */
    @Volatile var override: HeroGaugeStyle? = null

    fun resolve(pref: String?): HeroGaugeStyle = override ?: HeroGaugeStyle.parse(pref) ?: DEFAULT

    fun read(ctx: android.content.Context): HeroGaugeStyle =
        resolve(runCatching { ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString(KEY, null) }.getOrNull())

    /** The style for this composition (prefs read once per call site). */
    @Composable fun style(): HeroGaugeStyle {
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val o = override
        return remember(o) { read(ctx) }
    }
}

/** Geometry + colour maths, pure so it is unit-tested. Angles in degrees, 0° = 3 o'clock, clockwise (Compose). */
object HeroGaugeMath {
    /** The arc opens 10° below the horizon on both sides: 170° → 370°. */
    const val START = 170f
    const val SWEEP = 200f
    const val BARS = 68

    fun angleOf(f: Float): Float = START + SWEEP * f.coerceIn(0f, 1f)

    /** Point on a circle of radius [r] around [c] at scale position [f]. */
    fun point(c: Offset, r: Float, f: Float): Offset {
        val a = angleOf(f) * PI.toFloat() / 180f
        return Offset(c.x + r * cos(a), c.y + r * sin(a))
    }

    /**
     * Arc radius and centre for a [w]×[h] box: the arc (plus its glow/bars [outer] beyond the radius) fits with
     * [top] padding and leaves [bottom] below the open ends for the scale labels.
     */
    fun fit(w: Float, h: Float, outer: Float, top: Float, bottom: Float): Pair<Float, Offset> {
        val drop = sin(10f * PI.toFloat() / 180f)          // the ends sit this far (× r) below the centre
        val byH = (h - top - bottom - outer) / (1f + drop)
        val r = min(w * 0.41f - outer, byH).coerceAtLeast(8f)
        return r to Offset(w / 2f, top + outer + r)
    }

    /** Outer padding beyond the radius and bar band per style, in dp (ARC: glow; TICKS: needle tip / 30 dp bars). */
    fun outerDp(style: HeroGaugeStyle) = if (style == HeroGaugeStyle.TICKS) 8f else 14f
    fun bandDp(style: HeroGaugeStyle) = if (style == HeroGaugeStyle.TICKS) 35f else 14f

    /** Width (px) free for the numeral inside the meter: the chord 0.5·r_in above the centre (where a big numeral's top
     *  sits), less a small margin. [dp] = px per dp. */
    fun innerSpan(style: HeroGaugeStyle, w: Float, h: Float, dp: Float): Float {
        val (r, _) = fit(w, h, outerDp(style) * dp, 2f * dp, 24f * dp)
        val rin = (r - bandDp(style) * dp).coerceAtLeast(10f)
        return 2f * rin * 0.866f - 8f * dp
    }

    /** Draw-scale that fits content [contentW] into [maxW] (never enlarges). */
    fun fitScale(contentW: Float, maxW: Float): Float = if (contentW <= maxW || contentW <= 0f) 1f else (maxW / contentW).coerceAtLeast(0.4f)

    /** Bar length factor 0..1 for bar position [f] with the needle at [v]: swells around the needle (ref #4). */
    fun barSwell(f: Float, v: Float): Float {
        val d = (f - v) / 0.17f
        return 0.14f + 0.86f * exp(-d * d)
    }

    /** Brightness of the lit arc at [f] (≤ [v]): fades in from the start, brightest at the value (ref #3). */
    fun litAlpha(f: Float, v: Float): Float {
        if (v <= 0.001f) return 1f
        val x = (f / v).coerceIn(0f, 1f)
        return 0.18f + 0.82f * x * x * (3 - 2 * x)
    }

    /** Heat-ramp position for a skin ramp (EVA: 0 = mint/good … 1 = red/bad) at scale position [f]. */
    fun heatT(m: GaugeMetric, f: Float): Float = if (m.higherBetter) 1f - f else f
}

/** Low → high colour progression for [m] from the theme tokens (EVA: the skin's heat ramp). */
fun gaugeColors(tk: PulseTokens, m: GaugeMetric): List<Color> {
    tk.look.skin?.let { sk -> val s = (0..6).mapNotNull { i -> sk.heat(HeroGaugeMath.heatT(m, i / 6f)) }; if (s.size == 7) return s }
    return when (m) {
        GaugeMetric.RECOVERY -> tk.hue.spectrum                                   // red → orange → yellow → lime → green
        GaugeMetric.STRAIN -> listOf(tk.hue.yellow, tk.atmos.strain.hi, tk.hue.orange, tk.hue.red)  // warm build-up to red
        GaugeMetric.SLEEP -> listOf(tk.atmos.sleep.mid, tk.hue.purple, tk.atmos.sleep.glow, tk.atmos.sleep.hi)
    }
}

/**
 * Hero meter. [fraction] 0..1 of the scale; [center] (the numeral block) is placed inside the arc, bottom-aligned to
 * the open ends. [key] keeps the spring memory per metric so a page that comes back shows the settled value.
 */
@Composable
fun HeroGauge(
    fraction: Float,
    metric: GaugeMetric,
    style: HeroGaugeStyle,
    modifier: Modifier = Modifier,
    key: String = metric.name,
    startLabel: String? = "0",
    endLabel: String? = "100",
    height: Dp = 196.dp,
    centerBottom: Dp = 6.dp,
    delayMs: Int = 120,
    center: @Composable BoxScope.() -> Unit,
) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val reveal = sweep(1f, delayMs, key = "hg:r:$key:${style.name}", damping = 0.86f, stiffness = Spring.StiffnessLow)
    // the value lands with a small overshoot (needle settle), a beat after the sweep starts
    val v = sweep(fraction.coerceIn(0f, 1f), delayMs + 90, key = "hg:v:$key:${style.name}", damping = 0.58f, stiffness = Spring.StiffnessLow)
    val t = com.deb.pulse.ui.fx.fxTime()
    val colors = gaugeColors(tk, metric)
    val measurer = rememberTextMeasurer()
    val labelStyle = ty.label.copy(color = tk.textDim(0.55f))
    Box(modifier.fillMaxWidth().height(height)) {
        Canvas(Modifier.fillMaxSize()) {
            val g = GaugeDraw(tk, colors, reveal, v.coerceIn(0f, 1.04f), t.value, measurer, labelStyle, startLabel, endLabel)
            when (style) {
                HeroGaugeStyle.TICKS -> with(g) { ticks() }
                else -> with(g) { arc() }
            }
        }
        // The numeral block never runs into the arc / bars: it shrinks (draw-scale, bottom-centre) to the free width
        // inside the meter, e.g. "18.2 /21" at 360 dp × font 1.3.
        val dens = androidx.compose.ui.platform.LocalDensity.current
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            val maxPx = with(dens) {
                val w = maxWidth.toPx(); val h = maxHeight.toPx()
                HeroGaugeMath.innerSpan(style, w, h, 1.dp.toPx())
            }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = centerBottom).fitWidth(maxPx), contentAlignment = Alignment.BottomCenter, content = center)
        }
    }
}

/** One frame of drawing (kept out of the composable so the Canvas lambda stays small). */
private class GaugeDraw(
    val tk: PulseTokens, val colors: List<Color>, val reveal: Float, val v: Float, val t: Float,
    val measurer: TextMeasurer, val labelStyle: androidx.compose.ui.text.TextStyle, val startLabel: String?, val endLabel: String?,
) {
    val crisp = tk.look.skin != null
    val glow = if (crisp) 0f else if (tk.dark) 1f else 0.55f
    val ink = tk.text.primary
    val track = ink.copy(alpha = if (tk.dark) 0.13f else 0.16f)
    val breath = 0.9f + 0.1f * sin(t * 1.6f)

    /** Light presets: pastel stops are pushed to a readable tone so the lit arc/bars hold up on pale heroes. */
    private val stops = if (tk.dark || crisp) colors else colors.map { tk.readable(it, 2.2) }
    fun col(f: Float): Color = sampleGradient(stops, f.coerceIn(0f, 1f))
    /** Crisp core of a lit stroke: a touch toward white on dark heroes so it never melts into a same-hue sky (Strain). */
    fun core(c: Color): Color = if (crisp || !tk.dark) c else lerp(c, Color.White, 0.28f)
    /** Floor of the fade-in from the scale start (light heroes need more ink). */
    val fadeFloor = if (crisp) 1f else if (tk.dark) 0f else 0.45f
    fun litA(f: Float, v: Float): Float = fadeFloor + (1f - fadeFloor) * HeroGaugeMath.litAlpha(f, v)

    /** Sweep-gradient brush for 0..[to] of the scale, in a frame rotated so the scale starts at 0°. */
    fun brush(c: Offset, to: Float, core: Boolean = false, alpha: (Float) -> Float): Brush {
        val n = 14
        val stops = (0..n).map { i ->
            val f = to * i / n
            (HeroGaugeMath.SWEEP * f / 360f) to col(f).let { if (core) core(it) else it }.let { k -> k.copy(alpha = k.alpha * alpha(f)) }
        }.toTypedArray()
        return Brush.sweepGradient(*stops, center = c)
    }

    fun DrawScope.labels(c: Offset, r: Float) {
        val y = c.y + r * sin(10f * PI.toFloat() / 180f) + 6.dp.toPx()
        listOf(startLabel to 0f, endLabel to 1f).forEach { (s, f) ->
            if (s == null) return@forEach
            val lay = measurer.measure(s, labelStyle)
            val p = HeroGaugeMath.point(c, r, f)
            drawText(lay, topLeft = Offset(p.x - lay.size.width / 2f, y), alpha = reveal.coerceIn(0f, 1f))
        }
    }

    // ------------------------------------------------------------------------------------------------ ARC (#3)
    fun DrawScope.arc() {
        val w = (if (crisp) 2.5f else 3f).dp.toPx()
        val (r, c) = HeroGaugeMath.fit(size.width, size.height, 14.dp.toPx(), 2.dp.toPx(), 24.dp.toPx())
        val tl = Offset(c.x - r, c.y - r); val sz = Size(r * 2, r * 2)
        val rv = reveal.coerceIn(0f, 1f)
        // soft floor glow under the arc (the hero light), not on EVA
        if (glow > 0f) drawCircle(Brush.radialGradient(listOf(col(v).copy(alpha = 0.16f * glow * breath), Color.Transparent), center = Offset(c.x, c.y), radius = r * 1.1f),
            r * 1.1f, Offset(c.x, c.y))
        // track (whole scale) sweeping in
        drawArc(track, HeroGaugeMath.START, HeroGaugeMath.SWEEP * rv, false, tl, sz, style = Stroke((if (crisp) 1.5f else 1.2f).dp.toPx()))
        // inner scale ticks: every 10 %, majors at 0 / 50 / 100
        for (i in 0..20) {
            val f = i / 20f
            if (f > rv + 0.001f) break
            val major = i % 10 == 0
            val r0 = r - (if (major) 13f else 10f).dp.toPx(); val r1 = r - 6.dp.toPx()
            if (i % 2 == 1 && !crisp) continue
            drawLine(ink.copy(alpha = if (major) 0.34f else 0.16f), HeroGaugeMath.point(c, r0, f), HeroGaugeMath.point(c, r1, f), (if (major) 1.4f else 1f).dp.toPx())
        }
        val lit = (v * rv).coerceIn(0f, 1f)
        if (lit > 0.002f) {
            rotate(HeroGaugeMath.START, c) {
                val sw = HeroGaugeMath.SWEEP * lit
                if (glow > 0f) {
                    drawArc(brush(c, lit) { f -> HeroGaugeMath.litAlpha(f, lit) * 0.10f * glow * breath }, 0f, sw, false, tl, sz, style = Stroke(w * 6f, cap = StrokeCap.Butt))
                    drawArc(brush(c, lit) { f -> HeroGaugeMath.litAlpha(f, lit) * 0.24f * glow }, 0f, sw, false, tl, sz, style = Stroke(w * 2.6f, cap = StrokeCap.Butt))
                }
                drawArc(brush(c, lit, core = true) { f -> litA(f, lit) }, 0f, sw, false, tl, sz, style = Stroke(w, cap = StrokeCap.Butt))
                // hot highlight on the last stretch before the value (ref #3's white sheen)
                if (!crisp) {
                    val hs = min(sw, 16f)
                    drawArc(Brush.sweepGradient(0f to Color.Transparent, ((sw - hs) / 360f) to Color.Transparent, (sw / 360f) to Color.White.copy(alpha = 0.75f), center = c),
                        sw - hs, hs, false, tl, sz, style = Stroke(w * 0.7f, cap = StrokeCap.Butt))
                }
            }
            // value tick across the arc
            val vc = col(lit)
            val p0 = HeroGaugeMath.point(c, r - 9.dp.toPx(), lit); val p1 = HeroGaugeMath.point(c, r + 9.dp.toPx(), lit)
            if (glow > 0f) {
                glowDot(HeroGaugeMath.point(c, r, lit), 7.dp.toPx(), vc.copy(alpha = 0.55f * glow * breath), 10.dp.toPx())
                drawLine(vc.copy(alpha = 0.35f * glow), p0, p1, 6.dp.toPx(), cap = StrokeCap.Round)
            }
            drawLine(if (crisp) vc else lerp(vc, Color.White, if (tk.dark) 0.7f else 0.2f), p0, p1, 2.2.dp.toPx(), cap = if (crisp) StrokeCap.Butt else StrokeCap.Round)
            if (!crisp) drawCircle(if (tk.dark) Color.White else vc, 2.6.dp.toPx(), HeroGaugeMath.point(c, r, lit))
        }
        labels(c, r)
    }

    // ------------------------------------------------------------------------------------------------ TICKS (#4)
    fun DrawScope.ticks() {
        val barMax = 30.dp.toPx(); val barMin = 5.dp.toPx()
        val (rOut, c) = HeroGaugeMath.fit(size.width, size.height, 8.dp.toPx(), 2.dp.toPx(), 24.dp.toPx())
        val ri = rOut - barMax                               // bars grow outward from here
        val n = HeroGaugeMath.BARS
        val rv = reveal.coerceIn(0f, 1f)
        val lit = v.coerceIn(0f, 1f)
        val bw = (if (crisp) 2.4f else 2.2f).dp.toPx()
        // halo behind the lit fan
        if (glow > 0f && lit > 0.01f) {
            glowDot(HeroGaugeMath.point(c, ri + barMax * 0.6f, lit), barMax * 0.9f, col(lit).copy(alpha = 0.30f * glow * breath), barMax)
        }
        // thin base arc
        val bt = ri - 5.dp.toPx()
        drawArc(track, HeroGaugeMath.START, HeroGaugeMath.SWEEP * rv, false, Offset(c.x - bt, c.y - bt), Size(bt * 2, bt * 2), style = Stroke(1.2.dp.toPx()))
        for (i in 0 until n) {
            val f = i / (n - 1f)
            if (f > rv + 0.0001f) break
            val on = f <= lit + 0.0001f
            val swell = HeroGaugeMath.barSwell(f, lit)
            val len = barMin + (barMax - barMin) * swell * (if (on) 1f else 0.72f)
            val p0 = HeroGaugeMath.point(c, ri, f); val p1 = HeroGaugeMath.point(c, ri + len, f)
            val k = col(f)
            val color = when {
                on && crisp -> k
                on -> core(k).copy(alpha = (0.35f + 0.65f * litA(f, lit)) * (0.92f + 0.08f * sin(t * 2.2f - i * 0.35f)))
                crisp -> ink.copy(alpha = 0.22f)
                else -> lerp(k, ink, 0.35f).copy(alpha = if (tk.dark) 0.20f else 0.24f)
            }
            drawLine(color, p0, p1, bw, cap = if (crisp) StrokeCap.Butt else StrokeCap.Round)
        }
        // lit base under the fan
        if (lit > 0.002f) rotate(HeroGaugeMath.START, c) {
            drawArc(brush(c, lit) { f -> litA(f, lit) }, 0f, HeroGaugeMath.SWEEP * lit * rv, false,
                Offset(c.x - bt, c.y - bt), Size(bt * 2, bt * 2), style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Butt))
        }
        // needle across the band
        if (rv > 0.05f) {
            val vc = col(lit)
            val p0 = HeroGaugeMath.point(c, ri - 12.dp.toPx(), lit); val p1 = HeroGaugeMath.point(c, rOut + 6.dp.toPx(), lit)
            if (glow > 0f) drawLine(vc.copy(alpha = 0.40f * glow), p0, p1, 6.dp.toPx(), cap = StrokeCap.Round)
            drawLine(if (crisp) vc else if (tk.dark) Color.White else lerp(vc, ink, 0.4f), p0, p1, 2.dp.toPx(), cap = if (crisp) StrokeCap.Butt else StrokeCap.Round)
        }
        labels(c, bt)
    }
}

/** Lays the child out at its natural width and, if wider than [maxPx], draws it scaled down about its bottom centre
 *  (reports the scaled width, natural height, so the block keeps its place). */
private fun Modifier.fitWidth(maxPx: Float): Modifier = this.then(Modifier.layout { m, c ->
    val p = m.measure(c.copy(minWidth = 0, maxWidth = androidx.compose.ui.unit.Constraints.Infinity))
    val sc = HeroGaugeMath.fitScale(p.width.toFloat(), maxPx)
    val w = (p.width * sc).toInt().coerceAtMost(if (c.hasBoundedWidth) c.maxWidth else Int.MAX_VALUE)
    layout(w, p.height) {
        p.placeWithLayer((w - p.width) / 2, 0) {
            scaleX = sc; scaleY = sc
            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 1f)
        }
    }
})
