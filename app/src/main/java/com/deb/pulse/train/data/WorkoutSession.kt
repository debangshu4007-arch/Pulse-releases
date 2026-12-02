package com.deb.pulse.train.data

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import com.deb.pulse.train.SessionEffect
import com.deb.pulse.train.SessionEvent
import com.deb.pulse.train.SessionLogic
import com.deb.pulse.train.SessionPhase
import com.deb.pulse.train.SessionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-wide holder of the live-workout [SessionState] that runs [SessionLogic]'s effects on Android: the
 * foreground service, its notifications, the rest timer and the saved draft. Every place that starts, ends or
 * interrupts a workout goes through [dispatch], so a discard or a force quit can't leave a ticking timer or a
 * stale notification behind.
 */
object WorkoutSession {
    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state.asStateFlow()
    val phase get() = _state.value.phase
    val running get() = _state.value.phase == SessionPhase.RUNNING

    fun dispatch(ctx: Context, e: SessionEvent) {
        val effects = synchronized(this) {
            val (s, fx) = SessionLogic.reduce(_state.value, e)
            _state.value = s
            fx
        }
        val app = ctx.applicationContext
        effects.forEach { run(app, it) }
    }

    private fun run(ctx: Context, fx: SessionEffect) {
        when (fx) {
            SessionEffect.START_SERVICE -> WorkoutService.start(ctx)
            SessionEffect.STOP_SERVICE -> runCatching { ctx.stopService(Intent(ctx, WorkoutService::class.java)) }
            SessionEffect.CANCEL_NOTIFICATIONS -> cancelNotifications(ctx)
            SessionEffect.STOP_REST -> RestTimer.skip()
            SessionEffect.DELETE_DRAFT -> TrainRepository.get(ctx).clearActive()
        }
    }

    fun cancelNotifications(ctx: Context) {
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.cancel(WorkoutService.ID_ONGOING); nm.cancel(WorkoutService.ID_REST)
        }
    }

    /** Test hook: reset between JVM tests. */
    internal fun resetForTest() { _state.value = SessionState() }
}
