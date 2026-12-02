package com.deb.pulse.alerts

import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

/** What one evaluation decided: the alert to show (at most one per run) and why every other candidate was held back. */
data class Decision(val fire: Candidate?, val skipped: Map<String, String> = emptyMap(), val candidates: List<Candidate> = emptyList())

/**
 * The rule engine + guardrails (PLAN.md › Engine). Order of the guardrails for each candidate:
 * master toggle → category toggle → already shown (once-key) → rule cooldown → muted by "Not useful" → quiet hours
 * (unless the rule is quiet-exempt) → daily cap. The survivors are ranked by priority × weight; one fires per run,
 * so two rules due together never arrive as a burst (the next one waits for the next run, 15 min later).
 */
object AlertEngine {
    const val HISTORY_DAYS = 14L
    const val DEFAULT_QUIET_START = 23 * 60
    const val DEFAULT_QUIET_END = 7 * 60

    /**
     * Quiet hours as (start, end) clock minutes: the sleep window when [AlertSettings.quietAuto], else the user's own.
     * With [eveningDay] the window for that night (weekday / weekend) is used; without it the combined one.
     */
    fun quietHours(s: AlertSettings, r: Routine, eveningDay: LocalDate? = null): Pair<Int, Int> {
        val sleep = if (eveningDay != null) r.sleepFor(eveningDay) else r.sleep
        return when {
            !s.quietAuto -> s.quietStartMin to s.quietEndMin
            sleep != null -> floor15(sleep.bedMin) to ceil15(sleep.wakeMin) // never starts after bedtime or ends before wake
            else -> DEFAULT_QUIET_START to DEFAULT_QUIET_END
        }
    }

    fun floor15(m: Int): Int = (m / 15) * 15
    fun ceil15(m: Int): Int = (((m + 14) / 15) * 15) % 1440

    fun inQuiet(min: Int, start: Int, end: Int): Boolean = when {
        start == end -> false
        start < end -> min in start until end
        else -> min >= start || min < end
    }

    /** Alerts shown on [day] that count toward the shared daily cap (meal reminders have their own budget). */
    fun firedOn(state: AlertState, day: LocalDate, now: ZonedDateTime): Int =
        state.fired.count { it.ruleId != MealLog.id && Instant.ofEpochMilli(it.at).atZone(now.zone).toLocalDate() == day }

    fun decide(i: AlertInputs, s: AlertSettings, state: AlertState, rules: List<AlertRule> = PHASE1_RULES): Decision {
        if (!s.enabled) return Decision(null, mapOf("*" to "alerts off"))
        val nowMs = i.now.toInstant().toEpochMilli()
        val seen = state.fired.map { it.key }.toSet()
        val skipped = LinkedHashMap<String, String>()
        val all = ArrayList<Candidate>()
        val ok = ArrayList<Pair<Candidate, Double>>()
        val (qs, qe) = quietHours(s, i.routine, i.eveningDay)
        val quiet = inQuiet(i.nowMin, qs, qe)
        val capped = firedOn(state, i.today, i.now) >= s.dailyCap.coerceIn(AlertSettings.MIN_CAP, AlertSettings.MAX_CAP)
        for (rule in rules) {
            val c = runCatching { rule.evaluate(i, seen) }.getOrNull() ?: continue
            all += c
            val last = state.fired.filter { it.ruleId == rule.id }.maxOfOrNull { it.at }
            val lastDay = last?.let { Instant.ofEpochMilli(it).atZone(i.now.zone).toLocalDate() }
            val stage = Feedback.backoff(state, rule.id)
            val why = when {
                !s.on(rule.category) -> "category off"
                c.key in seen -> "already sent"
                last != null && nowMs - last < rule.cooldownMin * 60_000 -> "cooldown"
                state.muted(rule.id) -> "muted"
                stage == BackoffStage.PAUSED -> "paused"
                stage == BackoffStage.EVERY_OTHER_DAY && (lastDay == i.today || lastDay == i.today.minusDays(1)) -> "backing off"
                quiet && !c.quietExempt -> "quiet hours"
                capped && rule.id != MealLog.id -> "daily cap"
                else -> null
            }
            if (why != null) skipped[rule.id] = why else ok += c to c.priority * state.weight(rule.id)
        }
        val pick = ok.maxByOrNull { it.second }?.first
        ok.filter { it.first !== pick }.forEach { skipped[it.first.ruleId] = "one per run" }
        return Decision(pick, skipped, all)
    }

    /** Records [c] as shown at [at] and drops history older than [HISTORY_DAYS] (outcomes/replies 60 days, snoozes 1 day). */
    fun record(state: AlertState, c: Candidate, at: Long): AlertState {
        val cut = at - HISTORY_DAYS * 86_400_000
        val outCut = at - Feedback.OUTCOME_DAYS * 86_400_000
        return state.copy(
            fired = state.fired.filter { it.at >= cut } + Fired(c.ruleId, c.key, at),
            snoozes = state.snoozes.filterValues { at - it < 86_400_000 },
            outcomes = state.outcomes.filter { it.at >= outCut } + PingOutcome(c.ruleId, c.key, at, c.offsetMin, Outcome.PENDING),
        )
    }

    /** "Later" on a meal reminder: it may come back once, [MealLog.SNOOZE_MIN] after [at]. */
    fun snooze(state: AlertState, key: String, at: Long): AlertState =
        state.copy(snoozes = state.snoozes.filterValues { at - it < 86_400_000 } + (key to at + MealLog.SNOOZE_MIN * 60_000))

    fun reply(state: AlertState, e: ReplyEntry, ruleId: String = MissedSession.id): AlertState {
        val keep = state.replies.filter { !it.date.isBefore(e.date.minusDays(60)) && it.date != e.date }
        return Weights.useful(state.copy(replies = keep + e), ruleId)
    }

    /**
     * The next moment a timed alert is due, as epoch ms after [AlertInputs.now], for the one exact alarm:
     *  - bedtime (Wind-down category): wind-down, then up-late when last night was short;
     *  - Smart Alerts (Nudges category): each meal reminder today and tomorrow, a snoozed meal reminder, and the moment
     *    the fuel check opens today.
     * null when nothing can fire (categories off, already sent, nothing learned).
     */
    fun nextAlarm(i: AlertInputs, s: AlertSettings, state: AlertState): Long? {
        val nowMs = i.now.toInstant().toEpochMilli()
        val seen = state.fired.map { it.key }.toSet()
        val out = ArrayList<Long>()
        if (s.on(AlertCategory.WIND_DOWN)) {
            fun at(eveningDay: LocalDate, nb: Int): Long = eveningDay.atTime(12, 0).atZone(i.now.zone).plusMinutes(nb.toLong()).toInstant().toEpochMilli()
            for (day in listOf(i.eveningDay, i.eveningDay.plusDays(1))) {
                if (!state.muted(WindDown.id) && !state.paused(WindDown.id) && "wind:$day" !in seen) WindDown.dueNb(i, day)?.let { out += at(day, it) }
                val sleep = i.routine.sleepFor(day)
                if (day == i.eveningDay && sleep != null && UpLate.short(i.routine) && !state.muted(UpLate.id) && !state.paused(UpLate.id) && "late:$day" !in seen)
                    out += at(day, sleep.bedNb + UpLate.AFTER_MIN)
            }
        }
        if (s.on(AlertCategory.NUDGES)) {
            fun at(day: LocalDate, min: Int): Long = day.atStartOfDay(i.now.zone).plusMinutes(min.toLong()).toInstant().toEpochMilli()
            if (!state.muted(MealLog.id) && !state.paused(MealLog.id)) for (day in listOf(i.today, i.today.plusDays(1))) for (slot in MealSlot.entries) {
                if (day == i.today && slot in i.mealsLoggedToday) continue
                val k = MealLog.key(slot, day)
                if (k !in seen) MealLog.dueMin(i.routine, slot, day, i.mealOffsetMin, i.disabledMeals, i.pinnedMeals)?.let { out += at(day, it) }
                else if ("$k${MealLog.LATER}" !in seen) i.snoozes[k]?.let { out += it }
            }
            val f = i.routine.fuel
            if (!state.muted(FuelGap.id) && !state.paused(FuelGap.id) && "fuel:${i.today}" !in seen && f != null && f.mealDays7 >= FuelGap.MIN_LOG_DAYS)
                out += at(i.today, FuelGap.fromMin(i))
        }
        return out.filter { it > nowMs + 30_000 }.minOrNull()
    }
}
