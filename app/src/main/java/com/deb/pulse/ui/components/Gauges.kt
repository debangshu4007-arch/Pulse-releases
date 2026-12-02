package com.deb.pulse.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Neon glow: a few wide translucent strokes under the crisp one. */
private fun DrawScope.glowArc(color: Color, start: Float, sweep: Float, topLeft: Offset, size: Size, width: Float) {
    for ((w, a) in listOf(2.6f to 0.10f, 1.8f to 0.18f)) {
        drawArc(color.copy(alpha = a), start, sweep, false, topLeft, size, style = Stroke(width * w, cap = StrokeCap.Round))
    }
    drawArc(color, start, sweep, false, topLeft, size, style = Stroke(width, cap = StrokeCap.Round))
}

/** Circular score ring (Recovery / Strain / Sleep on home). [progress] 0..1. */
@Composable
fun RingGauge(
    progress: Float,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 96.dp,
    stroke: Dp = 9.dp,
    center: @Composable () -> Unit,
) {
    val trackC = com.deb.pulse.ui.PulseTheme.tokens.surface.track
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val w = stroke.toPx()
            val inset = w * 1.6f
            val tl = Offset(inset, inset)
            val sz = Size(this.size.width - inset * 2, this.size.height - inset * 2)
            drawArc(trackC, 0f, 360f, false, tl, sz, style = Stroke(w))
            if (progress > 0.001f) glowArc(color, -90f, 360f * progress.coerceIn(0f, 1f), tl, sz, w)
        }
        center()
    }
}

/** AQI-style gradient spectrum bar with a white thumb; optional range bracket (baseline band). */
@Composable
fun SpectrumBar(
    position: Float, // 0..1
    modifier: Modifier = Modifier,
    colors: List<Color> = com.deb.pulse.ui.PulseTheme.tokens.hue.spectrum,
    band: ClosedFloatingPointRange<Float>? = null,
    height: Dp = 14.dp,
) {
    val skin = com.deb.pulse.ui.PulseTheme.tokens.look.skin
    Canvas(modifier.fillMaxWidth().height(height + 8.dp)) {
        skin?.run { if (spectrum(position, band)) return@Canvas }
        val h = height.toPx()
        val top = (this.size.height - h) / 2
        val r = CornerRadius(h / 2, h / 2)
        drawRoundRect(Brush.horizontalGradient(colors), Offset(0f, top), Size(this.size.width, h), r)
        band?.let {
            val x0 = it.start.coerceIn(0f, 1f) * this.size.width
            val x1 = it.endInclusive.coerceIn(0f, 1f) * this.size.width
            drawRoundRect(Color.White.copy(alpha = 0.18f), Offset(x0, top), Size(max(4f, x1 - x0), h), r)
        }
        val x = position.coerceIn(0f, 1f) * this.size.width
        val tw = 5.dp.toPx()
        drawRoundRect(Color.Black.copy(alpha = 0.5f), Offset(x - tw / 2 - 2f, 0f), Size(tw + 4f, this.size.height), CornerRadius(tw, tw))
        drawRoundRect(Color.White, Offset(x - tw / 2, 1f), Size(tw, this.size.height - 2f), CornerRadius(tw, tw))
    }
}

/** dB-meter style segmented bars, colors run green -> red across the width. */
@Composable
fun SegmentedMeter(
    fraction: Float, // 0..1 how many segments lit
    modifier: Modifier = Modifier,
    segments: Int = 24,
    colors: List<Color> = com.deb.pulse.ui.PulseTheme.tokens.hue.meter,
    height: Dp = 30.dp,
) {
    val trackC = com.deb.pulse.ui.PulseTheme.tokens.surface.track
    val skin = com.deb.pulse.ui.PulseTheme.tokens.look.skin
    Canvas(modifier.fillMaxWidth().height(height)) {
        skin?.run { if (segments(fraction, segments)) return@Canvas }
        val gap = 3.dp.toPx()
        val w = (this.size.width - gap * (segments - 1)) / segments
        val lit = (fraction.coerceIn(0f, 1f) * segments)
        for (i in 0 until segments) {
            val t = i / (segments - 1f)
            val c = sampleGradient(colors, t)
            val on = i < lit
            val hFrac = 0.55f + 0.45f * t
            val h = this.size.height * hFrac
            drawRoundRect(
                if (on) c else trackC,
                Offset(i * (w + gap), this.size.height - h),
                Size(w, h),
                CornerRadius(w / 2, w / 2),
            )
        }
    }
}

fun sampleGradient(colors: List<Color>, t: Float): Color {
    if (colors.size == 1) return colors[0]
    val x = t.coerceIn(0f, 1f) * (colors.size - 1)
    val i = min(colors.size - 2, x.toInt())
    return lerp(colors[i], colors[i + 1], x - i)
}

/** Stand-tile style dotted radial arc; lit dots glow cyan. Used for Strain 0..21. */
@Composable
fun DottedArcGauge(
    fraction: Float,
    modifier: Modifier = Modifier,
    dots: Int = 21,
    color: Color = com.deb.pulse.ui.PulseTheme.tokens.metric.strain,
    center: @Composable () -> Unit,
) {
    val trackC = com.deb.pulse.ui.PulseTheme.tokens.surface.track
    val skin = com.deb.pulse.ui.PulseTheme.tokens.look.skin
    val halo = skin == null   // v1.0.1: skinned (EVA) = crisp dots, no halo rings
    Box(modifier, contentAlignment = Alignment.BottomCenter) {
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            val cx = this.size.width / 2
            val radius = min(this.size.width / 2.15f, this.size.height * 0.92f)
            val cy = this.size.height * 0.98f
            val dotR = 4.2.dp.toPx()
            val lit = fraction.coerceIn(0f, 1f) * dots
            for (i in 0 until dots) {
                val a = Math.toRadians(180.0 + 180.0 * i / (dots - 1))
                val p = Offset(cx + (radius * cos(a)).toFloat(), cy + (radius * sin(a)).toFloat())
                val on = i < lit
                if (on && !halo) drawCircle(skin?.heat(i / (dots - 1f)) ?: color, dotR, p)   // EVA: heat ramp along the arc
                else if (!on && skin?.run { dotOff(p, dotR) } == true) Unit
                else if (on) {
                    drawCircle(color.copy(alpha = 0.18f), dotR * 2.6f, p)
                    drawCircle(color.copy(alpha = 0.35f), dotR * 1.7f, p)
                    drawCircle(lerp(color, Color.White, 0.25f), dotR, p)
                } else drawCircle(trackC, dotR * 0.85f, p)
            }
        }
        Box(Modifier.height(80.dp), contentAlignment = Alignment.Center) { center() }
    }
}

/** Heart-rate-zone tile: stacked concentric rounded-rect neon rings, outer = zone 5. */
@Composable
fun ZoneRings(
    zoneFractions: List<Float>, // Z1..Z5 share 0..1 each (relative to max zone), animated by caller
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    content: @Composable () -> Unit,
) {
    val trackC = com.deb.pulse.ui.PulseTheme.tokens.surface.track
    // v1.0 (review #12): one hue, not a rainbow racetrack — zones ramp in alpha from the heart-rate accent
    val hr = if (color == Color.Unspecified) com.deb.pulse.ui.PulseTheme.tokens.metric.hr else color
    val colors = listOf(0.35f, 0.5f, 0.65f, 0.82f, 1f).map { hr.copy(alpha = it) }
    val halo = com.deb.pulse.ui.PulseTheme.tokens.look.skin == null   // v1.0.1: skinned (EVA) = crisp rings, no halo stroke
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSizeCompat()) {
            val stroke = 3.5.dp.toPx()
            val step = 6.dp.toPx()
            for (z in 4 downTo 0) {
                val ring = 4 - z // 0 = outermost
                val inset = ring * step + stroke
                val tl = Offset(inset, inset)
                val sz = Size(this.size.width - inset * 2, this.size.height - inset * 2)
                if (sz.width <= 0 || sz.height <= 0) continue
                val r = CornerRadius(sz.height / 2, sz.height / 2)
                drawRoundRect(trackC.copy(alpha = 0.6f), tl, sz, r, style = Stroke(stroke))
                val f = zoneFractions.getOrElse(z) { 0f }.coerceIn(0f, 1f)
                if (f > 0.001f) {
                    val path = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(tl.x, tl.y, tl.x + sz.width, tl.y + sz.height, r)) }
                    val pm = PathMeasure().apply { setPath(path, false) }
                    val seg = Path()
                    pm.getSegment(0f, pm.length * f, seg, true)
                    if (halo) drawPath(seg, colors[z].copy(alpha = 0.22f * colors[z].alpha), style = Stroke(stroke * 2.6f, cap = StrokeCap.Round))
                    drawPath(seg, colors[z], style = Stroke(stroke, cap = StrokeCap.Round))
                }
            }
        }
        content()
    }
}

@Composable
private fun Modifier.matchParentSizeCompat(): Modifier = this.then(Modifier.fillMaxWidth().height(96.dp))

/** Small donut with % label, used four-up for sleep stages. */
@Composable
fun MiniDonut(fraction: Float, color: Color, label: String, modifier: Modifier = Modifier, size: Dp = 52.dp) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(size), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(size)) {
                val w = 6.dp.toPx()
                val tl = Offset(w / 2, w / 2)
                val sz = Size(this.size.width - w, this.size.height - w)
                drawArc(color.copy(alpha = 0.22f), 0f, 360f, false, tl, sz, style = Stroke(w))
                drawArc(color, -90f, 360f * fraction.coerceIn(0f, 1f), false, tl, sz, style = Stroke(w, cap = StrokeCap.Round))
            }
            Text("${(fraction * 100).toInt()}%", style = T.Small.copy(color = com.deb.pulse.ui.PulseTheme.tokens.text.primary))
        }
        Text(label.uppercase(), style = T.Label.copy(fontSize = T.Label.fontSize * 0.85f))
    }
}

/** Dot-matrix progress grid (green dots lit left->right, column by column). */
@Composable
fun DotMatrix(fraction: Float, modifier: Modifier = Modifier, cols: Int = 30, rows: Int = 6, color: Color = com.deb.pulse.ui.PulseTheme.tokens.metric.recovery) {
    val trackC = com.deb.pulse.ui.PulseTheme.tokens.surface.track
    Canvas(modifier.fillMaxWidth().height((rows * 8).dp)) {
        val cw = this.size.width / cols
        val rh = this.size.height / rows
        val r = min(cw, rh) * 0.32f
        val litCols = fraction.coerceIn(0f, 1f) * cols
        for (c in 0 until cols) for (rr in 0 until rows) {
            val on = c < litCols
            drawCircle(if (on) color else trackC, r, Offset(c * cw + cw / 2, rr * rh + rh / 2))
        }
        val x = litCols * cw
        if (fraction in 0.01f..0.99f) drawRect(Color.White, Offset(x - 1.dp.toPx(), 0f), Size(2.dp.toPx(), this.size.height))
    }
}

/** Water-tile capsules: [filled] of [count] pills lit, last partial. */
@Composable
fun Capsules(filled: Float, count: Int, modifier: Modifier = Modifier, color: Color = com.deb.pulse.ui.PulseTheme.tokens.metric.sleep, height: Dp = 40.dp) {
    val trackC = com.deb.pulse.ui.PulseTheme.tokens.surface.track
    val skin = com.deb.pulse.ui.PulseTheme.tokens.look.skin
    Canvas(modifier.fillMaxWidth().height(height)) {
        skin?.run { if (capsules(filled, count, color)) return@Canvas }
        val gap = 5.dp.toPx()
        val w = (this.size.width - gap * (count - 1)) / count
        val r = CornerRadius(w / 2, w / 2)
        for (i in 0 until count) {
            val x = i * (w + gap)
            val f = (filled - i).coerceIn(0f, 1f)
            drawRoundRect(trackC, Offset(x, 0f), Size(w, this.size.height), r, style = Stroke(1.5.dp.toPx()))
            if (f > 0f) {
                val h = this.size.height * f
                drawRoundRect(
                    Brush.verticalGradient(listOf(lerp(color, Color.White, 0.35f), color)),
                    Offset(x, this.size.height - h), Size(w, h), r,
                )
            }
        }
    }
}

/** Blurred neon waveform (SpO2 / HR) built from stacked translucent sine strokes. */
@Composable
fun GlowWaveform(phase: Float, modifier: Modifier = Modifier, colors: List<Color> = com.deb.pulse.ui.PulseTheme.tokens.hue.let { listOf(it.red, it.pink, it.blue) }, amp: Float = 1f) {
    val skin = com.deb.pulse.ui.PulseTheme.tokens.look.skin
    Canvas(modifier.fillMaxWidth().height(40.dp)) {
        skin?.run { if (waveform(amp, colors)) return@Canvas }
        val mid = this.size.height / 2
        colors.forEachIndexed { ci, c ->
            for (layer in 0..2) {
                val path = Path()
                val freq = 2.2f + ci * 0.6f
                val a = this.size.height * 0.32f * amp * (1f - layer * 0.18f)
                var first = true
                var x = 0f
                while (x <= this.size.width) {
                    val t = x / this.size.width
                    val env = sin(Math.PI * t).toFloat()
                    val y = mid + a * env * sin((t * freq * 2 * Math.PI + phase + ci).toFloat())
                    if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
                    x += 4f
                }
                drawPath(path, c.copy(alpha = 0.10f + 0.25f * (2 - layer) / 2f), style = Stroke((1.2f + layer * 3.2f).dp.toPx(), cap = StrokeCap.Round))
            }
        }
    }
}
