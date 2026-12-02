package com.deb.pulse.data

import android.content.ClipData
import android.content.Context
import android.content.Intent
import com.deb.pulse.data.store.Attachments
import com.deb.pulse.data.store.HealthStore
import com.deb.pulse.data.store.LogStore
import com.deb.pulse.log.Csv
import com.deb.pulse.log.LogExport
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.SupplementSchedule
import com.deb.pulse.med.MedCodec
import com.deb.pulse.med.MedEntry
import com.deb.pulse.med.MedLogStore
import com.deb.pulse.score.DailyScore
import com.deb.pulse.train.data.TrainRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * v0.9 Export (Data controls): one zip with everything Pulse itself holds, shared through the system share sheet.
 *
 * Layout (all paths relative to the zip root):
 * - `README.txt`, `manifest.json` (format `pulse-export` v1: counts, per-file bytes + sha256, sections that failed)
 * - `logs/logs.json` (log-core `pulse-logs` v1, records + supplement schedules), `logs/logs.csv`, `logs/meal_items.csv`
 * - `logs/attachments/<recordId>/<file>` (ECG PDFs / images; meal photos are never kept, so never exported)
 * - `train/train-backup.json` (TrainRepository.exportJson: importable with Train › Import)
 * - `scores/daily_scores.json` + `.csv` (Recovery / Strain / Sleep per day, as Pulse computed them)
 * - `meditation/sessions.json` (MedCodec) + `.csv`
 *
 * Imported Health Connect / Google Health raw data is not in the zip: it belongs to those apps and re-syncs.
 * Each section is read on its own: one that fails is listed in the manifest (and the result) and the rest still export.
 */
interface ExportSource {
    suspend fun logs(): List<LogRecord>
    suspend fun schedules(): List<SupplementSchedule>
    /** Attachment files with their zip path (`<recordId>/<file name>`); a null file = row whose file is gone. */
    suspend fun attachments(records: List<LogRecord>): List<ExportFile>
    suspend fun trainBackupJson(): String?
    suspend fun scores(): List<DailyScore>
    suspend fun medSessions(): List<MedEntry>
}

data class ExportFile(val name: String, val file: File?)

enum class ExportStep(val label: String) {
    LOGS("Logs"), ATTACHMENTS("Attachments"), TRAIN("Workouts & routines"), SCORES("Daily scores"), MEDITATION("Meditation"), FINISH("Packing zip")
}

data class ExportCounts(
    val logs: Int = 0, val schedules: Int = 0, val mealItems: Int = 0, val attachments: Int = 0, val missingAttachments: Int = 0,
    val trainDocs: Int = 0, val scoreDays: Int = 0, val medSessions: Int = 0,
)

data class ExportResult(val counts: ExportCounts, val files: List<String>, val failed: Map<ExportStep, String>, val bytes: Long) {
    val ok get() = failed.isEmpty()
}

object ExportAll {
    const val FORMAT = "pulse-export"
    const val VERSION = 1

    object Paths {
        const val README = "README.txt"
        const val MANIFEST = "manifest.json"
        const val LOGS_JSON = "logs/logs.json"
        const val LOGS_CSV = "logs/logs.csv"
        const val MEAL_ITEMS_CSV = "logs/meal_items.csv"
        const val ATTACH_DIR = "logs/attachments/"
        const val TRAIN = "train/train-backup.json"
        const val SCORES_JSON = "scores/daily_scores.json"
        const val SCORES_CSV = "scores/daily_scores.csv"
        const val MED_JSON = "meditation/sessions.json"
        const val MED_CSV = "meditation/sessions.csv"
    }

    fun fileName(now: Long, zone: ZoneId): String =
        "pulse-export-" + DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm").format(Instant.ofEpochMilli(now).atZone(zone)) + ".zip"

    /**
     * Writes the zip to [out] (not closed by this call's caller contract: the stream is finished and closed here).
     * [progress] gets the step about to run and the overall fraction 0..1.
     */
    suspend fun write(
        src: ExportSource, out: OutputStream, now: Long, zone: ZoneId = ZoneId.systemDefault(), appVersion: String = "",
        progress: (ExportStep, Float) -> Unit = { _, _ -> },
    ): ExportResult {
        val failed = linkedMapOf<ExportStep, String>()
        val written = mutableListOf<Pair<String, Pair<Long, String>>>() // path -> (bytes, sha256)
        var counts = ExportCounts()
        val zip = ZipOutputStream(out.buffered())
        fun put(path: String, bytes: ByteArray) {
            zip.putNextEntry(ZipEntry(path).apply { time = now })
            zip.write(bytes); zip.closeEntry()
            written += path to (bytes.size.toLong() to sha256(bytes))
        }
        fun putText(path: String, text: String) = put(path, text.toByteArray(Charsets.UTF_8))
        suspend fun <T> section(step: ExportStep, block: suspend () -> T): T? = try { block() } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            failed[step] = e.message ?: e.javaClass.simpleName; null
        }

        try {
            val steps = ExportStep.entries.size.toFloat()
            // 1. logs
            progress(ExportStep.LOGS, 0f)
            val records = section(ExportStep.LOGS) {
                val recs = src.logs().filter { !it.isDeleted }
                val sch = runCatching { src.schedules() }.getOrDefault(emptyList())
                val json = LogExport.toJson(recs, sch, now)
                val csv = LogExport.logsCsv(recs, zone)
                val meals = LogExport.mealItemsCsv(recs, zone)
                putText(Paths.LOGS_JSON, json); putText(Paths.LOGS_CSV, csv); putText(Paths.MEAL_ITEMS_CSV, meals)
                counts = counts.copy(logs = recs.size, schedules = sch.size, mealItems = (Csv.parse(meals).size - 1).coerceAtLeast(0))
                recs
            } ?: emptyList()

            // 2. attachments
            progress(ExportStep.ATTACHMENTS, 1 / steps)
            section(ExportStep.ATTACHMENTS) {
                var n = 0; var missing = 0
                val used = HashSet<String>()
                for (a in src.attachments(records)) {
                    val f = a.file
                    if (f == null || !f.isFile) { missing++; continue }
                    val path = Paths.ATTACH_DIR + safePath(a.name)
                    if (!used.add(path)) continue
                    put(path, withContext(Dispatchers.IO) { f.readBytes() }); n++
                }
                counts = counts.copy(attachments = n, missingAttachments = missing)
            }

            // 3. train backup
            progress(ExportStep.TRAIN, 2 / steps)
            section(ExportStep.TRAIN) {
                src.trainBackupJson()?.let { json ->
                    putText(Paths.TRAIN, json)
                    counts = counts.copy(trainDocs = runCatching { JSONObject(json).optJSONArray("docs")?.length() ?: 0 }.getOrDefault(0))
                }
            }

            // 4. scores
            progress(ExportStep.SCORES, 3 / steps)
            section(ExportStep.SCORES) {
                val s = src.scores().sortedBy { it.date }
                putText(Paths.SCORES_JSON, Codec.encodeScores(s))
                putText(Paths.SCORES_CSV, scoresCsv(s))
                counts = counts.copy(scoreDays = s.size)
            }

            // 5. meditation
            progress(ExportStep.MEDITATION, 4 / steps)
            section(ExportStep.MEDITATION) {
                val m = src.medSessions().sortedBy { it.startMs }
                putText(Paths.MED_JSON, MedCodec.encode(m))
                putText(Paths.MED_CSV, medCsv(m, zone))
                counts = counts.copy(medSessions = m.size)
            }

            // 6. manifest + readme
            progress(ExportStep.FINISH, 5 / steps)
            putText(Paths.README, readme(now, zone, counts, failed))
            val files = written.toList()
            putText(Paths.MANIFEST, manifest(now, appVersion, counts, files, failed))
            zip.finish()
        } finally {
            runCatching { zip.close() }
        }
        progress(ExportStep.FINISH, 1f)
        val paths = written.map { it.first }
        return ExportResult(counts, paths, failed, written.sumOf { it.second.first })
    }

    fun scoresCsv(list: List<DailyScore>): String = Csv.table(
        listOf("date", "recovery", "recovery_status", "strain", "sleep_score", "asleep_min", "in_bed_min", "sleep_need_min", "sleep_debt_min",
            "deep_min", "rem_min", "light_min", "awake_min", "resting_hr", "hrv_rmssd_ms", "resp_rate", "spo2", "steps", "active_kcal", "exercise_min"),
        list.map { s ->
            listOf(s.date.toString(), Csv.num(s.recovery.score), s.recovery.status.name, Csv.num(s.strain.strain?.let { r1(it) }), Csv.num(s.sleep.score),
                Csv.num(r1(s.sleep.asleepMin)), Csv.num(r1(s.sleep.inBedMin)), Csv.num(r1(s.sleep.needMin)), Csv.num(r1(s.sleep.debtMin)),
                Csv.num(r1(s.sleep.deepMin)), Csv.num(r1(s.sleep.remMin)), Csv.num(r1(s.sleep.lightMin)), Csv.num(r1(s.sleep.awakeMin)),
                Csv.num(s.restingHr?.let { r1(it) }), Csv.num(s.hrvRmssd?.let { r1(it) }), Csv.num(s.respRate?.let { r1(it) }), Csv.num(s.spo2?.let { r1(it) }),
                Csv.num(s.steps), Csv.num(s.activeKcal?.let { r1(it) }), Csv.num(s.exerciseMin?.let { r1(it) }))
        })

    fun medCsv(list: List<MedEntry>, zone: ZoneId): String {
        val f = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        return Csv.table(listOf("id", "start_local", "end_local", "mode", "title", "planned_sec", "listened_sec", "completed", "source"),
            list.map { e ->
                listOf(Csv.cell(e.id), f.format(Instant.ofEpochMilli(e.startMs).atZone(zone)), f.format(Instant.ofEpochMilli(e.endMs).atZone(zone)),
                    e.mode.name, Csv.cell(e.title), Csv.num(e.plannedSec), Csv.num(e.listenedSec), e.completed.toString(), e.source.name)
            })
    }

    private fun manifest(now: Long, appVersion: String, c: ExportCounts, files: List<Pair<String, Pair<Long, String>>>, failed: Map<ExportStep, String>): String =
        JSONObject()
            .put("format", FORMAT).put("version", VERSION).put("exportedAt", now).put("exportedAtUtc", Instant.ofEpochMilli(now).toString())
            .put("app", "Pulse").put("appVersion", appVersion)
            .put("counts", JSONObject().put("logs", c.logs).put("schedules", c.schedules).put("mealItems", c.mealItems).put("attachments", c.attachments)
                .put("missingAttachments", c.missingAttachments).put("trainDocs", c.trainDocs).put("scoreDays", c.scoreDays).put("medSessions", c.medSessions))
            .put("files", JSONArray().apply { files.forEach { (p, m) -> put(JSONObject().put("path", p).put("bytes", m.first).put("sha256", m.second)) } })
            .put("failed", JSONObject().apply { failed.forEach { (k, v) -> put(k.name, v) } })
            .put("notIncluded", JSONArray().put("Health Connect / Google Health raw data (owned by those apps; re-syncs)").put("Meal photos (deleted after the AI estimate)")
                .put("AI coach and voice API keys"))
            .toString(2)

    private fun readme(now: Long, zone: ZoneId, c: ExportCounts, failed: Map<ExportStep, String>): String = buildString {
        appendLine("Pulse export · " + DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm z").format(Instant.ofEpochMilli(now).atZone(zone)))
        appendLine()
        appendLine("logs/logs.json         every log entry (meals, water, weight, BP, ECG, supplements, check-ins, …) + supplement schedules")
        appendLine("logs/logs.csv          one row per entry (local time, value, unit, notes, full payload JSON)")
        appendLine("logs/meal_items.csv    one row per food in each meal")
        appendLine("logs/attachments/      ECG files and other attachments, by entry id")
        appendLine("train/train-backup.json workouts, routines, folders, custom exercises (Train > Import reads it)")
        appendLine("scores/                Recovery, Strain and Sleep per day as Pulse computed them")
        appendLine("meditation/            meditation sessions")
        appendLine()
        appendLine("Counts: ${c.logs} log entries · ${c.attachments} attachments · ${c.trainDocs} training items · ${c.scoreDays} scored days · ${c.medSessions} meditation sessions")
        if (c.missingAttachments > 0) appendLine("${c.missingAttachments} attachment file(s) were missing on the phone and are not in the zip.")
        if (failed.isNotEmpty()) appendLine("Not exported: " + failed.entries.joinToString("; ") { "${it.key.label} (${it.value})" })
        appendLine()
        appendLine("This file is not encrypted. It holds health data: keep it somewhere private.")
    }

    private fun r1(v: Double) = Math.round(v * 10) / 10.0

    /** Keeps `<recordId>/<name>` but never lets a name climb out of the attachments folder. */
    fun safePath(name: String): String =
        name.replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." && it != ".." }
            .joinToString("/") { it.replace(Regex("[^A-Za-z0-9._:-]"), "_") }.ifBlank { "file" }

    private fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}

/** The real sources: LogStore, Attachments, TrainRepository, HealthStore (daily_scores), MedLogStore. */
class AndroidExportSource(private val ctx: Context) : ExportSource {
    private val store get() = LogStore.get(ctx)
    override suspend fun logs() = store.allLive()
    override suspend fun schedules() = store.schedules()
    override suspend fun attachments(records: List<LogRecord>): List<ExportFile> {
        val files = Attachments.forContext(ctx)
        return records.flatMap { r -> store.attachments(r.id).map { a -> ExportFile(a.recordId + "/" + File(a.path).name, files.file(a)) } }
    }
    override suspend fun trainBackupJson(): String = TrainRepository.get(ctx).exportJson()
    override suspend fun scores(): List<DailyScore> = HealthStore(ctx).scores(LocalDate.of(2000, 1, 1), LocalDate.of(2999, 12, 31))
    override suspend fun medSessions(): List<MedEntry> = withContext(Dispatchers.IO) { MedLogStore(ctx.filesDir).all() }
}

/** The app's FileProvider (`${applicationId}.files`, res/xml/pulse_file_paths.xml): export zips + camera scratch. */
object PulseFiles {
    fun authority(ctx: Context) = ctx.packageName + ".files"
    fun exportDir(ctx: Context) = File(ctx.cacheDir, "export")

    /** Builds the zip in cacheDir/export (older exports there are removed first) and returns the file. */
    suspend fun exportZip(ctx: Context, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(),
                          progress: (ExportStep, Float) -> Unit = { _, _ -> }): Pair<File, ExportResult> = withContext(Dispatchers.IO) {
        val dir = exportDir(ctx).also { d -> d.listFiles()?.forEach { it.delete() }; d.mkdirs() }
        val f = File(dir, ExportAll.fileName(now, zone))
        val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" }.getOrDefault("")
        val r = f.outputStream().use { ExportAll.write(AndroidExportSource(ctx), it, now, zone, ver, progress) }
        f to r
    }

    /** ACTION_SEND chooser for a zip in [exportDir]. */
    fun shareIntent(ctx: Context, zip: File): Intent {
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, authority(ctx), zip)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Pulse export")
            clipData = ClipData.newRawUri(zip.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Share Pulse export").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Called when the screen closes: the zip in cache is a copy of private health data. */
    fun clearExports(ctx: Context) { exportDir(ctx).listFiles()?.forEach { it.delete() } }
}
