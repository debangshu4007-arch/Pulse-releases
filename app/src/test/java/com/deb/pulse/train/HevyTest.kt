package com.deb.pulse.train

import org.json.JSONObject
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.2 (roadmap/v1.2/hevy.md): keypad step logic, pinned notes + codec back-compat, swap for good, injury mapping. */
class HevyTest {
    @After fun clean() = Pinboard.reset()

    private val K = Keypad
    private fun ex(id: String, name: String, primary: String, equipment: String, secondary: List<String> = emptyList(), type: ExerciseType = ExerciseType.WEIGHT_REPS) =
        Exercise(id, name, primary, secondary, equipment, type)

    // ------------------------------------------------------------------ keypad
    @Test fun keypadTypingReplacesFreshValueThenAppends() {
        var b = K.start(80.0, Keypad.Field.KG)
        assertEquals("80", b.text); assertTrue(b.fresh)
        b = K.key(b, '7', Keypad.Field.KG); assertEquals("7", b.text)
        b = K.key(b, '2', Keypad.Field.KG); b = K.key(b, '.', Keypad.Field.KG); b = K.key(b, '5', Keypad.Field.KG)
        assertEquals("72.5", b.text); assertEquals(72.5, K.parse(b.text)!!, 1e-9)
    }

    @Test fun keypadDecimalRules() {
        var b = K.start(null, Keypad.Field.REPS)
        b = K.key(b, '.', Keypad.Field.REPS); assertEquals("", b.text) // reps: no decimal point
        b = K.key(b, '8', Keypad.Field.REPS); assertEquals("8", b.text)
        var k = K.start(null, Keypad.Field.KG)
        k = K.key(k, '.', Keypad.Field.KG); assertEquals("0.", k.text)
        k = K.key(k, '.', Keypad.Field.KG); assertEquals("0.", k.text) // one point only
        k = K.key(k, '2', Keypad.Field.KG); k = K.key(k, '5', Keypad.Field.KG); k = K.key(k, '9', Keypad.Field.KG)
        assertEquals("0.25", k.text) // two decimals max
        assertEquals(0.0, K.parse("0.")!!, 1e-9)
        var z = K.key(K.start(null, Keypad.Field.KG), '0', Keypad.Field.KG); z = K.key(z, '5', Keypad.Field.KG)
        assertEquals("5", z.text) // no leading zero
        var long = K.start(null, Keypad.Field.KG); repeat(9) { long = K.key(long, '9', Keypad.Field.KG) }
        assertEquals(Keypad.MAX_LEN, long.text.length)
    }

    @Test fun keypadBackspace() {
        val fresh = K.start(100.0, Keypad.Field.KG)
        assertEquals("", K.backspace(fresh).text) // freshly focused value clears at once
        val typed = K.key(K.key(K.start(null, Keypad.Field.KG), '6', Keypad.Field.KG), '2', Keypad.Field.KG)
        assertEquals("6", K.backspace(typed).text)
        assertNull(K.parse(""))
    }

    @Test fun keypadStepsByPlateStepAndRepsByOne() {
        assertEquals(2.5, K.stepFor(Keypad.Field.KG), 1e-9)
        assertEquals(1.25, K.stepFor(Keypad.Field.KG, 1.25), 1e-9)
        assertEquals(1.0, K.stepFor(Keypad.Field.REPS, 5.0), 1e-9)
        assertEquals(82.5, K.step(80.0, null, K.stepFor(Keypad.Field.KG), Keypad.Field.KG), 1e-9)
        assertEquals(78.75, K.step(80.0, null, -1.25, Keypad.Field.KG), 1e-9)
        // empty cell steps from last session's placeholder
        assertEquals(9.0, K.step(null, 8.0, 1.0, Keypad.Field.REPS), 1e-9)
        assertEquals(2.5, K.step(null, null, 2.5, Keypad.Field.KG), 1e-9)
        // never below zero, reps stay whole, float noise rounded
        assertEquals(0.0, K.step(1.0, null, -2.5, Keypad.Field.KG), 1e-9)
        assertEquals(0.0, K.step(0.0, null, -1.0, Keypad.Field.REPS), 1e-9)
        assertEquals(0.3, K.step(0.2, null, 0.1, Keypad.Field.KM), 1e-12)
        assertEquals(35.0, K.step(30.0, null, K.stepFor(Keypad.Field.SEC), Keypad.Field.SEC), 1e-9)
        // long press cycles the plate step
        assertEquals(5.0, K.nextStep(2.5), 1e-9); assertEquals(1.0, K.nextStep(5.0), 1e-9); assertEquals(1.0, K.nextStep(7.0), 1e-9)
    }

    @Test fun keypadNextAdvancesThenCompletes() {
        assertEquals(Keypad.Advance.ToField(1), K.advance(0, 2))
        assertEquals(Keypad.Advance.CompleteSet, K.advance(1, 2))
        assertEquals(Keypad.Advance.CompleteSet, K.advance(0, 1)) // duration: one field
        assertEquals(2, K.nextSet(1, 3)); assertNull(K.nextSet(2, 3))
        assertEquals(listOf(6.0, 6.5, 7.0, 7.5, 8.0, 8.5, 9.0, 9.5, 10.0), K.RPE)
        assertEquals(8.5, K.rpe(null, 8.5)); assertNull(K.rpe(8.5, 8.5)); assertEquals(9.0, K.rpe(8.5, 9.0))
    }

    @Test fun completingTheLastFieldTicksTheSetAndStartsRest() {
        // what LiveKeypad does on Next from reps: toggleDone (tick animation + rest via the VM)
        val w = Workout("w", "W", startedAt = 0, exercises = listOf(WorkoutExercise("a", "bench", listOf(LoggedSet(kg = 80.0, reps = 8), LoggedSet()), restSec = 120)))
        val (nw, done) = WorkoutOps.toggleDone(w, "a", 0, null, 10)
        assertTrue(done); assertTrue(nw.exercises[0].sets[0].done)
        assertEquals(120, WorkoutOps.restAfter(nw, "a"))
    }

    // ------------------------------------------------------------------ notes + codec
    @Test fun exercisePrefRoundTripAndBackCompat() {
        val p = ExercisePref("bench", "bench on 4, pulley 12", 1.25, updatedAt = 5)
        val back = PinCodec.pref(JSONObject(PinCodec.pref(p).toString()), 5)
        assertEquals(p, back)
        // older / minimal json: no note, no step
        val minimal = PinCodec.pref(JSONObject("""{"ex":"row"}"""))
        assertEquals("", minimal.note); assertNull(minimal.step)
        val i = Injury(BodyArea.SHOULDER, Side.LEFT, 7)
        assertEquals(i, PinCodec.injury(JSONObject(PinCodec.injury(i).toString()), 7))
        assertNull(PinCodec.injury(JSONObject("""{"area":"TAIL","side":"LEFT"}""")))
        assertEquals(Side.BOTH, PinCodec.injury(JSONObject("""{"area":"KNEE"}"""))!!.side)
    }

    @Test fun workoutSlotRoundTripAndOldJsonDecodes() {
        val w = Workout("w1", "Push", routineId = "r1", startedAt = 1, endedAt = 2,
            exercises = listOf(WorkoutExercise("a", "bench", listOf(LoggedSet(kg = 80.0, reps = 8, done = true)), note = "felt easy", slot = "x1")))
        val back = TrainCodec.workout(JSONObject(TrainCodec.workout(w).toString()))
        assertEquals("x1", back.exercises[0].slot); assertEquals("felt easy", back.exercises[0].note)
        // v1.1 json has no "slot"
        val old = """{"id":"w0","name":"Old","start":1,"end":2,"ex":[{"uid":"a","ex":"bench","rest":90,"ss":null,"note":"n","sets":[]}]}"""
        val ow = TrainCodec.workout(JSONObject(old))
        assertNull(ow.exercises[0].slot); assertEquals("n", ow.exercises[0].note)
        assertFalse(TrainCodec.workout(ow).getJSONArray("ex").getJSONObject(0).has("slot"))
    }

    @Test fun backupCarriesPrefsAndInjuriesAndSkipsUnknownKinds() {
        val docs = listOf(
            PinCodec.doc(ExercisePref("bench", "bench on 4", updatedAt = 3)),
            PinCodec.doc(Injury(BodyArea.KNEE, Side.RIGHT, 4)),
            PinCodec.doc(Injury(BodyArea.ELBOW, Side.BOTH, 6, deleted = true)),
            TrainCodec.doc(Routine("r1", "Push", updatedAt = 2)),
        )
        val parsed = TrainCodec.parseBackup(TrainCodec.backup(docs, 9))
        assertEquals(docs.map { it.key }.toSet(), parsed.map { it.key }.toSet())
        val pref = parsed.first { it.kind == DocKind.EXPREF }
        assertEquals("bench on 4", PinCodec.pref(JSONObject(pref.json), pref.updatedAt).note)
        assertTrue(parsed.first { it.kind == DocKind.INJURY && it.id == "ELBOW" }.deleted)
        // a backup from a newer Pulse with a kind this version doesn't know imports the rest
        val future = """{"format":"pulse-backup","version":2,"docs":[
            {"kind":"HOLOGRAM","id":"x","updatedAt":1,"deleted":false,"data":{}},
            {"kind":"ROUTINE","id":"r9","updatedAt":1,"deleted":false,"data":{"id":"r9","name":"Legs","order":0,"ex":[]}}]}"""
        assertEquals(listOf("ROUTINE/r9"), TrainCodec.parseBackup(future).map { it.key })
        // a v1.1 backup (no new kinds) still parses
        val v11 = TrainCodec.backup(listOf(TrainCodec.doc(Routine("r2", "Pull", updatedAt = 1))), 1)
        assertEquals(1, TrainCodec.parseBackup(v11).size)
        assertNull(DocKind.parse("HOLOGRAM")); assertEquals(DocKind.EXPREF, DocKind.parse("EXPREF"))
    }

    @Test fun pinboardWritesThroughSinkAndTombstonesHealed() {
        val out = mutableListOf<Doc>()
        Pinboard.sink = { out += it }
        Pinboard.setNote("bench", "  bench on 4,\n pulley 12  ", 10)
        assertEquals("bench on 4, pulley 12", Pinboard.note("bench"))
        assertEquals(DocKind.EXPREF, out.last().kind); assertEquals("bench", out.last().id)
        Pinboard.setStep("bench", 1.25, 11)
        assertEquals(1.25, Pinboard.step("bench"), 1e-9); assertEquals("bench on 4, pulley 12", Pinboard.note("bench"))
        assertEquals(Keypad.DEFAULT_STEP, Pinboard.step("row"), 1e-9)
        Pinboard.setInjury(BodyArea.SHOULDER, Side.LEFT, 12)
        Pinboard.setInjury(BodyArea.NECK, Side.LEFT, 13)
        assertEquals(Side.BOTH, Pinboard.injuries.value.first { it.area == BodyArea.NECK }.side) // unsided area
        Pinboard.heal(BodyArea.SHOULDER, 14)
        assertEquals(listOf(BodyArea.NECK), Pinboard.injuries.value.map { it.area })
        assertTrue(out.last().deleted); assertEquals("SHOULDER", out.last().id)
        // loading from the store drops tombstones
        Pinboard.load(listOf(ExercisePref("a", "x", deleted = true)), listOf(Injury(BodyArea.HIP, deleted = true), Injury(BodyArea.KNEE)))
        assertTrue(Pinboard.prefs.value.isEmpty()); assertEquals(listOf(BodyArea.KNEE), Pinboard.injuries.value.map { it.area })
    }

    @Test fun routineNoteShowsOnlyInItsSlotAndWorkoutNoteStartsEmpty() {
        val r = Routine("r1", "Push A", exercises = listOf(RoutineExercise("x1", "bench", List(2) { PlannedSet(kg = 80.0, reps = 8) }, note = "3 s down")))
        val w = WorkoutOps.fromRoutine(r, emptyList(), 100, null)
        val e = w.exercises[0]
        assertEquals("x1", e.slot); assertEquals("", e.note)
        assertEquals("3 s down", Notes.routineNote(r, e))
        assertEquals("", Notes.routineNote(r, e.copy(exerciseId = "db_bench"))) // swapped just for today
        assertEquals("", Notes.routineNote(null, e))
        assertEquals("", Notes.routineNote(r, e.copy(slot = null)))
        // save as routine doesn't turn session notes into pinned routine notes
        assertEquals("", RoutineEditor.fromWorkout(w.copy(exercises = listOf(e.copy(note = "felt heavy"))), 5).exercises[0].note)
    }

    @Test fun lastSessionNoteIsTheNewestFinishedOne() {
        fun wk(id: String, start: Long, note: String, end: Long? = start + 10) = Workout(id, "W", startedAt = start, endedAt = end,
            exercises = listOf(WorkoutExercise("a", "bench", listOf(LoggedSet(done = true)), note = note)))
        val h = listOf(wk("w1", 100, "old"), wk("w2", 200, "newest"), wk("w3", 300, "live", end = null))
        assertEquals("newest", Notes.lastWorkoutNote(h, "bench", 1_000))
        assertEquals("old", Notes.lastWorkoutNote(h, "bench", 150))
        assertEquals("old", Notes.lastWorkoutNote(h, "bench", 1_000, excludeId = "w2"))
        assertEquals("", Notes.lastWorkoutNote(h, "squat", 1_000))
        assertEquals("", Notes.lastWorkoutNote(listOf(wk("w4", 100, "")), "bench", 1_000))
    }

    @Test fun noteScopesAndCleaning() {
        assertEquals(listOf(Notes.Scope.EXERCISE, Notes.Scope.ROUTINE, Notes.Scope.WORKOUT), Notes.scopes(inWorkout = true, hasRoutineSlot = true))
        assertEquals(listOf(Notes.Scope.EXERCISE, Notes.Scope.WORKOUT), Notes.scopes(inWorkout = true, hasRoutineSlot = false))
        assertEquals(listOf(Notes.Scope.EXERCISE, Notes.Scope.ROUTINE), Notes.scopes(inWorkout = false, hasRoutineSlot = true))
        assertEquals("a b", Notes.clean(" a\n\n b "))
        assertEquals(Notes.MAX, Notes.clean("x".repeat(500)).length)
    }

    // ------------------------------------------------------------------ swap: today or for good
    @Test fun swapForGoodReplacesTheRightSlotOnly() {
        val r = Routine("r1", "Push A", exercises = listOf(
            RoutineExercise("x1", "bench", List(3) { PlannedSet(kg = 80.0, reps = 8) }, restSec = 150, note = "arch"),
            RoutineExercise("x2", "bench", List(2) { PlannedSet(kg = 60.0, reps = 12) }),
            RoutineExercise("x3", "ohp")))
        val nr = RoutineEditor.swapForGood(r, "x2", "bench", "db_bench", 50)!!
        assertEquals(listOf("bench", "db_bench", "ohp"), nr.exercises.map { it.exerciseId })
        assertEquals(r.exercises[1].sets, nr.exercises[1].sets); assertEquals(50, nr.updatedAt)
        // no slot (older workout): first slot with the old exercise
        val first = RoutineEditor.swapForGood(r, null, "bench", "db_bench", 51)!!
        assertEquals("db_bench", first.exercises[0].exerciseId); assertEquals(150, first.exercises[0].restSec); assertEquals("arch", first.exercises[0].note)
        // nothing to update
        assertNull(RoutineEditor.swapForGood(r, "zz", "squat", "db_bench", 52))
        assertNull(RoutineEditor.swapForGood(r, "x3", "ohp", "ohp", 53))
    }

    @Test fun justTodaySwapLeavesTheRoutineAlone() {
        val r = Routine("r1", "Push A", exercises = listOf(RoutineExercise("x1", "bench", List(2) { PlannedSet(kg = 80.0, reps = 8) })))
        val w = WorkoutOps.fromRoutine(r, emptyList(), 100, null)
        val today = WorkoutOps.swapExercise(w, w.exercises[0].uid, "db_bench", emptyList(), 120)
        assertEquals("db_bench", today.exercises[0].exerciseId)
        assertEquals("x1", today.exercises[0].slot) // still knows its slot, so "Update routine" could follow
        assertEquals("bench", r.exercises[0].exerciseId)
        assertEquals("db_bench", RoutineEditor.swapForGood(r, today.exercises[0].slot, "bench", "db_bench", 130)!!.exercises[0].exerciseId)
    }

    // ------------------------------------------------------------------ injuries
    private val bench = ex("bench_press_barbell", "Bench Press (Barbell)", "Chest", "Barbell", listOf("Triceps", "Shoulders"))
    private val squat = ex("back_squat_barbell", "Squat (Barbell)", "Quads", "Barbell", listOf("Glutes", "Hamstrings"))
    private val chestPress = ex("chest_press_machine", "Chest Press (Machine)", "Chest", "Machine", listOf("Triceps"))
    private val fly = ex("chest_fly_dumbbell", "Chest Fly (Dumbbell)", "Chest", "Dumbbell")
    private val curl = ex("bicep_curl_dumbbell", "Bicep Curl (Dumbbell)", "Biceps", "Dumbbell")
    private val legExt = ex("leg_extension_machine", "Leg Extension (Machine)", "Quads", "Machine")
    private val hipThrust = ex("hip_thrust_barbell", "Hip Thrust (Barbell)", "Glutes", "Barbell", listOf("Hamstrings"))
    private val rdl = ex("romanian_deadlift_barbell", "Romanian Deadlift (Barbell)", "Hamstrings", "Barbell", listOf("Glutes", "Lower Back"))
    private val lib = listOf(bench, squat, chestPress, fly, curl, legExt, hipThrust, rdl)

    @Test fun movementTemplatesMapToJoints() {
        assertTrue(InjuryMap.areas(bench)[BodyArea.SHOULDER]!! >= InjuryMap.FLAG)
        assertTrue(InjuryMap.areas(squat)[BodyArea.KNEE]!! >= InjuryMap.FLAG)
        assertTrue(InjuryMap.areas(rdl)[BodyArea.LOWER_BACK]!! >= InjuryMap.FLAG)
        assertTrue(InjuryMap.areas(curl)[BodyArea.ELBOW]!! >= InjuryMap.FLAG)
        assertTrue((InjuryMap.areas(curl)[BodyArea.KNEE] ?: 0.0) == 0.0)
        // a machine's fixed path takes load off the shoulder / back, not the knee
        assertTrue(InjuryMap.areas(chestPress)[BodyArea.SHOULDER]!! < InjuryMap.FLAG)
        assertTrue(InjuryMap.areas(legExt)[BodyArea.KNEE]!! >= InjuryMap.FLAG)
        // every movement template has a joint map
        Move.entries.forEach { assertNotNull("no joint map for $it", InjuryMap.byMove[it]) }
    }

    @Test fun flaggingAndReason() {
        val inj = listOf(Injury(BodyArea.SHOULDER, Side.LEFT))
        assertEquals(inj, InjuryMap.flagged(bench, inj))
        assertTrue(InjuryMap.flagged(squat, inj).isEmpty())
        assertTrue(InjuryMap.flagged(bench, emptyList()).isEmpty())
        assertTrue(InjuryMap.flagged(bench, listOf(Injury(BodyArea.SHOULDER, deleted = true))).isEmpty())
        assertEquals("Loads your left shoulder", InjuryMap.reason(inj))
        assertEquals("Loads your left shoulder and lower back", InjuryMap.reason(inj + Injury(BodyArea.LOWER_BACK)))
        assertEquals("Both knees", Injury(BodyArea.KNEE).label)
    }

    @Test fun saferSwapsAvoidEveryTaggedArea() {
        val shoulder = listOf(Injury(BodyArea.SHOULDER, Side.LEFT))
        val s1 = InjuryMap.saferSwaps(bench, lib, shoulder)
        assertEquals(listOf("chest_press_machine"), s1.map { it.id }) // same muscle, under the line; the fly still loads it
        val knee = listOf(Injury(BodyArea.KNEE, Side.RIGHT))
        val s2 = InjuryMap.saferSwaps(squat, lib, knee).map { it.id }
        assertTrue("hip_thrust_barbell" in s2); assertTrue("leg_extension_machine" !in s2)
        // two injuries: RDL is out (lower back) too
        val s3 = InjuryMap.saferSwaps(squat, lib, knee + Injury(BodyArea.LOWER_BACK)).map { it.id }
        assertTrue("romanian_deadlift_barbell" !in s3)
        assertTrue(InjuryMap.saferSwaps(bench, lib, emptyList()).isEmpty())
        s2.forEach { id -> assertTrue(InjuryMap.flagged(lib.first { it.id == id }, knee).isEmpty()) }
    }

    @Test fun coachContextListsInjuries() {
        assertNull(InjuryMap.coachContext(emptyList()))
        val c = InjuryMap.coachContext(listOf(Injury(BodyArea.SHOULDER, Side.LEFT), Injury(BodyArea.LOWER_BACK)))!!
        assertTrue(c.contains("left shoulder")); assertTrue(c.contains("lower back")); assertTrue(c.contains("Never diagnose"))
        assertEquals("", com.deb.pulse.coach.Coach.injuryRules(emptyList()))
        assertTrue(com.deb.pulse.coach.Coach.injuryRules(listOf(Injury(BodyArea.KNEE))).contains("both knees"))
    }

    @Test fun bundledLibraryEveryExerciseMaps() {
        // the real asset: every bundled exercise gets a joint map without throwing
        val f = listOf("src/main/assets/exercises.json", "app/src/main/assets/exercises.json").map { File(it) }.firstOrNull { it.exists() } ?: return
        val arr = org.json.JSONArray(f.readText())
        val all = (0 until arr.length()).map { TrainCodec.exercise(arr.getJSONObject(it)) }
        assertTrue(all.size > 100)
        val mapped = all.count { InjuryMap.areas(it).isNotEmpty() }
        assertTrue("only $mapped of ${all.size} map to joints", mapped >= all.size * 0.9)
        val shoulder = listOf(Injury(BodyArea.SHOULDER))
        val benchReal = all.first { it.id == "bench_press_barbell" }
        assertTrue(InjuryMap.flagged(benchReal, shoulder).isNotEmpty())
        InjuryMap.saferSwaps(benchReal, all, shoulder).forEach { assertTrue(InjuryMap.flagged(it, shoulder).isEmpty()) }
    }
}
