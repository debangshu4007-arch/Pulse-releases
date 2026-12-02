package com.deb.pulse.data.store

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.gh.CloudDb
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.Water
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * v0.9: cloud.db 2 → 3 (AutoMigration, create-only) must keep every v0.8.2 row (gh_days, hc_raw, hc_days,
 * daily_scores, day_timelines, sync_state) and add metric_records / attachments / supplement_schedules exactly as
 * exported in schemas/com.deb.pulse.gh.CloudDb/3.json (Room validates on open). Also checks the history index is
 * what SQLite actually uses, and the attachment cascade.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LogMigrationTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before fun setUp() { CloudDb.closeForTest(); CloudDb.testDriver = BundledSQLiteDriver(); app.getDatabasePath("cloud.db").delete() }
    @After fun tearDown() { CloudDb.closeForTest(); CloudDb.testDriver = null }

    private fun schema(v: Int): JSONObject {
        val f = listOf("schemas", "app/schemas").map { File(it, "com.deb.pulse.gh.CloudDb/$v.json") }.first { it.exists() }
        return JSONObject(f.readText()).getJSONObject("database")
    }

    private fun schemaSql(v: Int): List<String> {
        val db = schema(v); val out = mutableListOf<String>()
        val ents = db.getJSONArray("entities")
        for (i in 0 until ents.length()) {
            val e = ents.getJSONObject(i); val t = e.getString("tableName")
            out += e.getString("createSql").replace("\${TABLE_NAME}", t)
            e.optJSONArray("indices")?.let { ix -> for (j in 0 until ix.length()) out += ix.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", t) }
        }
        val setup = db.getJSONArray("setupQueries"); for (i in 0 until setup.length()) out += setup.getString(i)
        return out
    }

    private val v082Rows = listOf(
        "INSERT INTO gh_days (date, json, fetchedAt) VALUES ('2026-10-01', '{\"gh\":1}', 11)",
        "INSERT INTO hc_raw (kind, day, json, fetchedAt) VALUES ('STEPS', '2026-10-26', '{\"st\":9000}', 12)",
        "INSERT INTO hc_raw (kind, day, json, fetchedAt) VALUES ('SLEEP', '2026-10-26', '{\"s\":[]}', 13)",
        "INSERT INTO hc_days (date, json, complete, updatedAt) VALUES ('2026-10-26', '{\"d\":1}', 1, 14)",
        "INSERT INTO daily_scores (date, json, computedAt) VALUES ('2026-10-26', '[{\"x\":1}]', 15)",
        "INSERT INTO day_timelines (date, json, updatedAt) VALUES ('2026-10-26', '{}', 16)",
        "INSERT INTO sync_state (k, v, updatedAt) VALUES ('legacy.v081.imported', '1', 17)",
    )

    private fun createV2(path: File) {
        path.parentFile?.mkdirs()
        val c = BundledSQLiteDriver().open(path.absolutePath)
        (schemaSql(2) + v082Rows).forEach { c.execSQL(it) }
        c.execSQL("PRAGMA user_version = 2")
        c.close()
    }

    private fun <T> raw(f: (SQLiteConnection) -> T): T {
        val c = BundledSQLiteDriver().open(app.getDatabasePath("cloud.db").absolutePath)
        try { return f(c) } finally { c.close() }
    }

    private fun SQLiteConnection.strings(sql: String, col: Int = 0): List<String> = prepare(sql).use { st ->
        buildList { while (st.step()) add(st.getText(col)) }
    }

    @Test fun migrates2To3KeepingV082Data() = runBlocking {
        createV2(app.getDatabasePath("cloud.db"))
        val db = CloudDb.get(app) // opens at 3: runs AutoMigration 2 → 3 and validates against 3.json
        assertEquals("{\"gh\":1}", db.days().since("2000-01-01").single().json)
        val d = LocalDate.of(2026, 10, 26)
        val dao = db.store()
        assertEquals(setOf("STEPS", "SLEEP"), dao.raw("2026-10-26", "2026-10-26").map { it.kind }.toSet())
        assertEquals("{\"st\":9000}", dao.raw("2026-10-26", "2026-10-26").first { it.kind == "STEPS" }.json)
        assertEquals("{\"d\":1}", dao.days(d.toString(), d.toString()).single().json)
        assertEquals("[{\"x\":1}]", dao.scores(d.toString(), d.toString()).single().json)
        assertEquals(1, dao.timelines(d.toString(), d.toString()).size)
        assertEquals("1", dao.get("legacy.v081.imported"))
        // logs work on the migrated DB
        val store = LogStore.get(app)
        val r = store.save(LogRecords.create(Water(250.0), 1000, 1000, ZoneId.of("Asia/Kolkata")))
        assertEquals(listOf(r.id), store.history(MetricKey.WATER).map { it.id })
        assertEquals(3, schema(3).getInt("version"))
        CloudDb.closeForTest()
        raw { c ->
            assertEquals("3", c.strings("PRAGMA user_version").single())
            val tables = c.strings("SELECT name FROM sqlite_master WHERE type = 'table'")
            assertTrue(tables.containsAll(listOf("gh_days", "hc_raw", "hc_days", "daily_scores", "day_timelines", "sync_state",
                "metric_records", "attachments", "supplement_schedules")))
        }
    }

    @Test fun fullChain1To3() = runBlocking {
        val f = app.getDatabasePath("cloud.db"); f.parentFile?.mkdirs()
        val c = BundledSQLiteDriver().open(f.absolutePath)
        schemaSql(1).forEach { c.execSQL(it) }
        c.execSQL("INSERT INTO gh_days (date, json, fetchedAt) VALUES ('2026-09-01', '{\"v1\":1}', 1)")
        c.execSQL("PRAGMA user_version = 1"); c.close()
        assertEquals("{\"v1\":1}", CloudDb.get(app).days().since("2000-01-01").single().json)
        assertEquals(0, LogStore.get(app).count())
    }

    @Test fun historyQueryUsesTheMetricTsIndex() = runBlocking {
        CloudDb.get(app).logs().liveCount() // create at 3
        CloudDb.closeForTest()
        raw { c ->
            val idx = c.strings("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'metric_records'")
            assertTrue(idx.toString(), idx.containsAll(listOf("index_metric_records_metricKey_ts", "index_metric_records_ts",
                "index_metric_records_updatedAt", "index_metric_records_sourceType_sourceRef")))
            val plan = c.strings("EXPLAIN QUERY PLAN SELECT * FROM metric_records WHERE metricKey = 'WATER' AND ts >= 0 AND ts < 99 " +
                "AND deletedAt IS NULL ORDER BY ts DESC LIMIT 50", 3).joinToString(" | ")
            assertTrue(plan, plan.contains("index_metric_records_metricKey_ts"))
            assertTrue(plan, !plan.contains("TEMP B-TREE")) // ORDER BY served by the index, no sort
            val att = c.strings("EXPLAIN QUERY PLAN SELECT * FROM attachments WHERE recordId = 'x'", 3).joinToString()
            assertTrue(att, att.contains("index_attachments_recordId"))
        }
    }

    @Test fun attachmentRowsCascadeAndSourceRefIsUnique() = runBlocking {
        val dao = CloudDb.get(app).logs()
        val r = LogRows.toRow(LogRecords.create(Water(1.0), 1, 1))
        dao.saveWithAttachments(r, listOf(AttachmentRow("a1", r.id, "ECG_PDF", "${r.id}/a1.pdf", "application/pdf", 3, 1)))
        assertEquals(1, dao.attachments(r.id).size)
        dao.hardDelete(listOf(r.id))
        assertTrue(dao.allAttachments().isEmpty()) // ON DELETE CASCADE
        val orphan = runCatching { dao.insertAttachments(listOf(AttachmentRow("a2", "missing", "ECG_PDF", "m/a2.pdf", "application/pdf", 3, 1))) }
        assertTrue("FK must reject an attachment without its record", orphan.isFailure)
        // two manual rows (sourceRef NULL) never collide on the unique index
        dao.upsert(r.copy(id = "m1")); dao.upsert(r.copy(id = "m2"))
        assertEquals(2, dao.liveCount())
    }

    /** The phone path: framework SQLite (Robolectric native SQLite; x86-64 only → run with -Ppulse.x64java). */
    @Test fun migrates2To3OnFrameworkSqlite() = runBlocking {
        org.junit.Assume.assumeFalse("no Robolectric SQLite native for linux-aarch64; run with -Ppulse.x64java",
            System.getProperty("os.arch") == "aarch64")
        CloudDb.testDriver = null
        val f = app.getDatabasePath("cloud.db"); f.parentFile?.mkdirs()
        val db = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(f, null)
        (schemaSql(2) + v082Rows).forEach { db.execSQL(it) }
        db.version = 2; db.close()
        val cloud = CloudDb.get(app)
        assertEquals(3, cloud.openHelper.readableDatabase.version)
        assertEquals(2, cloud.store().rawCount()); assertEquals(1, cloud.store().scoreCount()); assertEquals(1, cloud.store().dayCount())
        assertEquals(1, cloud.days().since("2000-01-01").size)
        val store = LogStore.get(app)
        val r = store.save(LogRecords.create(Water(500.0), 2000, 2000))
        assertEquals(500.0, store.latest(MetricKey.WATER)!!.value!!, 0.0)
        store.markHcSynced(r.id, r.updatedAt)
        assertEquals(DeleteOutcome.PENDING_HC, store.delete(r.id))
    }
}
