package com.deb.pulse.ui.med

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import com.deb.pulse.med.BreathPhase
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.fx.fxTime
import com.deb.pulse.ui.fx.glowDot
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The breathing orb: a liquid glass sphere that fills on the inhale and empties on the exhale, exactly on the session
 * timeline ([scale] = [MedClock.orbScale] at the heard position). Around it a dashed session ring with a glass bead
 * riding it (ref 5), a soft bloom that swells with the breath, and a few slow motes drawn in towards the orb while
 * breathing in and released outwards breathing out. Everything is read in the draw phase only (no recomposition per
 * frame).
 */
@Composable
fun BreathOrb(
    a: Atmos,
    scale: State<Float>,
    progress: State<Float>,
    phase: State<BreathPhase?>,
    modifier: Modifier = Modifier,
    ring: Boolean = true,
    /** false = light only (bloom, ring, motes, halo): used behind the 3D body in body-scan mode. */
    sphere: Boolean = true,
) {
    val t = fxTime()
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    Canvas(modifier) {
        val s = scale.value
        val tt = t.value
        val c = Offset(size.width / 2, size.height / 2)
        val base = size.minDimension * 0.30f
        val r = base * s
        val fill = ((s - MedClock.LOW) / (MedClock.HIGH - MedClock.LOW)).coerceIn(0f, 1.2f)
        val ph = phase.value
        val holding = ph == BreathPhase.HOLD || ph == BreathPhase.HOLD_OUT

        // 1. bloom: wide, faint, swells with the breath
        drawCircle(Brush.radialGradient(
            0f to a.glow.copy(alpha = 0.20f + 0.18f * fill), 0.45f to a.mid.copy(alpha = 0.10f + 0.08f * fill), 1f to Color.Transparent,
            center = c, radius = base * (1.75f + 0.35f * fill)), base * (1.75f + 0.35f * fill), c)

        // 2. session ring: dashes, past ones lit, glass bead at the playhead
        if (ring) sessionRing(c, base * 1.40f, progress.value.coerceIn(0f, 1f), a, tk)

        // 3. motes drifting with the breath (in on inhale, out on exhale)
        for (i in 0 until 18) {
            val seed = i * 1.618f
            val ang = seed * 2.1f + tt * (0.05f + 0.012f * (i % 5))
            val rr = base * (1.02f + 0.30f * ((i * 37 % 11) / 11f)) * (1.05f + 0.22f * (1f - fill))
            val p = Offset(c.x + rr * cos(ang), c.y + rr * sin(ang))
            val tw = 0.35f + 0.65f * (0.5f + 0.5f * sin(tt * 0.7f + seed * 3f))
            drawCircle(a.hi.copy(alpha = 0.22f * tw), size.minDimension * (0.0035f + 0.002f * (i % 3)), p)
        }

        // 4. halo ring just outside the orb, brighter while holding
        drawCircle(a.hi.copy(alpha = if (holding) 0.38f else 0.16f), r * 1.10f, c, style = Stroke(size.minDimension * 0.0028f))

        if (!sphere) return@Canvas
        // 5. the orb body
        val orb = Path().apply { addOval(androidx.compose.ui.geometry.Rect(c.x - r, c.y - r, c.x + r, c.y + r)) }
        clipPath(orb) {
            drawCircle(Brush.radialGradient(
                0f to lerp(a.hi, tk.glass.shine(1f), 0.10f), 0.42f to a.mid, 0.85f to a.deep, 1f to a.deep.copy(alpha = 0.9f),
                center = Offset(c.x - r * 0.28f, c.y - r * 0.34f), radius = r * 1.55f), r, c)
            // liquid caustics: three soft colour fields turning slowly inside the glass
            for (k in 0 until 3) {
                val ang = tt * (0.16f + 0.05f * k) + k * 2.1f
                val p = Offset(c.x + r * 0.42f * cos(ang), c.y + r * 0.38f * sin(ang * 1.3f))
                val col = when (k) { 0 -> a.glow; 1 -> a.hi; else -> a.mid }
                drawCircle(Brush.radialGradient(0f to col.copy(alpha = 0.42f), 1f to Color.Transparent, center = p, radius = r * 0.85f),
                    r * 0.85f, p, blendMode = BlendMode.Screen)
            }
            // bottom inner glow (light pooling at the base of the sphere)
            drawCircle(Brush.radialGradient(0f to a.glow.copy(alpha = 0.55f), 1f to Color.Transparent, center = Offset(c.x, c.y + r * 1.05f), radius = r * 0.95f), r, c)
            // specular
            drawCircle(Brush.radialGradient(0f to tk.glass.shine(0.55f), 1f to Color.Transparent,
                center = Offset(c.x - r * 0.38f, c.y - r * 0.46f), radius = r * 0.42f), r, c)
        }
        // rim: lit from the top, dark at the bottom
        drawCircle(Brush.verticalGradient(0f to tk.glass.shine(0.45f), 0.5f to tk.glass.shine(0.08f), 1f to a.glow.copy(alpha = 0.35f),
            startY = c.y - r, endY = c.y + r), r, c, style = Stroke(size.minDimension * 0.0032f))
    }
}

private fun DrawScope.sessionRing(c: Offset, rad: Float, p: Float, a: Atmos, tk: com.deb.pulse.ui.theme.PulseTokens) {
    val n = 96
    val dash = size.minDimension * 0.0042f
    for (i in 0 until n) {
        val f = i / n.toFloat()
        val ang = (f * 360f - 90f) / 180f * PI.toFloat()
        val o = Offset(c.x + rad * cos(ang), c.y + rad * sin(ang))
        val lit = f <= p
        drawCircle(if (lit) a.hi.copy(alpha = 0.75f) else tk.glass.line(0.13f), if (i % 8 == 0) dash * 1.15f else dash * 0.7f, o)
    }
    val ang = (p * 360f - 90f) / 180f * PI.toFloat()
    val b = Offset(c.x + rad * cos(ang), c.y + rad * sin(ang))
    val br = size.minDimension * 0.022f
    glowDot(b, br, a.glow.copy(alpha = 0.7f), br * 1.6f)
    drawCircle(Brush.radialGradient(0f to tk.glass.shine(0.95f), 0.6f to a.hi.copy(alpha = 0.85f), 1f to a.mid, center = Offset(b.x - br * 0.3f, b.y - br * 0.35f), radius = br * 1.3f), br, b)
    drawCircle(tk.glass.shine(0.6f), br, b, style = Stroke(size.minDimension * 0.002f))
}

/** Small static/idle orb for cards and the preparing screen. [fill] 0..1. */
@Composable
fun MiniOrb(a: Atmos, modifier: Modifier = Modifier, breathe: Boolean = true) {
    val t = fxTime()
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    Canvas(modifier) {
        val k = if (breathe) 0.5f + 0.5f * sin(t.value * (2 * PI.toFloat() / 10f)) else 0.6f
        tk.look.skin?.run { if (orb(k, a)) return@Canvas }
        val c = Offset(size.width / 2, size.height / 2)
        val base = size.minDimension * 0.34f
        val r = base * (0.82f + 0.16f * k)
        drawCircle(Brush.radialGradient(0f to a.glow.copy(alpha = 0.30f + 0.15f * k), 1f to Color.Transparent, center = c, radius = base * 1.45f), base * 1.45f, c)
        drawCircle(Brush.radialGradient(0f to lerp(a.hi, tk.glass.shine(1f), 0.12f), 0.5f to a.mid, 1f to a.deep, center = Offset(c.x - r * 0.3f, c.y - r * 0.35f), radius = r * 1.5f), r, c)
        drawCircle(Brush.radialGradient(0f to tk.glass.shine(0.5f), 1f to Color.Transparent, center = Offset(c.x - r * 0.38f, c.y - r * 0.45f), radius = r * 0.45f), r, c)
        drawCircle(tk.glass.shine(0.28f), r, c, style = Stroke(size.minDimension * 0.012f))
    }
}

/** Thin glass ring arc for progress (preparing screen). */
fun DrawScope.progressArc(f: Float, a: Atmos, stroke: Float, tk: com.deb.pulse.ui.theme.PulseTokens = com.deb.pulse.ui.theme.Presets.PulseDefault) {
    val inset = stroke
    val sz = Size(size.width - inset * 2, size.height - inset * 2)
    drawArc(tk.glass.line(0.10f), 0f, 360f, false, Offset(inset, inset), sz, style = Stroke(stroke))
    drawArc(Brush.sweepGradient(listOf(a.mid, a.hi, a.glow, a.mid)), -90f, 360f * f.coerceIn(0f, 1f), false, Offset(inset, inset), sz,
        style = Stroke(stroke, cap = StrokeCap.Round))
}
