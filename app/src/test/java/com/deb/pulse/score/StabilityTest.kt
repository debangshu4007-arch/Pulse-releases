package com.deb.pulse.score

import com.deb.pulse.data.DemoData
import com.deb.pulse.gh.SourceMerge
import com.deb.pulse.gh.SourceMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** v0.7: partial reads never publish worse scores; the Auto merge is deterministic per field. */
class StabilityTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val full = ScoreEngine.computeAll(DemoData.generate(40, zone), UserProfile(), zone)
    private val last = full.last()

    private fun withRecovery(d: DailyScore, score: Int?, inputs: Int, baseline: Int = 20) = d.copy(recovery = d.recovery.copy(
        score = score, status = if (score == null) RecoveryStatus.NO_DATA else RecoveryStatus.OK,
        zHrv = if (inputs >= 1) 0.4 else null, zRhr = if (inputs >= 2) 0.1 else null, zSleep = if (inputs >= 3) -0.2 else null, zResp = if (inputs >= 4) 0.0 else null,
        baselineDays = baseline))

    @Test fun intermediatePublishOnlyFillsGaps() {
        val old = withRecovery(last, 41, 4)
        val partial = withRecovery(last, 11, 2).copy(hrvRmssd = 69.0)
        val out = ScoreStability.stabilize(listOf(old), listOf(partial), final = false).single()
        assertEquals(41, out.recovery.score)
        assertEquals(old.hrvRmssd!!, out.hrvRmssd!!, 0.0)
        // A day that had no recovery yet gets one immediately.
        val empty = withRecovery(last, null, 0)
        assertEquals(11, ScoreStability.stabilize(listOf(empty), listOf(partial), final = false).single().recovery.score)
    }

    @Test fun finalPublishNeedsInputsAtLeastAsComplete() {
        val old = withRecovery(last, 41, 4)
        assertEquals(41, ScoreStability.stabilize(listOf(old), listOf(withRecovery(last, 13, 3)), true).single().recovery.score)
        assertEquals(43, ScoreStability.stabilize(listOf(old), listOf(withRecovery(last, 43, 4)), true).single().recovery.score)
        // A half-read baseline (backfill still running) doesn't replace a full one.
        assertEquals(41, ScoreStability.stabilize(listOf(old), listOf(withRecovery(last, 0, 4, baseline = 5)), true).single().recovery.score)
    }

    @Test fun failedReadKeepsLastGoodValue() {
        val old = last.copy(hrvRmssd = 84.0, restingHr = 68.0, steps = 5200)
        val failed = last.copy(hrvRmssd = null, restingHr = null, steps = null)
        val out = ScoreStability.stabilize(listOf(old), listOf(failed), true).single()
        assertEquals(84.0, out.hrvRmssd!!, 0.0); assertEquals(68.0, out.restingHr!!, 0.0); assertEquals(5200L, out.steps)
    }

    @Test fun strainOnlyGrowsWithCoverageWithinTheDay() {
        val old = last.copy(strain = last.strain.copy(strain = 3.9, coverageMin = 650.0))
        val lessCov = last.copy(strain = last.strain.copy(strain = 0.2, coverageMin = 30.0))
        assertEquals(3.9, ScoreStability.stabilize(listOf(old), listOf(lessCov), true).single().strain.strain!!, 0.0)
        val more = last.copy(strain = last.strain.copy(strain = 4.4, coverageMin = 700.0))
        assertEquals(4.4, ScoreStability.stabilize(listOf(old), listOf(more), true).single().strain.strain!!, 0.0)
    }

    @Test fun sleepWithStagesIsNotReplacedByOneWithout() {
        val old = last
        val noStages = last.copy(sleep = last.sleep.copy(stagesAvailable = false, score = 70))
        assertEquals(old.sleep.score, ScoreStability.stabilize(listOf(old), listOf(noStages), true).single().sleep.score)
    }

    @Test fun noPreviousCacheOrNewDayPassesThrough() {
        val next = full.takeLast(3)
        assertEquals(next, ScoreStability.stabilize(emptyList(), next, false))
        val shifted = full.takeLast(3).dropLast(1)
        assertEquals(next.last(), ScoreStability.stabilize(shifted, next, false).last())
    }

    @Test fun repeatedRefreshesWithFlakyReadsConverge() {
        // Simulates the v0.6 recording: refreshes that each lose a different input never make the score jump around.
        var shown = listOf(withRecovery(last, 43, 4))
        val reads = listOf(withRecovery(last, 11, 2), withRecovery(last, 0, 1), withRecovery(last, 13, 3), withRecovery(last, 43, 4))
        val seen = mutableListOf<Int?>()
        for (r in reads) { shown = ScoreStability.stabilize(shown, listOf(r), false); seen += shown.single().recovery.score; shown = ScoreStability.stabilize(shown, listOf(r), true); seen += shown.single().recovery.score }
        assertTrue(seen.all { it == 43 })
    }

    // ------------------------------------------------------------------------------------------ deterministic merge

    private val today = LocalDate.of(2026, 10, 27)
    private fun strain(cov: Double, s: Double) = StrainResult(s, 10.0, 10.0, List(5) { 0.0 }, 80.0, 150.0, cov)

    @Test fun autoTakesTheLargerStepsAndCaloriesTotal() {
        val hc = DailyInputs(today, steps = 47, totalKcal = 900.0)
        val cl = DailyInputs(today, steps = 6120, totalKcal = 1800.0)
        val m = SourceMerge.merge(hc, cl, SourceMode.AUTO).first!!
        assertEquals(6120L, m.steps); assertEquals(1800.0, m.totalKcal!!, 0.0)
        val m2 = SourceMerge.merge(DailyInputs(today, steps = 9000), DailyInputs(today, steps = 6120), SourceMode.AUTO).first!!
        assertEquals(9000L, m2.steps)
    }

    @Test fun autoPicksTheSameValueWhateverArrivesFirst() {
        val night = SleepNight(Instant.parse("2026-10-26T17:10:00Z"), Instant.parse("2026-10-27T02:30:00Z"),
            listOf(StageSpan(Instant.parse("2026-10-26T17:10:00Z"), Instant.parse("2026-10-27T02:30:00Z"), Stage.LIGHT)))
        val hc = DailyInputs(today, hrvRmssd = 69.0, restingHr = 65.0, strain = strain(400.0, 2.0), hrDayAvg = 70.0, hrDayMax = 99.0)
        val cl = DailyInputs(today, hrvRmssd = 84.0, restingHr = 68.0, sleep = night, strain = strain(650.0, 3.9), hrDayAvg = 72.0, hrDayMax = 105.0)
        val a = SourceMerge.merge(hc, cl, SourceMode.AUTO).first!!
        repeat(5) { assertEquals(a, SourceMerge.merge(hc, cl, SourceMode.AUTO).first) }
        assertEquals(84.0, a.hrvRmssd!!, 0.0)           // band (cloud) value for overnight metrics
        assertEquals(68.0, a.restingHr!!, 0.0)
        assertEquals(3.9, a.strain!!.strain!!, 0.0)     // more HR coverage
        assertEquals(105.0, a.hrDayMax!!, 0.0)          // HR aggregates from the same source as strain
        assertNotNull(a.sleep)
        // Health Connect only fills a gap.
        assertEquals(69.0, SourceMerge.merge(hc, cl.copy(hrvRmssd = null), SourceMode.AUTO).first!!.hrvRmssd!!, 0.0)
    }

    @Test fun sleepPrefersStagesThenLonger() {
        val s = Instant.parse("2026-10-26T17:00:00Z")
        val staged = SleepNight(s, s.plusSeconds(6 * 3600), listOf(StageSpan(s, s.plusSeconds(6 * 3600), Stage.DEEP)))
        val plain = SleepNight(s, s.plusSeconds(8 * 3600))
        assertEquals(staged, SourceMerge.pickSleep(plain, staged))
        assertEquals(staged, SourceMerge.pickSleep(staged, plain))
        val longer = SleepNight(s, s.plusSeconds(7 * 3600), listOf(StageSpan(s, s.plusSeconds(7 * 3600), Stage.LIGHT)))
        assertEquals(longer, SourceMerge.pickSleep(longer, staged))
        assertNull(SourceMerge.pickSleep(null, null))
    }
}
