package com.deb.pulse.ui.log

import android.content.Context
import com.deb.pulse.log.MealPlan
import com.deb.pulse.log.PlanHistory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate

/**
 * v1.3.2: the saved meal plan (history of plans, each from its day on) in private SharedPreferences, published as a
 * StateFlow so Meals and Ask Pulse (the coach can set it) see a change at once. Local only, like every log preference.
 */
object MealPlanStore {
    private const val FILE = "pulse_meal_plan"
    private const val KEY = "history_v1"
    private val _history = MutableStateFlow(PlanHistory())
    val history: StateFlow<PlanHistory> = _history.asStateFlow()
    @Volatile private var loaded = false

    fun load(ctx: Context): PlanHistory {
        if (!loaded) synchronized(this) {
            if (!loaded) { _history.value = PlanHistory.decode(prefs(ctx).getString(KEY, null)); loaded = true }
        }
        return _history.value
    }

    fun save(ctx: Context, plan: MealPlan, from: LocalDate = LocalDate.now()) {
        val h = load(ctx).with(from, plan)
        prefs(ctx).edit().putString(KEY, h.encode()).apply()
        _history.value = h
    }

    /** v1.0.1 Drive restore: replace the whole history (already merged by BackupMerge.mealPlan). */
    fun replace(ctx: Context, h: PlanHistory) {
        load(ctx)
        prefs(ctx).edit().putString(KEY, h.encode()).apply()
        _history.value = h
    }

    fun clear(ctx: Context) {
        prefs(ctx).edit().remove(KEY).apply()
        _history.value = PlanHistory(); loaded = true
    }

    /** Renders/tests: publish a history without touching storage. */
    fun setForPreview(h: PlanHistory) { _history.value = h; loaded = true }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
