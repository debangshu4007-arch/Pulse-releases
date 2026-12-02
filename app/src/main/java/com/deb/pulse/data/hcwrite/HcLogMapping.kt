package com.deb.pulse.data.hcwrite

import com.deb.pulse.log.BodyFat
import com.deb.pulse.log.BodyPosition
import com.deb.pulse.log.Bp
import com.deb.pulse.log.BpLocation
import com.deb.pulse.log.CheckIn
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.Height
import com.deb.pulse.log.LogIds
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.Meal
import com.deb.pulse.log.MealType
import com.deb.pulse.log.MeditationMode
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.Mindfulness
import com.deb.pulse.log.Supplement
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight

/**
 * v0.9 Health Connect write mapping (AUDIT-v0.9 §B), pure Kotlin: a [LogRecord] becomes zero or more [HcRecordSpec]s,
 * plain value objects that [AndroidHcLogClient] turns into androidx Records. No androidx types here, so every rule is
 * JVM-testable.
 *
 * Every spec carries clientRecordId = "pulse-log-<id>" and clientRecordVersion = updatedAt, so re-inserting an edit
 * replaces the HC record instead of duplicating it. The id is the same across the record types one log produces
 * (a weight with body composition -> Weight + BodyFat + LeanBodyMass + BodyWaterMass); HC client ids are unique per
 * record type, and deletes are issued per type.
 */

/** HC record types Pulse writes, with their permission strings (literal so this file stays androidx-free). */
enum class HcType(val recordName: String, val writePermission: String, val readPermission: String) {
    NUTRITION("NutritionRecord", "android.permission.health.WRITE_NUTRITION", "android.permission.health.READ_NUTRITION"),
    HYDRATION("HydrationRecord", "android.permission.health.WRITE_HYDRATION", "android.permission.health.READ_HYDRATION"),
    WEIGHT("WeightRecord", "android.permission.health.WRITE_WEIGHT", "android.permission.health.READ_WEIGHT"),
    HEIGHT("HeightRecord", "android.permission.health.WRITE_HEIGHT", "android.permission.health.READ_HEIGHT"),
    BODY_FAT("BodyFatRecord", "android.permission.health.WRITE_BODY_FAT", "android.permission.health.READ_BODY_FAT"),
    LEAN_BODY_MASS("LeanBodyMassRecord", "android.permission.health.WRITE_LEAN_BODY_MASS", "android.permission.health.READ_LEAN_BODY_MASS"),
    BODY_WATER_MASS("BodyWaterMassRecord", "android.permission.health.WRITE_BODY_WATER_MASS", "android.permission.health.READ_BODY_WATER_MASS"),
    BLOOD_PRESSURE("BloodPressureRecord", "android.permission.health.WRITE_BLOOD_PRESSURE", "android.permission.health.READ_BLOOD_PRESSURE"),
    /** Gated by HealthConnectFeatures.FEATURE_MINDFULNESS_SESSION (connect-client 1.1.0, experimental API). */
    MINDFULNESS("MindfulnessSessionRecord", "android.permission.health.WRITE_MINDFULNESS", "android.permission.health.READ_MINDFULNESS");

    /** Needs a Health Connect feature check before writing. */
    val needsFeature: Boolean get() = this == MINDFULNESS
}

/** HC mindfulness session types (MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_*). */
enum class HcMindfulnessType { MEDITATION, BREATHING, UNGUIDED }

/** One HC record to write. Times are epoch millis; offsets are seconds (null = unknown, allowed by HC). */
sealed interface HcRecordSpec {
    val type: HcType
    val clientRecordId: String
    val version: Long
}

data class NutritionSpec(
    override val clientRecordId: String, override val version: Long,
    val start: Long, val startOffsetSec: Int?, val end: Long, val endOffsetSec: Int?,
    val mealType: MealType, val name: String?,
    val kcal: Double?, val proteinG: Double?, val carbsG: Double?, val fatG: Double?,
    val fiberG: Double?, val sugarG: Double?, val sodiumG: Double?, val caffeineG: Double?,
) : HcRecordSpec { override val type get() = HcType.NUTRITION }

data class HydrationSpec(
    override val clientRecordId: String, override val version: Long,
    val start: Long, val startOffsetSec: Int?, val end: Long, val endOffsetSec: Int?, val liters: Double,
) : HcRecordSpec { override val type get() = HcType.HYDRATION }

data class WeightSpec(override val clientRecordId: String, override val version: Long, val time: Long, val offsetSec: Int?, val kg: Double) :
    HcRecordSpec { override val type get() = HcType.WEIGHT }

data class HeightSpec(override val clientRecordId: String, override val version: Long, val time: Long, val offsetSec: Int?, val meters: Double) :
    HcRecordSpec { override val type get() = HcType.HEIGHT }

data class BodyFatSpec(override val clientRecordId: String, override val version: Long, val time: Long, val offsetSec: Int?, val pct: Double) :
    HcRecordSpec { override val type get() = HcType.BODY_FAT }

data class LeanBodyMassSpec(override val clientRecordId: String, override val version: Long, val time: Long, val offsetSec: Int?, val kg: Double) :
    HcRecordSpec { override val type get() = HcType.LEAN_BODY_MASS }

data class BodyWaterMassSpec(override val clientRecordId: String, override val version: Long, val time: Long, val offsetSec: Int?, val kg: Double) :
    HcRecordSpec { override val type get() = HcType.BODY_WATER_MASS }

/** Pulse (bpm) is deliberately absent: writing a HeartRateRecord would feed strain. */
data class BloodPressureSpec(
    override val clientRecordId: String, override val version: Long, val time: Long, val offsetSec: Int?,
    val systolic: Int, val diastolic: Int, val position: BodyPosition, val location: BpLocation,
) : HcRecordSpec { override val type get() = HcType.BLOOD_PRESSURE }

data class MindfulnessSpec(
    override val clientRecordId: String, override val version: Long,
    val start: Long, val startOffsetSec: Int?, val end: Long, val endOffsetSec: Int?,
    val sessionType: HcMindfulnessType, val title: String,
) : HcRecordSpec { override val type get() = HcType.MINDFULNESS }

/**
 * Result of mapping one record. [specs] are written in order; the first is the primary record (its write decides
 * whether the row counts as synced). [cleanup] are types this metric can produce that this version doesn't (e.g. an
 * edit removed the body-fat reading from a weight), so the writer deletes the stale HC record of that type.
 * [skipped] names values HC would reject (outside HC's accepted range); they stay local.
 */
data class HcMapping(val specs: List<HcRecordSpec>, val cleanup: Set<HcType>, val skipped: List<String>) {
    val primary: HcRecordSpec? get() = specs.firstOrNull()
    val types: Set<HcType> get() = specs.map { it.type }.toSet()
}

object HcLogMapping {
    /** Interval records need end > start: a meal / drink is written as a one-minute interval. */
    const val INSTANT_INTERVAL_MS = 60_000L
    const val MAX_NAME = 100

    // Health Connect's accepted ranges (androidx record init checks), so a reading HC would reject is skipped, not thrown.
    val HC_KG = 0.0..1000.0
    val HC_M = 0.0..3.0
    val HC_PCT = 0.0..100.0
    val HC_SYS = 20..200
    val HC_DIA = 10..180
    val HC_LITERS = 0.0..100.0
    val HC_KCAL = 0.0..100_000.0
    val HC_GRAMS = 0.0..100_000.0

    /** Every HC type a metric can ever produce ("" for local-only metrics). */
    fun typesFor(key: MetricKey): Set<HcType> = when (key) {
        MetricKey.MEAL -> setOf(HcType.NUTRITION)
        MetricKey.WATER -> setOf(HcType.HYDRATION)
        MetricKey.WEIGHT -> setOf(HcType.WEIGHT, HcType.BODY_FAT, HcType.LEAN_BODY_MASS, HcType.BODY_WATER_MASS)
        MetricKey.HEIGHT -> setOf(HcType.HEIGHT)
        MetricKey.BODY_FAT -> setOf(HcType.BODY_FAT)
        MetricKey.BP -> setOf(HcType.BLOOD_PRESSURE)
        MetricKey.MINDFULNESS -> setOf(HcType.MINDFULNESS)
        MetricKey.ECG, MetricKey.SUPPLEMENT, MetricKey.CHECKIN -> emptySet()
    }

    /** Mapping for [r]. Imports and deleted rows map to nothing (imports are never written back). */
    fun map(r: LogRecord): HcMapping {
        if (r.sourceType.isImport || r.isDeleted) return HcMapping(emptyList(), emptySet(), emptyList())
        val id = LogIds.hcClientId(r.id)
        val v = r.updatedAt
        val off = r.zoneOffsetSec
        val skipped = mutableListOf<String>()
        val specs = mutableListOf<HcRecordSpec>()
        fun kgOk(label: String, kg: Double) = (kg in HC_KG && kg > 0).also { if (!it) skipped += "$label $kg kg outside Health Connect range" }

        when (val p = r.payload) {
            is Meal -> {
                val t = p.effectiveTotals
                fun g(label: String, x: Double?): Double? = x?.takeIf { (it in HC_GRAMS).also { ok -> if (!ok) skipped += "$label $it g" } }
                val kcal = t.kcal?.takeIf { (it in HC_KCAL).also { ok -> if (!ok) skipped += "energy $it kcal" } }
                val name = p.items.map { it.name.trim() }.filter { it.isNotEmpty() }.joinToString(", ").takeIf { it.isNotEmpty() }?.let {
                    if (it.length > MAX_NAME) it.take(MAX_NAME - 1).trimEnd().trimEnd(',') + "…" else it
                }
                val end = endOf(r)
                specs += NutritionSpec(
                    id, v, r.ts, off, end, off, p.mealType, name,
                    kcal, g("protein", t.proteinG), g("carbs", t.carbsG), g("fat", t.fatG), g("fiber", t.fiberG), g("sugar", t.sugarG),
                    t.sodiumMg?.let { g("sodium", it / 1000.0) }, p.caffeineMg?.let { g("caffeine", it / 1000.0) },
                )
            }
            is Water -> {
                val l = p.ml / 1000.0
                if (l > 0 && l in HC_LITERS) specs += HydrationSpec(id, v, r.ts, off, endOf(r), off, l)
                else skipped += "water ${p.ml} ml outside Health Connect range"
            }
            is Weight -> {
                if (kgOk("weight", p.kg)) {
                    specs += WeightSpec(id, v, r.ts, off, p.kg)
                    p.bodyFatPct?.let { if (it in HC_PCT) specs += BodyFatSpec(id, v, r.ts, off, it) else skipped += "body fat $it %" }
                    p.leanKg?.let { if (kgOk("lean mass", it)) specs += LeanBodyMassSpec(id, v, r.ts, off, it) }
                    // Body water is a mass in HC, so it is written only with the weight it came from.
                    p.waterPct?.let { pct ->
                        if (pct in HC_PCT) { val kg = p.kg * pct / 100.0; if (kgOk("body water", kg)) specs += BodyWaterMassSpec(id, v, r.ts, off, kg) }
                        else skipped += "body water $pct %"
                    }
                }
            }
            is Height -> {
                val m = p.cm / 100.0
                if (m > 0 && m in HC_M) specs += HeightSpec(id, v, r.ts, off, m) else skipped += "height ${p.cm} cm outside Health Connect range"
            }
            is BodyFat -> if (p.pct in HC_PCT) specs += BodyFatSpec(id, v, r.ts, off, p.pct) else skipped += "body fat ${p.pct} %"
            is Bp -> {
                if (p.sys in HC_SYS && p.dia in HC_DIA) specs += BloodPressureSpec(
                    id, v, r.ts, off, p.sys, p.dia, p.position ?: BodyPosition.UNKNOWN, p.arm ?: BpLocation.UNKNOWN,
                )
                else skipped += "blood pressure ${p.sys}/${p.dia} outside Health Connect range (20–200 / 10–180)"
            }
            is Mindfulness -> {
                val end = r.endTs ?: (r.ts + (p.minutes * 60_000).toLong())
                if (p.minutes > 0 && end > r.ts) specs += MindfulnessSpec(id, v, r.ts, off, end, off, sessionType(p.mode), title(p.mode))
                else skipped += "mindfulness session of ${p.minutes} min"
            }
            is Ecg, is Supplement, is CheckIn -> Unit // no HC type: local only
        }
        val cleanup = typesFor(r.metricKey) - specs.map { it.type }.toSet()
        return HcMapping(specs, cleanup, skipped)
    }

    private fun endOf(r: LogRecord): Long = r.endTs?.takeIf { it > r.ts } ?: (r.ts + INSTANT_INTERVAL_MS)

    fun sessionType(m: MeditationMode): HcMindfulnessType = when (m) {
        MeditationMode.BOX_BREATHING -> HcMindfulnessType.BREATHING
        MeditationMode.OPEN_TIMER -> HcMindfulnessType.UNGUIDED
        else -> HcMindfulnessType.MEDITATION
    }

    fun title(m: MeditationMode): String = when (m) {
        MeditationMode.CALM -> "Calm"
        MeditationMode.FOCUS -> "Focus"
        MeditationMode.SLEEP_WIND_DOWN -> "Sleep wind-down"
        MeditationMode.RECOVERY -> "Recovery"
        MeditationMode.BOX_BREATHING -> "Box breathing"
        MeditationMode.BODY_SCAN -> "Body scan"
        MeditationMode.OPEN_TIMER -> "Open timer"
    }
}

/** How the import side must treat one Health Connect record (AUDIT §B import rule 1). */
sealed interface HcOrigin {
    /** Written by Pulse for log [logId]: link it to that row, never import it. */
    data class OwnLog(val logId: String) : HcOrigin
    /** Written by Pulse but not a log (e.g. a workout "pulse-<workoutId>"): skip. */
    data object OwnOther : HcOrigin
    /** Another app's record: import it (upsert on sourceType + HC metadata.id). */
    data object Foreign : HcOrigin
}

object HcOwnOrigin {
    const val PACKAGE = "com.deb.pulse"

    /** Classify by metadata.clientRecordId and metadata.dataOrigin.packageName. */
    fun classify(clientRecordId: String?, packageName: String?): HcOrigin {
        LogIds.idFromHcClientId(clientRecordId)?.takeIf { it.isNotEmpty() }?.let { return HcOrigin.OwnLog(it) }
        return if (LogIds.isOwnHcRecord(clientRecordId, packageName) || packageName == PACKAGE) HcOrigin.OwnOther else HcOrigin.Foreign
    }

    /** True when the record must never become an import. */
    fun isOwn(clientRecordId: String?, packageName: String?): Boolean = classify(clientRecordId, packageName) != HcOrigin.Foreign
}
