package com.deb.pulse.train

import kotlin.math.roundToLong

/**
 * v1.2 workout keypad, pure rules (unit-tested; the UI is ui/train/Keypad.kt). Units are kg, reps, seconds, km and
 * minutes. Typing into a freshly focused cell replaces its value (like selecting all); ± steps from the cell's value
 * (or its grey last-session placeholder) and never goes below zero.
 */
object Keypad {
    const val DEFAULT_STEP = 2.5
    /** Weight steps a long press on ± cycles through (kg). */
    val STEPS = listOf(1.0, 1.25, 2.0, 2.5, 5.0)
    /** RPE row: 6 to 10 in 0.5 steps. */
    val RPE: List<Double> = (12..20).map { it / 2.0 }
    const val MAX_LEN = 6

    enum class Field(val decimals: Boolean) { KG(true), REPS(false), SEC(false), KM(true), MIN(true) }

    /** What the cell shows while typing ("72." stays "72."); [fresh] = the next digit replaces it. */
    data class Buffer(val text: String, val fresh: Boolean = true)

    fun fmt(v: Double?, field: Field): String = when {
        v == null -> ""
        !field.decimals -> v.roundToLong().toString()
        else -> TrainMath.kg(round2(v))
    }

    fun start(value: Double?, field: Field) = Buffer(fmt(value, field), fresh = true)

    /** A digit or "." pressed. Decimals only for kg / km / min, one point, at most 2 decimals, [MAX_LEN] chars. */
    fun key(b: Buffer, ch: Char, field: Field): Buffer {
        val base = if (b.fresh) "" else b.text
        val next = when {
            ch.isDigit() -> {
                val dot = base.indexOf('.')
                if (dot >= 0 && base.length - dot > 2) return b.copy(fresh = false)
                if (base == "0") ch.toString() else base + ch
            }
            ch == '.' || ch == ',' -> when {
                !field.decimals || base.contains('.') -> return b.copy(text = base, fresh = false)
                base.isEmpty() -> "0."
                else -> "$base."
            }
            else -> return b
        }
        return if (next.length > MAX_LEN) b.copy(fresh = false) else Buffer(next, fresh = false)
    }

    /** Backspace: a freshly focused value clears at once; otherwise the last character goes. */
    fun backspace(b: Buffer): Buffer = if (b.fresh) Buffer("", false) else Buffer(b.text.dropLast(1), false)

    fun parse(text: String): Double? = text.trimEnd('.').toDoubleOrNull()

    /** The ± step: weight by the exercise's plate step, reps by 1, time by 5 s, distance 0.1 km, minutes 0.5. */
    fun stepFor(field: Field, plateStep: Double = DEFAULT_STEP): Double = when (field) {
        Field.KG -> plateStep.takeIf { it > 0 } ?: DEFAULT_STEP
        Field.REPS -> 1.0
        Field.SEC -> 5.0
        Field.KM -> 0.1
        Field.MIN -> 0.5
    }

    /** [value] (or the [placeholder] when the cell is empty) moved by [delta]; clamped at 0, reps / seconds whole. */
    fun step(value: Double?, placeholder: Double?, delta: Double, field: Field): Double {
        val v = (value ?: placeholder ?: 0.0) + delta
        val r = if (field.decimals) round2(v) else v.roundToLong().toDouble()
        return r.coerceAtLeast(0.0)
    }

    /** Next weight step for a long press on ±. */
    fun nextStep(cur: Double): Double = STEPS[(STEPS.indexOfFirst { it == cur } + 1).mod(STEPS.size)]

    /** "Next": move to field [fieldIndex] + 1, or complete the set when it was the last field. */
    sealed interface Advance {
        data class ToField(val index: Int) : Advance
        data object CompleteSet : Advance
    }

    fun advance(fieldIndex: Int, fieldCount: Int): Advance =
        if (fieldIndex + 1 < fieldCount) Advance.ToField(fieldIndex + 1) else Advance.CompleteSet

    /** After a completed set: the next set's first field in the same exercise, or null (hide the keypad). */
    fun nextSet(setIndex: Int, setCount: Int): Int? = (setIndex + 1).takeIf { it < setCount }

    /** RPE chip tap: picks the value, or clears it when it was already picked. */
    fun rpe(cur: Double?, tapped: Double): Double? = if (cur != null && kotlin.math.abs(cur - tapped) < 1e-9) null else tapped

    private fun round2(v: Double) = Math.round(v * 100.0) / 100.0
}
