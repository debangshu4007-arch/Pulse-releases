package com.deb.pulse.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val types = mapOf(
    "bench" to ExerciseType.WEIGHT_REPS, "squat" to ExerciseType.WEIGHT_REPS,
    "pullup" to ExerciseType.BODYWEIGHT_REPS, "plank" to ExerciseType.DURATION, "apull" to ExerciseType.ASSISTED,
)
private val typeOf: (String) -> ExerciseType = { types[it] ?: ExerciseType.WEIGHT_REPS }

private fun s(kg: Double?, reps: Int?, done: Boolean = true, kind: SetKind = SetKind.NORMAL, sec: Int? = null) =
    LoggedSet(kind = kind, kg = kg, reps = reps, sec = sec, done = done)

private fun w(id: String, start: Long, vararg ex: Pair<String, List<LoggedSet>>, end: Long? = start + 3_600_000) =
    Workout(id, id, startedAt = start, endedAt = end, exercises = ex.mapIndexed { i, (e, sets) -> WorkoutExercise("u$i", e, sets) })

class E1rmVolumeTest {
    @Test fun epley() {
        assertEquals(100.0, TrainMath.e1rm(100.0, 1)!!, 1e-9)
        assertEquals(100.0 * (1 + 5 / 30.0), TrainMath.e1rm(100.0, 5)!!, 1e-9) // 116.67
        assertEquals(80.0 * (1 + 10 / 30.0), TrainMath.e1rm(80.0, 10)!!, 1e-9)
        assertNull(TrainMath.e1rm(0.0, 5)); assertNull(TrainMath.e1rm(50.0, 0)); assertNull(TrainMath.e1rm(null, 5))
    }

    @Test fun volumeCountsOnlyCompletedWorkingSets() {
        val wk = w("a", 0, "bench" to listOf(s(40.0, 10, kind = SetKind.WARMUP), s(80.0, 8), s(80.0, 6), s(80.0, 5, done = false)))
        assertEquals(80.0 * 8 + 80.0 * 6, TrainMath.workoutVolume(wk, typeOf), 1e-9)
        assertEquals(3, TrainMath.completedSets(wk)) // warm-up is a completed set, just not volume
    }

    @Test fun assistedAndDurationHaveNoVolume() {
        val wk = w("a", 0, "apull" to listOf(s(30.0, 8)), "plank" to listOf(s(null, null, sec = 60)))
        assertEquals(0.0, TrainMath.workoutVolume(wk, typeOf), 1e-9)
    }

    @Test fun weightedBodyweightCountsAddedLoad() {
        val wk = w("a", 0, "pullup" to listOf(s(10.0, 5), s(null, 10)))
        assertEquals(50.0, TrainMath.workoutVolume(wk, typeOf), 1e-9)
    }

    @Test fun plates() {
        val r = Plates.perSide(100.0)
        assertEquals(listOf(25.0, 15.0), r.perSide); assertEquals(100.0, r.achieved, 1e-9)
        val odd = Plates.perSide(61.0)
        assertEquals(listOf(20.0), odd.perSide); assertEquals(1.0, odd.remainder, 1e-9)
        assertEquals(emptyList<Double>(), Plates.perSide(15.0).perSide)
    }
}

class PrTest {
    private val h1 = w("h1", 1_000, "bench" to listOf(s(80.0, 8), s(80.0, 6)))
    private val h2 = w("h2", 2_000, "bench" to listOf(s(85.0, 5)))

    @Test fun firstEverSessionAwardsNothing() {
        assertTrue(Records.detect(emptyList(), h1, typeOf).isEmpty())
    }

    @Test fun heaviestAndE1rm() {
        val cur = w("c", 3_000, "bench" to listOf(s(90.0, 3)))
        val k = Records.detect(listOf(h1, h2), cur, typeOf).map { it.kind }.toSet()
        assertTrue(PrKind.HEAVIEST in k)
        // e1RM 90×3 = 99.0 > 85×5 = 99.17? no: 85*(1+5/30)=99.17, so not an e1RM PR
        assertFalse(PrKind.E1RM in k)
    }

    @Test fun e1rmPrAndSetIndex() {
        val cur = w("c", 3_000, "bench" to listOf(s(60.0, 10, kind = SetKind.WARMUP), s(85.0, 7)))
        val hits = Records.detect(listOf(h1, h2), cur, typeOf)
        val e = hits.first { it.kind == PrKind.E1RM }
        assertEquals(1, e.setIndex); assertEquals(85.0 * (1 + 7 / 30.0), e.value, 1e-9)
        val rep = hits.first { it.kind == PrKind.REPS }
        assertEquals(7.0, rep.value, 1e-9); assertEquals(85.0, rep.atKg!!, 1e-9)
    }

    @Test fun warmupsAndUncompletedNeverPr() {
        val cur = w("c", 3_000, "bench" to listOf(s(200.0, 10, kind = SetKind.WARMUP), s(200.0, 10, done = false), s(50.0, 5)))
        assertTrue(Records.detect(listOf(h1, h2), cur, typeOf).none { it.kind != PrKind.REPS && it.kind != PrKind.SESSION_VOLUME } )
        assertTrue(Records.detect(listOf(h1, h2), cur, typeOf).isEmpty())
    }

    @Test fun sessionVolumeAndSetVolume() {
        val cur = w("c", 3_000, "bench" to listOf(s(70.0, 10), s(70.0, 10), s(70.0, 10)))
        val k = Records.detect(listOf(h1, h2), cur, typeOf).map { it.kind }.toSet()
        assertTrue(PrKind.SESSION_VOLUME in k) // 2100 > 1120
        assertTrue(PrKind.SET_VOLUME in k) // 700 > 640
        assertFalse(PrKind.HEAVIEST in k)
    }

    @Test fun repPrNeedsSameOrHeavierWeightDoneBefore() {
        // 9 reps at 80 beats 8 at 80. 12 reps at 60: 60 kg never done but heavier weights were → best at ≥60 is 8 → PR.
        val cur = w("c", 3_000, "bench" to listOf(s(80.0, 9)))
        assertEquals(9.0, Records.detect(listOf(h1, h2), cur, typeOf).first { it.kind == PrKind.REPS }.value, 1e-9)
        val tooHeavy = w("d", 3_000, "bench" to listOf(s(95.0, 2)))
        assertTrue(Records.detect(listOf(h1, h2), tooHeavy, typeOf).none { it.kind == PrKind.REPS })
    }

    @Test fun laterWorkoutsDoNotCountAsPrior() {
        val future = w("f", 9_000, "bench" to listOf(s(150.0, 5)))
        val cur = w("c", 3_000, "bench" to listOf(s(90.0, 3)))
        assertTrue(Records.detect(listOf(h1, future), cur, typeOf).any { it.kind == PrKind.HEAVIEST })
    }

    @Test fun durationPr() {
        val a = w("a", 1_000, "plank" to listOf(s(null, null, sec = 60)))
        val b = w("b", 2_000, "plank" to listOf(s(null, null, sec = 75)))
        assertEquals(PrKind.DURATION, Records.detect(listOf(a), b, typeOf).single().kind)
    }

    @Test fun recordsFold() {
        val r = Records.records(listOf(h1, h2), "bench", ExerciseType.WEIGHT_REPS)
        assertEquals(85.0, r.heaviest!!, 1e-9); assertEquals(2, r.sessions); assertEquals(1120.0, r.sessionVolume!!, 1e-9)
        assertEquals(8, r.repsAtKg[80.0])
    }

    @Test fun imperialKgLbRoundTripAndFormatting() {
        val lbs = 135.0
        val storedKg = TrainMath.storageKg(lbs, com.deb.pulse.log.UnitSystem.IMPERIAL)
        assertEquals(lbs, TrainMath.displayMass(storedKg, com.deb.pulse.log.UnitSystem.IMPERIAL), 1e-9)
        val set = LoggedSet(kg = storedKg, reps = 8, done = true)
        assertEquals("135 lb × 8", TrainMath.formatSet(set, ExerciseType.WEIGHT_REPS, com.deb.pulse.log.UnitSystem.IMPERIAL))
        assertEquals("+135 lb × 8", TrainMath.formatSet(set, ExerciseType.BODYWEIGHT_REPS, com.deb.pulse.log.UnitSystem.IMPERIAL))
        assertEquals("−135 lb × 8", TrainMath.formatSet(set, ExerciseType.ASSISTED, com.deb.pulse.log.UnitSystem.IMPERIAL))
        assertEquals("lb", TrainMath.weightUnit(com.deb.pulse.log.UnitSystem.IMPERIAL))
        assertEquals("kg", TrainMath.weightUnit(com.deb.pulse.log.UnitSystem.METRIC))
    }
}

class PreviousSetTest {
    @Test fun mostRecentFinishedSessionWithTheExercise() {
        val old = w("old", 1_000, "bench" to listOf(s(70.0, 10)))
        val newer = w("new", 2_000, "bench" to listOf(s(75.0, 8), s(75.0, 7), s(75.0, 5, done = false)))
        val other = w("other", 3_000, "squat" to listOf(s(100.0, 5)))
        val active = w("act", 4_000, "bench" to listOf(s(200.0, 1)), end = null)
        val prev = TrainMath.previousSets(listOf(old, newer, other, active), "bench")
        assertEquals(listOf(75.0, 75.0), prev.map { it.kg }); assertEquals(listOf(8, 7), prev.map { it.reps })
        assertNull(TrainMath.previousFor(prev, 2))
    }

    @Test fun beforeAndExclude() {
        val a = w("a", 1_000, "bench" to listOf(s(70.0, 10)))
        val b = w("b", 2_000, "bench" to listOf(s(75.0, 8)))
        assertEquals(70.0, TrainMath.previousSets(listOf(a, b), "bench", before = 1_500).single().kg!!, 1e-9)
        assertEquals(70.0, TrainMath.previousSets(listOf(a, b), "bench", excludeId = "b").single().kg!!, 1e-9)
        assertTrue(TrainMath.previousSets(listOf(a, b), "squat").isEmpty())
    }

    @Test fun deletedWorkoutsIgnored() {
        val a = w("a", 1_000, "bench" to listOf(s(70.0, 10)))
        val b = w("b", 2_000, "bench" to listOf(s(75.0, 8))).copy(deleted = true)
        assertEquals(70.0, TrainMath.previousSets(listOf(a, b), "bench").single().kg!!, 1e-9)
    }

    @Test fun startFromRoutinePrefillsTargetsThenPrevious() {
        val hist = listOf(w("a", 1_000, "bench" to listOf(s(80.0, 8), s(80.0, 7))))
        val r = Routine("r", "Push", exercises = listOf(
            RoutineExercise("x", "bench", listOf(PlannedSet(SetKind.WARMUP, kg = 40.0, reps = 10), PlannedSet(), PlannedSet(reps = 5)), restSec = 120),
        ))
        val wk = WorkoutOps.fromRoutine(r, hist, 5_000, 72.0)
        val sets = wk.exercises.single().sets
        assertEquals(40.0, sets[0].kg!!, 1e-9); assertEquals(SetKind.WARMUP, sets[0].kind)
        assertEquals(80.0, sets[1].kg!!, 1e-9); assertEquals(7, sets[1].reps) // previous set #2
        assertNull(sets[2].kg); assertEquals(5, sets[2].reps)
        assertEquals(120, wk.exercises.single().restSec); assertTrue(wk.active)
    }

    @Test fun tickEmptySetCopiesPrevious() {
        val wk = WorkoutOps.empty(0, null).let { it.copy(exercises = listOf(WorkoutExercise("u", "bench", listOf(LoggedSet())))) }
        val (n, done) = WorkoutOps.toggleDone(wk, "u", 0, LoggedSet(kg = 60.0, reps = 9), 10)
        assertTrue(done); assertEquals(60.0, n.exercises[0].sets[0].kg!!, 1e-9); assertEquals(9, n.exercises[0].sets[0].reps)
        val (back, d2) = WorkoutOps.toggleDone(n, "u", 0, null, 11)
        assertFalse(d2); assertFalse(back.exercises[0].sets[0].done)
    }

    @Test fun finishDropsEmpty() {
        val wk = w("a", 0, "bench" to listOf(s(80.0, 5), s(80.0, 5, done = false)), "squat" to listOf(s(100.0, 5, done = false)), end = null)
        val f = WorkoutOps.finish(wk, 99)
        assertEquals(1, f.exercises.size); assertEquals(1, f.exercises[0].sets.size); assertEquals(99L, f.endedAt)
    }

    @Test fun supersetRestOnlyAfterLastMember() {
        val wk = Workout("w", "w", startedAt = 0, exercises = listOf(
            WorkoutExercise("a", "bench", restSec = 60, supersetId = "s"), WorkoutExercise("b", "squat", restSec = 90, supersetId = "s"),
            WorkoutExercise("c", "plank", restSec = 30),
        ))
        assertEquals(0, WorkoutOps.restAfter(wk, "a")); assertEquals(90, WorkoutOps.restAfter(wk, "b")); assertEquals(30, WorkoutOps.restAfter(wk, "c"))
    }

    @Test fun swapKeepsSetCountAndTakesNewPrevious() {
        val hist = listOf(w("h", 1_000, "squat" to listOf(s(100.0, 5))))
        val wk = w("c", 2_000, "bench" to listOf(s(80.0, 5), s(80.0, 5)), end = null)
        val sw = WorkoutOps.swapExercise(wk, "u0", "squat", hist, 3_000)
        val e = sw.exercises.single()
        assertEquals("squat", e.exerciseId); assertEquals(2, e.sets.size)
        assertEquals(100.0, e.sets[0].kg!!, 1e-9); assertNull(e.sets[1].kg); assertFalse(e.sets[0].done)
    }
}

class RoutineEditTest {
    private fun base(): Routine {
        var r = RoutineEditor.new("Push", null, 1)
        r = RoutineEditor.addExercise(r, "bench", 2)
        r = RoutineEditor.addExercise(r, "fly", 3)
        r = RoutineEditor.addExercise(r, "dip", 4)
        return r
    }

    @Test fun addAndStamp() {
        val r = base()
        assertEquals(listOf("bench", "fly", "dip"), r.exercises.map { it.exerciseId })
        assertEquals(4L, r.updatedAt); assertEquals(3, r.exercises[0].sets.size)
    }

    @Test fun reorder() {
        val r = RoutineEditor.move(base(), 2, 0, 9)
        assertEquals(listOf("dip", "bench", "fly"), r.exercises.map { it.exerciseId }); assertEquals(9L, r.updatedAt)
        assertEquals(base().exercises.map { it.exerciseId }, RoutineEditor.move(base(), 0, 7, 9).exercises.map { it.exerciseId })
    }

    @Test fun setsEditing() {
        var r = base(); val uid = r.exercises[0].uid
        r = RoutineEditor.updateSet(r, uid, 0, 5) { it.copy(kind = SetKind.WARMUP, kg = 40.0, reps = 12) }
        r = RoutineEditor.addSet(r, uid, 6)
        val sets = r.exercises[0].sets
        assertEquals(4, sets.size); assertEquals(SetKind.WARMUP, sets[0].kind); assertEquals(SetKind.NORMAL, sets[3].kind)
        r = RoutineEditor.removeSet(r, uid, 0, 7)
        assertEquals(3, r.exercises[0].sets.size); assertEquals(SetKind.NORMAL, r.exercises[0].sets[0].kind)
        assertEquals(SetKind.DROP, RoutineEditor.cycleKind(SetKind.NORMAL)); assertEquals(SetKind.WARMUP, RoutineEditor.cycleKind(SetKind.FAILURE))
    }

    @Test fun restClamped() {
        val r = base(); val uid = r.exercises[1].uid
        assertEquals(900, RoutineEditor.setRest(r, uid, 5000, 2).exercises[1].restSec)
        assertEquals(0, RoutineEditor.setRest(r, uid, -5, 2).exercises[1].restSec)
    }

    @Test fun supersets() {
        var r = RoutineEditor.linkWithNext(base(), 0, 5)
        val id = r.exercises[0].supersetId
        assertTrue(id != null && id == r.exercises[1].supersetId); assertNull(r.exercises[2].supersetId)
        r = RoutineEditor.linkWithNext(r, 1, 6) // extends to 3 members
        assertEquals(setOf(id), r.exercises.map { it.supersetId }.toSet())
        r = RoutineEditor.removeExercise(r, r.exercises[2].uid, 7)
        assertEquals(id, r.exercises[1].supersetId)
        r = RoutineEditor.removeExercise(r, r.exercises[1].uid, 8) // superset of 1 dissolves
        assertNull(r.exercises.single().supersetId)
        assertEquals(r, RoutineEditor.linkWithNext(r, 0, 9).copy(updatedAt = r.updatedAt)) // nothing to link with
    }

    @Test fun unlinkMiddleSplits() {
        var r = RoutineEditor.linkWithNext(RoutineEditor.linkWithNext(base(), 0, 5), 1, 6)
        r = RoutineEditor.unlink(r, r.exercises[0].uid, 7)
        assertNull(r.exercises[0].supersetId); assertTrue(r.exercises[1].supersetId != null && r.exercises[1].supersetId == r.exercises[2].supersetId)
    }

    @Test fun saveWorkoutAsRoutine() {
        val wk = w("a", 0, "bench" to listOf(s(80.0, 5)))
        val r = RoutineEditor.fromWorkout(wk, 3)
        assertEquals(80.0, r.exercises.single().sets.single().kg!!, 1e-9)
    }
}

class SyncMergeTest {
    private fun d(id: String, t: Long, del: Boolean = false, json: String = "{}") = Doc(DocKind.WORKOUT, id, t, del, json)

    @Test fun lastWriteWins() {
        val local = listOf(d("a", 10), d("b", 5), d("c", 7), d("only-local", 1))
        val remote = listOf(d("a", 8), d("b", 9), d("c", 7), d("only-remote", 2))
        val p = SyncMerge.merge(local, remote)
        assertEquals(setOf("a", "only-local"), p.toRemote.map { it.id }.toSet())
        assertEquals(setOf("b", "only-remote"), p.toLocal.map { it.id }.toSet())
    }

    @Test fun tombstoneWinsWhenNewer() {
        val p = SyncMerge.merge(listOf(d("a", 10, json = "{\"x\":1}")), listOf(d("a", 20, del = true)))
        assertTrue(p.toLocal.single().deleted); assertTrue(p.toRemote.isEmpty())
        val q = SyncMerge.merge(listOf(d("a", 30, del = true)), listOf(d("a", 20)))
        assertTrue(q.toRemote.single().deleted)
    }

    @Test fun sameIdDifferentKindsAreDistinct() {
        val p = SyncMerge.merge(listOf(Doc(DocKind.ROUTINE, "x", 1, false, "{}")), listOf(Doc(DocKind.FOLDER, "x", 1, false, "{}")))
        assertEquals(1, p.toLocal.size); assertEquals(1, p.toRemote.size)
    }

    @Test fun idempotentAfterApply() {
        val local = listOf(d("a", 10), d("b", 5)); val remote = listOf(d("a", 8), d("b", 9))
        val p = SyncMerge.merge(local, remote)
        val newLocal = (local.associateBy { it.key } + p.toLocal.associateBy { it.key }).values.toList()
        val newRemote = (remote.associateBy { it.key } + p.toRemote.associateBy { it.key }).values.toList()
        val again = SyncMerge.merge(newLocal, newRemote)
        assertTrue(again.toLocal.isEmpty() && again.toRemote.isEmpty())
    }

    @Test fun codecRoundTripAndBackup() {
        val r = Routine("r1", "Push", "f1", listOf(RoutineExercise("x", "bench", listOf(PlannedSet(SetKind.DROP, 50.0, 8)), 75, "s1", "slow")), "n", 2, 99)
        val wk = w("w1", 1_000, "bench" to listOf(s(80.0, 5).copy(rpe = 8.5, doneAt = 1_500))).copy(strain = 9.3, notes = "good", updatedAt = 77)
        val docs = listOf(TrainCodec.doc(r), TrainCodec.doc(wk), TrainCodec.doc(Profile("Deb", 28, "MALE", 72.5, 5)))
        val back = TrainCodec.parseBackup(TrainCodec.backup(docs, 123))
        assertEquals(3, back.size)
        val r2 = TrainCodec.routine(org.json.JSONObject(back[0].json), back[0].updatedAt)
        assertEquals(r, r2)
        val w2 = TrainCodec.workout(org.json.JSONObject(back[1].json), back[1].updatedAt)
        assertEquals(wk, w2)
        assertEquals(1_000L, back[1].sortKey)
        assertEquals(72.5, TrainCodec.profile(org.json.JSONObject(back[2].json)).bodyweightKg!!, 1e-9)
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsForeignJson() { TrainCodec.parseBackup("{\"hello\":1}") }
}

class PrCountsTest {
    @Test fun onePassMatchesPerWorkoutDetect() {
        val ws = listOf(
            w("a", 1_000, "bench" to listOf(s(80.0, 8))),
            w("b", 2_000, "bench" to listOf(s(85.0, 8)), "squat" to listOf(s(100.0, 5))),
            w("c", 3_000, "bench" to listOf(s(80.0, 10)), "squat" to listOf(s(110.0, 5))),
        )
        val counts = Records.prCounts(ws, typeOf)
        ws.forEach { assertEquals(Records.detect(ws, it, typeOf).size, counts[it.id]) }
        assertEquals(0, counts["a"])
    }
}

class ExerciseMinutesUnionTest {
    @Test fun overlappingSessionsCountOnce() {
        fun t(m: Long) = java.time.Instant.ofEpochSecond(m * 60)
        val spans = listOf(t(0) to t(60), t(30) to t(90), t(120) to t(130))
        assertEquals(100.0, com.deb.pulse.score.unionMinutes(spans), 1e-9)
        assertEquals(0.0, com.deb.pulse.score.unionMinutes(emptyList()), 1e-9)
    }
}
