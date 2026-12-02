package com.deb.pulse.train

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/**
 * v1.2 (roadmap/v1.2/hevy.md): pinned notes and injuries.
 *
 * Three note scopes, one per exercise card:
 *  - exercise note ([ExercisePref.note]): pinned under the exercise everywhere it appears ("bench on 4, pulley 12");
 *  - routine note ([RoutineExercise.note]): per slot, shown only when that routine's workout or editor shows it;
 *  - this workout ([WorkoutExercise.note]): the session's own note; last session's shows as a faint placeholder.
 * Exercise prefs and injuries are synced documents ([DocKind.EXPREF], [DocKind.INJURY]) so they ride the same Room
 * store, JSON backup file, Drive backup and cloud sync as routines and workouts.
 */
data class ExercisePref(
    val exerciseId: String,
    val note: String = "",
    /** Keypad ± step for weight, kg. Null = [Keypad.DEFAULT_STEP]. */
    val step: Double? = null,
    val updatedAt: Long = 0,
    val deleted: Boolean = false,
)

enum class BodyArea(val label: String) {
    SHOULDER("Shoulder"), ELBOW("Elbow"), WRIST("Wrist"), LOWER_BACK("Lower back"), KNEE("Knee"), ANKLE("Ankle"), HIP("Hip"), NECK("Neck");

    /** Paired joints have a side; the lower back and neck don't. */
    val sided: Boolean get() = this != LOWER_BACK && this != NECK
}

enum class Side(val label: String) { LEFT("Left"), RIGHT("Right"), BOTH("Both") }

data class Injury(val area: BodyArea, val side: Side = Side.BOTH, val updatedAt: Long = 0, val deleted: Boolean = false) {
    /** "Left shoulder", "Both knees", "Lower back". */
    val label: String get() = when {
        !area.sided -> area.label
        side == Side.BOTH -> "Both " + area.label.lowercase() + "s"
        else -> side.label + " " + area.label.lowercase()
    }
}

object PinCodec {
    fun pref(p: ExercisePref): JSONObject = JSONObject().apply {
        put("ex", p.exerciseId); put("note", p.note); if (p.step != null) put("step", p.step)
    }

    fun pref(o: JSONObject, updatedAt: Long = 0, deleted: Boolean = false) = ExercisePref(
        o.getString("ex"), o.optString("note", ""), if (o.has("step") && !o.isNull("step")) o.getDouble("step") else null, updatedAt, deleted,
    )

    fun injury(i: Injury): JSONObject = JSONObject().apply { put("area", i.area.name); put("side", i.side.name) }

    /** Null for an area this version doesn't know (a newer backup). */
    fun injury(o: JSONObject, updatedAt: Long = 0, deleted: Boolean = false): Injury? {
        val area = BodyArea.entries.firstOrNull { it.name == o.optString("area") } ?: return null
        val side = Side.entries.firstOrNull { it.name == o.optString("side") } ?: Side.BOTH
        return Injury(area, side, updatedAt, deleted)
    }

    fun doc(p: ExercisePref) = Doc(DocKind.EXPREF, p.exerciseId, p.updatedAt, p.deleted, pref(p).toString())
    fun doc(i: Injury) = Doc(DocKind.INJURY, i.area.name, i.updatedAt, i.deleted, injury(i).toString())
}

/**
 * Process-wide pins (the repository fills it from Room and sets [sink]; screens read it). Writes update memory
 * first so the UI answers instantly, then go through [sink] to Room (and from there to backup / sync).
 */
object Pinboard {
    private val prefsMem = MutableStateFlow<Map<String, ExercisePref>>(emptyMap())
    private val injuriesMem = MutableStateFlow<List<Injury>>(emptyList())
    val prefs: StateFlow<Map<String, ExercisePref>> = prefsMem
    /** Active (not healed) injuries, in [BodyArea] order. */
    val injuries: StateFlow<List<Injury>> = injuriesMem

    @Volatile var sink: ((Doc) -> Unit)? = null

    fun load(prefs: List<ExercisePref>, injuries: List<Injury>) {
        prefsMem.value = prefs.filterNot { it.deleted }.associateBy { it.exerciseId }
        injuriesMem.value = injuries.filterNot { it.deleted }.sortedBy { it.area.ordinal }
    }

    fun loadPrefs(prefs: List<ExercisePref>) { prefsMem.value = prefs.filterNot { it.deleted }.associateBy { it.exerciseId } }
    fun loadInjuries(injuries: List<Injury>) { injuriesMem.value = injuries.filterNot { it.deleted }.sortedBy { it.area.ordinal } }

    fun note(exerciseId: String): String = prefsMem.value[exerciseId]?.note.orEmpty()
    fun step(exerciseId: String): Double = prefsMem.value[exerciseId]?.step ?: Keypad.DEFAULT_STEP

    fun setNote(exerciseId: String, text: String, now: Long) {
        val p = (prefsMem.value[exerciseId] ?: ExercisePref(exerciseId)).copy(note = Notes.clean(text), updatedAt = now, deleted = false)
        write(p)
    }

    fun setStep(exerciseId: String, step: Double, now: Long) {
        val p = (prefsMem.value[exerciseId] ?: ExercisePref(exerciseId)).copy(step = step.takeIf { it != Keypad.DEFAULT_STEP }, updatedAt = now, deleted = false)
        write(p)
    }

    private fun write(p: ExercisePref) {
        prefsMem.value = prefsMem.value + (p.exerciseId to p)
        sink?.invoke(PinCodec.doc(p))
    }

    fun setInjury(area: BodyArea, side: Side, now: Long) {
        val i = Injury(area, if (area.sided) side else Side.BOTH, now)
        injuriesMem.value = (injuriesMem.value.filterNot { it.area == area } + i).sortedBy { it.area.ordinal }
        sink?.invoke(PinCodec.doc(i))
    }

    /** Healed: the tag goes (a tombstone, so the removal syncs). Routines are never touched. */
    fun heal(area: BodyArea, now: Long) {
        val old = injuriesMem.value.firstOrNull { it.area == area } ?: return
        injuriesMem.value = injuriesMem.value.filterNot { it.area == area }
        sink?.invoke(PinCodec.doc(old.copy(updatedAt = now, deleted = true)))
    }

    /** Tests only. */
    fun reset() { prefsMem.value = emptyMap(); injuriesMem.value = emptyList(); sink = null }
}

/** Pure note rules (unit-tested). */
object Notes {
    const val MAX = 140

    /** One line, trimmed, at most [MAX] characters. */
    fun clean(s: String): String = s.replace('\n', ' ').replace(Regex("\\s+"), " ").trim().take(MAX)

    /** The routine's pinned note for a workout exercise: only when it still sits in the slot it came from (a
     *  "Just today" swap puts another exercise there, and the routine's note is about the original one). */
    fun routineNote(routine: Routine?, e: WorkoutExercise): String {
        val r = routine ?: return ""
        val slot = r.exercises.firstOrNull { e.slot != null && it.uid == e.slot } ?: return ""
        return if (slot.exerciseId == e.exerciseId) slot.note.trim() else ""
    }

    /** Last session's workout note for [exerciseId] (newest finished workout before [before] that has one), or "". */
    fun lastWorkoutNote(history: List<Workout>, exerciseId: String, before: Long, excludeId: String? = null): String =
        history.asSequence()
            .filter { !it.deleted && it.endedAt != null && it.startedAt < before && it.id != excludeId }
            .sortedByDescending { it.startedAt }
            .mapNotNull { w -> w.exercises.firstOrNull { it.exerciseId == exerciseId } }
            .firstOrNull()?.note?.trim().orEmpty()

    /** Which scopes the note editor offers: the routine scope only for a workout started from a routine that still has
     *  this exercise's slot (or in the routine editor). */
    enum class Scope(val label: String) { EXERCISE("Exercise"), ROUTINE("Routine"), WORKOUT("This workout") }

    fun scopes(inWorkout: Boolean, hasRoutineSlot: Boolean): List<Scope> = buildList {
        add(Scope.EXERCISE)
        if (hasRoutineSlot) add(Scope.ROUTINE)
        if (inWorkout) add(Scope.WORKOUT)
    }

    fun help(scope: Scope, exerciseName: String, routineName: String?): String = when (scope) {
        Scope.EXERCISE -> "Pinned under $exerciseName in every workout and routine."
        Scope.ROUTINE -> "Pinned only in ${routineName ?: "this routine"}."
        Scope.WORKOUT -> "Just for this workout. It shows faintly next time."
    }
}
