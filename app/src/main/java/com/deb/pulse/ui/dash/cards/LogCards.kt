package com.deb.pulse.ui.dash.cards

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.drawscope.clipRect
import com.deb.pulse.log.BmiBand
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.countUp
import com.deb.pulse.ui.components.sweep
import com.deb.pulse.ui.components.valueWithUnit
import com.deb.pulse.ui.dash.TodayLogs
import java.time.LocalDate

/*
 * v0.9 log cards on Today (ui/dash): Water, Weight (+BMI), Meals, Blood pressure, Pills & supplements, Check-in, ECG.
 * Each takes its slice of [TodayLogs], the Tile modifier the grid hands it (stagger, test tag, container key), the
 * card tap (registry target) and the quick-log "+" (DashRoutes.quickLog). Heights follow CardRegistry.baseHeightDp.
 */

@Composable
fun WaterCard(w: TodayLogs.WaterDay, modifier: Modifier, onOpen: () -> Unit, onQuickLog: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val a = tk.atmos.rest
    val v = countUp(w.ml, 200)
    DashTile(a, modifier, 140, onOpen) {
        Column {
            DashHeader("Water", tk.hue.cyan, quickLog = onQuickLog, quickLabel = "Log water")
            Spacer(Modifier.height(4.dp))
            Text(valueWithUnit(litres(v), if (w.ml < 1000) "ml" else "L"), maxLines = 1, softWrap = false)
            Spacer(Modifier.weight(1f))
            GlowBar(sweep(w.fraction, 240, from = 0.6f), a)
            Spacer(Modifier.height(6.dp))
            if (w.ml <= 0) EmptyHint("Tap + to log a glass", lines = 1)
            else Text("${(w.fraction * 100).toInt()}% of ${litres(w.goalMl)} L · ${w.glasses} ${if (w.glasses == 1) "drink" else "drinks"}",
                style = ty.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun WeightCard(w: TodayLogs.WeightNow?, today: LocalDate, modifier: Modifier, onOpen: () -> Unit, onQuickLog: () -> Unit,
               /** v1.1: BMI from Health Connect / profile inputs when there is no weight log yet. */
               bmiFallback: com.deb.pulse.log.BmiResult? = null,
               units: com.deb.pulse.log.UnitSystem = com.deb.pulse.log.UnitSystem.METRIC) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val a = tk.atmos.dusk
    val imp = units == com.deb.pulse.log.UnitSystem.IMPERIAL
    val u = if (imp) "lb" else "kg"
    fun conv(kg: Double) = if (imp) com.deb.pulse.log.Units.kgToLb(kg) else kg
    val bmi = w?.bmi ?: bmiFallback
    val bandColor = when (bmi?.band) { BmiBand.HEALTHY -> tk.hue.green; BmiBand.UNDER -> tk.hue.yellow
        // v1.0.1 EVA: warn = amber, high = alert red (other themes: yellow / orange as in v1.0)
        BmiBand.OVER -> if (com.deb.pulse.ui.theme.eva.EvaConsole.isEva(tk)) tk.hue.orange else tk.hue.yellow
        BmiBand.HIGH -> if (com.deb.pulse.ui.theme.eva.EvaConsole.isEva(tk)) tk.status.error else tk.hue.orange; null -> tk.text.secondary }
    DashTile(a, modifier, 140, onOpen) {
        Column {
            DashHeader("Weight", a.hi, quickLog = onQuickLog, quickLabel = "Log weight")
            Spacer(Modifier.height(4.dp))
            if (w == null && bmi != null) {
                // v1.1: no log yet, but a scale (Health Connect) or the profile gives a weight for BMI
                Text(valueWithUnit("%.1f".format(conv(bmi.weightKg)), u), maxLines = 1, softWrap = false)
                Text("From Health Connect or your profile", style = ty.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f))
                BmiLine(bmi, bandColor)
            } else if (w == null) {
                Text(valueWithUnit("—", u), maxLines = 1)
                Spacer(Modifier.weight(1f))
                EmptyHint("Log your weight to see BMI and trend")
            } else {
                val n = countUp(conv(w.kg), 220)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(valueWithUnit("%.1f".format(n), u), maxLines = 1, softWrap = false)
                    Spacer(Modifier.weight(1f))
                    Spark(w.series, a, Modifier.width(54.dp).height(26.dp).padding(bottom = 4.dp))
                }
                Text(w.delta7?.let { d -> (if (d > 0.05) "▲ " else if (d < -0.05) "▼ " else "") + "%.1f %s · 7 d".format(kotlin.math.abs(conv(d)), u) } ?: ("Logged " + whenText(w.ts, today)),
                    style = ty.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f))
                if (bmi != null) BmiLine(bmi, bandColor)
                else EmptyHint("Add your height in Profile for BMI", lines = 1)
            }
        }
    }
}

/** "BMI 22.9 · Normal" (v1.1: category word; the range and formula are on the BMI card / weight page). */
@Composable
private fun BmiLine(bmi: com.deb.pulse.log.BmiResult, bandColor: androidx.compose.ui.graphics.Color) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("BMI ", style = ty.label, maxLines = 1)
        Text("%.1f".format(bmi.rounded), style = ty.mid.copy(color = tk.text.primary), maxLines = 1)
        Spacer(Modifier.width(6.dp))
        val word = com.deb.pulse.log.BmiInputs.word(bmi.band)
        if (bmi.band == BmiBand.HEALTHY) Text(word, style = ty.small, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        else DashChip(word, bandColor)
    }
}

@Composable
fun MealsCard(m: TodayLogs.MealsDay, today: LocalDate, modifier: Modifier, onOpen: () -> Unit, onQuickLog: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val a = tk.atmos.sunset
    DashTile(a, modifier, 150, onOpen) {
        Column {
            DashHeader("Meals", tk.hue.orange, chip = if (m.entries.isEmpty()) null else "${m.entries.size} logged", chipColor = tk.text.secondary, quickLog = onQuickLog, quickLabel = "Log a meal")
            if (m.entries.isEmpty()) {
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    com.deb.pulse.ui.fx.BouncingDots(color = a.hi, dot = 5.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Nothing logged yet", style = ty.body, maxLines = 1)
                        EmptyHint("Snap a photo of your meal for an estimate")
                    }
                }
                Spacer(Modifier.weight(1f))
            } else {
                Spacer(Modifier.height(4.dp))
                val k = countUp(m.kcal ?: 0.0, 220)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(valueWithUnit(if (m.kcal == null) "—" else grouped(k), "kcal"), maxLines = 1, softWrap = false)
                    Spacer(Modifier.weight(1f))
                    val last = m.entries.last()
                    Text("${TodayLogs.mealLabel(last.type)} · ${whenText(last.ts, today)}", style = ty.small, maxLines = 1, modifier = Modifier.padding(bottom = 4.dp))
                }
                Spacer(Modifier.weight(1f))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Macro("Protein", m.proteinG, 120.0, tk.hue.cyan, Modifier.weight(1f))
                    Macro("Carbs", m.carbsG, 250.0, tk.hue.yellow, Modifier.weight(1f))
                    Macro("Fat", m.fatG, 70.0, tk.hue.pink, Modifier.weight(1f))
                }
                Spacer(Modifier.height(6.dp))
                Text(m.entries.takeLast(2).joinToString("  ·  ") { it.title }, style = ty.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Macro(label: String, g: Double?, ref: Double, c: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Column(modifier) {
        Row {
            Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(label), style = ty.label, maxLines = 1, softWrap = false, modifier = Modifier.weight(1f))
            Text(g?.let { "${it.toInt()} g" } ?: "—", style = ty.small.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.height(4.dp))
        val f = sweep(((g ?: 0.0) / ref).toFloat().coerceIn(0f, 1f), 280, from = 0.6f)
        GlowBar(f, com.deb.pulse.ui.fx.Atmos(c, c.copy(alpha = 0.7f), c.copy(alpha = 0.25f), c), height = 5.dp)
    }
}

@Composable
fun BpCard(r: TodayLogs.Reading<com.deb.pulse.log.Bp>?, today: LocalDate, modifier: Modifier, onOpen: () -> Unit, onQuickLog: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val a = tk.atmos.bp
    DashTile(a, modifier, 140, onOpen) {
        Column {
            DashHeader("BP", a.hi, quickLog = onQuickLog, quickLabel = "Log blood pressure")
            Spacer(Modifier.height(4.dp))
            if (r == null) {
                Text(valueWithUnit("—", "mmHg"), maxLines = 1)
                Spacer(Modifier.weight(1f))
                EmptyHint("Log a reading from your cuff")
            } else {
                Text(valueWithUnit("${r.value.sys}/${r.value.dia}", "mmHg"), maxLines = 1, softWrap = false)
                Spacer(Modifier.weight(1f))
                r.value.pulse?.let { Text("♥ $it bpm", style = ty.small.copy(color = tk.text.primary), maxLines = 1) }
                Text(whenText(r.ts, today), style = ty.small, maxLines = 1)
            }
        }
    }
}

@Composable
fun SupplementsCard(s: TodayLogs.SupplementsDay, modifier: Modifier, onOpen: () -> Unit, onQuickLog: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val a = tk.atmos.train
    DashTile(a, modifier, 140, onOpen) {
        Column {
            DashHeader("Pills", tk.hue.lime, quickLog = onQuickLog, quickLabel = "Log a pill or supplement")
            Spacer(Modifier.height(4.dp))
            if (!s.hasSchedules && s.taken == 0) {
                Text(valueWithUnit("—", ""), maxLines = 1)
                Spacer(Modifier.weight(1f))
                EmptyHint("Add what you take to tick it off daily")
            } else {
                Text(valueWithUnit(if (s.due > 0) "${s.taken}/${s.due}" else "${s.taken}", if (s.due > 0) "taken" else "today"), maxLines = 1, softWrap = false)
                Spacer(Modifier.weight(1f))
                if (s.due > 0) GlowBar(sweep(s.taken.toFloat() / s.due, 240, from = 0.6f), a, height = 6.dp)
                Spacer(Modifier.height(6.dp))
                Text(if (s.open.isEmpty()) (if (s.due > 0) "All done today" else "Logged today") else "Next: " + s.open.first(),
                    style = ty.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun EcgCard(r: TodayLogs.Reading<com.deb.pulse.log.Ecg>?, today: LocalDate, modifier: Modifier, onOpen: () -> Unit, onQuickLog: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val a = tk.atmos.ecg
    DashTile(a, modifier, 140, onOpen) {
        Column {
            DashHeader("ECG", a.hi, quickLog = onQuickLog, quickLabel = "Attach an ECG")
            Spacer(Modifier.height(4.dp))
            if (r == null) {
                EcgTrace(a, Modifier.fillMaxWidth().height(34.dp), flat = true)
                Spacer(Modifier.weight(1f))
                EmptyHint("Attach an ECG file or result")
            } else {
                Text(r.value.vendorResult ?: "Recorded", style = ty.mid, maxLines = 1, overflow = TextOverflow.Ellipsis)
                EcgTrace(a, Modifier.fillMaxWidth().height(30.dp))
                Spacer(Modifier.weight(1f))
                Text(listOfNotNull(r.value.avgHr?.let { "$it bpm" }, whenText(r.ts, today)).joinToString(" · "), style = ty.small, maxLines = 1)
            }
        }
    }
}

/** Stylised PQRST trace (decorative; never a real recording). */
@Composable
private fun EcgTrace(a: com.deb.pulse.ui.fx.Atmos, modifier: Modifier, flat: Boolean = false) {
    val t = com.deb.pulse.ui.fx.fxTime()
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width; val h = size.height; val mid = h * 0.6f
        val beat = w / 2.2f
        val p = androidx.compose.ui.graphics.Path()
        val shape = floatArrayOf(0f, 0f, 0.08f, -0.08f, 0.16f, 0f, 0.3f, 0f, 0.34f, 0.12f, 0.38f, -0.95f, 0.42f, 0.3f, 0.47f, 0f, 0.62f, -0.16f, 0.72f, 0f, 1f, 0f)
        var x0 = -((t.value * 18f) % beat)
        p.moveTo(x0, mid)
        while (x0 < w) {
            var i = 0
            while (i < shape.size) { p.lineTo(x0 + shape[i] * beat, mid + (if (flat) 0f else shape[i + 1]) * h * 0.55f); i += 2 }
            x0 += beat
        }
        clipRect {
            drawPath(p, a.glow.copy(alpha = 0.22f), style = androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx()))
            drawPath(p, a.hi.copy(alpha = if (flat) 0.35f else 0.95f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.4.dp.toPx()))
        }
    }
}

@Composable
fun CheckInCard(r: TodayLogs.Reading<com.deb.pulse.log.CheckIn>?, today: LocalDate, modifier: Modifier, onOpen: () -> Unit, onQuickLog: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val a = tk.atmos.age
    DashTile(a, modifier, 130, onOpen) {
        Column {
            DashHeader("Check-in", tk.hue.teal, chip = r?.let { whenText(it.ts, today) }, chipColor = tk.text.secondary, quickLog = onQuickLog, quickLabel = "Check in")
            Spacer(Modifier.weight(1f))
            if (r == null) {
                Text("How are you today?", style = ty.body, maxLines = 1)
                EmptyHint("Energy, stress, soreness and tags like travel or alcohol, in a few taps")
                Spacer(Modifier.weight(1f))
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Scale("Energy", r.value.energy, tk.hue.green, Modifier.weight(1f))
                    Scale("Stress", r.value.stress, tk.hue.orange, Modifier.weight(1f))
                    Scale("Soreness", r.value.soreness, tk.hue.pink, Modifier.weight(1f))
                }
                Spacer(Modifier.weight(1f))
                val tags = r.value.tags.map { it.replace('_', ' ') } + listOfNotNull(r.value.alcoholUnits?.takeIf { it > 0 }?.let { "alcohol ${"%.0f".format(it)}u" })
                Text(if (tags.isEmpty()) "No tags" else tags.joinToString(" · "), style = ty.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** 1–5 scale as five dots. */
@Composable
private fun Scale(label: String, v: Int?, c: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Column(modifier) {
        Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(label), style = ty.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(6.dp))
        val f = sweep(1f, 260, from = 0.6f)
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            val r = size.height / 2; val step = (size.width - 2 * r) / 4f
            for (i in 0 until 5) {
                val on = v != null && i < v
                drawCircle(if (on) c.copy(alpha = 0.35f + 0.65f * f) else tk.surface.track, r * (if (on) 1f else 0.8f), androidx.compose.ui.geometry.Offset(r + i * step, r))
            }
        }
    }
}
