package com.deb.pulse.med

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Streaks, minutes, codec + store, haptic waveforms, weekly sleep note. */
class MedStatsTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 10, 28)
    private fun at(d: LocalDate, h: Int, m: Int = 0) = LocalDateTime.of(d, java.time.LocalTime.of(h, m)).atZone(zone).toInstant().toEpochMilli()
    private var n = 0
    private fun e(d: LocalDate, h: Int, listenedMin: Int, mode: MedMode = MedMode.CALM, planned: Int = 10) =
        MedEntry("e${n++}", at(d, h) - listenedMin * 60_000L, at(d, h), mode, planned * 60, listenedMin * 60, "t", MedScript.Source.OFFLINE)

    @Test fun streaksAndMinutes() {
        val list = listOf(e(today.minusDays(1), 22, 10), e(today.minusDays(2), 22, 8), e(today.minusDays(3), 7, 5),
            e(today.minusDays(5), 21, 12), e(today.minusDays(6), 21, 12), e(today.minusDays(7), 21, 12), e(today.minusDays(8), 21, 12),
            e(today.minusDays(4), 21, 0))                           // a 0-min abandon doesn't count
        val s = MedStats.summary(list, today, zone)
        assertEquals(3, s.currentStreak)                            // yesterday back to day-3, today not yet done
        assertEquals(4, s.bestStreak)
        assertFalse(s.doneToday)
        assertEquals(71, s.totalMinutes)
        assertEquals(10 + 8 + 5 + 12 + 12, s.weekMinutes)
        assertEquals(7, s.sessions)
        assertEquals(listOf(12, 12, 0, 5, 8, 10, 0), s.last7)
        val withToday = MedStats.summary(list + e(today, 8, 3), today, zone)
        assertEquals(4, withToday.currentStreak); assertTrue(withToday.doneToday)
        assertEquals(0, MedStats.summary(listOf(e(today.minusDays(2), 9, 10)), today, zone).currentStreak)
    }

    @Test fun codecRoundTripAndStore() {
        val list = listOf(e(today, 9, 10).copy(hcClientId = "pulse-med-x"), e(today, 21, 12, MedMode.BODY_SCAN))
        val back = MedCodec.decode(MedCodec.encode(list))
        assertEquals(list, back)
        assertTrue(MedCodec.decode("{\"sessions\":[{\"id\":\"a\",\"mode\":\"nope\"},{\"mode\":\"calm\"}]}").isEmpty())
        assertTrue(MedCodec.decode("garbage").isEmpty())
        val dir = Files.createTempDirectory("medlog").toFile()
        try {
            val st = MedLogStore(dir)
            list.forEach(st::upsert)
            st.upsert(list[0].copy(listenedSec = 1))
            assertEquals(2, st.all().size); assertEquals(1, st.all().first { it.id == list[0].id }.listenedSec)
            st.delete(list[1].id); assertEquals(1, st.all().size)
            st.clear(); assertTrue(st.all().isEmpty())
        } finally { dir.deleteRecursively() }
    }

    @Test fun mindfulnessSpecOnlyForQualifying() {
        val ok = e(today, 9, 10)
        val spec = ok.mindfulnessSpec()!!
        assertEquals("pulse-med-${ok.id}", spec.clientRecordId)
        assertEquals(600L, spec.end.epochSecond - spec.start.epochSecond)
        assertNull(e(today, 9, 0).mindfulnessSpec())
        assertEquals("BREATHING", e(today, 9, 5, MedMode.BOX).mindfulnessSpec()!!.hcType)
    }

    @Test fun hapticWaveformsAreWellFormed() {
        for (amp in listOf(true, false)) for (ph in BreathPhase.entries) for (dur in listOf(500L, 1000L, 4000L, 6000L, 8000L)) {
            val w = BreathHaptics.forPhase(ph, dur, amp, 0.7)
            assertEquals("$ph $dur total", dur, w.totalMs)
            assertEquals(w.timings.size, w.amplitudes.size)
            assertTrue(w.timings.size <= BreathHaptics.MAX_SEGMENTS)
            assertTrue(w.timings.all { it >= 0 } && w.amplitudes.all { it in 0..255 })
            assertEquals("starts off", 0, w.amplitudes[0])
            // Strictly alternating off / on.
            w.amplitudes.forEachIndexed { i, a -> if (i % 2 == 0) assertEquals(0, a) else assertTrue("$ph $dur on", a > 0) }
            if (!amp) assertTrue(w.amplitudes.all { it == 0 || it == 255 })
            assertTrue("$ph $dur has a pulse", w.onMs > 0)
        }
        // Inhale swells, exhale fades.
        val inh = BreathHaptics.forPhase(BreathPhase.INHALE, 4000, true).amplitudes.filter { it > 0 }
        val exh = BreathHaptics.forPhase(BreathPhase.EXHALE, 6000, true).amplitudes.filter { it > 0 }
        assertTrue(inh.last() > inh.first()); assertTrue(exh.first() > exh.last())
        // Without amplitude control the rhythm still swells: pulses get longer.
        val w = BreathHaptics.forPhase(BreathPhase.INHALE, 4000, false)
        val ons = w.timings.filterIndexed { i, _ -> w.amplitudes[i] > 0 }
        assertTrue(ons.last() > ons.first())
    }

    // ---- weekly note ------------------------------------------------------------------------------------------

    private fun night(wake: LocalDate, asleepMin: Double, score: Int?) =
        NightSleep(wake, asleepMin, score, LocalDateTime.of(wake.minusDays(1), java.time.LocalTime.of(23, 30)).atZone(zone).toInstant())

    @Test fun weeklyNoteSuppressedUnderMinimumSample() {
        val nights = (0 until 6).map { night(today.minusDays(it.toLong()), 420.0, 80) }
        val s = WeeklyNote.compute(listOf(e(today.minusDays(1), 21, 10)), nights, today, zone)
        assertTrue(s is WeeklyNote.Note.Suppressed)
        val more = (0 until 14).map { night(today.minusDays(it.toLong()), 420.0, 80) }
        val s2 = WeeklyNote.compute(listOf(e(today.minusDays(1), 21, 10), e(today.minusDays(3), 21, 10)), more, today, zone) as WeeklyNote.Note.Suppressed
        assertEquals(2, s2.meditatedNights)
        assertTrue(s2.reason.contains("1 more day"))
    }

    @Test fun weeklyNoteShowsPatternWithoutCausalWords() {
        val entries = (1..6).map { e(today.minusDays(it * 2L), 21, 12) }    // evenings, nights wake the day after
        val nights = (0 until 20).map { i ->
            val wake = today.minusDays(i.toLong())
            val med = entries.any { it.day(zone) == wake.minusDays(1) }
            night(wake, if (med) 460.0 else 430.0, if (med) 84 else 78)
        }
        val n = WeeklyNote.compute(entries, nights, today, zone) as WeeklyNote.Note.Shown
        assertEquals(6, n.meditatedNights); assertEquals(14, n.otherNights)
        assertTrue(n.text, n.text.contains("30 min longer"))
        assertTrue(n.text.contains("84 vs 78"))
        val banned = Regex("""\b(because|caus\w*|improv\w*|thanks to|helps?|led to|results? in)\b""", RegexOption.IGNORE_CASE)
        assertFalse(n.text, banned.containsMatchIn(n.text))
        assertEquals(WeeklyNote.CAVEAT, n.caveat)
        // Morning-of-waking sessions don't count for that night; sessions after bedtime count for the next night.
        val late = night(today, 420.0, 80)
        assertFalse(WeeklyNote.meditatedBefore(late, listOf(e(today, 7, 10)), zone))
        assertTrue(WeeklyNote.meditatedBefore(late, listOf(e(today.minusDays(1), 22, 10)), zone))
        assertFalse(WeeklyNote.meditatedBefore(late, listOf(e(today.minusDays(1), 22, 2)), zone))   // under 3 min
    }

    @Test fun weeklyNoteAboutTheSame() {
        val entries = (1..5).map { e(today.minusDays(it * 3L), 20, 10) }
        val nights = (0 until 15).map { night(today.minusDays(it.toLong()), 430.0 + (it % 2) * 4, 80) }
        val n = WeeklyNote.compute(entries, nights, today, zone) as WeeklyNote.Note.Shown
        assertTrue(n.text, n.text.contains("about the same"))
        assertEquals("7 h 05 min", WeeklyNote.hm(425.0))
        assertTrue(Instant.ofEpochMilli(entries[0].endMs).atZone(zone).hour == 20)
    }
}
