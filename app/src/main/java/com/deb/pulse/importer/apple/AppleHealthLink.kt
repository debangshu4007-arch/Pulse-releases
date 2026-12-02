package com.deb.pulse.importer.apple

import android.content.Context
import com.deb.pulse.log.LogHistory
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.Validate
import com.deb.pulse.log.Weight
import com.deb.pulse.score.Timed
import com.deb.pulse.train.Imported
import com.deb.pulse.train.ImportedSession
import com.deb.pulse.train.Workout
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/**
 * v1.3: the Apple Health import reaches the rest of the app.
 * - Imported workouts become [ImportedSession]s (History, Recent activities), minus any that another source or a
 *   Pulse workout already covers (same session from two devices: starts within 2 min, or overlaps ≥ 50 % of the
 *   shorter one).
 * - Imported body weights become Weight log entries (source "Apple Health", ids `imp:apple:weight:<ms>` so a re-import
 *   upserts), minus readings the log already has (same value within ±2 min, from any other source).
 * The mapping is pure (tested in AppleHealthLinkTest); [syncWeights] writes through LogStore.upsertImport, which never
 * resurrects a reading the user deleted and never touches an own row.
 */
object AppleHealthLink {
    const val SOURCE = "Apple Health"
    private const val PREFS = "apple_link"
    private const val K_WEIGHTS = "weights_stamp"

    // ------------------------------------------------------------------------------------------------ workouts

    /** extras.json → workouts (tolerant: a bad entry is skipped). */
    fun parseWorkouts(json: String): List<ImportedWorkout> {
        val a = JSONObject(json).optJSONArray("workouts") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            runCatching {
                val o = a.getJSONObject(i)
                ImportedWorkout(
                    Instant.ofEpochMilli(o.getLong("start")), Instant.ofEpochMilli(o.getLong("end")), o.optInt("type", 0),
                    o.optString("title").ifBlank { "Workout" },
                    o.optDouble("kcal").takeIf { !it.isNaN() }, o.optDouble("km").takeIf { !it.isNaN() && it > 0 },
                    o.optString("source"),
                )
            }.getOrNull()
        }
    }

    private fun overlapShare(s1: Long, e1: Long, s2: Long, e2: Long): Double {
        val ov = minOf(e1, e2) - maxOf(s1, s2)
        val shorter = minOf(e1 - s1, e2 - s2)
        return if (ov <= 0 || shorter <= 0) 0.0 else ov.toDouble() / shorter
    }

    /**
     * Imported workouts → History sessions, newest first. Dropped: zero-length ones, ones a session in [others]
     * (Health Connect / cloud timeline) or a Pulse workout in [pulse] already covers.
     */
    fun sessions(ws: List<ImportedWorkout>, others: List<ImportedSession> = emptyList(), pulse: List<Workout> = emptyList()): List<ImportedSession> {
        val live = pulse.filter { !it.deleted && it.endedAt != null }
        val out = mutableListOf<ImportedSession>()
        for (w in ws.sortedBy { it.start }) {
            val s = w.start.toEpochMilli(); val e = w.end.toEpochMilli()
            if (e <= s) continue
            val covered = others.any { o -> abs(o.start - s) <= Imported.NEAR_MIN * 60_000 && o.start < e && s < o.end || overlapShare(s, e, o.start, o.end) >= 0.5 } ||
                live.any { p -> overlapShare(s, e, p.startedAt, p.endedAt!!) >= 0.5 } ||
                out.any { o -> overlapShare(s, e, o.start, o.end) >= 0.5 }
            if (covered) continue
            out += ImportedSession(Imported.keyOf(s), w.title, s, e, SOURCE, hcType = w.hcType, kcal = w.kcal, km = w.distanceKm)
        }
        return out.sortedByDescending { it.start }
    }

    // ------------------------------------------------------------------------------------------------ weights

    fun weightRef(t: Instant) = "apple:weight:${t.toEpochMilli()}"

    /**
     * Imported weight readings → Weight log records to upsert. Skipped: values outside the log's valid range and
     * readings an entry from another source already has (same value ±0.05 kg within ±2 min). Readings with the same
     * timestamp collapse to one.
     */
    fun weightRecords(series: List<Timed>, existing: List<LogRecord>, zone: ZoneId, now: Long): List<LogRecord> {
        val others = existing.filter { it.metricKey == MetricKey.WEIGHT && !it.isDeleted && it.sourceType != SourceType.IMPORTED_APPLE }
        return series.distinctBy { it.time.toEpochMilli() }.mapNotNull { t ->
            val kg = Math.round(t.value * 100) / 100.0
            if (!kg.isFinite() || kg !in Validate.WEIGHT_KG) return@mapNotNull null
            val ms = t.time.toEpochMilli()
            if (ms > now + Validate.FUTURE_SLACK_MS || ms < Validate.MIN_TS) return@mapNotNull null
            val p = Weight(kg)
            if (others.any { abs(it.ts - ms) <= LogHistory.WINDOW_MS && LogHistory.sameReading(it.payload, p) }) return@mapNotNull null
            LogRecords.imported(p, ms, null, zone.rules.getOffset(t.time).totalSeconds, SourceType.IMPORTED_APPLE, weightRef(t.time), SOURCE, now)
        }
    }

    /**
     * Copies the imported weights into the Weight log once per import (keyed on the store stamp; [force] re-runs).
     * Returns how many entries were added or changed.
     */
    suspend fun syncWeights(ctx: Context, force: Boolean = false): Int {
        val app = ctx.applicationContext
        val stamp = AppleHealthStore.stamp(app)
        if (stamp == 0L) return 0
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!force && prefs.getLong(K_WEIGHTS, -1L) == stamp) return 0
        val series = AppleHealthStore.body(app, AppleType.WEIGHT)
        var n = 0
        if (series.isNotEmpty()) {
            val store = com.deb.pulse.data.store.LogStore.get(app)
            val existing = store.history(MetricKey.WEIGHT, limit = 100_000)
            weightRecords(series, existing, ZoneId.systemDefault(), System.currentTimeMillis()).forEach { if (store.upsertImport(it)) n++ }
        }
        prefs.edit().putLong(K_WEIGHTS, stamp).apply()
        return n
    }
}
