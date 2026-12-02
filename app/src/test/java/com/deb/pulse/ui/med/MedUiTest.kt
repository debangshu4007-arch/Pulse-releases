package com.deb.pulse.ui.med

import com.deb.pulse.med.BreathPhase
import com.deb.pulse.med.Clip
import com.deb.pulse.med.Ev
import com.deb.pulse.med.MedContext
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.OfflineScripts
import com.deb.pulse.med.QueuePlan
import com.deb.pulse.med.TimelineBuilder
import com.deb.pulse.med.TtsProvider
import com.deb.pulse.log.MeditationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs

/** v0.9 med-ui: pure read-outs the player and the haptic loop rely on. */
class MedUiTest {
    private fun timeline(mode: MedMode, min: Int) =
        TimelineBuilder.build(OfflineScripts.build(MedContext(mode, min, LocalTime.of(20, 0), LocalDate.of(2026, 10, 28)), "ui-${mode.id}-$min"))

    @Test fun indexAtMatchesLinearSearch() {
        val t = timeline(MedMode.CALM, 10)
        var ms = 0L
        while (ms < t.totalMs) {
            val lin = t.events.indexOfFirst { ms >= it.startMs && ms < it.endMs }
            assertEquals("at $ms", lin, MedClock.indexAt(t, ms))
            ms += 997
        }
        assertEquals(t.events.lastIndex, MedClock.indexAt(t, t.totalMs + 5_000))
    }

    @Test fun orbIsContinuousAndInRange() {
        for (mode in MedMode.entries) for (min in listOf(3, 10)) {
            val t = timeline(mode, min)
            var prev = MedClock.orbScale(t, 0)
            var ms = 20L
            while (ms <= t.totalMs) {
                val s = MedClock.orbScale(t, ms)
                assertTrue("${mode.id}/$min range $s", s in (MedClock.LOW - 0.001f)..(MedClock.TOP + 0.001f))
                assertTrue("${mode.id}/$min jump at $ms: $prev -> $s", abs(s - prev) < 0.06f)
                prev = s; ms += 20
            }
        }
    }

    @Test fun orbFollowsTheBreath() {
        val t = timeline(MedMode.CALM, 10)
        val inhale = t.events.filterIsInstance<Ev.Breath>().first { it.phase == BreathPhase.INHALE }
        val early = MedClock.orbScale(t, inhale.startMs + 50)
        val late = MedClock.orbScale(t, inhale.endMs - 50)
        assertTrue("inhale fills $early -> $late", late > early + 0.25f)
        val ex = t.events.filterIsInstance<Ev.Breath>().first { it.phase == BreathPhase.EXHALE }
        assertTrue("exhale empties", MedClock.orbScale(t, ex.endMs - 50) < MedClock.orbScale(t, ex.startMs + 50) - 0.25f)
        val lbl = MedClock.phaseAt(t, inhale.startMs + 100)!!
        assertEquals("Breathe in", lbl.word)
        assertEquals(((inhale.durMs - 100 + 999) / 1000).toInt(), lbl.secondsLeft)
        assertNull(MedClock.phaseAt(t, t.events.first { it is Ev.Speak }.startMs + 10))
    }

    @Test fun captionsHoldThenFade() {
        val t = timeline(MedMode.CALM, 5)
        val plan = QueuePlan.plan(t, emptyMap())
        val c = plan.captions.first()
        assertEquals(c, MedClock.captionAt(plan.captions, c.startMs + 10))
        assertTrue(MedClock.captionAlpha(c, c.startMs + 10) < 0.1f)
        assertEquals(1f, MedClock.captionAlpha(c, c.endMs - 1), 0.001f)
        val next = plan.captions.getOrNull(1)
        if (next == null || next.startMs > c.endMs + MedClock.HOLD_MS) {
            assertNotNull(MedClock.captionAt(plan.captions, c.endMs + 1_000))
            assertTrue(MedClock.captionAlpha(c, c.endMs + 2_000) < 0.3f)
        }
    }

    @Test fun bodyScanFocusAndTrail() {
        val t = timeline(MedMode.BODY_SCAN, 12)
        assertTrue(t.focus.isNotEmpty())
        val second = t.focus[1]
        assertEquals(second.region, MedClock.focusAt(t.focus, second.startMs + 10)!!.region)
        assertTrue(t.focus[0].region in MedClock.scannedBefore(t.focus, second.startMs + 10))
        t.focus.forEach { assertTrue(MedClock.regionName(it.region).isNotBlank()) }
    }

    @Test fun voicedPlanFromRealClips() {
        val t0 = timeline(MedMode.FOCUS, 8)
        val clips = t0.cues().mapValues { (k, v) -> Clip(File("x/$k.pcm"), TimelineBuilder.estimateMs(v, 120)) }
        val t = TimelineBuilder.build(OfflineScripts.build(MedContext(MedMode.FOCUS, 8, LocalTime.of(20, 0), LocalDate.of(2026, 10, 28)), "ui-focus-8"), QueuePlan.spokenMs(clips))
        val plan = QueuePlan.plan(t, clips)
        assertTrue(plan.gapless)
        assertEquals(8 * 60_000L, t.totalMs)
        assertTrue(plan.captions.all { it.voiced })
    }

    @Test fun prepProgressIsMonotone() {
        val seq = listOf(PrepProgress(PrepStep.WRITING), PrepProgress(PrepStep.VOICE, 0, 30), PrepProgress(PrepStep.VOICE, 15, 30),
            PrepProgress(PrepStep.VOICE, 30, 30), PrepProgress(PrepStep.READY))
        seq.zipWithNext().forEach { (a, b) -> assertTrue(b.fraction >= a.fraction) }
        assertEquals("Recording the voice · 15 of 30", stepText(seq[2]))
    }

    @Test fun voiceDefaultsAndLinks() {
        assertEquals(TtsProvider.GEMINI, MedPrefs.DEFAULT_PROVIDER)
        assertEquals(TtsProvider.GEMINI, TtsProvider.ORDER.first())
        assertEquals("https://aistudio.google.com/apikey", keyUrl(TtsProvider.GEMINI))
        assertTrue(keyLinkText(TtsProvider.GEMINI).startsWith("Get a free key"))
        val v = VoiceUi(savedKeys = mapOf(TtsProvider.OPENAI to "•••• abcd"))
        assertTrue(v.ready); assertTrue(!v.hasKey)
        assertTrue(!VoiceUi().ready)
    }

    @Test fun logModeCoversEveryMode() {
        val m = MedMode.entries.map { MedRuntime.logMode(it) }
        assertEquals(MeditationMode.entries.toSet(), m.toSet())
        assertEquals("med-abc", MedRuntime.logId(com.deb.pulse.med.MedEntry("abc", 0, 60_000, MedMode.CALM, 60, 60, "t", com.deb.pulse.med.MedScript.Source.OFFLINE)))
    }

    @Test fun mmss() {
        assertEquals("0:00", MedClock.mmss(0)); assertEquals("4:05", MedClock.mmss(245_400)); assertEquals("30:00", MedClock.mmss(1_800_000))
    }
}
