package com.deb.pulse.train

import com.deb.pulse.ui.train.FinishCopy
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * v1.0 fix 4 (PLAN-v1.0 #4): ending a live routine workout.
 * Ticked sets count; unticked sets the user filled in (reps > 0, weight optional; seconds for holds; km or time for
 * cardio) count on Finish; untouched / prefilled / empty sets are dropped; nothing to save -> Discard is offered.
 * Plus the lifecycle edge cases around ending: rest timer running, app killed mid-workout, resume prompt, and the
 * Health Connect write happening once.
 */
class FinishDiscardTest {
    private val types = mapOf("bench" to ExerciseType.WEIGHT_REPS, "pushup" to ExerciseType.BODYWEIGHT_REPS, "plank" to ExerciseType.DURATION,
        "run" to ExerciseType.DISTANCE, "dip" to ExerciseType.ASSISTED)
    private val typeOf: (String) -> ExerciseType = { types[it] ?: ExerciseType.WEIGHT_REPS }

    private fun wk(vararg ex: Pair<String, List<LoggedSet>>) =
        Workout("w1", "Push", startedAt = 1_000, exercises = ex.mapIndexed { i, (id, sets) -> WorkoutExercise("u$i", id, sets) })

    // ------------------------------------------------------------------ the counting rule

    @Test fun tickedAlwaysCountsEvenWithoutValues() {
        val w = wk("bench" to listOf(LoggedSet(done = true, doneAt = 5)))
        assertEquals(WorkoutOps.FinishPlan(1, 0, 0), WorkoutOps.finishPlan(w, typeOf))
        assertEquals(1, WorkoutOps.finish(w, 9, typeOf).exercises.single().sets.size)
    }

    @Test fun filledUntickedCountsAndBecomesDone() {
        val w = wk("bench" to listOf(
            LoggedSet(kg = 80.0, reps = 5, done = true, doneAt = 5),
            LoggedSet(kg = 80.0, reps = 5, entered = true),
            LoggedSet(kg = 80.0, reps = 4, entered = true),
        ))
        assertEquals(WorkoutOps.FinishPlan(ticked = 1, filled = 2, dropped = 0), WorkoutOps.finishPlan(w, typeOf))
        val f = WorkoutOps.finish(w, 99, typeOf)
        val sets = f.exercises.single().sets
        assertEquals(3, sets.size)
        assertTrue(sets.all { it.done })
        assertTrue("working flag is not kept in history", sets.none { it.entered })
        assertEquals(5L, sets[0].doneAt); assertNull("auto-counted sets have no tick time", sets[1].doneAt)
        assertEquals(99L, f.endedAt)
    }

    @Test fun prefilledRoutineTargetsAreNotCountedUntilTouched() {
        // fromRoutine prefills reps from the routine target / last session; that alone is not "did it".
        val r = Routine("r", "Push", exercises = listOf(RoutineExercise("x", "bench", List(3) { PlannedSet(kg = 60.0, reps = 8) })))
        val w = WorkoutOps.fromRoutine(r, emptyList(), 1_000, null)
        assertTrue(w.exercises.single().sets.all { it.reps == 8 && !it.entered })
        val plan = WorkoutOps.finishPlan(w, typeOf)
        assertTrue(plan.nothing); assertEquals(3, plan.dropped); assertEquals(3, plan.suggested)
        assertTrue(WorkoutOps.finish(w, 2_000, typeOf).exercises.isEmpty())
    }

    @Test fun tickAllTicksOnlySetsThatShowNumbers() {
        val w = wk("bench" to listOf(LoggedSet(kg = 60.0, reps = 8), LoggedSet(kg = 60.0), LoggedSet(kg = 50.0, reps = 6, done = true, doneAt = 3)))
        val t = WorkoutOps.tickFilled(w, 77, typeOf)
        val sets = t.exercises.single().sets
        assertEquals(listOf(true, false, true), sets.map { it.done })
        assertEquals(77L, sets[0].doneAt); assertEquals(3L, sets[2].doneAt)
        assertEquals(2, WorkoutOps.finish(t, 99, typeOf).exercises.single().sets.size)
    }

    @Test fun enteringAValueMarksTheSet() {
        val w = wk("bench" to listOf(LoggedSet(kg = 60.0, reps = 8), LoggedSet(kg = 60.0, reps = 8)))
        val e = WorkoutOps.enterSet(w, "u0", 0, 5) { it.copy(reps = 10) }
        assertTrue(e.exercises[0].sets[0].entered); assertFalse(e.exercises[0].sets[1].entered)
        assertEquals(WorkoutOps.FinishPlan(0, 1, 1, suggested = 1), WorkoutOps.finishPlan(e, typeOf))
        // the plain update path (set kind, RPE) does not count as filling the set in
        val k = WorkoutOps.updateSet(w, "u0", 1, 5) { it.copy(kind = SetKind.DROP) }
        assertFalse(k.exercises[0].sets[1].entered)
    }

    @Test fun enteredWithZeroRepsIsDropped() {
        val w = wk("bench" to listOf(LoggedSet(kg = 80.0, reps = 0, entered = true), LoggedSet(kg = 80.0, reps = null, entered = true)))
        assertEquals(WorkoutOps.FinishPlan(0, 0, 2), WorkoutOps.finishPlan(w, typeOf))
    }

    @Test fun bodyweightAndAssistedNeedNoWeight() {
        val w = wk("pushup" to listOf(LoggedSet(reps = 15, entered = true)), "dip" to listOf(LoggedSet(reps = 8, entered = true)))
        assertEquals(WorkoutOps.FinishPlan(0, 2, 0), WorkoutOps.finishPlan(w, typeOf))
        assertEquals(2, WorkoutOps.finish(w, 9, typeOf).exercises.size)
    }

    @Test fun durationAndDistanceUseTheirOwnValues() {
        val w = wk(
            "plank" to listOf(LoggedSet(sec = 60, entered = true), LoggedSet(reps = 3, entered = true)),
            "run" to listOf(LoggedSet(km = 2.5, entered = true), LoggedSet(sec = 600, entered = true), LoggedSet(entered = true)),
        )
        assertEquals(WorkoutOps.FinishPlan(0, 3, 2), WorkoutOps.finishPlan(w, typeOf))
    }

    @Test fun untickClearsEnteredSoItIsDropped() {
        val w = wk("bench" to listOf(LoggedSet(kg = 80.0, reps = 5, entered = true)))
        val (ticked, d1) = WorkoutOps.toggleDone(w, "u0", 0, null, 5); assertTrue(d1)
        val (unticked, d2) = WorkoutOps.toggleDone(ticked, "u0", 0, null, 6); assertFalse(d2)
        assertFalse(unticked.exercises[0].sets[0].entered)
        assertTrue(WorkoutOps.finishPlan(unticked, typeOf).nothing)
    }

    @Test fun exercisesLeftEmptyAreDropped() {
        val w = wk("bench" to listOf(LoggedSet(kg = 80.0, reps = 5, done = true)), "pushup" to listOf(LoggedSet(), LoggedSet(reps = 10)))
        val f = WorkoutOps.finish(w, 9, typeOf)
        assertEquals(listOf("bench"), f.exercises.map { it.exerciseId })
    }

    @Test fun oldCallSiteWithoutTypesStillDropsUnticked() {
        val w = wk("bench" to listOf(LoggedSet(kg = 80.0, reps = 5, done = true), LoggedSet(kg = 80.0, reps = 5)))
        assertEquals(1, WorkoutOps.finish(w, 9).exercises.single().sets.size)
    }

    @Test fun enteredSurvivesTheDraftCodecSoAKilledAppKeepsIt() {
        val w = wk("bench" to listOf(LoggedSet(kg = 80.0, reps = 5, entered = true), LoggedSet(kg = 60.0, reps = 8)))
        val back = TrainCodec.workout(JSONObject(TrainCodec.workout(w).toString()))
        assertEquals(listOf(true, false), back.exercises.single().sets.map { it.entered })
        assertEquals(WorkoutOps.finishPlan(w, typeOf), WorkoutOps.finishPlan(back, typeOf))
        // finished history JSON stays as before (no "en" key)
        val fin = TrainCodec.workout(WorkoutOps.finish(w, 9, typeOf)).toString()
        assertFalse(fin.contains("\"en\""))
    }

    // ------------------------------------------------------------------ Finish sheet copy

    @Test fun finishSheetListsFilledAndDropped() {
        val p = WorkoutOps.FinishPlan(ticked = 4, filled = 3, dropped = 2)
        assertEquals("Finish workout?", FinishCopy.title(p))
        assertEquals(listOf("7 sets will be saved.", "3 filled sets not ticked will be saved too.", "2 empty sets will be dropped."), FinishCopy.lines(p))
        assertEquals(listOf("1 set will be saved.", "1 filled set not ticked will be saved too."), FinishCopy.lines(WorkoutOps.FinishPlan(0, 1, 0)))
    }

    @Test fun finishSheetWithNothingOffersDiscard() {
        val p = WorkoutOps.FinishPlan(0, 0, 6)
        assertTrue(p.nothing)
        assertEquals("No sets ticked yet", FinishCopy.title(p))
        assertTrue(FinishCopy.lines(p).joinToString(" ").contains("tick its ✓"))
        assertTrue(FinishCopy.lines(p).last().contains("discard"))
    }

    @Test fun finishSheetWithSuggestedNumbersOffersTickAll() {
        val p = WorkoutOps.FinishPlan(0, 0, 3, suggested = 2)
        assertTrue(p.nothing); assertEquals(1, p.empty)
        assertEquals("No sets ticked yet", FinishCopy.title(p))
        assertTrue(FinishCopy.lines(p)[1].startsWith("2 sets show numbers but aren't ticked"))
        assertEquals("Tick all 2 & finish", FinishCopy.tickAll(2)); assertEquals("Tick it & finish", FinishCopy.tickAll(1))
        // something ticked: suggested sets are named, not called "empty"
        assertEquals(listOf("1 set will be saved.", "2 unticked sets with suggested numbers will be left out.", "1 empty set will be dropped."),
            FinishCopy.lines(WorkoutOps.FinishPlan(1, 0, 3, suggested = 2)))
    }

    // ------------------------------------------------------------------ lifecycle edge cases

    private class Phone {
        var state = SessionState(); var service = false; var notification = false; var rest = false; var draft = false
        fun send(e: SessionEvent) {
            val (s, fx) = SessionLogic.reduce(state, e); state = s
            fx.forEach {
                when (it) {
                    SessionEffect.START_SERVICE -> { service = true; notification = true }
                    SessionEffect.STOP_SERVICE -> service = false
                    SessionEffect.CANCEL_NOTIFICATIONS -> notification = false
                    SessionEffect.STOP_REST -> rest = false
                    SessionEffect.DELETE_DRAFT -> draft = false
                }
            }
        }
        fun prompt() = SessionLogic.asksToResume(state, draft)
    }

    @Test fun discardWithRestTimerRunningStopsTimerServiceAndNotification() {
        val p = Phone(); p.draft = true; p.send(SessionEvent.Start); p.rest = true
        p.send(SessionEvent.Discard)
        assertFalse(p.rest); assertFalse(p.service); assertFalse(p.notification); assertFalse(p.draft); assertFalse(p.prompt())
        assertEquals(SessionPhase.IDLE, p.state.phase)
    }

    @Test fun finishWithRestTimerRunningStopsTheTimer() {
        val p = Phone(); p.draft = true; p.send(SessionEvent.Start); p.rest = true
        p.send(SessionEvent.Finish)
        assertFalse(p.rest); assertFalse(p.service); assertFalse(p.notification); assertFalse(p.draft)
    }

    @Test fun killedMidWorkoutAsksToResumeAndDiscardClearsThePrompt() {
        val p = Phone(); p.draft = true; p.send(SessionEvent.Start); p.rest = true
        // process death: memory gone, draft on disk stays
        p.state = SessionState(); p.service = false; p.notification = false; p.rest = false
        p.send(SessionEvent.DraftLoaded(p.draft))
        assertTrue(p.prompt()); assertFalse(p.service)
        p.send(SessionEvent.Discard)
        assertFalse(p.prompt()); assertFalse(p.draft); assertFalse(p.service); assertEquals(SessionPhase.IDLE, p.state.phase)
        // the next launch has nothing to ask about
        p.state = SessionState(); p.send(SessionEvent.DraftLoaded(p.draft)); assertFalse(p.prompt())
    }

    @Test fun killedThenResumedThenFinishedEndsClean() {
        val p = Phone(); p.draft = true; p.send(SessionEvent.Start)
        p.state = SessionState(); p.service = false; p.notification = false
        p.send(SessionEvent.DraftLoaded(true)); p.send(SessionEvent.Resume)
        assertTrue(p.service); assertFalse(p.prompt())
        p.send(SessionEvent.Finish)
        assertFalse(p.service); assertFalse(p.draft); assertFalse(p.prompt())
    }

    @Test fun swipedAwayThenDiscardFromTrainCard() {
        val p = Phone(); p.draft = true; p.send(SessionEvent.Start); p.rest = true
        p.send(SessionEvent.TaskRemoved)
        assertFalse(p.rest); assertFalse(p.service); assertTrue(p.draft)
        p.send(SessionEvent.Discard)
        assertFalse(p.draft); assertFalse(p.prompt())
    }

    @Test fun lateServiceStartAfterDiscardDoesNotComeBack() {
        val p = Phone(); p.draft = true; p.send(SessionEvent.Start); p.send(SessionEvent.Discard)
        p.service = true; p.notification = true // a start intent that was already in flight
        p.send(SessionEvent.ServiceStarted)
        assertFalse(p.service); assertFalse(p.notification)
    }

    // ------------------------------------------------------------------ once-only Finish / Health Connect write

    @Test fun gateLetsOneThroughAndReopens() {
        val g = OnceGate()
        assertTrue(g.begin("finish")); assertFalse(g.begin("finish")); assertTrue(g.busy("finish"))
        assertTrue("other keys are independent", g.begin("pp:w1"))
        g.end("finish"); assertFalse(g.busy("finish")); assertTrue(g.begin("finish"))
    }

    /** The TrainViewModel pattern: Finish -> save -> post-process (HC write), with a double tap racing it. */
    @Test fun doubleTapFinishWritesHealthConnectOnce() {
        val g = OnceGate(); val saves = AtomicInteger(); val hcWrites = AtomicInteger()
        var draft: Workout? = wk("bench" to listOf(LoggedSet(kg = 80.0, reps = 5, done = true)))
        val inSave = CountDownLatch(1); val release = CountDownLatch(1)
        fun postProcess(id: String) { if (!g.begin("pp:$id")) return; try { hcWrites.incrementAndGet() } finally { g.end("pp:$id") } }
        fun finish(block: Boolean) {
            if (!g.begin("finish")) return
            try {
                val w = draft ?: return
                saves.incrementAndGet(); if (block) { inSave.countDown(); release.await(2, TimeUnit.SECONDS) }
                draft = null
                postProcess(w.id)
            } finally { g.end("finish") }
        }
        val ex = Executors.newFixedThreadPool(2)
        val first = ex.submit { finish(block = true) }
        assertTrue(inSave.await(2, TimeUnit.SECONDS))
        val second = ex.submit { finish(block = false) } // the second tap while the first is still saving
        second.get(2, TimeUnit.SECONDS); release.countDown(); first.get(2, TimeUnit.SECONDS)
        finish(block = false) // and a third, after the draft is gone
        ex.shutdown()
        assertEquals(1, saves.get()); assertEquals(1, hcWrites.get())
    }

    @Test fun discardIsRefusedWhileFinishIsSaving() {
        val g = OnceGate(); val p = Phone(); p.draft = true; p.send(SessionEvent.Start)
        fun discard() { if (g.busy("finish")) return; p.send(SessionEvent.Discard) }
        g.begin("finish"); discard()
        assertTrue("draft not deleted under a running Finish", p.draft); assertEquals(SessionPhase.RUNNING, p.state.phase)
        g.end("finish"); discard(); assertFalse(p.draft)
    }
}
