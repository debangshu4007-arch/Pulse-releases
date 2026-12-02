package com.deb.pulse.med

import com.deb.pulse.train.Region
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** Breath patterns + the timeline builder (pure). */
class TimelineTest {
    private val date = LocalDate.of(2026, 10, 28)
    private fun ctx(mode: MedMode, min: Int) = MedContext(mode, min, LocalTime.of(20, 0), date)
    private fun script(mode: MedMode, min: Int) = OfflineScripts.build(ctx(mode, min), "t-${mode.id}-$min")

    @Test fun patternsAreSafe() {
        BreathLibrary.ALL.filter { it.paced }.forEach { p ->
            if (p.id != "sleep478") assertTrue("${p.id} hold", p.hold <= BreathLibrary.MAX_HOLD_SEC && p.holdOut <= BreathLibrary.MAX_HOLD_SEC)
            assertTrue("${p.id} slow", p.bpm <= 7.0 || p.id.startsWith("box"))
        }
        assertEquals(4, BreathLibrary.of("sleep478")!!.maxCycles)
    }

    @Test fun rampSlowsMonotonicallyToTarget() {
        val p = BreathLibrary.of("calm46")!!
        val steps = BreathLibrary.steps(p, 8)
        val cycles = steps.groupBy { it.cycle }.values.map { c -> c.sumOf { it.durMs } }
        assertTrue("first breath near natural", cycles.first() in 5_500L..7_500L)
        cycles.zipWithNext().forEach { (a, b) -> assertTrue("non-decreasing $a -> $b", b >= a) }
        assertEquals(10_000L, cycles.last())
        assertEquals(10_000L, BreathLibrary.cycleMs(p))
        // Box starts at target (no ramp), sigh has a top-up.
        assertEquals(16_000L, BreathLibrary.durationMs(BreathLibrary.of("box4")!!, 1))
        assertTrue(BreathLibrary.steps(BreathLibrary.of("sigh")!!, 3).any { it.phase == BreathPhase.TOP_UP })
        assertTrue(BreathLibrary.steps(BreathLibrary.NATURAL, 5).isEmpty())
    }

    @Test fun everyModeAndLengthFitsExactly() {
        for (mode in MedMode.entries) for (min in MedMode.LENGTHS) {
            val s = script(mode, min)
            val t = TimelineBuilder.build(s)
            assertEquals("$mode $min overrun", 0L, t.overrunMs)
            assertEquals("$mode $min total", min * 60_000L, t.totalMs)
            // Contiguous, non-overlapping, starts at 0.
            assertEquals(0L, t.events.first().startMs)
            t.events.zipWithNext().forEach { (a, b) -> assertEquals("$mode $min contiguous", a.endMs, b.startMs) }
            assertEquals(t.totalMs, t.events.last().endMs)
            assertTrue("$mode $min durations", t.events.all { it.durMs > 0 })
            if (mode.voiced) assertTrue("$mode $min speech ${t.speechShare}", t.speechShare <= mode.pace.speechShareMax + 0.05)
            assertTrue(t.chimes.first().kind == ChimeKind.START && t.chimes.last().kind == ChimeKind.END)
        }
    }

    @Test fun realClipLengthsKeepTheTotal() {
        val s = script(MedMode.CALM, 10)
        val est = TimelineBuilder.build(s)
        val real = est.events.filterIsInstance<Ev.Speak>().associate { it.key to (it.durMs * 13 / 10) } // voice 30 % slower
        val t = TimelineBuilder.build(s, real)
        assertEquals(600_000L, t.totalMs)
        assertTrue(t.events.filterIsInstance<Ev.Speak>().none { it.estimated })
        t.events.filterIsInstance<Ev.Speak>().forEach { assertEquals(real[it.key], it.durMs) }
    }

    @Test fun tooManyWordsDropsPracticeLinesFirst() {
        val long = (1..40).map { "This is a fairly long practice line number $it that keeps talking about the breath and the body." }
        val s = MedScript("x", MedMode.BOX, 3, "t", null, listOf(
            Block.Talk(listOf("Welcome."), Phase.ARRIVE), Block.Talk(long, Phase.PRACTICE), Block.Breathe("box4", 4), Block.Talk(listOf("Come back."), Phase.RETURN)),
            SoundPreset.DEEP_DRONE, "calm", MedScript.Source.OFFLINE)
        val t = TimelineBuilder.build(s)
        assertTrue(t.droppedLines > 0)
        assertEquals(180_000L, t.totalMs)
        val texts = t.events.filterIsInstance<Ev.Speak>().map { it.text }
        assertTrue("arrival kept", "Welcome." in texts); assertTrue("return kept", "Come back." in texts)
    }

    @Test fun bodyScanHighlightsRegionsInOrder() {
        val t = TimelineBuilder.build(script(MedMode.BODY_SCAN, 12))
        val regions = t.focus.map { it.region }
        assertEquals(ScanOrder.DEFAULT, regions)
        t.focus.zipWithNext().forEach { (a, b) -> assertTrue(a.endMs <= b.startMs) }
        assertTrue(t.focus.all { it.endMs > it.startMs && it.region in ScanOrder.ALLOWED })
        assertEquals(ScanOrder.SHORT, TimelineBuilder.build(script(MedMode.BODY_SCAN, 8)).focus.map { it.region })
        assertEquals(ScanOrder.MINI, TimelineBuilder.build(script(MedMode.BODY_SCAN, 3)).focus.map { it.region })
        assertTrue(Region.HEART !in ScanOrder.ALLOWED)
    }

    @Test fun breathCuesOnlyOnFirstCycles() {
        val t = TimelineBuilder.build(script(MedMode.CALM, 10))
        val breaths = t.events.filterIsInstance<Ev.Breath>()
        assertTrue(breaths.isNotEmpty())
        assertTrue(breaths.filter { it.cue != null }.all { it.cycle < 2 })
        assertTrue(breaths.any { it.cycle >= 2 && it.cue == null })
        val cues = t.cues()
        assertTrue(cues.keys.any { it == TimelineBuilder.cueKey("Breathe in") })
        assertTrue(cues.keys.count { it.startsWith("b") } == t.events.count { it is Ev.Speak })
    }

    @Test fun sleepThinsOut() {
        val t = TimelineBuilder.build(script(MedMode.SLEEP, 20))
        val gapsAfterSpeech = t.events.zipWithNext().filter { (a, b) -> a is Ev.Speak && b is Ev.Gap && !(b as Ev.Gap).practice }.map { it.second.durMs }
        assertTrue(gapsAfterSpeech.size >= 4)
        assertTrue("later pauses longer", gapsAfterSpeech.takeLast(2).average() > gapsAfterSpeech.take(2).average())
    }

    @Test fun estimateIsSane() {
        val ms = TimelineBuilder.estimateMs("Let your shoulders drop, and unclench your jaw.", 110)
        assertTrue(ms in 3_500L..6_000L)
    }
}
