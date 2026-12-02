package com.deb.pulse.data.hcwrite

import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.feature.ExperimentalMindfulnessSessionApi
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Pressure
import androidx.health.connect.client.units.Volume
import com.deb.pulse.data.HcAvailability
import com.deb.pulse.data.HealthConnectRepository
import com.deb.pulse.data.store.LogStore
import com.deb.pulse.log.BodyPosition
import com.deb.pulse.log.BpLocation
import com.deb.pulse.log.LogIds
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.MealType
import com.deb.pulse.log.MetricKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneOffset
import kotlin.reflect.KClass

/** The Health Connect calls the writer needs (fake in tests, [AndroidHcLogClient] on device). Failures throw. */
interface HcLogClient {
    suspend fun availability(): HcAvailability
    suspend fun granted(): Set<String>
    /** True when [type] needs no feature, or its HC feature (mindfulness) is available on this device. */
    suspend fun featureAvailable(type: HcType): Boolean
    /** One insertRecords call (all-or-nothing). Same clientRecordId + higher version replaces the HC record. */
    suspend fun insert(specs: List<HcRecordSpec>)
    suspend fun deleteByClientIds(type: HcType, clientIds: List<String>)
    /** Deletes every [type] record Pulse wrote (HC only lets an app range-delete its own records). */
    suspend fun deleteAllOwn(type: HcType)
}

/** The log-store calls the writer needs ([LogStore] adapter: [asHcSource]). */
interface HcLogSource {
    suspend fun dirtyForHc(limit: Int): List<LogRecord>
    /** False = the row was hard-deleted meanwhile (its clientRecordId must be deleted from HC). */
    suspend fun markHcSynced(id: String, version: Long): Boolean
    suspend fun pendingHcDeletes(): List<LogRecord>
    suspend fun confirmHcDeleted(ids: List<String>)
    /** Live own rows of [keys] (rewritten after a permission grant). */
    suspend fun liveOwn(keys: Set<MetricKey>): List<LogRecord>
}

fun LogStore.asHcSource(): HcLogSource = object : HcLogSource {
    override suspend fun dirtyForHc(limit: Int) = this@asHcSource.dirtyForHc(limit)
    override suspend fun markHcSynced(id: String, version: Long) = this@asHcSource.markHcSynced(id, version)
    override suspend fun pendingHcDeletes() = this@asHcSource.pendingHcDeletes()
    override suspend fun confirmHcDeleted(ids: List<String>) = this@asHcSource.confirmHcDeleted(ids)
    override suspend fun liveOwn(keys: Set<MetricKey>) = this@asHcSource.allLive().filter { it.metricKey in keys && it.sourceType.isOwn }
}

/** Outcome of writing one record. */
enum class HcWriteStatus {
    /** Primary record (and every permitted secondary) is in HC at this version. */
    WRITTEN,
    /** Nothing to write (local-only metric, or values HC rejects): marked synced so it is not retried. */
    SKIPPED,
    /** HC not installed / needs update: stays dirty. */
    UNAVAILABLE,
    /** Primary write permission not granted: stays dirty (asked on first save; retried after a grant). */
    NO_PERMISSION,
    /** Mindfulness feature not on this HC version: stays dirty until it is. */
    FEATURE_UNAVAILABLE,
    /** HC call failed / timed out: stays dirty, the scheduler retries. */
    FAILED,
    /** Written, but the row was deleted meanwhile: the HC copy was deleted again. */
    DELETED_MEANWHILE,
}

data class HcWriteResult(
    val id: String,
    val status: HcWriteStatus,
    /** Secondary types not written for lack of permission (e.g. body fat on a weight). */
    val missingTypes: Set<HcType> = emptySet(),
    val skipped: List<String> = emptyList(),
    val error: String? = null,
)

data class HcSyncReport(val writes: List<HcWriteResult>, val deleted: List<String>, val deleteFailed: List<String>) {
    val written get() = writes.count { it.status == HcWriteStatus.WRITTEN }
    val stillDirty get() = writes.count { it.status in DIRTY }
    private companion object {
        val DIRTY = setOf(HcWriteStatus.UNAVAILABLE, HcWriteStatus.NO_PERMISSION, HcWriteStatus.FEATURE_UNAVAILABLE, HcWriteStatus.FAILED)
    }
}

/**
 * Writes Pulse-authored logs to Health Connect (AUDIT §B). Call [writeNow] right after a save, [syncPending] from the
 * scheduler (retries dirty rows and pending deletes), [resync] after the user grants a permission, and
 * [deleteFromHc] before LogStore.deleteAll. Every operation is serialized by one mutex, so a save and a scheduled run
 * never write the same row twice at once. Never throws: failures leave the row dirty.
 */
class HcLogWriter(private val client: HcLogClient, private val source: HcLogSource) {
    private val lock = Mutex()

    suspend fun writeNow(record: LogRecord): HcWriteResult = lock.withLock { writeOne(record, client.safeGranted(), cache = mutableMapOf()) }

    /** Dirty rows (oldest change first) + pending deletes. */
    suspend fun syncPending(limit: Int = 200): HcSyncReport = lock.withLock {
        val avail = runCatching { client.availability() }.getOrDefault(HcAvailability.UPDATE_REQUIRED)
        val dirty = runCatching { source.dirtyForHc(limit) }.getOrDefault(emptyList())
        if (avail != HcAvailability.AVAILABLE) {
            // Standalone HC app uninstalled = its data is gone with it: pending deletes have nothing left to delete.
            val del = if (avail == HcAvailability.NOT_INSTALLED) confirmAllPending() else emptyList()
            return@withLock HcSyncReport(dirty.map { HcWriteResult(it.id, HcWriteStatus.UNAVAILABLE) }, del, emptyList())
        }
        val granted = client.safeGranted()
        val cache = mutableMapOf<HcType, Boolean>()
        val writes = dirty.map { writeOne(it, granted, cache, availabilityChecked = true) }
        val (ok, failed) = deletePending(granted)
        HcSyncReport(writes, ok, failed)
    }

    /** Re-write every live own row of [keys] (call with [HcLogPermissions.metricsUnlockedBy] after a grant). */
    suspend fun resync(keys: Set<MetricKey>): List<HcWriteResult> = lock.withLock {
        if (keys.isEmpty()) return@withLock emptyList()
        val granted = client.safeGranted()
        val cache = mutableMapOf<HcType, Boolean>()
        runCatching { source.liveOwn(keys) }.getOrDefault(emptyList()).map { writeOne(it, granted, cache, force = true) }
    }

    /**
     * Delete-all: removes the given clientRecordIds (LogStore.hcClientIds) from every log HC type, then range-deletes
     * whatever else Pulse wrote of those types (catches a write whose local bookkeeping was lost). Returns null on
     * success, else a short reason. Types without write permission are skipped (HC refuses them anyway).
     */
    suspend fun deleteFromHc(clientIds: List<String>, purgeOwn: Boolean = true): String? = lock.withLock {
        if (runCatching { client.availability() }.getOrNull() != HcAvailability.AVAILABLE) return@withLock "Health Connect unavailable"
        val granted = client.safeGranted()
        val errors = mutableListOf<String>()
        for (t in HcType.entries) {
            if (t.writePermission !in granted) continue
            runCatching {
                clientIds.distinct().chunked(CHUNK).forEach { client.deleteByClientIds(t, it) }
                if (purgeOwn) client.deleteAllOwn(t)
            }.onFailure { errors += "${t.recordName}: ${it.message}" }
        }
        errors.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }

    // ------------------------------------------------------------------------------------------------- internals
    private suspend fun writeOne(
        r: LogRecord, granted: Set<String>, cache: MutableMap<HcType, Boolean>,
        availabilityChecked: Boolean = false, force: Boolean = false,
    ): HcWriteResult {
        if (r.isDeleted || r.sourceType.isImport) return HcWriteResult(r.id, HcWriteStatus.SKIPPED)
        if (!force && !r.needsHcWrite) return HcWriteResult(r.id, HcWriteStatus.SKIPPED)
        if (!availabilityChecked && runCatching { client.availability() }.getOrNull() != HcAvailability.AVAILABLE)
            return HcWriteResult(r.id, HcWriteStatus.UNAVAILABLE)
        val m = HcLogMapping.map(r)
        val wasWritten = r.hcClientId != null
        val primaryType = HcLogMapping.typesFor(r.metricKey).firstOrNull() ?: return HcWriteResult(r.id, HcWriteStatus.SKIPPED)
        if (primaryType.writePermission !in granted) return HcWriteResult(r.id, HcWriteStatus.NO_PERMISSION, skipped = m.skipped)
        if (primaryType.needsFeature && !feature(primaryType, cache)) return HcWriteResult(r.id, HcWriteStatus.FEATURE_UNAVAILABLE)

        val writable = m.specs.filter { it.type.writePermission in granted && (!it.type.needsFeature || feature(it.type, cache)) }
        val missing = m.specs.map { it.type }.toSet() - writable.map { it.type }.toSet()
        try {
            if (writable.isNotEmpty()) client.insert(writable)
            // An edit dropped a reading (e.g. body fat off a weight) or made it unwritable: delete the stale HC copy.
            if (wasWritten) m.cleanup.filter { it.writePermission in granted }.forEach { client.deleteByClientIds(it, listOf(r.hcClientIdFor)) }
        } catch (e: Exception) {
            warn("write ${r.metricKey} ${r.id}", e)
            return HcWriteResult(r.id, HcWriteStatus.FAILED, missing, m.skipped, e.message ?: e.javaClass.simpleName)
        }
        val still = runCatching { source.markHcSynced(r.id, r.updatedAt) }.getOrElse { return HcWriteResult(r.id, HcWriteStatus.FAILED, missing, m.skipped, it.message) }
        if (!still) {
            runCatching { HcLogMapping.typesFor(r.metricKey).filter { it.writePermission in granted }.forEach { client.deleteByClientIds(it, listOf(r.hcClientIdFor)) } }
            return HcWriteResult(r.id, HcWriteStatus.DELETED_MEANWHILE)
        }
        return HcWriteResult(r.id, if (writable.isEmpty()) HcWriteStatus.SKIPPED else HcWriteStatus.WRITTEN, missing, m.skipped)
    }

    /** Pending soft deletes, grouped by type; a row is confirmed only when every type it may have was deleted. */
    private suspend fun deletePending(granted: Set<String>): Pair<List<String>, List<String>> {
        val pending = runCatching { source.pendingHcDeletes() }.getOrDefault(emptyList())
        if (pending.isEmpty()) return emptyList<String>() to emptyList()
        val failedIds = mutableSetOf<String>()
        val byType = mutableMapOf<HcType, MutableList<LogRecord>>()
        pending.forEach { r -> HcLogMapping.typesFor(r.metricKey).forEach { byType.getOrPut(it) { mutableListOf() } += r } }
        // A local-only metric with a client id (shouldn't happen) has no types and is simply confirmed.
        for ((t, rows) in byType) {
            if (t.writePermission !in granted) { failedIds += rows.map { it.id }; continue }
            for (chunk in rows.chunked(CHUNK)) {
                runCatching { client.deleteByClientIds(t, chunk.map { it.hcClientId ?: it.hcClientIdFor }) }
                    .onFailure { e -> warn("delete ${t.recordName}", e); failedIds += chunk.map { it.id } }
            }
        }
        val ok = pending.map { it.id }.filter { it !in failedIds }
        if (ok.isNotEmpty()) runCatching { source.confirmHcDeleted(ok) }.onFailure { return emptyList<String>() to pending.map { it.id } }
        return ok to failedIds.toList()
    }

    private suspend fun confirmAllPending(): List<String> {
        val ids = runCatching { source.pendingHcDeletes() }.getOrDefault(emptyList()).map { it.id }
        if (ids.isNotEmpty()) runCatching { source.confirmHcDeleted(ids) }
        return ids
    }

    private suspend fun feature(t: HcType, cache: MutableMap<HcType, Boolean>): Boolean =
        cache.getOrPut(t) { runCatching { client.featureAvailable(t) }.getOrDefault(false) }

    private suspend fun HcLogClient.safeGranted(): Set<String> = runCatching { granted() }.getOrDefault(emptySet())

    companion object {
        const val TAG = "PulseHcLog"
        const val CHUNK = 500

        @Volatile private var inst: HcLogWriter? = null
        fun get(ctx: Context): HcLogWriter = inst ?: synchronized(this) {
            inst ?: HcLogWriter(AndroidHcLogClient(ctx.applicationContext), LogStore.get(ctx).asHcSource()).also { inst = it }
        }
    }
}

private fun warn(msg: String, e: Throwable) { runCatching { Log.w(HcLogWriter.TAG, msg, e) } }

/** spec -> androidx Record. Pure constructor calls, JVM-testable. */
@OptIn(ExperimentalMindfulnessSessionApi::class)
object HcRecordFactory {
    private val PHONE = Device(type = Device.TYPE_PHONE)

    fun metadata(s: HcRecordSpec): Metadata = Metadata.manualEntry(clientRecordId = s.clientRecordId, clientRecordVersion = s.version, device = PHONE)

    fun kclass(t: HcType): KClass<out Record> = when (t) {
        HcType.NUTRITION -> NutritionRecord::class
        HcType.HYDRATION -> HydrationRecord::class
        HcType.WEIGHT -> WeightRecord::class
        HcType.HEIGHT -> HeightRecord::class
        HcType.BODY_FAT -> BodyFatRecord::class
        HcType.LEAN_BODY_MASS -> LeanBodyMassRecord::class
        HcType.BODY_WATER_MASS -> BodyWaterMassRecord::class
        HcType.BLOOD_PRESSURE -> BloodPressureRecord::class
        HcType.MINDFULNESS -> MindfulnessSessionRecord::class
    }

    private fun i(ms: Long) = Instant.ofEpochMilli(ms)
    private fun o(sec: Int?) = sec?.let { ZoneOffset.ofTotalSeconds(it) }

    fun toRecord(s: HcRecordSpec): Record = when (s) {
        is NutritionSpec -> NutritionRecord(
            startTime = i(s.start), startZoneOffset = o(s.startOffsetSec), endTime = i(s.end), endZoneOffset = o(s.endOffsetSec),
            metadata = metadata(s),
            energy = s.kcal?.let { Energy.kilocalories(it) },
            protein = s.proteinG?.let { Mass.grams(it) },
            totalCarbohydrate = s.carbsG?.let { Mass.grams(it) },
            totalFat = s.fatG?.let { Mass.grams(it) },
            dietaryFiber = s.fiberG?.let { Mass.grams(it) },
            sugar = s.sugarG?.let { Mass.grams(it) },
            sodium = s.sodiumG?.let { Mass.grams(it) },
            caffeine = s.caffeineG?.let { Mass.grams(it) },
            name = s.name,
            mealType = mealType(s.mealType),
        )
        is HydrationSpec -> HydrationRecord(i(s.start), o(s.startOffsetSec), i(s.end), o(s.endOffsetSec), Volume.liters(s.liters), metadata(s))
        is WeightSpec -> WeightRecord(i(s.time), o(s.offsetSec), Mass.kilograms(s.kg), metadata(s))
        is HeightSpec -> HeightRecord(i(s.time), o(s.offsetSec), Length.meters(s.meters), metadata(s))
        is BodyFatSpec -> BodyFatRecord(i(s.time), o(s.offsetSec), Percentage(s.pct), metadata(s))
        is LeanBodyMassSpec -> LeanBodyMassRecord(i(s.time), o(s.offsetSec), Mass.kilograms(s.kg), metadata(s))
        is BodyWaterMassSpec -> BodyWaterMassRecord(i(s.time), o(s.offsetSec), Mass.kilograms(s.kg), metadata(s))
        is BloodPressureSpec -> BloodPressureRecord(
            time = i(s.time), zoneOffset = o(s.offsetSec), metadata = metadata(s),
            systolic = Pressure.millimetersOfMercury(s.systolic.toDouble()), diastolic = Pressure.millimetersOfMercury(s.diastolic.toDouble()),
            bodyPosition = bodyPosition(s.position), measurementLocation = location(s.location),
        )
        is MindfulnessSpec -> MindfulnessSessionRecord(
            startTime = i(s.start), startZoneOffset = o(s.startOffsetSec), endTime = i(s.end), endZoneOffset = o(s.endOffsetSec),
            metadata = metadata(s), mindfulnessSessionType = sessionType(s.sessionType), title = s.title, notes = null,
        )
    }

    fun mealType(m: MealType): Int = when (m) {
        MealType.BREAKFAST -> androidx.health.connect.client.records.MealType.MEAL_TYPE_BREAKFAST
        MealType.LUNCH -> androidx.health.connect.client.records.MealType.MEAL_TYPE_LUNCH
        MealType.DINNER -> androidx.health.connect.client.records.MealType.MEAL_TYPE_DINNER
        MealType.SNACK -> androidx.health.connect.client.records.MealType.MEAL_TYPE_SNACK
        MealType.UNKNOWN -> androidx.health.connect.client.records.MealType.MEAL_TYPE_UNKNOWN
    }

    fun bodyPosition(p: BodyPosition): Int = when (p) {
        BodyPosition.STANDING_UP -> BloodPressureRecord.BODY_POSITION_STANDING_UP
        BodyPosition.SITTING_DOWN -> BloodPressureRecord.BODY_POSITION_SITTING_DOWN
        BodyPosition.LYING_DOWN -> BloodPressureRecord.BODY_POSITION_LYING_DOWN
        BodyPosition.RECLINING -> BloodPressureRecord.BODY_POSITION_RECLINING
        BodyPosition.UNKNOWN -> BloodPressureRecord.BODY_POSITION_UNKNOWN
    }

    fun location(l: BpLocation): Int = when (l) {
        BpLocation.LEFT_WRIST -> BloodPressureRecord.MEASUREMENT_LOCATION_LEFT_WRIST
        BpLocation.RIGHT_WRIST -> BloodPressureRecord.MEASUREMENT_LOCATION_RIGHT_WRIST
        BpLocation.LEFT_UPPER_ARM -> BloodPressureRecord.MEASUREMENT_LOCATION_LEFT_UPPER_ARM
        BpLocation.RIGHT_UPPER_ARM -> BloodPressureRecord.MEASUREMENT_LOCATION_RIGHT_UPPER_ARM
        BpLocation.UNKNOWN -> BloodPressureRecord.MEASUREMENT_LOCATION_UNKNOWN
    }

    fun sessionType(t: HcMindfulnessType): Int = when (t) {
        HcMindfulnessType.MEDITATION -> MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_MEDITATION
        HcMindfulnessType.BREATHING -> MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_BREATHING
        HcMindfulnessType.UNGUIDED -> MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_UNGUIDED
    }

    /** Import-side helper: how to treat a record read from HC (rule 1: own writes are linked, never imported). */
    fun origin(r: Record): HcOrigin = HcOwnOrigin.classify(r.metadata.clientRecordId, r.metadata.dataOrigin.packageName)
}

/** Real Health Connect, every call bounded to 10 s like HealthWorkouts (a stuck binder is abandoned, not awaited). */
@OptIn(ExperimentalMindfulnessSessionApi::class)
class AndroidHcLogClient(private val ctx: Context) : HcLogClient {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private suspend fun <T> timed(block: suspend () -> T): T {
        val d = scope.async { runCatching { block() } }
        val r = withTimeoutOrNull(TIMEOUT) { d.await() } ?: run { d.cancel(); throw IllegalStateException("Health Connect didn't answer") }
        return r.getOrThrow()
    }

    private fun client(): HealthConnectClient =
        runCatching { HealthConnectClient.getOrCreate(ctx, HealthConnectRepository.PROVIDER) }.getOrNull() ?: HealthConnectClient.getOrCreate(ctx)

    override suspend fun availability(): HcAvailability = withContext(Dispatchers.IO) { HealthConnectRepository.availability(ctx) }
    override suspend fun granted(): Set<String> = timed { client().permissionController.getGrantedPermissions() }
    override suspend fun featureAvailable(type: HcType): Boolean = when (type) {
        HcType.MINDFULNESS -> timed {
            client().features.getFeatureStatus(HealthConnectFeatures.FEATURE_MINDFULNESS_SESSION) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        }
        else -> true
    }
    override suspend fun insert(specs: List<HcRecordSpec>) { timed { client().insertRecords(specs.map(HcRecordFactory::toRecord)) } }
    override suspend fun deleteByClientIds(type: HcType, clientIds: List<String>) {
        if (clientIds.isEmpty()) return
        timed { client().deleteRecords(HcRecordFactory.kclass(type), recordIdsList = emptyList(), clientRecordIdsList = clientIds) }
    }
    override suspend fun deleteAllOwn(type: HcType) {
        timed { client().deleteRecords(HcRecordFactory.kclass(type), TimeRangeFilter.after(Instant.EPOCH)) }
    }

    private companion object { const val TIMEOUT = 10_000L }
}
