package com.deb.pulse.ui.log

import com.deb.pulse.log.Bp
import com.deb.pulse.log.LogHistory
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class BpTrendsTest {
    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 12, 2)
    private val now = today.atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

    private fun bp(id: String, daysAgo: Long, sys: Int, dia: Int, pulse: Int? = null, src: SourceType = SourceType.MANUAL, deleted: Boolean = false): LogRecord {
        val ts = today.minusDays(daysAgo).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        return LogRecord(
            id = id,
            metricKey = MetricKey.BP,
            ts = ts,
            value = sys.toDouble(),
            unit = Units.MMHG,
            payload = Bp(sys = sys, dia = dia, pulse = pulse),
            sourceType = src,
            sourceName = if (src == SourceType.IMPORTED_HC) "Omron" else null,
            createdAt = ts,
            updatedAt = ts,
            deletedAt = if (deleted) ts + 1000 else null,
        )
    }

    @Test fun emptyAndSinglePoint() {
        assertNull(BpTrends.summarize(emptyList(), 30, now, zone))
        val one = BpTrends.summarize(listOf(bp("1", 0, 122, 78, pulse = 64)), 30, now, zone)!!
        assertEquals(1, one.points.size)
        assertEquals(122, one.avgSys)
        assertEquals(78, one.avgDia)
        assertEquals(64, one.avgPulse)
    }

    @Test fun windowFilteringAveragesAndDeletedExcluded() {
        val recs = listOf(
            bp("old90", 45, 140, 90, pulse = 80),
            bp("d20", 20, 130, 84, pulse = 70),
            bp("d2", 2, 120, 76, pulse = 60),
            bp("del", 1, 200, 120, deleted = true),
        )
        val s7 = BpTrends.summarize(recs, 7, now, zone)!!
        assertEquals(1, s7.points.size)
        assertEquals(120, s7.avgSys)
        assertEquals(76, s7.avgDia)

        val s30 = BpTrends.summarize(recs, 30, now, zone)!!
        assertEquals(2, s30.points.size)
        assertEquals(125, s30.avgSys)
        assertEquals(80, s30.avgDia)
        assertEquals(65, s30.avgPulse)
        assertEquals(120, s30.minSys)
        assertEquals(130, s30.maxSys)

        val s90 = BpTrends.summarize(recs, 90, now, zone)!!
        assertEquals(3, s90.points.size)
        assertEquals(130, s90.avgSys)
    }

    @Test fun hcBpDeduplicatesWithManualWithinTwoMinutes() {
        val t = now
        val manual = bp("m1", 0, 124, 82).copy(ts = t)
        val hcDup = bp("hc1", 0, 124, 82, src = SourceType.IMPORTED_HC).copy(ts = t + 60_000L)
        val hcOther = bp("hc2", 1, 118, 76, src = SourceType.IMPORTED_HC)
        val collapsed = LogHistory.collapse(listOf(hcDup, manual, hcOther))
        assertEquals(2, collapsed.size)
        assertEquals("m1", collapsed[0].record.id)
        assertEquals(listOf("Omron"), collapsed[0].alsoIn)
        assertEquals("hc2", collapsed[1].record.id)
    }
}
