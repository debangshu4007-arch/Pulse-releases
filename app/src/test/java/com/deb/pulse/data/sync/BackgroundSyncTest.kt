package com.deb.pulse.data.sync

import androidx.work.ExistingPeriodicWorkPolicy
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.RecoveryResult
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.score.SleepResult
import com.deb.pulse.score.StrainResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** v1.1.1 (roadmap/v1.1.1/sync.md): early-morning background read and the "today's data hasn't arrived" check. */
class BackgroundSyncTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(h: Int, m: Int = 0, day: Int = 30) = ZonedDateTime.of(2026, 10, day, h, m, 0, 0, zone)

    private fun score(date: LocalDate, inBed: Double = 450.0, rec: RecoveryStatus = RecoveryStatus.OK) = DailyScore(
        date = date,
        recovery = RecoveryResult(if (rec == RecoveryStatus.OK) 70 else null, rec, true, null, null, null, null, 20, null, null, null, null),
        strain = StrainResult(5.0, 10.0, 10.0, listOf(0.0, 0.0, 0.0, 0.0, 0.0), null, null, 0.0),
        sleep = SleepResult(80, 450.0, inBed * 0.9, inBed, null, null, null, null, 0.0, 60.0, 90.0, 200.0, 20.0, null, null, true),
        restingHr = 55.0, restingHrEstimated = false, hrvRmssd = 50.0, respRate = null, spo2 = null, steps = 1000, activeKcal = null, exerciseMin = null,
    )

    // ---------------------------------------------------------------- scheduling

    @Test fun morningJobIsDailyBatteryAwareAndNeedsNoNetwork() {
        val req = SyncScheduler.morningRequest(at(22))
        assertEquals(TimeUnit.HOURS.toMillis(24), req.workSpec.intervalDuration)
        assertTrue(req.workSpec.constraints.requiresBatteryNotLow())
        assertEquals(androidx.work.NetworkType.NOT_REQUIRED, req.workSpec.constraints.requiredNetworkType)
        assertEquals(SyncWorker::class.java.name, req.workSpec.workerClassName)
        assertTrue(SyncScheduler.MORNING_WORK in req.tags)
    }

    @Test fun morningJobStartsAtQuarterPastSix() {
        // 22:00 → 06:15 tomorrow = 8 h 15 min
        assertEquals(TimeUnit.MINUTES.toMillis(8 * 60 + 15), SyncScheduler.morningRequest(at(22)).workSpec.initialDelay)
        // 05:00 → 06:15 today
        assertEquals(TimeUnit.MINUTES.toMillis(75), SyncScheduler.morningRequest(at(5)).workSpec.initialDelay)
        // exactly 06:15 → tomorrow
        assertEquals(at(6, 15, 31), SyncScheduler.nextMorning(at(6, 15)))
        assertEquals(at(6, 15, 30), SyncScheduler.nextMorning(at(0, 1)))
    }

    @Test fun morningJobIsKeptSoReopeningTheAppDoesNotPushItBack() {
        val ops = SyncSettingsTest.FakeOps()
        SyncScheduler.apply(ops, SyncInterval.HOUR, at(9))
        val morning = ops.enqueued.single { it.first == SyncScheduler.MORNING_WORK }
        assertEquals(ExistingPeriodicWorkPolicy.KEEP, morning.second)
        assertEquals(ExistingPeriodicWorkPolicy.UPDATE, ops.enqueued.single { it.first == SyncScheduler.WORK }.second)
    }

    @Test fun backgroundRunRightAfterASyncIsSkipped() {
        val now = 10_000_000_000L
        assertTrue(SyncScheduler.recentlySynced(now - 60_000, now))
        assertFalse(SyncScheduler.recentlySynced(now - 11 * 60_000, now))
        assertFalse(SyncScheduler.recentlySynced(null, now))
        assertFalse(SyncScheduler.recentlySynced(now + 60_000, now)) // clock moved back: don't skip
    }

    // ---------------------------------------------------------------- stale detection

    @Test fun morningWithoutTodaysSleepShowsTheBanner() {
        val yesterday = score(at(8).toLocalDate().minusDays(1))
        val s = StaleData.check(at(8), yesterday, at(23, 0, 29).toInstant(), hasHistory = true)
        assertEquals(StaleData.Kind.MISSING_TODAY, s?.kind)
    }

    @Test fun todaysScoreWithoutSleepOrRecoveryStillCountsAsMissing() {
        val d = at(9).toLocalDate()
        assertEquals(StaleData.Kind.MISSING_TODAY, StaleData.check(at(9), score(d, inBed = 0.0), null, true)?.kind)
        assertEquals(StaleData.Kind.MISSING_TODAY, StaleData.check(at(9), score(d, rec = RecoveryStatus.NO_DATA), null, true)?.kind)
        // calibrating recovery is a real answer, not missing data
        assertNull(StaleData.check(at(9), score(d, rec = RecoveryStatus.CALIBRATING), at(8, 50).toInstant(), true))
    }

    @Test fun nothingBeforeFiveDemoRefreshingOrFirstInstall() {
        val yesterday = score(at(8).toLocalDate().minusDays(1))
        assertNull(StaleData.check(at(4, 59), yesterday, null, true))
        assertNull(StaleData.check(at(8), yesterday, null, true, demo = true))
        assertNull(StaleData.check(at(8), yesterday, null, true, refreshing = true))
        assertNull(StaleData.check(at(8), null, null, hasHistory = false))
    }

    @Test fun oldDataInTheDaytimeIsStale() {
        val d = at(15).toLocalDate()
        assertEquals(StaleData.Kind.STALE, StaleData.check(at(15), score(d), at(8).toInstant(), true)?.kind)
        assertNull(StaleData.check(at(15), score(d), at(10).toInstant(), true)) // 5 h: fine
        assertNull(StaleData.check(at(23, 30), score(d), at(8).toInstant(), true)) // late night: not judged
        assertNull(StaleData.check(at(15), score(d), null, true)) // unknown newest: no stale claim
    }

    // ---------------------------------------------------------------- pull-to-refresh feedback

    @Test fun refreshNoticeReportsPendingRecoveryAndNoNewData() {
        val today = at(9).toLocalDate()
        val yesterdayScore = score(today.minusDays(1))
        val todayNoRecovery = score(today, rec = RecoveryStatus.NO_DATA)
        val todayReady = score(today)
        val sampleTime = at(7, 30).toInstant()

        // Demo mode, sync error, or fresh incoming data stay silent.
        assertNull(RefreshNotice.evaluate(demo = true, hasError = false, hasNewData = false, todayScore = yesterdayScore, today = today, newestData = sampleTime, trackerLabel = "Google Health"))
        assertNull(RefreshNotice.evaluate(demo = false, hasError = true, hasNewData = false, todayScore = yesterdayScore, today = today, newestData = sampleTime, trackerLabel = "Google Health"))
        assertNull(RefreshNotice.evaluate(demo = false, hasError = false, hasNewData = true, todayScore = todayReady, today = today, newestData = sampleTime, trackerLabel = "Google Health"))

        // Missing today's recovery (or today has NO_DATA) with no new sync -> RECOVERY_PENDING.
        val pendingWithApp = RefreshNotice.evaluate(demo = false, hasError = false, hasNewData = false, todayScore = yesterdayScore, today = today, newestData = sampleTime, trackerLabel = "Fitbit")!!
        assertEquals(RefreshNotice.Kind.RECOVERY_PENDING, pendingWithApp.kind)
        assertTrue(pendingWithApp.body.contains("Fitbit"))

        val pendingNoApp = RefreshNotice.evaluate(demo = false, hasError = false, hasNewData = false, todayScore = todayNoRecovery, today = today, newestData = null, trackerLabel = null)!!
        assertEquals(RefreshNotice.Kind.RECOVERY_PENDING, pendingNoApp.kind)
        assertTrue(pendingNoApp.body.contains("Health Connect"))

        // Today's recovery exists, pull found nothing new -> NO_NEW_DATA.
        val noNew = RefreshNotice.evaluate(demo = false, hasError = false, hasNewData = false, todayScore = todayReady, today = today, newestData = sampleTime, trackerLabel = "Google Health", newestText = { "30 Oct 07:30" })!!
        assertEquals(RefreshNotice.Kind.NO_NEW_DATA, noNew.kind)
        assertTrue(noNew.body.contains("30 Oct 07:30"))
    }
}
