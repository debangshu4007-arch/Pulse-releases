package com.deb.pulse.med

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** A vibration waveform: alternating off / on segments (Android createWaveform timings + amplitudes 0..255). */
data class Wave(val timings: LongArray, val amplitudes: IntArray) {
    val totalMs: Long get() = timings.sum()
    val onMs: Long get() = timings.indices.filter { amplitudes[it] > 0 }.sumOf { timings[it] }
    override fun equals(other: Any?) = other is Wave && timings.contentEquals(other.timings) && amplitudes.contentEquals(other.amplitudes)
    override fun hashCode() = timings.contentHashCode() * 31 + amplitudes.contentHashCode()
}

/**
 * Eyes-closed breath cues (pure). Every phase opens with its own signature so the change is unmistakable:
 * inhale = a swell of pulses that grow stronger and closer together; top-up = two quick taps; hold = one soft double
 * tick, then stillness; exhale = pulses that fade and spread out; rest = a single faint tick. Phones without
 * amplitude control get the same rhythm with longer / shorter pulses instead of stronger / weaker ones.
 * [strength] 0..1 is the user's setting.
 */
object BreathHaptics {
    const val MAX_SEGMENTS = 80
    const val MIN_PULSE_MS = 12L

    fun forPhase(phase: BreathPhase, durMs: Long, amplitudeControl: Boolean, strength: Double = 0.7): Wave {
        val s = strength.coerceIn(0.1, 1.0)
        val b = Builder(durMs)
        when (phase) {
            BreathPhase.INHALE -> swell(b, durMs, rising = true, amplitudeControl, s)
            BreathPhase.EXHALE -> swell(b, durMs, rising = false, amplitudeControl, s)
            BreathPhase.TOP_UP -> { b.pulse(if (amplitudeControl) 30 else 22, amp(150, s)); b.off(70); b.pulse(if (amplitudeControl) 30 else 22, amp(150, s)) }
            BreathPhase.HOLD -> { b.pulse(16, amp(90, s)); b.off(90); b.pulse(16, amp(90, s)) }
            BreathPhase.HOLD_OUT -> b.pulse(14, amp(60, s))
        }
        return b.build(amplitudeControl)
    }

    private fun amp(base: Int, s: Double) = (base * s).roundToInt().coerceIn(1, 255)

    /** Pulse train over the phase: gaps shrink (inhale) or grow (exhale); amplitude / width follows. */
    private fun swell(b: Builder, durMs: Long, rising: Boolean, ampCtl: Boolean, s: Double) {
        // Leave the last ~8 % quiet so the next phase's signature stands out.
        val usable = (durMs * 0.92).roundToLong()
        var t = 0L
        var i = 0
        while (t < usable && b.segments < MAX_SEGMENTS - 2) {
            val x = (t.toDouble() / usable).coerceIn(0.0, 1.0)
            val k = if (rising) x else 1 - x                     // 0 → 1 intensity across the phase
            val a = if (ampCtl) amp((40 + 190 * k).roundToInt(), s) else 255
            val on = if (ampCtl) 28L else (MIN_PULSE_MS + (24 * k * s)).roundToLong()
            val gap = (380 - 260 * k).roundToLong()               // 380 ms apart when faint, 120 ms when strong
            if (t + on > usable) break
            b.pulse(on, a); t += on
            if (i == 0 && rising) { b.off(60); t += 60; b.pulse(on, a); t += on }   // inhale opens with a double tap
            val g = minOf(gap, usable - t).coerceAtLeast(0)
            if (g > 0) { b.off(g); t += g }
            i++
        }
    }

    private class Builder(private val durMs: Long) {
        private val t = ArrayList<Long>(); private val a = ArrayList<Int>()
        val segments: Int get() = t.size
        fun off(ms: Long) { if (ms <= 0) return; if (a.lastOrNull() == 0) t[t.lastIndex] = t.last() + ms else { t += ms; a += 0 } }
        fun pulse(ms: Long, amp: Int) { if (t.isEmpty()) { t += 0L; a += 0 }; if (a.last() != 0 && t.size > 1) off(1); t += max(MIN_PULSE_MS, ms); a += amp }
        fun build(ampCtl: Boolean): Wave {
            if (t.isEmpty()) { t += 0L; a += 0 }
            val used = t.sum()
            if (used < durMs) off(durMs - used)
            // Over-long (very short phases): trim from the end.
            var over = t.sum() - durMs
            while (over > 0 && t.size > 1) { val last = t.lastIndex; val cut = minOf(over, t[last]); t[last] = t[last] - cut; over -= cut; if (t[last] == 0L) { t.removeAt(last); a.removeAt(last) } }
            val amps = if (ampCtl) a.toIntArray() else a.map { if (it > 0) 255 else 0 }.toIntArray()
            return Wave(t.toLongArray(), amps)
        }
    }
}

/**
 * Drives the phone's vibrator directly (VibratorManager on 31+): View / Compose haptics are silently dropped on
 * Xiaomi / HyperOS builds (see ui/components/Motion.kt), so meditation never goes through them. Uses media vibration
 * attributes on API 33+ so system "touch feedback off" doesn't silence the guide.
 */
class MedVibrator(ctx: Context) {
    private val v: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= 31) (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        else @Suppress("DEPRECATION") (ctx.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
    }.getOrNull()

    val available: Boolean get() = runCatching { v?.hasVibrator() == true }.getOrDefault(false)
    val amplitudeControl: Boolean get() = runCatching { v?.hasAmplitudeControl() == true }.getOrDefault(false)
    val isXiaomi: Boolean get() = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")

    fun cue(phase: BreathPhase, durMs: Long, strength: Double) = play(BreathHaptics.forPhase(phase, durMs, amplitudeControl, strength))

    fun play(w: Wave) {
        val vib = v ?: return
        if (!available || w.onMs <= 0) return
        runCatching {
            val effect = if (amplitudeControl) VibrationEffect.createWaveform(w.timings, w.amplitudes, -1) else VibrationEffect.createWaveform(w.timings, -1)
            if (Build.VERSION.SDK_INT >= 33) vib.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_MEDIA))
            else vib.vibrate(effect)
        }
    }

    fun cancel() { runCatching { v?.cancel() } }
}
