package com.deb.pulse.ui.dash.cards

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deb.pulse.log.BmiBand
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.BmiInputs
import com.deb.pulse.log.BmiResult
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.ForceMotion
import com.deb.pulse.ui.components.countUp
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.components.valueWithUnit
import com.deb.pulse.ui.dash.QuickAction
import com.deb.pulse.ui.dash.QuickActions
import com.deb.pulse.ui.dash.QuickLogger
import com.deb.pulse.ui.dash.TodayLogs
import com.deb.pulse.ui.dash.dashAccent
import com.deb.pulse.ui.dash.drawCardGlyph
import kotlinx.coroutines.withContext

/**
 * v1.1 quick-log action tile: a short glass tile (glyph chip + title + today's context line). Tap = [onTap]
 * (one-tap log or open the sheet; the grid decides). A one-tap log plays a small pop on the glyph.
 */
@Composable
fun ActionTile(a: QuickAction, logs: TodayLogs, modifier: Modifier, onTap: () -> Unit) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val c = tk.readable(dashAccent(a.id, com.deb.pulse.ui.dash.CardCategory.QUICK, tk), 3.0)
    val atmos = when (a) {
        QuickAction.WATER -> tk.atmos.rest; QuickAction.MEAL -> tk.atmos.sunset; QuickAction.WEIGHT -> tk.atmos.dusk
        QuickAction.CHECKIN -> tk.atmos.age; QuickAction.MEDITATE -> tk.atmos.mind
        QuickAction.WORKOUT -> tk.atmos.train
    }
    val h = rememberHaptics()
    val reduce = LocalReduceMotion.current
    val pop = remember { Animatable(0f) }
    val taps = remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(taps.intValue) {
        if (taps.intValue == 0 || reduce) return@LaunchedEffect
        withContext(ForceMotion) { pop.snapTo(1f); pop.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = 380f)) }
    }
    DashTile(atmos, modifier.semantics(mergeDescendants = true) { role = Role.Button; contentDescription = a.a11y }, com.deb.pulse.ui.dash.ACTION_TILE_DP,
        onClick = { h.click(); if (a == QuickAction.WATER) taps.intValue++; onTap() }) {
        Row(Modifier.fillMaxWidth().align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).graphicsLayer { val s = 1f + 0.18f * pop.value; scaleX = s; scaleY = s }
                .clip(androidx.compose.foundation.shape.CircleShape).background(c.copy(alpha = 0.16f))
                .border(1.dp, tk.glass.line(0.16f), androidx.compose.foundation.shape.CircleShape), contentAlignment = Alignment.Center) {
                Canvas(Modifier.size(20.dp)) { drawCardGlyph(a.id, com.deb.pulse.ui.dash.CardCategory.QUICK, c) }
            }
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(a.title, style = ty.title.copy(fontWeight = FontWeight.SemiBold), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                Text(QuickActions.subtitle(a, logs), style = ty.small, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Colour for a BMI band (same rules as the Weight card; EVA uses amber / alert red). */
@Composable
fun bmiBandColor(band: BmiBand?): androidx.compose.ui.graphics.Color {
    val tk = PulseTheme.tokens
    val eva = com.deb.pulse.ui.theme.eva.EvaConsole.isEva(tk)
    return when (band) {
        BmiBand.HEALTHY -> tk.hue.green; BmiBand.UNDER -> tk.hue.yellow
        BmiBand.OVER -> if (eva) tk.hue.orange else tk.hue.yellow
        BmiBand.HIGH -> if (eva) tk.status.error else tk.hue.orange
        null -> tk.text.secondary
    }
}

/**
 * v1.1 optional BMI card: the number, its category with the band range ("Normal 18.5–24.9"), a band meter with a
 * marker, and the formula from the actual inputs. Empty: points to Settings › Profile for height.
 */
@Composable
fun BmiCard(bmi: BmiResult?, inputs: BmiInputs.Resolved?, cutoffs: BmiCutoffs, modifier: Modifier, onOpen: () -> Unit,
            units: com.deb.pulse.log.UnitSystem = com.deb.pulse.log.UnitSystem.METRIC) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val a = tk.atmos.dusk
    DashTile(a, modifier, 140, onOpen) {
        Column {
            DashHeader("BMI", a.hi, chip = bmi?.let { BmiInputs.word(it.band) }, chipColor = tk.readable(bmiBandColor(bmi?.band)), quickLog = null)
            Spacer(Modifier.height(4.dp))
            if (bmi == null) {
                Text(valueWithUnit("—", "kg/m²"), maxLines = 1)
                Spacer(Modifier.weight(1f))
                EmptyHint(if (inputs?.weight == null) "Log your weight, then add height in Profile" else "Add your height in Profile")
            } else {
                val v = countUp(bmi.rounded, 200)
                Text(valueWithUnit("%.1f".format(v), "kg/m²"), maxLines = 1, softWrap = false)
                Text(BmiInputs.category(bmi.band, cutoffs), style = ty.small.copy(color = tk.text.primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f))
                BmiMeter(bmi.rounded, cutoffs)
                Spacer(Modifier.height(6.dp))
                // formula without the "= 22.9" (the number is above) so it fits a half card
                val line = if (units == com.deb.pulse.log.UnitSystem.IMPERIAL) {
                    val ftIn = com.deb.pulse.log.Units.cmToFtIn(bmi.heightCm)
                    String.format(java.util.Locale.US, "%.1f lb · %d′%d″", com.deb.pulse.log.Units.kgToLb(bmi.weightKg), ftIn.feet, ftIn.inches.toInt())
                } else {
                    String.format(java.util.Locale.US, "%.1f kg ÷ (%.2f m)²", bmi.weightKg, bmi.heightCm / 100)
                }
                Text(line, style = ty.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Band strip 15–35 with the four bands tinted and a marker at the value. */
@Composable
fun BmiMeter(v: Double, c: BmiCutoffs, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val cols = listOf(bmiBandColor(BmiBand.UNDER), bmiBandColor(BmiBand.HEALTHY), bmiBandColor(BmiBand.OVER), bmiBandColor(BmiBand.HIGH))
    val ink = tk.text.primary
    val bg = tk.surface.page
    Canvas(modifier.fillMaxWidth().height(10.dp)) {
        val lo = 15.0; val hi = 35.0
        fun x(b: Double) = (((b - lo) / (hi - lo)).coerceIn(0.0, 1.0) * size.width).toFloat()
        val edges = listOf(lo, c.underweight, c.overweight, c.obese, hi)
        val bh = 4.dp.toPx(); val y = (size.height - bh) / 2
        for (i in 0 until 4) {
            val l = x(edges[i]) + if (i > 0) 1.dp.toPx() else 0f
            drawRoundRect(cols[i].copy(alpha = 0.55f), androidx.compose.ui.geometry.Offset(l, y), androidx.compose.ui.geometry.Size((x(edges[i + 1]) - l).coerceAtLeast(1f), bh),
                androidx.compose.ui.geometry.CornerRadius(bh / 2))
        }
        val mx = x(v).coerceIn(size.height / 2, size.width - size.height / 2)
        drawCircle(bg, size.height / 2, androidx.compose.ui.geometry.Offset(mx, size.height / 2))
        drawCircle(ink, size.height / 2 - 1.5.dp.toPx(), androidx.compose.ui.geometry.Offset(mx, size.height / 2))
    }
}

/** The Undo snackbar for one-tap logs: glass capsule, message + Undo, sits above the dock. */
@Composable
fun QuickSnackbar(q: QuickLogger, modifier: Modifier = Modifier) {
    val s = q.snack
    val reduce = LocalReduceMotion.current
    val shown = remember { Animatable(0f) }
    LaunchedEffect(s != null, reduce) {
        val t = if (s != null) 1f else 0f
        if (reduce) shown.snapTo(t) else withContext(ForceMotion) { shown.animateTo(t, spring(dampingRatio = 0.8f, stiffness = 500f)) }
    }
    val last = remember { androidx.compose.runtime.mutableStateOf(s) }
    if (s != null) last.value = s
    val show = last.value ?: return
    if (shown.value <= 0.01f && s == null) return
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    Row(modifier.graphicsLayer { alpha = shown.value; translationY = (1f - shown.value) * 24.dp.toPx() }
        .fillMaxWidth().heightIn(min = 52.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(26.dp))
        .background(tk.surface.raised).border(1.dp, tk.glass.line(0.18f), androidx.compose.foundation.shape.RoundedCornerShape(26.dp))
        .semantics { liveRegion = LiveRegionMode.Polite }
        .padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(show.text, style = ty.body, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (show.token != null) Box(Modifier.heightIn(min = 48.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp))
            .clickable { q.undo() }.semantics { role = Role.Button }.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
            Text("Undo", style = ty.labelL.copy(color = tk.readable(tk.brand.glow), fontWeight = FontWeight.SemiBold), maxLines = 1, softWrap = false)
        }
    }
}
