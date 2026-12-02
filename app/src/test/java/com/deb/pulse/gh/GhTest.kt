package com.deb.pulse.gh

import com.deb.pulse.diag.DataType
import com.deb.pulse.diag.Diagnosis
import com.deb.pulse.diag.EmptyReasons
import com.deb.pulse.diag.ReadState
import com.deb.pulse.diag.TypeStatus
import com.deb.pulse.score.DailyInputs
import com.deb.pulse.score.HrSample
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.Stage
import com.deb.pulse.score.StrainResult
import com.deb.pulse.score.TimelineBuilder
import com.deb.pulse.score.UserProfile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Google Health API v4 parsing + fetch plan against recorded fixtures (src/test/resources/gh, shapes from the v4 discovery doc). */
class GhTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val today = LocalDate.of(2026, 10, 27)
    private val now = Instant.parse("2026-10-27T04:00:00Z") // 09:30 IST

    private fun fx(name: String): String = javaClass.getResource("/gh/$name")!!.readText()
    private fun j(name: String) = JSONObject(fx(name))

    /** Routes requests to fixtures by data type and method; [override] can force an error per data type. */
    private inner class Fake(val override: Map<String, Pair<Int, String>> = emptyMap()) : GhHttp {
        val calls = mutableListOf<String>()
        private fun route(url: String, body: String?): GhHttp.Resp {
            val u = URLDecoder.decode(url, "UTF-8")
            calls += if (body != null) "POST $u $body" else "GET $u"
            val type = Regex("dataTypes/([a-z-]+)/").find(u)?.groupValues?.get(1) ?: if (u.endsWith("identity")) "identity" else "?"
            override[type]?.let { return GhHttp.Resp(it.first, fx(it.second)) }
            val file = when {
                type == "identity" -> "identity.json"
                u.contains(":dailyRollUp") -> "$type-dailyrollup.json"
                u.contains(":rollUp") && type == "heart-rate" -> if (body!!.contains("page-2-token")) "heart-rate-rollup-p2.json" else "heart-rate-rollup-p1.json"
                u.contains(":rollUp") && type == "steps" -> "steps-rollup-hourly.json"
                else -> "$type.json"
            }
            return GhHttp.Resp(200, fx(file), 5)
        }
        override fun get(url: String, token: String) = route(url, null)
        override fun post(url: String, token: String, body: String) = route(url, body)
    }

    // ------------------------------------------------------------------------------------------- parsing

    @Test fun parsesSleepWithStagesAndNap() {
        val s = GhParse.sleep(j("sleep.json"))
        assertEquals(2, s.size)
        val main = s.first { it.main }
        assertEquals(12, main.night.stages.size)
        assertTrue(main.night.hasStages)
        assertEquals(85.0, main.night.minutesIn(Stage.DEEP), 0.01)
        assertEquals(100.0, main.night.minutesIn(Stage.REM), 0.01)
        assertEquals(405.0, main.minutesAsleep!!, 0.01)
        assertEquals(LocalDate.of(2026, 10, 27), com.deb.pulse.score.DayBuilder.wakeDate(main.night, zone))
        val nap = s.first { it.nap }
        assertEquals(Stage.ASLEEP_UNSPECIFIED, nap.night.stages[0].stage)
        assertEquals(Stage.AWAKE, nap.night.stages[1].stage) // RESTLESS counts as awake (not asleep)
    }

    @Test fun parsesDailySummaries() {
        assertEquals(52.0, GhParse.restingHr(j("daily-resting-heart-rate.json"))[today]!!, 0.0) // int64 as string
        assertEquals(3, GhParse.restingHr(j("daily-resting-heart-rate.json")).size)
        assertEquals(51.7, GhParse.hrv(j("daily-heart-rate-variability.json"))[today]!!, 1e-9)
        assertEquals(96.4, GhParse.spo2(j("daily-oxygen-saturation.json"))[today]!!, 1e-9)
        assertEquals(15.2, GhParse.respiratory(j("daily-respiratory-rate.json"))[today]!!, 1e-9)
    }

    @Test fun parsesDailyRollups() {
        assertEquals(10433L, GhParse.stepsDaily(j("steps-dailyrollup.json"))[LocalDate.of(2026, 10, 26)])
        assertEquals(2480.5, GhParse.caloriesDaily(j("total-calories-dailyrollup.json"))[LocalDate.of(2026, 10, 26)]!!, 1e-9)
        val hr = GhParse.hrDaily(j("heart-rate-dailyrollup.json"))[LocalDate.of(2026, 10, 26)]!!
        assertEquals(74.2, hr.avg, 1e-9); assertEquals(51.0, hr.min, 1e-9); assertEquals(168.0, hr.max, 1e-9)
    }

    @Test fun parsesHeartRateRollupOldestFirst() {
        val p = GhParse.hrRollup(j("heart-rate-rollup-p1.json"))
        assertEquals(60, p.size)
        assertTrue(p.zipWithNext().all { (a, b) -> a.time.isBefore(b.time) })
        assertEquals(p.first().bpm + 6, p.first().max, 1e-9)
        assertEquals("page-2-token", GhParse.nextPage(j("heart-rate-rollup-p1.json")))
        assertNull(GhParse.nextPage(j("heart-rate-rollup-p2.json")))
        assertNull(GhParse.nextPage(j("sleep.json"))) // "" = complete
    }

    @Test fun parsesExerciseWithNameFallback() {
        val e = GhParse.exercise(j("exercise.json"))
        assertEquals(listOf("Weights", "Walking"), e.map { it.name })
        assertEquals(141.0, e[0].avgHr!!, 0.0)
        assertEquals(412.0, e[0].kcal!!, 0.0)
        assertEquals(60L, (e[0].end.epochSecond - e[0].start.epochSecond) / 60)
    }

    @Test fun parsesErrors() {
        val nl = GhParse.error(400, fx("error-400-not-linked.json"))
        assertTrue(nl.notLinked); assertEquals("FAILED_PRECONDITION", nl.status); assertEquals("https://fitbit.google.com/auth/signup", nl.redirect)
        val off = GhParse.error(403, fx("error-403-service-disabled.json"))
        assertTrue(off.apiDisabled); assertEquals("SERVICE_DISABLED", off.reason); assertTrue(off.explain().contains("not enabled"))
        val u = GhParse.error(401, fx("error-401.json"))
        assertEquals(401, u.code); assertTrue(u.explain().startsWith("Access token rejected"))
        val sc = GhParse.error(403, fx("error-403-missing-scope.json"))
        assertFalse(sc.apiDisabled); assertTrue(sc.explain().contains("MISSING_OAUTH_SCOPE"))
        val html = GhParse.error(502, "<html>Bad gateway</html>")
        assertEquals(502, html.code); assertTrue(html.explain().contains("502"))
    }

    // ------------------------------------------------------------------------------------------- requests

    @Test fun buildsUrlsFiltersAndBodies() {
        assertEquals("daily_resting_heart_rate.date >= \"2026-09-28\" AND daily_resting_heart_rate.date < \"2026-10-28\"",
            GhApi.dailyFilter("daily-resting-heart-rate", LocalDate.of(2026, 9, 28), LocalDate.of(2026, 10, 28)))
        val url = GhApi.listUrl("sleep", GhApi.sleepFilter(Instant.parse("2026-10-24T18:30:00Z"), Instant.parse("2026-10-27T18:30:00Z")), 25, "tok en")
        assertTrue(url.startsWith("https://health.googleapis.com/v4/users/me/dataTypes/sleep/dataPoints?pageSize=25&filter="))
        assertTrue(url.contains("sleep.interval.end_time%20%3E%3D%20%222026-10-24T18%3A30%3A00Z%22"))
        assertTrue(url.endsWith("&pageToken=tok%20en"))
        assertFalse(url.contains(' '))
        val b = JSONObject(GhApi.dailyRollUpBody(LocalDate.of(2026, 10, 1), LocalDate.of(2026, 10, 15)))
        assertEquals(10, b.getJSONObject("range").getJSONObject("start").getJSONObject("date").getInt("month"))
        assertEquals(15, b.getJSONObject("range").getJSONObject("end").getJSONObject("date").getInt("day"))
        assertEquals(1, b.getInt("windowSizeDays"))
        val r = JSONObject(GhApi.rollUpBody(Instant.parse("2026-10-26T18:30:00Z"), Instant.parse("2026-10-27T18:30:00Z"), 60, "p2"))
        assertEquals("60s", r.getString("windowSize")); assertEquals("p2", r.getString("pageToken"))
        assertEquals("2026-10-26T18:30:00Z", r.getJSONObject("range").getString("startTime"))
        assertEquals("https://health.googleapis.com/v4/users/me/dataTypes/heart-rate/dataPoints:rollUp", GhApi.rollUpUrl("heart-rate"))
        assertEquals(3, GhApi.SCOPES.size); assertTrue(GhApi.SCOPES.all { it.endsWith(".readonly") })
    }

    // ------------------------------------------------------------------------------------------- fetch plan

    @Test fun fullSyncFillsEveryKind() {
        val http = Fake()
        val from = today.minusDays(2)
        val r = GhFetcher(http, zone, now).sync("t", from, today, emptyMap())
        assertNull(r.fatal)
        assertEquals("111111256096816351", r.identity?.healthUserId)
        assertEquals(GhKind.entries.toSet(), r.statuses.map { it.kind }.toSet())
        assertTrue(r.statuses.joinToString { "${it.kind}:${it.state}" }, r.statuses.all { it.state == ReadState.OK })
        assertTrue(r.statuses.all { it.http == 200 })
        val t = r.days[today]!!
        assertEquals(1, t.sleeps.size); assertTrue(t.sleeps[0].hasStages) // main sleep lands on its wake-up day; the 35-min nap is dropped
        assertEquals(52.0, t.restingHr!!, 0.0); assertEquals(51.7, t.hrv!!, 1e-9); assertEquals(96.4, t.spo2!!, 1e-9); assertEquals(15.2, t.resp!!, 1e-9)
        assertEquals(2210L, t.steps); assertEquals(610.2, t.totalKcal!!, 1e-9); assertEquals(92.0, t.hrMax!!, 0.0)
        assertEquals(24, t.hourlySteps!!.size); assertEquals(1600L, t.hourlySteps!![8]) // 02:30Z hour → 08:00 IST
        val y = r.days[today.minusDays(1)]!!
        assertEquals(120, y.hr.size); assertEquals("Weights", y.exercises.single().name)
        assertTrue(r.days.values.all { it.done.containsAll(CloudDay.COMPLETE_KINDS) })
        // paging followed: two heart-rate rollUp pages, the second carrying the token
        assertEquals(2, http.calls.count { it.contains("heart-rate/dataPoints:rollUp") })
        assertTrue(http.calls.any { it.contains("\"pageToken\":\"page-2-token\"") })
    }

    @Test fun cloudInputsDriveStrainSleepAndRecovery() {
        val r = GhFetcher(Fake(), zone, now).sync("t", today.minusDays(2), today, emptyMap())
        val days = CloudInputs.build(r.days, today.minusDays(2), today, zone)
        assertEquals(3, days.size)
        val y = days[1]
        assertEquals(120, y.hrSamples.size)
        assertEquals(60.0, y.exerciseMin!!, 0.01)
        val withStrain = ScoreEngine.attachStrain(days, UserProfile(age = 28), days.map { it.date }.toSet())
        assertTrue((withStrain[1].strain?.strain ?: 0.0) > 5.0) // 60 min at ~150 bpm
        val scores = ScoreEngine.computeAll(withStrain, UserProfile(), zone)
        assertNotNull(scores.last().sleep.score)
        assertEquals(51.7, scores.last().hrvRmssd!!, 1e-9)
    }

    @Test fun notLinkedStopsAfterIdentity() {
        val http = Fake(mapOf("identity" to (400 to "error-400-not-linked.json")))
        val r = GhFetcher(http, zone, now).sync("t", today, today, emptyMap())
        assertTrue(r.fatal!!.notLinked)
        assertEquals(1, http.calls.size)
        val id = r.statuses.first { it.kind == GhKind.IDENTITY }
        assertEquals(400, id.http); assertTrue(id.body!!.contains("ACCOUNT_NOT_LINKED"))
        assertTrue(r.statuses.filter { it.kind != GhKind.IDENTITY }.all { it.state == ReadState.SKIPPED })
    }

    @Test fun apiDisabledIsReportedWithBody() {
        val r = GhFetcher(Fake(mapOf("identity" to (403 to "error-403-service-disabled.json"))), zone, now).sync("t", today, today, emptyMap())
        assertTrue(r.fatal!!.apiDisabled)
        val id = r.statuses.first()
        assertEquals(ReadState.NO_PERMISSION, id.state); assertEquals(403, id.http)
        assertTrue(id.message!!.contains("not enabled")); assertTrue(id.body!!.contains("SERVICE_DISABLED"))
    }

    @Test fun oneFailingKindKeepsCachedValueAndTheRestLoad() {
        val old = mapOf(today to CloudDay(today, sleeps = listOf(SleepNight(Instant.parse("2026-10-26T17:00:00Z"), Instant.parse("2026-10-27T00:00:00Z"))), done = setOf(GhKind.SLEEP)))
        val r = GhFetcher(Fake(mapOf("sleep" to (403 to "error-403-missing-scope.json"))), zone, now).sync("t", today, today, old)
        assertNull(r.fatal)
        val s = r.statuses.first { it.kind == GhKind.SLEEP }
        assertEquals(ReadState.NO_PERMISSION, s.state); assertEquals(403, s.http)
        assertEquals(1, r.days[today]!!.sleeps.size) // cached sleep survives
        assertEquals(ReadState.OK, r.statuses.first { it.kind == GhKind.RESTING_HR }.state)
    }

    @Test fun networkErrorIsTimeout() {
        val http = object : GhHttp {
            override fun get(url: String, token: String) = GhHttp.Resp(-1, "", 0, "UnknownHostException: health.googleapis.com")
            override fun post(url: String, token: String, body: String) = get(url, token)
        }
        val r = GhFetcher(http, zone, now).sync("t", today, today, emptyMap())
        assertEquals(ReadState.TIMEOUT, r.statuses.first().state)
        assertTrue(r.statuses.first().message!!.contains("UnknownHost"))
    }

    @Test fun fetchFromBackfillsThenOnlyRereads() {
        assertEquals(today.minusDays(29), GhFetcher.fetchFrom(today, 30, emptyMap()))
        val complete = (0..29).associate { today.minusDays(it.toLong()) to CloudDay(today.minusDays(it.toLong()), done = CloudDay.COMPLETE_KINDS) }
        assertEquals(today.minusDays(2), GhFetcher.fetchFrom(today, 30, complete))
        val gap = complete - today.minusDays(10)
        assertEquals(today.minusDays(10), GhFetcher.fetchFrom(today, 30, gap))
    }

    @Test fun cloudDayCodecRoundTrips() {
        val r = GhFetcher(Fake(), zone, now).sync("t", today.minusDays(1), today, emptyMap())
        r.days.values.forEach { d ->
            val back = CloudDayCodec.decode(CloudDayCodec.encode(d))!!
            assertEquals(d.copy(hr = emptyList()), back.copy(hr = emptyList()))
            assertEquals(d.hr.size, back.hr.size)
            d.hr.zip(back.hr).forEach { (a, b) -> assertEquals(a.time, b.time); assertEquals(a.bpm, b.bpm, 0.05); assertEquals(a.max, b.max, 0.05) }
        }
    }

    // ------------------------------------------------------------------------------------------- merge

    private fun strain(cov: Double, s: Double) = StrainResult(s, 10.0, 10.0, List(5) { 0.0 }, 80.0, 150.0, cov)

    @Test fun autoKeepsHealthConnectAndFillsGaps() {
        val hc = DailyInputs(today, steps = 5000, restingHr = 58.0, restingHrEstimated = true, strain = strain(30.0, 4.0))
        val cl = DailyInputs(today, steps = 9000, restingHr = 52.0, hrvRmssd = 50.0, spo2 = 96.0,
            sleep = SleepNight(Instant.parse("2026-10-26T17:00:00Z"), Instant.parse("2026-10-27T00:30:00Z")), strain = strain(900.0, 11.0))
        val (m, p) = SourceMerge.merge(hc, cl, SourceMode.AUTO)
        m!!
        assertEquals(9000L, m.steps)               // v0.7: the larger daily total (the band's cloud steps)
        assertEquals(52.0, m.restingHr!!, 0.0)     // a recorded RHR beats an estimated one
        assertFalse(m.restingHrEstimated)
        assertEquals(50.0, m.hrvRmssd!!, 0.0)      // gap filled from the cloud
        assertEquals(11.0, m.strain!!.strain!!, 0.0) // more HR coverage wins
        assertNotNull(m.sleep)
        assertTrue(p.cloudFields.containsAll(setOf("hrv", "spo2", "sleep", "strain", "rhr")))
        assertTrue("steps" in p.cloudFields)
    }

    @Test fun explicitModesTakeOneSource() {
        val hc = DailyInputs(today, steps = 5000)
        val cl = DailyInputs(today, steps = 9000)
        assertEquals(5000L, SourceMerge.merge(hc, cl, SourceMode.HEALTH_CONNECT).first!!.steps)
        assertEquals(9000L, SourceMerge.merge(hc, cl, SourceMode.GOOGLE_HEALTH).first!!.steps)
        assertEquals(9000L, SourceMerge.merge(null, cl, SourceMode.AUTO).first!!.steps)
        assertEquals(9000L, SourceMerge.merge(DailyInputs(today, steps = 0), cl, SourceMode.AUTO).first!!.steps) // 0 steps = missing
        assertNull(SourceMerge.merge(hc, null, SourceMode.GOOGLE_HEALTH).first)
    }

    // ------------------------------------------------------------------------------------------- diagnosis + timeline

    @Test fun shortChipsNeverWrap() {
        val all = ReadState.entries.map { TypeStatus(DataType.SLEEP, it) } + listOf(null)
        all.forEach { s -> val c = EmptyReasons.chip(s); assertTrue("$c too long", c.length <= 9) }
        assertEquals("NO DATA", EmptyReasons.chip(TypeStatus(DataType.HRV, ReadState.EMPTY)))
        assertEquals("No HRV in Google Health. Tap for Data check.", EmptyReasons.line("HRV", TypeStatus(DataType.HRV, ReadState.EMPTY), "Google Health"))
    }

    @Test fun cloudCoverageSilencesHealthConnectBanner() {
        val hc = DataType.entries.map { TypeStatus(it, ReadState.EMPTY, calls = 1) }
        assertEquals(com.deb.pulse.diag.BannerKind.NO_GOOGLE_DATA, Diagnosis.banner(hc, null).kind)
        val cloud = CloudReport("a@b.c", CloudState.OK, statuses = GhKind.entries.map { GhStatus(it, ReadState.OK, 200, 5) })
        assertEquals(com.deb.pulse.diag.BannerKind.NONE, Diagnosis.banner(hc, null, com.deb.pulse.diag.CloudDiagnosis.covered(cloud)).kind)
        val nl = CloudReport("a@b.c", CloudState.NOT_LINKED, "x")
        assertEquals("Google account not linked to Google Health", com.deb.pulse.diag.CloudDiagnosis.banner(nl, SourceMode.AUTO)!!.title)
        assertNull(com.deb.pulse.diag.CloudDiagnosis.banner(CloudReport(null, CloudState.NOT_CONNECTED), SourceMode.AUTO))
        assertNotNull(com.deb.pulse.diag.CloudDiagnosis.banner(CloudReport(null, CloudState.NOT_CONNECTED), SourceMode.GOOGLE_HEALTH))
        val lines = com.deb.pulse.diag.CloudDiagnosis.reportLines(CloudReport("a@b.c", CloudState.ERROR, statuses = listOf(GhStatus(GhKind.IDENTITY, ReadState.NO_PERMISSION, 403, body = "{\"error\":{\"code\":403}}"))))
        assertTrue(lines.any { it.contains("HTTP 403") && it.contains("body:") })
    }

    @Test fun timelineDownsampleZonesAndActivityStrain() {
        val t0 = Instant.parse("2026-10-26T11:30:00Z")
        val minute = (0 until 120).map { HrSample(t0.plusSeconds(it * 60L), if (it in 30 until 90) 150.0 else 70.0, if (it in 30 until 90) 160.0 else 75.0) }
        val pts = TimelineBuilder.downsample(minute)
        assertEquals(24, pts.size)
        assertEquals(160.0, pts[10].max, 0.0)
        val p = UserProfile(age = 28)
        assertEquals(2, TimelineBuilder.zoneOf(150.0, p.maxHr)) // 150 / 188.4 = 79.6 % → Z3 (index 2)
        assertNull(TimelineBuilder.zoneOf(80.0, p.maxHr))
        val zm = TimelineBuilder.zoneMinutes(pts, p.maxHr)
        assertEquals(60.0, zm.sum(), 0.01)
        val acts = TimelineBuilder.activities(listOf(ActivityInfo("Weights", t0.plusSeconds(1800), t0.plusSeconds(5400))), minute, 55.0, p)
        assertTrue(acts.single().strain!! > 5.0)
        assertEquals(150.0, acts.single().avgHr!!, 0.5)
        val tl = com.deb.pulse.score.DayTimeline(today, null, pts, acts, List(24) { it.toLong() }, "x")
        val back = com.deb.pulse.data.TimelineCodec.decode(com.deb.pulse.data.TimelineCodec.encode(mapOf(today to tl)))[today]!!
        assertEquals(24, back.hr.size); assertEquals("Weights", back.activities.single().info.name); assertEquals(23L, back.hourlySteps!![23])
    }
}
