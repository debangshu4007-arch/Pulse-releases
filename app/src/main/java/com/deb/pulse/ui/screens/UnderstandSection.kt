package com.deb.pulse.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deb.pulse.score.understand.FactorBand
import com.deb.pulse.score.understand.UFactor
import com.deb.pulse.score.understand.Understand
import com.deb.pulse.score.understand.Understanding
import com.deb.pulse.ui.components.Tile
import com.deb.pulse.ui.components.TileTitle
import com.deb.pulse.ui.fx.Atmos

/** v1.1: which detail pages carry "Understand your …" and how to build it (pure, see [Understand]). */
internal fun understandingFor(detail: Detail, scores: List<com.deb.pulse.score.DailyScore>, now: java.time.LocalDateTime = java.time.LocalDateTime.now()): Understanding? {
    val d = scores.lastOrNull()
    return when (detail) {
        Detail.STRAIN -> Understand.strain(d, scores, now)
        Detail.RECOVERY -> Understand.recovery(d, scores)
        Detail.SLEEP -> Understand.sleep(d, scores)
        else -> null
    }
}

/** Band colour from the theme's named hues (green good / yellow middling / red bad keep their meaning in every theme). */
@Composable
internal fun bandColor(b: FactorBand?): Color {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    return when (b) { FactorBand.OPTIMAL -> tk.hue.green; FactorBand.SUFFICIENT -> tk.hue.yellow; FactorBand.POOR -> tk.hue.red; null -> tk.text.secondary }
}

/**
 * v1.1 "Understand your Strain / Recovery / Sleep" tile (Whoop-style clarity, Pulse's own numbers): factor rows with a
 * Poor / Sufficient / Optimal bar and a one-line explanation, a legend, one summary sentence and an expandable plain
 * "What X means" explainer that ends with the approximation disclaimer.
 */
@Composable
fun UnderstandSection(u: Understanding, a: Atmos, grow: Float, modifier: Modifier = Modifier, startExpanded: Boolean = false) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    var open by rememberSaveable(u.metric) { mutableStateOf(startExpanded) }
    Tile(modifier.fillMaxWidth().testTag("understand-${u.metric}"), glow = a) {
        Column(Modifier.animateContentSize()) {
            TileTitle(u.title)
            Spacer(Modifier.height(4.dp))
            if (u.rows.isEmpty()) {
                Text("No data for these factors yet. They fill in once your watch syncs.", style = ty.small.copy(color = tk.textDim(0.8f)), modifier = Modifier.padding(vertical = 6.dp))
            } else {
                u.rows.forEach { UnderstandRow(it, grow) }
                Spacer(Modifier.height(8.dp))
                BandLegend()
                Spacer(Modifier.height(10.dp))
                Text(u.summary.replace(" %", "\u00A0%"), style = ty.body.copy(color = tk.text.primary), modifier = Modifier.testTag("understand-summary"))
            }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(tk.glass.line(0.14f)))
            Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(top = 10.dp, bottom = 2.dp).semantics { contentDescription = (if (open) "Hide " else "Show ") + u.explainerTitle },
                verticalAlignment = Alignment.CenterVertically) {
                Text(u.explainerTitle, style = ty.mid.copy(color = tk.readable(a.hi)), modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                Text(if (open) "−" else "+", style = ty.mid.copy(color = tk.readable(a.hi)), maxLines = 1)
            }
            if (open) {
                Text(u.explainer.replace(" %", "\u00A0%"), style = ty.small.copy(color = tk.textDim(0.85f)), modifier = Modifier.padding(top = 6.dp))
                Text(Understand.DISCLAIMER, style = ty.small.copy(color = tk.text.secondary), modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

@Composable
private fun UnderstandRow(f: UFactor, grow: Float) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val c = bandColor(f.band)
    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp).testTag("understand-row-${f.key}")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(f.label, style = ty.body.copy(color = tk.text.primary), modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(f.value, style = ty.body.copy(color = tk.text.primary), maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 8.dp))
        }
        BandBar(f, c, grow, Modifier.fillMaxWidth().padding(top = 6.dp).height(8.dp))
        val band = f.band?.label
        Text(
            androidx.compose.ui.text.buildAnnotatedString {
                if (band != null) {
                    pushStyle(androidx.compose.ui.text.SpanStyle(color = tk.readable(c), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)); append(band); pop()
                    append(" · ")
                }
                append(f.explain.replace(" %", "\u00A0%"))
            },
            style = ty.small.copy(color = tk.textDim(0.75f)), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 5.dp),
        )
    }
}

/** Track + band-coloured fill + band-edge ticks. EVA (skin) gets square segmented cells instead of a rounded capsule. */
@Composable
private fun BandBar(f: UFactor, c: Color, grow: Float, modifier: Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val eva = tk.look.skin != null
    Canvas(modifier) {
        val h = size.height
        val fill = (f.frac * grow).coerceIn(0f, 1f)
        if (eva) {
            val cells = (size.width / 5.dp.toPx()).toInt().coerceIn(8, 80)
            val slot = size.width / cells
            val lit = (fill * cells).toInt()
            for (i in 0 until cells) drawRect(if (i < lit && f.band != null) c else tk.surface.track, Offset(i * slot, 0f), Size(slot * 0.66f, h))
        } else {
            val r = CornerRadius(h / 2)
            drawRoundRect(tk.surface.track, cornerRadius = r)
            if (fill > 0f && f.band != null) {
                val w = (size.width * fill).coerceAtLeast(h)
                drawRoundRect(Brush.horizontalGradient(listOf(c.copy(alpha = 0.55f), c), endX = w), size = Size(w, h), cornerRadius = r)
            }
        }
        f.ticks.forEach { t -> val x = size.width * t; drawLine(tk.glass.line(0.55f), Offset(x, -2f), Offset(x, h + 2f), 1.dp.toPx()) }
    }
}

@Composable
private fun BandLegend() {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(FactorBand.POOR, FactorBand.SUFFICIENT, FactorBand.OPTIMAL).forEach { b ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).background(bandColor(b), if (tk.look.skin != null) androidx.compose.ui.graphics.RectangleShape else CircleShape))
                Text(" ${b.label}", style = ty.small.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
            }
        }
    }
}

/**
 * v1.1: the overview card text is short by contract (≤ 3 sentences). Cached notes written under the old prompt (or a
 * chatty model) are cut to their first three sentences at render time; the stored note is untouched.
 */
internal fun tightenOverview(text: String, maxSentences: Int = 3): String {
    val t = text.trim().replace(Regex("\\s+"), " ")
    // Split after . ! ? followed by a space and an uppercase letter/digit (keeps "7.5 h", "e.g. x" intact).
    val parts = t.split(Regex("(?<=[.!?])\\s+(?=[A-Z0-9])"))
    return if (parts.size <= maxSentences) t else parts.take(maxSentences).joinToString(" ")
}
