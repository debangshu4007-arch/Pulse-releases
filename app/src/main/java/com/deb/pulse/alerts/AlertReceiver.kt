package com.deb.pulse.alerts

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

/**
 * Alert notification actions (missed-session reply, Rest day, Not useful) and the exact bedtime alarm. Not exported:
 * only Pulse's own PendingIntents reach it.
 */
class AlertReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_REPLY = "com.deb.pulse.alerts.REPLY"
        const val ACTION_REST = "com.deb.pulse.alerts.REST_DAY"
        const val ACTION_NOT_USEFUL = "com.deb.pulse.alerts.NOT_USEFUL"
        const val ACTION_ALARM = "com.deb.pulse.alerts.ALARM"
        /** Smart Alerts: meal reminder "Skipped it" / "Later" ([EXTRA_KEY] = the reminder's once-key). */
        const val ACTION_SKIP = "com.deb.pulse.alerts.MEAL_SKIP"
        const val ACTION_LATER = "com.deb.pulse.alerts.MEAL_LATER"
        const val ACTION_DISMISS = "com.deb.pulse.alerts.DISMISS"
        const val EXTRA_KEY = "key"
        const val EXTRA_RULE = "rule"
        const val KEY_REASON = "reason"
        val CHOICES = listOf(AlertReason.BUSY, AlertReason.TIRED, AlertReason.SORE, AlertReason.SICK, AlertReason.REST_DAY)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    override fun onReceive(context: Context, intent: Intent) {
        val ctx = context.applicationContext
        val rule = intent.getStringExtra(EXTRA_RULE) ?: MissedSession.id
        val key = intent.getStringExtra(EXTRA_KEY)
        val now = System.currentTimeMillis()
        val store = AlertStore.get(ctx)
        when (intent.action) {
            ACTION_REPLY, ACTION_REST -> {
                val text = if (intent.action == ACTION_REST) AlertReason.REST_DAY.label
                    else RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_REASON)?.toString()
                val reason = AlertReason.parse(text)
                val typed = text?.trim()?.takeIf { reason == AlertReason.OTHER && it.isNotEmpty() }?.take(200)
                store.updateState {
                    Feedback.mark(AlertEngine.reply(it, ReplyEntry(LocalDate.now(), reason, typed, now), rule), rule, key, Outcome.ACTED, now)
                }
                AlertNotifier.cancel(ctx, rule)
            }
            ACTION_NOT_USEFUL -> {
                store.updateState { Feedback.mark(Weights.notUseful(it, rule), rule, key, Outcome.NOT_USEFUL, now) }
                AlertNotifier.cancel(ctx, rule)
            }
            ACTION_DISMISS -> {
                store.updateState { Feedback.mark(it, rule, key, Outcome.DISMISSED, now) }
            }
            ACTION_SKIP -> {
                // an answer, not a dismissal: the reminder was seen and handled
                store.updateState { Feedback.mark(Weights.useful(it, rule), rule, key, Outcome.ACTED, now) }
                AlertNotifier.cancel(ctx, rule)
            }
            ACTION_LATER -> {
                AlertNotifier.cancel(ctx, rule)
                if (key != null) {
                    store.updateState { Feedback.mark(AlertEngine.snooze(it, key, now), rule, key, Outcome.SNOOZED, now) }
                    val pending = goAsync()
                    scope.launch {
                        try { withTimeoutOrNull(9_000) { AlertRunner.rearm(ctx) } } finally { pending.finish() }
                    }
                }
            }
            ACTION_ALARM -> {
                val pending = goAsync()
                scope.launch {
                    try { withTimeoutOrNull(9_000) { AlertRunner.run(ctx, "alarm") } } finally { pending.finish() }
                }
            }
        }
    }
}
