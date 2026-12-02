package com.deb.pulse.ui.theme.eva

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Block-step scales (brief: "BLOCK-STEP SCALE / DENSE DIAGNOSTIC BARS"): a value shown as discrete blocks rather than
 * a smooth gradient bar. Fully lit blocks are solid, the partial block is hatched in proportion, unlit blocks are
 * thin outlines. Only real values go in: callers pass the fraction their own bar already shows.
 */
object BlockStep {
    /** Per-block fill (0..1) for [fraction] of [blocks]. Pure, unit-tested. */
    fun fills(fraction: Float, blocks: Int): List<Float> {
        if (blocks <= 0) return emptyList()
        val f = (if (fraction.isNaN()) 0f else fraction).coerceIn(0f, 1f) * blocks
        return List(blocks) { i -> (f - i).coerceIn(0f, 1f) }
    }

    /** Bar heights (0..1) for a series normalised to its own max (dense diagnostic bars); empty in, empty out. */
    fun normalise(values: List<Float>, floor: Float = 0.08f): List<Float> {
        val mx = values.maxOrNull()?.takeIf { it > 0f } ?: return values.map { 0f }
        return values.map { (it / mx).coerceIn(0f, 1f).let { v -> if (it > 0f) maxOf(v, floor) else 0f } }
    }
}

/**
 * Horizontal block-step bar filling the draw area. [on] for lit blocks, [off] for empty outlines; the partial block
 * is drawn as 45° hatching in [on]. Glow is never drawn here (bars are data, not active state).
 */
fun DrawScope.drawBlockSteps(fraction: Float, blocks: Int, on: Color, off: Color = on.copy(alpha = 0.45f), gap: Float = 4.dp.toPx()) {
    if (blocks <= 0) return
    val sw = 1.dp.toPx()
    val bw = (size.width - gap * (blocks - 1)) / blocks
    if (bw <= sw * 2) return
    val h = size.height
    BlockStep.fills(fraction, blocks).forEachIndexed { i, f ->
        val x = i * (bw + gap)
        when {
            f >= 0.999f -> drawRect(on, Offset(x, 0f), Size(bw, h))
            f > 0.001f -> {
                drawRect(on, Offset(x + sw / 2, sw / 2), Size(bw - sw, h - sw), style = Stroke(sw))
                clipRect(x, 0f, x + bw * f, h) {
                    val step = 3.dp.toPx()
                    var k = -h
                    while (k < bw) { drawLine(on, Offset(x + k, h), Offset(x + k + h, 0f), sw); k += step }
                }
            }
            else -> drawRect(off, Offset(x + sw / 2, sw / 2), Size(bw - sw, h - sw), style = Stroke(sw))
        }
    }
}

/**
 * Dense vertical step bars for a series (HR / SpO2 / breathing history). Each bar's colour comes from [colorOf]
 * (e.g. mint inside the normal range, amber above, red only when the card itself flags it). Bars are bottom-aligned,
 * evenly spaced, with a 1 dp baseline.
 */
fun DrawScope.drawStepBars(heights: List<Float>, colorOf: (Int, Float) -> Color, gapFrac: Float = 0.35f, baseline: Color? = null) {
    if (heights.isEmpty()) return
    val n = heights.size
    val slot = size.width / n
    val bw = slot * (1f - gapFrac)
    val h = size.height
    heights.forEachIndexed { i, v ->
        val bh = (v.coerceIn(0f, 1f) * h)
        if (bh > 0f) drawRect(colorOf(i, v), Offset(i * slot + (slot - bw) / 2f, h - bh), Size(bw, bh))
    }
    if (baseline != null) drawLine(baseline, Offset(0f, h - 0.5.dp.toPx()), Offset(size.width, h - 0.5.dp.toPx()), 1.dp.toPx())
}

/**
 * A segmented horizontal meter (HRV-style): [segments] thin vertical cells, cells up to [fraction] lit in [on], the
 * rest in [off]; an optional marker line at [marker] (0..1, e.g. the baseline position the card already knows).
 */
fun DrawScope.drawSegmentMeter(fraction: Float, segments: Int, on: Color, off: Color, marker: Float? = null, markerColor: Color = EvaPalette.Amber) {
    if (segments <= 0) return
    val slot = size.width / segments
    val cw = slot * 0.62f
    val lit = (fraction.coerceIn(0f, 1f) * segments).toInt()
    for (i in 0 until segments) drawRect(if (i < lit) on else off, Offset(i * slot, 0f), Size(cw, size.height))
    if (marker != null) {
        val x = marker.coerceIn(0f, 1f) * size.width
        drawRect(markerColor, Offset(x - 1.5.dp.toPx(), -2.dp.toPx()), Size(3.dp.toPx(), size.height + 4.dp.toPx()))
    }
}

/** Composable wrapper of [drawBlockSteps]. */
@Composable
fun BlockStepBar(fraction: Float, blocks: Int, modifier: Modifier = Modifier, height: Dp = 22.dp, on: Color = EvaPalette.Amber,
                 off: Color = on.copy(alpha = 0.45f)) {
    Canvas(modifier.fillMaxWidth().height(height)) { drawBlockSteps(fraction, blocks, on, off) }
}
