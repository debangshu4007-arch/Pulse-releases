package com.deb.pulse.ble

import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import com.deb.pulse.data.HcAvailability
import com.deb.pulse.data.HealthConnectRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** One strap sample: time (epoch ms), bpm, the RR intervals that came with it. */
data class StrapSample(val t: Long, val bpm: Int, val rr: List<Double> = emptyList())

/** Saved chest-strap samples of one workout (files/hrm/<workoutId>.json). Pure codec. */
object StrapCodec {
    fun encode(workoutId: String, device: String?, samples: List<StrapSample>): String = JSONObject().apply {
        put("format", "pulse-hrm"); put("version", 1); put("workoutId", workoutId); device?.let { put("device", it) }
        put("samples", JSONArray().apply { samples.forEach { s -> put(JSONArray().put(s.t).put(s.bpm).apply { if (s.rr.isNotEmpty()) put(JSONArray(s.rr.map { Math.round(it * 10) / 10.0 })) }) } })
    }.toString()

    fun decode(text: String): List<StrapSample> = runCatching {
        val a = JSONObject(text).getJSONArray("samples")
        (0 until a.length()).map { i ->
            val x = a.getJSONArray(i)
            StrapSample(x.getLong(0), x.getInt(1), x.optJSONArray(2)?.let { r -> (0 until r.length()).map { r.getDouble(it) } }.orEmpty())
        }
    }.getOrDefault(emptyList())

    /** Splits samples into Health Connect records: a new record after a gap over [gapMs] or every [maxMs]. */
    fun chunks(samples: List<StrapSample>, gapMs: Long = 120_000, maxMs: Long = 3_600_000): List<List<StrapSample>> {
        val out = mutableListOf<MutableList<StrapSample>>()
        for (s in samples.sortedBy { it.t }) {
            val cur = out.lastOrNull()
            if (cur == null || s.t - cur.last().t > gapMs || s.t - cur.first().t > maxMs) out += mutableListOf(s) else cur += s
        }
        return out
    }

    /** Live-workout summary from the strap: average / max bpm and RMSSD of the whole session. */
    fun summary(samples: List<StrapSample>): Triple<Double?, Int?, Double?> {
        if (samples.isEmpty()) return Triple(null, null, null)
        return Triple(samples.map { it.bpm }.average(), samples.maxOf { it.bpm }, HrmProtocol.rmssd(samples.flatMap { it.rr }, minPairs = 30))
    }
}

/**
 * Where strap readings go: (1) the running workout's own sample file, saved when the workout ends; (2) Health Connect
 * as HeartRateRecord (device type chest strap, clientRecordId pulse-hrm-<first ms>) once a minute and on disconnect,
 * when Pulse may write heart rate. Pulse's own heart rate is read back as a chest-strap origin, so it replaces the
 * watch's heart rate inside the workout window (SourceResolver.overlayHr) and feeds workout strain.
 */
object HrmRecorder {
    private const val TAG = "PulseHrm"
    val WRITE_HR: String = HealthPermission.getWritePermission(HeartRateRecord::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var app: Context? = null
    private val pending = mutableListOf<StrapSample>()
    private val session = mutableListOf<StrapSample>()
    private var sessionId: String? = null
    private var lastFlush = 0L

    fun init(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        // Follow the live workout: samples are tagged to the active workout and saved when it ends.
        scope.launch {
            runCatching {
                com.deb.pulse.train.data.TrainRepository.get(ctx.applicationContext).active.collect { w -> onActive(w?.id) }
            }.onFailure { Log.w(TAG, "workout follow failed", it) }
        }
    }

    fun dir(ctx: Context) = File(ctx.filesDir, "hrm").apply { mkdirs() }
    fun file(ctx: Context, workoutId: String) = File(dir(ctx), "$workoutId.json")

    /** Saved strap samples of a workout (empty when none). */
    fun samplesFor(ctx: Context, workoutId: String): List<StrapSample> =
        file(ctx, workoutId).takeIf { it.exists() }?.let { StrapCodec.decode(it.readText()) }.orEmpty()

    private suspend fun onActive(id: String?) = lock.withLock {
        val old = sessionId
        if (old == id) return@withLock
        if (old != null && session.isNotEmpty()) saveSession(old, session.toList())
        session.clear()
        sessionId = id
        // A workout started with a paired strap that isn't connected: connect it.
        val ctx = app
        if (id != null && ctx != null) runCatching {
            val s = HrmManager.init(ctx).state.value
            if (s.saved != null && !s.connected) kotlinx.coroutines.withContext(Dispatchers.Main) { HrmManager.connect(ctx, auto = false) }
        }
    }

    private fun saveSession(id: String, samples: List<StrapSample>) {
        val ctx = app ?: return
        runCatching { file(ctx, id).writeText(StrapCodec.encode(id, HrmManager.state.value.saved?.name, samples)) }
            .onFailure { Log.w(TAG, "session save failed", it) }
        flush()
    }

    suspend fun add(t: Long, bpm: Int, rr: List<Double>) {
        val s = StrapSample(t, bpm, rr)
        val due = lock.withLock {
            pending += s
            if (sessionId != null) session += s
            pending.size >= 120 || t - lastFlush > 60_000
        }
        if (due) flushNow()
    }

    fun flush() { scope.launch { flushNow() } }

    private suspend fun flushNow() {
        val ctx = app ?: return
        val batch = lock.withLock { val b = pending.toList(); pending.clear(); lastFlush = System.currentTimeMillis(); b }
        if (batch.isEmpty()) return
        runCatching { writeHc(ctx, batch) }.onFailure { Log.w(TAG, "HC heart-rate write failed", it) }
    }

    private suspend fun writeHc(ctx: Context, batch: List<StrapSample>) {
        if (HealthConnectRepository.availability(ctx) != HcAvailability.AVAILABLE) return
        val client = HealthConnectClient.getOrCreate(ctx, HealthConnectRepository.PROVIDER)
        val granted = withTimeoutOrNull(8_000) { client.permissionController.getGrantedPermissions() } ?: return
        if (WRITE_HR !in granted) return
        val zone = ZoneId.systemDefault()
        val records = StrapCodec.chunks(batch).map { c ->
            val start = Instant.ofEpochMilli(c.first().t)
            val end = Instant.ofEpochMilli(c.last().t + 1_000)
            HeartRateRecord(
                startTime = start, startZoneOffset = zone.rules.getOffset(start), endTime = end, endZoneOffset = zone.rules.getOffset(end),
                samples = c.map { HeartRateRecord.Sample(Instant.ofEpochMilli(it.t), it.bpm.toLong()) },
                metadata = Metadata.activelyRecorded(Device(type = Device.TYPE_CHEST_STRAP), clientRecordId = "pulse-hrm-${c.first().t}", clientRecordVersion = c.last().t),
            )
        }
        withTimeoutOrNull(10_000) { client.insertRecords(records) }
    }
}
