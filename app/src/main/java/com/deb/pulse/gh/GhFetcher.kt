package com.deb.pulse.gh

import com.deb.pulse.diag.ReadState
import com.deb.pulse.score.DayBuilder
import com.deb.pulse.score.HrSample
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Minimal HTTP seam so the fetch plan is unit-testable with recorded JSON fixtures. */
interface GhHttp {
    data class Resp(val code: Int, val body: String, val ms: Long = 0, val error: String? = null)
    fun get(url: String, token: String): Resp
    fun post(url: String, token: String, body: String): Resp
}

/** Outcome of one cloud data kind in a sync, shown in Data check with the HTTP code and error body. */
data class GhStatus(
    val kind: GhKind,
    val state: ReadState,
    val http: Int? = null,
    val records: Int = 0,
    val calls: Int = 0,
    val ms: Long = 0,
    val newest: Instant? = null,
    val message: String? = null,
    val body: String? = null,
) {
    val ok: Boolean get() = state == ReadState.OK || state == ReadState.EMPTY
}

data class GhSync(
    val days: Map<LocalDate, CloudDay>,
    val statuses: List<GhStatus>,
    val identity: GhParse.Identity? = null,
    /** Stopped everything (not linked, API disabled, token rejected). */
    val fatal: GhError? = null,
)

/**
 * Fetches [from]..[to] (civil days in [zone]) from the Google Health API with one access token, kind by kind, and
 * merges each successful kind into the cached [old] days. Calls run one after another; pages are followed to the end
 * (bounded). A fatal answer (ACCOUNT_NOT_LINKED, API not enabled, 401) skips the remaining kinds.
 */
class GhFetcher(private val http: GhHttp, private val zone: ZoneId, private val now: Instant = Instant.now()) {
    private val maxPages = 40

    private class Fail(val code: Int, val err: GhError, val body: String) : Exception(err.message)

    private var calls = 0
    private var ms = 0L

    private fun call(req: () -> GhHttp.Resp): JSONObject {
        val r = req()
        calls++; ms += r.ms
        if (r.code == -1) throw Fail(-1, GhError(-1, "NETWORK", null, r.error ?: "network error"), r.error ?: "")
        if (r.code !in 200..299) throw Fail(r.code, GhParse.error(r.code, r.body), r.body)
        return runCatching { JSONObject(r.body.ifBlank { "{}" }) }.getOrElse { throw Fail(r.code, GhError(r.code, "BAD_JSON", null, it.message), r.body) }
    }

    private fun pagedGet(token: String, url: (String?) -> String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        var page: String? = null
        do {
            val j = call { http.get(url(page), token) }
            out += j; page = GhParse.nextPage(j)
        } while (page != null && out.size < maxPages)
        return out
    }

    private fun pagedPost(token: String, url: String, body: (String?) -> String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        var page: String? = null
        do {
            val j = call { http.post(url, token, body(page)) }
            out += j; page = GhParse.nextPage(j)
        } while (page != null && out.size < maxPages)
        return out
    }

    /** Splits [from, toExclusive) into chunks of at most [size] days. */
    private fun chunks(from: LocalDate, toExclusive: LocalDate, size: Int): List<Pair<LocalDate, LocalDate>> {
        val out = mutableListOf<Pair<LocalDate, LocalDate>>()
        var a = from
        while (a.isBefore(toExclusive)) { val b = minOf(a.plusDays(size.toLong()), toExclusive); out += a to b; a = b }
        return out
    }

    fun sync(token: String, from: LocalDate, to: LocalDate, old: Map<LocalDate, CloudDay>): GhSync {
        val days = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(to) }.toList()
        val work = old.toMutableMap()
        fun day(d: LocalDate) = work[d] ?: CloudDay(d)
        val statuses = mutableListOf<GhStatus>()
        var fatal: GhError? = null
        val end = to.plusDays(1)
        val stamp = now.toEpochMilli()

        fun run(kind: GhKind, block: () -> Pair<Int, Instant?>) {
            if (fatal != null) { statuses += GhStatus(kind, ReadState.SKIPPED, message = "skipped: ${fatal!!.explain()}"); return }
            calls = 0; ms = 0
            try {
                val (n, newest) = block()
                statuses += GhStatus(kind, if (n > 0) ReadState.OK else ReadState.EMPTY, 200, n, calls, ms, newest)
            } catch (f: Fail) {
                val st = when {
                    f.code == -1 -> ReadState.TIMEOUT
                    f.code == 401 || f.code == 403 -> ReadState.NO_PERMISSION
                    f.code == 429 -> ReadState.QUOTA
                    else -> ReadState.ERROR
                }
                statuses += GhStatus(kind, st, f.code.takeIf { it > 0 }, 0, calls, ms, null, f.err.explain(), f.body.take(600))
                if (f.err.notLinked || f.err.apiDisabled || f.code == 401) fatal = f.err
            } catch (e: Exception) {
                statuses += GhStatus(kind, ReadState.ERROR, null, 0, calls, ms, null, "${e.javaClass.simpleName}: ${e.message}".take(240))
            }
        }

        var identity: GhParse.Identity? = null
        run(GhKind.IDENTITY) { identity = GhParse.identity(call { http.get(GhApi.IDENTITY_URL, token) }); (if (identity?.healthUserId != null) 1 else 0) to null }

        run(GhKind.SLEEP) {
            // A wake-up day's sleep can end any time that day; read sessions ending in [from 00:00, to+1 00:00).
            val pages = pagedGet(token) { p -> GhApi.listUrl("sleep", GhApi.sleepFilter(from.startIn(zone), end.startIn(zone)), GhApi.SESSION_PAGE, p) }
            val sleeps = pages.flatMap { GhParse.sleep(it) }.filter { !it.nap || it.night.inBedMin >= 180 }.map { it.night }
            val by = sleeps.groupBy { DayBuilder.wakeDate(it, zone) }
            days.forEach { d -> work[d] = day(d).copy(sleeps = by[d].orEmpty(), done = day(d).done + GhKind.SLEEP) }
            sleeps.size to sleeps.maxOfOrNull { it.end }
        }

        fun daily(kind: GhKind, parse: (JSONObject) -> Map<LocalDate, Double>, set: (CloudDay, Double?) -> CloudDay) = run(kind) {
            val pages = pagedGet(token) { p -> GhApi.listUrl(kind.dataType, GhApi.dailyFilter(kind.dataType, from, end), GhApi.DAILY_PAGE, p) }
            val m = pages.fold(emptyMap<LocalDate, Double>()) { a, j -> a + parse(j) }
            days.forEach { d -> work[d] = set(day(d), m[d]).let { it.copy(done = it.done + kind) } }
            m.size to m.keys.maxOrNull()?.atTime(12, 0)?.atZone(zone)?.toInstant()
        }
        daily(GhKind.RESTING_HR, GhParse::restingHr) { c, v -> c.copy(restingHr = v) }
        daily(GhKind.HRV, GhParse::hrv) { c, v -> c.copy(hrv = v) }
        daily(GhKind.SPO2, GhParse::spo2) { c, v -> c.copy(spo2 = v) }
        daily(GhKind.RESPIRATORY, GhParse::respiratory) { c, v -> c.copy(resp = v) }

        run(GhKind.STEPS) {
            val m = chunks(from, end, GhApi.RANGE_90).flatMap { (a, b) -> pagedPost(token, GhApi.dailyRollUpUrl("steps")) { p -> GhApi.dailyRollUpBody(a, b, p) } }
                .fold(emptyMap<LocalDate, Long>()) { acc, j -> acc + GhParse.stepsDaily(j) }
            days.forEach { d -> work[d] = day(d).copy(steps = m[d], done = day(d).done + GhKind.STEPS) }
            m.count { it.value > 0 } to null
        }
        run(GhKind.CALORIES) {
            val m = chunks(from, end, GhApi.RANGE_14).flatMap { (a, b) -> pagedPost(token, GhApi.dailyRollUpUrl("total-calories")) { p -> GhApi.dailyRollUpBody(a, b, p) } }
                .fold(emptyMap<LocalDate, Double>()) { acc, j -> acc + GhParse.caloriesDaily(j) }
            days.forEach { d -> work[d] = day(d).copy(totalKcal = m[d]?.takeIf { it > 0 }, done = day(d).done + GhKind.CALORIES) }
            m.count { it.value > 0 } to null
        }
        run(GhKind.HR_DAILY) {
            val m = chunks(from, end, GhApi.RANGE_14).flatMap { (a, b) -> pagedPost(token, GhApi.dailyRollUpUrl("heart-rate")) { p -> GhApi.dailyRollUpBody(a, b, p) } }
                .fold(emptyMap<LocalDate, GhParse.HrDay>()) { acc, j -> acc + GhParse.hrDaily(j) }
            days.forEach { d -> val h = m[d]; work[d] = day(d).copy(hrAvg = h?.avg, hrMin = h?.min, hrMax = h?.max, done = day(d).done + GhKind.HR_DAILY) }
            m.size to null
        }
        run(GhKind.HR_INTRADAY) {
            // 1-minute rollups (avg + max per minute) = the same buckets the strain math uses for Health Connect.
            val samples = mutableListOf<HrSample>()
            for ((a, b) in chunks(from, end, 7)) {
                val s = a.startIn(zone); val e = minOf(b.startIn(zone), now)
                if (!e.isAfter(s)) continue
                pagedPost(token, GhApi.rollUpUrl("heart-rate")) { p -> GhApi.rollUpBody(s, e, 60, p) }.forEach { samples += GhParse.hrRollup(it) }
            }
            val by = samples.groupBy { it.time.atZone(zone).toLocalDate() }
            days.forEach { d -> work[d] = day(d).copy(hr = by[d].orEmpty().sortedBy { it.time }, done = day(d).done + GhKind.HR_INTRADAY) }
            samples.size to samples.maxOfOrNull { it.time }
        }
        run(GhKind.EXERCISE) {
            val pages = pagedGet(token) { p -> GhApi.listUrl("exercise", GhApi.exerciseFilter(from, end), GhApi.SESSION_PAGE, p) }
            val ex = pages.flatMap { GhParse.exercise(it) }
            val by = ex.groupBy { it.start.atZone(zone).toLocalDate() }
            days.forEach { d -> work[d] = day(d).copy(exercises = by[d].orEmpty(), done = day(d).done + GhKind.EXERCISE) }
            ex.size to ex.maxOfOrNull { it.end }
        }
        run(GhKind.STEPS_HOURLY) {
            val s = to.startIn(zone); val e = minOf(end.startIn(zone), now)
            if (!e.isAfter(s)) return@run 0 to null
            val pts = pagedPost(token, GhApi.rollUpUrl("steps")) { p -> GhApi.rollUpBody(s, e, 3600, p) }.flatMap { GhParse.stepsRollup(it) }
            val hours = LongArray(24)
            pts.forEach { (t, c) -> val h = t.atZone(zone).hour; hours[h] += c }
            work[to] = day(to).copy(hourlySteps = hours.toList())
            pts.count { it.second > 0 } to pts.lastOrNull { it.second > 0 }?.first
        }

        days.forEach { d -> work[d]?.let { work[d] = it.copy(fetchedAt = stamp) } }
        return GhSync(work, statuses, identity, fatal)
    }

    companion object {
        /** Days at the end of the window that are always re-fetched (late syncs from the Google Health app). */
        const val REREAD_DAYS = 3

        /**
         * First day to fetch: the oldest day in the [backfill]-day window that isn't complete in the cache, but never
         * later than the re-read window. Cold start = the whole backfill.
         */
        fun fetchFrom(today: LocalDate, backfill: Int, cached: Map<LocalDate, CloudDay>): LocalDate {
            val first = today.minusDays(backfill.toLong() - 1)
            val reread = today.minusDays(REREAD_DAYS.toLong() - 1)
            val missing = generateSequence(first) { it.plusDays(1) }.takeWhile { it.isBefore(reread) }
                .firstOrNull { cached[it]?.done?.containsAll(CloudDay.COMPLETE_KINDS) != true }
            return missing ?: reread
        }
    }
}
