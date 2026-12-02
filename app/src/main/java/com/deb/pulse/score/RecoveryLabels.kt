package com.deb.pulse.score

/**
 * v1.0.1: the Recovery calibration / baseline wording, one place for Today's hero, the Recovery page and tests.
 *
 * While [RecoveryStatus.CALIBRATING], [RecoveryResult.baselineDays] is how many earlier nights Pulse has (0–3); today's
 * night is the next one, so the label counts it: 0 earlier nights → "day 1 of 4", 3 → "day 4 of 4" (scored tomorrow).
 * Once scored, "Baseline: N days" says how many nights the score is compared against (capped at the 30-day window).
 */
object RecoveryLabels {
    const val TARGET = RecoveryCalculator.MIN_BASELINE_DAYS
    const val MAX_BASELINE = RecoveryCalculator.BASELINE_WINDOW

    fun calibratingDay(baselineDays: Int): Int = (baselineDays + 1).coerceIn(1, TARGET)

    /** "Calibrating · day 2 of 4". */
    fun calibrating(baselineDays: Int): String = "Calibrating · day ${calibratingDay(baselineDays)} of $TARGET"

    /** "Baseline: 12 days" (1 → "1 day", capped at 30). */
    fun baseline(baselineDays: Int): String {
        val n = baselineDays.coerceIn(0, MAX_BASELINE)
        return "Baseline: $n ${if (n == 1) "day" else "days"}"
    }

    /** The line under the Recovery page meter: calibrating label, the baseline line once scored, else null. */
    fun detailLine(r: RecoveryResult?): String? = when {
        r == null -> null
        r.status == RecoveryStatus.CALIBRATING -> calibrating(r.baselineDays)
        r.status == RecoveryStatus.OK && r.score != null -> baseline(r.baselineDays)
        else -> null
    }
}
