package com.deb.pulse.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.5 workout lifecycle: discard / finish / background / force quit / process death / resume. [Phone] plays the
 * part of Android: it applies [SessionLogic]'s effects to a fake service, notification, rest timer and draft, so the
 * tests can assert that no stale notification or ticking timer survives a discard or a force quit.
 */
class LifecycleTest {
    private class Phone {
        var state = SessionState()
        var service = false
        var notification = false
        var restRunning = false
        var draft = false
        val log = mutableListOf<SessionEffect>()

        fun send(e: SessionEvent) {
            val (s, fx) = SessionLogic.reduce(state, e)
            state = s
            fx.forEach { apply(it) }
        }

        private fun apply(fx: SessionEffect) {
            log += fx
            when (fx) {
                SessionEffect.START_SERVICE -> { service = true; notification = true }
                SessionEffect.STOP_SERVICE -> { service = false; notification = false }
                SessionEffect.CANCEL_NOTIFICATIONS -> notification = false
                SessionEffect.STOP_REST -> restRunning = false
                SessionEffect.DELETE_DRAFT -> draft = false
            }
        }

        fun startWorkout() { draft = true; send(SessionEvent.Start) }
        fun tickSet() { if (SessionLogic.ticks(state)) restRunning = true }
        /** Process death: memory is gone (fresh state, no timer); the system removes the FGS notification. */
        fun killProcess() { state = SessionState(); service = false; notification = false; restRunning = false }
        fun launch() = send(SessionEvent.DraftLoaded(draft))
        val ticking get() = SessionLogic.ticks(state) || restRunning
        val prompt get() = SessionLogic.asksToResume(state, draft)
    }

    @Test fun startRunsServiceAndNotification() {
        val p = Phone(); p.launch(); p.startWorkout()
        assertEquals(SessionPhase.RUNNING, p.state.phase)
        assertTrue(p.service && p.notification && p.ticking)
    }

    @Test fun discardStopsEverythingImmediately() {
        val p = Phone(); p.launch(); p.startWorkout(); p.tickSet()
        assertTrue(p.restRunning)
        p.send(SessionEvent.Discard)
        assertEquals(SessionPhase.IDLE, p.state.phase)
        assertFalse(p.service); assertFalse(p.notification); assertFalse(p.restRunning); assertFalse(p.draft); assertFalse(p.ticking)
        assertFalse(p.prompt)
    }

    @Test fun discardEffectsIncludeEveryTearDown() {
        val (_, fx) = SessionLogic.reduce(SessionState(SessionPhase.RUNNING), SessionEvent.Discard)
        assertEquals(SessionEffect.entries.toSet() - SessionEffect.START_SERVICE, fx.toSet())
    }

    @Test fun finishEndsLikeDiscard() {
        val p = Phone(); p.launch(); p.startWorkout(); p.tickSet()
        p.send(SessionEvent.Finish)
        assertFalse(p.service || p.notification || p.restRunning || p.draft)
        assertEquals(SessionPhase.IDLE, p.state.phase)
    }

    @Test fun leavingTheAppKeepsTimerAndNotification() {
        val p = Phone(); p.launch(); p.startWorkout(); p.tickSet()
        p.send(SessionEvent.AppBackground)
        assertTrue(p.service && p.notification && p.restRunning && p.ticking)
        // the activity is recreated with the process alive: still running, no prompt
        p.launch()
        assertEquals(SessionPhase.RUNNING, p.state.phase)
        assertFalse(p.prompt)
        assertTrue(p.notification)
    }

    @Test fun swipeFromRecentsStopsServiceKeepsDraft() {
        val p = Phone(); p.launch(); p.startWorkout(); p.tickSet()
        p.send(SessionEvent.TaskRemoved)
        assertEquals(SessionPhase.INTERRUPTED, p.state.phase)
        assertFalse(p.service); assertFalse(p.notification); assertFalse(p.restRunning); assertFalse(p.ticking)
        assertTrue(p.draft)
        // warm start (process survived as cached): prompt, nothing ticking
        p.launch()
        assertTrue(p.prompt); assertFalse(p.ticking); assertFalse(p.notification)
    }

    @Test fun processKillThenLaunchAsksToResume() {
        val p = Phone(); p.launch(); p.startWorkout(); p.tickSet()
        p.killProcess()
        p.launch()
        assertEquals(SessionPhase.INTERRUPTED, p.state.phase)
        assertTrue(p.prompt); assertFalse(p.ticking); assertFalse(p.service); assertFalse(p.notification)
    }

    @Test fun systemRestartOfServiceWithoutSessionStopsIt() {
        val p = Phone(); p.startWorkout(); p.killProcess(); p.launch()
        // e.g. a sticky restart or a late notification action: the service must shut itself down
        p.service = true; p.notification = true
        p.send(SessionEvent.ServiceStarted)
        assertFalse(p.service); assertFalse(p.notification)
        assertEquals(SessionPhase.INTERRUPTED, p.state.phase)
    }

    @Test fun serviceStartWhileRunningIsKept() {
        val p = Phone(); p.launch(); p.startWorkout()
        p.send(SessionEvent.ServiceStarted)
        assertTrue(p.service && p.notification)
    }

    @Test fun resumeRestartsService() {
        val p = Phone(); p.launch(); p.startWorkout(); p.send(SessionEvent.TaskRemoved); p.launch()
        p.send(SessionEvent.Resume)
        assertEquals(SessionPhase.RUNNING, p.state.phase)
        assertTrue(p.service && p.notification && p.ticking && p.draft)
        assertFalse(p.prompt)
    }

    @Test fun discardFromPromptDeletesDraft() {
        val p = Phone(); p.launch(); p.startWorkout(); p.killProcess(); p.launch()
        p.send(SessionEvent.Discard)
        assertFalse(p.draft || p.prompt || p.service || p.notification || p.ticking)
    }

    @Test fun ensureServiceOnlyWhenRunning() {
        val p = Phone(); p.launch(); p.startWorkout(); p.killProcess(); p.launch()
        p.send(SessionEvent.EnsureService)
        assertFalse(p.service) // an interrupted draft never brings the notification back by itself
        p.send(SessionEvent.Resume); p.send(SessionEvent.Discard); p.send(SessionEvent.EnsureService)
        assertFalse(p.service)
    }

    @Test fun cannotStartSecondWorkoutOverInterruptedDraft() {
        val p = Phone(); p.launch(); p.startWorkout(); p.killProcess(); p.launch()
        p.send(SessionEvent.Start)
        assertEquals(SessionPhase.INTERRUPTED, p.state.phase)
        assertFalse(p.service)
    }

    @Test fun noDraftAtLaunchCleansStaleNotifications() {
        val p = Phone(); p.notification = true // e.g. a leftover "Rest over" alert
        p.launch()
        assertEquals(SessionPhase.IDLE, p.state.phase)
        assertFalse(p.notification)
    }

    @Test fun noStartServiceAfterDiscardInAnySequence() {
        // Random event sequences: after Discard/Finish, nothing but Start/Resume may bring the service back,
        // and an INTERRUPTED session never ticks.
        val events = listOf(SessionEvent.AppBackground, SessionEvent.TaskRemoved, SessionEvent.EnsureService, SessionEvent.ServiceStarted,
            SessionEvent.DraftLoaded(true), SessionEvent.DraftLoaded(false), SessionEvent.Discard, SessionEvent.Finish, SessionEvent.Resume, SessionEvent.Start)
        val rnd = java.util.Random(7)
        repeat(400) {
            var s = SessionState()
            var ended = true
            repeat(12) {
                val e = events[rnd.nextInt(events.size)]
                val (n, fx) = SessionLogic.reduce(s, e)
                if (SessionEffect.START_SERVICE in fx) assertTrue("start only on Start/Resume/Ensure while running: $e", e == SessionEvent.Start || e == SessionEvent.Resume || (e == SessionEvent.EnsureService && n.phase == SessionPhase.RUNNING))
                if (e == SessionEvent.Discard || e == SessionEvent.Finish) { assertEquals(SessionPhase.IDLE, n.phase); ended = true }
                if (e == SessionEvent.EnsureService && ended && n.phase == SessionPhase.IDLE) assertFalse(SessionEffect.START_SERVICE in fx)
                if (n.phase == SessionPhase.INTERRUPTED) assertFalse(SessionLogic.ticks(n))
                if (n.phase == SessionPhase.RUNNING) ended = false
                s = n
            }
        }
    }
}
