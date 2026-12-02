package com.deb.pulse.med

import kotlin.math.max
import kotlin.math.roundToLong

/** One phase of a breath. TOP_UP is the short second inhale of a cyclic sigh. */
enum class BreathPhase(val cue: String?) {
    INHALE("Breathe in"), TOP_UP("A little more"), HOLD("Hold"), EXHALE("And out"), HOLD_OUT("Rest");
}

/**
 * A breathing pattern in seconds. [topUp] > 0 makes it a cyclic sigh (inhale, short top-up inhale, long exhale).
 * [maxCycles] is a safety cap per block (4-7-8 is limited to 4 cycles at a time). [rampFrom] = how many cycles the
 * builder takes to slow from a near-natural pace down to this one (0 = start at target, e.g. box).
 */
data class BreathPattern(
    val id: String, val label: String,
    val inhale: Double, val hold: Double, val exhale: Double, val holdOut: Double,
    val topUp: Double = 0.0, val maxCycles: Int = 60, val rampCycles: Int = 4,
) {
    val cycleSec: Double get() = inhale + topUp + hold + exhale + holdOut
    val bpm: Double get() = 60.0 / cycleSec
    val paced: Boolean get() = cycleSec > 0
}

/** One breath phase on the clock. */
data class BreathStep(val phase: BreathPhase, val durMs: Long, val cycle: Int)

object BreathLibrary {
    /** Natural breathing is ~12-16/min; the ramp starts near 10/min so the first breaths never feel forced. */
    const val RAMP_START_CYCLE_SEC = 6.0
    /** No pattern holds longer than this, except 4-7-8 (7 s, capped at 4 cycles). */
    const val MAX_HOLD_SEC = 7.0

    val NATURAL = BreathPattern("natural", "Natural breath", 0.0, 0.0, 0.0, 0.0, rampCycles = 0)

    val ALL: List<BreathPattern> = listOf(
        // ~6 / min, exhale-led: the relaxation default (resonance ~0.1 Hz).
        BreathPattern("calm46", "Calm 4 · 6", 4.0, 0.0, 6.0, 0.0),
        // Coherent breathing ~5.5 / min, even.
        BreathPattern("coherent", "Coherent 5.5", 5.5, 0.0, 5.5, 0.0),
        // Cyclic sighing (Balban 2023): double inhale through the nose, long exhale.
        BreathPattern("sigh", "Cyclic sigh", 2.0, 0.0, 6.0, 0.0, topUp = 1.0, rampCycles = 2),
        // Focus: slightly brighter, small top hold, still ~6 / min.
        BreathPattern("focus", "Focus 4 · 1 · 5", 4.0, 1.0, 5.0, 0.0),
        BreathPattern("box4", "Box 4 · 4 · 4 · 4", 4.0, 4.0, 4.0, 4.0, rampCycles = 0),
        BreathPattern("box5", "Box 5 · 5 · 5 · 5", 5.0, 5.0, 5.0, 5.0, rampCycles = 2),
        // 4-7-8 for sleep: a short block only.
        BreathPattern("sleep478", "4 · 7 · 8", 4.0, 7.0, 8.0, 0.0, maxCycles = 4, rampCycles = 0),
        // Long, slow sleep breathing (5 / min) with a soft pause after the exhale.
        BreathPattern("sleepslow", "Slow 4 · 7 · 1", 4.0, 0.0, 7.0, 1.0),
        NATURAL,
    )

    fun of(id: String?): BreathPattern? = ALL.firstOrNull { it.id == id?.trim()?.lowercase() }

    /**
     * The phases of [cycles] breaths with the pacing ramp: the first [BreathPattern.rampCycles] cycles go from a
     * ~[RAMP_START_CYCLE_SEC] cycle down to the target, every phase scaled by the same factor (holds grow in from 0).
     * Durations are rounded to 50 ms. Returns an empty list for natural breathing.
     */
    fun steps(p: BreathPattern, cycles: Int, firstCycle: Int = 0): List<BreathStep> {
        if (!p.paced || cycles <= 0) return emptyList()
        val out = ArrayList<BreathStep>(cycles * 4)
        val ramp = if (p.cycleSec > RAMP_START_CYCLE_SEC + 0.5) p.rampCycles else 0
        for (c in 0 until cycles) {
            val idx = firstCycle + c
            // t: 0 at the first ramp cycle .. 1 once the ramp is done; eased so the slow-down is gentle.
            val t = if (ramp == 0 || idx >= ramp) 1.0 else ease((idx + 1).toDouble() / (ramp + 1))
            val k = lerp(RAMP_START_CYCLE_SEC / p.cycleSec, 1.0, t)
            fun ms(sec: Double) = (sec * k * 20).roundToLong() * 50 // 50 ms grid
            fun hold(sec: Double) = (sec * t * k * 20).roundToLong() * 50
            out += BreathStep(BreathPhase.INHALE, max(ms(p.inhale), 500), idx)
            if (p.topUp > 0) out += BreathStep(BreathPhase.TOP_UP, max(ms(p.topUp), 300), idx)
            if (p.hold > 0) hold(p.hold).takeIf { it > 0 }?.let { out += BreathStep(BreathPhase.HOLD, it, idx) }
            out += BreathStep(BreathPhase.EXHALE, max(ms(p.exhale), 500), idx)
            if (p.holdOut > 0) hold(p.holdOut).takeIf { it > 0 }?.let { out += BreathStep(BreathPhase.HOLD_OUT, it, idx) }
        }
        return out
    }

    fun durationMs(p: BreathPattern, cycles: Int, firstCycle: Int = 0): Long = steps(p, cycles, firstCycle).sumOf { it.durMs }

    /** Target cycle length in ms (after the ramp). */
    fun cycleMs(p: BreathPattern): Long = durationMs(p, 1, firstCycle = 1000)

    private fun lerp(a: Double, b: Double, t: Double) = a + (b - a) * t
    private fun ease(t: Double) = t * t * (3 - 2 * t)
}
