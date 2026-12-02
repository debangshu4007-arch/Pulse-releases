package com.deb.pulse.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.score.DailyScore
import com.deb.pulse.ui.components.GaugeMetric
import com.deb.pulse.ui.components.HeroGauge
import com.deb.pulse.ui.components.HeroGaugeStyle

/**
 * v1.1.1 hero-meter call-site blocks (roadmap/v1.1.1/meter.md). Used only when HeroGaugeFlag.style() != NONE, so the
 * shipped heroes are unchanged by default. Numerals keep the v0.8.x shared-bounds modifiers (sharedNum) so the
 * Today → Recovery container transform still flies the number.
 */
internal fun gaugeMetricOf(d: Detail): GaugeMetric? = when (d) {
    Detail.RECOVERY -> GaugeMetric.RECOVERY
    Detail.STRAIN -> GaugeMetric.STRAIN
    Detail.SLEEP -> GaugeMetric.SLEEP
    else -> null
}

/** Scale end label for the detail gauge. */
internal fun gaugeEndLabel(d: Detail): String = if (d == Detail.STRAIN) "21" else "100"

/** Today hero: the meter with the recovery numeral inside it and "Recovery · status" under the number. Taps are
 *  handled by the hero block around it (v1.1.1 heroTap: the whole block opens Recovery). */
@Composable
internal fun TodayGaugeBlock(d: DailyScore?, score: Int?, n: Double, style: HeroGaugeStyle, onOpen: (Detail) -> Unit) {
    // v1.3.4: Deb's comet meter replaces the Recovery arc (number above the band, "RECOVERY · STATE" in the bowl).
    // The numeral keeps sharedNum(RECOVERY) so the container transform flies it (number only, no unit on either side).
    com.deb.pulse.ui.components.CometMeter(score, recoveryCometLabel(d), Modifier.padding(top = 2.dp), key = "today", prefix = cometPrefix(d)) { st, m ->
        Text(if (score == null) "—" else "${n.toInt()}", style = st, maxLines = 1, softWrap = false, modifier = m.sharedNum(Detail.RECOVERY))
    }
}

/** v1.0.1: while calibrating the bowl reads "CALIBRATING · DAY 2 OF 4" on its own (no "RECOVERY · " prefix, which wouldn't fit). */
internal fun cometPrefix(d: DailyScore?): String = if (d?.recovery?.status == com.deb.pulse.score.RecoveryStatus.CALIBRATING) "" else "Recovery"

/** The comet label after "RECOVERY · ": Optimal / Fair / Low, or the status text when there is no score (calibrating, no data). */
internal fun recoveryCometLabel(d: DailyScore?): String {
    val score = d?.recovery?.score
    val st = com.deb.pulse.ui.components.CometMath.state(score)
    if (st != com.deb.pulse.ui.components.CometState.NONE && d?.recovery?.status == com.deb.pulse.score.RecoveryStatus.OK) return com.deb.pulse.ui.components.CometMath.label(st)
    return com.deb.pulse.ui.dash.StatusRule.sentence(recoveryStatus(d).text) // v1.0.1: keeps "Calibrating · day 2 of 4" as written
}

/** Detail hero (Recovery / Strain / Sleep): the meter around the page numeral row. */
@Composable
internal fun DetailGaugeBlock(detail: Detail, frac: Float, style: HeroGaugeStyle, numeral: @Composable () -> Unit) {
    val m = gaugeMetricOf(detail) ?: return numeral()
    HeroGauge(frac, m, style, Modifier.fillMaxWidth(), key = "detail:${detail.name}", endLabel = gaugeEndLabel(detail), height = 214.dp, centerBottom = 24.dp) {
        numeral()
    }
}
