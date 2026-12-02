package com.deb.pulse.score.insights

import com.deb.pulse.score.DailyScore
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * v1.0 personal baselines + variability (ALGORITHMS.md › Personal baselines). Pure Kotlin, no Android.
 * Only values that exist are used: a day without a reading is skipped, never filled.
 */
enum class InsightMetric(
    val label: String,
    val unit: String,
    /** true = higher is better, false = lower is better, null = no good direction (closer to normal is fine). */
    val higherBetter: Boolean?,
    /** Daily totals that grow through the day: today in progress gets no verdict and only full days form the baseline. */
    val cumulative: Boolean = false,
    /** Right-skewed metrics (HRV) are compared in log space; ranges are still reported in the metric's unit. */
    val logScale: Boolean = false,
    /** Values ≤ 0 mean "not recorded" (steps / strain of an unworn day). */
    val positiveOnly: Boolean = true,
    /** Floor for the robust spread so a very stable metric doesn't turn a tiny change into a big deviation. */
    val minSpread: Double = 0.0,
    /** Baseline window in days. Weight is logged a few times a week, so it looks back 90 days. */
    val windowDays: Int = Baselines.WINDOW,
) {
    RHR("Resting heart rate", "bpm", false, minSpread = 1.0),
    HRV("HRV", "ms", true, logScale = true, minSpread = 1.0),
    SLEEP_DURATION("Sleep duration", "min", true, minSpread = 10.0),
    SLEEP_PERFORMANCE("Sleep performance", "%", true, minSpread = 2.0),
    RESP_RATE("Breathing rate", "/min", null, minSpread = 0.2),
    SPO2("Blood oxygen", "%", true, minSpread = 0.3),
    STEPS("Steps", "steps", true, cumulative = true, minSpread = 200.0),
    STRAIN("Strain", "", null, cumulative = true, minSpread = 0.3),
    RECOVERY("Recovery", "%", true, minSpread = 2.0),
    WEIGHT("Weight", "kg", null, minSpread = 0.2, windowDays = 90);

    /** Value of this metric on a scored day, or null when that day has none. Weight comes from logs ([weightSeries]). */
    fun of(d: DailyScore): Double? = when (this) {
        RHR -> d.restingHr
        HRV -> d.hrvRmssd
        SLEEP_DURATION -> d.sleep.asleepMin.takeIf { d.sleep.bedtime != null && it > 0 }
        SLEEP_PERFORMANCE -> d.sleep.performance?.let { it * 100 }
        RESP_RATE -> d.respRate
        SPO2 -> d.spo2
        STEPS -> d.steps?.toDouble()
        STRAIN -> d.strain.strain
        RECOVERY -> d.recovery.score?.toDouble()
        WEIGHT -> null
    }
}

enum class BaselineStatus {
    /** Fewer than [Baselines.MIN_PROVISIONAL] baseline days: nothing is shown but the calibration progress. */
    CALIBRATING,
    /** [Baselines.MIN_PROVISIONAL]..[Baselines.MIN_DAYS]−1 days: a provisional range, labelled "calibrating day N of 14". */
    PROVISIONAL,
    READY,
}

enum class Trend { UP, DOWN, FLAT }

enum class Verdict { TYPICAL, HIGHER, LOWER, BETTER, WORSE, IN_PROGRESS, NONE }

data class BaselineResult(
    val metric: InsightMetric,
    val status: BaselineStatus,
    /** Valid days in the baseline window (today excluded). */
    val days: Int,
    /** Calibration target (14). */
    val target: Int = Baselines.MIN_DAYS,
    val median: Double? = null,
    /** Robust SD = 1.4826 × MAD (floored at [InsightMetric.minSpread]); log-space for HRV. */
    val robustSd: Double? = null,
    /** Normal range: 10th–90th percentile of the window. */
    val low: Double? = null,
    val high: Double? = null,
    /** EWMA of the window (span 30, bias-corrected), oldest → newest. */
    val ewma: Double? = null,
    /** Coefficient of variation of the window: sd / mean (classic, unit-free), %. */
    val cvPct: Double? = null,
    val today: Double? = null,
    /** (today − median) / robustSd; null when today is missing, in progress or the baseline isn't there. */
    val z: Double? = null,
    val verdict: Verdict = Verdict.NONE,
    /** Median of the valid days in the last 7 (today included unless in progress; ≥ 4 needed) vs the baseline median. */
    val recent7: Double? = null,
    val trendDelta: Double? = null,
    val trendPct: Double? = null,
    val trend: Trend? = null,
    /** Consecutive most-recent days (today included) beyond ±1 robust SD on the same side: 3+ = a sustained shift. */
    val streak: Int = 0,
    val streakSide: Int = 0,
) {
    val calibrationDay: Int get() = days.coerceAtMost(target)
    val sustained: Boolean get() = streak >= Baselines.SUSTAINED_DAYS
}

/** One reading per day. */
data class DayValue(val date: LocalDate, val value: Double)

object Baselines {
    const val WINDOW = 30
    const val MIN_DAYS = 14
    const val MIN_PROVISIONAL = 7
    const val SUSTAINED_DAYS = 3
    const val MAD_K = 1.4826

    fun median(xs: List<Double>): Double {
        require(xs.isNotEmpty())
        val s = xs.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
    }

    fun mad(xs: List<Double>): Double { val m = median(xs); return median(xs.map { abs(it - m) }) }

    /** Linear-interpolated percentile (type 7, like numpy's default), [p] in 0..1. */
    fun percentile(xs: List<Double>, p: Double): Double {
        require(xs.isNotEmpty())
        val s = xs.sorted()
        val h = (s.size - 1) * p.coerceIn(0.0, 1.0)
        val lo = floor(h).toInt(); val hi = minOf(lo + 1, s.lastIndex)
        return s[lo] + (h - lo) * (s[hi] - s[lo])
    }

    /** Bias-corrected EWMA, λ = 2 / (span + 1), values oldest first. */
    fun ewma(xs: List<Double>, span: Int = WINDOW): Double? {
        if (xs.isEmpty()) return null
        val l = 2.0 / (span + 1)
        var e = 0.0; var w = 0.0
        xs.forEach { e = (1 - l) * e + l * it; w = (1 - l) * w + l }
        return e / w
    }

    fun cvPct(xs: List<Double>): Double? {
        if (xs.size < 2) return null
        val m = xs.average(); if (m <= 0) return null
        val sd = sqrt(xs.sumOf { (it - m) * (it - m) } / (xs.size - 1))
        return sd / m * 100
    }

    /** Daily scores → that metric's per-day values (missing days skipped). */
    fun series(scores: List<DailyScore>, m: InsightMetric): List<DayValue> =
        scores.mapNotNull { d -> m.of(d)?.let { DayValue(d.date, it) } }

    /** Weight logs (kg, by local day) → one value per day: the last reading of the day. */
    fun weightSeries(readings: List<Pair<LocalDate, Double>>): List<DayValue> =
        readings.groupBy { it.first }.map { (d, v) -> DayValue(d, v.last().second) }.sortedBy { it.date }

    /**
     * Baseline of [metric] for [today] from [values] (any order, one per day; extra per-day values: the last wins).
     * [todayInProgress]: today's cumulative total is still growing (steps / strain before the evening).
     * [fullDays]: for cumulative metrics, the dates whose totals are complete (e.g. ≥ 12 h of heart rate); null = all.
     */
    fun compute(
        metric: InsightMetric,
        values: List<DayValue>,
        today: LocalDate,
        todayInProgress: Boolean = false,
        fullDays: Set<LocalDate>? = null,
    ): BaselineResult {
        val byDay = values.filter { it.value.isFinite() && (!metric.positiveOnly || it.value > 0) }.associate { it.date to it.value }
        val from = today.minusDays(metric.windowDays.toLong())
        val window = byDay.filterKeys { it.isBefore(today) && !it.isBefore(from) && (!metric.cumulative || fullDays == null || it in fullDays) }
            .toSortedMap().values.toList()
        val todayV = byDay[today]
        val n = window.size
        if (n < MIN_PROVISIONAL) return BaselineResult(metric, BaselineStatus.CALIBRATING, n, today = todayV)

        fun tf(v: Double) = if (metric.logScale) ln(v) else v
        fun inv(v: Double) = if (metric.logScale) exp(v) else v
        val tw = window.map(::tf)
        val med = median(tw)
        val floorSd = if (metric.logScale) metric.minSpread / max(inv(med), 1e-6) else metric.minSpread
        val rsd = max(MAD_K * mad(tw), floorSd).let { if (it > 0) it else 1e-6 }
        val status = if (n >= MIN_DAYS) BaselineStatus.READY else BaselineStatus.PROVISIONAL

        val usableToday = todayV != null && !(metric.cumulative && todayInProgress)
        val z = if (usableToday) (tf(todayV!!) - med) / rsd else null
        val verdict = when {
            todayV != null && metric.cumulative && todayInProgress -> Verdict.IN_PROGRESS
            z == null -> Verdict.NONE
            abs(z) < 1.0 -> Verdict.TYPICAL
            metric.higherBetter == null -> if (z > 0) Verdict.HIGHER else Verdict.LOWER
            (metric.higherBetter == true) == (z > 0) -> Verdict.BETTER
            else -> Verdict.WORSE
        }

        // Trend: last 7 valid days (window tail + today when usable) vs the 30-day median. Needs ≥ 4 recent values.
        val recentPool = byDay.filterKeys { !it.isAfter(today) && it.isAfter(today.minusDays(7)) && (it != today || usableToday) &&
            (!metric.cumulative || fullDays == null || it in fullDays || it == today) }.values.toList()
        val recent = if (recentPool.size >= 4) inv(median(recentPool.map(::tf))) else null
        val baseMed = inv(med)
        val delta = recent?.let { it - baseMed }
        val trend = recent?.let { if (abs(tf(it) - med) < 0.5 * rsd) Trend.FLAT else if (it > baseMed) Trend.UP else Trend.DOWN }

        // Sustained deviation: count back from today (or yesterday when today isn't usable) while beyond ±1 SD, same side.
        var streak = 0; var side = 0
        var day = if (usableToday) today else today.minusDays(1)
        while (true) {
            if (metric.cumulative && fullDays != null && day != today && day !in fullDays) break
            val v = byDay[day] ?: break
            val zz = (tf(v) - med) / rsd
            val s = if (zz >= 1.0) 1 else if (zz <= -1.0) -1 else 0
            if (s == 0 || (side != 0 && s != side)) break
            side = s; streak++; day = day.minusDays(1)
        }
        return BaselineResult(
            metric, status, n, median = baseMed,
            robustSd = if (metric.logScale) baseMed * (exp(rsd) - 1) else rsd,
            low = percentile(window, 0.10), high = percentile(window, 0.90),
            ewma = ewma(window), cvPct = cvPct(window), today = todayV, z = z, verdict = verdict,
            recent7 = recent, trendDelta = delta, trendPct = delta?.let { if (baseMed != 0.0) it / abs(baseMed) * 100 else null }, trend = trend,
            streak = streak, streakSide = if (streak > 0) side else 0,
        )
    }

    /** Every daily-score metric for the newest day of [scores] (weight from [weight] when given). */
    fun all(
        scores: List<DailyScore>, today: LocalDate, todayInProgress: Boolean = false,
        weight: List<DayValue> = emptyList(),
    ): Map<InsightMetric, BaselineResult> {
        val full = scores.filter { it.strain.coverageMin >= 12 * 60 }.map { it.date }.toSet()
        val anyCov = scores.any { it.strain.coverageMin > 0 }
        return InsightMetric.entries.associateWith { m ->
            val vals = if (m == InsightMetric.WEIGHT) weight else series(scores, m)
            compute(m, vals, today, todayInProgress, fullDays = if (m.cumulative && anyCov) full else null)
        }
    }

    /**
     * Plain-language one-liner, never diagnostic. [fmt] formats a bare value, [withUnit] a value with its unit (ranges
     * read "4,878–11,137 steps", not "4,878 steps–11,137 steps").
     */
    fun explain(r: BaselineResult, fmt: (Double) -> String = { "%.1f".format(it) }, withUnit: (Double) -> String = fmt): String = when {
        r.status == BaselineStatus.CALIBRATING -> "Learning your normal: day ${r.calibrationDay} of ${r.target}. Pulse needs ${Baselines.MIN_PROVISIONAL}+ days to show a range."
        r.verdict == Verdict.IN_PROGRESS -> "Day in progress. Your usual full day is ${fmt(r.low!!)}–${withUnit(r.high!!)}."
        r.today == null || r.z == null -> "Your normal range is ${fmt(r.low!!)}–${withUnit(r.high!!)} (${r.days} days). No reading today."
        else -> buildString {
            val d = r.today - r.median!!
            append(when (r.verdict) {
                Verdict.TYPICAL -> "Within your normal"
                else -> "${"%.1f".format(abs(r.z))} SD ${if (d > 0) "above" else "below"} your median"
            })
            append(" (median ${withUnit(r.median)}, ${r.days} days).")
            if (r.sustained) append(" ${if (r.streakSide > 0) "Above" else "Below"} your range ${r.streak} days running.")
            if (r.status == BaselineStatus.PROVISIONAL) append(" Provisional: day ${r.days} of ${r.target}.")
        }
    }
}
