package com.deb.pulse.train.data

import android.content.Context
import com.deb.pulse.train.ActLayout
import com.deb.pulse.train.ImportedSession
import com.deb.pulse.train.SessionEdit
import com.deb.pulse.train.SessionHr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * v1.1 local state for watch / Health Connect workouts: the user's edits (rename, sport, hidden), heart rate Pulse
 * worked out for a session, and the last Health Connect session read (so History shows them offline). One JSON file,
 * filesDir/train/imported.json, written atomically. Local to this phone (not in the cloud sync).
 */
class ImportedStore(ctx: Context) {
    private val file = File(File(ctx.filesDir, "train").apply { mkdirs() }, "imported.json")
    private val lock = Mutex()

    private val _edits = MutableStateFlow<List<SessionEdit>>(emptyList())
    val edits: StateFlow<List<SessionEdit>> = _edits.asStateFlow()
    private val _hr = MutableStateFlow<Map<String, SessionHr>>(emptyMap())
    val hr: StateFlow<Map<String, SessionHr>> = _hr.asStateFlow()
    private val _hc = MutableStateFlow<List<ImportedSession>>(emptyList())
    val hc: StateFlow<List<ImportedSession>> = _hc.asStateFlow()
    var hcReadAt: Long = 0; private set
    private var loaded = false

    suspend fun load() = lock.withLock { loadLocked() }

    private suspend fun loadLocked() = withContext(Dispatchers.IO) {
        if (loaded) return@withContext
        loaded = true
        val text = runCatching { if (file.exists()) file.readText() else null }.getOrNull() ?: return@withContext
        runCatching { ImportedCodec.decode(text) }.getOrNull()?.let { s ->
            _edits.value = s.edits; _hr.value = s.hr; _hc.value = s.hc; hcReadAt = s.hcAt
        }
    }

    private suspend fun save() = withContext(Dispatchers.IO) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(ImportedCodec.encode(ImportedCodec.State(_edits.value, _hr.value, _hc.value, hcReadAt)))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    suspend fun setEdits(list: List<SessionEdit>) = lock.withLock { loadLocked(); _edits.value = list; save() }
    suspend fun putHr(key: String, v: SessionHr) = lock.withLock { loadLocked(); _hr.value = _hr.value + (key to v); save() }
    suspend fun setHc(list: List<ImportedSession>, at: Long) = lock.withLock { loadLocked(); _hc.value = list; hcReadAt = at; save() }
}

/** JSON for [ImportedStore] (pure; tested). */
object ImportedCodec {
    data class State(val edits: List<SessionEdit>, val hr: Map<String, SessionHr>, val hc: List<ImportedSession>, val hcAt: Long)

    private fun JSONObject.optD(k: String): Double? = if (has(k) && !isNull(k)) getDouble(k) else null
    private fun JSONObject.optS(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null
    private fun JSONObject.putN(k: String, v: Any?): JSONObject = put(k, v ?: JSONObject.NULL)

    fun encode(s: State): String = JSONObject()
        .put("v", 1)
        .put("edits", JSONArray().apply { s.edits.forEach { e -> put(JSONObject().put("k", e.key).putN("n", e.name).putN("sp", e.sportId).put("h", e.hidden).put("u", e.updatedAt)) } })
        .put("hr", JSONObject().apply { s.hr.forEach { (k, v) -> put(k, JSONObject().putN("s", v.strain).putN("a", v.avgHr).putN("m", v.maxHr)) } })
        .put("hc", JSONArray().apply {
            s.hc.forEach { x ->
                put(JSONObject().put("k", x.key).put("t", x.title).put("s", x.start).put("e", x.end).put("src", x.source).putN("ty", x.hcType)
                    .putN("a", x.avgHr).putN("m", x.maxHr).putN("st", x.strain).putN("kc", x.kcal).putN("c", x.clientId))
            }
        })
        .put("hcAt", s.hcAt).toString()

    fun decode(text: String): State {
        val o = JSONObject(text)
        val edits = o.optJSONArray("edits")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { e ->
            SessionEdit(e.getString("k"), e.optS("n"), e.optS("sp"), e.optBoolean("h"), e.optLong("u"))
        } } }.orEmpty()
        val hr = o.optJSONObject("hr")?.let { h -> h.keys().asSequence().associateWith { k -> h.getJSONObject(k).let { v -> SessionHr(v.optD("s"), v.optD("a"), v.optD("m")) } } }.orEmpty()
        val hc = o.optJSONArray("hc")?.let { a -> (0 until a.length()).map { i -> a.getJSONObject(i).let { x ->
            ImportedSession(x.getString("k"), x.getString("t"), x.getLong("s"), x.getLong("e"), x.optString("src"),
                hcType = if (x.isNull("ty") || !x.has("ty")) null else x.getInt("ty"),
                avgHr = x.optD("a"), maxHr = x.optD("m"), strain = x.optD("st"), kcal = x.optD("kc"), clientId = x.optS("c"))
        } } }.orEmpty()
        return State(edits, hr, hc, o.optLong("hcAt"))
    }
}

/** v1.1 Activities page prefs: section layout (pencil sheet) and the running "Log activity" timer. */
class ActivityPrefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("activities_v11", Context.MODE_PRIVATE)

    var layout: ActLayout
        get() = ActLayout.decode(p.getString("layout", null))
        set(v) { p.edit().putString("layout", v.encode()).apply() }

    /** A running timer: activity id + start (epoch ms); null = none. */
    var timer: Pair<String, Long>?
        get() = p.getString("timer_id", null)?.let { id -> id to p.getLong("timer_start", 0L) }?.takeIf { it.second > 0 }
        set(v) { p.edit().apply { if (v == null) { remove("timer_id"); remove("timer_start") } else { putString("timer_id", v.first); putLong("timer_start", v.second) } }.apply() }
}
