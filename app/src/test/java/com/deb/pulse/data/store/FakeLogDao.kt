package com.deb.pulse.data.store

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * In-memory [LogDao] with the same semantics as the Room queries (live filter, half-open ts ranges, newest first,
 * unique (sourceType, sourceRef), attachment cascade). For pure store tests and for wave-2 UI/render tests:
 * `LogStore(FakeLogDao(), Attachments(tmpDir))`.
 */
class FakeLogDao : LogDao {
    val records = MutableStateFlow<Map<String, MetricRecordRow>>(emptyMap())
    val atts = linkedMapOf<String, AttachmentRow>()
    val scheds = MutableStateFlow<Map<String, ScheduleRow>>(emptyMap())

    private fun live() = records.value.values.filter { it.deletedAt == null }

    override suspend fun byId(id: String) = records.value[id]
    override suspend fun bySource(sourceType: String, sourceRef: String) =
        records.value.values.firstOrNull { it.sourceType == sourceType && it.sourceRef == sourceRef }

    private fun hist(key: String, from: Long, to: Long, limit: Int) =
        live().filter { it.metricKey == key && it.ts >= from && it.ts < to }.sortedByDescending { it.ts }.take(limit)
    override suspend fun history(key: String, from: Long, to: Long, limit: Int) = hist(key, from, to, limit)
    override fun observeHistory(key: String, from: Long, to: Long, limit: Int): Flow<List<MetricRecordRow>> = records.map { hist(key, from, to, limit) }

    private fun rng(from: Long, to: Long) = live().filter { it.ts >= from && it.ts < to }.sortedByDescending { it.ts }
    override suspend fun range(from: Long, to: Long) = rng(from, to)
    override fun observeRange(from: Long, to: Long): Flow<List<MetricRecordRow>> = records.map { rng(from, to) }
    override suspend fun latest(key: String) = live().filter { it.metricKey == key }.maxByOrNull { it.ts }
    override suspend fun allLive() = live().sortedBy { it.ts }
    override suspend fun changedSince(since: Long) = records.value.values.filter { it.updatedAt > since }.sortedBy { it.updatedAt }
    override suspend fun liveCount() = live().size

    override suspend fun dirtyForHc(ownTypes: List<String>, hcKeys: List<String>, limit: Int) =
        live().filter { it.sourceType in ownTypes && it.metricKey in hcKeys && it.hcSyncedVersion != it.updatedAt }.sortedBy { it.updatedAt }.take(limit)
    override suspend fun pendingHcDeletes() = records.value.values.filter { it.deletedAt != null && it.hcClientId != null }.sortedBy { it.deletedAt }
    override suspend fun markHcSynced(id: String, clientId: String, version: Long): Int {
        val r = records.value[id] ?: return 0
        put(r.copy(hcClientId = clientId, hcSyncedVersion = version)); return 1
    }
    override suspend fun hcClientIds() = records.value.values.mapNotNull { it.hcClientId }

    private fun put(r: MetricRecordRow) {
        val clash = records.value.values.firstOrNull { it.id != r.id && r.sourceRef != null && it.sourceType == r.sourceType && it.sourceRef == r.sourceRef }
        check(clash == null) { "UNIQUE constraint failed: metric_records.sourceType, metric_records.sourceRef" }
        records.value = records.value + (r.id to r)
    }
    override suspend fun upsert(row: MetricRecordRow) = put(row)
    override suspend fun upsertAll(rows: List<MetricRecordRow>) = rows.forEach(::put)
    override suspend fun softDelete(id: String, at: Long, updatedAt: Long): Int {
        val r = records.value[id] ?: return 0
        put(r.copy(deletedAt = at, updatedAt = updatedAt)); return 1
    }
    override suspend fun hardDelete(ids: List<String>): Int {
        val n = ids.count { it in records.value }
        records.value = records.value - ids.toSet()
        atts.values.removeAll { it.recordId in ids } // FK cascade
        return n
    }
    override suspend fun deleteAllRecords() { records.value = emptyMap(); atts.clear() }

    override suspend fun insertAttachments(rows: List<AttachmentRow>) {
        rows.forEach { check(it.recordId in records.value) { "FOREIGN KEY constraint failed" }; atts[it.id] = it }
    }
    override suspend fun attachments(recordId: String) = atts.values.filter { it.recordId == recordId }.sortedBy { it.createdAt }
    override suspend fun attachmentsFor(recordIds: List<String>) = atts.values.filter { it.recordId in recordIds }
    override suspend fun attachment(id: String) = atts[id]
    override suspend fun allAttachments() = atts.values.toList()
    override suspend fun deleteAttachments(ids: List<String>): Int = ids.count { atts.remove(it) != null }
    override suspend fun deleteAllAttachments() = atts.clear()

    override suspend fun schedules() = scheds.value.values.filter { it.deletedAt == null }
    override fun observeSchedules(): Flow<List<ScheduleRow>> = scheds.map { m -> m.values.filter { it.deletedAt == null } }
    override suspend fun upsertSchedule(row: ScheduleRow) { scheds.value = scheds.value + (row.id to row) }
    override suspend fun deleteAllSchedules() { scheds.value = emptyMap() }
}
