package com.deb.pulse.train

/**
 * Pure-Kotlin training model (no Android). Everything that syncs carries [updatedAt] (epoch ms) and a [deleted]
 * tombstone so last-write-wins merging works across devices. Weights are always kg.
 */
enum class ExerciseType(val label: String) {
    WEIGHT_REPS("Weight × reps"),
    BODYWEIGHT_REPS("Bodyweight reps"),
    ASSISTED("Assisted bodyweight"),
    DURATION("Duration"),
    DISTANCE("Distance & time");

    val usesKg get() = this == WEIGHT_REPS || this == BODYWEIGHT_REPS || this == ASSISTED
    val usesReps get() = this == WEIGHT_REPS || this == BODYWEIGHT_REPS || this == ASSISTED
    val usesTime get() = this == DURATION || this == DISTANCE
    val usesKm get() = this == DISTANCE
}

enum class SetKind(val short: String) { WARMUP("W"), NORMAL(""), DROP("D"), FAILURE("F") }

data class Exercise(
    val id: String,
    val name: String,
    val primary: String,
    val secondary: List<String> = emptyList(),
    val equipment: String,
    val type: ExerciseType,
    val custom: Boolean = false,
    val updatedAt: Long = 0,
    val deleted: Boolean = false,
)

/** A planned set in a routine. Null targets = not specified. */
data class PlannedSet(
    val kind: SetKind = SetKind.NORMAL,
    val kg: Double? = null,
    val reps: Int? = null,
    val sec: Int? = null,
    val km: Double? = null,
)

data class RoutineExercise(
    /** Stable id of this slot (an exercise can appear twice in one routine). */
    val uid: String,
    val exerciseId: String,
    val sets: List<PlannedSet> = listOf(PlannedSet()),
    val restSec: Int = 90,
    /** Exercises sharing a non-null supersetId are performed back to back. */
    val supersetId: String? = null,
    val note: String = "",
)

data class Folder(val id: String, val name: String, val order: Int = 0, val updatedAt: Long = 0, val deleted: Boolean = false)

data class Routine(
    val id: String,
    val name: String,
    val folderId: String? = null,
    val exercises: List<RoutineExercise> = emptyList(),
    val notes: String = "",
    val order: Int = 0,
    val updatedAt: Long = 0,
    val deleted: Boolean = false,
)

data class LoggedSet(
    val kind: SetKind = SetKind.NORMAL,
    val kg: Double? = null,
    val reps: Int? = null,
    val sec: Int? = null,
    val km: Double? = null,
    val rpe: Double? = null,
    val done: Boolean = false,
    val doneAt: Long? = null,
    /** v1.0: the user typed / picked a value for this set in this workout (prefilled targets don't count). An
     *  unticked set that was entered and has reps (or time / distance) is saved on Finish. */
    val entered: Boolean = false,
)

data class WorkoutExercise(
    val uid: String,
    val exerciseId: String,
    val sets: List<LoggedSet> = listOf(LoggedSet()),
    val restSec: Int = 90,
    val supersetId: String? = null,
    /** This workout's own note for the exercise ("this workout" in the note editor). v1.2: no longer a copy of the routine
     *  note, which is shown pinned from the routine instead. */
    val note: String = "",
    /** v1.2: uid of the routine slot ([RoutineExercise.uid]) this exercise came from, so the routine's pinned note shows
     *  and "Update routine" on a swap replaces the right slot. Null for exercises added during the workout. */
    val slot: String? = null,
)

data class Workout(
    val id: String,
    val name: String,
    val routineId: String? = null,
    val startedAt: Long,
    /** null while the workout is in progress. */
    val endedAt: Long? = null,
    val exercises: List<WorkoutExercise> = emptyList(),
    val notes: String = "",
    val bodyweightKg: Double? = null,
    /** Strain 0–21 from heart rate in the workout window (Health Connect), null until computed. */
    val strain: Double? = null,
    val avgHr: Double? = null,
    val maxHr: Double? = null,
    val hrCoverageMin: Double? = null,
    /** Health Connect ExerciseSessionRecord written. */
    val hcWritten: Boolean = false,
    val updatedAt: Long = 0,
    val deleted: Boolean = false,
) {
    val active get() = endedAt == null && !deleted
    fun durationMs(now: Long = System.currentTimeMillis()) = (endedAt ?: now) - startedAt
}

object Ids {
    fun new(prefix: String = ""): String = prefix + java.util.UUID.randomUUID().toString().replace("-", "").take(16)
}
