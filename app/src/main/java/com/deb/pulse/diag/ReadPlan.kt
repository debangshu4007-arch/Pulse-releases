package com.deb.pulse.diag

import java.time.Instant
import java.time.LocalDate

/**
 * Pure-Kotlin read planning and per-type status bookkeeping (no Android imports, unit-tested).
 *
 * Since v0.3 every Health Connect call runs on its own, one after another, in priority order, with its own
 * timeout and one retry. Each call's outcome is recorded per data type so the app can say exactly what
 * happened ("sleep: ok, 6 records, newest 07:12 from com.fitbit.FitbitMobile"; "heart rate: timed out twice").
 */
enum class DataType(val label: String) {
    SLEEP("Sleep"),
    RESTING_HR("Resting heart rate"),
    HEART_RATE("Heart rate (raw, for strain)"),
    HEART_RATE_DAILY("Heart rate (daily avg/min/max)"),
    STEPS("Steps & calories"),
    HRV("HRV (RMSSD)"),
    RESPIRATORY("Breathing rate"),
    SPO2("SpO2"),
    EXERCISE("Exercise sessions"),
}

enum class ReadState(val short: String) {
    OK("OK"),
    EMPTY("EMPTY"),
    PARTIAL("PARTIAL"),
    TIMEOUT("TIMEOUT"),
    NO_PERMISSION("NO PERMISSION"),
    SECURITY("SECURITY ERROR"),
    QUOTA("QUOTA"),
    ERROR("ERROR"),
    SKIPPED("SKIPPED"),
    PENDING("READING"),
}

/** Outcome of one Health Connect call (after its retry, if any). */
data class CallResult(
    val state: ReadState,
    val records: Int = 0,
    val newest: Instant? = null,
    val origins: Set<String> = emptySet(),
    val ms: Long = 0,
    val attempts: Int = 1,
    val message: String? = null,
)

/** Everything known about one data type after a refresh (all its calls combined). */
data class TypeStatus(
    val type: DataType,
    val state: ReadState,
    val records: Int = 0,
    val newest: Instant? = null,
    val origins: Set<String> = emptySet(),
    val ms: Long = 0,
    val calls: Int = 0,
    val failedCalls: Int = 0,
    val attempts: Int = 0,
    val message: String? = null,
) {
    /** The read finished and its answer can be trusted (data or a genuine "nothing there"). */
    val answered: Boolean get() = state == ReadState.OK || state == ReadState.EMPTY || state == ReadState.PARTIAL
    val hasData: Boolean get() = records > 0
}

object StatusAggregator {
    private val failures = setOf(ReadState.TIMEOUT, ReadState.SECURITY, ReadState.QUOTA, ReadState.ERROR, ReadState.SKIPPED, ReadState.NO_PERMISSION)
    /** Worst-first order used when every call of a type failed. */
    private val failureRank = listOf(ReadState.NO_PERMISSION, ReadState.SECURITY, ReadState.QUOTA, ReadState.TIMEOUT, ReadState.ERROR, ReadState.SKIPPED)

    /** Adds one call's outcome to the running status of its type. */
    fun add(prev: TypeStatus?, type: DataType, r: CallResult): TypeStatus {
        val p = prev ?: TypeStatus(type, ReadState.PENDING)
        val calls = p.calls + 1
        val failed = p.failedCalls + if (r.state in failures) 1 else 0
        val records = p.records + r.records
        val newest = listOfNotNull(p.newest, r.newest).maxOrNull()
        val okCalls = calls - failed
        val state = when {
            failed == 0 -> if (records > 0) ReadState.OK else ReadState.EMPTY
            okCalls == 0 -> worst(p.state.takeIf { it in failures }, r.state)
            else -> ReadState.PARTIAL
        }
        val message = r.message?.takeIf { r.state in failures } ?: p.message
        return TypeStatus(type, state, records, newest, p.origins + r.origins, p.ms + r.ms, calls, failed, p.attempts + r.attempts, message)
    }

    private fun worst(a: ReadState?, b: ReadState): ReadState {
        if (a == null) return b
        return if (failureRank.indexOf(a) <= failureRank.indexOf(b)) a else b
    }

    /** Statuses for every type, in display order; types never attempted are SKIPPED. */
    fun complete(map: Map<DataType, TypeStatus>, skippedReason: String = "not read this refresh"): List<TypeStatus> =
        DataType.entries.map { map[it] ?: TypeStatus(it, ReadState.SKIPPED, message = skippedReason) }
}

/** One Health Connect call to make: [type] for wake-up days [first]..[last]. */
data class ReadTask(val type: DataType, val first: LocalDate, val last: LocalDate) {
    val days: Long get() = java.time.temporal.ChronoUnit.DAYS.between(first, last) + 1
}

object ReadPlanner {
    /** Raw heart rate is always read for today and yesterday (strain + last night's estimated resting HR). */
    const val RAW_HR_RECENT_DAYS = 2
    /** Older days missing strain get raw heart rate filled in a few at a time, newest first. */
    const val RAW_HR_BACKFILL_PER_REFRESH = 5
    /** Daily heart-rate aggregates: at most this many days (= buckets) per call. */
    const val HR_DAILY_CHUNK = 14
    /** Steps/calories daily aggregates per call. */
    const val STEPS_CHUNK = 31

    /**
     * Ordered tasks for one phase of days ([days] ascending). Priority: sleep → resting HR → raw HR for the
     * newest days → daily HR aggregates → steps → HRV / breathing / SpO2 / exercise → raw HR backfill.
     * [needsRawHr] = older days in this phase whose strain is missing (backfilled, max [backfillBudget]).
     */
    fun plan(
        days: List<LocalDate>,
        today: LocalDate,
        needsRawHr: Set<LocalDate> = emptySet(),
        backfillBudget: Int = RAW_HR_BACKFILL_PER_REFRESH,
    ): List<ReadTask> {
        if (days.isEmpty()) return emptyList()
        val sorted = days.sorted()
        val first = sorted.first(); val last = sorted.last()
        val out = mutableListOf<ReadTask>()
        out += ReadTask(DataType.SLEEP, first, last)
        out += ReadTask(DataType.RESTING_HR, first, last)
        val recentFrom = today.minusDays(RAW_HR_RECENT_DAYS.toLong() - 1)
        val recent = sorted.filter { !it.isBefore(recentFrom) && !it.isAfter(today) }.sortedDescending()
        recent.forEach { out += ReadTask(DataType.HEART_RATE, it, it) }
        out += chunks(sorted, HR_DAILY_CHUNK).map { ReadTask(DataType.HEART_RATE_DAILY, it.first(), it.last()) }
        out += chunks(sorted, STEPS_CHUNK).map { ReadTask(DataType.STEPS, it.first(), it.last()) }
        out += ReadTask(DataType.HRV, first, last)
        out += ReadTask(DataType.RESPIRATORY, first, last)
        out += ReadTask(DataType.SPO2, first, last)
        out += ReadTask(DataType.EXERCISE, first, last)
        sorted.filter { it in needsRawHr && it !in recent }.sortedDescending().take(backfillBudget.coerceAtLeast(0))
            .forEach { out += ReadTask(DataType.HEART_RATE, it, it) }
        return out
    }

    /** Contiguous chunks of at most [size] days, newest chunk first. */
    fun chunks(sortedDays: List<LocalDate>, size: Int): List<List<LocalDate>> =
        sortedDays.reversed().chunked(size).map { it.reversed() }
}

/**
 * Stops wasting time on a provider that has stopped answering: after [limit] consecutive types whose calls all
 * timed out, the rest of the refresh is skipped (and reported as such).
 */
class HangGuard(private val limit: Int = 3) {
    private var consecutive = 0
    private var lastType: DataType? = null
    val tripped: Boolean get() = consecutive >= limit

    fun record(type: DataType, r: CallResult) {
        if (r.state == ReadState.TIMEOUT) {
            if (type != lastType) consecutive++
        } else consecutive = 0
        lastType = type
    }
}

/** Exception → read state. Pure so it can be tested; Android-only error codes are passed in as flags. */
object ErrorClassifier {
    fun classify(e: Throwable, platformRateLimit: Boolean = false, platformSecurity: Boolean = false): ReadState {
        if (platformRateLimit) return ReadState.QUOTA
        if (platformSecurity) return ReadState.SECURITY
        var c: Throwable? = e
        while (c != null) {
            if (c is SecurityException) return ReadState.SECURITY
            val msg = c.message?.lowercase().orEmpty()
            if ("rate limit" in msg || "quota" in msg) return ReadState.QUOTA
            if ("permission" in msg && ("denied" in msg || "not granted" in msg || "missing" in msg)) return ReadState.SECURITY
            c = c.cause
        }
        return ReadState.ERROR
    }

    fun message(e: Throwable): String {
        val root = generateSequence(e) { it.cause }.last()
        val name = root.javaClass.simpleName.ifEmpty { root.javaClass.name }
        return "$name: ${root.message ?: "(no message)"}".take(240)
    }
}
