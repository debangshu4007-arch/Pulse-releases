package com.deb.pulse.ui.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.fx.Atmos
import kotlin.math.max
import kotlin.math.min

/**
 * v1.0.1 card recipes other than the v1.0 glass (which stays in fx.glass, untouched). Called by `Modifier.glass` /
 * `tokenGlass` when [PanelSpec.style] != Glass or a [PanelSpec.painter] is set. [k] = glow amount (glow × breathe + press).
 */
fun drawPanel(scope: DrawScope, panel: PanelSpec, g: GlassTokens, path: Path, a: Atmos?, k: Float, fill: Float = g.fillAlpha) = with(scope) {
    val p = panel.painter
    if (p != null) { with(p) { paint(path, size, a, k, g) }; return@with }
    when (panel.style) {
        PanelStyle.Pearl -> pearl(panel, g, path, a, k, fill)
        PanelStyle.Console -> console(panel, g, path, a, k)
        PanelStyle.Glass -> {}
    }
}

private fun DrawScope.pearl(panel: PanelSpec, g: GlassTokens, path: Path, a: Atmos?, k: Float, fill: Float) {
    val w = size.width; val h = size.height
    val hair = 1.dp.toPx()
    // stronger fill request (fill > default, e.g. BackPill 0.10) = a touch more opaque pearl
    val boost = ((fill / g.fillAlpha.coerceAtLeast(0.001f)) - 1f).coerceIn(0f, 1f) * 0.08f
    if (g.dropShadow.alpha > 0f) drawShadowPath(path, g.dropShadow, 14.dp.toPx(), Offset(0f, 5.dp.toPx()))
    clipPath(path) {
        drawRect(Brush.verticalGradient(0f to panel.top.copy(alpha = (panel.top.alpha + boost).coerceAtMost(1f)),
            1f to panel.bottom.copy(alpha = (panel.bottom.alpha + boost).coerceAtMost(1f))))
        // top gloss: the pearl catches light along its upper third
        drawRect(Brush.verticalGradient(0f to Color.White.copy(alpha = 0.42f * g.shineGain), 0.32f to Color.Transparent))
        // faint diagonal pearl sheen
        if (panel.sheen > 0f) drawRect(Brush.linearGradient(
            0f to Color.Transparent, 0.42f to Color.White.copy(alpha = panel.sheen), 0.58f to Color.Transparent,
            start = Offset(0f, 0f), end = Offset(w, h)))
        if (a != null && k > 0f) {
            val kk = (k * g.glowGain * panel.glowScale).coerceIn(0f, 1f)
            drawRect(Brush.radialGradient(0f to a.glow.copy(alpha = 0.30f * kk), 1f to Color.Transparent,
                center = Offset(w * 0.5f, h * 1.15f), radius = max(w * 0.7f, h * 0.8f)))
        }
    }
    // fine light rim all round, brightest at the top; a soft coloured line at the bottom gives the card its edge
    drawPath(path, Brush.verticalGradient(0f to panel.rim, 0.5f to panel.rim.copy(alpha = panel.rim.alpha * 0.55f),
        1f to g.borderBottom), style = Stroke(hair))
}

private fun DrawScope.console(panel: PanelSpec, g: GlassTokens, path: Path, a: Atmos?, k: Float) {
    val w = size.width; val h = size.height
    val hair = 1.dp.toPx()
    val c = min(panel.chamfer.dp.toPx(), min(w, h) * 0.25f)
    val frame = Path().apply {
        moveTo(c, 0f); lineTo(w, 0f); lineTo(w, h - c); lineTo(w - c, h); lineTo(0f, h); lineTo(0f, c); close()
    }
    val rim = if (panel.rim.isSpecifiedColor()) panel.rim else g.borderTop
    clipPath(frame) {
        drawRect(g.base)
        if (panel.top.isSpecifiedColor()) drawRect(Brush.verticalGradient(0f to panel.top, 1f to (if (panel.bottom.isSpecifiedColor()) panel.bottom else panel.top)))
    }
    drawPath(frame, rim, style = Stroke(hair))
    // corner ticks (top-right, bottom-left)
    val t = 8.dp.toPx(); val sw = 2.dp.toPx()
    val tick = a?.glow ?: rim
    drawLine(tick, Offset(w - t, sw / 2), Offset(w, sw / 2), sw)
    drawLine(tick, Offset(w - sw / 2, 0f), Offset(w - sw / 2, t), sw)
    drawLine(tick, Offset(0f, h - sw / 2), Offset(t, h - sw / 2), sw)
    drawLine(tick, Offset(sw / 2, h - t), Offset(sw / 2, h), sw)
}

private fun Color.isSpecifiedColor() = this != Color.Unspecified
