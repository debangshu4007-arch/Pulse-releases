package com.deb.pulse.med

import com.deb.pulse.train.Region
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** The main sequence of a session: speech, breath phases and gaps, back to back from 0 to [Timeline.totalMs]. */
sealed class Ev {
    abstract val startMs: Long
    abstract val durMs: Long
    val endMs: Long get() = startMs + durMs

    /** A spoken line. [key] is the TTS cue id (stable within a script); [estimated] = no real clip length yet. */
    data class Speak(override val startMs: Long, override val durMs: Long, val key: String, val text: String, val phase: Phase, val estimated: Boolean) : Ev()
    /** One breath phase; [cue] = the short word spoken at its start (only the first few cycles), else null. */
    data class Breath(override val startMs: Long, override val durMs: Long, val phase: BreathPhase, val cycle: Int, val patternId: String, val cue: String?) : Ev()
    /** Silence. [practice] = deep-practice silence (open meditation), not just a pause after a line. */
    data class Gap(override val startMs: Long, override val durMs: Long, val practice: Boolean = false) : Ev()
}

/** Body-scan highlight on the 3D body, from the step's line until the next step (overlay track). */
data class FocusSpan(val startMs: Long, val endMs: Long, val region: Region)

/** [SOFT] (v1.0.1): a quiet bowl inside a long silence of a short session, so it never feels like the voice died. */
enum class ChimeKind { START, SECTION, END, SOFT }
data class Chime(val atMs: Long, val kind: ChimeKind)

data class Timeline(
    val scriptId: String,
    val totalMs: Long,
    val events: List<Ev>,
    val focus: List<FocusSpan>,
    val chimes: List<Chime>,
    /** > 0 when even the tightest fit didn't reach the requested length (too many words). */
    val overrunMs: Long = 0,
    /** Lines the fit had to drop (practice lines, last first). */
    val droppedLines: Int = 0,
) {
    val speechMs: Long get() = events.filterIsInstance<Ev.Speak>().sumOf { it.durMs }
    val speechShare: Double get() = if (totalMs <= 0) 0.0 else speechMs.toDouble() / totalMs
    /** Every distinct text the TTS needs: lines by key plus the short breath cue words. */
    fun cues(): Map<String, String> {
        val m = LinkedHashMap<String, String>()
        events.forEach { e ->
            when (e) {
                is Ev.Speak -> m[e.key] = e.text
                is Ev.Breath -> e.cue?.let { m[TimelineBuilder.cueKey(it)] = it }
                else -> {}
            }
        }
        return m
    }
    fun at(ms: Long): Ev? = events.firstOrNull { ms >= it.startMs && ms < it.endMs }
}

/**
 * Lays a [MedScript] out on the clock and fits it to the session length exactly, the way a meditation editor places
 * pauses by hand: speech first (estimated from the mode's speaking rate, or the real TTS clip lengths in [spokenMs]),
 * then every pause at its minimum, then the spare time goes to (1) the pauses, up to their maximum, (2) "fill" breath
 * blocks as whole cycles, (3) flexible practice silences, (4) the final silence. When the words don't fit, practice
 * lines are dropped (last first), then fixed breath blocks shrink to 3 cycles, then pauses tighten to 1 s.
 * Pure and deterministic.
 */
object TimelineBuilder {
    const val MIN_GAP_MS = 1_000L
    const val END_BOWL_LEAD_MS = 8_000L
    /** v1.0.1: silences longer than this in a short session get a soft bowl (about every [SOFT_CUE_EVERY_MS]). */
    const val SOFT_CUE_SILENCE_MS = 60_000L
    const val SOFT_CUE_EVERY_MS = 45_000L
    const val SOFT_CUE_MAX_MIN = 15
    /** firstCycle for a block that continues an already-ramped pattern (cycle index past every ramp). */
    private const val RAMPED = 1_000
    fun cueKey(word: String) = "cue:" + word.lowercase().replace(' ', '_')
    fun lineKey(block: Int, line: Int) = "b${block}l${line}"

    /** Speaking time estimate: words at the mode's rate plus a beat per comma / full stop. */
    fun estimateMs(text: String, wpm: Int): Long {
        val words = text.split(Regex("\\s+")).count { it.isNotBlank() }
        val beats = text.count { it == ',' || it == ';' || it == '—' } * 250 + text.count { it == '.' || it == '?' || it == '!' } * 350
        return max(800L, (words * 60_000.0 / wpm).roundToLong() + beats)
    }

    // ---- internal plan items -------------------------------------------------------------------------------
    private sealed class Item
    private class SpeakI(val key: String, val text: String, val phase: Phase, val ms: Long, val estimated: Boolean, val block: Int, val dropOrder: Int, val region: Region?) : Item()
    private class GapI(val minMs: Long, val maxMs: Long, val practice: Boolean, val flexible: Boolean, val ownerLine: SpeakI?) : Item() {
        var ms = minMs
    }
    private class BreathI(val p: BreathPattern, var cycles: Int, val fill: Boolean, val spokenCues: Int, var firstCycle: Int = 0) : Item() {
        var extraCycles = 0
        val total get() = cycles + extraCycles
        fun ms() = BreathLibrary.durationMs(p, total, firstCycle)
    }

    fun build(script: MedScript, spokenMs: Map<String, Long> = emptyMap(), totalMs: Long = script.totalMs): Timeline {
        val pace = script.mode.pace
        val items = ArrayList<Item>()
        val nSpoken = script.blocks.sumOf { b -> when (b) { is Block.Talk -> b.lines.size; is Block.Scan -> b.steps.size; else -> 0 } }.coerceAtLeast(1)
        var spokenIdx = 0
        var practiceRank = 0
        fun thin(r: ClosedFloatingPointRange<Double>): Pair<Long, Long> {
            val prog = spokenIdx.toDouble() / nSpoken
            val f = 1.0 + pace.thinOut * prog
            return (r.start * f * 1000).roundToLong() to (r.endInclusive * f * 1000).roundToLong()
        }
        script.blocks.forEachIndexed { bi, b ->
            when (b) {
                is Block.Talk -> b.lines.forEachIndexed { li, line ->
                    val key = lineKey(bi, li)
                    val real = spokenMs[key]
                    val s = SpeakI(key, line, b.phase, real ?: estimateMs(line, pace.wpm), real == null, bi,
                        if (b.phase == Phase.PRACTICE || b.phase == Phase.SETTLE) ++practiceRank else 0, null)
                    items += s
                    val last = li == b.lines.lastIndex
                    val (mn, mx) = thin(if (last) pace.blockGap else pace.lineGap)
                    spokenIdx++
                    items += GapI(mn, mx, practice = false, flexible = false, ownerLine = s)
                }
                is Block.Scan -> b.steps.forEachIndexed { si, st ->
                    val key = lineKey(bi, si)
                    val real = spokenMs[key]
                    val s = SpeakI(key, st.line, Phase.PRACTICE, real ?: estimateMs(st.line, pace.wpm), real == null, bi, 0, st.region)
                    items += s
                    val (mn, mx) = thin(pace.scanGap)
                    spokenIdx++
                    items += GapI(mn, mx, practice = false, flexible = false, ownerLine = s)
                }
                is Block.Breathe -> {
                    val p = BreathLibrary.of(b.patternId) ?: BreathLibrary.NATURAL
                    if (p.paced) {
                        val fill = b.cycles <= 0
                        val base = if (fill) min(4, p.maxCycles) else b.cycles.coerceIn(1, p.maxCycles)
                        items += BreathI(p, base, fill, b.spokenCues.coerceIn(0, 6))
                        val (mn, mx) = thin(pace.lineGap)
                        items += GapI(mn, mx, practice = false, flexible = false, ownerLine = null)
                    } else {
                        // Natural breathing: a practice silence the voice has already introduced.
                        items += GapI(30_000, 30_000, practice = true, flexible = true, ownerLine = null)
                    }
                }
                is Block.Silence -> items += GapI(b.minSec.coerceIn(3, 1800) * 1000L, Long.MAX_VALUE, practice = true, flexible = b.flexible, ownerLine = null)
            }
        }
        // Closing silence after the last line (replaces the last block gap).
        val endGap = GapI((pace.endSilenceSec * 1000).roundToLong(), Long.MAX_VALUE, practice = false, flexible = true, ownerLine = null)
        if (items.lastOrNull() is GapI && (items.last() as GapI).ownerLine != null) items.removeAt(items.lastIndex)
        items += endGap

        // Ramp continuity: consecutive breath blocks of the same pattern continue the cycle count.
        // A breath block right after another of the same pattern is already slowed down: no second ramp.
        var lastPat: String? = null
        items.forEach { if (it is BreathI) { if (it.p.id == lastPat) it.firstCycle = RAMPED; lastPat = it.p.id } }

        var dropped = 0
        fun fixed(): Long = items.sumOf { when (it) { is SpeakI -> it.ms; is GapI -> it.minMs; is BreathI -> it.ms() } }

        // ---- too long: drop practice lines, then shrink breath blocks, then tighten pauses -----------------------
        while (fixed() > totalMs) {
            val victim = items.filterIsInstance<SpeakI>().filter { it.dropOrder > 0 }.maxByOrNull { it.dropOrder } ?: break
            val idx = items.indexOf(victim)
            items.removeAt(idx)
            if (idx < items.size && (items[idx] as? GapI)?.ownerLine === victim) items.removeAt(idx)
            dropped++
        }
        if (fixed() > totalMs) items.filterIsInstance<BreathI>().forEach { it.cycles = min(it.cycles, 3) }
        // Practice silences give way next (a 3-minute body scan still has to end on time).
        if (fixed() > totalMs) items.replaceAll { if (it is GapI && it.practice) GapI(min(it.minMs, 5_000), it.maxMs, true, it.flexible, null) else it }
        var gapsOverride: Long? = null
        if (fixed() > totalMs) gapsOverride = MIN_GAP_MS

        val gaps = items.filterIsInstance<GapI>()
        if (gapsOverride != null) gaps.forEach { it.ms = min(it.minMs, gapsOverride) } else gaps.forEach { it.ms = it.minMs }
        fun used(): Long = items.sumOf { when (it) { is SpeakI -> it.ms; is GapI -> it.ms; is BreathI -> it.ms() } }

        var spare = totalMs - used()
        if (spare > 0) {
            // (1) bounded pauses toward their max.
            val bounded = gaps.filter { it.maxMs != Long.MAX_VALUE && it.maxMs > it.minMs }
            val room = bounded.sumOf { it.maxMs - it.minMs }
            val receivers = items.count { it is BreathI && it.fill } + gaps.count { it.flexible && it.practice }
            if (room > 0) {
                // Leave most of the spare for practice when there is somewhere to put it.
                val share = if (receivers > 0) min(1.0, spare * 0.5 / room) else min(1.0, spare.toDouble() / room)
                bounded.forEach { it.ms = it.minMs + ((it.maxMs - it.minMs) * share).toLong() } // floor: never overshoots
                spare = totalMs - used()
            }
            // (2) fill breath blocks and (3) practice silences share the rest equally.
            val fills = items.filterIsInstance<BreathI>().filter { it.fill }
            val silences = gaps.filter { it.flexible && it.practice }
            val parts = fills.size + silences.size
            if (parts > 0 && spare > 0) {
                val each = spare / parts
                fills.forEach { f ->
                    val cyc = BreathLibrary.cycleMs(f.p).coerceAtLeast(1)
                    val room2 = (f.p.maxCycles - f.cycles).coerceAtLeast(0)
                    f.extraCycles = min(room2, floor(each.toDouble() / cyc).toInt())
                }
                spare = totalMs - used()
                if (silences.isNotEmpty() && spare > 0) {
                    val per = spare / silences.size
                    silences.forEach { it.ms += per }
                }
                spare = totalMs - used()
            }
            // (4) whatever is left (rounding, or no receivers) lengthens the closing silence.
            if (spare > 0) endGap.ms += spare
        }
        val overrun = max(0L, used() - totalMs)

        // ---- emit ---------------------------------------------------------------------------------------------
        val ev = ArrayList<Ev>()
        val focus = ArrayList<FocusSpan>()
        val chimes = ArrayList<Chime>()
        var t = 0L
        var lastBlock = -1
        var openRegion: Pair<Region, Long>? = null
        fun closeRegion(at: Long) { openRegion?.let { (r, s) -> if (at > s) focus += FocusSpan(s, at, r) }; openRegion = null }
        chimes += Chime(0, ChimeKind.START)
        for (it in items) {
            when (it) {
                is SpeakI -> {
                    if (lastBlock >= 0 && it.block != lastBlock && it.phase == Phase.RETURN) chimes += Chime(t, ChimeKind.SECTION)
                    lastBlock = it.block
                    if (it.region != null) { closeRegion(t); openRegion = it.region to t } else closeRegion(t)
                    ev += Ev.Speak(t, it.ms, it.key, it.text, it.phase, it.estimated); t += it.ms
                }
                is GapI -> { if (it.ms > 0) { ev += Ev.Gap(t, it.ms, it.practice); t += it.ms } }
                is BreathI -> {
                    closeRegion(t)
                    BreathLibrary.steps(it.p, it.total, it.firstCycle).forEach { s ->
                        val cue = if (s.cycle - it.firstCycle < it.spokenCues && it.firstCycle != RAMPED) s.phase.cue else null
                        ev += Ev.Breath(t, s.durMs, s.phase, s.cycle - it.firstCycle, it.p.id, cue); t += s.durMs
                    }
                }
            }
        }
        closeRegion(t)
        // A long silence in a short guided session can feel like the voice died: a soft bowl keeps company.
        if (script.minutes <= SOFT_CUE_MAX_MIN && script.mode != MedMode.SLEEP && script.mode.voiced) {
            ev.filterIsInstance<Ev.Gap>().filter { it.durMs > SOFT_CUE_SILENCE_MS }.forEach { g ->
                val count = max(1, (g.durMs / SOFT_CUE_EVERY_MS).toInt())
                val every = g.durMs / (count + 1)
                for (k in 1..count) chimes += Chime(g.startMs + every * k, ChimeKind.SOFT)
            }
        }
        // The closing bowl rings near the end so its decay runs into the fade-out.
        if (t > 0) chimes += Chime(max(0, t - min(endGap.ms, END_BOWL_LEAD_MS)), ChimeKind.END)
        return Timeline(script.id, t, ev, focus, chimes.sortedBy { it.atMs }, overrun, dropped)
    }
}
