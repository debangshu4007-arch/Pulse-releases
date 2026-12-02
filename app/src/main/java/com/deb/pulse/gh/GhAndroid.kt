package com.deb.pulse.gh

import android.accounts.Account
import android.accounts.AccountManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import com.deb.pulse.diag.ReadState
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// ------------------------------------------------------------------------------------------------------- Room cache

@Entity(tableName = "gh_days")
data class GhDayRow(@PrimaryKey val date: String, val json: String, val fetchedAt: Long)

@Dao
interface GhDayDao {
    @Query("SELECT * FROM gh_days WHERE date >= :from ORDER BY date")
    suspend fun since(from: String): List<GhDayRow>

    @Upsert
    suspend fun upsert(rows: List<GhDayRow>)

    @Query("DELETE FROM gh_days")
    suspend fun clear()

    @Query("DELETE FROM gh_days WHERE date < :before")
    suspend fun prune(before: String)
}

/**
 * cloud.db. Schema 1: the Google Health cloud cache (one row per civil day, see [CloudDayCodec]). Schema 2 (v0.8.2): the
 * local health store, Pulse's own copy of everything it read (Health Connect rows per kind and day, daily inputs,
 * scores, timelines, sync state; [com.deb.pulse.data.store.HealthStore]). 1 → 2 is an auto-migration that only creates
 * the new tables, so every cached cloud day survives. Nothing is ever pruned.
 * Schema 3 (v0.9): user logs ([com.deb.pulse.data.store.LogStore]: `metric_records`, `attachments`,
 * `supplement_schedules`). 2 → 3 is again create-only, so hc_raw / hc_days / daily_scores / day_timelines / sync_state and
 * gh_days are untouched.
 */
@Database(
    entities = [GhDayRow::class, com.deb.pulse.data.store.RawRow::class, com.deb.pulse.data.store.HcDayRow::class,
        com.deb.pulse.data.store.ScoreRow::class, com.deb.pulse.data.store.TimelineRow::class, com.deb.pulse.data.store.SyncRow::class,
        com.deb.pulse.data.store.MetricRecordRow::class, com.deb.pulse.data.store.AttachmentRow::class, com.deb.pulse.data.store.ScheduleRow::class],
    version = 3, exportSchema = true,
    autoMigrations = [androidx.room.AutoMigration(from = 1, to = 2), androidx.room.AutoMigration(from = 2, to = 3)],
)
abstract class CloudDb : RoomDatabase() {
    abstract fun days(): GhDayDao
    abstract fun store(): com.deb.pulse.data.store.StoreDao
    abstract fun logs(): com.deb.pulse.data.store.LogDao

    companion object {
        @Volatile private var inst: CloudDb? = null
        /** Tests: a SQLite driver (the bundled one runs on any JVM) instead of the framework SQLite. */
        @Volatile var testDriver: androidx.sqlite.SQLiteDriver? = null
        fun get(ctx: Context): CloudDb = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(ctx.applicationContext, CloudDb::class.java, "cloud.db")
                .apply { testDriver?.let { setDriver(it); setQueryCoroutineContext(Dispatchers.IO) } }
                .build().also { inst = it }
        }
        /** Tests only. */
        fun closeForTest() = synchronized(this) { inst?.close(); inst = null; com.deb.pulse.data.store.LogStore.resetForTest() }
    }
}

// ------------------------------------------------------------------------------------------------------- HTTP

/** HttpURLConnection transport (no extra libraries). Network failures come back as code -1 with the message. */
class UrlHttp(private val timeoutMs: Int = 20_000) : GhHttp {
    private fun exec(url: String, token: String, method: String, body: String?): GhHttp.Resp {
        val t0 = SystemClock.elapsedRealtime()
        return try {
            val c = URL(url).openConnection() as HttpURLConnection
            c.requestMethod = method; c.connectTimeout = timeoutMs; c.readTimeout = timeoutMs
            c.setRequestProperty("Authorization", "Bearer $token")
            c.setRequestProperty("Accept", "application/json")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            c.disconnect()
            GhHttp.Resp(code, text, SystemClock.elapsedRealtime() - t0)
        } catch (e: IOException) {
            GhHttp.Resp(-1, "", SystemClock.elapsedRealtime() - t0, "${e.javaClass.simpleName}: ${e.message}")
        }
    }

    override fun get(url: String, token: String) = exec(url, token, "GET", null)
    override fun post(url: String, token: String, body: String) = exec(url, token, "POST", body)
}

// ------------------------------------------------------------------------------------------------------- Auth

/**
 * Google Identity Services AuthorizationClient for the three read-only Google Health scopes. The account is chosen
 * by the user with the system account picker (any Google account on the phone; independent of Pulse's Firebase
 * sign-in) and passed with setAccount, so silent re-authorization on every sync uses that same account. The first
 * authorization returns a resolution PendingIntent (the consent screen) that the Activity launches.
 */
object GhAuth {
    private const val TAG = "PulseGH"
    const val ACCOUNT_TYPE = "com.google"

    sealed class Result {
        data class Token(val token: String, val scopes: List<String>) : Result()
        data class NeedsConsent(val intent: PendingIntent) : Result()
        data class Failed(val message: String, val statusCode: Int? = null) : Result()
    }

    /** System account chooser limited to Google accounts (no GET_ACCOUNTS permission needed on Android 8+). */
    fun chooserIntent(current: String?): Intent = AccountManager.newChooseAccountIntent(
        current?.let { Account(it, ACCOUNT_TYPE) }, null, arrayOf(ACCOUNT_TYPE), null, null, null, null,
    )

    fun accountFromChooser(data: Intent?): String? = data?.getStringExtra(AccountManager.KEY_ACCOUNT_NAME)

    private fun request(email: String): AuthorizationRequest = AuthorizationRequest.builder()
        .setRequestedScopes(GhApi.SCOPES.map { Scope(it) })
        .setAccount(Account(email, ACCOUNT_TYPE))
        .build()

    suspend fun authorize(ctx: Context, email: String): Result = try {
        val r = withTimeout(30_000) { Identity.getAuthorizationClient(ctx).authorize(request(email)).await() }
        when {
            r.hasResolution() && r.pendingIntent != null -> Result.NeedsConsent(r.pendingIntent!!)
            r.accessToken != null -> Result.Token(r.accessToken!!, r.grantedScopes)
            else -> Result.Failed("no access token returned")
        }
    } catch (e: ApiException) {
        Log.w(TAG, "authorize failed", e)
        Result.Failed(apiMessage(e), e.statusCode)
    } catch (e: Exception) {
        Log.w(TAG, "authorize failed", e)
        Result.Failed("${e.javaClass.simpleName}: ${e.message}")
    }

    /** After the consent screen: the result Intent → token. */
    fun fromIntent(ctx: Context, data: Intent?): Result = try {
        val r = Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(data)
        r.accessToken?.let { Result.Token(it, r.grantedScopes) } ?: Result.Failed("consent finished without a token")
    } catch (e: ApiException) {
        Result.Failed(apiMessage(e), e.statusCode)
    }

    private fun apiMessage(e: ApiException): String = GhConsentDiag.statusLine(e.statusCode, e.status.statusMessage)

    /**
     * v0.6.1: the consent screen returned something other than RESULT_OK. Still asks Play services what happened
     * (getAuthorizationResultFromIntent throws an ApiException carrying the real status) and dumps every extra of the
     * result Intent, so a "cancelled" that is really DEVELOPER_ERROR or an unregistered test user can be told apart.
     */
    fun consentFailure(ctx: Context, resultCode: Int, data: Intent?): ConsentFailure {
        var code: Int? = null; var msg: String? = null; var other: String? = null
        if (data != null) {
            try {
                val r = Identity.getAuthorizationClient(ctx).getAuthorizationResultFromIntent(data)
                other = if (r.accessToken != null) "Google returned a token despite result $resultCode" else "no ApiException and no token"
            } catch (e: ApiException) {
                code = e.statusCode; msg = e.status.statusMessage ?: e.message
            } catch (e: Exception) {
                other = "${e.javaClass.simpleName}: ${e.message}"
            }
        }
        val f = GhConsentDiag.consentFailure(resultCode, data != null, code, msg, other, data?.let { extrasOf(it) })
        Log.w(TAG, f.message)
        f.dump.forEach { Log.w(TAG, it) }
        return f
    }

    private fun extrasOf(i: Intent): Map<String, Any?>? = runCatching {
        i.setExtrasClassLoader(com.google.android.gms.common.api.Status::class.java.classLoader)
        i.extras?.let { bundleMap(it) }
    }.getOrElse { mapOf("(unreadable extras)" to "${it.javaClass.simpleName}: ${it.message}") }

    @Suppress("DEPRECATION")
    private fun bundleMap(b: android.os.Bundle): Map<String, Any?> = b.keySet().associateWith { k ->
        runCatching {
            when (val v = b.get(k)) {
                is android.os.Bundle -> bundleMap(v)
                is com.google.android.gms.common.api.Status -> Raw("Status(code=${v.statusCode} ${GhConsentDiag.codeName(v.statusCode)}, message=${v.statusMessage}, resolution=${if (v.resolution != null) "present" else "none"}) $v")
                is Intent -> Raw("Intent(${v.toUri(0)})" + (v.extras?.let { " extras=" + GhConsentDiag.render(bundleMap(it)) } ?: ""))
                else -> v
            }
        }.getOrElse { "(unreadable: ${it.javaClass.simpleName}: ${it.message})" }
    }

    /** Signing certificate SHA-1(s) of the installed APK, read from PackageManager (compare with the Cloud Console client). */
    fun signingSha1s(ctx: Context): List<String> = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES)
        val si = pi.signingInfo ?: return@runCatching emptyList()
        val sigs = if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
        sigs.orEmpty().map { GhConsentDiag.hexColon(java.security.MessageDigest.getInstance("SHA-1").digest(it.toByteArray())) }.distinct()
    }.getOrElse { listOf("unreadable (${it.javaClass.simpleName})") }

    fun setupLine(ctx: Context): String = GhConsentDiag.setupLine(ctx.packageName, signingSha1s(ctx), GhApi.SCOPES)

    suspend fun clearToken(ctx: Context, token: String) {
        runCatching { Identity.getAuthorizationClient(ctx).clearToken(ClearTokenRequest.builder().setToken(token).build()).await() }
    }

    /** Revokes Pulse's grant for [email] (Settings → Disconnect). Failures are ignored: local state is cleared anyway. */
    suspend fun revoke(ctx: Context, email: String) {
        runCatching {
            withTimeout(20_000) {
                Identity.getAuthorizationClient(ctx).revokeAccess(
                    RevokeAccessRequest.builder().setAccount(Account(email, ACCOUNT_TYPE)).setScopes(GhApi.SCOPES.map { Scope(it) }).build()
                ).await()
            }
        }.onFailure { Log.w(TAG, "revoke failed", it) }
    }
}

// ------------------------------------------------------------------------------------------------------- Sync

/** State of the cloud connection after the last sync attempt (shown in Settings and Data check). */
enum class CloudState(val short: String) {
    NOT_CONNECTED("NOT CONNECTED"), NEEDS_CONSENT("TAP TO RECONNECT"), NOT_LINKED("NOT LINKED"), OK("SYNCED"),
    PARTIAL("PARTIAL"), ERROR("ERROR"), AUTH_FAILED("AUTH FAILED"), OFFLINE("OFFLINE")
}

data class CloudReport(
    val account: String? = null,
    val state: CloudState = CloudState.NOT_CONNECTED,
    val message: String? = null,
    val at: Instant? = null,
    val totalMs: Long = 0,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val statuses: List<GhStatus> = emptyList(),
    val healthUserId: String? = null,
    val signupUrl: String? = null,
    /** v0.6.1: raw details of the last failed consent (status + every Intent extra), shown in Data check. */
    val detail: List<String> = emptyList(),
) {
    val hasData: Boolean get() = statuses.any { it.state == ReadState.OK && it.kind != GhKind.IDENTITY }
}

/** Reads/writes the Room cache and runs a sync with a freshly (silently) authorized token. */
class GhRepository(private val ctx: Context) {
    private val dao = CloudDb.get(ctx).days()

    suspend fun load(from: LocalDate): Map<LocalDate, CloudDay> = withContext(Dispatchers.IO) {
        dao.since(from.toString()).mapNotNull { CloudDayCodec.decode(it.json) }.associateBy { it.date }
    }

    suspend fun clear() = withContext(Dispatchers.IO) { dao.clear() }

    /** Silent authorize → fetch → cache. [backfill] days back from today (30). Never throws. */
    suspend fun sync(email: String, today: LocalDate, zone: ZoneId, backfill: Int = 30): CloudReport = withContext(Dispatchers.IO) {
        val t0 = SystemClock.elapsedRealtime()
        val first = today.minusDays(backfill.toLong() - 1)
        val cached = load(first)
        val from = GhFetcher.fetchFrom(today, backfill, cached)
        suspend fun once(): Pair<CloudReport, String?> {
            return when (val a = GhAuth.authorize(ctx, email)) {
                is GhAuth.Result.NeedsConsent -> CloudReport(email, CloudState.NEEDS_CONSENT, "Google needs you to approve access again. Open Settings → Data source → Connect.", Instant.now()) to null
                is GhAuth.Result.Failed -> CloudReport(email, CloudState.AUTH_FAILED, a.message, Instant.now()) to null
                is GhAuth.Result.Token -> {
                    val res = GhFetcher(UrlHttp(), zone).sync(a.token, from, today, cached)
                    val rows = res.days.values.filter { !it.date.isBefore(first) }.map { GhDayRow(it.date.toString(), CloudDayCodec.encode(it), it.fetchedAt) }
                    if (res.fatal == null) dao.upsert(rows) // v0.8.2: kept forever (no prune)
                    val fatal = res.fatal
                    val anyFail = res.statuses.any { !it.ok && it.state != ReadState.SKIPPED }
                    val allNet = res.statuses.isNotEmpty() && res.statuses.all { it.state == ReadState.TIMEOUT || it.state == ReadState.SKIPPED }
                    val state = when {
                        fatal?.notLinked == true -> CloudState.NOT_LINKED
                        fatal != null -> CloudState.ERROR
                        allNet -> CloudState.OFFLINE
                        anyFail -> CloudState.PARTIAL
                        else -> CloudState.OK
                    }
                    CloudReport(email, state, fatal?.explain() ?: res.statuses.firstOrNull { !it.ok && it.state != ReadState.SKIPPED }?.message,
                        Instant.now(), SystemClock.elapsedRealtime() - t0, from, today, res.statuses, res.identity?.healthUserId,
                        fatal?.redirect ?: if (fatal?.notLinked == true) GhApi.SIGNUP_URL else null) to (if (fatal?.code == 401) a.token else null)
                }
            }
        }
        var (rep, stale) = once()
        if (stale != null) { GhAuth.clearToken(ctx, stale); rep = once().first } // 401: drop the cached token, retry once
        Log.d("PulseGH", "sync ${rep.state} ${rep.statuses.map { "${it.kind}:${it.state}:${it.http}:${it.records}" }}")
        rep
    }
}
