package com.deb.pulse.ui.med

import com.deb.pulse.med.BreathLibrary
import com.deb.pulse.med.BreathPhase
import com.deb.pulse.med.Caption
import com.deb.pulse.med.Ev
import com.deb.pulse.med.FocusSpan
import com.deb.pulse.med.Timeline
import com.deb.pulse.train.Region
import kotlin.math.PI
import kotlin.math.sin

/**
 * Pure read-outs of a session timeline at a playback position (the player UI and the haptic loop both use these, and
 * JVM tests pin them). Positions are the mixer clock (MedPlayer.positionMs).
 */
object MedClock {
    /** Orb scale range: empty lungs .. full. */
    const val LOW = 0.60f
    const val HIGH = 1.0f
    /** Top-up inhale of a cyclic sigh lifts above full. */
    const val TOP = 1.07f
    /** Idle (speech / silence) breathing: centre and swing, ~10 s period (6 / min). */
    const val IDLE = 0.70f
    const val IDLE_SWING = 0.045f
    const val IDLE_PERIOD_MS = 10_000.0
    /** Glide between idle and paced breathing so the orb never jumps. */
    const val GLIDE_MS = 1_600L

    /** Index of the event that contains [ms] (binary search; the timeline is contiguous from 0). */
    fun indexAt(t: Timeline, ms: Long): Int {
        val ev = t.events
        if (ev.isEmpty()) return -1
        var lo = 0; var hi = ev.lastIndex
        if (ms < ev[0].startMs) return 0
        if (ms >= ev[hi].endMs) return hi
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (ev[mid].startMs <= ms) lo = mid else hi = mid - 1
        }
        return lo
    }

    fun eventAt(t: Timeline, ms: Long): Ev? = indexAt(t, ms).takeIf { it >= 0 }?.let { t.events[it] }

    private fun ease(x: Float): Float { val c = x.coerceIn(0f, 1f); return c * c * (3 - 2 * c) }
    private fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f

    private fun idle(ms: Long): Float = IDLE + IDLE_SWING * sin((ms / IDLE_PERIOD_MS * 2 * PI).toFloat())

    /** Orb scale for one breath phase at fraction [f] (0..1). */
    fun breathScale(e: Ev.Breath, f: Float): Float {
        val sigh = (BreathLibrary.of(e.patternId)?.topUp ?: 0.0) > 0
        val top = if (sigh) TOP else HIGH
        return when (e.phase) {
            BreathPhase.INHALE -> lerp(LOW, HIGH, ease(f))
            BreathPhase.TOP_UP -> lerp(HIGH, TOP, ease(f))
            BreathPhase.HOLD -> HIGH
            BreathPhase.EXHALE -> lerp(top, LOW, ease(f))
            BreathPhase.HOLD_OUT -> LOW
        }
    }

    /**
     * Orb scale at [ms]: paced breath phases drive it exactly; between them the orb breathes idly at ~6 / min and
     * glides to empty ([LOW]) before a breath block starts and back from it after one ends.
     */
    fun orbScale(t: Timeline, ms: Long): Float {
        val i = indexAt(t, ms)
        if (i < 0) return idle(ms)
        val e = t.events[i]
        val f = if (e.durMs <= 0) 0f else ((ms - e.startMs).toFloat() / e.durMs).coerceIn(0f, 1f)
        if (e is Ev.Breath) return breathScale(e, f)
        var s = idle(ms)
        // glide down into the next breath block
        val next = t.events.getOrNull(i + 1)
        if (next is Ev.Breath) {
            val left = next.startMs - ms
            if (left < GLIDE_MS) s = lerp(s, LOW, ease(1f - left.toFloat() / GLIDE_MS))
        }
        // glide up out of the previous one
        val prev = t.events.getOrNull(i - 1)
        if (prev is Ev.Breath) {
            val since = ms - e.startMs
            if (since < GLIDE_MS) s = lerp(LOW, s, ease(since.toFloat() / GLIDE_MS))
        }
        return s
    }

    /** What the phase label under the orb says ("Breathe in" · 3), or null outside paced breathing. */
    data class PhaseLabel(val word: String, val secondsLeft: Int, val phase: BreathPhase, val fraction: Float)

    fun phaseWord(p: BreathPhase): String = when (p) {
        BreathPhase.INHALE -> "Breathe in"; BreathPhase.TOP_UP -> "A little more"; BreathPhase.HOLD -> "Hold"
        BreathPhase.EXHALE -> "Breathe out"; BreathPhase.HOLD_OUT -> "Rest"
    }

    fun phaseAt(t: Timeline, ms: Long): PhaseLabel? {
        val e = eventAt(t, ms) as? Ev.Breath ?: return null
        val left = ((e.endMs - ms + 999) / 1000).toInt().coerceAtLeast(1)
        return PhaseLabel(phaseWord(e.phase), left, e.phase, ((ms - e.startMs).toFloat() / e.durMs.coerceAtLeast(1)).coerceIn(0f, 1f))
    }

    /** Caption on screen: the line being spoken, held [HOLD_MS] after it ends (fades out in the UI), else null. */
    const val HOLD_MS = 2_500L
    fun captionAt(caps: List<Caption>, ms: Long): Caption? =
        caps.lastOrNull { ms >= it.startMs && ms < it.endMs + HOLD_MS }

    /** Opacity of [c] at [ms]: 400 ms fade in, fade out over the hold. */
    fun captionAlpha(c: Caption, ms: Long): Float {
        val inF = ((ms - c.startMs) / 400f).coerceIn(0f, 1f)
        val outF = if (ms <= c.endMs) 1f else (1f - (ms - c.endMs).toFloat() / HOLD_MS).coerceIn(0f, 1f)
        return minOf(inF, outF)
    }

    /** Body-scan region in focus at [ms], or null. */
    fun focusAt(spans: List<FocusSpan>, ms: Long): FocusSpan? = spans.firstOrNull { ms >= it.startMs && ms < it.endMs }

    /** Regions already scanned before [ms] (they stay softly lit: a trail of settled muscles). */
    fun scannedBefore(spans: List<FocusSpan>, ms: Long): List<Region> = spans.filter { it.endMs <= ms }.map { it.region }.distinct()

    /** "4:05" */
    fun mmss(ms: Long): String { val s = (ms.coerceAtLeast(0) / 1000).toInt(); return "%d:%02d".format(s / 60, s % 60) }

    /** Display name for a scan region ("Shoulders", "Calves & feet"). */
    fun regionName(r: Region): String = when (r) {
        Region.HEAD -> "Face & forehead"; Region.NECK -> "Neck & throat"; Region.SHOULDERS -> "Shoulders"; Region.UPPER_BACK -> "Upper back"
        Region.CHEST -> "Chest"; Region.LUNGS -> "Breath"; Region.BICEPS -> "Upper arms"; Region.TRICEPS -> "Backs of the arms"
        Region.FOREARMS -> "Forearms & hands"; Region.CORE -> "Belly"; Region.LOWER_BACK -> "Lower back"; Region.GLUTES -> "Hips"
        Region.QUADS -> "Front of the thighs"; Region.HAMSTRINGS -> "Backs of the legs"; Region.CALVES -> "Calves & feet"; Region.HEART -> "Heartbeat"
    }
}
