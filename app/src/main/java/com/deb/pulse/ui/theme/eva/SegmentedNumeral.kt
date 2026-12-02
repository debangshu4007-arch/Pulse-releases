package com.deb.pulse.ui.theme.eva

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp

/**
 * Seven-segment digital numerals for EVA hero metrics, drawn as geometry (crisp at every size, no font needed; the
 * DSEG7 font hook is the text-based alternative). Unlit "ghost" segments sit behind the lit ones at low alpha, like
 * a real LCD/VFD readout. Supports 0-9, '.', ',', ':', '-' and space; any other character (units, letters) is not
 * drawn here and belongs in the unit text next to it.
 */
object Seg7 {
    // bit order: a (top), b (top-right), c (bottom-right), d (bottom), e (bottom-left), f (top-left), g (middle)
    private const val A = 1; private const val B = 2; private const val C = 4; private const val D = 8
    private const val E = 16; private const val F = 32; private const val G = 64
    const val ALL = 127

    val digits: Map<Char, Int> = mapOf(
        '0' to (A or B or C or D or E or F), '1' to (B or C), '2' to (A or B or G or E or D), '3' to (A or B or G or C or D),
        '4' to (F or G or B or C), '5' to (A or F or G or C or D), '6' to (A or F or G or E or C or D), '7' to (A or B or C),
        '8' to ALL, '9' to (A or B or C or D or F or G), '-' to G, ' ' to 0,
    )

    fun mask(c: Char): Int? = digits[c]
    fun isLit(mask: Int, segment: Int) = mask and (1 shl segment) != 0

    /** True when every character of [s] can be drawn as segments. */
    fun supports(s: String): Boolean = s.isNotEmpty() && s.all { it in digits || it == '.' || it == ',' || it == ':' }

    /** Advance width of one character, as a fraction of the numeral height. */
    fun advance(c: Char): Float = when (c) { '.', ',' -> 0.20f; ':' -> 0.24f; else -> 0.62f }

    /** Total width in px of [s] drawn at height [h]. */
    fun width(s: String, h: Float): Float = s.sumOf { advance(it).toDouble() }.toFloat() * h
}

/** Draws [text] as seven-segment numerals at the top-left of the draw area, [h] px tall. */
fun DrawScope.drawSegments(text: String, h: Float, color: Color, ghost: Color, origin: Offset = Offset.Zero, slant: Float = 0.08f) {
    var x = origin.x
    val t = h * 0.105f                       // segment thickness
    val dw = h * 0.50f                       // digit body width
    val half = h / 2f
    fun skew(px: Float, py: Float) = Offset(px + (h - (py - origin.y)) * slant, py)
    fun horiz(x0: Float, y: Float, w: Float, c: Color) {
        val q = t / 2f
        val p = polygon(listOf(skew(x0 + q, y), skew(x0 + q * 2, y - q), skew(x0 + w - q * 2, y - q), skew(x0 + w - q, y),
            skew(x0 + w - q * 2, y + q), skew(x0 + q * 2, y + q)))
        drawPath(p, c)
    }
    fun vert(x: Float, y0: Float, l: Float, c: Color) {
        val q = t / 2f
        val p = polygon(listOf(skew(x, y0 + q), skew(x + q, y0 + q * 2), skew(x + q, y0 + l - q * 2), skew(x, y0 + l - q),
            skew(x - q, y0 + l - q * 2), skew(x - q, y0 + q * 2)))
        drawPath(p, c)
    }
    for (ch in text) {
        val adv = Seg7.advance(ch) * h
        val m = Seg7.mask(ch)
        val y0 = origin.y
        when {
            m != null -> {
                val l = x + t / 2f; val r = x + dw - t / 2f
                fun seg(i: Int, draw: (Color) -> Unit) {
                    val lit = Seg7.isLit(m, i)
                    if (lit) draw(color) else if (ghost.alpha > 0f) draw(ghost)
                }
                seg(0) { horiz(x, y0 + t / 2f, dw, it) }
                seg(1) { vert(r, y0 + t / 2f, half - t / 2f, it) }
                seg(2) { vert(r, y0 + half, half - t / 2f, it) }
                seg(3) { horiz(x, y0 + h - t / 2f, dw, it) }
                seg(4) { vert(l, y0 + half, half - t / 2f, it) }
                seg(5) { vert(l, y0 + t / 2f, half - t / 2f, it) }
                seg(6) { horiz(x, y0 + half, dw, it) }
            }
            ch == '.' || ch == ',' -> {
                val s = t * 1.15f
                val p = skew(x + adv * 0.25f, y0 + h - s)
                drawRect(color, topLeft = Offset(p.x, y0 + h - s), size = androidx.compose.ui.geometry.Size(s, s))
            }
            ch == ':' -> {
                val s = t * 1.15f
                for (fy in listOf(0.30f, 0.70f)) {
                    val p = skew(x + adv * 0.25f, y0 + h * fy)
                    drawRect(color, topLeft = Offset(p.x, y0 + h * fy - s / 2f), size = androidx.compose.ui.geometry.Size(s, s))
                }
            }
        }
        x += adv
    }
}

/**
 * Seven-segment numeral composable. [text] must satisfy [Seg7.supports]; callers fall back to their normal Text
 * otherwise. Reads as [text] to TalkBack.
 */
@Composable
fun SegmentedNumeral(text: String, height: Dp, color: Color = EvaPalette.Amber, modifier: Modifier = Modifier,
                     ghost: Color = color.copy(alpha = 0.07f)) {
    val d = LocalDensity.current
    val hPx = with(d) { height.toPx() }
    val wPx = Seg7.width(text, hPx) + hPx * 0.08f
    Canvas(modifier.width(with(d) { wPx.toDp() }).height(height).semantics { contentDescription = text }) {
        drawSegments(text, size.height, color, ghost)
    }
}
