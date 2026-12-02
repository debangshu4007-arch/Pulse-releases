package com.deb.pulse.data.store

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.gh.CloudDb
import com.deb.pulse.log.CheckIn
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.LogHistory
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.SupplementSchedule
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files
import java.time.ZoneId

/**
 * v0.9 log store contract. The same cases run against [FakeLogDao] (plain JVM) and the real Room DAO on cloud.db
 * (Robolectric + bundled SQLite), so the fake used by UI tests is held to the Room semantics.
 */
abstract class LogStoreContract {
    protected var now = 1_761_600_000_000L
    protected lateinit var dir: File
    protected lateinit var store: LogStore
    protected lateinit var dao: LogDao
    private val zone = ZoneId.of("Asia/Kolkata")

    abstract fun makeDao(): LogDao
    open fun close() {}

    @Before fun setUpStore() {
        dir = Files.createTempDirectory("logs").toFile()
        dao = makeDao()
        store = LogStore(dao, Attachments(File(dir, "logs")) { now }) { now }
    }

    @After fun tearDownStore() { close(); dir.deleteRecursively() }

    private fun water(ml: Double, ts: Long = now) = LogRecords.create(Water(ml), ts, now, zone)
    private fun imp(kg: Double, ref: String, ts: Long = now) =
        LogRecords.imported(Weight(kg), ts, null, 19800, SourceType.IMPORTED_HC, ref, "Renpho", now)

    @Test fun savesAndReadsHistoryNewestFirst() = runBlocking {
        val a = store.save(water(250.0, now - 3_000)); val b = store.save(water(500.0, now - 1_000)); store.save(water(300.0, now - 2_000))
        store.save(LogRecords.create(CheckIn(energy = 4), now, now, zone))
        assertEquals(listOf(500.0, 300.0, 250.0), store.history(MetricKey.WATER).map { it.value })
        // half-open range [from, to)
        assertEquals(listOf(a.id), store.history(MetricKey.WATER, from = now - 3_000, to = now - 2_000).map { it.id })
        assertEquals(b.id, store.latest(MetricKey.WATER)!!.id)
        assertEquals(4, store.range(now - 10_000, now + 1).size)
        assertEquals(4, store.count())
        val got = store.get(a.id)!!
        assertEquals(Water(250.0), got.payload); assertEquals("ml", got.unit); assertEquals(19800, got.zoneOffsetSec)
        assertEquals(3, store.observeHistory(MetricKey.WATER).first().size)
    }

    @Test fun editIsDirtyAndStaleCopiesKeepHcBookkeeping() = runBlocking {
        val r = store.save(water(250.0))
        assertEquals(listOf(r.id), store.dirtyForHc().map { it.id })
        assertTrue(store.markHcSynced(r.id, r.updatedAt))
        assertTrue(store.dirtyForHc().isEmpty())
        val synced = store.get(r.id)!!
        assertEquals("pulse-log-${r.id}", synced.hcClientId); assertEquals(r.updatedAt, synced.hcSyncedVersion)
        // the UI still holds the pre-sync copy (no hcClientId) and saves an edit with the same updatedAt
        now += 1
        val edited = store.save(r.copy(payload = Water(400.0), value = 400.0))
        assertEquals("pulse-log-${r.id}", edited.hcClientId)
        assertTrue(edited.updatedAt > r.updatedAt)
        assertEquals(listOf(400.0), store.dirtyForHc().map { it.value })
        // a version written while another edit landed stays dirty
        store.markHcSynced(r.id, r.updatedAt)
        assertEquals(1, store.dirtyForHc().size)
        store.markHcSynced(r.id, edited.updatedAt)
        assertTrue(store.dirtyForHc().isEmpty())
    }

    @Test fun localOnlyAndImportedRowsAreNeverDirty() = runBlocking {
        store.save(LogRecords.create(CheckIn(stress = 2), now, now, zone))
        store.upsertImport(imp(70.0, "hc-1"))
        assertTrue(store.dirtyForHc().isEmpty())
    }

    @Test fun neverSyncedDeleteIsHardAndRemovesFiles() = runBlocking {
        val rec = LogRecords.create(Ecg(device = "Kardia"), now, now, zone)
        val att = store.stageAttachment(rec.id, AttachmentKind.ECG_PDF, "application/pdf", "%PDF-1".byteInputStream())
        store.save(rec.copy(payload = Ecg(device = "Kardia", attachmentIds = listOf(att.id))), listOf(att))
        val f = store.files.file(store.attachments(rec.id).single())!!
        assertTrue(f.exists()); assertEquals(6L, att.bytes)
        assertEquals(DeleteOutcome.HARD, store.delete(rec.id))
        assertNull(store.get(rec.id)); assertFalse(f.exists()); assertFalse(f.parentFile!!.exists())
        assertTrue(store.attachments(rec.id).isEmpty())
        assertEquals(DeleteOutcome.NOT_FOUND, store.delete(rec.id))
    }

    @Test fun syncedDeleteIsSoftUntilHcConfirms() = runBlocking {
        val r = store.save(water(250.0)); store.markHcSynced(r.id, r.updatedAt)
        now += 5
        assertEquals(DeleteOutcome.PENDING_HC, store.delete(r.id))
        assertTrue(store.history(MetricKey.WATER).isEmpty()); assertEquals(0, store.count())
        assertTrue(store.dirtyForHc().isEmpty())
        val pending = store.pendingHcDeletes().single()
        assertEquals("pulse-log-${r.id}", pending.hcClientId); assertTrue(pending.isDeleted && pending.needsHcDelete)
        assertEquals(listOf("pulse-log-${r.id}"), store.hcClientIds())
        store.confirmHcDeleted(listOf(r.id))
        assertNull(store.get(r.id)); assertTrue(store.pendingHcDeletes().isEmpty())
    }

    @Test fun confirmNeverHardDeletesALiveRow() = runBlocking {
        val r = store.save(water(250.0)); store.markHcSynced(r.id, r.updatedAt)
        store.confirmHcDeleted(listOf(r.id))
        assertNotNull(store.get(r.id))
    }

    @Test fun writeRacingADelete() = runBlocking {
        // hard-deleted while the HC insert was in flight → writer is told to delete it from HC
        val a = store.save(water(250.0)); assertEquals(DeleteOutcome.HARD, store.delete(a.id))
        assertFalse(store.markHcSynced(a.id, a.updatedAt))
        // undo of a pending HC delete: live again and dirty, nothing left to delete
        val b = store.save(water(300.0)); store.markHcSynced(b.id, b.updatedAt); store.delete(b.id)
        assertNotNull(store.restore(b.id))
        assertEquals(listOf(b.id), store.dirtyForHc().map { it.id }) // re-written with a higher version
        assertTrue(store.pendingHcDeletes().isEmpty())
    }

    @Test fun importsAreIdempotentTombstonedAndNeverTouchOwnRows() = runBlocking {
        assertTrue(store.upsertImport(imp(70.0, "hc-1")))
        assertFalse(store.upsertImport(imp(70.0, "hc-1"))) // re-read: no change
        now += 10
        assertTrue(store.upsertImport(imp(70.4, "hc-1"))) // source edited
        val rows = store.history(MetricKey.WEIGHT)
        assertEquals(1, rows.size); assertEquals(70.4, rows.single().value!!, 0.0); assertEquals("imp:hc-1", rows.single().id)
        assertEquals(DeleteOutcome.TOMBSTONE, store.delete("imp:hc-1"))
        assertFalse(store.upsertImport(imp(70.4, "hc-1"))) // user deleted it: never comes back
        assertTrue(store.history(MetricKey.WEIGHT).isEmpty()); assertTrue(store.pendingHcDeletes().isEmpty())
        // a manual row is not an import target, and save() refuses imports
        val own = store.save(LogRecords.create(Weight(71.0), now, now, zone))
        store.upsertImport(imp(10.0, "x").copy(id = own.id)) // a non-"imp:" id is replaced by imp:<ref>
        assertEquals(71.0, store.get(own.id)!!.value!!, 0.0)
        assertNotNull(store.get("imp:x"))
        assertEquals(SourceType.MANUAL, store.get(own.id)!!.sourceType)
        assertTrue(runCatching { store.save(imp(1.0, "y")) }.isFailure)
    }

    @Test fun editingAnImportForksIntoManual() = runBlocking {
        store.upsertImport(imp(70.0, "hc-2"))
        now += 1
        val fork = store.editImported("imp:hc-2", Weight(69.5))!!
        assertEquals(SourceType.MANUAL, fork.sourceType); assertEquals("imp:hc-2", fork.supersedes)
        assertEquals("imp:hc-2", store.get(fork.id)!!.supersedes) // survives the payload JSON
        assertNotNull(store.get("imp:hc-2"))
        assertEquals(listOf(fork.id), LogHistory.collapse(store.history(MetricKey.WEIGHT)).map { it.record.id })
        assertEquals(listOf(fork.id), store.dirtyForHc().map { it.id })
    }

    @Test fun deleteAllWipesRowsFilesAndSchedules() = runBlocking {
        val r = store.save(water(250.0)); store.markHcSynced(r.id, r.updatedAt)
        val e = LogRecords.create(Ecg(), now, now, zone)
        store.save(e, listOf(store.stageAttachment(e.id, AttachmentKind.ECG_IMG, "image/png", byteArrayOf(1, 2).inputStream())))
        File(store.files.tmpDir, "meal.jpg").writeText("x")
        store.saveSchedule(SupplementSchedule("s1", "Vitamin D", times = listOf("08:00")))
        assertEquals(listOf("pulse-log-${r.id}"), store.hcClientIds())
        assertEquals(listOf("pulse-log-${r.id}"), store.deleteAll())
        assertEquals(0, store.count()); assertTrue(store.changedSince(0).isEmpty()); assertTrue(store.schedules().isEmpty())
        assertFalse(store.files.root.exists())
    }

    @Test fun schedulesSoftDelete() = runBlocking {
        val s = SupplementSchedule("s1", "Magnesium", dose = 200.0, unit = "mg", times = listOf("21:30"), daysOfWeek = setOf(1, 3, 5))
        store.saveSchedule(s)
        assertEquals(listOf(s), store.schedules())
        store.deleteSchedule(s)
        assertTrue(store.schedules().isEmpty())
    }

    @Test fun unreadableRowsAreSkippedNotDeleted() = runBlocking {
        val ok = store.save(water(250.0))
        dao.upsert(LogRows.toRow(ok).copy(id = "bad", payload = "{not json"))
        dao.upsert(LogRows.toRow(ok).copy(id = "future", metricKey = "GLUCOSE"))
        assertEquals(listOf(ok.id), store.history(MetricKey.WATER).map { it.id })
        assertNotNull(dao.byId("bad"))
    }

    @Test fun changedSinceIncludesTombstones() = runBlocking {
        val r = store.save(water(250.0)); store.markHcSynced(r.id, r.updatedAt)
        val mark = now
        now += 100; store.delete(r.id)
        assertEquals(listOf(r.id), store.changedSince(mark).map { it.id })
    }

    @Test fun attachmentForAnotherRecordIsRejected() = runBlocking {
        val e = LogRecords.create(Ecg(), now, now, zone)
        val att = store.stageAttachment(e.id, AttachmentKind.ECG_PDF, "application/pdf", "x".byteInputStream())
        assertTrue(runCatching { store.save(water(1.0), listOf(att)) }.isFailure)
        assertTrue(store.files.file(att)!!.exists()) // rejected before any write; the caller still owns the staged file
        assertEquals(1, store.files.orphans(emptyList()).size)
        assertEquals(1, store.sweepFiles())
    }

    @Test fun recordRowRoundTrip() {
        val r: LogRecord = LogRecords.create(Weight(72.3, bodyFatPct = 18.0), now, now, zone, notes = "after run")
            .copy(hcClientId = "pulse-log-x", hcSyncedVersion = 5, supersedes = "imp:z")
        assertEquals(r, LogRows.fromRow(LogRows.toRow(r)))
    }
}

/** Plain JVM: the in-memory fake. */
class LogStoreFakeTest : LogStoreContract() {
    override fun makeDao(): LogDao = FakeLogDao()
}

/** Real Room DAO on cloud.db (bundled SQLite driver, runs on arm64 and x64). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LogStoreRoomTest : LogStoreContract() {
    private var db: CloudDb? = null
    override fun makeDao(): LogDao {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        return Room.inMemoryDatabaseBuilder(app, CloudDb::class.java).setDriver(BundledSQLiteDriver())
            .setQueryCoroutineContext(Dispatchers.IO).build().also { db = it }.logs()
    }
    override fun close() { db?.close() }
}
