package com.deb.pulse.ui.med

import android.content.Context
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.SoundPreset
import com.deb.pulse.med.TtsProvider
import org.json.JSONObject

/**
 * Non-secret meditation settings (private SharedPreferences "pulse_med"). The voice API key itself is never here: it
 * is the provider's coach key in [com.deb.pulse.coach.KeyVault] (AES-GCM, Android Keystore), shared with the AI coach.
 */
class MedPrefs(ctx: Context) {
    private val p = ctx.applicationContext.getSharedPreferences("pulse_med", Context.MODE_PRIVATE)

    /** Voice provider. Deb's decision (2026-10-28): Google AI Studio (Gemini TTS) is the default. */
    var provider: TtsProvider
        get() = TtsProvider.of(p.getString("tts_provider", null)) ?: DEFAULT_PROVIDER
        set(v) { p.edit().putString("tts_provider", v.id).apply() }
    /** Voice name override for the provider (null = the per-mode narrator). */
    var voiceName: String?
        get() = p.getString("tts_voice_${provider.id}", null)?.takeIf { it.isNotBlank() }
        set(v) { p.edit().apply { if (v.isNullOrBlank()) remove("tts_voice_${provider.id}") else putString("tts_voice_${provider.id}", v) }.apply() }
    var voiceOn: Boolean get() = p.getBoolean("voice_on", true); set(v) { p.edit().putBoolean("voice_on", v).apply() }
    var haptics: Boolean get() = p.getBoolean("haptics", true); set(v) { p.edit().putBoolean("haptics", v).apply() }
    var hapticStrength: Float get() = p.getFloat("haptic_strength", 0.7f); set(v) { p.edit().putFloat("haptic_strength", v.coerceIn(0.1f, 1f)).apply() }
    var captions: Boolean get() = p.getBoolean("captions", true); set(v) { p.edit().putBoolean("captions", v).apply() }
    var voiceGain: Float get() = p.getFloat("g_voice", 1f); set(v) { p.edit().putFloat("g_voice", v).apply() }
    var ambienceGain: Float get() = p.getFloat("g_amb", 0.55f); set(v) { p.edit().putFloat("g_amb", v).apply() }
    var chimeGain: Float get() = p.getFloat("g_chime", 0.8f); set(v) { p.edit().putFloat("g_chime", v).apply() }

    /** Last length chosen per mode (else the mode's default). */
    fun minutes(m: MedMode): Int = p.getInt("min_${m.id}", m.defaultMin).coerceIn(MedMode.MIN_MINUTES, MedMode.MAX_MINUTES)
    fun setMinutes(m: MedMode, v: Int) { p.edit().putInt("min_${m.id}", v.coerceIn(MedMode.MIN_MINUTES, MedMode.MAX_MINUTES)).apply() }
    /** Soundscape per mode (else the mode's preset). */
    fun sound(m: MedMode): SoundPreset = SoundPreset.of(p.getString("snd_${m.id}", null)) ?: m.sound
    fun setSound(m: MedMode, s: SoundPreset) { p.edit().putString("snd_${m.id}", s.id).apply() }

    /** v1.0.1: the last session the user started (the background job prepares the next one like it). */
    data class LastRequest(val mode: MedMode, val minutes: Int, val sound: SoundPreset)
    var lastRequest: LastRequest?
        get() = MedMode.of(p.getString("last_mode", null))?.let { m -> LastRequest(m, p.getInt("last_min", m.defaultMin), SoundPreset.of(p.getString("last_sound", null)) ?: m.sound) }
        set(v) { p.edit().apply { if (v == null) { remove("last_mode"); remove("last_min"); remove("last_sound") } else { putString("last_mode", v.mode.id); putInt("last_min", v.minutes); putString("last_sound", v.sound.id) } }.apply() }

    /** v1.0.1: learned real / estimated speaking-time ratio per voice id (sizes the slots of lines not voiced yet). */
    fun paceRatio(voiceId: String): Double = p.getFloat("pace_" + voiceId.hashCode(), com.deb.pulse.med.SlotSizing.DEFAULT_RATIO.toFloat()).toDouble()
    fun setPaceRatio(voiceId: String, r: Double) { p.edit().putFloat("pace_" + voiceId.hashCode(), r.coerceIn(0.6, 2.2).toFloat()).apply() }

    /** The do-not-disturb suggestion is shown until dismissed. */
    var dndHintDismissed: Boolean get() = p.getBoolean("dnd_hint_off", false); set(v) { p.edit().putBoolean("dnd_hint_off", v).apply() }

    /** End-of-session check-in per session id ("calmer" / "same" / "restless"). Local only. */
    fun checkIn(id: String): String? = runCatching { JSONObject(p.getString("checkins", "{}")!!).optString(id).ifBlank { null } }.getOrNull()
    fun setCheckIn(id: String, v: String?) {
        val o = runCatching { JSONObject(p.getString("checkins", "{}")!!) }.getOrDefault(JSONObject())
        if (v == null) o.remove(id) else o.put(id, v)
        // keep the last 200
        val keys = o.keys().asSequence().toList()
        if (keys.size > 200) keys.take(keys.size - 200).forEach { o.remove(it) }
        p.edit().putString("checkins", o.toString()).apply()
    }
    fun checkIns(): Map<String, String> = runCatching {
        val o = JSONObject(p.getString("checkins", "{}")!!); o.keys().asSequence().associateWith { o.optString(it) }
    }.getOrDefault(emptyMap())

    companion object {
        /** Deb's decision 2026-10-28: Google AI Studio (Gemini TTS) is the default, preselected voice provider. */
        val DEFAULT_PROVIDER = TtsProvider.GEMINI
    }

    /** Removes everything (delete-all from data controls). */
    fun clear() { p.edit().clear().apply() }
}
