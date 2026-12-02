package com.deb.pulse.coach

import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.score.understand.Understand
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.todayValue
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/** A finished workout, reduced to what the coach may see (no names of people, no ids). */
data class WorkoutBrief(val date: LocalDate, val title: String, val minutes: Int, val sets: Int, val volumeKg: Double, val strain: Double?)

/**
 * The compact daily summary that is the ONLY thing sent to the model: numbers (recovery and its drivers, HRV vs
 * baseline, RHR, sleep stages and duration, strain, workouts, steps, 7-day trends) and nothing that identifies the
 * person (no name, email, account id or device id). Missing values are JSON null so the model can say so.
 */
object CoachSummary {
    private fun r1(v: Double?) = v?.let { (it * 10).roundToInt() / 10.0 }
    private fun r0(v: Double?) = v?.roundToInt()
    private fun n(v: Any?): Any = v ?: JSONObject.NULL
    private fun hm(min: Double?) = min?.let { "${(it / 60).toInt()}:${"%02d".format((it % 60).toInt())}" }
    private fun clock(i: java.time.Instant?, z: ZoneId) = i?.atZone(z)?.let { "%02d:%02d".format(it.hour, it.minute) }

    fun build(
        scores: List<DailyScore>, workouts: List<WorkoutBrief> = emptyList(), focus: Detail? = null,
        extras: Map<String, JSONObject> = emptyMap(), zone: ZoneId = ZoneId.systemDefault(), now: LocalDate = LocalDate.now(zone),
        clock: java.time.Clock = java.time.Clock.system(zone),
    ): JSONObject {
        val d = scores.lastOrNull()
        val o = JSONObject()
        o.put("date", n(d?.date?.toString()))
        // v1.1.1 (chat.md): the day this summary describes, labelled on the phone ("Thu 29 Oct (yesterday)").
        o.put("date_label", n(d?.date?.let { ChatTime.dayLabel(it, now) }))
        o.put("day_in_progress", d?.date == now)
        if (focus != null) o.put("focus", focus.name.lowercase())
        if (d == null) { o.put("note", "no data yet"); return o }
        val r = d.recovery
        o.put("recovery", JSONObject()
            .put("score_pct", n(r.score)).put("status", r.status.name.lowercase())
            // v1.3.5: the display state the app shows (Optimal ≥ 67 / Fair 34–66 / Low < 34), so the coach uses the same words.
            .put("state", n(r.score?.let { if (it >= 67) "Optimal" else if (it >= 34) "Fair" else "Low" }))
            .put("baseline_days", r.baselineDays).put("uses_hrv", r.usedHrv)
            .put("drivers_z", JSONObject().put("hrv", n(r1(r.zHrv))).put("resting_hr", n(r1(r.zRhr))).put("sleep", n(r1(r.zSleep))).put("breathing", n(r1(r.zResp)))))
        o.put("hrv_ms", n(r0(todayValue(Detail.HRV, d))))
        o.put("hrv_baseline_ms", JSONObject().put("low", n(r0(r.hrvBaselineLow))).put("mean", n(r0(r.hrvBaselineMean))).put("high", n(r0(r.hrvBaselineHigh))))
        o.put("resting_hr_bpm", n(r0(todayValue(Detail.RHR, d))))
        o.put("resting_hr_estimated", d.restingHrEstimated)
        o.put("resting_hr_baseline_bpm", n(r0(r.rhrBaselineMean)))
        val s = d.sleep
        o.put("sleep", if (s.inBedMin <= 0) JSONObject.NULL else JSONObject()
            .put("score_pct", n(s.score)).put("asleep", n(hm(s.asleepMin))).put("need", n(hm(s.needMin))).put("in_bed", n(hm(s.inBedMin)))
            .put("stages_min", if (s.stagesAvailable) JSONObject().put("deep", r0(s.deepMin)).put("rem", r0(s.remMin)).put("light", r0(s.lightMin)).put("awake", r0(s.awakeMin)) else JSONObject.NULL)
            .put("efficiency_pct", n(s.efficiency?.let { (it * 100).roundToInt() })).put("consistency_pct", n(SleepTiming.consistencyShown(scores)?.let { (it * 100).roundToInt() }))
            .put("bedtime", n(clock(s.bedtime, zone))).put("wake", n(clock(s.wake, zone))).put("debt_min", r0(s.debtMin))
            .put("usual_bed_7d", n(SleepTiming.medianBed(SleepTiming.lastNights(scores), zone)?.let { SleepTiming.clockOf(it) }))
            .put("usual_wake_7d", n(SleepTiming.medianWake(SleepTiming.lastNights(scores), zone)?.let { SleepTiming.clockOf(it) }))
            .put("suggested_bedtime", RuleCoach.bedtime(scores, zone)))
        o.put("strain", JSONObject().put("today", n(r1(d.strain.strain))).put("max_hr_bpm", n(r0(todayValue(Detail.HR, d))))
            .put("zone_min", JSONArray(d.strain.zoneMinutes.map { it.roundToInt() })).put("hr_coverage_h", r1(d.strain.coverageMin / 60)))
        o.put("spo2_pct", n(r1(d.spo2)))
        o.put("breathing_rpm", n(r1(d.respRate)))
        o.put("steps", n(d.steps))
        o.put("exercise_min", n(r0(d.exerciseMin)))
        val week = scores.takeLast(7)
        o.put("trend_7d", JSONObject()
            .put("dates", JSONArray(week.map { it.date.toString() }))
            .put("recovery_pct", JSONArray(week.map { n(it.recovery.score) }))
            .put("hrv_ms", JSONArray(week.map { n(r0(it.hrvRmssd)) }))
            .put("resting_hr_bpm", JSONArray(week.map { n(r0(it.restingHr)) }))
            .put("sleep_pct", JSONArray(week.map { n(it.sleep.score) }))
            .put("asleep_h", JSONArray(week.map { n(it.sleep.takeIf { s -> s.inBedMin > 0 }?.let { s -> r1(s.asleepMin / 60) }) }))
            .put("strain", JSONArray(week.map { n(r1(it.strain.strain)) }))
            .put("steps", JSONArray(week.map { n(it.steps) })))
        val wk = workouts.filter { !it.date.isBefore(d.date.minusDays(6)) }.sortedBy { it.date }
        o.put("workouts_7d", JSONArray(wk.map { w ->
            JSONObject().put("date", w.date.toString()).put("day", ChatTime.dayLabel(w.date, now)).put("type", w.title.take(40)).put("min", w.minutes).put("sets", w.sets)
                .apply { if (w.volumeKg > 0) put("volume_kg", w.volumeKg.roundToInt()) }.put("strain", n(r1(w.strain))) // v1.3: no 0 kg for timed sessions
        }))
        // v1.1: the same Poor / Sufficient / Optimal factor ratings the "Understand your …" sections show.
        val nowT = if (d.date == now) java.time.LocalDateTime.now(clock) else d.date.atTime(23, 0)
        o.put("strain_target", Understand.targetText(r.score))
        o.put("factors", JSONObject()
            .put("strain", JSONObject(Understand.bandsFor(Understand.strain(d, scores, nowT))))
            .put("recovery", JSONObject(Understand.bandsFor(Understand.recovery(d, scores))))
            .put("sleep", JSONObject(Understand.bandsFor(Understand.sleep(d, scores)))))
        extras.forEach { (k, v) -> o.put(k, v) }
        if (r.status == RecoveryStatus.CALIBRATING) o.put("calibrating", "recovery needs ${4 - r.baselineDays} more baseline day(s)")
        return o
    }

    /**
     * Ask Pulse context: the summary plus up to 30 days of daily aggregates (no raw streams).
     * v1.1.1 (chat.md): "now" = the phone's local date/time/zone from [clock]; "today_status" = whether TODAY's data
     * (device date) is complete / partial / missing and when data last synced ([lastSync]); every day carries its
     * absolute date and a relative label computed here, so the model never works out "today" or "yesterday" itself.
     * The summary is the same latest day the Today screen shows (scores.last()), labelled with its real date.
     */
    fun chatContext(scores: List<DailyScore>, workouts: List<WorkoutBrief>, focus: Detail?, extras: Map<String, JSONObject> = emptyMap(),
                    zone: ZoneId = ZoneId.systemDefault(), clock: java.time.Clock = java.time.Clock.system(zone), lastSync: java.time.Instant? = null): JSONObject {
        val today = LocalDate.now(clock)
        val o = build(scores, workouts, focus, extras, clock.zone, today, clock)
        o.put("now", ChatTime.nowBlock(clock))
        o.put("today_status", ChatTime.todayStatus(scores, clock, lastSync))
        o.put("days_30", JSONArray(scores.takeLast(30).map { d ->
            JSONObject().put("d", d.date.toString()).put("day", ChatTime.dayLabel(d.date, today)).put("rec", n(d.recovery.score)).put("hrv", n(r0(d.hrvRmssd))).put("rhr", n(r0(d.restingHr)))
                .put("sleep", n(d.sleep.score)).put("asleep_h", n(d.sleep.takeIf { it.inBedMin > 0 }?.let { r1(it.asleepMin / 60) }))
                .put("strain", n(r1(d.strain.strain))).put("steps", n(d.steps)).put("spo2", n(r1(d.spo2))).put("resp", n(r1(d.respRate)))
        }))
        o.put("workouts_30d", JSONArray(workouts.filter { w -> scores.lastOrNull()?.date?.let { !w.date.isBefore(it.minusDays(29)) } ?: true }.sortedBy { it.date }.map { w ->
            JSONObject().put("date", w.date.toString()).put("day", ChatTime.dayLabel(w.date, today)).put("type", w.title.take(40)).put("min", w.minutes)
                .apply { if (w.volumeKg > 0) put("volume_kg", w.volumeKg.roundToInt()) } // v1.3: no 0 kg for timed sessions
        }))
        return o
    }

    fun hash(s: String): String = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
}

/**
 * Deterministic fallback note (no key, no network, an error, or the AI is off). Same shape as the AI note so the
 * Today card and the detail pages never depend on the network.
 */
object RuleCoach {
    fun strainTarget(recovery: Int?): String = Understand.targetText(recovery)

    /**
     * v1.0 (design review #11): tonight's bedtime, anchored on the MEDIAN wake of the last 7 nights (one early or
     * late morning can't drag it hours away) minus tonight's need (clamped 6–10 h) minus 15 min to fall asleep, then
     * clamped to [usual bed − 60 min, usual bed + 30 min] so it always agrees with the Bed & wake card, rounded to
     * 15 min. With [now] it is never earlier than now + 30 min; when even that is past usual bed + 30 min the
     * advice is "an earlier night than usual" ([Bedtime.time] = null). 22:30 without any wake time.
     */
    fun bedtimeAdvice(scores: List<DailyScore>, zone: ZoneId = ZoneId.systemDefault(), now: java.time.LocalDateTime? = null): Bedtime {
        val d = scores.lastOrNull()
        val week = SleepTiming.lastNights(scores)
        val wake = SleepTiming.medianWake(week, zone) ?: return Bedtime(if (now == null) "22:30" else SleepTiming.clockOf(SleepTiming.notBefore(SleepTiming.fromNoon(22 * 60 + 30), now)), false)
        val need = (d?.sleep?.needMin?.takeIf { it > 0 } ?: 450.0).coerceIn(360.0, 600.0).roundToInt()
        // noon-based minutes (0 = 12:00, 720 = 00:00) so evening and after-midnight bedtimes compare in one line
        var bed = (wake - need - 15).coerceAtLeast(0)
        val usual = SleepTiming.medianBed(week, zone)
        val lo = usual?.let { it - 60 }; val hi = usual?.let { it + 30 }
        if (lo != null && hi != null) bed = bed.coerceIn(lo, hi)
        bed = (bed / 15.0).roundToInt() * 15
        if (lo != null && bed < lo) bed += 15
        if (hi != null && bed > hi) bed -= 15
        if (now != null) {
            val earliest = SleepTiming.nowFromNoon(now) + 30
            if (bed < earliest) {
                val e = ((earliest + 14) / 15) * 15
                if (hi != null && e > hi + 15) return Bedtime(null, true)
                bed = e
            }
        }
        return Bedtime(SleepTiming.clockOf(bed), false)
    }

    /** Back-compat: the advice as a clock ("22:30"); falls back to the usual bed when the night is already late. */
    fun bedtime(scores: List<DailyScore>, zone: ZoneId = ZoneId.systemDefault(), now: java.time.LocalDateTime? = null): String =
        bedtimeAdvice(scores, zone, now).time ?: SleepTiming.medianBed(SleepTiming.lastNights(scores), zone)?.let { SleepTiming.clockOf(it) } ?: "22:30"

    fun note(scores: List<DailyScore>, zone: ZoneId = ZoneId.systemDefault()): CoachNote {
        val d = scores.lastOrNull()
        val rec = d?.recovery?.score
        val target = strainTarget(rec)
        val advice = bedtimeAdvice(scores, zone)
        val bed = advice.time ?: bedtime(scores, zone)
        // v1.1 (understand.md): what happened · why (named drivers with numbers) · one thing to do next; 3 sentences.
        val rov = Understand.recovery(d, scores).overview
        val bedPart = if (advice.late) "get an earlier night than usual" else "be in bed by about $bed"
        val hi = target.substringAfter('–').toDoubleOrNull()
        val now = d?.strain?.strain
        val over = now != null && hi != null && now >= hi && d?.date == LocalDate.now(zone)
        val today = listOf(
            if (over) "You're already at a strain of ${"%.1f".format(now)}, above today's $target target${rec?.let { " for $it% recovery" } ?: ""}." else rov.what,
            if (over) "" else rov.why,
            when {
                over -> "Keep the rest of the day easy and $bedPart."
                rec == null -> "Treat today as a normal day: aim for a strain of $target and $bedPart."
                rec < 34 -> "Keep it easy with a strain of $target and $bedPart."
                else -> "Aim for a strain of $target today and $bedPart."
            },
        ).filter { it.isNotBlank() }.joinToString(" ")
        return CoachNote(today, target, bed, meanings(scores), CoachNote.Source.RULES).withBasis(rec) // v1.0.1
    }

    /** v1.1: "52 ms is below your usual 60 ms." plus the direction: 1 better, -1 worse, 0 in line / no good direction. */
    private fun rel(v: Double?, mean: Double?, unit: String, higherBetter: Boolean?): Pair<String, Int>? {
        if (v == null || mean == null || mean == 0.0) return null
        val pct = (v - mean) / mean * 100
        val dir = if (kotlin.math.abs(pct) < 5) "in line with" else if (pct > 0) "above" else "below"
        val sign = when { dir == "in line with" || higherBetter == null -> 0; (pct > 0) == higherBetter -> 1; else -> -1 }
        val f = if (unit == "ms" || unit == "bpm") { x: Double -> "${x.roundToInt()}" } else { x: Double -> "%.1f".format(x) }
        return "${f(v)} $unit is $dir your usual ${f(mean)} $unit." to (if (dir == "in line with") 0 else if (sign == 0) (if (pct > 0) 2 else -2) else sign)
    }

    fun meanings(scores: List<DailyScore>): Map<String, String> {
        val d = scores.lastOrNull() ?: return emptyMap()
        val prior = scores.dropLast(1).takeLast(30)
        fun mean(f: (DailyScore) -> Double?) = prior.mapNotNull(f).takeIf { it.size >= 3 }?.average()
        val m = mutableMapOf<String, String>()
        // v1.1: the three scores use the same what · why · next overview as their "Understand your …" sections.
        if (d.recovery.score != null || d.recovery.status == RecoveryStatus.CALIBRATING) m["recovery"] = Understand.recovery(d, scores).overview.text
        d.strain.strain?.let { m["strain"] = Understand.strain(d, scores, if (d.date == LocalDate.now()) java.time.LocalDateTime.now() else d.date.atTime(23, 0)).overview.text }
        if (d.sleep.inBedMin > 0) m["sleep"] = Understand.sleep(d, scores).overview.text
        // v1.1: what happened · why · one next step, ≤ 3 short sentences each.
        rel(todayValue(Detail.HRV, d), d.recovery.hrvBaselineMean, "ms", true)?.let { (t, s) -> m["hrv"] = "HRV $t " + when (s) {
            1 -> "Your nervous system bounced back well overnight. A good day for harder training."
            -1 -> "Hard training, late meals, alcohol or a short night usually cause this. Keep today's hardest efforts short and protect tonight's sleep."
            else -> "A steady night for your nervous system. Train as planned." } }
        rel(todayValue(Detail.RHR, d), d.recovery.rhrBaselineMean, "bpm", false)?.let { (t, s) -> m["rhr"] = "Resting heart rate $t " + when (s) {
            1 -> "Your heart is well rested. Train as planned."
            -1 -> "It often rises after a hard day, a short night, heat or stress. Take it easier today; if it stays up for several days, check in with a doctor."
            else -> "Your heart is at its normal resting level. Train as planned." } }
        rel(d.spo2, mean { it.spo2 }, "%", null)?.let { (t, _) -> m["spo2"] = "Overnight SpO2 $t " + if ((d.spo2 ?: 100.0) >= 95) "95–100% is normal, so nothing to act on." else "Under 95% is lower than typical. If nights under 93% repeat, mention it to a doctor." }
        rel(d.respRate, mean { it.respRate }, "breaths/min", null)?.let { (t, s) -> m["breathing"] = "Breathing rate $t " +
            if (kotlin.math.abs(s) == 2 && kotlin.math.abs((d.respRate ?: 0.0) - (mean { it.respRate } ?: 0.0)) >= 1.0) "A jump of 1+ breath/min can be an early sign of illness or overreaching. Go easy today and watch it tomorrow."
            else "It's very stable night to night, so steady means nothing to act on." }
        todayValue(Detail.HR, d)?.let { m["hr"] = "Your highest heart rate today was ${it.roundToInt()} bpm. Minutes above 70% of your max are what build strain. Aim for your strain target with 20+ minutes in zones 3–5." }
        d.sleep.takeIf { it.inBedMin > 0 }?.let { sl -> m["debt"] = (if (sl.debtMin < 15) "No meaningful sleep debt this week." else "Sleep debt is ${sl.debtMin.roundToInt()} min from recent short nights.") +
            " Part of it is added to tonight's need of ${"%d:%02d".format((sl.needMin / 60).toInt(), (sl.needMin % 60).toInt())}." +
            (if (sl.debtMin < 15) " Keep your usual bedtime." else " Go to bed ${minOf(60, (sl.debtMin / 2).roundToInt() / 5 * 5).coerceAtLeast(15)} min earlier tonight.") }
        d.sleep.wake?.let { _ -> val c = SleepTiming.consistencyShown(scores); m["bedwake"] = (c?.let { "Your bed and wake times are ${(it * 100).roundToInt()}% consistent with your last week." } ?: "Pulse needs 3 nights to rate your timing.") +
            " Staying within ±30 min of your usual times makes it easier to fall asleep and wake rested." +
            " Tonight, aim for ${bedtime(scores)}." }
        d.steps?.let { m["steps"] = "${"%,d".format(it)} steps${if (d.date == LocalDate.now()) " so far today" else ""}. 7,000–10,000 a day is where most of the health benefit sits." +
            (if (it < 7000) " A 20-minute walk adds about 2,000." else " Keep it up.") }
        return m
    }
}

/** Tonight's bedtime advice: [time] null when it can no longer be met tonight ([late]). */
data class Bedtime(val time: String?, val late: Boolean)

/**
 * Bed / wake timing over the last 7 nights in noon-based minutes (0 = 12:00, 720 = midnight, 1080 = 06:00), shared
 * by the coach, the Bed & wake card and its page so they never disagree (design review #11).
 */
object SleepTiming {
    /** Nights needed before "Consistency" shows a number (else "—" + "Needs 3 nights"). */
    const val MIN_NIGHTS = 3

    fun fromNoon(clockMin: Int): Int = (clockMin - 720 + 1440) % 1440
    fun minFromNoon(i: java.time.Instant, zone: ZoneId): Int = i.atZone(zone).toLocalTime().let { fromNoon(it.hour * 60 + it.minute) }
    fun nowFromNoon(now: java.time.LocalDateTime): Int = fromNoon(now.hour * 60 + now.minute)
    fun clockOf(fromNoon: Int): String { val m = ((fromNoon % 1440) + 720) % 1440; return "%02d:%02d".format(m / 60, m % 60) }
    fun notBefore(bed: Int, now: java.time.LocalDateTime): Int = maxOf(bed, ((nowFromNoon(now) + 30 + 14) / 15) * 15)

    /** The last 7 scored days that have a real night (bed and wake). */
    fun lastNights(scores: List<DailyScore>): List<DailyScore> =
        scores.takeLast(7).filter { it.sleep.inBedMin > 0 && it.sleep.wake != null && it.sleep.bedtime != null }

    private fun median(v: List<Int>): Int? = v.sorted().takeIf { it.isNotEmpty() }?.let { s -> if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2 }
    fun medianWake(nights: List<DailyScore>, zone: ZoneId): Int? = median(nights.mapNotNull { it.sleep.wake?.let { w -> minFromNoon(w, zone) } })
    fun medianBed(nights: List<DailyScore>, zone: ZoneId): Int? = median(nights.mapNotNull { it.sleep.bedtime?.let { b -> minFromNoon(b, zone) } })

    /** Consistency as shown on cards: null ("—") until [MIN_NIGHTS] nights with bed and wake exist in the last 7 days. */
    fun consistencyShown(scores: List<DailyScore>): Double? =
        scores.lastOrNull()?.sleep?.consistency?.takeIf { lastNights(scores).size >= MIN_NIGHTS }
}

/** Extra summary sections other features contribute (numbers only). */
object CoachExtras {
    fun bodyScan(s: com.deb.pulse.train.BodyScan?): JSONObject {
        val o = JSONObject()
        if (s == null) return o
        o.put("window_days", s.window)
        o.put("muscles", JSONArray(s.loads.values.filter { it.status != com.deb.pulse.train.LoadStatus.NONE }.sortedByDescending { it.heat }.take(8).map { l ->
            JSONObject().put("region", l.region.label.lowercase()).put("load_ratio", l.ratio?.let { (it * 100).roundToInt() / 100.0 } ?: JSONObject.NULL)
                .put("status", com.deb.pulse.train.BodyLoad.statusLabel(l).lowercase()).put("trained_today_or_yesterday", l.recovering).put("sessions_30d", l.sessions30).put("days_since", l.daysSince ?: JSONObject.NULL)
        }))
        s.organs.values.forEach { o.put(it.region.label.lowercase(), it.status.lowercase()) }
        return o
    }
}
