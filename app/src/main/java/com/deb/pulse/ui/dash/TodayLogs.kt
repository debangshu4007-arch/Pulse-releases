package com.deb.pulse.ui.dash

import com.deb.pulse.log.Bmi
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.BmiResult
import com.deb.pulse.log.Bp
import com.deb.pulse.log.CheckIn
import com.deb.pulse.log.DoseStatus
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.LogHistory
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.Meal
import com.deb.pulse.log.MealType
import com.deb.pulse.log.Supplement
import com.deb.pulse.log.SupplementSchedule
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import com.deb.pulse.med.MedEntry
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.MedStats
import com.deb.pulse.med.MedSummary
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * v0.9 today-dash: what the log and meditation cards on Today show, folded out of the raw log records, supplement
 * schedules and meditation history. Pure (no Compose, no Android) so it is JVM-tested; [TodayLogs.from] is the
 * only constructor the app uses, render tests build it from fixtures the same way.
 */
data class TodayLogs(
    val date: LocalDate,
    val water: WaterDay = WaterDay(),
    val weight: WeightNow? = null,
    val meals: MealsDay = MealsDay(),
    val bp: Reading<Bp>? = null,
    val supplements: SupplementsDay = SupplementsDay(),
    val checkin: Reading<CheckIn>? = null,
    val ecg: Reading<Ecg>? = null,
    val med: MedSummary? = null,
    /** Mode the meditation card's Start button opens (time of day + recovery). */
    val medSuggest: MedMode = MedMode.CALM,
    /** Minutes of the most recent qualifying session (for "last: 10 min Calm"). */
    val medLast: MedEntry? = null,
    /** v1.1 (shell): BMI from the resolved inputs (logs / Health Connect / profile), shown even with no weight log. */
    val bmi: BmiResult? = null,
    /** v1.1: where BMI's weight and height came from (transparent formula on the BMI card). */
    val bmiInputs: com.deb.pulse.log.BmiInputs.Resolved? = null,
    val units: com.deb.pulse.log.UnitSystem = com.deb.pulse.log.UnitSystem.METRIC,
) {
    data class WaterDay(val ml: Double = 0.0, val goalMl: Double = DEFAULT_WATER_GOAL_ML, val glasses: Int = 0, val lastTs: Long? = null,
                        /** ml per day for the last 7 days, oldest first, today last. */
                        val last7: List<Double> = List(7) { 0.0 }) {
        val fraction: Float get() = (ml / goalMl).toFloat().coerceIn(0f, 1f)
    }

    data class WeightNow(val kg: Double, val ts: Long,
                         /** kg change against the reading closest to 7 days earlier (null when none in 4–14 days). */
                         val delta7: Double?,
                         /** Daily last readings over the last 30 days, oldest first, for the sparkline. */
                         val series: List<Double>,
                         val bmi: BmiResult?)

    data class MealEntry(val type: MealType, val title: String, val kcal: Double?, val ts: Long)
    data class MealsDay(val entries: List<MealEntry> = emptyList(), val kcal: Double? = null, val proteinG: Double? = null,
                        val carbsG: Double? = null, val fatG: Double? = null)

    data class Reading<T>(val value: T, val ts: Long)

    data class SupplementsDay(val due: Int = 0, val taken: Int = 0, val skipped: Int = 0, val hasSchedules: Boolean = false,
                              /** Names still open today, in schedule order. */
                              val open: List<String> = emptyList())

    companion object {
        const val DEFAULT_WATER_GOAL_ML = 2500.0

        fun empty(date: LocalDate) = TodayLogs(date)

        /**
         * [records] may be any window that covers the last 30 days (older ones are ignored except for the latest
         * height, which BMI uses from any date; pass `latest(HEIGHT)` in [extraHeight] when the window is shorter).
         */
        fun from(
            records: List<LogRecord>,
            schedules: List<SupplementSchedule>,
            med: List<MedEntry>,
            today: LocalDate,
            zone: ZoneId,
            now: Long = System.currentTimeMillis(),
            recovery: Int? = null,
            bmiCutoffs: BmiCutoffs = BmiCutoffs.ASIA_PACIFIC,
            waterGoalMl: Double = DEFAULT_WATER_GOAL_ML,
            extraHeight: LogRecord? = null,
            /** v1.1: resolved BMI inputs (Health Connect + profile fallbacks); null = logs only, as in v0.9. */
            bmiInputs: com.deb.pulse.log.BmiInputs.Resolved? = null,
            units: com.deb.pulse.log.UnitSystem = com.deb.pulse.log.UnitSystem.METRIC,
        ): TodayLogs {
            val live = LogHistory.collapse(records).map { it.record }.filter { !it.isDeleted }
            fun day(r: LogRecord) = Instant.ofEpochMilli(r.ts).atZone(zone).toLocalDate()
            val todays = live.filter { day(it) == today }

            // water
            val waterRecs = live.filter { it.payload is Water }
            val wToday = waterRecs.filter { day(it) == today }
            val last7 = (6 downTo 0).map { back -> val d = today.minusDays(back.toLong()); waterRecs.filter { day(it) == d }.sumOf { (it.payload as Water).ml } }
            val water = WaterDay(wToday.sumOf { (it.payload as Water).ml }, waterGoalMl, wToday.size, wToday.maxOfOrNull { it.ts }, last7)

            // weight + BMI
            val wRecs = live.filter { it.payload is Weight && !day(it).isAfter(today) }.sortedBy { it.ts }
            val weight = wRecs.lastOrNull()?.let { last ->
                val lastDay = day(last)
                val target = lastDay.minusDays(7)
                val prior = wRecs.filter { val d = day(it); !d.isAfter(lastDay.minusDays(4)) && !d.isBefore(lastDay.minusDays(14)) }
                    .minByOrNull { kotlin.math.abs(day(it).toEpochDay() - target.toEpochDay()) }
                val series = wRecs.filter { !day(it).isBefore(today.minusDays(29)) }.groupBy { day(it) }.toSortedMap().values.map { (it.last().payload as Weight).kg }
                WeightNow((last.payload as Weight).kg, last.ts, prior?.let { (last.payload as Weight).kg - (it.payload as Weight).kg }, series,
                    bmiInputs?.bmi(bmiCutoffs) ?: Bmi.fromRecords(live + listOfNotNull(extraHeight), bmiCutoffs))
            }
            val bmi = bmiInputs?.bmi(bmiCutoffs) ?: weight?.bmi

            // meals
            val mealRecs = todays.filter { it.payload is Meal }.sortedBy { it.ts }
            val entries = mealRecs.map { r ->
                val m = r.payload as Meal
                MealEntry(m.mealType, m.items.joinToString(", ") { it.name }.ifBlank { mealLabel(m.mealType) }, m.effectiveTotals.kcal, r.ts)
            }
            fun sum(f: (Meal) -> Double?) = mealRecs.mapNotNull { f(it.payload as Meal) }.takeIf { it.isNotEmpty() }?.sum()
            val meals = MealsDay(entries, sum { it.effectiveTotals.kcal }, sum { it.effectiveTotals.proteinG }, sum { it.effectiveTotals.carbsG }, sum { it.effectiveTotals.fatG })

            // single latest readings
            fun <T> latest(cls: Class<T>, maxAgeDays: Long): Reading<T>? = live.filter { cls.isInstance(it.payload) && !day(it).isBefore(today.minusDays(maxAgeDays)) && !day(it).isAfter(today) }
                .maxByOrNull { it.ts }?.let { Reading(cls.cast(it.payload), it.ts) }
            val bp = latest(Bp::class.java, 30)
            val ecg = latest(Ecg::class.java, 90)
            val checkin = latest(CheckIn::class.java, 0)

            // supplements: scheduled doses due today vs ticked
            val dueScheds = schedules.filter { it.dueOn(today) }
            val doses = todays.filter { it.payload is Supplement }.map { it.payload as Supplement }
            var due = 0; var taken = 0; var skipped = 0
            val open = mutableListOf<String>()
            dueScheds.forEach { s ->
                val n = s.times.size.coerceAtLeast(1)
                val mine = doses.filter { it.scheduleId == s.id }
                val t = mine.count { it.status == DoseStatus.TAKEN }.coerceAtMost(n)
                val k = mine.count { it.status == DoseStatus.SKIPPED }.coerceAtMost(n - t)
                due += n; taken += t; skipped += k
                if (t + k < n) open += s.name
            }
            // unscheduled doses still count as taken (no due count to compare against)
            val adHoc = doses.filter { d -> d.status == DoseStatus.TAKEN && dueScheds.none { it.id == d.scheduleId } }.size
            val supplements = SupplementsDay(due, taken + adHoc, skipped, schedules.any { it.active }, open)

            val summary = if (med.isEmpty()) null else MedStats.summary(med, today, zone)
            val hour = Instant.ofEpochMilli(now).atZone(zone).toLocalTime()
            return TodayLogs(today, water, weight, meals, bp, supplements, checkin, ecg, summary, suggestMode(hour, recovery),
                med.filter { it.qualifies }.maxByOrNull { it.endMs }, bmi, bmiInputs, units)
        }

        /** Evening -> sleep wind-down; low recovery -> Recovery; morning -> Focus; otherwise Calm. */
        fun suggestMode(t: LocalTime, recovery: Int?): MedMode = when {
            t.hour >= 21 || t.hour < 4 -> MedMode.SLEEP
            recovery != null && recovery < 34 -> MedMode.RECOVERY
            t.hour in 5..11 -> MedMode.FOCUS
            else -> MedMode.CALM
        }

        fun mealLabel(t: MealType) = when (t) {
            MealType.BREAKFAST -> "Breakfast"; MealType.LUNCH -> "Lunch"; MealType.DINNER -> "Dinner"; MealType.SNACK -> "Snack"; MealType.UNKNOWN -> "Meal"
        }
    }
}
