package com.deb.pulse.ui.dash.cards

import androidx.compose.foundation.Canvas
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.StatusChip
import com.deb.pulse.ui.components.Tile
import com.deb.pulse.ui.components.TileTitle
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.dash.Sizing
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.Atmos
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** v0.9 card palettes (one atmosphere per metric, ref 2/5): reuse the app's where one fits. */
object DashAtmo {
    val Water = Atmo.Rest
    val Weight = Atmo.Dusk
    val Meals = Atmo.Sunset
    val Mind = Atmo.Sleep
    val Bp = Atmos(Color(0xFFFF9CC8), Color(0xFFE0397A), Color(0xFF3A0820), Color(0xFFFF6AA8))
    val Supplements = Atmo.Train
    val CheckIn = Atmo.Age
    val Ecg = Atmos(Color(0xFFFF8A96), Color(0xFFD9304A), Color(0xFF3D0A12), Color(0xFFFF5468))
}

/** Same curve as HomeScreen th(): fixed tile heights grow with the font scale. */
@Composable
fun tileHeight(base: Int): Dp = Sizing.tileHeightDp(base, LocalDensity.current.fontScale).dp

/** The card shell every v0.9 card uses: glass tile + palette glow, the same 14 dp padding as the v0.8.3 tiles. */
@Composable
fun DashTile(a: Atmos, modifier: Modifier, base: Int, onClick: () -> Unit, content: @Composable BoxScope.() -> Unit) =
    Tile(if (base > 0) modifier.height(tileHeight(base)) else modifier, onClick = onClick, glow = a, content = content)

/** Title (+ optional chip) on the left, the quick-log "+" on the right; chip drops under the title when narrow. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashHeader(title: String, color: Color, chip: String? = null, chipColor: Color = color, quickLog: (() -> Unit)?, quickLabel: String = "Log $title") {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            TileTitle(title, tk.text.secondary, if (tk.look.skin != null) Modifier.padding(end = 6.dp) else Modifier, header = true) // v1.0 final: hue stays on chip/glyph/data
            // v1.0 design review #5: only notable states get a pill (sentence case); grey info (times, counts) is plain text.
            chip?.let { if (chipColor == tk.text.secondary) Text(com.deb.pulse.ui.dash.StatusRule.sentence(it), style = ty.small, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                else if (com.deb.pulse.ui.dash.StatusRule.notable(it)) DashChip(it, chipColor) }
        }
        if (quickLog != null) QuickAdd(color, quickLabel, onClick = quickLog)
    }
}

/**
 * v1.0 status pill (design review #5): sentence case, 11 sp Medium +0.2, 20 dp tall, 8 dp side padding, fill = the
 * status colour at 14 %. Callers show it only for notable states ([com.deb.pulse.ui.dash.StatusRule.notable]), at most
 * one per card.
 */
@Composable
fun DashChip(text: String, color: Color, modifier: Modifier = Modifier) {
    val ty = com.deb.pulse.ui.PulseTheme.type
    if (com.deb.pulse.ui.PulseTheme.tokens.look.skin?.statusChip(com.deb.pulse.ui.dash.StatusRule.sentence(text), color, modifier) == true) return
    Box(
        modifier.heightIn(min = 20.dp).clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(com.deb.pulse.ui.dash.StatusRule.sentence(text),
            style = ty.small.copy(color = color, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, letterSpacing = 0.2.sp, lineHeight = 14.sp),
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

/** Small frosted "+" chip (ref 2 icon chip): the quick-log entry on every log card. Press = scale + brighten. */
@Composable
fun QuickAdd(color: Color, label: String, size: Dp = 30.dp, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val h = rememberHaptics()
    val src = remember { MutableInteractionSource() }
    Box(
        Modifier.size(size).semantics { contentDescription = label }
            .clickable(interactionSource = src, indication = null) { h.click(); onClick() }
            .drawBehind {
                val r = this.size.minDimension / 2
                if (tk.look.skin?.run { chip(color) } != true) {
                drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.34f), color.copy(alpha = 0.10f)), center = Offset(r * 0.75f, r * 0.6f), radius = r * 1.4f), r)
                drawCircle(Brush.verticalGradient(listOf(tk.glass.fill(0.38f), tk.glass.fill(0.06f))), r - 0.5.dp.toPx(),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
                }
                val a = r * 0.42f; val s = 1.8.dp.toPx()
                drawLine(tk.text.primary, Offset(r - a, r), Offset(r + a, r), s, StrokeCap.Round)
                drawLine(tk.text.primary, Offset(r, r - a), Offset(r, r + a), s, StrokeCap.Round)
            },
    )
}

/** Empty-state hint line (one or two lines, never clipped mid-word: ellipsis). */
@Composable
fun EmptyHint(text: String, modifier: Modifier = Modifier, lines: Int = 2) =
    androidx.compose.material3.Text(text, style = T.Small, maxLines = lines, overflow = TextOverflow.Ellipsis, modifier = modifier)

/** A rounded gradient progress bar with an animated sheen (ref 2/5), [f] 0..1. */
@Composable
fun GlowBar(f: Float, a: Atmos, modifier: Modifier = Modifier, height: Dp = 8.dp) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val t = com.deb.pulse.ui.fx.fxTime()
    Canvas(modifier.fillMaxWidth().height(height)) {
        tk.look.skin?.run { if (bar(f, a)) return@Canvas }
        val r = CornerRadius(size.height / 2)
        drawRoundRect(tk.surface.track, cornerRadius = r)
        val w = size.width * f.coerceIn(0f, 1f)
        if (w > 0f) {
            drawRoundRect(Brush.horizontalGradient(listOf(a.deep, a.mid, a.hi), endX = w.coerceAtLeast(1f)), size = Size(w.coerceAtLeast(size.height), size.height), cornerRadius = r)
            val x = ((t.value * 0.18f) % 1f) * (w + 60f) - 30f
            drawRoundRect(Brush.horizontalGradient(listOf(Color.Transparent, tk.glass.fill(0.28f), Color.Transparent), startX = x - 30f, endX = x + 30f),
                size = Size(w.coerceAtLeast(size.height), size.height), cornerRadius = r)
        }
    }
}

/** Tiny bar row (last 7 days), today brightest. */
@Composable
fun WeekBars(values: List<Double>, a: Atmos, modifier: Modifier = Modifier, goal: Double? = null) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val f = com.deb.pulse.ui.components.sweep(1f, 260, from = 0.6f)
    Canvas(modifier) {
        val n = values.size.coerceAtLeast(1)
        val max = (values.maxOrNull() ?: 0.0).coerceAtLeast(goal ?: 0.0).coerceAtLeast(1e-6)
        tk.look.skin?.run { if (weekBars(values.map { (it / max).toFloat().coerceIn(0f, 1f) }, f)) return@Canvas }
        val gap = 4.dp.toPx(); val bw = (size.width - gap * (n - 1)) / n
        values.forEachIndexed { i, v ->
            val h = (size.height * (v / max).toFloat() * f).coerceAtLeast(2.dp.toPx())
            val today = i == values.lastIndex
            drawRoundRect(if (v <= 0) SolidColorBrush(tk.surface.track) else Brush.verticalGradient(listOf(a.hi.copy(alpha = if (today) 1f else 0.55f), a.mid.copy(alpha = if (today) 0.9f else 0.35f)), startY = size.height - h, endY = size.height),
                Offset(i * (bw + gap), size.height - h), Size(bw, h), CornerRadius(bw / 2))
        }
    }
}

private fun SolidColorBrush(c: Color) = androidx.compose.ui.graphics.SolidColor(c)

/** Small sparkline (weight trend). */
@Composable
fun Spark(values: List<Double>, a: Atmos, modifier: Modifier = Modifier) {
    if (values.size < 2) return
    val f = com.deb.pulse.ui.components.sweep(1f, 300, from = 0.6f)
    Canvas(modifier) {
        val lo = values.min(); val hi = values.max(); val span = (hi - lo).coerceAtLeast(0.4)
        val pts = values.mapIndexed { i, v -> Offset(size.width * i / (values.size - 1), size.height * (1f - ((v - lo) / span).toFloat()) * 0.85f + size.height * 0.075f) }
        val k = (pts.size * f).toInt().coerceIn(2, pts.size)
        val path = androidx.compose.ui.graphics.Path().apply { moveTo(pts[0].x, pts[0].y); for (i in 1 until k) lineTo(pts[i].x, pts[i].y) }
        drawPath(path, a.glow.copy(alpha = 0.25f), style = androidx.compose.ui.graphics.drawscope.Stroke(5.dp.toPx(), cap = StrokeCap.Round))
        drawPath(path, Brush.horizontalGradient(listOf(a.mid, a.hi)), style = androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(a.hi, 2.6.dp.toPx(), pts[k - 1])
    }
}

private val hm = DateTimeFormatter.ofPattern("HH:mm")
private val dmy = DateTimeFormatter.ofPattern("d MMM")

/** "14:20" today, "Yesterday", "Mon" this week, else "3 Oct". */
fun whenText(ts: Long, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): String {
    val z = Instant.ofEpochMilli(ts).atZone(zone)
    val days = ChronoUnit.DAYS.between(z.toLocalDate(), today)
    return when {
        days <= 0L -> z.format(hm)
        days == 1L -> "Yesterday"
        days < 7L -> z.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())
        else -> z.format(dmy)
    }
}

/** "1,840" (grouped, no decimals). */
fun grouped(v: Double): String = "%,d".format(kotlin.math.round(v).toLong())

fun litres(ml: Double): String = if (ml < 1000) "%.0f".format(ml) else "%.2f".format(ml / 1000).trimEnd('0').trimEnd('.').let { if (it.contains('.')) it else "$it.0" }

/** Label text for a metric chip, sentence size 10.5 sp (matches StatusChip). */
val ChipStyle get() = T.Label.copy(fontSize = 10.5.sp)

