package com.deb.pulse.importer.apple

import org.xmlpull.v1.XmlPullParser
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.CancellationException

/** One `<Record>` of export.xml that Pulse uses (quantity or category sample). */
data class AppleRecord(
    val type: AppleType,
    val source: String,
    val start: Instant,
    val end: Instant,
    /** Converted to Pulse units: bpm, ms, count, kcal, kg, m, percent (0-100), mL/kg/min, breaths/min. Sleep: 0. */
    val value: Double,
    /** Sleep analysis category (null for quantities). */
    val sleep: AppleSleep? = null,
)

/** One `<Workout>`: HKWorkoutActivityType raw name plus totals in Pulse units. */
data class AppleWorkout(
    val activityType: String,
    val source: String,
    val start: Instant,
    val end: Instant,
    val kcal: Double?,
    val distanceKm: Double?,
)

enum class AppleType(val hk: String, val label: String) {
    HEART_RATE("HKQuantityTypeIdentifierHeartRate", "Heart rate"),
    RESTING_HR("HKQuantityTypeIdentifierRestingHeartRate", "Resting heart rate"),
    HRV_SDNN("HKQuantityTypeIdentifierHeartRateVariabilitySDNN", "HRV (SDNN)"),
    STEPS("HKQuantityTypeIdentifierStepCount", "Steps"),
    ACTIVE_ENERGY("HKQuantityTypeIdentifierActiveEnergyBurned", "Active energy"),
    BASAL_ENERGY("HKQuantityTypeIdentifierBasalEnergyBurned", "Resting energy"),
    SLEEP("HKCategoryTypeIdentifierSleepAnalysis", "Sleep"),
    WEIGHT("HKQuantityTypeIdentifierBodyMass", "Weight"),
    HEIGHT("HKQuantityTypeIdentifierHeight", "Height"),
    BODY_FAT("HKQuantityTypeIdentifierBodyFatPercentage", "Body fat"),
    LEAN_MASS("HKQuantityTypeIdentifierLeanBodyMass", "Lean mass"),
    VO2MAX("HKQuantityTypeIdentifierVO2Max", "VO2 max"),
    SPO2("HKQuantityTypeIdentifierOxygenSaturation", "Blood oxygen"),
    RESPIRATORY("HKQuantityTypeIdentifierRespiratoryRate", "Breathing rate");

    companion object {
        private val byHk = entries.associateBy { it.hk }
        fun of(hk: String?): AppleType? = hk?.let { byHk[it] }
    }
}

enum class AppleSleep { IN_BED, ASLEEP, CORE, DEEP, REM, AWAKE }

/** What to keep: civil-day range (inclusive, null = no bound) checked on the sample's end time. */
data class AppleFilter(val from: Instant? = null, val to: Instant? = null) {
    fun keeps(start: Instant, end: Instant) = (from == null || !end.isBefore(from)) && (to == null || start.isBefore(to))
}

/**
 * Streaming reader for the iPhone Health app's export.xml (Health › profile › Export All Health Data → export.zip).
 * Never builds a DOM: the file is often over 1 GB. Unknown record types are skipped without allocating; every
 * [CHECK_EVERY] elements it polls [cancelled] and reports [onTick] so the caller can show progress (bytes read).
 */
class AppleHealthParser(
    private val filter: AppleFilter = AppleFilter(),
    private val cancelled: () -> Boolean = { false },
    private val onTick: () -> Unit = {},
) {
    companion object {
        const val CHECK_EVERY = 2_000
        /** "2024-03-01 07:12:44 +0530" */
        private val FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss Z")

        fun date(s: String?): Instant? = if (s.isNullOrBlank()) null else runCatching { OffsetDateTime.parse(s.trim(), FMT).toInstant() }.getOrNull()

        fun sleepOf(v: String?): AppleSleep? = when (v) {
            "HKCategoryValueSleepAnalysisInBed" -> AppleSleep.IN_BED
            "HKCategoryValueSleepAnalysisAsleep", "HKCategoryValueSleepAnalysisAsleepUnspecified" -> AppleSleep.ASLEEP
            "HKCategoryValueSleepAnalysisAsleepCore" -> AppleSleep.CORE
            "HKCategoryValueSleepAnalysisAsleepDeep" -> AppleSleep.DEEP
            "HKCategoryValueSleepAnalysisAsleepREM" -> AppleSleep.REM
            "HKCategoryValueSleepAnalysisAwake" -> AppleSleep.AWAKE
            else -> null
        }

        /** Unit conversion into Pulse units; null = a unit Pulse doesn't know (the sample is skipped and counted). */
        fun convert(t: AppleType, value: Double, unit: String?): Double? {
            val u = unit?.trim().orEmpty()
            return when (t) {
                AppleType.HEART_RATE, AppleType.RESTING_HR, AppleType.RESPIRATORY -> when (u) { "count/min", "", "count/s" -> if (u == "count/s") value * 60 else value; else -> null }
                AppleType.HRV_SDNN -> when (u) { "ms", "" -> value; "s" -> value * 1000; else -> null }
                AppleType.STEPS -> value
                AppleType.ACTIVE_ENERGY, AppleType.BASAL_ENERGY -> when (u) { "kcal", "Cal", "" -> value; "kJ" -> value / 4.184; "cal" -> value / 1000; else -> null }
                AppleType.WEIGHT, AppleType.LEAN_MASS -> when (u) { "kg", "" -> value; "lb" -> value * 0.45359237; "g" -> value / 1000; "st" -> value * 6.35029318; else -> null }
                AppleType.HEIGHT -> when (u) { "m", "" -> value; "cm" -> value / 100; "ft" -> value * 0.3048; "in" -> value * 0.0254; else -> null }
                // Apple stores fractions (0.21 = 21 %) with unit "%".
                AppleType.BODY_FAT, AppleType.SPO2 -> if (value <= 1.0) value * 100 else value
                AppleType.VO2MAX -> value
                AppleType.SLEEP -> 0.0
            }
        }

        private fun energyKcal(v: Double?, unit: String?): Double? = v?.let { convert(AppleType.ACTIVE_ENERGY, it, unit) }
        private fun km(v: Double?, unit: String?): Double? = v?.let { when (unit?.trim()) { "km", null, "" -> it; "mi" -> it * 1.609344; "m" -> it / 1000; "yd" -> it * 0.0009144; else -> null } }
    }

    var records = 0L; private set
    var workouts = 0L; private set
    var skipped = 0L; private set

    /** Reads to the end of the document (or until [cancelled], which throws CancellationException). */
    fun parse(p: XmlPullParser, onRecord: (AppleRecord) -> Unit, onWorkout: (AppleWorkout) -> Unit) {
        var n = 0
        // Inside a <Workout>: totals may come from WorkoutStatistics children (iOS 16+).
        var w: Array<String?>? = null
        var wKcal: Double? = null; var wKm: Double? = null
        var ev = p.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) {
                if (++n % CHECK_EVERY == 0) { if (cancelled()) throw CancellationException("cancelled"); onTick() }
                when (p.name) {
                    "Record" -> record(p, onRecord)
                    "Workout" -> {
                        w = arrayOf(p.getAttributeValue(null, "workoutActivityType"), p.getAttributeValue(null, "sourceName"),
                            p.getAttributeValue(null, "startDate"), p.getAttributeValue(null, "endDate"))
                        wKcal = energyKcal(p.getAttributeValue(null, "totalEnergyBurned")?.toDoubleOrNull(), p.getAttributeValue(null, "totalEnergyBurnedUnit"))
                        wKm = km(p.getAttributeValue(null, "totalDistance")?.toDoubleOrNull(), p.getAttributeValue(null, "totalDistanceUnit"))
                    }
                    "WorkoutStatistics" -> if (w != null) {
                        val type = p.getAttributeValue(null, "type")
                        val sum = p.getAttributeValue(null, "sum")?.toDoubleOrNull()
                        val unit = p.getAttributeValue(null, "unit")
                        if (type == AppleType.ACTIVE_ENERGY.hk && wKcal == null) wKcal = energyKcal(sum, unit)
                        if (type != null && type.startsWith("HKQuantityTypeIdentifierDistance") && wKm == null) wKm = km(sum, unit)
                    }
                }
            } else if (ev == XmlPullParser.END_TAG && p.name == "Workout") {
                val a = w
                if (a != null) {
                    val s = date(a[2]); val e = date(a[3])
                    if (s != null && e != null && !e.isBefore(s) && filter.keeps(s, e)) {
                        workouts++
                        onWorkout(AppleWorkout(a[0] ?: "HKWorkoutActivityTypeOther", a[1] ?: "Apple Health", s, e, wKcal, wKm))
                    } else skipped++
                }
                w = null; wKcal = null; wKm = null
            }
            ev = p.next()
        }
    }

    private fun record(p: XmlPullParser, onRecord: (AppleRecord) -> Unit) {
        val t = AppleType.of(p.getAttributeValue(null, "type")) ?: return
        val s = date(p.getAttributeValue(null, "startDate")); val e = date(p.getAttributeValue(null, "endDate"))
        if (s == null || e == null || e.isBefore(s)) { skipped++; return }
        if (!filter.keeps(s, e)) return
        val src = p.getAttributeValue(null, "sourceName") ?: "Apple Health"
        val raw = p.getAttributeValue(null, "value")
        if (t == AppleType.SLEEP) {
            val c = sleepOf(raw) ?: run { skipped++; return }
            records++
            onRecord(AppleRecord(t, src, s, e, 0.0, c))
            return
        }
        val v = raw?.toDoubleOrNull()?.let { convert(t, it, p.getAttributeValue(null, "unit")) }
        if (v == null || !v.isFinite()) { skipped++; return }
        records++
        onRecord(AppleRecord(t, src, s, e, v))
    }
}
