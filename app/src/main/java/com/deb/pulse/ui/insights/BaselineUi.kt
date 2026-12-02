package com.deb.pulse.ui.insights

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deb.pulse.score.insights.BaselineResult
import com.deb.pulse.score.insights.BaselineStatus
import com.deb.pulse.score.insights.Baselines
import com.deb.pulse.score.insights.InsightMetric
import com.deb.pulse.score.insights.Trend
import com.deb.pulse.score.insights.Verdict
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.Tile
import com.deb.pulse.ui.components.TileTitle
import com.deb.pulse.ui.components.sweep
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.fx.glowDot
import kotlin.math.abs

/** Display formatting per metric (canonical units in, UI text out). */
object InsightFormat {
    fun value(m: InsightMetric, v: Double): String = when (m) {
        InsightMetric.SLEEP_DURATION -> kotlin.math.round(v).toInt().let { "${it / 60}h ${"%02d".format(it % 60)}" }
        InsightMetric.STEPS -> "%,d".format(kotlin.math.round(v).toLong())
        InsightMetric.RHR, InsightMetric.HRV, InsightMetric.RECOVERY, InsightMetric.SLEEP_PERFORMANCE -> "%.0f".format(v)
        InsightMetric.RESP_RATE, InsightMetric.SPO2, InsightMetric.STRAIN, InsightMetric.WEIGHT -> "%.1f".format(v)
    }

    /** Value with unit where the unit reads naturally after it. */
    fun withUnit(m: InsightMetric, v: Double): String = when (m) {
        InsightMetric.SLEEP_DURATION -> value(m, v)
        InsightMetric.STRAIN -> value(m, v)
        InsightMetric.RECOVERY, InsightMetric.SLEEP_PERFORMANCE, InsightMetric.SPO2 -> "${value(m, v)}\u00A0%"
        else -> "${value(m, v)}\u00A0${m.unit}"
    }

    /** Signed change in the metric's unit ("+3 bpm", "−24 min"). */
    fun delta(m: InsightMetric, d: Double): String {
        val sign = if (d > 0) "+" else if (d < 0) "−" else "±"
        val a = abs(d)
        return sign + when (m) {
            InsightMetric.SLEEP_DURATION -> "${kotlin.math.round(a).toInt()} min"
            InsightMetric.STEPS -> "%,d".format(kotlin.math.round(a).toLong())
            InsightMetric.RECOVERY, InsightMetric.SLEEP_PERFORMANCE -> "${"%.0f".format(a)} pts"
            else -> withUnit(m, a)
        }
    }

    fun statusChip(r: BaselineResult): String = when (r.status) {
        BaselineStatus.CALIBRATING -> "Calibrating"
        BaselineStatus.PROVISIONAL -> "Day ${r.calibrationDay} of ${r.target}"
        BaselineStatus.READY -> "${r.days} days"
    }

    fun verdictText(r: BaselineResult): String = when (r.verdict) {
        Verdict.TYPICAL -> "Typical"
        Verdict.BETTER -> "Better"
        Verdict.WORSE -> "Below usual"
        Verdict.HIGHER -> "Higher"
        Verdict.LOWER -> "Lower"
        Verdict.IN_PROGRESS -> "So far"
        Verdict.NONE -> "No reading"
    }

    fun verdictColor(r: BaselineResult, a: Atmos): Color = when (r.verdict) {
        Verdict.BETTER -> P.Green
        Verdict.WORSE -> P.Orange
        Verdict.HIGHER, Verdict.LOWER -> a.hi
        else -> P.White
    }
}

/**
 * Range bar: the personal normal range (10th–90th percentile) as a glowing band, the median as a tick and today as
 * a ringed dot. Today outside the range pushes the scale out so the dot is never clipped. [grow] 0..1 slides the dot
 * in from the median.
 */
@Composable
fun BaselineBand(r: BaselineResult, a: Atmos, modifier: Modifier = Modifier, height: Dp = 16.dp, showLabels: Boolean = true,
                 fmt: (Double) -> String = { InsightFormat.value(r.metric, it) }) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val grow = sweep(1f, 120, key = "band:${r.metric}", from = 0.0f)
    val lo = r.low; val hi = r.high; val med = r.median
    val desc = if (lo != null && hi != null) "Normal range ${fmt(lo)} to ${fmt(hi)}" + (r.today?.let { ", today ${fmt(it)}" } ?: "") else "Baseline calibrating"
    val scale = bandScale(r)
    Column(modifier.semantics { contentDescription = desc }) {
        Canvas(Modifier.fillMaxWidth().height(height)) {
            val h = size.height; val y = h / 2; val trackH = h * 0.5f
            drawRoundRect(tk.glass.fill(0.10f), Offset(0f, y - trackH / 2), Size(size.width, trackH), CornerRadius(trackH / 2))
            if (lo == null || hi == null || med == null || scale == null) return@Canvas
            val inset = h * 0.5f
            fun x(v: Double) = inset + scale(v) * (size.width - 2 * inset)
            val a0 = x(lo); val a1 = maxOf(x(hi), a0 + trackH)
            val provisional = r.status != BaselineStatus.READY
            drawRoundRect(Brush.horizontalGradient(listOf(a.mid.copy(alpha = 0.55f), a.hi.copy(alpha = 0.9f), a.mid.copy(alpha = 0.55f)), a0, a1),
                Offset(a0, y - trackH / 2), Size(a1 - a0, trackH), CornerRadius(trackH / 2), alpha = if (provisional) 0.55f else 1f)
            val mx = x(med)
            drawLine(tk.glass.line(0.85f), Offset(mx, y - trackH), Offset(mx, y + trackH), 1.5.dp.toPx(),
                pathEffect = if (provisional) PathEffect.dashPathEffect(floatArrayOf(3f, 3f)) else null)
            val t = r.today
            if (t != null) {
                val tx = mx + (x(t) - mx) * grow
                glowDot(Offset(tx, y), h * 0.42f, a.glow, h * 0.5f)
                drawCircle(tk.text.primary, h * 0.42f, Offset(tx, y))
                drawCircle(if (r.verdict == Verdict.IN_PROGRESS) tk.text.secondary else a.hi, h * 0.24f, Offset(tx, y))
            }
        }
        if (showLabels && lo != null && hi != null && med != null && scale != null) {
            Spacer(Modifier.height(6.dp))
            // Range ends sit under the band's ends and the median under its tick; a label that would collide is dropped
            // (the median first), and every label stays inside the row.
            val insetDp = height / 2
            androidx.compose.ui.layout.Layout(content = {
                Text(fmt(lo), style = ty.small, maxLines = 1, softWrap = false)
                Text("median ${fmt(med)}", style = ty.small.copy(color = tk.textDim(0.85f)), maxLines = 1, softWrap = false)
                Text(fmt(hi), style = ty.small, maxLines = 1, softWrap = false)
            }, modifier = Modifier.fillMaxWidth()) { ms, c ->
                val ps = ms.map { it.measure(c.copy(minWidth = 0)) }
                val w = c.maxWidth; val inset = insetDp.roundToPx(); val gap = 6.dp.roundToPx()
                fun cx(v: Double) = inset + (scale(v) * (w - 2 * inset)).toInt()
                fun left(i: Int, v: Double) = (cx(v) - ps[i].width / 2).coerceIn(0, (w - ps[i].width).coerceAtLeast(0))
                val l0 = left(0, lo); var l2 = left(2, hi)
                if (l2 < l0 + ps[0].width + gap) l2 = (l0 + ps[0].width + gap).coerceAtMost((w - ps[2].width).coerceAtLeast(0))
                val l1 = left(1, med)
                val showMed = l1 >= l0 + ps[0].width + gap && l1 + ps[1].width + gap <= l2
                val hgt = ps.maxOf { it.height }
                layout(w, hgt) {
                    ps[0].place(l0, 0); ps[2].place(l2, 0)
                    if (showMed) ps[1].place(l1, 0)
                }
            }
        }
    }
}

/** Maps a value to 0..1 along the bar: the range ± padding, widened so today is always on it. null without a range. */
internal fun bandScale(r: BaselineResult): ((Double) -> Float)? {
    val lo = r.low ?: return null; val hi = r.high ?: return null; val med = r.median ?: return null
    val pad = maxOf((hi - lo) * 0.6, r.robustSd ?: 0.0, abs(med) * 0.01, 1e-6)
    val t = r.today
    val dMin = minOf(lo - pad, t ?: lo); val dMax = maxOf(hi + pad, t ?: hi)
    return { v -> ((v - dMin) / (dMax - dMin)).toFloat().coerceIn(0f, 1f) }
}

/** "Calibrating day N of 14": 14 segments, the filled ones in the metric colour. */
@Composable
fun CalibrationDots(done: Int, target: Int, a: Atmos, modifier: Modifier = Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val f = sweep(1f, 80, key = "cal:$done/$target", from = 0f)
    Canvas(modifier.fillMaxWidth().height(8.dp).semantics { contentDescription = "Calibrating, day $done of $target" }) {
        val gap = 4.dp.toPx(); val w = (size.width - gap * (target - 1)) / target
        for (i in 0 until target) {
            val on = i < done
            drawRoundRect(if (on) Brush.horizontalGradient(listOf(a.mid, a.hi)) else Brush.linearGradient(listOf(tk.glass.fill(0.10f), tk.glass.fill(0.10f))),
                Offset(i * (w + gap), 0f), Size(w, size.height), CornerRadius(size.height / 2), alpha = if (on) (f * (target + 1) - i).coerceIn(0f, 1f).let { 0.35f + 0.65f * it } else 1f)
        }
    }
}

/** One small stat column: grey uppercase label over a medium value. */
@Composable
private fun Stat(label: String, value: String, color: Color, modifier: Modifier) {
    val ty = com.deb.pulse.ui.PulseTheme.type
    Column(modifier) {
        Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(label), style = ty.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(3.dp))
        // v1.1 (understand): legacy P.White was invisible on light themes (Barbie "So far"); map onto the theme.
        val tk = com.deb.pulse.ui.PulseTheme.tokens
        val ink = if (color == P.White) tk.text.primary else tk.readable(color)
        Text(value, style = ty.mid.copy(color = ink), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * "Your normal" section for a metric detail page: status chip, the range bar, today's deviation in SDs, the 7-day vs
 * baseline trend, day-to-day variation (CV), a plain-language line and how it's computed. Calibrating = progress only.
 */
@Composable
fun BaselineSection(r: BaselineResult, a: Atmos, modifier: Modifier = Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Tile(modifier.fillMaxWidth(), glow = a) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TileTitle("Your normal", modifier = Modifier.weight(1f))
                com.deb.pulse.ui.theme.StatusChip(InsightFormat.statusChip(r), if (r.status == BaselineStatus.READY) a.hi else tk.text.secondary)
            }
            Spacer(Modifier.height(12.dp))
            if (r.status == BaselineStatus.CALIBRATING) {
                Text("Learning your normal", style = ty.mid, maxLines = 1)
                Spacer(Modifier.height(10.dp))
                CalibrationDots(r.calibrationDay, r.target, a)
                Spacer(Modifier.height(10.dp))
                Text("Day ${r.calibrationDay} of ${r.target}. A range appears after ${Baselines.MIN_PROVISIONAL} days with a ${r.metric.label.lowercase()} reading" +
                    " and settles at ${r.target}.", style = ty.small, maxLines = 3, overflow = TextOverflow.Ellipsis)
                return@Column
            }
            BaselineBand(r, a)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val today = when {
                    r.verdict == Verdict.IN_PROGRESS -> "So far"
                    r.z == null -> "—"
                    abs(r.z) < 1.0 -> "Typical"
                    else -> "${if (r.z > 0) "+" else "−"}${"%.1f".format(abs(r.z))} SD"
                }
                Stat("Today", today, InsightFormat.verdictColor(r, a), Modifier.weight(1f))
                val tr = r.trendDelta?.let { d ->
                    if (r.trend == Trend.FLAT) "Steady" else InsightFormat.delta(r.metric, d)
                } ?: "—"
                Stat("Trend 7d", tr, if (r.trend == null || r.trend == Trend.FLAT) tk.text.primary else a.hi, Modifier.weight(1f))
                Stat("Variation", r.cvPct?.let { "${if (it < 10) "%.1f".format(it) else "%.0f".format(it)}\u00A0%" } ?: "—", tk.text.primary, Modifier.weight(1f))
            }
            Spacer(Modifier.height(12.dp))
            Text(Baselines.explain(r, { InsightFormat.value(r.metric, it) }, { InsightFormat.withUnit(r.metric, it) }), style = ty.small.copy(color = tk.textDim(0.8f)), maxLines = 3,
                overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))
            Text("Range: middle 80\u00A0% of your last ${r.metric.windowDays} days, today excluded. SD: robust spread (1.48 × median absolute deviation" +
                (if (r.metric.logScale) ", log scale" else "") + "). Variation: day-to-day CV.",
                style = ty.small, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Compact one-row variant (for a Today card or a list): label, verdict, a thin band. */
@Composable
fun BaselineRow(r: BaselineResult, a: Atmos, modifier: Modifier = Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Column(modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(r.metric.label, style = ty.body, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(if (r.status == BaselineStatus.CALIBRATING) "Day ${r.calibrationDay} of ${r.target}" else InsightFormat.verdictText(r),
                style = ty.body.copy(color = if (r.status == BaselineStatus.CALIBRATING) tk.text.secondary else InsightFormat.verdictColor(r, a)), maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.height(6.dp))
        Box { if (r.status == BaselineStatus.CALIBRATING) CalibrationDots(r.calibrationDay, r.target, a) else BaselineBand(r, a, height = 12.dp, showLabels = false) }
    }
}
