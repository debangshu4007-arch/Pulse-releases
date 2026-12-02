package com.deb.pulse.sources

import java.time.Instant
import java.time.LocalDate

/** What one origin supplied for one metric on one day (input to [SourceResolver.pick]). */
data class OriginDay(
    val origin: String,
    /** How much data: asleep minutes, sample count, step total… Comparable only within one metric and day. */
    val completeness: Double,
    val newest: Instant? = null,
)

/** A time span from one origin (exercise session, count record) with its payload. */
data class Span<T>(val origin: String, val start: Instant, val end: Instant, val value: T) {
    val ms: Long get() = maxOf(0L, end.toEpochMilli() - start.toEpochMilli())
}

/** User choice per metric (Devices & sources): null = Auto. */
data class SourceOverrides(val byMetric: Map<SourceMetric, String> = emptyMap()) {
    operator fun get(m: SourceMetric): String? = byMetric[m]
    fun with(m: SourceMetric, origin: String?): SourceOverrides =
        SourceOverrides(if (origin == null) byMetric - m else byMetric + (m to origin))
}

/**
 * v1.1 overlap resolution across Health Connect origins (pure; unit-tested). Rules, per metric and day:
 * 1. A user override wins when that origin has data that day (otherwise the day falls back to Auto).
 * 2. Origins with only a sliver of data (< [MEANINGFUL] of the best origin's amount) are not candidates, so a
 *    20-minute nap from a ring never beats a full night from a band.
 * 3. Auto: the device-native origin for the metric ([SourceCatalog.rank]: sleep wearable for sleep/HRV, scale for
 *    weight, watch/band for steps…), then the most complete data, then the most recent, then the name (stable).
 * Values from different origins are never added together: daily totals come from one origin, sessions and count
 * records are de-duplicated by time overlap ([dedupeSessions], [dedupeCounts]).
 */
object SourceResolver {
    const val MEANINGFUL = 0.5
    /** Two sessions from different origins are the same activity when they overlap this much of the shorter one. */
    const val SESSION_OVERLAP = 0.5

    /**
     * Completeness of point readings (RHR, HRV, SpO2, weight…): apps write one a night or one every 5 minutes, so the
     * count says little. Presence (1) plus a small bonus per reading keeps every origin a candidate and lets the count
     * break ties only.
     */
    fun pointCompleteness(n: Int): Double = if (n <= 0) 0.0 else 1.0 + minOf(n, 200) / 1000.0

    fun pick(metric: SourceMetric, candidates: List<OriginDay>, override: String? = null, rank: (SourceMetric, String) -> Int = SourceCatalog::rank): String? {
        val withData = candidates.filter { it.completeness > 0 }
        if (withData.isEmpty()) return candidates.firstOrNull()?.origin
        if (override != null && withData.any { it.origin == override }) return override
        val best = withData.maxOf { it.completeness }
        return withData.filter { it.completeness >= best * MEANINGFUL }
            .sortedWith(compareByDescending<OriginDay> { rank(metric, it.origin) }
                .thenByDescending { it.completeness }
                .thenByDescending { it.newest ?: Instant.EPOCH }
                .thenBy { it.origin })
            .first().origin
    }

    /**
     * Keeps, for each day, only the items of the origin [pick] chose. [completeness] measures one origin's items for a day.
     * Returns the kept items and the origin chosen per day.
     */
    fun <T> perDay(
        metric: SourceMetric, items: List<T>, day: (T) -> LocalDate, origin: (T) -> String,
        completeness: (List<T>) -> Double, time: (T) -> Instant, override: String? = null,
        rank: (SourceMetric, String) -> Int = SourceCatalog::rank,
    ): Pair<List<T>, Map<LocalDate, String>> {
        val chosen = mutableMapOf<LocalDate, String>()
        val out = mutableListOf<T>()
        for ((d, list) in items.groupBy(day)) {
            val byOrigin = list.groupBy(origin)
            if (byOrigin.size == 1) { chosen[d] = byOrigin.keys.first(); out += list; continue }
            val o = pick(metric, byOrigin.map { (k, v) -> OriginDay(k, completeness(v), v.maxOfOrNull(time)) }, override, rank) ?: continue
            chosen[d] = o
            out += byOrigin.getValue(o)
        }
        return out to chosen
    }

    /**
     * Sessions (exercise) from several origins: the same activity recorded by two apps is kept once (the better
     * origin's copy). Overlapping sessions of one origin are all kept (that origin meant them). Order: override origin,
     * then device-native rank, then longer, then earlier start.
     */
    fun <T> dedupeSessions(
        metric: SourceMetric, spans: List<Span<T>>, override: String? = null,
        rank: (SourceMetric, String) -> Int = SourceCatalog::rank,
    ): List<Span<T>> {
        val ordered = spans.sortedWith(compareByDescending<Span<T>> { if (override != null && it.origin == override) 1 else 0 }
            .thenByDescending { rank(metric, it.origin) }.thenByDescending { it.ms }.thenBy { it.start }.thenBy { it.origin })
        val kept = mutableListOf<Span<T>>()
        for (s in ordered) {
            val dup = kept.any { k -> k.origin != s.origin && overlapShare(k, s) >= SESSION_OVERLAP }
            if (!dup) kept += s
        }
        return kept.sortedBy { it.start }
    }

    private fun overlapShare(a: Span<*>, b: Span<*>): Double {
        val o = minOf(a.end, b.end).toEpochMilli() - maxOf(a.start, b.start).toEpochMilli()
        if (o <= 0) return if (a.ms == 0L && b.ms == 0L && a.start == b.start) 1.0 else 0.0
        val shorter = minOf(a.ms, b.ms)
        return if (shorter <= 0) 1.0 else o.toDouble() / shorter
    }

    /**
     * Count records (steps, energy) from several origins summed without double counting: origins are taken best-first
     * (override, rank, then larger total); each record of a lower origin only adds the share of its interval that no
     * better origin already covers (value scaled by uncovered time). Records of the same origin never cancel each other.
     */
    fun dedupeCounts(
        metric: SourceMetric, records: List<Span<Double>>, override: String? = null,
        rank: (SourceMetric, String) -> Int = SourceCatalog::rank,
    ): Double {
        if (records.isEmpty()) return 0.0
        val byOrigin = records.groupBy { it.origin }
        if (byOrigin.size == 1) return records.sumOf { it.value }
        val origins = byOrigin.keys.sortedWith(compareByDescending<String> { if (it == override) 1 else 0 }
            .thenByDescending { rank(metric, it) }.thenByDescending { o -> byOrigin.getValue(o).sumOf { it.value } }.thenBy { it })
        var covered = Intervals()
        var total = 0.0
        for (o in origins) {
            val recs = byOrigin.getValue(o)
            val next = covered.copy()
            for (r in recs) {
                val s = r.start.toEpochMilli(); val e = r.end.toEpochMilli()
                if (e <= s) { if (!covered.contains(s)) total += r.value; continue }
                val free = (e - s) - covered.overlap(s, e)
                total += r.value * free.toDouble() / (e - s)
                next.add(s, e)
            }
            covered = next
        }
        return total
    }

    /**
     * Heart rate: the base origin's samples, with chest-strap windows laid over them (inside each strap window the
     * strap's samples replace the base samples; a window = strap samples with gaps under [gapMs]).
     */
    fun <T> overlayHr(base: List<T>, strap: List<T>, time: (T) -> Instant, gapMs: Long = 120_000): List<T> {
        if (strap.isEmpty()) return base
        val s = strap.sortedBy(time)
        val windows = mutableListOf<LongArray>()
        for (x in s) {
            val t = time(x).toEpochMilli()
            val w = windows.lastOrNull()
            if (w != null && t - w[1] <= gapMs) w[1] = t else windows += longArrayOf(t, t)
        }
        fun inside(t: Long) = windows.any { t >= it[0] - 1_000 && t <= it[1] + 1_000 }
        return (base.filter { !inside(time(it).toEpochMilli()) } + s).sortedBy(time)
    }
}

/** Merged half-open millisecond intervals (for [SourceResolver.dedupeCounts]). */
class Intervals(private val list: MutableList<LongArray> = mutableListOf()) {
    fun copy() = Intervals(list.map { it.clone() }.toMutableList())

    fun add(s: Long, e: Long) {
        list += longArrayOf(s, e)
        list.sortBy { it[0] }
        val merged = mutableListOf<LongArray>()
        for (iv in list) {
            val last = merged.lastOrNull()
            if (last != null && iv[0] <= last[1]) last[1] = maxOf(last[1], iv[1]) else merged += longArrayOf(iv[0], iv[1])
        }
        list.clear(); list += merged
    }

    fun overlap(s: Long, e: Long): Long = list.sumOf { maxOf(0L, minOf(e, it[1]) - maxOf(s, it[0])) }
    fun contains(t: Long): Boolean = list.any { t >= it[0] && t < it[1] }
}
