package com.deb.pulse.ui.log

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.border
import androidx.compose.runtime.remember
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.insights.BaselineSection
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.log.BmiBand
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.BmiResult
import com.deb.pulse.log.Catalogue
import com.deb.pulse.log.HistoryEntry
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.fx.AtmosHero
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.fx.BackPill
import com.deb.pulse.ui.fx.EmptyGlyph
import com.deb.pulse.ui.fx.EmptyState
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.GradientMeter
import com.deb.pulse.ui.fx.GradientPill
import com.deb.pulse.ui.fx.IconChip
import com.deb.pulse.ui.fx.SquircleShape
import java.time.Instant
import java.time.ZoneId

// v1.0 wave B (v10b-medlog): theme tokens for this file (composable getters; capture into a local before a draw lambda).
private val tk: com.deb.pulse.ui.theme.PulseTokens
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.tokens
private val ty: com.deb.pulse.ui.PulseType
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.type

/**
 * History of one log metric (route `log:<KEY>`): atmospheric hero with today's total or the latest reading and a
 * 30-day sparkline, primary "Log" action, BMI card on the weight page, then entries grouped by day with source chips
 * (Manual · AI estimate · Health Connect, "also in …" for collapsed duplicates). Tap an entry to edit or delete it.
 * Stateless: the route wrapper ([LogHost]) feeds it from [com.deb.pulse.ui.LogViewModel].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MetricHistoryScreen(
    key: MetricKey, entries: List<HistoryEntry>, units: UnitSystem, now: Long, onBack: () -> Unit, onAdd: () -> Unit,
    onOpen: (LogRecord) -> Unit, modifier: Modifier = Modifier, bmi: BmiResult? = null, bmiCutoffs: BmiCutoffs = BmiCutoffs.ASIA_PACIFIC,
    onRelated: ((MetricKey) -> Unit)? = null, undo: String? = null, onUndo: () -> Unit = {}, scroll: ScrollState = rememberScrollState(),
    secondaryAction: Pair<String, () -> Unit>? = null, top: @Composable () -> Unit = {},
) {
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val def = Catalogue.of(key)
    val a = logAtmos(key)
    val records = entries.map { it.record }
    // v1.0 (insights.md): the weight page shows "Your normal" (90-day robust baseline) above the history list
    val weightBase = remember(records, today) { if (key == MetricKey.WEIGHT) weightBaseline(records, today, zone) else null }
    val (heroV, heroU, heroSub) = LogText.hero(key, records, units, today, zone)
    val trend = LogText.trend(key, records, zone)
    Box(modifier.fillMaxSize().background(tk.surface.page)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            AtmosHero(a, Modifier.fillMaxWidth(), sky = tk.atmos.sky.history, energy = 0.7f, fadeIn = true) {
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        BackPill("Today", onClick = onBack)
                        Spacer(Modifier.weight(1f))
                        IconChip(size = 40.dp, tint = a.hi) { MetricGlyph(key, tk.text.primary, size = 18.dp) }
                    }
                    Spacer(Modifier.height(24.dp))
                    Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(def.label), style = ty.overline.copy(color = tk.textDim(0.75f)))
                    Row(verticalAlignment = Alignment.Bottom) {
                        if (records.isEmpty()) Text("Nothing yet", style = ty.hero.copy(fontSize = 40.sp), maxLines = 1)
                        else Text(heroV, style = ty.display.copy(fontSize = if (heroV.length > 6) 52.sp else 72.sp), maxLines = 1, softWrap = false)
                        if (heroU.isNotEmpty() && records.isNotEmpty()) Text(" $heroU", style = ty.title.copy(color = tk.textDim(0.7f)), modifier = Modifier.padding(bottom = 12.dp), maxLines = 1)
                    }
                    if (records.isNotEmpty()) Text(heroSub.replaceFirstChar { it.uppercase() } + (records.maxByOrNull { it.ts }?.takeIf { heroSub == "latest" }?.let { " · " + LogFmt.whenText(it.ts, now) } ?: ""),
                        style = ty.bodyS.copy(color = tk.textDim(0.65f)), maxLines = 1)
                    if (trend.size >= 2) Sparkline(trend, a, Modifier.fillMaxWidth().height(64.dp).padding(top = 16.dp))
                    Spacer(Modifier.height(16.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        // v1.0: the page's one primary action, in the metric's atmosphere (the hero's), secondary as glass
                        PulseButton(if (key == MetricKey.MEAL) "Snap a meal" else "Log ${def.label.lowercase()}", onAdd, Modifier.weight(1f), a = a, height = 52.dp)
                        secondaryAction?.let { (label, act) -> PulseButton(label, act, kind = ButtonKind.Secondary, height = 52.dp) }
                    }
                }
            }
            Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 90.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                top()
                if (key == MetricKey.WEIGHT) BmiCard(bmi, bmiCutoffs, units, now, onRelated)
                if (key == MetricKey.BP && records.isNotEmpty()) BpTrendsCard(records, now, a)
                if (weightBase != null) BaselineSection(weightBase, a)
                if (key == MetricKey.WEIGHT && onRelated != null) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PulseButton("Height", { onRelated(MetricKey.HEIGHT) }, kind = ButtonKind.Secondary, height = 40.dp)
                        PulseButton("Body fat", { onRelated(MetricKey.BODY_FAT) }, kind = ButtonKind.Secondary, height = 40.dp)
                    }
                }
                if (entries.isEmpty()) {
                    EmptyState("Nothing logged yet", def.display.emptyHint, Modifier.padding(top = 8.dp), a = a, glyph = EmptyGlyph.DOTS)
                } else {
                    val groups = entries.groupBy { it.record.localDate(zone) }.toSortedMap(compareByDescending { it })
                    var i = 0
                    groups.forEach { (day, list) ->
                        Row(Modifier.fillMaxWidth().padding(top = 12.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(LogFmt.day(day, today), style = ty.labelL.copy(color = tk.text.secondary), modifier = Modifier.weight(1f))
                            LogText.dayTotal(key, list.map { it.record }, units)?.let { Text(it, style = ty.bodyS.copy(color = tk.textDim(0.8f)), maxLines = 1) }
                        }
                        list.forEach { e -> HistoryRow(e, units, a, Modifier.staggerIn(i++, key)) { onOpen(e.record) } }
                    }
                }
            }
        }
        if (undo != null) UndoPill(undo, onUndo)
    }
}

@Composable
private fun HistoryRow(e: HistoryEntry, units: UnitSystem, a: Atmos, modifier: Modifier, onClick: () -> Unit) {
    val r = e.record
    val (v, u) = LogText.value(r.payload, units)
    val tk = PulseTheme.tokens
    // v1.0: plain glass rows (no per-row glow: one atmosphere per screen)
    GlassCard(modifier.fillMaxWidth(), glow = 0f, shape = PulseShapes.m, padding = 16.dp, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(LogFmt.time(r.ts, r.zone()), style = ty.bodyS.copy(fontFeatureSettings = "tnum"), modifier = Modifier.width(48.dp), maxLines = 1, softWrap = false)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(v, style = ty.mid, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (u.isNotEmpty()) Text(" $u", style = ty.unit, maxLines = 1, modifier = Modifier.padding(bottom = 1.dp))
                }
                LogText.detail(r.payload).takeIf { it.isNotEmpty() && it != r.definition.label }?.let { Text(it, style = ty.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                r.notes?.takeIf { it.isNotBlank() }?.let { Text("“$it”", style = ty.bodyS.copy(color = tk.text.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(start = 8.dp)) {
                SourceChip(r.sourceLabel, LogFmt.sourceColor(tk, r.sourceType))
                e.alsoIn.firstOrNull()?.let { SourceChip("Also in $it", tk.hue.cyan, dim = true) }
            }
        }
    }
}

/** BMI (derived, never stored): value, band, where it sits on the bands, the formula with the inputs and their date. */
@Composable
fun BmiCard(bmi: BmiResult?, cutoffs: BmiCutoffs, units: UnitSystem, now: Long, onRelated: ((MetricKey) -> Unit)?) {
    val a = logAtmos(MetricKey.WEIGHT)
    val tk = PulseTheme.tokens
    GlassCard(Modifier.fillMaxWidth(), glow = 0f, shape = PulseShapes.l, padding = 16.dp) {
        if (bmi == null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("BMI", style = ty.overline)
                    Text("Needs a weight and a height", style = ty.title, maxLines = 1)
                    Text("Add your height in Profile, from your avatar (or let your scale write it to Health Connect); BMI updates with every weigh-in.", style = ty.bodyS, maxLines = 3)
                }
                if (onRelated != null) PulseButton("Add height", { onRelated(MetricKey.HEIGHT) }, kind = ButtonKind.Secondary, height = 40.dp)
            }
            return@GlassCard
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("BMI", style = ty.overline, modifier = Modifier.weight(1f))
                Text(if (cutoffs == BmiCutoffs.ASIA_PACIFIC) "Asia-Pacific bands" else "WHO bands", style = ty.bodyS, maxLines = 1)
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(LogFmt.fixed(bmi.rounded, 1), style = ty.hero, maxLines = 1)
                Text("  " + com.deb.pulse.log.BmiInputs.category(bmi.band, cutoffs), style = ty.title.copy(color = tk.readable(bandColor(tk, bmi.band))), modifier = Modifier.padding(bottom = 8.dp), maxLines = 1)
            }
            val lo = 15.0; val hi = 35.0
            GradientMeter(((bmi.bmi - lo) / (hi - lo)).toFloat(), listOf(tk.chart.bmiLow, a.mid, a.hi), height = 14.dp)
            Text("Bands: below ${LogFmt.num(cutoffs.underweight, 1)} · in range to ${LogFmt.num(cutoffs.overweight, 1)} · above ${LogFmt.num(cutoffs.obese, 1)}",
                style = ty.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(bmi.formula, style = ty.bodyS.copy(color = tk.textDim(0.8f)), maxLines = 1)
            Text("As of " + LogFmt.whenText(bmi.asOfTs, now).substringBeforeLast(' ') + " · BMI doesn't tell muscle from fat.", style = ty.bodyS, maxLines = 2)
        }
    }
}

private fun bandColor(tk: com.deb.pulse.ui.theme.PulseTokens, b: BmiBand) = when (b) { BmiBand.UNDER -> tk.status.info; BmiBand.HEALTHY -> tk.status.success; BmiBand.OVER -> if (com.deb.pulse.ui.theme.eva.EvaConsole.isEva(tk)) tk.hue.orange else tk.status.warn
    BmiBand.HIGH -> if (com.deb.pulse.ui.theme.eva.EvaConsole.isEva(tk)) tk.status.error else tk.hue.orange }

/**
 * v1.0 (insights.md): the weight baseline for the weight history page, from the logged weights (one per local day, the
 * last of the day wins; imports included, deleted ones are already gone from [records]). Null when nothing is weight.
 */
fun weightBaseline(records: List<LogRecord>, today: java.time.LocalDate, zone: ZoneId): com.deb.pulse.score.insights.BaselineResult? {
    val readings = records.sortedBy { it.ts }.mapNotNull { r -> (r.payload as? com.deb.pulse.log.Weight)?.let { r.localDate(zone) to it.kg } }
    if (readings.isEmpty()) return null
    return com.deb.pulse.score.insights.Baselines.compute(com.deb.pulse.score.insights.InsightMetric.WEIGHT,
        com.deb.pulse.score.insights.Baselines.weightSeries(readings), today)
}

/** "Deleted · Undo" glass capsule floating above the dock. */
@Composable
fun BoxScope.UndoPill(text: String, onUndo: () -> Unit) {
    val tk = PulseTheme.tokens
    Row(
        Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 24.dp).height(52.dp)
            .background(tk.surface.overlay, PulseShapes.full).border(1.dp, tk.glass.hairline, PulseShapes.full).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(text, style = ty.body, maxLines = 1)
        PulseButton("Undo", onUndo, kind = ButtonKind.Secondary, height = 40.dp)
    }
}

@Suppress("unused") private val keepSize = Modifier.size(1.dp)
