package com.deb.pulse.data.store

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

// v0.9 log tables (cloud.db schema 3, added by AutoMigration 2 → 3; the v0.8.2 tables are untouched).

/**
 * One user log entry or imported reading (AUDIT-v0.9 §B, field for field). Domain twin: [com.deb.pulse.log.LogRecord]
 * ([LogRows] maps). `payload` is [com.deb.pulse.log.LogCodec] JSON (payloadVersion and `supersedes` inside).
 *
 * Indices: (metricKey, ts) serves every per-metric history/latest query (`WHERE metricKey = ? AND ts BETWEEN … ORDER BY
 * ts DESC`); (ts) serves the all-metrics day/range reads (export, timeline); (updatedAt) serves "changed since" for the
 * 3-day cloud backup; (sourceType, sourceRef) UNIQUE makes imports idempotent (manual rows have sourceRef NULL, and
 * SQLite treats NULLs as distinct, so they never collide).
 */
@Entity(
    tableName = "metric_records",
    indices = [
        Index(value = ["metricKey", "ts"]),
        Index(value = ["ts"]),
        Index(value = ["updatedAt"]),
        Index(value = ["sourceType", "sourceRef"], unique = true),
    ],
)
data class MetricRecordRow(
    @PrimaryKey val id: String,
    val metricKey: String,
    val ts: Long,
    val endTs: Long?,
    val zoneOffsetSec: Int?,
    val value: Double?,
    val unit: String?,
    val payload: String,
    val sourceType: String,
    val sourceRef: String?,
    val sourceName: String?,
    val hcClientId: String?,
    val hcSyncedVersion: Long?,
    val confidence: Double?,
    val notes: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long?,
)

/**
 * A file attached to a record (ECG PDF/image; meal photos are never kept, DECISIONS 2026-10-28). [path] is relative to
 * `filesDir/logs/` ([Attachments]). Rows cascade with their record; the files are removed by [LogStore].
 */
@Entity(
    tableName = "attachments",
    foreignKeys = [ForeignKey(entity = MetricRecordRow::class, parentColumns = ["id"], childColumns = ["recordId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["recordId"])],
)
data class AttachmentRow(
    @PrimaryKey val id: String,
    val recordId: String,
    val kind: String,
    val path: String,
    val mime: String,
    val bytes: Long,
    val createdAt: Long,
)

/** Pill/supplement schedules ([com.deb.pulse.log.SupplementSchedule] as LogCodec JSON). Local only. */
@Entity(tableName = "supplement_schedules")
data class ScheduleRow(@PrimaryKey val id: String, val json: String, val updatedAt: Long, val deletedAt: Long?)

/**
 * Log DAO. Plain primitives plus a few `@Transaction` default methods; a test fake implements the primitives and
 * inherits the composites unchanged.
 */
@Dao
interface LogDao {
    // ---------------------------------------------------------------------------------------------- records: reads
    @Query("SELECT * FROM metric_records WHERE id = :id")
    suspend fun byId(id: String): MetricRecordRow?

    @Query("SELECT * FROM metric_records WHERE sourceType = :sourceType AND sourceRef = :sourceRef")
    suspend fun bySource(sourceType: String, sourceRef: String): MetricRecordRow?

    /** Live rows of one metric with from ≤ ts < to, newest first. */
    @Query("SELECT * FROM metric_records WHERE metricKey = :key AND ts >= :from AND ts < :to AND deletedAt IS NULL ORDER BY ts DESC LIMIT :limit")
    suspend fun history(key: String, from: Long, to: Long, limit: Int): List<MetricRecordRow>

    @Query("SELECT * FROM metric_records WHERE metricKey = :key AND ts >= :from AND ts < :to AND deletedAt IS NULL ORDER BY ts DESC LIMIT :limit")
    fun observeHistory(key: String, from: Long, to: Long, limit: Int): Flow<List<MetricRecordRow>>

    /** Live rows of every metric with from ≤ ts < to, newest first. */
    @Query("SELECT * FROM metric_records WHERE ts >= :from AND ts < :to AND deletedAt IS NULL ORDER BY ts DESC")
    suspend fun range(from: Long, to: Long): List<MetricRecordRow>

    @Query("SELECT * FROM metric_records WHERE ts >= :from AND ts < :to AND deletedAt IS NULL ORDER BY ts DESC")
    fun observeRange(from: Long, to: Long): Flow<List<MetricRecordRow>>

    @Query("SELECT * FROM metric_records WHERE metricKey = :key AND deletedAt IS NULL ORDER BY ts DESC LIMIT 1")
    suspend fun latest(key: String): MetricRecordRow?

    /** Every live row (export). */
    @Query("SELECT * FROM metric_records WHERE deletedAt IS NULL ORDER BY ts")
    suspend fun allLive(): List<MetricRecordRow>

    /** Rows changed since [since], tombstones included (incremental backup). */
    @Query("SELECT * FROM metric_records WHERE updatedAt > :since ORDER BY updatedAt")
    suspend fun changedSince(since: Long): List<MetricRecordRow>

    @Query("SELECT COUNT(*) FROM metric_records WHERE deletedAt IS NULL")
    suspend fun liveCount(): Int

    // ---------------------------------------------------------------------------------------------- records: HC writer
    /** Own, live rows of HC-typed metrics whose current version is not in Health Connect yet. */
    @Query(
        "SELECT * FROM metric_records WHERE deletedAt IS NULL AND sourceType IN (:ownTypes) AND metricKey IN (:hcKeys) " +
            "AND (hcSyncedVersion IS NULL OR hcSyncedVersion != updatedAt) ORDER BY updatedAt LIMIT :limit"
    )
    suspend fun dirtyForHc(ownTypes: List<String>, hcKeys: List<String>, limit: Int): List<MetricRecordRow>

    /** Soft-deleted rows that exist in Health Connect: delete there, then [hardDelete]. */
    @Query("SELECT * FROM metric_records WHERE deletedAt IS NOT NULL AND hcClientId IS NOT NULL ORDER BY deletedAt")
    suspend fun pendingHcDeletes(): List<MetricRecordRow>

    /** After a successful HC insert/update of [version]. Returns rows updated (0 = the row is gone). */
    @Query("UPDATE metric_records SET hcClientId = :clientId, hcSyncedVersion = :version WHERE id = :id")
    suspend fun markHcSynced(id: String, clientId: String, version: Long): Int

    /** Every clientRecordId Pulse has (or may have) written, soft-deleted rows included (delete-all). */
    @Query("SELECT hcClientId FROM metric_records WHERE hcClientId IS NOT NULL")
    suspend fun hcClientIds(): List<String>

    // ---------------------------------------------------------------------------------------------- records: writes
    @Upsert suspend fun upsert(row: MetricRecordRow)
    @Upsert suspend fun upsertAll(rows: List<MetricRecordRow>)

    @Query("UPDATE metric_records SET deletedAt = :at, updatedAt = :updatedAt WHERE id = :id")
    suspend fun softDelete(id: String, at: Long, updatedAt: Long): Int

    @Query("DELETE FROM metric_records WHERE id IN (:ids)")
    suspend fun hardDelete(ids: List<String>): Int

    @Query("DELETE FROM metric_records")
    suspend fun deleteAllRecords()

    // ---------------------------------------------------------------------------------------------- attachments
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAttachments(rows: List<AttachmentRow>)

    @Query("SELECT * FROM attachments WHERE recordId = :recordId ORDER BY createdAt")
    suspend fun attachments(recordId: String): List<AttachmentRow>

    @Query("SELECT * FROM attachments WHERE recordId IN (:recordIds)")
    suspend fun attachmentsFor(recordIds: List<String>): List<AttachmentRow>

    @Query("SELECT * FROM attachments WHERE id = :id")
    suspend fun attachment(id: String): AttachmentRow?

    @Query("SELECT * FROM attachments")
    suspend fun allAttachments(): List<AttachmentRow>

    @Query("DELETE FROM attachments WHERE id IN (:ids)")
    suspend fun deleteAttachments(ids: List<String>): Int

    @Query("DELETE FROM attachments")
    suspend fun deleteAllAttachments()

    // ---------------------------------------------------------------------------------------------- schedules
    @Query("SELECT * FROM supplement_schedules WHERE deletedAt IS NULL")
    suspend fun schedules(): List<ScheduleRow>

    @Query("SELECT * FROM supplement_schedules WHERE deletedAt IS NULL")
    fun observeSchedules(): Flow<List<ScheduleRow>>

    @Upsert suspend fun upsertSchedule(row: ScheduleRow)

    @Query("DELETE FROM supplement_schedules")
    suspend fun deleteAllSchedules()

    // ---------------------------------------------------------------------------------------------- composites
    /** Record + its new attachment rows in one transaction (the parent first, for the foreign key). */
    @Transaction
    suspend fun saveWithAttachments(row: MetricRecordRow, attachments: List<AttachmentRow>) {
        upsert(row)
        if (attachments.isNotEmpty()) insertAttachments(attachments)
    }

    /** Hard delete; returns the attachment rows that were removed so the caller can delete their files. */
    @Transaction
    suspend fun hardDeleteReturningFiles(ids: List<String>): List<AttachmentRow> {
        if (ids.isEmpty()) return emptyList()
        val att = attachmentsFor(ids)
        if (att.isNotEmpty()) deleteAttachments(att.map { it.id })
        hardDelete(ids)
        return att
    }

    @Transaction
    suspend fun wipeLogs() {
        deleteAllAttachments()
        deleteAllRecords()
        deleteAllSchedules()
    }
}
