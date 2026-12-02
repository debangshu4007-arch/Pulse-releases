package com.deb.pulse.ui.theme.eva

import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.min

/**
 * EVA console panel: a clipped-corner frame drawn INSIDE the card's existing bounds (no layout change). Top-left and
 * bottom-right corners are chamfered; the other two carry small solid corner wedges; a calibration tick strip runs
 * along the inside of the bottom edge; optional alignment crosses sit at the mid-height of both sides. Outlines are
 * thin and flat; a crisp halo appears only for [ConsoleFrameStyle.alert] / [ConsoleFrameStyle.active].
 */
@Immutable
data class ConsoleFrameStyle(
    val line: Color = EvaPalette.Amber,
    val fill: Color = EvaPalette.Black,
    val cut: Dp = 10.dp,
    val stroke: Dp = 1.dp,
    val wedge: Dp = 7.dp,
    val ticks: Boolean = true,
    val marks: Boolean = false,
    /** Warning / critical: outline turns [EvaPalette.Red] with a crisp 3 dp halo. */
    val alert: Boolean = false,
    /** Focused / pressed / selected: the same halo in [line]. */
    val active: Boolean = false,
    /** Alpha of the outline (the card frame is a quiet structure; selected / alert frames go to 1). */
    val lineAlpha: Float = 0.85f,
) {
    val outline: Color get() = if (alert) EvaPalette.Red else line
}

/** Corner set of a chamfered rectangle. */
enum class Chamfer { TopStart, TopEnd, BottomEnd, BottomStart }

/**
 * Vertices (clockwise from top-left) of a rectangle [w] x [h] inset by [inset] with [cut] chamfers at [corners].
 * Pure geometry, unit-tested: every point lies inside [0, w] x [0, h].
 */
fun chamferPoints(w: Float, h: Float, cut: Float, inset: Float = 0f, corners: Set<Chamfer> = setOf(Chamfer.TopStart, Chamfer.BottomEnd)): List<Offset> {
    val l = inset; val t = inset; val r = w - inset; val b = h - inset
    val c = cut.coerceIn(0f, min(r - l, b - t) / 2f)
    val out = ArrayList<Offset>(8)
    if (Chamfer.TopStart in corners) { out += Offset(l, t + c); out += Offset(l + c, t) } else out += Offset(l, t)
    if (Chamfer.TopEnd in corners) { out += Offset(r - c, t); out += Offset(r, t + c) } else out += Offset(r, t)
    if (Chamfer.BottomEnd in corners) { out += Offset(r, b - c); out += Offset(r - c, b) } else out += Offset(r, b)
    if (Chamfer.BottomStart in corners) { out += Offset(l + c, b); out += Offset(l, b - c) } else out += Offset(l, b)
    return out
}

internal fun polygon(points: List<Offset>): Path = Path().apply {
    points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) }
    close()
}

/** Clipped-corner shape (for clip / press ripple bounds / click areas that must match the console frame). */
class ClippedCornerShape(private val cut: Dp = 10.dp, private val corners: Set<Chamfer> = setOf(Chamfer.TopStart, Chamfer.BottomEnd)) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val c = with(density) { cut.toPx() }
        val cs = if (layoutDirection == LayoutDirection.Rtl) corners.map { mirror(it) }.toSet() else corners
        return Outline.Generic(polygon(chamferPoints(size.width, size.height, c, 0f, cs)))
    }
    private fun mirror(c: Chamfer) = when (c) {
        Chamfer.TopStart -> Chamfer.TopEnd; Chamfer.TopEnd -> Chamfer.TopStart
        Chamfer.BottomEnd -> Chamfer.BottomStart; Chamfer.BottomStart -> Chamfer.BottomEnd
    }
    override fun equals(other: Any?) = other is ClippedCornerShape && other.cut == cut && other.corners == corners
    override fun hashCode() = cut.hashCode() * 31 + corners.hashCode()
}

/**
 * Tick positions (x, from the left) of a calibration strip spanning [start]..[end] every [step] px; every
 * [majorEvery]-th tick is major. Pure, unit-tested.
 */
fun calibrationTicks(start: Float, end: Float, step: Float, majorEvery: Int = 5): List<Pair<Float, Boolean>> {
    if (step <= 0f || end <= start) return emptyList()
    val n = ((end - start) / step).toInt()
    return (0..n).map { i -> (start + i * step) to (i % majorEvery == 0) }
}

/** Draws the full console frame into the current draw bounds. */
fun DrawScope.drawConsoleFrame(s: ConsoleFrameStyle) {
    val sw = s.stroke.toPx()
    val cut = s.cut.toPx()
    val w = size.width; val h = size.height
    if (w < cut * 3 || h < cut * 3) return
    val pts = chamferPoints(w, h, cut, sw / 2f)
    val path = polygon(pts)
    if (s.fill.alpha > 0f) drawPath(polygon(chamferPoints(w, h, cut)), s.fill)
    val col = s.outline
    if (s.alert || s.active) drawPath(path, col.copy(alpha = 0.22f), style = Stroke(sw * 4f)) // crisp halo, no blur
    drawPath(path, col.copy(alpha = if (s.alert || s.active) 1f else s.lineAlpha), style = Stroke(sw))

    // solid corner wedges (top-end, bottom-start): small right triangles hugging the frame corners
    val wd = s.wedge.toPx()
    val ins = sw * 2.5f
    drawPath(polygon(listOf(Offset(w - ins - wd, ins), Offset(w - ins, ins), Offset(w - ins, ins + wd))), col)
    drawPath(polygon(listOf(Offset(ins, h - ins - wd), Offset(ins + wd, h - ins), Offset(ins, h - ins))), col)
    // chamfer accents: a short parallel stroke inside each cut corner
    val a = cut * 0.55f; val o = sw * 3.5f
    drawLine(col, Offset(o, cut + o * 0.3f + a * 0.2f), Offset(cut + o * 0.3f + a * 0.2f, o), sw * 1.6f, StrokeCap.Butt)
    drawLine(col, Offset(w - o, h - cut - o * 0.3f - a * 0.2f), Offset(w - cut - o * 0.3f - a * 0.2f, h - o), sw * 1.6f, StrokeCap.Butt)

    if (s.ticks) {
        val step = 4.dp.toPx()
        val y = h - sw * 3f
        val start = w * 0.56f; val end = w - cut - 6.dp.toPx()
        calibrationTicks(start, end, step).forEach { (x, major) ->
            val th = if (major) 5.dp.toPx() else 2.5.dp.toPx()
            drawLine(col.copy(alpha = if (major) 0.75f else 0.45f), Offset(x, y), Offset(x, y - th), sw)
        }
    }
    if (s.marks) {
        val m = 4.dp.toPx(); val x0 = sw * 4f + m; val x1 = w - sw * 4f - m; val y = h / 2f
        for (x in listOf(x0, x1)) {
            drawLine(col.copy(alpha = 0.7f), Offset(x - m, y), Offset(x + m, y), sw)
            drawLine(col.copy(alpha = 0.7f), Offset(x, y - m), Offset(x, y + m), sw)
        }
    }
}

/** [drawConsoleFrame] behind the content, inside the element's own bounds. */
fun Modifier.consoleFrame(style: ConsoleFrameStyle = ConsoleFrameStyle()): Modifier = this.drawWithCache {
    onDrawBehind { drawConsoleFrame(style) }
}

/**
 * A horizontal calibration ruler from [from] to [to] (x), baseline at [y]: minor ticks every [step], major ticks
 * (taller) every [majorEvery]-th. Used for header rulers and chart baselines.
 */
fun DrawScope.drawCalibrationRuler(from: Float, to: Float, y: Float, color: Color, step: Float = 4.dp.toPx(), majorEvery: Int = 5,
                                   minor: Float = 3.dp.toPx(), major: Float = 6.dp.toPx(), up: Boolean = true) {
    val sw = 1.dp.toPx()
    drawLine(color.copy(alpha = color.alpha * 0.8f), Offset(from, y), Offset(to, y), sw)
    calibrationTicks(from, to, step, majorEvery).forEach { (x, big) ->
        val l = if (big) major else minor
        drawLine(color.copy(alpha = color.alpha * (if (big) 1f else 0.6f)), Offset(x, y), Offset(x, if (up) y - l else y + l), sw)
    }
}
