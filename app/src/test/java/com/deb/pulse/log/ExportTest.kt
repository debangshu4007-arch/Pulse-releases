package com.deb.pulse.log

import com.deb.pulse.log.LogFixtures.IST
import com.deb.pulse.log.LogFixtures.T0
import com.deb.pulse.log.LogFixtures.full
import com.deb.pulse.log.LogFixtures.rec
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ExportTest {
    private val recs = full.mapIndexed { i, p -> rec(p, T0 + i * 60_000L) }

    @Test fun csvCellEscaping() {
        assertEquals("plain", Csv.cell("plain"))
        assertEquals("\"a,b\"", Csv.cell("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", Csv.cell("say \"hi\""))
        assertEquals("\"two\nlines\"", Csv.cell("two\nlines"))
        assertEquals("\"cr\rhere\"", Csv.cell("cr\rhere"))
        assertEquals("\" padded \"", Csv.cell(" padded "))
        assertEquals("", Csv.cell(null))
        assertEquals("", Csv.cell(""))
        assertEquals("पनीर 🍛", Csv.cell("पनीर 🍛"))
    }

    @Test fun csvFormulaInjectionGuard() {
        assertEquals("'=HYPERLINK(\"x\")".let { "\"" + it.replace("\"", "\"\"") + "\"" }, Csv.cell("=HYPERLINK(\"x\")"))
        assertEquals("'+1", Csv.cell("+1")); assertEquals("'-2", Csv.cell("-2")); assertEquals("'@a", Csv.cell("@a"))
        assertEquals("-2", Csv.cell("-2", guardFormula = false))
    }

    @Test fun csvNumbers() {
        assertEquals("72.4", Csv.num(72.4)); assertEquals("100", Csv.num(100.0)); assertEquals("0.001", Csv.num(0.001))
        assertEquals("12345678.9", Csv.num(12345678.9)); assertEquals("-3.5", Csv.num(-3.5))
        assertEquals("", Csv.num(null as Double?)); assertEquals("", Csv.num(Double.NaN)); assertEquals("7", Csv.num(7L))
    }

    @Test fun csvParseRoundTrip() {
        val nasty = listOf("a,b", "q\"uote", "multi\r\nline", " sp ", "", "ok", "पनीर")
        val text = Csv.row(nasty.map { Csv.cell(it, guardFormula = false) }) + Csv.row(listOf("1", "2"))
        assertEquals(listOf(nasty, listOf("1", "2")), Csv.parse(text))
    }

    @Test fun logsCsvShape() {
        val csv = LogExport.logsCsv(recs, IST)
        assertTrue(csv.endsWith("\r\n"))
        val rows = Csv.parse(csv)
        assertEquals(LogExport.LOGS_HEADER, rows[0])
        assertEquals(1 + recs.size, rows.size)
        rows.forEach { assertEquals(LogExport.LOGS_HEADER.size, it.size) }
        val byMetric = rows.drop(1).associateBy { it[1] }
        val w = byMetric.getValue("WEIGHT")
        assertEquals("72.4", w[8]); assertEquals("kg", w[9]); assertEquals("72.4 kg, 18.5% fat", w[10])
        assertEquals("2026-10-28T12:32:00+05:30", w[4])
        assertEquals("MANUAL", w[2]); assertEquals("Pulse", w[3])
        // payload_json column decodes back to the payload
        assertEquals(full[2], LogCodec.decodePayload(w[15]).payload)
        assertEquals("122/81 mmHg, pulse 64", byMetric.getValue("BP")[10])
        assertEquals("Lunch: Dal tadka, Jeera rice, \"basmati\" (440 kcal)", byMetric.getValue("MEAL")[10])
        assertEquals("box breathing 10 min", byMetric.getValue("MINDFULNESS")[10])
        assertTrue(byMetric.getValue("MINDFULNESS")[5].isNotEmpty())  // end time present
        assertEquals("energy 4/5, stress 2/5, soreness 3/5, alcohol 1.5 u, caffeine 120 mg, tags travel jet_lag", byMetric.getValue("CHECKIN")[10])
        assertEquals("Vitamin D3 1000 IU taken", byMetric.getValue("SUPPLEMENT")[10])
    }

    @Test fun deletedExcludedByDefault() {
        val all = recs + rec(Water(100.0), T0, id = "gone").softDelete(T0)
        assertEquals(1 + recs.size, Csv.parse(LogExport.logsCsv(all, IST)).size)
        assertEquals(2 + recs.size, Csv.parse(LogExport.logsCsv(all, IST, includeDeleted = true)).size)
    }

    @Test fun mealItemsCsv() {
        val meals = listOf(rec(LogFixtures.fullMeal, id = "m1"), rec(Meal(MealType.SNACK, totals = MealTotals(kcal = 150.0)), T0 + 1, id = "m2"), rec(Water(1.0)))
        val rows = Csv.parse(LogExport.mealItemsCsv(meals, IST))
        assertEquals(LogExport.MEAL_HEADER, rows[0])
        assertEquals(4, rows.size)
        assertEquals("Jeera rice, \"basmati\"", rows[2][3]); assertEquals("210", rows[2][6])
        assertEquals(listOf("m2", "SNACK", "", "150"), listOf(rows[3][0], rows[3][2], rows[3][3], rows[3][6]))
        rows.forEach { assertEquals(LogExport.MEAL_HEADER.size, it.size) }
        assertEquals(setOf(LogExport.LOGS_CSV, LogExport.MEAL_ITEMS_CSV), LogExport.csvFiles(meals, IST).keys)
    }

    @Test fun jsonRoundTrip() {
        val sch = listOf(SupplementSchedule("s1", "Vitamin D3", dose = 1000.0, unit = "IU", times = listOf("09:00")))
        val withDeleted = recs + rec(Water(1.0), id = "del").softDelete(T0)
        val json = LogExport.toJson(withDeleted, sch, exportedAt = 42L)
        val o = JSONObject(json)
        assertEquals("pulse-logs", o.getString("format")); assertEquals(1, o.getInt("version"))
        val back = LogExport.fromJson(json)
        assertEquals(recs.sortedBy { it.ts }, back.records)
        assertEquals(sch, back.schedules); assertEquals(42L, back.exportedAt); assertEquals(0, back.skipped)
        assertEquals(withDeleted.size, LogExport.fromJson(LogExport.toJson(withDeleted, exportedAt = 1, includeDeleted = true)).records.size)
    }

    @Test fun jsonImportSkipsBadRecordsAndRejectsForeignFiles() {
        val o = JSONObject(LogExport.toJson(recs.take(2), exportedAt = 1))
        o.getJSONArray("records").put(JSONObject().put("id", "broken"))
        val b = LogExport.fromJson(o.toString())
        assertEquals(2, b.records.size); assertEquals(1, b.skipped)
        listOf("{}", "[]", "garbage", """{"format":"pulse-backup","version":1}""", """{"format":"pulse-logs","version":99}""").forEach {
            try { LogExport.fromJson(it); fail(it) } catch (e: LogCodecException) { /* ok */ }
        }
    }
}
