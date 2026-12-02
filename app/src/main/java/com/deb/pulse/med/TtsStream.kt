package com.deb.pulse.med

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/*
 * v1.0.1 streaming voice (Deb: "downloaded and took time to fire up every time", "VO stops midway").
 *
 *  - Play starts as soon as the opening lines are voiced; [StreamPrep] keeps synthesising ahead of the playhead.
 *  - The timeline is fixed before Play: lines that are not voiced yet get a padded *slot* (estimate × learned pace ratio,
 *    see [SlotSizing]), so the session still ends exactly on time. A clip plays in its slot only when it fits before
 *    the next voice event ([SlotPlan], [StreamVoiceTrack]): the stream stays gapless and never overlaps.
 *  - Lines whose online voice failed are retried in the background with spaced backoff (one request at a time, never
 *    two inside [StreamPrep.Cfg.minGapMs], HTTP 429 pauses all requests), and when a line is still missing close to its
 *    time it is spoken with the phone's own voice ([LocalVoice], Android TextToSpeech) into the same mixer stream.
 *  - Only the line text and the constant style string are ever sent (unchanged privacy rule).
 */

/** What the mixer needs from a voice track (the classic [VoiceTrack] and the streaming [StreamVoiceTrack]). */
interface VoiceSource {
    /** True when a clip is (or will be, for the 250 ms duck look-ahead) sounding at [ms]. */
    fun activeAt(ms: Long): Boolean
    /** Voice sample in -1..1 at [frame] of an output stream at [sr]. Frames only move forward between [reset]s. */
    fun sample(frame: Long, sr: Int): Double
    fun reset()
}

/** On-device speech for lines the online voice could not deliver (24 kHz mono PCM, tidied), or null on failure. */
fun interface LocalVoice { fun synth(text: String): ShortArray? }

/** One place on the session clock where a voice clip may start, and how long it may run before the next voice event. */
data class Slot(val key: String, val startMs: Long, val maxMs: Long, val text: String, val cue: Boolean)

object SlotPlan {
    /** Small safety margin between one clip's end and the next voice event. */
    const val MARGIN_MS = 150L

    /**
     * Every voice event of [t] in order: spoken lines (room until the next line or spoken breath word) and breath cue
     * words (their phase + 400 ms, as [QueuePlan] allows). Room never reaches the next voice event, so any set of clips
     * that respect [Slot.maxMs] is gapless (no overlap) by construction.
     */
    fun slots(t: Timeline): List<Slot> {
        data class V(val key: String, val start: Long, val text: String, val cue: Boolean, val cueRoom: Long)
        val v = ArrayList<V>()
        t.events.forEach { e ->
            when (e) {
                is Ev.Speak -> v += V(e.key, e.startMs, e.text, false, 0)
                is Ev.Breath -> e.cue?.let { w -> v += V(TimelineBuilder.cueKey(w), e.startMs, w, true, e.durMs + 400) }
                else -> {}
            }
        }
        return v.mapIndexed { i, x ->
            val next = if (i + 1 < v.size) v[i + 1].start else t.totalMs + 2_000
            var room = next - x.start - MARGIN_MS
            if (x.cue) room = min(room, x.cueRoom)
            Slot(x.key, x.start, max(0, room), x.text, x.cue)
        }
    }

    /** When each cue is first needed on the session clock (for the prep queue order and deadlines). */
    fun due(t: Timeline): Map<String, Long> {
        val m = LinkedHashMap<String, Long>()
        slots(t).forEach { s -> if (s.key !in m) m[s.key] = s.startMs }
        return m
    }
}

/**
 * Slot length for a line that has no clip yet: the mode-rate estimate scaled by the voice's learned real/estimate
 * ratio, plus headroom. A clip longer than its slot can still play if it fits before the next voice event (the pause
 * after a line is part of [Slot.maxMs]); shorter clips just leave a slightly longer pause.
 */
object SlotSizing {
    const val DEFAULT_RATIO = 1.15
    const val HEADROOM = 1.12
    const val PAD_MS = 350L

    fun slotMs(estimateMs: Long, ratio: Double): Long = ceil(estimateMs * ratio.coerceIn(0.6, 2.2) * HEADROOM).toLong() + PAD_MS

    /** Median real / estimate over the clips we have (null when none), for the next session's slots. */
    fun learnedRatio(realMs: Map<String, Long>, estimateMs: Map<String, Long>): Double? {
        val r = realMs.mapNotNull { (k, v) -> estimateMs[k]?.takeIf { it > 0 }?.let { v.toDouble() / it } }.sorted()
        if (r.isEmpty()) return null
        return r[r.size / 2].coerceIn(0.6, 2.2)
    }

    /** Spoken lengths for the timeline: real clips where we have them, padded slots elsewhere. */
    fun spoken(script: MedScript, real: Map<String, Long>, ratio: Double, scale: Double = 1.0): Map<String, Long> {
        val est = TimelineBuilder.build(script).events.filterIsInstance<Ev.Speak>().associate { it.key to it.durMs }
        return est.mapValues { (k, e) -> real[k] ?: slotMs(e, ratio * scale) }
    }

    /**
     * The session timeline with slots, never longer than asked and never dropping more lines than the plain estimate
     * would: padding shrinks step by step when a short, wordy session (a 3-minute body scan) can't hold full slots,
     * and at worst the slots are the plain estimates (a clip longer than its slot can still use the pause after it).
     */
    fun timeline(script: MedScript, real: Map<String, Long>, ratio: Double): Timeline {
        val base = TimelineBuilder.build(script, real)
        for (scale in listOf(1.0, 0.9, 0.8, 0.7, 0.6)) {
            val t = TimelineBuilder.build(script, spoken(script, real, ratio, scale))
            if (t.overrunMs <= base.overrunMs && t.droppedLines <= base.droppedLines) return t
        }
        return base
    }
}

/** Counters for the Data check report (why a line was or wasn't voiced). Thread-safe. */
class VoiceStats {
    val lines = AtomicInteger(); val cached = AtomicInteger(); val headReady = AtomicInteger()
    val remoteOk = AtomicInteger(); val attempts = AtomicInteger(); val http429 = AtomicInteger(); val timeouts = AtomicInteger()
    val otherFails = AtomicInteger(); val device = AtomicInteger(); val deviceFailed = AtomicInteger()
    val played = AtomicInteger(); val playedLate = AtomicInteger(); val missed = AtomicInteger(); val tooLong = AtomicInteger()
    @Volatile var fatal: String? = null
    @Volatile var lastError: String? = null
    /** Session-clock start (ms) of every line that ended up caption-only (missing / too long): the player shows its caption. */
    val captionOnlyAt: MutableSet<Long> = ConcurrentHashMap.newKeySet()
    private val reasons = ConcurrentHashMap<String, AtomicInteger>()
    fun reason(r: String) { reasons.getOrPut(r) { AtomicInteger() }.incrementAndGet(); lastError = r }
    fun reasons(): Map<String, Int> = reasons.mapValues { it.value.get() }

    fun summary(): String = buildString {
        append("lines ${lines.get()} · cached ${cached.get()} · ready before play ${headReady.get()} · online ok ${remoteOk.get()}/${attempts.get()} requests")
        append(" · 429 ${http429.get()} · timeouts ${timeouts.get()} · other fails ${otherFails.get()}")
        append(" · phone voice ${device.get()}${if (deviceFailed.get() > 0) " (+${deviceFailed.get()} failed)" else ""}")
        append(" · played ${played.get()} (late ${playedLate.get()}) · caption-only ${missed.get()} · too long ${tooLong.get()}")
        fatal?.let { append(" · stopped: $it") }
    }
}

/**
 * The streaming voice track: each [Slot] decides at its start (or up to [graceMs] later, if the clip is a moment late)
 * whether its clip is ready and fits in [Slot.maxMs]. Ready → plays from that moment; missing / too long → the line
 * stays a caption. Clips are read from disk when they start and dropped when they end. Mutated only by the audio thread;
 * [clips] is filled concurrently by [StreamPrep].
 */
class StreamVoiceTrack(
    slots: List<Slot>,
    private val clips: Map<String, Clip>,
    private val loader: (Clip) -> ShortArray?,
    private val graceMs: Long = 4_000,
    private val onSlot: (Slot, SlotOutcome) -> Unit = { _, _ -> },
) : VoiceSource {
    enum class SlotOutcome { PLAYED, PLAYED_LATE, MISSING, TOO_LONG }

    private val slots = slots.sortedBy { it.startMs }
    private val n = this.slots.size
    private val state = IntArray(n)                 // 0 pending, 1 playing, 2 done
    private val startFrame = LongArray(n)
    private val pcm = arrayOfNulls<ShortArray>(n)
    private var cursor = 0

    /** Actual start (ms on the session clock) of every slot that played, for tests / QA. */
    val playedAt = ConcurrentHashMap<String, Long>()

    override fun reset() { java.util.Arrays.fill(state, 0); java.util.Arrays.fill(pcm, null); cursor = 0 }

    override fun activeAt(ms: Long): Boolean {
        for (i in cursor until n) {
            val s = slots[i]
            if (s.startMs > ms) break
            when (state[i]) {
                1 -> { val p = pcm[i] ?: continue; val st = startFrameMs(i); if (ms >= st && ms < st + p.size * 1000L / TtsProvider.SAMPLE_RATE) return true }
                0 -> { val c = clips[s.key]; if (c != null && c.ms <= s.maxMs) return true }
            }
        }
        return false
    }

    private var lastSr = 48_000
    private fun startFrameMs(i: Int): Long = startFrame[i] * 1000 / lastSr

    override fun sample(frame: Long, sr: Int): Double {
        lastSr = sr
        val ms = frame * 1000 / sr
        var acc = 0.0
        var i = cursor
        while (i < n) {
            val s = slots[i]
            if (s.startMs > ms) break
            when (state[i]) {
                0 -> {
                    val late = ms - s.startMs
                    // Re-check a waiting slot about every 20 ms, not every frame.
                    if (late == 0L || frame % 256 == 0L) {
                        val c = clips[s.key]
                        if (c != null) {
                            if (late + c.ms <= s.maxMs) {
                                val p = loader(c)
                                if (p != null && p.isNotEmpty()) {
                                    pcm[i] = p; startFrame[i] = frame; state[i] = 1; playedAt[s.key] = ms
                                    onSlot(s, if (late > 40) SlotOutcome.PLAYED_LATE else SlotOutcome.PLAYED)
                                } else { state[i] = 2; onSlot(s, SlotOutcome.MISSING) }
                            } else if (late == 0L || late > min(graceMs, s.maxMs)) { state[i] = 2; onSlot(s, SlotOutcome.TOO_LONG) }
                        } else if (late > min(graceMs, s.maxMs / 2)) { state[i] = 2; onSlot(s, SlotOutcome.MISSING) }
                    }
                }
                1 -> {
                    val p = pcm[i]!!
                    val pos = (frame - startFrame[i]).toDouble() * TtsProvider.SAMPLE_RATE / sr
                    val i0 = pos.toInt()
                    if (i0 >= p.size) { state[i] = 2; pcm[i] = null }
                    else if (i0 >= 0) {
                        val i1 = min(i0 + 1, p.size - 1); val f = pos - i0
                        acc += (p[i0] * (1 - f) + p[i1] * f) / 32768.0
                    }
                }
            }
            i++
        }
        while (cursor < n && state[cursor] == 2) cursor++
        return acc
    }
}

/**
 * Background voice preparation with deadlines. [step] makes one scheduling decision (pure apart from the injected
 * client / cache / local voice), so tests drive it with fake clocks; [run] loops it on a worker thread.
 *
 * Order of work each step: (1) cues whose time has passed are closed; (2) a cue that is due within
 * [Cfg.fallbackLeadMs] and still has no clip is spoken with the phone's voice; (3) otherwise the earliest cue that still
 * needs the online voice is requested, one at a time, at least [Cfg.minGapMs] apart, with per-cue retry backoff and a
 * global pause on HTTP 429 (Retry-After when given). An online clip that arrives before its slot replaces a phone-voice
 * fallback. A fatal error (bad key, no balance) stops online requests; the phone voice carries the rest.
 */
class StreamPrep(
    private val sessionId: String,
    private val voice: TtsVoice,
    private val key: String,
    private val client: TtsClient,
    private val cache: TtsCache,
    cues: Map<String, String>,
    due: Map<String, Long>,
    val clips: ConcurrentHashMap<String, Clip> = ConcurrentHashMap(),
    private val local: LocalVoice? = null,
    val stats: VoiceStats = VoiceStats(),
    private val log: (String) -> Unit = {},
    private val cfg: Cfg = Cfg(),
) {
    data class Cfg(
        val minGapMs: Long = 900,
        val fallbackLeadMs: Long = 9_000,
        /** Before Play: how long an opening line waits for the online voice before the phone voice takes it. */
        val prePlayPatienceMs: Long = 12_000,
        /** Before Play, lines due within this window count as "opening" (eligible for the pre-play fallback). */
        val headWindowMs: Long = 20_000,
        val retryMs: Long = 3_000,
        val backoff429: List<Long> = listOf(6_000, 12_000, 20_000, 30_000),
        val maxAttempts: Int = 6,
    )

    private class Job(val key: String, val text: String, @Volatile var due: Long) {
        @Volatile var attempts = 0; @Volatile var nextAt = 0L; @Volatile var remoteDone = false; @Volatile var closed = false
        @Volatile var fallback = false; @Volatile var deviceTried = false
        val cue get() = key.startsWith("cue:")
    }

    private val jobs: List<Job>
    @Volatile var fatal: String? = null; private set
    private var pausedUntil = 0L
    private var n429 = 0
    private var lastStart = Long.MIN_VALUE / 4
    private var startedWall: Long? = null
    @Volatile var cancelled = false

    init {
        client.maxTries = 1
        client.timeoutMs = 25_000
        jobs = cues.map { (k, text) -> Job(k, text, due[k] ?: Long.MAX_VALUE / 4) }.sortedBy { it.due }
        stats.lines.set(cues.keys.count { !it.startsWith("cue:") })
        jobs.forEach { j ->
            val f = cache.file(if (j.cue) null else sessionId, voice, j.text)
            if (f.isFile && f.length() > 0) { clips[j.key] = Clip(f, cache.durationMs(f)); j.remoteDone = true; if (!j.cue) stats.cached.incrementAndGet() }
        }
    }

    /** Re-time the queue after the timeline is rebuilt with real / slot lengths. */
    // Not synchronized: [step] may be inside a network call; these only read / write single volatile fields.
    fun setDue(due: Map<String, Long>) { jobs.forEach { j -> due[j.key]?.let { j.due = it } } }

    /** Still has work: online voice not settled, or a phone-voice fallback that may still be needed. */
    private fun isOpen(j: Job) = !j.closed && (!j.remoteDone || (local != null && !j.cue && !j.deviceTried && clips[j.key] == null))

    /** Keys from [keys] that have no clip yet and can still get one. */
    fun waiting(keys: Collection<String>): Int = keys.count { k -> clips[k] == null && jobs.any { it.key == k && isOpen(it) } }

    val finished: Boolean get() = jobs.none { isOpen(it) }

    /**
     * One decision. [now] = heard session position (ms) once playing, null before Play; [wall] = monotonic ms.
     * Returns how long to wait before the next step (0 = immediately), or -1 when nothing is left to do.
     */
    @Synchronized fun step(now: Long?, wall: Long): Long {
        if (startedWall == null) startedWall = wall
        // (1) close cues whose slot has started: nothing we fetch now can still play.
        if (now != null) jobs.forEach { j -> if (!j.closed && now >= j.due) j.closed = true }
        if (fatal != null) jobs.forEach { it.remoteDone = true }
        val open = jobs.filter { isOpen(it) }
        if (open.isEmpty()) return -1

        // (2) phone-voice fallback for lines about to be needed.
        if (local != null) {
            val urgent = open.firstOrNull { j ->
                !j.cue && !j.deviceTried && clips[j.key] == null && (
                    if (now != null) j.due - now <= cfg.fallbackLeadMs
                    else j.due <= cfg.headWindowMs && (j.attempts > 0 || fatal != null || wall - startedWall!! >= cfg.prePlayPatienceMs))
            }
            if (urgent != null) {
                urgent.deviceTried = true
                val pcm = runCatching { local!!.synth(urgent.text) }.getOrNull()
                if (pcm != null && pcm.isNotEmpty()) {
                    val f = java.io.File(cache.sessionDir(sessionId), "dev_" + TtsCache.hash(urgent.text) + ".pcm")
                    runCatching { cache.write(f, pcm) }.onSuccess {
                        clips.putIfAbsent(urgent.key, Clip(f, TtsRequests.durationMs(pcm.size)))
                        urgent.fallback = true; stats.device.incrementAndGet(); log("med voice: phone voice for ${urgent.key}")
                    }.onFailure { stats.deviceFailed.incrementAndGet() }
                } else { stats.deviceFailed.incrementAndGet(); stats.reason("phone voice failed"); log("med voice: phone voice failed for ${urgent.key}") }
                return 0
            }
        }

        // (3) online voice, one request at a time.
        if (open.none { !it.remoteDone }) return 250          // only phone-voice fallbacks left: they become urgent with time
        if (wall < pausedUntil) return min(250, pausedUntil - wall)
        if (wall - lastStart < cfg.minGapMs) return min(250, cfg.minGapMs - (wall - lastStart))
        val j = open.filter { !it.remoteDone && it.nextAt <= wall }.minByOrNull { it.due } ?: return 250
        lastStart = wall
        j.attempts++; stats.attempts.incrementAndGet()
        when (val o = runCatching { client.synth(voice, key, j.text) }.getOrElse { TtsClient.Outcome.Failed(-1, it.javaClass.simpleName, false) }) {
            is TtsClient.Outcome.Ok -> {
                val f = cache.file(if (j.cue) null else sessionId, voice, j.text)
                runCatching { cache.write(f, o.pcm) }.onSuccess {
                    // An online clip replaces a phone-voice fallback only while its slot hasn't started (step 1 closes it after).
                    clips[j.key] = Clip(f, TtsRequests.durationMs(o.pcm.size))
                    j.remoteDone = true; j.fallback = false; stats.remoteOk.incrementAndGet()
                    n429 = max(0, n429 - 1)
                }.onFailure { j.nextAt = wall + cfg.retryMs; stats.reason("cache write failed") }
            }
            is TtsClient.Outcome.Failed -> {
                val why = when { o.code == 429 -> "HTTP 429 rate limit"; o.code == -2 -> "timeout"; o.code == -1 -> "no connection"; else -> "HTTP ${o.code}: ${o.message}" }
                stats.reason(why); log("med voice: ${j.key} try ${j.attempts} failed ($why)")
                when {
                    o.fatal -> { fatal = o.message; stats.fatal = o.message }
                    o.code == 429 -> {
                        stats.http429.incrementAndGet(); n429++
                        pausedUntil = wall + (o.retryAfterMs ?: cfg.backoff429[min(n429 - 1, cfg.backoff429.lastIndex)]).coerceIn(1_000, 60_000)
                    }
                    else -> { if (o.code == -2) stats.timeouts.incrementAndGet() else stats.otherFails.incrementAndGet(); j.nextAt = wall + cfg.retryMs * j.attempts }
                }
                if (j.attempts >= cfg.maxAttempts) j.remoteDone = true
            }
        }
        return 0
    }

    /** Runs [step] until finished or cancelled. [clock] = heard position once playing (null before Play). */
    fun run(clock: () -> Long?, wall: () -> Long = { System.nanoTime() / 1_000_000 }, sleep: (Long) -> Unit = { Thread.sleep(it) }) {
        while (!cancelled) {
            val w = step(clock(), wall())
            if (w < 0) break
            if (w > 0) sleep(min(w, 250))
        }
    }
}

/** A session's streaming voice: the slots, the clips as they arrive (filled by [StreamPrep]), and its counters. */
class VoiceStream(val slots: List<Slot>, val clips: Map<String, Clip>, val stats: VoiceStats)
