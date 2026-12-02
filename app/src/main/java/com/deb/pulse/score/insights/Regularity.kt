package com.deb.pulse.score.insights

import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.Stage
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * v1.0 "Schedule regularity" (ALGORITHMS.md › Schedule regularity). NOT circadian alignment: Pulse has no
 * timestamped skin-temperature series, so this only measures how regular sleep timing is.
 *
 * Score = Sleep Regularity Index (Phillips et al. 2017): the probability that you are in the same state (asleep /
 * awake) at any two time points 24 h apart, rescaled to −100..100 (SRI = 200 × agreement − 100) and shown clamped to
 * 0..100. Computed on a 1-minute grid over consecutive pairs of recorded days only; missing nights are skipped.
 */
data class NightTiming(val wakeDate: LocalDate, val night: SleepNight)

enum class RegularityStatus { CALIBRATING, READY, NO_DATA }

data class RegularityResult(
    val status: RegularityStatus,
    val algorithm: String = Regularity.VERSION,
    /** Nights with a sleep session in the window. */
    val nights: Int,
    /** Consecutive-day pairs compared. */
    val pairs: Int,
    val windowDays: Int,
    /** True when awake periods inside the sessions (sleep stages) were used; false = whole session counted as asleep. */
    val usedStages: Boolean,
    /** Raw SRI −100..100. */
    val sri: Double? = null,
    /** Shown score 0..100 (SRI clamped). */
    val score: Int? = null,
    /** Share of minute-pairs 24 h apart in the same state, 0..1. */
    val agreement: Double? = null,
    val bedSdMin: Double? = null,
    val wakeSdMin: Double? = null,
    val midSdMin: Double? = null,
    /** Mean clock times, minutes after local midnight (0..1440). */
    val bedMeanClock: Double? = null,
    val wakeMeanClock: Double? = null,
    /** |weekend − weekday midsleep| in minutes (wake days Sat/Sun vs Mon–Fri), needs 2+ of each. */
    val socialJetlagMin: Double? = null,
    val weekdayNights: Int = 0,
    val weekendNights: Int = 0,
    /** SRI of the last 7 days vs the 7 before (3+ pairs each), for "more / less regular this week". */
    val sriThisWeek: Double? = null,
    val sriLastWeek: Double? = null,
) {
    val band: String? get() = score?.let { Regularity.band(it) }
}

object Regularity {
    const val VERSION = "schedule-regularity-1 (SRI 1-min grid, noon-to-noon days)"
    const val WINDOW = 14
    const val MIN_NIGHTS = 7
    const val MIN_PAIRS = 5
    private const val DAY_MIN = 1440

    /** Daily scores carry bed and wake times (no stages): one whole-session night per scored day. */
    fun fromScores(scores: List<DailyScore>): List<NightTiming> = scores.mapNotNull { d ->
        val b = d.sleep.bedtime; val w = d.sleep.wake
        if (b == null || w == null || !w.isAfter(b)) null else NightTiming(d.date, SleepNight(b, w))
    }

    /** Nights from the stored daily inputs (hc_days: sessions with stages). */
    fun fromNights(nights: Map<LocalDate, SleepNight>): List<NightTiming> =
        nights.map { (d, n) -> NightTiming(d, n) }.filter { it.night.end.isAfter(it.night.start) }

    /**
     * Asleep / awake per minute of the wake day's noon-to-noon window [D−1 12:00, D 12:00) local. Awake = outside the
     * session, or inside an AWAKE / OUT_OF_BED stage.
     */
    fun grid(n: NightTiming, zone: ZoneId): BooleanArray {
        val start = n.wakeDate.minusDays(1).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
        val g = BooleanArray(DAY_MIN)
        fun idx(t: Instant) = ((t.toEpochMilli() - start) / 60_000.0)
        fun fill(a: Instant, b: Instant, v: Boolean) {
            val i0 = kotlin.math.ceil(idx(a)).toInt().coerceIn(0, DAY_MIN)
            val i1 = kotlin.math.ceil(idx(b)).toInt().coerceIn(0, DAY_MIN)
            for (i in i0 until i1) g[i] = v
        }
        fill(n.night.start, n.night.end, true)
        n.night.stages.filter { it.stage == Stage.AWAKE || it.stage == Stage.OUT_OF_BED }.forEach { fill(it.start, it.end, false) }
        return g
    }

    /** SRI over [nights] (any order); null with no consecutive pair. Returns (sri, agreement, pairs). */
    fun sri(nights: List<NightTiming>, zone: ZoneId): Triple<Double, Double, Int>? {
        val byDay = nights.associateBy { it.wakeDate }
        val grids = HashMap<LocalDate, BooleanArray>()
        fun g(d: LocalDate) = grids.getOrPut(d) { grid(byDay.getValue(d), zone) }
        var same = 0L; var total = 0L; var pairs = 0
        byDay.keys.sorted().forEach { d ->
            val nxt = d.plusDays(1)
            if (nxt in byDay) {
                val a = g(d); val b = g(nxt)
                for (i in 0 until DAY_MIN) if (a[i] == b[i]) same++
                total += DAY_MIN; pairs++
            }
        }
        if (pairs == 0) return null
        val agree = same.toDouble() / total
        return Triple(200 * agree - 100, agree, pairs)
    }

    fun clockMin(t: Instant, zone: ZoneId): Double {
        val lt = t.atZone(zone).toLocalTime(); return lt.hour * 60 + lt.minute + lt.second / 60.0
    }

    /** Circular mean of clock times (minutes after midnight), result 0..1440. */
    fun circMean(xs: List<Double>): Double {
        val a = xs.map { it / DAY_MIN * 2 * PI }
        val m = atan2(a.sumOf { sin(it) }, a.sumOf { cos(it) })
        return ((m / (2 * PI) * DAY_MIN) % DAY_MIN + DAY_MIN) % DAY_MIN
    }

    /** Signed shortest difference a − b on the 24 h clock, −720..720. */
    fun clockDiff(a: Double, b: Double): Double { var d = (a - b) % DAY_MIN; if (d > 720) d -= DAY_MIN; if (d < -720) d += DAY_MIN; return d }

    /** Sample SD of clock times around their circular mean (minutes); midnight wraps correctly. Needs 2+. */
    fun circSd(xs: List<Double>): Double? {
        if (xs.size < 2) return null
        val m = circMean(xs)
        return sqrt(xs.sumOf { clockDiff(it, m).let { d -> d * d } } / (xs.size - 1))
    }

    fun midsleep(n: SleepNight): Instant = Instant.ofEpochMilli((n.start.toEpochMilli() + n.end.toEpochMilli()) / 2)

    /**
     * Bands anchored on the UK Biobank SRI distribution (Windred et al., SLEEP 2021, n ≈ 61,000 wrist accelerometry):
     * median 81.0, one in five above 87.3 and one in five below 71.6. Pulse's SRI uses main sleep only (no naps or
     * actigraphy fragmentation), so it tends to read a little higher than those studies. Labels, not clinical cut-offs.
     */
    fun band(score: Int): String = when {
        score >= 87 -> "Very regular"
        score >= 81 -> "Regular"
        score >= 72 -> "Variable"
        else -> "Irregular"
    }

    /** Regularity for the [WINDOW] days ending [today] (wake days today−13 … today). */
    fun compute(all: List<NightTiming>, today: LocalDate, zone: ZoneId, window: Int = WINDOW): RegularityResult {
        val from = today.minusDays(window - 1L)
        // One night per wake day (the longest, like the main-sleep rule).
        val nights = all.filter { !it.wakeDate.isBefore(from) && !it.wakeDate.isAfter(today) }
            .groupBy { it.wakeDate }.map { (_, v) -> v.maxBy { it.night.inBedMin } }.sortedBy { it.wakeDate }
        val stages = nights.any { n -> n.night.stages.isNotEmpty() }
        if (nights.isEmpty()) return RegularityResult(RegularityStatus.NO_DATA, nights = 0, pairs = 0, windowDays = window, usedStages = false)
        val s = sri(nights, zone)
        val pairs = s?.third ?: 0
        val bed = nights.map { clockMin(it.night.start, zone) }
        val wake = nights.map { clockMin(it.night.end, zone) }
        val mid = nights.map { clockMin(midsleep(it.night), zone) }
        val weekend = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
        val (we, wd) = nights.partition { it.wakeDate.dayOfWeek in weekend }
        val sjl = if (we.size >= 2 && wd.size >= 2)
            abs(clockDiff(circMean(we.map { clockMin(midsleep(it.night), zone) }), circMean(wd.map { clockMin(midsleep(it.night), zone) }))) else null
        val ready = nights.size >= MIN_NIGHTS && pairs >= MIN_PAIRS
        fun weekSri(endDay: LocalDate): Double? {
            val st = endDay.minusDays(6)
            return sri(nights.filter { !it.wakeDate.isBefore(st) && !it.wakeDate.isAfter(endDay) }, zone)?.takeIf { it.third >= 3 }?.first
        }
        return RegularityResult(
            status = if (ready) RegularityStatus.READY else RegularityStatus.CALIBRATING,
            nights = nights.size, pairs = pairs, windowDays = window, usedStages = stages,
            sri = if (ready) s?.first else null,
            score = if (ready) s?.first?.coerceIn(0.0, 100.0)?.roundToInt() else null,
            agreement = if (ready) s?.second else null,
            bedSdMin = circSd(bed), wakeSdMin = circSd(wake), midSdMin = circSd(mid),
            bedMeanClock = circMean(bed), wakeMeanClock = circMean(wake),
            socialJetlagMin = sjl, weekdayNights = wd.size, weekendNights = we.size,
            sriThisWeek = if (ready) weekSri(today) else null, sriLastWeek = if (ready) weekSri(today.minusDays(7)) else null,
        )
    }

    fun clockText(min: Double): String { val m = ((min.roundToInt() % DAY_MIN) + DAY_MIN) % DAY_MIN; return "%02d:%02d".format(m / 60, m % 60) }

    fun minText(min: Double): String { val m = min.roundToInt(); return if (m < 60) "$m min" else "${m / 60} h ${"%02d".format(m % 60)} min" }

    /** Plain-language explanation lines (shown on the detail page; numbers only, nothing diagnostic). */
    fun explain(r: RegularityResult): List<String> = buildList {
        when (r.status) {
            RegularityStatus.NO_DATA -> { add("No sleep recorded in the last ${r.windowDays} days. Wear your tracker to bed."); return@buildList }
            RegularityStatus.CALIBRATING -> add("Learning your schedule: ${r.nights} of ${MIN_NIGHTS} nights, ${r.pairs} of ${MIN_PAIRS} back-to-back pairs in the last ${r.windowDays} days.")
            RegularityStatus.READY -> {
                add("You were in the same state (asleep or awake) at the same clock time on consecutive days for ${"%.0f".format(r.agreement!! * 100)}% of minutes, across ${r.pairs} pairs of days.")
                if (r.sriThisWeek != null && r.sriLastWeek != null) {
                    val d = r.sriThisWeek - r.sriLastWeek
                    add(if (abs(d) < 3) "About as regular as the week before." else if (d > 0) "More regular than the week before (+${"%.0f".format(d)})." else "Less regular than the week before (${"%.0f".format(d)}).")
                }
            }
        }
        if (r.bedSdMin != null && r.wakeSdMin != null) add("Bedtime varies by ±${minText(r.bedSdMin)}, wake time by ±${minText(r.wakeSdMin)} (1 SD).")
        r.socialJetlagMin?.let { add("Weekend vs weekday mid-sleep: ${minText(it)} apart.") }
        if (!r.usedStages) add("Based on bed and wake times; awake periods during the night aren't included.")
        add("Schedule regularity only measures timing. It isn't circadian alignment (that needs skin-temperature data Pulse doesn't have).")
    }
}
