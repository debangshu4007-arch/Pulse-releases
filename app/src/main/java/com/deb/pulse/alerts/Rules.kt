package com.deb.pulse.alerts

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

/** A finished PR or streak milestone the Wins rule may announce once ([key] = once-key). */
data class Win(val key: String, val title: String, val body: String)

/** Everything the rules read at one moment. Built from the stores by AlertRunner (Android) or by tests. */
data class AlertInputs(
    val now: ZonedDateTime,
    val routine: Routine = Routine(),
    /** Workouts / activities that started today (local), any source. */
    val sessionsToday: Int = 0,
    val workoutActive: Boolean = false,
    /** Today's recovery score (only when its status is OK, i.e. not calibrating / missing). */
    val recoveryToday: Int? = null,
    /** Tonight's advised bedtime as clock minutes (RuleCoach.bedtimeAdvice), null = use the usual bedtime. */
    val targetBedMin: Int? = null,
    val lastSyncAt: Long? = null,
    /** Pulse has ever had real data (no stale-data alerts on a fresh install). */
    val hasHistory: Boolean = true,
    /** An injury was tagged in the last 7 days. */
    val freshInjury: Boolean = false,
    val wins: List<Win> = emptyList(),
    val replies: List<ReplyEntry> = emptyList(),
    val demo: Boolean = false,
    /** Smart Alerts: meals already logged today (by slot). */
    val mealsLoggedToday: Set<MealSlot> = emptySet(),
    /** "Later" taps: once-key → epoch ms when the reminder may come back once (AlertState.snoozes). */
    val snoozes: Map<String, Long> = emptyMap(),
    /** Smart Alerts phase B/E: learned timing offsets and manual pins / toggles. */
    val mealOffsetMin: Int = MealLog.GRACE_MIN,
    val windDownLeadMin: Int = WindDown.LEAD_MIN,
    val disabledMeals: Set<MealSlot> = emptySet(),
    val pinnedMeals: Map<MealSlot, Int> = emptyMap(),
    val pinnedBedMin: Int? = null,
) {
    val today: LocalDate get() = now.toLocalDate()
    /** The day whose evening it is (00:30 on Sunday still belongs to Saturday evening). */
    val eveningDay: LocalDate get() = now.minusHours(12).toLocalDate()
    val nowMin: Int get() = now.hour * 60 + now.minute
    val nowNb: Int get() = RoutineModel.nb(nowMin)
}

/** One alert a rule wants to show. [key] is the once-key; [replies] adds the missed-session quick replies. */
data class Candidate(
    val ruleId: String,
    val category: AlertCategory,
    val priority: Int,
    val title: String,
    val body: String,
    val key: String,
    /** May fire inside quiet hours (only the late-night sleep nudge, whose whole point is the late hour). */
    val quietExempt: Boolean = false,
    val replies: Boolean = false,
    /** Smart Alerts: the meal this reminder is about (adds "Skipped it" / "Later" and opens the meal camera). */
    val meal: MealSlot? = null,
    /** Smart Alerts phase B: offset/lead minute used for this ping (recorded in PingOutcome). */
    val offsetMin: Int = 0,
)

/** A rule = trigger + conditions ([evaluate]) + cooldown + priority. */
abstract class AlertRule(val id: String, val label: String, val category: AlertCategory, val priority: Int, val cooldownMin: Long) {
    /** [seen] = once-keys already shown (so a rule with several events can pick the next unseen one). */
    abstract fun evaluate(i: AlertInputs, seen: Set<String>): Candidate?
    protected fun cand(title: String, body: String, key: String, quietExempt: Boolean = false, replies: Boolean = false) =
        Candidate(id, category, priority, title, body, key, quietExempt, replies)
}

object AlertCopy {
    fun hm(min: Double): String { val m = min.roundToInt(); return if (m % 60 == 0) "${m / 60} h" else "${m / 60} h ${m % 60} min" }
    fun dayName(d: DayOfWeek): String = d.getDisplayName(TextStyle.FULL, Locale.UK) + "s"
    fun clock(min: Int): String = RoutineModel.clock(min)
    fun grams(v: Double): String = "${v.roundToInt()} g"
    fun kcal(v: Double): String = "%,d kcal".format(Locale.UK, (v / 10).roundToInt() * 10)
}

const val LOW_RECOVERY = 34
const val SHORT_SLEEP_MIN = 360.0
const val HIGH_DEBT_MIN = 120.0

/** 1. Missed session: usual slot +90 min passed with no workout, and it isn't a rest day, illness or a fresh injury. */
object MissedSession : AlertRule("missed_session", "Missed session", AlertCategory.NUDGES, 70, 20 * 60) {
    const val AFTER_MIN = 90
    const val UNTIL_MIN = 6 * 60
    override fun evaluate(i: AlertInputs, seen: Set<String>): Candidate? {
        val slot = i.routine.slots[i.today.dayOfWeek] ?: return null
        val since = i.nowMin - slot.startMin
        if (since < AFTER_MIN || since > UNTIL_MIN) return null
        if (i.sessionsToday > 0 || i.workoutActive || i.freshInjury) return null
        if (i.replies.any { it.date == i.today }) return null
        if (i.replies.any { it.reason == AlertReason.SICK && !it.date.isBefore(i.today.minusDays(2)) }) return null
        return cand("No session today?",
            "You usually train around ${AlertCopy.clock(slot.startMin)} on ${AlertCopy.dayName(slot.day)}. No pressure. What got in the way?",
            "missed:${i.today}", replies = true)
    }
}

/** 2. Up late after short sleep: last night < 6 h or debt high, and it's past the usual bedtime +60 min. Once a night. */
object UpLate : AlertRule("up_late", "Up late after short sleep", AlertCategory.WIND_DOWN, 90, 20 * 60) {
    const val AFTER_MIN = 60
    const val UNTIL_MIN = 4 * 60
    fun short(r: Routine): Boolean = (r.lastNightAsleepMin?.let { it < SHORT_SLEEP_MIN } ?: false) || (r.debtMin ?: 0.0) >= HIGH_DEBT_MIN
    override fun evaluate(i: AlertInputs, seen: Set<String>): Candidate? {
        val sleep = i.routine.sleepFor(i.eveningDay) ?: return null
        if (!short(i.routine)) return null
        val since = i.nowNb - sleep.bedNb
        if (since < AFTER_MIN || since > UNTIL_MIN) return null
        val last = i.routine.lastNightAsleepMin
        val why = if (last != null && last < SHORT_SLEEP_MIN) "Last night was on the short side (${AlertCopy.hm(last)})."
            else "You're carrying some sleep debt (${AlertCopy.hm(i.routine.debtMin ?: 0.0)})."
        return cand("Time to rest?", "$why If you're still up, heading to bed soon will help tomorrow feel easier.", "late:${i.eveningDay}", quietExempt = true)
    }
}

/** 3. Wind-down: target bedtime −45 min; −75 min when recovery is low or a session is planned tomorrow. */
object WindDown : AlertRule("wind_down", "Wind-down", AlertCategory.WIND_DOWN, 80, 20 * 60) {
    const val LEAD_MIN = 45
    const val EARLY_LEAD_MIN = 75
    const val WINDOW_MIN = 40
    fun target(i: AlertInputs, day: LocalDate = i.eveningDay): Int? = i.pinnedBedMin ?: i.targetBedMin ?: i.routine.sleepFor(day)?.bedMin
    fun lowRecovery(i: AlertInputs) = i.recoveryToday?.let { it < LOW_RECOVERY } ?: false
    fun tomorrowSlot(i: AlertInputs, day: LocalDate = i.eveningDay): WorkoutSlot? = i.routine.slots[day.plusDays(1).dayOfWeek]
    fun lead(i: AlertInputs, day: LocalDate = i.eveningDay): Int =
        if (lowRecovery(i) || tomorrowSlot(i, day) != null) maxOf(i.windDownLeadMin, EARLY_LEAD_MIN) else i.windDownLeadMin
    /** Noon-based minute the alert is due on the evening of [day] (tonight by default). */
    fun dueNb(i: AlertInputs, day: LocalDate = i.eveningDay): Int? = target(i, day)?.let { RoutineModel.nb(it) - lead(i, day) }

    override fun evaluate(i: AlertInputs, seen: Set<String>): Candidate? {
        val bed = target(i) ?: return null
        val due = dueNb(i) ?: return null
        if (i.nowNb < due || i.nowNb > due + WINDOW_MIN) return null
        val slot = tomorrowSlot(i)
        val why = when {
            lowRecovery(i) -> "Recovery was low today, so an earlier night will help. "
            slot != null -> "You usually train tomorrow around ${AlertCopy.clock(slot.startMin)}, so an earlier night sets you up. "
            else -> ""
        }
        return cand("Time to wind down", "${why}Aim for lights out around ${AlertCopy.clock(bed)}. A good moment to dim the lights and put the screen away.",
            "wind:${i.eveningDay}").copy(offsetMin = lead(i))
    }
}

/**
 * 4. Fuel gap: protein or kcal is under 60 % of the goal (regular meal loggers only). Smart Alerts: due 60 min before
 * the learned dinner window (between 17:00 and 21:00) so there's time to act; 19:00 when no dinner habit is known.
 */
object FuelGap : AlertRule("fuel_gap", "Fuel gap", AlertCategory.NUDGES, 50, 20 * 60) {
    const val FROM_MIN = 19 * 60
    const val UNTIL_MIN = 21 * 60 + 30
    const val LEAD_MIN = 60
    const val EARLIEST_MIN = 17 * 60
    const val LATEST_MIN = 21 * 60
    const val OPEN_MIN = UNTIL_MIN - FROM_MIN
    const val SHARE = 0.6
    const val MIN_LOG_DAYS = 3
    /** Clock minute the fuel check opens today. */
    fun fromMin(i: AlertInputs): Int = i.routine.meals[MealSlot.DINNER]?.remindable(i.today)
        ?.let { (it.startMin - LEAD_MIN).coerceIn(EARLIEST_MIN, LATEST_MIN) } ?: FROM_MIN
    override fun evaluate(i: AlertInputs, seen: Set<String>): Candidate? {
        val from = fromMin(i)
        if (i.nowMin < from || i.nowMin >= from + OPEN_MIN) return null
        val f = i.routine.fuel ?: return null
        if (f.mealDays7 < MIN_LOG_DAYS || f.mealsToday < 1) return null
        val p = f.proteinShare; val k = f.kcalShare
        val body = when {
            p != null && p < SHARE -> "You're at ${AlertCopy.grams(f.proteinG)} of about ${AlertCopy.grams(f.proteinTargetG!!)} protein today. A protein-rich dinner would close most of the gap."
            k != null && k < SHARE -> "You're at ${AlertCopy.kcal(f.kcal)} of about ${AlertCopy.kcal(f.kcalTarget!!)} today. A proper dinner will help you recover and train well tomorrow."
            else -> return null
        }
        return cand("Room for a good dinner", body, "fuel:${i.today}")
    }
}

/** 5. Morning readiness: recovery is low → suggest a lighter session (before the usual slot). */
object Readiness : AlertRule("readiness", "Morning readiness", AlertCategory.READINESS, 60, 20 * 60) {
    const val LATEST_MIN = 11 * 60 + 30
    override fun evaluate(i: AlertInputs, seen: Set<String>): Candidate? {
        val rec = i.recoveryToday ?: return null
        if (rec >= LOW_RECOVERY || i.sessionsToday > 0 || i.workoutActive) return null
        val wake = i.routine.sleepFor(i.today.minusDays(1))?.wakeMin ?: (7 * 60)
        if (i.nowMin < maxOf(wake + 30, 6 * 60) || i.nowMin >= LATEST_MIN) return null
        val slot = i.routine.slots[i.today.dayOfWeek]
        if (slot != null && i.nowMin >= slot.startMin) return null
        val body = if (slot != null) "Recovery is low today ($rec). A lighter session, some mobility or an easy walk may suit you better than your usual ${AlertCopy.clock(slot.startMin)} workout."
            else "Recovery is low today ($rec). An easy day with a walk and an early night helps you bounce back."
        return cand("Take it easier today", body, "ready:${i.today}")
    }
}

/** 6. Stale data: no sync for more than 12 h (once per stale stretch). */
object StaleData : AlertRule("stale_data", "Stale data", AlertCategory.DATA, 30, 24 * 60) {
    const val AFTER_H = 12L
    override fun evaluate(i: AlertInputs, seen: Set<String>): Candidate? {
        if (i.demo || !i.hasHistory) return null
        val last = i.lastSyncAt ?: return null
        val h = (i.now.toInstant().toEpochMilli() - last) / 3_600_000
        if (h < AFTER_H) return null
        return cand("No new data for a while", "Pulse last synced $h hours ago. Open Pulse to catch up; if it stays empty, open your tracker's app for a moment.",
            "stale:$last")
    }
}

/** 7. Wins: a PR or a streak milestone, each once. */
object Wins : AlertRule("wins", "Wins", AlertCategory.WINS, 40, 2 * 60) {
    override fun evaluate(i: AlertInputs, seen: Set<String>): Candidate? {
        val w = i.wins.firstOrNull { it.key !in seen } ?: return null
        return cand(w.title, w.body, w.key)
    }

    /** "Bench press: heaviest weight" lines from a finished workout's PRs ([hits] = exercise name to PR label). */
    fun pr(workoutId: String, hits: List<Pair<String, String>>): Win? {
        if (hits.isEmpty()) return null
        val byEx = hits.groupBy({ it.first }, { it.second.lowercase() })
        val first = byEx.entries.first()
        val title = if (hits.size == 1) "New personal record" else "${hits.size} new personal records"
        val more = if (byEx.size > 1) " and ${byEx.size - 1} more exercise${if (byEx.size > 2) "s" else ""}" else ""
        return Win("pr:$workoutId", title, "${first.key}: ${first.value.distinct().joinToString(", ")}$more. That work is paying off.")
    }
}

/**
 * Weekly streak: consecutive Monday-weeks with at least [PER_WEEK] sessions, the current week included once it has
 * them. A milestone win fires on the day the current week reaches [PER_WEEK] and the streak is one of [MILESTONES].
 */
object Streaks {
    const val PER_WEEK = 2
    val MILESTONES = listOf(4, 8, 12, 26, 52)

    private fun weekOf(d: LocalDate) = d.minusDays((d.dayOfWeek.value - 1).toLong())

    fun weeks(dates: List<LocalDate>, today: LocalDate): Int {
        val perWeek = dates.filter { !it.isAfter(today) }.groupingBy { weekOf(it) }.eachCount()
        var w = weekOf(today)
        if ((perWeek[w] ?: 0) < PER_WEEK) w = w.minusWeeks(1)
        var n = 0
        while ((perWeek[w] ?: 0) >= PER_WEEK) { n++; w = w.minusWeeks(1) }
        return n
    }

    /** [dates] = one entry per session (a day with two sessions appears twice). */
    fun win(dates: List<LocalDate>, today: LocalDate): Win? {
        val wk = weekOf(today)
        val thisWeek = dates.filter { !it.isBefore(wk) && !it.isAfter(today) }
        val before = thisWeek.count { it.isBefore(today) }
        if (before >= PER_WEEK || thisWeek.size < PER_WEEK) return null
        val n = weeks(dates, today)
        if (n !in MILESTONES) return null
        return Win("streak:$n:$wk", "$n-week streak", "That's $n weeks in a row with $PER_WEEK or more sessions. Consistency like this is what builds results.")
    }
}

/**
 * 8. Smart Alerts: meal reminder. [GRACE_MIN] after the learned window for a meal ends with nothing logged for it,
 * once per meal per day, only for meals logged on at least 40 % of that kind of day (HabitModel.MIN_CONFIDENCE).
 * "Later" brings it back once, [SNOOZE_MIN] later (key + ":later"). Meal reminders have their own budget (one per
 * meal) instead of the shared daily cap.
 */
object MealLog : AlertRule("meal_log", "Meal reminder", AlertCategory.NUDGES, 55, 0) {
    const val GRACE_MIN = 20
    /** How long after it's due the reminder may still go out (e.g. a phone that slept through the alarm). */
    const val OPEN_MIN = 120
    const val SNOOZE_MIN = 30L
    const val LATER = ":later"

    fun key(slot: MealSlot, day: LocalDate) = "meal:${slot.id}:$day"
    /** Clock minute the reminder for [slot] is due on [day], null when that meal isn't a habit that day. */
    fun dueMin(
        r: Routine,
        slot: MealSlot,
        day: LocalDate,
        offsetMin: Int = GRACE_MIN,
        disabled: Set<MealSlot> = emptySet(),
        pinned: Map<MealSlot, Int> = emptyMap(),
    ): Int? {
        if (slot in disabled) return null
        pinned[slot]?.let { return it.coerceIn(0, 23 * 60 + 30) }
        return r.meals[slot]?.remindable(day)?.let { (it.endMin + offsetMin).coerceAtMost(23 * 60 + 30) }
    }

    override fun evaluate(i: AlertInputs, seen: Set<String>): Candidate? {
        val nowMs = i.now.toInstant().toEpochMilli()
        for (slot in MealSlot.entries) {
            if (slot in i.mealsLoggedToday || slot in i.disabledMeals) continue
            val pinnedTime = i.pinnedMeals[slot]
            val win = if (pinnedTime == null) i.routine.meals[slot]?.remindable(i.today) ?: continue else null
            val due = dueMin(i.routine, slot, i.today, i.mealOffsetMin, i.disabledMeals, i.pinnedMeals) ?: continue
            val k = key(slot, i.today)
            val c = if (k !in seen) {
                if (i.nowMin < due || i.nowMin > due + OPEN_MIN) continue
                k
            } else {
                val back = i.snoozes[k] ?: continue
                if (nowMs < back || "$k$LATER" in seen || nowMs - back > OPEN_MIN * 60_000L) continue
                "$k$LATER"
            }
            val name = slot.label.lowercase()
            val usual = when {
                pinnedTime != null -> "Pinned reminder for ${AlertCopy.clock(due)}."
                win!!.relearning -> "Your $name time just moved to around ${AlertCopy.clock(win.centerMin)}."
                else -> "You usually log $name by ${AlertCopy.clock(win.endMin)}."
            }
            return Candidate(
                id, category, priority,
                "Log your $name?",
                "$usual Snap a photo and Pulse will estimate it.",
                c,
                meal = slot,
                offsetMin = if (pinnedTime != null) 0 else i.mealOffsetMin,
            )
        }
        return null
    }
}

val PHASE1_RULES: List<AlertRule> = listOf(UpLate, WindDown, MissedSession, Readiness, FuelGap, Wins, StaleData, MealLog)
