package com.deb.pulse.v101

import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.RecoveryResult
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.score.SleepResult
import com.deb.pulse.score.StrainResult
import java.time.LocalDate

/** v1.0.1 test days: only the fields the 1.0.1 features read. */
internal object V101Fixtures {
    fun rec(score: Int?, status: RecoveryStatus = if (score != null) RecoveryStatus.OK else RecoveryStatus.NO_DATA, baselineDays: Int = 10) =
        RecoveryResult(score, status, true, null, null, null, null, baselineDays, null, null, null, null)

    fun day(date: LocalDate, r: RecoveryResult = rec(60), hrv: Double? = 50.0, rhr: Double? = 55.0, resp: Double? = 14.0, steps: Long? = 6000, inBed: Double = 420.0) = DailyScore(
        date, r, StrainResult(8.0, 50.0, 40.0, listOf(0.0, 0.0, 0.0, 0.0, 0.0), null, null, 600.0),
        SleepResult(if (inBed > 0) 80 else null, 480.0, inBed * 0.9, inBed, if (inBed > 0) 0.8 else null, null, null, null, 0.0, 0.0, 0.0, 0.0, 0.0, null, null, false),
        rhr, false, hrv, resp, null, steps, null, null,
    )
}
