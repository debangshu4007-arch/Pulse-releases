package com.deb.pulse.log

import java.util.Locale
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Display unit system. Storage is always metric ([Units] canonical constants). */
enum class UnitSystem { METRIC, IMPERIAL }

enum class MassUnit(val symbol: String) { KG("kg"), LB("lb") }
enum class LengthUnit(val symbol: String) { CM("cm"), FT_IN("ft/in") }
enum class VolumeUnit(val symbol: String) { ML("ml"), FL_OZ("fl oz") }

/** Feet + inches (inches may be fractional, always in [0, 12)). */
data class FtIn(val feet: Int, val inches: Double)

/**
 * Unit conversion for logs. Canonical storage: mass kg, length cm, volume ml, pressure mmHg, energy kcal, ratio %,
 * duration minutes. Exact factors: 1 lb = 0.45359237 kg, 1 in = 2.54 cm, 1 US fl oz = 29.5735295625 ml.
 */
object Units {
    const val KG = "kg"
    const val CM = "cm"
    const val ML = "ml"
    const val MMHG = "mmHg"
    const val KCAL = "kcal"
    const val PCT = "%"
    const val MIN = "min"
    const val BPM = "bpm"
    const val G = "g"
    const val MG = "mg"

    const val KG_PER_LB = 0.45359237
    const val CM_PER_IN = 2.54
    const val ML_PER_FL_OZ = 29.5735295625

    fun lbToKg(lb: Double) = lb * KG_PER_LB
    fun kgToLb(kg: Double) = kg / KG_PER_LB
    fun inToCm(inches: Double) = inches * CM_PER_IN
    fun cmToIn(cm: Double) = cm / CM_PER_IN
    fun ozToMl(oz: Double) = oz * ML_PER_FL_OZ
    fun mlToOz(ml: Double) = ml / ML_PER_FL_OZ

    fun ftInToCm(feet: Int, inches: Double): Double = inToCm(feet * 12 + inches)

    /** cm → feet + inches, inches rounded to [inchStep] (default whole inches) with carry (182.88 cm → 6′ 0″, never 5′ 12″). */
    fun cmToFtIn(cm: Double, inchStep: Double = 1.0): FtIn {
        val totalIn = (cmToIn(cm) / inchStep).roundToLong() * inchStep
        val feet = floor(totalIn / 12 + 1e-9).toInt()
        val inches = (totalIn - feet * 12).let { if (it < 1e-9) 0.0 else it }
        return FtIn(feet, inches)
    }

    fun mass(kg: Double, unit: MassUnit) = if (unit == MassUnit.KG) kg else kgToLb(kg)
    fun massToKg(v: Double, unit: MassUnit) = if (unit == MassUnit.KG) v else lbToKg(v)
    fun volume(ml: Double, unit: VolumeUnit) = if (unit == VolumeUnit.ML) ml else mlToOz(ml)
    fun volumeToMl(v: Double, unit: VolumeUnit) = if (unit == VolumeUnit.ML) v else ozToMl(v)

    fun massUnit(s: UnitSystem) = if (s == UnitSystem.METRIC) MassUnit.KG else MassUnit.LB
    fun lengthUnit(s: UnitSystem) = if (s == UnitSystem.METRIC) LengthUnit.CM else LengthUnit.FT_IN
    fun volumeUnit(s: UnitSystem) = if (s == UnitSystem.METRIC) VolumeUnit.ML else VolumeUnit.FL_OZ

    /**
     * Any supported unit string → (canonical value, canonical unit). Accepts kg/g/lb/lbs/pound(s)/st, cm/m/mm/in/inch/ft,
     * ml/l/fl oz/oz (cups are ambiguous and rejected), mmHg/kPa, kcal/kJ, %, min/s/h. Null for unknown units.
     */
    fun toCanonical(value: Double, unit: String): Pair<Double, String>? {
        val u = unit.trim().lowercase(Locale.ROOT).replace(".", "")
        return when (u) {
            "kg", "kgs", "kilogram", "kilograms" -> value to KG
            "g", "gram", "grams" -> value / 1000 to KG
            "lb", "lbs", "pound", "pounds" -> lbToKg(value) to KG
            "st", "stone" -> lbToKg(value * 14) to KG
            "cm" -> value to CM
            "mm" -> value / 10 to CM
            "m" -> value * 100 to CM
            "in", "inch", "inches", "\"", "″" -> inToCm(value) to CM
            "ft", "feet", "foot", "'", "′" -> inToCm(value * 12) to CM
            "ml", "millilitre", "milliliter", "cc" -> value to ML
            "l", "litre", "liter", "liters", "litres" -> value * 1000 to ML
            "fl oz", "floz", "oz", "fl_oz" -> ozToMl(value) to ML
            "mmhg" -> value to MMHG
            "kpa" -> value * 7.50061683 to MMHG
            "kcal", "cal", "calories" -> value to KCAL
            "kj" -> value / 4.184 to KCAL
            "%", "pct", "percent" -> value to PCT
            "min", "mins", "minute", "minutes" -> value to MIN
            "s", "sec", "seconds" -> value / 60 to MIN
            "h", "hr", "hrs", "hour", "hours" -> value * 60 to MIN
            else -> null
        }
    }

    private fun fmt(v: Double, decimals: Int): String =
        if (decimals == 0) v.roundToInt().toString() else String.format(Locale.US, "%.${decimals}f", v).trimEnd('0').trimEnd('.')

    /** "72.4 kg" / "159.6 lb" (one decimal, trailing zero trimmed). */
    fun formatMass(kg: Double, unit: MassUnit, decimals: Int = 1) = "${fmt(mass(kg, unit), decimals)} ${unit.symbol}"

    /** "178 cm" / "5′ 10″". */
    fun formatLength(cm: Double, unit: LengthUnit): String =
        if (unit == LengthUnit.CM) "${fmt(cm, 0)} cm" else cmToFtIn(cm).let { "${it.feet}′ ${fmt(it.inches, 0)}″" }

    /** "500 ml" / "1.5 L" (≥ 1000 ml) / "16.9 fl oz". */
    fun formatVolume(ml: Double, unit: VolumeUnit): String = when {
        unit == VolumeUnit.FL_OZ -> "${fmt(mlToOz(ml), 1)} fl oz"
        ml >= 1000 -> "${fmt(ml / 1000, 2)} L"
        else -> "${fmt(ml, 0)} ml"
    }
}
