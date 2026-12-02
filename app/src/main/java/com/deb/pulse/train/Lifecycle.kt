package com.deb.pulse.train

/**
 * v0.5: lifecycle of the live-workout session as a pure state machine (no Android), so the rules can be unit-tested.
 *
 * - **RUNNING**: a workout is in progress in this process; the foreground service shows the ongoing notification
 *   (elapsed time / rest countdown). Leaving the app normally keeps it running.
 * - **INTERRUPTED**: an unfinished workout draft exists, but its session was cut off: Pulse was swiped from recents
 *   (onTaskRemoved) or the process was killed. Nothing ticks and no notification is shown; the app asks
 *   "Resume workout / Discard" on the next launch.
 * - **IDLE**: no workout.
 *
 * Discard and Finish always end in IDLE with the rest timer cleared, the service stopped, every workout
 * notification cancelled and the draft deleted (Finish saves the workout first).
 */
enum class SessionPhase { IDLE, RUNNING, INTERRUPTED }

data class SessionState(val phase: SessionPhase = SessionPhase.IDLE)

sealed interface SessionEvent {
    /** The process loaded the saved draft from disk (once per process start). */
    data class DraftLoaded(val exists: Boolean) : SessionEvent
    /** A new workout was started (empty or from a routine). */
    data object Start : SessionEvent
    /** The user chose "Resume workout" on the prompt. */
    data object Resume : SessionEvent
    data object Discard : SessionEvent
    data object Finish : SessionEvent
    /** The app went to the background (home button, another app, screen off). */
    data object AppBackground : SessionEvent
    /** Pulse was swiped away from recents (Service.onTaskRemoved). */
    data object TaskRemoved : SessionEvent
    /** The live screen asked for the service (e.g. after notification permission was granted). */
    data object EnsureService : SessionEvent
    /** WorkoutService.onStartCommand ran (also covers a system restart of the service). */
    data object ServiceStarted : SessionEvent
}

enum class SessionEffect { START_SERVICE, STOP_SERVICE, CANCEL_NOTIFICATIONS, STOP_REST, DELETE_DRAFT }

object SessionLogic {
    private val TEAR_DOWN = listOf(SessionEffect.STOP_REST, SessionEffect.STOP_SERVICE, SessionEffect.CANCEL_NOTIFICATIONS)

    fun reduce(s: SessionState, e: SessionEvent): Pair<SessionState, List<SessionEffect>> = when (e) {
        is SessionEvent.DraftLoaded -> when {
            s.phase != SessionPhase.IDLE -> s to emptyList() // a recreated screen must never demote a running workout
            // A draft at process start means the last session never finished: no ghost timer, ask instead.
            e.exists -> SessionState(SessionPhase.INTERRUPTED) to TEAR_DOWN
            else -> s to listOf(SessionEffect.STOP_SERVICE, SessionEffect.CANCEL_NOTIFICATIONS)
        }
        SessionEvent.Start -> if (s.phase == SessionPhase.IDLE) SessionState(SessionPhase.RUNNING) to listOf(SessionEffect.START_SERVICE) else s to emptyList()
        SessionEvent.Resume -> if (s.phase == SessionPhase.INTERRUPTED) SessionState(SessionPhase.RUNNING) to listOf(SessionEffect.START_SERVICE) else s to emptyList()
        SessionEvent.Discard, SessionEvent.Finish -> SessionState(SessionPhase.IDLE) to TEAR_DOWN + SessionEffect.DELETE_DRAFT
        SessionEvent.AppBackground -> s to emptyList()
        SessionEvent.TaskRemoved -> if (s.phase == SessionPhase.RUNNING) SessionState(SessionPhase.INTERRUPTED) to TEAR_DOWN else s to listOf(SessionEffect.STOP_SERVICE, SessionEffect.CANCEL_NOTIFICATIONS)
        SessionEvent.EnsureService -> s to if (s.phase == SessionPhase.RUNNING) listOf(SessionEffect.START_SERVICE) else emptyList()
        SessionEvent.ServiceStarted -> s to if (s.phase == SessionPhase.RUNNING) emptyList() else listOf(SessionEffect.STOP_SERVICE, SessionEffect.CANCEL_NOTIFICATIONS)
    }

    /** Whether the elapsed clock / rest countdown may tick on screen. */
    fun ticks(s: SessionState) = s.phase == SessionPhase.RUNNING
    /** Whether the "Resume workout / Discard" prompt is shown. */
    fun asksToResume(s: SessionState, hasDraft: Boolean) = s.phase == SessionPhase.INTERRUPTED && hasDraft
}

/**
 * v1.0: keys that must not run twice at once: Finish (a double tap used to save + post-process twice, so two
 * Health Connect writes) and each workout's post-process (HR strain + the HC write). [begin] returns false while
 * the key is already running. Discard is refused while a Finish is saving, so the two can't race on the draft.
 */
class OnceGate {
    private val running = HashSet<String>()
    @Synchronized fun begin(key: String): Boolean = running.add(key)
    @Synchronized fun end(key: String) { running.remove(key) }
    @Synchronized fun busy(key: String): Boolean = key in running
}
