package com.deb.pulse.data

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.deb.pulse.log.BmiInputs
import com.deb.pulse.log.BodyPosition
import com.deb.pulse.log.Bp
import com.deb.pulse.log.BpLocation
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.Units
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * v1.1 (shell): height typed in Settings → Profile (manual fallback for BMI). Own small prefs file so no shared
 * DataStore is touched; the save time travels with the value so a newer manual height beats an older scale reading.
 */
object ProfileBody {
    data class Height(val cm: Double, val ts: Long)
    private const val FILE = "pulse_profile_body"
    private val state = MutableStateFlow<Height?>(null)
    @Volatile private var loaded = false
    val height: StateFlow<Height?> get() = state.asStateFlow()

    fun load(ctx: Context): Height? {
        if (!loaded) synchronized(this) {
            if (!loaded) {
                val sp = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
                state.value = sp.getString("height_cm", null)?.toDoubleOrNull()?.let { Height(it, sp.getLong("height_ts", 0L)) }
                loaded = true
            }
        }
        return state.value
    }

    fun setHeight(ctx: Context, cm: Double?, now: Long = System.currentTimeMillis()) {
        val sp = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (cm == null) sp.edit().remove("height_cm").remove("height_ts").apply()
        else sp.edit().putString("height_cm", cm.toString()).putLong("height_ts", now).apply()
        loaded = true
        state.value = cm?.let { Height(it, now) }
    }

    /** Tests / renders. */
    fun resetForTest(h: Height? = null) { loaded = true; state.value = h }
}

/**
 * v1.1 (shell): the latest weight and height Health Connect holds (any app: Eufy, Withings, Fitbit…), read on demand
 * with the READ_WEIGHT / READ_HEIGHT permissions already in the manifest. Nothing here is stored; a failed or
 * unpermitted read leaves the last value (or null).
 */
object BodyHc {
    data class Latest(val weight: BmiInputs.Reading? = null, val height: BmiInputs.Reading? = null, val heightAllowed: Boolean = false, val weightAllowed: Boolean = false)
    private val state = MutableStateFlow(Latest())
    val latest: StateFlow<Latest> get() = state.asStateFlow()

    val READ_PERMISSIONS: Set<String> = setOf(HealthPermission.getReadPermission(HeightRecord::class), HealthPermission.getReadPermission(WeightRecord::class))

    suspend fun refresh(ctx: Context): Latest = withContext(Dispatchers.IO) {
        val out = runCatching {
            if (HealthConnectRepository.availability(ctx) != HcAvailability.AVAILABLE) return@runCatching Latest()
            val client = HealthConnectClient.getOrCreate(ctx, HealthConnectRepository.PROVIDER)
            val granted = client.permissionController.getGrantedPermissions()
            val hOk = HealthPermission.getReadPermission(HeightRecord::class) in granted
            val wOk = HealthPermission.getReadPermission(WeightRecord::class) in granted
            val now = Instant.now()
            val h = if (!hOk) null else runCatching {
                client.readRecords(ReadRecordsRequest(HeightRecord::class, TimeRangeFilter.between(now.minus(3650, ChronoUnit.DAYS), now), ascendingOrder = false, pageSize = 1))
                    .records.firstOrNull()?.let { r ->
                        BmiInputs.Reading(r.height.inMeters * 100.0, r.time.toEpochMilli(), BmiInputs.Source.HEALTH_CONNECT, origin(r.metadata.dataOrigin.packageName))
                    }
            }.getOrNull()
            val w = if (!wOk) null else runCatching {
                client.readRecords(ReadRecordsRequest(WeightRecord::class, TimeRangeFilter.between(now.minus(730, ChronoUnit.DAYS), now), ascendingOrder = false, pageSize = 1))
                    .records.firstOrNull()?.let { r ->
                        BmiInputs.Reading(r.weight.inKilograms, r.time.toEpochMilli(), BmiInputs.Source.HEALTH_CONNECT, origin(r.metadata.dataOrigin.packageName))
                    }
            }.getOrNull()
            Latest(w ?: state.value.weight.takeIf { wOk }, h ?: state.value.height.takeIf { hOk }, hOk, wOk)
        }.getOrElse { state.value }
        state.value = out
        out
    }

    /** Pulse's own Health Connect writes show as "Pulse"; other apps by their friendly name. */
    private fun origin(pkg: String): String? = runCatching { com.deb.pulse.diag.Sources.friendly(pkg) }.getOrNull()?.takeIf { !it.contains('.') }

    /** Tests / renders. */
    fun resetForTest(l: Latest = Latest()) { state.value = l }
}

/**
 * Reads external [BloodPressureRecord] entries from Health Connect (last 90 days) so readings from smart cuffs or
 * partner apps appear in Pulse's BP history and trends alongside manual entries.
 */
object BpHc {
    private val state = MutableStateFlow<List<LogRecord>>(emptyList())
    val records: StateFlow<List<LogRecord>> get() = state.asStateFlow()

    suspend fun refresh(ctx: Context): List<LogRecord> = withContext(Dispatchers.IO) {
        val out = runCatching {
            if (HealthConnectRepository.availability(ctx) != HcAvailability.AVAILABLE) return@runCatching emptyList()
            val client = HealthConnectClient.getOrCreate(ctx, HealthConnectRepository.PROVIDER)
            val granted = client.permissionController.getGrantedPermissions()
            if (HealthPermission.getReadPermission(BloodPressureRecord::class) !in granted) return@runCatching emptyList()
            val now = Instant.now()
            val resp = client.readRecords(
                ReadRecordsRequest(
                    BloodPressureRecord::class,
                    TimeRangeFilter.between(now.minus(90, ChronoUnit.DAYS), now),
                    ascendingOrder = false,
                    pageSize = 200,
                )
            )
            resp.records.mapNotNull { r ->
                val pkg = r.metadata.dataOrigin.packageName
                if (pkg == ctx.packageName) return@mapNotNull null
                val sys = r.systolic.inMillimetersOfMercury.roundToInt()
                val dia = r.diastolic.inMillimetersOfMercury.roundToInt()
                val ts = r.time.toEpochMilli()
                LogRecord(
                    id = "hc_bp_${r.metadata.id}",
                    metricKey = MetricKey.BP,
                    ts = ts,
                    zoneOffsetSec = r.zoneOffset?.totalSeconds,
                    value = sys.toDouble(),
                    unit = Units.MMHG,
                    payload = Bp(
                        sys = sys,
                        dia = dia,
                        arm = when (r.measurementLocation) {
                            BloodPressureRecord.MEASUREMENT_LOCATION_LEFT_WRIST -> BpLocation.LEFT_WRIST
                            BloodPressureRecord.MEASUREMENT_LOCATION_RIGHT_WRIST -> BpLocation.RIGHT_WRIST
                            BloodPressureRecord.MEASUREMENT_LOCATION_LEFT_UPPER_ARM -> BpLocation.LEFT_UPPER_ARM
                            BloodPressureRecord.MEASUREMENT_LOCATION_RIGHT_UPPER_ARM -> BpLocation.RIGHT_UPPER_ARM
                            else -> BpLocation.UNKNOWN
                        },
                        position = when (r.bodyPosition) {
                            BloodPressureRecord.BODY_POSITION_STANDING_UP -> BodyPosition.STANDING_UP
                            BloodPressureRecord.BODY_POSITION_SITTING_DOWN -> BodyPosition.SITTING_DOWN
                            BloodPressureRecord.BODY_POSITION_LYING_DOWN -> BodyPosition.LYING_DOWN
                            BloodPressureRecord.BODY_POSITION_RECLINING -> BodyPosition.RECLINING
                            else -> BodyPosition.UNKNOWN
                        },
                    ),
                    sourceType = SourceType.IMPORTED_HC,
                    sourceRef = r.metadata.id,
                    sourceName = runCatching { com.deb.pulse.diag.Sources.friendly(pkg) }.getOrNull()?.takeIf { !it.contains('.') },
                    createdAt = ts,
                    updatedAt = ts,
                )
            }
        }.getOrElse { state.value }
        state.value = out
        out
    }

    fun resetForTest(list: List<LogRecord> = emptyList()) { state.value = list }
}
