package com.deb.pulse.ui.fx

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.ColorMath
import com.deb.pulse.ui.theme.controlLine
import com.deb.pulse.ui.theme.inkOnAll
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.ForceMotion
import com.deb.pulse.ui.components.rememberHaptics
import kotlinx.coroutines.withContext

/** Spring-driven press scale (0.96) used by every pill. */
@Composable
fun pressScale(src: MutableInteractionSource, to: Float = 0.955f): Float {
    val pressed by src.collectIsPressedAsState()
    val reduce = LocalReduceMotion.current
    val a = remember { Animatable(1f) }
    LaunchedEffect(pressed, reduce) {
        if (reduce) a.snapTo(1f) else withContext(ForceMotion) { a.animateTo(if (pressed) to else 1f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium)) }
    }
    return a.value
}

/**
 * Primary action: gradient capsule with a top highlight, a soft bloom in its own colour and a sheen that sweeps
 * across every few seconds.
 * v1.0 (review #6, #14): sentence case by default ([upper] = false) in `type.button` (15 sp Medium); the label ink is
 * chosen for AA on every gradient stop ([dark] is only a preference); [a] defaults to the theme brand; [enabled] =
 * false draws the PulseButton disabled recipe (glass fill 8 %, hairline, tertiary label, no glow / sheen, not
 * clickable, never an alpha over the gradient); the bloom stays inside the pill's own bounds.
 * (Doc for [GradientPill] below.)
 */
/** v1.0.1: the three label-side stops a [GradientPill] paints (shared with the contrast test). */
internal fun pillStops(atm: Atmos): List<Color> = listOf(atm.hi, lerp(atm.hi, atm.mid, 0.55f), atm.mid)

/** v1.0.1: the label ink a [GradientPill] picks over [stops] (preferred dark/white when it reaches AA on all, else the best). */
internal fun pillInk(stops: List<Color>, dark: Boolean, darkInk: Color): Color {
    val preferred = if (dark) darkInk else Color.White
    return if (stops.all { ColorMath.contrast(preferred, it) >= ColorMath.AA_TEXT }) preferred else inkOnAll(stops, darkInk)
}

/** v1.0.1: worst label contrast of a [GradientPill] on [a] in theme [tk]. */
internal fun pillContrast(tk: com.deb.pulse.ui.theme.PulseTokens, a: Atmos?, dark: Boolean = true): Double {
    val stops = pillStops(tk.active(a)); val ink = pillInk(stops, dark, tk.text.ink)
    return stops.minOf { ColorMath.contrast(ink, it) }
}

/**
 * v1.0.1: the first of [candidates] whose pill label reaches AA in [tk]; null = the theme brand. When none does, the
 * best one is deepened step by step (hi + mid toward the theme's deep tone) until the label clears 4.5:1, so the pill
 * keeps its own hue and only gets a little darker.
 */
internal fun aaPillAtmos(tk: com.deb.pulse.ui.theme.PulseTokens, vararg candidates: Atmos?): Atmos? {
    candidates.firstOrNull { pillContrast(tk, it) >= ColorMath.AA_TEXT }?.let { return it }
    candidates.firstOrNull { it == null && tk.look.accent == null && pillContrast(tk, null) >= ColorMath.AA_TEXT }?.let { return null }
    val best = tk.active(candidates.maxByOrNull { pillContrast(tk, it) })
    if (tk.look.accent != null) return best // a skin/accent theme draws its own button
    var t = 0.05f
    while (t <= 1f) {
        val d = best.copy(hi = lerp(best.hi, best.deep, t), mid = lerp(best.mid, best.deep, t))
        if (pillContrast(tk, d) >= ColorMath.AA_TEXT) return d
        t += 0.05f
    }
    return best.copy(hi = best.deep, mid = best.deep)
}

@Composable
fun GradientPill(text: String, a: Atmos? = null, modifier: Modifier = Modifier, height: Dp = 54.dp, dark: Boolean = true, upper: Boolean = false,
                 enabled: Boolean = true, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.theme.cardTokens()
    val type = PulseTheme.type
    val atm = tk.active(a)
    val finish = tk.look.button
    val gloss = when (finish) { com.deb.pulse.ui.theme.ButtonFinish.Glossy -> 1.4f; com.deb.pulse.ui.theme.ButtonFinish.Flat -> 0f; else -> 1f }
    val h = rememberHaptics()
    val src = remember { MutableInteractionSource() }
    val s = if (enabled) pressScale(src) else 1f
    val t = fxTime()
    val stops = pillStops(atm)
    val ink = pillInk(stops, dark, tk.text.ink)
    val shine = tk.glass.shineGain
    Box(
        modifier.height(height).graphicsLayer { scaleX = s; scaleY = s }
            .drawWithCache {
                val r = size.height / 2
                val pill = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(r))) }
                tk.look.skin?.let { sk -> return@drawWithCache onDrawBehind { with(sk) { button(atm, enabled, s < 0.995f) } } }
                if (!enabled) return@drawWithCache onDrawBehind {
                    drawPath(pill, tk.glass.fill(0.08f))
                    drawPath(pill, tk.glass.line(0.16f), style = Stroke(1.dp.toPx()))
                }
                val body = Brush.horizontalGradient(stops)
                // v1.0.1 Glossy: a tighter, brighter cap that is gone before the label's x-height (label stays at AA)
                val top = if (gloss > 1f) Brush.verticalGradient(0f to Color.White.copy(alpha = (0.55f * shine).coerceAtMost(1f)), 0.36f to Color.White.copy(alpha = 0.0f))
                    else Brush.verticalGradient(0f to Color.White.copy(alpha = (0.42f * shine * gloss).coerceAtMost(1f)), 0.5f to Color.White.copy(alpha = 0.0f))
                // bloom inset so its blur ends inside the composable (no rectangular backdrop under a clipped parent)
                val inset = size.height * 0.22f
                val bloom = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(inset, inset * 1.2f, size.width - inset, size.height, CornerRadius(r))) }
                onDrawBehind {
                    if (gloss > 0f) glowPath(bloom, atm.glow, size.height * 0.12f, size.height * 0.2f, alpha = (0.35f + 0.25f * (1f - s) * 10f) * tk.glass.glowGain)
                    clipPath(pill) {
                        drawRect(body)
                        if (gloss > 0f) {
                            if (gloss <= 1f) drawRect(Brush.radialGradient(0f to Color.White.copy(alpha = 0.35f * shine), 1f to Color.Transparent, center = Offset(size.width * 0.2f, 0f), radius = size.width * 0.5f))
                            drawRect(top)
                            // v1.0.1 Glossy: a candy-like lower reflection under the top gloss
                            if (gloss > 1f) drawRect(Brush.verticalGradient(0.84f to Color.Transparent, 1f to Color.White.copy(alpha = 0.20f * shine)))
                            sheen(t.value, 4.6f, (if (gloss > 1f) 0.14f else 0.38f) * shine)
                        }
                    }
                    drawPath(pill, Color.White.copy(alpha = if (gloss > 0f) (0.35f * shine * gloss).coerceAtMost(1f) else 0.35f * shine), style = Stroke(1.dp.toPx()))
                }
            }
            .clip(Capsule)
            .semantics { role = Role.Button; if (!enabled) disabled() }
            .then(if (enabled) Modifier.clickable(interactionSource = src, indication = null) { h.click(); onClick() } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        val c = tk.look.skin?.buttonInk(atm, enabled) ?: if (enabled) ink else tk.text.tertiary
        val sk = tk.look.skin
        val base = (if (upper) T.Label.copy(fontSize = T.Label.fontSize * 1.12f) else type.button).copy(color = c, textAlign = TextAlign.Center)
        PillText(if (upper) text.uppercase() else sk?.controlLabel(text) ?: text, modifier = Modifier.padding(horizontal = 16.dp),
            style = sk?.controlStyle(base) ?: base)
    }
}

/**
 * v0.9 pill label. Always one line, never soft-wrapped: with the old `maxLines = 1` + default softWrap, a label wider
 * than the pill wrapped at its space ("+" / "ROUTINE") or mid-word ("EXERCISE" / "S") and the clipped second line
 * vanished, leaving a lone "+" pinned to the left. Now the label shrinks to fit (down to [PillMinScale] of its size)
 * and only ellipsizes past that.
 */
@Composable
internal fun PillText(text: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    val max = style.fontSize
    androidx.compose.foundation.text.BasicText(
        text, modifier, style = style.copy(lineHeight = androidx.compose.ui.unit.TextUnit.Unspecified),
        maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
        autoSize = if (max.isSp) androidx.compose.foundation.text.TextAutoSize.StepBased(minFontSize = max * PillMinScale, maxFontSize = max, stepSize = 0.25.sp) else null,
    )
}

/** Smallest shrink-to-fit scale a pill label may take before it ellipsizes. */
const val PillMinScale = 0.78f

/** Default horizontal padding inside a [GlassPill]. */
val PillPadH = 14.dp

/** Secondary action: frosted glass capsule; [accent] tints the label and a faint inner glow. */
@Composable
fun GlassPill(text: String, accent: Color = Color.Unspecified, modifier: Modifier = Modifier, height: Dp = 40.dp, upper: Boolean = false, padH: Dp = PillPadH,
              enabled: Boolean = true, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.theme.cardTokens()
    // v1.0: default label = primary text; an accent used as text is lifted to AA (readable) on light themes
    val ac = if (!enabled) tk.text.tertiary else if (accent == Color.Unspecified || accent == P.White) tk.text.primary else tk.readable(accent)
    val glowC = if (accent == Color.Unspecified) tk.text.primary else accent
    val h = rememberHaptics()
    val src = remember { MutableInteractionSource() }
    val s = pressScale(src)
    Box(
        modifier.height(height).graphicsLayer { scaleX = s; scaleY = s }
            .drawWithCache {
                val r = size.height / 2
                val pill = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(r))) }
                val border = Brush.verticalGradient(0f to tk.glass.line(0.30f), 1f to tk.glass.line(0.06f))
                onDrawBehind {
                    tk.look.skin?.run { if (pill(0f, enabled, glowC)) return@onDrawBehind }
                    clipPath(pill) {
                        drawRect(tk.glass.plate)
                        drawRect(Brush.verticalGradient(0f to tk.glass.fill(0.10f), 1f to tk.glass.fill(0.03f)))
                        if (enabled) drawRect(Brush.radialGradient(0f to glowC.copy(alpha = (0.22f + (1f - s) * 2f) * tk.glass.glowGain), 1f to Color.Transparent,
                            center = Offset(size.width / 2, size.height * 1.3f), radius = size.width * 0.6f))
                    }
                    drawPath(pill, border, style = Stroke(1.dp.toPx()))
                }
            }
            .clip(Capsule)
            .semantics { role = Role.Button; if (!enabled) disabled() }
            .then(if (enabled) Modifier.clickable(interactionSource = src, indication = null) { h.click(); onClick() } else Modifier)
            .padding(horizontal = padH),
        contentAlignment = Alignment.Center,
    ) {
        // single-glyph pills (stepper − / +) get a real glyph size instead of the 10.5 sp label style
        if (text.length == 1) Text(text, style = T.Mid.copy(fontSize = 20.sp, color = ac, fontWeight = androidx.compose.ui.text.font.FontWeight.Light), maxLines = 1, softWrap = false)
        else PillText(if (upper) text.uppercase() else text, glassPillStyle(upper).copy(color = ac, textAlign = TextAlign.Center))
    }
}

/** Label style a [GlassPill] uses (before colour), exposed so callers can measure whether a row of pills fits. */
fun glassPillStyle(upper: Boolean = false): androidx.compose.ui.text.TextStyle =
    if (upper) T.Label else T.Body.copy(fontSize = 14.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, letterSpacing = 0.1.sp)

/** Filter / choice chip: glass when off; gradient inner glow + bright hairline when selected (springs between). */
@Composable
fun GlassChip(text: String, selected: Boolean, color: Color = Color.Unspecified, modifier: Modifier = Modifier, upper: Boolean = false, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.theme.cardTokens()
    val color = tk.look.accent?.glow ?: if (color == Color.Unspecified) tk.brand.glow else color
    val h = rememberHaptics()
    val k = com.deb.pulse.ui.train.forced(if (selected) 1f else 0f, stiffness = 380f, damping = 0.7f)
    val sel = tk.readable(color)
    val src = remember { MutableInteractionSource() }
    val s = pressScale(src, 0.93f)
    Box(
        // v1.0: 48 dp touch target around the 34 dp chip
        modifier.height(48.dp)
            .semantics { role = Role.Button; this.selected = selected }
            .clickable(interactionSource = src, indication = null) { h.tick(); onClick() }
            .padding(vertical = 7.dp).graphicsLayer { scaleX = s; scaleY = s }
            .drawWithCache {
                val r = size.height / 2
                val pill = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(r))) }
                onDrawBehind {
                    tk.look.skin?.run { if (pill(k, true, color)) return@onDrawBehind }
                    clipPath(pill) {
                        drawRect(tk.glass.chipPlate)
                        drawRect(tk.glass.fill(0.05f))
                        if (k > 0.01f) {
                            if (!tk.dark) drawRect(sel.copy(alpha = k)) // v1.0 final: light themes get a solid selected fill
                            else {
                                drawRect(Brush.verticalGradient(0f to color.copy(alpha = 0.10f * k), 1f to color.copy(alpha = 0.55f * k)))
                                drawRect(Brush.radialGradient(0f to color.copy(alpha = 0.6f * k), 1f to Color.Transparent, center = Offset(size.width / 2, size.height * 1.25f), radius = size.width * 0.55f))
                            }
                        }
                    }
                    drawPath(pill, if (!tk.dark) lerp(tk.controlLine, sel, k) else lerp(tk.controlLine.copy(alpha = 0.6f), color.copy(alpha = 0.9f), k), style = Stroke(1.dp.toPx()))
                }
            }
            .clip(Capsule)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        // v0.8.2: [upper] = false keeps true case (model names), in a small sentence-case style instead of tracked caps.
        // selected: ink that reads on the chip's lit fill; idle: secondary text
        val on = if (!tk.dark) tk.inkOn(sel) else tk.text.primary
        if (upper) Text(text.uppercase(), style = T.Label.copy(color = lerp(tk.text.secondary, on, k)), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        else Text(text, style = PulseTheme.type.labelM.copy(fontSize = 13.sp, letterSpacing = 0.1.sp, color = lerp(tk.text.secondary, on, k)), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

/**
 * Ref 2 progress pill: gradient fill with drifting diagonal stripes and a sheen, label inside the bar. [fraction]
 * springs; the empty part of the track is dark glass.
 */
@Composable
fun StripeBar(fraction: Float, a: Atmos, modifier: Modifier = Modifier, label: String? = null, height: Dp = 30.dp) {
    val tk = PulseTheme.tokens
    val f = com.deb.pulse.ui.train.forced(fraction.coerceIn(0f, 1f), stiffness = 90f, damping = 0.78f)
    val t = fxTime()
    Box(modifier.fillMaxWidth().height(height).graphicsLayer().drawBehind {
        tk.look.skin?.run { if (track(f, a)) return@drawBehind }
        val r = CornerRadius(size.height * 0.32f)
        drawRoundRect(tk.glass.fill(0.06f), cornerRadius = r)
        drawRoundRect(a.deep.copy(alpha = 0.5f), cornerRadius = r)
        val w = (size.width * f).coerceAtLeast(if (f > 0f) size.height else 0f)
        if (w <= 0f) return@drawBehind
        val clip = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, w, size.height, r)) }
        glowPath(clip, a.glow, size.height * 0.15f, size.height * 0.5f, alpha = 0.45f * tk.glass.glowGain)
        clipPath(clip) {
            drawRect(Brush.horizontalGradient(listOf(a.mid, a.hi, lerp(a.hi, Color.White, 0.25f)), endX = w))
            stripes(t.value, tk.glass.shine(0.16f), size.height * 0.9f)
            drawRect(Brush.verticalGradient(0f to tk.glass.shine(0.28f), 0.5f to Color.Transparent))
            sheen(t.value, 3.8f, 0.35f * tk.glass.shineGain)
        }
    }, contentAlignment = Alignment.CenterStart) {
        if (label != null) Text(label, style = T.Label.copy(color = tk.look.skin?.meterInk() ?: if (f > 0.25f) tk.inkOn(a.hi) else tk.text.primary), modifier = Modifier.padding(start = 12.dp), maxLines = 1)
    }
}

/** Ref 5 "Golden hour" bar: dark → colour gradient fill with the value as a label inside, white on the dark end. */
@Composable
fun GradientMeter(fraction: Float, colors: List<Color>, modifier: Modifier = Modifier, label: String? = null, height: Dp = 46.dp) {
    val tk = PulseTheme.tokens
    val f = com.deb.pulse.ui.train.forced(fraction.coerceIn(0f, 1f), stiffness = 80f, damping = 0.8f)
    val t = fxTime()
    Box(modifier.fillMaxWidth().height(height).graphicsLayer().drawBehind {
        tk.look.skin?.run { if (meter(f, colors)) return@drawBehind }
        val r = CornerRadius(size.height * 0.36f)
        drawRoundRect(tk.glass.fill(0.06f), cornerRadius = r)
        drawRoundRect(tk.glass.line(0.08f), cornerRadius = r, style = Stroke(1.dp.toPx()))
        val w = size.width * f
        if (w < 2f) return@drawBehind
        val clip = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, w, size.height, r)) }
        clipPath(clip) {
            drawRect(Brush.horizontalGradient(colors, startX = 0f, endX = w))
            drawRect(Brush.verticalGradient(0f to tk.glass.shine(0.18f), 0.45f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.18f * tk.glass.shineGain)))
            sheen(t.value, 6f, 0.18f * tk.glass.shineGain)
        }
    }, contentAlignment = Alignment.CenterStart) {
        // the label sits on the fill's start stop when the bar is long enough, else on the track
        val labelC = tk.look.skin?.meterInk() ?: if (f > 0.3f && colors.isNotEmpty()) inkOnAll(listOf(colors.first()), tk.text.primary) else tk.text.primary
        if (label != null) Text(label, style = T.Mid.copy(color = labelC), modifier = Modifier.padding(start = 16.dp), maxLines = 1)
    }
}

/** Small inline gradient mini-bar (ref 5 "Cloud cover 23% ▬"). */
@Composable
fun MiniBar(fraction: Float, colors: List<Color>, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val f = com.deb.pulse.ui.train.forced(fraction.coerceIn(0f, 1f), stiffness = 90f)
    Canvas(modifier.size(52.dp, 6.dp)) {
        tk.look.skin?.run { if (bar(f, null)) return@Canvas }
        val r = CornerRadius(size.height / 2)
        drawRoundRect(tk.glass.fill(0.10f), cornerRadius = r)
        if (f > 0f) drawRoundRect(Brush.horizontalGradient(colors, endX = size.width * f), size = Size(size.width * f, size.height), cornerRadius = r)
    }
}

/** Frosted circular icon chip (ref 2 walker icon). */
@Composable
fun IconChip(modifier: Modifier = Modifier, size: Dp = 44.dp, tint: Color = Color.Unspecified, content: @Composable BoxScope.() -> Unit) {
    val tk = com.deb.pulse.ui.theme.cardTokens()
    val tint = if (tint == Color.Unspecified) tk.text.primary else tint
    Box(modifier.size(size).drawBehind {
        tk.look.skin?.run { if (chip(tint)) return@drawBehind }
        val r = this.size.minDimension / 2
        drawCircle(Brush.radialGradient(0f to tk.glass.fill(0.22f), 1f to tk.glass.fill(0.05f), center = Offset(r * 0.7f, r * 0.55f), radius = r * 1.3f))
        drawCircle(tint.copy(alpha = 0.10f))
        drawCircle(Brush.verticalGradient(0f to tk.glass.line(0.35f), 1f to tk.glass.line(0.05f)), style = Stroke(1.dp.toPx()))
    }, contentAlignment = Alignment.Center, content = content)
}

/**
 * Legacy toggle API (v0.5). v1.0 (review #8): one toggle app-wide, so this delegates to
 * [com.deb.pulse.ui.theme.GlassToggle] (52×32 visual in a 48 dp target, theme-brand track unless [a] is given,
 * ≥ 3:1 off outline, Switch semantics). Kept source-compatible; prefer the ui.theme one in new code.
 */
@Deprecated("Use com.deb.pulse.ui.theme.GlassToggle(checked, onCheckedChange)", ReplaceWith("com.deb.pulse.ui.theme.GlassToggle(on, onChange, modifier, a = a)"))
@Composable
fun GlassToggle(on: Boolean, a: Atmos? = null, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) =
    com.deb.pulse.ui.theme.GlassToggle(checked = on, onCheckedChange = onChange, modifier = modifier, a = a)

/** "‹ Today" glass back pill (ref 5). */
@Composable
fun BackPill(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.theme.cardTokens()
    val h = rememberHaptics()
    val src = remember { MutableInteractionSource() }
    val s = pressScale(src)
    Row(
        modifier.height(38.dp).graphicsLayer { scaleX = s; scaleY = s }.glass(Capsule, fill = 0.10f).clip(Capsule)
            .clickable(interactionSource = src, indication = null) { h.tick(); onClick() }.padding(start = 10.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(10.dp, 14.dp)) {
            val p = Path().apply { moveTo(size.width * 0.85f, 0f); lineTo(size.width * 0.15f, size.height / 2); lineTo(size.width * 0.85f, size.height) }
            drawPath(p, tk.text.primary, style = Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
        Text(text, style = T.Title.copy(fontSize = T.Title.fontSize * 0.95f, color = tk.text.primary))
    }
}
