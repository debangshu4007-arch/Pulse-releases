package com.deb.pulse.coach

import com.deb.pulse.score.DailyScore
import org.json.JSONObject
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** One stored Ask Pulse turn with the time it was written ([at] = epoch ms, 0 = unknown, rows from before v1.1.1). */
data class ChatTurn(val role: String, val text: String, val at: Long)

/**
 * v1.1.1 (roadmap/v1.1.1/chat.md): every date the coach sees is computed on the phone, in the phone's zone, from one
 * [Clock]. The model never has to guess what "today" is: each request carries the local date/time/zone, each day in
 * the context carries its absolute date plus a relative label, today's data is marked complete / partial / missing
 * with the last sync time, and earlier turns are prefixed with when they were written (assistant turns as stale
 * snapshots), so figures from a previous reply or a previous day are never mistaken for today's.
 */
object ChatTime {
    private val EN = Locale.ENGLISH
    private val DAY = DateTimeFormatter.ofPattern("EEE d MMM", EN)          // Thu 29 Oct
    private val SHORT = DateTimeFormatter.ofPattern("d MMM", EN)            // 29 Oct
    private val HM = DateTimeFormatter.ofPattern("HH:mm", EN)

    fun today(clock: Clock): LocalDate = LocalDate.now(clock)

    /** "today", "yesterday", "tomorrow", "3 days ago". */
    fun rel(d: LocalDate, today: LocalDate): String = when (val n = ChronoUnit.DAYS.between(d, today)) {
        0L -> "today"; 1L -> "yesterday"; -1L -> "tomorrow"
        else -> if (n > 0) "$n days ago" else "in ${-n} days"
    }

    /** "Thu 29 Oct (yesterday)". */
    fun dayLabel(d: LocalDate, today: LocalDate): String = "${d.format(DAY)} (${rel(d, today)})"

    /** "29 Oct 22:10" in [zone]. */
    fun stamp(at: Instant, zone: ZoneId): String = at.atZone(zone).let { "${it.format(SHORT)} ${it.format(HM)}" }

    /** The "now" block: the phone's local date, weekday, time, zone id and UTC offset. */
    fun nowBlock(clock: Clock): JSONObject {
        val z = ZonedDateTime.now(clock)
        return JSONObject().put("local_date", z.toLocalDate().toString()).put("weekday", z.format(DateTimeFormatter.ofPattern("EEEE", EN)))
            .put("local_time", z.format(HM)).put("timezone", clock.zone.id).put("utc_offset", z.offset.id.let { if (it == "Z") "+00:00" else it })
            .put("readable", "${z.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", EN))}, ${z.format(HM)}")
    }

    /** Overnight values that make a day's recovery read "complete" (activity keeps growing all day anyway). */
    fun missingOvernight(d: DailyScore): List<String> = buildList {
        if (d.sleep.inBedMin <= 0) add("sleep")
        if (d.recovery.score == null) add("recovery")
        if (d.hrvRmssd == null) add("hrv")
        if (d.restingHr == null) add("resting_hr")
    }

    /**
     * Status of TODAY's data (the device date, not the latest scored day): "complete" (last night's sleep, recovery,
     * HRV and resting HR are in; strain and steps still grow through the day), "partial" (some of those are in, or
     * only activity so far), "missing" (no row for today, or an empty one). [lastSync] is when data last arrived.
     */
    fun todayStatus(scores: List<DailyScore>, clock: Clock, lastSync: Instant?): JSONObject {
        val today = today(clock)
        val row = scores.lastOrNull { it.date == today }
        val o = JSONObject().put("date", today.toString()).put("label", dayLabel(today, today))
        val activity = row != null && ((row.steps ?: 0L) > 0 || row.strain.strain != null || (row.exerciseMin ?: 0.0) > 0)
        val missing = row?.let { missingOvernight(it) } ?: listOf("sleep", "recovery", "hrv", "resting_hr")
        val state = when {
            row == null -> "missing"
            missing.isEmpty() -> "complete"
            missing.size < 4 || activity -> "partial"
            else -> "missing"
        }
        o.put("state", state)
        o.put("overnight_missing", org.json.JSONArray(missing))
        o.put("activity_in_progress", true)
        o.put("last_sync", lastSync?.let { stamp(it, clock.zone) } ?: JSONObject.NULL)
        val latest = scores.lastOrNull()
        if (latest != null && latest.date != today) o.put("latest_scored_day", dayLabel(latest.date, today))
        return o
    }

    /** Local calendar day a message was written on (null for rows without a time). */
    fun dayOf(at: Long, zone: ZoneId): LocalDate? = if (at <= 0) null else Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /** Bracketed prefix we put on history turns (and strip if a model ever echoes one back). */
    private val PREFIX = Regex("""^\s*\[(?:sent|snapshot|earlier)[^\]]{0,120}\]\s*""", RegexOption.IGNORE_CASE)
    fun stripEcho(reply: String): String = reply.replaceFirst(PREFIX, "")

    /**
     * History as sent to the model. User turns: "[sent Thu 29 Oct 22:08] …". Assistant turns are snapshots:
     * "[snapshot as of 29 Oct 22:10; figures may be outdated] …", and a turn from an earlier day also says what
     * its "today" meant ("[earlier snapshot from Thu 29 Oct 22:10 (yesterday): its 'today' meant 29 Oct; ...]").
     * Rows without a time (written before v1.1.1) are marked "[earlier snapshot, time unknown]".
     */
    fun history(turns: List<ChatTurn>, clock: Clock): List<Coach.Msg> {
        val zone = clock.zone
        val today = today(clock)
        return turns.map { t ->
            val day = dayOf(t.at, zone)
            val prefix = when {
                day == null -> if (t.role == "assistant") "[earlier snapshot, time unknown; figures may be outdated]" else "[sent earlier, time unknown]"
                t.role != "assistant" -> "[sent ${dayLabel(day, today)} ${Instant.ofEpochMilli(t.at).atZone(zone).format(HM)}]"
                day == today -> "[snapshot as of ${stamp(Instant.ofEpochMilli(t.at), zone)}; figures may be outdated, the context is current]"
                else -> "[earlier snapshot from ${dayLabel(day, today)} ${Instant.ofEpochMilli(t.at).atZone(zone).format(HM)}: its \"today\" meant ${day.format(SHORT)}; figures are stale, the context is current]"
            }
            Coach.Msg(t.role, "$prefix ${t.text}")
        }
    }

    /**
     * System note when the thread spans more than one local day (it crossed midnight, or was left open overnight):
     * "This conversation started on Thu 29 Oct (yesterday) and it is now Fri 30 Oct. ...". Null otherwise.
     */
    fun dayChangeNote(turns: List<ChatTurn>, clock: Clock): String? {
        val today = today(clock)
        val first = turns.mapNotNull { dayOf(it.at, clock.zone) }.minOrNull() ?: return null
        if (!first.isBefore(today)) return null
        return "Day change: this conversation started on ${dayLabel(first, today)} and it is now ${dayLabel(today, today)}. " +
            "Anything an earlier message called \"today\" or \"last night\" refers to the day it was written on, not to now. " +
            "Use the context below for current numbers."
    }

    /** UI day divider label: "Today", "Yesterday", or "Thu 29 Oct". */
    fun dividerLabel(d: LocalDate, today: LocalDate): String = when (ChronoUnit.DAYS.between(d, today)) {
        0L -> "Today"; 1L -> "Yesterday"; else -> d.format(DAY)
    }

    /**
     * Indices (into [ats]) where a day divider goes, with its label. Dividers only appear once the thread is not all
     * from today (then every day group gets one, including the first). Rows without a time join the group before.
     */
    fun dividers(ats: List<Long>, clock: Clock): Map<Int, String> {
        val today = today(clock)
        val days = ats.map { dayOf(it, clock.zone) }
        if (days.all { it == null || it == today }) return emptyMap()
        val out = linkedMapOf<Int, String>()
        var prev: LocalDate? = null
        days.forEachIndexed { i, d ->
            if (d != null && d != prev) { out[i] = dividerLabel(d, today); prev = d }
        }
        return out
    }
}
