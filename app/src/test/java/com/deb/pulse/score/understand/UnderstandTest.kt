package com.deb.pulse.score.understand

import com.deb.pulse.coach.Coach
import com.deb.pulse.coach.CoachSummary
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.RecoveryResult
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.SleepResult
import com.deb.pulse.score.StrainResult
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.screens.tightenOverview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** v1.1 "Understand your Strain / Recovery / Sleep" + the what · why · next overview (roadmap/v1.1/understand.md). */
class UnderstandTest {
    private val zone = ZoneId.systemDefault()
    private val demo = ScoreEngine.computeAll(DemoData.generate(40, zone), UserProfile(), zone).takeLast(30)
    private val day = LocalDate.of(2026, 10, 20)

    private fun sentences(t: String) = t.trim().split(Regex("(?<=[.!?])\\s+(?=[A-Z0-9])")).size

    private fun score(
        date: LocalDate = day, rec: Int? = 60, zHrv: Double? = 0.0, zRhr: Double? = 0.0, zSleep: Double? = 0.0, zResp: Double? = 0.0,
        strain: Double? = 11.0, zones: List<Double> = listOf(60.0, 30.0, 15.0, 10.0, 0.0), coverage: Double = 22 * 60.0,
        asleep: Double = 420.0, need: Double = 480.0, inBed: Double = 460.0, eff: Double? = 0.91, restor: Double? = 0.42, cons: Double? = 0.85, debt: Double = 20.0,
        stages: Boolean = true, exercise: Double? = 35.0, active: Double? = 500.0, hrv: Double? = 55.0, rhr: Double? = 56.0, resp: Double? = 14.5,
    ) = DailyScore(
        date,
        RecoveryResult(rec, if (rec == null) RecoveryStatus.CALIBRATING else RecoveryStatus.OK, zHrv != null, zHrv, zRhr, zSleep, zResp, if (rec == null) 2 else 20, 52.0, 45.0, 60.0, 57.0),
        StrainResult(strain, 100.0, 100.0, zones, 80.0, 160.0, coverage),
        SleepResult(80, need, asleep, inBed, (asleep / need).coerceAtMost(1.0), eff, restor, cons, debt, 90.0, 85.0, 245.0, 40.0,
            Instant.parse("2026-10-19T17:00:00Z"), Instant.parse("2026-10-20T01:00:00Z"), stages),
        rhr, false, hrv, resp, 97.0, 8000, active, exercise,
    )

    /** 7 nights so SleepTiming.consistencyShown returns a number, earlier days carry normal energy for "vs your normal". */
    private fun week(last: DailyScore) = (7 downTo 1).map { score(date = last.date.minusDays(it.toLong())) } + last

    @Test fun targetsMatchRuleCoach() {
        listOf(null, 10, 33, 34, 66, 67, 99).forEach { r -> assertEquals(Understand.targetText(r), RuleCoach.strainTarget(r)) }
        assertEquals(14..17, Understand.target(80)); assertEquals(5..9, Understand.target(20)); assertEquals(8..11, Understand.target(null))
    }

    @Test fun bandThresholds() {
        assertEquals(FactorBand.OPTIMAL, Understand.bandHigh(0.85, 0.70, 0.85))
        assertEquals(FactorBand.SUFFICIENT, Understand.bandHigh(0.849, 0.70, 0.85))
        assertEquals(FactorBand.POOR, Understand.bandHigh(0.69, 0.70, 0.85))
        assertEquals(FactorBand.OPTIMAL, Understand.bandLow(30.0, 30.0, 90.0))
        assertEquals(FactorBand.SUFFICIENT, Understand.bandLow(60.0, 30.0, 90.0))
        assertEquals(FactorBand.POOR, Understand.bandLow(91.0, 30.0, 90.0))
    }

    @Test fun sleepRowsLikeWhoop() {
        val all = week(score(asleep = 355.0, need = 480.0, cons = 0.45, eff = 0.98))
        val u = Understand.sleep(all.last(), all)
        val byKey = u.rows.associateBy { it.key }
        assertEquals(listOf("hours", "consistency", "efficiency", "restorative", "debt"), u.rows.map { it.key })
        assertEquals(FactorBand.SUFFICIENT, byKey["hours"]!!.band) // 74 % of need
        assertTrue(byKey["hours"]!!.value.endsWith("74%"))
        assertEquals(FactorBand.POOR, byKey["consistency"]!!.band) // 45 %
        assertEquals(FactorBand.OPTIMAL, byKey["efficiency"]!!.band) // 98 %
        assertEquals("Sleep consistency held it back; 3 of 5 factors are optimal.", u.summary)
        assertEquals("Sleep efficiency was strong (98%); sleep consistency held it back (45%).", u.overview.why)
        assertTrue(u.overview.next.contains("30 minutes of your usual time"))
        assertTrue(u.explainer.contains("tonight's need is 8:00"))
        // Without stages efficiency and deep/REM are not rated (they'd be meaningless).
        val noStages = Understand.sleep(score(stages = false), listOf(score(stages = false)))
        assertFalse(noStages.rows.any { it.key == "efficiency" || it.key == "restorative" })
        // No night at all: no rows, a plain overview.
        val none = Understand.sleep(score(inBed = 0.0), listOf(score(inBed = 0.0)))
        assertTrue(none.rows.isEmpty()); assertEquals("No sleep recorded for last night.", none.overview.what)
    }

    @Test fun strainRowsAndTarget() {
        val evening = LocalDateTime.of(day, java.time.LocalTime.of(22, 0))
        val u = Understand.strain(score(rec = 72, strain = 15.2).let { week(it) }.last(), week(score(rec = 72, strain = 15.2)), evening)
        val k = u.rows.associateBy { it.key }
        assertTrue(u.rows.size in 3..5)
        assertEquals(FactorBand.OPTIMAL, k["target"]!!.band)
        assertEquals("15.2 · aim 14–17", k["target"]!!.value)
        assertEquals(FactorBand.OPTIMAL, k["zones"]!!.band) // 25 min in Z3–Z5
        assertNotNull(k["energy"]); assertEquals(FactorBand.OPTIMAL, k["energy"]!!.band)
        assertTrue(u.explainer.contains("0–21") && u.explainer.contains("at 72% today, that's 14–17"))
        // Well over the target for a red day = Poor, with a concrete "keep it easy".
        val over = Understand.strain(score(rec = 20, strain = 13.5), listOf(score(rec = 20, strain = 13.5)), evening)
        assertEquals(FactorBand.POOR, over.rows.first { it.key == "target" }.band)
        assertTrue(over.overview.next.contains("easy"))
        // Day in progress: a low growing factor is never "Poor" before 21:00, and "next" says how to reach the target.
        val morning = LocalDateTime.of(day, java.time.LocalTime.of(9, 0))
        val early = Understand.strain(score(rec = 72, strain = 4.0, zones = listOf(30.0, 5.0, 0.0, 0.0, 0.0), exercise = 0.0, coverage = 8 * 60.0), listOf(score(rec = 72, strain = 4.0, exercise = 0.0)), morning)
        assertFalse(early.rows.any { it.band == FactorBand.POOR })
        assertTrue(early.overview.what.contains("so far"))
        assertTrue(early.overview.next.startsWith("Add about"))
    }

    @Test fun recoveryRowsAndDrivers() {
        val d = score(rec = 41, zHrv = -1.4, zRhr = 0.6, zSleep = -0.3, zResp = -0.2, hrv = 40.0, rhr = 54.0)
        val u = Understand.recovery(d, week(d))
        val k = u.rows.associateBy { it.key }
        assertEquals(listOf("hrv", "rhr", "sleep", "breathing"), u.rows.map { it.key })
        assertEquals(FactorBand.POOR, k["hrv"]!!.band); assertEquals("40 ms · usual 52", k["hrv"]!!.value)
        assertEquals(FactorBand.OPTIMAL, k["rhr"]!!.band)
        assertEquals(FactorBand.OPTIMAL, k["breathing"]!!.band)
        assertEquals("Recovery is 41%, Fair.", u.overview.what)
        assertTrue(u.overview.why, u.overview.why.startsWith("HRV pulled it down (40 ms · usual 52)"))
        assertTrue(u.overview.next.contains("10–13"))
        // Calibrating: no ratings, plain summary.
        val cal = Understand.recovery(score(rec = null, zHrv = null, zRhr = null, zSleep = null, zResp = null), emptyList())
        assertTrue(cal.summary.startsWith("Calibrating"))
        assertTrue(cal.overview.what.contains("calibrating"))
    }

    @Test fun overviewsAreShort() {
        val now = LocalDateTime.now(zone)
        val d = demo.last()
        listOf(Understand.strain(d, demo, now), Understand.recovery(d, demo), Understand.sleep(d, demo)).forEach { u ->
            assertTrue("${u.metric}: ${u.overview.text}", sentences(u.overview.text) <= 3)
            assertTrue(u.rows.size <= 5)
            u.rows.forEach { r -> assertTrue(r.frac in 0f..1f); r.ticks.forEach { t -> assertTrue(t in 0f..1f) }; assertTrue(r.explain.length < 110) }
        }
        val rules = RuleCoach.note(demo, zone)
        assertTrue(rules.today, sentences(rules.today) <= 3)
        assertTrue(rules.today.contains(rules.strainTarget) && rules.today.contains(rules.bedtime))
        RuleCoach.meanings(demo).forEach { (k, v) -> assertTrue("$k: $v", sentences(v) <= 3) }
        assertTrue(RuleCoach.meanings(demo).keys.containsAll(listOf("recovery", "strain", "sleep")))
    }

    @Test fun summaryCarriesFactorsForTheAi() {
        val o = CoachSummary.build(demo, zone = zone)
        val f = o.getJSONObject("factors")
        assertTrue(f.has("strain") && f.has("recovery") && f.has("sleep"))
        assertTrue(o.getString("strain_target").contains("–"))
        // Prompt text asks for what · why · next in ≤ 3 sentences and forbids hedging walls.
        assertTrue(Coach.NOTE_TASK.contains("at most 3 short sentences"))
        assertTrue(Coach.NOTE_TASK.contains("What to do next"))
        assertTrue(Coach.SYSTEM_RULES.contains("don't repeat disclaimers"))
        assertTrue(Coach.SYSTEM_RULES.contains("not Whoop's"))
    }

    /** v1.3.5: recovery state labels are Optimal / Fair / Low everywhere (renamed from Primed / Moderate), thresholds unchanged. */
    @Test fun recoveryLabelsAreOptimalFairLow() {
        val st = { r: Int -> com.deb.pulse.ui.screens.recoveryStatus(score(rec = r)).text }
        assertEquals("OPTIMAL", st(67)); assertEquals("OPTIMAL", st(99))
        assertEquals("FAIR", st(66)); assertEquals("FAIR", st(34))
        assertEquals("LOW", st(33)); assertEquals("LOW", st(1))
        assertEquals("Recovery is 82%, Optimal.", Understand.recovery(score(rec = 82), emptyList()).overview.what)
        assertEquals("Recovery is 20%, Low.", Understand.recovery(score(rec = 20), emptyList()).overview.what)
        // The coach gets the same word and is told to use it.
        val r = CoachSummary.build(demo, zone = zone).getJSONObject("recovery")
        val pct = r.opt("score_pct")
        if (pct is Int) assertEquals(if (pct >= 67) "Optimal" else if (pct >= 34) "Fair" else "Low", r.getString("state"))
        assertTrue(Coach.SYSTEM_RULES.contains("Optimal (67 % and up), Fair (34-66 %) and Low (under 34 %)"))
        // No recovery copy left with the old words.
        val all = listOf(Understand.recovery(score(rec = 50), emptyList()), Understand.strain(score(rec = 50), emptyList()))
        all.forEach { u -> val t = (u.explainer + u.overview.text).lowercase(); assertFalse(t, t.contains("primed")) }
    }

    @Test fun tightenCutsToThreeSentences() {
        val long = "Recovery is 62 %. HRV is up at 58 ms vs 52 ms. It might be good. You should consider training. Bed by 22:45."
        assertEquals("Recovery is 62 %. HRV is up at 58 ms vs 52 ms. It might be good.", tightenOverview(long))
        assertEquals("Sleep need is 7.5 h tonight. Go to bed by 22:30.", tightenOverview("Sleep need is 7.5 h tonight.  Go to bed by 22:30."))
    }
}
