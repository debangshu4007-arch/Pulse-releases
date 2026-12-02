package com.deb.pulse.alerts

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.deb.pulse.data.sync.WorkManagerOps
import com.deb.pulse.data.sync.WorkOps
import java.util.concurrent.TimeUnit

/**
 * Scheduling (PLAN.md › Engine): a unique periodic WorkManager job every 15 min (the platform minimum) evaluates every
 * rule, plus one AlarmManager alarm for the next bedtime alert (wind-down / up-late) so it lands on time.
 * Exact when SCHEDULE_EXACT_ALARM is granted (Android 12+ asks the user; Settings › Alerts has the button); otherwise
 * an inexact allow-while-idle alarm, and the 15-min job still catches the alert inside its 40-min window.
 * Reuses the sync's [WorkOps] so the enqueue is unit-tested with a fake.
 */
object AlertScheduler {
    const val WORK = "pulse-alerts"
    const val PERIOD_MIN = 15L
    private const val ALARM_RC = 7390

    fun request(): PeriodicWorkRequest = PeriodicWorkRequestBuilder<AlertWorker>(PERIOD_MIN, TimeUnit.MINUTES).addTag(WORK).build()

    /** KEEP: re-applying on every app open must not restart the 15-min clock. Off → the job is cancelled. */
    fun apply(ops: WorkOps, enabled: Boolean) {
        if (enabled) ops.enqueuePeriodic(WORK, ExistingPeriodicWorkPolicy.KEEP, request()) else ops.cancelUnique(WORK)
    }

    fun ensure(ctx: Context) {
        val s = AlertStore.get(ctx).settings.value
        runCatching { apply(WorkManagerOps(WorkManager.getInstance(ctx)), s.enabled) }
        if (s.enabled) AlertNotifier.ensureChannels(ctx) else arm(ctx, null)
    }

    fun canExact(ctx: Context): Boolean = Build.VERSION.SDK_INT < 31 ||
        (ctx.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() ?: false)

    /** System page where the user allows exact alarms for Pulse (Android 12+), else null. */
    fun exactSettingsIntent(ctx: Context): Intent? = if (Build.VERSION.SDK_INT >= 31)
        Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${ctx.packageName}")) else null

    private fun pending(ctx: Context): PendingIntent = PendingIntent.getBroadcast(ctx, ALARM_RC,
        Intent(ctx, AlertReceiver::class.java).setAction(AlertReceiver.ACTION_ALARM), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Sets (or with null clears) the one bedtime alarm. */
    fun arm(ctx: Context, atMs: Long?) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = pending(ctx)
        if (atMs == null) { runCatching { am.cancel(pi) }; return }
        val exact = canExact(ctx) && runCatching { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi) }.isSuccess
        if (!exact) runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, pi) }
    }
}

/** The 15-minute evaluation. Never retries: a missed run is simply the next run. */
class AlertWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        runCatching { AlertRunner.run(applicationContext, "periodic") }
        return Result.success()
    }
}
