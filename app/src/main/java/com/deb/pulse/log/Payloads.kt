package com.deb.pulse.log

/**
 * v0.9 typed log payloads (AUDIT-v0.9 §B). One payload class per [MetricKey]; stored as JSON in
 * `metric_records.payload` through [LogCodec] (which adds `payloadVersion`). All numbers are in canonical units
 * (kg, cm, ml, mmHg, %, kcal, g, mg, minutes); the UI converts with [Units]. Pure Kotlin, no Android types.
 */
sealed interface LogPayload {
    val key: MetricKey
}

/** Health Connect meal types (NutritionRecord.mealType) plus UNKNOWN. */
enum class MealType { BREAKFAST, LUNCH, DINNER, SNACK, UNKNOWN }

/** One food on a plate. Macros in grams, sodium in mg, [confidence] 0–1 (AI estimates only). */
data class MealItem(
    val name: String,
    val portion: String? = null,
    val grams: Double? = null,
    val kcal: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fiberG: Double? = null,
    val sugarG: Double? = null,
    val sodiumMg: Double? = null,
    val confidence: Double? = null,
)

/** Meal totals. Null field = unknown (not zero). */
data class MealTotals(
    val kcal: Double? = null,
    val proteinG: Double? = null,
    val carbsG: Double? = null,
    val fatG: Double? = null,
    val fiberG: Double? = null,
    val sugarG: Double? = null,
    val sodiumMg: Double? = null,
) {
    val isEmpty: Boolean get() = listOf(kcal, proteinG, carbsG, fatG, fiberG, sugarG, sodiumMg).all { it == null }

    companion object {
        /** Sum of the items; a field is null only when no item has it. */
        fun of(items: List<MealItem>): MealTotals {
            fun sum(f: (MealItem) -> Double?): Double? = items.mapNotNull(f).takeIf { it.isNotEmpty() }?.sum()
            return MealTotals(sum { it.kcal }, sum { it.proteinG }, sum { it.carbsG }, sum { it.fatG }, sum { it.fiberG }, sum { it.sugarG }, sum { it.sodiumMg })
        }
    }
}

data class Meal(
    val mealType: MealType = MealType.UNKNOWN,
    val items: List<MealItem> = emptyList(),
    /** Explicit totals (user-edited or AI); null = derive from items via [effectiveTotals]. */
    val totals: MealTotals? = null,
    val caffeineMg: Double? = null,
    /** Model id that produced the estimate (AI_ESTIMATE_EDITED only). */
    val aiModel: String? = null,
    /** Raw model JSON kept for debugging/re-parse; never shown. Photos are never stored (DECISIONS 2026-10-28). */
    val aiRaw: String? = null,
) : LogPayload {
    override val key get() = MetricKey.MEAL
    val effectiveTotals: MealTotals get() = totals?.takeUnless { it.isEmpty } ?: MealTotals.of(items)
}

data class Water(val ml: Double, val beverage: String? = null) : LogPayload {
    override val key get() = MetricKey.WATER
}

/** Weight, optionally with the scale's body-composition readings. */
data class Weight(
    val kg: Double,
    val bodyFatPct: Double? = null,
    val leanKg: Double? = null,
    val waterPct: Double? = null,
) : LogPayload {
    override val key get() = MetricKey.WEIGHT
}

data class Height(val cm: Double) : LogPayload {
    override val key get() = MetricKey.HEIGHT
}

/** Stand-alone body-fat reading (calipers, smart scale without weight, DEXA…). */
data class BodyFat(val pct: Double) : LogPayload {
    override val key get() = MetricKey.BODY_FAT
}

/** Health Connect BloodPressureRecord.measurementLocation values. */
enum class BpLocation { LEFT_WRIST, RIGHT_WRIST, LEFT_UPPER_ARM, RIGHT_UPPER_ARM, UNKNOWN }

/** Health Connect BloodPressureRecord.bodyPosition values. */
enum class BodyPosition { STANDING_UP, SITTING_DOWN, LYING_DOWN, RECLINING, UNKNOWN }

/** Blood pressure in mmHg. [pulse] (bpm) stays local: it is never written to HC as a HeartRateRecord. */
data class Bp(
    val sys: Int,
    val dia: Int,
    val pulse: Int? = null,
    val arm: BpLocation? = null,
    val position: BodyPosition? = null,
) : LogPayload {
    override val key get() = MetricKey.BP
}

/** ECG result: what the device said plus attached files (AttachmentRow ids). Local only. */
data class Ecg(
    val device: String? = null,
    val vendorResult: String? = null,
    val avgHr: Int? = null,
    val attachmentIds: List<String> = emptyList(),
) : LogPayload {
    override val key get() = MetricKey.ECG
}

enum class SupplementCategory { MEDICATION, SUPPLEMENT }
enum class DoseStatus { TAKEN, SKIPPED }

/** One taken/skipped dose. Local only. */
data class Supplement(
    val name: String,
    val category: SupplementCategory = SupplementCategory.SUPPLEMENT,
    val dose: Double? = null,
    val unit: String? = null,
    val status: DoseStatus = DoseStatus.TAKEN,
    val scheduleId: String? = null,
) : LogPayload {
    override val key get() = MetricKey.SUPPLEMENT
}

/**
 * Daily check-in. Scales are 1–5 (1 = very low, 5 = very high). [tags] are free lowercase slugs; [CheckIn.KNOWN_TAGS]
 * are the ones offered as chips. Local only.
 */
data class CheckIn(
    val energy: Int? = null,
    val stress: Int? = null,
    val soreness: Int? = null,
    val illness: Boolean? = null,
    val alcoholUnits: Double? = null,
    val caffeineMg: Double? = null,
    val tags: List<String> = emptyList(),
) : LogPayload {
    override val key get() = MetricKey.CHECKIN

    companion object {
        val KNOWN_TAGS = listOf("travel", "jet_lag", "shift", "late_meal", "late_screen", "sick", "period", "high_altitude", "heat", "big_day")

        /** "Jet lag " → "jet_lag"; blank → null. */
        fun normalizeTag(raw: String): String? =
            raw.trim().lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').takeIf { it.isNotEmpty() }?.take(32)
    }
}

/** Meditation modes (PLAN-v0.9 §5). */
enum class MeditationMode { CALM, FOCUS, SLEEP_WIND_DOWN, RECOVERY, BOX_BREATHING, BODY_SCAN, OPEN_TIMER }

/** A meditation session; written to HC as MindfulnessSessionRecord when the feature is available. */
data class Mindfulness(val mode: MeditationMode, val minutes: Double, val completed: Boolean) : LogPayload {
    override val key get() = MetricKey.MINDFULNESS
}

/** The one number a record is plotted/sorted by, in canonical units (mirrors MetricRecordRow.value/unit). */
fun LogPayload.primaryValue(): Pair<Double?, String?> = when (this) {
    is Meal -> effectiveTotals.kcal to Units.KCAL
    is Water -> ml to Units.ML
    is Weight -> kg to Units.KG
    is Height -> cm to Units.CM
    is BodyFat -> pct to Units.PCT
    is Bp -> sys.toDouble() to Units.MMHG
    is Ecg -> avgHr?.toDouble() to avgHr?.let { Units.BPM }
    is Supplement -> dose to unit
    is CheckIn -> energy?.toDouble() to null
    is Mindfulness -> minutes to Units.MIN
}

/**
 * A recurring pill/supplement plan (local only). [times] are local "HH:mm"; [daysOfWeek] ISO 1=Mon..7=Sun, empty = every
 * day. Doses logged against it carry [Supplement.scheduleId].
 */
data class SupplementSchedule(
    val id: String,
    val name: String,
    val category: SupplementCategory = SupplementCategory.SUPPLEMENT,
    val dose: Double? = null,
    val unit: String? = null,
    val times: List<String> = emptyList(),
    val daysOfWeek: Set<Int> = emptySet(),
    val active: Boolean = true,
    val startDate: String? = null,
    val endDate: String? = null,
) {
    /** Whether a dose is due on [date] (ISO yyyy-MM-dd strings compare lexically). */
    fun dueOn(date: java.time.LocalDate): Boolean {
        if (!active) return false
        val d = date.toString()
        if (startDate != null && d < startDate) return false
        if (endDate != null && d > endDate) return false
        return daysOfWeek.isEmpty() || date.dayOfWeek.value in daysOfWeek
    }
}
