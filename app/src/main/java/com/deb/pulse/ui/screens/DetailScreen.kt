package com.deb.pulse.ui.screens

import androidx.compose.foundation.background
import androidx.compose.ui.platform.testTag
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.data.DataCoverage
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.DayTimeline
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.score.TimelineBuilder
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.ActivityRow
import com.deb.pulse.ui.components.ChartPoint
import com.deb.pulse.ui.components.HourBars
import com.deb.pulse.ui.components.HrDayChart
import com.deb.pulse.ui.components.Hypnogram
import com.deb.pulse.ui.components.LegendItem
import com.deb.pulse.ui.components.NeedBars
import com.deb.pulse.ui.components.NightBars
import com.deb.pulse.ui.components.SleepWindows
import com.deb.pulse.ui.components.StageColors
import com.deb.pulse.ui.components.StatusChip
import com.deb.pulse.ui.components.Tile
import com.deb.pulse.ui.components.TileTitle
import com.deb.pulse.ui.components.TrendChart
import com.deb.pulse.ui.components.ZoneBars
import com.deb.pulse.ui.components.countUp
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.components.sweep
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.Atmos
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.sqrt

/** A contributing factor row: label, value text, an optional 0..1 bar and its colour. */
data class Factor(val label: String, val value: String, val frac: Float? = null, val color: Color = P.White)

/** Personal baseline for "vs your baseline": mean ± sd over the previous 30 days. */
data class Baseline(val mean: Double, val sd: Double, val n: Int) {
    val band: ClosedFloatingPointRange<Double> get() = (mean - sd)..(mean + sd)
}

/** Everything one metric page shows. Built by [metricSpec] (pure apart from colours). */
class MetricSpec(
    var atmos: Atmos,
    val value: Double?,
    val valueText: String,
    val unit: String,
    val status: Status,
    val series: (DailyScore) -> Double?,
    val chartMax: Double,
    val fmt: (Double) -> String,
    val barColor: (Double?) -> Color,
    val baseline: Baseline?,
    /** true = higher is better, false = lower is better, null = closer to baseline is better. */
    val higherBetter: Boolean?,
    val baselineFmt: (Double) -> String,
    val factors: List<Factor>,
    val how: String,
    val emptyWhat: String,
    val breakdownTitle: String,
    val breakdown: @Composable (grow: Float) -> Unit,
    val notes: List<String> = emptyList(),
    /** How to show "today − baseline" when a percentage means nothing (clock times): e.g. "−20 min". */
    val deltaFmt: ((Double) -> String)? = null,
    /** v0.7: grows through the day (strain, steps, max HR): today is "so far", never better / worse. */
    val cumulative: Boolean = false,
)

/**
 * [fullDay] (v0.7): for cumulative metrics (strain, steps, max HR) only earlier days with ≥ 12 h of heart-rate
 * coverage (or, without HR, any earlier day) count, so a half-recorded day can't drag the baseline down.
 */
internal fun baselineOf(all: List<DailyScore>, d: DailyScore?, fullDay: Boolean = false, f: (DailyScore) -> Double?): Baseline? {
    if (d == null) return null
    val prior = all.filter { it.date.isBefore(d.date) }
    val anyCov = prior.any { it.strain.coverageMin > 0 }
    val v = prior.filter { !fullDay || !anyCov || it.strain.coverageMin >= 12 * 60 }.takeLast(30).mapNotNull(f).filter { it > 0 || !fullDay }
    if (v.size < 3) return null
    val m = v.average(); val sd = sqrt(v.sumOf { (it - m) * (it - m) } / (v.size - 1)).coerceAtLeast(m * 0.02)
    return Baseline(m, sd, v.size)
}

/** v0.7: today's cumulative metrics (strain, steps, max HR) are still growing until the evening. */
internal fun inProgress(d: DailyScore?, now: java.time.LocalDateTime = java.time.LocalDateTime.now()): Boolean =
    d != null && d.date == now.toLocalDate() && now.hour < 21

private fun hm(min: Double) = "${(min / 60).toInt()}:${"%02d".format((min % 60).toInt())}"

/**
 * v0.6 metric page (Whoop / Bevel style): atmospheric hero with a big thin value and a "vs your baseline" bar, a
 * 7D / 30D / 90D trend with scrubbing, the day's breakdown (hypnogram, heart rate with zones, strain by activity…),
 * contributing factors, how it's computed, and an empty state that links to Data check. The whole page shares
 * bounds with its Today card (container transform).
 */
@Composable
fun DetailScreen(
    detail: Detail,
    scores: List<DailyScore>,
    coverage: DataCoverage,
    timelines: Map<LocalDate, DayTimeline> = emptyMap(),
    profile: UserProfile = UserProfile(),
    onDataCheck: () -> Unit = {},
    onBack: () -> Unit,
    /** v0.7: the palette of the card that was tapped (route "detail:X@Palette"); the hero uses exactly it. */
    palette: com.deb.pulse.ui.fx.Atmos? = null,
    /** v0.7: AI coach "What this means" paragraph and the "Ask about this" entry. */
    coachNote: String? = null,
    onAsk: (() -> Unit)? = null,
    /** v1.0 (v10b-today): opens a route (Bed & wake → `insights:regularity`); null = the page opens it in place. */
    onRoute: ((String) -> Unit)? = null,
) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val d = scores.lastOrNull()
    // v1.0 insights: robust personal baseline per metric (real scored days + the weight log; never demo data).
    val baselines = com.deb.pulse.ui.insights.rememberBaselines(scores)
    val baselineMetric = insightMetricFor(detail, d)
    var showRegularity by rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    var range by rememberSaveable { mutableIntStateOf(7) }
    val haptics = com.deb.pulse.ui.components.rememberHaptics()
    val spec = metricSpec(detail, d, scores, d?.let { timelines[it.date] }, coverage, profile, com.deb.pulse.ui.PulseTheme.tokens)
    palette?.let { spec.atmos = it }
    // v0.7: hero first; the sections below compose one frame later so the transform's first frame stays light.
    var ready by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    // v0.8.0: the sections compose ~40 ms into the transform (two frames after the hero, while the box is still
    // growing) and stagger in under the page-content fade, so no frame between ~200 and 333 ms shows an empty lower
    // half. Waiting for the container to settle (earlier v0.8 build) left the bottom of the page blank for ~130 ms.
    val anim = LocalAnimScope.current
    val settled = anim == null || anim.transition.currentState == anim.transition.targetState
    androidx.compose.runtime.LaunchedEffect(Unit) {
        // v0.8.1: one frame after the hero (not 40 ms), so the sections are already staggering in by ~66 ms.
        androidx.compose.runtime.withFrameNanos { }
        ready = true
    }
    val window = scores.takeLast(range)
    val hasHistory = scores.any { spec.series(it) != null }

    DetailContainer(detail.name, spec.atmos, Modifier.fillMaxSize()) {
      Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Hero(detail, spec, d, onBack, showBaseline = hasHistory)
        if (ready) Column(Modifier.padding(horizontal = 14.dp)) {
            CoachMeaning(detail, coachNote, spec.atmos, onAsk)
            // v1.1 (understand.md): "Understand your Strain / Recovery / Sleep" right under the overview.
            val understanding = androidx.compose.runtime.remember(detail, d) { understandingFor(detail, scores) }
            if (understanding != null && (spec.value != null || understanding.rows.isNotEmpty())) {
                val gu = sweep(1f, 70, from = 0.6f, damping = 0.72f, stiffness = 260f)
                UnderstandSection(understanding, spec.atmos, gu, Modifier.section(0), startExpanded = detail == Detail.STRAIN)
                Spacer(Modifier.height(12.dp))
            }
            if (spec.value == null) {
                com.deb.pulse.ui.fx.EmptyState(
                    if (hasHistory) "No ${spec.emptyWhat} today" else "No ${spec.emptyWhat} yet",
                    if (hasHistory) "Nothing for today yet. Older days are in the trend below. Pull to refresh on Today after your watch syncs."
                    else "Pulse hasn't received any ${spec.emptyWhat} from Health Connect yet. Check that Health Connect sync is on in your watch app (Fitbit / Google Health → Connections → Partner apps) and all permissions are allowed in Data check.",
                    Modifier.section(0), a = spec.atmos,
                ) { PillButton("Open Data check", tk.hue.cyan, onClick = onDataCheck) }
                Spacer(Modifier.height(10.dp))
            }
            if (hasHistory) {
            Row(Modifier.section(0), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(7, 30, 90).forEach { r -> com.deb.pulse.ui.fx.GlassChip("${r}D", r == range, spec.atmos.hi) { if (r != range) { range = r; haptics.tick() } } }
            }
            Spacer(Modifier.height(10.dp))
            // v0.8.1: bars open at 60 % of their height and spring up (never from zero while the page flies in).
            val growth = sweep(1f, 60, from = 0.6f, damping = 0.72f, stiffness = 260f)
            Tile(Modifier.fillMaxWidth().section(1), glow = spec.atmos) {
                Column {
                    val vals = window.mapNotNull(spec.series)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TileTitle("${range}-day trend")
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                            if (vals.isNotEmpty()) Text("avg ${spec.fmt(vals.average())}", style = ty.small.copy(color = tk.text.primary), maxLines = 1)
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    androidx.compose.runtime.key(range) {
                        TrendChart(window.map { ChartPoint(it.date.format(shortDate), spec.series(it), spec.barColor(spec.series(it))) },
                            spec.chartMax, spec.fmt, growth, baseline = spec.baseline?.mean)
                    }
                    // v1.0 (#24): the faint dashed baseline caption is gone; "Your normal" below shows the robust range.
                }
            }
            // v1.0 insights: "Your normal" (robust range, calibration, verdict) right after the trend.
            baselineMetric?.let { m -> baselines[m] }?.takeIf { b -> baselineMetric != com.deb.pulse.score.insights.InsightMetric.SPO2 || b.days > 0 || d?.spo2 != null }?.let { b ->
                Spacer(Modifier.height(12.dp))
                com.deb.pulse.ui.insights.BaselineSection(b, spec.atmos, Modifier.section(1))
            }
            if (detail == Detail.BEDWAKE) {
                Spacer(Modifier.height(12.dp))
                val reg = com.deb.pulse.ui.insights.rememberRegularity(scores)
                com.deb.pulse.ui.insights.RegularityCard(reg.result, reg.nights, reg.today, reg.zone, Modifier.section(1).testTag("bedwake-regularity"),
                    onClick = { if (onRoute != null) onRoute(com.deb.pulse.ui.insights.InsightsRoutes.REGULARITY) else showRegularity = true })
            }
            Spacer(Modifier.height(12.dp))
            val g2 = sweep(1f, 110, from = 0.6f, damping = 0.72f, stiffness = 260f)
            Tile(Modifier.fillMaxWidth().section(2)) {
                Column { TileTitle(spec.breakdownTitle); Spacer(Modifier.height(8.dp)); spec.breakdown(g2) }
            }
            if (spec.factors.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                Tile(Modifier.fillMaxWidth().section(3)) {
                    Column {
                        TileTitle("Contributing factors")
                        Spacer(Modifier.height(4.dp))
                        spec.factors.forEach { FactorRow(it, g2) }
                    }
                }
            }
            } // hasHistory
            Spacer(Modifier.height(10.dp))
            Tile(Modifier.fillMaxWidth().section(4)) {
                Column {
                    TileTitle("How it's computed")
                    Spacer(Modifier.height(6.dp))
                    Text(spec.how.replace(" %", "\u00A0%"), style = ty.small.copy(color = tk.textDim(0.8f)))
                    (spec.notes + sourceNotes(coverage)).forEach { Text("• $it", style = ty.small, modifier = Modifier.padding(top = 4.dp)) }
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(28.dp))
        }
      }
    }
    if (showRegularity) {
        androidx.activity.compose.BackHandler { showRegularity = false }
        Box(Modifier.fillMaxSize().background(com.deb.pulse.ui.PulseTheme.tokens.surface.page)) {
            val reg = com.deb.pulse.ui.insights.rememberRegularity(scores)
            com.deb.pulse.ui.insights.RegularityScreen(reg.result, reg.nights, reg.today, reg.zone, onBack = { showRegularity = false })
        }
    }
}

/**
 * v1.0 insights mapping (insights.md): Detail page → baseline metric. HR, DEBT and BEDWAKE have none (Bed & wake links
 * to Schedule regularity instead); SpO2 only once it has a baseline day or a value today.
 */
internal fun insightMetricFor(detail: Detail, d: DailyScore?): com.deb.pulse.score.insights.InsightMetric? = when (detail) {
    Detail.RHR -> com.deb.pulse.score.insights.InsightMetric.RHR
    Detail.HRV -> com.deb.pulse.score.insights.InsightMetric.HRV
    Detail.SLEEP -> com.deb.pulse.score.insights.InsightMetric.SLEEP_DURATION
    Detail.BREATHING -> com.deb.pulse.score.insights.InsightMetric.RESP_RATE
    Detail.SPO2 -> com.deb.pulse.score.insights.InsightMetric.SPO2
    Detail.STEPS -> com.deb.pulse.score.insights.InsightMetric.STEPS
    Detail.STRAIN -> com.deb.pulse.score.insights.InsightMetric.STRAIN
    Detail.RECOVERY, Detail.DRIVERS -> com.deb.pulse.score.insights.InsightMetric.RECOVERY
    else -> null
}

/** v0.8.1 page sections: 45 ms apart, 260 ms each (fast start), with a slight (14 dp) upward slide. */
@Composable
private fun Modifier.section(i: Int): Modifier = staggerIn(i, stepMs = 45, durMs = 260, liftDp = 14f, easing = androidx.compose.animation.core.LinearOutSlowInEasing)

private fun sourceNotes(c: DataCoverage): List<String> = buildList {
    if (c.sourceApps.contains("demo")) add("DEMO DATA: synthetic values for previewing the UI. Turn off in Settings.")
    val src = c.sourceApps.filter { it != "demo" }.map { com.deb.pulse.diag.Sources.friendly(it) }.distinct()
    if (src.isNotEmpty()) add("Sources: ${src.joinToString()}")
}

@Composable
private fun FactorRow(f: Factor, grow: Float) {
    val tkf = com.deb.pulse.ui.PulseTheme.tokens
    // v1.0: the spec helpers still name legacy colours; map them onto the theme (white/grey roles, accents made readable).
    val factorInk: (Color) -> Color = { c -> when (c) { P.White -> tkf.text.primary; P.Grey, P.DimGrey -> tkf.text.secondary; else -> tkf.readable(c) } }
    val ty = com.deb.pulse.ui.PulseTheme.type
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(f.label, style = ty.body, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(f.value, style = ty.body.copy(color = factorInk(f.color)), maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 8.dp))
        }
        f.frac?.let { com.deb.pulse.ui.fx.MiniBar((it * grow).coerceIn(0f, 1f), listOf(f.color.copy(alpha = 0.45f), f.color), Modifier.fillMaxWidth().padding(top = 4.dp)) }
    }
}

@Composable
private fun Hero(detail: Detail, spec: MetricSpec, d: DailyScore?, onBack: () -> Unit, showBaseline: Boolean = true) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val p = sweep(1f, 80)
    val n = countUp(spec.value ?: 0.0, 80, key = "m:${detail.name}")
    val stops = tk.atmos.gradientStops(spec.atmos)
    // v0.8.1: the hero reports its height to the container (skin + fit-scale) and fades its background in with the
    // container's progress, so the skin and the hero meet frame for frame.
    val ci = LocalContainer.current
    val hm = Modifier.fillMaxWidth().then(if (ci != null) Modifier.onSizeChanged { ci.heroH = it.height } else Modifier)
    // Strain: a black sky so orange/red never mixes with a blue-black into brown.
    val sky = if (spec.atmos == tk.atmos.strain || spec.atmos == com.deb.pulse.ui.fx.Atmo.Strain) tk.atmos.sky.strain else tk.atmos.sky.detail
    val heroBox: @Composable (@Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) -> Unit = { c ->
        if (stops != null) com.deb.pulse.ui.fx.GradientHero(stops, hm, fadeIn = true, progress = ci?.heroAlpha, content = c)
        else com.deb.pulse.ui.fx.AtmosHero(spec.atmos, hm, sky = sky, fadeIn = true, progress = ci?.heroAlpha, content = c)
    }
    heroBox {
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.deb.pulse.ui.fx.BackPill("Today", onClick = onBack)
                // v1.0 (#5): the shared status chip (foundation API), sentence case, only for a notable state.
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    spec.status.text.takeIf { com.deb.pulse.ui.dash.StatusRule.notable(it) }?.let { t ->
                        com.deb.pulse.ui.theme.StatusChip(com.deb.pulse.ui.dash.StatusRule.sentence(t), if (spec.status.color == tk.text.secondary) com.deb.pulse.ui.PulseTheme.tokens.text.secondary else com.deb.pulse.ui.PulseTheme.tokens.text.primary)
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            // v1.3.4: the comet meter carries "RECOVERY · STATE" itself, so the page title isn't repeated above it
            val cometHero = detail == Detail.RECOVERY && com.deb.pulse.ui.components.HeroGaugeFlag.style() != com.deb.pulse.ui.components.HeroGaugeStyle.NONE
            if (!cometHero) Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(detail.title), style = ty.label.copy(color = tk.textDim(0.75f)), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            // v0.8.1: the shared numeral morphs like for like: just the number where the card shows just the number
            // (Recovery, Strain, Bed & wake), number + unit where the card shows its unit too.
            // v0.8.2: number only everywhere but Sleep debt (its card shows a mixed "1HR 05MIN" duration): the card's
            // unit is "BPM" and the page's "bpm", so a number+unit share cross-faded two copies of the value.
            val numOnly = detail != Detail.DEBT
            // v1.1.1 hero meter (roadmap/v1.1.1/meter.md): Recovery / Strain / Sleep wrap the numeral in the gauge when the flag is on.
            val heroGauge = com.deb.pulse.ui.components.HeroGaugeFlag.style()
            val numeralRow: @Composable () -> Unit = {
            Row(if (numOnly) Modifier else Modifier.sharedNum(detail), verticalAlignment = Alignment.Bottom) {
                // Count-up only for plain numbers; formatted values (durations, clock times, thousands) show as is.
                // A shared numeral shows the card's settled value (no count-up under the shared bounds: two different
                // numbers would cross-fade).
                val sharedHere = ci != null && detail in SharedNumeral
                val shown = if (spec.value == null) "—" else if (sharedHere || spec.valueText.any { it == ':' || it == ',' }) spec.valueText.removeSuffix(spec.unit).trim()
                    else spec.fmt(n).substringBefore(' ').let { if (spec.unit.isEmpty() || it.endsWith(spec.unit)) it.removeSuffix(spec.unit) else it }
                Text(shown, style = ty.display.copy(fontSize = 88.sp, lineHeight = 90.sp), maxLines = 1, softWrap = false,
                    modifier = if (numOnly) Modifier.sharedNum(detail) else Modifier)
                Text(" ${spec.unit}", style = ty.hero.copy(fontSize = 26.sp, color = tk.text.secondary),
                    modifier = Modifier.padding(bottom = 16.dp).then(when {
                        detail == Detail.RECOVERY -> Modifier.sharedNum(detail, "unit")
                        // the numeral flies on its own here, so its unit waits for it to land instead of floating apart
                        numOnly && ci != null -> Modifier.graphicsLayer { alpha = ((ci.progress.floatValue - 0.6f) / 0.3f).coerceIn(0f, 1f).let { it * it * (3 - 2 * it) } }
                        else -> Modifier
                    }), maxLines = 1, softWrap = false)
            }
            }
            if (heroGauge != com.deb.pulse.ui.components.HeroGaugeStyle.NONE && detail == Detail.RECOVERY) {
                // v1.3.4 comet meter: number above the band (shared with Today, number only), "RECOVERY · STATE" in the bowl.
                val sharedHere = ci != null && detail in SharedNumeral
                val shown = if (spec.value == null) "—" else if (sharedHere) spec.valueText.removeSuffix(spec.unit).trim()
                    else spec.fmt(n).substringBefore(' ').let { if (spec.unit.isEmpty() || it.endsWith(spec.unit)) it.removeSuffix(spec.unit) else it }
                com.deb.pulse.ui.components.CometMeter(spec.value?.let { kotlin.math.round(it).toInt() }, recoveryCometLabel(d), Modifier.fillMaxWidth().padding(top = 4.dp),
                    key = "detail:RECOVERY", delayMs = 80, prefix = cometPrefix(d)) { st, m ->
                    Text(shown, style = st, maxLines = 1, softWrap = false, modifier = m.sharedNum(detail))
                }
            } else if (heroGauge != com.deb.pulse.ui.components.HeroGaugeStyle.NONE && gaugeMetricOf(detail) != null)
                DetailGaugeBlock(detail, ((spec.value ?: 0.0) / spec.chartMax).toFloat(), heroGauge, numeralRow) else numeralRow()
            // v1.0.1: "Calibrating · day X of 4" while learning, then "Baseline: N days" once scored (Recovery page only)
            // (the comet meter already reads "CALIBRATING · DAY X OF 4" in its bowl, so the line isn't repeated under it)
            if (detail == Detail.RECOVERY && !(cometHero && d?.recovery?.status == RecoveryStatus.CALIBRATING)) com.deb.pulse.score.RecoveryLabels.detailLine(d?.recovery)?.let { line ->
                Text(line, style = ty.small.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp).testTag("recovery-baseline-line"), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            Spacer(Modifier.height(6.dp))
            if (showBaseline) com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth(), padding = 14.dp, glow = 0f) {
                // v0.8.3: status chosen once per page open, so it never flips mid-transit or on settle (Steps).
                val soFar = androidx.compose.runtime.remember(detail, d?.date) { spec.cumulative && inProgress(d) }
                VsBaseline(spec, p, soFar)
            }
            if (d != null) Text(d.date.format(dayHeader), style = ty.small.copy(color = tk.text.secondary), modifier = Modifier.padding(top = 8.dp), maxLines = 1)
        }
    }
}

/** "vs your baseline": delta text + a track with the personal range band and today's marker. */
@Composable
private fun VsBaseline(spec: MetricSpec, grow: Float, soFar: Boolean = false) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val b = spec.baseline; val v = spec.value
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (soFar) "so far today" else "vs your baseline", style = ty.small.copy(color = tk.textDim(0.7f)), modifier = Modifier.weight(1f), maxLines = 1)
            if (soFar && b != null && v != null) {
                Text("day in progress", style = ty.mid.copy(color = spec.atmos.hi), maxLines = 1)
            } else if (b != null && v != null && b.mean != 0.0) {
                val pct = (v - b.mean) / abs(b.mean) * 100
                val within = abs(v - b.mean) <= b.sd
                // Metrics without a "good direction" (strain, max HR, wake time) say higher / lower, never better / worse.
                val word = when {
                    within -> "typical"
                    spec.higherBetter == null -> if (pct > 0) "higher" else "lower"
                    (spec.higherBetter == true) == (pct > 0) -> "better"
                    else -> "worse"
                }
                val c = when (word) { "better" -> tk.hue.green; "worse" -> tk.hue.orange; "typical" -> tk.text.primary; else -> spec.atmos.hi }
                val delta = spec.deltaFmt?.invoke(v - b.mean) ?: kotlin.math.round(pct).let { p -> if (p == 0.0) "±0%" else (if (p > 0) "+" else "−") + "%.0f%%".format(abs(p)) }
                Text("$delta · $word", style = ty.mid.copy(color = c), maxLines = 1)
            } else Text(if (b == null) "building (3+ days)" else "—", style = ty.small.copy(color = tk.text.primary), maxLines = 1)
        }
        Spacer(Modifier.height(10.dp))
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(14.dp)) {
            val h = size.height
            drawRoundRect(tk.glass.fill(0.12f), cornerRadius = CornerRadius(h / 2))
            if (b != null) {
                val lo = minOf(b.mean - 3 * b.sd, v ?: b.mean); val hi = maxOf(b.mean + 3 * b.sd, v ?: b.mean)
                fun x(t: Double) = ((t - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f) * size.width
                val a = x(b.band.start); val e = x(b.band.endInclusive)
                drawRoundRect(Brush.horizontalGradient(listOf(spec.atmos.mid.copy(alpha = 0.5f), spec.atmos.hi.copy(alpha = 0.8f), spec.atmos.mid.copy(alpha = 0.5f)), a, e),
                    Offset(a, 0f), Size(e - a, h), CornerRadius(h / 2))
                drawLine(tk.glass.line(0.7f), Offset(x(b.mean), -2f), Offset(x(b.mean), h + 2f), 1.5f)
                if (v != null) {
                    val mx = x(b.mean) + (x(v) - x(b.mean)) * grow
                    drawCircle(tk.text.primary, h * 0.62f, Offset(mx, h / 2))
                    drawCircle(spec.atmos.hi, h * 0.36f, Offset(mx, h / 2))
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(if (b == null) "Pulse needs at least 3 earlier days to know your normal." else if (soFar)
            "A full day is usually ${spec.baselineFmt(b.band.start)}–${spec.baselineFmt(b.band.endInclusive)} · avg ${spec.baselineFmt(b.mean)} over ${b.n} days" else
            "Typical ${spec.baselineFmt(b.band.start)}–${spec.baselineFmt(b.band.endInclusive)} · avg ${spec.baselineFmt(b.mean)} over ${b.n} days",
            style = ty.small.copy(color = tk.textDim(0.7f)), maxLines = 2)
    }
}

// --------------------------------------------------------------------------------------------- per-metric specs

private fun last7(all: List<DailyScore>, f: (DailyScore) -> Double?) = all.takeLast(7).map { it.date.format(java.time.format.DateTimeFormatter.ofPattern("EEE")).take(2) to f(it) }

internal fun metricSpec(detail: Detail, d: DailyScore?, all: List<DailyScore>, tl: DayTimeline?, c: DataCoverage, profile: UserProfile, tk: com.deb.pulse.ui.theme.PulseTokens = com.deb.pulse.ui.theme.Presets.PulseDefault): MetricSpec = when (detail) {
    Detail.RECOVERY -> {
        val v = d?.recovery?.score?.toDouble()
        MetricSpec(
            tk.atmos.recovery(d?.recovery?.score), v, v?.let { fmt0(it) } ?: "—", "%", recoveryStatus(d), { it.recovery.score?.toDouble() }, 100.0, { "${fmt0(it)}%" },
            { recoveryColor(it?.toInt()) }, baselineOf(all, d) { it.recovery.score?.toDouble() }, true, { "${fmt0(it)}%" },
            factors = driverFactors(d),
            how = "Recovery compares last night's HRV, resting heart rate, sleep performance and breathing rate with your own 30-day baseline. " +
                "Each becomes a z-score (how many standard deviations from your normal, oriented so higher = better), weighted HRV 50 %, resting HR 25 %, sleep 15 %, breathing 10 % " +
                "(without HRV: resting HR 55 %, sleep 35 %), and mapped to 1–99 % with a normal curve. Green ≥ 67 %, yellow 34–66 %, red < 34 %.",
            emptyWhat = "recovery", breakdownTitle = "What moved it today",
            breakdown = { g -> DriverWeights(d, g) },
            notes = listOfNotNull(
                if (d?.recovery?.status == RecoveryStatus.CALIBRATING) "${com.deb.pulse.score.RecoveryLabels.calibrating(d.recovery.baselineDays)}: Pulse needs ${com.deb.pulse.score.RecoveryLabels.TARGET} nights to learn your normal." else null,
                if (!c.hrv) "No HRV received, so Recovery runs on resting HR + sleep + breathing (less sensitive)." else null,
                "An approximation of a Whoop-style score, not Whoop's algorithm (see ALGORITHMS.md).",
            ),
        )
    }
    Detail.DRIVERS -> {
        val r = d?.recovery
        MetricSpec(
            tk.atmos.recovery(r?.score), r?.score?.toDouble(), r?.score?.let { "$it" } ?: "—", "%", recoveryStatus(d), { it.recovery.score?.toDouble() }, 100.0, { "${fmt0(it)}%" },
            { recoveryColor(it?.toInt()) }, baselineOf(all, d) { it.recovery.score?.toDouble() }, true, { "${fmt0(it)}%" },
            factors = listOf(
                Factor("HRV ${d?.hrvRmssd?.let { "${fmt0(it)} ms" } ?: "—"}", zText(r?.zHrv), zFrac(r?.zHrv), zColor(r?.zHrv)),
                Factor("Resting HR ${d?.restingHr?.let { "${fmt0(it)} bpm" } ?: "—"}", zText(r?.zRhr), zFrac(r?.zRhr), zColor(r?.zRhr)),
                Factor("Sleep performance ${d?.sleep?.performance?.let { "${(it * 100).toInt()}%" } ?: "—"}", zText(r?.zSleep), zFrac(r?.zSleep), zColor(r?.zSleep)),
                Factor("Breathing ${d?.respRate?.let { "${fmt1(it)} rpm" } ?: "—"}", zText(r?.zResp), zFrac(r?.zResp), zColor(r?.zResp)),
            ),
            how = "Each driver is today's value against your last 30 days: z = (today − your mean) ÷ your spread. Bars to the right of the centre line help recovery; to the left hurt it. " +
                "Resting HR and breathing are flipped (lower / steadier is better). Weights: HRV 50 %, resting HR 25 %, sleep 15 %, breathing 10 %.",
            emptyWhat = "recovery drivers", breakdownTitle = "Driver weights today",
            breakdown = { g -> DriverWeights(d, g) },
        )
    }
    Detail.STRAIN -> {
        val s = d?.strain
        MetricSpec(
            tk.atmos.strain, s?.strain, s?.strain?.let { fmt1(it) } ?: "—", "/21", strainStatus(s?.strain), { it.strain.strain }, 21.0, { fmt1(it) }, { v -> androidx.compose.ui.graphics.lerp(tk.hue.orange, tk.hue.red, ((v ?: 0.0) / 21.0).toFloat().coerceIn(0f, 1f)) }, // v0.8.2 ember bars on the orange hero
            baselineOf(all, d, fullDay = true) { it.strain.strain }, null, { fmt1(it) },
            factors = listOfNotNull(
                s?.let { Factor("Banister TRIMP", fmt0(it.trimp), (it.trimp / 250).toFloat(), tk.hue.orange) },
                s?.let { Factor("Time in Z3–Z5", "${fmt0(it.zoneMinutes.drop(2).sum())} min", (it.zoneMinutes.drop(2).sum() / 90).toFloat(), tk.hue.yellow) },
                s?.let { Factor("Heart-rate coverage", hm(it.coverageMin) + " h", (it.coverageMin / 1440).toFloat(), tk.hue.teal) },
                d?.exerciseMin?.let { Factor("Exercise logged", "${fmt0(it)} min", (it / 120).toFloat(), tk.hue.lime) },
                (d?.activeKcal ?: d?.totalKcal)?.let { Factor(if (d?.activeKcal != null) "Active energy" else "Total energy", "${fmt0(it)} kcal", null, tk.text.secondary) },
            ),
            how = "Strain is cardiovascular load: Banister TRIMP summed over every minute of heart rate (heart-rate reserve weighted exponentially, 1.92 male / 1.67 female / 1.795 other, the average), " +
                "then log-scaled to 0–21 like Whoop. Max HR = 208 − 0.7 × age (${(208 - 0.7 * profile.age).toInt()} bpm). Gaps over 5 minutes are not counted.",
            emptyWhat = "strain", breakdownTitle = "Strain by activity",
            breakdown = { g -> StrainBreakdown(tl, profile, g) }, cumulative = true,
        )
    }
    Detail.SLEEP -> {
        val sl = d?.sleep
        MetricSpec(
            tk.atmos.sleep, sl?.score?.toDouble(), sl?.score?.let { "$it" } ?: "—", "%", sleepStatus(sl?.score), { it.sleep.score?.toDouble() }, 100.0, { "${fmt0(it)}%" },
            { sleepColor(it?.toInt()) }, baselineOf(all, d) { it.sleep.score?.toDouble() }, true, { "${fmt0(it)}%" },
            factors = if (sl == null || sl.inBedMin <= 0) emptyList() else listOf(
                Factor("Hours vs need", "${hm(sl.asleepMin)} / ${hm(sl.needMin)}", sl.performance?.toFloat(), tk.hue.purple),
                Factor("Efficiency (asleep ÷ in bed)", sl.efficiency?.let { "${(it * 100).toInt()}%" } ?: "—", sl.efficiency?.toFloat(), tk.hue.blue),
                Factor("Restorative (deep + REM)", sl.restorativeShare?.let { "${(it * 100).toInt()}%" } ?: "—", sl.restorativeShare?.let { (it / 0.5).toFloat() }, tk.hue.cyan),
                com.deb.pulse.coach.SleepTiming.consistencyShown(all).let { c -> Factor("Consistency", c?.let { "${(it * 100).toInt()}\u00A0%" } ?: "Needs 3 nights", c?.toFloat(), tk.hue.teal) },
            ),
            how = "Sleep performance = time asleep ÷ sleep need (7.5 h base, or your override, plus extra after hard strain and to repay recent debt), " +
                "blended with efficiency, deep + REM share and bed/wake consistency. 85 %+ is optimal.",
            emptyWhat = "sleep", breakdownTitle = "Last night",
            breakdown = { g -> SleepBreakdown(d, tl, g) },
            notes = listOfNotNull(if (!c.sleepStages) "No sleep stages received: efficiency and deep/REM are skipped and asleep = whole session." else null),
        )
    }
    Detail.HR -> {
        val v = todayValue(Detail.HR, d)
        MetricSpec(
            tk.atmos.recoveryLow, v, v?.let { fmt0(it) } ?: "—", "bpm", if (v == null) Status("NO DATA", tk.text.secondary) else Status(if (inProgress(d)) "MAX SO FAR" else "MAX", tk.hue.red), { todayValue(Detail.HR, it) }, 200.0, { "${fmt0(it)} bpm" },
            { tk.hue.red }, baselineOf(all, d, fullDay = true) { todayValue(Detail.HR, it) }, null, { fmt0(it) },
            factors = listOfNotNull(
                d?.hrDayAvg?.let { Factor("Average today", "${fmt0(it)} bpm", null, tk.text.primary) },
                d?.strain?.avgHr?.let { Factor("Average while worn", "${fmt0(it)} bpm", null, tk.text.primary) },
                d?.restingHr?.let { Factor("Resting", "${fmt0(it)} bpm", null, tk.hue.green) },
                Factor("Estimated max (208 − 0.7 × age)", "${(208 - 0.7 * profile.age).toInt()} bpm", null, tk.text.secondary),
            ),
            how = "Heart rate through the day from 1-minute buckets (average and maximum per minute), shown in 5-minute steps. Zones are fractions of your max HR: " +
                "Z1 50–60 %, Z2 60–70 %, Z3 70–80 %, Z4 80–90 %, Z5 90 %+. Minutes in zones feed Strain.",
            emptyWhat = "heart rate", breakdownTitle = "Through the day",
            breakdown = { g ->
                val pts = tl?.hr.orEmpty()
                HrDayChart(pts, profile.maxHr, g, activities = tl?.activities.orEmpty())
                Spacer(Modifier.height(12.dp))
                TileTitle("Time in zones")
                Spacer(Modifier.height(6.dp))
                ZoneBars(if (pts.isNotEmpty()) TimelineBuilder.zoneMinutes(pts, profile.maxHr) else d?.strain?.zoneMinutes ?: List(5) { 0.0 }, g)
            }, cumulative = true,
        )
    }
    Detail.HRV -> nightly(tk.atmos.dusk, d, all, { it.hrvRmssd }, "ms", { fmt0(it) }, hrvStatus(d), true, 160.0, "HRV",
        "HRV is the overnight RMSSD (root mean square of successive differences between heartbeats) your watch measures during deep sleep. Higher than your normal usually means a rested nervous system; " +
            "a drop of 10 %+ often follows hard training, alcohol, illness or poor sleep. Recovery uses ln(HRV) against your 30-day baseline.", tk.hue.purple)
    Detail.RHR -> {
        val base = nightly(tk.atmos.recovery, d, all, { it.restingHr }, "bpm", { fmt0(it) }, rhrStatus(d), false, 100.0, "resting heart rate",
            "Resting heart rate is your lowest steady heart rate, written daily by Google Health (or estimated by Pulse as the lowest 5-minute average during sleep, marked *). " +
                "Lower than your normal is a good sign; +5 bpm or more is a common early sign of fatigue or illness.", tk.hue.green)
        MetricSpec(base.atmos, base.value, base.valueText, base.unit, base.status, base.series, base.chartMax, base.fmt, base.barColor, base.baseline, base.higherBetter, base.baselineFmt,
            base.factors, base.how, base.emptyWhat, "Last 7 days · overnight", { g ->
                base.breakdown(g)
                val night = tl?.sleep
                val pts = tl?.hr.orEmpty().filter { night != null && !it.time.isBefore(night.start) && !it.time.isAfter(night.end) }
                if (pts.size >= 4) { Spacer(Modifier.height(12.dp)); TileTitle("Heart rate during sleep"); Spacer(Modifier.height(6.dp)); HrDayChart(pts, profile.maxHr, g, height = 120.dp) }
            }, notes = listOfNotNull(if (d?.restingHrEstimated == true) "Today's value is estimated from overnight heart rate (no resting HR record)." else null))
    }
    Detail.SPO2 -> nightly(tk.atmos.rest, d, all, { it.spo2 }, "%", { fmt1(it) }, d?.spo2?.let { spo2Status(it) } ?: Status("NO DATA", tk.text.secondary), true, 100.0, "SpO2",
        "Blood oxygen saturation averaged over the night. 95–100 % is normal at sea level; repeated nights under 93 % are worth mentioning to a doctor. " +
            "Google Health shares daily SpO2 through its cloud API (not through Health Connect).", tk.hue.cyan, floor = 85.0)
    Detail.BREATHING -> nightly(tk.atmos.rest, d, all, { it.respRate }, "rpm", { fmt1(it) }, breathingStatus(d, all), null, 24.0, "breathing rate",
        "Breaths per minute during your main sleep. It's very stable night to night, so a jump of 1+ rpm above your normal is a useful early signal of illness or overreaching. " +
            "Recovery counts any deviation from your baseline (either way) as worse.", tk.hue.teal)
    Detail.DEBT -> {
        val v = d?.sleep?.takeIf { all.any { s -> s.sleep.inBedMin > 0 } }?.debtMin
        MetricSpec(
            tk.atmos.sleep, v?.div(60), v?.let { hm(it) } ?: "—", "h", if (v == null) Status("NO DATA", tk.text.secondary) else Status(if (v < 15) "CLEAR" else if (v < 60) "SOME" else "HIGH", if (v < 15) tk.hue.green else if (v < 60) tk.hue.yellow else tk.hue.red),
            { s -> s.sleep.debtMin.takeIf { s.sleep.inBedMin > 0 }?.div(60) }, maxOf(1.5, (all.takeLast(90).mapNotNull { s -> s.sleep.debtMin.takeIf { s.sleep.inBedMin > 0 } }.maxOrNull() ?: 0.0) / 60 * 1.25), { "${fmt1(it)} h" }, { tk.hue.blue },
            baselineOf(all, d) { s -> s.sleep.debtMin.takeIf { s.sleep.inBedMin > 0 }?.div(60) }, false, { "${fmt1(it)} h" },
            factors = listOfNotNull(d?.sleep?.let { Factor("Need tonight", hm(it.needMin) + " h", (it.needMin / 600).toFloat(), tk.hue.purple) },
                d?.sleep?.takeIf { it.inBedMin > 0 }?.let { Factor("Slept last night", hm(it.asleepMin) + " h", (it.asleepMin / 600).toFloat(), tk.hue.blue) }),
            how = "Sleep debt is how far your last 7 nights fell short of your base need, weighted toward recent nights. Pulse adds part of it to tonight's need, so a short night asks for a little more tomorrow.",
            emptyWhat = "sleep", breakdownTitle = "Asleep vs need · last 7 nights",
            // Debt is often near zero, so a percentage explodes; show the difference in minutes (value and baseline are hours).
            deltaFmt = { h -> (h * 60).let { m -> if (abs(m) < 0.5) "±0 min" else (if (m > 0) "+" else "−") + "${abs(m).toInt()} min" } },
            breakdown = { g -> NeedBars(all.takeLast(7).map { Triple(it.date.format(shortDate), it.sleep.asleepMin.takeIf { _ -> it.sleep.inBedMin > 0 }, it.sleep.needMin) }, g) },
        )
    }
    Detail.BEDWAKE -> {
        val w = d?.sleep?.wake
        val wakeMin = w?.atZone(java.time.ZoneId.systemDefault())?.let { it.hour * 60.0 + it.minute }
        MetricSpec(
            tk.atmos.sunsetCard, wakeMin, clock(w), "wake", com.deb.pulse.coach.SleepTiming.consistencyShown(all).let { c -> if (c == null) Status(if (w == null) "NO DATA" else "NEW", tk.text.secondary) else if (c < 0.5) Status("Irregular", tk.hue.yellow) else Status("Steady", tk.hue.yellow) },
            { s -> s.sleep.wake?.atZone(java.time.ZoneId.systemDefault())?.let { it.hour * 60.0 + it.minute } }, 14 * 60.0, { "%02d:%02d".format((it / 60).toInt(), (it % 60).toInt()) },
            { tk.atmos.sunsetCard.hi }, baselineOf(all, d) { s -> s.sleep.wake?.atZone(java.time.ZoneId.systemDefault())?.let { it.hour * 60.0 + it.minute } }, null,
            { "%02d:%02d".format((it / 60).toInt(), (it % 60).toInt()) },
            factors = listOfNotNull(
                d?.sleep?.bedtime?.let { Factor("Bedtime", clock(it), null, tk.text.primary) },
                com.deb.pulse.coach.SleepTiming.consistencyShown(all).let { c -> Factor("Consistency", c?.let { "${(it * 100).toInt()}\u00A0%" } ?: "Needs 3 nights", c?.toFloat(), tk.hue.yellow) },
            ),
            how = "Consistency compares last night's bed and wake times with your previous 7 nights (Whoop-style): within ±30 minutes scores high. Regular times make it easier to fall asleep and wake rested.",
            emptyWhat = "sleep times", breakdownTitle = "Sleep windows · last 14 nights",
            breakdown = { g -> SleepWindows(all.takeLast(14).map { Triple(it.date.format(shortDate), it.sleep.bedtime, it.sleep.wake) }, g) },
            deltaFmt = { m -> (if (m >= 0) "+" else "−") + "${abs(m).toInt()} min" },
        )
    }
    Detail.STEPS -> {
        val v = todayValue(Detail.STEPS, d)
        MetricSpec(
            tk.atmos.train, v, v?.let { "%,d".format(it.toLong()) } ?: "—", "steps", if (v == null) Status("NO DATA", tk.text.secondary) else Status("${(v / 100).toInt()}% OF GOAL", tk.hue.lime),
            { it.steps?.toDouble() }, maxOf(12_000.0, (all.takeLast(90).mapNotNull { it.steps }.maxOrNull() ?: 0L) * 1.1), { "%,d".format(it.toLong()) }, { if ((it ?: 0.0) >= 10_000) tk.hue.lime else tk.hue.green },
            baselineOf(all, d, fullDay = true) { it.steps?.toDouble() }, true, { "%,d".format(it.toLong()) },
            factors = listOfNotNull(
                Factor("Goal", "10,000", ((v ?: 0.0) / 10_000).toFloat(), tk.hue.lime),
                Factor("Goal hit this week", "${all.takeLast(7).count { (it.steps ?: 0) >= 10_000 }}/7 days", null, tk.text.primary),
                (d?.activeKcal ?: d?.totalKcal)?.let { Factor(if (d?.activeKcal != null) "Active energy" else "Total energy", "${fmt0(it)} kcal", null, tk.text.secondary) },
            ),
            how = "Daily step total from your source (Health Connect aggregate, or Google Health's daily roll-up). Hourly bars come from the Google Health cloud when it's connected.",
            emptyWhat = "steps", breakdownTitle = if (tl?.hourlySteps != null) "Today by hour" else "This week",
            breakdown = { g -> val h = tl?.hourlySteps; if (h != null && h.any { it > 0 }) HourBars(h, g, color = tk.hue.lime) else NightBars(last7(all) { it.steps?.toDouble() }, tk.hue.lime, { "%.1fk".format(it / 1000) }, g, floor = 0.0) },
            cumulative = true,
        )
    }
}

private fun breathingStatus(d: DailyScore?, all: List<DailyScore>): Status {
    val v = d?.respRate ?: return Status("NO DATA", P.Grey)
    val b = baselineOf(all, d) { it.respRate } ?: return Status("NEW", P.Grey)
    return if (abs(v - b.mean) < 1.0) Status("NORMAL", P.Green) else Status(if (v > b.mean) "HIGH" else "LOW", P.Yellow)
}

/** Shared spec for the overnight metrics (HRV, resting HR, SpO2, breathing): nightly bars with the personal band. */
private fun nightly(
    a: Atmos, d: DailyScore?, all: List<DailyScore>, f: (DailyScore) -> Double?, unit: String, fmt: (Double) -> String, status: Status,
    higherBetter: Boolean?, max: Double, what: String, how: String, color: Color, floor: Double? = null,
): MetricSpec {
    val v = d?.let(f)
    val b = baselineOf(all, d, f = f)
    return MetricSpec(
        a, v, v?.let(fmt) ?: "—", unit, if (v == null) Status("NO DATA", P.Grey) else status, f,
        maxOf(max * 0.5, (all.takeLast(90).mapNotNull(f).maxOrNull() ?: max) * 1.15).coerceAtMost(max * 1.5).let { if (floor != null) maxOf(it, 100.0) else it },
        { "${fmt(it)} $unit" }, { color }, b, higherBetter, { "${fmt(it)} $unit" },
        factors = listOfNotNull(
            v?.let { Factor("Today", "${fmt(it)} $unit", null, P.White) },
            b?.let { Factor("30-day average", "${fmt(it.mean)} $unit", null, P.Grey) },
            b?.let { Factor("Typical range (±1 sd)", "${fmt(it.band.start)}–${fmt(it.band.endInclusive)}", null, P.Grey) },
            all.takeLast(7).mapNotNull(f).takeIf { it.size >= 2 }?.let { Factor("7-day average", "${fmt(it.average())} $unit", null, color) },
        ),
        how = how, emptyWhat = what, breakdownTitle = "Last 7 days",
        breakdown = { g -> NightBars(last7(all, f), color, fmt, g, band = b?.band, floor = floor) },
    )
}

private fun zText(z: Double?) = when { z == null -> "—"; z >= 0.5 -> "+${fmt1(z)}σ better"; z <= -0.5 -> "${fmt1(z)}σ worse"; else -> "${if (z >= 0) "+" else ""}${fmt1(z)}σ typical" }
private fun zFrac(z: Double?) = z?.let { ((it + 3) / 6).toFloat() }
private fun zColor(z: Double?) = when { z == null -> P.Grey; z >= 0.5 -> P.Green; z <= -0.5 -> P.Orange; else -> P.Teal }

private fun driverFactors(d: DailyScore?): List<Factor> {
    val r = d?.recovery ?: return emptyList()
    return listOf(
        Factor("HRV vs baseline", if (r.usedHrv) zText(r.zHrv) else "not available", zFrac(r.zHrv), zColor(r.zHrv)),
        Factor("Resting HR vs baseline", zText(r.zRhr), zFrac(r.zRhr), zColor(r.zRhr)),
        Factor("Sleep performance", zText(r.zSleep), zFrac(r.zSleep), zColor(r.zSleep)),
        Factor("Breathing-rate deviation", zText(r.zResp), zFrac(r.zResp), zColor(r.zResp)),
        Factor("Baseline days", "${r.baselineDays}", null, P.Grey),
    )
}

@Composable
private fun DriverWeights(d: DailyScore?, grow: Float) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val r = d?.recovery
    if (r == null || r.status == RecoveryStatus.NO_DATA) { Text("No recovery inputs for today yet.", style = ty.small); return }
    val parts = if (r.zHrv != null) listOf("HRV" to 50, "Resting HR" to 25, "Sleep" to 15, "Breathing" to 10) else listOf("Resting HR" to 55, "Sleep" to 35, "Breathing" to 10)
    val zs = mapOf("HRV" to r.zHrv, "Resting HR" to r.zRhr, "Sleep" to r.zSleep, "Breathing" to r.zResp)
    parts.forEach { (k, w) ->
        val z = zs[k]
        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(k, style = ty.body, modifier = Modifier.width(96.dp), maxLines = 1, softWrap = false)
            androidx.compose.foundation.Canvas(Modifier.weight(1f).height(10.dp)) {
                val h = size.height; val mid = size.width / 2
                drawRoundRect(tk.surface.track, cornerRadius = CornerRadius(h / 2))
                if (z != null) {
                    val f = (z / 3).toFloat().coerceIn(-1f, 1f) * grow
                    val wv = mid * abs(f); val x0 = if (f >= 0) mid else mid - wv
                    drawRoundRect(zColor(z), Offset(x0, 0f), Size(wv.coerceAtLeast(h), h), CornerRadius(h / 2))
                }
                drawLine(tk.glass.line(0.6f), Offset(mid, -2f), Offset(mid, h + 2f), 1.5f)
            }
            Text("$w%", style = ty.small.copy(color = tk.text.primary), modifier = Modifier.width(40.dp), textAlign = androidx.compose.ui.text.style.TextAlign.End, maxLines = 1)
        }
    }
}

@Composable
private fun StrainBreakdown(tl: DayTimeline?, profile: UserProfile, grow: Float) {
    val ty = com.deb.pulse.ui.PulseTheme.type
    val acts = tl?.activities.orEmpty()
    if (acts.isEmpty()) Text("No workouts recorded today. Strain comes from all-day heart rate.", style = ty.small)
    acts.forEachIndexed { i, a -> if (i > 0) Spacer(Modifier.height(12.dp)); ActivityRow(a, grow) }
    val pts = tl?.hr.orEmpty()
    if (pts.size >= 2) {
        Spacer(Modifier.height(14.dp))
        TileTitle("Heart rate through the day")
        Spacer(Modifier.height(6.dp))
        HrDayChart(pts, profile.maxHr, grow, activities = acts, height = 140.dp)
    }
}

@Composable
private fun SleepBreakdown(d: DailyScore?, tl: DayTimeline?, grow: Float) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val sl = d?.sleep
    val night = tl?.sleep
    if (sl == null || sl.inBedMin <= 0) { Text("No sleep recorded for last night.", style = ty.small); return }
    if (night != null) Hypnogram(night, grow) else Text("Stage timeline not available for this night.", style = ty.small)
    Spacer(Modifier.height(12.dp))
    val total = (sl.deepMin + sl.remMin + sl.lightMin + sl.awakeMin).coerceAtLeast(1.0)
    if (sl.stagesAvailable) {
        listOf(com.deb.pulse.score.Stage.AWAKE to sl.awakeMin, com.deb.pulse.score.Stage.REM to sl.remMin, com.deb.pulse.score.Stage.LIGHT to sl.lightMin, com.deb.pulse.score.Stage.DEEP to sl.deepMin)
            .chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    row.forEach { (st, m) ->
                        LegendItem(StageColors[st] ?: tk.hue.blue, if (st == com.deb.pulse.score.Stage.REM) "REM" else st.name.lowercase().replaceFirstChar { it.uppercase() }, "${hm(m)} · ${(m / total * 100).toInt()}%", Modifier.weight(1f))
                    }
                }
            }
    }
    Text("In bed ${clock(sl.bedtime)} → ${clock(sl.wake)} · asleep ${hm(sl.asleepMin)} of ${hm(sl.inBedMin)}", style = ty.small, modifier = Modifier.padding(top = 6.dp), maxLines = 2)
}

/** v0.7: the AI coach's (or the rule-based) "What this means" paragraph, plus the "Ask about this" entry. */
@Composable
private fun CoachMeaning(detail: Detail, note: String?, a: Atmos, onAsk: (() -> Unit)?) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    if (note == null && onAsk == null) return
    com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth().padding(bottom = 10.dp).section(0), a = a, glow = 0.28f, padding = 16.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.deb.pulse.ui.fx.CoachGlyph(a.hi)
                Spacer(Modifier.width(8.dp))
                TileTitle("Overview")
            }
            // v1.1: at most 3 short sentences (what happened · why · what next), even for notes cached before the new prompt.
            if (note != null) Text(tightenOverview(note).replace(" %", "\u00A0%"), style = ty.body.copy(color = tk.textDim(0.88f), lineHeight = 20.sp), modifier = Modifier.padding(top = 8.dp))
            if (onAsk != null) com.deb.pulse.ui.fx.GlassPill("Ask about this", a.hi, Modifier.padding(top = 12.dp), onClick = onAsk)
        }
    }
}
