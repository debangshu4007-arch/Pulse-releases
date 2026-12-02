package com.deb.pulse.log

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import kotlin.math.round

/** BMI bands. WHO is the default; ASIA_PACIFIC is the WHO expert-consultation cut-off set (23 / 27.5) used in India. */
enum class BmiCutoffs(val underweight: Double, val overweight: Double, val obese: Double) {
    WHO(18.5, 25.0, 30.0),
    ASIA_PACIFIC(18.5, 23.0, 27.5),
}

enum class BmiBand(val label: String) { UNDER("Below range"), HEALTHY("In range"), OVER("Above range"), HIGH("Well above range") }

/**
 * A derived BMI with everything needed to show where it came from: the inputs, their dates, and the formula.
 * Never stored (AUDIT §B); recompute from records whenever shown.
 */
data class BmiResult(
    val bmi: Double,
    val band: BmiBand,
    val weightKg: Double,
    val heightCm: Double,
    val weightTs: Long,
    val heightTs: Long,
    val weightRecordId: String?,
    val heightRecordId: String?,
    val cutoffs: BmiCutoffs,
) {
    /** One decimal, as shown. */
    val rounded: Double get() = round(bmi * 10) / 10
    /** Date of the newest input (the reading is "as of" this). */
    val asOfTs: Long get() = maxOf(weightTs, heightTs)
    fun asOfDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli(asOfTs).atZone(zone).toLocalDate()

    /** "72.4 kg ÷ (1.78 m)² = 22.9" */
    val formula: String
        get() = String.format(Locale.US, "%.1f kg ÷ (%.2f m)² = %.1f", weightKg, heightCm / 100, rounded)

    /** Generic formula text for the info sheet. */
    companion object { const val FORMULA = "BMI = weight (kg) ÷ height (m)²" }
}

object Bmi {
    /** Valid input ranges (same as [Validate]); outside them no BMI is computed. */
    val WEIGHT_KG = 20.0..350.0
    val HEIGHT_CM = 50.0..260.0

    /** kg / (cm/100)²; null when either input is missing, non-finite or out of range. */
    fun compute(kg: Double?, cm: Double?): Double? {
        if (kg == null || cm == null || !kg.isFinite() || !cm.isFinite()) return null
        if (kg !in WEIGHT_KG || cm !in HEIGHT_CM) return null
        val m = cm / 100
        return kg / (m * m)
    }

    fun band(bmi: Double, cutoffs: BmiCutoffs = BmiCutoffs.WHO): BmiBand = when {
        bmi < cutoffs.underweight -> BmiBand.UNDER
        bmi < cutoffs.overweight -> BmiBand.HEALTHY
        bmi < cutoffs.obese -> BmiBand.OVER
        else -> BmiBand.HIGH
    }

    /**
     * BMI from the latest valid weight and the latest valid height among [records] (deleted rows ignored; on equal
     * timestamps an own entry beats an import). Height may be old: adult height rarely changes, so its date is shown.
     * [atOrBefore] limits to readings up to a moment (for history charts).
     */
    fun fromRecords(records: List<LogRecord>, cutoffs: BmiCutoffs = BmiCutoffs.WHO, atOrBefore: Long = Long.MAX_VALUE): BmiResult? {
        val order = compareBy<LogRecord> { it.ts }.thenBy { if (it.sourceType.isOwn) 1 else 0 }
        val live = records.filter { !it.isDeleted && it.ts <= atOrBefore }
        val w = live.filter { it.payload is Weight && (it.payload as Weight).kg in WEIGHT_KG }.maxWithOrNull(order) ?: return null
        val h = live.filter { it.payload is Height && (it.payload as Height).cm in HEIGHT_CM }.maxWithOrNull(order) ?: return null
        val kg = (w.payload as Weight).kg
        val cm = (h.payload as Height).cm
        val v = compute(kg, cm) ?: return null
        return BmiResult(v, band(v, cutoffs), kg, cm, w.ts, h.ts, w.id, h.id, cutoffs)
    }
}
