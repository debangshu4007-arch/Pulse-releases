package com.deb.pulse.data.sync

import com.deb.pulse.data.store.RawCodec
import com.deb.pulse.data.store.RawKind
import com.deb.pulse.diag.CallResult
import com.deb.pulse.diag.DataType
import com.deb.pulse.diag.HangGuard
import com.deb.pulse.diag.ReadPlanner
import com.deb.pulse.diag.ReadState
import com.deb.pulse.diag.ReadTask
import com.deb.pulse.diag.StatusAggregator
import com.deb.pulse.diag.TypeStatus
import com.deb.pulse.score.CachedDay
import com.deb.pulse.score.DayBuilder
import com.deb.pulse.score.Incremental
import com.deb.pulse.score.Kind
import com.deb.pulse.score.PhaseData
import com.deb.pulse.score.StrainCalculator
import com.deb.pulse.score.Timed
import com.deb.pulse.score.UserProfile
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * v0.8.2: the Health Connect half of a sync, as pure Kotlin so it is tested against a fake Health Connect and an
 * in-memory store (no Android imports).
 *
 * Health Connect is only a way in: everything it returns is written to the local store ([LocalStore], Room on the
 * phone) per data kind and day, and scores are rebuilt from the store. A sync reads only what can have changed:
 * - **changes tokens** (one per record-type group, Health Connect getChanges): the days whose records were inserted or
 *   updated since the last sync, however old (Google Health writes late, in batches);
 * - the last [REREAD_DAYS] days always (overlap window, also covers a token that expired or failed);
 * - days in the window that have no stored row yet (first sync: [READ_DAYS] days; after an upgrade: the days v0.8.1
 *   never stored raw);
 * - one older [BACKFILL_CHUNK] per sync, going back as far as Health Connect has data (stops after
 *   [EMPTY_CHUNKS_TO_STOP] empty chunks or [MAX_HISTORY_DAYS]).
 * Reads stay sequential with the per-call timeout, retry and hang guard of v0.3; minute heart rate is read per day and
 * budgeted (v0.2: 1-minute reads over long ranges jam Health Connect). Only days whose stored rows actually changed
 * are rebuilt and passed on for rescoring.
 */
class SyncEngine(
    private val hc: HcSource,
    private val store: LocalStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    companion object {
        /** Window kept fully read (90 displayed + 30 baseline), as before v0.8.2. */
        const val READ_DAYS = 120
        const val REREAD_DAYS = Incremental.REREAD_DAYS
        const val FIRST_CHUNK = Incremental.FIRST_CHUNK
        const val BACKFILL_CHUNK = 30
        const val EMPTY_CHUNKS_TO_STOP = 2
        const val MAX_HISTORY_DAYS = 3650
        /** A deletion carries no time, so the newest days are re-read. */
        const val DELETION_DAYS = 7
        /** Fallback when a changes token is missing or expired: re-read from the last good sync minus this. */
        const val OVERLAP_DAYS = 2
        /** Minute-HR reads for days whose heart rate changed (on top of [ReadPlanner.RAW_HR_BACKFILL_PER_REFRESH]). */
        const val HR_CHANGED_BUDGET = 10
        /** Weight is cheap; re-read this many days each sync once the window is in. */
        const val WEIGHT_DAYS = 14

        const val K_OLDEST = "hc.oldest"
        const val K_DIRTY = "hc.dirty"
        const val K_LAST_OK = "hc.lastOk"
        const val K_BACKFILL_DONE = "hc.backfillDone"
        const val K_EMPTY_CHUNKS = "hc.emptyChunks"
        const val K_STRAIN_PROFILE = "hc.strainProfile"
        fun tokenKey(g: TokenGroup) = "hc.tok.${g.name}"

        fun kindOf(k: RawKind): Kind? = when (k) {
            RawKind.SLEEP -> Kind.SLEEP; RawKind.RHR -> Kind.RHR; RawKind.HRV -> Kind.HRV; RawKind.RESP -> Kind.RESP
            RawKind.SPO2 -> Kind.SPO2; RawKind.EXERCISE -> Kind.EXERCISE; RawKind.STEPS -> Kind.AGG
            RawKind.HR_DAILY -> Kind.HR_DAILY; RawKind.HR -> Kind.HR; RawKind.WEIGHT -> null
        }

        fun strainProfileKey(p: UserProfile) = "${p.age}-${p.sex}"

        /** Contiguous runs (gaps of up to [gap] days are filled), newest run first; the newest [first] days form their own phase. */
        fun phases(days: Set<LocalDate>, first: Int = FIRST_CHUNK, gap: Int = 2): List<List<LocalDate>> {
            if (days.isEmpty()) return emptyList()
            val sorted = days.sorted()
            val runs = mutableListOf<MutableList<LocalDate>>()
            for (d in sorted) {
                val cur = runs.lastOrNull()
                if (cur != null && !d.isAfter(cur.last().plusDays(gap.toLong() + 1))) {
                    var x = cur.last().plusDays(1)
                    while (x.isBefore(d)) { cur += x; x = x.plusDays(1) }
                    cur += d
                } else runs += mutableListOf(d)
            }
            val out = mutableListOf<List<LocalDate>>()
            val newest = runs.removeAt(runs.size - 1)
            if (newest.size > first) { out += newest.takeLast(first); out += newest.dropLast(first) } else out += newest
            out += runs.reversed()
            return out
        }
    }

    data class Progress(val phase: Int, val phases: Int, val type: DataType, val statuses: Map<DataType, TypeStatus>)

    data class Result(
        val statuses: Map<DataType, TypeStatus>,
        /** Days whose stored inputs changed (rebuilt). */
        val changed: Set<LocalDate>,
        val daysRead: Int,
        val stopReason: String?,
        val origins: Set<String>,
        val firstRun: Boolean,
        val firstDataAt: Long?,
        val dirtyLeft: Int,
        val backfillDone: Boolean,
        val oldest: LocalDate,
    )

    private fun dates(a: LocalDate, b: LocalDate): List<LocalDate> =
        if (b.isBefore(a)) emptyList() else generateSequence(a) { it.plusDays(1) }.takeWhile { !it.isAfter(b) }.toList()

    suspend fun run(
        today: LocalDate, zone: ZoneId, granted: Set<String>?, profile: UserProfile,
        onProgress: (Progress) -> Unit = {},
        onChanged: suspend (Set<LocalDate>) -> Unit = {},
    ): Result {
        val oldestStored = store.get(K_OLDEST)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val windowFirst = today.minusDays(READ_DAYS.toLong() - 1)
        val first = minOf(oldestStored ?: windowFirst, windowFirst)
        val window = dates(first, today)
        val dirty = loadDirty()
        val rawTypes = DataType.entries.filter { it != DataType.HEART_RATE }

        // Which days already have a stored row, per kind.
        val have = DataType.entries.associateWith { store.rawDays(RawKind.of(it), first, today) }
        val firstRun = have.values.all { it.isEmpty() }
        val allChanged = mutableSetOf<LocalDate>()

        // Profile change: strain depends on age and sex; recompute it from stored minute HR (no Health Connect read).
        val pk = strainProfileKey(profile)
        if (store.get(K_STRAIN_PROFILE).let { it != null && it != pk }) {
            val hrDays = store.rawDays(RawKind.HR, LocalDate.of(2000, 1, 1), today)
            if (hrDays.isNotEmpty()) allChanged += rebuild(hrDays, today, zone, profile)
            allChanged += store.hcDays(LocalDate.of(2000, 1, 1), today).keys
        }
        store.put(K_STRAIN_PROFILE, pk)

        // 1. Changes since the last sync (tokens are taken before any read, so writes during this sync show up next time).
        val lastOk = store.get(K_LAST_OK)?.toLongOrNull()
        var changeTimeouts = 0
        for (g in TokenGroup.entries) {
            val tok = store.get(tokenKey(g))
            if (tok == null) {
                if (changeTimeouts < 2) hc.changesToken(g)?.let { store.put(tokenKey(g), it) }
                continue
            }
            // Two timed-out change calls = Health Connect isn't answering: don't spend 16 s per group, fall back to the overlap.
            val b = if (changeTimeouts >= 2) ChangeBatch(false, timedOut = true) else hc.changes(g, tok, zone)
            if (b.timedOut) changeTimeouts++
            if (b.ok && !b.expired) {
                val days = b.days.filter { !it.isBefore(first) && !it.isAfter(today) }
                g.types.forEach { t -> dirty.getOrPut(t) { mutableSetOf() } += days }
                if (b.deletions > 0) g.types.forEach { t -> dirty.getOrPut(t) { mutableSetOf() } += dates(today.minusDays(DELETION_DAYS - 1L), today) }
                b.next?.let { store.put(tokenKey(g), it) }
            } else {
                val from = lastOk?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().minusDays(OVERLAP_DAYS.toLong()) }?.let { maxOf(it, first) }
                    ?: today.minusDays(REREAD_DAYS - 1L)
                g.types.forEach { t -> dirty.getOrPut(t) { mutableSetOf() } += dates(from, today) }
                if (b.expired) hc.changesToken(g)?.let { store.put(tokenKey(g), it) }
            }
        }

        // 2. Overlap window + never-read days.
        val reread = dates(today.minusDays(REREAD_DAYS - 1L), today)
        for (t in rawTypes) {
            val s = dirty.getOrPut(t) { mutableSetOf() }
            s += reread
            s += window.filter { it !in have.getValue(t) }
        }
        val hrChanged = dirty[DataType.HEART_RATE].orEmpty().filter { !it.isBefore(first) }.toSet()
        val needsRawHr = (hrChanged + window.filter { it !in have.getValue(DataType.HEART_RATE) }).toMutableSet()

        // 3. Backfill one older chunk once the window is in (as far back as Health Connect has data).
        var chunk: List<LocalDate> = emptyList()
        val windowMissing = rawTypes.any { t -> window.any { it !in have.getValue(t) } }
        if (!windowMissing && store.get(K_BACKFILL_DONE) != "1") {
            val to = first.minusDays(1)
            val from = first.minusDays(BACKFILL_CHUNK.toLong())
            if (to.isBefore(today.minusDays(MAX_HISTORY_DAYS.toLong()))) store.put(K_BACKFILL_DONE, "1")
            else {
                chunk = dates(from, to)
                for (t in rawTypes) dirty.getOrPut(t) { mutableSetOf() } += chunk
            }
        }

        // 4. Read, phase by phase, newest first.
        val union = rawTypes.flatMap { dirty[it].orEmpty() }.filter { !it.isAfter(today) }.toSet()
        val phases = phases(union)
        val statuses = mutableMapOf<DataType, TypeStatus>()
        val guard = HangGuard()
        var stopReason: String? = null
        var daysRead = 0
        val origins = mutableSetOf<String>()
        var firstDataAt: Long? = null
        val hrBudgetExtra = hrChanged.size.coerceAtMost(HR_CHANGED_BUDGET)
        for ((pi, days) in phases.withIndex()) {
            val data = PhaseData()
            val budget = if (pi == 0) days.size else ReadPlanner.RAW_HR_BACKFILL_PER_REFRESH + hrBudgetExtra
            val tasks = ReadPlanner.plan(days, today, needsRawHr.filter { it in days }.toSet(), budget).filter { task ->
                task.type == DataType.HEART_RATE || dates(task.first, task.last).any { it in dirty[task.type].orEmpty() }
            }
            daysRead += days.size
            val stored = store.rawRows(days.first().minusDays(1), days.last())
            for (task in tasks) {
                val t = task.type
                if (stopReason != null) {
                    if (t !in statuses) statuses[t] = TypeStatus(t, ReadState.SKIPPED, message = stopReason)
                    continue
                }
                onProgress(Progress(pi + 1, phases.size, t, statuses.toMap()))
                val r = hc.read(task, zone, data, granted)
                statuses[t] = StatusAggregator.add(statuses[t], t, r)
                guard.record(t, r)
                if (r.state == ReadState.QUOTA) stopReason = "stopped early: Health Connect read limit reached"
                else if (guard.tripped) stopReason = "stopped early: Health Connect stopped answering"
                origins += r.origins
                if (r.state != ReadState.OK && r.state != ReadState.EMPTY) continue
                if (firstDataAt == null && r.records > 0) firstDataAt = now()
                val taskDays = dates(task.first, task.last)
                val kind = RawKind.of(t)
                val rows = RawCodec.rowsFor(t, taskDays, data, zone)
                val changed = rows.filter { (d, json) -> stored[kind to d] != json }.keys
                if (rows.isNotEmpty()) store.putRaw(rows.mapKeys { kind to it.key }, now())
                dirty[t]?.removeAll(rows.keys)
                if (t == DataType.HEART_RATE) needsRawHr -= rows.keys
                if (changed.isNotEmpty()) {
                    val rebuilt = rebuild(changed, today, zone, profile)
                    allChanged += rebuilt
                    onChanged(rebuilt)
                }
                saveDirty(dirty)
            }
        }

        // 4b. Minute heart rate for older days that still have none (strain backfill), a few per sync, newest first.
        val hrLeft = needsRawHr.filter { d -> phases.none { d in it } }.sortedDescending()
            .take(ReadPlanner.RAW_HR_BACKFILL_PER_REFRESH + hrBudgetExtra)
        for (d in hrLeft) {
            if (stopReason != null) break
            val t = DataType.HEART_RATE
            onProgress(Progress(phases.size, phases.size, t, statuses.toMap()))
            val data = PhaseData()
            val r = hc.read(ReadTask(t, d, d), zone, data, granted)
            statuses[t] = StatusAggregator.add(statuses[t], t, r)
            guard.record(t, r)
            if (r.state == ReadState.QUOTA) stopReason = "stopped early: Health Connect read limit reached"
            else if (guard.tripped) stopReason = "stopped early: Health Connect stopped answering"
            origins += r.origins
            if (r.state != ReadState.OK && r.state != ReadState.EMPTY) continue
            val rows = RawCodec.rowsFor(t, listOf(d), data, zone)
            val old = store.rawRows(d, d)[RawKind.HR to d]
            if (rows.isNotEmpty()) store.putRaw(rows.mapKeys { RawKind.HR to it.key }, now())
            needsRawHr -= rows.keys; dirty[t]?.removeAll(rows.keys)
            if (rows[d] != null && rows[d] != old) { val rb = rebuild(setOf(d), today, zone, profile); allChanged += rb; onChanged(rb) }
        }

        // 5. Bodyweight (optional permission; not scored yet, stored for later).
        if (stopReason == null) runCatching {
            val haveW = store.rawDays(RawKind.WEIGHT, first, today)
            val wFrom = if (haveW.isEmpty()) first else today.minusDays(WEIGHT_DAYS - 1L)
            hc.readWeight(wFrom, today, zone)?.let { list ->
                val g = list.groupBy { it.time.atZone(zone).toLocalDate() }
                store.putRaw(dates(wFrom, today).associate { (RawKind.WEIGHT to it) to RawCodec.encodeTimed(g[it].orEmpty()) }, now())
            }
        }

        // 6. Backfill bookkeeping.
        var oldest = first
        var backfillDone = store.get(K_BACKFILL_DONE) == "1"
        if (chunk.isNotEmpty() && rawTypes.all { t -> chunk.none { it in dirty[t].orEmpty() } }) {
            oldest = chunk.first()
            store.put(K_OLDEST, oldest.toString())
            val rows = store.rawRows(chunk.first(), chunk.last())
            val any = rows.any { (k, v) -> k.second in chunk && RawCodec.hasData(k.first, v) }
            val empties = if (any) 0 else (store.get(K_EMPTY_CHUNKS)?.toIntOrNull() ?: 0) + 1
            store.put(K_EMPTY_CHUNKS, empties.toString())
            if (empties >= EMPTY_CHUNKS_TO_STOP) { store.put(K_BACKFILL_DONE, "1"); backfillDone = true }
        } else if (oldestStored == null && rawTypes.all { t -> window.none { it in dirty[t].orEmpty() } }) {
            store.put(K_OLDEST, first.toString())
        }
        saveDirty(dirty)
        val failed = statuses.values.any { !it.answered && it.state != ReadState.NO_PERMISSION }
        if (stopReason == null && !failed) store.put(K_LAST_OK, now().toString())
        return Result(statuses, allChanged, daysRead, stopReason, origins, firstRun, firstDataAt,
            dirty.values.sumOf { it.size }, backfillDone, oldest)
    }

    /**
     * Rebuilds the stored daily inputs for [days] (and the day after each: its night and estimated resting HR use the
     * previous day's rows) from the stored rows alone. Kinds without a row keep their stored value (an upgrade from
     * v0.8.1 keeps its imported days until they are read again). Returns the days rebuilt.
     */
    suspend fun rebuild(days: Set<LocalDate>, today: LocalDate, zone: ZoneId, profile: UserProfile): Set<LocalDate> {
        if (days.isEmpty()) return emptySet()
        val affected = (days + days.map { it.plusDays(1) }).filter { !it.isAfter(today) }.toSortedSet()
        val out = mutableSetOf<LocalDate>()
        // Chunks keep memory bounded when a profile change rebuilds years of days.
        for (part in affected.toList().chunked(62)) {
            val from = part.first(); val to = part.last()
            val rows = store.rawRows(from.minusDays(1), to)
            val p = RawCodec.toPhase(rows)
            val built = DayBuilder.build(from, to, zone, p).associateBy { it.date }
            val old = store.hcDays(from.minusDays(14), to)
            var lastRhr: Double? = old.filterKeys { it.isBefore(from) }.toSortedMap().values.lastOrNull { it.inputs.restingHr != null }?.inputs?.restingHr
            val save = mutableListOf<CachedDay>()
            for (d in dates(from, to)) {
                val prev = old[d]
                val b = built[d]
                if (d !in part || b == null) { prev?.inputs?.restingHr?.let { lastRhr = it }; continue }
                val done = RawKind.entries.filter { (it to d) in rows }.mapNotNull { kindOf(it) }.toSet()
                if (done.isEmpty()) { prev?.inputs?.restingHr?.let { lastRhr = it }; continue }
                val hrDone = Kind.HR in done
                val m = Incremental.mergeDay(prev?.inputs, b, done - Kind.HR, hrDone)
                val rhr = m.inputs.restingHr ?: lastRhr
                m.inputs.restingHr?.let { lastRhr = it }
                val strain = if (hrDone) StrainCalculator.compute(b.hrSamples, rhr, profile) else m.inputs.strain
                save += CachedDay(m.inputs.copy(hrSamples = emptyList(), strain = strain), m.complete)
                out += d
            }
            if (save.isNotEmpty()) store.putHcDays(save)
        }
        return out
    }

    private suspend fun loadDirty(): MutableMap<DataType, MutableSet<LocalDate>> {
        val s = store.get(K_DIRTY) ?: return mutableMapOf()
        return runCatching {
            val o = JSONObject(s)
            o.keys().asSequence().mapNotNull { k ->
                val t = runCatching { DataType.valueOf(k) }.getOrNull() ?: return@mapNotNull null
                val a = o.getJSONArray(k)
                t to (0 until a.length()).mapNotNull { runCatching { LocalDate.parse(a.getString(it)) }.getOrNull() }.toMutableSet()
            }.toMap().toMutableMap()
        }.getOrDefault(mutableMapOf())
    }

    private suspend fun saveDirty(d: Map<DataType, Set<LocalDate>>) {
        val o = JSONObject()
        d.forEach { (t, s) -> if (s.isNotEmpty()) o.put(t.name, JSONArray(s.sorted().map { it.toString() })) }
        store.put(K_DIRTY, o.toString())
    }
}

/** Health Connect record-type groups with one changes token each (heart rate covers raw and daily aggregates). */
enum class TokenGroup(val types: List<DataType>) {
    SLEEP(listOf(DataType.SLEEP)),
    RESTING_HR(listOf(DataType.RESTING_HR)),
    HEART_RATE(listOf(DataType.HEART_RATE, DataType.HEART_RATE_DAILY)),
    STEPS(listOf(DataType.STEPS)),
    HRV(listOf(DataType.HRV)),
    RESPIRATORY(listOf(DataType.RESPIRATORY)),
    SPO2(listOf(DataType.SPO2)),
    EXERCISE(listOf(DataType.EXERCISE)),
}

/** Result of draining one changes token: the days touched by inserts/updates, the deletions count and the next token. */
data class ChangeBatch(
    val ok: Boolean,
    val days: Set<LocalDate> = emptySet(),
    val deletions: Int = 0,
    val next: String? = null,
    val expired: Boolean = false,
    val message: String? = null,
    val timedOut: Boolean = false,
)

/** What the sync needs from Health Connect ([com.deb.pulse.data.HealthConnectRepository] on the phone, a fake in tests). */
interface HcSource {
    suspend fun read(task: ReadTask, zone: ZoneId, p: PhaseData, granted: Set<String>?): CallResult
    /** A fresh changes token for [g], or null when Health Connect didn't answer / has no permission. */
    suspend fun changesToken(g: TokenGroup): String?
    suspend fun changes(g: TokenGroup, token: String, zone: ZoneId): ChangeBatch
    /** Bodyweight records for civil days [from]..[to]; null = not granted or failed. */
    suspend fun readWeight(from: LocalDate, to: LocalDate, zone: ZoneId): List<Timed>? = null
}

/** The local store as the sync sees it ([com.deb.pulse.data.store.HealthStore] on the phone, in-memory in tests). */
interface LocalStore {
    suspend fun rawRows(from: LocalDate, to: LocalDate): Map<Pair<RawKind, LocalDate>, String>
    suspend fun rawDays(kind: RawKind, from: LocalDate, to: LocalDate): Set<LocalDate>
    suspend fun putRaw(rows: Map<Pair<RawKind, LocalDate>, String>, at: Long)
    suspend fun hcDays(from: LocalDate, to: LocalDate): Map<LocalDate, CachedDay>
    suspend fun putHcDays(days: List<CachedDay>)
    suspend fun get(key: String): String?
    suspend fun put(key: String, value: String)
}

/** Which days to rescore after a sync (pure): from the oldest changed day; everything when the scoring setup changed. */
object Rescore {
    /** A day's score uses the [com.deb.pulse.score.RecoveryCalculator.BASELINE_WINDOW] days before it, so they are loaded too. */
    const val HISTORY = 31

    fun from(changed: Set<LocalDate>, today: LocalDate, setupChanged: Boolean, firstStored: LocalDate?, lastScored: LocalDate?): LocalDate? {
        if (setupChanged || lastScored == null) return listOfNotNull(firstStored, changed.minOrNull(), today).min()
        val c = changed.filter { !it.isAfter(today) }.toMutableSet()
        // A new day began since the last scoring: the days after it need scores even when nothing was read.
        if (lastScored.isBefore(today)) c += minOf(lastScored.plusDays(1), today)
        return c.minOrNull()
    }

    fun days(from: LocalDate, today: LocalDate): List<LocalDate> =
        generateSequence(from.minusDays(HISTORY.toLong())) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.toList()
}
