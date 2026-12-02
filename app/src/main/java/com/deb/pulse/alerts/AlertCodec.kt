package com.deb.pulse.alerts

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** JSON for the alert settings and state (SharedPreferences "pulse_alerts"). Pure; tested. */
object AlertCodec {
    fun encode(s: AlertSettings): String = JSONObject()
        .put("v", 1).put("on", s.enabled)
        .put("off", JSONArray(s.off.map { it.id }))
        .put("qa", s.quietAuto).put("qs", s.quietStartMin).put("qe", s.quietEndMin)
        .put("cap", s.dailyCap).put("fuel", s.fuelGoal.id)
        .put("dm", JSONArray(s.disabledMeals.map { it.id }))
        .put("pm", JSONObject().apply { s.pinnedMeals.forEach { (k, v) -> put(k.id, v) } })
        .apply { s.pinnedBedMin?.let { put("pb", it) } }
        .toString()

    fun settings(text: String?): AlertSettings {
        if (text.isNullOrBlank()) return AlertSettings()
        return runCatching {
            val o = JSONObject(text)
            val d = AlertSettings()
            AlertSettings(
                enabled = o.optBoolean("on", d.enabled),
                off = o.optJSONArray("off")?.let { a -> (0 until a.length()).mapNotNull { AlertCategory.of(a.optString(it)) }.toSet() } ?: emptySet(),
                quietAuto = o.optBoolean("qa", d.quietAuto),
                quietStartMin = o.optInt("qs", d.quietStartMin).mod(1440),
                quietEndMin = o.optInt("qe", d.quietEndMin).mod(1440),
                dailyCap = o.optInt("cap", d.dailyCap).coerceIn(AlertSettings.MIN_CAP, AlertSettings.MAX_CAP),
                fuelGoal = FuelGoal.of(o.optString("fuel")),
                disabledMeals = o.optJSONArray("dm")?.let { a -> (0 until a.length()).mapNotNull { MealSlot.of(a.optString(it)) }.toSet() } ?: emptySet(),
                pinnedMeals = o.optJSONObject("pm")?.let { j -> j.keys().asSequence().mapNotNull { k -> MealSlot.of(k)?.let { it to j.getInt(k).mod(1440) } }.toMap() } ?: emptyMap(),
                pinnedBedMin = if (o.has("pb") && !o.isNull("pb")) o.getInt("pb").mod(1440) else null,
            )
        }.getOrDefault(AlertSettings())
    }

    fun encode(s: AlertState): String = JSONObject()
        .put("v", 1)
        .put("fired", JSONArray(s.fired.map { JSONObject().put("r", it.ruleId).put("k", it.key).put("t", it.at) }))
        .put("w", JSONObject().apply { s.weights.forEach { (k, v) -> put(k, v) } })
        .put("sz", JSONObject().apply { s.snoozes.forEach { (k, v) -> put(k, v) } })
        .put("out", JSONArray(s.outcomes.map { u ->
            JSONObject().put("r", u.ruleId).put("k", u.key).put("t", u.at).put("o", u.offsetMin).put("s", u.outcome.id)
                .apply { u.resolvedAt?.let { put("rt", it) } }
        }))
        .put("replies", JSONArray(s.replies.map { r ->
            JSONObject().put("d", r.date.toString()).put("r", r.reason.id).put("t", r.at).apply { r.text?.let { put("x", it) } }
        })).toString()

    fun state(text: String?): AlertState {
        if (text.isNullOrBlank()) return AlertState()
        return runCatching {
            val o = JSONObject(text)
            val fired = o.optJSONArray("fired")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { Fired(it.getString("r"), it.getString("k"), it.getLong("t")) } } }.orEmpty()
            val w = o.optJSONObject("w")?.let { j -> j.keys().asSequence().associateWith { j.getDouble(it) } }.orEmpty()
            val replies = o.optJSONArray("replies")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { r ->
                runCatching { ReplyEntry(LocalDate.parse(r.getString("d")), AlertReason.of(r.getString("r")) ?: AlertReason.OTHER, r.optString("x").takeIf { it.isNotEmpty() }, r.optLong("t")) }.getOrNull()
            } } }.orEmpty()
            val sz = o.optJSONObject("sz")?.let { j -> j.keys().asSequence().associateWith { j.getLong(it) } }.orEmpty()
            val out = o.optJSONArray("out")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { u ->
                runCatching {
                    PingOutcome(
                        ruleId = u.getString("r"),
                        key = u.getString("k"),
                        at = u.getLong("t"),
                        offsetMin = u.optInt("o", 0),
                        outcome = Outcome.of(u.optString("s")),
                        resolvedAt = if (u.has("rt") && !u.isNull("rt")) u.getLong("rt") else null,
                    )
                }.getOrNull()
            } } }.orEmpty()
            AlertState(fired, w, replies, sz, out)
        }.getOrDefault(AlertState())
    }

    /**
     * Ask Pulse / coach context: the last 30 days of missed-session replies ("why no session today"), numbers and
     * reasons only. Free text is clipped to 80 characters.
     */
    fun coach(state: AlertState, today: LocalDate): JSONObject {
        val recent = state.replies.filter { !it.date.isBefore(today.minusDays(30)) }.sortedBy { it.date }
        return JSONObject()
            .put("about", "Why the user skipped a usual workout, from their reply to a Pulse missed-session alert")
            .put("replies", JSONArray(recent.map { r -> JSONObject().put("date", r.date.toString()).put("reason", r.reason.id).apply { r.text?.let { put("note", it.take(80)) } } }))
            .put("counts_30d", JSONObject().apply { recent.groupingBy { it.reason.id }.eachCount().forEach { (k, v) -> put(k, v) } })
    }
}
