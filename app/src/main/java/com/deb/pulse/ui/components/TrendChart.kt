package com.deb.pulse.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import kotlin.math.max

data class ChartPoint(val label: String, val value: Double?, val color: Color)

/**
 * Bar trend chart drawn on Canvas. Drag/tap to scrub; each new bar under the finger fires a segment tick.
 * Bars grow in with [growth] (0..1, animated by caller).
 */
@Composable
fun TrendChart(
    points: List<ChartPoint>,
    maxValue: Double,
    format: (Double) -> String,
    growth: Float,
    modifier: Modifier = Modifier,
    baseline: Double? = null,
) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val hl = tk.look.data?.highlight?.let { tk.readable(it, com.deb.pulse.ui.theme.ColorMath.AA_UI) }
    val haptics = rememberHaptics()
    val reduce = com.deb.pulse.ui.LocalReduceMotion.current
    var selected by remember(points.size) { mutableStateOf(points.indexOfLast { it.value != null }) }
    // Scrub highlight glides between bars (ForceMotion: plays even with the system animator scale at 0).
    val glide = remember(points.size) { androidx.compose.animation.core.Animatable(selected.coerceAtLeast(0).toFloat()) }
    androidx.compose.runtime.LaunchedEffect(selected, reduce) {
        if (reduce) glide.snapTo(selected.toFloat())
        else kotlinx.coroutines.withContext(ForceMotion) {
            glide.animateTo(selected.toFloat(), androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 900f))
        }
    }

    fun pick(x: Float, width: Float) {
        if (points.isEmpty()) return
        val i = ((x / width) * points.size).toInt().coerceIn(0, points.lastIndex)
        if (i != selected) {
            selected = i
            haptics.tick()
        }
    }

    Column(modifier) {
        val sel = points.getOrNull(selected)
        Text(
            if (sel == null) "—" else "${sel.label}  ·  ${sel.value?.let(format) ?: "no data"}",
            style = T.Small.copy(color = tk.text.primary),
        )
        var widthPx by remember { mutableStateOf(1f) }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(170.dp)
                .pointerInput(points) { detectTapGestures { pick(it.x, size.width.toFloat()) } }
                .pointerInput(points) {
                    detectDragGestures(onDragStart = { pick(it.x, size.width.toFloat()) }) { change, _ ->
                        pick(change.position.x, size.width.toFloat())
                    }
                }
        ) {
            widthPx = size.width
            val n = max(1, points.size)
            val slot = size.width / n
            val bw = (slot * 0.62f).coerceAtMost(26.dp.toPx())
            val top = 8.dp.toPx()
            val h = size.height - top
            // grid
            for (g in 1..3) {
                val y = top + h * g / 4f
                drawLine(tk.surface.track, Offset(0f, y), Offset(size.width, y), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 8f)))
            }
            baseline?.let {
                val y = top + h * (1f - (it / maxValue).toFloat().coerceIn(0f, 1f))
                drawLine(Color.White.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), 2f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
            }
            if (points.isNotEmpty() && selected >= 0) {
                val gx = glide.value * slot + slot / 2
                drawRoundRect(Color.White.copy(alpha = 0.06f), Offset(gx - slot / 2 + 2f, top), Size(slot - 4f, h), CornerRadius(8f))
            }
            points.forEachIndexed { i, p ->
                val x = i * slot + (slot - bw) / 2
                val v = p.value
                if (v == null) {
                    drawCircle(tk.text.tertiary, 2.dp.toPx(), Offset(x + bw / 2, size.height - 3.dp.toPx()))
                } else {
                    val bh = (h * (v / maxValue).toFloat().coerceIn(0.02f, 1f)) * growth
                    // v1.0.1: a theme data palette may give the selected bar its own highlight (Citrus tangerine)
                    val selC = hl ?: p.color
                    val c = if (i == selected) selC else p.color.copy(alpha = 0.55f)
                    if (i == selected) drawRoundRect(selC.copy(alpha = 0.18f), Offset(x - 4f, size.height - bh - 4f), Size(bw + 8f, bh + 4f), CornerRadius(bw / 2 + 4f))
                    drawRoundRect(c, Offset(x, size.height - bh), Size(bw, bh), CornerRadius(bw / 2))
                }
            }
        }
        if (points.isNotEmpty()) {
            androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth()) {
                Text(points.first().label, style = T.Small, modifier = Modifier.weight(1f))
                Text(points.last().label, style = T.Small)
            }
        }
    }
}
