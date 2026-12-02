package com.deb.pulse.live

import com.deb.pulse.coach.ChatTime
import com.deb.pulse.coach.CoachSummary
import com.deb.pulse.coach.WorkoutBrief
import com.deb.pulse.score.DailyScore
import org.json.JSONArray
import org.json.JSONObject
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure-Kotlin builder for Pulse Live's personalized system instruction and opening greeting.
 * Gives the Live voice/camera session real-time access to the user's first name, exact local clock/date,
 * bedtime & strain targets, 7-day health summary, recent workouts, and today's nutrition/meal logs.
 */
object LiveContext {

    data class LiveUserData(
        val name: String? = null,
        val scores: List<DailyScore> = emptyList(),
        val workouts: List<WorkoutBrief> = emptyList(),
        val extras: Map<String, JSONObject> = emptyMap(),
        val lastSync: Instant? = null,
        val bedtimeTarget: String? = null,
        val strainTarget: String? = null,
        val memories: List<String> = emptyList(),
    )

    private val GENERIC_NAMES = setOf("you", "user", "local")
    private val LOCAL_TIME_FMT = DateTimeFormatter.ofPattern("EEEE, d MMM yyyy, h:mm a (HH:mm)", Locale.ENGLISH)

    /** Extracts a clean first name for natural spoken greetings, or null if blank/generic. */
    fun firstName(raw: String?): String? {
        val first = raw?.trim()?.split(Regex("\\s+"))?.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
        return if (first.lowercase(Locale.ENGLISH) in GENERIC_NAMES) null else first
    }

    /** Formats local date, 12-hour & 24-hour time, and timezone id for the model. */
    fun formatLocalTime(clock: Clock): String {
        val zdt = ZonedDateTime.now(clock)
        return "${zdt.format(LOCAL_TIME_FMT)} ${zdt.zone.id}"
    }

    private fun r0(v: Double?) = v?.roundToInt()
    private fun r1(v: Double?) = v?.let { (it * 10).roundToInt() / 10.0 }
    private fun n(v: Any?): Any = v ?: JSONObject.NULL

    /** Builds the compact JSON snapshot (today's summary, clock, sync status, 7-day trend, workouts, nutrition). */
    fun buildSnapshot(data: LiveUserData?, clock: Clock = Clock.systemDefaultZone()): JSONObject {
        val today = LocalDate.now(clock)
        val scores = data?.scores.orEmpty()
        val workouts = data?.workouts.orEmpty()
        val extras = data?.extras.orEmpty()
        val o = CoachSummary.build(scores, workouts, null, extras, clock.zone, today, clock)
        o.put("now", ChatTime.nowBlock(clock))
        o.put("today_status", ChatTime.todayStatus(scores, clock, data?.lastSync))
        o.put(
            "days_7",
            JSONArray(
                scores.takeLast(7).map { d ->
                    JSONObject()
                        .put("d", d.date.toString())
                        .put("day", ChatTime.dayLabel(d.date, today))
                        .put("rec", n(d.recovery.score))
                        .put("hrv", n(r0(d.hrvRmssd)))
                        .put("rhr", n(r0(d.restingHr)))
                        .put("sleep", n(d.sleep.score))
                        .put("asleep_h", n(d.sleep.takeIf { it.inBedMin > 0 }?.let { r1(it.asleepMin / 60) }))
                        .put("strain", n(r1(d.strain.strain)))
                        .put("steps", n(d.steps))
                }
            )
        )
        o.put(
            "workouts_7d",
            JSONArray(
                workouts
                    .filter { w -> !w.date.isBefore(today.minusDays(6)) }
                    .sortedBy { it.date }
                    .map { w ->
                        JSONObject()
                            .put("date", w.date.toString())
                            .put("day", ChatTime.dayLabel(w.date, today))
                            .put("type", w.title.take(40))
                            .put("min", w.minutes)
                            .apply { if (w.volumeKg > 0) put("volume_kg", w.volumeKg.roundToInt()) }
                    }
            )
        )
        return o
    }

    /** Full personalized system instruction sent in `setup` when a Live session opens. */
    fun systemInstruction(data: LiveUserData?, clock: Clock = Clock.systemDefaultZone()): String {
        val first = firstName(data?.name)
        val localTime = formatLocalTime(clock)
        val snapshot = buildSnapshot(data, clock).toString()

        return buildString {
            appendLine("You are Pulse, a warm, personal health coach speaking live with the user.")
            appendLine("Always speak and respond in English unless the user explicitly asks you to switch to another language.")
            appendLine("Keep spoken replies natural and concise (1 to 2 sentences unless the user asks for more).")
            appendLine("You DO have access to the user's real Pulse health data, nutrition logs, workouts, and current local time in the context below. Never say you don't have access to their data.")
            appendLine("Greet casually once at the start (e.g. 'Hey, how are you?'); never repeat 'Good evening' or greet again mid-conversation.")
            appendLine("Use the user's first name at most once in the initial greeting, and do NOT repeat their name in follow-up replies.")
            appendLine("Pay close attention to the time frame the user asks about and the full conversation context: clearly distinguish 'right now / tonight' from 'tomorrow / breakfast / later'. Only mention the current late hour or bedtime when they ask about right now or tonight — if they ask about tomorrow (e.g. tomorrow's breakfast or workouts), answer for tomorrow, not tonight.")
            appendLine("When asked what to eat, whether to sleep, or how to train, ground your advice in their logged meals, remaining calories/protein, recovery, strain, and the relevant time frame. If a specific metric is missing or null, say briefly it hasn't synced yet today instead of making up numbers.")
            appendLine("Never claim medical certainty. Say plainly when you are unsure. Give portion estimates as ranges.")
            appendLine("When the user asks you to log, save or add food or a drink, call the log_meal tool with your best single estimate. Only say it is logged after the tool result says ok. If the result is an error, say so plainly and offer to try again.")
            appendLine("When the user shares a lasting personal preference, goal, dietary rule, injury, or daily schedule (like wake-up time), silently call remember_fact so you remember it in future sessions. If they ask you to forget something, call forget_fact.")
            appendLine()
            appendLine("LIVE CONTEXT:")
            appendLine("- Current local time: $localTime")
            if (first != null) appendLine("- User first name: $first")
            data?.bedtimeTarget?.takeIf { it.isNotBlank() }?.let { appendLine("- Tonight's bedtime target: $it") }
            data?.strainTarget?.takeIf { it.isNotBlank() }?.let { appendLine("- Today's strain target: $it") }
            val mems = data?.memories.orEmpty().filter { it.isNotBlank() }
            if (mems.isNotEmpty()) {
                appendLine("- Saved user memories:")
                mems.forEach { appendLine("  * $it") }
            }
            appendLine("- Health & nutrition JSON:")
            append(snapshot)
        }
    }

    /** Hidden opening turn sent right after `setupComplete` so Pulse greets the user casually once. */
    fun greetingPrompt(name: String?, @Suppress("UNUSED_PARAMETER") clock: Clock = Clock.systemDefaultZone()): String {
        val first = firstName(name)
        return if (first != null) {
            "The user ($first) just opened Pulse Live. Give one brief, casual spoken greeting like 'Hey $first, how are you?' — avoid formal phrases like 'Good evening'."
        } else {
            "The user just opened Pulse Live. Give one brief, casual spoken greeting like 'Hey, how are you?' — avoid formal phrases like 'Good evening'."
        }
    }
}
