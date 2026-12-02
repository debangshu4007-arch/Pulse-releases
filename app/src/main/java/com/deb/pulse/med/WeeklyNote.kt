package com.deb.pulse.med

import com.deb.pulse.data.store.HealthStore
import com.deb.pulse.score.DailyScore
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/** One night's sleep from the stored daily scores; [wakeDate] is the day it belongs to (DayBuilder.wakeDate). */
data class NightSleep(val wakeDate: LocalDate, val asleepMin: Double, val score: Int?, val bedtime: Instant?)

/**
 * The weekly note (PLAN item 5): nights after meditating vs nights without, from the Fitbit sleep data Pulse already
 * stores. Pattern wording only, never causal ("you slept longer on…", never "meditation improved…"), and suppressed
 * until both groups have [MIN_EACH] nights. Pure; [load] reads the store.
 */
object WeeklyNote {
    const val WINDOW_DAYS = 28
    const val MIN_EACH = 3
    const val MIN_TOTAL = 8
    /** Below these the two groups read as "about the same". */
    const val SAME_MIN = 10.0
    const val SAME_SCORE = 3.0
    /** A session at least this long counts for a night. */
    const val MIN_SESSION_SEC = 180
    /** Sessions from this time on the day before waking count for that night. */
    val DAY_START: LocalTime = LocalTime.of(4, 0)

    sealed class Note {
        abstract val meditatedNights: Int
        abstract val otherNights: Int
        data class Shown(val text: String, val caveat: String, override val meditatedNights: Int, override val otherNights: Int,
                         val avgAsleepMed: Double, val avgAsleepOther: Double, val avgScoreMed: Double?, val avgScoreOther: Double?) : Note()
        data class Suppressed(val reason: String, override val meditatedNights: Int, override val otherNights: Int) : Note()
    }

    const val CAVEAT = "This is a pattern in your own data, not proof that one causes the other."

    fun nights(scores: List<DailyScore>): List<NightSleep> = scores.filter { it.sleep.asleepMin > 0 }
        .map { NightSleep(it.date, it.sleep.asleepMin, it.sleep.score, it.sleep.bedtime) }

    /** Did a qualifying session end between 04:00 the day before waking and that night's bedtime (or 04:00 on waking day)? */
    fun meditatedBefore(n: NightSleep, entries: List<MedEntry>, zone: ZoneId): Boolean {
        val from = n.wakeDate.minusDays(1).atTime(DAY_START).atZone(zone).toInstant().toEpochMilli()
        val to = (n.bedtime ?: n.wakeDate.atTime(DAY_START).atZone(zone).toInstant()).toEpochMilli()
        return entries.any { it.listenedSec >= MIN_SESSION_SEC && it.endMs in from until to }
    }

    fun compute(entries: List<MedEntry>, nights: List<NightSleep>, today: LocalDate, zone: ZoneId): Note {
        val from = today.minusDays(WINDOW_DAYS.toLong() - 1)
        val window = nights.filter { !it.wakeDate.isBefore(from) && !it.wakeDate.isAfter(today) }.distinctBy { it.wakeDate }
        val (med, other) = window.partition { meditatedBefore(it, entries, zone) }
        if (window.size < MIN_TOTAL || med.size < MIN_EACH || other.size < MIN_EACH) {
            val reason = when {
                window.size < MIN_TOTAL -> "Not enough nights of sleep data yet (${window.size} of $MIN_TOTAL)."
                med.size < MIN_EACH -> "Meditate on ${MIN_EACH - med.size} more day${if (MIN_EACH - med.size == 1) "" else "s"} to compare your sleep."
                else -> "Needs at least $MIN_EACH nights without meditating to compare."
            }
            return Note.Suppressed(reason, med.size, other.size)
        }
        val aMed = med.map { it.asleepMin }.average(); val aOther = other.map { it.asleepMin }.average()
        val sMed = med.mapNotNull { it.score }.takeIf { it.size >= MIN_EACH }?.average()
        val sOther = other.mapNotNull { it.score }.takeIf { it.size >= MIN_EACH }?.average()
        val dMin = aMed - aOther
        val nM = "${med.size} night${if (med.size == 1) "" else "s"}"; val nO = "${other.size} night${if (other.size == 1) "" else "s"}"
        val scorePart = if (sMed != null && sOther != null) {
            val ds = sMed - sOther
            if (abs(ds) < SAME_SCORE) " Sleep score was about the same (${sMed.roundToInt()} vs ${sOther.roundToInt()})."
            else " Sleep score averaged ${sMed.roundToInt()} vs ${sOther.roundToInt()}."
        } else ""
        val text = if (abs(dMin) < SAME_MIN) {
            "Over the last 4 weeks you slept about the same on the $nM after you meditated (${hm(aMed)}) as on the $nO you didn't (${hm(aOther)}).$scorePart"
        } else {
            val more = if (dMin > 0) "longer" else "shorter"
            "Over the last 4 weeks, on the $nM after you meditated you slept ${hm(aMed)} on average, ${abs(dMin).roundToInt()} min $more than on the $nO you didn't.$scorePart"
        }
        return Note.Shown(text, CAVEAT, med.size, other.size, aMed, aOther, sMed, sOther)
    }

    /** Reads the last [WINDOW_DAYS] of scores from the store. */
    suspend fun load(store: HealthStore, entries: List<MedEntry>, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Note =
        compute(entries, nights(store.scores(today.minusDays(WINDOW_DAYS.toLong()), today)), today, zone)

    fun hm(min: Double): String { val m = min.roundToInt(); return "${m / 60} h ${"%02d".format(m % 60)} min" }
}
