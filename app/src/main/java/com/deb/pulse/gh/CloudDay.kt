package com.deb.pulse.gh

import com.deb.pulse.score.DailyInputs
import com.deb.pulse.score.DayBuilder
import com.deb.pulse.score.HrBuckets
import com.deb.pulse.score.HrSample
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.Stage
import com.deb.pulse.score.StageSpan
import com.deb.pulse.score.unionMinutes
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Google Health cloud data types Pulse reads (one or more API calls each). */
enum class GhKind(val label: String, val dataType: String) {
    IDENTITY("Account link (identity)", "identity"),
    SLEEP("Sleep", "sleep"),
    RESTING_HR("Resting heart rate", "daily-resting-heart-rate"),
    HRV("HRV (daily RMSSD)", "daily-heart-rate-variability"),
    SPO2("SpO2 (daily)", "daily-oxygen-saturation"),
    RESPIRATORY("Breathing rate (daily)", "daily-respiratory-rate"),
    STEPS("Steps (daily)", "steps"),
    CALORIES("Calories (daily total)", "total-calories"),
    HR_DAILY("Heart rate (daily avg/min/max)", "heart-rate"),
    HR_INTRADAY("Heart rate (1-min, for strain)", "heart-rate"),
    EXERCISE("Exercise sessions", "exercise"),
    STEPS_HOURLY("Steps (hourly, today)", "steps"),
}

/**
 * One civil day of Google Health cloud data as cached in Room. Every field is set only by a successful fetch of its
 * kind ([done]); a failed fetch keeps the previously cached value. [hr] = 1-minute rollups (avg + max) for strain.
 */
data class CloudDay(
    val date: LocalDate,
    val sleeps: List<SleepNight> = emptyList(),
    val restingHr: Double? = null,
    val hrv: Double? = null,
    val spo2: Double? = null,
    val resp: Double? = null,
    val steps: Long? = null,
    val totalKcal: Double? = null,
    val hrAvg: Double? = null,
    val hrMin: Double? = null,
    val hrMax: Double? = null,
    val hr: List<HrSample> = emptyList(),
    val exercises: List<ActivityInfo> = emptyList(),
    val hourlySteps: List<Long>? = null,
    val done: Set<GhKind> = emptySet(),
    val fetchedAt: Long = 0,
) {
    val hasAnything: Boolean
        get() = sleeps.isNotEmpty() || restingHr != null || hrv != null || spo2 != null || resp != null || steps != null ||
            totalKcal != null || hrAvg != null || hr.isNotEmpty() || exercises.isNotEmpty()

    companion object {
        /** Kinds that must have succeeded for a past day to never be fetched again. */
        val COMPLETE_KINDS = setOf(GhKind.SLEEP, GhKind.RESTING_HR, GhKind.HRV, GhKind.SPO2, GhKind.RESPIRATORY, GhKind.STEPS,
            GhKind.CALORIES, GhKind.HR_DAILY, GhKind.HR_INTRADAY, GhKind.EXERCISE)
    }
}

/** Compact JSON for the Room cache (heart rate stored as two parallel arrays of whole bpm). */
object CloudDayCodec {
    private fun JSONObject.putN(k: String, v: Any?): JSONObject = put(k, v ?: JSONObject.NULL)
    private fun JSONObject.optD(k: String): Double? = if (has(k) && !isNull(k)) getDouble(k) else null
    private fun JSONObject.optL(k: String): Long? = if (has(k) && !isNull(k)) getLong(k) else null

    fun encode(d: CloudDay): String = JSONObject().apply {
        put("v", 1); put("date", d.date.toString())
        put("sleeps", JSONArray().apply {
            d.sleeps.forEach { n ->
                put(JSONObject().put("s", n.start.toEpochMilli()).put("e", n.end.toEpochMilli()).put("st", JSONArray().apply {
                    n.stages.forEach { sp -> put(JSONArray().put(sp.start.toEpochMilli()).put(sp.end.toEpochMilli()).put(sp.stage.ordinal)) }
                }))
            }
        })
        putN("rhr", d.restingHr); putN("hrv", d.hrv); putN("spo2", d.spo2); putN("resp", d.resp); putN("steps", d.steps)
        putN("kcal", d.totalKcal); putN("hra", d.hrAvg); putN("hrn", d.hrMin); putN("hrx", d.hrMax)
        if (d.hr.isNotEmpty()) {
            val t0 = d.hr.first().time.epochSecond
            put("hr0", t0)
            put("hrt", JSONArray().apply { d.hr.forEach { put(it.time.epochSecond - t0) } })
            put("hrb", JSONArray().apply { d.hr.forEach { put(Math.round(it.bpm * 10) / 10.0) } })
            put("hrm", JSONArray().apply { d.hr.forEach { put(Math.round(it.max * 10) / 10.0) } })
        }
        put("ex", JSONArray().apply {
            d.exercises.forEach { e ->
                put(JSONObject().put("n", e.name).put("s", e.start.toEpochMilli()).put("e", e.end.toEpochMilli()).putN("hr", e.avgHr).putN("k", e.kcal).put("src", e.source))
            }
        })
        d.hourlySteps?.let { put("hs", JSONArray(it)) }
        put("done", JSONArray(d.done.map { it.name })); put("at", d.fetchedAt)
    }.toString()

    fun decode(s: String): CloudDay? = runCatching {
        val o = JSONObject(s)
        val sl = o.getJSONArray("sleeps")
        val sleeps = (0 until sl.length()).map { i ->
            val n = sl.getJSONObject(i); val st = n.getJSONArray("st")
            SleepNight(Instant.ofEpochMilli(n.getLong("s")), Instant.ofEpochMilli(n.getLong("e")), (0 until st.length()).map { j ->
                val a = st.getJSONArray(j); StageSpan(Instant.ofEpochMilli(a.getLong(0)), Instant.ofEpochMilli(a.getLong(1)), Stage.entries[a.getInt(2)])
            })
        }
        val hr = if (o.has("hr0")) {
            val t0 = o.getLong("hr0"); val t = o.getJSONArray("hrt"); val b = o.getJSONArray("hrb"); val m = o.getJSONArray("hrm")
            (0 until t.length()).map { HrSample(Instant.ofEpochSecond(t0 + t.getLong(it)), b.getDouble(it), m.getDouble(it)) }
        } else emptyList()
        val ex = o.optJSONArray("ex")?.let { a ->
            (0 until a.length()).map { i ->
                val e = a.getJSONObject(i)
                ActivityInfo(e.getString("n"), Instant.ofEpochMilli(e.getLong("s")), Instant.ofEpochMilli(e.getLong("e")), e.optD("hr"), e.optD("k"), e.optString("src", ""))
            }
        } ?: emptyList()
        val done = o.optJSONArray("done")?.let { a -> (0 until a.length()).mapNotNull { runCatching { GhKind.valueOf(a.getString(it)) }.getOrNull() }.toSet() } ?: emptySet()
        CloudDay(
            LocalDate.parse(o.getString("date")), sleeps, o.optD("rhr"), o.optD("hrv"), o.optD("spo2"), o.optD("resp"), o.optL("steps"),
            o.optD("kcal"), o.optD("hra"), o.optD("hrn"), o.optD("hrx"), hr, ex,
            o.optJSONArray("hs")?.let { a -> (0 until a.length()).map { a.getLong(it) } }, done, o.optLong("at", 0),
        )
    }.getOrNull()
}

/** Cloud days → per-day score inputs (pure). Sleep belongs to its wake-up day, like Health Connect sleep. */
object CloudInputs {
    fun build(days: Map<LocalDate, CloudDay>, first: LocalDate, last: LocalDate, zone: ZoneId): List<DailyInputs> {
        val allSleeps = days.values.flatMap { it.sleeps }.distinctBy { it.start to it.end }
        val mainSleep = allSleeps.groupBy { DayBuilder.wakeDate(it, zone) }.mapValues { (_, v) -> v.maxBy { it.inBedMin } }
        return generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.map { d ->
            val c = days[d]
            val night = mainSleep[d]
            val est = if (c?.restingHr == null && night != null)
                DayBuilder.nightRestingHr(night, listOfNotNull(days[d.minusDays(1)]?.hr, c?.hr).flatten()) else null
            val exMin = unionMinutes(c?.exercises.orEmpty().map { it.start to it.end })
            DailyInputs(
                date = d,
                sleep = night,
                restingHr = c?.restingHr ?: est,
                restingHrEstimated = c?.restingHr == null && est != null,
                hrvRmssd = c?.hrv,
                respRate = c?.resp,
                spo2 = c?.spo2,
                steps = c?.steps,
                totalKcal = c?.totalKcal,
                exerciseMin = exMin.takeIf { it > 0 },
                hrSamples = c?.hr?.let { HrBuckets.toMinuteBuckets(it) } ?: emptyList(),
                hrDayAvg = c?.hrAvg, hrDayMin = c?.hrMin, hrDayMax = c?.hrMax,
            )
        }.toList()
    }
}
