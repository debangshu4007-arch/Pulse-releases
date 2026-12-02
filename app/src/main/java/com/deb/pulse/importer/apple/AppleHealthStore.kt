package com.deb.pulse.importer.apple

import android.content.Context
import com.deb.pulse.data.InputsStore
import com.deb.pulse.score.CachedDay
import com.deb.pulse.score.DailyInputs
import com.deb.pulse.score.Timed
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate

/** Import summary kept with the data (Settings › Import shows it). */
data class AppleImportMeta(
    val importedAt: Long,
    val days: Int,
    val workouts: Int,
    val first: LocalDate?,
    val last: LocalDate?,
    val counts: Map<String, Long>,
    val sources: List<String>,
)

/**
 * v1.1 Apple Health import store: one file of day inputs (JSON lines, the hc_days day codec) plus workouts, body
 * readings and SDNN, under files/imports/apple-health/. Re-importing the same export replaces each day it covers
 * (so nothing doubles); workouts are de-duplicated by start/end/type. Health Connect always wins: the imported day
 * only fills fields Health Connect left empty ([fill]).
 */
object AppleHealthStore {
    @Volatile private var cache: Pair<Long, Map<LocalDate, DailyInputs>>? = null

    fun dir(ctx: Context) = File(ctx.filesDir, "imports/apple-health").apply { mkdirs() }
    private fun daysFile(ctx: Context) = File(dir(ctx), "days.jsonl")
    private fun extrasFile(ctx: Context) = File(dir(ctx), "extras.json")
    private fun metaFile(ctx: Context) = File(dir(ctx), "meta.json")

    /** Changes whenever an import (or a delete) lands; the refresher rescoring keys on it. */
    fun stamp(ctx: Context): Long = metaFile(ctx).takeIf { it.exists() }?.lastModified() ?: 0L

    fun meta(ctx: Context): AppleImportMeta? = runCatching {
        val o = JSONObject(metaFile(ctx).readText())
        AppleImportMeta(o.getLong("importedAt"), o.getInt("days"), o.getInt("workouts"),
            o.optString("first").takeIf { it.isNotBlank() }?.let(LocalDate::parse), o.optString("last").takeIf { it.isNotBlank() }?.let(LocalDate::parse),
            o.optJSONObject("counts")?.let { c -> c.keys().asSequence().associateWith { c.getLong(it) } }.orEmpty(),
            o.optJSONArray("sources")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty())
    }.getOrNull()

    fun days(ctx: Context): Map<LocalDate, DailyInputs> {
        val st = stamp(ctx)
        cache?.let { if (it.first == st) return it.second }
        val f = daysFile(ctx)
        val m = if (!f.exists()) emptyMap() else f.useLines { lines ->
            lines.filter { it.isNotBlank() }.mapNotNull { runCatching { InputsStore.decodeDayJson(it).inputs }.getOrNull() }.associateBy { it.date }
        }
        cache = st to m
        return m
    }

    fun firstDay(ctx: Context): LocalDate? = days(ctx).keys.minOrNull()

    /** Writes [r] merged over what an earlier import stored (same day → the new import's day). Returns the meta. */
    fun save(ctx: Context, r: AppleImportResult): AppleImportMeta {
        val merged = days(ctx).toMutableMap()
        r.days.forEach { merged[it.inputs.date] = it.inputs }
        val tmp = File(dir(ctx), "days.jsonl.tmp")
        tmp.bufferedWriter().use { w -> merged.toSortedMap().values.forEach { d -> w.write(InputsStore.encodeDayJson(CachedDay(d, true))); w.newLine() } }
        tmp.renameTo(daysFile(ctx))
        val old = runCatching { JSONObject(extrasFile(ctx).readText()) }.getOrNull()
        val ws = LinkedHashMap<String, JSONObject>()
        old?.optJSONArray("workouts")?.let { a -> for (i in 0 until a.length()) a.getJSONObject(i).let { ws[it.getString("key")] = it } }
        r.workouts.forEach { w ->
            ws[w.key] = JSONObject().put("key", w.key).put("start", w.start.toEpochMilli()).put("end", w.end.toEpochMilli()).put("type", w.hcType)
                .put("title", w.title).put("kcal", w.kcal ?: JSONObject.NULL).put("km", w.distanceKm ?: JSONObject.NULL).put("source", w.source)
        }
        fun series(list: List<Timed>, prev: JSONArray?): JSONArray {
            val m = sortedMapOf<Long, Double>()
            prev?.let { a -> for (i in 0 until a.length()) a.getJSONArray(i).let { m[it.getLong(0)] = it.getDouble(1) } }
            list.forEach { m[it.time.toEpochMilli()] = it.value }
            return JSONArray().apply { m.forEach { (t, v) -> put(JSONArray().put(t).put(v)) } }
        }
        val body = JSONObject()
        AppleType.entries.forEach { t ->
            val prev = old?.optJSONObject("body")?.optJSONArray(t.name)
            val cur = r.body[t].orEmpty()
            if (prev != null || cur.isNotEmpty()) body.put(t.name, series(cur, prev))
        }
        extrasFile(ctx).writeText(JSONObject().put("workouts", JSONArray(ws.values.toList())).put("body", body)
            .put("hrvSdnn", series(r.hrvSdnn, old?.optJSONArray("hrvSdnn"))).toString())
        val meta = AppleImportMeta(System.currentTimeMillis(), merged.size, ws.size, merged.keys.minOrNull(), merged.keys.maxOrNull(),
            r.counts.mapKeys { it.key.name }, r.sources.sorted())
        metaFile(ctx).writeText(JSONObject().put("importedAt", meta.importedAt).put("days", meta.days).put("workouts", meta.workouts)
            .put("first", meta.first?.toString() ?: "").put("last", meta.last?.toString() ?: "")
            .put("counts", JSONObject(meta.counts)).put("sources", JSONArray(meta.sources)).toString())
        cache = null
        return meta
    }

    /** Body series imported (weight kg, height m, body fat %, lean kg, VO2 max) for other screens (BMI height fallback). */
    fun body(ctx: Context, t: AppleType): List<Timed> = runCatching {
        val a = JSONObject(extrasFile(ctx).readText()).getJSONObject("body").getJSONArray(t.name)
        (0 until a.length()).map { a.getJSONArray(it).let { x -> Timed(Instant.ofEpochMilli(x.getLong(0)), x.getDouble(1)) } }
    }.getOrDefault(emptyList())

    /** v1.3: imported workouts (History shows them via [AppleHealthLink.sessions]). */
    fun workouts(ctx: Context): List<ImportedWorkout> =
        runCatching { AppleHealthLink.parseWorkouts(extrasFile(ctx).readText()) }.getOrDefault(emptyList())

    fun clear(ctx: Context) { dir(ctx).deleteRecursively(); cache = null }

    /**
     * Field-wise fill of a Health Connect day with an imported day (pure, tested): Health Connect values always win;
     * the import supplies only what is missing. Strain and the HR aggregates travel together from one source.
     */
    fun fill(hc: DailyInputs?, apple: DailyInputs?): DailyInputs? {
        if (apple == null) return hc
        if (hc == null) return apple
        val hcHr = (hc.strain?.coverageMin ?: 0.0) > 0 || hc.hrDayAvg != null
        return hc.copy(
            sleep = hc.sleep ?: apple.sleep,
            restingHr = hc.restingHr ?: apple.restingHr,
            restingHrEstimated = if (hc.restingHr != null) hc.restingHrEstimated else apple.restingHrEstimated,
            hrvRmssd = hc.hrvRmssd ?: apple.hrvRmssd,
            respRate = hc.respRate ?: apple.respRate,
            spo2 = hc.spo2 ?: apple.spo2,
            steps = hc.steps?.takeIf { it > 0 } ?: apple.steps ?: hc.steps,
            activeKcal = hc.activeKcal ?: apple.activeKcal,
            totalKcal = hc.totalKcal ?: apple.totalKcal,
            exerciseMin = hc.exerciseMin ?: apple.exerciseMin,
            strain = if (hcHr) hc.strain else apple.strain ?: hc.strain,
            hrDayAvg = if (hcHr) hc.hrDayAvg else apple.hrDayAvg,
            hrDayMin = if (hcHr) hc.hrDayMin else apple.hrDayMin,
            hrDayMax = if (hcHr) hc.hrDayMax else apple.hrDayMax,
        )
    }
}
