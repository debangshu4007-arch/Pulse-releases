package com.deb.pulse.backup

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.deb.pulse.log.LogExport
import com.deb.pulse.log.LogRecord
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.util.concurrent.TimeUnit

/** Settings › Cloud backup state (SharedPreferences "pulse_backup"). */
data class BackupState(
    val enabled: Boolean = false,
    val account: String? = null,
    val lastAt: Long? = null,
    val lastBytes: Long? = null,
    val message: String? = null,
    val running: Boolean = false,
    /** The last silent attempt needs the consent screen again (opened from Settings). */
    val needsConsent: Boolean = false,
)

/** Pure merge for restoring logs: an incoming record applies when the phone lacks it or holds an older version. */
object BackupMerge {
    fun logsToApply(incoming: List<LogRecord>, localUpdatedAt: (String) -> Long?): List<LogRecord> =
        incoming.filter { r -> !r.sourceType.isImport && (localUpdatedAt(r.id)?.let { it < r.updatedAt } ?: true) }
            // Restored on a new phone: write them to Health Connect again (clientRecordId upserts, never duplicates).
            .map { it.copy(hcSyncedVersion = null) }

    /**
     * v1.0.1: the meal plan history after a restore: every plan period from both sides; where both have the same start
     * day the newer edit (updatedAt) wins, the phone's on a tie. Nothing on the phone is dropped.
     */
    fun mealPlan(local: com.deb.pulse.log.PlanHistory, incoming: com.deb.pulse.log.PlanHistory?): com.deb.pulse.log.PlanHistory {
        if (incoming == null || incoming.entries.isEmpty()) return local
        val byDay = LinkedHashMap<java.time.LocalDate, com.deb.pulse.log.MealPlan>()
        local.entries.forEach { (d, p) -> byDay[d] = p }
        incoming.entries.forEach { (d, p) -> val mine = byDay[d]; if (mine == null || p.updatedAt > mine.updatedAt) byDay[d] = p }
        return com.deb.pulse.log.PlanHistory(byDay.entries.map { it.key to it.value }.sortedBy { it.first }.takeLast(60))
    }
}

/**
 * v1.1 Google Drive backup into the hidden appDataFolder, using the Google account already chosen in Pulse (Google
 * Health or the profile sign-in) via Google Identity Services with the drive.appdata scope requested incrementally.
 * Two files in the existing formats: `pulse-backup.json` (Train backup, same as Export / Import) and `pulse-logs.json`
 * (log-core `pulse-logs`, plus the meal plan history since v1.0.1). Restore merges like Import: newer entries win, nothing is deleted.
 */
object DriveBackup {
    const val TRAIN_FILE = "pulse-backup.json"
    const val LOGS_FILE = "pulse-logs.json"
    const val WORK = "pulse-drive-backup"
    private const val PREFS = "pulse_backup"

    private val _state = MutableStateFlow(BackupState())
    val state: StateFlow<BackupState> = _state.asStateFlow()
    private val lock = Mutex()
    @Volatile private var loaded = false

    sealed class Auth {
        data class Token(val token: String) : Auth()
        data class NeedsConsent(val intent: PendingIntent) : Auth()
        data class Failed(val message: String) : Auth()
    }

    fun init(ctx: Context): DriveBackup {
        if (loaded) return this
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        _state.value = BackupState(p.getBoolean("enabled", false), p.getString("account", null), p.getLong("lastAt", 0).takeIf { it > 0 },
            p.getLong("lastBytes", -1).takeIf { it >= 0 }, p.getString("message", null), needsConsent = p.getBoolean("needsConsent", false))
        loaded = true
        return this
    }

    private fun save(ctx: Context, s: BackupState) {
        _state.value = s
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("enabled", s.enabled).putString("account", s.account)
            .putLong("lastAt", s.lastAt ?: 0).putLong("lastBytes", s.lastBytes ?: -1).putString("message", s.message)
            .putBoolean("needsConsent", s.needsConsent).apply()
    }

    /** The Google account to back up to: the one chosen earlier, else Google Health's, else the profile sign-in. */
    suspend fun defaultAccount(ctx: Context): String? = init(ctx).state.value.account
        ?: runCatching { com.deb.pulse.data.Stores(ctx).currentSettings().ghAccount }.getOrNull()
        ?: runCatching { com.deb.pulse.train.data.AccountStore(ctx).current().email }.getOrNull()

    fun setAccount(ctx: Context, email: String) = save(ctx, init(ctx).state.value.copy(account = email, needsConsent = false))

    fun setEnabled(ctx: Context, on: Boolean) {
        save(ctx, init(ctx).state.value.copy(enabled = on))
        schedule(ctx, on)
    }

    fun schedule(ctx: Context, on: Boolean) {
        val wm = WorkManager.getInstance(ctx)
        if (!on) { wm.cancelUniqueWork(WORK); return }
        val req = PeriodicWorkRequestBuilder<DriveBackupWorker>(24, TimeUnit.HOURS, 4, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build())
            .addTag(WORK).build()
        wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    suspend fun authorize(ctx: Context, email: String): Auth = try {
        val req = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DriveClient.SCOPE)))
            .setAccount(Account(email, "com.google")).build()
        val r = withTimeout(30_000) { Identity.getAuthorizationClient(ctx).authorize(req).await() }
        when {
            r.hasResolution() && r.pendingIntent != null -> Auth.NeedsConsent(r.pendingIntent!!)
            r.accessToken != null -> Auth.Token(r.accessToken!!)
            else -> Auth.Failed("Google returned no access token")
        }
    } catch (e: ApiException) {
        Auth.Failed(com.deb.pulse.gh.GhConsentDiag.statusLine(e.statusCode, e.status.statusMessage))
    } catch (e: Exception) {
        Auth.Failed(e.message ?: e.javaClass.simpleName)
    }

    /** After the consent screen. */
    fun tokenFromIntent(ctx: Context, data: Intent?): Auth = try {
        Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(data).accessToken?.let { Auth.Token(it) } ?: Auth.Failed("Consent finished without access")
    } catch (e: ApiException) {
        Auth.Failed(com.deb.pulse.gh.GhConsentDiag.statusLine(e.statusCode, e.status.statusMessage))
    }

    /** Uploads both files. [token] = from an interactive consent; otherwise authorizes silently. */
    suspend fun backupNow(ctx: Context, token: String? = null): Auth? = lock.withLock {
        init(ctx)
        val email = defaultAccount(ctx) ?: return@withLock Auth.Failed("Choose a Google account first").also { fail(ctx, it.message) }
        val t = token ?: when (val a = authorize(ctx, email)) {
            is Auth.Token -> a.token
            is Auth.NeedsConsent -> { save(ctx, _state.value.copy(needsConsent = true, message = "Allow Drive access to keep backing up")); return@withLock a }
            is Auth.Failed -> { fail(ctx, a.message); return@withLock a }
        }
        save(ctx, _state.value.copy(running = true, account = email, message = "Backing up…"))
        try {
            val (bytes, _) = withContext(Dispatchers.IO) {
                val drive = DriveClient(UrlDriveHttp())
                val train = com.deb.pulse.train.data.TrainRepository.get(ctx).exportJson().toByteArray()
                val store = com.deb.pulse.data.store.LogStore.get(ctx)
                val logs = LogExport.toJson(store.allLive(), store.schedules(), System.currentTimeMillis(),
                    mealPlan = com.deb.pulse.ui.log.MealPlanStore.load(ctx)).toByteArray() // v1.0.1: + meal plan
                val a = drive.upload(t, TRAIN_FILE, train, drive.find(t, TRAIN_FILE)?.id)
                val b = drive.upload(t, LOGS_FILE, logs, drive.find(t, LOGS_FILE)?.id)
                ((a.size ?: train.size.toLong()) + (b.size ?: logs.size.toLong())) to Unit
            }
            save(ctx, _state.value.copy(running = false, lastAt = System.currentTimeMillis(), lastBytes = bytes, message = null, needsConsent = false))
            null
        } catch (e: Exception) {
            fail(ctx, e.message ?: e.javaClass.simpleName); Auth.Failed(e.message ?: "")
        }
    }

    /** Downloads both files and merges them into the phone. Returns a one-line summary. */
    suspend fun restore(ctx: Context, token: String): String = lock.withLock {
        save(ctx, init(ctx).state.value.copy(running = true, message = "Restoring…"))
        try {
            val msg = withContext(Dispatchers.IO) {
                val drive = DriveClient(UrlDriveHttp())
                val tf = drive.find(token, TRAIN_FILE); val lf = drive.find(token, LOGS_FILE)
                if (tf == null && lf == null) return@withContext "No backup in this Google account yet"
                val trainN = tf?.let { com.deb.pulse.train.data.TrainRepository.get(ctx).importJson(String(drive.download(token, it.id))) } ?: 0
                var logN = 0
                var planRestored = false
                if (lf != null) {
                    val bundle = LogExport.fromJson(String(drive.download(token, lf.id)))
                    val dao = com.deb.pulse.gh.CloudDb.get(ctx).logs()
                    val local = bundle.records.associate { r -> r.id to dao.byId(r.id)?.updatedAt }
                    val apply = BackupMerge.logsToApply(bundle.records) { id -> local[id] }
                    if (apply.isNotEmpty()) dao.upsertAll(apply.map { com.deb.pulse.data.store.LogRows.toRow(it) })
                    logN = apply.size
                    bundle.mealPlan?.let { inc ->
                        val local = com.deb.pulse.ui.log.MealPlanStore.load(ctx)
                        val merged = BackupMerge.mealPlan(local, inc)
                        if (merged != local) { com.deb.pulse.ui.log.MealPlanStore.replace(ctx, merged); planRestored = true }
                    }
                }
                "Restored · $trainN workout item(s), $logN log(s) updated" + if (planRestored) ", meal plan restored" else ""
            }
            save(ctx, _state.value.copy(running = false, message = msg)); msg
        } catch (e: Exception) {
            val m = "Restore failed: ${e.message ?: e.javaClass.simpleName}"
            save(ctx, _state.value.copy(running = false, message = m)); m
        }
    }

    private fun fail(ctx: Context, m: String) = save(ctx, _state.value.copy(running = false, message = "Backup failed: $m"))
}

/** Daily on Wi-Fi (unmetered) while charging isn't required; silent: a needed consent is shown in Settings instead. */
class DriveBackupWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val s = DriveBackup.init(applicationContext).state.value
        if (!s.enabled) return Result.success()
        return when (DriveBackup.backupNow(applicationContext)) {
            null, is DriveBackup.Auth.NeedsConsent -> Result.success()
            else -> Result.retry()
        }
    }
}
