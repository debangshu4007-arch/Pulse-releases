package com.deb.pulse.sources

import com.deb.pulse.ui.sources.Ago
import com.deb.pulse.ui.sources.MetricLine
import org.junit.Assert.assertEquals
import org.junit.Test

class DataSyncUiTest {
    @Test fun ago() {
        val n = 10_000_000_000L
        assertEquals("never", Ago.of(null, n))
        assertEquals("just now", Ago.of(n - 30_000, n))
        assertEquals("12 min ago", Ago.of(n - 12 * 60_000, n))
        assertEquals("3 h ago", Ago.of(n - 3 * 3_600_000, n))
        assertEquals("4 d ago", Ago.of(n - 4 * 86_400_000L, n))
        assertEquals("180 KB", Ago.bytes(184_320))
        assertEquals("1.5 MB", Ago.bytes(1_572_864))
    }

    @Test fun metricLine() {
        val oura = "com.ouraring.oura"; val fit = "com.fitbit.FitbitMobile"
        var s = SourcesState()
        assertEquals("No source yet", MetricLine.of(SourceMetric.SLEEP, s))
        s = SourcesCodec.record(s, SourceMetric.SLEEP, mapOf(oura to Seen(2, 1), fit to Seen(1, 1)), oura)
        assertEquals("Auto · Oura · 2 sources", MetricLine.of(SourceMetric.SLEEP, s))
        assertEquals(listOf(oura, fit), MetricLine.origins(SourceMetric.SLEEP, s))
        s = s.copy(overrides = s.overrides.with(SourceMetric.SLEEP, fit))
        assertEquals("Google Health · your pick", MetricLine.of(SourceMetric.SLEEP, s))
        s = s.copy(overrides = s.overrides.with(SourceMetric.SLEEP, "com.whoop.android"))
        assertEquals("WHOOP · your pick (no data yet, Auto fills in)", MetricLine.of(SourceMetric.SLEEP, s))
    }

    @Test fun backupMerge() {
        val now = 1_000L
        fun rec(id: String, upd: Long, imp: Boolean = false) = com.deb.pulse.log.LogRecord(id, com.deb.pulse.log.MetricKey.WATER, now, payload = com.deb.pulse.log.Water(250.0),
            sourceType = if (imp) com.deb.pulse.log.SourceType.IMPORTED_HC else com.deb.pulse.log.SourceType.MANUAL, sourceRef = if (imp) "x" else null,
            hcSyncedVersion = upd, createdAt = now, updatedAt = upd)
        val local = mapOf("a" to 5L, "b" to 10L)
        val out = com.deb.pulse.backup.BackupMerge.logsToApply(listOf(rec("a", 9), rec("b", 9), rec("c", 1), rec("d", 1, imp = true))) { local[it] }
        assertEquals(listOf("a", "c"), out.map { it.id })
        assertEquals(null, out.first().hcSyncedVersion)
    }
}

class BodyCompCacheTest {
    @Test fun codecMergeFormat() {
        val a = listOf(BodyLatest(SourceMetric.WEIGHT, 72.4, 10), BodyLatest(SourceMetric.HEIGHT, 1.78, 5))
        assertEquals(a, BodyCompCache.decode(BodyCompCache.encode(a)))
        val m = BodyCompCache.merge(a, listOf(BodyLatest(SourceMetric.WEIGHT, 71.0, 20), BodyLatest(SourceMetric.HEIGHT, 1.70, 1)))
        assertEquals(71.0, m.first { it.metric == SourceMetric.WEIGHT }.value, 1e-9)
        assertEquals(1.78, m.first { it.metric == SourceMetric.HEIGHT }.value, 1e-9)
        assertEquals("178 cm", com.deb.pulse.ui.sources.BodyFmt.of(BodyLatest(SourceMetric.HEIGHT, 1.78, 0)))
        assertEquals("1,642 kcal/day", com.deb.pulse.ui.sources.BodyFmt.of(BodyLatest(SourceMetric.BMR, 1642.0, 0)))
        assertEquals(emptyList<BodyLatest>(), BodyCompCache.decode("bad"))
    }
}
