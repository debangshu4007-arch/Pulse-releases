package com.deb.pulse.alerts

import com.deb.pulse.log.MealType
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Smart Alerts phase A (roadmap/alerts/SMART-ALERTS.md): habit model v2. Pure Kotlin, no Android types.
 *  - Meal windows per breakfast / lunch / dinner, learned from meal-log times of the last [MEAL_DAYS] days.
 *  - Recency weighting: every sample is weighted 0.5^(age / [HALF_LIFE_DAYS]), so a new schedule shows in 3–5 days.
 *  - Weekday / weekend split (meals: Sat + Sun; sleep: Fri + Sat evenings), falling back to the combined window.
 *  - Shift detection: the last [SHIFT_RUN] samples all more than [SHIFT_MIN] off the window → re-learning from them.
 */

/** The three meals Pulse can remind about. Snacks are never reminded. */
enum class MealSlot(val id: String, val label: String) {
    BREAKFAST("breakfast", "Breakfast"), LUNCH("lunch", "Lunch"), DINNER("dinner", "Dinner");

    companion object { fun of(id: String?): MealSlot? = entries.firstOrNull { it.id == id } }
}

/** One meal log as the habit model needs it. */
data class MealIn(val ts: Long, val type: MealType)

/**
 * A learned meal window in clock minutes. [days] = days that meal was logged, [eligible] = days Pulse could have seen
 * it (from the first logged meal on). [relearning] = the habit just shifted and the window follows the newest days.
 */
data class MealWindow(
    val startMin: Int,
    val centerMin: Int,
    val endMin: Int,
    val days: Int,
    val eligible: Int,
    val relearning: Boolean = false,
) {
    val confidence: Double get() = if (eligible <= 0) 0.0 else days.toDouble() / eligible
}

/** A meal's habit: the window for weekdays and for weekends (each already falls back to the combined one). */
data class MealHabit(val slot: MealSlot, val weekday: MealWindow, val weekend: MealWindow) {
    fun forDay(d: LocalDate): MealWindow = if (HabitModel.weekendDay(d)) weekend else weekday
    /** The window Pulse reminds on for [d], or null when the meal isn't a regular habit on that kind of day. */
    fun remindable(d: LocalDate): MealWindow? = forDay(d).takeIf { it.confidence >= HabitModel.MIN_CONFIDENCE }
}

object HabitModel {
    const val HALF_LIFE_DAYS = 10.0
    const val MEAL_DAYS = 28
    /** Fewer eligible days than this = cold start: no meal habit yet. */
    const val MIN_ELIGIBLE = 7
    /** Logged days needed for a meal habit at all. */
    const val MIN_SAMPLES = 5
    /** Samples a weekday / weekend group needs for its own window. */
    const val SPLIT_MIN = 4
    /** Eligible days a group needs before its own (low) logging rate can switch reminders off for it. */
    const val SPLIT_ELIGIBLE = 4
    /** Below this share of days the meal isn't reminded (you never log breakfast → no breakfast reminder). */
    const val MIN_CONFIDENCE = 0.4
    /** Half-width bounds of a window around its centre. */
    const val MIN_HALF = 15
    const val MAX_HALF = 90
    const val SHIFT_RUN = 3
    const val SHIFT_MIN = 90

    /** The usual windows before Pulse has learned anything (shown in Settings as defaults only). */
    val DEFAULT_CENTER = mapOf(MealSlot.BREAKFAST to 8 * 60 + 30, MealSlot.LUNCH to 13 * 60 + 30, MealSlot.DINNER to 20 * 60 + 30)

    fun weekendDay(d: LocalDate) = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY
    /** Friday and Saturday evenings are weekend nights. */
    fun weekendEvening(eveningDay: LocalDate) = eveningDay.dayOfWeek == DayOfWeek.FRIDAY || eveningDay.dayOfWeek == DayOfWeek.SATURDAY

    fun weight(ageDays: Long): Double = 0.5.pow(ageDays.coerceAtLeast(0) / HALF_LIFE_DAYS)

    /** Weighted quantile ([q] 0..1) of (value, weight) pairs; null when empty. */
    fun quantile(v: List<Pair<Int, Double>>, q: Double): Int? {
        val s = v.filter { it.second > 0 }.sortedBy { it.first }
        if (s.isEmpty()) return null
        val total = s.sumOf { it.second }
        var acc = 0.0
        for ((x, w) in s) { acc += w; if (acc >= total * q - 1e-9) return x }
        return s.last().first
    }

    fun weightedMedian(v: List<Pair<Int, Double>>): Int? = quantile(v, 0.5)

    /**
     * Which meal a log belongs to: its type when it is breakfast / lunch / dinner; for an untyped log the time of day
     * (before 11:00 breakfast, 11:00–16:00 lunch, from 17:30 dinner; in between it's a snack). Snacks → null.
     */
    fun slotOf(type: MealType, clockMin: Int): MealSlot? = when (type) {
        MealType.BREAKFAST -> MealSlot.BREAKFAST
        MealType.LUNCH -> MealSlot.LUNCH
        MealType.DINNER -> MealSlot.DINNER
        MealType.SNACK -> null
        MealType.UNKNOWN -> when {
            clockMin < 4 * 60 -> null
            clockMin < 11 * 60 -> MealSlot.BREAKFAST
            clockMin < 16 * 60 -> MealSlot.LUNCH
            clockMin >= 17 * 60 + 30 -> MealSlot.DINNER
            else -> null
        }
    }

    /** Meals already logged on [day]. */
    fun loggedOn(meals: List<MealIn>, day: LocalDate, zone: ZoneId): Set<MealSlot> = meals.mapNotNull { m ->
        val z = Instant.ofEpochMilli(m.ts).atZone(zone)
        if (z.toLocalDate() != day) null else slotOf(m.type, z.hour * 60 + z.minute)
    }.toSet()

    private data class Sample(val day: LocalDate, val min: Int, val w: Double)

    private fun window(samples: List<Sample>, eligible: Int): MealWindow? {
        if (samples.isEmpty()) return null
        val pairs = samples.map { it.min to it.w }
        var center = weightedMedian(pairs) ?: return null
        var lo = quantile(pairs, 0.25) ?: center
        var hi = quantile(pairs, 0.75) ?: center
        // shift: the newest SHIFT_RUN samples all sit more than SHIFT_MIN off on the same side → follow them
        val newest = samples.sortedBy { it.day }.takeLast(SHIFT_RUN)
        val shifted = samples.size > SHIFT_RUN && newest.size == SHIFT_RUN &&
            (newest.all { it.min - center > SHIFT_MIN } || newest.all { center - it.min > SHIFT_MIN })
        if (shifted) {
            val m = newest.map { it.min }.sorted()
            center = m[1]; lo = m.first(); hi = m.last()
        }
        val start = (center - (center - lo).coerceIn(MIN_HALF, MAX_HALF)).coerceAtLeast(0)
        val end = (center + (hi - center).coerceIn(MIN_HALF, MAX_HALF)).coerceAtMost(1439)
        return MealWindow(start, center, end, samples.map { it.day }.distinct().size, eligible, shifted)
    }

    /**
     * Learns a [MealHabit] per meal from [meals] (any range; only the [MEAL_DAYS] days before [today] count, today is
     * never part of the habit). The first log of a meal on a day is its time. Empty until [MIN_ELIGIBLE] days have
     * passed since the first logged meal and a meal has [MIN_SAMPLES] logged days.
     */
    fun meals(meals: List<MealIn>, today: LocalDate, zone: ZoneId): Map<MealSlot, MealHabit> {
        val from = today.minusDays(MEAL_DAYS.toLong())
        val first = HashMap<Pair<MealSlot, LocalDate>, Int>()
        var firstDay: LocalDate? = null
        for (m in meals) {
            val z = Instant.ofEpochMilli(m.ts).atZone(zone)
            val d = z.toLocalDate()
            if (d.isBefore(from) || !d.isBefore(today)) continue
            if (firstDay == null || d.isBefore(firstDay)) firstDay = d
            val min = z.hour * 60 + z.minute
            val slot = slotOf(m.type, min) ?: continue
            val k = slot to d
            first[k] = minOf(first[k] ?: min, min)
        }
        val start = firstDay ?: return emptyMap()
        val days = generateSequence(start) { it.plusDays(1) }.takeWhile { it.isBefore(today) }.toList()
        if (days.size < MIN_ELIGIBLE) return emptyMap()
        val eligAll = days.size
        val eligWeekend = days.count { weekendDay(it) }
        val eligWeekday = eligAll - eligWeekend
        val out = LinkedHashMap<MealSlot, MealHabit>()
        for (slot in MealSlot.entries) {
            val s = first.filterKeys { it.first == slot }.map { (k, min) -> Sample(k.second, min, weight(ChronoUnit.DAYS.between(k.second, today))) }
            if (s.size < MIN_SAMPLES) continue
            val all = window(s, eligAll) ?: continue
            fun group(weekend: Boolean, elig: Int): MealWindow {
                val g = s.filter { weekendDay(it.day) == weekend }
                return when {
                    g.size >= SPLIT_MIN -> window(g, elig) ?: all
                    elig >= SPLIT_ELIGIBLE -> all.copy(days = g.size, eligible = elig) // too few logs on this kind of day
                    else -> all
                }
            }
            out[slot] = MealHabit(slot, group(false, eligWeekday), group(true, eligWeekend))
        }
        return out
    }

    /**
     * Recency-weighted sleep windows for weekday and weekend evenings (Fri + Sat). Each needs [RoutineModel.SLEEP_MIN_NIGHTS]
     * nights of its own, else null (the routine then falls back to the combined [RoutineModel.sleepWindow]).
     */
    fun sleep(nights: List<NightIn>, today: LocalDate, zone: ZoneId): Pair<SleepWindow?, SleepWindow?> {
        val real = nights.filter { it.inBedMin > 0 && it.bedtime != null && it.wake != null && !it.date.isAfter(today) }
            .sortedBy { it.date }.takeLast(28)
        fun cm(i: Instant) = i.atZone(zone).let { it.hour * 60 + it.minute }
        fun win(g: List<NightIn>): SleepWindow? {
            if (g.size < RoutineModel.SLEEP_MIN_NIGHTS) return null
            val w = g.map { weight(ChronoUnit.DAYS.between(it.date, today)) }
            val bed = weightedMedian(g.mapIndexed { i, n -> RoutineModel.nb(cm(n.bedtime!!)) to w[i] }) ?: return null
            val wake = weightedMedian(g.mapIndexed { i, n -> cm(n.wake!!) to w[i] }) ?: return null
            return SleepWindow(RoutineModel.clockOfNb(bed), wake, g.size)
        }
        val (we, wd) = real.partition { weekendEvening(it.date.minusDays(1)) }
        return win(wd) to win(we)
    }

    /** Clock minutes apart on a 24 h dial (23:50 vs 00:10 = 20). */
    fun apart(a: Int, b: Int): Int = abs(a - b).let { minOf(it, 1440 - it) }

    fun round5(m: Int): Int = ((m / 5.0).roundToInt() * 5) % 1440
}
