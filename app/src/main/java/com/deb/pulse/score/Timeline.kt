package com.deb.pulse.score

import com.deb.pulse.gh.ActivityInfo
import java.time.Instant
import java.time.LocalDate

/** One point of the day's heart-rate curve (5-minute buckets: mean of minute averages, max of minute maxima). */
data class HrPoint(val time: Instant, val avg: Double, val max: Double)

/** An activity with the strain it caused (TRIMP over its heart-rate window, mapped to 0–21). */
data class ActivityStrain(val info: ActivityInfo, val strain: Double?, val avgHr: Double?, val maxHr: Double?)

/**
 * What a detail page needs to draw the day's breakdown: the night's stages (hypnogram), heart rate through the day
 * (for the zones chart), activities with their strain, and hourly steps when the source has them. Kept for the last
 * few days only; scores stay in the per-day summaries.
 */
data class DayTimeline(
    val date: LocalDate,
    val sleep: SleepNight? = null,
    val hr: List<HrPoint> = emptyList(),
    val activities: List<ActivityStrain> = emptyList(),
    val hourlySteps: List<Long>? = null,
    val source: String = "",
)

object TimelineBuilder {
    /** Minute buckets → [bucketSec] points (default 5 min). */
    fun downsample(samples: List<HrSample>, bucketSec: Long = 300): List<HrPoint> =
        samples.groupBy { it.time.epochSecond / bucketSec }.toSortedMap().map { (k, v) ->
            HrPoint(Instant.ofEpochSecond(k * bucketSec), v.map { it.bpm }.average(), v.maxOf { it.max })
        }

    fun activities(acts: List<ActivityInfo>, minuteHr: List<HrSample>, restingHr: Double?, profile: UserProfile): List<ActivityStrain> =
        acts.sortedBy { it.start }.map { a ->
            val w = minuteHr.filter { !it.time.isBefore(a.start) && it.time.isBefore(a.end) }
            // Per-activity strain: the same TRIMP → 0–21 curve, but without the 30-minute minimum a whole day needs.
            val s = if (w.size >= 5) StrainCalculator.compute(w, restingHr, profile) else null
            val st = s?.takeIf { it.coverageMin >= 5 }?.let { StrainCalculator.trimpToStrain(it.trimp) }
            ActivityStrain(a, st, s?.avgHr ?: a.avgHr, s?.maxHr)
        }

    /** Minutes per zone Z1..Z5 (fractions of max HR, like the strain math) from the curve, for the zones bar. */
    fun zoneMinutes(points: List<HrPoint>, maxHr: Double, bucketMin: Double = 5.0): List<Double> {
        val z = DoubleArray(5)
        points.forEach { p -> zoneOf(p.avg, maxHr)?.let { z[it] += bucketMin } }
        return z.toList()
    }

    /** Zone index 0..4 for 50–60, 60–70, 70–80, 80–90, 90+ % of max HR; null below 50 %. */
    fun zoneOf(bpm: Double, maxHr: Double): Int? {
        val f = bpm / maxHr
        return when { f < 0.5 -> null; f < 0.6 -> 0; f < 0.7 -> 1; f < 0.8 -> 2; f < 0.9 -> 3; else -> 4 }
    }
}
