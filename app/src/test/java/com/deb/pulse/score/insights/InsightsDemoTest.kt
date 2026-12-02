package com.deb.pulse.score.insights

import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import kotlin.math.abs

/** Insights on the demo data set end to end (needs the app's DemoData, so Gradle only). */
class InsightsDemoTest {
    private val zone = ZoneId.of("Asia/Kolkata")

    @Test fun allMetricsFromScores() {
        val scores = ScoreEngine.computeAll(DemoData.generate(45, zone), UserProfile(), zone)
        val t = scores.last().date
        val m = Baselines.all(scores, t)
        assertEquals(InsightMetric.entries.toSet(), m.keys)
        listOf(InsightMetric.RHR, InsightMetric.HRV, InsightMetric.SLEEP_DURATION, InsightMetric.RESP_RATE, InsightMetric.SPO2, InsightMetric.STEPS)
            .forEach { assertEquals(it.name, BaselineStatus.READY, m.getValue(it).status) }
        assertEquals(BaselineStatus.CALIBRATING, m.getValue(InsightMetric.WEIGHT).status) // no weight logs: nothing invented
        assertEquals(0, m.getValue(InsightMetric.WEIGHT).days)
        val rhr = m.getValue(InsightMetric.RHR)
        assertTrue(rhr.median!! in 52.0..59.0)
        assertTrue(rhr.low!! <= rhr.median!! && rhr.median!! <= rhr.high!!)
        assertTrue(abs(rhr.z!!) < 5)
        val inProg = Baselines.all(scores, t, todayInProgress = true)
        assertEquals(Verdict.IN_PROGRESS, inProg.getValue(InsightMetric.STEPS).verdict)
        assertNotNull(inProg.getValue(InsightMetric.RHR).z) // overnight metrics are final in the morning
    }

    @Test fun fromScoresAndDemo() {
        val scores = ScoreEngine.computeAll(DemoData.generate(30, zone), UserProfile(), zone)
        val n = Regularity.fromScores(scores)
        assertEquals(scores.count { it.sleep.bedtime != null }, n.size)
        val r = Regularity.compute(n, scores.last().date, zone)
        assertEquals(RegularityStatus.READY, r.status)
        assertTrue(r.score!! in 50..100) // demo bedtimes 22:20-23:50, sleep 6.3-8.1 h
        assertTrue(r.bedSdMin!! in 10.0..40.0)
        assertTrue(!r.usedStages)
        assertTrue(Regularity.explain(r).last().contains("isn't circadian"))
    }
}
