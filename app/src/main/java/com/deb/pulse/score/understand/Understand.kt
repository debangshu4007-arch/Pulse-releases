package com.deb.pulse.score.understand

import com.deb.pulse.coach.SleepTiming
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.RecoveryStatus
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * v1.1 "Understand your Strain / Recovery / Sleep" (roadmap/v1.1/understand.md). Pure Kotlin: turns Pulse's existing
 * per-day computations (no new scoring) into 3–5 plain factor rows, each rated Poor / Sufficient / Optimal with a
 * one-line explanation, a one-sentence factor summary, a plain explainer of the score, and a 3-part overview
 * (what happened · why · what to do next) used as the deterministic fallback when the AI coach is off.
 * Every threshold lives here so the page, the rule-based coach and the AI summary agree.
 */
enum class FactorBand(val label: String) { POOR("Poor"), SUFFICIENT("Sufficient"), OPTIMAL("Optimal") }

/**
 * One row. [frac] is where today's value sits on the 0..1 bar, [ticks] are the band edges (or target bounds) drawn
 * on the track, [band] null = not enough data (grey, no rating).
 */
data class UFactor(
    val key: String,
    val label: String,
    val value: String,
    val frac: Float,
    val ticks: List<Float>,
    val band: FactorBand?,
    val explain: String,
)

data class Overview(val what: String, val why: String, val next: String) {
    val text: String get() = listOf(what, why, next).filter { it.isNotBlank() }.joinToString(" ")
}

data class Understanding(
    val metric: String,
    val title: String,
    val rows: List<UFactor>,
    /** One sentence about the factors ("Consistency held it back; the rest was optimal."). */
    val summary: String,
    /** "What Strain means" heading + plain explainer paragraph. */
    val explainerTitle: String,
    val explainer: String,
    val overview: Overview,
)

object Understand {
    const val DISCLAIMER = "Pulse's own estimate from your watch data, not Whoop's or any vendor's algorithm."

    /** Strain target from recovery on the 0–21 scale; RuleCoach.strainTarget prints the same ranges. */
    fun target(recovery: Int?): IntRange = when {
        recovery == null -> 8..11
        recovery >= 67 -> 14..17
        recovery >= 34 -> 10..13
        else -> 5..9
    }
    fun targetText(recovery: Int?): String = target(recovery).let { "${it.first}–${it.last}" }

    /** Strain words for the 0–21 scale. */
    fun strainLevel(s: Double): String = when { s < 10 -> "light"; s < 14 -> "moderate"; s < 18 -> "high"; else -> "all-out" }

    /** Cumulative metrics are still growing until 21:00 on the day itself. */
    fun inProgress(d: DailyScore?, now: LocalDateTime): Boolean = d != null && d.date == now.toLocalDate() && now.hour < 21

    // ------------------------------------------------------------------------------------------- helpers

    private fun hm(min: Double) = "${(min / 60).toInt()}:${"%02d".format((min % 60).toInt().coerceAtLeast(0))}"
    private fun pct(f: Double) = "${(f * 100).roundToInt()}%"
    private fun f1(v: Double) = "%.1f".format(v)
    private fun clamp01(v: Double) = v.coerceIn(0.0, 1.0).toFloat()

    /** Higher is better: ≥ [opt] optimal, ≥ [suf] sufficient, else poor. */
    internal fun bandHigh(v: Double, suf: Double, opt: Double) = when { v >= opt -> FactorBand.OPTIMAL; v >= suf -> FactorBand.SUFFICIENT; else -> FactorBand.POOR }
    /** Lower is better: ≤ [opt] optimal, ≤ [suf] sufficient, else poor. */
    internal fun bandLow(v: Double, opt: Double, suf: Double) = when { v <= opt -> FactorBand.OPTIMAL; v <= suf -> FactorBand.SUFFICIENT; else -> FactorBand.POOR }

    private fun priorMean(all: List<DailyScore>, d: DailyScore, fullDay: Boolean = false, f: (DailyScore) -> Double?): Double? {
        val noCov = prior0(all, d)
        val prior = all.filter { it.date.isBefore(d.date) }.filter { !fullDay || noCov || it.strain.coverageMin >= 12 * 60 }.takeLast(30)
        val v = prior.mapNotNull(f).filter { it > 0 }
        return v.takeIf { it.size >= 3 }?.average()
    }
    /** No earlier day has heart-rate coverage at all: don't require full days. */
    private fun prior0(all: List<DailyScore>, d: DailyScore) = all.none { it.date.isBefore(d.date) && it.strain.coverageMin > 0 }

    /** "Consistency held it back; the rest was optimal." over rated rows. */
    internal fun summarize(rows: List<UFactor>, inProgress: Boolean = false): String {
        val rated = rows.filter { it.band != null }
        if (rated.isEmpty()) return "Not enough data yet to rate these factors."
        val opt = rated.count { it.band == FactorBand.OPTIMAL }
        val worst = rated.filter { it.band == FactorBand.POOR }.ifEmpty { rated.filter { it.band == FactorBand.SUFFICIENT } }
        return when {
            opt == rated.size -> "All ${rated.size} factors are optimal${if (inProgress) " so far" else ""}."
            worst.first().band == FactorBand.POOR ->
                "${names(worst.map { it.label })} held it back${if (opt > 0) "; $opt of ${rated.size} factors are optimal" else ""}."
            else -> "Room to improve: ${names(worst.map { it.label }).replaceFirstChar { it.lowercase() }}${if (opt > 0) "; $opt of ${rated.size} factors are optimal" else ""}."
        }
    }
    private fun names(l: List<String>): String = when (l.size) { 1 -> l[0]; 2 -> "${l[0]} and ${l[1].lowercase()}"; else -> l.dropLast(1).joinToString(", ") + " and " + l.last().lowercase() }

    // ------------------------------------------------------------------------------------------- STRAIN

    fun strain(d: DailyScore?, all: List<DailyScore>, now: LocalDateTime = LocalDateTime.now()): Understanding {
        val rec = d?.recovery?.score
        val tgt = target(rec)
        val live = inProgress(d, now)
        val s = d?.strain
        val rows = mutableListOf<UFactor>()
        // A growing-through-the-day factor is never "Poor" before the evening: there's still time.
        fun soft(b: FactorBand) = if (live && b == FactorBand.POOR) FactorBand.SUFFICIENT else b
        s?.strain?.let { v ->
            val band = when {
                v > tgt.last + 2 -> FactorBand.POOR
                v >= tgt.first && v <= tgt.last -> FactorBand.OPTIMAL
                v > tgt.last -> FactorBand.SUFFICIENT
                v >= tgt.first - 2 -> FactorBand.SUFFICIENT
                else -> soft(FactorBand.POOR)
            }
            val explain = when {
                v > tgt.last + 2 -> "Well past what ${rec?.let { "a $it% recovery" } ?: "today"} supports. Keep the rest of the day easy."
                v > tgt.last -> "A little over target. Fine once in a while; extra sleep tonight helps."
                v >= tgt.first -> "Right in your target for ${rec?.let { "a $it% recovery" } ?: "today"}."
                live -> "${f1(tgt.first - v)} below target so far. A ${if (tgt.first - v > 4) "proper workout" else "brisk walk or short session"} gets you there."
                else -> "Below target: a lighter day than your recovery allowed."
            }
            rows += UFactor("target", "Strain vs target", "${f1(v)} · aim ${tgt.first}–${tgt.last}", clamp01(v / 21), listOf(tgt.first / 21f, tgt.last / 21f), band, explain)
        }
        s?.let {
            val z = it.zoneMinutes.drop(2).sum()
            val b = soft(bandHigh(z, 5.0, 20.0))
            rows += UFactor("zones", "Time in zones 3–5", "${z.roundToInt()} min", clamp01(z / 60), listOf(5 / 60f, 20 / 60f), b,
                when (b) {
                    FactorBand.OPTIMAL -> "Minutes above 70% of your max heart rate. This is what builds strain fastest."
                    FactorBand.SUFFICIENT -> "Some hard minutes. 20+ above 70% of max HR is a solid training day."
                    FactorBand.POOR -> "Barely any time above 70% of max HR, so strain stayed low."
                })
        }
        d?.exerciseMin?.let { m ->
            val b = soft(bandHigh(m, 15.0, 30.0))
            rows += UFactor("exercise", "Exercise logged", "${m.roundToInt()} min", clamp01(m / 60), listOf(15 / 60f, 30 / 60f), b,
                when (b) {
                    FactorBand.OPTIMAL -> "30+ minutes of workouts from your watch or Pulse."
                    FactorBand.SUFFICIENT -> "Some exercise. 30 minutes a day is the everyday target."
                    FactorBand.POOR -> "Little or no logged exercise; strain came from daily movement."
                })
        }
        if (d != null) (d.activeKcal ?: d.totalKcal)?.let { kc ->
            val active = d.activeKcal != null
            val usual = priorMean(all, d, fullDay = true) { x -> if (active) x.activeKcal else x.totalKcal }
            if (usual != null && usual > 0) {
                val ratio = kc / usual
                val b = soft(bandHigh(ratio, 0.6, 0.9))
                rows += UFactor("energy", if (active) "Active energy" else "Energy", "${kc.roundToInt()} · usual ${usual.roundToInt()} kcal",
                    clamp01(ratio / 1.5), listOf(0.6f / 1.5f, 0.9f / 1.5f), b,
                    when {
                        ratio >= 1.15 -> "${((ratio - 1) * 100).roundToInt()}% more than a typical day for you."
                        ratio >= 0.9 -> "About a normal day's energy for you."
                        live -> "${((1 - ratio) * 100).roundToInt()}% under your full-day normal so far."
                        else -> "${((1 - ratio) * 100).roundToInt()}% under a typical day for you."
                    })
            }
        }
        s?.takeIf { it.coverageMin > 0 }?.let {
            val h = it.coverageMin / 60
            val b = soft(bandHigh(h, 12.0, 20.0))
            rows += UFactor("coverage", "Watch wear", "${hm(it.coverageMin)} h", clamp01(h / 24), listOf(0.5f, 20 / 24f), b,
                if (b == FactorBand.OPTIMAL) "Heart rate covered most of the day, so strain is complete."
                else "Strain only counts minutes your watch saw. Gaps mean it reads low.")
        }

        val v = s?.strain
        val explainer = "Strain is how much load your heart handled today, on a 0–21 scale built from every minute of heart rate. " +
            "It's logarithmic: going from 14 to 18 takes far more than going from 4 to 8. 0–9 is light, 10–13 moderate, 14–17 high, 18–21 all-out. " +
            "A good day lands inside your target, which follows your recovery: " +
            (if (rec != null) "at $rec% today, that's ${tgt.first}–${tgt.last}. " else "until recovery is ready, ${tgt.first}–${tgt.last} is a sensible day. ") +
            "Optimal recovery (67%+) aims 14–17, Fair (34–66%) 10–13, Low 5–9."
        val ov = strainOverview(v, rec, tgt, live, rows)
        return Understanding("strain", "Understand your Strain", rows, summarize(rows, live), "What Strain means", explainer, ov)
    }

    private fun strainOverview(v: Double?, rec: Int?, tgt: IntRange, live: Boolean, rows: List<UFactor>): Overview {
        if (v == null) return Overview("No strain yet today.", "Pulse needs heart rate from your watch to build it.", "Wear your watch and sync; strain appears after the first hour.")
        val what = "Strain is ${f1(v)}${if (live) " so far" else ""}, a ${strainLevel(v)} day against a ${tgt.first}–${tgt.last} target${rec?.let { " for $it% recovery" } ?: ""}."
        val zones = rows.firstOrNull { it.key == "zones" }?.value
        val ex = rows.firstOrNull { it.key == "exercise" }?.value
        val why = when {
            ex != null && rows.first { it.key == "exercise" }.band == FactorBand.OPTIMAL -> "It comes mostly from $ex of exercise${zones?.let { ", with $it in zones 3–5" } ?: ""}."
            zones != null -> "It comes from $zones in zones 3–5${ex?.let { " and $it of logged exercise" } ?: ""}."
            else -> ""
        }
        val next = when {
            v > tgt.last + 2 -> "Keep the rest of today easy and get to bed early."
            v > tgt.last -> "You've hit today's target; recovery-pace movement only from here."
            v >= tgt.first -> if (live) "You're in range: an easy walk is fine, skip another hard session." else "Good balance: repeat this when recovery is similar."
            live -> "Add about ${(tgt.first - v).let { if (it > 4) "a 40-minute workout" else "20–30 minutes of brisk activity" }} to reach your target."
            else -> "Tomorrow, add a session if recovery is Optimal or Fair."
        }
        return Overview(what, why, next)
    }

    // ------------------------------------------------------------------------------------------- RECOVERY

    fun recovery(d: DailyScore?, all: List<DailyScore>): Understanding {
        val r = d?.recovery
        val rows = mutableListOf<UFactor>()
        // z is oriented "higher = better" in RecoveryCalculator; bar spans z −2…+1 (0.67 = your normal).
        fun zFrac(z: Double) = clamp01((z + 2) / 3)
        val zTicks = listOf(zFrac(-1.0), zFrac(-0.25))
        fun zBand(z: Double) = when { z >= -0.25 -> FactorBand.OPTIMAL; z >= -1.0 -> FactorBand.SUFFICIENT; else -> FactorBand.POOR }
        if (d != null && r != null) {
            val hrv = d.hrvRmssd?.takeIf { it > 0 }
            if (hrv != null) {
                val z = r.zHrv
                rows += UFactor("hrv", "HRV", "${hrv.roundToInt()} ms${r.hrvBaselineMean?.let { " · usual ${it.roundToInt()}" } ?: ""}",
                    z?.let { zFrac(it) } ?: 0f, zTicks, z?.let { zBand(it) },
                    when {
                        z == null -> "Pulse needs ${4 - r.baselineDays.coerceAtMost(4)} more nights to learn your normal."
                        z >= 0.5 -> "Above your normal: your nervous system bounced back well."
                        z >= -0.25 -> "Right around your normal."
                        z >= -1.0 -> "A bit under your normal. Common after hard training, late meals or alcohol."
                        else -> "Well under your normal: the biggest drag on recovery today."
                    })
            }
            d.restingHr?.takeIf { it > 0 }?.let { rhr ->
                val z = r.zRhr
                rows += UFactor("rhr", "Resting heart rate", "${rhr.roundToInt()} bpm${r.rhrBaselineMean?.let { " · usual ${it.roundToInt()}" } ?: ""}",
                    z?.let { zFrac(it) } ?: 0f, zTicks, z?.let { zBand(it) },
                    when {
                        z == null -> "Still learning your normal."
                        z >= 0.5 -> "Lower than usual, a sign your heart is rested."
                        z >= -0.25 -> "Right around your normal."
                        z >= -1.0 -> "Slightly raised. Often follows a hard day or a short night."
                        else -> "Clearly raised. Can be fatigue, stress, heat or a bug coming on."
                    })
            }
            d.sleep.performance?.takeIf { d.sleep.inBedMin > 0 }?.let { p ->
                val b = bandHigh(p, 0.70, 0.85)
                rows += UFactor("sleep", "Sleep vs need", "${hm(d.sleep.asleepMin)} of ${hm(d.sleep.needMin)}", clamp01(p), listOf(0.70f, 0.85f), b,
                    when (b) {
                        FactorBand.OPTIMAL -> "You got 85%+ of the sleep you needed."
                        FactorBand.SUFFICIENT -> "Short of your need by ${hm(d.sleep.needMin - d.sleep.asleepMin)}."
                        FactorBand.POOR -> "Well short of your need, which pulls recovery down."
                    })
            }
            d.respRate?.takeIf { it > 0 }?.let { rr ->
                val z = r.zResp
                val usual = priorMean(all, d) { it.respRate }
                // zResp ≤ 0 (any deviation counts against you): steadiness bar 1 = exactly your normal.
                rows += UFactor("breathing", "Breathing rate", "${f1(rr)} rpm${usual?.let { " · usual ${f1(it)}" } ?: ""}",
                    z?.let { clamp01(1 + it / 3) } ?: 0f, listOf(0.5f, 1 - 0.5f / 3), z?.let { when { it >= -0.5 -> FactorBand.OPTIMAL; it >= -1.5 -> FactorBand.SUFFICIENT; else -> FactorBand.POOR } },
                    when {
                        z == null -> "Still learning your normal."
                        z >= -0.5 -> "Steady, right at your normal."
                        z >= -1.5 -> "A little off your normal; worth watching if it stays."
                        else -> "Clearly off your normal, often an early sign of illness or overreaching."
                    })
            }
        }
        val explainer = "Recovery (0–100%) is how ready your body is to take on strain today. Pulse reads last night's HRV, resting heart rate, sleep and breathing " +
            "and compares each with your own 30-day normal, not anyone else's. 67%+ (Optimal, green) means go for a hard day, 34–66% (Fair, yellow) means train but keep the hardest efforts short, " +
            "under 34% (Low, red) means easy movement and an early night."
        val ov = recoveryOverview(d, rows)
        val summary = if (r?.status == RecoveryStatus.CALIBRATING) "Calibrating: ${r.baselineDays}/4 nights so far. Factors get rated once Pulse knows your normal."
            else summarize(rows)
        return Understanding("recovery", "Understand your Recovery", rows, summary, "What Recovery means", explainer, ov)
    }

    private fun recoveryOverview(d: DailyScore?, rows: List<UFactor>): Overview {
        val r = d?.recovery
        val rec = r?.score
        if (r == null || r.status == RecoveryStatus.NO_DATA) return Overview("No recovery yet today.", "It needs last night's resting heart rate or HRV.", "Wear your watch to bed and sync in the morning.")
        if (rec == null) return Overview("Recovery is still calibrating (${r.baselineDays}/4 nights).", "Pulse needs a few nights to learn your normal HRV and resting heart rate.", "Treat today as a normal day: aim for a strain of ${targetText(null)}.")
        val state = if (rec >= 67) "Optimal" else if (rec >= 34) "Fair" else "Low"
        val what = "Recovery is $rec%, $state."
        // Biggest movers by weighted z (same weights as the score).
        val movers = listOfNotNull(
            r.zHrv?.let { Triple(it * 0.5, "HRV", rows.firstOrNull { x -> x.key == "hrv" }?.value) },
            r.zRhr?.let { Triple(it * if (r.zHrv != null) 0.25 else 0.55, "resting HR", rows.firstOrNull { x -> x.key == "rhr" }?.value) },
            r.zSleep?.let { Triple(it * if (r.zHrv != null) 0.15 else 0.35, "sleep", rows.firstOrNull { x -> x.key == "sleep" }?.value) },
            r.zResp?.let { Triple(it * 0.10, "breathing", rows.firstOrNull { x -> x.key == "breathing" }?.value) },
        ).sortedByDescending { abs(it.first) }.take(2)
        val why = if (movers.isEmpty()) "" else movers.mapIndexed { i, (z, name, v) ->
            val dir = when { abs(z) < 0.08 -> "was steady"; z > 0 -> "helped"; else -> "pulled it down" }
            "${if (i == 0 && name != "HRV") name.replaceFirstChar { it.uppercase() } else name} $dir${v?.let { " ($it)" } ?: ""}"
        }.joinToString("; ", postfix = ".")
        val tgt = targetText(rec)
        val next = when {
            rec >= 67 -> "Good day to push: aim for a strain of $tgt."
            rec >= 34 -> "Train, but keep the hardest efforts short: aim for a strain of $tgt."
            else -> "Keep it easy (strain $tgt) and get to bed early tonight."
        }
        return Overview(what, why, next)
    }

    // ------------------------------------------------------------------------------------------- SLEEP

    fun sleep(d: DailyScore?, all: List<DailyScore>): Understanding {
        val sl = d?.sleep
        val rows = mutableListOf<UFactor>()
        if (sl != null && sl.inBedMin > 0) {
            sl.performance?.let { p ->
                val b = bandHigh(p, 0.70, 0.85)
                rows += UFactor("hours", "Hours vs needed", pct(p), clamp01(p), listOf(0.70f, 0.85f), b,
                    "${hm(sl.asleepMin)} of ${hm(sl.needMin)}. " + when (b) {
                        FactorBand.OPTIMAL -> "85%+ of what your body needed."
                        FactorBand.SUFFICIENT -> "${hm(sl.needMin - sl.asleepMin)} short of your need."
                        FactorBand.POOR -> "${hm(sl.needMin - sl.asleepMin)} short, the main drag on sleep."
                    })
            }
            val c = SleepTiming.consistencyShown(all)
            rows += UFactor("consistency", "Sleep consistency", c?.let { pct(it) } ?: "Needs 3 nights", c?.let { clamp01(it) } ?: 0f, listOf(0.70f, 0.80f),
                c?.let { bandHigh(it, 0.70, 0.80) },
                when {
                    c == null -> "Rated once Pulse has 3 nights of bed and wake times."
                    c >= 0.80 -> "Bed and wake times close to your last week. Keep it up."
                    c >= 0.70 -> "Mostly regular. Within ±30 min of your usual times scores best."
                    else -> "Bed or wake times moved a lot vs your last week, which makes sleep lighter."
                })
            if (sl.stagesAvailable) {
                sl.efficiency?.let { e ->
                    val b = bandHigh(e, 0.80, 0.90)
                    rows += UFactor("efficiency", "Sleep efficiency", pct(e), clamp01(e), listOf(0.80f, 0.90f), b,
                        when (b) {
                            FactorBand.OPTIMAL -> "Asleep for almost all your time in bed."
                            FactorBand.SUFFICIENT -> "Some time awake in bed (${sl.awakeMin.roundToInt()} min)."
                            FactorBand.POOR -> "A lot of time awake in bed (${sl.awakeMin.roundToInt()} min)."
                        })
                }
                sl.restorativeShare?.let { rs ->
                    val b = bandHigh(rs, 0.30, 0.40)
                    rows += UFactor("restorative", "Deep + REM", "${hm(sl.deepMin + sl.remMin)} · ${pct(rs)}", clamp01(rs / 0.6), listOf(0.30f / 0.6f, 0.40f / 0.6f), b,
                        when (b) {
                            FactorBand.OPTIMAL -> "Plenty of the deep and REM sleep that does the repair work."
                            FactorBand.SUFFICIENT -> "A fair share of deep and REM. 40%+ is ideal."
                            FactorBand.POOR -> "Little deep and REM sleep; late meals, alcohol and screens cut it."
                        })
                }
            }
            val debt = sl.debtMin
            val b = bandLow(debt, 30.0, 90.0)
            rows += UFactor("debt", "Sleep debt", if (debt < 1) "None" else "${hm(debt)} h", clamp01(debt / 180), listOf(30 / 180f, 90 / 180f), b,
                when (b) {
                    FactorBand.OPTIMAL -> "Little or no shortfall over the past week."
                    FactorBand.SUFFICIENT -> "A small shortfall from recent nights; part is added to tonight's need."
                    FactorBand.POOR -> "Recent short nights add up. Tonight's need is higher to pay it back."
                })
        }
        val need = sl?.needMin?.takeIf { it > 0 }
        val explainer = "Your sleep score blends how much of your sleep need you got with how efficient, deep and regular the night was. " +
            "Need isn't a fixed 8 hours: it's your 7:30 base, plus extra after a hard strain day and to repay recent short nights" +
            (need?.let { ", so tonight's need is ${hm(it)}." } ?: ".") + " 85%+ is optimal, 70–84% sufficient, under 70% poor."
        return Understanding("sleep", "Understand your Sleep", rows, summarize(rows), "What your Sleep score means", explainer, sleepOverview(d, rows))
    }

    private fun sleepOverview(d: DailyScore?, rows: List<UFactor>): Overview {
        val sl = d?.sleep
        if (sl == null || sl.inBedMin <= 0) return Overview("No sleep recorded for last night.", "Pulse didn't get a sleep session from your watch.", "Wear your watch to bed and sync in the morning.")
        val what = "You slept ${hm(sl.asleepMin)} of the ${hm(sl.needMin)} you needed${sl.score?.let { ", a sleep score of $it%" } ?: ""}."
        val rated = rows.filter { it.band != null }
        val worst = rated.firstOrNull { it.band == FactorBand.POOR } ?: rated.firstOrNull { it.band == FactorBand.SUFFICIENT }
        val best = rated.firstOrNull { it.band == FactorBand.OPTIMAL && it.key != "debt" }
        val why = when {
            worst != null && best != null -> "${best.label} was strong (${best.value}); ${worst.label.lowercase()} held it back (${worst.value})."
            worst != null -> "${worst.label} held it back (${worst.value})."
            best != null -> "Every factor was optimal, led by ${best.label.lowercase()} (${best.value})."
            else -> ""
        }
        val next = when (worst?.key) {
            "hours", "debt" -> "Give yourself a longer night: tonight's need is ${hm(sl.needMin)} including debt."
            "consistency" -> "Go to bed within 30 minutes of your usual time tonight."
            "efficiency" -> "Keep the room cool and dark, and get up if you can't sleep for 20 minutes."
            "restorative" -> "Finish eating and drinking alcohol 3 hours before bed to protect deep and REM sleep."
            else -> "Keep the same bed and wake times tonight."
        }
        return Overview(what, why, next)
    }

    /** Factor bands for the AI summary (so the AI names the same drivers the page shows). */
    fun bandsFor(u: Understanding): Map<String, String> = u.rows.filter { it.band != null }.associate { it.key to "${it.band!!.label.lowercase()} (${it.value})" }
}
