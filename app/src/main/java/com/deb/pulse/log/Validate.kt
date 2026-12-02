package com.deb.pulse.log

/** One problem with an entry. [field] is the payload/record field name the UI highlights. */
data class Issue(val field: String, val message: String)

/** Errors block saving; warnings are shown ("Are you sure?") but allow it. */
data class Validation(val errors: List<Issue>, val warnings: List<Issue>) {
    val ok: Boolean get() = errors.isEmpty()
    operator fun plus(o: Validation) = Validation(errors + o.errors, warnings + o.warnings)
    companion object { val OK = Validation(emptyList(), emptyList()) }
}

/**
 * Sane-range validation for every log type (canonical units). Ranges are physiological/plausibility bounds, not
 * medical targets; warnings use neutral wording and never give advice.
 */
object Validate {
    val WATER_ML = 1.0..5000.0
    val WEIGHT_KG = Bmi.WEIGHT_KG
    val HEIGHT_CM = Bmi.HEIGHT_CM
    val BODY_FAT_PCT = 2.0..75.0
    val BODY_WATER_PCT = 20.0..80.0
    val BP_SYS = 60..260
    val BP_DIA = 30..160
    val PULSE_BPM = 25..250
    val SCALE = 1..5
    val ITEM_KCAL = 0.0..5000.0
    val MEAL_KCAL = 0.0..10000.0
    val GRAMS = 0.0..5000.0
    val MACRO_G = 0.0..1000.0
    val SODIUM_MG = 0.0..20000.0
    val CAFFEINE_MG = 0.0..2000.0
    val ALCOHOL_UNITS = 0.0..40.0
    val MINDFUL_MIN = 0.0..240.0
    const val MAX_ITEMS = 40
    const val MAX_TAGS = 20
    const val MAX_NAME = 80
    const val MAX_NOTES = 2000
    const val MAX_ATTACHMENTS = 10
    /** Clock skew allowed for "now" entries. */
    const val FUTURE_SLACK_MS = 5 * 60_000L
    /** 2000-01-01T00:00Z: older timestamps are a bug, not a log. */
    const val MIN_TS = 946_684_800_000L

    private class B {
        val e = mutableListOf<Issue>(); val w = mutableListOf<Issue>()
        fun err(f: String, m: String) { e += Issue(f, m) }
        fun warn(f: String, m: String) { w += Issue(f, m) }
        fun num(f: String, v: Double?, r: ClosedFloatingPointRange<Double>, label: String) {
            if (v == null) return
            if (!v.isFinite()) err(f, "$label must be a number")
            else if (v !in r) err(f, "$label must be between ${fmt(r.start)} and ${fmt(r.endInclusive)}")
        }
        fun int(f: String, v: Int?, r: IntRange, label: String) {
            if (v != null && v !in r) err(f, "$label must be between ${r.first} and ${r.last}")
        }
        fun done() = Validation(e.toList(), w.toList())
        private fun fmt(d: Double) = if (d == Math.floor(d)) d.toLong().toString() else d.toString()
    }

    fun payload(p: LogPayload): Validation = B().apply {
        when (p) {
            is Water -> {
                num("ml", p.ml, WATER_ML, "Amount")
                if (p.ml.isFinite() && p.ml > 2000) warn("ml", "That's more than 2 L in one go")
                if ((p.beverage?.length ?: 0) > MAX_NAME) err("beverage", "Drink name is too long")
            }
            is Weight -> {
                num("kg", p.kg, WEIGHT_KG, "Weight")
                num("bodyFatPct", p.bodyFatPct, BODY_FAT_PCT, "Body fat")
                num("waterPct", p.waterPct, BODY_WATER_PCT, "Body water")
                num("leanKg", p.leanKg, 1.0..350.0, "Lean mass")
                if (p.leanKg != null && p.kg.isFinite() && p.leanKg.isFinite() && p.leanKg >= p.kg) err("leanKg", "Lean mass must be less than weight")
            }
            is Height -> {
                num("cm", p.cm, HEIGHT_CM, "Height")
                if (p.cm.isFinite() && p.cm in HEIGHT_CM && p.cm < 120) warn("cm", "Height is under 120 cm, is the unit right?")
            }
            is BodyFat -> num("pct", p.pct, BODY_FAT_PCT, "Body fat")
            is Bp -> {
                int("sys", p.sys, BP_SYS, "Systolic")
                int("dia", p.dia, BP_DIA, "Diastolic")
                int("pulse", p.pulse, PULSE_BPM, "Pulse")
                if (p.sys <= p.dia) err("dia", "Systolic (top) must be higher than diastolic (bottom)")
                else if (p.sys - p.dia < 10) warn("dia", "The two numbers are very close, check the reading")
                if (p.sys >= 180 || p.dia >= 120) warn("sys", "This is a very high reading. Consider measuring again after a few minutes' rest")
            }
            is Meal -> {
                if (p.items.isEmpty() && p.effectiveTotals.kcal == null) err("items", "Add at least one food or a calorie total")
                if (p.items.size > MAX_ITEMS) err("items", "A meal can have up to $MAX_ITEMS foods")
                p.items.forEachIndexed { i, it ->
                    val f = "items[$i]"
                    if (it.name.isBlank()) err("$f.name", "Food name is empty")
                    if (it.name.length > MAX_NAME) err("$f.name", "Food name is too long")
                    num("$f.grams", it.grams, GRAMS, "Grams")
                    num("$f.kcal", it.kcal, ITEM_KCAL, "Calories")
                    num("$f.proteinG", it.proteinG, MACRO_G, "Protein")
                    num("$f.carbsG", it.carbsG, MACRO_G, "Carbs")
                    num("$f.fatG", it.fatG, MACRO_G, "Fat")
                    num("$f.fiberG", it.fiberG, MACRO_G, "Fibre")
                    num("$f.sugarG", it.sugarG, MACRO_G, "Sugar")
                    num("$f.sodiumMg", it.sodiumMg, SODIUM_MG, "Sodium")
                    num("$f.confidence", it.confidence, 0.0..1.0, "Confidence")
                }
                val t = p.effectiveTotals
                num("totals.kcal", t.kcal, MEAL_KCAL, "Total calories")
                listOf("proteinG" to t.proteinG, "carbsG" to t.carbsG, "fatG" to t.fatG, "fiberG" to t.fiberG, "sugarG" to t.sugarG)
                    .forEach { (f, v) -> num("totals.$f", v, 0.0..2000.0, "Total ${f.removeSuffix("G")}") }
                num("totals.sodiumMg", t.sodiumMg, 0.0..50000.0, "Total sodium")
                num("caffeineMg", p.caffeineMg, CAFFEINE_MG, "Caffeine")
                val kcal = t.kcal; val pr = t.proteinG; val c = t.carbsG; val fa = t.fatG
                if (kcal != null && pr != null && c != null && fa != null && kcal.isFinite() && kcal > 50) {
                    val fromMacros = 4 * pr + 4 * c + 9 * fa
                    if (fromMacros.isFinite() && kotlin.math.abs(fromMacros - kcal) / kcal > 0.35)
                        warn("totals.kcal", "Calories don't match the macros (≈${fromMacros.toInt()} kcal from protein, carbs and fat)")
                }
            }
            is Ecg -> {
                if (p.attachmentIds.isEmpty() && p.vendorResult.isNullOrBlank()) warn("vendorResult", "Add the device's result or attach the file")
                if (p.attachmentIds.size > MAX_ATTACHMENTS) err("attachmentIds", "Up to $MAX_ATTACHMENTS files")
                int("avgHr", p.avgHr, PULSE_BPM, "Average heart rate")
                if ((p.vendorResult?.length ?: 0) > 200) err("vendorResult", "Result text is too long")
            }
            is Supplement -> {
                if (p.name.isBlank()) err("name", "Name is empty")
                if (p.name.length > MAX_NAME) err("name", "Name is too long")
                num("dose", p.dose, 0.0..100000.0, "Dose")
                if (p.dose != null && p.dose == 0.0) err("dose", "Dose must be more than 0")
                if (p.dose != null && p.unit.isNullOrBlank()) err("unit", "Add a unit for the dose")
            }
            is CheckIn -> {
                int("energy", p.energy, SCALE, "Energy"); int("stress", p.stress, SCALE, "Stress"); int("soreness", p.soreness, SCALE, "Soreness")
                num("alcoholUnits", p.alcoholUnits, ALCOHOL_UNITS, "Alcohol")
                num("caffeineMg", p.caffeineMg, CAFFEINE_MG, "Caffeine")
                if (p.tags.size > MAX_TAGS) err("tags", "Up to $MAX_TAGS tags")
                p.tags.forEach { if (CheckIn.normalizeTag(it) != it) err("tags", "Tag \"$it\" isn't a valid tag") }
                if (listOf(p.energy, p.stress, p.soreness, p.illness, p.alcoholUnits, p.caffeineMg).all { it == null } && p.tags.isEmpty())
                    err("energy", "Fill in at least one thing")
            }
            is Mindfulness -> {
                num("minutes", p.minutes, MINDFUL_MIN, "Length")
                if (p.minutes.isFinite() && p.minutes <= 0) err("minutes", "Length must be more than 0")
            }
        }
    }.done()

    /** Full record check: payload + timestamps, source, confidence, notes. [now] = current epoch ms. */
    fun record(r: LogRecord, now: Long): Validation = payload(r.payload) + B().apply {
        if (r.ts < MIN_TS) err("ts", "Date is too far in the past")
        if (r.ts > now + FUTURE_SLACK_MS) err("ts", "Time is in the future")
        if (r.endTs != null && r.endTs < r.ts) err("endTs", "End is before start")
        if (r.zoneOffsetSec != null && kotlin.math.abs(r.zoneOffsetSec) > 18 * 3600) err("zoneOffsetSec", "Bad time zone")
        num("confidence", r.confidence, 0.0..1.0, "Confidence")
        if ((r.notes?.length ?: 0) > MAX_NOTES) err("notes", "Notes are too long")
        if (r.sourceType !in r.definition.allowedSources) err("sourceType", "${r.sourceType.label} isn't a source for ${r.definition.label}")
        if (r.sourceType.isImport && r.sourceRef.isNullOrBlank()) err("sourceRef", "Imported record has no source id")
        if (r.updatedAt < r.createdAt) err("updatedAt", "updatedAt before createdAt")
    }.done()
}
