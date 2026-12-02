package com.deb.pulse.sources

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class SourceResolverTest {
    private val GARMIN = "com.garmin.android.apps.connectmobile"
    private val OURA = "com.ouraring.oura"
    private val WHOOP = "com.whoop.android"
    private val FITBIT = "com.fitbit.FitbitMobile"
    private val EUFY = "com.eufylife.smarthome"
    private val PHONE = "android"
    private val STRAVA = "com.strava"
    private val PULSE = SourceCatalog.SELF
    private val t0 = Instant.parse("2026-10-29T06:00:00Z")
    private fun at(min: Long) = t0.plusSeconds(min * 60)

    // ---------------------------------------------------------------- pick

    @Test fun sleepPrefersDedicatedSleepWearableOverWatch() {
        val o = SourceResolver.pick(SourceMetric.SLEEP, listOf(OriginDay(GARMIN, 420.0), OriginDay(OURA, 400.0)))
        assertEquals(OURA, o)
    }

    @Test fun hrvPrefersSleepWearable() {
        // Point readings use presence + a small count bonus (SourceResolver.pointCompleteness), so rank decides.
        val c = SourceResolver::pointCompleteness
        assertEquals(WHOOP, SourceResolver.pick(SourceMetric.HRV, listOf(OriginDay(FITBIT, c(3)), OriginDay(WHOOP, c(1)), OriginDay(PHONE, c(50)))))
    }

    @Test fun weightPrefersScaleOverManualAndWatch() {
        assertEquals(EUFY, SourceResolver.pick(SourceMetric.WEIGHT, listOf(OriginDay(PULSE, 1.0), OriginDay(EUFY, 1.0), OriginDay(GARMIN, 1.0))))
    }

    @Test fun stepsPreferWatchOverPhone() {
        assertEquals(GARMIN, SourceResolver.pick(SourceMetric.STEPS, listOf(OriginDay(PHONE, 9000.0), OriginDay(GARMIN, 8800.0))))
    }

    @Test fun aSliverOfDataNeverBeatsAFullDay() {
        // A 20-minute ring nap vs a full night from a band: the ring is not a candidate (< 50 % of the best).
        assertEquals(FITBIT, SourceResolver.pick(SourceMetric.SLEEP, listOf(OriginDay(OURA, 20.0), OriginDay(FITBIT, 450.0))))
    }

    @Test fun sameRankThenMostCompleteThenMostRecent() {
        assertEquals(FITBIT, SourceResolver.pick(SourceMetric.STEPS, listOf(OriginDay(GARMIN, 7000.0), OriginDay(FITBIT, 9000.0))))
        assertEquals(GARMIN, SourceResolver.pick(SourceMetric.STEPS, listOf(OriginDay(FITBIT, 9000.0, at(0)), OriginDay(GARMIN, 9000.0, at(5)))))
    }

    @Test fun tieIsStable() {
        val a = SourceResolver.pick(SourceMetric.STEPS, listOf(OriginDay(GARMIN, 9000.0, at(0)), OriginDay(FITBIT, 9000.0, at(0))))
        val b = SourceResolver.pick(SourceMetric.STEPS, listOf(OriginDay(FITBIT, 9000.0, at(0)), OriginDay(GARMIN, 9000.0, at(0))))
        assertEquals(a, b)
    }

    @Test fun overrideWinsWhenItHasData() {
        assertEquals(PHONE, SourceResolver.pick(SourceMetric.STEPS, listOf(OriginDay(PHONE, 100.0), OriginDay(GARMIN, 9000.0)), override = PHONE))
    }

    @Test fun overrideWithoutDataFallsBackToAuto() {
        assertEquals(GARMIN, SourceResolver.pick(SourceMetric.STEPS, listOf(OriginDay(GARMIN, 9000.0)), override = OURA))
        assertEquals(GARMIN, SourceResolver.pick(SourceMetric.STEPS, listOf(OriginDay(GARMIN, 9000.0), OriginDay(PHONE, 0.0)), override = PHONE))
    }

    @Test fun noCandidates() {
        assertNull(SourceResolver.pick(SourceMetric.STEPS, emptyList()))
    }

    @Test fun unknownAppRanksBelowKnownDevices() {
        assertEquals(GARMIN, SourceResolver.pick(SourceMetric.SLEEP, listOf(OriginDay("com.example.unknown", 480.0), OriginDay(GARMIN, 470.0))))
    }

    // ---------------------------------------------------------------- perDay

    @Test fun perDayKeepsOneOriginPerDay() {
        val d1 = LocalDate.of(2026, 10, 28); val d2 = LocalDate.of(2026, 10, 29)
        data class R(val o: String, val d: LocalDate, val v: Double)
        val items = listOf(R(FITBIT, d1, 60.0), R(OURA, d1, 58.0), R(FITBIT, d2, 61.0), R(FITBIT, d2, 62.0))
        val (kept, chosen) = SourceResolver.perDay(SourceMetric.RESTING_HR, items, { it.d }, { it.o }, { it.size.toDouble() }, { t0 })
        assertEquals(OURA, chosen[d1]); assertEquals(FITBIT, chosen[d2])
        assertEquals(listOf(58.0, 61.0, 62.0), kept.map { it.v }.sorted())
    }

    // ---------------------------------------------------------------- sessions

    @Test fun duplicateWorkoutFromTwoAppsKeptOnce() {
        val s = listOf(
            Span(STRAVA, at(0), at(60), "strava run"),
            Span(GARMIN, at(1), at(61), "garmin run"),
            Span(GARMIN, at(120), at(150), "garmin walk"),
        )
        val kept = SourceResolver.dedupeSessions(SourceMetric.EXERCISE, s)
        assertEquals(listOf("garmin run", "garmin walk"), kept.map { it.value })
    }

    @Test fun pulseOwnWorkoutBeatsWatchCopy() {
        val kept = SourceResolver.dedupeSessions(SourceMetric.EXERCISE, listOf(Span(GARMIN, at(0), at(45), "g"), Span(PULSE, at(2), at(44), "p")))
        assertEquals(listOf("p"), kept.map { it.value })
    }

    @Test fun smallOverlapIsTwoActivities() {
        // Tennis 0-60 then a run 50-110: 10 minutes overlap of the shorter 60 → 17 %, both kept.
        val kept = SourceResolver.dedupeSessions(SourceMetric.EXERCISE, listOf(Span(GARMIN, at(0), at(60), "tennis"), Span(STRAVA, at(50), at(110), "run")))
        assertEquals(2, kept.size)
    }

    @Test fun sameOriginOverlapsAreKept() {
        val kept = SourceResolver.dedupeSessions(SourceMetric.EXERCISE, listOf(Span(GARMIN, at(0), at(60), "a"), Span(GARMIN, at(5), at(55), "b")))
        assertEquals(2, kept.size)
    }

    @Test fun sessionOverrideOrigin() {
        val kept = SourceResolver.dedupeSessions(SourceMetric.EXERCISE, listOf(Span(GARMIN, at(0), at(60), "g"), Span(STRAVA, at(0), at(60), "s")), override = STRAVA)
        assertEquals(listOf("s"), kept.map { it.value })
    }

    // ---------------------------------------------------------------- counts

    @Test fun phoneAndWatchStepsNeverSum() {
        // Same hour from both: counted once (watch). Phone-only hour later: added.
        val recs = listOf(
            Span(GARMIN, at(0), at(60), 3000.0),
            Span(PHONE, at(0), at(60), 2800.0),
            Span(PHONE, at(120), at(180), 1000.0),
        )
        assertEquals(4000.0, SourceResolver.dedupeCounts(SourceMetric.STEPS, recs), 1e-6)
    }

    @Test fun partialOverlapAddsOnlyUncoveredShare() {
        val recs = listOf(Span(GARMIN, at(0), at(30), 1000.0), Span(PHONE, at(0), at(60), 2000.0))
        // Phone's second half (30 of 60 min) is uncovered → +1000.
        assertEquals(2000.0, SourceResolver.dedupeCounts(SourceMetric.STEPS, recs), 1e-6)
    }

    @Test fun singleOriginSumsEverything() {
        val recs = listOf(Span(PHONE, at(0), at(60), 10.0), Span(PHONE, at(30), at(90), 20.0))
        assertEquals(30.0, SourceResolver.dedupeCounts(SourceMetric.STEPS, recs), 1e-6)
    }

    @Test fun countOverridePutsChosenOriginFirst() {
        val recs = listOf(Span(GARMIN, at(0), at(60), 3000.0), Span(PHONE, at(0), at(60), 2800.0))
        assertEquals(2800.0, SourceResolver.dedupeCounts(SourceMetric.STEPS, recs, override = PHONE), 1e-6)
    }

    @Test fun pointRecordsInsideCoveredTimeAreDropped() {
        val recs = listOf(Span(GARMIN, at(0), at(60), 3000.0), Span(PHONE, at(10), at(10), 50.0), Span(PHONE, at(70), at(70), 40.0))
        assertEquals(3040.0, SourceResolver.dedupeCounts(SourceMetric.STEPS, recs), 1e-6)
    }

    // ---------------------------------------------------------------- HR overlay

    @Test fun chestStrapReplacesWatchInsideItsWindow() {
        val watch = (0L..20L).map { at(it) to "w" }
        val strap = (5L..10L).map { at(it) to "s" }
        val out = SourceResolver.overlayHr(watch, strap, { it.first })
        assertEquals(21, out.size)
        assertTrue(out.filter { it.first >= at(5) && it.first <= at(10) }.all { it.second == "s" })
        assertTrue(out.filter { it.first < at(5) || it.first > at(10) }.all { it.second == "w" })
    }

    @Test fun strapGapsSplitWindows() {
        val watch = (0L..30L).map { at(it) to "w" }
        val strap = listOf(at(2), at(3), at(20), at(21)).map { it to "s" }
        val out = SourceResolver.overlayHr(watch, strap, { it.first })
        assertTrue(out.any { it.first == at(10) && it.second == "w" })
    }

    @Test fun catalogue() {
        assertTrue(SourceCatalog.isChestStrap(PULSE))
        assertTrue(!SourceCatalog.isChestStrap("fi.polar.polarflow"))
        assertTrue(SourceCatalog.isChestStrap("com.wahoofitness.fitness"))
        assertEquals("Phone", SourceCatalog.name("com.android.healthconnect.controller"))
        assertEquals("Garmin Connect", SourceCatalog.name(GARMIN))
        assertEquals("Mystuff", SourceCatalog.name("com.example.mystuff"))
        assertTrue(SourceCatalog.SETUP_BRANDS.any { it.name == "EufyLife" })
    }

    // ---------------------------------------------------------------- store codec

    @Test fun sourcesCodecRoundTrip() {
        var s = SourcesState()
        s = SourcesCodec.record(s, SourceMetric.SLEEP, mapOf(OURA to Seen(1000, 3), FITBIT to Seen(900, 2)), OURA)
        s = SourcesCodec.record(s, SourceMetric.SLEEP, mapOf(OURA to Seen(800, 1)), null)
        s = s.copy(overrides = s.overrides.with(SourceMetric.STEPS, PHONE), probedAt = 42)
        val back = SourcesCodec.decode(SourcesCodec.encode(s))
        assertEquals(s, back)
        assertEquals(Seen(1000, 3), back.seen[SourceMetric.SLEEP]!![OURA])
        assertEquals(OURA, back.active[SourceMetric.SLEEP])
        assertEquals(PHONE, back.overrides[SourceMetric.STEPS])
        assertEquals(listOf(OURA, FITBIT), back.origins)
        assertEquals(SourcesState(), SourcesCodec.decode("garbage"))
        assertNull(back.overrides.with(SourceMetric.STEPS, null)[SourceMetric.STEPS])
    }
}
