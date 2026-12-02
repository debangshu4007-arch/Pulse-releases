package com.deb.pulse.score

import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * v0.7 Pulse Age: an estimate of how old your habits "look", in years above or below your chronological age.
 *
 * Each factor turns a 90-day average into an all-cause mortality hazard ratio (HR) from a published cohort or
 * meta-analysis, relative to a typical adult, and the HR into years with the Gompertz rule that adult mortality risk
 * rises about 9 % per year of age: years = ln(HR) / ln(1.09). Each factor is capped, the sum is capped at ±10 years.
 * Pure Kotlin; see ALGORITHMS.md § Pulse Age. An estimate, not medical advice.
 */
object PulseAge {
    const val CALIBRATION_DAYS = 21
    const val WINDOW_DAYS = 90
    const val TOTAL_CAP = 10.0
    private val YEAR_LN = ln(1.09)

    enum class Factor(val label: String, val unit: String, val cap: Double, val source: String) {
        SLEEP_DURATION("Sleep duration", "h / night", 2.5, "Cappuccio 2010 (U-shape)"),
        SLEEP_CONSISTENCY("Sleep consistency", "%", 2.0, "Windred 2024 (sleep regularity)"),
        STEPS("Daily steps", "steps / day", 3.0, "Paluch 2022"),
        ZONE_LOW("Zone 1–3 minutes", "min / week", 2.0, "Arem 2015"),
        ZONE_HIGH("Zone 4–5 minutes", "min / week", 2.0, "Arem 2015 (vigorous share)"),
        STRENGTH("Strength training", "min / week", 1.5, "Momma 2022"),
        RHR("Resting heart rate", "bpm", 2.5, "Zhang 2016"),
        HRV("HRV", "ms", 1.0, "Low weight: HRV vs age norm"),
        VO2MAX("VO2max", "ml/kg/min", 3.0, "Kodama 2009, Mandsager 2018"),
    }

    data class FactorResult(val factor: Factor, val value: Double?, val years: Double?, val days: Int, val tip: String) {
        val hasData: Boolean get() = years != null
    }

    data class Result(
        val chronological: Int,
        /** Days in the 90-day window with any of sleep / steps / heart rate. */
        val dataDays: Int,
        val calibrating: Boolean,
        /** Signed years vs chronological (negative = younger). Null while calibrating with too little to say. */
        val deltaYears: Double?,
        /** Pace of aging: 1 + (last 30 days − the 30 before) in years, −1…3 (1.0 = with the calendar), null < 45 days. */
        val pace: Double?,
        val factors: List<FactorResult>,
    ) {
        val pulseAge: Double? get() = deltaYears?.let { chronological + it }
        val calibrationText: String get() = "Calibrating ${dataDays.coerceAtMost(CALIBRATION_DAYS)}/$CALIBRATION_DAYS days"
    }

    fun years(hr: Double): Double = ln(hr) / YEAR_LN

    /** Piecewise-linear interpolation of log(HR) over sorted (x, HR) points; flat beyond the ends. */
    internal fun interp(x: Double, pts: List<Pair<Double, Double>>): Double {
        if (x <= pts.first().first) return pts.first().second
        if (x >= pts.last().first) return pts.last().second
        val i = pts.indexOfFirst { it.first >= x }
        val (x0, h0) = pts[i - 1]; val (x1, h1) = pts[i]
        val t = (x - x0) / (x1 - x0)
        return kotlin.math.exp(ln(h0) + t * (ln(h1) - ln(h0)))
    }

    // HR curves, each normalised to HR 1.0 at a "typical adult" reference value.
    /** Sleep (h): lowest risk 7–8 h; short +6 %/h below 7, long +13 %/h above 8 (Cappuccio 2010: short 1.12, long 1.30). */
    fun sleepHr(h: Double): Double = when {
        h < 7.0 -> 0.97 * 1.06.pow(7.0 - h)
        h > 8.0 -> 0.97 * 1.13.pow(h - 8.0)
        else -> 0.97
    }

    /** Sleep consistency 0..1 (Pulse's bed/wake regularity): most regular quintile ≈ 0.80, least ≈ 1.30 (Windred 2024). */
    val CONSISTENCY = listOf(0.4 to 1.30, 0.6 to 1.12, 0.75 to 1.0, 0.9 to 0.85)
    /** Steps/day (Paluch 2022 quartile medians 3 553 / 5 801 / 7 842 / 10 901 → HR 1 / 0.60 / 0.55 / 0.47), ref 5 800. */
    val STEPS = listOf(2500.0 to 1.85, 3553.0 to 1.67, 5801.0 to 1.0, 7842.0 to 0.92, 10901.0 to 0.78, 16000.0 to 0.76)
    /** Moderate-equivalent minutes/week (Arem 2015: none 1.0, <150 0.80, 150–300 0.69, 300–450 0.63, 450–750 0.61), ref 75. */
    val MODERATE = listOf(0.0 to 1.25, 75.0 to 1.0, 150.0 to 0.86, 300.0 to 0.79, 450.0 to 0.76, 750.0 to 0.76)
    /** Vigorous (zone 4–5) minutes/week on top: share of vigorous adds a further ~ −9 % at ≥ 75 min (Arem 2015 / Gebel 2015). */
    val VIGOROUS = listOf(0.0 to 1.04, 20.0 to 1.0, 75.0 to 0.91, 150.0 to 0.88)
    /** Strength minutes/week (Momma 2022: J-shape, lowest risk 30–60 min, HR ≈ 0.83; back to ~1 at 130–140 min). */
    val STRENGTH = listOf(0.0 to 1.0, 40.0 to 0.83, 60.0 to 0.84, 140.0 to 1.0, 240.0 to 1.06)

    /** Resting HR: +9 % per 10 bpm above 65 (Zhang 2016 meta-analysis, per 10 bpm HR 1.09). */
    fun rhrHr(bpm: Double): Double = 1.09.pow((bpm - 65.0) / 10.0)
    /** HRV (RMSSD) vs a rough age norm; ±5 % per 10 ms, low weight (capped at ±1 year). */
    fun hrvNorm(age: Int): Double = (52.0 - 0.55 * (age - 20)).coerceIn(18.0, 55.0)
    fun hrvHr(ms: Double, age: Int): Double = 1.05.pow((hrvNorm(age) - ms) / 10.0)
    /** VO2max: −13 % per 1 MET (3.5 ml/kg/min) above the age/sex norm (Kodama 2009). */
    fun vo2Norm(age: Int, sex: Sex): Double = (when (sex) { Sex.MALE -> 47.0; Sex.FEMALE -> 39.0; Sex.OTHER -> 43.0 }) - 0.32 * (age - 25).coerceAtLeast(0)
    fun vo2Hr(v: Double, age: Int, sex: Sex): Double = 0.87.pow((v - vo2Norm(age, sex)) / 3.5)

    private fun cap(y: Double, c: Double) = y.coerceIn(-c, c)
    private fun r1(v: Double) = (v * 10).roundToInt() / 10.0

    /**
     * [strengthMin]: minutes of strength training per day (Pulse workouts + strength sessions from the watch).
     * [vo2max]: latest VO2max estimate when a source provides one.
     */
    fun compute(
        scores: List<DailyScore>, profile: UserProfile, strengthMin: Map<LocalDate, Double> = emptyMap(),
        vo2max: Double? = null, today: LocalDate = scores.lastOrNull()?.date ?: LocalDate.now(),
    ): Result {
        val win = scores.filter { !it.date.isAfter(today) && it.date.isAfter(today.minusDays(WINDOW_DAYS.toLong())) }
        fun has(d: DailyScore) = d.sleep.inBedMin > 0 || (d.steps ?: 0) > 0 || d.strain.coverageMin > 60 || d.restingHr != null
        // Today is in progress: daily totals use finished days only.
        val done = win.filter { it.date.isBefore(today) || win.size == 1 }
        val dataDays = win.count(::has)
        val age = profile.age
        fun avg(xs: List<Double>, min: Int = 7) = xs.takeIf { it.size >= min }?.average()

        val sleepDays = win.filter { it.sleep.inBedMin > 0 && it.sleep.asleepMin > 60 }
        val sleepH = avg(sleepDays.map { it.sleep.asleepMin / 60 })
        val cons = avg(win.mapNotNull { it.sleep.consistency })
        val steps = avg(done.mapNotNull { it.steps?.takeIf { s -> s > 0 }?.toDouble() })
        val hrDays = done.filter { it.strain.coverageMin >= 12 * 60 && it.strain.zoneMinutes.size >= 5 }
        val weeks = hrDays.size / 7.0
        val z = hrDays.fold(DoubleArray(5)) { acc, d -> d.strain.zoneMinutes.forEachIndexed { i, m -> if (i < 5) acc[i] += m }; acc }
        // Zone 1 (50–60 % HRmax) is largely everyday movement: half weight; zones 2–3 full.
        val lowWk = if (hrDays.size >= 7) (z[0] * 0.5 + z[1] + z[2]) / weeks else null
        val highWk = if (hrDays.size >= 7) (z[3] + z[4]) / weeks else null
        val activeDays = done.filter(::has)
        val strengthWk = if (activeDays.size >= 14) activeDays.sumOf { strengthMin[it.date] ?: 0.0 } / (activeDays.size / 7.0) else null
        val rhr = avg(win.mapNotNull { d -> d.restingHr?.takeIf { it > 25 && !d.restingHrEstimated } }) ?: avg(win.mapNotNull { it.restingHr?.takeIf { v -> v > 25 } })
        val hrv = avg(win.mapNotNull { it.hrvRmssd?.takeIf { v -> v > 0 } })

        fun f(fc: Factor, v: Double?, days: Int, hr: (Double) -> Double, tip: (Double, Double) -> String): FactorResult {
            if (v == null) return FactorResult(fc, null, null, days, missingTip(fc))
            val y = r1(cap(years(hr(v)), fc.cap))
            return FactorResult(fc, v, y, days, tip(v, y))
        }
        val factors = listOf(
            f(Factor.SLEEP_DURATION, sleepH, sleepDays.size, ::sleepHr) { v, _ ->
                when { v < 7 -> "Averaging ${hm(v)}. Moving toward 7–8 h is worth up to ${r1(abs(cap(years(sleepHr(v)), 2.5)))} years here."; v > 8.5 -> "Long nights (${hm(v)}) are linked with higher risk; it can also mean poor sleep quality."; else -> "${hm(v)} a night sits in the lowest-risk 7–8 h band. Keep it." } },
            f(Factor.SLEEP_CONSISTENCY, cons, win.count { it.sleep.consistency != null }, { interp(it, CONSISTENCY) }) { v, _ ->
                if (v < 0.75) "Bed and wake times vary a lot (${(v * 100).roundToInt()} %). A fixed wake time, even on weekends, helps most." else "Regular sleep timing (${(v * 100).roundToInt()} %). Good." },
            f(Factor.STEPS, steps, done.count { (it.steps ?: 0) > 0 }, { interp(it, STEPS) }) { v, _ ->
                if (v < 7800) "${"%,d".format(v.roundToInt())} steps a day. The benefit keeps rising to ~8–10k; a 20-minute walk adds ~2,000." else "${"%,d".format(v.roundToInt())} steps a day is in the top band. More helps only a little." },
            f(Factor.ZONE_LOW, lowWk, hrDays.size, { interp(it, MODERATE) }) { v, _ ->
                if (v < 150) "${v.roundToInt()} min a week in zones 1–3. 150–300 min of brisk walking, easy cycling or jogging is the big win." else "${v.roundToInt()} min a week of easy-to-moderate cardio. Well above the 150-minute guideline." },
            f(Factor.ZONE_HIGH, highWk, hrDays.size, { interp(it, VIGOROUS) }) { v, _ ->
                if (v < 75) "${v.roundToInt()} min a week in zones 4–5. A couple of short hard efforts (intervals, hills) adds extra benefit." else "${v.roundToInt()} min a week of vigorous work. Great; keep recovery in mind." },
            f(Factor.STRENGTH, strengthWk, activeDays.size, { interp(it, STRENGTH) }) { v, _ ->
                when { v < 30 -> "${v.roundToInt()} min of strength a week. Two 20–30 min sessions is where the benefit peaks."; v > 140 -> "${v.roundToInt()} min a week. Studies see no extra longevity benefit past ~2 h; fine for performance."; else -> "${v.roundToInt()} min a week is right in the sweet spot (30–60+ min)." } },
            f(Factor.RHR, rhr, win.count { it.restingHr != null }, ::rhrHr) { v, _ ->
                if (v > 65) "Resting HR ${v.roundToInt()} bpm. Regular zone 2 cardio and good sleep usually bring it down over weeks." else "Resting HR ${v.roundToInt()} bpm is low, a sign of good fitness." },
            f(Factor.HRV, hrv, win.count { it.hrvRmssd != null }, { hrvHr(it, age) }) { v, _ ->
                "HRV ${v.roundToInt()} ms vs ~${hrvNorm(age).roundToInt()} ms typical at $age. Small weight: HRV varies a lot between people." },
            f(Factor.VO2MAX, vo2max, if (vo2max != null) 1 else 0, { vo2Hr(it, age, profile.sex) }) { v, _ ->
                if (v < vo2Norm(age, profile.sex)) "VO2max ${r1(v)}. Each +3.5 ml/kg/min is linked with ~13 % lower risk; intervals raise it fastest." else "VO2max ${r1(v)} is above typical for your age. Fitness is the strongest single factor." },
        )
        val calibrating = dataDays < CALIBRATION_DAYS
        val known = factors.mapNotNull { it.years }
        val delta = if (known.size >= 2) r1(cap(known.sum(), TOTAL_CAP)) else null
        val pace = if (dataDays >= 45) paceOf(scores, profile, strengthMin, vo2max, today, delta) else null
        return Result(age, dataDays, calibrating, delta, pace, factors)
    }

    /**
     * Δ (last 30 days) − Δ (the 30 days before), over the factors both windows have, as years per calendar year:
     * 1 + change, clamped −1…3 (1.0 = ageing with the calendar; under 1 = habits improving).
     */
    private fun paceOf(scores: List<DailyScore>, p: UserProfile, s: Map<LocalDate, Double>, v: Double?, today: LocalDate, now: Double?): Double? {
        now ?: return null
        val last = factors30(scores, p, s, v, today) ?: return null
        val prev = factors30(scores, p, s, v, today.minusDays(30)) ?: return null
        val common = last.keys intersect prev.keys
        if (common.size < 2) return null
        val change = common.sumOf { last.getValue(it) } - common.sumOf { prev.getValue(it) }
        return r1((1.0 + change).coerceIn(-1.0, 3.0))
    }

    private fun factors30(scores: List<DailyScore>, p: UserProfile, s: Map<LocalDate, Double>, v: Double?, end: LocalDate): Map<Factor, Double>? {
        val w = scores.filter { !it.date.isAfter(end) && it.date.isAfter(end.minusDays(30)) }
        if (w.size < 14) return null
        return compute(w, p, s, v, end).factors.mapNotNull { f -> f.years?.let { f.factor to it } }.toMap()
    }

    private fun hm(h: Double) = "${h.toInt()} h ${"%02d".format(((h % 1) * 60).roundToInt().coerceAtMost(59))} min"

    private fun missingTip(f: Factor): String = when (f) {
        Factor.VO2MAX -> "No VO2max estimate from your sources yet. Outdoor runs with the band usually produce one."
        Factor.STRENGTH -> "Log strength workouts in Train (2 weeks of data needed)."
        Factor.ZONE_LOW, Factor.ZONE_HIGH -> "Needs a week of all-day heart rate (wear the band day and night)."
        else -> "Needs at least 7 days of data."
    }

    /** Numbers-only section for the coach / Ask Pulse context. */
    fun summary(r: Result): org.json.JSONObject = org.json.JSONObject().apply {
        put("chronological_age", r.chronological)
        put("pulse_age", r.pulseAge?.let { r1(it) } ?: org.json.JSONObject.NULL)
        put("delta_years", r.deltaYears ?: org.json.JSONObject.NULL)
        put("calibrating", r.calibrating); put("data_days", r.dataDays)
        put("pace_of_aging", r.pace ?: org.json.JSONObject.NULL)
        put("factors", org.json.JSONObject().apply { r.factors.filter { it.hasData }.forEach { put(it.factor.name.lowercase(), it.years) } })
        put("note", "estimate from 90-day averages, not medical advice")
    }
}
