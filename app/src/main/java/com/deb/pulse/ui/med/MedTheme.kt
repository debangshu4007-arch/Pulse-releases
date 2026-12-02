package com.deb.pulse.ui.med

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.SoundPreset
import com.deb.pulse.ui.fx.Atmos
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * v0.9 meditation palettes. Every mode gets its own night-sky atmosphere (calmer and darker than the metric heroes:
 * low-saturation deep fields, one luminous core), so a session never looks like a dashboard.
 */
object MedTheme {
    // v1.0: the palettes live in the theme tokens (tk.atmos.med*), re-toned per preset by ThemeFactory. These statics are
    // the Pulse preset's values, kept for pure (non-Compose) callers and tests; screens use [of] with the active tokens.
    private val pulse get() = com.deb.pulse.ui.theme.Presets.PulseDefault.atmos
    /** Calm: violet dusk into teal. */
    val Calm: Atmos get() = pulse.medCalm
    /** Focus: clear glacier blue. */
    val Focus: Atmos get() = pulse.medFocus
    /** Sleep: deepest indigo, almost no light. */
    val Sleep: Atmos get() = pulse.medSleep
    /** Recovery: sea-glass green. */
    val Recovery: Atmos get() = pulse.medRecovery
    /** Box breathing: cool cyan. */
    val Box: Atmos get() = pulse.medBox
    /** Body scan: the X-ray indigo of the 3D body. */
    val Scan: Atmos get() = pulse.xray
    /** Open timer: warm candle amber on black. */
    val Open: Atmos get() = pulse.medOpen
    /** Meditation home hero: aurora (violet + teal). */
    val Home: Atmos get() = pulse.medHome

    /** The mode's palette in the given theme (v1.0: follows the active preset; AA guaranteed by ThemeFactory). */
    fun of(tk: com.deb.pulse.ui.theme.PulseTokens, m: MedMode): Atmos = when (m) {
        MedMode.CALM -> tk.atmos.medCalm; MedMode.FOCUS -> tk.atmos.medFocus; MedMode.SLEEP -> tk.atmos.medSleep
        MedMode.RECOVERY -> tk.atmos.medRecovery; MedMode.BOX -> tk.atmos.medBox; MedMode.BODY_SCAN -> tk.atmos.xray; MedMode.OPEN -> tk.atmos.medOpen
    }

    /** Pulse-preset palette (pure callers / tests). Screens: [medAtmos]. */
    fun of(m: MedMode): Atmos = when (m) {
        MedMode.CALM -> Calm; MedMode.FOCUS -> Focus; MedMode.SLEEP -> Sleep; MedMode.RECOVERY -> Recovery
        MedMode.BOX -> Box; MedMode.BODY_SCAN -> Scan; MedMode.OPEN -> Open
    }

    /** Short line under the mode name on its card. */
    fun blurb(m: MedMode): String = when (m) {
        MedMode.CALM -> "Long exhales, slow settling"
        MedMode.FOCUS -> "Steady breath, clear head"
        MedMode.SLEEP -> "The voice slowly leaves the room"
        MedMode.RECOVERY -> "Cyclic sighs for a heavy day"
        MedMode.BOX -> "Four even sides"
        MedMode.BODY_SCAN -> "Head to toe on your 3D body"
        MedMode.OPEN -> "Bells, then silence"
    }

    /** Card order on the home screen. */
    val ORDER = listOf(MedMode.CALM, MedMode.FOCUS, MedMode.SLEEP, MedMode.RECOVERY, MedMode.BOX, MedMode.BODY_SCAN, MedMode.OPEN)

    fun soundLabel(p: SoundPreset): String = p.label
}

/** The mode's palette in the active theme. */
@androidx.compose.runtime.Composable
@androidx.compose.runtime.ReadOnlyComposable
fun medAtmos(m: MedMode): Atmos = MedTheme.of(com.deb.pulse.ui.PulseTheme.tokens, m)

/** Small line glyph per mode, drawn in [c] inside the current DrawScope (animated by [t] seconds). */
fun DrawScope.modeGlyph(m: MedMode, c: Color, t: Float, stroke: Float) {
    val w = size.width; val h = size.height; val cx = w / 2; val cy = h / 2; val r = minOf(w, h) / 2
    val st = Stroke(stroke, cap = StrokeCap.Round)
    when (m) {
        MedMode.CALM -> {
            // two soft breathing rings
            val k = 0.5f + 0.5f * sin(t * 0.9f)
            drawCircle(c.copy(alpha = 0.35f), r * (0.62f + 0.18f * k), Offset(cx, cy), style = st)
            drawCircle(c, r * (0.36f + 0.10f * k), Offset(cx, cy), style = st)
        }
        MedMode.FOCUS -> {
            drawCircle(c.copy(alpha = 0.35f), r * 0.82f, Offset(cx, cy), style = st)
            drawCircle(c, r * 0.46f, Offset(cx, cy), style = st)
            drawCircle(c, r * 0.12f, Offset(cx, cy))
        }
        MedMode.SLEEP -> {
            // crescent
            val p = Path().apply {
                addArc(androidx.compose.ui.geometry.Rect(cx - r * 0.7f, cy - r * 0.7f, cx + r * 0.7f, cy + r * 0.7f), 60f, 240f)
            }
            drawPath(p, c, style = st)
            drawCircle(c.copy(alpha = 0.6f + 0.4f * sin(t * 1.3f).coerceAtLeast(0f)), stroke * 0.8f, Offset(cx + r * 0.62f, cy - r * 0.52f))
        }
        MedMode.RECOVERY -> {
            // wave
            val p = Path()
            val n = 28
            for (i in 0..n) {
                val x = cx - r * 0.85f + 1.7f * r * i / n
                val y = cy + r * 0.28f * sin(i / n.toFloat() * 2 * PI.toFloat() + t * 1.2f)
                if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
            }
            drawPath(p, c, style = st)
        }
        MedMode.BOX -> {
            val s = r * 1.15f
            drawRoundRect(c, Offset(cx - s / 2, cy - s / 2), Size(s, s), androidx.compose.ui.geometry.CornerRadius(s * 0.18f), style = st)
            // dot tracing the square
            val ph = (t / 4f) % 4f; val side = ph.toInt(); val f = ph - side
            val (x, y) = when (side) { 0 -> (cx - s / 2 + s * f) to (cy - s / 2); 1 -> (cx + s / 2) to (cy - s / 2 + s * f); 2 -> (cx + s / 2 - s * f) to (cy + s / 2); else -> (cx - s / 2) to (cy + s / 2 - s * f) }
            drawCircle(c, stroke * 1.3f, Offset(x, y))
        }
        MedMode.BODY_SCAN -> {
            // little figure with a scan line
            drawCircle(c, r * 0.18f, Offset(cx, cy - r * 0.6f), style = st)
            drawLine(c, Offset(cx, cy - r * 0.4f), Offset(cx, cy + r * 0.25f), stroke, StrokeCap.Round)
            drawLine(c, Offset(cx - r * 0.42f, cy - r * 0.18f), Offset(cx + r * 0.42f, cy - r * 0.18f), stroke, StrokeCap.Round)
            drawLine(c, Offset(cx, cy + r * 0.25f), Offset(cx - r * 0.3f, cy + r * 0.8f), stroke, StrokeCap.Round)
            drawLine(c, Offset(cx, cy + r * 0.25f), Offset(cx + r * 0.3f, cy + r * 0.8f), stroke, StrokeCap.Round)
            val sy = cy - r * 0.85f + r * 1.7f * ((t * 0.25f) % 1f)
            drawLine(c.copy(alpha = 0.55f), Offset(cx - r * 0.75f, sy), Offset(cx + r * 0.75f, sy), stroke * 0.7f, StrokeCap.Round)
        }
        MedMode.OPEN -> {
            // bell
            val p = Path().apply {
                moveTo(cx - r * 0.55f, cy + r * 0.4f)
                cubicTo(cx - r * 0.5f, cy - r * 0.1f, cx - r * 0.45f, cy - r * 0.62f, cx, cy - r * 0.62f)
                cubicTo(cx + r * 0.45f, cy - r * 0.62f, cx + r * 0.5f, cy - r * 0.1f, cx + r * 0.55f, cy + r * 0.4f)
                close()
            }
            drawPath(p, c, style = st)
            val k = (sin(t * 1.1f) * 0.5f + 0.5f)
            drawArc(c.copy(alpha = 0.5f * k), -60f, 120f, false, Offset(cx - r * 0.9f, cy - r * 0.9f), Size(r * 1.8f, r * 1.8f), style = st)
            drawCircle(c, stroke * 1.1f, Offset(cx, cy + r * 0.58f))
        }
    }
}

/** Point on a circle (degrees, 0 = 12 o'clock, clockwise). */
internal fun polar(c: Offset, r: Float, deg: Float): Offset {
    val a = (deg - 90f) / 180f * PI.toFloat()
    return Offset(c.x + r * cos(a), c.y + r * sin(a))
}
