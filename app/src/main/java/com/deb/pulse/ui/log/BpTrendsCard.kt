package com.deb.pulse.ui.log

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.deb.pulse.log.Bp
import com.deb.pulse.log.LogRecord
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import com.deb.pulse.ui.theme.tokenGlass
import java.time.Instant
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Pure aggregation for Blood Pressure trend charts (7D / 30D / 90D). */
object BpTrends {
    data class Point(val ts: Long, val sys: Int, val dia: Int, val pulse: Int?)

    data class Summary(
        val points: List<Point>,
        val avgSys: Int,
        val avgDia: Int,
        val minSys: Int,
        val maxSys: Int,
        val minDia: Int,
        val maxDia: Int,
        val avgPulse: Int?,
    )

    fun summarize(records: List<LogRecord>, days: Int, now: Long, zone: ZoneId = ZoneId.systemDefault()): Summary? {
        val cutoff = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            .minusDays((days - 1).coerceAtLeast(0).toLong())
            .atStartOfDay(zone).toInstant().toEpochMilli()
        val pts = records.asSequence()
            .filter { !it.isDeleted && it.ts >= cutoff }
            .mapNotNull { r -> (r.payload as? Bp)?.let { bp -> Point(r.ts, bp.sys, bp.dia, bp.pulse) } }
            .sortedBy { it.ts }
            .toList()
        if (pts.isEmpty()) return null
        val avgSys = pts.map { it.sys }.average().roundToInt()
        val avgDia = pts.map { it.dia }.average().roundToInt()
        val pulses = pts.mapNotNull { it.pulse }
        val avgPulse = if (pulses.isEmpty()) null else pulses.average().roundToInt()
        return Summary(
            points = pts,
            avgSys = avgSys,
            avgDia = avgDia,
            minSys = pts.minOf { it.sys },
            maxSys = pts.maxOf { it.sys },
            minDia = pts.minOf { it.dia },
            maxDia = pts.maxOf { it.dia },
            avgPulse = avgPulse,
        )
    }
}

/** Dual-series Systolic / Diastolic trend card for the Blood Pressure history screen. */
@Composable
fun BpTrendsCard(records: List<LogRecord>, now: Long, a: Atmos, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    var days by rememberSaveable { mutableIntStateOf(30) }
    val summary = remember(records, days, now) { BpTrends.summarize(records, days, now) }

    Box(modifier.fillMaxWidth().tokenGlass(tk, PulseShapes.l, a, glow = 0.2f).padding(PulseSpace.cardPad)) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("BLOOD PRESSURE TRENDS", style = ty.overline.copy(color = tk.text.secondary), modifier = Modifier.weight(1f), maxLines = 1)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(7, 30, 90).forEach { d ->
                        MtChip("${d}D", days == d, a) { days = d }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            if (summary == null) {
                Text("No readings in the last $days days.", style = ty.bodyS.copy(color = tk.text.secondary))
            } else {
                val sysColor = tk.readable(a.hi)
                val diaColor = tk.readable(tk.hue.cyan)
                val refColor = tk.text.secondary.copy(alpha = 0.35f)
                val lo = min(summary.minDia, 70) - 5
                val hi = max(summary.maxSys, 130) + 5
                val span = (hi - lo).coerceAtLeast(10).toFloat()

                Box(Modifier.fillMaxWidth().height(150.dp)) {
                    Canvas(Modifier.fillMaxSize().padding(start = 32.dp, top = 8.dp, bottom = 8.dp, end = 8.dp)) {
                        fun yOf(v: Int): Float = size.height * (1f - (v - lo) / span)
                        val dash = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                        listOf(120, 80).forEach { ref ->
                            if (ref in lo..hi) {
                                val y = yOf(ref)
                                drawLine(refColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(), pathEffect = dash)
                            }
                        }
                        val pts = summary.points
                        fun xOf(i: Int): Float = if (pts.size <= 1) size.width / 2f else size.width * i / (pts.size - 1).toFloat()

                        if (pts.size >= 2) {
                            val sysPath = Path().apply {
                                pts.forEachIndexed { i, p ->
                                    val x = xOf(i); val y = yOf(p.sys)
                                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                                }
                            }
                            val diaPath = Path().apply {
                                pts.forEachIndexed { i, p ->
                                    val x = xOf(i); val y = yOf(p.dia)
                                    if (i == 0) moveTo(x, y) else lineTo(x, y)
                                }
                            }
                            drawPath(sysPath, sysColor, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                            drawPath(diaPath, diaColor, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                        }
                        val r = 3.5.dp.toPx()
                        pts.forEachIndexed { i, p ->
                            val x = xOf(i)
                            drawCircle(sysColor, r, Offset(x, yOf(p.sys)))
                            drawCircle(diaColor, r, Offset(x, yOf(p.dia)))
                        }
                    }
                    Column(Modifier.fillMaxSize().padding(vertical = 4.dp), verticalArrangement = Arrangement.SpaceBetween) {
                        Text("$hi", style = ty.small.copy(color = tk.text.secondary))
                        Text("$lo", style = ty.small.copy(color = tk.text.secondary))
                    }
                }

                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("● Systolic", style = ty.small.copy(color = sysColor))
                    Text("● Diastolic", style = ty.small.copy(color = diaColor))
                    Text("┄ 120/80 ref", style = ty.small.copy(color = tk.text.secondary))
                }
                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column {
                        Text("AVERAGE", style = ty.overline.copy(color = tk.text.secondary))
                        Text("${summary.avgSys}/${summary.avgDia} mmHg", style = ty.title.copy(color = tk.text.primary))
                    }
                    Column {
                        Text("RANGE", style = ty.overline.copy(color = tk.text.secondary))
                        Text("${summary.minSys}–${summary.maxSys} / ${summary.minDia}–${summary.maxDia}", style = ty.body.copy(color = tk.text.primary))
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(if (summary.avgPulse != null) "AVG PULSE" else "READINGS", style = ty.overline.copy(color = tk.text.secondary))
                        Text(if (summary.avgPulse != null) "${summary.avgPulse} bpm" else "${summary.points.size}", style = ty.body.copy(color = tk.text.primary))
                    }
                }
            }
        }
    }
}
