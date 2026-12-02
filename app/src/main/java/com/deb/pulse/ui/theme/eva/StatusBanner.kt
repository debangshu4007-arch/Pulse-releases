package com.deb.pulse.ui.theme.eva

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Status levels a banner can show. Normal states show no banner at all (review rule: status chips only when non-normal). */
enum class EvaLevel { Stable, Info, Notice, Warn, Alert }

object EvaStatus {
    /** Colour per level: mint stable, muted info, amber notice, red for warn AND alert (brief: red = warning / critical). */
    fun color(level: EvaLevel): Color = when (level) {
        EvaLevel.Stable -> EvaPalette.Mint
        EvaLevel.Info -> EvaPalette.Muted
        EvaLevel.Notice -> EvaPalette.Amber
        EvaLevel.Warn, EvaLevel.Alert -> EvaPalette.Red
    }
    /** Only alerts get the crisp halo (glow only on active / alert states). */
    fun glows(level: EvaLevel): Boolean = level == EvaLevel.Alert || level == EvaLevel.Warn
}

/** Default EVA label style (IBM Plex Mono via the theme hook once bundled; monospace until then). */
val EvaLabelStyle = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 0.6.sp, lineHeight = 16.sp)

/** Banner text: bold condensed caps (Rajdhani Bold), redo 29 Oct (target "MAX" / "HIGH"). */
val EvaBannerStyle = TextStyle(fontFamily = EvaFonts.Bold, fontWeight = FontWeight.Bold, fontSize = 15.sp, letterSpacing = 0.8.sp, lineHeight = 16.sp)

/**
 * Status banner: a boxed, square-cornered label (e.g. "HIGH"). Warn / alert: 2 dp red frame, red bold condensed text,
 * a tight red bloom (crisp halo ring + text shadow). Stable: 1.5 dp mint frame; notice: 1.5 dp amber. [text] comes from
 * the app (never invented).
 */
@Composable
fun EvaStatusBanner(text: String, level: EvaLevel, modifier: Modifier = Modifier, style: TextStyle = EvaBannerStyle) {
    val c = EvaStatus.color(level)
    val glow = EvaStatus.glows(level)
    Box(
        modifier.drawWithCache {
            val sw = (if (glow) 2f else 1.5f).dp.toPx()
            onDrawBehind {
                drawRect(EvaPalette.Black)
                // bloom: a crisp halo ring just OUTSIDE the frame, so the text area stays pure black (AA on actual pixels)
                if (glow) drawRect(c.copy(alpha = 0.28f), topLeft = Offset(-sw, -sw), size = androidx.compose.ui.geometry.Size(size.width + 2 * sw, size.height + 2 * sw), style = Stroke(sw * 1.5f))
                drawRect(c, topLeft = Offset(sw / 2, sw / 2), size = androidx.compose.ui.geometry.Size(size.width - sw, size.height - sw), style = Stroke(sw))
            }
        }.padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        val st = if (glow) style.copy(color = c, shadow = androidx.compose.ui.graphics.Shadow(c.copy(alpha = 0.32f), Offset.Zero, 5f)) else style.copy(color = c)
        Text(text.uppercase(), style = st, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}
