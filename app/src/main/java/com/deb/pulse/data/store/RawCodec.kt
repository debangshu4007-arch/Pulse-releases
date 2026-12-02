package com.deb.pulse.data.store

import com.deb.pulse.diag.DataType
import com.deb.pulse.score.DayBuilder
import com.deb.pulse.score.ExerciseRaw
import com.deb.pulse.score.HrDaily
import com.deb.pulse.score.HrMinute
import com.deb.pulse.score.PhaseData
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.Stage
import com.deb.pulse.score.StageSpan
import com.deb.pulse.score.Timed
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * v0.8.2: what the local store keeps per data kind and day (table `hc_raw`, one row per kind × day). Each row holds the
 * records Health Connect returned for that day, already converted out of the Health Connect classes, so any day can be
 * rebuilt and rescored without asking Health Connect again. A row with an empty list means "read, nothing there"; a
 * missing row means "never read" (the sync reads those days).
 *
 * Day keys: sleep by wake-up day ([DayBuilder.wakeDate]); exercise by its start day; everything else by the civil day of
 * its timestamp. Pure Kotlin (org.json only) so it is JVM-tested.
 */
enum class RawKind(val type: DataType?) {
    SLEEP(DataType.SLEEP), RHR(DataType.RESTING_HR), HRV(DataType.HRV), RESP(DataType.RESPIRATORY), SPO2(DataType.SPO2),
    EXERCISE(DataType.EXERCISE), STEPS(DataType.STEPS), HR_DAILY(DataType.HEART_RATE_DAILY), HR(DataType.HEART_RATE),
    /** Bodyweight records (optional READ_WEIGHT permission); stored for later use, not scored yet. */
    WEIGHT(null);

    companion object {
        fun of(t: DataType): RawKind = entries.first { it.type == t }
    }
}

/** Steps / calories daily aggregate for one day (null = that metric wasn't granted / returned). */
data class StepsDay(val steps: Long?, val activeKcal: Double?, val totalKcal: Double?)

object RawCodec {
    private fun JSONObject.putN(k: String, v: Any?): JSONObject = put(k, v ?: JSONObject.NULL)
    private fun JSONObject.optD(k: String): Double? = if (has(k) && !isNull(k)) getDouble(k) else null
    private fun JSONObject.optL(k: String): Long? = if (has(k) && !isNull(k)) getLong(k) else null

    fun encodeSleep(list: List<SleepNight>): String = JSONArray().apply {
        list.sortedBy { it.start }.forEach { n ->
            put(JSONObject().put("s", n.start.toEpochMilli()).put("e", n.end.toEpochMilli()).put("st", JSONArray().apply {
                n.stages.forEach { sp -> put(JSONArray().put(sp.start.toEpochMilli()).put(sp.end.toEpochMilli()).put(sp.stage.ordinal)) }
            }))
        }
    }.toString()

    fun decodeSleep(s: String): List<SleepNight> = JSONArray(s).let { a ->
        (0 until a.length()).map { i ->
            val n = a.getJSONObject(i); val st = n.getJSONArray("st")
            SleepNight(Instant.ofEpochMilli(n.getLong("s")), Instant.ofEpochMilli(n.getLong("e")), (0 until st.length()).map { j ->
                val x = st.getJSONArray(j); StageSpan(Instant.ofEpochMilli(x.getLong(0)), Instant.ofEpochMilli(x.getLong(1)), Stage.entries[x.getInt(2)])
            })
        }
    }

    fun encodeTimed(list: List<Timed>): String = JSONArray().apply {
        list.sortedBy { it.time }.forEach { put(JSONArray().put(it.time.toEpochMilli()).put(it.value)) }
    }.toString()

    fun decodeTimed(s: String): List<Timed> = JSONArray(s).let { a ->
        (0 until a.length()).map { i -> a.getJSONArray(i).let { Timed(Instant.ofEpochMilli(it.getLong(0)), it.getDouble(1)) } }
    }

    fun encodeExercise(list: List<ExerciseRaw>): String = JSONArray().apply {
        list.sortedBy { it.start }.forEach { e ->
            put(JSONObject().put("s", e.start.toEpochMilli()).put("e", e.end.toEpochMilli()).put("n", e.title).put("t", e.exerciseType).put("o", e.origin))
        }
    }.toString()

    fun decodeExercise(s: String): List<ExerciseRaw> = JSONArray(s).let { a ->
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            ExerciseRaw(Instant.ofEpochMilli(o.getLong("s")), Instant.ofEpochMilli(o.getLong("e")),
                com.deb.pulse.train.Activities.sessionTitle(o.optString("n", "Workout"), o.optInt("t", 0)), o.optInt("t", 0), o.optString("o", "")) // v1.0.1: untitled = type name
        }
    }

    fun encodeSteps(d: StepsDay): String = JSONObject().putN("st", d.steps).putN("ak", d.activeKcal).putN("tk", d.totalKcal).toString()
    fun decodeSteps(s: String): StepsDay = JSONObject(s).let { StepsDay(it.optL("st"), it.optD("ak"), it.optD("tk")) }

    /** "{}" = the aggregate answered with no heart rate that day. */
    fun encodeHrDaily(d: HrDaily?): String = if (d == null) "{}" else JSONObject().put("a", d.avg).put("n", d.min).put("x", d.max).toString()
    fun decodeHrDaily(s: String): HrDaily? = JSONObject(s).let { o -> o.optD("a")?.let { HrDaily(it, o.optD("n") ?: it, o.optD("x") ?: it) } }

    /**
     * Minute heart rate, compact: base epoch-minute, then per minute [offset from base, avg×10, max, min]. About 15 kB
     * for a fully worn day.
     */
    fun encodeHr(list: List<HrMinute>): String {
        if (list.isEmpty()) return "[]"
        val sorted = list.sortedBy { it.time }
        val base = sorted.first().time.epochSecond / 60
        return JSONArray().put(base).apply {
            sorted.forEach { m ->
                put(JSONArray().put(m.time.epochSecond / 60 - base).put(Math.round(m.avg * 10)).put(Math.round(m.max)).put(Math.round(m.min)))
            }
        }.toString()
    }

    fun decodeHr(s: String): List<HrMinute> {
        val a = JSONArray(s)
        if (a.length() == 0) return emptyList()
        val base = a.getLong(0)
        return (1 until a.length()).map { i ->
            val x = a.getJSONArray(i)
            HrMinute(Instant.ofEpochSecond((base + x.getLong(0)) * 60), x.getLong(1) / 10.0, x.getDouble(2), x.getDouble(3))
        }
    }

    /** True when a stored row holds at least one record (an empty list / no value = "read, nothing there"). */
    fun hasData(kind: RawKind, json: String): Boolean = runCatching {
        when (kind) {
            RawKind.STEPS -> decodeSteps(json).let { (it.steps ?: 0) > 0 || (it.activeKcal ?: 0.0) > 0 || (it.totalKcal ?: 0.0) > 0 }
            RawKind.HR_DAILY -> decodeHrDaily(json) != null
            else -> JSONArray(json).length() > 0
        }
    }.getOrDefault(false)

    // ------------------------------------------------------------------ PhaseData <-> rows

    /**
     * The rows a finished read of [type] produced for wake-up days [days] (every day gets a row, empty when nothing
     * was there). Records that fall on a day outside [days] (the read window starts at noon the day before) are left
     * for the read that covers that day.
     */
    fun rowsFor(type: DataType, days: List<LocalDate>, p: PhaseData, zone: ZoneId): Map<LocalDate, String> {
        fun Instant.day(): LocalDate = atZone(zone).toLocalDate()
        val set = days.toSet()
        fun <T> byDay(list: List<T>?, key: (T) -> LocalDate, enc: (List<T>) -> String): Map<LocalDate, String>? {
            list ?: return null
            val g = list.groupBy(key)
            return set.associateWith { enc(g[it].orEmpty()) }
        }
        return when (type) {
            DataType.SLEEP -> byDay(p.sleeps, { DayBuilder.wakeDate(it, zone) }, ::encodeSleep)
            DataType.RESTING_HR -> byDay(p.rhr, { it.time.day() }, ::encodeTimed)
            DataType.HRV -> byDay(p.hrv, { it.time.day() }, ::encodeTimed)
            DataType.RESPIRATORY -> byDay(p.resp, { it.time.day() }, ::encodeTimed)
            DataType.SPO2 -> byDay(p.spo2, { it.time.day() }, ::encodeTimed)
            DataType.EXERCISE -> byDay(p.exerciseRaw, { it.start.day() }, ::encodeExercise)
            DataType.STEPS -> set.filter { it in p.aggDays }.associateWith { encodeSteps(StepsDay(p.steps[it], p.activeKcal[it], p.totalKcal[it])) }
            DataType.HEART_RATE_DAILY -> set.filter { it in p.hrDailyDays }.associateWith { encodeHrDaily(p.hrDaily[it]) }
            DataType.HEART_RATE -> set.filter { it in p.hrRaw }.associateWith { encodeHr(HrMinute.fromSamples(p.hrRaw.getValue(it))) }
        }.orEmpty()
    }

    /** Loads stored rows into a [PhaseData] so [DayBuilder.build] can rebuild days from the store alone. */
    fun toPhase(rows: Map<Pair<RawKind, LocalDate>, String>): PhaseData {
        val p = PhaseData()
        val by = rows.entries.groupBy { it.key.first }
        fun <T> all(k: RawKind, dec: (String) -> List<T>): List<T>? = by[k]?.flatMap { runCatching { dec(it.value) }.getOrDefault(emptyList()) }
        p.sleeps = all(RawKind.SLEEP, ::decodeSleep)
        p.rhr = all(RawKind.RHR, ::decodeTimed)
        p.hrv = all(RawKind.HRV, ::decodeTimed)
        p.resp = all(RawKind.RESP, ::decodeTimed)
        p.spo2 = all(RawKind.SPO2, ::decodeTimed)
        p.exerciseRaw = all(RawKind.EXERCISE, ::decodeExercise)
        p.exercise = p.exerciseRaw?.map { it.start to it.end }
        by[RawKind.STEPS]?.forEach { (k, v) ->
            val d = runCatching { decodeSteps(v) }.getOrNull() ?: return@forEach
            p.aggDays += k.second
            d.steps?.let { p.steps[k.second] = it }; d.activeKcal?.let { p.activeKcal[k.second] = it }; d.totalKcal?.let { p.totalKcal[k.second] = it }
        }
        by[RawKind.HR_DAILY]?.forEach { (k, v) ->
            p.hrDailyDays += k.second
            runCatching { decodeHrDaily(v) }.getOrNull()?.let { p.hrDaily[k.second] = it }
        }
        by[RawKind.HR]?.forEach { (k, v) -> p.hrStored[k.second] = runCatching { decodeHr(v) }.getOrDefault(emptyList()) }
        return p
    }
}
