package com.deb.pulse.data.sync

import androidx.test.core.app.ApplicationProvider
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import com.deb.pulse.data.Stores
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** v0.8.2: the sync interval persists, and the scheduler replaces the old daily job with the chosen period. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncSettingsTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    class FakeOps : WorkOps {
        val cancelled = mutableListOf<String>()
        val enqueued = mutableListOf<Triple<String, ExistingPeriodicWorkPolicy, PeriodicWorkRequest>>()
        override fun cancelUnique(name: String) { cancelled += name }
        override fun enqueuePeriodic(name: String, policy: ExistingPeriodicWorkPolicy, request: PeriodicWorkRequest) { enqueued += Triple(name, policy, request) }
    }

    @Test fun intervalDefaultsToHourlyAndPersists() = runBlocking {
        val s = Stores(app)
        assertEquals(SyncInterval.HOUR, s.currentSettings().syncInterval)
        s.setSyncInterval(SyncInterval.EIGHT)
        assertEquals(SyncInterval.EIGHT, Stores(app).currentSettings().syncInterval)
        s.setSyncInterval(SyncInterval.DAY)
        assertEquals(SyncInterval.DAY, Stores(app).currentSettings().syncInterval)
        assertEquals(SyncInterval.HOUR, SyncInterval.ofHours(null))
        assertEquals(SyncInterval.HOUR, SyncInterval.ofHours(3))
    }

    @Test fun lastSyncIsRecorded() = runBlocking {
        val s = Stores(app)
        s.markSynced("background", 1_000L)
        s.markBackground("ok", 2_000L)
        val st = s.syncStatus.first()
        assertEquals(1_000L, st.lastSyncAt!!.toEpochMilli()); assertEquals("background", st.lastSyncHow)
        assertEquals("ok", st.lastBgResult)
    }

    @Test fun schedulerUsesTheChosenIntervalAndCancelsTheLegacyJob() {
        for (i in SyncInterval.entries) {
            val ops = FakeOps()
            SyncScheduler.apply(ops, i)
            assertEquals(listOf(SyncScheduler.LEGACY_WORK), ops.cancelled)
            assertEquals(listOf(SyncScheduler.WORK, SyncScheduler.MORNING_WORK), ops.enqueued.map { it.first })
            val (name, policy, req) = ops.enqueued.first()
            assertEquals(SyncScheduler.WORK, name)
            assertEquals(ExistingPeriodicWorkPolicy.UPDATE, policy)
            assertEquals(TimeUnit.HOURS.toMillis(i.hours.toLong()), req.workSpec.intervalDuration)
            assertEquals(TimeUnit.MINUTES.toMillis(i.flexMinutes), req.workSpec.flexDuration)
            assertTrue(req.workSpec.constraints.requiresBatteryNotLow())
            assertEquals(SyncWorker::class.java.name, req.workSpec.workerClassName)
        }
    }

    @Test fun dailyStartsAtHalfPastNine() {
        val now = ZonedDateTime.of(2026, 10, 28, 7, 0, 0, 0, ZoneId.of("Asia/Kolkata"))
        val req = SyncScheduler.request(SyncInterval.DAY, now)
        assertEquals(TimeUnit.MINUTES.toMillis(150), req.workSpec.initialDelay)
        assertEquals(0L, SyncScheduler.request(SyncInterval.HOUR, now).workSpec.initialDelay)
    }
}
