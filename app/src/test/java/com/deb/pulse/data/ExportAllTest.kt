package com.deb.pulse.data

import com.deb.pulse.log.Csv
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.LogExport
import com.deb.pulse.log.LogFixtures
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.SupplementSchedule
import com.deb.pulse.med.MedCodec
import com.deb.pulse.med.MedEntry
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.MedScript
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.RecoveryResult
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.score.SleepResult
import com.deb.pulse.score.StrainResult
import com.deb.pulse.train.TrainCodec
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.time.LocalDate
import java.util.zip.ZipInputStream

class ExportAllTest {
    @get:Rule val tmp = TemporaryFolder()
    private val zone = LogFixtures.IST
    private val now = LogFixtures.NOW

    companion object {
        fun score(d: String, rec: Int?, strain: Double?, sleep: Int?) = DailyScore(
            LocalDate.parse(d),
            RecoveryResult(rec, if (rec == null) RecoveryStatus.CALIBRATING else RecoveryStatus.OK, true, 0.4, -0.2, 0.1, null, 21, 48.0, 40.0, 57.0, 58.0),
            StrainResult(strain, 80.0, 90.0, listOf(10.0, 20.0, 5.0, 1.0, 0.0), 92.0, 160.0, 900.0),
            SleepResult(sleep, 480.0, 432.5, 470.0, 0.9, 0.92, 0.38, 0.8, 47.5, 80.0, 84.0, 268.5, 37.5, null, null, true),
            58.0, false, 52.3, 14.8, 96.0, 9876L, 512.0, 34.0,
        )
    }

    /** Fake sources: every list is set per test; a non-null [boom] makes that section throw. */
    inner class Src(
        val records: List<LogRecord> = LogFixtures.full.map { LogFixtures.rec(it) },
        val files: List<ExportFile> = emptyList(),
        val train: String? = TrainCodec.backup(emptyList(), now),
        val scoreList: List<DailyScore> = listOf(score("2026-10-27", 71, 11.2, 84), score("2026-10-26", null, null, null)),
        val med: List<MedEntry> = listOf(MedEntry("m1", now - 600_000, now, MedMode.CALM, 600, 590, "Evening calm, \"slow\"", MedScript.Source.AI)),
        val boom: Set<ExportStep> = emptySet(),
    ) : ExportSource {
        var attachmentRecordsSeen: List<LogRecord> = emptyList()
        private fun check(s: ExportStep) { if (s in boom) error("disk on fire") }
        override suspend fun logs(): List<LogRecord> { check(ExportStep.LOGS); return records }
        override suspend fun schedules() = listOf(SupplementSchedule(id = "sch-1", name = "Vitamin D3"))
        override suspend fun attachments(records: List<LogRecord>): List<ExportFile> { check(ExportStep.ATTACHMENTS); attachmentRecordsSeen = records; return files }
        override suspend fun trainBackupJson(): String? { check(ExportStep.TRAIN); return train }
        override suspend fun scores(): List<DailyScore> { check(ExportStep.SCORES); return scoreList }
        override suspend fun medSessions(): List<MedEntry> { check(ExportStep.MEDITATION); return med }
    }

    private fun unzip(b: ByteArray): Map<String, ByteArray> {
        val out = linkedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(b)).use { z -> while (true) { val e = z.nextEntry ?: break; out[e.name] = z.readBytes() } }
        return out
    }

    private fun run(src: ExportSource, progress: (ExportStep, Float) -> Unit = { _, _ -> }): Pair<ExportResult, Map<String, ByteArray>> = runBlocking {
        val bos = ByteArrayOutputStream()
        val r = ExportAll.write(src, bos, now, zone, "0.9.0", progress)
        r to unzip(bos.toByteArray())
    }

    private fun Map<String, ByteArray>.text(p: String) = getValue(p).toString(Charsets.UTF_8)

    @Test fun zipHasEverySection() {
        val f = tmp.newFile("ecg.pdf").apply { writeBytes(byteArrayOf(37, 80, 68, 70, 1, 2, 3)) }
        val (r, z) = run(Src(files = listOf(ExportFile("id-ecg/ecg.pdf", f))))
        val P = ExportAll.Paths
        val expected = listOf(P.LOGS_JSON, P.LOGS_CSV, P.MEAL_ITEMS_CSV, P.ATTACH_DIR + "id-ecg/ecg.pdf", P.TRAIN, P.SCORES_JSON, P.SCORES_CSV,
            P.MED_JSON, P.MED_CSV, P.README, P.MANIFEST)
        assertEquals(expected, z.keys.toList())
        assertTrue(r.ok)
        assertEquals(expected.dropLast(1), r.files.dropLast(1))
    }

    @Test fun logsJsonRoundTripsAndCsvHasOneRowPerRecord() {
        val (r, z) = run(Src())
        val bundle = LogExport.fromJson(z.text(ExportAll.Paths.LOGS_JSON))
        assertEquals(LogFixtures.full.size, bundle.records.size)
        assertEquals(listOf("sch-1"), bundle.schedules.map { it.id })
        val csv = Csv.parse(z.text(ExportAll.Paths.LOGS_CSV))
        assertEquals(LogFixtures.full.size + 1, csv.size)
        // the full meal has two foods
        val meals = Csv.parse(z.text(ExportAll.Paths.MEAL_ITEMS_CSV))
        assertEquals(3, meals.size)
        assertTrue(meals[1].any { it == "Dal tadka" })
        assertEquals(LogFixtures.full.size, r.counts.logs)
        assertEquals(2, r.counts.mealItems)
    }

    @Test fun deletedRecordsAreNotExported() {
        val live = LogFixtures.full.take(3).map { LogFixtures.rec(it) }
        val gone = LogFixtures.rec(LogFixtures.minimal[1], id = "gone").softDelete(now)
        val src = Src(records = live + gone)
        val (r, z) = run(src)
        assertEquals(3, LogExport.fromJson(z.text(ExportAll.Paths.LOGS_JSON)).records.size)
        assertFalse(z.text(ExportAll.Paths.LOGS_CSV).contains("gone"))
        assertFalse(src.attachmentRecordsSeen.any { it.id == "gone" })
        assertEquals(3, r.counts.logs)
    }

    @Test fun attachmentsAreByteExactAndMissingOnesCounted() {
        val bytes = ByteArray(5000) { (it * 31).toByte() }
        val f = tmp.newFile("a.png").apply { writeBytes(bytes) }
        val (r, z) = run(Src(files = listOf(ExportFile("id-ecg/a.png", f), ExportFile("id-ecg/lost.pdf", File(tmp.root, "nope.pdf")), ExportFile("x/y.pdf", null))))
        assertTrue(bytes.contentEquals(z.getValue("logs/attachments/id-ecg/a.png")))
        assertEquals(1, r.counts.attachments)
        assertEquals(2, r.counts.missingAttachments)
        assertTrue(z.text(ExportAll.Paths.README).contains("2 attachment file(s) were missing"))
    }

    @Test fun attachmentNamesCannotEscapeTheFolder() {
        val f = tmp.newFile("evil").apply { writeText("x") }
        val (_, z) = run(Src(files = listOf(ExportFile("../../etc/pass wd", f))))
        val names = z.keys.filter { it.startsWith(ExportAll.Paths.ATTACH_DIR) }
        assertEquals(listOf("logs/attachments/etc/pass_wd"), names)
        assertEquals("file", ExportAll.safePath("../.."))
    }

    @Test fun trainScoresAndMeditationSections() {
        val docs = listOf(com.deb.pulse.train.Doc(com.deb.pulse.train.DocKind.FOLDER, "f1", 5, false, "{\"id\":\"f1\",\"name\":\"Push\"}"))
        val train = TrainCodec.backup(docs, now)
        val (r, z) = run(Src(train = train))
        assertEquals(train, z.text(ExportAll.Paths.TRAIN))
        assertEquals(1, TrainCodec.parseBackup(z.text(ExportAll.Paths.TRAIN)).size)
        assertEquals(1, r.counts.trainDocs)

        val scores = Codec.decodeScores(z.text(ExportAll.Paths.SCORES_JSON))
        assertEquals(listOf("2026-10-26", "2026-10-27"), scores.map { it.date.toString() }) // sorted oldest first
        val sc = Csv.parse(z.text(ExportAll.Paths.SCORES_CSV))
        assertEquals(3, sc.size)
        val h = sc[0]
        val row = sc[2]
        assertEquals("71", row[h.indexOf("recovery")]); assertEquals("11.2", row[h.indexOf("strain")]); assertEquals("432.5", row[h.indexOf("asleep_min")])
        assertEquals("", sc[1][h.indexOf("recovery")])

        assertEquals(1, MedCodec.decode(z.text(ExportAll.Paths.MED_JSON)).size)
        val mc = Csv.parse(z.text(ExportAll.Paths.MED_CSV))
        assertEquals("Evening calm, \"slow\"", mc[1][mc[0].indexOf("title")])
        assertEquals(2, r.counts.scoreDays); assertEquals(1, r.counts.medSessions)
    }

    @Test fun manifestListsFilesWithShaAndCounts() {
        val (_, z) = run(Src())
        val m = JSONObject(z.text(ExportAll.Paths.MANIFEST))
        assertEquals(ExportAll.FORMAT, m.getString("format")); assertEquals(1, m.getInt("version")); assertEquals(now, m.getLong("exportedAt"))
        assertEquals("0.9.0", m.getString("appVersion"))
        assertEquals(LogFixtures.full.size, m.getJSONObject("counts").getInt("logs"))
        val files = m.getJSONArray("files")
        val listed = (0 until files.length()).map { files.getJSONObject(it) }
        assertEquals(z.keys.filter { it != ExportAll.Paths.MANIFEST }.toSet(), listed.map { it.getString("path") }.toSet())
        listed.forEach { o ->
            val b = z.getValue(o.getString("path"))
            assertEquals(b.size.toLong(), o.getLong("bytes"))
            assertEquals(MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }, o.getString("sha256"))
        }
        assertEquals(0, m.getJSONObject("failed").length())
    }

    @Test fun oneFailingSectionDoesNotStopTheRest() {
        val (r, z) = run(Src(boom = setOf(ExportStep.TRAIN, ExportStep.LOGS)))
        assertFalse(r.ok)
        assertEquals(setOf(ExportStep.TRAIN, ExportStep.LOGS), r.failed.keys)
        assertFalse(ExportAll.Paths.TRAIN in z); assertFalse(ExportAll.Paths.LOGS_JSON in z)
        assertTrue(ExportAll.Paths.SCORES_JSON in z); assertTrue(ExportAll.Paths.MED_JSON in z); assertTrue(ExportAll.Paths.MANIFEST in z)
        val m = JSONObject(z.text(ExportAll.Paths.MANIFEST))
        assertEquals("disk on fire", m.getJSONObject("failed").getString("TRAIN"))
        assertTrue(z.text(ExportAll.Paths.README).contains("Not exported: Logs (disk on fire); Workouts & routines (disk on fire)"))
    }

    @Test fun progressRunsInOrderToOne() {
        val seen = mutableListOf<Pair<ExportStep, Float>>()
        run(Src()) { s, f -> seen += s to f }
        assertEquals(ExportStep.entries.toList(), seen.map { it.first }.distinct())
        assertTrue(seen.zipWithNext().all { (a, b) -> b.second >= a.second })
        assertEquals(1f, seen.last().second)
    }

    @Test fun emptyPhoneStillGivesAValidZip() {
        val (r, z) = run(Src(records = emptyList(), train = null, scoreList = emptyList(), med = emptyList()))
        assertTrue(r.ok)
        assertEquals(0, LogExport.fromJson(z.text(ExportAll.Paths.LOGS_JSON)).records.size)
        assertEquals(1, Csv.parse(z.text(ExportAll.Paths.LOGS_CSV)).size) // header only
        assertFalse(ExportAll.Paths.TRAIN in z)
    }

    @Test fun fileNameUsesLocalTime() {
        assertEquals("pulse-export-2026-10-28-1231.zip", ExportAll.fileName(now, zone))
    }

    @Test fun ecgFixtureHasAttachmentIds() { assertEquals(listOf("att-1", "att-2"), (LogFixtures.full.first { it is Ecg } as Ecg).attachmentIds) }
}
