package com.deb.pulse.data

import android.content.Context
import com.deb.pulse.score.CachedDay
import com.deb.pulse.score.DailyInputs
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.Stage
import com.deb.pulse.score.StageSpan
import com.deb.pulse.score.StrainResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate

/**
 * Per-day Health Connect inputs (plus the day's computed strain) cached in a JSON file, so later refreshes
 * only re-read the last few days and rebuild baselines from here. Raw/minute HR is never stored.
 */
class InputsStore(context: Context?) {
    data class Snapshot(
        val zone: String,
        val profileKey: String,
        val sourceApps: Set<String>,
        val days: Map<LocalDate, CachedDay>,
    )

    private val file by lazy { File(context!!.filesDir, "inputs_cache_v3.json") }
    private val VERSION = 3

    suspend fun load(): Snapshot? = withContext(Dispatchers.IO) {
        if (!file.exists()) return@withContext null
        runCatching {
            val o = JSONObject(file.readText())
            if (o.getInt("v") != VERSION) return@runCatching null
            val src = o.getJSONArray("src")
            val arr = o.getJSONArray("days")
            Snapshot(
                zone = o.getString("zone"),
                profileKey = o.getString("profile"),
                sourceApps = (0 until src.length()).map { src.getString(it) }.toSet(),
                days = (0 until arr.length()).map { decodeDay(arr.getJSONObject(it)) }.associateBy { it.inputs.date },
            )
        }.getOrNull()
    }

    suspend fun save(s: Snapshot) = withContext(Dispatchers.IO) {
        val o = JSONObject().apply {
            put("v", VERSION); put("zone", s.zone); put("profile", s.profileKey)
            put("src", JSONArray(s.sourceApps.toList()))
            put("days", JSONArray().apply { s.days.values.sortedBy { it.inputs.date }.forEach { put(encodeDay(it)) } })
        }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    suspend fun clear() = withContext(Dispatchers.IO) { file.delete() }

    companion object {
        private val codec by lazy { InputsStore(null) }
        /** v0.8.2: one day in this file's format, as the local store's hc_days rows keep it. */
        fun encodeDayJson(c: CachedDay): String = codec.encodeDay(c).toString()
        fun decodeDayJson(s: String): CachedDay = codec.decodeDay(JSONObject(s))
    }

    private fun JSONObject.putN(k: String, v: Any?): JSONObject = put(k, v ?: JSONObject.NULL)
    private fun JSONObject.optD(k: String): Double? = if (has(k) && !isNull(k)) getDouble(k) else null
    private fun JSONObject.optL(k: String): Long? = if (has(k) && !isNull(k)) getLong(k) else null

    private fun encodeDay(c: CachedDay): JSONObject {
        val d = c.inputs
        return JSONObject().apply {
            put("date", d.date.toString()); put("ok", c.complete)
            d.sleep?.let { n ->
                put("sleep", JSONObject().apply {
                    put("s", n.start.toEpochMilli()); put("e", n.end.toEpochMilli())
                    put("st", JSONArray().apply {
                        n.stages.forEach { sp -> put(JSONArray().put(sp.start.toEpochMilli()).put(sp.end.toEpochMilli()).put(sp.stage.ordinal)) }
                    })
                })
            }
            putN("rhr", d.restingHr); put("rhrEst", d.restingHrEstimated); putN("hrv", d.hrvRmssd); putN("resp", d.respRate)
            putN("spo2", d.spo2); putN("steps", d.steps); putN("kcal", d.activeKcal); putN("tkcal", d.totalKcal); putN("ex", d.exerciseMin)
            putN("hda", d.hrDayAvg); putN("hdn", d.hrDayMin); putN("hdx", d.hrDayMax)
            d.strain?.let { t ->
                put("str", JSONObject().apply {
                    putN("strain", t.strain); put("trimp", t.trimp); put("edw", t.edwardsTrimp)
                    put("zones", JSONArray(t.zoneMinutes)); putN("avg", t.avgHr); putN("max", t.maxHr); put("cov", t.coverageMin)
                })
            }
        }
    }

    private fun decodeDay(o: JSONObject): CachedDay {
        val sleep = if (o.has("sleep")) o.getJSONObject("sleep").let { n ->
            val st = n.getJSONArray("st")
            SleepNight(
                Instant.ofEpochMilli(n.getLong("s")), Instant.ofEpochMilli(n.getLong("e")),
                (0 until st.length()).map { i ->
                    val a = st.getJSONArray(i)
                    StageSpan(Instant.ofEpochMilli(a.getLong(0)), Instant.ofEpochMilli(a.getLong(1)), Stage.entries[a.getInt(2)])
                },
            )
        } else null
        val strain = if (o.has("str")) o.getJSONObject("str").let { t ->
            val z = t.getJSONArray("zones")
            StrainResult(t.optD("strain"), t.getDouble("trimp"), t.getDouble("edw"), (0 until z.length()).map { z.getDouble(it) },
                t.optD("avg"), t.optD("max"), t.getDouble("cov"))
        } else null
        return CachedDay(
            DailyInputs(
                date = LocalDate.parse(o.getString("date")),
                sleep = sleep,
                restingHr = o.optD("rhr"), restingHrEstimated = o.getBoolean("rhrEst"), hrvRmssd = o.optD("hrv"),
                respRate = o.optD("resp"), spo2 = o.optD("spo2"), steps = o.optL("steps"), activeKcal = o.optD("kcal"),
                totalKcal = o.optD("tkcal"), exerciseMin = o.optD("ex"), strain = strain,
                hrDayAvg = o.optD("hda"), hrDayMin = o.optD("hdn"), hrDayMax = o.optD("hdx"),
            ),
            o.getBoolean("ok"),
        )
    }
}
