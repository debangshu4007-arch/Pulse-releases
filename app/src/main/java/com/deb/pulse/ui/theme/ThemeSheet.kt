package com.deb.pulse.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.fx.Atmos

/**
 * A theme's token sheet + sample card set, drawn entirely from `PulseTheme.tokens` (design/screens-v1.0/themes
 * renders, and a reference for what migrated screens should look like in each theme). Not used by the app UI.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThemeSheet(modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val sp = PulseSpace
    val fails = ContrastAudit.failures(tk)
    Column(modifier.fillMaxWidth().background(tk.surface.page)) {
        // hero (one atmosphere per screen)
        TokenHero(tk, tk.atmos.recovery, Modifier.fillMaxWidth().height(250.dp), sky = tk.atmos.sky.recovery) {
            Column(Modifier.align(Alignment.BottomStart).padding(horizontal = sp.edge, vertical = 20.dp)) {
                Text("RECOVERY", style = ty.overline.copy(color = tk.text.primary.copy(alpha = 0.85f)))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("82", style = ty.display)
                    Text("%", style = ty.unit.copy(color = tk.text.primary, fontSize = 22.sp), modifier = Modifier.padding(bottom = 12.dp, start = 2.dp))
                }
                Text("Optimal for a hard day", style = ty.body)
            }
        }
        Column(Modifier.padding(horizontal = sp.edge), verticalArrangement = Arrangement.spacedBy(sp.cardGap)) {
            Text("${tk.name} · ${if (tk.dark) "dark" else "light"} · text ${"%.1f".format(ContrastAudit.worstText(tk))}:1 · " +
                if (fails.isEmpty()) "AA ✓ (${ContrastAudit.checks(tk).size} checks)" else "${fails.size} below AA (legacy)", style = ty.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(sp.cardGap)) {
                SampleTile("Strain", "12.4", null, tk.atmos.strain, tk.metric.strain, 0.62f, Modifier.weight(1f))
                SampleTile("Sleep", "7 h 48", "min", tk.atmos.sleep, tk.metric.sleep, 0.84f, Modifier.weight(1f), chip = "Short" to tk.status.warn)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(sp.cardGap)) {
                SampleTile("Resting HR", "52", "bpm", tk.atmos.heart, tk.metric.rhr, 0.4f, Modifier.weight(1f))
                SampleTile("Water", "1.4", "L", tk.atmos.rest, tk.metric.water, 0.56f, Modifier.weight(1f))
            }
            // list card with a toggle and a status chip
            TokenGlassBox(tk, Modifier.fillMaxWidth(), shape = PulseShapes.l, padding = 0.dp) {
                Column {
                    ListRow("Weight", "72.1 kg", tk.metric.weight)
                    Box(Modifier.fillMaxWidth().height(1.dp).background(tk.glass.hairline))
                    ListRow("Blood pressure", "118/76", tk.metric.bp, trailing = { StatusChip("Rising", tk.status.warn) })
                    Box(Modifier.fillMaxWidth().height(1.dp).background(tk.glass.hairline))
                    ListRow("Haptics", null, tk.metric.supplements, trailing = { GlassToggle(true, {}) })
                    Box(Modifier.fillMaxWidth().height(1.dp).background(tk.glass.hairline))
                    ListRow("Keep workouts", null, tk.metric.train, trailing = { GlassToggle(false, {}) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(sp.chipGap), verticalAlignment = Alignment.CenterVertically) {
                PulseButton("Save", {}, Modifier.weight(1f))
                PulseButton("Cancel", {}, Modifier.weight(1f), kind = ButtonKind.Secondary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(sp.chipGap), verticalAlignment = Alignment.CenterVertically) {
                PulseButton("Delete", {}, Modifier.weight(1f), kind = ButtonKind.Destructive)
                PulseButton("Estimate", {}, Modifier.weight(1f), enabled = false)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(sp.chipGap), verticalArrangement = Arrangement.spacedBy(sp.chipGap)) {
                StatusChip("Better", tk.status.success); StatusChip("Rising", tk.status.warn); StatusChip("Low", tk.status.error); StatusChip("Syncing", tk.status.info)
            }
            Box(Modifier.fillMaxWidth().height(14.dp).drawBehind { drawTokenMeter(tk, 0.72f, tk.bar(tk.atmos.sleep)) })
            Box(Modifier.fillMaxWidth().height(14.dp).drawBehind { drawTokenMeter(tk, 0.9f, tk.hue.meter) })
            PulseDialogCard("Finish workout?", DialogAction("Finish", {}), body = "2 sets with reps were not ticked. They will be saved.",
                dismiss = DialogAction("Keep going", {}), a = tk.atmos.train)
            MenuPreview()
            SampleDock()
            Spacer(Modifier.height(4.dp))
            Text("TOKENS", style = ty.overline)
            SwatchRow("surface", listOf("page" to tk.surface.page, "tile" to tk.surface.tile, "raised" to tk.surface.raised, "sheet" to tk.surface.sheet,
                "glass" to tk.glass.surfaceUnder, "track" to tk.surface.track))
            TextPairs()
            SwatchRow("hue", listOf("green" to tk.hue.green, "lime" to tk.hue.lime, "yellow" to tk.hue.yellow, "orange" to tk.hue.orange, "red" to tk.hue.red,
                "cyan" to tk.hue.cyan, "teal" to tk.hue.teal, "blue" to tk.hue.blue, "purple" to tk.hue.purple, "pink" to tk.hue.pink))
            SwatchRow("metric", tk.metric.all.map { it.first.take(6) to it.second })
            Text("atmospheres", style = ty.bodyS)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                (listOf("Brand" to tk.brand) + tk.atmos.all).forEach { (n, a) -> AtmosChip(n, a) }
            }
            Text("chart", style = ty.bodyS)
            Box(Modifier.fillMaxWidth().height(10.dp).clip(PulseShapes.full).background(Brush.horizontalGradient(*tk.chart.heat.toTypedArray())))
            Box(Modifier.fillMaxWidth().height(10.dp).clip(PulseShapes.full).background(Brush.horizontalGradient(tk.chart.sleepMeter)))
            Box(Modifier.fillMaxWidth().height(10.dp).clip(PulseShapes.full).background(Brush.horizontalGradient(tk.atmos.sunsetCardStops)))
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SampleTile(label: String, value: String, unit: String?, a: Atmos, accent: Color, f: Float, modifier: Modifier, chip: Pair<String, Color>? = null) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    TokenGlassBox(tk, modifier.height(132.dp), a = a, glow = 0.35f, shape = PulseShapes.l, padding = PulseSpace.cardPad) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = ty.title, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                chip?.let { StatusChip(it.first, it.second) }
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, style = ty.num, maxLines = 1, softWrap = false)
                unit?.let { Text(it, style = ty.unit, modifier = Modifier.padding(start = 4.dp, bottom = 5.dp)) }
            }
            Box(Modifier.fillMaxWidth().height(8.dp).drawBehind { drawTokenMeter(tk, f, listOf(a.deep, accent)) })
        }
    }
}

@Composable
private fun ListRow(title: String, value: String?, dot: Color, trailing: (@Composable () -> Unit)? = null) {
    val ty = PulseTheme.type
    Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = PulseSpace.cardPad), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).background(dot, CircleShape))
        Spacer(Modifier.width(12.dp))
        Text(title, style = ty.labelL, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        value?.let { Text(it, style = ty.body.copy(color = PulseTheme.tokens.text.secondary)) }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); trailing() }
    }
}

@Composable
private fun MenuPreview() {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    Column(Modifier.width(220.dp).clip(PulseShapes.m).background(tk.surface.raised).border(1.dp, tk.glass.hairline, PulseShapes.m).padding(vertical = 4.dp)) {
        listOf("Rename", "Duplicate", "Move to folder").forEach { Text(it, style = ty.labelL, modifier = Modifier.height(48.dp).padding(horizontal = 16.dp, vertical = 14.dp)) }
        Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(tk.glass.hairline))
        Text("Delete routine", style = ty.labelL.copy(color = tk.readable(tk.status.error)), modifier = Modifier.height(48.dp).padding(horizontal = 16.dp, vertical = 14.dp))
    }
}

@Composable
private fun SampleDock() {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    Row(Modifier.fillMaxWidth().height(64.dp).clip(PulseShapes.full).background(tk.dock.fill).border(1.dp, tk.dock.borderTop, PulseShapes.full).padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        listOf("Today", "Train", "Meditate", "Coach").forEachIndexed { i, l ->
            val on = i == 0
            Box(Modifier.weight(1f).height(52.dp).clip(PulseShapes.full).then(if (on) Modifier.background(Brush.verticalGradient(listOf(tk.brand.glow.copy(alpha = 0.35f), tk.brand.glow.copy(alpha = 0.12f)))) else Modifier),
                contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(18.dp).border(2.dp, if (on) tk.dock.iconActive else tk.dock.iconIdle, CircleShape))
                    Text(l, style = ty.dock.copy(color = if (on) tk.dock.iconActive else tk.dock.iconIdle), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SwatchRow(title: String, items: List<Pair<String, Color>>) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    Text(title, style = ty.bodyS)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { (n, c) ->
            Column(Modifier.width(52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(40.dp).clip(PulseShapes.s).background(c).border(1.dp, tk.glass.hairline, PulseShapes.s), contentAlignment = Alignment.Center) {
                    Text("%.1f".format(ColorMath.contrast(c, tk.surface.tile)), style = ty.bodyS.copy(fontSize = 9.sp, color = tk.inkOn(c)), maxLines = 1, softWrap = false)
                }
                Text(n, style = ty.bodyS.copy(fontSize = 9.sp), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
            }
        }
    }
}

@Composable
private fun TextPairs() {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(tk.surface.page, tk.surface.tile, tk.glass.surfaceUnder, tk.surface.sheet).forEach { s ->
            Column(Modifier.weight(1f).clip(PulseShapes.s).background(s).border(1.dp, tk.glass.hairline, PulseShapes.s).padding(8.dp)) {
                listOf(tk.text.primary, tk.text.secondary, tk.text.tertiary).forEach { c ->
                    Text("Aa ${"%.1f".format(ColorMath.contrast(c, s))}", style = ty.bodyS.copy(color = c), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun AtmosChip(name: String, a: Atmos) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    Box(Modifier.size(width = 84.dp, height = 46.dp).clip(PulseShapes.s).drawBehind { drawTokenAtmosphere(tk, a, a.deep, fadeTo = 1.6f) }
        .border(1.dp, tk.glass.hairline, PulseShapes.s).padding(6.dp), contentAlignment = Alignment.BottomStart) {
        Text(name, style = ty.bodyS.copy(fontSize = 10.sp, color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
    }
}

