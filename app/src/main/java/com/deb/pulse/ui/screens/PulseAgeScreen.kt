package com.deb.pulse.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.score.PulseAge
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.TileTitle
import com.deb.pulse.ui.components.countUp
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.fxTime
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private val Silver = Color(0xFFD9E4E8)
private val Teal = Atmo.Age.hi
private val Older = Color(0xFFFFB27A)

private fun signed(y: Double) = (if (y > 0) "+" else if (y < 0) "−" else "±") + "%.1f".format(abs(y))

private fun deltaLine(r: PulseAge.Result): String {
    val d = r.deltaYears ?: return "Needs a few more days of sleep, steps and heart rate"
    return when {
        abs(d) < 0.25 -> "Right at your age of ${r.chronological}"
        d < 0 -> "${"%.1f".format(-d)} years younger than ${r.chronological}"
        else -> "${"%.1f".format(d)} years older than ${r.chronological}"
    }
}

/**
 * Dashed silver arc from −10 to +10 years with a glass orb riding it at the current delta (ref 5), and a thin
 * calibration arc while fewer than 21 days of data exist.
 */
@Composable
private fun AgeArc(r: PulseAge.Result, size: Dp, key: String) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val t = fxTime()
    val d = countUp(r.deltaYears ?: 0.0, key = "age-arc-$key").toFloat()
    val cal = (r.dataDays.coerceAtMost(PulseAge.CALIBRATION_DAYS) / PulseAge.CALIBRATION_DAYS.toFloat())
    Canvas(Modifier.size(size)) {
        val w = this.size.width; val stroke = w * 0.035f
        val c = Offset(w / 2, w / 2); val rad = w / 2 - stroke * 2
        val start = 150f; val sweep = 240f
        drawArc(Silver.copy(alpha = 0.28f), start, sweep, false, Offset(c.x - rad, c.y - rad), Size(rad * 2, rad * 2),
            style = Stroke(stroke * 0.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(stroke * 0.6f, stroke * 0.9f))))
        if (r.calibrating) {
            drawArc(Brush.sweepGradient(listOf(Teal.copy(alpha = 0.2f), Teal, Teal.copy(alpha = 0.2f)), c), start, sweep * cal, false,
                Offset(c.x - rad, c.y - rad), Size(rad * 2, rad * 2), style = Stroke(stroke, cap = StrokeCap.Round))
        } else {
            // centre tick = your chronological age
            val mid = Math.toRadians((start + sweep / 2).toDouble())
            drawLine(Silver.copy(alpha = 0.6f), Offset(c.x + (rad - stroke * 1.6f) * cos(mid).toFloat(), c.y + (rad - stroke * 1.6f) * sin(mid).toFloat()),
                Offset(c.x + (rad + stroke * 1.6f) * cos(mid).toFloat(), c.y + (rad + stroke * 1.6f) * sin(mid).toFloat()), strokeWidth = stroke * 0.4f)
            val frac = ((d + 10f) / 20f).coerceIn(0f, 1f)
            val col = if (d <= 0f) Teal else Older
            drawArc(col.copy(alpha = 0.85f), start + sweep / 2, sweep * (frac - 0.5f), false, Offset(c.x - rad, c.y - rad), Size(rad * 2, rad * 2),
                style = Stroke(stroke, cap = StrokeCap.Round))
            val a = Math.toRadians((start + sweep * frac).toDouble())
            val o = Offset(c.x + rad * cos(a).toFloat(), c.y + rad * sin(a).toFloat())
            val breathe = 0.85f + 0.15f * sin(t.value * 1.3f)
            drawCircle(Brush.radialGradient(listOf(col.copy(alpha = 0.55f * breathe), Color.Transparent), o, stroke * 5f), stroke * 5f, o)
            drawCircle(Brush.radialGradient(listOf(tk.glass.fill(0.95f), Silver.copy(alpha = 0.5f), tk.glass.fill(0.15f)), o + Offset(-stroke * 0.5f, -stroke * 0.5f), stroke * 2.2f), stroke * 1.6f, o)
        }
    }
}

/** Teal / silver tile below Body scan on Today. */
@Composable
fun PulseAgeCard(r: PulseAge.Result, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    GlassCard(modifier.fillMaxWidth(), a = tk.atmos.age, glow = 0.4f, padding = 16.dp, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TileTitle("Pulse Age", Teal, Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(8.dp))
                    Text("ESTIMATE", style = ty.label.copy(fontSize = 9.sp, color = Silver.copy(alpha = 0.55f)), maxLines = 1)
                }
                Spacer(Modifier.height(4.dp))
                val age = r.pulseAge
                if (age != null && !r.calibrating) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text("%.1f".format(countUp(age, key = "age-card")), style = ty.hero.copy(fontSize = 44.sp, lineHeight = 46.sp))
                        Text(" yrs", style = ty.unitLegacy, modifier = Modifier.padding(bottom = 8.dp))
                    }
                    Text(deltaLine(r), style = ty.small.copy(color = tk.textDim(0.8f)), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    r.pace?.let { Text("Pace of aging ×${"%.1f".format(it)}", style = ty.small, maxLines = 1) }
                } else {
                    Text(r.calibrationText, style = ty.mid.copy(color = Silver), maxLines = 1)
                    Text("Builds from 90 days of sleep, steps, heart rate and training", style = ty.small, maxLines = 2)
                }
            }
            Box(contentAlignment = Alignment.Center) {
                AgeArc(r, 92.dp, "card")
                Text(if (r.calibrating) "${r.dataDays.coerceAtMost(21)}/21" else r.deltaYears?.let { signed(it) } ?: "—",
                    style = ty.mid.copy(fontSize = 15.sp, color = if (r.calibrating) Silver else if ((r.deltaYears ?: 0.0) <= 0) Teal else Older))
            }
        }
    }
}

@Composable
fun PulseAgeScreen(r: PulseAge.Result, onBack: () -> Unit, onAsk: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val a = tk.atmos.age
    DetailContainer("AGE", a, Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            com.deb.pulse.ui.fx.AtmosHero(a, Modifier.fillMaxWidth(), sky = com.deb.pulse.ui.PulseTheme.tokens.atmos.sky.pulseAge, energy = 0.7f, fadeIn = true) {
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        com.deb.pulse.ui.fx.BackPill("Today", onClick = onBack)
                        Spacer(Modifier.weight(1f))
                        GlassPill("Ask about this", Teal, height = 34.dp, onClick = onAsk)
                    }
                    Spacer(Modifier.height(18.dp))
                    Text("PULSE AGE · ESTIMATE", style = ty.label.copy(color = tk.textDim(0.75f)))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            val age = r.pulseAge
                            if (age != null && !r.calibrating) {
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text("%.1f".format(countUp(age, key = "age-card")), style = ty.hero.copy(fontSize = 72.sp, lineHeight = 76.sp))
                                    Text(" yrs", style = ty.unitLegacy.copy(color = tk.textDim(0.7f)), modifier = Modifier.padding(bottom = 14.dp))
                                }
                                Text(deltaLine(r), style = ty.body, maxLines = 2)
                            } else {
                                Text("Calibrating", style = ty.mid.copy(color = tk.textDim(0.85f)))
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text("${r.dataDays.coerceAtMost(PulseAge.CALIBRATION_DAYS)}", style = ty.hero.copy(fontSize = 64.sp, lineHeight = 68.sp))
                                    Text(" / ${PulseAge.CALIBRATION_DAYS} days", style = ty.unitLegacy.copy(color = tk.textDim(0.7f)), modifier = Modifier.padding(bottom = 12.dp))
                                }
                                Text("A number appears after 21 days of data · ${PulseAge.CALIBRATION_DAYS - r.dataDays.coerceAtMost(21)} to go", style = ty.small.copy(color = tk.textDim(0.8f)), maxLines = 2)
                            }
                        }
                        AgeArc(r, 120.dp, "page")
                    }
                }
            }
            Column(Modifier.padding(horizontal = 14.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    StatGlass("Pace of aging", r.pace?.let { "×%.1f".format(it) } ?: "—", if (r.pace == null) "needs 45 days" else if (r.pace!! <= 1.0) "slower than the calendar" else "faster than the calendar", Modifier.weight(1f).staggerIn(0))
                    StatGlass("Chronological", "${r.chronological}", "years · from your profile", Modifier.weight(1f).staggerIn(1))
                }
                Spacer(Modifier.height(10.dp))
                GlassCard(Modifier.fillMaxWidth().staggerIn(2), a = a, glow = 0.18f, padding = 16.dp) {
                    Column {
                        TileTitle("What moves it · 90-day averages")
                        Spacer(Modifier.height(4.dp))
                        Text("Bars show years added (right) or taken off (left).", style = ty.small)
                        Spacer(Modifier.height(8.dp))
                        r.factors.sortedWith(compareBy({ it.years == null }, { -(abs(it.years ?: 0.0)) })).forEach { FactorRow(it) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                val tips = r.factors.filter { (it.years ?: 0.0) > 0.15 }.sortedByDescending { it.years }.take(3)
                if (tips.isNotEmpty()) {
                    GlassCard(Modifier.fillMaxWidth().staggerIn(3), a = a, glow = 0.25f, padding = 16.dp) {
                        Column {
                            TileTitle("Biggest wins", Teal)
                            tips.forEach { f ->
                                Text(f.factor.label, style = ty.body, modifier = Modifier.padding(top = 10.dp))
                                Text(f.tip, style = ty.small.copy(color = tk.textDim(0.75f)))
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }
                GlassCard(Modifier.fillMaxWidth().staggerIn(4), padding = 16.dp, glow = 0f) {
                    Column {
                        TileTitle("How it's computed")
                        Text("Each factor's 90-day average is matched to the all-cause mortality risk reported in large studies (sleep: Cappuccio 2010, regularity: Windred 2024, steps: Paluch 2022, " +
                            "zone minutes: Arem 2015, strength: Momma 2022, resting HR: Zhang 2016, VO2max: Kodama 2009 / Mandsager 2018), and the risk is turned into years " +
                            "(risk rises ~9 % per year of age). Each factor is capped and the total is capped at ±10 years. HRV has a small weight. " +
                            "An estimate, not medical advice, and not any vendor's algorithm.",
                            style = ty.small.copy(color = tk.textDim(0.72f)), modifier = Modifier.padding(top = 6.dp))
                    }
                }
                Spacer(Modifier.navigationBarsPadding().height(28.dp))
            }
        }
    }
}

@Composable
private fun StatGlass(label: String, value: String, sub: String, modifier: Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    GlassCard(modifier, a = tk.atmos.age, glow = 0.15f, padding = 14.dp) {
        Column {
            Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(label), style = ty.label, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(value, style = ty.num, maxLines = 1)
            Text(sub, style = ty.small, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun FactorRow(f: PulseAge.FactorResult) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Column(Modifier.fillMaxWidth().padding(vertical = 7.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(f.factor.label, style = ty.body, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(f.value?.let { valueText(f) } ?: "no data", style = ty.small, maxLines = 1, modifier = Modifier.padding(horizontal = 8.dp))
            Text(f.years?.let { signed(it) + " y" } ?: "—", style = ty.label.copy(color = when { f.years == null -> tk.text.tertiary; f.years <= 0 -> Teal; else -> Older }),
                modifier = Modifier.width(54.dp), textAlign = TextAlign.End, maxLines = 1)
        }
        Spacer(Modifier.height(5.dp))
        // centred diverging bar: left = younger, right = older
        Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50)).background(tk.glass.fill(0.06f))) {
            val y = f.years
            if (y != null) Canvas(Modifier.fillMaxSize()) {
                val w = size.width; val mid = w / 2
                val frac = (abs(y) / f.factor.cap).toFloat().coerceIn(0f, 1f)
                val len = (w / 2) * frac
                val col = if (y <= 0) Teal else Older
                val x0 = if (y <= 0) mid - len else mid
                drawRoundRect(Brush.horizontalGradient(if (y <= 0) listOf(col, col.copy(alpha = 0.35f)) else listOf(col.copy(alpha = 0.35f), col), startX = x0, endX = x0 + len),
                    Offset(x0, 0f), Size(len.coerceAtLeast(2f), size.height), androidx.compose.ui.geometry.CornerRadius(size.height / 2))
                drawLine(Silver.copy(alpha = 0.5f), Offset(mid, 0f), Offset(mid, size.height), strokeWidth = 1.5f)
            }
        }
    }
}

private fun valueText(f: PulseAge.FactorResult): String {
    val v = f.value ?: return ""
    return when (f.factor) {
        PulseAge.Factor.SLEEP_DURATION -> "%d:%02d h".format(v.toInt(), ((v % 1) * 60).toInt())
        PulseAge.Factor.SLEEP_CONSISTENCY -> "${(v * 100).toInt()} %"
        PulseAge.Factor.STEPS -> "%,d / day".format(v.toLong())
        PulseAge.Factor.ZONE_LOW, PulseAge.Factor.ZONE_HIGH, PulseAge.Factor.STRENGTH -> "${v.toInt()} min/wk"
        PulseAge.Factor.RHR -> "${v.toInt()} bpm"
        PulseAge.Factor.HRV -> "${v.toInt()} ms"
        PulseAge.Factor.VO2MAX -> "%.1f".format(v)
    }
}
