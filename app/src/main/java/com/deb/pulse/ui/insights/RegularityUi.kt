package com.deb.pulse.ui.insights

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.score.insights.NightTiming
import com.deb.pulse.score.insights.Regularity
import com.deb.pulse.score.insights.RegularityResult
import com.deb.pulse.score.insights.RegularityStatus
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.Tile
import com.deb.pulse.ui.components.TileTitle
import com.deb.pulse.ui.components.countUp
import com.deb.pulse.ui.components.sweep
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.Atmos
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Schedule regularity palette: the theme's Sleep atmosphere (it's about sleep timing; v1.0 default = Atmo.Sleep indigo). */
val RegularityAtmos: Atmos @androidx.compose.runtime.Composable get() = com.deb.pulse.ui.PulseTheme.tokens.atmos.sleep

/** Card / page headline: the score, or the calibration progress. */
private fun headline(r: RegularityResult): String = when (r.status) {
    RegularityStatus.READY -> r.band ?: ""
    RegularityStatus.CALIBRATING -> "Learning · ${r.nights.coerceAtMost(Regularity.MIN_NIGHTS)} of ${Regularity.MIN_NIGHTS} nights"
    RegularityStatus.NO_DATA -> "No sleep yet"
}

/**
 * The last [days] nights as horizontal sleep windows on a 20:00 → 12:00 clock axis (one row per wake day, oldest on
 * top), bed and wake ends rounded, with dashed guides at the mean bed and wake times. Missing nights stay empty.
 */
@Composable
fun SleepWindows(nights: List<NightTiming>, today: LocalDate, zone: ZoneId, a: Atmos, modifier: Modifier = Modifier, days: Int = Regularity.WINDOW,
                 rowH: Dp = 8.dp, gap: Dp = 4.dp, axis: Boolean = true, bedMean: Double? = null, wakeMean: Double? = null) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val grow = sweep(1f, 100, key = "sleepwin", from = 0.6f)
    val byDay = nights.groupBy { it.wakeDate }.mapValues { (_, v) -> v.maxBy { it.night.inBedMin } }
    val axisStart = 20 * 60.0 // 20:00 on the evening before the wake day
    val span = 16 * 60.0       // → 12:00
    /** 0..1 along the axis; an early bedtime (16:00-20:00) maps below 0 and is clamped by the caller. */
    fun pos(clockMin: Double): Double { var r = ((clockMin - axisStart) % 1440 + 1440) % 1440; if (r > 1200) r -= 1440; return r / span }
    Column(modifier.semantics { contentDescription = "Sleep windows for the last $days nights" }) {
        Canvas(Modifier.fillMaxWidth().height(rowH * days + gap * (days - 1))) {
            val rh = rowH.toPx(); val g = gap.toPx()
            for (i in 0 until days) {
                val d = today.minusDays((days - 1 - i).toLong())
                val y = i * (rh + g)
                drawRoundRect(tk.glass.fill(0.06f), Offset(0f, y), Size(size.width, rh), CornerRadius(rh / 2))
                val n = byDay[d] ?: continue
                val s = pos(Regularity.clockMin(n.night.start, zone)).coerceIn(0.0, 1.0)
                val e = (s + n.night.inBedMin / span).coerceIn(0.0, 1.0)
                val mid = (s + e) / 2
                val s1 = mid + (s - mid) * grow; val e1 = mid + (e - mid) * grow
                val x0 = (s1 * size.width).toFloat(); val x1 = maxOf((e1 * size.width).toFloat(), x0 + rh)
                val last = i == days - 1
                drawRoundRect(Brush.horizontalGradient(listOf(a.deep, a.mid, a.hi), x0, x1), Offset(x0, y), Size(x1 - x0, rh), CornerRadius(rh / 2),
                    alpha = if (last) 1f else 0.78f)
                n.night.stages.filter { it.stage == com.deb.pulse.score.Stage.AWAKE }.forEach { st ->
                    val ax = (pos(Regularity.clockMin(st.start, zone)) * size.width).toFloat()
                    val aw = (st.minutes / span * size.width).toFloat().coerceAtLeast(1.5f)
                    if (ax in x0..x1) drawRect(Color.Black.copy(alpha = 0.55f), Offset(ax, y), Size(aw, rh))
                }
            }
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx()))
            listOfNotNull(bedMean, wakeMean).forEach { m ->
                val x = (pos(m) * size.width).toFloat().coerceIn(0f, size.width)
                drawLine(tk.glass.line(0.45f), Offset(x, -2f), Offset(x, size.height + 2f), 1.dp.toPx(), pathEffect = dash)
            }
        }
        if (axis) {
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth()) {
                listOf("20:00", "00:00", "04:00", "08:00", "12:00").forEachIndexed { i, l ->
                    Text(l, style = ty.bodyS, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f),
                        textAlign = when (i) { 0 -> androidx.compose.ui.text.style.TextAlign.Start; 4 -> androidx.compose.ui.text.style.TextAlign.End; else -> androidx.compose.ui.text.style.TextAlign.Center })
                }
            }
        }
    }
}

/**
 * Today card "Schedule regularity" (registry id `regularity`, FULL). Score /100 + band, bed / wake spread, and the
 * last 14 nights as small sleep windows. Calibrating: progress text; no data: the card's empty hint.
 */
@Composable
fun RegularityCard(r: RegularityResult, nights: List<NightTiming>, today: LocalDate, zone: ZoneId, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val a = RegularityAtmos
    Tile(modifier.fillMaxWidth(), onClick = onClick, glow = a) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TileTitle("Schedule regularity", tk.readable(a.hi), Modifier.weight(1f))
                // v1.0 (#5): a pill only for a non-normal state (calibrating / no data), never "14 days" on a ready card.
                if (r.status != RegularityStatus.READY) com.deb.pulse.ui.theme.StatusChip(if (r.status == RegularityStatus.CALIBRATING) "Calibrating" else "No data", tk.text.secondary)
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(0.9f)) {
                    if (r.score != null) {
                        val n = countUp(r.score.toDouble(), 60, key = "regularity")
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text("%.0f".format(n), style = ty.hero, maxLines = 1, softWrap = false)
                            Text(" /100", style = ty.unitLegacy, modifier = Modifier.padding(bottom = 9.dp), maxLines = 1, softWrap = false)
                        }
                        Text(headline(r), style = ty.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    } else {
                        Text(if (r.status == RegularityStatus.NO_DATA) "No data" else "Learning", style = ty.num, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(8.dp))
                        if (r.status == RegularityStatus.CALIBRATING) CalibrationDots(r.nights.coerceAtMost(Regularity.MIN_NIGHTS), Regularity.MIN_NIGHTS, a)
                    }
                }
                Spacer(Modifier.padding(start = 12.dp))
                Box(Modifier.weight(1.1f)) {
                    SleepWindows(nights, today, zone, a, rowH = 4.dp, gap = 2.dp, axis = false, bedMean = r.bedMeanClock, wakeMean = r.wakeMeanClock)
                }
            }
            Spacer(Modifier.height(8.dp))
            val line = when {
                r.status == RegularityStatus.NO_DATA -> "Wear your tracker to bed to see how regular your sleep is"
                r.status == RegularityStatus.CALIBRATING -> "${r.nights.coerceAtMost(Regularity.MIN_NIGHTS)} of ${Regularity.MIN_NIGHTS} nights" +
                    (r.bedSdMin?.let { " · bedtime ±${Regularity.minText(it)}" } ?: "")
                else -> "Bedtime ±${Regularity.minText(r.bedSdMin!!)} · wake ±${Regularity.minText(r.wakeSdMin!!)}"
            }
            Text(line, style = ty.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

private val dayFmt = DateTimeFormatter.ofPattern("EEEE d MMMM")

/** Detail page for Schedule regularity (route `insights:regularity`). Self-contained: hero, nights, factors, method. */
@Composable
fun RegularityScreen(r: RegularityResult, nights: List<NightTiming>, today: LocalDate, zone: ZoneId, onBack: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val a = RegularityAtmos
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        com.deb.pulse.ui.fx.AtmosHero(a, Modifier.fillMaxWidth(), sky = com.deb.pulse.ui.PulseTheme.tokens.atmos.sky.detail, fadeIn = true) {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    com.deb.pulse.ui.fx.BackPill("Today", onClick = onBack)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        com.deb.pulse.ui.theme.StatusChip(when (r.status) { RegularityStatus.READY -> r.band ?: ""; RegularityStatus.CALIBRATING -> "Calibrating"; RegularityStatus.NO_DATA -> "No data" },
                            if (r.status == RegularityStatus.READY) tk.text.primary else tk.text.secondary)
                    }
                }
                Spacer(Modifier.height(18.dp))
                Text("SCHEDULE REGULARITY", style = ty.label.copy(color = tk.textDim(0.75f)), maxLines = 1, softWrap = false)
                if (r.score != null) Row(verticalAlignment = Alignment.Bottom) {
                    val n = countUp(r.score.toDouble(), 80, key = "regularity:page")
                    Text("%.0f".format(n), style = ty.display.copy(fontSize = 88.sp, lineHeight = 90.sp), maxLines = 1, softWrap = false)
                    Text(" /100", style = ty.hero.copy(fontSize = 26.sp, color = tk.textDim(0.65f)), modifier = Modifier.padding(bottom = 16.dp), maxLines = 1, softWrap = false)
                } else {
                    Text(if (r.status == RegularityStatus.NO_DATA) "No sleep yet" else "Learning", style = ty.hero, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 10.dp, bottom = 12.dp))
                    if (r.status == RegularityStatus.CALIBRATING) {
                        CalibrationDots(r.nights.coerceAtMost(Regularity.MIN_NIGHTS), Regularity.MIN_NIGHTS, a, Modifier.padding(bottom = 14.dp))
                    }
                }
                Text(when (r.status) {
                    RegularityStatus.READY -> "How alike your sleep and wake times were, day to day, over the last ${r.windowDays} days."
                    RegularityStatus.CALIBRATING -> "Learning your schedule: ${r.nights} of ${Regularity.MIN_NIGHTS} nights, ${r.pairs} of ${Regularity.MIN_PAIRS} back-to-back pairs."
                    RegularityStatus.NO_DATA -> "No sleep recorded in the last ${r.windowDays} days."
                }, style = ty.small.copy(color = tk.textDim(0.8f)), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(today.format(dayFmt), style = ty.small.copy(color = tk.textDim(0.6f)), modifier = Modifier.padding(top = 8.dp), maxLines = 1)
            }
        }
        Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile(Modifier.fillMaxWidth(), glow = a) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TileTitle("Last ${Regularity.WINDOW} nights", modifier = Modifier.weight(1f))
                        if (r.bedMeanClock != null && r.wakeMeanClock != null)
                            Text("avg ${Regularity.clockText(r.bedMeanClock)} → ${Regularity.clockText(r.wakeMeanClock)}", style = ty.small.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                    }
                    Spacer(Modifier.height(10.dp))
                    SleepWindows(nights, today, zone, a, bedMean = r.bedMeanClock, wakeMean = r.wakeMeanClock)
                    Spacer(Modifier.height(6.dp))
                    Text("Newest at the bottom. Dashed lines: your average bed and wake times.", style = ty.small, maxLines = 2)
                }
            }
            Tile(Modifier.fillMaxWidth()) {
                Column {
                    TileTitle("What goes into it")
                    Spacer(Modifier.height(4.dp))
                    Factor("Same state 24 h apart", r.agreement?.let { "${"%.0f".format(it * 100)}\u00A0%" } ?: "—", r.agreement?.toFloat(), a)
                    Factor("Bedtime spread (1 SD)", r.bedSdMin?.let { "±" + Regularity.minText(it) } ?: "—", r.bedSdMin?.let { spreadFrac(it) }, a)
                    Factor("Wake time spread (1 SD)", r.wakeSdMin?.let { "±" + Regularity.minText(it) } ?: "—", r.wakeSdMin?.let { spreadFrac(it) }, a)
                    Factor("Mid-sleep spread (1 SD)", r.midSdMin?.let { "±" + Regularity.minText(it) } ?: "—", r.midSdMin?.let { spreadFrac(it) }, a)
                    Factor("Weekend vs weekday", r.socialJetlagMin?.let { Regularity.minText(it) } ?: "—", r.socialJetlagMin?.let { spreadFrac(it, 180.0) }, a)
                    if (r.sriThisWeek != null && r.sriLastWeek != null)
                        Factor("This week vs last", "${"%.0f".format(r.sriThisWeek.coerceIn(0.0, 100.0))} vs ${"%.0f".format(r.sriLastWeek.coerceIn(0.0, 100.0))}", null, a)
                }
            }
            Tile(Modifier.fillMaxWidth()) {
                Column {
                    TileTitle("How it's computed")
                    Spacer(Modifier.height(6.dp))
                    Text("Sleep Regularity Index (Phillips et al. 2017): every minute of each noon-to-noon day is marked asleep or awake from your sleep sessions, " +
                        "then compared with the same minute the next day. Score = 200 × share of matching minutes − 100, shown from 0 to 100. Only back-to-back recorded days count; " +
                        "a missing night is skipped, never guessed. Needs ${Regularity.MIN_NIGHTS} nights and ${Regularity.MIN_PAIRS} pairs in ${Regularity.WINDOW} days.",
                        style = ty.small.copy(color = tk.textDim(0.8f)))
                    Regularity.explain(r).drop(if (r.status == RegularityStatus.READY) 0 else 1).forEach {
                        Text("• $it", style = ty.small, modifier = Modifier.padding(top = 4.dp))
                    }
                    Text("Weekend vs weekday = gap between mid-sleep on Sat/Sun mornings and on weekday mornings (2+ of each needed).", style = ty.small, modifier = Modifier.padding(top = 4.dp))
                    Text("Bands follow a large adult study (UK Biobank, median 81): 87+ very regular (top fifth) · 81–86 regular · 72–80 variable · under 72 irregular (bottom fifth). " +
                        "Pulse sees main sleep only, so scores can read a little higher.", style = ty.small, modifier = Modifier.padding(top = 4.dp))
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(28.dp))
        }
    }
}

/** Shorter spread = fuller bar (0 min → 1, [worst] min → 0). */
private fun spreadFrac(min: Double, worst: Double = 120.0): Float = (1.0 - min / worst).coerceIn(0.05, 1.0).toFloat()

@Composable
private fun Factor(label: String, value: String, frac: Float?, a: Atmos) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = ty.body, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(value, style = ty.body.copy(color = tk.text.primary), maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 8.dp))
        }
        frac?.let { com.deb.pulse.ui.fx.MiniBar(it, listOf(a.mid, a.hi), Modifier.fillMaxWidth().padding(top = 5.dp)) }
    }
}
