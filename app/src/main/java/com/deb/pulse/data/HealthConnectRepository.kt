package com.deb.pulse.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.deb.pulse.BuildConfig
import com.deb.pulse.diag.CallResult
import com.deb.pulse.diag.DataType
import com.deb.pulse.diag.ErrorClassifier
import com.deb.pulse.diag.ReadState
import com.deb.pulse.diag.ReadTask
import com.deb.pulse.diag.SetupInfo
import com.deb.pulse.diag.Sources
import com.deb.pulse.score.HrDaily
import com.deb.pulse.score.HrSample
import com.deb.pulse.score.PhaseData
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.Stage
import com.deb.pulse.score.StageSpan
import com.deb.pulse.score.Timed
import com.deb.pulse.score.DayBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import kotlin.reflect.KClass

enum class HcAvailability { AVAILABLE, NOT_INSTALLED, UPDATE_REQUIRED }

/** Which sources actually returned data on the last read (shown on the "real vs estimated" panel). */
data class DataCoverage(
    val heartRate: Boolean = false,
    val restingHr: Boolean = false,
    val hrv: Boolean = false,
    val sleep: Boolean = false,
    val sleepStages: Boolean = false,
    val steps: Boolean = false,
    val spo2: Boolean = false,
    val respRate: Boolean = false,
    val activeKcal: Boolean = false,
    val exercise: Boolean = false,
    val sourceApps: Set<String> = emptySet(),
    val totalKcal: Boolean = false,
)

/**
 * Health Connect access. v0.3: one call at a time (the caller walks a priority plan), each call on its own
 * abandonable coroutine with an [CALL_TIMEOUT_MS] timeout and one retry, never a blocking wait on a stuck binder.
 */
class HealthConnectRepository(private val context: Context) : com.deb.pulse.data.sync.HcSource {

    companion object {
        /** Health Connect APK (Android 13 and lower). On Android 14+ Health Connect is part of the OS. */
        const val PROVIDER = "com.google.android.apps.healthdata"
        /** Health Connect UI module on Android 14+ (one of these exists). */
        val HC_CONTROLLERS = listOf("com.google.android.healthconnect.controller", "com.android.healthconnect.controller")
        const val GOOGLE_HEALTH_APP = Sources.GOOGLE_HEALTH
        const val TAG = "PulseRefresh"

        const val CALL_TIMEOUT_MS = 8_000L
        const val RETRIES = 1

        val READ_PERMISSIONS: Set<String> = setOf(
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(RestingHeartRateRecord::class),
            HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class),
            HealthPermission.getReadPermission(SleepSessionRecord::class),
            HealthPermission.getReadPermission(StepsRecord::class),
            HealthPermission.getReadPermission(ExerciseSessionRecord::class),
            HealthPermission.getReadPermission(OxygenSaturationRecord::class),
            HealthPermission.getReadPermission(RespiratoryRateRecord::class),
            HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
            HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class),
        )
        /** v0.8.2: optional extras (stored, not required by any score). */
        val OPTIONAL_PERMISSIONS: Set<String> = setOf(HealthPermission.getReadPermission(androidx.health.connect.client.records.WeightRecord::class)) +
            com.deb.pulse.sources.BodyCompReader.READ_PERMISSIONS

        /** Core permissions without which no score can be computed. */
        val CORE_PERMISSIONS: Set<String> = setOf(
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(SleepSessionRecord::class),
        )
        const val PERM_HISTORY = SetupInfo.PERM_HISTORY
        const val PERM_BACKGROUND = SetupInfo.PERM_BACKGROUND

        /** Android 14+ has Health Connect built in; 13 and lower need the Health Connect app. */
        val builtIn: Boolean get() = Build.VERSION.SDK_INT >= 34

        fun sdkStatus(context: Context): Int = HealthConnectClient.getSdkStatus(context, PROVIDER)

        fun availability(context: Context): HcAvailability = when (sdkStatus(context)) {
            HealthConnectClient.SDK_AVAILABLE -> HcAvailability.AVAILABLE
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HcAvailability.UPDATE_REQUIRED
            else -> HcAvailability.NOT_INSTALLED
        }

        fun sdkStatusName(s: Int): String = when (s) {
            HealthConnectClient.SDK_AVAILABLE -> "AVAILABLE"
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> "UPDATE_REQUIRED"
            HealthConnectClient.SDK_UNAVAILABLE -> "UNAVAILABLE"
            else -> "STATUS_$s"
        }

        fun playStoreIntent(pkg: String = PROVIDER): Intent = Intent(Intent.ACTION_VIEW).apply {
            setPackage("com.android.vending")
            data = Uri.parse(if (pkg == PROVIDER) "market://details?id=$PROVIDER&url=healthconnect%3A%2F%2Fonboarding" else "market://details?id=$pkg")
            putExtra("overlay", true)
            putExtra("callerId", "com.deb.pulse")
        }

        private fun webStoreIntent(pkg: String) = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pkg"))

        /** Health Connect's own settings (built into Settings on Android 14+, the Health Connect app on 13-). */
        fun healthConnectSettingsIntent(): Intent = Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)

        /** Health Connect → App permissions → [pkg]. Android 14+ only; callers fall back to the settings home. */
        fun managePermissionsIntent(pkg: String): Intent =
            Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS").putExtra(Intent.EXTRA_PACKAGE_NAME, pkg)

        fun appDetailsIntent(pkg: String) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))

        /** MIUI / HyperOS Security app → Autostart list. Falls back to app info when absent. */
        fun miuiAutostartIntent(): Intent = Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        )

        val isXiaomi: Boolean get() = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")

        /** Tries each intent in turn; returns true when one opened. */
        fun startFirst(ctx: Context, vararg intents: Intent?): Boolean {
            for (i in intents) {
                if (i == null) continue
                val ok = runCatching { ctx.startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
                if (ok) return true
            }
            return false
        }

        fun openHealthConnect(ctx: Context) = startFirst(ctx, healthConnectSettingsIntent(),
            if (!builtIn) ctx.packageManager.getLaunchIntentForPackage(PROVIDER) else null, Intent(Settings.ACTION_SETTINGS))

        /** Health Connect → App permissions → Google Health (or the closest screen that exists). */
        fun openGoogleHealthPermissions(ctx: Context) = startFirst(ctx,
            if (builtIn) managePermissionsIntent(GOOGLE_HEALTH_APP) else null, healthConnectSettingsIntent())

        fun openPulsePermissions(ctx: Context) = startFirst(ctx,
            if (builtIn) managePermissionsIntent(ctx.packageName) else null, healthConnectSettingsIntent())

        fun openGoogleHealth(ctx: Context) = startFirst(ctx,
            ctx.packageManager.getLaunchIntentForPackage(GOOGLE_HEALTH_APP), playStoreIntent(GOOGLE_HEALTH_APP), webStoreIntent(GOOGLE_HEALTH_APP))

        fun openBatterySettings(ctx: Context, pkg: String) = startFirst(ctx,
            if (isXiaomi) miuiAutostartIntent() else null, appDetailsIntent(pkg))

        fun packageVersion(ctx: Context, pkg: String): String? = runCatching {
            val pi = if (Build.VERSION.SDK_INT >= 33) ctx.packageManager.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
            else @Suppress("DEPRECATION") ctx.packageManager.getPackageInfo(pkg, 0)
            val code = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
            "${pi.versionName} ($code)"
        }.getOrNull()

        private fun sysProp(name: String): String? = runCatching {
            val c = Class.forName("android.os.SystemProperties")
            (c.getMethod("get", String::class.java).invoke(null, name) as String).takeIf { it.isNotBlank() }
        }.getOrNull()

        fun osBuild(): String? = sysProp("ro.mi.os.version.name")?.let { "HyperOS $it" }
            ?: sysProp("ro.miui.ui.version.name")?.let { "MIUI $it" }
            ?: Build.DISPLAY

        fun animatorScale(ctx: Context): Float? =
            runCatching { Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrNull()
    }

    private val client: HealthConnectClient by lazy { HealthConnectClient.getOrCreate(context, PROVIDER) }

    /** Calls run here so a stuck binder never blocks the caller: we stop waiting and abandon the coroutine. */
    private val callScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ------------------------------------------------------------------ call wrapper

    private sealed class Attempt<out T> {
        data class Ok<T>(val value: T) : Attempt<T>()
        data class Fail(val state: ReadState, val message: String) : Attempt<Nothing>()
        data object TimedOut : Attempt<Nothing>()
    }

    private data class Outcome<T>(val value: T?, val state: ReadState, val message: String?, val attempts: Int, val ms: Long)

    private suspend fun <T> once(timeoutMs: Long, block: suspend () -> T): Attempt<T> {
        val d = callScope.async { block() }
        val r = withTimeoutOrNull(timeoutMs) {
            try {
                Attempt.Ok(d.await())
            } catch (e: CancellationException) {
                if (!currentCoroutineContext().isActive) throw e
                Attempt.Fail(ReadState.ERROR, "cancelled by Health Connect")
            } catch (e: Throwable) {
                Attempt.Fail(classify(e), ErrorClassifier.message(e))
            }
        }
        if (r == null) d.cancel()
        return r ?: Attempt.TimedOut
    }

    /** One logical call: timeout, then one retry on timeout or a dead binder (Xiaomi battery managers kill them). */
    private suspend fun <T> call(name: String, timeoutMs: Long = CALL_TIMEOUT_MS, block: suspend () -> T): Outcome<T> {
        val t0 = SystemClock.elapsedRealtime()
        var attempts = 0
        var last: Attempt<T> = Attempt.TimedOut
        while (attempts <= RETRIES) {
            attempts++
            last = once(timeoutMs, block)
            val retry = when (val l = last) {
                is Attempt.Ok -> false
                is Attempt.TimedOut -> true
                is Attempt.Fail -> l.state == ReadState.ERROR && listOf("DeadObject", "RemoteException", "binder", "Binder").any { it in l.message }
            }
            if (!retry) break
            Log.w(TAG, "$name attempt $attempts failed ($last), retrying")
            if (attempts <= RETRIES) delay(300)
        }
        val ms = SystemClock.elapsedRealtime() - t0
        Log.d(TAG, "$name: $last in ${ms}ms ($attempts attempt(s))")
        return when (val l = last) {
            is Attempt.Ok -> Outcome(l.value, ReadState.OK, null, attempts, ms)
            is Attempt.Fail -> Outcome(null, l.state, l.message, attempts, ms)
            is Attempt.TimedOut -> Outcome(null, ReadState.TIMEOUT, "no answer within ${timeoutMs / 1000} s ($attempts tries)", attempts, ms)
        }
    }

    private fun classify(e: Throwable): ReadState {
        var platformRate = false; var platformSec = false
        var c: Throwable? = e
        while (c != null) {
            if (Build.VERSION.SDK_INT >= 34 && c is android.health.connect.HealthConnectException) {
                if (c.errorCode == android.health.connect.HealthConnectException.ERROR_RATE_LIMIT_EXCEEDED) platformRate = true
                if (c.errorCode == android.health.connect.HealthConnectException.ERROR_SECURITY) platformSec = true
            }
            c = c.cause
        }
        return ErrorClassifier.classify(e, platformRate, platformSec)
    }

    // ------------------------------------------------------------------ setup check

    /** Permissions to request: data types plus history/background when the platform supports them. */
    suspend fun requestablePermissions(): Set<String> {
        val extra = mutableSetOf<String>()
        call("features", 4_000) {
            if (client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY) ==
                HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) extra += PERM_HISTORY
            if (client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
                HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) extra += PERM_BACKGROUND
        }
        return READ_PERMISSIONS + OPTIONAL_PERMISSIONS + extra
    }

    /** Granted permissions, or null with a reason when the check failed or timed out. */
    suspend fun grantedPermissionsOrNull(): Pair<Set<String>?, String?> {
        val o = call("grantedPermissions") { client.permissionController.getGrantedPermissions() }
        return o.value to (if (o.value == null) "${o.state.short}: ${o.message}" else null)
    }

    suspend fun setupInfo(): SetupInfo {
        val status = runCatching { sdkStatus(context) }.getOrDefault(-1)
        val hcVersion = if (builtIn) HC_CONTROLLERS.firstNotNullOfOrNull { packageVersion(context, it) }?.let { v ->
            val ext = runCatching { android.os.ext.SdkExtensions.getExtensionVersion(34) }.getOrNull()
            if (ext != null) "$v · U-ext $ext" else v
        } else packageVersion(context, PROVIDER)
        var history = "?"; var background = "?"
        var requested = READ_PERMISSIONS.toList()
        var granted: Set<String>? = null; var grantErr: String? = null
        if (status == HealthConnectClient.SDK_AVAILABLE) {
            call("features", 4_000) {
                fun n(s: Int) = when (s) {
                    HealthConnectFeatures.FEATURE_STATUS_AVAILABLE -> "available"
                    HealthConnectFeatures.FEATURE_STATUS_UNAVAILABLE -> "unavailable"
                    else -> "status $s"
                }
                history = n(client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY))
                background = n(client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND))
            }.let { if (it.value == null) { history = "check ${it.state.short.lowercase()}"; background = history } }
            requested = (READ_PERMISSIONS + (if (history == "available") setOf(PERM_HISTORY) else emptySet()) +
                (if (background == "available") setOf(PERM_BACKGROUND) else emptySet())).toList()
            val (g, err) = grantedPermissionsOrNull()
            granted = g; grantErr = err
        } else grantErr = "Health Connect ${sdkStatusName(status)}"
        return SetupInfo(
            appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            device = "${Build.MANUFACTURER} ${Build.MODEL}",
            sdkInt = Build.VERSION.SDK_INT,
            osBuild = osBuild(),
            hcStatus = sdkStatusName(status),
            hcProvider = if (builtIn) "built into Android" else "Health Connect app ($PROVIDER)",
            hcVersion = hcVersion,
            googleHealthVersion = packageVersion(context, Sources.GOOGLE_HEALTH),
            googleFitVersion = packageVersion(context, Sources.GOOGLE_FIT),
            requested = requested.sorted(),
            granted = granted?.toList()?.sorted(),
            grantError = grantErr,
            historyFeature = history,
            backgroundFeature = background,
            animatorScale = animatorScale(context),
            checkedAt = Instant.now(),
        )
    }

    // ------------------------------------------------------------------ reads

    private data class Paged<T>(val records: List<T>?, val state: ReadState, val message: String?, val attempts: Int, val ms: Long)

    /** Reads every page; each page is its own timed call. Any failed page fails the whole read (no half data). */
    private suspend fun <T : Record> readPaged(type: KClass<T>, start: Instant, end: Instant, name: String): Paged<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        var attempts = 0; var ms = 0L; var page = 0
        do {
            val t = token
            val o = call("$name p$page") {
                client.readRecords(ReadRecordsRequest(recordType = type, timeRangeFilter = TimeRangeFilter.between(start, end), pageSize = 5000, pageToken = t))
            }
            attempts += o.attempts; ms += o.ms; page++
            val resp = o.value ?: return Paged(null, o.state, (if (page > 1) "page $page: " else "") + o.message, attempts, ms)
            out += resp.records
            token = resp.pageToken
        } while (!token.isNullOrEmpty() && page < 40)
        return Paged(out, ReadState.OK, null, attempts, ms)
    }

    private fun granted(type: KClass<out Record>, granted: Set<String>?) = granted == null || HealthPermission.getReadPermission(type) in granted

    private fun noPermission(type: KClass<out Record>) =
        CallResult(ReadState.NO_PERMISSION, attempts = 0, message = "${SetupInfo.shortPerm(HealthPermission.getReadPermission(type))} not granted")

    private fun mapStage(t: Int): Stage = when (t) {
        SleepSessionRecord.STAGE_TYPE_DEEP -> Stage.DEEP
        SleepSessionRecord.STAGE_TYPE_REM -> Stage.REM
        SleepSessionRecord.STAGE_TYPE_LIGHT -> Stage.LIGHT
        SleepSessionRecord.STAGE_TYPE_SLEEPING -> Stage.ASLEEP_UNSPECIFIED
        SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> Stage.OUT_OF_BED
        else -> Stage.AWAKE
    }

    /** Runs one planned call and stores its converted result in [p]. Never throws (except cancellation). */
    suspend fun run(task: ReadTask, zone: ZoneId, p: PhaseData, granted: Set<String>?): CallResult {
        val now = Instant.now()
        // Wake-day range → instants: sleep for day d can start the previous evening.
        val start = task.first.minusDays(1).atTime(12, 0).atZone(zone).toInstant()
        val end = minOf(now, task.last.plusDays(1).atStartOfDay(zone).toInstant())
        val name = "${task.type.name} ${task.first}..${task.last}"
        return when (task.type) {
            DataType.SLEEP -> {
                if (!granted(SleepSessionRecord::class, granted)) { p.sleeps = emptyList(); return noPermission(SleepSessionRecord::class) }
                val r = readPaged(SleepSessionRecord::class, start, end, name)
                r.records?.let { recs ->
                    // v1.1: one origin per night (sleep wearable first), never two overlapping nights from two apps.
                    val nights = recs.map { s -> s.metadata.dataOrigin.packageName to SleepNight(s.startTime, s.endTime, s.stages.map { StageSpan(it.startTime, it.endTime, mapStage(it.stage)) }) }
                    val (kept, chosen) = com.deb.pulse.sources.SourceResolver.perDay(com.deb.pulse.sources.SourceMetric.SLEEP, nights,
                        { DayBuilder.wakeDate(it.second, zone) }, { it.first }, { l -> l.sumOf { n -> n.second.asleepMin * (if (n.second.hasStages) 1.15 else 1.0) } },
                        { it.second.end }, sourceOverride(com.deb.pulse.sources.SourceMetric.SLEEP))
                    p.sleeps = kept.map { it.second }
                    observe(com.deb.pulse.sources.SourceMetric.SLEEP, recs.map { it.metadata.dataOrigin.packageName to it.endTime }, chosen)
                }
                result(r, { it.endTime }, { it.metadata.dataOrigin.packageName }).let { res ->
                    if (r.records == null && r.state == ReadState.TIMEOUT) res.copy(message = res.message + probe(SleepSessionRecord.SLEEP_DURATION_TOTAL, start, end) {
                        "aggregate check: ${it.toMinutes() / 60}h${"%02d".format(it.toMinutes() % 60)} of sleep exists"
                    }) else res
                }
            }
            DataType.RESTING_HR -> {
                if (!granted(RestingHeartRateRecord::class, granted)) { p.rhr = emptyList(); return noPermission(RestingHeartRateRecord::class) }
                val r = readPaged(RestingHeartRateRecord::class, start, end, name)
                r.records?.let { recs -> p.rhr = resolveTimed(com.deb.pulse.sources.SourceMetric.RESTING_HR, recs.map { it.metadata.dataOrigin.packageName to Timed(it.time, it.beatsPerMinute.toDouble()) }, zone) }
                result(r, { it.time }, { it.metadata.dataOrigin.packageName }).let { res ->
                    if (r.records == null && r.state == ReadState.TIMEOUT) res.copy(message = res.message + probe(RestingHeartRateRecord.BPM_AVG, start, end) { "aggregate check: avg $it bpm exists" }) else res
                }
            }
            DataType.HEART_RATE -> {
                val d = task.first
                if (!granted(HeartRateRecord::class, granted)) { p.hrRaw[d] = emptyList(); return noPermission(HeartRateRecord::class) }
                val ds = d.atStartOfDay(zone).toInstant(); val de = minOf(now, d.plusDays(1).atStartOfDay(zone).toInstant())
                if (!de.isAfter(ds)) { p.hrRaw[d] = emptyList(); return CallResult(ReadState.EMPTY, attempts = 0) }
                val r = readPaged(HeartRateRecord::class, ds, de, name)
                val samples = r.records?.let { recs -> resolveHr(recs.flatMap { rec -> rec.samples.map { rec.metadata.dataOrigin.packageName to HrSample(it.time, it.beatsPerMinute.toDouble()) } }, d) }
                if (samples != null) p.hrRaw[d] = samples
                CallResult(
                    if (samples == null) r.state else if (samples.isEmpty()) ReadState.EMPTY else ReadState.OK,
                    records = samples?.size ?: 0, newest = samples?.lastOrNull()?.time,
                    origins = r.records.orEmpty().map { it.metadata.dataOrigin.packageName }.toSet(),
                    ms = r.ms, attempts = r.attempts, message = r.message,
                ).let { res ->
                    if (samples == null && r.state == ReadState.TIMEOUT) res.copy(message = res.message + probe(HeartRateRecord.BPM_AVG, ds, de) { "aggregate check: avg $it bpm exists for $d" }) else res
                }
            }
            DataType.HEART_RATE_DAILY -> {
                if (!granted(HeartRateRecord::class, granted)) {
                    dates(task).forEach { p.hrDailyDays += it }; return noPermission(HeartRateRecord::class)
                }
                val o = call(name) {
                    client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(
                        metrics = setOf(HeartRateRecord.BPM_AVG, HeartRateRecord.BPM_MIN, HeartRateRecord.BPM_MAX, HeartRateRecord.MEASUREMENTS_COUNT),
                        timeRangeFilter = TimeRangeFilter.between(task.first.atStartOfDay(), task.last.plusDays(1).atStartOfDay()),
                        timeRangeSlicer = Period.ofDays(1),
                    ))
                }
                val groups = o.value ?: return CallResult(o.state, ms = o.ms, attempts = o.attempts, message = o.message)
                var count = 0L; var newest: Instant? = null; val origins = mutableSetOf<String>()
                for (g in groups) {
                    val avg = g.result[HeartRateRecord.BPM_AVG] ?: continue
                    val day = g.startTime.toLocalDate()
                    p.hrDaily[day] = HrDaily(avg.toDouble(), (g.result[HeartRateRecord.BPM_MIN] ?: avg).toDouble(), (g.result[HeartRateRecord.BPM_MAX] ?: avg).toDouble())
                    count += g.result[HeartRateRecord.MEASUREMENTS_COUNT] ?: 0
                    newest = minOf(now, g.endTime.atZone(zone).toInstant())
                    origins += g.result.dataOrigins.map { it.packageName }
                }
                dates(task).forEach { p.hrDailyDays += it }
                CallResult(if (count > 0) ReadState.OK else ReadState.EMPTY, count.toInt(), newest, origins, o.ms, o.attempts)
            }
            DataType.STEPS -> {
                val metrics = buildSet {
                    if (granted(StepsRecord::class, granted)) add(StepsRecord.COUNT_TOTAL)
                    if (granted(ActiveCaloriesBurnedRecord::class, granted)) add(ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL)
                    if (granted(TotalCaloriesBurnedRecord::class, granted)) add(TotalCaloriesBurnedRecord.ENERGY_TOTAL)
                }
                if (metrics.isEmpty()) { dates(task).forEach { p.aggDays += it }; return noPermission(StepsRecord::class) }
                val o = call(name) {
                    client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(
                        metrics = metrics,
                        timeRangeFilter = TimeRangeFilter.between(task.first.atStartOfDay(), task.last.plusDays(1).atStartOfDay()),
                        timeRangeSlicer = Period.ofDays(1),
                    ))
                }
                val groups = o.value ?: return CallResult(o.state, ms = o.ms, attempts = o.attempts, message = o.message)
                var days = 0; var newest: Instant? = null; val origins = mutableSetOf<String>()
                for (g in groups) {
                    val d = g.startTime.toLocalDate()
                    g.result[StepsRecord.COUNT_TOTAL]?.let { p.steps[d] = it; if (it > 0) { days++; newest = minOf(now, g.endTime.atZone(zone).toInstant()) } }
                    g.result[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.let { p.activeKcal[d] = it.inKilocalories }
                    g.result[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.let { p.totalKcal[d] = it.inKilocalories }
                    origins += g.result.dataOrigins.map { it.packageName }
                }
                // v1.1: several apps wrote steps / calories → one origin per day (never summed), chosen by the resolver.
                if (origins.size > 1) resolveDailyTotals(task, metrics, origins, groups.map { it.startTime.toLocalDate() }.toSet(), p, zone)
                dates(task).forEach { p.aggDays += it }
                CallResult(if (days > 0) ReadState.OK else ReadState.EMPTY, days, newest, origins, o.ms, o.attempts,
                    message = if (StepsRecord.COUNT_TOTAL !in metrics) "steps permission not granted" else null)
            }
            DataType.HRV -> timedList(HeartRateVariabilityRmssdRecord::class, start, end, name, granted, { p.hrv = it }, { it.time }, zone, com.deb.pulse.sources.SourceMetric.HRV) { it.heartRateVariabilityMillis }
            DataType.RESPIRATORY -> timedList(RespiratoryRateRecord::class, start, end, name, granted, { p.resp = it }, { it.time }, zone, com.deb.pulse.sources.SourceMetric.RESPIRATORY) { it.rate }
            DataType.SPO2 -> timedList(OxygenSaturationRecord::class, start, end, name, granted, { p.spo2 = it }, { it.time }, zone, com.deb.pulse.sources.SourceMetric.SPO2) { it.percentage.value }
            DataType.EXERCISE -> {
                if (!granted(ExerciseSessionRecord::class, granted)) { p.exercise = emptyList(); return noPermission(ExerciseSessionRecord::class) }
                val r = readPaged(ExerciseSessionRecord::class, start, end, name)
                r.records?.let { all ->
                    // v1.1: the same session recorded by two apps (watch + Strava, Garmin + Pulse) is kept once.
                    val recs = com.deb.pulse.sources.SourceResolver.dedupeSessions(com.deb.pulse.sources.SourceMetric.EXERCISE,
                        all.map { com.deb.pulse.sources.Span(it.metadata.dataOrigin.packageName, it.startTime, it.endTime, it) },
                        sourceOverride(com.deb.pulse.sources.SourceMetric.EXERCISE)).map { it.value }
                    observe(com.deb.pulse.sources.SourceMetric.EXERCISE, all.map { it.metadata.dataOrigin.packageName to it.endTime }, emptyMap())
                    p.exerciseRaw = recs.map { com.deb.pulse.score.ExerciseRaw(it.startTime, it.endTime, com.deb.pulse.train.Activities.sessionTitle(it.title, it.exerciseType), it.exerciseType, it.metadata.dataOrigin.packageName) }
                    p.exercise = recs.map { it.startTime to it.endTime }
                    p.activities = recs.map { com.deb.pulse.gh.ActivityInfo(com.deb.pulse.train.Activities.sessionTitle(it.title, it.exerciseType), it.startTime, it.endTime, source = com.deb.pulse.diag.Sources.friendly(it.metadata.dataOrigin.packageName)) }
                }
                result(r, { it.endTime }, { it.metadata.dataOrigin.packageName })
            }
        }
    }

    // ------------------------------------------------------------------ v0.8.2 sync source

    override suspend fun read(task: ReadTask, zone: ZoneId, p: PhaseData, granted: Set<String>?): CallResult = run(task, zone, p, granted)

    private fun classes(g: com.deb.pulse.data.sync.TokenGroup): Set<KClass<out Record>> = when (g) {
        com.deb.pulse.data.sync.TokenGroup.SLEEP -> setOf(SleepSessionRecord::class)
        com.deb.pulse.data.sync.TokenGroup.RESTING_HR -> setOf(RestingHeartRateRecord::class)
        com.deb.pulse.data.sync.TokenGroup.HEART_RATE -> setOf(HeartRateRecord::class)
        com.deb.pulse.data.sync.TokenGroup.STEPS -> setOf(StepsRecord::class, ActiveCaloriesBurnedRecord::class, TotalCaloriesBurnedRecord::class)
        com.deb.pulse.data.sync.TokenGroup.HRV -> setOf(HeartRateVariabilityRmssdRecord::class)
        com.deb.pulse.data.sync.TokenGroup.RESPIRATORY -> setOf(RespiratoryRateRecord::class)
        com.deb.pulse.data.sync.TokenGroup.SPO2 -> setOf(OxygenSaturationRecord::class)
        com.deb.pulse.data.sync.TokenGroup.EXERCISE -> setOf(ExerciseSessionRecord::class)
    }

    override suspend fun changesToken(g: com.deb.pulse.data.sync.TokenGroup): String? =
        call("changes token ${g.name}", 6_000) { client.getChangesToken(androidx.health.connect.client.request.ChangesTokenRequest(classes(g))) }.value

    /** Drains [token] (max 40 pages): the days whose records were inserted / updated, deletions, the next token. */
    override suspend fun changes(g: com.deb.pulse.data.sync.TokenGroup, token: String, zone: ZoneId): com.deb.pulse.data.sync.ChangeBatch {
        val days = mutableSetOf<LocalDate>(); var deletions = 0; var t = token; var page = 0
        fun Instant.day() = atZone(zone).toLocalDate()
        fun span(a: Instant, b: Instant) { var d = a.day(); val e = b.day(); var n = 0; while (!d.isAfter(e) && n < 3) { days += d; d = d.plusDays(1); n++ } }
        while (page < 40) {
            val cur = t
            val o = call("changes ${g.name} p$page", 6_000) { client.getChanges(cur) }
            val resp = o.value ?: return com.deb.pulse.data.sync.ChangeBatch(false, message = o.message, timedOut = o.state == ReadState.TIMEOUT)
            if (resp.changesTokenExpired) return com.deb.pulse.data.sync.ChangeBatch(false, expired = true, message = "changes token expired")
            for (c in resp.changes) when (c) {
                is androidx.health.connect.client.changes.UpsertionChange -> when (val r = c.record) {
                    is SleepSessionRecord -> days += DayBuilder.wakeDate(SleepNight(r.startTime, r.endTime), zone)
                    is HeartRateRecord -> span(r.startTime, r.endTime)
                    is StepsRecord -> span(r.startTime, r.endTime)
                    is ActiveCaloriesBurnedRecord -> span(r.startTime, r.endTime)
                    is TotalCaloriesBurnedRecord -> span(r.startTime, r.endTime)
                    is ExerciseSessionRecord -> span(r.startTime, r.endTime)
                    is RestingHeartRateRecord -> days += r.time.day()
                    is HeartRateVariabilityRmssdRecord -> days += r.time.day()
                    is RespiratoryRateRecord -> days += r.time.day()
                    is OxygenSaturationRecord -> days += r.time.day()
                    else -> {}
                }
                is androidx.health.connect.client.changes.DeletionChange -> deletions++
                else -> {}
            }
            t = resp.nextChangesToken
            page++
            if (!resp.hasMore) break
        }
        return com.deb.pulse.data.sync.ChangeBatch(true, days, deletions, t)
    }

    override suspend fun readWeight(from: LocalDate, to: LocalDate, zone: ZoneId): List<Timed>? {
        val r = readPaged(androidx.health.connect.client.records.WeightRecord::class, from.atStartOfDay(zone).toInstant(),
            minOf(Instant.now(), to.plusDays(1).atStartOfDay(zone).toInstant()), "WEIGHT $from..$to")
        return r.records?.let { recs -> resolveTimed(com.deb.pulse.sources.SourceMetric.WEIGHT, recs.map { it.metadata.dataOrigin.packageName to Timed(it.time, it.weight.inKilograms) }, zone) }
    }

    // ------------------------------------------------------------------ v1.1 multi-device sources

    private fun sourceOverride(m: com.deb.pulse.sources.SourceMetric): String? =
        runCatching { com.deb.pulse.sources.SourceStore.overrides(context)[m] }.getOrNull()

    /** Records which origins wrote [m] (newest time, count) and the origin chosen for the newest day. */
    private fun observe(m: com.deb.pulse.sources.SourceMetric, items: List<Pair<String, Instant>>, chosen: Map<LocalDate, String>) {
        if (items.isEmpty()) return
        runCatching {
            val seen = items.groupBy({ it.first }, { it.second }).mapValues { (_, t) -> com.deb.pulse.sources.Seen(t.max().toEpochMilli(), t.size.toLong()) }
            val active = chosen.maxByOrNull { it.key }?.value ?: seen.maxByOrNull { it.value.lastSeen }?.key
            com.deb.pulse.sources.SourceStore.record(context, m, seen, active)
        }
    }

    /** Point readings (RHR, HRV, SpO2, breathing, weight): one origin per civil day. */
    private fun resolveTimed(m: com.deb.pulse.sources.SourceMetric, items: List<Pair<String, Timed>>, zone: ZoneId): List<Timed> {
        val (kept, chosen) = com.deb.pulse.sources.SourceResolver.perDay(m, items, { it.second.time.atZone(zone).toLocalDate() }, { it.first },
            { com.deb.pulse.sources.SourceResolver.pointCompleteness(it.size) }, { it.second.time }, sourceOverride(m))
        observe(m, items.map { it.first to it.second.time }, chosen)
        return kept.map { it.second }.sortedBy { it.time }
    }

    /** One day of heart rate: the base origin (watch / band…) with paired chest-strap windows laid over it. */
    private fun resolveHr(items: List<Pair<String, HrSample>>, d: LocalDate): List<HrSample> {
        val m = com.deb.pulse.sources.SourceMetric.HEART_RATE
        if (items.isEmpty()) return emptyList()
        val byOrigin = items.groupBy { it.first }
        val ov = sourceOverride(m)
        val strapOrigins = byOrigin.keys.filter { com.deb.pulse.sources.SourceCatalog.isChestStrap(it) && it != ov }.toSet()
        val baseCands = byOrigin.filterKeys { it !in strapOrigins }.ifEmpty { byOrigin }
        val base = com.deb.pulse.sources.SourceResolver.pick(m, baseCands.map { (o, l) ->
            com.deb.pulse.sources.OriginDay(o, l.map { it.second.time.epochSecond / 60 }.distinct().size.toDouble(), l.maxOf { it.second.time }) }, ov)
        val baseSamples = byOrigin[base].orEmpty().map { it.second }
        val strap = byOrigin.filterKeys { it in strapOrigins && it != base }.values.flatten().map { it.second }
        observe(m, items.map { it.first to it.second.time }, base?.let { mapOf(d to it) } ?: emptyMap())
        return com.deb.pulse.sources.SourceResolver.overlayHr(baseSamples, strap, { it.time }).sortedBy { it.time }
    }

    /**
     * Steps and calories when several apps wrote them: one aggregate per origin, then per day the resolver's origin's
     * totals replace the combined ones (so a phone and a watch are never added up).
     */
    private suspend fun resolveDailyTotals(task: ReadTask, metrics: Set<androidx.health.connect.client.aggregate.AggregateMetric<*>>, origins: Set<String>,
                                           days: Set<LocalDate>, p: PhaseData, zone: ZoneId) {
        val per = mutableMapOf<String, List<androidx.health.connect.client.aggregate.AggregationResultGroupedByPeriod>>()
        for (o in origins.take(6)) {
            val r = call("${task.type.name} ${task.first}..${task.last} from $o") {
                client.aggregateGroupByPeriod(AggregateGroupByPeriodRequest(
                    metrics = metrics,
                    timeRangeFilter = TimeRangeFilter.between(task.first.atStartOfDay(), task.last.plusDays(1).atStartOfDay()),
                    timeRangeSlicer = Period.ofDays(1),
                    dataOriginFilter = setOf(androidx.health.connect.client.records.metadata.DataOrigin(o)),
                ))
            }
            per[o] = r.value ?: return // a failed per-origin call keeps Health Connect's combined (deduplicated) totals
        }
        val stepsBy = mutableMapOf<LocalDate, MutableList<com.deb.pulse.sources.OriginDay>>()
        val kcalBy = mutableMapOf<LocalDate, MutableList<com.deb.pulse.sources.OriginDay>>()
        val values = mutableMapOf<Pair<String, LocalDate>, Triple<Long?, Double?, Double?>>()
        val stepSeen = mutableListOf<Pair<String, Instant>>(); val kcalSeen = mutableListOf<Pair<String, Instant>>()
        for ((o, groups) in per) for (g in groups) {
            val d = g.startTime.toLocalDate()
            val st = g.result[StepsRecord.COUNT_TOTAL]
            val ak = g.result[ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL]?.inKilocalories
            val tk = g.result[TotalCaloriesBurnedRecord.ENERGY_TOTAL]?.inKilocalories
            values[o to d] = Triple(st, ak, tk)
            val endI = g.endTime.atZone(zone).toInstant()
            if ((st ?: 0) > 0) { stepsBy.getOrPut(d) { mutableListOf() } += com.deb.pulse.sources.OriginDay(o, st!!.toDouble(), endI); stepSeen += o to endI }
            val k = (tk ?: 0.0).takeIf { it > 0 } ?: (ak ?: 0.0)
            if (k > 0) { kcalBy.getOrPut(d) { mutableListOf() } += com.deb.pulse.sources.OriginDay(o, k, endI); kcalSeen += o to endI }
        }
        val stepChosen = mutableMapOf<LocalDate, String>(); val kcalChosen = mutableMapOf<LocalDate, String>()
        for (d in days) {
            com.deb.pulse.sources.SourceResolver.pick(com.deb.pulse.sources.SourceMetric.STEPS, stepsBy[d].orEmpty(), sourceOverride(com.deb.pulse.sources.SourceMetric.STEPS))?.let { o ->
                values[o to d]?.first?.let { p.steps[d] = it; stepChosen[d] = o }
            }
            com.deb.pulse.sources.SourceResolver.pick(com.deb.pulse.sources.SourceMetric.CALORIES, kcalBy[d].orEmpty(), sourceOverride(com.deb.pulse.sources.SourceMetric.CALORIES))?.let { o ->
                val v = values[o to d]
                if (v != null) { v.second?.let { p.activeKcal[d] = it }; v.third?.let { p.totalKcal[d] = it }; kcalChosen[d] = o }
            }
        }
        val now = Instant.now()
        observe(com.deb.pulse.sources.SourceMetric.STEPS, stepSeen.map { it.first to minOf(now, it.second) }, stepChosen)
        observe(com.deb.pulse.sources.SourceMetric.CALORIES, kcalSeen.map { it.first to minOf(now, it.second) }, kcalChosen)
    }

    /** Body composition from smart scales (weight, body fat, lean mass, BMR, height), one origin per day each. */
    suspend fun readBodyComp(from: LocalDate, to: LocalDate, zone: ZoneId, granted: Set<String>?): com.deb.pulse.sources.BodyComp {
        val s = from.atStartOfDay(zone).toInstant(); val e = minOf(Instant.now(), to.plusDays(1).atStartOfDay(zone).toInstant())
        suspend fun <T : Record> list(type: KClass<T>, m: com.deb.pulse.sources.SourceMetric, time: (T) -> Instant, v: (T) -> Double): List<Timed>? {
            if (!granted(type, granted)) return null
            val r = readPaged(type, s, e, "${m.name} $from..$to")
            return r.records?.let { recs -> resolveTimed(m, recs.map { it.metadata.dataOrigin.packageName to Timed(time(it), v(it)) }, zone) }
        }
        return com.deb.pulse.sources.BodyComp(
            weightKg = list(androidx.health.connect.client.records.WeightRecord::class, com.deb.pulse.sources.SourceMetric.WEIGHT, { it.time }) { it.weight.inKilograms },
            bodyFatPct = list(androidx.health.connect.client.records.BodyFatRecord::class, com.deb.pulse.sources.SourceMetric.BODY_FAT, { it.time }) { it.percentage.value },
            leanKg = list(androidx.health.connect.client.records.LeanBodyMassRecord::class, com.deb.pulse.sources.SourceMetric.LEAN_MASS, { it.time }) { it.mass.inKilograms },
            bmrKcal = list(androidx.health.connect.client.records.BasalMetabolicRateRecord::class, com.deb.pulse.sources.SourceMetric.BMR, { it.time }) { it.basalMetabolicRate.inKilocaloriesPerDay },
            heightM = list(androidx.health.connect.client.records.HeightRecord::class, com.deb.pulse.sources.SourceMetric.HEIGHT, { it.time }) { it.height.inMeters },
        )
    }

    /**
     * Devices & sources "Check now": a light look at the last [days] days of every type (newest page of each), so the
     * screen lists sources before a full sync has seen them. Returns how many types answered.
     */
    suspend fun probeSources(days: Long = 30, granted: Set<String>?): Int {
        val e = Instant.now(); val s = e.minusSeconds(days * 86_400)
        var ok = 0
        suspend fun <T : Record> probe(type: KClass<T>, m: com.deb.pulse.sources.SourceMetric, time: (T) -> Instant) {
            if (!granted(type, granted)) return
            val o = call("probe ${m.name}", 6_000) {
                client.readRecords(ReadRecordsRequest(recordType = type, timeRangeFilter = TimeRangeFilter.between(s, e), pageSize = 1000, ascendingOrder = false))
            }
            val recs = o.value?.records ?: return
            ok++
            observe(m, recs.map { it.metadata.dataOrigin.packageName to time(it) }, emptyMap())
        }
        probe(SleepSessionRecord::class, com.deb.pulse.sources.SourceMetric.SLEEP) { it.endTime }
        probe(HeartRateRecord::class, com.deb.pulse.sources.SourceMetric.HEART_RATE) { it.endTime }
        probe(RestingHeartRateRecord::class, com.deb.pulse.sources.SourceMetric.RESTING_HR) { it.time }
        probe(HeartRateVariabilityRmssdRecord::class, com.deb.pulse.sources.SourceMetric.HRV) { it.time }
        probe(OxygenSaturationRecord::class, com.deb.pulse.sources.SourceMetric.SPO2) { it.time }
        probe(RespiratoryRateRecord::class, com.deb.pulse.sources.SourceMetric.RESPIRATORY) { it.time }
        probe(StepsRecord::class, com.deb.pulse.sources.SourceMetric.STEPS) { it.endTime }
        probe(TotalCaloriesBurnedRecord::class, com.deb.pulse.sources.SourceMetric.CALORIES) { it.endTime }
        probe(ActiveCaloriesBurnedRecord::class, com.deb.pulse.sources.SourceMetric.CALORIES) { it.endTime }
        probe(ExerciseSessionRecord::class, com.deb.pulse.sources.SourceMetric.EXERCISE) { it.endTime }
        probe(androidx.health.connect.client.records.WeightRecord::class, com.deb.pulse.sources.SourceMetric.WEIGHT) { it.time }
        probe(androidx.health.connect.client.records.BodyFatRecord::class, com.deb.pulse.sources.SourceMetric.BODY_FAT) { it.time }
        probe(androidx.health.connect.client.records.LeanBodyMassRecord::class, com.deb.pulse.sources.SourceMetric.LEAN_MASS) { it.time }
        probe(androidx.health.connect.client.records.BasalMetabolicRateRecord::class, com.deb.pulse.sources.SourceMetric.BMR) { it.time }
        probe(androidx.health.connect.client.records.HeightRecord::class, com.deb.pulse.sources.SourceMetric.HEIGHT) { it.time }
        runCatching { com.deb.pulse.sources.SourceStore.markProbed(context, System.currentTimeMillis()) }
        return ok
    }

    private fun dates(t: ReadTask): List<LocalDate> = generateSequence(t.first) { it.plusDays(1) }.takeWhile { !it.isAfter(t.last) }.toList()

    private suspend fun <T : Record> timedList(
        type: KClass<T>, start: Instant, end: Instant, name: String, granted: Set<String>?,
        store: (List<Timed>) -> Unit, time: (T) -> Instant, zone: ZoneId, metric: com.deb.pulse.sources.SourceMetric, value: (T) -> Double,
    ): CallResult {
        if (!granted(type, granted)) { store(emptyList()); return noPermission(type) }
        val r = readPaged(type, start, end, name)
        r.records?.let { recs -> store(resolveTimed(metric, recs.map { it.metadata.dataOrigin.packageName to Timed(time(it), value(it)) }, zone)) }
        return result(r, time) { it.metadata.dataOrigin.packageName }
    }

    private fun <T> result(r: Paged<T>, time: (T) -> Instant, origin: (T) -> String): CallResult {
        val recs = r.records ?: return CallResult(r.state, ms = r.ms, attempts = r.attempts, message = r.message)
        return CallResult(
            if (recs.isEmpty()) ReadState.EMPTY else ReadState.OK, recs.size, recs.maxOfOrNull(time),
            recs.map(origin).toSet(), r.ms, r.attempts,
        )
    }

    /**
     * After a raw read timed out: a single aggregate over the same window says whether data exists and from whom,
     * so the report can tell "Health Connect hangs on raw reads" from "there is no data".
     */
    private suspend fun <M : Any> probe(metric: androidx.health.connect.client.aggregate.AggregateMetric<M>, start: Instant, end: Instant, describe: (M) -> String): String {
        val o = call("aggregate probe", 6_000) { client.aggregate(AggregateRequest(setOf(metric), TimeRangeFilter.between(start, end))) }
        val res = o.value ?: return "; aggregate check also ${o.state.short.lowercase()}"
        val v = res[metric] ?: return "; aggregate check: no data"
        return "; ${describe(v)} from ${res.dataOrigins.joinToString { it.packageName }}"
    }
}
