package com.deb.pulse.ui.theme.eva

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.theme.GlassTokens
import com.deb.pulse.ui.theme.PanelPainter
import kotlin.math.min
import com.deb.pulse.ui.theme.eva.EvaPalette as E

/**
 * The EVA card painter ([PanelPainter] hook, PanelSpec.painter): every glass surface is drawn as a solid instrument
 * panel inside its own bounds (redo 29 Oct, target brief p001: heavy frames, not hairlines on black).
 *  - large (>= 140 x 90 dp): warm near-black fill + faint CRT scanlines, 2 dp amber outer frame with chamfered
 *    top-left / bottom-right corners, an inner hairline (double border), solid corner wedges, chevron bands in the cuts,
 *    a calibration ruler along the bottom, a hash strip on the top edge and a tick column on the left edge.
 *  - medium (>= 44 dp tall): 1.5 dp frame + inner hairline + wedges.
 *  - small (pills, chips, knobs): 1.2 dp outline, 4 dp chamfers.
 * A pressed card (glow amount above [ACTIVE]) gets a crisp amber halo; nothing else glows.
 */
object EvaPanel : PanelPainter {
    const val ACTIVE = 0.85f

    enum class Tier { Small, Medium, Large }

    fun tier(wDp: Float, hDp: Float): Tier = when {
        wDp >= 140f && hDp >= 90f -> Tier.Large
        hDp >= 44f && wDp >= 72f -> Tier.Medium
        else -> Tier.Small
    }

    /** Inset (dp) of the inner hairline from the card edge; card headers align their tab to it. */
    const val INNER_DP = 5f

    override fun DrawScope.paint(path: Path, size: Size, a: Atmos?, glow: Float, g: GlassTokens) {
        val t = tier(size.width / density, size.height / density)
        val active = glow > ACTIVE
        when (t) {
            Tier.Large -> drawInstrumentPanel(fill = g.base, cutDp = 12f, strokeDp = 2f, active = active, dressing = true)
            Tier.Medium -> drawInstrumentPanel(fill = g.base, cutDp = 8f, strokeDp = 1.5f, active = active, dressing = false)
            Tier.Small -> {
                val sw = 1.2.dp.toPx()
                val c = min(4.dp.toPx(), min(size.width, size.height) / 4f)
                val pts = chamferPoints(size.width, size.height, c, sw / 2f)
                drawPath(polygon(chamferPoints(size.width, size.height, c)), g.base)
                if (active) drawPath(polygon(pts), E.Amber.copy(alpha = 0.22f), style = Stroke(sw * 4f))
                drawPath(polygon(pts), E.Amber.copy(alpha = if (active) 1f else 0.85f), style = Stroke(sw))
            }
        }
    }
}

/**
 * The heavy instrument frame (cards, sheets' cards, the primary button and dock reuse parts of it). Draws inside the
 * current bounds only.
 */
fun DrawScope.drawInstrumentPanel(fill: androidx.compose.ui.graphics.Color, cutDp: Float, strokeDp: Float, active: Boolean, dressing: Boolean,
                                  line: androidx.compose.ui.graphics.Color = E.Amber) {
    val w = size.width; val h = size.height
    val cut = min(cutDp.dp.toPx(), min(w, h) / 3f)
    val sw = strokeDp.dp.toPx()
    val hair = 1.dp.toPx()
    val outer = polygon(chamferPoints(w, h, cut))
    drawPath(outer, fill)
    if (dressing) clipPath(outer) { drawScanlines(line, 0.028f) }

    val inIns = EvaPanel.INNER_DP.dp.toPx()
    // inner hairline: the second line of the double border
    drawPath(polygon(chamferPoints(w, h, cut, inIns)), line.copy(alpha = if (dressing) 0.42f else 0.30f), style = Stroke(hair))
    // outer frame
    val framePts = chamferPoints(w, h, cut, sw / 2f)
    if (active) drawPath(polygon(framePts), line.copy(alpha = 0.24f), style = Stroke(sw * 3.5f))
    drawPath(polygon(framePts), line, style = Stroke(sw))

    // solid corner wedges on the square corners (top-end, bottom-start)
    val wd = (if (dressing) 11f else 7f).dp.toPx()
    drawPath(polygon(listOf(Offset(w - wd, 0f), Offset(w, 0f), Offset(w, wd))), line)
    drawPath(polygon(listOf(Offset(0f, h - wd), Offset(wd, h), Offset(0f, h))), line)
    // chevron bands inside the cut corners: a solid strip parallel to each chamfer, between the two border lines
    val b0 = sw * 0.9f; val b1 = inIns - hair * 0.6f
    if (b1 > b0) {
        val k = 0.4142f // tan(22.5°): offsets of a 45° chamfer's parallel line
        fun band(p0: Float, p1: Float): List<Offset> = listOf(
            Offset(p0, cut + p0 * k), Offset(cut + p0 * k, p0), Offset(cut + p1 * k, p1), Offset(p1, cut + p1 * k))
        drawPath(polygon(band(b0, b1)), line.copy(alpha = 0.9f))
        drawPath(polygon(band(b0, b1).map { Offset(w - it.x, h - it.y) }), line.copy(alpha = 0.9f))
    }
    if (!dressing) return

    // calibration ruler along the bottom, inside the inner hairline (left 40 %), majors every 5th
    val step = 4.dp.toPx()
    val baseY = h - inIns - hair
    val x0 = inIns + 12.dp.toPx(); val x1 = (w * 0.42f).coerceAtLeast(x0 + step * 5)
    calibrationTicks(x0, x1, step).forEach { (x, major) ->
        val th = if (major) 5.dp.toPx() else 2.5.dp.toPx()
        drawLine(line.copy(alpha = if (major) 0.85f else 0.5f), Offset(x, baseY), Offset(x, baseY - th), hair)
    }
    // short ruler on the right half too (sparser), ending before the bottom-end chamfer
    val r0 = w * 0.62f; val r1 = w - cut - inIns - 6.dp.toPx()
    if (r1 > r0 + step * 5) calibrationTicks(r0, r1, step * 1.5f, 4).forEach { (x, major) ->
        drawLine(line.copy(alpha = if (major) 0.7f else 0.35f), Offset(x, baseY), Offset(x, baseY - if (major) 4.dp.toPx() else 2.dp.toPx()), hair)
    }
    // hash strip on the top edge, left of the top-end wedge: slanted solid blocks between the two border lines
    val hy0 = sw; val hy1 = inIns - hair
    if (w > 200.dp.toPx() && hy1 > hy0) {
        val hw = 3.dp.toPx(); val gap = 3.dp.toPx(); val n = 8
        var x = w - wd - 10.dp.toPx() - n * (hw + gap)
        repeat(n) {
            drawPath(polygon(listOf(Offset(x + (hy1 - hy0), hy0), Offset(x + (hy1 - hy0) + hw, hy0), Offset(x + hw, hy1), Offset(x, hy1))), line.copy(alpha = 0.85f))
            x += hw + gap
        }
    }
    // tick column on the left edge (between the border lines), around the vertical middle
    val tx0 = sw * 0.9f; val tx1 = inIns - hair
    if (h > 110.dp.toPx() && tx1 > tx0) {
        val cy = h * 0.5f; val p = 4.dp.toPx()
        for (i in -3..3) drawLine(line.copy(alpha = if (i == 0) 0.95f else 0.55f), Offset(tx0, cy + i * p), Offset(if (i == 0) tx1 + 3.dp.toPx() else tx1, cy + i * p), hair, StrokeCap.Butt)
    }
}
