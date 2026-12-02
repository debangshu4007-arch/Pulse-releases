package com.deb.pulse.alerts

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/** A night as the routine model needs it (from a DailyScore: date = the wake-up date). */
data class NightIn(
    val date: LocalDate,
    val bedtime: Instant?,
    val wake: Instant?,
    val asleepMin: Double,
    val inBedMin: Double,
    val debtMin: Double = 0.0,
)

/** The usual workout start on one weekday. [hits] of the last [of] same-weekday dates fell within ±60 min. */
data class WorkoutSlot(val day: DayOfWeek, val startMin: Int, val hits: Int, val of: Int)

/** Usual bedtime / wake (clock minutes) from the median of recent nights. */
data class SleepWindow(val bedMin: Int, val wakeMin: Int, val nights: Int) {
    /** Bedtime in noon-based minutes (0 = 12:00, 720 = midnight), so evening and after-midnight compare in one line. */
    val bedNb: Int get() = RoutineModel.nb(bedMin)
}

/** Protein / kcal eaten today against the goal, and how much of the day's share is "due" by now. */
data class FuelPace(
    val proteinG: Double,
    val proteinTargetG: Double?,
    val kcal: Double,
    val kcalTarget: Double?,
    val mealsToday: Int,
    /** Days with at least one logged meal in the 7 days before today (a regular logger has 3+). */
    val mealDays7: Int,
) {
    val proteinShare: Double? get() = proteinTargetG?.takeIf { it > 0 }?.let { proteinG / it }
    val kcalShare: Double? get() = kcalTarget?.takeIf { it > 0 }?.let { kcal / it }
}

data class Routine(
    val slots: Map<DayOfWeek, WorkoutSlot> = emptyMap(),
    val sleep: SleepWindow? = null,
    /** Last night (the one that ended this morning, judged on the evening day): asleep minutes, null when none. */
    val lastNightAsleepMin: Double? = null,
    val debtMin: Double? = null,
    val fuel: FuelPace? = null,
    /** Smart Alerts: recency-weighted sleep windows for weekday / weekend (Fri + Sat) evenings; null = use [sleep]. */
    val sleepWeekday: SleepWindow? = null,
    val sleepWeekend: SleepWindow? = null,
    /** Smart Alerts: learned meal windows (HabitModel.meals). Empty = cold start / not a meal logger. */
    val meals: Map<MealSlot, MealHabit> = emptyMap(),
) {
    /** The sleep window for the night that starts on [eveningDay] (weekend nights = Friday and Saturday evenings). */
    fun sleepFor(eveningDay: LocalDate): SleepWindow? =
        (if (HabitModel.weekendEvening(eveningDay)) sleepWeekend else sleepWeekday) ?: sleep
}

/**
 * The routine model (PLAN.md › Engine), learned from the last 14–28 days:
 *  - workout slot per weekday: the last [SLOT_WEEKS] dates of that weekday before today; the earliest session start on
 *    each; median of those starts; the slot counts when at least [SLOT_MIN_HITS] of them fall within ±[SLOT_TOL_MIN] of
 *    the median (a week without a session counts as a miss). The slot time is the median of the in-window starts.
 *  - sleep window: median bedtime and wake over the last [SLEEP_NIGHTS] real nights (at least [SLEEP_MIN_NIGHTS]),
 *    plus the latest sleep debt.
 *  - fuel pace: protein (and kcal when a target is known) eaten today against the goal.
 */
object RoutineModel {
    const val SLOT_WEEKS = 4
    const val SLOT_MIN_HITS = 3
    const val SLOT_TOL_MIN = 60
    const val SLEEP_NIGHTS = 14
    const val SLEEP_MIN_NIGHTS = 3
    /** Sessions shorter than this don't define a slot (a 5-minute warm-up walk). */
    const val MIN_SESSION_MIN = 15L

    fun nb(clockMin: Int): Int = ((clockMin - 720) % 1440 + 1440) % 1440
    fun clockOfNb(nb: Int): Int = ((nb % 1440) + 720 + 1440) % 1440

    private fun median(v: List<Int>): Int? = v.sorted().takeIf { it.isNotEmpty() }?.let { s ->
        if (s.size % 2 == 1) s[s.size / 2] else ((s[s.size / 2 - 1] + s[s.size / 2]) / 2.0).roundToInt()
    }

    /** [sessions] = (start epoch ms, end epoch ms) of finished workouts from every source. */
    fun slots(sessions: List<Pair<Long, Long>>, today: LocalDate, zone: ZoneId): Map<DayOfWeek, WorkoutSlot> {
        val from = today.minusDays(SLOT_WEEKS * 7L)
        val firstStart = HashMap<LocalDate, Int>()
        sessions.filter { (s, e) -> e - s >= MIN_SESSION_MIN * 60_000 }.forEach { (s, _) ->
            val z = Instant.ofEpochMilli(s).atZone(zone)
            val d = z.toLocalDate()
            if (d.isBefore(from) || !d.isBefore(today)) return@forEach
            val m = z.hour * 60 + z.minute
            firstStart[d] = minOf(firstStart[d] ?: m, m)
        }
        val out = LinkedHashMap<DayOfWeek, WorkoutSlot>()
        for (dow in DayOfWeek.entries) {
            // the last SLOT_WEEKS dates with this weekday, strictly before today
            var d = today.minusDays(1)
            while (d.dayOfWeek != dow) d = d.minusDays(1)
            val dates = (0 until SLOT_WEEKS).map { d.minusWeeks(it.toLong()) }
            val starts = dates.mapNotNull { firstStart[it] }
            if (starts.size < SLOT_MIN_HITS) continue
            val med = median(starts) ?: continue
            val inWin = starts.filter { abs(it - med) <= SLOT_TOL_MIN }
            if (inWin.size >= SLOT_MIN_HITS) out[dow] = WorkoutSlot(dow, median(inWin)!!, inWin.size, SLOT_WEEKS)
        }
        return out
    }

    fun sleepWindow(nights: List<NightIn>, zone: ZoneId): SleepWindow? {
        val real = nights.filter { it.inBedMin > 0 && it.bedtime != null && it.wake != null }.sortedBy { it.date }.takeLast(SLEEP_NIGHTS)
        if (real.size < SLEEP_MIN_NIGHTS) return null
        fun cm(i: Instant) = i.atZone(zone).let { it.hour * 60 + it.minute }
        val bed = median(real.map { nb(cm(it.bedtime!!)) }) ?: return null
        // wake is a morning time: median on the plain clock
        val wake = median(real.map { cm(it.wake!!) }) ?: return null
        return SleepWindow(clockOfNb(bed), wake, real.size)
    }

    /**
     * Targets: protein = goal g/kg × bodyweight (no bodyweight → no protein target); kcal = mean total burn over the
     * last 14 days × the goal's factor, only with 5+ days of burn data.
     */
    fun fuel(goal: FuelGoal, bodyweightKg: Double?, recentBurnKcal: List<Double>, proteinTodayG: Double, kcalToday: Double,
             mealsToday: Int, mealDays7: Int): FuelPace {
        val protein = bodyweightKg?.takeIf { it in 30.0..300.0 }?.let { (it * goal.proteinPerKg).roundToInt().toDouble() }
        val burn = recentBurnKcal.filter { it in 800.0..8000.0 }.takeLast(14)
        val kcal = if (burn.size >= 5) (burn.average() * goal.kcalFactor / 10).roundToInt() * 10.0 else null
        return FuelPace(proteinTodayG, protein, kcalToday, kcal, mealsToday, mealDays7)
    }

    fun build(
        sessions: List<Pair<Long, Long>>, nights: List<NightIn>, today: LocalDate, eveningDay: LocalDate, zone: ZoneId,
        fuel: FuelPace? = null,
        meals: List<MealIn> = emptyList(),
    ): Routine {
        val last = nights.firstOrNull { it.date == eveningDay && it.inBedMin > 0 }
        val (wd, we) = HabitModel.sleep(nights, today, zone)
        return Routine(
            sleepWeekday = wd,
            sleepWeekend = we,
            meals = HabitModel.meals(meals, today, zone),
            slots = slots(sessions, today, zone),
            sleep = sleepWindow(nights, zone),
            lastNightAsleepMin = last?.asleepMin,
            debtMin = (last ?: nights.maxByOrNull { it.date })?.debtMin,
            fuel = fuel,
        )
    }

    fun clock(min: Int): String = "%02d:%02d".format(((min % 1440) + 1440) % 1440 / 60, ((min % 1440) + 1440) % 1440 % 60)
}
