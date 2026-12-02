package com.deb.pulse.data.hcwrite

import com.deb.pulse.data.HcAvailability
import com.deb.pulse.log.Bp
import com.deb.pulse.log.CheckIn
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.MeditationMode
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.Mindfulness
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/** HcLogWriter against a fake Health Connect (clientRecordId upsert semantics) and an in-memory log store. */
class HcLogWriterTest {
    /** Mimics HC: one record per (type, clientRecordId); an insert with a lower/equal version is ignored. */
    class FakeHc : HcLogClient {
        var avail = HcAvailability.AVAILABLE
        var perms: Set<String> = HcLogPermissions.ALL
        var mindfulness = true
        var failInserts = false
        var failDeletes = false
        val records = mutableMapOf<Pair<HcType, String>, HcRecordSpec>()
        var insertCalls = 0
        val deleteCalls = mutableListOf<Pair<HcType, List<String>>>()
        val purged = mutableListOf<HcType>()
        override suspend fun availability() = avail
        override suspend fun granted() = perms
        override suspend fun featureAvailable(type: HcType) = type != HcType.MINDFULNESS || mindfulness
        override suspend fun insert(specs: List<HcRecordSpec>) {
            insertCalls++
            if (failInserts) error("binder died")
            specs.forEach { s ->
                require(s.type.writePermission in perms) { "SecurityException" }
                val k = s.type to s.clientRecordId
                val old = records[k]
                if (old == null || s.version > old.version) records[k] = s
            }
        }
        override suspend fun deleteByClientIds(type: HcType, clientIds: List<String>) {
            if (failDeletes) error("delete failed")
            deleteCalls += type to clientIds
            clientIds.forEach { records.remove(type to it) }
        }
        override suspend fun deleteAllOwn(type: HcType) { purged += type; records.keys.removeAll { it.first == type } }
        fun of(type: HcType) = records.filterKeys { it.first == type }.values.toList()
    }

    /** Same contract as LogStore's HC writer section. */
    class MemSource : HcLogSource {
        val rows = linkedMapOf<String, LogRecord>()
        fun put(r: LogRecord) { rows[r.id] = r }
        override suspend fun dirtyForHc(limit: Int) = rows.values.filter { it.needsHcWrite }.sortedBy { it.updatedAt }.take(limit)
        override suspend fun markHcSynced(id: String, version: Long): Boolean {
            val r = rows[id] ?: return false
            rows[id] = r.copy(hcClientId = r.hcClientIdFor, hcSyncedVersion = version); return true
        }
        override suspend fun pendingHcDeletes() = rows.values.filter { it.isDeleted && it.hcClientId != null }
        override suspend fun confirmHcDeleted(ids: List<String>) { ids.forEach { if (rows[it]?.isDeleted == true) rows.remove(it) } }
        override suspend fun liveOwn(keys: Set<MetricKey>) = rows.values.filter { !it.isDeleted && it.metricKey in keys && it.sourceType.isOwn }
    }

    private val zone = ZoneId.of("Asia/Kolkata")
    private val t0 = 1_793_000_000_000L
    private val hc = FakeHc(); private val src = MemSource(); private val w = HcLogWriter(hc, src)
    private fun save(p: com.deb.pulse.log.LogPayload, id: String, now: Long = t0) = LogRecords.create(p, t0, now, zone, id = id).also(src::put)

    @Test fun writeNowInsertsAndMarksSynced() = runBlocking {
        val r = save(Water(250.0), "a")
        val res = w.writeNow(r)
        assertEquals(HcWriteStatus.WRITTEN, res.status)
        assertEquals("pulse-log-a", hc.of(HcType.HYDRATION).single().clientRecordId)
        assertEquals(t0, src.rows["a"]!!.hcSyncedVersion)
        assertFalse(src.rows["a"]!!.needsHcWrite)
        assertEquals(HcWriteStatus.SKIPPED, w.writeNow(src.rows["a"]!!).status)  // already synced: no second call
        assertEquals(1, hc.insertCalls)
    }

    @Test fun editReplacesInsteadOfDuplicating() = runBlocking {
        w.writeNow(save(Water(250.0), "a"))
        val e = src.rows["a"]!!.edit(Water(400.0), now = t0 + 1000).also(src::put)
        assertTrue(e.needsHcWrite)
        w.syncPending()
        val only = hc.of(HcType.HYDRATION).single() as HydrationSpec
        assertEquals(0.4, only.liters, 1e-9)
        assertEquals(t0 + 1000, only.version)
    }

    @Test fun droppedCompositionIsDeletedFromHc() = runBlocking {
        w.writeNow(save(Weight(80.0, bodyFatPct = 20.0), "w"))
        assertEquals(1, hc.of(HcType.BODY_FAT).size)
        src.put(src.rows["w"]!!.edit(Weight(79.5), now = t0 + 10))
        w.syncPending()
        assertTrue(hc.of(HcType.BODY_FAT).isEmpty())
        assertEquals(79.5, (hc.of(HcType.WEIGHT).single() as WeightSpec).kg, 1e-9)
    }

    @Test fun noPermissionStaysDirtyThenResyncAfterGrant() = runBlocking {
        hc.perms = emptySet()
        assertEquals(HcWriteStatus.NO_PERMISSION, w.writeNow(save(Water(250.0), "a")).status)
        assertTrue(src.rows["a"]!!.needsHcWrite)
        assertEquals(0, hc.insertCalls)
        hc.perms = HcLogPermissions.ALL
        val r = w.resync(HcLogPermissions.metricsUnlockedBy(emptySet(), hc.perms))
        assertEquals(HcWriteStatus.WRITTEN, r.single().status)
    }

    @Test fun missingSecondaryPermissionWritesPrimaryAndReportsIt() = runBlocking {
        hc.perms = setOf(HcType.WEIGHT.writePermission)
        val res = w.writeNow(save(Weight(80.0, bodyFatPct = 20.0), "w"))
        assertEquals(HcWriteStatus.WRITTEN, res.status)
        assertEquals(setOf(HcType.BODY_FAT), res.missingTypes)
        hc.perms = HcLogPermissions.ALL
        w.resync(setOf(MetricKey.WEIGHT))   // after the user grants body fat
        assertEquals(1, hc.of(HcType.BODY_FAT).size)
        assertEquals(1, hc.of(HcType.WEIGHT).size)
    }

    @Test fun failureLeavesDirtyAndSchedulerRetries() = runBlocking {
        hc.failInserts = true
        assertEquals(HcWriteStatus.FAILED, w.writeNow(save(Water(250.0), "a")).status)
        assertTrue(src.rows["a"]!!.needsHcWrite)
        hc.failInserts = false
        val rep = w.syncPending()
        assertEquals(1, rep.written)
        assertEquals(0, rep.stillDirty)
    }

    @Test fun unavailableHcDoesNotCall() = runBlocking {
        hc.avail = HcAvailability.UPDATE_REQUIRED
        save(Water(250.0), "a")
        val rep = w.syncPending()
        assertEquals(HcWriteStatus.UNAVAILABLE, rep.writes.single().status)
        assertEquals(0, hc.insertCalls)
    }

    @Test fun mindfulnessWaitsForFeature() = runBlocking {
        hc.mindfulness = false
        val r = save(Mindfulness(MeditationMode.CALM, 10.0, true), "m")
        assertEquals(HcWriteStatus.FEATURE_UNAVAILABLE, w.writeNow(r).status)
        assertTrue(src.rows["m"]!!.needsHcWrite)
        hc.mindfulness = true
        w.syncPending()
        assertEquals(1, hc.of(HcType.MINDFULNESS).size)
    }

    @Test fun outOfHcRangeIsSkippedAndNotRetried() = runBlocking {
        val res = w.writeNow(save(Bp(240, 130), "bp"))
        assertEquals(HcWriteStatus.SKIPPED, res.status)
        assertEquals(1, res.skipped.size)
        assertFalse(src.rows["bp"]!!.needsHcWrite)
        assertEquals(0, hc.insertCalls)
    }

    @Test fun localOnlyAndImportsAreNeverWritten() = runBlocking {
        assertEquals(HcWriteStatus.SKIPPED, w.writeNow(save(CheckIn(energy = 4), "c")).status)
        val imp = LogRecords.imported(Water(300.0), t0, null, 0, SourceType.IMPORTED_HC, "hc-9", "Fitbit", t0).also(src::put)
        assertEquals(HcWriteStatus.SKIPPED, w.writeNow(imp).status)
        assertEquals(0, hc.insertCalls)
    }

    @Test fun deleteByClientIdThenHardDelete() = runBlocking {
        w.writeNow(save(Weight(80.0, bodyFatPct = 20.0), "w"))
        src.put(src.rows["w"]!!.softDelete(t0 + 5))
        val rep = w.syncPending()
        assertEquals(listOf("w"), rep.deleted)
        assertTrue(hc.records.isEmpty())
        assertNull(src.rows["w"])
        assertTrue(hc.deleteCalls.all { it.second == listOf("pulse-log-w") })
        assertEquals(HcLogMapping.typesFor(MetricKey.WEIGHT), hc.deleteCalls.map { it.first }.toSet())
    }

    @Test fun failedDeleteIsRetried() = runBlocking {
        w.writeNow(save(Water(250.0), "a"))
        src.put(src.rows["a"]!!.softDelete(t0 + 5))
        hc.failDeletes = true
        val rep = w.syncPending()
        assertEquals(listOf("a"), rep.deleteFailed)
        assertTrue(src.rows["a"] != null)
        hc.failDeletes = false
        assertEquals(listOf("a"), w.syncPending().deleted)
        assertTrue(hc.records.isEmpty())
    }

    @Test fun rowDeletedWhileWritingIsRemovedFromHc() = runBlocking {
        val r = save(Water(250.0), "a")
        src.rows.remove("a")              // hard-deleted locally before the write finished
        assertEquals(HcWriteStatus.DELETED_MEANWHILE, w.writeNow(r).status)
        assertTrue(hc.records.isEmpty())
    }

    @Test fun uninstalledHcClearsPendingDeletes() = runBlocking {
        w.writeNow(save(Water(250.0), "a"))
        src.put(src.rows["a"]!!.softDelete(t0 + 5))
        hc.avail = HcAvailability.NOT_INSTALLED
        assertEquals(listOf("a"), w.syncPending().deleted)
        assertNull(src.rows["a"])
    }

    @Test fun deleteAllRemovesClientIdsAndPurgesOwnTypes() = runBlocking {
        w.writeNow(save(Water(250.0), "a")); w.writeNow(save(Weight(80.0, bodyFatPct = 20.0), "w"))
        assertNull(w.deleteFromHc(listOf("pulse-log-a", "pulse-log-w")))
        assertTrue(hc.records.isEmpty())
        assertEquals(HcType.entries.toSet(), hc.purged.toSet())
        hc.avail = HcAvailability.NOT_INSTALLED
        assertEquals("Health Connect unavailable", w.deleteFromHc(emptyList()))
    }
}
