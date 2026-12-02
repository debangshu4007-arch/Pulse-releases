package com.deb.pulse.importer.apple

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Xml
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.xmlpull.v1.XmlPullParser
import java.io.FilterInputStream
import java.io.InputStream
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CancellationException
import java.util.zip.ZipInputStream

/** Which part of the export to bring in. */
enum class AppleRange(val label: String, val years: Long?) { ALL("Everything", null), TWO_YEARS("Last 2 years", 2), ONE_YEAR("Last year", 1), THREE_MONTHS("Last 3 months", null) }

sealed interface AppleImportState {
    data object Idle : AppleImportState
    /** [fraction] of the file read (null = size unknown), [records] samples kept so far. */
    data class Running(val fraction: Float?, val records: Long, val workouts: Long, val phase: String) : AppleImportState
    data class Done(val meta: AppleImportMeta, val addedDays: Int, val skipped: Long) : AppleImportState
    data class Failed(val message: String) : AppleImportState
    data object Cancelled : AppleImportState
}

/** Counts bytes pulled through (compressed bytes of the zip = honest progress). */
private class CountingStream(s: InputStream, val onRead: (Long) -> Unit) : FilterInputStream(s) {
    var count = 0L
    override fun read(): Int = super.read().also { if (it >= 0) { count++; onRead(count) } }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) { count += it; onRead(count) } }
}

/**
 * v1.1 Settings › Import › Apple Health export. Streams export.zip (or a bare export.xml) from the storage access
 * framework: zip entry → XmlPullParser → [AppleHealthAggregator] → [AppleHealthStore]. One import at a time; cancel
 * stops at the next element batch and keeps nothing from the cancelled run.
 */
object AppleHealthImporter {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<AppleImportState>(AppleImportState.Idle)
    val state: StateFlow<AppleImportState> = _state.asStateFlow()
    @Volatile private var job: Job? = null
    @Volatile private var cancel = false

    fun reset() { if (job?.isActive != true) _state.value = AppleImportState.Idle }

    fun cancel() { cancel = true }

    fun filterFor(range: AppleRange, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): AppleFilter = when {
        range == AppleRange.THREE_MONTHS -> AppleFilter(today.minusMonths(3).atStartOfDay(zone).toInstant())
        range.years != null -> AppleFilter(today.minusYears(range.years).atStartOfDay(zone).toInstant())
        else -> AppleFilter()
    }

    fun start(ctx: Context, uri: Uri, range: AppleRange) {
        if (job?.isActive == true) return
        cancel = false
        val app = ctx.applicationContext
        _state.value = AppleImportState.Running(0f, 0, 0, "Opening file")
        job = scope.launch {
            _state.value = runCatching { run(app, uri, range) }.getOrElse { e ->
                when (e) {
                    is CancellationException -> AppleImportState.Cancelled
                    is OutOfMemoryError -> AppleImportState.Failed("Not enough memory for the whole export. Try \"Last 2 years\".")
                    else -> AppleImportState.Failed(e.message ?: e.javaClass.simpleName)
                }
            }
        }
    }

    private fun size(ctx: Context, uri: Uri): Long? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null }
    }.getOrNull()?.takeIf { it > 0 }

    private suspend fun run(ctx: Context, uri: Uri, range: AppleRange): AppleImportState {
        val zone = ZoneId.systemDefault()
        val total = size(ctx, uri)
        val agg = AppleHealthAggregator(zone)
        var lastUi = 0L
        val input = ctx.contentResolver.openInputStream(uri) ?: return AppleImportState.Failed("Couldn't open that file")
        var parser: AppleHealthParser? = null
        input.use { raw ->
            val counting = CountingStream(raw.buffered(256 * 1024)) {}
            val head = java.io.BufferedInputStream(counting, 64 * 1024)
            head.mark(4)
            val magic = ByteArray(2); val n = head.read(magic); head.reset()
            val isZip = n == 2 && magic[0] == 'P'.code.toByte() && magic[1] == 'K'.code.toByte()
            val xmlStream: InputStream = if (isZip) {
                val z = ZipInputStream(head)
                var e = z.nextEntry
                while (e != null && !(e.name.endsWith("export.xml") && !e.name.contains("__MACOSX"))) e = z.nextEntry
                if (e == null) return AppleImportState.Failed("No export.xml inside that zip. Pick the export.zip the Health app made.")
                z
            } else head
            val p = AppleHealthParser(filterFor(range, LocalDate.now(zone), zone), cancelled = { cancel }, onTick = {
                val now = System.currentTimeMillis()
                if (now - lastUi > 250) {
                    lastUi = now
                    val ps = parser
                    _state.value = AppleImportState.Running(total?.let { (counting.count.toFloat() / it).coerceIn(0f, 1f) }, ps?.records ?: 0, ps?.workouts ?: 0, "Reading")
                }
            })
            parser = p
            val xp = Xml.newPullParser()
            xp.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            xp.setInput(xmlStream, "UTF-8")
            p.parse(xp, agg::add, agg::add)
        }
        val ps = parser!!
        if (cancel) throw CancellationException()
        _state.value = AppleImportState.Running(1f, ps.records, ps.workouts, "Building days")
        val profile = com.deb.pulse.data.Stores(ctx).currentSettings().profile
        val result = agg.build(profile)
        if (cancel) throw CancellationException()
        if (result.days.isEmpty() && result.body.isEmpty()) return AppleImportState.Failed(
            if (ps.records == 0L) "No supported data in that range." else "Nothing to import in that range.")
        _state.value = AppleImportState.Running(1f, ps.records, ps.workouts, "Saving")
        val before = AppleHealthStore.days(ctx).keys
        val meta = AppleHealthStore.save(ctx, result)
        // v1.3: imported body weights land in the Weight log (deduped; History picks the workouts up from the store)
        runCatching { AppleHealthLink.syncWeights(ctx, force = true) }
        // Rescore from the oldest imported day on the next sync (Refresher keys on the store stamp).
        runCatching { androidx.work.WorkManager.getInstance(ctx).enqueue(androidx.work.OneTimeWorkRequestBuilder<com.deb.pulse.data.sync.SyncWorker>().build()) }
        return AppleImportState.Done(meta, result.days.count { it.inputs.date !in before }, ps.skipped)
    }

}
