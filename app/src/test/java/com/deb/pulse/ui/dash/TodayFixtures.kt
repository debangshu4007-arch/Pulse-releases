package com.deb.pulse.ui.dash

import com.deb.pulse.log.Bp
import com.deb.pulse.log.CheckIn
import com.deb.pulse.log.DoseStatus
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.Height
import com.deb.pulse.log.LogPayload
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.Meal
import com.deb.pulse.log.MealItem
import com.deb.pulse.log.MealType
import com.deb.pulse.log.Supplement
import com.deb.pulse.log.SupplementSchedule
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import com.deb.pulse.med.MedEntry
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.MedScript
import java.time.LocalDate
import java.time.ZoneId

/** A realistic day of logs for Today (JVM tests + V09RenderTodayDash). */
object TodayFixtures {
    fun at(day: LocalDate, h: Int, m: Int, zone: ZoneId) = day.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private var n = 0
    private fun r(p: LogPayload, ts: Long): LogRecord = LogRecords.create(p, ts, ts, id = "fx-${n++}")

    fun records(today: LocalDate, zone: ZoneId): List<LogRecord> {
        val out = mutableListOf<LogRecord>()
        // water: today 1.5 L in 5 drinks; previous days varied
        listOf(8 to 10, 10 to 30, 12 to 45, 15 to 0, 17 to 20).forEachIndexed { i, (h, m) -> out += r(Water(if (i == 0) 500.0 else 250.0), at(today, h, m, zone)) }
        listOf(2100.0, 1800.0, 2600.0, 1200.0, 2300.0, 1900.0).forEachIndexed { i, ml -> out += r(Water(ml), at(today.minusDays(6L - i), 13, 0, zone)) }
        // weight: a slow cut over 3 weeks, height once
        (0..20 step 3).forEach { back -> out += r(Weight(73.4 - (20 - back) * 0.05), at(today.minusDays(back.toLong()), 7, 30, zone)) }
        out += r(Height(178.0), at(today.minusDays(40), 9, 0, zone))
        // meals
        out += r(Meal(MealType.BREAKFAST, listOf(MealItem("Masala oats", kcal = 320.0, proteinG = 12.0, carbsG = 52.0, fatG = 7.0), MealItem("Banana", kcal = 105.0, proteinG = 1.3, carbsG = 27.0, fatG = 0.4))), at(today, 8, 20, zone))
        out += r(Meal(MealType.LUNCH, listOf(MealItem("Dal", kcal = 230.0, proteinG = 14.0, carbsG = 30.0, fatG = 6.0), MealItem("Jeera rice", kcal = 260.0, proteinG = 5.0, carbsG = 52.0, fatG = 4.0), MealItem("Paneer tikka", kcal = 340.0, proteinG = 22.0, carbsG = 8.0, fatG = 24.0))), at(today, 13, 10, zone))
        out += r(Meal(MealType.SNACK, listOf(MealItem("Greek yogurt", kcal = 150.0, proteinG = 15.0, carbsG = 9.0, fatG = 5.0))), at(today, 16, 40, zone))
        out += r(Bp(118, 76, 61), at(today, 7, 40, zone))
        out += r(Ecg("Pixel Watch", "Sinus rhythm", 62), at(today.minusDays(3), 21, 5, zone))
        out += r(CheckIn(energy = 4, stress = 2, soreness = 3, tags = listOf("big_day")), at(today, 9, 0, zone))
        out += r(Supplement("Vitamin D3", dose = 1000.0, unit = "IU", status = DoseStatus.TAKEN, scheduleId = "s1"), at(today, 8, 30, zone))
        out += r(Supplement("Creatine", dose = 5.0, unit = "g", status = DoseStatus.TAKEN, scheduleId = "s2"), at(today, 8, 31, zone))
        return out
    }

    val schedules = listOf(
        SupplementSchedule("s1", "Vitamin D3", dose = 1000.0, unit = "IU", times = listOf("08:30")),
        SupplementSchedule("s2", "Creatine", dose = 5.0, unit = "g", times = listOf("08:30")),
        SupplementSchedule("s3", "Magnesium", dose = 200.0, unit = "mg", times = listOf("22:00")),
    )

    fun med(today: LocalDate, zone: ZoneId): List<MedEntry> = (0..4).map { back ->
        val end = at(today.minusDays(back.toLong()), 7, 15, zone)
        MedEntry("m$back", end - 600_000, end, if (back % 2 == 0) MedMode.CALM else MedMode.FOCUS, 600, if (back == 2) 420 else 600, "Morning", MedScript.Source.OFFLINE)
    } + MedEntry("old", at(today.minusDays(9), 7, 0, zone) - 300_000, at(today.minusDays(9), 7, 0, zone), MedMode.BOX, 300, 300, "Box", MedScript.Source.OFFLINE)

    fun logs(today: LocalDate, zone: ZoneId, hour: Int = 18) =
        TodayLogs.from(records(today, zone), schedules, med(today, zone), today, zone, now = at(today, hour, 0, zone), recovery = 75)
}
