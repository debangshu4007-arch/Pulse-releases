package com.deb.pulse.data.store

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.gh.CloudDb
import com.deb.pulse.score.CachedDay
import com.deb.pulse.score.DailyInputs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/**
 * v0.8.2: cloud.db 1 → 2 must keep every cached Google Health day, and the v0.8.1 files must import into the store.
 * The v1 database is created from the exported schema (app/schemas/com.deb.pulse.gh.CloudDb/1.json) with the bundled
 * SQLite driver (it ships linux-arm64 natives; Robolectric's SQLite doesn't), then opened by Room at version 2, which
 * runs the auto-migration and validates the result against schema 2.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StoreMigrationTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before fun setUp() { CloudDb.closeForTest(); CloudDb.testDriver = BundledSQLiteDriver(); app.getDatabasePath("cloud.db").delete() }
    @After fun tearDown() { CloudDb.closeForTest(); CloudDb.testDriver = null }

    private fun schema(v: Int): JSONObject {
        val f = listOf("schemas", "app/schemas").map { File(it, "com.deb.pulse.gh.CloudDb/$v.json") }.first { it.exists() }
        return JSONObject(f.readText()).getJSONObject("database")
    }

    private fun createV1(path: File) {
        path.parentFile?.mkdirs()
        val db = schema(1)
        val c = BundledSQLiteDriver().open(path.absolutePath)
        val ents = db.getJSONArray("entities")
        for (i in 0 until ents.length()) {
            val e = ents.getJSONObject(i)
            c.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", e.getString("tableName")))
        }
        val setup = db.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) c.execSQL(setup.getString(i))
        c.execSQL("INSERT INTO gh_days (date, json, fetchedAt) VALUES ('2026-10-01', '{\"keep\":1}', 1234)")
        c.execSQL("INSERT INTO gh_days (date, json, fetchedAt) VALUES ('2026-06-01', '{\"old\":1}', 99)")
        c.execSQL("PRAGMA user_version = 1")
        c.close()
    }

    @Test fun migratesV1WithoutLosingCloudDays() = runBlocking {
        createV1(app.getDatabasePath("cloud.db"))
        val db = CloudDb.get(app)
        val rows = db.days().since("2000-01-01")
        assertEquals(listOf("2026-06-01", "2026-10-01"), rows.map { it.date })
        assertEquals("{\"keep\":1}", rows.last().json)
        // new tables exist and work
        val s = HealthStore(app)
        s.put("k", "v"); assertEquals("v", s.get("k"))
        assertEquals(2, schema(2).getInt("version"))
    }

    /** The phone path: framework SQLite (Robolectric native SQLite; x86-64 only → run with -Ppulse.x64java). */
    @Test fun migratesV1OnFrameworkSqlite() = runBlocking {
        org.junit.Assume.assumeFalse("no Robolectric SQLite native for linux-aarch64; run with -Ppulse.x64java",
            System.getProperty("os.arch") == "aarch64")
        CloudDb.testDriver = null
        val f = app.getDatabasePath("cloud.db"); f.parentFile?.mkdirs()
        val db = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(f, null)
        val v1 = schema(1); val e = v1.getJSONArray("entities").getJSONObject(0)
        db.execSQL(e.getString("createSql").replace("\${TABLE_NAME}", e.getString("tableName")))
        val setup = v1.getJSONArray("setupQueries"); for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        db.execSQL("INSERT INTO gh_days (date, json, fetchedAt) VALUES ('2026-10-01', '{\"keep\":1}', 1234)")
        db.version = 1; db.close()
        assertEquals(listOf("2026-10-01"), CloudDb.get(app).days().since("2000-01-01").map { it.date })
        assertEquals(3, CloudDb.get(app).openHelper.readableDatabase.version) // v0.9: 1 → 2 → 3 chain
        HealthStore(app).put("k", "v"); assertEquals("v", HealthStore(app).get("k"))
    }

    @Test fun storeRoundTripsDaysScoresAndRaw() = runBlocking {
        val s = HealthStore(app)
        val d = LocalDate.of(2026, 10, 27)
        s.putHcDays(listOf(CachedDay(DailyInputs(d, steps = 4321, restingHr = 52.0), true)))
        assertEquals(4321L, s.hcDays(d, d)[d]!!.inputs.steps)
        s.putRaw(mapOf((RawKind.STEPS to d) to "{\"st\":4321}"), 1)
        assertEquals(setOf(d), s.rawDays(RawKind.STEPS, d, d))
        val score = com.deb.pulse.score.ScoreEngine.computeAll(listOf(DailyInputs(d, steps = 4321)), com.deb.pulse.score.UserProfile(), java.time.ZoneId.of("UTC")).single()
        s.putScores(listOf(score))
        assertEquals(4321L, s.latestScores(90).first().single().steps)
        assertEquals(d, s.lastScored())
    }

    @Test fun importsV081FilesOnceAndKeepsThem() = runBlocking {
        val d = LocalDate.of(2026, 10, 20)
        val inputs = com.deb.pulse.data.InputsStore(app)
        inputs.save(com.deb.pulse.data.InputsStore.Snapshot("Asia/Kolkata", "28-MALE", setOf("com.fitbit.FitbitMobile"),
            mapOf(d to CachedDay(DailyInputs(d, hrvRmssd = 47.0, steps = 9000), true))))
        val s = HealthStore(app)
        assertTrue(s.importLegacy())
        assertEquals(47.0, s.hcDays(d, d)[d]!!.inputs.hrvRmssd!!, 0.0)
        assertEquals("28-MALE", s.get(com.deb.pulse.data.sync.SyncEngine.K_STRAIN_PROFILE))
        assertFalse(s.importLegacy()) // only once
        assertTrue(File(app.filesDir, "inputs_cache_v3.json").exists()) // old file left in place
    }
}
