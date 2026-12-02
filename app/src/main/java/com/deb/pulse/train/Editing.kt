package com.deb.pulse.train

/** Pure, immutable routine edits (unit-tested). Every edit stamps [Routine.updatedAt] with [now]. */
object RoutineEditor {
    private fun <T> List<T>.moved(from: Int, to: Int): List<T> {
        if (from !in indices || to !in indices || from == to) return this
        val m = toMutableList(); val x = m.removeAt(from); m.add(to, x); return m
    }

    fun new(name: String, folderId: String?, now: Long) = Routine(Ids.new("r_"), name.ifBlank { "New routine" }, folderId, updatedAt = now)

    fun rename(r: Routine, name: String, now: Long) = r.copy(name = name, updatedAt = now)
    fun setFolder(r: Routine, folderId: String?, now: Long) = r.copy(folderId = folderId, updatedAt = now)
    fun setNotes(r: Routine, notes: String, now: Long) = r.copy(notes = notes, updatedAt = now)

    fun addExercise(r: Routine, exerciseId: String, now: Long, sets: Int = 3, restSec: Int = 90): Routine =
        r.copy(exercises = r.exercises + RoutineExercise(Ids.new("x_"), exerciseId, List(sets) { PlannedSet() }, restSec), updatedAt = now)

    /** Removing an exercise dissolves a superset that would be left with a single member. */
    fun removeExercise(r: Routine, uid: String, now: Long): Routine =
        r.copy(exercises = cleanSupersets(r.exercises.filterNot { it.uid == uid }), updatedAt = now)

    fun move(r: Routine, from: Int, to: Int, now: Long) = r.copy(exercises = r.exercises.moved(from, to), updatedAt = now)

    fun replaceExercise(r: Routine, uid: String, exerciseId: String, now: Long) = edit(r, uid, now) { it.copy(exerciseId = exerciseId) }

    fun setRest(r: Routine, uid: String, sec: Int, now: Long) = edit(r, uid, now) { it.copy(restSec = sec.coerceIn(0, 900)) }
    fun setNote(r: Routine, uid: String, note: String, now: Long) = edit(r, uid, now) { it.copy(note = note) }

    fun addSet(r: Routine, uid: String, now: Long) = edit(r, uid, now) { e -> e.copy(sets = e.sets + (e.sets.lastOrNull()?.copy(kind = SetKind.NORMAL) ?: PlannedSet())) }
    fun removeSet(r: Routine, uid: String, index: Int, now: Long) = edit(r, uid, now) { e -> e.copy(sets = e.sets.filterIndexed { i, _ -> i != index }) }
    fun updateSet(r: Routine, uid: String, index: Int, now: Long, f: (PlannedSet) -> PlannedSet) =
        edit(r, uid, now) { e -> e.copy(sets = e.sets.mapIndexed { i, s -> if (i == index) f(s) else s }) }

    fun cycleKind(k: SetKind): SetKind = SetKind.entries[(k.ordinal + 1) % SetKind.entries.size]

    /** Links exercise at [index] with the next one (joining its superset if either already has one). */
    fun linkWithNext(r: Routine, index: Int, now: Long): Routine {
        val ex = r.exercises
        if (index !in 0 until ex.lastIndex) return r
        val id = ex[index].supersetId ?: ex[index + 1].supersetId ?: Ids.new("s_")
        val old = setOfNotNull(ex[index].supersetId, ex[index + 1].supersetId)
        return r.copy(exercises = ex.mapIndexed { i, e ->
            if (i == index || i == index + 1 || (e.supersetId != null && e.supersetId in old)) e.copy(supersetId = id) else e
        }, updatedAt = now)
    }

    fun unlink(r: Routine, uid: String, now: Long) = r.copy(exercises = cleanSupersets(r.exercises.map { if (it.uid == uid) it.copy(supersetId = null) else it }), updatedAt = now)

    /** A superset id only survives on members that are adjacent to another member with the same id. */
    fun <T> cleanSupersetsGeneric(list: List<T>, id: (T) -> String?, clear: (T) -> T): List<T> = list.mapIndexed { i, e ->
        val s = id(e) ?: return@mapIndexed e
        val adj = (i > 0 && id(list[i - 1]) == s) || (i < list.lastIndex && id(list[i + 1]) == s)
        if (adj) e else clear(e)
    }

    fun cleanSupersets(list: List<RoutineExercise>) = cleanSupersetsGeneric(list, { it.supersetId }) { it.copy(supersetId = null) }

    private fun edit(r: Routine, uid: String, now: Long, f: (RoutineExercise) -> RoutineExercise) =
        r.copy(exercises = r.exercises.map { if (it.uid == uid) f(it) else it }, updatedAt = now)

    /** Saves a finished workout's structure as a new routine ("Save as routine"). v1.2: the workout's own notes are
     *  about that session, so they are not turned into pinned routine notes. */
    fun fromWorkout(w: Workout, now: Long) = Routine(
        Ids.new("r_"), w.name, null,
        w.exercises.map { e ->
            RoutineExercise(Ids.new("x_"), e.exerciseId, e.sets.map { PlannedSet(it.kind, it.kg, it.reps, it.sec, it.km) }, e.restSec, e.supersetId)
        },
        updatedAt = now,
    )

    /**
     * v1.2 "Update routine" on a swap: the routine slot the workout exercise came from ([slot], else the first slot with
     * [oldExerciseId]) now holds [newExerciseId]. Sets, rest, superset and the slot's pinned note are kept. Returns null
     * when the routine has no such slot (nothing to update).
     */
    fun swapForGood(r: Routine, slot: String?, oldExerciseId: String, newExerciseId: String, now: Long): Routine? {
        val target = r.exercises.firstOrNull { slot != null && it.uid == slot } ?: r.exercises.firstOrNull { it.exerciseId == oldExerciseId } ?: return null
        if (target.exerciseId == newExerciseId) return null
        return replaceExercise(r, target.uid, newExerciseId, now)
    }
}

/** Pure live-workout operations. Pre-fill rule: planned target first, else the previous session's set at that position. */
object WorkoutOps {
    fun empty(now: Long, bodyweight: Double?) = Workout(Ids.new("w_"), "Workout", startedAt = now, bodyweightKg = bodyweight, updatedAt = now)

    fun fromRoutine(r: Routine, history: List<Workout>, now: Long, bodyweight: Double?): Workout = Workout(
        id = Ids.new("w_"), name = r.name, routineId = r.id, startedAt = now, bodyweightKg = bodyweight, updatedAt = now,
        exercises = r.exercises.map { re ->
            val prev = TrainMath.previousSets(history, re.exerciseId, now)
            WorkoutExercise(
                Ids.new("x_"), re.exerciseId,
                re.sets.mapIndexed { i, p -> prefill(p, prev.getOrNull(i)) }.ifEmpty { listOf(prefill(PlannedSet(), prev.firstOrNull())) },
                // v1.2: the routine's note stays in the routine (shown pinned via [WorkoutExercise.slot]); the workout
                // note starts empty and shows last session's note as a faint placeholder.
                re.restSec, re.supersetId, note = "", slot = re.uid,
            )
        },
    )

    private fun prefill(p: PlannedSet, prev: LoggedSet?) = LoggedSet(
        kind = p.kind,
        kg = p.kg ?: prev?.kg, reps = p.reps ?: prev?.reps, sec = p.sec ?: prev?.sec, km = p.km ?: prev?.km,
    )

    fun addExercise(w: Workout, exerciseId: String, history: List<Workout>, now: Long, restSec: Int = 90): Workout {
        val prev = TrainMath.previousSets(history, exerciseId, w.startedAt, w.id)
        val sets = if (prev.isEmpty()) listOf(LoggedSet()) else prev.map { LoggedSet(it.kind, it.kg, it.reps, it.sec, it.km) }
        return w.copy(exercises = w.exercises + WorkoutExercise(Ids.new("x_"), exerciseId, sets, restSec), updatedAt = now)
    }

    fun removeExercise(w: Workout, uid: String, now: Long) = w.copy(
        exercises = RoutineEditor.cleanSupersetsGeneric(w.exercises.filterNot { it.uid == uid }, { it.supersetId }) { it.copy(supersetId = null) },
        updatedAt = now,
    )

    /** Swap keeps the set count and kinds but takes values from the new exercise's previous session; completion resets. */
    fun swapExercise(w: Workout, uid: String, exerciseId: String, history: List<Workout>, now: Long): Workout {
        val prev = TrainMath.previousSets(history, exerciseId, w.startedAt, w.id)
        return edit(w, uid, now) { e ->
            e.copy(exerciseId = exerciseId, sets = e.sets.mapIndexed { i, s ->
                val p = prev.getOrNull(i)
                LoggedSet(kind = s.kind, kg = p?.kg, reps = p?.reps, sec = p?.sec, km = p?.km)
            })
        }
    }

    fun move(w: Workout, from: Int, to: Int, now: Long): Workout {
        if (from !in w.exercises.indices || to !in w.exercises.indices) return w
        val m = w.exercises.toMutableList(); val x = m.removeAt(from); m.add(to, x)
        return w.copy(exercises = m, updatedAt = now)
    }

    fun addSet(w: Workout, uid: String, now: Long) = edit(w, uid, now) { e ->
        val last = e.sets.lastOrNull()
        e.copy(sets = e.sets + LoggedSet(SetKind.NORMAL, last?.kg, last?.reps, last?.sec, last?.km))
    }

    fun removeSet(w: Workout, uid: String, index: Int, now: Long) = edit(w, uid, now) { e -> e.copy(sets = e.sets.filterIndexed { i, _ -> i != index }) }

    fun updateSet(w: Workout, uid: String, index: Int, now: Long, f: (LoggedSet) -> LoggedSet) =
        edit(w, uid, now) { e -> e.copy(sets = e.sets.mapIndexed { i, s -> if (i == index) f(s) else s }) }

    /**
     * Ticks / unticks a set. Ticking an empty set copies the PREVIOUS value (Hevy behaviour). Returns the new workout
     * and whether the set is now done.
     */
    fun toggleDone(w: Workout, uid: String, index: Int, prev: LoggedSet?, now: Long): Pair<Workout, Boolean> {
        var nowDone = false
        val nw = updateSet(w, uid, index, now) { s ->
            // v1.0: an explicit untick means "not done", so the set no longer counts as filled on Finish either.
            if (s.done) s.copy(done = false, doneAt = null, entered = false)
            else {
                nowDone = true
                s.copy(
                    kg = s.kg ?: prev?.kg, reps = s.reps ?: prev?.reps, sec = s.sec ?: prev?.sec, km = s.km ?: prev?.km,
                    done = true, doneAt = now,
                )
            }
        }
        return nw to nowDone
    }

    fun setRest(w: Workout, uid: String, sec: Int, now: Long) = edit(w, uid, now) { it.copy(restSec = sec.coerceIn(0, 900)) }
    fun setExerciseNote(w: Workout, uid: String, note: String, now: Long) = edit(w, uid, now) { it.copy(note = note) }

    /**
     * Rest to start after ticking a set: in a superset, rest only after the last member of the round
     * (moving on to the next member immediately), otherwise the exercise's rest time.
     */
    fun restAfter(w: Workout, uid: String): Int {
        val i = w.exercises.indexOfFirst { it.uid == uid }
        if (i < 0) return 0
        val e = w.exercises[i]
        val s = e.supersetId ?: return e.restSec
        val nextInSuperset = w.exercises.getOrNull(i + 1)?.supersetId == s
        return if (nextInSuperset) 0 else e.restSec
    }

    /** v1.0: a value the user typed or picked (ruler, the PREVIOUS cell): marks the set [LoggedSet.entered]. */
    fun enterSet(w: Workout, uid: String, index: Int, now: Long, f: (LoggedSet) -> LoggedSet) =
        updateSet(w, uid, index, now) { s -> f(s).copy(entered = true) }

    /** Whether an unticked set has a real value for its exercise type: reps (weight optional, so bodyweight sets
     *  count), seconds for a hold, distance or time for cardio. */
    fun hasValue(s: LoggedSet, type: ExerciseType): Boolean = when (type) {
        ExerciseType.WEIGHT_REPS, ExerciseType.BODYWEIGHT_REPS, ExerciseType.ASSISTED -> (s.reps ?: 0) > 0
        ExerciseType.DURATION -> (s.sec ?: 0) > 0
        ExerciseType.DISTANCE -> (s.km ?: 0.0) > 0.0 || (s.sec ?: 0) > 0
    }

    /** v1.0 finish rule (PLAN-v1.0 #4): ticked sets always count; an unticked set the user filled in (entered and
     *  [hasValue]) counts too; everything else (untouched, prefilled-only, empty) is dropped. */
    fun counts(s: LoggedSet, type: ExerciseType): Boolean = s.done || (s.entered && hasValue(s, type))

    /** What Finish will do, for the Finish sheet. [nothing] = no set would be saved (offer Discard instead). */
    /** v1.3.2: [suggested] = the part of [dropped] that shows numbers (prefilled from the routine / last time) but
     *  was never typed or ticked; the Finish sheet offers "Tick all & finish" for them. */
    data class FinishPlan(val ticked: Int, val filled: Int, val dropped: Int, val suggested: Int = 0) {
        val saved get() = ticked + filled
        val nothing get() = saved == 0
        val empty get() = (dropped - suggested).coerceAtLeast(0)
    }

    fun finishPlan(w: Workout, typeOf: (String) -> ExerciseType): FinishPlan {
        var t = 0; var f = 0; var d = 0; var g = 0
        w.exercises.forEach { e ->
            val type = typeOf(e.exerciseId)
            e.sets.forEach { s -> when { s.done -> t++; counts(s, type) -> f++; else -> { d++; if (hasValue(s, type)) g++ } } }
        }
        return FinishPlan(t, f, d, g)
    }

    /** v1.3.2 "Tick all & finish": every unticked set that shows a real value ([hasValue]) is ticked (done at [now]);
     *  empty sets are left alone (Finish drops them). */
    fun tickFilled(w: Workout, now: Long, typeOf: (String) -> ExerciseType): Workout = w.copy(
        updatedAt = now,
        exercises = w.exercises.map { e ->
            val type = typeOf(e.exerciseId)
            e.copy(sets = e.sets.map { s -> if (!s.done && hasValue(s, type)) s.copy(done = true, doneAt = now) else s })
        },
    )

    /** Finishing keeps the sets that [counts] (filled unticked sets become done, with no tick time), drops the rest
     *  and any exercise left without sets. The working [LoggedSet.entered] flag is not kept in history. */
    fun finish(w: Workout, now: Long, typeOf: (String) -> ExerciseType = { ExerciseType.WEIGHT_REPS }): Workout = w.copy(
        endedAt = now, updatedAt = now,
        exercises = w.exercises.map { e ->
            val type = typeOf(e.exerciseId)
            e.copy(sets = e.sets.filter { counts(it, type) }.map { it.copy(done = true, entered = false) })
        }.filter { it.sets.isNotEmpty() },
    )

    private fun edit(w: Workout, uid: String, now: Long, f: (WorkoutExercise) -> WorkoutExercise) =
        w.copy(exercises = w.exercises.map { if (it.uid == uid) f(it) else it }, updatedAt = now)
}
