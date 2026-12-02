package com.deb.pulse.train

import com.deb.pulse.score.DailyScore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * v0.7 Body scan math (pure, deterministic, documented in ALGORITHMS.md):
 * - per region daily load from Pulse workouts: Σ reps × kg over completed non-warm-up sets, primary muscles × 1.0,
 *   secondary × 0.5. Bodyweight sets use profile bodyweight (+ added kg), assisted sets bodyweight − assistance,
 *   timed sets count bodyweight × 0.5 × minutes, distance sets bodyweight × km.
 * - Health Connect / Google Health exercise sessions (runs, rides, rows…) mapped by type to regions with
 *   duration × heart-rate intensity weighting, marked lower confidence.
 * - acute (7-day EWMA) vs chronic (28-day EWMA) → load ratio → undertrained / balanced / high / overreached.
 * - brain (sleep), heart (RHR + HRV vs baseline), lungs (breathing + SpO2 vs baseline) from the daily scores.
 */
enum class Region(val label: String, val front: Boolean, val back: Boolean, val organ: Boolean = false) {
    HEAD("Brain", true, true, true), NECK("Neck", true, true), SHOULDERS("Shoulders", true, true), CHEST("Chest", true, false),
    UPPER_BACK("Upper back", false, true), BICEPS("Biceps", true, false), TRICEPS("Triceps", false, true), FOREARMS("Forearms", true, true),
    CORE("Core", true, false), LOWER_BACK("Lower back", false, true), GLUTES("Glutes", false, true), QUADS("Quads", true, false),
    HAMSTRINGS("Hamstrings", false, true), CALVES("Calves", true, true), HEART("Heart", true, false, true), LUNGS("Lungs", true, false, true);

    val muscle: Boolean get() = !organ
}

enum class LoadStatus(val label: String) {
    NONE("NO DATA"), UNDERTRAINED("UNDERTRAINED"), BALANCED("BALANCED"), HIGH("HIGH"), OVERREACHED("OVERREACHED"),
    /** v0.8.2 calibration (fewer than [BodyLoad.CALIBRATION_DAYS] data days): absolute load level, not a ratio. */
    LIGHT("LIGHT"), MODERATE("MODERATE"), HEAVY("HEAVY");
    val estimateLevel: Boolean get() = this == LIGHT || this == MODERATE || this == HEAVY
}

/**
 * v0.8.2: how many days of real data the body model has. Below [BodyLoad.CALIBRATION_DAYS] the scan is an estimate
 * (absolute load levels); from then on the acute / chronic ratio model is shown. [dataDays] = 0 means nothing at all.
 */
data class Calibration(val dataDays: Int) {
    val calibrated: Boolean get() = dataDays >= BodyLoad.CALIBRATION_DAYS
    val none: Boolean get() = dataDays == 0
    val day: Int get() = dataDays.coerceIn(1, BodyLoad.CALIBRATION_DAYS)
    /** "Estimate · calibrating, day 2 of 7", or null once calibrated / when there is no data. */
    val label: String? get() = if (calibrated || none) null else "Estimate · calibrating, day $day of ${BodyLoad.CALIBRATION_DAYS}"
}

/** One exercise session from Health Connect / the Google Health cloud. [avgHr] may be missing. */
data class ExternalSession(val title: String, val start: Instant, val end: Instant, val avgHr: Double? = null)

data class RegionLoad(
    val region: Region,
    val acute: Double,
    val chronic: Double,
    val ratio: Double?,
    val status: LoadStatus,
    /** 0..1 heat for the chosen window (7D: ratio based, 30D: share of the busiest region). */
    val heat: Float,
    val sessions30: Int,
    val daysSince: Int?,
    val daily30: List<Double>,
    val topExercises: List<Pair<String, Double>>,
    /** true when part of the load comes from watch-detected sessions or steps (lower confidence). */
    val estimated: Boolean,
    /** v0.8.2: true while the model is calibrating (status is a load level, [ratio] is null). */
    val calibrating: Boolean = false,
) {
    val recovering: Boolean get() = daysSince != null && daysSince <= 1
}

/** [estimated] = the baseline behind [status] has fewer than 7 days (v0.8.2). */
data class OrganState(val region: Region, val value: String, val status: String, val heat: Float, val detail: String, val estimated: Boolean = false)

/**
 * [anyTraining] = any region carries load (from any source); [workouts] = any Pulse workout counted;
 * [calibration] = data days behind the model (v0.8.2).
 */
data class BodyScan(
    val loads: Map<Region, RegionLoad>, val organs: Map<Region, OrganState>, val window: Int, val anyTraining: Boolean,
    val calibration: Calibration = Calibration(0), val workouts: Boolean = false,
)

/**
 * v0.8.2: real inputs only. Demo-mode leftovers in the day timelines (activities with source "demo" that the timeline
 * merge keeps for days without new heart-rate data) and a demo score cache are dropped unless Demo mode is on;
 * Pulse's own workouts written to Health Connect are skipped (they come from the workout log).
 */
object BodyInputs {
    fun isDemo(source: String) = source.equals("demo", ignoreCase = true)

    fun sessions(timelines: Collection<com.deb.pulse.score.DayTimeline>, demoMode: Boolean): List<ExternalSession> =
        timelines.flatMap { it.activities }
            .filter { !it.info.source.contains("pulse", true) && (demoMode || !isDemo(it.info.source)) }
            .map { ExternalSession(it.info.name, it.info.start, it.info.end, it.avgHr ?: it.info.avgHr) }

    fun scores(scores: List<DailyScore>, sourceApps: Set<String>, demoMode: Boolean): List<DailyScore> =
        if (!demoMode && sourceApps.any(::isDemo)) emptyList() else scores
}

object BodyLoad {
    const val ACUTE_DAYS = 7
    const val CHRONIC_DAYS = 28
    /** v0.8.2: days of real data before the acute / chronic model replaces the estimate. */
    const val CALIBRATION_DAYS = 7
    /** kg-equivalent per step (8,000 steps ≈ 400 kg on the legs, about a 25-minute easy walk session). */
    const val STEP_LOAD = 0.05
    /** Estimate bands: average kg-equivalent per tracked day. */
    const val LIGHT_BELOW = 300.0
    const val MODERATE_BELOW = 900.0
    const val HEAVY_REF = 1500.0
    private val onFoot = listOf(Region.QUADS to 1.0, Region.CALVES to 1.0, Region.HAMSTRINGS to 0.7, Region.GLUTES to 0.6)
    private fun isOnFoot(title: String) = Activities.match(title)?.onFoot ?: listOf("run", "jog", "walk", "hike", "treadmill", "stair", "elliptical").any { it in title.lowercase() }

    private val muscleMap: Map<String, List<Region>> = mapOf(
        "chest" to listOf(Region.CHEST), "shoulders" to listOf(Region.SHOULDERS), "traps" to listOf(Region.UPPER_BACK, Region.NECK),
        "neck" to listOf(Region.NECK), "lats" to listOf(Region.UPPER_BACK), "upper back" to listOf(Region.UPPER_BACK),
        "biceps" to listOf(Region.BICEPS), "triceps" to listOf(Region.TRICEPS), "forearms" to listOf(Region.FOREARMS),
        "abs" to listOf(Region.CORE), "obliques" to listOf(Region.CORE), "lower back" to listOf(Region.LOWER_BACK),
        "glutes" to listOf(Region.GLUTES), "quads" to listOf(Region.QUADS), "hamstrings" to listOf(Region.HAMSTRINGS),
        "calves" to listOf(Region.CALVES), "abductors" to listOf(Region.GLUTES), "adductors" to listOf(Region.QUADS),
        "full body" to listOf(Region.QUADS, Region.GLUTES, Region.UPPER_BACK, Region.SHOULDERS, Region.CORE),
        "cardio" to listOf(Region.QUADS, Region.CALVES, Region.HAMSTRINGS),
        // v1.0.1: a custom exercise with primary "Sports" (catalog sports use their own weighted regions)
        "sports" to listOf(Region.QUADS, Region.CALVES, Region.SHOULDERS, Region.CORE),
    )

    fun regionsFor(muscle: String): List<Region> = muscleMap[muscle.trim().lowercase()] ?: emptyList()

    /** kg-equivalent of one completed set. */
    fun setLoad(s: LoggedSet, type: ExerciseType, bodyweight: Double): Double {
        if (!TrainMath.counts(s)) return 0.0
        val reps = (s.reps ?: 0).toDouble()
        return when (type) {
            ExerciseType.WEIGHT_REPS -> reps * (s.kg ?: 0.0)
            ExerciseType.BODYWEIGHT_REPS -> reps * (bodyweight + (s.kg ?: 0.0))
            ExerciseType.ASSISTED -> reps * (bodyweight - (s.kg ?: 0.0)).coerceAtLeast(0.0)
            ExerciseType.DURATION -> bodyweight * 0.5 * (s.sec ?: 0) / 60.0
            ExerciseType.DISTANCE -> bodyweight * (s.km ?: 0.0)
        }
    }

    /**
     * v1.0.1: kg-equivalent of one completed set of a catalog sport / activity ([Activities]). Timed sets use the same
     * scale as a watch session: minutes × MET intensity × 40 (an hour of tennis ≈ 1,370 kg, spread over its regions);
     * a distance-only set (no time) falls back to bodyweight × km like other distance exercises.
     */
    fun activitySetLoad(s: LoggedSet, a: Activity, bodyweight: Double): Double {
        if (!TrainMath.counts(s)) return 0.0
        val min = (s.sec ?: 0) / 60.0
        return if (min > 0) min * a.intensity * 40.0 else bodyweight * (s.km ?: 0.0)
    }

    /** Watch session → regions + kg-equivalent load: minutes × intensity × 40 (a 40-min easy run ≈ 1,000 kg legs). */
    fun externalRegions(title: String): List<Pair<Region, Double>> {
        Activities.match(title)?.let { return it.regions } // v1.0.1 sports & activities (tennis, yoga, hiking…)
        val t = title.lowercase()
        return when {
            listOf("run", "jog", "walk", "hike", "treadmill", "stair", "elliptical").any { it in t } -> listOf(Region.QUADS to 1.0, Region.CALVES to 1.0, Region.HAMSTRINGS to 0.7, Region.GLUTES to 0.6)
            listOf("bike", "cycl", "spin", "ride").any { it in t } -> listOf(Region.QUADS to 1.0, Region.GLUTES to 0.6, Region.CALVES to 0.5, Region.HAMSTRINGS to 0.4)
            listOf("row").any { it in t } -> listOf(Region.UPPER_BACK to 1.0, Region.QUADS to 0.6, Region.BICEPS to 0.4, Region.LOWER_BACK to 0.4)
            listOf("swim").any { it in t } -> listOf(Region.SHOULDERS to 1.0, Region.UPPER_BACK to 0.8, Region.TRICEPS to 0.4, Region.CORE to 0.4)
            listOf("yoga", "pilates", "stretch").any { it in t } -> listOf(Region.CORE to 0.6, Region.HAMSTRINGS to 0.4, Region.SHOULDERS to 0.3)
            listOf("tennis", "badminton", "squash", "football", "soccer", "basketball", "cricket").any { it in t } -> listOf(Region.QUADS to 0.8, Region.CALVES to 0.8, Region.SHOULDERS to 0.5, Region.CORE to 0.4)
            else -> emptyList() // strength sessions come from Pulse's own log; unknown types aren't guessed
        }
    }

    fun externalLoad(s: ExternalSession, restHr: Double?, maxHr: Double): Double {
        val min = (s.end.epochSecond - s.start.epochSecond) / 60.0
        if (min <= 0) return 0.0
        val rest = restHr ?: 60.0
        // v1.3: a watch walk without HR keeps the pre-Walk default (0.45), so adding the Walk sport changed no body load
        val intensity = s.avgHr?.let { ((it - rest) / (maxHr - rest)).coerceIn(0.15, 1.0) }
            ?: Activities.match(s.title)?.takeIf { it.id != Activities.WALK }?.intensity ?: 0.45
        return min * intensity * 40.0
    }

    /**
     * v0.8.2 EWMA used by the scan: starts at [from] (the first day with data, not six weeks of assumed zeros) and is
     * bias-corrected (÷ (1 − (1 − λ)^k)), so a short history isn't read as a sudden spike. [partialLast]: the last
     * value is today, which isn't over yet; it can raise the average but never lower it.
     */
    fun ewmaFrom(daily: List<Double>, n: Int, from: Int, partialLast: Boolean = true): Double {
        if (from !in daily.indices) return 0.0
        val l = 2.0 / (n + 1)
        var v = 0.0; var c = 0.0; var k = 0
        for (i in from until daily.size) {
            var x = daily[i]
            if (partialLast && i == daily.size - 1 && k > 0) x = maxOf(x, c)
            v = l * x + (1 - l) * v; k++
            c = v / (1 - Math.pow(1 - l, k.toDouble()))
        }
        return c
    }

    /** EWMA over daily values (oldest first) with span n: λ = 2 / (n + 1). */
    fun ewma(daily: List<Double>, n: Int): Double {
        val l = 2.0 / (n + 1)
        var v = 0.0
        daily.forEach { v = l * it + (1 - l) * v }
        return v
    }

    fun status(acute: Double, chronic: Double): Pair<Double?, LoadStatus> {
        if (acute < 1e-6 && chronic < 1e-6) return null to LoadStatus.NONE
        if (chronic < 1e-6) return null to LoadStatus.HIGH // a brand-new load
        val r = acute / chronic
        return r to when {
            r < 0.8 -> LoadStatus.UNDERTRAINED
            r <= 1.3 -> LoadStatus.BALANCED
            r <= 1.5 -> LoadStatus.HIGH
            else -> LoadStatus.OVERREACHED
        }
    }

    /**
     * Daily load per region for the 42 days up to [today] (index 41 = today), plus per-region exercise volumes over
     * the last 30 days, sessions and the last day trained.
     */
    fun scan(
        workouts: List<Workout>, exerciseOf: (String) -> Exercise?, typeOf: (String) -> ExerciseType, nameOf: (String) -> String,
        bodyweight: Double?, today: LocalDate, zone: ZoneId, external: List<ExternalSession> = emptyList(),
        scores: List<DailyScore> = emptyList(), maxHr: Double = 190.0, window: Int = 7, useSteps: Boolean = true,
    ): BodyScan {
        val days = 42
        val start = today.minusDays(days - 1L)
        val bw = bodyweight ?: 70.0
        val daily = Region.entries.filter { it.muscle }.associateWith { DoubleArray(days) }
        val exVol = mutableMapOf<Region, MutableMap<String, Double>>()
        val sessionDays = mutableMapOf<Region, MutableSet<LocalDate>>()
        val estimated = mutableSetOf<Region>()
        val dataDay = BooleanArray(days)
        var anyWorkout = false
        // On-foot load per day and region: the larger of the steps estimate and the walk / run sessions (a walk's steps
        // are part of the day's steps, so the two are never added together). Other sessions add on top.
        val foot = onFoot.associate { it.first to DoubleArray(days) }
        val footLabel = Array(days) { mutableMapOf<Region, MutableMap<String, Double>>() }
        for (w in workouts) {
            if (w.deleted || w.endedAt == null) continue
            val d = Instant.ofEpochMilli(w.startedAt).atZone(zone).toLocalDate()
            val i = ChronoUnit.DAYS.between(start, d).toInt()
            if (i !in 0 until days) continue
            for (e in w.exercises) {
                val ex = exerciseOf(e.exerciseId) ?: continue
                val type = typeOf(e.exerciseId)
                val act = Activities.byId[e.exerciseId]
                val load = if (act != null) e.sets.sumOf { activitySetLoad(it, act, bw) } else e.sets.sumOf { setLoad(it, type, bw) }
                if (load <= 0) continue
                dataDay[i] = true; anyWorkout = true
                val parts = act?.regions ?: (regionsFor(ex.primary).map { it to 1.0 } + ex.secondary.flatMap { m -> regionsFor(m).map { it to 0.5 } })
                for ((r, k) in parts.groupBy({ it.first }, { it.second }).mapValues { it.value.max() }) {
                    // v1.3: a logged walk's steps are already in the day's steps → on-foot rule (max with steps, never added)
                    if (act?.id == Activities.WALK && r in foot) {
                        foot[r]!![i] += load * k
                        footLabel[i].getOrPut(r) { mutableMapOf() }.merge(nameOf(e.exerciseId), load * k, Double::plus)
                        continue
                    }
                    daily[r]!![i] += load * k
                    sessionDays.getOrPut(r) { mutableSetOf() } += d
                    if (i >= days - 30) exVol.getOrPut(r) { mutableMapOf() }.merge(nameOf(e.exerciseId), load * k, Double::plus)
                }
            }
        }
        val rest = scores.lastOrNull()?.restingHr
        for (s in external) {
            val d = s.start.atZone(zone).toLocalDate()
            val i = ChronoUnit.DAYS.between(start, d).toInt()
            if (i !in 0 until days) continue
            val load = externalLoad(s, rest, maxHr)
            val regs = externalRegions(s.title)
            if (regs.isEmpty() || load <= 0) continue
            dataDay[i] = true
            val label = s.title.replaceFirstChar { it.uppercase() } + " (watch)"
            for ((r, k) in regs) {
                if (isOnFoot(s.title) && r in foot) { foot[r]!![i] += load * k; footLabel[i].getOrPut(r) { mutableMapOf() }.merge(label, load * k, Double::plus); continue }
                daily[r]!![i] += load * k
                sessionDays.getOrPut(r) { mutableSetOf() } += d
                estimated += r
                if (i >= days - 30) exVol.getOrPut(r) { mutableMapOf() }.merge(label, load * k, Double::plus)
            }
        }
        val stepPart = onFoot.associate { it.first to DoubleArray(days) }
        val stepsByDay = if (useSteps) scores.mapNotNull { sc -> sc.steps?.takeIf { it > 0 }?.let { sc.date to it } }.toMap() else emptyMap()
        for (i in 0 until days) {
            val d = start.plusDays(i.toLong())
            val st = stepsByDay[d]
            if (st != null) dataDay[i] = true
            for ((r, k) in onFoot) {
                val fromSteps = (st ?: 0L) * STEP_LOAD * k
                val fromSessions = foot[r]!![i]
                val v = maxOf(fromSteps, fromSessions)
                if (v <= 0) continue
                daily[r]!![i] += v
                if (fromSteps > fromSessions) stepPart[r]!![i] = fromSteps
                estimated += r
                if (fromSessions >= fromSteps) sessionDays.getOrPut(r) { mutableSetOf() } += d
                if (i >= days - 30) {
                    val m = exVol.getOrPut(r) { mutableMapOf() }
                    if (fromSessions >= fromSteps) footLabel[i][r]?.forEach { (n, x) -> m.merge(n, x, Double::plus) }
                    else m.merge("Steps (watch)", fromSteps, Double::plus)
                }
            }
        }
        val first = dataDay.indexOfFirst { it }
        val calib = Calibration(dataDay.count { it })
        val vol30 = daily.mapValues { (_, a) -> a.takeLast(30).sum() }
        val maxVol30 = vol30.values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
        val loads = daily.mapValues { (r, a) ->
            // Today isn't over: its steps count as at least the recent daily average (last 7 days) until it ends;
            // workouts and sessions count as logged (a rest day still decays the average).
            val list = a.toMutableList()
            stepPart[r]?.let { sp ->
                val prev = (days - 8 until days - 1).filter { it >= maxOf(first, 0) }.map { sp[it] }
                if (prev.isNotEmpty()) list[days - 1] += (prev.average() - sp[days - 1]).coerceAtLeast(0.0)
            }
            val acute = if (first < 0) 0.0 else ewmaFrom(list, ACUTE_DAYS, first, partialLast = false)
            val chronic = if (first < 0) 0.0 else ewmaFrom(list, CHRONIC_DAYS, first, partialLast = false)
            val hasSignal = a.any { it > 0 }
            val calibrating = hasSignal && !calib.calibrated
            val (ratio, st) = when {
                !hasSignal -> null to LoadStatus.NONE
                calibrating -> null to level(a.drop(first).average())
                else -> status(acute, chronic)
            }
            val heat = when {
                st == LoadStatus.NONE -> 0f
                window > 7 -> (vol30[r]!! / maxVol30).toFloat().coerceIn(0.06f, 1f)
                calibrating -> (a.drop(first).average() / HEAVY_REF).toFloat().coerceIn(0.08f, 1f)
                else -> (((ratio ?: 1.6) - 0.3) / 1.4).toFloat().coerceIn(0.08f, 1f) * (if (a.takeLast(7).sum() > 0) 1f else 0.45f)
            }
            val last = sessionDays[r]?.maxOrNull()
            RegionLoad(r, acute, chronic, ratio, st, heat, sessionDays[r]?.count { !it.isBefore(today.minusDays(29)) } ?: 0,
                last?.let { ChronoUnit.DAYS.between(it, today).toInt() }, a.takeLast(30).toList(),
                exVol[r].orEmpty().entries.sortedByDescending { it.value }.take(4).map { it.key to it.value }, r in estimated, calibrating)
        }
        return BodyScan(loads, organs(scores), window, loads.values.any { it.status != LoadStatus.NONE }, calib, anyWorkout)
    }

    /** Calibration-phase level from the average kg-equivalent per tracked day. */
    fun level(avgPerDay: Double): LoadStatus = when {
        avgPerDay < LIGHT_BELOW -> LoadStatus.LIGHT
        avgPerDay < MODERATE_BELOW -> LoadStatus.MODERATE
        else -> LoadStatus.HEAVY
    }

    // ------------------------------------------------------------------------------------------ organs

    /** Days of history behind a baseline (prior days only). */
    private fun baseDays(all: List<DailyScore>, f: (DailyScore) -> Double?): Int = all.dropLast(1).takeLast(30).count { f(it) != null }

    private fun baseline(all: List<DailyScore>, f: (DailyScore) -> Double?): Pair<Double, Double>? {
        val v = all.dropLast(1).takeLast(30).mapNotNull(f)
        if (v.size < 3) return null
        val m = v.average()
        return m to sqrt(v.sumOf { (it - m) * (it - m) } / (v.size - 1)).coerceAtLeast(abs(m) * 0.02)
    }

    fun organs(scores: List<DailyScore>): Map<Region, OrganState> {
        val d = scores.lastOrNull() ?: return emptyMap()
        val out = mutableMapOf<Region, OrganState>()
        // Brain: 7-day sleep debt, consistency, deep + REM share.
        if (d.sleep.inBedMin > 0) {
            val debtH = d.sleep.debtMin / 60
            val cons = d.sleep.consistency
            val rest = d.sleep.restorativeShare
            var pts = 0
            if (debtH < 1) pts += 2 else if (debtH < 2.5) pts += 1
            if (cons == null || cons >= 0.7) pts += 1
            if (rest == null || rest >= 0.35) pts += 1
            val level = when { pts >= 4 -> "HIGH"; pts >= 2 -> "OK"; else -> "LOW" }
            val nights = scores.takeLast(7).count { it.sleep.inBedMin > 0 }
            out[Region.HEAD] = OrganState(Region.HEAD, "DEBT ${"%.1f".format(debtH)} H", "RECOVERY $level", when (level) { "HIGH" -> 0.15f; "OK" -> 0.45f; else -> 0.85f },
                "Sleep debt ${"%.1f".format(debtH)} h over ${if (nights >= 7) "7 nights" else "$nights of 7 nights (estimate)"}, consistency ${cons?.let { "${(it * 100).toInt()} %" } ?: "—"}, deep + REM ${rest?.let { "${(it * 100).toInt()} %" } ?: "—"}.",
                estimated = nights < 7)
        }
        // Heart: resting HR and HRV vs baseline.
        val rb = baseline(scores) { it.restingHr }; val hb = baseline(scores) { it.hrvRmssd }
        if (d.restingHr != null || d.hrvRmssd != null) {
            val zr = if (d.restingHr != null && rb != null) (d.restingHr - rb.first) / rb.second else 0.0
            val zh = if (d.hrvRmssd != null && hb != null) (d.hrvRmssd - hb.first) / hb.second else 0.0
            val strain = (zr - zh) / 2 // + = more stressed
            // v0.8.2: no baseline yet (under 3 prior days) = no comparison, so no invented "typical".
            val learning = (d.restingHr == null || rb == null) && (d.hrvRmssd == null || hb == null)
            val days = maxOf(if (d.restingHr != null) baseDays(scores) { it.restingHr } else 0, if (d.hrvRmssd != null) baseDays(scores) { it.hrvRmssd } else 0)
            val st = when { learning -> "LEARNING"; strain > 1.0 -> "STRAINED"; strain > 0.4 -> "ELEVATED"; strain < -0.4 -> "RELAXED"; else -> "TYPICAL" }
            out[Region.HEART] = OrganState(Region.HEART, listOfNotNull(d.restingHr?.let { "RHR ${it.toInt()}" }, d.hrvRmssd?.let { "HRV ${it.toInt()}" }).joinToString(" · "), st,
                if (learning) 0.3f else ((strain + 1.5) / 3).toFloat().coerceIn(0.05f, 1f), estimated = days < 7, detail =
                "Resting HR ${d.restingHr?.toInt() ?: "—"} bpm (usual ${rb?.first?.toInt() ?: "—"}), HRV ${d.hrvRmssd?.toInt() ?: "—"} ms (usual ${hb?.first?.toInt() ?: "—"})." +
                    if (days < 7) " Baseline from $days day${if (days == 1) "" else "s"} so far (needs 7)." else "")
        }
        // Lungs: breathing rate and SpO2 vs baseline.
        val pb = baseline(scores) { it.respRate }
        if (d.respRate != null || d.spo2 != null) {
            val dev = if (d.respRate != null && pb != null) abs(d.respRate - pb.first) else 0.0
            val low = (d.spo2 ?: 99.0) < 93
            val learning = !low && (d.respRate == null || pb == null)
            val days = if (d.respRate != null) baseDays(scores) { it.respRate } else 0
            val st = when { low -> "CHECK SPO2"; learning -> "LEARNING"; dev >= 1.0 -> "SHIFTED"; else -> "STEADY" }
            out[Region.LUNGS] = OrganState(Region.LUNGS, listOfNotNull(d.respRate?.let { "${"%.1f".format(it)} RPM" }, d.spo2?.let { "SPO2 ${"%.0f".format(it)}%" }).joinToString(" · "), st,
                (if (low) 0.95 else if (learning) 0.3 else (dev / 2).coerceIn(0.05, 0.9)).toFloat(), estimated = !low && days < 7, detail =
                "Breathing ${d.respRate?.let { "%.1f".format(it) } ?: "—"} breaths/min (usual ${pb?.first?.let { "%.1f".format(it) } ?: "—"}), SpO2 ${d.spo2?.let { "%.1f".format(it) } ?: "—"} %.")
        }
        return out
    }

    /** Rule-based coach line for a region's sheet. */
    fun coachLine(l: RegionLoad): String = when {
        l.status == LoadStatus.NONE -> "No data for ${l.region.label.lowercase()} yet. Log a workout that trains it and it shows up here."
        l.status.estimateLevel -> "${l.region.label}: ${l.status.label.lowercase()} load so far (estimated from ${if (l.topExercises.any { it.first.endsWith("(watch)") }) "your watch" else "your log"}). After 7 days of data Pulse compares it with your usual load."
        l.status == LoadStatus.OVERREACHED -> "${l.region.label} load is ${((l.ratio ?: 2.0) * 100).toInt()} % of your 4-week norm. Give it 48 h or keep today's sets light."
        l.status == LoadStatus.HIGH -> "${l.region.label} is working harder than usual. Fine for a block, but plan a lighter week soon."
        l.status == LoadStatus.UNDERTRAINED -> "${l.region.label} has dropped below your usual load${l.daysSince?.let { " (last trained $it days ago)" } ?: ""}. A session this week keeps it from detraining."
        l.recovering -> "${l.region.label} was trained ${if (l.daysSince == 0) "today" else "yesterday"}: let it recover before loading it hard again."
        else -> "${l.region.label} load is balanced with your last four weeks. Keep the rhythm."
    }

    /** HUD callout text, e.g. "QUADS · LOAD 142% · 10 SESSIONS/30D · RECOVERING". */
    fun callout(l: RegionLoad): String = buildString {
        append(l.region.label.uppercase())
        if (l.calibrating) append(" · EST.") else l.ratio?.let { append(" · LOAD ${(it * 100).toInt()}%") }
        append(" · ${l.sessions30} SESSION${if (l.sessions30 == 1) "" else "S"}/30D")
        append(" · ").append(statusLabel(l))
    }

    /** Overreached / high outrank "recovering" (the more useful warning); otherwise trained ≤ 1 day ago = recovering. */
    fun statusLabel(l: RegionLoad): String = when {
        l.status == LoadStatus.OVERREACHED || l.status == LoadStatus.HIGH -> l.status.label
        l.recovering -> "RECOVERING"
        else -> l.status.label
    }

    @Suppress("unused") private fun unusedExp() = exp(0.0)
}
