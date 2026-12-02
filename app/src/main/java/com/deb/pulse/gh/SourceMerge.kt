package com.deb.pulse.gh

import com.deb.pulse.score.DailyInputs

/** Where Pulse takes each metric from (Settings → Data source). */
enum class SourceMode(val label: String, val blurb: String) {
    AUTO("Auto", "Picks the better source for each metric: your band's cloud data for sleep and heart metrics, the larger daily total for steps and calories"),
    HEALTH_CONNECT("Phone", "Phone only: what apps write to Health Connect (cloud ignored)"),
    GOOGLE_HEALTH("Cloud", "Cloud only: the Google Health API (Health Connect ignored)");

    val usesHc: Boolean get() = this != GOOGLE_HEALTH
    val usesCloud: Boolean get() = this != HEALTH_CONNECT
}

/** Which source supplied each metric of a merged day (for "via Google Health" notes and Data check). */
data class DayProvenance(val cloudFields: Set<String>) {
    val anyCloud: Boolean get() = cloudFields.isNotEmpty()
}

/**
 * Pure per-day merge of Health Connect inputs with Google Health cloud inputs.
 *
 * v0.7: AUTO is deterministic per field, so the result never depends on which source was read first or on a
 * publish that happened half-way through a refresh (v0.6 flip-flopped between HRV 84 / 69 / 81 ms):
 * - sleep: a night with stages beats one without; then the longer asleep time; ties go to the cloud (the band's own store).
 * - resting HR: a recorded value beats an estimate; two recorded values → the cloud (computed by Fitbit itself).
 * - HRV / breathing / SpO2: the cloud (the band), Health Connect only fills a gap.
 * - steps / total calories / exercise minutes: the larger daily total (phone-only Health Connect steps undercount
 *   when the band's steps live in the cloud: v0.6 showed 47 steps).
 * - strain and the day's HR aggregates: the source with more heart-rate coverage (ties → cloud), both from the same source.
 * Explicit modes take one source and ignore the other.
 */
object SourceMerge {
    fun merge(hc: DailyInputs?, cloud: DailyInputs?, mode: SourceMode): Pair<DailyInputs?, DayProvenance> {
        val none = DayProvenance(emptySet())
        return when (mode) {
            SourceMode.HEALTH_CONNECT -> hc to none
            SourceMode.GOOGLE_HEALTH -> cloud to DayProvenance(if (cloud != null) fieldsOf(cloud) else emptySet())
            SourceMode.AUTO -> when {
                cloud == null -> hc to none
                hc == null -> cloud to DayProvenance(fieldsOf(cloud))
                else -> auto(hc, cloud)
            }
        }
    }

    private fun fieldsOf(d: DailyInputs) = buildSet {
        if (d.sleep != null) add("sleep"); if (d.restingHr != null) add("rhr"); if (d.hrvRmssd != null) add("hrv")
        if (d.respRate != null) add("resp"); if (d.spo2 != null) add("spo2"); if (d.steps != null) add("steps")
        if (d.totalKcal != null) add("kcal"); if (d.exerciseMin != null) add("exercise")
        if ((d.strain?.coverageMin ?: 0.0) > 0) add("strain"); if (d.hrDayAvg != null) add("hr")
    }

    private fun auto(h: DailyInputs, c: DailyInputs): Pair<DailyInputs, DayProvenance> {
        val from = mutableSetOf<String>()
        fun <T> cloudFirst(name: String, hv: T?, cv: T?): T? = if (cv != null) { from += name; cv } else hv
        fun bigger(name: String, hv: Double?, cv: Double?): Double? {
            val a = hv?.takeIf { it > 0 }; val b = cv?.takeIf { it > 0 }
            return when { b != null && (a == null || b >= a) -> { from += name; b }; a != null -> a; else -> hv ?: cv }
        }
        val (rhr, est) = when {
            c.restingHr != null && !c.restingHrEstimated -> { from += "rhr"; c.restingHr to false }
            h.restingHr != null && !h.restingHrEstimated -> h.restingHr to false
            c.restingHr != null -> { from += "rhr"; c.restingHr to true }
            h.restingHr != null -> h.restingHr to true
            else -> null to false
        }
        val hCov = h.strain?.coverageMin ?: 0.0
        val cCov = c.strain?.coverageMin ?: 0.0
        val hrCloud = (cCov > 0 && cCov >= hCov) || (hCov == 0.0 && cCov == 0.0 && c.hrDayAvg != null)
        val strain = if (hrCloud) { if (cCov > 0) from += "strain"; c.strain ?: h.strain } else h.strain ?: c.strain
        val hrSrc = if (hrCloud && c.hrDayAvg != null) c else if (h.hrDayAvg != null) h else c
        if (hrSrc === c && c.hrDayAvg != null) from += "hr"
        val sleep = pickSleep(h.sleep, c.sleep).also { if (it != null && it === c.sleep) from += "sleep" }
        val steps = bigger("steps", h.steps?.toDouble(), c.steps?.toDouble())?.toLong()
        val merged = DailyInputs(
            date = h.date,
            sleep = sleep,
            restingHr = rhr,
            restingHrEstimated = est,
            hrvRmssd = cloudFirst("hrv", h.hrvRmssd, c.hrvRmssd),
            respRate = cloudFirst("resp", h.respRate, c.respRate),
            spo2 = cloudFirst("spo2", h.spo2, c.spo2),
            steps = steps ?: h.steps ?: c.steps,
            activeKcal = h.activeKcal ?: c.activeKcal,
            totalKcal = bigger("kcal", h.totalKcal, c.totalKcal),
            exerciseMin = bigger("exercise", h.exerciseMin, c.exerciseMin),
            hrSamples = emptyList(),
            strain = strain,
            hrDayAvg = hrSrc.hrDayAvg,
            hrDayMin = hrSrc.hrDayMin,
            hrDayMax = hrSrc.hrDayMax,
        )
        return merged to DayProvenance(from)
    }

    /** Stages beat no stages; then longer asleep; ties → cloud. */
    internal fun pickSleep(h: com.deb.pulse.score.SleepNight?, c: com.deb.pulse.score.SleepNight?): com.deb.pulse.score.SleepNight? = when {
        h == null -> c
        c == null -> h
        h.hasStages != c.hasStages -> if (c.hasStages) c else h
        h.asleepMin > c.asleepMin + 1.0 -> h
        else -> c
    }
}
