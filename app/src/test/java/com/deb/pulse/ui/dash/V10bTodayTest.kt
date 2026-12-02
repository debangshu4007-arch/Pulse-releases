package com.deb.pulse.ui.dash

import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.score.insights.InsightMetric
import com.deb.pulse.score.insights.Regularity
import com.deb.pulse.score.insights.RegularityStatus
import com.deb.pulse.ui.insights.InsightsRoutes
import com.deb.pulse.ui.insights.regularityOf
import com.deb.pulse.ui.screens.BodyScanText
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.insightMetricFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** v10b-today wiring + copy rules (insights.md, design review #11 / #15). */
class V10bTodayTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val scores = ScoreEngine.computeAll(DemoData.generate(40, zone), UserProfile(), zone).takeLast(30)

    @Test fun regularityCardIsCatalogueOnlyAfterBedwake() {
        val s = CardRegistry["regularity"]!!
        assertFalse(s.defaultVisible)
        assertEquals("bedwake", s.defaultAfter)
        assertEquals(CardTarget.Route(InsightsRoutes.REGULARITY), s.target)
        assertEquals(CardSize.FULL, s.defaultSize); assertFalse(s.resizable)
        // existing layouts don't change: the default layout doesn't show it
        assertFalse(DashboardLayout.default().isVisible("regularity"))
        val ids = CardRegistry.ids
        assertEquals(ids.indexOf("bedwake") + 1, ids.indexOf("regularity"))
    }

    @Test fun detailBaselineMapping() {
        val d = scores.last()
        assertEquals(InsightMetric.RHR, insightMetricFor(Detail.RHR, d))
        assertEquals(InsightMetric.HRV, insightMetricFor(Detail.HRV, d))
        assertEquals(InsightMetric.SLEEP_DURATION, insightMetricFor(Detail.SLEEP, d))
        assertEquals(InsightMetric.RESP_RATE, insightMetricFor(Detail.BREATHING, d))
        assertEquals(InsightMetric.SPO2, insightMetricFor(Detail.SPO2, d))
        assertEquals(InsightMetric.STEPS, insightMetricFor(Detail.STEPS, d))
        assertEquals(InsightMetric.STRAIN, insightMetricFor(Detail.STRAIN, d))
        assertEquals(InsightMetric.RECOVERY, insightMetricFor(Detail.RECOVERY, d))
        assertEquals(InsightMetric.RECOVERY, insightMetricFor(Detail.DRIVERS, d))
        listOf(Detail.HR, Detail.DEBT, Detail.BEDWAKE).forEach { assertNull(insightMetricFor(it, d)) }
    }

    @Test fun regularityUsesRealNightsWithScoreFallback() {
        val today = scores.last().date
        val fromScores = regularityOf(scores, null, today, zone)
        assertEquals(Regularity.fromScores(scores), fromScores.nights)
        assertTrue(fromScores.result.status != RegularityStatus.NO_DATA)
        // stored stage nights win when there are at least as many
        val stored = Regularity.fromScores(scores)
        assertEquals(stored, regularityOf(scores, stored, today, zone).nights)
        // an empty store falls back to the scored nights; nothing at all = NO_DATA (never demo data)
        assertEquals(fromScores.nights, regularityOf(scores, emptyList(), today, zone).nights)
        assertEquals(RegularityStatus.NO_DATA, regularityOf(emptyList(), null, today, zone).result.status)
    }

    @Test fun bodyScanAllSameCollapses() {
        assertEquals("Balanced", BodyScanText.allSame(List(10) { "BALANCED" }))
        assertEquals("All 10 muscle groups balanced this week.", BodyScanText.allSameSentence("Balanced", 10, 7))
        assertEquals("All 4 muscle groups balanced over the last 30 days.", BodyScanText.allSameSentence("Balanced", 4, 30))
        assertNull(BodyScanText.allSame(listOf("BALANCED", "HIGH")))
        assertNull(BodyScanText.allSame(listOf("BALANCED")))
    }

    @Test fun calloutsAreSentenceCase() {
        assertEquals("Quads · load 104% · 3 sessions/30d · balanced", BodyScanText.sentenceCallout("QUADS · LOAD 104% · 3 SESSIONS/30D · BALANCED"))
        assertEquals("Heart · 52 bpm · Normal", BodyScanText.sentenceCallout("Heart · 52 bpm · Normal"))
    }
}
