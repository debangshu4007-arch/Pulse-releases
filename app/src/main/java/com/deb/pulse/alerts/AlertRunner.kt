package com.deb.pulse.alerts

import android.content.Context
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.Stores
import com.deb.pulse.data.store.HealthStore
import com.deb.pulse.data.store.LogStore
import com.deb.pulse.log.Meal
import com.deb.pulse.log.MetricKey
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.train.DocKind
import com.deb.pulse.train.Records
import com.deb.pulse.train.TrainCodec
import com.deb.pulse.train.Workout
import com.deb.pulse.train.data.ImportedStore
import com.deb.pulse.train.data.TrainRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.time.Instant
import java.time.ZonedDateTime
import kotlin.math.abs

/**
 * One evaluation: load the inputs from the local stores (the scores the background Health Connect sync from v1.1.1
 * keeps fresh, Pulse workouts, watch sessions, meal and weight logs), run the engine, post at most one notification,
 * record it, and re-arm the bedtime alarm. A process-wide lock keeps the 15-min job and the alarm from both firing.
 */
object AlertRunner {
    private val lock = Mutex()

    suspend fun run(ctx: Context, trigger: String, now: ZonedDateTime = ZonedDateTime.now()): Decision? = lock.withLock {
        val store = AlertStore.get(ctx)
        val s = store.settings.value
        if (!s.enabled) { AlertScheduler.arm(ctx, null); return@withLock null }
        val inputs = load(ctx, now, s)
        if (inputs == null) { store.lastRun = "$trigger ${now.toLocalTime().withNano(0)}: skipped (demo mode)"; return@withLock null }
        val nowMs = now.toInstant().toEpochMilli()
        // Same-day suppression: if the user already logged the meal a pending reminder was about, clear its notification.
        inputs.mealsLoggedToday.forEach { slot ->
            val key = MealLog.key(slot, inputs.today)
            if (store.state.value.outcomes.any { it.key.startsWith(key) && it.outcome == Outcome.PENDING }) {
                AlertNotifier.cancel(ctx, MealLog.id)
            }
        }
        val d = AlertEngine.decide(inputs, s, store.state.value)
        val shown = d.fire?.let { c -> AlertNotifier.post(ctx, c).also { ok -> if (ok) store.updateState { AlertEngine.record(it, c, nowMs) } } }
        runCatching { AlertScheduler.arm(ctx, AlertEngine.nextAlarm(inputs, s, store.state.value)) }
        store.lastRun = "$trigger ${now.toLocalTime().withNano(0)}: " + when {
            d.fire == null -> if (d.skipped.isEmpty()) "nothing due" else d.skipped.entries.joinToString { "${it.key} ${it.value}" }
            shown == true -> "sent ${d.fire?.ruleId}"
            else -> "${d.fire?.ruleId} due, notifications blocked"
        }
        d
    }

    /** Re-arms the exact alarm without evaluating (after "Later" on a meal reminder). */
    suspend fun rearm(ctx: Context, now: ZonedDateTime = ZonedDateTime.now()) = lock.withLock {
        val store = AlertStore.get(ctx)
        val s = store.settings.value
        if (!s.enabled) return@withLock
        val inputs = load(ctx, now, s) ?: return@withLock
        runCatching { AlertScheduler.arm(ctx, AlertEngine.nextAlarm(inputs, s, store.state.value)) }
    }

    /** The learned routine alone (Settings › Alerts "What Pulse has learned"). */
    suspend fun routine(ctx: Context, now: ZonedDateTime = ZonedDateTime.now()): Routine? =
        load(ctx, now, AlertStore.get(ctx).settings.value)?.routine

    private fun hcSessions(ctx: Context, imported: ImportedStore): List<Pair<Long, Long>> {
        val hidden = imported.edits.value.filter { it.hidden }
        return imported.hc.value
            .filter { x -> x.clientId?.startsWith("pulse") != true } // Pulse's own workouts come from the train store
            .filterNot { x -> x.title.contains("walk", ignoreCase = true) || x.sportId?.contains("walk", ignoreCase = true) == true }
            .filterNot { x -> hidden.any { h -> h.key == x.key || abs((h.key.removePrefix("imp_").toLongOrNull() ?: Long.MIN_VALUE / 2) - x.minute) <= 2 } }
            .map { it.start to it.end }
    }

    suspend fun load(ctx: Context, now: ZonedDateTime, s: AlertSettings): AlertInputs? {
        val stores = Stores(ctx)
        val app = stores.currentSettings()
        if (app.demoMode) return null
        val zone = now.zone
        val today = now.toLocalDate()
        val eveningDay = now.minusHours(12).toLocalDate()
        val scores = runCatching { HealthStore(ctx).scores(today.minusDays(30), today) }.getOrDefault(emptyList()).sortedBy { it.date }
        val nights = scores.map { NightIn(it.date, it.sleep.bedtime, it.sleep.wake, it.sleep.asleepMin, it.sleep.inBedMin, it.sleep.debtMin) }

        val repo = TrainRepository.get(ctx)
        val docs = runCatching { repo.allDocs() }.getOrDefault(emptyList())
        val workouts: List<Workout> = docs.filter { it.kind == DocKind.WORKOUT && !it.deleted }
            .mapNotNull { d -> runCatching { TrainCodec.workout(JSONObject(d.json), d.updatedAt, d.deleted) }.getOrNull() }
            .filter { it.endedAt != null && !it.deleted }
        val freshInjury = docs.any { it.kind == DocKind.INJURY && !it.deleted && now.toInstant().toEpochMilli() - it.updatedAt < 7 * 86_400_000L }
        val active = withTimeoutOrNull(1_500) { runCatching { repo.loadActive() }.getOrNull() }?.active == true
        val imported = ImportedStore(ctx).also { runCatching { it.load() } }
        val sessions = workouts.map { it.startedAt to it.endedAt!! } + hcSessions(ctx, imported)
        fun dateOf(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val sessionsToday = sessions.count { (a, b) -> dateOf(a) == today && b - a >= 10 * 60_000 }

        // fuel: meals of the last 8 days, bodyweight from the newest weight log (else the training profile).
        // Smart Alerts: meal habits learn from the last 28 days of meal logs (HabitModel.MEAL_DAYS).
        val dayStart = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val weekStart = today.minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
        val logs = runCatching { LogStore.get(ctx).range(today.minusDays(HabitModel.MEAL_DAYS.toLong()).atStartOfDay(zone).toInstant().toEpochMilli(), now.toInstant().toEpochMilli() + 1) }.getOrDefault(emptyList())
        val allMeals = logs.filter { it.metricKey == MetricKey.MEAL }
        val mealIns = allMeals.mapNotNull { l -> (l.payload as? Meal)?.let { MealIn(l.ts, it.mealType) } }
        val store = AlertStore.get(ctx)
        val nowMs = now.toInstant().toEpochMilli()
        val state = store.updateState {
            Feedback.reconcile(it, nowMs, mealIns.map { m -> m.ts }, nights.mapNotNull { n -> n.bedtime?.toEpochMilli() })
        }
        val logged = HabitModel.loggedOn(mealIns, today, zone)
        val meals = allMeals.filter { it.ts >= weekStart }
        val todayMeals = meals.filter { it.ts >= dayStart }.mapNotNull { (it.payload as? Meal)?.effectiveTotals }
        val mealDays7 = meals.filter { it.ts < dayStart }.map { dateOf(it.ts) }.distinct().size
        val weight = runCatching { (LogStore.get(ctx).latest(MetricKey.WEIGHT)?.payload as? com.deb.pulse.log.Weight)?.kg }.getOrNull()
            ?: runCatching { repo.bodyweight() }.getOrNull()
        val fuel = RoutineModel.fuel(s.fuelGoal, weight, scores.filter { it.date.isBefore(today) }.mapNotNull { it.totalKcal },
            todayMeals.sumOf { it.proteinG ?: 0.0 }, todayMeals.sumOf { it.kcal ?: 0.0 }, todayMeals.size, mealDays7)

        // wins: PRs from workouts that ended in the last 12 h; a weekly-streak milestone on a training day
        val recent = workouts.filter { now.toInstant().toEpochMilli() - (it.endedAt ?: 0) in 0..12 * 3_600_000L }.sortedBy { it.endedAt }
        val wins = recent.mapNotNull { w ->
            val hits = runCatching { Records.detect(workouts, w, repo::typeOf) }.getOrDefault(emptyList())
            Wins.pr(w.id, hits.map { repo.name(it.exerciseId) to it.kind.label })
        } + listOfNotNull(if (sessionsToday > 0) Streaks.win(sessions.map { dateOf(it.first) }, today) else null)

        val today0 = scores.lastOrNull { it.date == today }
        val target = runCatching { RuleCoach.bedtimeAdvice(scores, zone).time }.getOrNull()?.let { t ->
            t.split(":").takeIf { it.size == 2 }?.let { (h, m) -> h.toIntOrNull()?.let { hh -> m.toIntOrNull()?.let { mm -> hh * 60 + mm } } }
        }
        return AlertInputs(
            now = now,
            routine = RoutineModel.build(sessions, nights, today, eveningDay, zone, fuel, mealIns),
            sessionsToday = sessionsToday,
            workoutActive = active,
            recoveryToday = today0?.recovery?.takeIf { it.status == RecoveryStatus.OK }?.score,
            targetBedMin = target,
            lastSyncAt = runCatching { stores.syncStatus.first().lastSyncAt?.toEpochMilli() }.getOrNull(),
            hasHistory = scores.isNotEmpty(),
            freshInjury = freshInjury,
            wins = wins,
            replies = state.replies,
            mealsLoggedToday = logged,
            snoozes = state.snoozes,
            mealOffsetMin = Feedback.mealOffset(state, today),
            windDownLeadMin = Feedback.windDownLead(state, eveningDay),
            disabledMeals = s.disabledMeals,
            pinnedMeals = s.pinnedMeals,
            pinnedBedMin = s.pinnedBedMin,
        )
    }
}
