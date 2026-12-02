package com.deb.pulse.alerts

import java.time.LocalDate
import java.util.Random
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Smart Alerts phase B (roadmap/alerts/SMART-ALERTS.md):
 *  - Outcome log: tracks whether each ping was acted on, snoozed, dismissed, ignored, or marked not useful.
 *  - Timing learner: Thompson sampling (Beta-Bernoulli) over candidate ping offsets per time-anchored rule.
 *  - Automatic back-off: 3 consecutive ignores/dismissals → every other day; 5 → paused until acted on or unpaused.
 */
enum class BackoffStage { NORMAL, EVERY_OTHER_DAY, PAUSED }

object Feedback {
    const val OUTCOME_DAYS = 60L
    const val MEAL_ACT_WINDOW_MS = 45 * 60_000L
    const val SLEEP_ACT_WINDOW_MS = 60 * 60_000L
    const val IGNORE_AFTER_MS = 2 * 3_600_000L
    const val EVERY_OTHER_DAY_IGNORES = 3
    const val PAUSE_IGNORES = 5
    const val WARMUP_OBSERVATIONS = 3

    val MEAL_OFFSETS = listOf(0, 20, 40)
    val WIND_OFFSETS = listOf(30, 45, 75)

    /**
     * Resolves any [Outcome.PENDING] pings against [mealTimesMs] and [sleepBedtimesMs] and prunes outcomes older than
     * [OUTCOME_DAYS].
     */
    fun reconcile(
        state: AlertState,
        nowMs: Long,
        mealTimesMs: List<Long>,
        sleepBedtimesMs: List<Long>,
    ): AlertState {
        val cut = nowMs - OUTCOME_DAYS * 86_400_000L
        var changed = false
        val next = state.outcomes.mapNotNull { u ->
            if (u.at < cut) { changed = true; return@mapNotNull null }
            if (u.outcome != Outcome.PENDING) return@mapNotNull u
            val actedAt = when (u.ruleId) {
                MealLog.id -> mealTimesMs.firstOrNull { it in u.at..(u.at + MEAL_ACT_WINDOW_MS) }
                WindDown.id, UpLate.id -> sleepBedtimesMs.firstOrNull { it in u.at..(u.at + SLEEP_ACT_WINDOW_MS) }
                else -> null
            }
            when {
                actedAt != null -> { changed = true; u.copy(outcome = Outcome.ACTED, resolvedAt = actedAt) }
                nowMs - u.at >= IGNORE_AFTER_MS -> { changed = true; u.copy(outcome = Outcome.IGNORED, resolvedAt = u.at + IGNORE_AFTER_MS) }
                else -> u
            }
        }
        return if (!changed) state else state.copy(outcomes = next)
    }

    /** Marks the matching [PingOutcome] (by [key] when given, else the latest pending one for [ruleId]). */
    fun mark(state: AlertState, ruleId: String, key: String?, outcome: Outcome, at: Long): AlertState {
        val idx = if (key != null) state.outcomes.indexOfLast { it.key == key }
        else state.outcomes.indexOfLast { it.ruleId == ruleId && it.outcome == Outcome.PENDING }
        if (idx < 0) return state
        val cur = state.outcomes[idx]
        if (cur.outcome == outcome) return state
        val updated = state.outcomes.toMutableList()
        updated[idx] = cur.copy(outcome = outcome, resolvedAt = at)
        return state.copy(outcomes = updated)
    }

    /** Trailing consecutive [Outcome.IGNORED] / [Outcome.DISMISSED] count for [ruleId]. */
    fun consecutiveIgnores(state: AlertState, ruleId: String): Int {
        var n = 0
        for (u in state.outcomes.asReversed()) {
            if (u.ruleId != ruleId) continue
            when (u.outcome) {
                Outcome.IGNORED, Outcome.DISMISSED -> n++
                Outcome.PENDING, Outcome.SNOOZED -> continue
                Outcome.ACTED, Outcome.NOT_USEFUL -> break
            }
        }
        return n
    }

    fun backoff(state: AlertState, ruleId: String): BackoffStage {
        val n = consecutiveIgnores(state, ruleId)
        return when {
            n >= PAUSE_IGNORES -> BackoffStage.PAUSED
            n >= EVERY_OTHER_DAY_IGNORES -> BackoffStage.EVERY_OTHER_DAY
            else -> BackoffStage.NORMAL
        }
    }

    fun isPaused(state: AlertState, ruleId: String): Boolean = backoff(state, ruleId) == BackoffStage.PAUSED

    /** Resumes an auto-paused rule by clearing its trailing ignore streak and resetting its weight. */
    fun unpause(state: AlertState, ruleId: String): AlertState {
        val drop = HashSet<Int>()
        for (i in state.outcomes.indices.reversed()) {
            val u = state.outcomes[i]
            if (u.ruleId != ruleId) continue
            if (u.outcome == Outcome.IGNORED || u.outcome == Outcome.DISMISSED) drop += i
            else if (u.outcome == Outcome.ACTED || u.outcome == Outcome.NOT_USEFUL) break
        }
        val kept = if (drop.isEmpty()) state.outcomes else state.outcomes.filterIndexed { i, _ -> i !in drop }
        return Weights.reset(state.copy(outcomes = kept), ruleId)
    }

    /** Clears all learned outcome history, rule weights, and snoozes. */
    fun resetLearning(state: AlertState): AlertState =
        state.copy(weights = emptyMap(), snoozes = emptyMap(), outcomes = emptyList())

    /**
     * Picks one of [candidates] via Beta-Bernoulli Thompson sampling from resolved outcomes of [ruleId].
     * Returns [defaultOffset] while fewer than [WARMUP_OBSERVATIONS] resolved samples exist.
     */
    fun pickOffset(state: AlertState, ruleId: String, candidates: List<Int>, defaultOffset: Int, rng: Random): Int {
        if (candidates.isEmpty()) return defaultOffset
        val relevant = state.outcomes.filter { it.ruleId == ruleId && it.offsetMin in candidates && it.outcome != Outcome.PENDING }
        if (relevant.size < WARMUP_OBSERVATIONS) return defaultOffset
        var best = defaultOffset
        var bestScore = -1.0
        for (offset in candidates) {
            var alpha = 1.0
            var beta = 1.0
            for (u in relevant) {
                if (u.offsetMin != offset) continue
                when (u.outcome) {
                    Outcome.ACTED -> alpha += 1.0
                    Outcome.DISMISSED, Outcome.IGNORED, Outcome.NOT_USEFUL -> beta += 1.0
                    Outcome.SNOOZED -> beta += 0.5
                    Outcome.PENDING -> Unit
                }
            }
            val sample = sampleBeta(alpha, beta, rng)
            if (sample > bestScore) {
                bestScore = sample
                best = offset
            }
        }
        return best
    }

    fun mealOffset(state: AlertState, day: LocalDate): Int =
        pickOffset(state, MealLog.id, MEAL_OFFSETS, MealLog.GRACE_MIN, Random(day.toEpochDay() * 31L + MealLog.id.hashCode()))

    fun windDownLead(state: AlertState, eveningDay: LocalDate): Int =
        pickOffset(state, WindDown.id, WIND_OFFSETS, WindDown.LEAD_MIN, Random(eveningDay.toEpochDay() * 31L + WindDown.id.hashCode()))

    private fun sampleBeta(alpha: Double, beta: Double, rng: Random): Double {
        val x = sampleGamma(alpha, rng)
        val y = sampleGamma(beta, rng)
        val sum = x + y
        return if (sum <= 0.0) 0.5 else x / sum
    }

    /** Marsaglia-Tsang method for Gamma(shape, 1). */
    private fun sampleGamma(shape: Double, rng: Random): Double {
        if (shape < 1.0) {
            val u = rng.nextDouble().coerceAtLeast(1e-12)
            return sampleGamma(shape + 1.0, rng) * Math.pow(u, 1.0 / shape)
        }
        val d = shape - 1.0 / 3.0
        val c = 1.0 / sqrt(9.0 * d)
        while (true) {
            var x: Double
            var v: Double
            do {
                x = rng.nextGaussian()
                v = 1.0 + c * x
            } while (v <= 0.0)
            v = v * v * v
            val u = rng.nextDouble().coerceAtLeast(1e-12)
            if (u < 1.0 - 0.0331 * x * x * x * x) return d * v
            if (ln(u) < 0.5 * x * x + d * (1.0 - v + ln(v))) return d * v
        }
    }
}
