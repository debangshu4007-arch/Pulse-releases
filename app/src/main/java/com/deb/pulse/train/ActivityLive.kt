package com.deb.pulse.train

import com.deb.pulse.score.Sex
import com.deb.pulse.score.StrainCalculator
import com.deb.pulse.score.UserProfile
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * v1.3.2 (Deb 1 Nov, #7): what the Log activity timer shows while it runs. Device-neutral and honest:
 *  - calories = MET × bodyweight × hours (Compendium of Physical Activities, gross kcal). Always an estimate; when
 *    no bodyweight is set it assumes [DEFAULT_KG] and says so.
 *  - strain = measured from heart rate (Health Connect) when there are ≥ 5 min of it, else an estimate: the activity's
 *    MET intensity stands in for the heart-rate reserve in the same Banister TRIMP → 0–21 mapping daily strain uses.
 *  - heart rate = the newest Health Connect sample (watches sync in batches, so it can lag) with its zone by % of
 *    max HR (Tanaka 208 − 0.7·age), the same 50/60/70/80/90 % bands as the Strain page.
 * Pure: unit-tested in ActivityLiveTest.
 */
object ActivityLive {
    const val DEFAULT_KG = 70.0
    /** A latest sample older than this is "not live": shown as "latest", with its age. */
    const val LIVE_MS = 5 * 60_000L

    /** METs for the library's pre-v1.0.1 cardio (Compendium, approximate). */
    private val legacyMet = mapOf(
        "running" to 9.8, "treadmill_run_machine" to 9.0, "treadmill_walk_machine" to 3.5, "incline_walk_machine" to 5.3,
        "cycling" to 7.5, "stationary_bike_machine" to 6.8, "rowing_machine_machine" to 7.0, "elliptical_machine" to 5.0,
        "stair_climber_machine" to 9.0, "swimming" to 7.0, "jump_rope" to 11.0,
    )

    /** MET for a library exercise: the activity catalog, then legacy cardio, then a moderate default by type. */
    fun metFor(exerciseId: String, type: ExerciseType): Double =
        Activities.byId[exerciseId]?.met ?: legacyMet[exerciseId] ?: if (type == ExerciseType.DISTANCE) 7.0 else 5.0

    fun kcal(met: Double, kg: Double?, ms: Long): Double = met * (kg?.takeIf { it in 25.0..350.0 } ?: DEFAULT_KG) * (ms.coerceAtLeast(0) / 3_600_000.0)

    /** 0 = below zone 1 (under 50 % of max), else 1..5. */
    fun zone(bpm: Double, maxHr: Double): Int {
        val p = bpm / maxHr
        return when { p >= 0.9 -> 5; p >= 0.8 -> 4; p >= 0.7 -> 3; p >= 0.6 -> 2; p >= 0.5 -> 1; else -> 0 }
    }

    fun zoneLabel(z: Int) = when (z) { 0 -> "Easy · under zone 1"; 1 -> "Zone 1 · warm-up"; 2 -> "Zone 2 · easy"; 3 -> "Zone 3 · aerobic"; 4 -> "Zone 4 · hard"; else -> "Zone 5 · max" }

    /** Strain estimate with no heart rate: MET intensity as the heart-rate reserve fraction, Banister TRIMP. */
    fun strainFromMet(met: Double, ms: Long, profile: UserProfile): Double {
        val hrr = ((met - 1.0) / 11.0).coerceIn(0.1, 1.0)
        val k = profile.sex.trimpK
        val min = ms.coerceAtLeast(0) / 60_000.0
        return TrainMath.round1(StrainCalculator.trimpToStrain(min * hrr * 0.64 * exp(k * hrr)))
    }

    data class Hr(val bpm: Int, val zone: Int, val live: Boolean, val ageMin: Int)

    data class View(
        val kcal: Int, val kcalAssumedKg: Boolean,
        val strain: Double, val strainMeasured: Boolean,
        val hr: Hr?, val avgHr: Int?, val maxHr: Int?,
    )

    /**
     * Everything the running card shows. [measuredStrain] / [avg] / [max] / [lastBpm] / [lastAt] come from the Health
     * Connect read (null when there is none yet).
     */
    fun view(
        met: Double, kg: Double?, profile: UserProfile, startedAt: Long, now: Long,
        measuredStrain: Double? = null, avg: Double? = null, max: Double? = null, lastBpm: Double? = null, lastAt: Long? = null,
    ): View {
        val ms = (now - startedAt).coerceAtLeast(0)
        val hr = if (lastBpm != null && lastAt != null && lastAt >= startedAt) {
            val age = (now - lastAt).coerceAtLeast(0)
            Hr(lastBpm.roundToInt(), zone(lastBpm, profile.maxHr), age <= LIVE_MS, (age / 60_000).toInt())
        } else null
        return View(
            kcal(met, kg, ms).roundToInt(), kg?.takeIf { it in 25.0..350.0 } == null,
            measuredStrain ?: strainFromMet(met, ms, profile), measuredStrain != null,
            hr, avg?.roundToInt(), max?.roundToInt(),
        )
    }

    /** The small print under the card: which numbers are estimates and from what. */
    fun footnote(activity: String, met: Double, kg: Double?, v: View): String {
        val w = kg?.takeIf { it in 25.0..350.0 }
        val kcal = "Calories are an estimate from $activity's effort (MET ${TrainMath.kg(met)}) and " +
            (if (w != null) "your ${TrainMath.kg(TrainMath.round1(w))} kg bodyweight." else "a 70 kg bodyweight (set yours in Profile).")
        val strain = if (v.strainMeasured) " Strain is from your heart rate." else " Strain is estimated from the activity until heart rate arrives."
        return kcal + strain
    }

    /** Empty state when Health Connect has no heart rate for this session (any watch / band, or none). */
    const val NO_HR = "No heart rate yet. If you wear a watch or band, Pulse reads it through Health Connect; many sync in batches, so it can appear later or after you save."

    /** Before the timer starts / for "Enter duration": a per-session preview. */
    fun preview(met: Double, kg: Double?, ms: Long, profile: UserProfile): String =
        "About ${kcal(met, kg, ms).roundToInt()} kcal and strain ${"%.1f".format(strainFromMet(met, ms, profile))} for ${ms / 60_000} min (estimate)."
}
