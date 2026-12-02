package com.deb.pulse.data.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.deb.pulse.data.HealthConnectRepository
import com.deb.pulse.data.Refresher
import com.deb.pulse.data.Stores
import java.time.Duration
import kotlinx.coroutines.flow.first
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** v0.8.2: Settings → Data → Background sync. */
enum class SyncInterval(val hours: Int, val label: String, val flexMinutes: Long) {
    HOUR(1, "Every hour", 15), FOUR(4, "Every 4 hours", 30), EIGHT(8, "Every 8 hours", 60), DAY(24, "Daily", 120);

    companion object {
        val DEFAULT = HOUR
        fun ofHours(h: Int?): SyncInterval = entries.firstOrNull { it.hours == h } ?: DEFAULT
    }
}

/** WorkManager calls the scheduler needs (a fake in tests). */
interface WorkOps {
    fun cancelUnique(name: String)
    fun enqueuePeriodic(name: String, policy: ExistingPeriodicWorkPolicy, request: PeriodicWorkRequest)
}

class WorkManagerOps(private val wm: WorkManager) : WorkOps {
    override fun cancelUnique(name: String) { wm.cancelUniqueWork(name) }
    override fun enqueuePeriodic(name: String, policy: ExistingPeriodicWorkPolicy, request: PeriodicWorkRequest) {
        wm.enqueueUniquePeriodicWork(name, policy, request)
    }
}

object SyncScheduler {
    const val WORK = "pulse-sync"
    /** v0.3–v0.8.1's once-a-day job (replaced). */
    const val LEGACY_WORK = "daily-refresh"

    /** Battery not low; no network needed (Health Connect is on the phone; the cloud step just reports offline). */
    fun constraints(): Constraints = Constraints.Builder().setRequiresBatteryNotLow(true).build()

    fun request(i: SyncInterval, now: ZonedDateTime = ZonedDateTime.now()): PeriodicWorkRequest {
        val b = PeriodicWorkRequestBuilder<SyncWorker>(i.hours.toLong(), TimeUnit.HOURS, i.flexMinutes, TimeUnit.MINUTES)
            .setConstraints(constraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .addTag(WORK)
        if (i == SyncInterval.DAY) {
            // Daily keeps the old timing: after a typical wake-up + band sync (~09:30).
            var next = now.withHour(9).withMinute(30).withSecond(0)
            if (next.isBefore(now)) next = next.plusDays(1)
            b.setInitialDelay(Duration.between(now, next).toMinutes(), TimeUnit.MINUTES)
        }
        return b.build()
    }

    /** v1.1.1: the extra early-morning read (so last night is in Pulse before it's opened). */
    const val MORNING_WORK = "pulse-sync-morning"
    const val MORNING_HOUR = 6
    const val MORNING_MINUTE = 15
    /** A background run within this many minutes of the last completed sync is skipped (hourly + morning overlap). */
    const val SKIP_IF_SYNCED_MIN = 10L

    /** Next [MORNING_HOUR]:[MORNING_MINUTE] local strictly after [now] (today's when still ahead, else tomorrow's). */
    fun nextMorning(now: ZonedDateTime): ZonedDateTime {
        var next = now.withHour(MORNING_HOUR).withMinute(MORNING_MINUTE).withSecond(0).withNano(0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        return next
    }

    /**
     * Daily at ~06:15 (no flex: WorkManager starts it at the first chance after the delay, in a Doze maintenance window
     * at the latest). Enqueued with KEEP: re-applying on every app open must not push the first run further out.
     */
    fun morningRequest(now: ZonedDateTime = ZonedDateTime.now()): PeriodicWorkRequest =
        PeriodicWorkRequestBuilder<SyncWorker>(24, TimeUnit.HOURS)
            .setConstraints(constraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .setInitialDelay(Duration.between(now, nextMorning(now)).toMinutes(), TimeUnit.MINUTES)
            .addTag(WORK).addTag(MORNING_WORK)
            .build()

    /** True when the last completed sync is recent enough that a background run would only repeat it. */
    fun recentlySynced(lastSyncAtMs: Long?, nowMs: Long = System.currentTimeMillis()): Boolean =
        lastSyncAtMs != null && nowMs - lastSyncAtMs in 0 until SKIP_IF_SYNCED_MIN * 60_000

    /** (Re)schedules the periodic sync. UPDATE keeps the running schedule when nothing changed and replaces the interval when it did. */
    fun apply(ops: WorkOps, i: SyncInterval, now: ZonedDateTime = ZonedDateTime.now()) {
        ops.cancelUnique(LEGACY_WORK)
        ops.enqueuePeriodic(WORK, ExistingPeriodicWorkPolicy.UPDATE, request(i, now))
        ops.enqueuePeriodic(MORNING_WORK, ExistingPeriodicWorkPolicy.KEEP, morningRequest(now))
    }

    suspend fun ensure(ctx: Context) {
        val i = Stores(ctx).currentSettings().syncInterval
        runCatching { apply(WorkManagerOps(WorkManager.getInstance(ctx)), i) }
    }
}

/**
 * The periodic background sync. Health Connect reads in the background need READ_HEALTH_DATA_IN_BACKGROUND: without
 * it the Health Connect part is skipped (it would only fail with SecurityException and overwrite Data check with
 * misleading "no access" results) and only the Google Health cloud syncs; the next app open reads Health Connect.
 */
open class SyncWorker(ctx: android.content.Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        // v0.9: retry Pulse log writes/deletes to Health Connect that failed or waited for a permission (never throws).
        runCatching { com.deb.pulse.data.hcwrite.HcLogWriter.get(applicationContext).syncPending() }
        val stores = Stores(applicationContext)
        val st = stores.currentSettings()
        if (st.demoMode) return Result.success()
        // v1.1.1: the hourly and the early-morning job can land together (or right after an app-open sync): skip the repeat.
        if (SyncScheduler.recentlySynced(runCatching { stores.syncStatus.first().lastSyncAt?.toEpochMilli() }.getOrNull())) {
            stores.markBackground("skipped: synced a moment ago")
            return Result.success()
        }
        val repo = HealthConnectRepository(applicationContext)
        val hcAvail = st.sourceMode.usesHc && runCatching { HealthConnectRepository.availability(applicationContext) }.getOrNull() == com.deb.pulse.data.HcAvailability.AVAILABLE
        val (granted, _) = if (hcAvail) repo.grantedPermissionsOrNull() else (null to null)
        val hcBackground = granted != null && HealthConnectRepository.PERM_BACKGROUND in granted
        if (!hcBackground && !st.cloudOn) {
            stores.markBackground(if (hcAvail) "skipped: background access not allowed" else "skipped: Health Connect unavailable")
            return Result.success()
        }
        val r = Refresher(applicationContext).refresh(trigger = Refresher.Trigger.BACKGROUND, allowHc = hcBackground)
        stores.markBackground(when {
            r.isFailure -> "failed: ${r.exceptionOrNull()?.javaClass?.simpleName}"
            !hcBackground -> "cloud only (no background access to Health Connect)"
            else -> "ok"
        })
        return if (r.isSuccess) Result.success() else Result.retry()
    }
}
