package com.deb.pulse.gh

import com.deb.pulse.score.HrSample
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.Stage
import com.deb.pulse.score.StageSpan
import org.json.JSONObject
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Google Health API v4 (health.googleapis.com, successor of the Fitbit Web API). Pure Kotlin: URLs, filters,
 * request bodies and response parsing. Everything here follows the v4 discovery document
 * (https://health.googleapis.com/$discovery/rest?version=v4, revision 20261021) and the guides at
 * developers.google.com/health (data types, filters, aggregate data, troubleshooting):
 *
 * - list:        GET  v4/users/me/dataTypes/{data-type}/dataPoints?filter=…&pageSize=…&pageToken=…
 * - dailyRollUp: POST v4/users/me/dataTypes/{data-type}/dataPoints:dailyRollUp {range{start,end} (civil), windowSizeDays}
 * - rollUp:      POST v4/users/me/dataTypes/{data-type}/dataPoints:rollUp {range{startTime,endTime}, windowSize "60s"}
 * - identity:    GET  v4/users/me/identity  (400 FAILED_PRECONDITION / ACCOUNT_NOT_LINKED when no Google Health profile)
 *
 * Data type ids are kebab-case in paths and snake_case in filters. int64 fields arrive as JSON strings.
 */
object GhApi {
    const val BASE = "https://health.googleapis.com/v4/"
    const val SCOPE_SLEEP = "https://www.googleapis.com/auth/googlehealth.sleep.readonly"
    const val SCOPE_METRICS = "https://www.googleapis.com/auth/googlehealth.health_metrics_and_measurements.readonly"
    const val SCOPE_ACTIVITY = "https://www.googleapis.com/auth/googlehealth.activity_and_fitness.readonly"
    val SCOPES = listOf(SCOPE_SLEEP, SCOPE_METRICS, SCOPE_ACTIVITY)
    const val SIGNUP_URL = "https://fitbit.google.com/auth/signup"

    /** Max page sizes from the discovery doc: sleep/exercise 25, others 10000. */
    const val SESSION_PAGE = 25
    const val DAILY_PAGE = 1000
    const val ROLLUP_PAGE = 10000
    /** dailyRollUp / rollUp range caps: heart-rate and total-calories 14 days, others 90 days. */
    const val RANGE_14 = 14
    const val RANGE_90 = 90

    fun filterName(dataType: String) = dataType.replace('-', '_')

    private val rfc: DateTimeFormatter = DateTimeFormatter.ISO_INSTANT
    fun ts(i: Instant): String = rfc.format(i)

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    fun listUrl(dataType: String, filter: String?, pageSize: Int, pageToken: String? = null): String = buildString {
        append(BASE).append("users/me/dataTypes/").append(dataType).append("/dataPoints?pageSize=").append(pageSize)
        if (filter != null) append("&filter=").append(enc(filter))
        if (!pageToken.isNullOrEmpty()) append("&pageToken=").append(enc(pageToken))
    }

    fun rollUpUrl(dataType: String) = "${BASE}users/me/dataTypes/$dataType/dataPoints:rollUp"
    fun dailyRollUpUrl(dataType: String) = "${BASE}users/me/dataTypes/$dataType/dataPoints:dailyRollUp"
    const val IDENTITY_URL = "${BASE}users/me/identity"

    /** Daily summary types: `{type}.date >= "YYYY-MM-DD" AND {type}.date < "YYYY-MM-DD"`. */
    fun dailyFilter(dataType: String, from: LocalDate, toExclusive: LocalDate) =
        "${filterName(dataType)}.date >= \"$from\" AND ${filterName(dataType)}.date < \"$toExclusive\""

    /** Sleep sessions filter on the session END time (physical, RFC 3339). */
    fun sleepFilter(fromEnd: Instant, toEnd: Instant) =
        "sleep.interval.end_time >= \"${ts(fromEnd)}\" AND sleep.interval.end_time < \"${ts(toEnd)}\""

    /** Exercise sessions filter on civil start time (physical start isn't supported for sessions). */
    fun exerciseFilter(from: LocalDate, toExclusive: LocalDate) =
        "exercise.interval.civil_start_time >= \"$from\" AND exercise.interval.civil_start_time < \"$toExclusive\""

    private fun civil(d: LocalDate) = JSONObject()
        .put("date", JSONObject().put("year", d.year).put("month", d.monthValue).put("day", d.dayOfMonth))
        .put("time", JSONObject().put("hours", 0).put("minutes", 0).put("seconds", 0).put("nanos", 0))

    /** Closed-open civil range [from, toExclusive) in 1-day windows. */
    fun dailyRollUpBody(from: LocalDate, toExclusive: LocalDate, pageToken: String? = null): String = JSONObject()
        .put("range", JSONObject().put("start", civil(from)).put("end", civil(toExclusive)))
        .put("windowSizeDays", 1)
        .put("pageSize", DAILY_PAGE)
        .apply { if (!pageToken.isNullOrEmpty()) put("pageToken", pageToken) }
        .toString()

    fun rollUpBody(start: Instant, end: Instant, windowSec: Long, pageToken: String? = null): String = JSONObject()
        .put("range", JSONObject().put("startTime", ts(start)).put("endTime", ts(end)))
        .put("windowSize", "${windowSec}s")
        .put("pageSize", ROLLUP_PAGE)
        .apply { if (!pageToken.isNullOrEmpty()) put("pageToken", pageToken) }
        .toString()
}

/** One activity session (Google Health exercise, or a Health Connect exercise session). */
data class ActivityInfo(
    val name: String,
    val start: Instant,
    val end: Instant,
    val avgHr: Double? = null,
    val kcal: Double? = null,
    val source: String = "",
)

/** A parsed Google API error body (google.rpc.Status inside {"error": …}). */
data class GhError(val code: Int, val status: String?, val reason: String?, val message: String?, val redirect: String? = null) {
    val notLinked: Boolean get() = reason == "ACCOUNT_NOT_LINKED"
    val apiDisabled: Boolean get() = reason == "SERVICE_DISABLED" || reason == "accessNotConfigured" ||
        (code == 403 && message?.contains("has not been used", true) == true) || (code == 403 && message?.contains("disabled", true) == true)

    /** A one-line explanation for Data check. */
    fun explain(): String = when {
        code == -1 -> "Network error: ${message ?: "no connection"}"
        notLinked -> "This Google account has no Google Health profile yet (ACCOUNT_NOT_LINKED). Sign in to the Google Health app with it first."
        apiDisabled -> "Google Health API is not enabled in the Cloud project (403 ${reason ?: status ?: ""}). Enable it, wait a few minutes, then sync."
        code == 401 -> "Access token rejected (401${reason?.let { " $it" } ?: ""}). Pulse re-authorizes on the next sync; reconnect if it keeps happening."
        code == 403 && reason == "MISSING_OAUTH_SCOPE" -> "A scope was not granted (403 MISSING_OAUTH_SCOPE). Reconnect Google Health and allow all."
        code == 403 -> "Permission denied (403 ${reason ?: status ?: ""}). Check that this account is an OAuth test user and the scopes are on the consent screen."
        code == 429 -> "Rate limited (429). Pulse backs off; try again in a minute."
        code >= 500 -> "Google Health API server error ($code). Try again later."
        else -> "HTTP $code ${status ?: ""} ${reason ?: ""}".trim()
    }
}

/** Pure JSON → domain parsing for Google Health API responses. */
object GhParse {
    private fun JSONObject.str(k: String): String? = if (has(k) && !isNull(k)) optString(k) else null
    private fun JSONObject.num(k: String): Double? = if (has(k) && !isNull(k)) str(k)?.toDoubleOrNull() else null

    fun instant(s: String): Instant = runCatching { Instant.parse(s) }.getOrElse { OffsetDateTime.parse(s).toInstant() }

    /** "-14400s" / "3600.5s" → seconds. */
    fun durationSec(s: String?): Double? = s?.removeSuffix("s")?.toDoubleOrNull()

    fun date(o: JSONObject?): LocalDate? = o?.let { runCatching { LocalDate.of(it.getInt("year"), it.getInt("month"), it.getInt("day")) }.getOrNull() }

    fun nextPage(json: JSONObject): String? = json.str("nextPageToken")?.takeIf { it.isNotEmpty() }

    private fun points(json: JSONObject, key: String = "dataPoints"): List<JSONObject> {
        val a = json.optJSONArray(key) ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    }

    fun stage(t: String?): Stage = when (t) {
        "AWAKE", "RESTLESS" -> Stage.AWAKE
        "LIGHT" -> Stage.LIGHT
        "DEEP" -> Stage.DEEP
        "REM" -> Stage.REM
        else -> Stage.ASLEEP_UNSPECIFIED
    }

    data class ParsedSleep(val night: SleepNight, val main: Boolean, val nap: Boolean, val minutesAsleep: Double?)

    /** `sleep` list/reconcile response → sleep sessions with stages. */
    fun sleep(json: JSONObject): List<ParsedSleep> = points(json).mapNotNull { p ->
        val s = p.optJSONObject("sleep") ?: return@mapNotNull null
        val iv = s.optJSONObject("interval") ?: return@mapNotNull null
        val start = iv.str("startTime")?.let(::instant) ?: return@mapNotNull null
        val end = iv.str("endTime")?.let(::instant) ?: return@mapNotNull null
        val st = s.optJSONArray("stages")
        val stages = if (st == null) emptyList() else (0 until st.length()).mapNotNull { i ->
            val g = st.optJSONObject(i) ?: return@mapNotNull null
            val a = g.str("startTime")?.let(::instant); val b = g.str("endTime")?.let(::instant)
            if (a == null || b == null || !b.isAfter(a)) null else StageSpan(a, b, stage(g.str("type")))
        }.sortedBy { it.start }
        val md = s.optJSONObject("metadata")
        ParsedSleep(SleepNight(start, end, stages), md?.optBoolean("mainSleep", false) == true, md?.optBoolean("nap", false) == true,
            s.optJSONObject("summary")?.num("minutesAsleep"))
    }

    /** A daily summary list (`daily-resting-heart-rate`, `daily-heart-rate-variability`, …) → date → value. */
    fun daily(json: JSONObject, field: String, value: String): Map<LocalDate, Double> = buildMap {
        for (p in points(json)) {
            val o = p.optJSONObject(field) ?: continue
            val d = date(o.optJSONObject("date")) ?: continue
            val v = o.num(value) ?: continue
            put(d, v)
        }
    }

    fun restingHr(json: JSONObject) = daily(json, "dailyRestingHeartRate", "beatsPerMinute")
    fun hrv(json: JSONObject) = daily(json, "dailyHeartRateVariability", "averageHeartRateVariabilityMilliseconds")
    fun spo2(json: JSONObject) = daily(json, "dailyOxygenSaturation", "averagePercentage")
    fun respiratory(json: JSONObject) = daily(json, "dailyRespiratoryRate", "breathsPerMinute")

    data class HrDay(val avg: Double, val min: Double, val max: Double)

    /** dailyRollUp: `rollupDataPoints[].civilStartTime.date` + the type's rollup value. */
    private fun dailyRollup(json: JSONObject): List<Pair<LocalDate, JSONObject>> = points(json, "rollupDataPoints").mapNotNull { p ->
        val d = date(p.optJSONObject("civilStartTime")?.optJSONObject("date")) ?: return@mapNotNull null
        d to p
    }

    fun stepsDaily(json: JSONObject): Map<LocalDate, Long> = dailyRollup(json).mapNotNull { (d, p) ->
        p.optJSONObject("steps")?.num("countSum")?.let { d to it.toLong() }
    }.toMap()

    fun caloriesDaily(json: JSONObject): Map<LocalDate, Double> = dailyRollup(json).mapNotNull { (d, p) ->
        p.optJSONObject("totalCalories")?.num("kcalSum")?.let { d to it }
    }.toMap()

    fun hrDaily(json: JSONObject): Map<LocalDate, HrDay> = dailyRollup(json).mapNotNull { (d, p) ->
        val h = p.optJSONObject("heartRate") ?: return@mapNotNull null
        val avg = h.num("beatsPerMinuteAvg") ?: return@mapNotNull null
        d to HrDay(avg, h.num("beatsPerMinuteMin") ?: avg, h.num("beatsPerMinuteMax") ?: avg)
    }.toMap()

    /** rollUp of `heart-rate` (physical windows) → per-window samples (bpm = avg, max = window max), oldest first. */
    fun hrRollup(json: JSONObject): List<HrSample> = points(json, "rollupDataPoints").mapNotNull { p ->
        val h = p.optJSONObject("heartRate") ?: return@mapNotNull null
        val t = p.str("startTime")?.let(::instant) ?: return@mapNotNull null
        val avg = h.num("beatsPerMinuteAvg") ?: return@mapNotNull null
        HrSample(t, avg, h.num("beatsPerMinuteMax") ?: avg)
    }.sortedBy { it.time }

    /** rollUp of `steps` in hourly windows → (window start, count). */
    fun stepsRollup(json: JSONObject): List<Pair<Instant, Long>> = points(json, "rollupDataPoints").mapNotNull { p ->
        val t = p.str("startTime")?.let(::instant) ?: return@mapNotNull null
        val c = p.optJSONObject("steps")?.num("countSum") ?: return@mapNotNull null
        t to c.toLong()
    }.sortedBy { it.first }

    fun exercise(json: JSONObject): List<ActivityInfo> = points(json).mapNotNull { p ->
        val e = p.optJSONObject("exercise") ?: return@mapNotNull null
        val iv = e.optJSONObject("interval") ?: return@mapNotNull null
        val a = iv.str("startTime")?.let(::instant) ?: return@mapNotNull null
        val b = iv.str("endTime")?.let(::instant) ?: return@mapNotNull null
        val m = e.optJSONObject("metricsSummary")
        val name = e.str("displayName")?.takeIf { it.isNotBlank() } ?: e.str("exerciseType")?.let { com.deb.pulse.train.Activities.cloudTypeName(it) ?: prettyType(it) } ?: "Workout"
        ActivityInfo(name, a, b, m?.num("averageHeartRateBeatsPerMinute"), m?.num("caloriesKcal"), "Google Health")
    }

    fun prettyType(t: String): String = t.lowercase().split('_').joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }

    data class Identity(val healthUserId: String?, val legacyUserId: String?)

    fun identity(json: JSONObject) = Identity(json.str("healthUserId"), json.str("legacyUserId"))

    /** Parses `{"error":{code,message,status,details[{reason,metadata}]}}`; tolerant of non-JSON bodies. */
    fun error(code: Int, body: String?): GhError {
        val o = runCatching { JSONObject(body ?: "") }.getOrNull()?.optJSONObject("error")
            ?: return GhError(code, null, null, body?.take(300))
        var reason: String? = null; var redirect: String? = null
        o.optJSONArray("details")?.let { d ->
            for (i in 0 until d.length()) {
                val x = d.optJSONObject(i) ?: continue
                if (reason == null) reason = x.str("reason")
                redirect = redirect ?: x.optJSONObject("metadata")?.str("redirect_uri")
            }
        }
        // Legacy-style errors: {"error":{"errors":[{"reason":"accessNotConfigured"}]}}
        if (reason == null) o.optJSONArray("errors")?.optJSONObject(0)?.str("reason")?.let { reason = it }
        return GhError(o.optInt("code", code), o.str("status"), reason, o.str("message"), redirect)
    }
}

/** Start of a civil day in [zone] as an instant. */
internal fun LocalDate.startIn(zone: ZoneId): Instant = atStartOfDay(zone).toInstant()
