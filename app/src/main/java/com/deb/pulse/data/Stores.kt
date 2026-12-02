package com.deb.pulse.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.deb.pulse.diag.DataType
import com.deb.pulse.diag.ReadState
import com.deb.pulse.diag.SetupInfo
import com.deb.pulse.diag.TypeStatus
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.RecoveryResult
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.score.Sex
import com.deb.pulse.score.SleepResult
import com.deb.pulse.score.StrainResult
import com.deb.pulse.score.UserProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "pulse")

data class AppSettings(
    val profile: UserProfile = UserProfile(),
    val demoMode: Boolean = false,
    /** In-app switch (default ON). Pulse plays its animations even when the system animator scale is 0. */
    val animations: Boolean = true,
    val haptics: Boolean = true,
    /** v0.6: where metrics come from (Auto = Health Connect, then Google Health cloud for gaps). */
    val sourceMode: com.deb.pulse.gh.SourceMode = com.deb.pulse.gh.SourceMode.AUTO,
    /** v0.6: the Google account whose Google Health data Pulse reads (any account on the phone; not the Firebase login). */
    val ghAccount: String? = null,
    /** v0.8.2: background sync interval (Settings → Data). */
    val syncInterval: com.deb.pulse.data.sync.SyncInterval = com.deb.pulse.data.sync.SyncInterval.DEFAULT,
) {
    val cloudOn: Boolean get() = ghAccount != null && sourceMode.usesCloud
}

/** v0.8.2: when Pulse last synced (any trigger) and what the last background run did. */
data class SyncStatus(
    val lastSyncAt: Instant? = null,
    /** "app" (opened / pull) or "background". */
    val lastSyncHow: String? = null,
    val lastBgAt: Instant? = null,
    val lastBgResult: String? = null,
)

data class CachedState(
    val scores: List<DailyScore> = emptyList(),
    val coverage: DataCoverage = DataCoverage(),
    val updatedAt: Instant? = null,
    /** false until DataStore has been read once (avoids flashing the empty state before the cache loads). */
    val loaded: Boolean = false,
)

/** What the last refresh did; shown in Settings → Diagnostics. Counts of -1 = that read failed/timed out. */
data class Diagnostics(
    val at: Instant? = null,
    val totalMs: Long = 0,
    val firstDataMs: Long? = null,
    val mode: String = "",
    val daysRead: Int = 0,
    val counts: Map<String, Int> = emptyMap(),
    val stepMs: Map<String, Long> = emptyMap(),
    val note: String? = null,
    /** Per-type outcome of the last refresh (v0.3). */
    val types: List<TypeStatus> = emptyList(),
    val setup: SetupInfo? = null,
    /** v0.6: the last Google Health cloud sync (per kind, with HTTP codes). */
    val cloud: com.deb.pulse.gh.CloudReport? = null,
)

class Stores(private val context: Context) {
    private object K {
        val AGE = intPreferencesKey("age")
        val DOB = stringPreferencesKey("birth_date")
        val SEX = stringPreferencesKey("sex")
        val NEED = doublePreferencesKey("sleep_need_min")
        /** v1.3.3 onboarding display name (absent on older installs → account name). */
        val NAME = stringPreferencesKey("display_name")
        val DEMO = booleanPreferencesKey("demo")
        val SCORES = stringPreferencesKey("scores_json")
        val COVERAGE = stringPreferencesKey("coverage_json")
        val UPDATED = longPreferencesKey("updated_at")
        val DIAG = stringPreferencesKey("diag_json")
        val ANIM = booleanPreferencesKey("animations")
        val HAPTICS = booleanPreferencesKey("haptics")
        val SOURCE = stringPreferencesKey("source_mode")
        val GH_ACCOUNT = stringPreferencesKey("gh_account")
        val SYNC_H = intPreferencesKey("sync_interval_h")
        val LAST_SYNC = longPreferencesKey("last_sync_at")
        val LAST_SYNC_HOW = stringPreferencesKey("last_sync_how")
        val LAST_BG_AT = longPreferencesKey("last_bg_at")
        val LAST_BG = stringPreferencesKey("last_bg_result")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p ->
        val dob = p[K.DOB]?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val age = dob?.let { UserProfile.computeAge(it) } ?: (p[K.AGE] ?: 28)
        AppSettings(
            profile = UserProfile(
                age = age,
                sex = Sex.parse(p[K.SEX]),
                sleepNeedOverrideMin = p[K.NEED]?.takeIf { it > 0 },
                name = p[K.NAME]?.takeIf { it.isNotBlank() },
                birthDate = dob,
            ),
            demoMode = p[K.DEMO] ?: false,
            animations = p[K.ANIM] ?: true,
            haptics = p[K.HAPTICS] ?: true,
            sourceMode = runCatching { com.deb.pulse.gh.SourceMode.valueOf(p[K.SOURCE] ?: "AUTO") }.getOrDefault(com.deb.pulse.gh.SourceMode.AUTO),
            ghAccount = p[K.GH_ACCOUNT]?.takeIf { it.isNotBlank() },
            syncInterval = com.deb.pulse.data.sync.SyncInterval.ofHours(p[K.SYNC_H]),
        )
    }

    val syncStatus: Flow<SyncStatus> = context.dataStore.data.map { p ->
        SyncStatus(p[K.LAST_SYNC]?.let { Instant.ofEpochMilli(it) }, p[K.LAST_SYNC_HOW], p[K.LAST_BG_AT]?.let { Instant.ofEpochMilli(it) }, p[K.LAST_BG])
    }

    suspend fun setSyncInterval(i: com.deb.pulse.data.sync.SyncInterval) = context.dataStore.edit { it[K.SYNC_H] = i.hours }
    suspend fun markSynced(how: String, at: Long = System.currentTimeMillis()) = context.dataStore.edit { it[K.LAST_SYNC] = at; it[K.LAST_SYNC_HOW] = how }
    suspend fun markBackground(result: String, at: Long = System.currentTimeMillis()) = context.dataStore.edit { it[K.LAST_BG_AT] = at; it[K.LAST_BG] = result }

    /** v0.8.1's scores JSON (imported once into the local store). */
    suspend fun legacyScores(): List<DailyScore> = context.dataStore.data.first()[K.SCORES]?.let { Codec.decodeScores(it) } ?: emptyList()

    /** The DataStore copy: demo scores, and the fallback before the local store has scores. */
    val datastoreCache: Flow<CachedState> = context.dataStore.data.map { p ->
        CachedState(
            scores = p[K.SCORES]?.let { runCatching { Codec.decodeScores(it) }.getOrNull() } ?: emptyList(),
            coverage = p[K.COVERAGE]?.let { runCatching { Codec.decodeCoverage(it) }.getOrNull() } ?: DataCoverage(),
            updatedAt = p[K.UPDATED]?.let { Instant.ofEpochMilli(it) },
            loaded = true,
        )
    }

    /**
     * v0.8.2: what Today shows. Real data comes from the local store (Room, the newest 90 days of scores), so it is
     * on screen as soon as the database answers, whether or not Health Connect does. Demo mode keeps the DataStore copy.
     */
    val cache: Flow<CachedState> = kotlinx.coroutines.flow.combine(
        datastoreCache, settings.map { it.demoMode },
        com.deb.pulse.data.store.HealthStore(context).latestScores(90).kotlinx_catchEmpty(),
    ) { ds, demo, room -> if (demo || room == null || room.isEmpty()) ds else ds.copy(scores = room) }

    val diagnostics: Flow<Diagnostics> = context.dataStore.data.map { p ->
        p[K.DIAG]?.let { runCatching { Codec.decodeDiag(it) }.getOrNull() } ?: Diagnostics()
    }

    suspend fun saveDiagnostics(d: Diagnostics) = context.dataStore.edit { it[K.DIAG] = Codec.encodeDiag(d) }

    suspend fun currentSettings(): AppSettings = settings.first()

    suspend fun saveProfile(profile: UserProfile) = context.dataStore.edit {
        it[K.AGE] = profile.birthDate?.let { dob -> UserProfile.computeAge(dob) } ?: profile.age
        if (profile.birthDate != null) it[K.DOB] = profile.birthDate.toString() else it.remove(K.DOB)
        it[K.SEX] = profile.sex.name
        if (profile.sleepNeedOverrideMin != null) it[K.NEED] = profile.sleepNeedOverrideMin else it.remove(K.NEED)
        // v1.3.3: a null name means "unchanged" (Settings saves age / sex / sleep need without it)
        profile.name?.let { n -> if (n.isBlank()) it.remove(K.NAME) else it[K.NAME] = n.trim() }
    }

    suspend fun setDemo(on: Boolean) = context.dataStore.edit { it[K.DEMO] = on }
    suspend fun setAnimations(on: Boolean) = context.dataStore.edit { it[K.ANIM] = on }
    suspend fun setHaptics(on: Boolean) = context.dataStore.edit { it[K.HAPTICS] = on }
    suspend fun setSourceMode(m: com.deb.pulse.gh.SourceMode) = context.dataStore.edit { it[K.SOURCE] = m.name }
    suspend fun setGhAccount(email: String?) = context.dataStore.edit { if (email == null) it.remove(K.GH_ACCOUNT) else it[K.GH_ACCOUNT] = email }

    /** Replaces only the cloud part of the diagnostics (e.g. after connect / disconnect). */
    suspend fun saveCloudReport(r: com.deb.pulse.gh.CloudReport?) {
        val cur = diagnostics.first()
        saveDiagnostics(cur.copy(cloud = r))
    }

    suspend fun saveCache(scores: List<DailyScore>, coverage: DataCoverage) = context.dataStore.edit {
        it[K.SCORES] = Codec.encodeScores(scores)
        it[K.COVERAGE] = Codec.encodeCoverage(coverage)
        it[K.UPDATED] = System.currentTimeMillis()
    }
}

private fun <T> Flow<T>.kotlinx_catchEmpty(): Flow<T?> = this.map<T, T?> { it }.let { f ->
    kotlinx.coroutines.flow.flow { emit(null); try { f.collect { emit(it) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { } }
}

/** Hand-rolled JSON so we need no serialization plugin. Only the cached daily summaries are stored. */
object Codec {
    private fun JSONObject.optD(k: String): Double? = if (has(k) && !isNull(k)) getDouble(k) else null
    private fun JSONObject.optI(k: String): Int? = if (has(k) && !isNull(k)) getInt(k) else null
    private fun JSONObject.optL(k: String): Long? = if (has(k) && !isNull(k)) getLong(k) else null
    private fun JSONObject.putN(k: String, v: Any?): JSONObject = put(k, v ?: JSONObject.NULL)

    fun encodeScores(list: List<DailyScore>): String = JSONArray().apply {
        list.forEach { s ->
            put(JSONObject().apply {
                put("date", s.date.toString())
                put("rec", JSONObject().apply {
                    val r = s.recovery
                    putN("score", r.score); put("status", r.status.name); put("usedHrv", r.usedHrv)
                    putN("zHrv", r.zHrv); putN("zRhr", r.zRhr); putN("zSleep", r.zSleep); putN("zResp", r.zResp)
                    put("baselineDays", r.baselineDays); putN("hrvMean", r.hrvBaselineMean); putN("hrvLow", r.hrvBaselineLow)
                    putN("hrvHigh", r.hrvBaselineHigh); putN("rhrMean", r.rhrBaselineMean)
                })
                put("str", JSONObject().apply {
                    val t = s.strain
                    putN("strain", t.strain); put("trimp", t.trimp); put("edw", t.edwardsTrimp)
                    put("zones", JSONArray(t.zoneMinutes)); putN("avg", t.avgHr); putN("max", t.maxHr); put("cov", t.coverageMin)
                })
                put("slp", JSONObject().apply {
                    val l = s.sleep
                    putN("score", l.score); put("need", l.needMin); put("asleep", l.asleepMin); put("inBed", l.inBedMin)
                    putN("perf", l.performance); putN("eff", l.efficiency); putN("restor", l.restorativeShare)
                    putN("cons", l.consistency); put("debt", l.debtMin); put("deep", l.deepMin); put("rem", l.remMin)
                    put("light", l.lightMin); put("awake", l.awakeMin); putN("bed", l.bedtime?.toEpochMilli())
                    putN("wake", l.wake?.toEpochMilli()); put("stages", l.stagesAvailable)
                })
                putN("rhr", s.restingHr); put("rhrEst", s.restingHrEstimated); putN("hrv", s.hrvRmssd)
                putN("resp", s.respRate); putN("spo2", s.spo2); putN("steps", s.steps); putN("kcal", s.activeKcal); putN("ex", s.exerciseMin); putN("tkcal", s.totalKcal); putN("hdx", s.hrDayMax); putN("hda", s.hrDayAvg)
            })
        }
    }.toString()

    fun decodeScores(json: String): List<DailyScore> {
        val a = JSONArray(json)
        return (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val r = o.getJSONObject("rec"); val t = o.getJSONObject("str"); val l = o.getJSONObject("slp")
            val z = t.getJSONArray("zones")
            DailyScore(
                date = LocalDate.parse(o.getString("date")),
                recovery = RecoveryResult(
                    r.optI("score"), RecoveryStatus.valueOf(r.getString("status")), r.getBoolean("usedHrv"),
                    r.optD("zHrv"), r.optD("zRhr"), r.optD("zSleep"), r.optD("zResp"), r.getInt("baselineDays"),
                    r.optD("hrvMean"), r.optD("hrvLow"), r.optD("hrvHigh"), r.optD("rhrMean"),
                ),
                strain = StrainResult(
                    t.optD("strain"), t.getDouble("trimp"), t.getDouble("edw"), (0 until z.length()).map { z.getDouble(it) },
                    t.optD("avg"), t.optD("max"), t.getDouble("cov"),
                ),
                sleep = SleepResult(
                    l.optI("score"), l.getDouble("need"), l.getDouble("asleep"), l.getDouble("inBed"), l.optD("perf"),
                    l.optD("eff"), l.optD("restor"), l.optD("cons"), l.getDouble("debt"), l.getDouble("deep"),
                    l.getDouble("rem"), l.getDouble("light"), l.getDouble("awake"),
                    l.optL("bed")?.let { Instant.ofEpochMilli(it) }, l.optL("wake")?.let { Instant.ofEpochMilli(it) },
                    l.getBoolean("stages"),
                ),
                restingHr = o.optD("rhr"), restingHrEstimated = o.getBoolean("rhrEst"), hrvRmssd = o.optD("hrv"),
                respRate = o.optD("resp"), spo2 = o.optD("spo2"), steps = o.optL("steps"), activeKcal = o.optD("kcal"),
                exerciseMin = o.optD("ex"), totalKcal = o.optD("tkcal"), hrDayMax = o.optD("hdx"), hrDayAvg = o.optD("hda"),
            )
        }
    }

    fun encodeDiag(d: Diagnostics): String = JSONObject().apply {
        putN("at", d.at?.toEpochMilli()); put("total", d.totalMs); putN("first", d.firstDataMs); put("mode", d.mode)
        put("days", d.daysRead); put("counts", JSONObject(d.counts as Map<*, *>)); put("steps", JSONObject(d.stepMs as Map<*, *>)); putN("note", d.note)
        put("types", JSONArray().apply { d.types.forEach { put(encodeStatus(it)) } })
        d.setup?.let { put("setup", encodeSetup(it)) }
        d.cloud?.let { put("cloud", encodeCloud(it)) }
    }.toString()

    fun encodeCloud(c: com.deb.pulse.gh.CloudReport): JSONObject = JSONObject().apply {
        putN("acct", c.account); put("state", c.state.name); putN("msg", c.message); putN("at", c.at?.toEpochMilli()); put("ms", c.totalMs)
        putN("from", c.from?.toString()); putN("to", c.to?.toString()); putN("uid", c.healthUserId); putN("signup", c.signupUrl)
        if (c.detail.isNotEmpty()) put("det", JSONArray(c.detail))
        put("st", JSONArray().apply {
            c.statuses.forEach { s ->
                put(JSONObject().put("k", s.kind.name).put("s", s.state.name).putN("http", s.http).put("n", s.records).put("c", s.calls).put("ms", s.ms)
                    .putN("new", s.newest?.toEpochMilli()).putN("m", s.message).putN("b", s.body))
            }
        })
    }

    fun decodeCloud(o: JSONObject): com.deb.pulse.gh.CloudReport? = runCatching {
        val st = o.optJSONArray("st") ?: JSONArray()
        com.deb.pulse.gh.CloudReport(
            o.optS("acct"), com.deb.pulse.gh.CloudState.valueOf(o.getString("state")), o.optS("msg"), o.optL("at")?.let { Instant.ofEpochMilli(it) },
            o.optLong("ms", 0), o.optS("from")?.let { LocalDate.parse(it) }, o.optS("to")?.let { LocalDate.parse(it) },
            (0 until st.length()).mapNotNull { i ->
                val x = st.getJSONObject(i)
                runCatching {
                    com.deb.pulse.gh.GhStatus(com.deb.pulse.gh.GhKind.valueOf(x.getString("k")), ReadState.valueOf(x.getString("s")), x.optI("http"),
                        x.getInt("n"), x.getInt("c"), x.getLong("ms"), x.optL("new")?.let { Instant.ofEpochMilli(it) }, x.optS("m"), x.optS("b"))
                }.getOrNull()
            },
            o.optS("uid"), o.optS("signup"), strs(o.optJSONArray("det")),
        )
    }.getOrNull()

    private fun strs(a: JSONArray?): List<String> = if (a == null) emptyList() else (0 until a.length()).map { a.getString(it) }

    fun encodeStatus(s: TypeStatus): JSONObject = JSONObject().apply {
        put("t", s.type.name); put("s", s.state.name); put("n", s.records); putN("new", s.newest?.toEpochMilli())
        put("o", JSONArray(s.origins.toList())); put("ms", s.ms); put("c", s.calls); put("f", s.failedCalls); put("a", s.attempts); putN("m", s.message)
    }

    fun decodeStatus(o: JSONObject): TypeStatus? = runCatching {
        TypeStatus(
            DataType.valueOf(o.getString("t")), ReadState.valueOf(o.getString("s")), o.getInt("n"),
            o.optL("new")?.let { Instant.ofEpochMilli(it) }, strs(o.optJSONArray("o")).toSet(), o.getLong("ms"),
            o.getInt("c"), o.getInt("f"), o.getInt("a"), o.optS("m"),
        )
    }.getOrNull()

    fun encodeSetup(s: SetupInfo): JSONObject = JSONObject().apply {
        put("app", s.appVersion); put("dev", s.device); put("sdk", s.sdkInt); putN("os", s.osBuild); put("hc", s.hcStatus)
        put("prov", s.hcProvider); putN("hcv", s.hcVersion); putN("gh", s.googleHealthVersion); putN("gf", s.googleFitVersion)
        put("req", JSONArray(s.requested)); s.granted?.let { put("gr", JSONArray(it)) }; putN("ge", s.grantError)
        put("hist", s.historyFeature); put("bg", s.backgroundFeature); putN("anim", s.animatorScale?.toDouble()); putN("at", s.checkedAt?.toEpochMilli())
    }

    private fun JSONObject.optS(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null

    fun decodeSetup(o: JSONObject): SetupInfo? = runCatching {
        SetupInfo(
            o.getString("app"), o.getString("dev"), o.getInt("sdk"), o.optS("os"), o.getString("hc"), o.getString("prov"),
            o.optS("hcv"), o.optS("gh"), o.optS("gf"), strs(o.optJSONArray("req")),
            if (o.has("gr")) strs(o.getJSONArray("gr")) else null, o.optS("ge"), o.getString("hist"), o.getString("bg"),
            o.optD("anim")?.toFloat(), o.optL("at")?.let { Instant.ofEpochMilli(it) },
        )
    }.getOrNull()

    fun decodeDiag(json: String): Diagnostics {
        val o = JSONObject(json)
        val c = o.getJSONObject("counts"); val st = o.getJSONObject("steps")
        return Diagnostics(
            at = o.optL("at")?.let { Instant.ofEpochMilli(it) }, totalMs = o.getLong("total"), firstDataMs = o.optL("first"),
            mode = o.getString("mode"), daysRead = o.getInt("days"),
            counts = c.keys().asSequence().associateWith { c.getInt(it) },
            stepMs = st.keys().asSequence().associateWith { st.getLong(it) },
            note = if (o.has("note") && !o.isNull("note")) o.getString("note") else null,
            types = o.optJSONArray("types")?.let { a -> (0 until a.length()).mapNotNull { decodeStatus(a.getJSONObject(it)) } } ?: emptyList(),
            setup = o.optJSONObject("setup")?.let { decodeSetup(it) },
            cloud = o.optJSONObject("cloud")?.let { decodeCloud(it) },
        )
    }

    fun encodeCoverage(c: DataCoverage): String = JSONObject().apply {
        put("hr", c.heartRate); put("rhr", c.restingHr); put("hrv", c.hrv); put("sleep", c.sleep)
        put("stages", c.sleepStages); put("steps", c.steps); put("spo2", c.spo2); put("resp", c.respRate)
        put("kcal", c.activeKcal); put("tkcal", c.totalKcal); put("ex", c.exercise); put("src", JSONArray(c.sourceApps.toList()))
    }.toString()

    fun decodeCoverage(json: String): DataCoverage {
        val o = JSONObject(json); val s = o.getJSONArray("src")
        return DataCoverage(
            o.getBoolean("hr"), o.getBoolean("rhr"), o.getBoolean("hrv"), o.getBoolean("sleep"), o.getBoolean("stages"),
            o.getBoolean("steps"), o.getBoolean("spo2"), o.getBoolean("resp"), o.getBoolean("kcal"), o.getBoolean("ex"),
            (0 until s.length()).map { s.getString(it) }.toSet(), o.optBoolean("tkcal", false),
        )
    }
}
