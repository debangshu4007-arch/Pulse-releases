package com.deb.pulse.score

import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Small statistics helpers. */
object Stats {
    fun mean(xs: List<Double>): Double = xs.sum() / xs.size
    fun sd(xs: List<Double>): Double {
        if (xs.size < 2) return 0.0
        val m = mean(xs)
        return sqrt(xs.sumOf { (it - m) * (it - m) } / (xs.size - 1))
    }
    fun median(xs: List<Double>): Double {
        val s = xs.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }
    /** Standard normal CDF (Abramowitz-Stegun 7.1.26 via erf). */
    fun phi(z: Double): Double {
        val x = abs(z) / sqrt(2.0)
        val t = 1.0 / (1.0 + 0.3275911 * x)
        val y = 1.0 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * exp(-x * x)
        val erf = if (z >= 0) y else -y
        return 0.5 * (1.0 + erf)
    }
    fun clamp(v: Double, lo: Double, hi: Double) = max(lo, min(hi, v))
}

// ---------------------------------------------------------------- STRAIN

object StrainCalculator {
    /** Max gap between consecutive HR samples that still counts as continuous wear. */
    const val MAX_GAP_MIN = 5.0
    // Log mapping constants (see ALGORITHMS.md): strain = A * ln(1 + TRIMP / B), soft-capped at 21.
    const val A = 5.3
    const val B = 8.0

    fun trimpToStrain(trimp: Double): Double {
        if (trimp <= 0) return 0.0
        val x = A * ln(1.0 + trimp / B)
        val soft = if (x <= 18.0) x else 18.0 + 3.0 * (1.0 - exp(-(x - 18.0) / 3.0))
        return Stats.clamp(soft, 0.0, 21.0)
    }

    fun compute(samples: List<HrSample>, restingHr: Double?, profile: UserProfile): StrainResult {
        val sorted = samples.sortedBy { it.time }
        val hrMax = profile.maxHr
        val hrRest = restingHr ?: 60.0
        val k = profile.sex.trimpK
        var banister = 0.0
        var edwards = 0.0
        val zones = DoubleArray(5)
        var covered = 0.0
        var sum = 0.0
        var maxSeen = 0.0
        for (i in sorted.indices) {
            val s = sorted[i]
            sum += s.bpm; maxSeen = max(maxSeen, s.max)
            if (i == sorted.lastIndex) break
            val dtMin = (sorted[i + 1].time.toEpochMilli() - s.time.toEpochMilli()) / 60_000.0
            if (dtMin <= 0 || dtMin > MAX_GAP_MIN) continue
            covered += dtMin
            val hrr = Stats.clamp((s.bpm - hrRest) / (hrMax - hrRest), 0.0, 1.0)
            if (hrr > 0) banister += dtMin * hrr * 0.64 * exp(k * hrr)
            val pct = s.bpm / hrMax
            val zone = when {
                pct >= 0.9 -> 5; pct >= 0.8 -> 4; pct >= 0.7 -> 3; pct >= 0.6 -> 2; pct >= 0.5 -> 1; else -> 0
            }
            if (zone > 0) { zones[zone - 1] += dtMin; edwards += dtMin * zone }
        }
        val strain = if (sorted.size < 2 || covered < 30.0) null else trimpToStrain(banister)
        return StrainResult(
            strain = strain,
            trimp = banister,
            edwardsTrimp = edwards,
            zoneMinutes = zones.toList(),
            avgHr = if (sorted.isEmpty()) null else sum / sorted.size,
            maxHr = if (sorted.isEmpty()) null else maxSeen,
            coverageMin = covered,
        )
    }
}

// ---------------------------------------------------------------- SLEEP

object SleepCalculator {
    const val BASE_NEED_MIN = 450.0 // 7.5 h
    const val RESTORATIVE_TARGET = 0.40 // deep+REM share considered "full marks"

    /** Extra sleep need from the previous day's strain: 0 below 10, up to +45 min at 21. */
    fun strainAdjustmentMin(prevStrain: Double?): Double =
        if (prevStrain == null) 0.0 else max(0.0, prevStrain - 10.0) / 11.0 * 45.0

    /** Debt = weighted shortfall of the last up-to-3 nights (most recent first), capped at 120 min. */
    fun debtMin(recentAsleepMin: List<Double>, baseNeed: Double): Double {
        val w = listOf(0.5, 0.3, 0.2)
        var d = 0.0
        recentAsleepMin.take(3).forEachIndexed { i, a -> d += w[i] * max(0.0, baseNeed - a) }
        return min(120.0, d)
    }

    /** Minutes after local noon, so bedtimes either side of midnight compare linearly. */
    fun clockMinFromNoon(t: Instant, zone: ZoneId): Double {
        val lt = t.atZone(zone).toLocalTime()
        val m = lt.hour * 60 + lt.minute + lt.second / 60.0
        return (m - 720 + 1440) % 1440
    }

    /** 1.0 when bed & wake times match the prior-week median; 0 at >= 120 min mean deviation. */
    fun consistency(night: SleepNight, prior: List<SleepNight>, zone: ZoneId): Double? {
        if (prior.size < 3) return null
        val bedMed = Stats.median(prior.map { clockMinFromNoon(it.start, zone) })
        val wakeMed = Stats.median(prior.map { clockMinFromNoon(it.end, zone) })
        val dev = (abs(clockMinFromNoon(night.start, zone) - bedMed) + abs(clockMinFromNoon(night.end, zone) - wakeMed)) / 2.0
        return Stats.clamp(1.0 - dev / 120.0, 0.0, 1.0)
    }

    fun compute(
        night: SleepNight?,
        prevStrain: Double?,
        recentAsleepMin: List<Double>,
        priorNights: List<SleepNight>,
        profile: UserProfile,
        zone: ZoneId,
    ): SleepResult {
        val base = profile.sleepNeedOverrideMin ?: BASE_NEED_MIN
        val debt = debtMin(recentAsleepMin, base)
        val need = base + strainAdjustmentMin(prevStrain) + debt
        if (night == null) return SleepResult(null, need, 0.0, 0.0, null, null, null, null, debt, 0.0, 0.0, 0.0, 0.0, null, null, false)

        val asleep = night.asleepMin
        val perf = Stats.clamp(asleep / need, 0.0, 1.0)
        val eff = if (night.inBedMin > 0) Stats.clamp(asleep / night.inBedMin, 0.0, 1.0) else null
        val deep = night.minutesIn(Stage.DEEP); val rem = night.minutesIn(Stage.REM)
        val light = night.minutesIn(Stage.LIGHT)
        val awake = night.minutesIn(Stage.AWAKE)
        val restor = if (night.hasStages && asleep > 0) (deep + rem) / asleep else null
        val cons = consistency(night, priorNights, zone)

        // Weighted components, renormalised over what is available.
        val parts = mutableListOf(0.55 to perf)
        if (eff != null && night.hasStages) parts += 0.15 to Stats.clamp((eff - 0.70) / 0.25, 0.0, 1.0)
        if (restor != null) parts += 0.15 to Stats.clamp(restor / RESTORATIVE_TARGET, 0.0, 1.0)
        if (cons != null) parts += 0.15 to cons
        val wSum = parts.sumOf { it.first }
        val score = (100.0 * parts.sumOf { it.first * it.second } / wSum).toInt().coerceIn(0, 100)

        return SleepResult(score, need, asleep, night.inBedMin, perf, eff, restor, cons, debt, deep, rem, light, awake, night.start, night.end, night.hasStages)
    }
}

// ---------------------------------------------------------------- RECOVERY

object RecoveryCalculator {
    const val MIN_BASELINE_DAYS = 4
    const val BASELINE_WINDOW = 30
    const val HRV_LN_SD_FLOOR = 0.05
    const val RHR_SD_FLOOR = 1.5
    const val RESP_SD_FLOOR = 0.3
    /** Shift so a perfectly average day (z = 0) lands ~58 %, about the population mean Whoop reports. */
    const val OFFSET = 0.2

    data class Baseline(val hrv: List<Double>, val rhr: List<Double>, val resp: List<Double>)

    fun compute(
        hrv: Double?,
        rhr: Double?,
        resp: Double?,
        sleepPerformance: Double?,
        baseline: Baseline,
    ): RecoveryResult {
        val hrvB = baseline.hrv.filter { it > 0 }.takeLast(BASELINE_WINDOW)
        val rhrB = baseline.rhr.takeLast(BASELINE_WINDOW)
        val respB = baseline.resp.takeLast(BASELINE_WINDOW)

        val lnB = hrvB.map { ln(it) }
        val hrvMean = if (lnB.isNotEmpty()) exp(Stats.mean(lnB)) else null
        val lnSd = if (lnB.size >= 2) max(Stats.sd(lnB), HRV_LN_SD_FLOOR) else null
        val hrvLow = if (hrvMean != null && lnSd != null) exp(ln(hrvMean) - lnSd) else null
        val hrvHigh = if (hrvMean != null && lnSd != null) exp(ln(hrvMean) + lnSd) else null
        val rhrMean = if (rhrB.isNotEmpty()) Stats.mean(rhrB) else null

        if (rhr == null && hrv == null) {
            return RecoveryResult(null, RecoveryStatus.NO_DATA, false, null, null, null, null, rhrB.size, hrvMean, hrvLow, hrvHigh, rhrMean)
        }
        val hrvReady = hrv != null && hrv > 0 && hrvB.size >= MIN_BASELINE_DAYS
        val rhrReady = rhr != null && rhrB.size >= MIN_BASELINE_DAYS
        if (!hrvReady && !rhrReady) {
            return RecoveryResult(null, RecoveryStatus.CALIBRATING, false, null, null, null, null, max(rhrB.size, hrvB.size), hrvMean, hrvLow, hrvHigh, rhrMean)
        }

        val zHrv = if (hrvReady) Stats.clamp((ln(hrv!!) - Stats.mean(lnB)) / lnSd!!, -3.0, 3.0) else null
        val zRhr = if (rhrReady) Stats.clamp(-(rhr!! - rhrMean!!) / max(Stats.sd(rhrB), RHR_SD_FLOOR), -3.0, 3.0) else null
        val zSleep = sleepPerformance?.let { Stats.clamp((it - 0.85) / 0.10, -3.0, 1.5) }
        val zResp = if (resp != null && respB.size >= MIN_BASELINE_DAYS)
            -Stats.clamp(abs(resp - Stats.mean(respB)) / max(Stats.sd(respB), RESP_SD_FLOOR), 0.0, 3.0) else null

        // Weights: with HRV 0.50/0.25/0.15/0.10; without HRV RHR carries it (0.55/0.35/0.10).
        val parts = mutableListOf<Pair<Double, Double>>()
        if (zHrv != null) {
            parts += 0.50 to zHrv
            zRhr?.let { parts += 0.25 to it }
            zSleep?.let { parts += 0.15 to it }
        } else {
            zRhr?.let { parts += 0.55 to it }
            zSleep?.let { parts += 0.35 to it }
        }
        zResp?.let { parts += 0.10 to it }
        val wSum = parts.sumOf { it.first }
        val z = parts.sumOf { it.first * it.second } / wSum
        val score = (100.0 * Stats.phi(z + OFFSET)).toInt().coerceIn(1, 99)
        return RecoveryResult(score, RecoveryStatus.OK, zHrv != null, zHrv, zRhr, zSleep, zResp, max(rhrB.size, hrvB.size), hrvMean, hrvLow, hrvHigh, rhrMean)
    }

    fun band(score: Int): Band = when {
        score >= 67 -> Band.GREEN
        score >= 34 -> Band.YELLOW
        else -> Band.RED
    }

    enum class Band { GREEN, YELLOW, RED }
}

// ---------------------------------------------------------------- HR BUCKETS

/**
 * Minute bucketing, the same shape Health Connect's aggregateGroupByDuration(BPM_AVG/BPM_MAX, 1 min) returns.
 * Used for demo data and to prove raw-sample and bucketed strain agree (see tests).
 */
object HrBuckets {
    fun toMinuteBuckets(samples: List<HrSample>, bucketSec: Long = 60): List<HrSample> =
        samples.groupBy { it.time.epochSecond / bucketSec }
            .toSortedMap()
            .map { (k, v) -> HrSample(Instant.ofEpochSecond(k * bucketSec), v.sumOf { it.bpm } / v.size, v.maxOf { it.max }) }

    /** Lowest rolling mean of [window] consecutive values (overnight resting-HR estimate); null if < [minCount] values. */
    fun lowestRollingMean(values: List<Double>, window: Int = 5, minCount: Int = 10): Double? =
        if (values.size < minCount) null else values.windowed(window).minOf { it.average() }
}

// ---------------------------------------------------------------- ENGINE

/** Runs the three calculators over a chronologically ordered list of days. */
object ScoreEngine {
    /**
     * Computes and attaches strain for days that carry fresh HR buckets (or no strain yet), then drops the
     * buckets so the day can be cached cheaply. RHR falls back to the most recent earlier day that has one.
     */
    fun attachStrain(days: List<DailyInputs>, profile: UserProfile, recompute: Set<java.time.LocalDate>): List<DailyInputs> {
        val sorted = days.sortedBy { it.date }
        var lastRhr: Double? = null
        return sorted.map { d ->
            val rhr = d.restingHr ?: lastRhr
            if (d.restingHr != null) lastRhr = d.restingHr
            if (d.date in recompute || d.strain == null) d.copy(strain = StrainCalculator.compute(d.hrSamples, rhr, profile), hrSamples = emptyList())
            else d.copy(hrSamples = emptyList())
        }
    }

    fun computeAll(days: List<DailyInputs>, profile: UserProfile, zone: ZoneId): List<DailyScore> {
        val sorted = days.sortedBy { it.date }
        val out = mutableListOf<DailyScore>()
        for ((i, d) in sorted.withIndex()) {
            val history = sorted.subList(max(0, i - RecoveryCalculator.BASELINE_WINDOW), i)
            val strain = d.strain ?: StrainCalculator.compute(d.hrSamples, d.restingHr ?: history.lastOrNull { it.restingHr != null }?.restingHr, profile)
            val prevStrain = out.lastOrNull()?.strain?.strain
            val recent = history.reversed().mapNotNull { it.sleep?.asleepMin }
            val prior = history.takeLast(7).mapNotNull { it.sleep }
            val sleep = SleepCalculator.compute(d.sleep, prevStrain, recent, prior, profile, zone)
            val baseline = RecoveryCalculator.Baseline(
                hrv = history.mapNotNull { it.hrvRmssd },
                rhr = history.mapNotNull { it.restingHr },
                resp = history.mapNotNull { it.respRate },
            )
            val rec = RecoveryCalculator.compute(d.hrvRmssd, d.restingHr, d.respRate, sleep.performance, baseline)
            out += DailyScore(d.date, rec, strain, sleep, d.restingHr, d.restingHrEstimated, d.hrvRmssd, d.respRate, d.spo2, d.steps, d.activeKcal, d.exerciseMin, d.totalKcal, d.hrDayMax ?: strain.maxHr, d.hrDayAvg)
        }
        return out
    }
}
