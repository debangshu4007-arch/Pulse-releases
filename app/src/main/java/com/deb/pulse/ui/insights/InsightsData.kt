package com.deb.pulse.ui.insights

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.insights.BaselineResult
import com.deb.pulse.score.insights.Baselines
import com.deb.pulse.score.insights.DayValue
import com.deb.pulse.score.insights.InsightMetric
import com.deb.pulse.score.insights.NightTiming
import com.deb.pulse.score.insights.Regularity
import com.deb.pulse.score.insights.RegularityResult
import java.time.LocalDate
import java.time.ZoneId

/**
 * v10b-today: the real data behind the insights UI (roadmap/v1.0/insights.md › Integration notes). Never demo data:
 * baselines come from the app's own scored days, regularity from stored Health Connect nights (awake stages
 * included) with the scored bed/wake times as the fallback, weight from LogStore.
 */
object InsightsRoutes {
    /** Today card + Bed & wake link target. MainActivity: `r == REGULARITY -> RegularityRoute(cache.scores, onBack = ::pop)`. */
    const val REGULARITY = "insights:regularity"
}

data class RegularityData(val result: RegularityResult, val nights: List<NightTiming>, val today: LocalDate, val zone: ZoneId)

/** Pure: prefer stage-level nights when there are at least as many as the scored ones, else the scored bed/wake times. */
fun regularityOf(scores: List<DailyScore>, stored: List<NightTiming>?, today: LocalDate, zone: ZoneId): RegularityData {
    val fromScores = Regularity.fromScores(scores)
    val nights = if (stored != null && stored.isNotEmpty() && stored.size >= fromScores.size) stored else fromScores
    return RegularityData(Regularity.compute(nights, today, zone), nights, today, zone)
}

/** Regularity from the app's stores: scored nights at once, then the stored Health Connect nights when they load. */
@Composable
fun rememberRegularity(scores: List<DailyScore>, zone: ZoneId = ZoneId.systemDefault()): RegularityData {
    val today = scores.lastOrNull()?.date?.takeIf { !it.isBefore(LocalDate.now(zone).minusDays(1)) } ?: LocalDate.now(zone)
    val ctx = LocalContext.current
    var stored by remember { mutableStateOf<List<NightTiming>?>(null) }
    LaunchedEffect(ctx, today) {
        stored = runCatching {
            val days = com.deb.pulse.data.store.HealthStore(ctx).hcDays(today.minusDays(20), today)
            Regularity.fromNights(days.mapValues { it.value.inputs.sleep }.filterValues { it != null }.mapValues { it.value!! })
        }.getOrNull()
    }
    return remember(scores, stored, today) { regularityOf(scores, stored, today, zone) }
}

/** Personal baselines for every metric (30 days, weight 90) from the scored days and the weight log. */
@Composable
fun rememberBaselines(scores: List<DailyScore>, zone: ZoneId = ZoneId.systemDefault()): Map<InsightMetric, BaselineResult> {
    val ctx = LocalContext.current
    val today = LocalDate.now(zone)
    var weight by remember { mutableStateOf(emptyList<DayValue>()) }
    LaunchedEffect(ctx) {
        weight = runCatching {
            val recs = com.deb.pulse.data.store.LogStore.get(ctx).history(com.deb.pulse.log.MetricKey.WEIGHT)
            Baselines.weightSeries(recs.mapNotNull { r -> (r.payload as? com.deb.pulse.log.Weight)?.let { r.localDate(zone) to it.kg } })
        }.getOrDefault(emptyList())
    }
    return remember(scores, weight, today) {
        Baselines.all(scores, today, com.deb.pulse.ui.screens.inProgress(scores.lastOrNull()), weight)
    }
}

/** Route `insights:regularity` (MainActivity): the Schedule regularity page from the app's real stores. */
@Composable
fun RegularityRoute(scores: List<DailyScore>, onBack: () -> Unit) {
    val reg = rememberRegularity(scores)
    RegularityScreen(reg.result, reg.nights, reg.today, reg.zone, onBack = onBack)
}
