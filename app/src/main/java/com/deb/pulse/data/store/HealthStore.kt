package com.deb.pulse.data.store

import android.content.Context
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.deb.pulse.data.sync.LocalStore
import com.deb.pulse.score.CachedDay
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.DayTimeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.time.LocalDate

// v0.8.2 local store tables (in cloud.db, schema 2; added by an auto-migration, gh_days is untouched). Kept forever.

/** Health Connect records for one data kind and day ([RawCodec]). */
@Entity(tableName = "hc_raw", primaryKeys = ["kind", "day"])
data class RawRow(val kind: String, val day: String, val json: String, val fetchedAt: Long)

/** Daily inputs built from Health Connect (the v0.8.1 inputs cache day format, strain included). */
@Entity(tableName = "hc_days")
data class HcDayRow(@PrimaryKey val date: String, val json: String, val complete: Boolean, val updatedAt: Long)

/** Computed daily scores (merged Health Connect + cloud), what Today and the pages show. */
@Entity(tableName = "daily_scores")
data class ScoreRow(@PrimaryKey val date: String, val json: String, val computedAt: Long)

/** Day breakdowns (sleep stages, 5-min HR, activities, hourly steps). */
@Entity(tableName = "day_timelines")
data class TimelineRow(@PrimaryKey val date: String, val json: String, val updatedAt: Long)

/** Sync bookkeeping: changes tokens, backfill cursor, pending days, import flags. */
@Entity(tableName = "sync_state")
data class SyncRow(@PrimaryKey val k: String, val v: String, val updatedAt: Long)

@Dao
interface StoreDao {
    @Query("SELECT * FROM hc_raw WHERE day >= :from AND day <= :to")
    suspend fun raw(from: String, to: String): List<RawRow>

    @Query("SELECT day FROM hc_raw WHERE kind = :kind AND day >= :from AND day <= :to")
    suspend fun rawDays(kind: String, from: String, to: String): List<String>

    @Upsert suspend fun upsertRaw(rows: List<RawRow>)

    @Query("SELECT * FROM hc_days WHERE date >= :from AND date <= :to ORDER BY date")
    suspend fun days(from: String, to: String): List<HcDayRow>

    @Upsert suspend fun upsertDays(rows: List<HcDayRow>)

    @Query("SELECT MIN(date) FROM hc_days")
    suspend fun firstDay(): String?

    @Query("SELECT * FROM daily_scores WHERE date >= :from AND date <= :to ORDER BY date")
    suspend fun scores(from: String, to: String): List<ScoreRow>

    @Query("SELECT * FROM (SELECT * FROM daily_scores ORDER BY date DESC LIMIT :n) ORDER BY date")
    fun latestScores(n: Int): Flow<List<ScoreRow>>

    @Query("SELECT MAX(date) FROM daily_scores")
    suspend fun lastScored(): String?

    @Upsert suspend fun upsertScores(rows: List<ScoreRow>)

    @Query("SELECT * FROM (SELECT * FROM day_timelines ORDER BY date DESC LIMIT :n) ORDER BY date")
    fun latestTimelines(n: Int): Flow<List<TimelineRow>>

    @Query("SELECT * FROM day_timelines WHERE date >= :from AND date <= :to")
    suspend fun timelines(from: String, to: String): List<TimelineRow>

    @Upsert suspend fun upsertTimelines(rows: List<TimelineRow>)

    @Query("SELECT v FROM sync_state WHERE k = :k")
    suspend fun get(k: String): String?

    @Upsert suspend fun put(row: SyncRow)

    @Query("SELECT COUNT(*) FROM hc_raw") suspend fun rawCount(): Int
    @Query("SELECT COUNT(*) FROM hc_days") suspend fun dayCount(): Int
    @Query("SELECT COUNT(*) FROM daily_scores") suspend fun scoreCount(): Int
    @Query("SELECT MIN(day) FROM hc_raw") suspend fun firstRaw(): String?
}

/** Shown in Data check. */
data class StoreStats(val days: Int, val scores: Int, val rawRows: Int, val oldest: LocalDate?)

/** The phone's local store (Room). Implements the sync's [LocalStore]; the UI reads scores and timelines from here. */
class HealthStore(private val ctx: Context) : LocalStore {
    private val dao: StoreDao get() = com.deb.pulse.gh.CloudDb.get(ctx).store()

    override suspend fun rawRows(from: LocalDate, to: LocalDate): Map<Pair<RawKind, LocalDate>, String> = withContext(Dispatchers.IO) {
        dao.raw(from.toString(), to.toString()).mapNotNull { r ->
            val k = runCatching { RawKind.valueOf(r.kind) }.getOrNull() ?: return@mapNotNull null
            (k to LocalDate.parse(r.day)) to r.json
        }.toMap()
    }

    override suspend fun rawDays(kind: RawKind, from: LocalDate, to: LocalDate): Set<LocalDate> = withContext(Dispatchers.IO) {
        dao.rawDays(kind.name, from.toString(), to.toString()).map { LocalDate.parse(it) }.toSet()
    }

    override suspend fun putRaw(rows: Map<Pair<RawKind, LocalDate>, String>, at: Long) = withContext(Dispatchers.IO) {
        dao.upsertRaw(rows.map { (k, v) -> RawRow(k.first.name, k.second.toString(), v, at) })
    }

    override suspend fun hcDays(from: LocalDate, to: LocalDate): Map<LocalDate, CachedDay> = withContext(Dispatchers.IO) {
        dao.days(from.toString(), to.toString()).mapNotNull { r -> runCatching { com.deb.pulse.data.InputsStore.decodeDayJson(r.json) }.getOrNull() }
            .associateBy { it.inputs.date }
    }

    override suspend fun putHcDays(days: List<CachedDay>) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        dao.upsertDays(days.map { HcDayRow(it.inputs.date.toString(), com.deb.pulse.data.InputsStore.encodeDayJson(it), it.complete, now) })
    }

    override suspend fun get(key: String): String? = withContext(Dispatchers.IO) { dao.get(key) }
    override suspend fun put(key: String, value: String) = withContext(Dispatchers.IO) { dao.put(SyncRow(key, value, System.currentTimeMillis())) }

    suspend fun firstDay(): LocalDate? = withContext(Dispatchers.IO) { dao.firstDay()?.let { LocalDate.parse(it) } }
    suspend fun lastScored(): LocalDate? = withContext(Dispatchers.IO) { dao.lastScored()?.let { LocalDate.parse(it) } }

    suspend fun scores(from: LocalDate, to: LocalDate): List<DailyScore> = withContext(Dispatchers.IO) {
        dao.scores(from.toString(), to.toString()).mapNotNull { decodeScore(it.json) }
    }

    suspend fun putScores(list: List<DailyScore>) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        dao.upsertScores(list.map { ScoreRow(it.date.toString(), com.deb.pulse.data.Codec.encodeScores(listOf(it)), now) })
    }

    /** The newest [n] days of scores, oldest first (Today and the trends read this). */
    fun latestScores(n: Int = 90): Flow<List<DailyScore>> = dao.latestScores(n).map { rows -> rows.mapNotNull { decodeScore(it.json) } }

    fun latestTimelines(n: Int): Flow<Map<LocalDate, DayTimeline>> =
        dao.latestTimelines(n).map { rows -> rows.flatMap { com.deb.pulse.data.TimelineCodec.decode(it.json).values }.associateBy { it.date } }

    suspend fun timelines(from: LocalDate, to: LocalDate): Map<LocalDate, DayTimeline> = withContext(Dispatchers.IO) {
        dao.timelines(from.toString(), to.toString()).flatMap { com.deb.pulse.data.TimelineCodec.decode(it.json).values }.associateBy { it.date }
    }

    suspend fun putTimelines(list: Collection<DayTimeline>) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        dao.upsertTimelines(list.map { TimelineRow(it.date.toString(), com.deb.pulse.data.TimelineCodec.encode(mapOf(it.date to it)), now) })
    }

    suspend fun stats(): StoreStats = withContext(Dispatchers.IO) {
        StoreStats(dao.dayCount(), dao.scoreCount(), dao.rawCount(),
            listOfNotNull(dao.firstRaw(), dao.firstDay()).minOrNull()?.let { LocalDate.parse(it) })
    }

    private fun decodeScore(json: String): DailyScore? = runCatching { com.deb.pulse.data.Codec.decodeScores(json).firstOrNull() }.getOrNull()

    /**
     * One-time, non-destructive import of what v0.7 / v0.8.1 kept in files and DataStore (inputs_cache_v3.json, the
     * scores JSON, timeline_v1.json). The old files are left in place. Demo data is never imported.
     */
    suspend fun importLegacy(): Boolean {
        if (get(K_IMPORTED) == "1") return false
        val inputs = runCatching { com.deb.pulse.data.InputsStore(ctx).load() }.getOrNull()
        if (inputs != null) {
            if (inputs.days.isNotEmpty()) putHcDays(inputs.days.values.toList())
            put(K_SOURCES, inputs.sourceApps.joinToString("\n"))
            put(com.deb.pulse.data.sync.SyncEngine.K_STRAIN_PROFILE, inputs.profileKey)
        }
        val st = com.deb.pulse.data.Stores(ctx)
        val demo = runCatching { st.currentSettings().demoMode }.getOrDefault(false)
        if (!demo) {
            val legacy = runCatching { st.legacyScores() }.getOrDefault(emptyList())
            if (legacy.isNotEmpty()) putScores(legacy)
            val tl = runCatching { com.deb.pulse.data.TimelineStore.legacyFile(ctx).takeIf { it.exists() }?.readText()?.let { com.deb.pulse.data.TimelineCodec.decode(it) } }
                .getOrNull().orEmpty().values.filter { it.source != "demo" }
            if (tl.isNotEmpty()) putTimelines(tl)
        }
        put(K_IMPORTED, "1")
        return true
    }

    companion object {
        const val K_IMPORTED = "legacy.v081.imported"
        const val K_SOURCES = "hc.sources"
    }
}
