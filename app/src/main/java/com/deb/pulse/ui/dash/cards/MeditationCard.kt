package com.deb.pulse.ui.dash.cards

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deb.pulse.med.MedMode
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.countUp
import com.deb.pulse.ui.components.valueWithUnit
import com.deb.pulse.ui.dash.TodayLogs

/**
 * Meditation on Today (FULL, content-sized): a breathing orb, streak + minutes this week + last-7 bars, and a Start
 * pill for the suggested mode (TodayLogs.suggestMode). Tap opens the meditation home (route `meditation`).
 */
@Composable
fun MeditationCard(logs: TodayLogs, modifier: Modifier, onOpen: () -> Unit, onStart: (MedMode) -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val a = tk.atmos.sleep
    val s = logs.med
    val mode = logs.medSuggest
    DashTile(a, modifier, 0, onOpen) {
        Column(Modifier.fillMaxWidth()) {
            DashHeader("Meditation", a.hi, chip = s?.takeIf { it.doneToday }?.let { "Done today" }, chipColor = tk.hue.green, quickLog = null)
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                BreathOrb(a, Modifier.size(64.dp))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    if (s == null || s.sessions == 0) {
                        Text("A session written for today", style = ty.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${mode.label} · ${mode.defaultMin} min · ${mode.tagline}", style = ty.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    } else {
                        val n = countUp(s.currentStreak.toDouble(), 220)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(valueWithUnit("${n.toInt()}", "day streak"), maxLines = 1, softWrap = false)
                        }
                        Text("${s.weekMinutes} min this week · best ${s.bestStreak} d", style = ty.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (s != null && s.sessions > 0) WeekBars(s.last7.map { it.toDouble() }, a, Modifier.width(62.dp).height(34.dp))
            }
            Spacer(Modifier.height(12.dp))
            com.deb.pulse.ui.fx.GradientPill("Start ${mode.label.lowercase()} · ${mode.defaultMin} min", a, Modifier.fillMaxWidth(), height = 44.dp, upper = false) { onStart(mode) }
        }
    }
}

/** Slow breathing orb (~6 breaths a minute), soft bloom; still when animations are off. */
@Composable
private fun BreathOrb(a: com.deb.pulse.ui.fx.Atmos, modifier: Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val t = com.deb.pulse.ui.fx.fxTime()
    Canvas(modifier) {
        val ph = (kotlin.math.sin(t.value * (2 * Math.PI / 10.0).toFloat()) + 1f) / 2f
        tk.look.skin?.run { if (orb(ph, a)) return@Canvas }
        val c = Offset(size.width / 2, size.height / 2)
        val r = size.minDimension / 2 * (0.62f + 0.22f * ph)
        drawCircle(Brush.radialGradient(listOf(a.glow.copy(alpha = 0.45f), Color.Transparent), c, size.minDimension / 2), size.minDimension / 2, c)
        drawCircle(Brush.radialGradient(listOf(tk.glass.fill(0.85f), a.hi.copy(alpha = 0.75f), a.mid.copy(alpha = 0.55f)), c - Offset(r * 0.3f, r * 0.35f), r * 1.4f), r, c)
        drawCircle(tk.glass.line(0.55f), r, c, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
    }
}

