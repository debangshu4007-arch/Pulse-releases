package com.deb.pulse.alerts

import java.time.LocalDate

/**
 * v1.3 Pulse Alerts, phase 1 (roadmap/alerts/PLAN.md, roadmap/v1.3/alerts.md). Pure model: no Android types here, so
 * the routine model, the rules and the guardrails are unit-tested on the JVM.
 */

/** One notification channel per category; each has its own toggle in Settings › Alerts. */
enum class AlertCategory(val id: String, val label: String, val help: String) {
    NUDGES("nudges", "Nudges", "A missed session, a meal to log or a fuel gap"),
    WIND_DOWN("wind_down", "Wind-down", "Bedtime reminders and late nights"),
    READINESS("readiness", "Readiness", "Mornings when recovery is low"),
    WINS("wins", "Wins", "Personal records and streaks"),
    DATA("data", "Data", "When new data stops arriving");

    companion object { fun of(id: String?): AlertCategory? = entries.firstOrNull { it.id == id } }
}

/** The quick replies on a missed-session alert. Stored per day and fed to the coach. */
enum class AlertReason(val id: String, val label: String) {
    BUSY("busy", "Busy"), TIRED("tired", "Tired"), SORE("sore", "Sore"), SICK("sick", "Sick"), REST_DAY("rest_day", "Rest day"), OTHER("other", "Other");

    companion object {
        fun of(id: String?): AlertReason? = entries.firstOrNull { it.id == id }
        /** Maps a chip label or typed text to a reason ("rest", "Rest day" → REST_DAY; anything else → OTHER). */
        fun parse(text: String?): AlertReason {
            val t = text?.trim()?.lowercase().orEmpty()
            return when {
                t.isEmpty() -> OTHER
                "rest" in t || "day off" in t -> REST_DAY
                "sick" in t || "ill" == t || "unwell" in t || "fever" in t || "cold" == t -> SICK
                "sore" in t || "pain" in t || "hurt" in t || "injur" in t -> SORE
                "tired" in t || "exhaust" in t || "sleepy" in t || "fatigu" in t -> TIRED
                "busy" in t || "work" in t || "no time" in t || "travel" in t -> BUSY
                else -> OTHER
            }
        }
    }
}

/** Protein / kcal target style for the fuel-gap rule. */
enum class FuelGoal(val id: String, val label: String, val proteinPerKg: Double, val kcalFactor: Double) {
    MAINTAIN("maintain", "Maintain", 1.6, 1.0), BUILD("build", "Build", 1.8, 1.10), CUT("cut", "Cut", 2.0, 0.85);

    companion object { fun of(id: String?): FuelGoal = entries.firstOrNull { it.id == id } ?: MAINTAIN }
}

data class AlertSettings(
    /** Master toggle. */
    val enabled: Boolean = true,
    val off: Set<AlertCategory> = emptySet(),
    /** true = quiet hours follow the learned sleep window (usual bedtime → usual wake). */
    val quietAuto: Boolean = true,
    /** Clock minutes (0..1439), used when [quietAuto] is false. */
    val quietStartMin: Int = 23 * 60,
    val quietEndMin: Int = 7 * 60,
    val dailyCap: Int = DEFAULT_CAP,
    val fuelGoal: FuelGoal = FuelGoal.MAINTAIN,
    /** Smart Alerts phase E: meals switched off manually, manual meal reminder times (clock min), manual bedtime (clock min). */
    val disabledMeals: Set<MealSlot> = emptySet(),
    val pinnedMeals: Map<MealSlot, Int> = emptyMap(),
    val pinnedBedMin: Int? = null,
) {
    fun on(c: AlertCategory) = enabled && c !in off

    companion object {
        const val DEFAULT_CAP = 3
        const val MIN_CAP = 1
        const val MAX_CAP = 6
    }
}

/** One alert that was shown. [key] is the once-key (e.g. "missed:2026-10-31") so a rule never repeats the same event. */
data class Fired(val ruleId: String, val key: String, val at: Long)

/** A quick reply to a missed-session alert (or one typed in its reply box). */
data class ReplyEntry(val date: LocalDate, val reason: AlertReason, val text: String? = null, val at: Long = 0)

/** Smart Alerts phase B: what happened after a notification was shown. */
enum class Outcome(val id: String) {
    PENDING("pending"),
    ACTED("acted"),
    SNOOZED("snoozed"),
    DISMISSED("dismissed"),
    IGNORED("ignored"),
    NOT_USEFUL("not_useful");

    companion object { fun of(id: String?): Outcome = entries.firstOrNull { it.id == id } ?: PENDING }
}

/** One posted alert and its resolved outcome (kept 60 days). */
data class PingOutcome(
    val ruleId: String,
    val key: String,
    val at: Long,
    val offsetMin: Int = 0,
    val outcome: Outcome = Outcome.PENDING,
    val resolvedAt: Long? = null,
)

/** Everything the guardrails remember between runs. */
data class AlertState(
    val fired: List<Fired> = emptyList(),
    /** Rule weight 0.1..1 (1 = default). "Not useful" lowers it; a reply nudges it back up. */
    val weights: Map<String, Double> = emptyMap(),
    val replies: List<ReplyEntry> = emptyList(),
    /** Smart Alerts: "Later" on a meal reminder, once-key → epoch ms when it may come back (kept 1 day). */
    val snoozes: Map<String, Long> = emptyMap(),
    /** Smart Alerts phase B: outcome history for timing learning and back-off (kept 60 days). */
    val outcomes: List<PingOutcome> = emptyList(),
) {
    fun weight(ruleId: String): Double = weights[ruleId] ?: 1.0
    fun muted(ruleId: String): Boolean = weight(ruleId) < Weights.MUTE_BELOW
    fun paused(ruleId: String): Boolean = Feedback.isPaused(this, ruleId)
}

object Weights {
    /** Below this a rule stops firing (three "Not useful" taps: 1 → 0.6 → 0.36 → 0.22). */
    const val MUTE_BELOW = 0.3
    const val NOT_USEFUL_FACTOR = 0.6
    const val FLOOR = 0.1
    const val REPLY_BONUS = 0.1

    fun notUseful(s: AlertState, ruleId: String): AlertState =
        s.copy(weights = s.weights + (ruleId to (s.weight(ruleId) * NOT_USEFUL_FACTOR).coerceAtLeast(FLOOR)))

    fun useful(s: AlertState, ruleId: String): AlertState =
        s.copy(weights = s.weights + (ruleId to (s.weight(ruleId) + REPLY_BONUS).coerceAtMost(1.0)))

    fun reset(s: AlertState, ruleId: String): AlertState = s.copy(weights = s.weights - ruleId)
}
