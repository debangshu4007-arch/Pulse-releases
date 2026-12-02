package com.deb.pulse.score

/**
 * v0.7: partial reads never publish worse scores.
 *
 * A refresh publishes several times (after each Health Connect call, then after the cloud sync). v0.6 showed every
 * intermediate result, so Recovery went 41 → 43 and strain 3.5 → 3.9 inside one refresh. [stabilize] merges a newly
 * computed list with the last published one (pure, per day and per field):
 * - an **intermediate** publish ([final] = false) only fills gaps: a field that already had a value keeps it until
 *   the refresh is complete;
 * - the **final** publish replaces a field only when its inputs are at least as complete as before: recovery needs as
 *   many drivers and baseline days, strain as much heart-rate coverage (it only grows within a day), sleep a night of
 *   at least the same quality (stages beat none). A field whose read failed this time (value → null) keeps the
 *   last good value.
 * Changing the source mode or the profile skips this (the caller passes the empty list as [prev]).
 */
object ScoreStability {
    fun recoveryInputs(r: RecoveryResult): Int = listOf(r.zHrv, r.zRhr, r.zSleep, r.zResp).count { it != null }

    fun stabilize(prev: List<DailyScore>, next: List<DailyScore>, final: Boolean): List<DailyScore> {
        if (prev.isEmpty()) return next
        val old = prev.associateBy { it.date }
        return next.map { n -> old[n.date]?.let { o -> day(o, n, final) } ?: n }
    }

    internal fun day(o: DailyScore, n: DailyScore, final: Boolean): DailyScore {
        val recovery = when {
            o.recovery.score == null -> n.recovery
            n.recovery.score == null -> o.recovery
            !final -> o.recovery
            recoveryInputs(n.recovery) < recoveryInputs(o.recovery) -> o.recovery
            n.recovery.baselineDays + 2 < o.recovery.baselineDays -> o.recovery // a half-read baseline
            else -> n.recovery
        }
        val keepStrain = o.strain.strain != null && (n.strain.strain == null || !final || n.strain.coverageMin + 1.0 < o.strain.coverageMin)
        val keepSleep = o.sleep.inBedMin > 0 && (n.sleep.inBedMin <= 0 || !final || (o.sleep.stagesAvailable && !n.sleep.stagesAvailable))
        fun <T> f(ov: T?, nv: T?): T? = when { ov == null -> nv; nv == null -> ov; !final -> ov; else -> nv }
        val steps = when { o.steps == null -> n.steps; n.steps == null -> o.steps; !final -> o.steps; else -> n.steps }
        return n.copy(
            recovery = recovery,
            strain = if (keepStrain) o.strain else n.strain,
            sleep = if (keepSleep) o.sleep else n.sleep,
            restingHr = f(o.restingHr, n.restingHr),
            restingHrEstimated = if (o.restingHr != null && (n.restingHr == null || !final)) o.restingHrEstimated else n.restingHrEstimated,
            hrvRmssd = f(o.hrvRmssd, n.hrvRmssd),
            respRate = f(o.respRate, n.respRate),
            spo2 = f(o.spo2, n.spo2),
            steps = steps,
            activeKcal = f(o.activeKcal, n.activeKcal),
            exerciseMin = f(o.exerciseMin, n.exerciseMin),
            totalKcal = f(o.totalKcal, n.totalKcal),
            hrDayMax = if (keepStrain) o.hrDayMax ?: n.hrDayMax else f(o.hrDayMax, n.hrDayMax),
            hrDayAvg = if (keepStrain) o.hrDayAvg ?: n.hrDayAvg else f(o.hrDayAvg, n.hrDayAvg),
        )
    }
}
