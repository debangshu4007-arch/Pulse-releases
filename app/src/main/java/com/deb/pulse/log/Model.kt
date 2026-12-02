package com.deb.pulse.log

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.math.abs

/** Every loggable metric (stable names: they are stored in `metric_records.metricKey`). */
enum class MetricKey {
    MEAL, WATER, WEIGHT, HEIGHT, BODY_FAT, BP, ECG, SUPPLEMENT, CHECKIN, MINDFULNESS;

    companion object {
        fun parse(s: String?): MetricKey? = entries.firstOrNull { it.name == s }
    }
}

/** Where a record came from (stored in `metric_records.sourceType`). */
enum class SourceType(val label: String) {
    MANUAL("Manual"),
    AI_ESTIMATE_EDITED("AI estimate"),
    IMPORTED_HC("Health Connect"),
    IMPORTED_GH("Google Health"),
    /** v1.3: a reading from an Apple Health export (Settings › Import); never written to Health Connect. */
    IMPORTED_APPLE("Apple Health");

    val isImport: Boolean get() = this == IMPORTED_HC || this == IMPORTED_GH || this == IMPORTED_APPLE
    /** Authored inside Pulse (so Pulse may write it to Health Connect). */
    val isOwn: Boolean get() = !isImport

    companion object {
        fun parse(s: String?): SourceType? = entries.firstOrNull { it.name == s }
    }
}

/**
 * Domain model of one log entry; mirrors AUDIT-v0.9 §B `MetricRecordRow` field for field, with [payload] typed and
 * [metricKey]/[sourceType] as enums. [value]/[unit] are the canonical primary value ([primaryValue]) so the store can
 * range-query and chart without decoding JSON. [supersedes] (rule 4: an edit of an import forks into MANUAL and hides
 * the import) travels inside the payload JSON, so the row needs no extra column.
 */
data class LogRecord(
    val id: String,
    val metricKey: MetricKey,
    val ts: Long,
    val endTs: Long? = null,
    val zoneOffsetSec: Int? = null,
    val value: Double? = null,
    val unit: String? = null,
    val payload: LogPayload,
    val sourceType: SourceType = SourceType.MANUAL,
    val sourceRef: String? = null,
    val sourceName: String? = null,
    val hcClientId: String? = null,
    val hcSyncedVersion: Long? = null,
    val confidence: Double? = null,
    val notes: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
    val supersedes: String? = null,
) {
    init {
        require(payload.key == metricKey) { "payload ${payload.key} does not match metricKey $metricKey" }
    }

    val isDeleted: Boolean get() = deletedAt != null
    val definition: MetricDefinition get() = Catalogue.of(metricKey)

    /** Health Connect clientRecordId Pulse uses for this record ("pulse-log-<id>"). */
    val hcClientIdFor: String get() = LogIds.hcClientId(id)

    /** True when this record should be (re)written to Health Connect: own, live, HC-typed and not yet at this version. */
    val needsHcWrite: Boolean
        get() = !isDeleted && sourceType.isOwn && definition.hcWritable && hcSyncedVersion != updatedAt

    /** True when a delete has to be pushed to HC before the row can be hard-deleted. */
    val needsHcDelete: Boolean get() = isDeleted && hcClientId != null

    /** Label for the source chip: "Manual", "AI estimate", or the importing app's name. */
    val sourceLabel: String
        get() = when {
            sourceType.isImport && !sourceName.isNullOrBlank() -> sourceName
            else -> sourceType.label
        }

    fun zone(fallback: ZoneId = ZoneId.systemDefault()): ZoneId = zoneOffsetSec?.let { ZoneOffset.ofTotalSeconds(it) } ?: fallback

    /** Civil day of [ts] in the zone the entry was made in (falls back to [fallback]). */
    fun localDate(fallback: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(ts).atZone(zone(fallback)).toLocalDate()

    /** Edited copy: new payload, [value]/[unit] recomputed, [updatedAt] bumped (forces an HC rewrite). */
    fun edit(newPayload: LogPayload, now: Long, ts: Long = this.ts, notes: String? = this.notes): LogRecord {
        val (v, u) = newPayload.primaryValue()
        return copy(
            payload = newPayload, value = v, unit = u, ts = ts, endTs = LogRecords.defaultEnd(newPayload, ts) ?: endTs?.let { it - this.ts + ts },
            notes = notes, updatedAt = maxOf(now, updatedAt + 1),
        )
    }

    /** Soft delete (kept until the HC delete succeeds, then the store hard-deletes). */
    fun softDelete(now: Long): LogRecord = copy(deletedAt = now, updatedAt = maxOf(now, updatedAt + 1))

    /** Rule 4: a user edit of an imported row becomes a new MANUAL row that hides the import. */
    fun forkAsManual(newPayload: LogPayload, now: Long, newId: String = LogIds.newId()): LogRecord {
        check(sourceType.isImport) { "only imports are forked" }
        val (v, u) = newPayload.primaryValue()
        return copy(
            id = newId, payload = newPayload, value = v, unit = u, sourceType = SourceType.MANUAL, sourceRef = null,
            sourceName = LogRecords.PULSE, hcClientId = null, hcSyncedVersion = null, createdAt = now, updatedAt = now,
            deletedAt = null, supersedes = id,
        )
    }
}

object LogIds {
    const val HC_PREFIX = "pulse-log-"
    const val IMPORT_PREFIX = "imp:"
    fun newId(): String = UUID.randomUUID().toString()
    fun hcClientId(id: String) = HC_PREFIX + id
    /** Id of a record imported from HC/GH: stable for the same source record, so re-reads upsert. */
    fun importId(sourceRef: String) = IMPORT_PREFIX + sourceRef
    /** Rule 1: a Health Connect record Pulse wrote itself is linked, never imported. */
    fun isOwnHcRecord(clientRecordId: String?, packageName: String?): Boolean =
        clientRecordId?.startsWith(HC_PREFIX) == true || packageName == "com.deb.pulse"
    /** Record id from one of our clientRecordIds, or null. */
    fun idFromHcClientId(clientRecordId: String?): String? = clientRecordId?.takeIf { it.startsWith(HC_PREFIX) }?.removePrefix(HC_PREFIX)
}

object LogRecords {
    const val PULSE = "Pulse"

    /** End time implied by a payload: meditation lasts its minutes; everything else is instantaneous (null). */
    fun defaultEnd(p: LogPayload, ts: Long): Long? = when (p) {
        is Mindfulness -> ts + (p.minutes * 60_000).toLong()
        else -> null
    }

    /** A new manual (or AI-estimate) record with value/unit/endTs filled from the payload. */
    fun create(
        payload: LogPayload,
        ts: Long,
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        sourceType: SourceType = SourceType.MANUAL,
        notes: String? = null,
        confidence: Double? = null,
        id: String = LogIds.newId(),
    ): LogRecord {
        require(!sourceType.isImport) { "use imported() for imports" }
        val (v, u) = payload.primaryValue()
        return LogRecord(
            id = id, metricKey = payload.key, ts = ts, endTs = defaultEnd(payload, ts),
            zoneOffsetSec = zone.rules.getOffset(Instant.ofEpochMilli(ts)).totalSeconds, value = v, unit = u, payload = payload,
            sourceType = sourceType, sourceName = PULSE, confidence = confidence, notes = notes, createdAt = now, updatedAt = now,
        )
    }

    /** A record imported from HC / GH, keyed by its source id so re-imports upsert (rule 2). */
    fun imported(
        payload: LogPayload, ts: Long, endTs: Long?, zoneOffsetSec: Int?, sourceType: SourceType, sourceRef: String,
        sourceName: String?, now: Long,
    ): LogRecord {
        require(sourceType.isImport)
        val (v, u) = payload.primaryValue()
        return LogRecord(
            id = LogIds.importId(sourceRef), metricKey = payload.key, ts = ts, endTs = endTs, zoneOffsetSec = zoneOffsetSec,
            value = v, unit = u, payload = payload, sourceType = sourceType, sourceRef = sourceRef, sourceName = sourceName,
            createdAt = now, updatedAt = now,
        )
    }
}

/** One history row: the record shown plus whether an identical reading also exists elsewhere (rule 3). */
data class HistoryEntry(val record: LogRecord, val alsoIn: List<String> = emptyList())

/**
 * History rules (AUDIT §B import/dedupe 3–4), pure: deleted rows and superseded imports are hidden; two readings of the
 * same metric within ±[windowMs] with the same values show once (own row wins and is marked "also in <source>");
 * different values both show. Newest first.
 */
object LogHistory {
    const val WINDOW_MS = 2 * 60_000L

    fun collapse(records: List<LogRecord>, windowMs: Long = WINDOW_MS): List<HistoryEntry> {
        val live = records.filter { !it.isDeleted }
        val superseded = live.mapNotNull { it.supersedes }.toSet()
        val visible = live.filter { it.id !in superseded }
            // own rows first so they win the duplicate check, then newest first
            .sortedWith(compareBy<LogRecord> { if (it.sourceType.isOwn) 0 else 1 }.thenByDescending { it.ts })
        val kept = mutableListOf<Pair<LogRecord, MutableList<String>>>()
        for (r in visible) {
            val dup = kept.firstOrNull { (k, _) -> k.metricKey == r.metricKey && abs(k.ts - r.ts) <= windowMs && sameReading(k.payload, r.payload) }
            if (dup != null) { if (r.sourceLabel !in dup.second && r.sourceLabel != dup.first.sourceLabel) dup.second += r.sourceLabel }
            else kept += r to mutableListOf()
        }
        return kept.sortedByDescending { it.first.ts }.map { HistoryEntry(it.first, it.second.toList()) }
    }

    /** Same measurement, allowing for unit round-trip noise (lb↔kg, oz↔ml). */
    fun sameReading(a: LogPayload, b: LogPayload): Boolean {
        fun near(x: Double?, y: Double?, tol: Double) = if (x == null || y == null) x == y else abs(x - y) <= tol
        return when {
            a is Water && b is Water -> near(a.ml, b.ml, 1.0)
            a is Weight && b is Weight -> near(a.kg, b.kg, 0.05)
            a is Height && b is Height -> near(a.cm, b.cm, 0.5)
            a is BodyFat && b is BodyFat -> near(a.pct, b.pct, 0.05)
            a is Bp && b is Bp -> a.sys == b.sys && a.dia == b.dia
            a is Meal && b is Meal -> near(a.effectiveTotals.kcal, b.effectiveTotals.kcal, 1.0)
            a is Mindfulness && b is Mindfulness -> near(a.minutes, b.minutes, 0.5)
            else -> a == b
        }
    }
}
