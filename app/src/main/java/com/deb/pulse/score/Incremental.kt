package com.deb.pulse.score

import java.time.LocalDate

/** Health Connect data kinds read per refresh. Pure Kotlin so the incremental logic is unit-testable. */
enum class Kind(val label: String) {
    SLEEP("sleep"), RHR("resting HR"), HRV("HRV"), RESP("breathing"), SPO2("SpO2"),
    EXERCISE("exercise"), AGG("steps & calories"), HR_DAILY("daily heart rate"), HR("heart rate"),
}

/** One cached wake-up day. [complete] = every kind was read successfully for it, so it never needs re-reading. */
data class CachedDay(val inputs: DailyInputs, val complete: Boolean)

object Incremental {
    /** Days at the end of the window that are always re-read (late Google Health syncs land here). */
    const val REREAD_DAYS = 3
    /** First phase size: enough history (6 prior days) for Recovery's 4-day minimum baseline. */
    const val FIRST_CHUNK = 7

    /**
     * Which days to read, split into phases. Phase 1 = the most recent [firstChunk] days that need reading
     * (published as soon as it lands); phase 2 = everything older that is missing or incomplete (backfill).
     */
    fun plan(
        today: LocalDate,
        windowDays: Int,
        cached: Map<LocalDate, CachedDay>,
        rereadDays: Int = REREAD_DAYS,
        firstChunk: Int = FIRST_CHUNK,
    ): List<List<LocalDate>> {
        val first = today.minusDays(windowDays.toLong() - 1)
        val rereadFrom = today.minusDays(rereadDays.toLong() - 1)
        val needed = (0 until windowDays).map { first.plusDays(it.toLong()) }
            .filter { d -> !d.isBefore(rereadFrom) || cached[d]?.complete != true }
        if (needed.isEmpty()) return emptyList()
        if (needed.size <= firstChunk) return listOf(needed)
        return listOf(needed.takeLast(firstChunk), needed.dropLast(firstChunk))
    }

    /**
     * Merges a fresh read into the cached day, field by field: a field is taken from [new] only when its kind
     * finished reading ([done], or [hrDone] for heart rate); otherwise the cached value survives. This lets a
     * timed-out or rate-limited read publish what it got without wiping good cached data.
     */
    fun mergeDay(old: DailyInputs?, new: DailyInputs, done: Set<Kind>, hrDone: Boolean): CachedDay {
        val o = old ?: DailyInputs(new.date)
        val rhrKnown = Kind.RHR in done && hrDone && Kind.SLEEP in done
        val (rhr, rhrEst) = when {
            new.restingHr != null && (Kind.RHR in done || hrDone) -> new.restingHr to new.restingHrEstimated
            rhrKnown -> null to false
            else -> o.restingHr to o.restingHrEstimated
        }
        val merged = DailyInputs(
            date = new.date,
            sleep = if (Kind.SLEEP in done) new.sleep else o.sleep,
            restingHr = rhr,
            restingHrEstimated = rhrEst,
            hrvRmssd = if (Kind.HRV in done) new.hrvRmssd else o.hrvRmssd,
            respRate = if (Kind.RESP in done) new.respRate else o.respRate,
            spo2 = if (Kind.SPO2 in done) new.spo2 else o.spo2,
            steps = if (Kind.AGG in done) new.steps else o.steps,
            activeKcal = if (Kind.AGG in done) new.activeKcal else o.activeKcal,
            totalKcal = if (Kind.AGG in done) new.totalKcal else o.totalKcal,
            exerciseMin = if (Kind.EXERCISE in done) new.exerciseMin else o.exerciseMin,
            hrSamples = if (hrDone) new.hrSamples else emptyList(),
            strain = if (hrDone) null else o.strain, // null = recompute from the fresh buckets
            hrDayAvg = if (Kind.HR_DAILY in done) new.hrDayAvg else o.hrDayAvg,
            hrDayMin = if (Kind.HR_DAILY in done) new.hrDayMin else o.hrDayMin,
            hrDayMax = if (Kind.HR_DAILY in done) new.hrDayMax else o.hrDayMax,
        )
        val complete = hrDone && Kind.entries.filter { it != Kind.HR }.all { it in done }
        return CachedDay(merged, complete)
    }
}
