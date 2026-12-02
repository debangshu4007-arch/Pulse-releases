package com.deb.pulse.ui.med

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import com.deb.pulse.ui.fx.glowPath
import com.deb.pulse.ui.fx.sheen
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.PulseShapes
import androidx.compose.foundation.layout.heightIn
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.fx.Capsule
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.SquircleS
import com.deb.pulse.ui.fx.glass
import com.deb.pulse.ui.fx.glowDot
import com.deb.pulse.ui.fx.fxTime
import com.deb.pulse.ui.train.forced

/** Small caps section label. */
@Composable
fun MedLabel(text: String, modifier: Modifier = Modifier, color: Color = PulseTheme.tokens.text.secondary) =
    // v1.0: the one 11 sp caps eyebrow per card (type.overline)
    Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(text), style = PulseTheme.type.overline.copy(color = color), modifier = modifier, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)

/** One stat: tiny label, thin numeral, unit. */
@Composable
fun MedStat(label: String, value: String, unit: String, a: Atmos, modifier: Modifier = Modifier, footer: (@Composable () -> Unit)? = null) {
    GlassCard(modifier, a = a, glow = 0.22f, shape = PulseShapes.l, padding = 16.dp) {
        Column {
            MedLabel(label)
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, style = PulseTheme.type.num.copy(fontSize = 30.sp), maxLines = 1, softWrap = false)
                Spacer(Modifier.width(4.dp))
                Text(unit, style = PulseTheme.type.unit, modifier = Modifier.padding(bottom = 5.dp), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            footer?.let { Spacer(Modifier.height(8.dp)); it() }
        }
    }
}

/** Seven small dots for the last 7 days (lit = a session that day), today last. */
@Composable
fun WeekDots(last7: List<Int>, a: Atmos, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    // v1.0.1: lit dots on light themes were a.mid at 1.70:1; now the palette's deep tone lifted to ≥ 3:1 on page and cards
    val lit = if (tk.dark) a.hi else tk.readable(a.deep, com.deb.pulse.ui.theme.ColorMath.AA_UI)
    Canvas(modifier.fillMaxWidth().height(8.dp)) {
        val n = 7; val gap = size.width / n
        val r = size.height * 0.42f
        for (i in 0 until n) {
            val on = (last7.getOrNull(i) ?: 0) > 0
            val c = Offset(gap * (i + 0.5f), size.height / 2)
            if (on) { glowDot(c, r, a.glow.copy(alpha = 0.6f), r * 1.4f); drawCircle(if (tk.dark) a.hi else lit, r, c) }
            else drawCircle(if (tk.dark) tk.glass.fill(0.14f) else tk.controlLine.copy(alpha = 0.45f), r * 0.8f, c)
            if (i == n - 1) drawCircle(tk.controlLine, r * 1.55f, c, style = Stroke(1.dp.toPx()))
        }
    }
}

/** Minutes per day, last 7 days, as soft gradient columns with the value above each. */
@Composable
fun WeekBars(last7: List<Int>, labels: List<String>, a: Atmos, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val max = (last7.maxOrNull() ?: 0).coerceAtLeast(10)
    val k = forced(1f, stiffness = 60f)
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            val n = 7; val slot = size.width / n; val w = slot * 0.42f
            for (i in 0 until n) {
                val v = last7.getOrNull(i) ?: 0
                val h = (size.height - 6.dp.toPx()) * (v / max.toFloat()) * k
                val x = slot * i + (slot - w) / 2
                drawRoundRect(tk.glass.fill(0.06f), Offset(x, 0f), Size(w, size.height), CornerRadius(w / 2))
                if (v > 0) drawRoundRect(Brush.verticalGradient(listOf(a.hi, a.mid, a.deep), startY = size.height - h, endY = size.height),
                    Offset(x, size.height - h), Size(w, h), CornerRadius(w / 2))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { i, l ->
                Text(l, style = PulseTheme.type.bodyS.copy(color = if (i == labels.lastIndex) tk.text.primary else tk.text.secondary, textAlign = androidx.compose.ui.text.style.TextAlign.Center),
                    modifier = Modifier.weight(1f), maxLines = 1, softWrap = false)
            }
        }
    }
}

/**
 * Glass slider (mixer): a capsule track with a gradient fill and a white knob; drag or tap anywhere on it.
 */
@Composable
fun GlassSlider(label: String, value: Float, onValue: (Float) -> Unit, a: Atmos, modifier: Modifier = Modifier, max: Float = 1f) {
    val h = rememberHaptics()
    val cur by rememberUpdatedState(value)
    val on by rememberUpdatedState(onValue)
    var w by remember { mutableFloatStateOf(1f) }
    val tk = PulseTheme.tokens
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = PulseTheme.type.labelL.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text("${(value * 100).toInt()}%", style = PulseTheme.type.bodyS.copy(fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.height(4.dp))
        Canvas(Modifier.fillMaxWidth().height(36.dp)
            .pointerInput(Unit) { detectTapGestures { p -> on((p.x / w * max).coerceIn(0f, max)); h.tick() } }
            .pointerInput(Unit) { detectDragGestures { ch, d -> ch.consume(); on((cur + d.x / w * max).coerceIn(0f, max)) } }) {
            w = size.width
            val th = 8.dp.toPx(); val y = size.height / 2
            val f = (value / max).coerceIn(0f, 1f)
            drawRoundRect(tk.glass.fill(0.08f), Offset(0f, y - th / 2), Size(size.width, th), CornerRadius(th / 2))
            if (f > 0f) drawRoundRect(Brush.horizontalGradient(listOf(a.deep, a.mid, a.hi), endX = size.width * f), Offset(0f, y - th / 2), Size(size.width * f, th), CornerRadius(th / 2))
            val kx = (size.width * f).coerceIn(11.dp.toPx(), size.width - 11.dp.toPx())
            glowDot(Offset(kx, y), 10.dp.toPx(), a.glow.copy(alpha = 0.45f), 8.dp.toPx())
            drawCircle(tk.glass.shadow.copy(alpha = 0.25f), 11.dp.toPx(), Offset(kx, y + 1.dp.toPx()))
            drawCircle(Brush.verticalGradient(listOf(tk.glass.knobTop, tk.glass.knobBottom), startY = y - 11.dp.toPx(), endY = y + 11.dp.toPx()), 10.dp.toPx(), Offset(kx, y))
        }
    }
}

/** One mode's minutes: name + value on a line, slim gradient bar under it. */
@Composable
fun ModeBar(label: String, value: String, fraction: Float, a: Atmos, modifier: Modifier = Modifier) {
    val f = forced(fraction.coerceIn(0f, 1f), stiffness = 80f)
    val tk = PulseTheme.tokens
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = PulseTheme.type.labelL.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal), modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(value, style = PulseTheme.type.bodyS.copy(color = tk.text.secondary, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.height(8.dp))
        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(tk.glass.fill(0.07f), cornerRadius = r)
            val w = (size.width * f).coerceAtLeast(size.height)
            glowDot(Offset(w - size.height / 2, size.height / 2), size.height * 0.6f, a.glow.copy(alpha = 0.35f), size.height)
            drawRoundRect(Brush.horizontalGradient(listOf(a.deep, a.mid, a.hi), endX = w), size = Size(w, size.height), cornerRadius = r)
        }
    }
}

/**
 * v1.0 (Deb fix 2 + design review #9): the player's circle buttons share the meditation cards' palette.
 * - Lit (Play/Pause, Haptics on): the session card's own gradient, exactly like its Begin pill: diagonal
 *   `a.hi -> a.mid`, a white top highlight, an inner glow, a sheen and a hairline, with an outer bloom.
 * - Unlit (Mixer, Haptics off, Close): the card's frosted glass: near-black fill, top-lit hairline and the palette's
 *   glow rising from the bottom edge at card strength (ModeCard glows 0.45).
 * Pressed: scale 0.92 and the glow/bloom brighten by the cards' press boost.
 */
object MedButton {
    const val IDLE = 0.40f
    const val PRESS = 0.35f
    /** Glass glow (unlit) / bloom strength (lit), 0..1.35. */
    fun glow(lit: Boolean, pressed: Boolean): Float = ((if (lit) 0.75f else IDLE) + if (pressed) PRESS else 0f).coerceAtMost(1.35f)
    /** The gradient's colour under the icon (the centre of the `hi -> mid` diagonal). */
    fun centre(a: Atmos): Color = androidx.compose.ui.graphics.lerp(a.hi, a.mid, 0.5f)
    /** Pulse preset ink (pure callers / tests); screens use [ink] with the active tokens. */
    val DarkInk: Color get() = com.deb.pulse.ui.theme.Presets.PulseDefault.text.ink
    /** Icon colour on a lit button: whichever of the dark ink and white reads better on the gradient's centre. */
    fun ink(a: Atmos): Color = if (contrast(DarkInk, centre(a)) >= contrast(Color.White, centre(a))) DarkInk else Color.White
    /** Icon colour on the glass: white (88 % when off), always on a near-black fill. */
    fun glassIcon(on: Boolean): Color = if (on) Color.White else Color.White.copy(alpha = 0.88f)
    /** v1.0: icon on the lit gradient in the active theme (AA 4.5:1 on the gradient's centre). */
    fun ink(tk: com.deb.pulse.ui.theme.PulseTokens, a: Atmos): Color = tk.inkOn(centre(a))
    /** v1.0: icon on the glass in the active theme (primary text; 88 % when off). */
    fun glassIcon(tk: com.deb.pulse.ui.theme.PulseTokens, on: Boolean): Color = if (on) tk.text.primary else tk.text.primary.copy(alpha = 0.88f)
    private fun lin(c: Float) = if (c <= 0.03928f) c / 12.92f else Math.pow(((c + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()
    fun luminance(c: Color) = 0.2126f * lin(c.red) + 0.7152f * lin(c.green) + 0.0722f * lin(c.blue)
    fun contrast(x: Color, y: Color): Float { val a = luminance(x); val b = luminance(y); return (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f) }
}

/**
 * Round control. [a] non-null = lit (card gradient fill, see [MedButton]); null = glass tinted with [palette].
 * The icon is drawn by [content]; pick its colour with [MedButton.ink] (lit) or [MedButton.glassIcon].
 */
@Composable
fun RoundControl(size: Dp, a: Atmos?, modifier: Modifier = Modifier, palette: Atmos? = null,
                 onClick: () -> Unit, content: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit) {
    val h = rememberHaptics()
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val s = com.deb.pulse.ui.fx.pressScale(src, 0.92f)
    val t = fxTime()
    val pal = a ?: palette
    val tk = PulseTheme.tokens
    Canvas(modifier.size(size).androidxScale(s).clickable(interactionSource = src, indication = null) { h.click(); onClick() }) {
        val r = this.size.minDimension / 2; val c = center
        val hair = 1.dp.toPx()
        val k = MedButton.glow(lit = a != null, pressed = pressed)
        val clip = androidx.compose.ui.graphics.Path().apply { addOval(androidx.compose.ui.geometry.Rect(c, r)) }
        val w = this.size.width; val hh = this.size.height
        if (a != null) {
            // the Begin pill's look in a circle: bloom outside, gradient body, highlight, inner glow, sheen, hairline
            glowPath(clip, a.glow, r * 0.22f, r * 0.5f, alpha = (0.42f + 0.06f * kotlin.math.sin(t.value * 0.8f)) * k)
            clipPath(clip) {
                drawRect(Brush.linearGradient(listOf(a.hi, androidx.compose.ui.graphics.lerp(a.hi, a.mid, 0.55f), a.mid),
                    start = Offset(0f, 0f), end = Offset(w, hh)))
                drawRect(Brush.radialGradient(0f to tk.glass.shine(0.30f), 1f to Color.Transparent, center = Offset(w * 0.3f, 0f), radius = w * 0.6f))
                drawRect(Brush.verticalGradient(0f to tk.glass.shine(0.36f), 0.5f to Color.Transparent))
                drawRect(Brush.radialGradient(0f to Color.Transparent, 0.7f to Color.Transparent, 1f to a.deep.copy(alpha = 0.35f), center = c, radius = r))
                sheen(t.value, 4.6f, 0.30f)
            }
            drawCircle(tk.glass.shine(0.35f), r - hair / 2, c, style = Stroke(hair))
        } else {
            clipPath(clip) {
                drawRect(tk.glass.base)
                drawRect(Brush.verticalGradient(0f to tk.glass.tint.copy(alpha = 0.075f), 1f to tk.glass.tint.copy(alpha = 0.04f)))
                if (pal != null) {
                    drawRect(Brush.radialGradient(
                        0f to pal.mid.copy(alpha = (0.85f * k).coerceAtMost(1f)), 0.45f to pal.deep.copy(alpha = (0.55f * k).coerceAtMost(1f)), 1f to Color.Transparent,
                        center = Offset(w * 0.5f, hh * 1.12f), radius = maxOf(w * 0.75f, hh * 0.9f)))
                    drawRect(Brush.radialGradient(0f to pal.hi.copy(alpha = (0.40f * k).coerceAtMost(1f)), 1f to Color.Transparent,
                        center = Offset(w * 0.15f, hh * 1.02f), radius = w * 0.5f))
                    glowPath(clip, pal.glow, hair * 6f, hair * 9f, alpha = 0.28f * k)
                }
            }
            drawCircle(Brush.verticalGradient(0f to tk.glass.borderTop, 0.35f to tk.glass.borderMid, 1f to tk.glass.borderBottom),
                r - hair / 2, c, style = Stroke(hair))
        }
        content()
    }
}

private fun Modifier.androidxScale(s: Float): Modifier = this.graphicsLayer { scaleX = s; scaleY = s }

fun androidx.compose.ui.graphics.drawscope.DrawScope.playGlyph(c: Color, playing: Boolean) {
    val w = size.width; val h = size.height
    if (playing) {
        val bw = w * 0.085f; val bh = h * 0.30f
        drawRoundRect(c, Offset(w * 0.5f - bw * 1.6f, h / 2 - bh / 2), Size(bw, bh), CornerRadius(bw / 2))
        drawRoundRect(c, Offset(w * 0.5f + bw * 0.6f, h / 2 - bh / 2), Size(bw, bh), CornerRadius(bw / 2))
    } else {
        val p = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.41f, h * 0.33f); lineTo(w * 0.69f, h * 0.5f); lineTo(w * 0.41f, h * 0.67f); close()
        }
        drawPath(p, c)
        drawPath(p, c, style = Stroke(w * 0.04f, join = androidx.compose.ui.graphics.StrokeJoin.Round))
    }
}

/** Sliders glyph (mixer). */
fun androidx.compose.ui.graphics.drawscope.DrawScope.mixerGlyph(c: Color) {
    val w = size.width; val h = size.height; val st = w * 0.055f
    listOf(0.36f to 0.42f, 0.5f to 0.6f, 0.64f to 0.38f).forEach { (x, k) ->
        drawLine(c.copy(alpha = 0.5f), Offset(w * x, h * 0.32f), Offset(w * x, h * 0.68f), st, StrokeCap.Round)
        drawCircle(c, st * 1.5f, Offset(w * x, h * (0.32f + 0.36f * k)))
    }
}

/** Close (×) glyph. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.closeGlyph(c: Color) {
    val w = size.width; val h = size.height; val st = w * 0.05f; val d = w * 0.14f
    drawLine(c, Offset(w / 2 - d, h / 2 - d), Offset(w / 2 + d, h / 2 + d), st, StrokeCap.Round)
    drawLine(c, Offset(w / 2 + d, h / 2 - d), Offset(w / 2 - d, h / 2 + d), st, StrokeCap.Round)
}

/** Haptic glyph: a phone with two waves. [on] lights it. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.hapticGlyph(c: Color, on: Boolean) {
    val w = size.width; val h = size.height; val st = w * 0.045f
    val col = if (on) c else c.copy(alpha = 0.4f)
    drawRoundRect(col, Offset(w * 0.42f, h * 0.32f), Size(w * 0.16f, h * 0.36f), CornerRadius(w * 0.04f), style = Stroke(st))
    for (k in listOf(-1f, 1f)) {
        val x0 = w / 2 + k * w * 0.16f
        drawArc(col.copy(alpha = if (on) 0.9f else 0.3f), if (k < 0) 135f else -45f, 90f, false, Offset(x0 - w * 0.06f, h / 2 - h * 0.08f), Size(w * 0.12f, h * 0.16f), style = Stroke(st, cap = StrokeCap.Round))
    }
    if (!on) drawLine(col, Offset(w * 0.33f, h * 0.30f), Offset(w * 0.67f, h * 0.70f), st, StrokeCap.Round)
}

/** A glass row with a title, a line of detail, and a trailing slot. */
@Composable
fun MedRow(title: String, detail: String?, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).glass(PulseShapes.m, fill = 0.05f).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = PulseTheme.type.title, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            detail?.let { Text(it, style = PulseTheme.type.bodyS, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}

/** Chevron ›. */
@Composable
fun Chevron(color: Color = PulseTheme.tokens.text.secondary) = Canvas(Modifier.size(8.dp, 14.dp)) {
    val p = androidx.compose.ui.graphics.Path().apply { moveTo(size.width * 0.15f, 0f); lineTo(size.width * 0.85f, size.height / 2); lineTo(size.width * 0.15f, size.height) }
    drawPath(p, color, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
}

/** Unused-arrangement helper to keep imports honest. */
internal val MedGap = Arrangement.spacedBy(10.dp)
internal val MedCapsule = Capsule
