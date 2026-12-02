package com.deb.pulse.alerts

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * v1.3 alerts storage: SharedPreferences "pulse_alerts" holding two JSON blobs ([AlertCodec]): the settings and the
 * guardrail state (what fired when, rule weights, missed-session replies). Process-wide singleton so the worker, the
 * alarm / action receiver and the Settings screen share one copy. Local to the phone (not in cloud sync or Drive
 * backup); Data controls › Delete all clears it.
 */
class AlertStore private constructor(ctx: Context) {
    companion object {
        private const val FILE = "pulse_alerts"
        private const val K_SETTINGS = "settings"
        private const val K_STATE = "state"
        private const val K_ASKED = "notif_asked"
        private const val K_LAST_RUN = "last_run"
        private const val K_THROUGH_PULSE = "through_pulse"
        @Volatile private var inst: AlertStore? = null
        fun get(ctx: Context): AlertStore = inst ?: synchronized(this) { inst ?: AlertStore(ctx.applicationContext).also { inst = it } }
    }

    private val sp = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(AlertCodec.settings(sp.getString(K_SETTINGS, null)))
    private val _state = MutableStateFlow(AlertCodec.state(sp.getString(K_STATE, null)))
    val settings: StateFlow<AlertSettings> = _settings.asStateFlow()
    val state: StateFlow<AlertState> = _state.asStateFlow()

    @Synchronized fun updateSettings(f: (AlertSettings) -> AlertSettings): AlertSettings {
        val n = f(_settings.value)
        _settings.value = n
        sp.edit().putString(K_SETTINGS, AlertCodec.encode(n)).apply()
        return n
    }

    @Synchronized fun updateState(f: (AlertState) -> AlertState): AlertState {
        val n = f(_state.value)
        _state.value = n
        sp.edit().putString(K_STATE, AlertCodec.encode(n)).apply()
        return n
    }

    /** The notification permission was asked once (a second denial means "open system settings" instead). */
    var notifAsked: Boolean
        get() = sp.getBoolean(K_ASKED, false)
        set(v) { sp.edit().putBoolean(K_ASKED, v).apply() }

    /** One line about the last evaluation (Settings › Alerts footer, for debugging). */
    var lastRun: String?
        get() = sp.getString(K_LAST_RUN, null)
        set(v) { sp.edit().putString(K_LAST_RUN, v).apply() }

    /** 1.3.7-dev: Play alert sounds through Pulse. Unset = [SoundRoute.defaultOn] (on for Xiaomi / Redmi / POCO). */
    fun throughPulse(xiaomi: Boolean): Boolean = if (sp.contains(K_THROUGH_PULSE)) sp.getBoolean(K_THROUGH_PULSE, false) else SoundRoute.defaultOn(xiaomi)
    val throughPulseSet: Boolean get() = sp.contains(K_THROUGH_PULSE)
    fun setThroughPulse(on: Boolean) { sp.edit().putBoolean(K_THROUGH_PULSE, on).apply() }

    @Synchronized fun clear() {
        sp.edit().clear().apply()
        _settings.value = AlertSettings()
        _state.value = AlertState()
    }
}
