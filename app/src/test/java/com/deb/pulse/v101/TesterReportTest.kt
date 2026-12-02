package com.deb.pulse.v101

import com.deb.pulse.diag.TesterReport
import com.deb.pulse.score.RecoveryStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** v1.0.1 Settings › About › Copy tester report. */
class TesterReportTest {
    private val today = LocalDate.of(2026, 11, 5)
    private val now = today.atTime(21, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val device = TesterReport.Device("Xiaomi", "2312DRA50I", "14", 34)

    private fun input(scores: List<com.deb.pulse.score.DailyScore>, workouts: List<Long> = emptyList(), mode: String = "Auto", cloud: Boolean = true, apple: Boolean = false) =
        TesterReport.Input("1.0.1", 29, device, mode, healthConnect = true, cloudConnected = cloud, appleImport = apple, demo = false,
            scores = scores, workoutStarts = workouts, theme = "Pulse", today = today, nowMs = now)

    @Test fun fullReport() {
        val scores = listOf(
            V101Fixtures.day(today.minusDays(10), hrv = 61.0),                        // outside the week
            V101Fixtures.day(today.minusDays(2), hrv = null, resp = null),
            V101Fixtures.day(today, V101Fixtures.rec(72, baselineDays = 41), hrv = null, resp = null, steps = 0),
        )
        val txt = TesterReport.format(input(scores, workouts = listOf(now - 2 * 86_400_000L)))
        assertEquals("""
            Pulse tester report
            App: 1.0.1 (29)
            Phone: Xiaomi 2312DRA50I · Android 14 (API 34)
            Data source: Auto · Health Connect + Google Health cloud
            Data in the last 7 days:
              HRV: no
              Resting HR: yes
              Sleep: yes
              Resp rate: no
              Steps: yes
              Workouts: yes
            Recovery baseline: 30 days (scored)
            Theme: Pulse
        """.trimIndent(), txt)
    }

    @Test fun calibratingAndSources() {
        val cal = listOf(V101Fixtures.day(today, V101Fixtures.rec(null, RecoveryStatus.CALIBRATING, 2)))
        assertEquals("calibrating, 2 of 4 nights", TesterReport.baselineText(cal))
        assertEquals("no data", TesterReport.baselineText(emptyList()))
        assertEquals("Health Connect", TesterReport.sources(input(cal, mode = "Phone")))
        assertEquals("Google Health cloud (not connected) + Apple Health import", TesterReport.sources(input(cal, mode = "Cloud", cloud = false, apple = true)))
        val m = TesterReport.metrics7d(cal, listOf(now - 8 * 86_400_000L), today, now)
        assertFalse(m.getValue("Workouts"))
        assertEquals(listOf("HRV", "Resting HR", "Sleep", "Resp rate", "Steps", "Workouts"), m.keys.toList())
    }

    @Test fun noPersonalDataOrValues() {
        val scores = listOf(V101Fixtures.day(today, V101Fixtures.rec(72), hrv = 63.0, rhr = 52.0, steps = 12345))
        val txt = TesterReport.format(input(scores))
        listOf("63", "52", "12345", "72", "@", "gmail").forEach { assertFalse(it, txt.contains(it)) }
        assertTrue(txt.lines().all { it.length < 120 })
    }
}
