package com.deb.pulse.ui.theme

import android.content.Context
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/**
 * The persisted theme choice (roadmap ThemeConfig): which preset is active, the custom image theme's seeds (never
 * the photo; [imageRef] is an optional small thumbnail in app storage for the picker card), and the preset that
 * "Reset" returns to.
 */
@Immutable
data class ThemeConfig(
    val presetId: String = Presets.PULSE,
    val custom: CustomTheme? = null,
    /** Preset chosen before the custom theme was applied ("Reset to preset" returns here). */
    val basePresetId: String = Presets.PULSE,
    /** Thumbnail file name under filesDir/theme (no content URI is kept: Photo Picker grants expire). */
    val imageRef: String? = null,
    val updatedAt: Long = 0L,
    val schemaVersion: Int = SCHEMA_VERSION,
) {
    companion object { const val SCHEMA_VERSION = 1 }
}

/** JSON codec (org.json, like LayoutCodec). Unknown / corrupt data decodes to the default (Pulse). */
object ThemeCodec {
    fun encode(c: ThemeConfig): String = JSONObject().apply {
        put("schemaVersion", c.schemaVersion)
        put("presetId", c.presetId)
        put("basePresetId", c.basePresetId)
        c.imageRef?.let { put("imageRef", it) }
        put("updatedAt", c.updatedAt)
        c.custom?.let { ct ->
            put("custom", JSONObject().apply {
                put("mode", ct.mode.name)
                put("accentIndex", ct.accentIndex)
                put("seeds", JSONArray().apply {
                    ct.seeds.forEach { s -> put(JSONObject().apply { put("argb", s.color.toArgb().toLong() and 0xFFFFFFFFL); put("pop", s.population) }) }
                })
            })
        }
    }.toString()

    fun decode(json: String?): ThemeConfig {
        if (json.isNullOrBlank()) return ThemeConfig()
        return runCatching {
            val o = JSONObject(json)
            val custom = o.optJSONObject("custom")?.let { co ->
                val arr = co.optJSONArray("seeds") ?: JSONArray()
                val seeds = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { s -> Seed(Color(s.getLong("argb").toInt()).copy(alpha = 1f), s.optInt("pop", 1).coerceAtLeast(1)) }
                }
                CustomTheme(seeds, co.optInt("accentIndex", -1), runCatching { ImageMode.valueOf(co.optString("mode", "AUTO")) }.getOrDefault(ImageMode.AUTO))
            }?.takeIf { it.seeds.isNotEmpty() }
            val known = Presets.ids + Presets.CUSTOM
            var preset = o.optString("presetId", Presets.PULSE).takeIf { it in known } ?: Presets.PULSE
            if (preset == Presets.CUSTOM && custom == null) preset = Presets.PULSE
            ThemeConfig(
                presetId = preset, custom = custom,
                basePresetId = o.optString("basePresetId", Presets.PULSE).takeIf { it in Presets.ids } ?: Presets.PULSE,
                imageRef = if (o.has("imageRef")) o.optString("imageRef").takeIf { it.isNotBlank() } else null,
                updatedAt = o.optLong("updatedAt", 0L),
            )
        }.getOrDefault(ThemeConfig())
    }

    /** The tokens a config shows. */
    fun resolve(c: ThemeConfig): PulseTokens =
        if (c.presetId == Presets.CUSTOM && c.custom != null) ImageTheme.build(c.custom) else Presets.byId(c.presetId) ?: Presets.PulseDefault
}

private val Context.themeStore: DataStore<Preferences> by preferencesDataStore(name = "pulse_theme")

/** DataStore file `pulse_theme`: one JSON string, written atomically. */
class ThemeStore(private val ds: DataStore<Preferences>) {
    companion object {
        private val KEY = stringPreferencesKey("theme_json")
        fun of(context: Context) = ThemeStore(context.applicationContext.themeStore)
    }
    val config: Flow<ThemeConfig> = ds.data.map { ThemeCodec.decode(it[KEY]) }
    suspend fun current(): ThemeConfig = config.first()
    suspend fun save(c: ThemeConfig) { ds.edit { it[KEY] = ThemeCodec.encode(c) } }
    suspend fun clear() { ds.edit { it.remove(KEY) } }
}

/**
 * App-wide theme state. `PulseTheme {}` reads [tokens] (snapshot state, so a change recomposes and animates).
 * Call [init] once (MainActivity.onCreate) to load the saved choice; until then, and in tests, it is Pulse.
 */
object ThemeController {
    private val state = mutableStateOf(ThemeConfig())
    private val resolved by derivedStateOf { ThemeCodec.resolve(state.value) }
    private var store: ThemeStore? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writes = Mutex()

    val config: ThemeConfig get() = state.value
    val tokens: PulseTokens get() = resolved

    /** Loads the saved theme (idempotent). */
    fun init(context: Context) {
        if (store != null) return
        val s = ThemeStore.of(context)
        store = s
        scope.launch { runCatching { s.current() }.onSuccess { loaded -> if (state.value.updatedAt <= loaded.updatedAt) state.value = loaded } }
    }

    /** Tests / renders: use [s] (or none) instead of the app DataStore, and start from [c]. */
    fun resetForTest(s: ThemeStore? = null, c: ThemeConfig = ThemeConfig()) { store = s; state.value = c }

    fun select(presetId: String) {
        if (Presets.byId(presetId) == null) return
        update(state.value.copy(presetId = presetId, basePresetId = presetId))
    }

    /** Applies (and keeps) a custom image theme. */
    fun applyCustom(custom: CustomTheme, imageRef: String? = state.value.imageRef) {
        if (custom.seeds.isEmpty()) return
        val base = state.value.let { if (it.presetId == Presets.CUSTOM) it.basePresetId else it.presetId }
        update(state.value.copy(presetId = Presets.CUSTOM, custom = custom, imageRef = imageRef, basePresetId = base))
    }

    /** Re-selects the saved custom theme. */
    fun selectCustom() { if (state.value.custom != null) update(state.value.copy(presetId = Presets.CUSTOM)) }

    /** "Reset to preset": back to the preset that was active before the custom theme (the custom one stays saved). */
    fun resetToPreset() = update(state.value.copy(presetId = state.value.basePresetId))

    /** Removes the custom theme entirely (and falls back to its base preset). */
    fun forgetCustom() {
        val c = state.value
        update(c.copy(presetId = if (c.presetId == Presets.CUSTOM) c.basePresetId else c.presetId, custom = null, imageRef = null))
    }

    /**
     * Delete all / "start over" (theme-migration §1.4): back to Pulse, the saved choice and the custom theme removed,
     * and the custom-image thumbnails deleted. Theme is not health data, but a fresh start should look fresh.
     */
    suspend fun startOver(context: Context) = startOver(store ?: ThemeStore.of(context)) { ImagePalette.deleteAll(context) }

    internal suspend fun startOver(s: ThemeStore?, deleteImages: suspend () -> Unit) {
        writes.withLock {
            state.value = ThemeConfig(updatedAt = System.currentTimeMillis().coerceAtLeast(state.value.updatedAt + 1))
            runCatching { s?.clear() }
        }
        runCatching { deleteImages() }
    }

    private fun update(c: ThemeConfig) {
        val next = c.copy(updatedAt = System.currentTimeMillis().coerceAtLeast(state.value.updatedAt + 1))
        state.value = next
        val s = store ?: return
        // always write the newest state, so out-of-order launches can never persist an older choice
        scope.launch { writes.withLock { runCatching { s.save(state.value) } } }
    }
}
