package com.deb.pulse.score

import java.time.Instant
import java.time.LocalDate

/** Pure-Kotlin domain models. No Android imports so the score math is JVM unit-testable. */

/**
 * One heart-rate point. Since v0.2 these are usually 1-minute Health Connect aggregate buckets:
 * [time] = bucket start, [bpm] = bucket average, [max] = bucket maximum. Raw samples have max == bpm.
 */
data class HrSample(val time: Instant, val bpm: Double, val max: Double = bpm)

enum class Stage { AWAKE, LIGHT, DEEP, REM, ASLEEP_UNSPECIFIED, OUT_OF_BED }

data class StageSpan(val start: Instant, val end: Instant, val stage: Stage) {
    val minutes: Double get() = (end.toEpochMilli() - start.toEpochMilli()) / 60_000.0
}

data class SleepNight(
    val start: Instant,
    val end: Instant,
    val stages: List<StageSpan> = emptyList(),
) {
    val inBedMin: Double get() = (end.toEpochMilli() - start.toEpochMilli()) / 60_000.0
    val hasStages: Boolean get() = stages.any { it.stage == Stage.DEEP || it.stage == Stage.REM || it.stage == Stage.LIGHT }

    fun minutesIn(stage: Stage): Double = stages.filter { it.stage == stage }.sumOf { it.minutes }

    /** Time actually asleep. With stages: sum of sleep stages; without: whole session (estimate). */
    val asleepMin: Double
        get() = if (stages.isEmpty()) inBedMin else
            stages.filter { it.stage in setOf(Stage.LIGHT, Stage.DEEP, Stage.REM, Stage.ASLEEP_UNSPECIFIED) }.sumOf { it.minutes }
}

/**
 * v1.3.3: OTHER = other genders (onboarding "Other"). Sex-specific maths uses the mean of the male and female
 * constants for OTHER (TRIMP weighting [trimpK], VO2 norms, Mifflin-St Jeor offset); see ALGORITHMS.md.
 */
enum class Sex {
    MALE, FEMALE, OTHER;

    /** Banister TRIMP exponent weighting: 1.92 male, 1.67 female, OTHER the mean (1.795). */
    val trimpK: Double get() = when (this) { MALE -> 1.92; FEMALE -> 1.67; OTHER -> (1.92 + 1.67) / 2 }

    /** Lower-case word for summaries ("24 yrs · other"). */
    val word: String get() = when (this) { MALE -> "male"; FEMALE -> "female"; OTHER -> "other" }

    companion object {
        /** Stored value → Sex; unknown / missing → [fallback] (older installs only ever stored MALE / FEMALE). */
        fun parse(s: String?, fallback: Sex = MALE): Sex = entries.firstOrNull { it.name == s } ?: fallback
    }
}

data class UserProfile(
    val age: Int = 28,
    val sex: Sex = Sex.MALE,
    /** null = use the 7.5 h default. */
    val sleepNeedOverrideMin: Double? = null,
    /**
     * v1.3.3: display name from onboarding / Profile (greeting, avatar initials). null = not set here (installs before
     * 1.3.3, or a save that doesn't touch the name): show the account name (the Google name after sign-in) instead.
     */
    val name: String? = null,
    /** Date of birth (ISO LocalDate in DataStore). When set, age is computed dynamically from it. */
    val birthDate: LocalDate? = null,
) {
    /** The name the app shows: this profile's [name], else [fallback] (the account / Google name). */
    fun displayName(fallback: String): String = name?.trim()?.takeIf { it.isNotEmpty() } ?: fallback

    /** Tanaka et al. (2001): HRmax = 208 - 0.7 * age. */
    val maxHr: Double get() = 208.0 - 0.7 * age

    companion object {
        fun computeAge(birthDate: LocalDate, today: LocalDate = LocalDate.now()): Int =
            java.time.temporal.ChronoUnit.YEARS.between(birthDate, today).toInt().coerceIn(13, 100)
    }
}

/** Everything read from Health Connect for one wake-up day. */
data class DailyInputs(
    val date: LocalDate,
    val sleep: SleepNight? = null,
    val restingHr: Double? = null,
    val restingHrEstimated: Boolean = false,
    val hrvRmssd: Double? = null,
    val respRate: Double? = null,
    val spo2: Double? = null,
    val steps: Long? = null,
    val activeKcal: Double? = null,
    val totalKcal: Double? = null,
    val exerciseMin: Double? = null,
    val hrSamples: List<HrSample> = emptyList(),
    /** Strain already computed for this day (cached days keep only this, not their HR buckets). */
    val strain: StrainResult? = null,
    /** Daily heart-rate aggregates (Health Connect BPM_AVG/MIN/MAX); available even when raw HR isn't read. */
    val hrDayAvg: Double? = null,
    val hrDayMin: Double? = null,
    val hrDayMax: Double? = null,
)

enum class RecoveryStatus { OK, CALIBRATING, NO_DATA }

data class RecoveryResult(
    val score: Int?,
    val status: RecoveryStatus,
    val usedHrv: Boolean,
    val zHrv: Double?,
    val zRhr: Double?,
    val zSleep: Double?,
    val zResp: Double?,
    val baselineDays: Int,
    val hrvBaselineMean: Double?, // ms (geometric mean)
    val hrvBaselineLow: Double?,  // ms, mean - 1 sd in ln space
    val hrvBaselineHigh: Double?,
    val rhrBaselineMean: Double?,
)

data class StrainResult(
    val strain: Double?,      // 0..21
    val trimp: Double,        // Banister TRIMP
    val edwardsTrimp: Double, // Edwards zone TRIMP
    val zoneMinutes: List<Double>, // Z1..Z5 (50-60,60-70,70-80,80-90,90-100 % HRmax)
    val avgHr: Double?,
    val maxHr: Double?,
    val coverageMin: Double,  // minutes of HR covered
)

data class SleepResult(
    val score: Int?,
    val needMin: Double,
    val asleepMin: Double,
    val inBedMin: Double,
    val performance: Double?,   // 0..1
    val efficiency: Double?,    // 0..1
    val restorativeShare: Double?, // (deep+rem)/asleep
    val consistency: Double?,   // 0..1
    val debtMin: Double,
    val deepMin: Double,
    val remMin: Double,
    val lightMin: Double,
    val awakeMin: Double,
    val bedtime: Instant?,
    val wake: Instant?,
    val stagesAvailable: Boolean,
)

data class DailyScore(
    val date: LocalDate,
    val recovery: RecoveryResult,
    val strain: StrainResult,
    val sleep: SleepResult,
    val restingHr: Double?,
    val restingHrEstimated: Boolean,
    val hrvRmssd: Double?,
    val respRate: Double?,
    val spo2: Double?,
    val steps: Long?,
    val activeKcal: Double?,
    val exerciseMin: Double?,
    val totalKcal: Double? = null,
    val hrDayMax: Double? = null,
    val hrDayAvg: Double? = null,
)
