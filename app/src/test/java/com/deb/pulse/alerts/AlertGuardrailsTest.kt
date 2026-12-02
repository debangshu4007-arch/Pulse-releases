package com.deb.pulse.alerts

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequest
import com.deb.pulse.data.sync.WorkOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/** v1.3 alerts (roadmap/v1.3/alerts.md): guardrails (master, category, cap, quiet hours, cooldown, weights), alarm, codec, scheduler. */
class AlertGuardrailsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val sat = LocalDate.of(2026, 10, 31)
    private fun at(h: Int, m: Int = 0, d: LocalDate = sat) = ZonedDateTime.of(d.atTime(h, m), zone)
    private fun ms(z: ZonedDateTime) = z.toInstant().toEpochMilli()
    private val slot9 = mapOf(DayOfWeek.SATURDAY to WorkoutSlot(DayOfWeek.SATURDAY, 9 * 60, 4, 4))
    private val sleep = SleepWindow(23 * 60 + 30, 7 * 60, 10)
    private val routine = Routine(slots = slot9, sleep = sleep)
    private fun missedAt(now: ZonedDateTime) = AlertInputs(now = now, routine = routine)

    @Test fun firesWhenNothingBlocks() {
        val d = AlertEngine.decide(missedAt(at(11)), AlertSettings(), AlertState())
        assertEquals("missed_session", d.fire?.ruleId)
    }

    @Test fun masterAndCategoryToggles() {
        assertNull(AlertEngine.decide(missedAt(at(11)), AlertSettings(enabled = false), AlertState()).fire)
        val d = AlertEngine.decide(missedAt(at(11)), AlertSettings(off = setOf(AlertCategory.NUDGES)), AlertState())
        assertNull(d.fire)
        assertEquals("category off", d.skipped["missed_session"])
    }

    @Test fun dailyCapCountsTodayOnly() {
        val today3 = AlertState(fired = (1..3).map { Fired("x$it", "k$it", ms(at(7 + it))) })
        val d = AlertEngine.decide(missedAt(at(11)), AlertSettings(), today3)
        assertNull(d.fire); assertEquals("daily cap", d.skipped["missed_session"])
        assertNotNull(AlertEngine.decide(missedAt(at(11)), AlertSettings(dailyCap = 4), today3).fire)
        val yesterday = AlertState(fired = (1..3).map { Fired("x$it", "k$it", ms(at(10 + it, d = sat.minusDays(1)))) })
        assertNotNull(AlertEngine.decide(missedAt(at(11)), AlertSettings(), yesterday).fire)
    }

    @Test fun capDefaultsToThreeAndIsClamped() {
        assertEquals(3, AlertSettings().dailyCap)
        assertEquals(6, AlertCodec.settings("""{"cap":40}""").dailyCap)
        assertEquals(1, AlertCodec.settings("""{"cap":0}""").dailyCap)
    }

    @Test fun quietHoursFromSleepWindowWithWrap() {
        assertEquals((23 * 60 + 30) to (7 * 60), AlertEngine.quietHours(AlertSettings(), routine))
        assertEquals((23 * 60) to (7 * 60), AlertEngine.quietHours(AlertSettings(), Routine())) // no sleep data → 23:00–07:00
        assertEquals((22 * 60) to (6 * 60), AlertEngine.quietHours(AlertSettings(quietAuto = false, quietStartMin = 22 * 60, quietEndMin = 6 * 60), routine))
        assertTrue(AlertEngine.inQuiet(23 * 60 + 45, 23 * 60 + 30, 7 * 60))
        assertTrue(AlertEngine.inQuiet(3 * 60, 23 * 60 + 30, 7 * 60))
        assertFalse(AlertEngine.inQuiet(7 * 60, 23 * 60 + 30, 7 * 60))
        assertTrue(AlertEngine.inQuiet(14 * 60, 13 * 60, 15 * 60))
        assertFalse(AlertEngine.inQuiet(12 * 60, 13 * 60, 15 * 60))
    }

    @Test fun quietHoursHoldBackAllButTheLateNightNudge() {
        // a stale-data alert at 02:00 is held back
        val now = at(2, 0, sat.plusDays(1))
        val stale = AlertInputs(now = now, routine = routine, lastSyncAt = ms(now) - 20 * 3_600_000)
        assertEquals("quiet hours", AlertEngine.decide(stale, AlertSettings(), AlertState()).skipped["stale_data"])
        // up-late after a short night is exempt (it's about the late hour)
        val late = AlertInputs(now = at(0, 45, sat.plusDays(1)), routine = routine.copy(lastNightAsleepMin = 300.0))
        assertEquals("up_late", AlertEngine.decide(late, AlertSettings(), AlertState()).fire?.ruleId)
        // a user-set quiet window applies to daytime rules too
        assertEquals("quiet hours", AlertEngine.decide(missedAt(at(11)), AlertSettings(quietAuto = false, quietStartMin = 10 * 60, quietEndMin = 12 * 60), AlertState()).skipped["missed_session"])
    }

    @Test fun onceKeyAndCooldown() {
        val now = at(11)
        val sent = AlertState(fired = listOf(Fired("missed_session", "missed:2026-10-31", ms(at(10, 30)))))
        assertEquals("already sent", AlertEngine.decide(missedAt(now), AlertSettings(), sent).skipped["missed_session"])
        // a different event of the same rule inside its cooldown (missed session: 20 h)
        val yesterdayLate = AlertState(fired = listOf(Fired("missed_session", "missed:2026-10-30", ms(at(16, d = sat.minusDays(1))))))
        assertEquals("cooldown", AlertEngine.decide(missedAt(at(10, 45)), AlertSettings(), yesterdayLate).skipped["missed_session"])
        assertEquals("missed_session", AlertEngine.decide(missedAt(at(12, 5)), AlertSettings(), yesterdayLate).fire?.ruleId)
    }

    @Test fun notUsefulLowersWeightUntilMuted() {
        var s = AlertState()
        s = Weights.notUseful(s, "missed_session"); assertEquals(0.6, s.weight("missed_session"), 1e-9); assertFalse(s.muted("missed_session"))
        s = Weights.notUseful(s, "missed_session"); assertEquals(0.36, s.weight("missed_session"), 1e-9); assertFalse(s.muted("missed_session"))
        s = Weights.notUseful(s, "missed_session"); assertTrue(s.muted("missed_session"))
        assertEquals("muted", AlertEngine.decide(missedAt(at(11)), AlertSettings(), s).skipped["missed_session"])
        repeat(10) { s = Weights.notUseful(s, "missed_session") }
        assertEquals(Weights.FLOOR, s.weight("missed_session"), 1e-9)
        assertFalse(Weights.reset(s, "missed_session").muted("missed_session"))
        // a reply nudges it back up (capped at 1)
        assertEquals(1.0, Weights.useful(AlertState(), "missed_session").weight("missed_session"), 1e-9)
    }

    @Test fun priorityTimesWeightPicksOneAndHoldsTheRest() {
        // 19:30: fuel gap (50) and stale data (30) both due
        val now = at(19, 30)
        val i = AlertInputs(now = now, routine = routine.copy(fuel = FuelPace(40.0, 130.0, 900.0, 2400.0, 1, 5)), lastSyncAt = ms(now) - 13 * 3_600_000)
        val d = AlertEngine.decide(i, AlertSettings(), AlertState())
        assertEquals("fuel_gap", d.fire?.ruleId)
        assertEquals("one per run", d.skipped["stale_data"])
        // fuel gap marked not useful twice → 50 × 0.36 = 18 < 30 → stale data wins
        val w = Weights.notUseful(Weights.notUseful(AlertState(), "fuel_gap"), "fuel_gap")
        assertEquals("stale_data", AlertEngine.decide(i, AlertSettings(), w).fire?.ruleId)
    }

    @Test fun recordPrunesOldHistoryAndReplyKeepsOnePerDay() {
        val old = AlertState(fired = listOf(Fired("a", "a1", ms(at(9, d = sat.minusDays(20))))))
        val c = Candidate("wins", AlertCategory.WINS, 40, "t", "b", "pr:1")
        val s = AlertEngine.record(old, c, ms(at(9)))
        assertEquals(listOf("pr:1"), s.fired.map { it.key })
        var r = AlertEngine.reply(AlertState(), ReplyEntry(sat, AlertReason.TIRED))
        r = AlertEngine.reply(r, ReplyEntry(sat, AlertReason.REST_DAY))
        assertEquals(listOf(AlertReason.REST_DAY), r.replies.map { it.reason })
    }

    @Test fun nextAlarmIsTonightsWindDownThenUpLate() {
        val i = AlertInputs(now = at(18), routine = routine.copy(lastNightAsleepMin = 300.0), targetBedMin = 23 * 60)
        assertEquals(ms(at(22, 15)), AlertEngine.nextAlarm(i, AlertSettings(), AlertState()))
        val sentWind = AlertState(fired = listOf(Fired("wind_down", "wind:2026-10-31", ms(at(22, 15)))))
        assertEquals(ms(at(0, 30, sat.plusDays(1))), AlertEngine.nextAlarm(i.copy(now = at(22, 20)), AlertSettings(), sentWind))
        assertNull(AlertEngine.nextAlarm(i, AlertSettings(off = setOf(AlertCategory.WIND_DOWN)), AlertState()))
        assertNull(AlertEngine.nextAlarm(AlertInputs(now = at(18)), AlertSettings(), AlertState()))
    }

    @Test fun codecRoundTripAndCoachContext() {
        val s = AlertSettings(enabled = false, off = setOf(AlertCategory.WINS, AlertCategory.DATA), quietAuto = false, quietStartMin = 1350, quietEndMin = 420, dailyCap = 2, fuelGoal = FuelGoal.CUT)
        assertEquals(s, AlertCodec.settings(AlertCodec.encode(s)))
        assertEquals(AlertSettings(), AlertCodec.settings("not json"))
        val st = AlertState(listOf(Fired("wins", "pr:1", 5L)), mapOf("fuel_gap" to 0.6), listOf(ReplyEntry(sat, AlertReason.OTHER, "hiking", 9L), ReplyEntry(sat.minusDays(1), AlertReason.SORE)))
        assertEquals(st, AlertCodec.state(AlertCodec.encode(st)))
        val j = AlertCodec.coach(st.copy(replies = st.replies + ReplyEntry(sat.minusDays(40), AlertReason.BUSY)), sat)
        assertEquals(2, j.getJSONArray("replies").length())
        assertEquals(1, j.getJSONObject("counts_30d").getInt("sore"))
        assertEquals("hiking", j.getJSONArray("replies").getJSONObject(1).getString("note"))
    }

    class FakeOps : WorkOps {
        val enq = ArrayList<Triple<String, ExistingPeriodicWorkPolicy, PeriodicWorkRequest>>()
        val cancelled = ArrayList<String>()
        override fun cancelUnique(name: String) { cancelled += name }
        override fun enqueuePeriodic(name: String, policy: ExistingPeriodicWorkPolicy, request: PeriodicWorkRequest) { enq += Triple(name, policy, request) }
    }

    @Test fun schedulerEnqueuesFifteenMinuteJobOrCancels() {
        val on = FakeOps(); AlertScheduler.apply(on, true)
        val (name, policy, req) = on.enq.single()
        assertEquals(AlertScheduler.WORK, name)
        assertEquals(ExistingPeriodicWorkPolicy.KEEP, policy)
        assertEquals(TimeUnit.MINUTES.toMillis(15), req.workSpec.intervalDuration)
        assertEquals(AlertWorker::class.java.name, req.workSpec.workerClassName)
        val off = FakeOps(); AlertScheduler.apply(off, false)
        assertTrue(off.enq.isEmpty()); assertEquals(listOf(AlertScheduler.WORK), off.cancelled)
    }
}
