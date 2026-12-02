package com.deb.pulse.sources

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/** One origin seen for one metric: newest record time and how many records Pulse has seen from it. */
data class Seen(val lastSeen: Long, val records: Long)

/** Everything the Devices & sources screen shows: origins per metric, the origin Auto used last, the overrides. */
data class SourcesState(
    val seen: Map<SourceMetric, Map<String, Seen>> = emptyMap(),
    /** The origin used for the newest resolved day, per metric. */
    val active: Map<SourceMetric, String> = emptyMap(),
    val overrides: SourceOverrides = SourceOverrides(),
    val probedAt: Long? = null,
) {
    /** Every origin seen for any metric, newest first. */
    val origins: List<String> get() = seen.values.flatMap { it.entries }.groupBy({ it.key }, { it.value.lastSeen })
        .entries.sortedByDescending { it.value.max() }.map { it.key }

    fun lastSeen(origin: String): Long? = seen.values.mapNotNull { it[origin]?.lastSeen }.maxOrNull()
}

/** JSON codec for [SourcesState] (pure, tested). */
object SourcesCodec {
    fun encode(s: SourcesState): String = JSONObject().apply {
        put("v", 1)
        put("seen", JSONObject().apply {
            s.seen.forEach { (m, map) -> put(m.name, JSONObject().apply { map.forEach { (o, x) -> put(o, JSONObject().put("t", x.lastSeen).put("n", x.records)) } }) }
        })
        put("active", JSONObject().apply { s.active.forEach { (m, o) -> put(m.name, o) } })
        put("overrides", JSONObject().apply { s.overrides.byMetric.forEach { (m, o) -> put(m.name, o) } })
        s.probedAt?.let { put("probedAt", it) }
    }.toString()

    fun decode(text: String?): SourcesState {
        if (text.isNullOrBlank()) return SourcesState()
        return runCatching {
            val o = JSONObject(text)
            val seen = mutableMapOf<SourceMetric, Map<String, Seen>>()
            o.optJSONObject("seen")?.let { so ->
                so.keys().forEach { k ->
                    val m = SourceMetric.parse(k) ?: return@forEach
                    val mo = so.getJSONObject(k)
                    seen[m] = mo.keys().asSequence().associateWith { org -> mo.getJSONObject(org).let { Seen(it.optLong("t"), it.optLong("n")) } }
                }
            }
            fun strMap(name: String) = o.optJSONObject(name)?.let { jo -> jo.keys().asSequence().mapNotNull { k -> SourceMetric.parse(k)?.let { it to jo.getString(k) } }.toMap() }.orEmpty()
            SourcesState(seen, strMap("active"), SourceOverrides(strMap("overrides")), o.optLong("probedAt").takeIf { it > 0 })
        }.getOrDefault(SourcesState())
    }

    /** Folds one read's observations into [s]: origin → (newest time, record count). */
    fun record(s: SourcesState, m: SourceMetric, observed: Map<String, Seen>, active: String?): SourcesState {
        if (observed.isEmpty() && active == null) return s
        val cur = s.seen[m].orEmpty().toMutableMap()
        observed.forEach { (o, x) ->
            val old = cur[o]
            cur[o] = Seen(maxOf(old?.lastSeen ?: 0, x.lastSeen), maxOf(old?.records ?: 0, x.records))
        }
        return s.copy(seen = s.seen + (m to cur), active = if (active != null) s.active + (m to active) else s.active)
    }
}

/**
 * Process-wide sources state (SharedPreferences "pulse_sources"): what the Health Connect reads observed per origin,
 * which origin Auto used, and the user's per-metric overrides. Read synchronously by the Health Connect reader.
 */
object SourceStore {
    private const val PREFS = "pulse_sources"
    private const val KEY = "state"
    private val _state = MutableStateFlow(SourcesState())
    val state: StateFlow<SourcesState> = _state.asStateFlow()
    @Volatile private var loaded = false
    private var app: Context? = null

    fun init(ctx: Context): SourceStore {
        if (loaded) return this
        synchronized(this) {
            if (!loaded) {
                app = ctx.applicationContext
                _state.value = SourcesCodec.decode(runCatching { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) }.getOrNull())
                loaded = true
            }
        }
        return this
    }

    fun overrides(ctx: Context): SourceOverrides = init(ctx).state.value.overrides

    fun setOverride(ctx: Context, m: SourceMetric, origin: String?) = update(ctx) { it.copy(overrides = it.overrides.with(m, origin)) }

    fun record(ctx: Context, m: SourceMetric, observed: Map<String, Seen>, active: String?) = update(ctx) { SourcesCodec.record(it, m, observed, active) }

    fun markProbed(ctx: Context, at: Long) = update(ctx) { it.copy(probedAt = at) }

    @Synchronized
    fun update(ctx: Context, f: (SourcesState) -> SourcesState) {
        init(ctx)
        val n = f(_state.value)
        if (n == _state.value) return
        _state.value = n
        runCatching { ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, SourcesCodec.encode(n)).apply() }
    }

    /** Tests. */
    internal fun resetForTest() { loaded = false; _state.value = SourcesState() }
}
