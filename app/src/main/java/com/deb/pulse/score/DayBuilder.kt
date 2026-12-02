package com.deb.pulse.score

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** A timestamped value read from Health Connect (resting HR, HRV, breathing, SpO2). */
data class Timed(val time: Instant, val value: Double)

/**
 * v0.8.2: one stored minute of heart rate (the local store keeps these instead of the raw samples): bucket start,
 * mean, max and min of the samples in that minute. [min] feeds the overnight resting-HR estimate exactly like the
 * raw samples did (per-minute minimum), [avg]/[max] are the strain buckets ([HrBuckets.toMinuteBuckets]).
 */
data class HrMinute(val time: Instant, val avg: Double, val max: Double, val min: Double) {
    companion object {
        fun fromSamples(samples: List<HrSample>): List<HrMinute> =
            samples.groupBy { it.time.epochSecond / 60 }.toSortedMap().map { (k, v) ->
                HrMinute(Instant.ofEpochSecond(k * 60), v.sumOf { it.bpm } / v.size, v.maxOf { it.max }, v.minOf { it.bpm })
            }
    }
}

/** v0.8.2: one exercise session as stored (Health Connect ExerciseSessionRecord, converted; [exerciseType] = its EXERCISE_TYPE_* code). */
data class ExerciseRaw(val start: Instant, val end: Instant, val title: String, val exerciseType: Int, val origin: String)

/** Daily heart-rate aggregate (Health Connect BPM_AVG / BPM_MIN / BPM_MAX for one calendar day). */
data class HrDaily(val avg: Double, val min: Double, val max: Double)

/**
 * Everything read for one phase of days, already converted out of Health Connect record classes, so the
 * per-day assembly is pure and testable. Fields stay null until their read finished; partially read chunked
 * kinds record which days they cover.
 */
class PhaseData {
    var sleeps: List<SleepNight>? = null
    var rhr: List<Timed>? = null
    var hrv: List<Timed>? = null
    var resp: List<Timed>? = null
    var spo2: List<Timed>? = null
    var exercise: List<Pair<Instant, Instant>>? = null
    /** v0.6: the same exercise sessions with their titles (for the strain-by-activity breakdown). */
    var activities: List<com.deb.pulse.gh.ActivityInfo>? = null
    /** v0.8.2: the same sessions with type code and origin, as the local store keeps them. */
    var exerciseRaw: List<ExerciseRaw>? = null
    val steps = mutableMapOf<LocalDate, Long>()
    val activeKcal = mutableMapOf<LocalDate, Double>()
    val totalKcal = mutableMapOf<LocalDate, Double>()
    /** Days covered by a finished steps/calories aggregate call. */
    val aggDays = mutableSetOf<LocalDate>()
    val hrDaily = mutableMapOf<LocalDate, HrDaily>()
    /** Days covered by a finished daily-HR aggregate call. */
    val hrDailyDays = mutableSetOf<LocalDate>()
    /** Raw heart-rate samples per calendar day, only for days whose raw read finished. */
    val hrRaw = mutableMapOf<LocalDate, List<HrSample>>()
    /** v0.8.2: minute heart rate loaded from the local store (used for a day when [hrRaw] has no entry for it). */
    val hrStored = mutableMapOf<LocalDate, List<HrMinute>>()

    /** Kinds finished for day [d]. */
    fun doneFor(d: LocalDate): Set<Kind> = buildSet {
        if (sleeps != null) add(Kind.SLEEP)
        if (rhr != null) add(Kind.RHR)
        if (hrv != null) add(Kind.HRV)
        if (resp != null) add(Kind.RESP)
        if (spo2 != null) add(Kind.SPO2)
        if (exercise != null) add(Kind.EXERCISE)
        if (d in aggDays) add(Kind.AGG)
        if (d in hrDailyDays) add(Kind.HR_DAILY)
        if (d in hrRaw) add(Kind.HR)
    }

    val anythingDone: Boolean
        get() = sleeps != null || rhr != null || hrv != null || resp != null || spo2 != null || exercise != null ||
            aggDays.isNotEmpty() || hrDailyDays.isNotEmpty() || hrRaw.isNotEmpty()
}

object DayBuilder {
    /** The wake-up day a night belongs to (a session ending after 18:00 counts toward the next day). */
    fun wakeDate(n: SleepNight, zone: ZoneId): LocalDate {
        val z = n.end.atZone(zone)
        return if (z.hour >= 18) z.toLocalDate().plusDays(1) else z.toLocalDate()
    }

    fun build(first: LocalDate, last: LocalDate, zone: ZoneId, p: PhaseData): List<DailyInputs> {
        fun Instant.day(): LocalDate = atZone(zone).toLocalDate()
        val mainSleep = p.sleeps.orEmpty().groupBy { wakeDate(it, zone) }.mapValues { (_, v) -> v.maxBy { it.inBedMin } }
        val rhrByDay = p.rhr.orEmpty().groupBy { it.time.day() }.mapValues { (_, v) -> v.maxBy { it.time } }
        val hrvs = p.hrv.orEmpty().sortedBy { it.time }
        val resps = p.resp.orEmpty().sortedBy { it.time }
        val spo2s = p.spo2.orEmpty().sortedBy { it.time }
        val exByDay = p.exercise.orEmpty().groupBy { it.first.day() }

        fun List<Timed>.forNight(n: SleepNight?, d: LocalDate): List<Double> {
            val inNight = if (n != null) filter { !it.time.isBefore(n.start) && !it.time.isAfter(n.end.plusSeconds(3600)) } else emptyList()
            return inNight.ifEmpty { filter { it.time.day() == d } }.map { it.value }
        }

        return generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.map { d ->
            val night = mainSleep[d]
            val raw = p.hrRaw[d]
            val rhrRecord = rhrByDay[d]
            val estRhr = night?.let { n ->
                if (raw != null || p.hrRaw[d.minusDays(1)] != null) nightRestingHr(n, listOfNotNull(p.hrRaw[d.minusDays(1)], raw).flatten())
                else nightRestingHrMinutes(n, listOfNotNull(p.hrStored[d.minusDays(1)], p.hrStored[d]).flatten())
            }
            // Union of intervals: a Pulse-logged workout and Google Health's auto-detected session can overlap.
            val exMin = unionMinutes(exByDay[d].orEmpty())
            val hd = p.hrDaily[d]
            DailyInputs(
                date = d,
                sleep = night,
                restingHr = rhrRecord?.value ?: estRhr,
                restingHrEstimated = rhrRecord == null && estRhr != null,
                hrvRmssd = hrvs.forNight(night, d).takeIf { it.isNotEmpty() }?.average(),
                respRate = resps.forNight(night, d).takeIf { it.isNotEmpty() }?.average(),
                spo2 = spo2s.forNight(night, d).takeIf { it.isNotEmpty() }?.average(),
                steps = p.steps[d],
                activeKcal = p.activeKcal[d],
                totalKcal = p.totalKcal[d],
                exerciseMin = if (exMin > 0) exMin else null,
                hrSamples = if (raw != null) HrBuckets.toMinuteBuckets(raw) else p.hrStored[d]?.map { HrSample(it.time, it.avg, it.max) } ?: emptyList(),
                hrDayAvg = hd?.avg, hrDayMin = hd?.min, hrDayMax = hd?.max,
            )
        }.toList()
    }

    /** Estimated resting HR: lowest 5-minute rolling mean of per-minute minimum HR during the night. */
    fun nightRestingHr(n: SleepNight, raw: List<HrSample>): Double? {
        val perMinuteMin = raw.asSequence()
            .filter { !it.time.isBefore(n.start) && !it.time.isAfter(n.end) }
            .groupBy { it.time.epochSecond / 60 }
            .toSortedMap().values.map { v -> v.minOf { it.bpm } }
        return HrBuckets.lowestRollingMean(perMinuteMin)
    }

    /** [nightRestingHr] over stored minutes (their per-minute minimum is the same value the raw samples gave). */
    fun nightRestingHrMinutes(n: SleepNight, minutes: List<HrMinute>): Double? {
        val perMinuteMin = minutes.asSequence()
            .filter { !it.time.isBefore(n.start.truncatedTo(java.time.temporal.ChronoUnit.MINUTES)) && !it.time.isAfter(n.end) }
            .groupBy { it.time.epochSecond / 60 }
            .toSortedMap().values.map { v -> v.minOf { it.min } }
        return HrBuckets.lowestRollingMean(perMinuteMin)
    }
}

/** Total minutes covered by possibly overlapping [start, end) intervals. */
fun unionMinutes(spans: List<Pair<Instant, Instant>>): Double {
    var total = 0L; var curS = -1L; var curE = -1L
    for ((a, b) in spans.map { it.first.toEpochMilli() to it.second.toEpochMilli() }.filter { it.second > it.first }.sortedBy { it.first }) {
        if (curE < 0 || a > curE) { if (curE >= 0) total += curE - curS; curS = a; curE = b } else if (b > curE) curE = b
    }
    if (curE >= 0) total += curE - curS
    return total / 60_000.0
}
