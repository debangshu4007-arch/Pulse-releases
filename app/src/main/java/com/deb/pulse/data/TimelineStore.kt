package com.deb.pulse.data

import android.content.Context
import com.deb.pulse.gh.ActivityInfo
import com.deb.pulse.score.ActivityStrain
import com.deb.pulse.score.DayTimeline
import com.deb.pulse.score.HrPoint
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.Stage
import com.deb.pulse.score.StageSpan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate

/**
 * Day breakdowns for the detail pages. v0.8.2: real days live in the local store (Room `day_timelines`, kept forever);
 * [flow] shows the newest [KEEP]. The JSON file is only used for demo data now (and imported once from v0.8.1).
 */
class TimelineStore(private val context: Context) {
    private val file = legacyFile(context)

    companion object {
        const val KEEP = 8
        private val state = MutableStateFlow<Map<LocalDate, DayTimeline>>(emptyMap())
        @Volatile private var loaded = false
        fun legacyFile(ctx: Context) = File(ctx.filesDir, "timeline_v1.json")
    }

    /** Demo mode → the demo JSON; otherwise the store. */
    val flow: kotlinx.coroutines.flow.Flow<Map<LocalDate, DayTimeline>>
        get() = kotlinx.coroutines.flow.combine(
            Stores(context).settings.map { it.demoMode }.distinctUntilChanged(), state,
            com.deb.pulse.data.store.HealthStore(context).latestTimelines(KEEP),
        ) { demo, d, real -> if (demo) d else real }

    suspend fun ensureLoaded() = withContext(Dispatchers.IO) {
        if (loaded) return@withContext
        state.value = runCatching { TimelineCodec.decode(file.readText()) }.getOrDefault(emptyMap())
        loaded = true
    }

    suspend fun save(map: Map<LocalDate, DayTimeline>) = withContext(Dispatchers.IO) {
        val keep = map.keys.sortedDescending().take(KEEP).toSet()
        val m = map.filterKeys { it in keep }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(TimelineCodec.encode(m))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        state.value = m; loaded = true
    }

    suspend fun current(): Map<LocalDate, DayTimeline> { ensureLoaded(); return state.value }
}

object TimelineCodec {
    private fun JSONObject.putN(k: String, v: Any?): JSONObject = put(k, v ?: JSONObject.NULL)
    private fun JSONObject.optD(k: String): Double? = if (has(k) && !isNull(k)) getDouble(k) else null

    fun encode(m: Map<LocalDate, DayTimeline>): String = JSONArray().apply {
        m.values.sortedBy { it.date }.forEach { t ->
            put(JSONObject().apply {
                put("d", t.date.toString()); put("src", t.source)
                t.sleep?.let { n ->
                    put("sl", JSONObject().put("s", n.start.toEpochMilli()).put("e", n.end.toEpochMilli()).put("st", JSONArray().apply {
                        n.stages.forEach { sp -> put(JSONArray().put(sp.start.toEpochMilli()).put(sp.end.toEpochMilli()).put(sp.stage.ordinal)) }
                    }))
                }
                put("hr", JSONArray().apply { t.hr.forEach { put(JSONArray().put(it.time.epochSecond).put(Math.round(it.avg * 10) / 10.0).put(Math.round(it.max))) } })
                put("act", JSONArray().apply {
                    t.activities.forEach { a ->
                        put(JSONObject().put("n", a.info.name).put("s", a.info.start.toEpochMilli()).put("e", a.info.end.toEpochMilli())
                            .putN("k", a.info.kcal).put("src", a.info.source).putN("str", a.strain).putN("ahr", a.avgHr).putN("xhr", a.maxHr))
                    }
                })
                t.hourlySteps?.let { put("hs", JSONArray(it)) }
            })
        }
    }.toString()

    fun decode(s: String): Map<LocalDate, DayTimeline> {
        val a = JSONArray(s)
        return (0 until a.length()).mapNotNull { i ->
            runCatching {
                val o = a.getJSONObject(i)
                val sl = o.optJSONObject("sl")?.let { n ->
                    val st = n.getJSONArray("st")
                    SleepNight(Instant.ofEpochMilli(n.getLong("s")), Instant.ofEpochMilli(n.getLong("e")), (0 until st.length()).map { j ->
                        val x = st.getJSONArray(j); StageSpan(Instant.ofEpochMilli(x.getLong(0)), Instant.ofEpochMilli(x.getLong(1)), Stage.entries[x.getInt(2)])
                    })
                }
                val hr = o.getJSONArray("hr").let { h -> (0 until h.length()).map { j -> val x = h.getJSONArray(j); HrPoint(Instant.ofEpochSecond(x.getLong(0)), x.getDouble(1), x.getDouble(2)) } }
                val act = o.getJSONArray("act").let { h ->
                    (0 until h.length()).map { j ->
                        val x = h.getJSONObject(j)
                        ActivityStrain(ActivityInfo(x.getString("n"), Instant.ofEpochMilli(x.getLong("s")), Instant.ofEpochMilli(x.getLong("e")), null, x.optD("k"), x.optString("src")),
                            x.optD("str"), x.optD("ahr"), x.optD("xhr"))
                    }
                }
                DayTimeline(LocalDate.parse(o.getString("d")), sl, hr, act, o.optJSONArray("hs")?.let { h -> (0 until h.length()).map { h.getLong(it) } }, o.optString("src"))
            }.getOrNull()
        }.associateBy { it.date }
    }
}
