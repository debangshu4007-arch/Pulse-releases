package com.deb.pulse.med

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One meditation the user did (or started). [listenedSec] = time actually spent in the session (pauses excluded). */
data class MedEntry(
    val id: String,
    val startMs: Long,
    val endMs: Long,
    val mode: MedMode,
    val plannedSec: Int,
    val listenedSec: Int,
    val title: String,
    val source: MedScript.Source,
    /** Set by the Health Connect writer once a MindfulnessSessionRecord exists ("pulse-med-<id>"). */
    val hcClientId: String? = null,
) {
    val completed: Boolean get() = listenedSec >= plannedSec * 0.9
    /** Counts toward streaks and minutes. */
    val qualifies: Boolean get() = listenedSec >= MedStats.MIN_QUALIFYING_SEC
    fun day(zone: ZoneId): LocalDate = Instant.ofEpochMilli(endMs).atZone(zone).toLocalDate()

    /**
     * What the HC writer (hc-write owner) needs for a MindfulnessSessionRecord: idempotent client id + version, the
     * listened span, title. Only for sessions that qualify.
     */
    fun mindfulnessSpec(): MindfulnessSpec? = if (!qualifies) null else
        MindfulnessSpec("pulse-med-$id", 1L, Instant.ofEpochMilli(maxOf(startMs, endMs - listenedSec * 1000L)), Instant.ofEpochMilli(endMs), "Pulse · ${mode.label}", mode)
}

data class MindfulnessSpec(val clientRecordId: String, val clientRecordVersion: Long, val start: Instant, val end: Instant, val title: String, val mode: MedMode) {
    /** HC MindfulnessSessionRecord types: breathing for the breath-led modes, meditation otherwise. */
    val hcType: String get() = when (mode) { MedMode.BOX -> "BREATHING"; MedMode.OPEN, MedMode.BODY_SCAN, MedMode.CALM, MedMode.FOCUS, MedMode.SLEEP, MedMode.RECOVERY -> "MEDITATION" }
}

object MedCodec {
    const val VERSION = 1
    fun encode(list: List<MedEntry>): String = JSONObject().put("v", VERSION).put("sessions", JSONArray().apply {
        list.forEach { e ->
            put(JSONObject().put("id", e.id).put("start", e.startMs).put("end", e.endMs).put("mode", e.mode.id).put("planned", e.plannedSec)
                .put("listened", e.listenedSec).put("title", e.title).put("source", e.source.name).put("hc", e.hcClientId ?: JSONObject.NULL))
        }
    }).toString()

    /** Unknown modes / broken rows are skipped, never fatal. */
    fun decode(json: String?): List<MedEntry> {
        if (json.isNullOrBlank()) return emptyList()
        val arr = runCatching { JSONObject(json).optJSONArray("sessions") }.getOrNull() ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val mode = MedMode.of(o.optString("mode")) ?: return@mapNotNull null
            val id = o.optString("id").ifBlank { return@mapNotNull null }
            MedEntry(id, o.optLong("start"), o.optLong("end"), mode, o.optInt("planned"), o.optInt("listened"), o.optString("title"),
                runCatching { MedScript.Source.valueOf(o.optString("source")) }.getOrDefault(MedScript.Source.OFFLINE),
                o.optString("hc").takeIf { o.has("hc") && !o.isNull("hc") && it.isNotBlank() })
        }
    }
}

/**
 * Meditation history in filesDir/med/sessions.json (atomic writes). Local only: it isn't part of the Room DB, so it
 * needs no migration; export / delete-all (data-controls owner) should include / remove this file.
 */
class MedLogStore(filesDir: File) {
    val file = File(File(filesDir, "med"), "sessions.json")
    private val lock = Any()

    fun all(): List<MedEntry> = synchronized(lock) { MedCodec.decode(runCatching { file.readText() }.getOrNull()) }

    fun upsert(e: MedEntry) = synchronized(lock) { write(all().filter { it.id != e.id } + e) }

    fun delete(id: String) = synchronized(lock) { write(all().filter { it.id != id }) }

    fun clear() = synchronized(lock) { file.delete(); Unit }

    private fun write(list: List<MedEntry>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(MedCodec.encode(list.sortedBy { it.endMs }))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }
}

data class MedSummary(
    val currentStreak: Int,
    val bestStreak: Int,
    val doneToday: Boolean,
    val totalMinutes: Int,
    val weekMinutes: Int,
    val sessions: Int,
    val minutesByMode: Map<MedMode, Int>,
    /** Minutes per day for the last 7 days, oldest first (for a small bar row). */
    val last7: List<Int>,
)

object MedStats {
    /** A session counts toward streaks and minutes after one minute. */
    const val MIN_QUALIFYING_SEC = 60

    /**
     * Streak = consecutive local days with a qualifying session, ending today or yesterday (a streak isn't broken
     * until a whole day passes without one). Minutes are listened minutes.
     */
    fun summary(entries: List<MedEntry>, today: LocalDate, zone: ZoneId): MedSummary {
        val q = entries.filter { it.qualifies }
        val days = q.map { it.day(zone) }.toSortedSet()
        var cur = 0
        var d = if (today in days) today else today.minusDays(1)
        while (d in days) { cur++; d = d.minusDays(1) }
        var best = 0; var run = 0; var prev: LocalDate? = null
        for (day in days) { run = if (prev != null && day == prev.plusDays(1)) run + 1 else 1; best = maxOf(best, run); prev = day }
        val minutes = { list: List<MedEntry> -> (list.sumOf { it.listenedSec } / 60.0).toInt() }
        val weekStart = today.minusDays(6)
        val last7 = (6 downTo 0).map { back -> val day = today.minusDays(back.toLong()); minutes(q.filter { it.day(zone) == day }) }
        return MedSummary(cur, best, today in days, minutes(q), minutes(q.filter { !it.day(zone).isBefore(weekStart) && !it.day(zone).isAfter(today) }),
            q.size, q.groupBy { it.mode }.mapValues { minutes(it.value) }, last7)
    }
}
