package com.deb.pulse.ui.dash

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.layoutStore: DataStore<Preferences> by preferencesDataStore(name = "pulse_layout")

/**
 * v0.9: the Today layout in its own DataStore file `pulse_layout` (one JSON string, so the whole layout is written
 * atomically and the codec is pure/JVM-testable). Every read is migrated against [cat]; a migration that changed
 * something is written back on the next [update]. Delete-all should call [clear] (layout is not health data, but
 * "start over" should reset it too).
 */
class LayoutStore(private val ds: DataStore<Preferences>, private val cat: CardCatalog = CardRegistry) {

    companion object {
        private val KEY = stringPreferencesKey("layout_json")
        fun of(context: Context, cat: CardCatalog = CardRegistry) = LayoutStore(context.applicationContext.layoutStore, cat)
    }

    /** The current layout, migrated; the default layout on first run or when the stored JSON is unreadable. */
    val layout: Flow<DashboardLayout> = ds.data.map { p -> Layout.migrate(LayoutCodec.decode(p[KEY], cat), cat) }

    suspend fun current(): DashboardLayout = layout.first()

    /** Atomic read-migrate-transform-write. Returns the saved layout. */
    suspend fun update(now: Long = System.currentTimeMillis(), transform: (DashboardLayout) -> DashboardLayout): DashboardLayout {
        var saved: DashboardLayout? = null
        ds.edit { p ->
            val cur = Layout.migrate(LayoutCodec.decode(p[KEY], cat), cat)
            val next = transform(cur).let { if (it == cur) it else it.copy(updatedAt = now) }
            p[KEY] = LayoutCodec.encode(next)
            saved = next
        }
        return saved!!
    }

    suspend fun hide(id: CardId) = update { Layout.hide(it, id) }
    suspend fun show(id: CardId, atDefault: Boolean = false) = update { Layout.show(it, id, atDefault = atDefault, cat = cat) }
    suspend fun pin(id: CardId, pinned: Boolean) = update { Layout.pin(it, id, pinned, cat = cat) }
    suspend fun resize(id: CardId, size: CardSize) = update { Layout.resize(it, id, size, cat = cat) }
    suspend fun move(id: CardId, toIndex: Int) = update { Layout.move(it, id, toIndex, cat = cat) }
    suspend fun reset() = update { Layout.reset(cat) }
    suspend fun clear() { ds.edit { it.remove(KEY) } }
}

/**
 * JSON codec for [DashboardLayout] (org.json, like RawCodec). Unknown fields are ignored; a missing or corrupt blob
 * decodes to the default layout. Schema upgrades run through [steps] (fromVersion -> JSON transform) before the
 * fields are read; a blob from a *newer* app (downgrade) is read best-effort with the fields this version knows.
 */
object LayoutCodec {

    /** fromVersion -> transform to fromVersion+1. Empty in v0.9 (schema 1 is the first). */
    val STEPS: Map<Int, (JSONObject) -> JSONObject> = emptyMap()

    fun encode(l: DashboardLayout): String = JSONObject().apply {
        put("schemaVersion", l.schemaVersion)
        put("order", JSONArray(l.order))
        put("hidden", JSONArray(l.hidden.sorted()))
        put("pinned", JSONArray(l.pinned.sorted()))
        put("sizes", JSONObject().apply { l.sizes.toSortedMap().forEach { (k, v) -> put(k, v.name) } })
        put("knownIds", JSONArray(l.knownIds.sorted()))
        put("updatedAt", l.updatedAt)
    }.toString()

    fun decode(
        json: String?, cat: CardCatalog = CardRegistry,
        steps: Map<Int, (JSONObject) -> JSONObject> = STEPS, target: Int = DashboardLayout.SCHEMA_VERSION,
    ): DashboardLayout {
        if (json.isNullOrBlank()) return DashboardLayout.default(cat)
        return runCatching {
            var o = JSONObject(json)
            var v = o.optInt("schemaVersion", 1)
            while (v < target) {
                o = (steps[v] ?: break)(o)
                v++
            }
            fun strings(name: String): List<String> {
                val a = o.optJSONArray(name) ?: return emptyList()
                return (0 until a.length()).mapNotNull { i -> a.optString(i, "").takeIf { it.isNotEmpty() } }
            }
            val sizesObj = o.optJSONObject("sizes")
            val sizes = buildMap {
                sizesObj?.keys()?.forEach { k ->
                    runCatching { CardSize.valueOf(sizesObj.getString(k)) }.getOrNull()?.let { put(k, it) }
                }
            }
            val order = strings("order")
            DashboardLayout(
                schemaVersion = v,
                order = order,
                hidden = strings("hidden").toSet(),
                pinned = strings("pinned").toSet(),
                sizes = sizes,
                // A blob without knownIds (hand-edited / partial) treats only its placed cards as known.
                knownIds = if (o.has("knownIds")) strings("knownIds").toSet() else order.toSet(),
                updatedAt = o.optLong("updatedAt", 0L),
            )
        }.getOrElse { DashboardLayout.default(cat) }
    }
}
