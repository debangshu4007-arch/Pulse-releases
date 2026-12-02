package com.deb.pulse.coach

import com.deb.pulse.data.DemoData
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.DayBuilder
import com.deb.pulse.score.PhaseData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.UserProfile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * v1.1.1 (roadmap/v1.1.1/chat.md): Ask Pulse date handling with a fake clock around midnight and early morning IST.
 * Deb's case (30 Oct 2026, 08:53 IST): the model called today's 43 % recovery "yesterday", said today's data hadn't
 * synced, and took 29 Oct figures from an earlier reply for "today".
 */
class ChatDatesTest {
    private val ist = ZoneId.of("Asia/Calcutta")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int, z: ZoneId = ist): Clock =
        Clock.fixed(LocalDateTime.of(y, mo, d, h, mi).atZone(z).toInstant(), z)
    private fun ms(c: Clock, minusMin: Long = 0) = c.instant().minus(minusMin, ChronoUnit.MINUTES).toEpochMilli()

    /** Demo days re-dated so the last one is [last] (DemoData is anchored on the real clock). */
    private val base = ScoreEngine.computeAll(DemoData.generate(40, ist), UserProfile(), ist).takeLast(30)
    private fun endingOn(last: LocalDate): List<DailyScore> = base.mapIndexed { i, d -> d.copy(date = last.minusDays((base.size - 1 - i).toLong())) }

    // ------------------------------------------------------------------------------------- now / labels

    @Test fun nowBlockIsLocalIstEvenWhenUtcIsStillYesterday() {
        // 00:20 IST on Fri 30 Oct is 18:50 UTC on Thu 29 Oct: the phone's date must win.
        val c = at(2026, 10, 30, 0, 20)
        assertEquals(LocalDate.of(2026, 10, 29), c.instant().atZone(ZoneOffset.UTC).toLocalDate())
        val n = ChatTime.nowBlock(c)
        assertEquals("2026-10-30", n.getString("local_date"))
        assertEquals("Friday", n.getString("weekday"))
        assertEquals("00:20", n.getString("local_time"))
        assertEquals("Asia/Calcutta", n.getString("timezone"))
        assertEquals("+05:30", n.getString("utc_offset"))
        assertTrue(n.getString("readable").startsWith("Friday 30 October 2026"))
    }

    @Test fun relativeLabels() {
        val t = LocalDate.of(2026, 10, 30)
        assertEquals("today", ChatTime.rel(t, t)); assertEquals("yesterday", ChatTime.rel(t.minusDays(1), t))
        assertEquals("3 days ago", ChatTime.rel(t.minusDays(3), t)); assertEquals("tomorrow", ChatTime.rel(t.plusDays(1), t))
        assertEquals("Thu 29 Oct (yesterday)", ChatTime.dayLabel(t.minusDays(1), t))
        assertEquals("Fri 30 Oct (today)", ChatTime.dayLabel(t, t))
        assertEquals("29 Oct 22:10", ChatTime.stamp(at(2026, 10, 29, 22, 10).instant(), ist))
    }

    // ------------------------------------------------------------------------------------- context

    @Test fun contextLabelsEveryDayAndMatchesTheTodayScreen() {
        val c = at(2026, 10, 30, 8, 53)
        val scores = endingOn(LocalDate.of(2026, 10, 30))
        val ctx = CoachSummary.chatContext(scores, emptyList(), null, zone = ist, clock = c, lastSync = at(2026, 10, 30, 8, 41).instant())
        // The summary is the day the Today screen shows (scores.last()), and it is today.
        assertEquals(scores.last().date.toString(), ctx.getString("date"))
        assertEquals("Fri 30 Oct (today)", ctx.getString("date_label"))
        assertTrue(ctx.getBoolean("day_in_progress"))
        assertEquals("2026-10-30", ctx.getJSONObject("now").getString("local_date"))
        val st = ctx.getJSONObject("today_status")
        assertEquals("2026-10-30", st.getString("date"))
        assertEquals("30 Oct 08:41", st.getString("last_sync"))
        assertEquals("complete", st.getString("state")) // demo days have sleep, recovery, HRV and RHR
        val days = ctx.getJSONArray("days_30")
        assertEquals("Fri 30 Oct (today)", days.getJSONObject(days.length() - 1).getString("day"))
        assertEquals("Thu 29 Oct (yesterday)", days.getJSONObject(days.length() - 2).getString("day"))
        assertEquals("2026-10-30", ctx.getJSONObject("trend_7d").getJSONArray("dates").getString(6))
        // Today's recovery in the context is exactly the Today screen's number.
        assertEquals(scores.last().recovery.score, ctx.getJSONObject("recovery").opt("score_pct").let { if (it == JSONObject.NULL) null else it as Int })
    }

    @Test fun staleCacheIsLabelledYesterdayAndTodayMissing() {
        // App left open overnight: the newest scored day is still 29 Oct at 08:53 on 30 Oct.
        val c = at(2026, 10, 30, 8, 53)
        val ctx = CoachSummary.chatContext(endingOn(LocalDate.of(2026, 10, 29)), emptyList(), null, zone = ist, clock = c, lastSync = at(2026, 10, 29, 22, 10).instant())
        assertEquals("Thu 29 Oct (yesterday)", ctx.getString("date_label"))
        assertFalse(ctx.getBoolean("day_in_progress"))
        val st = ctx.getJSONObject("today_status")
        assertEquals("missing", st.getString("state"))
        assertEquals("29 Oct 22:10", st.getString("last_sync"))
        assertEquals("Thu 29 Oct (yesterday)", st.getString("latest_scored_day"))
    }

    @Test fun todayStatusPartialAndMissing() {
        val c = at(2026, 10, 30, 7, 5)
        val s = endingOn(LocalDate.of(2026, 10, 30))
        val last = s.last()
        // Only steps so far (watch hasn't sent the night yet): partial, with the overnight fields listed.
        val noNight = last.copy(sleep = last.sleep.copy(inBedMin = 0.0), hrvRmssd = null, restingHr = null, recovery = last.recovery.copy(score = null), steps = 11)
        val st = ChatTime.todayStatus(s.dropLast(1) + noNight, c, null)
        assertEquals("partial", st.getString("state"))
        assertEquals(listOf("sleep", "recovery", "hrv", "resting_hr"), (0 until 4).map { st.getJSONArray("overnight_missing").getString(it) })
        assertTrue(st.isNull("last_sync"))
        // An empty row for today is missing, not partial.
        val empty = noNight.copy(steps = null, exerciseMin = null, strain = noNight.strain.copy(strain = null))
        assertEquals("missing", ChatTime.todayStatus(s.dropLast(1) + empty, c, null).getString("state"))
        // HRV in, sleep not: partial.
        assertEquals("partial", ChatTime.todayStatus(s.dropLast(1) + last.copy(sleep = last.sleep.copy(inBedMin = 0.0)), c, null).getString("state"))
    }

    // ------------------------------------------------------------------------------------- history

    @Test fun historyMarksEarlierRepliesAsStaleSnapshots() {
        val c = at(2026, 10, 30, 8, 53)
        val y = at(2026, 10, 29, 22, 10)
        val turns = listOf(
            ChatTurn("user", "how did I do today?", ms(y, 2)), ChatTurn("assistant", "Today's recovery is 38 %.", ms(y)),
            ChatTurn("user", "hi", ms(c, 3)), ChatTurn("assistant", "Recovery is 43 %.", ms(c, 2)),
            ChatTurn("assistant", "old row", 0),
        )
        val h = ChatTime.history(turns, c)
        assertEquals("[sent Thu 29 Oct (yesterday) 22:08] how did I do today?", h[0].content)
        assertTrue(h[1].content, h[1].content.startsWith("[earlier snapshot from Thu 29 Oct (yesterday) 22:10: its \"today\" meant 29 Oct; figures are stale"))
        assertTrue(h[1].content.endsWith("Today's recovery is 38 %."))
        assertEquals("[sent Fri 30 Oct (today) 08:50] hi", h[2].content)
        assertTrue(h[3].content, h[3].content.startsWith("[snapshot as of 30 Oct 08:51; figures may be outdated"))
        assertTrue(h[4].content.startsWith("[earlier snapshot, time unknown"))
        assertEquals(listOf("user", "assistant", "user", "assistant", "assistant"), h.map { it.role })
        // A model that echoes the prefix gets it stripped from the saved bubble.
        assertEquals("Recovery is 43 %.", ChatTime.stripEcho("[snapshot as of 30 Oct 08:51; figures may be outdated] Recovery is 43 %."))
        assertEquals("[Note] keep", ChatTime.stripEcho("[Note] keep"))
    }

    @Test fun dayChangeNoteAndDividersAcrossMidnight() {
        val before = at(2026, 10, 29, 23, 50)
        val after = at(2026, 10, 30, 0, 10)
        val turns = listOf(ChatTurn("user", "q1", ms(before, 5)), ChatTurn("assistant", "a1", ms(before)), ChatTurn("user", "q2", ms(after, 1)))
        // Before midnight: one day, no note, no dividers.
        assertNull(ChatTime.dayChangeNote(turns.take(2), before))
        assertTrue(ChatTime.dividers(turns.take(2).map { it.at }, before).isEmpty())
        // After midnight: the thread spans two days.
        val note = ChatTime.dayChangeNote(turns, after)!!
        assertTrue(note, note.contains("started on Thu 29 Oct (yesterday)") && note.contains("now Fri 30 Oct (today)"))
        assertEquals(mapOf(0 to "Yesterday", 2 to "Today"), ChatTime.dividers(turns.map { it.at }, after))
        // A thread entirely from an older day still gets its date.
        assertEquals(mapOf(0 to "Wed 28 Oct"), ChatTime.dividers(listOf(ms(at(2026, 10, 28, 9, 0))), after))
    }

    @Test fun chatRequestCarriesDateRulesAndDayNote() {
        val r = Coach.chatRequest(Coach.DEFAULT, "k", "{\"now\":{}}", emptyList(), "q", stream = false, dayNote = "Day change: X")
        val sys = JSONObject(r.body).getJSONArray("messages").getJSONObject(0).getString("content")
        assertTrue(sys.contains("Today is now.local_date"))
        assertTrue(sys.contains("Never say data is missing"))
        assertTrue(sys.contains("name the date explicitly"))
        assertTrue(sys.contains("Earlier assistant replies are snapshots"))
        assertTrue(sys.indexOf("Day change: X") < sys.indexOf("Context:"))
        // Headers / session untouched.
        val h = Coach.chatRequest(Coach.DEFAULT, "k", "{}", emptyList(), "q", stream = true, t = Coach.Target(session = "pulse-chat-1")).headers
        assertEquals("pulse-chat-1", h["x-opencode-session"])
    }

    // ------------------------------------------------------------------------------------- day bucketing

    @Test fun sleepBelongsToTheLocalWakeDayAroundMidnightIst() {
        // Bed 23:40 IST 29 Oct, wake 05:20 IST 30 Oct → 30 Oct, even though both instants are on 29 Oct in UTC.
        val n = SleepNight(LocalDateTime.of(2026, 10, 29, 23, 40).atZone(ist).toInstant(), LocalDateTime.of(2026, 10, 30, 5, 20).atZone(ist).toInstant())
        assertEquals(LocalDate.of(2026, 10, 29), n.end.atZone(ZoneOffset.UTC).toLocalDate())
        assertEquals(LocalDate.of(2026, 10, 30), DayBuilder.wakeDate(n, ist))
        // A nap ending 19:00 counts toward the next day (unchanged rule).
        val eve = SleepNight(LocalDateTime.of(2026, 10, 30, 18, 0).atZone(ist).toInstant(), LocalDateTime.of(2026, 10, 30, 19, 0).atZone(ist).toInstant())
        assertEquals(LocalDate.of(2026, 10, 31), DayBuilder.wakeDate(eve, ist))
        // Built days: the night lands on 30 Oct (the recovery day key the Today screen shows) in IST.
        val p = PhaseData().apply { sleeps = listOf(n) }
        val days = DayBuilder.build(LocalDate.of(2026, 10, 29), LocalDate.of(2026, 10, 30), ist, p)
        assertNull(days[0].sleep); assertEquals(n, days[1].sleep)
        // The zone matters: a session ending 22:00 IST (16:30 UTC) is the next day in IST but the same day in UTC.
        val late = SleepNight(LocalDateTime.of(2026, 10, 30, 21, 0).atZone(ist).toInstant(), LocalDateTime.of(2026, 10, 30, 22, 0).atZone(ist).toInstant())
        assertEquals(LocalDate.of(2026, 10, 31), DayBuilder.wakeDate(late, ist))
        assertEquals(LocalDate.of(2026, 10, 30), DayBuilder.wakeDate(late, ZoneOffset.UTC))
    }

    @Test fun earlyMorningIstTodayIsTheDeviceDate() {
        // 05:00 IST: UTC is still the previous evening; today_status and labels follow the phone.
        val c = at(2026, 10, 30, 5, 0)
        assertEquals(LocalDate.of(2026, 10, 29), Instant.now(c).atZone(ZoneOffset.UTC).toLocalDate())
        val ctx = CoachSummary.chatContext(endingOn(LocalDate.of(2026, 10, 30)), emptyList(), null, zone = ist, clock = c)
        assertEquals("2026-10-30", ctx.getJSONObject("today_status").getString("date"))
        assertEquals("Fri 30 Oct (today)", ctx.getString("date_label"))
    }
}
