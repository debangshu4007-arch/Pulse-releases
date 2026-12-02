package com.deb.pulse.ui.log

import com.deb.pulse.log.BodyFat
import com.deb.pulse.log.BodyPosition
import com.deb.pulse.log.Bp
import com.deb.pulse.log.BpLocation
import com.deb.pulse.log.Catalogue
import com.deb.pulse.log.CheckIn
import com.deb.pulse.log.DayAggregate
import com.deb.pulse.log.DoseStatus
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.Height
import com.deb.pulse.log.LogPayload
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.Meal
import com.deb.pulse.log.MealType
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.Mindfulness
import com.deb.pulse.log.Supplement
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.log.Units
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import java.time.LocalDate
import java.time.ZoneId

/** Display text for log entries (pure; shared by history rows, sheets and, if wanted, Today cards). */
object LogText {
    /** Big number + unit for one entry, in the user's units. */
    fun value(p: LogPayload, units: UnitSystem): Pair<String, String> = when (p) {
        is Water -> if (units == UnitSystem.IMPERIAL) LogFmt.num(Units.mlToOz(p.ml), 1) to "fl oz" else LogFmt.num(p.ml) to "ml"
        is Weight -> if (units == UnitSystem.IMPERIAL) LogFmt.fixed(Units.kgToLb(p.kg), 1) to "lb" else LogFmt.fixed(p.kg, 1) to "kg"
        is Height -> if (units == UnitSystem.IMPERIAL) Units.formatLength(p.cm, Units.lengthUnit(units)) to "" else LogFmt.num(p.cm, 1) to "cm"
        is BodyFat -> LogFmt.fixed(p.pct, 1) to "%"
        is Bp -> "${p.sys}/${p.dia}" to "mmHg"
        is Meal -> LogFmt.grouped(p.effectiveTotals.kcal) to "kcal"
        is Ecg -> (p.vendorResult ?: "ECG") to ""
        is Supplement -> p.name to ""
        is CheckIn -> (p.energy?.let { "Energy $it/5" } ?: "Check-in") to ""
        is Mindfulness -> LogFmt.num(p.minutes) to "min"
    }

    fun mealType(t: MealType): String = when (t) {
        MealType.BREAKFAST -> "Breakfast"; MealType.LUNCH -> "Lunch"; MealType.DINNER -> "Dinner"; MealType.SNACK -> "Snack"; MealType.UNKNOWN -> "Meal"
    }
    fun position(p: BodyPosition?): String? = when (p) {
        BodyPosition.SITTING_DOWN -> "Sitting"; BodyPosition.STANDING_UP -> "Standing"; BodyPosition.LYING_DOWN -> "Lying"; BodyPosition.RECLINING -> "Reclining"; else -> null
    }
    fun arm(l: BpLocation?): String? = when (l) {
        BpLocation.LEFT_UPPER_ARM -> "Left arm"; BpLocation.RIGHT_UPPER_ARM -> "Right arm"; BpLocation.LEFT_WRIST -> "Left wrist"; BpLocation.RIGHT_WRIST -> "Right wrist"; else -> null
    }

    /** One quiet line under the value. */
    fun detail(p: LogPayload): String = when (p) {
        is Water -> p.beverage?.let { LogFmt.tag(it) } ?: "Water"
        is Weight -> listOfNotNull(p.bodyFatPct?.let { "Body fat ${LogFmt.num(it, 1)}%" }, p.waterPct?.let { "Water ${LogFmt.num(it, 1)}%" }).joinToString(" · ").ifEmpty { "Weight" }
        is Height -> "Height"
        is BodyFat -> "Body fat"
        is Bp -> listOfNotNull(p.pulse?.let { "Pulse $it" }, position(p.position), arm(p.arm)).joinToString(" · ").ifEmpty { "Blood pressure" }
        is Meal -> {
            val t = p.effectiveTotals
            val macros = listOfNotNull(t.proteinG?.let { "P ${LogFmt.num(it)}" }, t.carbsG?.let { "C ${LogFmt.num(it)}" }, t.fatG?.let { "F ${LogFmt.num(it)}" }).joinToString(" ")
            listOf(mealType(p.mealType), p.items.size.let { if (it == 1) p.items.first().name else "$it items" }, macros).filter { it.isNotEmpty() }.joinToString(" · ")
        }
        is Ecg -> listOfNotNull(p.device, p.avgHr?.let { "$it bpm" }, p.attachmentIds.size.takeIf { it > 0 }?.let { if (it == 1) "1 file" else "$it files" }).joinToString(" · ").ifEmpty { "Result" }
        is Supplement -> listOfNotNull(if (p.status == DoseStatus.TAKEN) "Taken" else "Skipped", p.dose?.let { "${LogFmt.num(it, 1)} ${p.unit.orEmpty()}".trim() }).joinToString(" · ")
        is CheckIn -> listOfNotNull(p.stress?.let { "Stress $it/5" }, p.soreness?.let { "Soreness $it/5" }, p.alcoholUnits?.let { "${LogFmt.num(it, 1)} drinks" },
            p.caffeineMg?.let { "${LogFmt.num(it)} mg caffeine" }).plus(p.tags.map { LogFmt.tag(it) }).joinToString(" · ").ifEmpty { "Check-in" }
        is Mindfulness -> p.mode.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() } + if (p.completed) "" else " · ended early"
    }

    /** Day roll-up per the catalogue aggregate: water/meals sum, the rest latest; null when it isn't meaningful. */
    fun dayTotal(key: MetricKey, records: List<LogRecord>, units: UnitSystem): String? {
        if (records.isEmpty()) return null
        return when (Catalogue.of(key).display.aggregate) {
            DayAggregate.SUM -> when (key) {
                MetricKey.WATER -> Units.formatVolume(records.sumOf { (it.payload as? Water)?.ml ?: 0.0 }, Units.volumeUnit(units))
                MetricKey.MEAL -> "${LogFmt.grouped(records.sumOf { (it.payload as? Meal)?.effectiveTotals?.kcal ?: 0.0 })} kcal"
                MetricKey.MINDFULNESS -> "${LogFmt.num(records.sumOf { (it.payload as? Mindfulness)?.minutes ?: 0.0 })} min"
                else -> null
            }
            DayAggregate.COUNT -> if (records.size == 1) "1 entry" else "${records.size} entries"
            else -> null
        }
    }

    /** Hero number for a history page: today's sum for SUM metrics, else the latest entry. */
    fun hero(key: MetricKey, records: List<LogRecord>, units: UnitSystem, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Triple<String, String, String> {
        val agg = Catalogue.of(key).display.aggregate
        if (agg == DayAggregate.SUM) {
            val todays = records.filter { it.localDate(zone) == today }
            return when (key) {
                MetricKey.WATER -> {
                    val ml = todays.sumOf { (it.payload as? Water)?.ml ?: 0.0 }
                    if (units == UnitSystem.IMPERIAL) Triple(LogFmt.num(Units.mlToOz(ml), 1), "fl oz", "today") else
                        if (ml >= 1000) Triple(LogFmt.fixed(ml / 1000, 2), "L", "today") else Triple(LogFmt.num(ml), "ml", "today")
                }
                MetricKey.MEAL -> Triple(LogFmt.grouped(todays.sumOf { (it.payload as? Meal)?.effectiveTotals?.kcal ?: 0.0 }), "kcal", "today")
                else -> Triple(LogFmt.num(todays.sumOf { (it.payload as? Mindfulness)?.minutes ?: 0.0 }), "min", "today")
            }
        }
        val last = records.maxByOrNull { it.ts } ?: return Triple("—", "", "no entries yet")
        val (v, u) = value(last.payload, units)
        return Triple(v, u, "latest")
    }

    /** Values for the hero sparkline: daily (sum or latest) over the last [days] days that have data, oldest first. */
    fun trend(key: MetricKey, records: List<LogRecord>, zone: ZoneId = ZoneId.systemDefault(), days: Int = 30): List<Double> {
        val byDay = records.groupBy { it.localDate(zone) }.toSortedMap()
        val sum = Catalogue.of(key).display.aggregate == DayAggregate.SUM
        return byDay.entries.toList().takeLast(days).mapNotNull { (_, rs) ->
            if (sum) rs.sumOf { it.value ?: 0.0 } else rs.maxByOrNull { it.ts }?.value
        }
    }
}
