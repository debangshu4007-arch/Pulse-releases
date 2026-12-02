package com.deb.pulse.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.score.ActivityStrain
import com.deb.pulse.score.HrPoint
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.Stage
import com.deb.pulse.score.TimelineBuilder
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.fx.glowPath
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val hm = DateTimeFormatter.ofPattern("HH:mm")
private fun Instant.hm(): String = atZone(ZoneId.systemDefault()).format(hm)

val ZoneColors = listOf(P.Blue, P.Teal, P.Yellow, P.Orange, P.Red)
val StageColors = mapOf(Stage.AWAKE to P.Red, Stage.REM to P.Cyan, Stage.LIGHT to P.Blue, Stage.DEEP to P.Purple, Stage.ASLEEP_UNSPECIFIED to P.Blue, Stage.OUT_OF_BED to P.Red)

/** One-line legend chip: colour dot + label + value. */
@Composable
fun LegendItem(color: Color, label: String, value: String, modifier: Modifier = Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(50)).background(color))
        Text(" $label ", style = T.Small, maxLines = 1, softWrap = false)
        Text(value, style = T.Small.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
    }
}

/**
 * Sleep-stage hypnogram (Whoop/Bevel style): four lanes Awake / REM / Light / Deep, rounded stage blocks joined by
 * hairline steps, clock labels at bed, middle and wake. [grow] reveals it left to right.
 */
@Composable
fun Hypnogram(night: SleepNight, grow: Float, modifier: Modifier = Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val stageC = mapOf(Stage.AWAKE to tk.hue.red, Stage.REM to tk.hue.cyan, Stage.LIGHT to tk.hue.blue, Stage.DEEP to tk.hue.purple, Stage.ASLEEP_UNSPECIFIED to tk.hue.blue, Stage.OUT_OF_BED to tk.hue.red)
    val lanes = listOf(Stage.AWAKE, Stage.REM, Stage.LIGHT, Stage.DEEP)
    Column(modifier) {
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.width(44.dp).height(150.dp), verticalArrangement = Arrangement.SpaceAround) {
                lanes.forEach { Text(if (it == Stage.REM) "REM" else it.name.lowercase().replaceFirstChar { c -> c.uppercase() }, style = T.Small.copy(fontSize = 11.sp), maxLines = 1, softWrap = false) }
            }
            Canvas(Modifier.weight(1f).height(150.dp)) {
                val s0 = night.start.toEpochMilli().toFloat(); val span = (night.end.toEpochMilli() - night.start.toEpochMilli()).coerceAtLeast(1).toFloat()
                val laneH = size.height / lanes.size
                lanes.indices.forEach { i -> drawLine(tk.surface.track, Offset(0f, laneH * (i + 0.5f)), Offset(size.width, laneH * (i + 0.5f)), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 7f))) }
                val stages = night.stages.ifEmpty { listOf(com.deb.pulse.score.StageSpan(night.start, night.end, Stage.ASLEEP_UNSPECIFIED)) }
                val limit = size.width * grow
                var prev: Pair<Float, Float>? = null
                for (sp in stages) {
                    val lane = when (sp.stage) { Stage.AWAKE, Stage.OUT_OF_BED -> 0; Stage.REM -> 1; Stage.DEEP -> 3; else -> 2 }
                    val x0 = (sp.start.toEpochMilli() - s0) / span * size.width
                    val x1 = ((sp.end.toEpochMilli() - s0) / span * size.width).coerceAtMost(limit)
                    if (x0 > limit) break
                    val cy = laneH * (lane + 0.5f); val h = laneH * 0.62f
                    val c = stageC[sp.stage] ?: tk.hue.blue
                    prev?.let { (px, py) -> drawLine(Color.White.copy(alpha = 0.22f), Offset(px, py), Offset(x0, cy), 1.2f) }
                    if (x1 > x0) drawRoundRect(Brush.verticalGradient(listOf(c, c.copy(alpha = 0.55f)), startY = cy - h / 2, endY = cy + h / 2),
                        Offset(x0, cy - h / 2), Size((x1 - x0).coerceAtLeast(2f), h), CornerRadius(h / 3))
                    prev = x1 to cy
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 44.dp, top = 4.dp)) {
            Text(night.start.hm(), style = T.Small, modifier = Modifier.weight(1f), maxLines = 1)
            Text(Instant.ofEpochMilli((night.start.toEpochMilli() + night.end.toEpochMilli()) / 2).hm(), style = T.Small, maxLines = 1)
            Text(night.end.hm(), style = T.Small, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1)
        }
    }
}

/**
 * Heart rate through the day: zone bands (50/60/70/80/90 % of max HR) behind a glowing line coloured by zone, with
 * activity windows shaded. Drag to scrub (time + bpm readout).
 */
@Composable
fun HrDayChart(points: List<HrPoint>, maxHr: Double, grow: Float, modifier: Modifier = Modifier, activities: List<ActivityStrain> = emptyList(), height: androidx.compose.ui.unit.Dp = 170.dp) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val zoneC = tk.hue.let { listOf(it.blue, it.teal, it.yellow, it.orange, it.red) }
    val haptics = rememberHaptics()
    var sel by remember(points.size) { mutableIntStateOf(-1) }
    if (points.size < 2) { Text("No heart-rate samples for this day.", style = T.Small, modifier = modifier); return }
    val lo = (points.minOf { it.avg } - 8).coerceAtMost(maxHr * 0.4)
    val hi = (points.maxOf { it.max } + 6).coerceAtLeast(maxHr * 0.75).coerceAtMost(maxHr * 1.02)
    val t0 = points.first().time.epochSecond.toFloat(); val t1 = points.last().time.epochSecond.toFloat().coerceAtLeast(t0 + 1)
    Column(modifier) {
        val p = points.getOrNull(sel)
        Text(if (p == null) "${points.first().time.hm()}–${points.last().time.hm()} · peak ${points.maxOf { it.max }.toInt()} bpm" else
            "${p.time.hm()} · ${p.avg.toInt()} bpm avg · ${p.max.toInt()} max", style = T.Small.copy(color = tk.text.primary), maxLines = 1)
        Spacer(Modifier.height(4.dp))
        fun pick(x: Float, w: Float) {
            val i = ((x / w) * (points.size - 1)).toInt().coerceIn(0, points.lastIndex)
            if (i != sel) { sel = i; haptics.tick() }
        }
        Canvas(Modifier.fillMaxWidth().height(height)
            .pointerInput(points) { detectTapGestures { pick(it.x, size.width.toFloat()) } }
            .pointerInput(points) { detectDragGestures(onDragStart = { pick(it.x, size.width.toFloat()) }) { c, _ -> pick(c.position.x, size.width.toFloat()) } }) {
            fun y(v: Double) = (size.height * (1 - ((v - lo) / (hi - lo)))).toFloat()
            fun x(t: Instant) = (t.epochSecond - t0) / (t1 - t0) * size.width
            // zone bands
            listOf(0.5, 0.6, 0.7, 0.8, 0.9).forEachIndexed { i, f ->
                val top = y(if (i == 4) hi else maxHr * (f + 0.1)); val bot = y(maxHr * f)
                if (bot > 0 && top < size.height) drawRect(zoneC[i].copy(alpha = 0.07f), Offset(0f, top.coerceAtLeast(0f)), Size(size.width, (bot - top.coerceAtLeast(0f)).coerceAtLeast(0f)))
            }
            activities.forEach { a ->
                val ax = x(a.info.start).coerceIn(0f, size.width); val bx = x(a.info.end).coerceIn(0f, size.width)
                if (bx > ax) drawRoundRect(Color.White.copy(alpha = 0.06f), Offset(ax, 0f), Size(bx - ax, size.height), CornerRadius(8f))
            }
            val limit = size.width * grow
            // segments coloured by zone, glow under
            val path = Path()
            points.forEachIndexed { i, pt -> val px = x(pt.time); if (px <= limit) { if (i == 0) path.moveTo(px, y(pt.avg)) else path.lineTo(px, y(pt.avg)) } }
            glowPath(path, tk.hue.red.copy(alpha = 0.6f), 2.dp.toPx(), 10.dp.toPx(), 0.5f)
            for (i in 1 until points.size) {
                val a = points[i - 1]; val b = points[i]
                val ax = x(a.time); val bx = x(b.time)
                if (ax > limit) break
                if (b.time.epochSecond - a.time.epochSecond > 1800) continue // gap (watch off)
                val z = TimelineBuilder.zoneOf(b.avg, maxHr)
                drawLine(z?.let { zoneC[it] } ?: tk.text.primary.copy(alpha = 0.75f), Offset(ax, y(a.avg)), Offset(bx.coerceAtMost(limit), y(b.avg)), 2.2.dp.toPx(), StrokeCap.Round)
            }
            p?.let { pt ->
                val px = x(pt.time)
                drawLine(Color.White.copy(alpha = 0.5f), Offset(px, 0f), Offset(px, size.height), 1f)
                drawCircle(Color.White, 4.dp.toPx(), Offset(px, y(pt.avg)))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            Text(points.first().time.hm(), style = T.Small, modifier = Modifier.weight(1f), maxLines = 1)
            Text(points[points.size / 2].time.hm(), style = T.Small, maxLines = 1)
            Text(points.last().time.hm(), style = T.Small, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1)
        }
    }
}

/** Minutes in Z1..Z5 as five gradient bars with the label and value inside the row. */
@Composable
fun ZoneBars(minutes: List<Double>, grow: Float, modifier: Modifier = Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val zoneC = tk.hue.let { listOf(it.blue, it.teal, it.yellow, it.orange, it.red) }
    val m = (minutes.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
    val labels = listOf("Z1 50–60%", "Z2 60–70%", "Z3 70–80%", "Z4 80–90%", "Z5 90%+")
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        minutes.forEachIndexed { i, v ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(labels[i], style = T.Small, modifier = Modifier.width(82.dp), maxLines = 1, softWrap = false)
                Canvas(Modifier.weight(1f).height(12.dp)) {
                    drawRoundRect(tk.surface.track, cornerRadius = CornerRadius(size.height / 2))
                    val w = (size.width * (v / m).toFloat() * grow).coerceAtLeast(if (v > 0) size.height else 0f)
                    if (w > 0) drawRoundRect(Brush.horizontalGradient(listOf(zoneC[i].copy(alpha = 0.45f), zoneC[i]), 0f, w), size = Size(w, size.height), cornerRadius = CornerRadius(size.height / 2))
                }
                Text("${v.toInt()} min", style = T.Small.copy(color = tk.text.primary), modifier = Modifier.width(56.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1)
            }
        }
    }
}

/** Small per-day bars (e.g. last 7 nights) with an optional personal band and a value on the selected bar. */
@Composable
fun NightBars(items: List<Pair<String, Double?>>, color: Color, fmt: (Double) -> String, grow: Float, modifier: Modifier = Modifier, band: ClosedFloatingPointRange<Double>? = null, floor: Double? = null) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val vals = items.mapNotNull { it.second }
    if (vals.isEmpty()) { Text("No values in the last ${items.size} days.", style = T.Small, modifier = modifier); return }
    val lo = floor ?: (minOf(vals.min(), band?.start ?: vals.min()) * 0.85)
    val hi = maxOf(vals.max(), band?.endInclusive ?: vals.max()) * 1.05
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            fun y(v: Double) = (size.height * (1 - ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0))).toFloat()
            band?.let { b -> drawRect(color.copy(alpha = 0.10f), Offset(0f, y(b.endInclusive)), Size(size.width, y(b.start) - y(b.endInclusive))) }
            val slot = size.width / items.size; val bw = (slot * 0.5f).coerceAtMost(22.dp.toPx())
            items.forEachIndexed { i, (_, v) ->
                val cx = slot * (i + 0.5f)
                if (v == null) drawCircle(tk.text.tertiary, 2.dp.toPx(), Offset(cx, size.height - 3.dp.toPx()))
                else {
                    val top = size.height - (size.height - y(v)) * grow
                    val last = i == items.lastIndex
                    drawRoundRect(if (last) Brush.verticalGradient(listOf(color, color.copy(alpha = 0.4f))) else Brush.verticalGradient(listOf(color.copy(alpha = 0.55f), color.copy(alpha = 0.18f))),
                        Offset(cx - bw / 2, top), Size(bw, size.height - top), CornerRadius(bw / 2))
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            items.forEach { (l, v) ->
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(v?.let(fmt) ?: "—", style = T.Small.copy(color = tk.text.primary, fontSize = 11.sp), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
                    Text(l, style = T.Small.copy(fontSize = 10.5.sp), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
                }
            }
        }
    }
}

/** Asleep vs need per night: a grey "need" capsule with the asleep bar inside (Whoop sleep-debt style). */
@Composable
fun NeedBars(items: List<Triple<String, Double?, Double>>, grow: Float, modifier: Modifier = Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val m = items.maxOf { maxOf(it.second ?: 0.0, it.third) }.coerceAtLeast(60.0)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(7.dp)) {
        items.forEach { (label, asleep, need) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = T.Small, modifier = Modifier.width(48.dp), maxLines = 1, softWrap = false)
                Canvas(Modifier.weight(1f).height(14.dp)) {
                    val r = CornerRadius(size.height / 2)
                    drawRoundRect(tk.surface.track, size = Size(size.width * (need / m).toFloat(), size.height), cornerRadius = r)
                    if (asleep != null) {
                        val w = size.width * (asleep / m).toFloat() * grow
                        val c = if (asleep >= need * 0.95) tk.hue.purple else if (asleep >= need * 0.8) tk.hue.blue else tk.hue.orange
                        drawRoundRect(Brush.horizontalGradient(listOf(c.copy(alpha = 0.45f), c), 0f, w), size = Size(w.coerceAtLeast(size.height), size.height), cornerRadius = r)
                    }
                }
                Text(asleep?.let { "${(it / 60).toInt()}:${"%02d".format((it % 60).toInt())}" } ?: "—", style = T.Small.copy(color = tk.text.primary),
                    modifier = Modifier.width(44.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1)
            }
        }
    }
}

/** Bed → wake windows per night on a clock axis (18:00 → 14:00), the newest night highlighted. */
@Composable
fun SleepWindows(items: List<Triple<String, Instant?, Instant?>>, grow: Float, modifier: Modifier = Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val zone = ZoneId.systemDefault()
    fun hourOf(t: Instant): Float { val z = t.atZone(zone); var h = z.hour + z.minute / 60f; if (h < 18f) h += 24f; return h - 18f } // 0..20
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(150.dp)) {
            val rowH = size.height / items.size.coerceAtLeast(1)
            listOf(4f, 8f, 12f, 16f).forEach { h -> val x = size.width * h / 20f; drawLine(tk.surface.track, Offset(x, 0f), Offset(x, size.height), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 6f))) }
            items.forEachIndexed { i, (_, bed, wake) ->
                if (bed == null || wake == null) return@forEachIndexed
                val a = size.width * hourOf(bed) / 20f; val b = size.width * hourOf(wake) / 20f
                val cy = rowH * (i + 0.5f); val h = (rowH * 0.5f).coerceAtMost(10.dp.toPx())
                val last = i == items.lastIndex
                val w = ((b - a) * grow).coerceAtLeast(h)
                drawRoundRect(Brush.horizontalGradient(tk.chart.bedWake, a, a + w).let { it }, Offset(a, cy - h / 2), Size(w, h), CornerRadius(h / 2), alpha = if (last) 1f else 0.55f)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            listOf("18:00", "22:00", "02:00", "06:00", "10:00", "14:00").forEachIndexed { i, l ->
                Text(l, style = T.Small.copy(fontSize = 10.5.sp), modifier = Modifier.weight(1f), maxLines = 1, softWrap = false,
                    textAlign = if (i == 0) androidx.compose.ui.text.style.TextAlign.Start else if (i == 5) androidx.compose.ui.text.style.TextAlign.End else androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

/** 24 hourly step bars for today. */
@Composable
fun HourBars(hours: List<Long>, grow: Float, modifier: Modifier = Modifier, color: Color = com.deb.pulse.ui.PulseTheme.tokens.metric.steps) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val m = (hours.maxOrNull() ?: 0L).coerceAtLeast(1L)
    var sel by remember(hours) { mutableIntStateOf(hours.indexOf(hours.maxOrNull() ?: 0L)) }
    val haptics = rememberHaptics()
    Column(modifier) {
        Text("${"%02d".format(sel)}:00 · ${"%,d".format(hours.getOrElse(sel) { 0L })} steps", style = T.Small.copy(color = tk.text.primary), maxLines = 1)
        Spacer(Modifier.height(4.dp))
        Canvas(Modifier.fillMaxWidth().height(110.dp).pointerInput(hours) {
            detectTapGestures { val i = (it.x / size.width * 24).toInt().coerceIn(0, 23); if (i != sel) { sel = i; haptics.tick() } }
        }.pointerInput(hours) {
            detectDragGestures { c, _ -> val i = (c.position.x / size.width * 24).toInt().coerceIn(0, 23); if (i != sel) { sel = i; haptics.tick() } }
        }) {
            val slot = size.width / 24; val bw = slot * 0.62f
            hours.forEachIndexed { i, v ->
                val h = (size.height * (v.toFloat() / m) * grow).coerceAtLeast(if (v > 0) 3f else 1.5f)
                drawRoundRect(if (i == sel) color else color.copy(alpha = if (v > 0) 0.45f else 0.15f), Offset(slot * i + (slot - bw) / 2, size.height - h), Size(bw, h), CornerRadius(bw / 2))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            listOf("00", "06", "12", "18", "24").forEachIndexed { i, l ->
                Text(l, style = T.Small.copy(fontSize = 10.5.sp), modifier = Modifier.weight(1f), maxLines = 1,
                    textAlign = if (i == 0) androidx.compose.ui.text.style.TextAlign.Start else if (i == 4) androidx.compose.ui.text.style.TextAlign.End else androidx.compose.ui.text.style.TextAlign.Center)
            }
        }
    }
}

/** One activity row: name, time window, duration, a strain bar out of 21 and avg HR. */
@Composable
fun ActivityRow(a: ActivityStrain, grow: Float, modifier: Modifier = Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val min = (a.info.end.epochSecond - a.info.start.epochSecond) / 60
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // v1.1 (understand): theme type/colours (legacy T.Body was white-on-pink in Barbie Pink).
            val ty = com.deb.pulse.ui.PulseTheme.type
            Text(a.info.name, style = ty.body.copy(color = tk.text.primary), modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(a.strain?.let { "%.1f".format(it) } ?: "—", style = ty.mid.copy(color = tk.readable(tk.hue.cyan)), maxLines = 1)
        }
        Text("${a.info.start.hm()}–${a.info.end.hm()} · ${min} min" + (a.avgHr?.let { " · avg ${it.toInt()} bpm" } ?: "") + (a.info.kcal?.let { " · ${it.toInt()} kcal" } ?: ""),
            style = com.deb.pulse.ui.PulseTheme.type.small.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(4.dp))
        com.deb.pulse.ui.fx.MiniBar((((a.strain ?: 0.0) / 21.0).toFloat() * grow).coerceIn(0f, 1f), listOf(tk.hue.orange, tk.hue.cyan), Modifier.fillMaxWidth())
    }
}
