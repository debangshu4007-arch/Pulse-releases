package com.deb.pulse.log

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** RFC 4180 CSV writer pieces: CRLF rows, quoting on `,` `"` CR LF or edge spaces, quotes doubled. */
object Csv {
    const val EOL = "\r\n"

    /** Escape one cell. Text cells starting with = + - @ TAB CR get a leading `'` so spreadsheets don't run them. */
    fun cell(raw: String?, guardFormula: Boolean = true): String {
        if (raw == null) return ""
        var s = raw
        if (guardFormula && s.isNotEmpty() && s[0] in "=+-@\t\r") s = "'$s"
        val needsQuote = s.any { it == ',' || it == '"' || it == '\n' || it == '\r' } || (s.isNotEmpty() && (s.first() == ' ' || s.last() == ' '))
        return if (needsQuote) "\"" + s.replace("\"", "\"\"") + "\"" else s
    }

    /** Plain decimal, no exponent, no trailing zeros ("72.4", "100", "0.001"); blank for null / non-finite. */
    fun num(v: Double?): String = if (v == null || !v.isFinite()) "" else BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()
    fun num(v: Long?): String = v?.toString() ?: ""
    fun num(v: Int?): String = v?.toString() ?: ""

    /** One row from already-escaped cells. */
    fun row(cells: List<String>): String = cells.joinToString(",") + EOL

    /** Header + rows (cells already escaped). */
    fun table(header: List<String>, rows: List<List<String>>): String =
        buildString { append(row(header.map { cell(it) })); rows.forEach { append(row(it)) } }

    /** Minimal RFC 4180 parser (used by tests and any future import). */
    fun parse(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>(); var row = mutableListOf<String>(); val cur = StringBuilder()
        var i = 0; var inQ = false
        while (i < text.length) {
            val c = text[i]
            if (inQ) {
                if (c == '"') { if (i + 1 < text.length && text[i + 1] == '"') { cur.append('"'); i++ } else inQ = false } else cur.append(c)
            } else when (c) {
                '"' -> inQ = true
                ',' -> { row += cur.toString(); cur.clear() }
                '\r' -> {}
                '\n' -> { row += cur.toString(); cur.clear(); rows += row; row = mutableListOf() }
                else -> cur.append(c)
            }
            i++
        }
        if (cur.isNotEmpty() || row.isNotEmpty()) { row += cur.toString(); rows += row }
        return rows
    }
}

/** Contents of a logs export/backup file. [skipped] = records that failed to decode on import. */
data class LogBundle(
    val records: List<LogRecord>,
    val schedules: List<SupplementSchedule> = emptyList(),
    val exportedAt: Long = 0,
    val skipped: Int = 0,
    /** v1.0.1: the meal plan history (Drive backup); null = a file from before 1.0.1 / no plan. */
    val mealPlan: PlanHistory? = null,
)

/**
 * Export of logs as JSON (lossless, re-importable, format `pulse-logs`) and CSV (for spreadsheets). The zip, the
 * attachments and delete-all live in data-controls (`data/ExportAll.kt`); this file is pure.
 * CSV is metric (canonical units), times as local ISO-8601 with the entry's own offset plus UTC epoch ms.
 */
object LogExport {
    const val FORMAT = "pulse-logs"
    const val VERSION = 1
    const val LOGS_CSV = "logs.csv"
    const val MEAL_ITEMS_CSV = "meal_items.csv"
    const val LOGS_JSON = "logs.json"

    val LOGS_HEADER = listOf(
        "id", "metric", "source", "source_name", "start_local", "end_local", "start_utc_ms", "end_utc_ms", "value", "unit",
        "summary", "notes", "confidence", "created_utc", "updated_utc", "payload_json",
    )
    val MEAL_HEADER = listOf(
        "record_id", "start_local", "meal_type", "item", "portion", "grams", "kcal", "protein_g", "carbs_g", "fat_g", "fiber_g",
        "sugar_g", "sodium_mg", "confidence", "source",
    )

    private val LOCAL = DateTimeFormatter.ISO_OFFSET_DATE_TIME
    private fun local(ms: Long, r: LogRecord, zone: ZoneId) = LOCAL.format(Instant.ofEpochMilli(ms).truncatedTo(ChronoUnit.SECONDS).atZone(r.zone(zone)))
    private fun utc(ms: Long) = DateTimeFormatter.ISO_INSTANT.format(Instant.ofEpochMilli(ms))

    fun toJson(records: List<LogRecord>, schedules: List<SupplementSchedule> = emptyList(), exportedAt: Long, includeDeleted: Boolean = false,
               mealPlan: PlanHistory? = null): String =
        JSONObject().put("format", FORMAT).put("version", VERSION).put("payloadVersion", LogCodec.PAYLOAD_VERSION).put("exportedAt", exportedAt)
            .put("records", JSONArray().apply { sorted(records, includeDeleted).forEach { put(LogCodec.recordToJson(it)) } })
            .put("schedules", JSONArray().apply { schedules.forEach { put(LogCodec.scheduleToJson(it)) } })
            // v1.0.1: the meal plan rides in the logs file (older Pulse versions ignore the extra key)
            .also { o -> if (mealPlan != null && mealPlan.entries.isNotEmpty()) o.put("mealPlan", JSONArray(mealPlan.encode())) }
            .toString(2)

    /** Parse a `pulse-logs` file. Bad records are skipped and counted; a wrong format or newer version throws. */
    fun fromJson(json: String): LogBundle {
        val o = try { JSONObject(json) } catch (e: Exception) { throw LogCodecException("not a JSON file", e) }
        if (o.optString("format") != FORMAT) throw LogCodecException("not a Pulse logs export")
        if (o.optInt("version", 0) > VERSION) throw LogCodecException("export is from a newer Pulse (version ${o.optInt("version")})")
        var skipped = 0
        val recs = o.optJSONArray("records")?.let { a ->
            (0 until a.length()).mapNotNull { i -> try { LogCodec.recordFromJson(a.getJSONObject(i)) } catch (e: Exception) { skipped++; null } }
        } ?: emptyList()
        val sch = o.optJSONArray("schedules")?.let { a ->
            (0 until a.length()).mapNotNull { i -> try { LogCodec.scheduleFromJson(a.getJSONObject(i)) } catch (e: Exception) { skipped++; null } }
        } ?: emptyList()
        val plan = o.optJSONArray("mealPlan")?.let { PlanHistory.decode(it.toString()) }?.takeIf { it.entries.isNotEmpty() }
        return LogBundle(recs, sch, o.optLong("exportedAt", 0), skipped, plan)
    }

    private fun sorted(records: List<LogRecord>, includeDeleted: Boolean) =
        records.filter { includeDeleted || !it.isDeleted }.sortedWith(compareBy<LogRecord> { it.ts }.thenBy { it.id })

    /** logs.csv: one row per record. */
    fun logsCsv(records: List<LogRecord>, zone: ZoneId = ZoneId.systemDefault(), includeDeleted: Boolean = false): String =
        Csv.table(LOGS_HEADER, sorted(records, includeDeleted).map { r ->
            listOf(
                Csv.cell(r.id), Csv.cell(r.metricKey.name), Csv.cell(r.sourceType.name), Csv.cell(r.sourceName),
                Csv.cell(local(r.ts, r, zone)), Csv.cell(r.endTs?.let { local(it, r, zone) }), Csv.num(r.ts), Csv.num(r.endTs),
                Csv.num(r.value), Csv.cell(r.unit, guardFormula = false), Csv.cell(summary(r.payload)), Csv.cell(r.notes),
                Csv.num(r.confidence), Csv.cell(utc(r.createdAt)), Csv.cell(utc(r.updatedAt)),
                Csv.cell(LogCodec.encodePayload(r.payload, r.supersedes), guardFormula = false),
            )
        })

    /** meal_items.csv: one row per food (meals with no items get one totals row with an empty item). */
    fun mealItemsCsv(records: List<LogRecord>, zone: ZoneId = ZoneId.systemDefault(), includeDeleted: Boolean = false): String =
        Csv.table(MEAL_HEADER, sorted(records, includeDeleted).filter { it.payload is Meal }.flatMap { r ->
            val m = r.payload as Meal
            val base = listOf(Csv.cell(r.id), Csv.cell(local(r.ts, r, zone)), Csv.cell(m.mealType.name))
            if (m.items.isEmpty()) m.effectiveTotals.let { t ->
                listOf(base + listOf("", "", "", Csv.num(t.kcal), Csv.num(t.proteinG), Csv.num(t.carbsG), Csv.num(t.fatG), Csv.num(t.fiberG),
                    Csv.num(t.sugarG), Csv.num(t.sodiumMg), "", Csv.cell(r.sourceType.name)))
            } else m.items.map { i ->
                base + listOf(Csv.cell(i.name), Csv.cell(i.portion), Csv.num(i.grams), Csv.num(i.kcal), Csv.num(i.proteinG), Csv.num(i.carbsG),
                    Csv.num(i.fatG), Csv.num(i.fiberG), Csv.num(i.sugarG), Csv.num(i.sodiumMg), Csv.num(i.confidence), Csv.cell(r.sourceType.name))
            }
        })

    /** Every CSV file of the export by file name. */
    fun csvFiles(records: List<LogRecord>, zone: ZoneId = ZoneId.systemDefault()): Map<String, String> =
        linkedMapOf(LOGS_CSV to logsCsv(records, zone), MEAL_ITEMS_CSV to mealItemsCsv(records, zone))

    /** Human one-liner per payload (metric units). */
    fun summary(p: LogPayload): String {
        val n: (Double?) -> String = Csv::num
        return when (p) {
            is Meal -> {
                val names = p.items.joinToString(", ") { it.name }
                val kcal = p.effectiveTotals.kcal?.let { " (${n(Math.round(it).toDouble())} kcal)" } ?: ""
                p.mealType.name.lowercase().replaceFirstChar { it.uppercase() } + (if (names.isNotEmpty()) ": $names" else "") + kcal
            }
            is Water -> "${n(p.ml)} ml" + (p.beverage?.let { " $it" } ?: "")
            is Weight -> "${n(p.kg)} kg" + (p.bodyFatPct?.let { ", ${n(it)}% fat" } ?: "")
            is Height -> "${n(p.cm)} cm"
            is BodyFat -> "${n(p.pct)}%"
            is Bp -> "${p.sys}/${p.dia} mmHg" + (p.pulse?.let { ", pulse $it" } ?: "")
            is Ecg -> listOfNotNull(p.vendorResult, p.device, p.avgHr?.let { "$it bpm" }, p.attachmentIds.size.takeIf { it > 0 }?.let { "$it file(s)" })
                .joinToString(", ").ifEmpty { "ECG" }
            is Supplement -> listOfNotNull(p.name, p.dose?.let { n(it) + (p.unit?.let { u -> " $u" } ?: "") }, p.status.name.lowercase()).joinToString(" ")
            is CheckIn -> listOfNotNull(
                p.energy?.let { "energy $it/5" }, p.stress?.let { "stress $it/5" }, p.soreness?.let { "soreness $it/5" },
                p.illness?.takeIf { it }?.let { "ill" }, p.alcoholUnits?.let { "alcohol ${n(it)} u" }, p.caffeineMg?.let { "caffeine ${n(it)} mg" },
                p.tags.takeIf { it.isNotEmpty() }?.joinToString(" ", prefix = "tags ") { it },
            ).joinToString(", ")
            is Mindfulness -> "${p.mode.name.lowercase().replace('_', ' ')} ${n(p.minutes)} min" + if (p.completed) "" else " (ended early)"
        }
    }
}
