package com.deb.pulse.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.math.sin
import kotlin.random.Random

class IncrementalTest {
    private val profile = UserProfile(age = 28, sex = Sex.MALE)
    private val today = LocalDate.of(2026, 10, 25)

    /** Fitbit-like raw stream: one sample every 5 s for 16 h, with a 60-min workout and natural jitter. */
    private fun rawDay(seed: Int): List<HrSample> {
        val rnd = Random(seed)
        val start = Instant.parse("2026-10-25T01:30:00Z")
        return (0 until 16 * 3600 / 5).map { i ->
            val m = i * 5 / 60.0
            var hr = 72 + 8 * sin(m / 50.0) + rnd.nextDouble(-4.0, 4.0)
            if (m in 600.0..660.0) hr = 150 + 15 * sin(m / 3.0) + rnd.nextDouble(-5.0, 5.0)
            HrSample(start.plusSeconds(i * 5L), hr)
        }
    }

    @Test fun minuteBucketsGiveEquivalentStrain() {
        for (seed in 1..5) {
            val raw = rawDay(seed)
            val buckets = HrBuckets.toMinuteBuckets(raw)
            assertEquals(16 * 60, buckets.size)
            val a = StrainCalculator.compute(raw, 55.0, profile)
            val b = StrainCalculator.compute(buckets, 55.0, profile)
            assertEquals("trimp seed $seed", a.trimp, b.trimp, a.trimp * 0.02) // within 2 %
            assertEquals(a.strain!!, b.strain!!, 0.1)
            assertEquals(a.maxHr!!, b.maxHr!!, 1e-9) // bucket max preserves the true peak
            assertEquals(a.avgHr!!, b.avgHr!!, 0.5)
            assertEquals(a.coverageMin, b.coverageMin, 1.5)
            for (z in 0 until 5) assertEquals(a.zoneMinutes[z], b.zoneMinutes[z], 3.0)
        }
    }

    @Test fun integerRoundedBucketsStillEquivalent() {
        // Health Connect returns BPM_AVG as a Long.
        val raw = rawDay(9)
        val rounded = HrBuckets.toMinuteBuckets(raw).map { it.copy(bpm = Math.round(it.bpm).toDouble(), max = Math.round(it.max).toDouble()) }
        val a = StrainCalculator.compute(raw, 55.0, profile)
        val b = StrainCalculator.compute(rounded, 55.0, profile)
        assertEquals(a.strain!!, b.strain!!, 0.15)
    }

    @Test fun lowestRollingMean() {
        assertNull(HrBuckets.lowestRollingMean(List(9) { 50.0 }))
        val v = List(20) { 60.0 } + listOf(48.0, 49.0, 50.0, 49.0, 48.0) + List(20) { 60.0 }
        assertEquals(48.8, HrBuckets.lowestRollingMean(v)!!, 1e-9)
    }

    private fun complete(d: LocalDate) = CachedDay(DailyInputs(d), complete = true)

    @Test fun firstRunPlansNewestWeekThenBackfill() {
        val p = Incremental.plan(today, 60, emptyMap())
        assertEquals(2, p.size)
        assertEquals((6 downTo 0).map { today.minusDays(it.toLong()) }, p[0])
        assertEquals(53, p[1].size)
        assertEquals(today.minusDays(59), p[1].first())
    }

    @Test fun laterRunRereadsOnlyLastThreeDays() {
        val cached = (0 until 60).map { today.minusDays(it.toLong()) }.associateWith { complete(it) }
        val p = Incremental.plan(today, 60, cached)
        assertEquals(listOf(listOf(today.minusDays(2), today.minusDays(1), today)), p)
    }

    @Test fun incompleteOrMissingDaysAreRetried() {
        val cached = (1 until 60).map { today.minusDays(it.toLong()) }.associateWith { complete(it) }.toMutableMap()
        cached[today.minusDays(20)] = CachedDay(DailyInputs(today.minusDays(20)), complete = false)
        val p = Incremental.plan(today, 60, cached)
        assertEquals(1, p.size)
        assertEquals(listOf(today.minusDays(20), today.minusDays(2), today.minusDays(1), today), p[0])
    }

    @Test fun mergeKeepsCachedFieldsForUnfinishedKinds() {
        val d = today
        val old = DailyInputs(d, restingHr = 55.0, hrvRmssd = 50.0, steps = 8000, strain = StrainResult(10.0, 50.0, 60.0, List(5) { 0.0 }, 80.0, 150.0, 900.0))
        val fresh = DailyInputs(d, restingHr = 54.0, hrvRmssd = null, steps = 9000)
        // HRV + HR timed out; RHR and steps finished.
        val m = Incremental.mergeDay(old, fresh, setOf(Kind.RHR, Kind.AGG, Kind.SLEEP), hrDone = false)
        assertFalse(m.complete)
        assertEquals(54.0, m.inputs.restingHr!!, 0.0)
        assertEquals(50.0, m.inputs.hrvRmssd!!, 0.0) // kept
        assertEquals(9000L, m.inputs.steps)
        assertEquals(10.0, m.inputs.strain!!.strain!!, 0.0) // kept
        val all = Incremental.mergeDay(old, fresh, Kind.entries.toSet(), hrDone = true)
        assertTrue(all.complete)
        assertNull(all.inputs.hrvRmssd) // truly none now
        assertNull(all.inputs.strain) // recomputed later from fresh buckets
    }

    @Test fun attachStrainUsesCachedOrFresh() {
        val raw = HrBuckets.toMinuteBuckets(rawDay(3))
        val cachedStrain = StrainResult(7.0, 20.0, 30.0, List(5) { 0.0 }, 75.0, 120.0, 600.0)
        val days = listOf(
            DailyInputs(today.minusDays(1), restingHr = 55.0, strain = cachedStrain),
            DailyInputs(today, restingHr = null, hrSamples = raw),
        )
        val out = ScoreEngine.attachStrain(days, profile, setOf(today))
        assertEquals(cachedStrain, out[0].strain)
        assertEquals(StrainCalculator.compute(raw, 55.0, profile), out[1].strain) // RHR falls back to yesterday
        assertTrue(out.all { it.hrSamples.isEmpty() })
        // Scores from attached strain == scores computed directly from buckets
        val direct = ScoreEngine.computeAll(listOf(days[0], days[1]), profile, java.time.ZoneId.of("Asia/Kolkata"))
        val viaCache = ScoreEngine.computeAll(out, profile, java.time.ZoneId.of("Asia/Kolkata"))
        assertEquals(direct.last().strain, viaCache.last().strain)
    }
}
