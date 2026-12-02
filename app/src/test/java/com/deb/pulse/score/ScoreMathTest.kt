package com.deb.pulse.score

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ScoreMathTest {
    private val zone: ZoneId = ZoneId.of("Asia/Kolkata")
    private val profile = UserProfile(age = 28, sex = Sex.MALE)

    private fun at(day: LocalDate, h: Int, m: Int = 0): Instant =
        ZonedDateTime.of(day.atTime(h, m), zone).toInstant()

    private fun constantHr(start: Instant, minutes: Int, bpm: Double, stepSec: Long = 60): List<HrSample> =
        (0..(minutes * 60 / stepSec)).map { HrSample(start.plusSeconds(it * stepSec), bpm) }

    // ---------- stats
    @Test fun phiKnownValues() {
        assertEquals(0.5, Stats.phi(0.0), 1e-6)
        assertEquals(0.8413, Stats.phi(1.0), 1e-3)
        assertEquals(0.0228, Stats.phi(-2.0), 1e-3)
    }

    @Test fun maxHrTanaka() = assertEquals(188.4, UserProfile(age = 28).maxHr, 1e-9)

    // ---------- strain
    @Test fun strainZeroWhenAtRest() {
        val r = StrainCalculator.compute(constantHr(Instant.EPOCH, 600, 55.0), 60.0, profile)
        assertEquals(0.0, r.trimp, 1e-9)
        assertEquals(0.0, r.strain!!, 1e-9)
    }

    @Test fun banisterTrimpMatchesHandCalc() {
        // 60 min at HRr = 0.5 -> 60 * 0.5 * 0.64 * e^(1.92*0.5)
        val rest = 60.0
        val hr = rest + 0.5 * (profile.maxHr - rest)
        val r = StrainCalculator.compute(constantHr(Instant.EPOCH, 60, hr), rest, profile)
        val expected = 60 * 0.5 * 0.64 * Math.exp(1.92 * 0.5)
        assertEquals(expected, r.trimp, 0.01)
    }

    @Test fun femaleWeightingLower() {
        val rest = 60.0; val hr = 160.0
        val m = StrainCalculator.compute(constantHr(Instant.EPOCH, 60, hr), rest, profile)
        val f = StrainCalculator.compute(constantHr(Instant.EPOCH, 60, hr), rest, profile.copy(sex = Sex.FEMALE))
        assertTrue(f.trimp < m.trimp)
    }

    @Test fun strainIsMonotonicAndCapped() {
        var last = -1.0
        for (t in listOf(0.0, 5.0, 20.0, 80.0, 200.0, 500.0, 2000.0, 1e6)) {
            val s = StrainCalculator.trimpToStrain(t)
            assertTrue(s >= last); assertTrue(s <= 21.0); last = s
        }
        assertEquals(12.7, StrainCalculator.trimpToStrain(80.0), 0.2)
        assertTrue(StrainCalculator.trimpToStrain(1e6) > 20.5)
    }

    @Test fun gapsAreNotCounted() {
        val a = constantHr(Instant.EPOCH, 30, 150.0)
        val b = constantHr(Instant.EPOCH.plusSeconds(3 * 3600), 30, 150.0)
        val r = StrainCalculator.compute(a + b, 60.0, profile)
        assertEquals(60.0, r.coverageMin, 0.01)
    }

    @Test fun zonesUseMaxHrPercent() {
        val hr = 0.85 * profile.maxHr // zone 4
        val r = StrainCalculator.compute(constantHr(Instant.EPOCH, 40, hr), 60.0, profile)
        assertEquals(40.0, r.zoneMinutes[3], 0.01)
        assertEquals(160.0, r.edwardsTrimp, 0.1)
    }

    @Test fun strainNullWhenTooLittleData() {
        val r = StrainCalculator.compute(constantHr(Instant.EPOCH, 10, 120.0), 60.0, profile)
        assertNull(r.strain)
    }

    // ---------- sleep
    private fun night(day: LocalDate, bedH: Int, bedM: Int, hours: Double, deepFrac: Double = 0.15, remFrac: Double = 0.22, awakeMin: Double = 20.0): SleepNight {
        val start = at(day.minusDays(1), bedH, bedM).let { if (bedH < 12) at(day, bedH, bedM) else it }
        val asleepMin = hours * 60
        val deep = asleepMin * deepFrac; val rem = asleepMin * remFrac; val light = asleepMin - deep - rem
        var t = start
        fun span(min: Double, s: Stage): StageSpan { val e = t.plusSeconds((min * 60).toLong()); val sp = StageSpan(t, e, s); t = e; return sp }
        val stages = listOf(span(awakeMin / 2, Stage.AWAKE), span(light, Stage.LIGHT), span(deep, Stage.DEEP), span(rem, Stage.REM), span(awakeMin / 2, Stage.AWAKE))
        return SleepNight(start, t, stages)
    }

    @Test fun sleepNeedAdjustsForStrainAndDebt() {
        assertEquals(0.0, SleepCalculator.strainAdjustmentMin(8.0), 1e-9)
        assertEquals(45.0, SleepCalculator.strainAdjustmentMin(21.0), 1e-9)
        assertEquals(0.5 * 60 + 0.3 * 30, SleepCalculator.debtMin(listOf(390.0, 420.0, 480.0), 450.0), 1e-9)
        assertEquals(120.0, SleepCalculator.debtMin(listOf(0.0, 0.0, 0.0), 450.0), 1e-9)
    }

    @Test fun fullNightScoresHigh() {
        val d = LocalDate.of(2026, 10, 20)
        val prior = (1..7).map { night(d.minusDays(it.toLong()), 23, 0, 7.6) }
        val r = SleepCalculator.compute(night(d, 23, 0, 7.6), 8.0, List(3) { 456.0 }, prior, profile, zone)
        assertTrue("score ${r.score}", r.score!! >= 90)
        assertEquals(1.0, r.consistency!!, 0.02)
    }

    @Test fun shortIrregularNightScoresLow() {
        val d = LocalDate.of(2026, 10, 20)
        val prior = (1..7).map { night(d.minusDays(it.toLong()), 23, 0, 7.5) }
        val r = SleepCalculator.compute(night(d, 2, 30, 4.5, deepFrac = 0.05, remFrac = 0.1, awakeMin = 70.0), 15.0, List(3) { 450.0 }, prior, profile, zone)
        assertTrue("score ${r.score}", r.score!! < 60)
    }

    @Test fun sleepNeedOverrideUsed() {
        val r = SleepCalculator.compute(null, null, emptyList(), emptyList(), profile.copy(sleepNeedOverrideMin = 480.0), zone)
        assertEquals(480.0, r.needMin, 1e-9)
        assertNull(r.score)
    }

    @Test fun consistencyHandlesMidnightWrap() {
        val d = LocalDate.of(2026, 10, 20)
        val prior = (1..7).map { night(d.minusDays(it.toLong()), 23, 50, 7.5) }
        val tonight = night(d, 0, 10, 7.5) // 20 min later, across midnight
        val c = SleepCalculator.consistency(tonight, prior, zone)!!
        assertTrue("c=$c", c > 0.8)
    }

    // ---------- recovery
    private val stableBaseline = RecoveryCalculator.Baseline(
        hrv = List(20) { 50.0 + (it % 5 - 2) * 3 },
        rhr = List(20) { 56.0 + (it % 3 - 1) },
        resp = List(20) { 14.5 + (it % 3 - 1) * 0.2 },
    )

    @Test fun calibratingBelowFourDays() {
        val b = RecoveryCalculator.Baseline(listOf(50.0, 52.0, 48.0), listOf(56.0, 57.0, 55.0), emptyList())
        val r = RecoveryCalculator.compute(50.0, 56.0, null, 0.9, b)
        assertEquals(RecoveryStatus.CALIBRATING, r.status)
        assertNull(r.score)
    }

    @Test fun noDataWhenNoHeartMetrics() {
        assertEquals(RecoveryStatus.NO_DATA, RecoveryCalculator.compute(null, null, 14.0, 0.9, stableBaseline).status)
    }

    @Test fun averageDayIsMidYellowGreen() {
        val r = RecoveryCalculator.compute(50.0, 56.0, 14.5, 0.85, stableBaseline)
        assertEquals(RecoveryStatus.OK, r.status)
        assertTrue("score ${r.score}", r.score!! in 50..66)
    }

    @Test fun highHrvLowRhrIsGreen() {
        val r = RecoveryCalculator.compute(65.0, 52.0, 14.5, 1.0, stableBaseline)
        assertEquals(RecoveryCalculator.Band.GREEN, RecoveryCalculator.band(r.score!!))
    }

    @Test fun lowHrvHighRhrIsRed() {
        val r = RecoveryCalculator.compute(35.0, 63.0, 16.5, 0.6, stableBaseline)
        assertEquals(RecoveryCalculator.Band.RED, RecoveryCalculator.band(r.score!!))
    }

    @Test fun degradesWithoutHrv() {
        val noHrv = stableBaseline.copy(hrv = emptyList())
        val r = RecoveryCalculator.compute(null, 52.0, 14.5, 0.95, noHrv)
        assertEquals(RecoveryStatus.OK, r.status)
        assertTrue(!r.usedHrv)
        assertNull(r.zHrv)
        assertNotNull(r.score)
        assertTrue(r.score!! > 60)
    }

    @Test fun respiratoryDeviationOnlyPenalises() {
        val normal = RecoveryCalculator.compute(50.0, 56.0, 14.5, 0.85, stableBaseline).score!!
        val high = RecoveryCalculator.compute(50.0, 56.0, 17.0, 0.85, stableBaseline).score!!
        val low = RecoveryCalculator.compute(50.0, 56.0, 12.0, 0.85, stableBaseline).score!!
        assertTrue(high < normal && low < normal)
    }

    @Test fun scoresClampedTo1to99() {
        val best = RecoveryCalculator.compute(500.0, 30.0, 14.5, 1.0, stableBaseline).score!!
        val worst = RecoveryCalculator.compute(5.0, 120.0, 30.0, 0.0, stableBaseline).score!!
        assertTrue(best <= 99 && worst >= 1)
    }

    // ---------- engine
    @Test fun engineEndToEnd() {
        val start = LocalDate.of(2026, 9, 1)
        val days = (0 until 10).map { i ->
            val d = start.plusDays(i.toLong())
            DailyInputs(
                date = d,
                sleep = night(d, 23, 0, 7.5),
                restingHr = 56.0 + (i % 3),
                hrvRmssd = 48.0 + (i % 4) * 2,
                respRate = 14.5,
                hrSamples = constantHr(at(d, 7), 600, 75.0) + constantHr(at(d, 18), 45, 160.0),
            )
        }
        val scores = ScoreEngine.computeAll(days, profile, zone)
        assertEquals(10, scores.size)
        assertEquals(RecoveryStatus.CALIBRATING, scores[0].recovery.status)
        assertEquals(RecoveryStatus.OK, scores[9].recovery.status)
        assertTrue(scores.all { it.strain.strain != null && it.strain.strain!! in 8.0..21.0 })
        assertTrue(scores.all { it.sleep.score != null })
    }
}
