package com.deb.pulse.data.store

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** Attachment kinds (AttachmentRow.kind). Meal photos are never kept (DECISIONS 2026-10-28): they only ever live in [Attachments.tmpDir]. */
enum class AttachmentKind { PHOTO, ECG_PDF, ECG_IMG }

/**
 * App-private log files under `filesDir/logs/` (never on external storage; `allowBackup=false` already):
 * - `logs/<recordId>/<attachmentId>.<ext>`: kept attachments (ECG files), one folder per record.
 * - `logs/tmp/`: scratch for camera captures / picked meal photos before and during the AI estimate (FileProvider
 *   root for TakePicture). Cleared after each estimate and on delete-all.
 *
 * [AttachmentRow.path] is stored relative to [root], so a moved filesDir still resolves. Every path is checked to stay
 * inside [root] (no `..` escapes from a crafted row). Pure java.io, JVM-testable: pass `File(ctx.filesDir, "logs")`.
 */
class Attachments(val root: File, private val clock: () -> Long = System::currentTimeMillis) {
    val tmpDir: File get() = File(root, TMP).also { it.mkdirs() }

    /** Absolute file of a row, or null when the stored path would leave [root]. */
    fun file(row: AttachmentRow): File? = resolve(row.path)

    /**
     * Copies [source] into the record's folder and returns the row to save with the record (not yet in the DB).
     * Throws [IOException] when the copy fails (no partial file is left).
     */
    fun store(recordId: String, kind: AttachmentKind, mime: String, source: InputStream, id: String = UUID.randomUUID().toString()): AttachmentRow {
        require(safeName(recordId) && safeName(id)) { "bad id" }
        val rel = "$recordId/$id.${ext(mime)}"
        val f = resolve(rel) ?: throw IOException("path escapes logs/")
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, ".${f.name}.part")
        try {
            source.use { s -> tmp.outputStream().use { s.copyTo(it) } }
            if (!tmp.renameTo(f)) throw IOException("rename failed")
        } catch (e: IOException) {
            tmp.delete(); throw e
        }
        return AttachmentRow(id, recordId, kind.name, rel, mime, f.length(), clock())
    }

    fun store(recordId: String, kind: AttachmentKind, mime: String, source: File): AttachmentRow =
        store(recordId, kind, mime, source.inputStream())

    /** Deletes the files of [rows] (missing files are fine) and prunes emptied record folders. Returns files removed. */
    fun delete(rows: Collection<AttachmentRow>): Int {
        var n = 0
        for (r in rows) {
            val f = file(r) ?: continue
            if (f.exists() && f.delete()) n++
            f.parentFile?.takeIf { it != root && it.isDirectory && it.list().isNullOrEmpty() }?.delete()
        }
        return n
    }

    /** Removes a record's whole folder (any orphans included). */
    fun deleteRecordDir(recordId: String): Boolean {
        if (!safeName(recordId) || recordId == TMP) return false
        val d = resolve(recordId) ?: return false
        return !d.exists() || d.deleteRecursively()
    }

    /** Empties [tmpDir] (after a meal estimate; [olderThanMs] keeps files of a flow still in progress). */
    fun clearTmp(olderThanMs: Long = 0): Int {
        val now = clock()
        return File(root, TMP).listFiles().orEmpty().count { f -> now - f.lastModified() >= olderThanMs && f.deleteRecursively() }
    }

    /** Delete-all: every file under `logs/`. */
    fun deleteAll(): Boolean = !root.exists() || root.deleteRecursively()

    /** Total bytes under `logs/` (Data controls). */
    fun usedBytes(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    /** Files under logs/ (tmp excluded) that no row references; for a startup sweep. */
    fun orphans(known: Collection<AttachmentRow>): List<File> {
        val keep = known.mapNotNull { file(it)?.canonicalFile }.toSet()
        return root.listFiles().orEmpty().filter { it.isDirectory && it.name != TMP }
            .flatMap { it.listFiles().orEmpty().toList() }.filter { it.isFile && it.canonicalFile !in keep }
    }

    private fun resolve(rel: String): File? {
        val base = root.canonicalFile
        val f = File(base, rel).canonicalFile
        return f.takeIf { it.path.startsWith(base.path + File.separator) }
    }

    companion object {
        const val DIR = "logs"
        const val TMP = "tmp"
        private val SAFE = Regex("[A-Za-z0-9._:-]{1,80}")
        fun safeName(s: String) = SAFE.matches(s) && s != "." && s != ".."
        fun forContext(ctx: android.content.Context) = Attachments(File(ctx.filesDir, DIR))
        fun ext(mime: String): String = when (mime.lowercase()) {
            "application/pdf" -> "pdf"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "image/heic", "image/heif" -> "heic"
            else -> "bin"
        }
    }
}
