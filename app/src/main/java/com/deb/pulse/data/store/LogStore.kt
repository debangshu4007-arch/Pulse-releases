package com.deb.pulse.data.store

import android.content.Context
import android.util.Log
import com.deb.pulse.log.Catalogue
import com.deb.pulse.log.LogCodec
import com.deb.pulse.log.LogIds
import com.deb.pulse.log.LogPayload
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.SupplementSchedule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.InputStream

/** Row ⇄ domain mapping ([LogRecord] ⇄ [MetricRecordRow]); payload JSON through [LogCodec]. */
object LogRows {
    fun toRow(r: LogRecord): MetricRecordRow = MetricRecordRow(
        id = r.id, metricKey = r.metricKey.name, ts = r.ts, endTs = r.endTs, zoneOffsetSec = r.zoneOffsetSec, value = r.value,
        unit = r.unit, payload = LogCodec.encodePayload(r.payload, r.supersedes), sourceType = r.sourceType.name,
        sourceRef = r.sourceRef, sourceName = r.sourceName, hcClientId = r.hcClientId, hcSyncedVersion = r.hcSyncedVersion,
        confidence = r.confidence, notes = r.notes, createdAt = r.createdAt, updatedAt = r.updatedAt, deletedAt = r.deletedAt,
    )

    /** Null for a row this build can't read (unknown metric/source from a newer version, corrupt JSON): skipped, never deleted. */
    fun fromRow(row: MetricRecordRow): LogRecord? = runCatching {
        val key = MetricKey.parse(row.metricKey) ?: return null
        val src = SourceType.parse(row.sourceType) ?: return null
        val dec = LogCodec.decodePayload(row.payload, key)
        LogRecord(
            id = row.id, metricKey = key, ts = row.ts, endTs = row.endTs, zoneOffsetSec = row.zoneOffsetSec, value = row.value,
            unit = row.unit, payload = dec.payload, sourceType = src, sourceRef = row.sourceRef, sourceName = row.sourceName,
            hcClientId = row.hcClientId, hcSyncedVersion = row.hcSyncedVersion, confidence = row.confidence, notes = row.notes,
            createdAt = row.createdAt, updatedAt = row.updatedAt, deletedAt = row.deletedAt, supersedes = dec.supersedes,
        )
    }.onFailure { runCatching { Log.w("PulseLog", "unreadable metric_records row ${row.id}: ${it.message}") } }.getOrNull()

    fun fromRows(rows: List<MetricRecordRow>): List<LogRecord> = rows.mapNotNull(::fromRow)
}

/** What [LogStore.delete] did. */
enum class DeleteOutcome {
    /** Gone now (local-only, or never reached Health Connect), attachment files removed. */
    HARD,
    /** Soft-deleted: hidden everywhere, waiting for the HC writer to delete "pulse-log-<id>" and call [LogStore.confirmHcDeleted]. */
    PENDING_HC,
    /** Imported row: kept as a tombstone so the next sync does not import it again (never deleted from the other app). */
    TOMBSTONE,
    NOT_FOUND,
}

/**
 * The v0.9 log store (cloud.db `metric_records`, `attachments`, `supplement_schedules`), beside [HealthStore].
 *
 * Lifecycle rules (AUDIT-v0.9 §B):
 * - [save] is the only write for Pulse-authored rows. It keeps the HC bookkeeping already in the DB (a stale UI copy
 *   can never drop `hcClientId`), and makes `updatedAt` strictly newer than the stored row so the edit is dirty.
 * - Dirty = own, live, HC-typed and `hcSyncedVersion != updatedAt` ([dirtyForHc]). The writer inserts with
 *   clientRecordVersion = updatedAt, then [markHcSynced]. A `false` from [markHcSynced] means the row was deleted
 *   meanwhile: the writer must delete that clientRecordId from HC.
 * - Delete: soft until the HC delete is confirmed ([pendingHcDeletes] → [confirmHcDeleted] hard-deletes), hard at once
 *   when the row never reached HC, tombstone for imports.
 * - Imports go through [upsertImport] only: idempotent on (sourceType, sourceRef), never resurrect a tombstone, never
 *   touch an own row.
 */
class LogStore(
    private val dao: LogDao,
    val files: Attachments,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val ownTypes = SourceType.entries.filter { it.isOwn }.map { it.name }
    private val hcKeys = Catalogue.all.filter { it.hcWritable }.mapNotNull { it.key?.name }

    // ------------------------------------------------------------------------------------------------- reads
    suspend fun get(id: String): LogRecord? = dao.byId(id)?.let(LogRows::fromRow)

    /** Live records of [key] with from ≤ ts < to, newest first (feed [com.deb.pulse.log.LogHistory.collapse] for display). */
    suspend fun history(key: MetricKey, from: Long = 0, to: Long = Long.MAX_VALUE, limit: Int = 500): List<LogRecord> =
        LogRows.fromRows(dao.history(key.name, from, to, limit))

    fun observeHistory(key: MetricKey, from: Long = 0, to: Long = Long.MAX_VALUE, limit: Int = 500): Flow<List<LogRecord>> =
        dao.observeHistory(key.name, from, to, limit).map(LogRows::fromRows)

    /** Live records of every metric with from ≤ ts < to, newest first. */
    suspend fun range(from: Long, to: Long): List<LogRecord> = LogRows.fromRows(dao.range(from, to))
    fun observeRange(from: Long, to: Long): Flow<List<LogRecord>> = dao.observeRange(from, to).map(LogRows::fromRows)

    /** Newest live record of [key] (BMI reads latest WEIGHT + HEIGHT). */
    suspend fun latest(key: MetricKey): LogRecord? = dao.latest(key.name)?.let(LogRows::fromRow)

    suspend fun allLive(): List<LogRecord> = LogRows.fromRows(dao.allLive())

    /** Changed since [since], tombstones included (incremental cloud backup). */
    suspend fun changedSince(since: Long): List<LogRecord> = LogRows.fromRows(dao.changedSince(since))

    suspend fun count(): Int = dao.liveCount()

    // ------------------------------------------------------------------------------------------------- writes
    /**
     * Saves a Pulse-authored record (new or edited) with any new [attachments] rows (from [Attachments.store]). Returns
     * the stored record. When the DB write fails, the new attachment files are removed and the error is rethrown.
     */
    suspend fun save(record: LogRecord, attachments: List<AttachmentRow> = emptyList()): LogRecord {
        require(record.sourceType.isOwn) { "imports go through upsertImport" }
        require(attachments.all { it.recordId == record.id }) { "attachment for another record" }
        val existing = dao.byId(record.id)
        val stored = if (existing == null) record else record.copy(
            hcClientId = existing.hcClientId ?: record.hcClientId,
            hcSyncedVersion = existing.hcSyncedVersion,
            createdAt = existing.createdAt,
            updatedAt = maxOf(record.updatedAt, existing.updatedAt + 1),
        )
        try {
            dao.saveWithAttachments(LogRows.toRow(stored), attachments)
        } catch (e: Exception) {
            withContext(Dispatchers.IO) { files.delete(attachments) }
            throw e
        }
        return stored
    }

    /** Convenience: copies [source] into logs/<recordId>/ and returns the row to pass to [save]. */
    suspend fun stageAttachment(recordId: String, kind: AttachmentKind, mime: String, source: InputStream): AttachmentRow =
        withContext(Dispatchers.IO) { files.store(recordId, kind, mime, source) }

    suspend fun attachments(recordId: String): List<AttachmentRow> = dao.attachments(recordId)
    suspend fun attachment(id: String): AttachmentRow? = dao.attachment(id)

    /** Removes attachments (row + file), e.g. the user took an ECG file off an entry before saving the edit. */
    suspend fun removeAttachments(ids: List<String>) {
        val rows = ids.mapNotNull { dao.attachment(it) }
        if (rows.isEmpty()) return
        dao.deleteAttachments(rows.map { it.id })
        withContext(Dispatchers.IO) { files.delete(rows) }
    }

    /**
     * Imported reading (HC / GH). Upserts on (sourceType, sourceRef); returns false when nothing changed, the source row
     * was deleted by the user (tombstone), or the record is not an import.
     */
    suspend fun upsertImport(record: LogRecord): Boolean {
        if (!record.sourceType.isImport || record.sourceRef == null) return false
        val existing = dao.bySource(record.sourceType.name, record.sourceRef)
        if (existing?.deletedAt != null) return false
        val row = LogRows.toRow(
            record.copy(
                id = existing?.id ?: record.id.takeIf { it.startsWith(LogIds.IMPORT_PREFIX) } ?: LogIds.importId(record.sourceRef),
                hcClientId = null, hcSyncedVersion = null, deletedAt = null,
                createdAt = existing?.createdAt ?: record.createdAt,
            )
        )
        if (existing != null && sameContent(existing, row)) return false
        if (existing == null && dao.byId(row.id)?.let { SourceType.parse(it.sourceType)?.isOwn == true } == true) return false
        dao.upsert(if (existing != null) row.copy(updatedAt = maxOf(row.updatedAt, existing.updatedAt + 1)) else row)
        return true
    }

    /** Rule 4: edit of an imported row → new MANUAL row that hides the import. Returns the saved fork. */
    suspend fun editImported(importId: String, newPayload: LogPayload): LogRecord? {
        val imp = get(importId)?.takeIf { it.sourceType.isImport && !it.isDeleted } ?: return null
        return save(imp.forkAsManual(newPayload, clock()))
    }

    suspend fun delete(id: String): DeleteOutcome {
        val row = dao.byId(id) ?: return DeleteOutcome.NOT_FOUND
        val src = SourceType.parse(row.sourceType)
        val now = clock()
        return when {
            src?.isImport == true -> { if (row.deletedAt == null) dao.softDelete(id, now, maxOf(now, row.updatedAt + 1)); DeleteOutcome.TOMBSTONE }
            row.hcClientId != null -> { if (row.deletedAt == null) dao.softDelete(id, now, maxOf(now, row.updatedAt + 1)); DeleteOutcome.PENDING_HC }
            else -> { hardDelete(listOf(id)); DeleteOutcome.HARD }
        }
    }

    /** Undo of a soft delete (snackbar): live again and dirty, so HC gets it back if the delete already went out. */
    suspend fun restore(id: String): LogRecord? {
        val r = get(id)?.takeIf { it.isDeleted } ?: return null
        return save(r.copy(deletedAt = null, updatedAt = maxOf(clock(), r.updatedAt + 1)))
    }

    // ------------------------------------------------------------------------------------------------- HC writer
    /** Own, live, HC-typed rows whose current version is not in Health Connect yet, oldest change first. */
    suspend fun dirtyForHc(limit: Int = 200): List<LogRecord> = LogRows.fromRows(dao.dirtyForHc(ownTypes, hcKeys, limit))

    /**
     * After HC accepted [version] of record [id] under clientRecordId "pulse-log-<id>". False = the row was hard-deleted
     * meanwhile: delete that clientRecordId from HC. A row soft-deleted meanwhile gets its clientId, so it shows up in
     * [pendingHcDeletes].
     */
    suspend fun markHcSynced(id: String, version: Long): Boolean = dao.markHcSynced(id, LogIds.hcClientId(id), version) > 0

    /** Soft-deleted rows that may exist in HC; delete by clientRecordId, then [confirmHcDeleted]. */
    suspend fun pendingHcDeletes(): List<LogRecord> = LogRows.fromRows(dao.pendingHcDeletes())

    /** HC delete succeeded (or the record was not there): hard-delete rows and their files. Live rows are left alone. */
    suspend fun confirmHcDeleted(ids: List<String>) {
        val deletable = ids.filter { dao.byId(it)?.deletedAt != null }
        hardDelete(deletable)
    }

    /** Every clientRecordId Pulse wrote (delete-all removes these from HC first). */
    suspend fun hcClientIds(): List<String> = dao.hcClientIds()

    // ------------------------------------------------------------------------------------------------- schedules
    suspend fun schedules(): List<SupplementSchedule> = dao.schedules().mapNotNull { runCatching { LogCodec.decodeSchedule(it.json) }.getOrNull() }
    fun observeSchedules(): Flow<List<SupplementSchedule>> =
        dao.observeSchedules().map { rows -> rows.mapNotNull { runCatching { LogCodec.decodeSchedule(it.json) }.getOrNull() } }
    suspend fun saveSchedule(s: SupplementSchedule) = dao.upsertSchedule(ScheduleRow(s.id, LogCodec.encodeSchedule(s), clock(), null))
    /** Soft: logged doses keep pointing at it. */
    suspend fun deleteSchedule(s: SupplementSchedule) = dao.upsertSchedule(ScheduleRow(s.id, LogCodec.encodeSchedule(s), clock(), clock()))

    // ------------------------------------------------------------------------------------------------- delete-all
    /**
     * Delete-all (Data controls, typed confirmation): every log row, attachment row, schedule and file under logs/.
     * Returns the clientRecordIds Pulse had written; call [hcClientIds] and delete those from HC **before** this, since
     * after it they are gone. Imported HC/GH data in hc_raw etc. is not touched here.
     */
    suspend fun deleteAll(): List<String> {
        val ids = dao.hcClientIds()
        dao.wipeLogs()
        withContext(Dispatchers.IO) { files.deleteAll() }
        return ids
    }

    /** Startup sweep: clears stale tmp photos and files no row references. Returns files removed. */
    suspend fun sweepFiles(tmpOlderThanMs: Long = 6 * 3600_000L): Int {
        val known = dao.allAttachments()
        return withContext(Dispatchers.IO) { files.clearTmp(tmpOlderThanMs) + files.orphans(known).count { it.delete() } }
    }

    private suspend fun hardDelete(ids: List<String>) {
        if (ids.isEmpty()) return
        val att = dao.hardDeleteReturningFiles(ids)
        withContext(Dispatchers.IO) {
            files.delete(att)
            ids.forEach { files.deleteRecordDir(it) }
        }
    }

    private fun sameContent(a: MetricRecordRow, b: MetricRecordRow) =
        a.metricKey == b.metricKey && a.ts == b.ts && a.endTs == b.endTs && a.zoneOffsetSec == b.zoneOffsetSec && a.value == b.value &&
            a.unit == b.unit && a.payload == b.payload && a.sourceName == b.sourceName && a.confidence == b.confidence && a.notes == b.notes

    companion object {
        @Volatile private var inst: LogStore? = null
        fun get(ctx: Context): LogStore = inst ?: synchronized(this) {
            inst ?: LogStore(com.deb.pulse.gh.CloudDb.get(ctx).logs(), Attachments.forContext(ctx.applicationContext)).also { inst = it }
        }
        /** Tests only (pairs with CloudDb.closeForTest). */
        fun resetForTest() = synchronized(this) { inst = null }
    }
}
