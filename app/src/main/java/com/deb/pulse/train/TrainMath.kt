package com.deb.pulse.train

import com.deb.pulse.log.UnitSystem
import com.deb.pulse.log.Units
import kotlin.math.round

/** Strength math. Warm-up sets never count toward volume or PRs (same as Hevy). Only completed sets count. */
object TrainMath {
    /** Epley estimated one-rep max: kg × (1 + reps / 30). One rep = the weight itself. Null for no load / reps. */
    fun e1rm(kg: Double?, reps: Int?): Double? {
        if (kg == null || reps == null || kg <= 0 || reps <= 0) return null
        return if (reps == 1) kg else kg * (1.0 + reps / 30.0)
    }

    /** Counts toward volume and records: completed and not a warm-up. */
    fun counts(s: LoggedSet) = s.done && s.kind != SetKind.WARMUP

    /** Load moved by one set (kg × reps). Assisted sets move no external load, so 0. */
    fun setVolume(s: LoggedSet, type: ExerciseType): Double = when (type) {
        ExerciseType.WEIGHT_REPS, ExerciseType.BODYWEIGHT_REPS -> ((s.kg ?: 0.0).coerceAtLeast(0.0)) * (s.reps ?: 0)
        else -> 0.0
    }

    fun exerciseVolume(e: WorkoutExercise, type: ExerciseType) = e.sets.filter(::counts).sumOf { setVolume(it, type) }

    fun workoutVolume(w: Workout, typeOf: (String) -> ExerciseType): Double =
        w.exercises.sumOf { exerciseVolume(it, typeOf(it.exerciseId)) }

    fun completedSets(w: Workout) = w.exercises.sumOf { e -> e.sets.count { it.done } }

    fun round1(v: Double) = round(v * 10) / 10.0

    /**
     * Previous-session values for an exercise ("PREVIOUS" column): the completed sets of the most recent finished
     * workout (started before [before]) that contains [exerciseId]. Matched to the current sets by position.
     */
    fun previousSets(history: List<Workout>, exerciseId: String, before: Long = Long.MAX_VALUE, excludeId: String? = null): List<LoggedSet> {
        val w = history.asSequence()
            .filter { !it.deleted && it.endedAt != null && it.id != excludeId && it.startedAt < before }
            .filter { wk -> wk.exercises.any { it.exerciseId == exerciseId && it.sets.any { s -> s.done } } }
            .maxByOrNull { it.startedAt } ?: return emptyList()
        return w.exercises.filter { it.exerciseId == exerciseId }.flatMap { e -> e.sets.filter { it.done } }
    }

    fun previousFor(prev: List<LoggedSet>, index: Int): LoggedSet? = prev.getOrNull(index)

    fun weightUnit(units: UnitSystem): String = if (units == UnitSystem.IMPERIAL) "lb" else "kg"

    fun displayMass(kg: Double, units: UnitSystem): Double = if (units == UnitSystem.IMPERIAL) round1(Units.kgToLb(kg)) else kg

    fun storageKg(displayValue: Double, units: UnitSystem): Double = if (units == UnitSystem.IMPERIAL) Units.lbToKg(displayValue) else displayValue

    fun displayVolume(volumeKg: Double, units: UnitSystem): Double = if (units == UnitSystem.IMPERIAL) Units.kgToLb(volumeKg) else volumeKg

    fun formatSet(s: LoggedSet?, type: ExerciseType, units: UnitSystem = UnitSystem.METRIC): String {
        if (s == null) return "—"
        val u = weightUnit(units)
        val w = s.kg?.let { kg(displayMass(it, units)) } ?: "0"
        return when (type) {
            ExerciseType.WEIGHT_REPS -> "$w $u × ${s.reps ?: 0}"
            ExerciseType.BODYWEIGHT_REPS -> if ((s.kg ?: 0.0) > 0) "+$w $u × ${s.reps ?: 0}" else (s.reps ?: 0).let { r -> if (r == 1) "1 rep" else "$r reps" }
            ExerciseType.ASSISTED -> "−$w $u × ${s.reps ?: 0}"
            ExerciseType.DURATION -> clock(s.sec ?: 0)
            ExerciseType.DISTANCE -> "${s.km ?: 0.0} km · ${clock(s.sec ?: 0)}"
        }
    }

    /** "1 set" / "3 sets": count + noun with an English -s plural. */
    fun plural(n: Int, one: String, many: String = one + "s"): String = "$n ${if (n == 1) one else many}"

    fun kg(v: Double?): String = when {
        v == null -> "0"
        v == Math.floor(v) -> v.toLong().toString()
        else -> "%.2f".format(v).trimEnd('0').trimEnd('.')
    }

    fun clock(sec: Int): String = if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60) else "%d:%02d".format(sec / 60, sec % 60)
}

enum class PrKind(val label: String) {
    HEAVIEST("Heaviest weight"), E1RM("Best 1RM"), SET_VOLUME("Best set volume"), SESSION_VOLUME("Best session volume"),
    REPS("Rep PR"), DURATION("Longest"), DISTANCE("Longest distance")
}

data class PrHit(val exerciseId: String, val kind: PrKind, val value: Double, val setIndex: Int?, val atKg: Double? = null)

/** Best values for one exercise up to some point in time. */
data class ExerciseRecords(
    val heaviest: Double? = null,
    val e1rm: Double? = null,
    val setVolume: Double? = null,
    val sessionVolume: Double? = null,
    /** kg → most reps ever done at (at least) that weight. */
    val repsAtKg: Map<Double, Int> = emptyMap(),
    val maxReps: Int? = null,
    val longestSec: Int? = null,
    val longestKm: Double? = null,
    val sessions: Int = 0,
)

object Records {
    private fun better(new: Double?, old: Double?) = new != null && (old == null || new > old + 1e-9)

    /** Folds one finished workout's sets for [exerciseId] into [r]. */
    fun fold(r: ExerciseRecords, w: Workout, exerciseId: String, type: ExerciseType): ExerciseRecords {
        val sets = w.exercises.filter { it.exerciseId == exerciseId }.flatMap { it.sets }.filter(TrainMath::counts)
        if (sets.isEmpty()) return r
        var x = r.copy(sessions = r.sessions + 1)
        val reps = x.repsAtKg.toMutableMap()
        var session = 0.0
        for (s in sets) {
            if (type == ExerciseType.WEIGHT_REPS || type == ExerciseType.BODYWEIGHT_REPS) {
                val kg = s.kg ?: 0.0
                if (kg > 0 && better(kg, x.heaviest)) x = x.copy(heaviest = kg)
                TrainMath.e1rm(s.kg, s.reps)?.let { if (better(it, x.e1rm)) x = x.copy(e1rm = it) }
                val v = TrainMath.setVolume(s, type)
                if (v > 0 && better(v, x.setVolume)) x = x.copy(setVolume = v)
                session += v
                if (s.reps != null && s.reps > 0) reps[kg] = maxOf(reps[kg] ?: 0, s.reps)
            }
            if (type == ExerciseType.ASSISTED && s.reps != null) reps[s.kg ?: 0.0] = maxOf(reps[s.kg ?: 0.0] ?: 0, s.reps)
            s.reps?.let { if (it > 0 && (x.maxReps == null || it > x.maxReps!!)) x = x.copy(maxReps = it) }
            s.sec?.let { if (it > 0 && (x.longestSec == null || it > x.longestSec!!)) x = x.copy(longestSec = it) }
            s.km?.let { if (better(it, x.longestKm)) x = x.copy(longestKm = it) }
        }
        if (session > 0 && better(session, x.sessionVolume)) x = x.copy(sessionVolume = session)
        return x.copy(repsAtKg = reps)
    }

    /** Records for an exercise over finished workouts that started before [before]. */
    fun records(history: List<Workout>, exerciseId: String, type: ExerciseType, before: Long = Long.MAX_VALUE, excludeId: String? = null): ExerciseRecords =
        history.filter { !it.deleted && it.endedAt != null && it.startedAt < before && it.id != excludeId }
            .sortedBy { it.startedAt }
            .fold(ExerciseRecords()) { r, w -> fold(r, w, exerciseId, type) }

    /** Most reps previously done at a weight ≥ kg (a rep PR means more reps at the same or a heavier weight). */
    private fun bestRepsAtOrAbove(r: ExerciseRecords, kg: Double): Int? = r.repsAtKg.filterKeys { it >= kg - 1e-9 }.values.maxOrNull()

    /**
     * PRs set by [w] compared with everything finished before it. An exercise needs at least one earlier session
     * before PRs are awarded (otherwise every first workout would be all PRs). One hit per kind per exercise.
     */
    fun detect(history: List<Workout>, w: Workout, typeOf: (String) -> ExerciseType): List<PrHit> =
        detectWith(w, typeOf) { exId -> records(history, exId, typeOf(exId), before = w.startedAt, excludeId = w.id) }

    /** PR hits per workout for a whole history in one chronological pass (History list badges). */
    fun prCounts(history: List<Workout>, typeOf: (String) -> ExerciseType): Map<String, Int> {
        val recs = HashMap<String, ExerciseRecords>()
        val out = HashMap<String, Int>()
        for (w in history.filter { !it.deleted && it.endedAt != null }.sortedBy { it.startedAt }) {
            out[w.id] = detectWith(w, typeOf) { recs[it] ?: ExerciseRecords() }.size
            for (id in w.exercises.map { it.exerciseId }.distinct()) recs[id] = fold(recs[id] ?: ExerciseRecords(), w, id, typeOf(id))
        }
        return out
    }

    fun detectWith(w: Workout, typeOf: (String) -> ExerciseType, priorOf: (String) -> ExerciseRecords): List<PrHit> {
        val hits = mutableListOf<PrHit>()
        for (exId in w.exercises.map { it.exerciseId }.distinct()) {
            val type = typeOf(exId)
            val prior = priorOf(exId)
            if (prior.sessions == 0) continue
            val sets = w.exercises.filter { it.exerciseId == exId }.flatMap { it.sets }
            fun best(kind: PrKind, value: (LoggedSet) -> Double?, old: Double?) {
                var bi = -1; var bv = 0.0
                sets.forEachIndexed { i, s -> if (TrainMath.counts(s)) value(s)?.let { if (it > bv + 1e-9) { bv = it; bi = i } } }
                if (bi >= 0 && better(bv, old)) hits += PrHit(exId, kind, bv, bi, sets[bi].kg)
            }
            when (type) {
                ExerciseType.WEIGHT_REPS, ExerciseType.BODYWEIGHT_REPS -> {
                    best(PrKind.HEAVIEST, { s -> s.kg?.takeIf { it > 0 } }, prior.heaviest)
                    best(PrKind.E1RM, { s -> TrainMath.e1rm(s.kg, s.reps) }, prior.e1rm)
                    best(PrKind.SET_VOLUME, { s -> TrainMath.setVolume(s, type).takeIf { it > 0 } }, prior.setVolume)
                    val session = sets.filter(TrainMath::counts).sumOf { TrainMath.setVolume(it, type) }
                    if (session > 0 && better(session, prior.sessionVolume)) hits += PrHit(exId, PrKind.SESSION_VOLUME, session, null)
                    // Rep PR: more reps than ever at this weight or heavier (only where that weight was done before).
                    var repHit: PrHit? = null
                    sets.forEachIndexed { i, s ->
                        if (!TrainMath.counts(s) || s.reps == null) return@forEachIndexed
                        val kg = s.kg ?: 0.0
                        val old = bestRepsAtOrAbove(prior, kg) ?: return@forEachIndexed
                        if (s.reps > old && (repHit == null || s.reps > repHit!!.value)) repHit = PrHit(exId, PrKind.REPS, s.reps.toDouble(), i, kg)
                    }
                    repHit?.let { hits += it }
                }
                ExerciseType.ASSISTED -> best(PrKind.REPS, { s -> s.reps?.toDouble() }, prior.maxReps?.toDouble())
                ExerciseType.DURATION -> best(PrKind.DURATION, { s -> s.sec?.toDouble() }, prior.longestSec?.toDouble())
                ExerciseType.DISTANCE -> best(PrKind.DISTANCE, { s -> s.km }, prior.longestKm)
            }
        }
        return hits
    }
}

/** One point per session for per-exercise charts. */
data class SessionPoint(val workoutId: String, val at: Long, val bestE1rm: Double?, val volume: Double, val maxKg: Double?, val bestSet: LoggedSet?)

object ExerciseHistory {
    fun points(history: List<Workout>, exerciseId: String, type: ExerciseType): List<SessionPoint> =
        history.filter { !it.deleted && it.endedAt != null }.sortedBy { it.startedAt }.mapNotNull { w ->
            val sets = w.exercises.filter { it.exerciseId == exerciseId }.flatMap { it.sets }.filter(TrainMath::counts)
            if (sets.isEmpty()) return@mapNotNull null
            val best = sets.maxByOrNull { TrainMath.e1rm(it.kg, it.reps) ?: (it.reps ?: it.sec ?: 0).toDouble() / 1000.0 }
            SessionPoint(
                w.id, w.startedAt,
                sets.mapNotNull { TrainMath.e1rm(it.kg, it.reps) }.maxOrNull(),
                sets.sumOf { TrainMath.setVolume(it, type) },
                sets.mapNotNull { it.kg }.filter { it > 0 }.maxOrNull(),
                best,
            )
        }
}

data class WorkoutSummary(
    val durationMs: Long,
    val volumeKg: Double,
    val sets: Int,
    val exercises: Int,
    val prs: List<PrHit>,
)

object Summary {
    fun of(w: Workout, history: List<Workout>, typeOf: (String) -> ExerciseType): WorkoutSummary = WorkoutSummary(
        durationMs = w.durationMs(),
        volumeKg = TrainMath.workoutVolume(w, typeOf),
        sets = TrainMath.completedSets(w),
        exercises = w.exercises.count { e -> e.sets.any { it.done } },
        prs = Records.detect(history, w, typeOf),
    )
}

/** Plate calculator: plates per side for a target on a bar (greedy, standard kg plates). */
object Plates {
    val DEFAULT = listOf(25.0, 20.0, 15.0, 10.0, 5.0, 2.5, 1.25)
    data class Result(val perSide: List<Double>, val achieved: Double, val remainder: Double)

    fun perSide(target: Double, bar: Double = 20.0, plates: List<Double> = DEFAULT): Result {
        var side = ((target - bar) / 2.0).coerceAtLeast(0.0)
        val out = mutableListOf<Double>()
        for (p in plates.sortedDescending()) while (side + 1e-9 >= p) { out += p; side -= p }
        val achieved = bar + out.sum() * 2
        return Result(out, achieved, TrainMath.round1(target - achieved))
    }
}
