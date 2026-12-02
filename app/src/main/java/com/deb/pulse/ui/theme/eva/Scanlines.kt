package com.deb.pulse.ui.theme.eva

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp

/**
 * Subtle CRT texture: 1 px horizontal lines every [pitch] dp at a very low alpha, drawn OVER the content (so amber
 * numerals pick up the faint line structure). Kept below 6 % so measured text contrast moves < 0.3:1.
 */
fun DrawScope.drawScanlines(color: Color = Color.Black, alpha: Float = 0.05f, pitchDp: Float = 3f) {
    val pitch = pitchDp.dp.toPx()
    if (pitch < 2f || alpha <= 0f) return
    val c = color.copy(alpha = alpha)
    val lw = 1f
    var y = 0f
    while (y < size.height) { drawLine(c, Offset(0f, y), Offset(size.width, y), lw); y += pitch }
}

/** Scanline overlay on top of the element's content (static: no flicker, no animation). */
fun Modifier.evaScanlines(alpha: Float = 0.05f, color: Color = Color.Black): Modifier =
    this.drawWithCache { onDrawWithContent { drawContent(); drawScanlines(color, alpha) } }
