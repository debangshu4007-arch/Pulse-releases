package com.deb.pulse.importer.apple

import androidx.health.connect.client.records.ExerciseSessionRecord as R
import com.deb.pulse.score.CachedDay
import com.deb.pulse.score.DailyInputs
import com.deb.pulse.score.DayBuilder
import com.deb.pulse.score.ExerciseRaw
import com.deb.pulse.score.HrDaily
import com.deb.pulse.score.HrSample
import com.deb.pulse.score.PhaseData
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.Stage
import com.deb.pulse.score.StageSpan
import com.deb.pulse.score.StrainCalculator
import com.deb.pulse.score.Timed
import com.deb.pulse.score.UserProfile
import com.deb.pulse.sources.OriginDay
import com.deb.pulse.sources.SourceMetric
import com.deb.pulse.sources.SourceResolver
import com.deb.pulse.sources.Span
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** An imported workout, kept with the day data (and used for dedupe on re-import). */
data class ImportedWorkout(val start: Instant, val end: Instant, val hcType: Int, val title: String, val kcal: Double?, val distanceKm: Double?, val source: String) {
    val key: String get() = "${start.epochSecond}-${end.epochSecond}-$hcType"
}

/** Result of one import: the day inputs to store plus what is shown on the import summary. */
data class AppleImportResult(
    val days: List<CachedDay>,
    val workouts: List<ImportedWorkout>,
    /** Body metrics per reading (weight kg, height m, body fat %, lean kg, VO2 max), one origin per day. */
    val body: Map<AppleType, List<Timed>>,
    /** HRV as Apple measures it (SDNN, ms). Not fed into Recovery, which uses RMSSD. */
    val hrvSdnn: List<Timed>,
    val counts: Map<AppleType, Long>,
    val sources: Set<String>,
    val first: LocalDate?,
    val last: LocalDate?,
)

/**
 * Turns parsed export.xml samples into Pulse day inputs, memory-bounded for multi-year exports: heart rate goes into
 * per-day minute arrays, steps and energy into per-origin hourly buckets, everything else into small lists.
 * Overlaps are resolved like Health Connect sources (iPhone + Apple Watch never double count):
 * - steps / energy: per hour, the resolver's origin (Watch over iPhone) supplies the hour;
 * - sleep: one origin per night; workouts: de-duplicated by time overlap; point readings: one origin per day.
 */
class AppleHealthAggregator(private val zone: ZoneId) {
    companion object {
        /** Apple sources → origin ids the sources catalog ranks (Watch = wearable, iPhone = phone, known apps by name). */
        fun originOf(source: String): String {
            val s = source.lowercase()
            return when {
                "watch" in s -> "apple.watch"
                "iphone" in s || "ipad" in s -> "apple.iphone"
                "oura" in s -> "com.ouraring.oura"
                "whoop" in s -> "com.whoop.android"
                "garmin" in s -> "com.garmin.android.apps.connectmobile"
                "polar" in s -> "fi.polar.polarflow"
                "withings" in s || "health mate" in s -> "com.withings.wiscale2"
                "eufy" in s -> "com.eufylife.smarthome"
                "fitbit" in s -> "com.fitbit.FitbitMobile"
                else -> "apple.app:$source"
            }
        }

        /** HKWorkoutActivityType → Health Connect exercise type (incl. Pulse's 22 sports). */
        fun hcType(hk: String): Int = when (hk.removePrefix("HKWorkoutActivityType")) {
            "Running" -> R.EXERCISE_TYPE_RUNNING
            "Walking" -> R.EXERCISE_TYPE_WALKING
            "Cycling" -> R.EXERCISE_TYPE_BIKING
            "HandCycling" -> R.EXERCISE_TYPE_BIKING
            "Swimming" -> R.EXERCISE_TYPE_SWIMMING_POOL
            "Hiking" -> R.EXERCISE_TYPE_HIKING
            "Elliptical" -> R.EXERCISE_TYPE_ELLIPTICAL
            "Rowing" -> R.EXERCISE_TYPE_ROWING_MACHINE
            "StairClimbing", "Stairs" -> R.EXERCISE_TYPE_STAIR_CLIMBING
            "TraditionalStrengthTraining", "FunctionalStrengthTraining" -> R.EXERCISE_TYPE_STRENGTH_TRAINING
            "HighIntensityIntervalTraining" -> R.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING
            "CoreTraining", "Flexibility", "Cooldown", "PreparationAndRecovery" -> R.EXERCISE_TYPE_STRETCHING
            "MindAndBody" -> R.EXERCISE_TYPE_YOGA
            "Yoga" -> R.EXERCISE_TYPE_YOGA
            "Pilates" -> R.EXERCISE_TYPE_PILATES
            "Barre" -> R.EXERCISE_TYPE_PILATES
            "Dance", "DanceInspiredTraining", "SocialDance", "CardioDance" -> R.EXERCISE_TYPE_DANCING
            "Tennis" -> R.EXERCISE_TYPE_TENNIS
            "TableTennis" -> R.EXERCISE_TYPE_TABLE_TENNIS
            "Badminton" -> R.EXERCISE_TYPE_BADMINTON
            "Squash" -> R.EXERCISE_TYPE_SQUASH
            "Cricket" -> R.EXERCISE_TYPE_CRICKET
            "Soccer" -> R.EXERCISE_TYPE_SOCCER
            "Basketball" -> R.EXERCISE_TYPE_BASKETBALL
            "Volleyball" -> R.EXERCISE_TYPE_VOLLEYBALL
            "Golf" -> R.EXERCISE_TYPE_GOLF
            "DiscSports" -> R.EXERCISE_TYPE_FRISBEE_DISC
            "Boxing", "Kickboxing" -> R.EXERCISE_TYPE_BOXING
            "MartialArts", "TaiChi" -> R.EXERCISE_TYPE_MARTIAL_ARTS
            "Climbing" -> R.EXERCISE_TYPE_ROCK_CLIMBING
            "SurfingSports" -> R.EXERCISE_TYPE_SURFING
            "SkatingSports" -> R.EXERCISE_TYPE_SKATING
            "Baseball" -> R.EXERCISE_TYPE_BASEBALL
            "Softball" -> R.EXERCISE_TYPE_SOFTBALL
            "Rugby" -> R.EXERCISE_TYPE_RUGBY
            "AmericanFootball" -> R.EXERCISE_TYPE_FOOTBALL_AMERICAN
            "AustralianFootball" -> R.EXERCISE_TYPE_FOOTBALL_AUSTRALIAN
            "Handball" -> R.EXERCISE_TYPE_HANDBALL
            "Fencing" -> R.EXERCISE_TYPE_FENCING
            "Gymnastics" -> R.EXERCISE_TYPE_GYMNASTICS
            "WaterPolo" -> R.EXERCISE_TYPE_WATER_POLO
            "Paddling", "PaddleSports" -> R.EXERCISE_TYPE_PADDLING
            "Sailing" -> R.EXERCISE_TYPE_SAILING
            "DownhillSkiing" -> R.EXERCISE_TYPE_SKIING
            "CrossCountrySkiing" -> R.EXERCISE_TYPE_SKIING
            "Snowboarding" -> R.EXERCISE_TYPE_SNOWBOARDING
            "SnowSports" -> R.EXERCISE_TYPE_SNOWSHOEING
            "Hockey" -> R.EXERCISE_TYPE_ICE_HOCKEY
            "Wheelchair", "WheelchairWalkPace", "WheelchairRunPace" -> R.EXERCISE_TYPE_WHEELCHAIR
            "JumpRope", "MixedCardio", "MixedMetabolicCardioTraining", "CrossTraining", "StepTraining", "Fitness Gaming", "FitnessGaming" -> R.EXERCISE_TYPE_EXERCISE_CLASS
            else -> R.EXERCISE_TYPE_OTHER_WORKOUT
        }

        /** Display name: Pulse's sports names where they exist ("Pickleball", "Hockey", "Kabaddi" have no HC type of their own). */
        fun title(hk: String, type: Int): String = when (hk.removePrefix("HKWorkoutActivityType")) {
            "Pickleball" -> "Pickleball"
            "Hockey" -> "Hockey"
            "TaiChi" -> "Tai chi"
            "Kickboxing" -> "Kickboxing"
            "JumpRope" -> "Jump rope"
            else -> com.deb.pulse.train.Activities.sessionTitle(null, type).let { if (it == "Workout") prettify(hk) else it }
        }

        private fun prettify(hk: String) = hk.removePrefix("HKWorkoutActivityType").replace(Regex("([a-z])([A-Z])"), "$1 $2").ifBlank { "Workout" }

        private fun stageOf(s: AppleSleep): Stage? = when (s) {
            AppleSleep.CORE -> Stage.LIGHT; AppleSleep.DEEP -> Stage.DEEP; AppleSleep.REM -> Stage.REM
            AppleSleep.AWAKE -> Stage.AWAKE; AppleSleep.ASLEEP -> Stage.ASLEEP_UNSPECIFIED; AppleSleep.IN_BED -> null
        }
    }

    private class DayHr { val sum = IntArray(1440); val cnt = ShortArray(1440); val max = ShortArray(1440) }

    private val hr = HashMap<LocalDate, DayHr>()
    /** (metric, day) → origin → 24 hourly totals. */
    private val hourly = HashMap<Pair<AppleType, LocalDate>, HashMap<String, DoubleArray>>()
    private val points = HashMap<AppleType, MutableList<Pair<String, Timed>>>()
    private val sleep = HashMap<String, MutableList<AppleRecord>>()
    private val workouts = mutableListOf<Span<AppleWorkout>>()
    private val counts = HashMap<AppleType, Long>()
    private val sources = HashSet<String>()

    fun add(r: AppleRecord) {
        counts[r.type] = (counts[r.type] ?: 0) + 1
        sources += r.source
        val o = originOf(r.source)
        when (r.type) {
            AppleType.HEART_RATE -> {
                val z = r.start.atZone(zone)
                val d = hr.getOrPut(z.toLocalDate()) { DayHr() }
                val m = z.hour * 60 + z.minute
                val bpm = r.value.toInt().coerceIn(20, 250)
                d.sum[m] += bpm; if (d.cnt[m] < Short.MAX_VALUE) d.cnt[m] = (d.cnt[m] + 1).toShort()
                if (bpm > d.max[m]) d.max[m] = bpm.toShort()
            }
            AppleType.STEPS, AppleType.ACTIVE_ENERGY, AppleType.BASAL_ENERGY -> spread(r.type, o, r.start, r.end, r.value)
            AppleType.SLEEP -> sleep.getOrPut(o) { mutableListOf() } += r
            else -> points.getOrPut(r.type) { mutableListOf() } += o to Timed(r.start, r.value)
        }
    }

    fun add(w: AppleWorkout) {
        sources += w.source
        workouts += Span(originOf(w.source), w.start, w.end, w)
    }

    /** Spreads a count over the hours it spans (proportional to time; a zero-length sample goes to its hour). */
    private fun spread(t: AppleType, o: String, s: Instant, e: Instant, v: Double) {
        val total = e.toEpochMilli() - s.toEpochMilli()
        if (total <= 0) { bucket(t, o, s, v); return }
        var cur = s
        while (cur.isBefore(e)) {
            val z = cur.atZone(zone)
            val next = minOf(e, z.withMinute(0).withSecond(0).withNano(0).plusHours(1).toInstant())
            bucket(t, o, cur, v * (next.toEpochMilli() - cur.toEpochMilli()) / total)
            cur = next
        }
    }

    private fun bucket(t: AppleType, o: String, at: Instant, v: Double) {
        val z = at.atZone(zone)
        hourly.getOrPut(t to z.toLocalDate()) { HashMap() }.getOrPut(o) { DoubleArray(24) }[z.hour] += v
    }

    /** Day total of [t]: per hour, the resolver's origin for that hour (never a sum across origins). */
    fun dayTotal(t: AppleType, d: LocalDate): Double? {
        val byOrigin = hourly[t to d] ?: return null
        val m = if (t == AppleType.STEPS) SourceMetric.STEPS else SourceMetric.CALORIES
        var total = 0.0
        for (h in 0 until 24) {
            val c = byOrigin.map { (o, a) -> OriginDay(o, a[h]) }.filter { it.completeness > 0 }
            if (c.isEmpty()) continue
            val o = SourceResolver.pick(m, c) ?: continue
            total += byOrigin.getValue(o)[h]
        }
        return total
    }

    private fun nights(): List<Pair<String, SleepNight>> {
        val out = mutableListOf<Pair<String, SleepNight>>()
        for ((o, recs) in sleep) {
            val sorted = recs.sortedBy { it.start }
            var group = mutableListOf<AppleRecord>()
            fun close() {
                if (group.isEmpty()) return
                val stages = group.mapNotNull { r -> stageOf(r.sleep!!)?.let { StageSpan(r.start, r.end, it) } }
                if (stages.any { it.stage != Stage.AWAKE }) out += o to SleepNight(group.minOf { it.start }, group.maxOf { it.end }, stages.sortedBy { it.start })
                group = mutableListOf()
            }
            for (r in sorted) {
                val last = group.maxOfOrNull { it.end }
                if (last != null && r.start.isAfter(last.plusSeconds(2 * 3600))) close()
                group += r
            }
            close()
        }
        return out
    }

    /** Builds day inputs (strain from minute heart rate with [profile]) for every day that has anything. */
    fun build(profile: UserProfile): AppleImportResult {
        val p = PhaseData()
        val allNights = nights()
        p.sleeps = SourceResolver.perDay(SourceMetric.SLEEP, allNights, { DayBuilder.wakeDate(it.second, zone) }, { it.first },
            { l -> l.sumOf { it.second.asleepMin * (if (it.second.hasStages) 1.15 else 1.0) } }, { it.second.end }).first.map { it.second }
        fun resolved(t: AppleType, m: SourceMetric): List<Timed> = SourceResolver.perDay(m, points[t].orEmpty(), { it.second.time.atZone(zone).toLocalDate() },
            { it.first }, { SourceResolver.pointCompleteness(it.size) }, { it.second.time }).first.map { it.second }.sortedBy { it.time }
        p.rhr = resolved(AppleType.RESTING_HR, SourceMetric.RESTING_HR)
        p.resp = resolved(AppleType.RESPIRATORY, SourceMetric.RESPIRATORY)
        p.spo2 = resolved(AppleType.SPO2, SourceMetric.SPO2)
        p.hrv = emptyList() // SDNN is not RMSSD: kept separately, never mixed into Recovery's baseline
        val ws = SourceResolver.dedupeSessions(SourceMetric.EXERCISE, workouts).map { s ->
            val w = s.value; val t = hcType(w.activityType)
            ImportedWorkout(w.start, w.end, t, title(w.activityType, t), w.kcal, w.distanceKm, w.source)
        }
        p.exercise = ws.map { it.start to it.end }
        p.exerciseRaw = ws.map { ExerciseRaw(it.start, it.end, it.title, it.hcType, com.deb.pulse.sources.SourceCatalog.APPLE_HEALTH) }
        p.activities = ws.map { com.deb.pulse.gh.ActivityInfo(it.title, it.start, it.end, source = "Apple Health") }

        val days = sortedSetOf<LocalDate>()
        days += hr.keys
        days += hourly.keys.map { it.second }
        p.sleeps!!.forEach { days += DayBuilder.wakeDate(it, zone) }
        listOf(p.rhr!!, p.resp!!, p.spo2!!).forEach { l -> l.forEach { days += it.time.atZone(zone).toLocalDate() } }
        ws.forEach { days += it.start.atZone(zone).toLocalDate() }

        for ((d, a) in hr) {
            val base = d.atStartOfDay(zone)
            val samples = (0 until 1440).filter { a.cnt[it] > 0 }.map { m ->
                HrSample(base.plusMinutes(m.toLong()).toInstant(), a.sum[m].toDouble() / a.cnt[m], a.max[m].toDouble())
            }
            if (samples.isEmpty()) continue
            p.hrRaw[d] = samples
            p.hrDaily[d] = HrDaily(samples.map { it.bpm }.average(), samples.minOf { it.bpm }, samples.maxOf { it.max })
            p.hrDailyDays += d
        }
        for (d in days) {
            dayTotal(AppleType.STEPS, d)?.let { p.steps[d] = Math.round(it) }
            val active = dayTotal(AppleType.ACTIVE_ENERGY, d)
            val basal = dayTotal(AppleType.BASAL_ENERGY, d)
            active?.let { p.activeKcal[d] = it }
            if (active != null && basal != null) p.totalKcal[d] = active + basal
            if (d in p.steps || active != null) p.aggDays += d
        }
        val out = mutableListOf<CachedDay>()
        if (days.isNotEmpty()) {
            // Chunked so a 10-year export never builds one giant list.
            for (part in days.toList().chunked(62)) {
                val built = DayBuilder.build(part.first(), part.last(), zone, p).associateBy { it.date }
                for (d in part) {
                    val b = built[d] ?: continue
                    val strain = if (b.hrSamples.isNotEmpty()) StrainCalculator.compute(b.hrSamples, b.restingHr, profile) else null
                    val inputs: DailyInputs = b.copy(hrSamples = emptyList(), strain = strain)
                    if (inputs.hasAnything()) out += CachedDay(inputs, true)
                }
            }
        }
        val body = listOf(AppleType.WEIGHT to SourceMetric.WEIGHT, AppleType.HEIGHT to SourceMetric.HEIGHT, AppleType.BODY_FAT to SourceMetric.BODY_FAT,
            AppleType.LEAN_MASS to SourceMetric.LEAN_MASS, AppleType.VO2MAX to SourceMetric.WEIGHT)
            .associate { (t, m) -> t to resolved(t, m) }.filterValues { it.isNotEmpty() }
        return AppleImportResult(out, ws, body, resolved(AppleType.HRV_SDNN, SourceMetric.HRV), counts.toMap(), sources.toSet(),
            out.minOfOrNull { it.inputs.date }, out.maxOfOrNull { it.inputs.date })
    }

    private fun DailyInputs.hasAnything() = sleep != null || restingHr != null || respRate != null || spo2 != null || (steps ?: 0) > 0 ||
        activeKcal != null || exerciseMin != null || (strain?.coverageMin ?: 0.0) > 0 || hrDayAvg != null
}
