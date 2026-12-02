package com.deb.pulse.ui.dash

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * v1.1 quick-log action tiles (BACKLOG "quick-log"): a tile type in the same Today grid, added / reordered / resized
 * in Customize Today like any card. One tap either logs straight away (water: +250 ml, with an Undo snackbar) or opens
 * the existing sheet / flow (meal photo, weight, check-in, a meditation picked for now). Pure parts are JVM-tested.
 */
enum class QuickAction(val id: CardId, val title: String, val blurb: String, val a11y: String) {
    WATER("act_water", "+250 ml", "Action · one tap logs a glass of water, with Undo", "Log 250 millilitres of water"),
    MEAL("act_meal", "Meal photo", "Action · opens the camera for a meal estimate", "Log a meal from a photo"),
    WEIGHT("act_weight", "Weight", "Action · opens the weight log", "Log your weight"),
    CHECKIN("act_checkin", "Check-in", "Action · energy, stress and soreness in a few taps", "Check in"),
    MEDITATE("act_meditate", "Meditate", "Action · starts a session picked for right now", "Start a meditation"),
    /** v1.3: opens the Routines page (pick a routine, or start an empty workout). */
    WORKOUT("act_workout", "Start workout", "Action · pick a routine or start an empty workout", "Start a workout"),
    ;

    companion object {
        fun of(id: CardId): QuickAction? = entries.firstOrNull { it.id == id }
        fun isAction(id: CardId) = of(id) != null
    }
}

object QuickActions {
    const val WATER_ML = 250.0

    /** Route the tile opens (MainActivity / TodayDash.onRoute); null = a one-tap log handled by [QuickLogger]. */
    fun route(a: QuickAction, logs: TodayLogs): String? = when (a) {
        QuickAction.WATER -> null
        QuickAction.MEAL -> com.deb.pulse.ui.log.LogRoutes.MEAL_PHOTO
        QuickAction.WEIGHT -> DashRoutes.quickLog("WEIGHT")
        QuickAction.CHECKIN -> DashRoutes.quickLog("CHECKIN")
        QuickAction.MEDITATE -> DashRoutes.startMeditation(logs.medSuggest.id)
        // the Routines page lists routines + "Start empty workout" (and Resume when one is running)
        QuickAction.WORKOUT -> com.deb.pulse.ui.train.ActivityRoutes.ROUTINES
    }

    /** The small line under the tile title (today's context, so the tile is more than a button). */
    fun subtitle(a: QuickAction, logs: TodayLogs): String = when (a) {
        QuickAction.WATER -> if (logs.water.ml <= 0) "Water · none yet" else "${com.deb.pulse.ui.dash.cards.litres(logs.water.ml)} ${if (logs.water.ml < 1000) "ml" else "L"} today"
        QuickAction.MEAL -> if (logs.meals.entries.isEmpty()) "Snap it for an estimate" else "${logs.meals.entries.size} logged today"
        QuickAction.WEIGHT -> logs.weight?.let { "Last %.1f kg".format(it.kg) } ?: "Log a reading"
        QuickAction.CHECKIN -> if (logs.checkin != null) "Done today" else "How are you today?"
        QuickAction.MEDITATE -> "${logs.medSuggest.label} · ${logs.medSuggest.defaultMin} min"
        QuickAction.WORKOUT -> "Routine or empty"
    }
}

/** One shown snackbar. [token] identifies what Undo removes (the saved record id). */
data class QuickSnack(val text: String, val token: String?, val shownAt: Long) {
    companion object { const val SHOW_MS = 5_000L }
    fun expired(now: Long) = now - shownAt >= SHOW_MS
}

/**
 * Runs one-tap logs and owns the Undo snackbar. [save] stores the entry and returns its id (null on failure, with
 * [onError] text); [remove] deletes it again. The app wires both to LogViewModel; renders pass fakes.
 */
class QuickLogger(
    private val scope: CoroutineScope,
    private val save: suspend (QuickAction) -> Result<String>,
    private val remove: suspend (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val showMs: Long = QuickSnack.SHOW_MS,
) {
    var snack by mutableStateOf<QuickSnack?>(null)
        private set
    private var job: Job? = null

    fun run(a: QuickAction) {
        scope.launch {
            val r = save(a)
            show(r.fold({ QuickSnack(loggedText(a), it, clock()) }, { QuickSnack("Couldn't log: ${it.message ?: "try again"}", null, clock()) }))
        }
    }

    fun undo() {
        val s = snack ?: return
        job?.cancel(); snack = null
        val t = s.token ?: return
        scope.launch { runCatching { remove(t) } }
    }

    fun dismiss() { job?.cancel(); snack = null }

    /** Renders: show a snackbar without saving. */
    fun preview(s: QuickSnack) { snack = s }

    private fun show(s: QuickSnack) {
        job?.cancel()
        snack = s
        job = scope.launch { delay(showMs); if (snack == s) snack = null }
    }

    companion object {
        fun loggedText(a: QuickAction) = when (a) {
            QuickAction.WATER -> "+${QuickActions.WATER_ML.toInt()} ml water logged"
            else -> "Logged"
        }
    }
}
