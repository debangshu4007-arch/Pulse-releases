package com.deb.pulse.med

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

/*
 * v1.0.1 recorded ambience (Deb: "audio wasn't as calming as expected"). Real CC0 / public-domain recordings
 * (assets/med/amb, Ogg Vorbis; sources + licences in assets/licenses/Meditation-sounds.md) for rain, ocean, wind, a warm pad
 * and singing-bowl strikes. They are trimmed to seamless loops (equal-power crossfade, done offline in
 * work/v101med/make.py) and decoded on the phone into [AmbienceBank]. Each [Soundscape] layer is a [HybridLayer]:
 * it plays the procedural synth until the recording is decoded, then crossfades to the loop over ~3 s, and keeps the
 * procedural synth as the fallback when a file is missing or fails to decode.
 */

/** Decoded PCM: interleaved 16-bit, [channels] 1 or 2, at [rate] Hz. */
class LoopPcm(val data: ShortArray, val channels: Int, val rate: Int) {
    val frames: Int get() = data.size / channels
    val seconds: Double get() = frames.toDouble() / rate

    /**
     * Seals the wrap point: blends the last [ms] into the head with an equal-power crossfade and drops that tail, so a
     * codec's priming / padding samples never click at the loop point. Returns a new loop (shorter by [ms]).
     */
    fun sealed(ms: Int = 40): LoopPcm {
        val x = rate * ms / 1000
        if (frames <= x * 4) return this
        val keep = frames - x
        val out = data.copyOfRange(0, keep * channels)
        for (i in 0 until x) {
            val t = (i + 0.5) / x * PI / 2
            val gin = sin(t); val gout = kotlin.math.cos(t)
            for (c in 0 until channels) {
                val head = out[i * channels + c].toDouble(); val tail = data[(keep + i) * channels + c].toDouble()
                out[i * channels + c] = (head * gin + tail * gout).toInt().coerceIn(-32768, 32767).toShort()
            }
        }
        return LoopPcm(out, channels, rate)
    }
}

/** The recordings Pulse ships, by soundscape layer. */
object AmbienceAssets {
    const val DIR = "med/amb"
    /** Layer index in [Soundscape] → loop file. */
    val LOOPS = linkedMapOf(0 to "rain.ogg", 1 to "ocean.ogg", 2 to "wind.ogg", 3 to "drone.ogg")
    val BOWLS = listOf("bowl1.ogg", "bowl2.ogg", "bowl3.ogg")
    val LAYER_NAMES = listOf("rain", "ocean", "wind", "drone", "bowls")
    /** Loop level relative to the procedural layer it replaces (the files are normalised to about -21 dBFS RMS). */
    val LEVEL = doubleArrayOf(1.0, 0.95, 0.9, 0.85)

    /** Files a mix needs: loops of the layers with a gain, plus the bowls (they also ring the session's chimes). */
    fun needed(g: LayerGains): List<String> {
        val gains = doubleArrayOf(g.rain, g.ocean, g.wind, g.drone)
        return LOOPS.filter { (i, _) -> gains[i] > 0.0 }.values.toList() + BOWLS
    }
}

/** Decodes one asset (MediaCodec on the phone, a fake in tests). Null = failed (the reason goes to [AmbienceBank.failed]). */
fun interface AmbienceDecoder { fun decode(name: String): LoopPcm? }

/**
 * Decoded recordings shared by the soundscape and the chime bowls. Filled from a background thread
 * ([load]); read lock-free by the audio thread.
 */
class AmbienceBank {
    private val loops = ConcurrentHashMap<String, LoopPcm>()
    private val bowlMap = ConcurrentHashMap<String, LoopPcm>()
    val bowls = CopyOnWriteArrayList<LoopPcm>()
    val failed = ConcurrentHashMap<String, String>()

    fun loop(name: String): LoopPcm? = loops[name]
    fun has(name: String) = loops.containsKey(name) || bowlMap.containsKey(name)
    fun put(name: String, pcm: LoopPcm) {
        if (name in AmbienceAssets.BOWLS) { if (bowlMap.putIfAbsent(name, pcm) == null) { bowls.clear(); bowls.addAll(AmbienceAssets.BOWLS.mapNotNull { bowlMap[it] }) } }
        else loops[name] = pcm.sealed()
    }

    /** Decodes every name in [names] that isn't loaded or failed yet. Blocking: call off the audio thread. */
    fun load(names: Collection<String>, decoder: AmbienceDecoder) {
        names.forEach { n ->
            if (has(n) || failed.containsKey(n)) return@forEach
            val p = runCatching { decoder.decode(n) }.getOrElse { failed[n] = it.javaClass.simpleName + (it.message?.let { m -> ": ${m.take(60)}" } ?: ""); null }
            if (p != null && p.frames > p.rate / 2) put(n, p) else failed.putIfAbsent(n, "no audio")
        }
    }

    fun clear() { loops.clear(); bowlMap.clear(); bowls.clear(); failed.clear() }

    /** "rain recorded · ocean procedural (decode failed: …)" for the Data check report. */
    fun describe(g: LayerGains?): String {
        val gains = g?.let { doubleArrayOf(it.rain, it.ocean, it.wind, it.drone) }
        val parts = AmbienceAssets.LOOPS.map { (i, f) ->
            val name = AmbienceAssets.LAYER_NAMES[i]
            when {
                loops.containsKey(f) -> "$name recorded"
                failed.containsKey(f) -> "$name procedural (${failed[f]})"
                gains != null && gains[i] <= 0.0 -> "$name off"
                else -> "$name procedural (not loaded)"
            }
        }
        return parts.joinToString(" · ") + " · bowls ${if (bowls.isNotEmpty()) "recorded ×${bowls.size}" else "procedural"}"
    }
}

/**
 * Plays a recorded loop at the output rate (linear interpolation), from a seeded random start, with a slow ±1.5 dB
 * level drift so a long session never sounds parked. A mono loop is widened by reading the right channel 0.37 s later.
 */
class LoopLayer(private val sr: Int, private val loop: LoopPcm, rng: Rng, private val level: Double = 1.0) : Layer {
    private val step = loop.rate.toDouble() / sr
    private var pos = rng.next() * loop.frames
    private val offset = if (loop.channels == 1) loop.rate * 0.37 else 0.0
    private val drift = Drift(rng.fork(77), 0.84, 1.0, 6.0, 20.0, 5.0, 12.0)
    private fun at(p: Double, ch: Int): Double {
        val n = loop.frames
        var q = p % n; if (q < 0) q += n
        val i0 = q.toInt(); val i1 = if (i0 + 1 >= n) 0 else i0 + 1; val f = q - i0
        val c = loop.channels
        val a = loop.data[i0 * c + ch]; val b = loop.data[i1 * c + ch]
        return (a + (b - a) * f) / 32768.0
    }
    override fun render(l: DoubleArray, r: DoubleArray, n: Int) {
        val g = drift.step(n.toDouble() / sr) * level
        val stereo = loop.channels == 2
        for (i in 0 until n) {
            if (stereo) { l[i] += at(pos, 0) * g; r[i] += at(pos, 1) * g }
            else { l[i] += at(pos, 0) * g; r[i] += at(pos + offset, 0) * g }
            pos += step
            if (pos >= loop.frames) pos -= loop.frames
        }
    }
}

/**
 * Procedural layer until the recording [file] is in [bank], then a 3 s equal-power crossfade to the loop (the procedural
 * one stops rendering once the loop is fully in). No bank / missing file = procedural forever (the fallback).
 */
class HybridLayer(private val sr: Int, private val proc: Layer, private val file: String?, private val bank: AmbienceBank?,
                  private val rng: Rng, private val level: Double) : Layer {
    private var loop: LoopLayer? = null
    private var x = 0.0
    private val tl = DoubleArray(Soundscape.BLOCK); private val tr = DoubleArray(Soundscape.BLOCK)
    val recorded: Boolean get() = loop != null

    init { tryAttach(); if (loop != null) x = 1.0 }

    private fun tryAttach() {
        if (loop != null || bank == null || file == null) return
        bank.loop(file)?.let { loop = LoopLayer(sr, it, rng, level) }
    }

    override fun render(l: DoubleArray, r: DoubleArray, n: Int) {
        tryAttach()
        val lp = loop
        if (lp != null && x < 1.0) x = min(1.0, x + n.toDouble() / (sr * 3.0))
        if (lp == null || x < 1.0) {
            if (lp == null) { proc.render(l, r, n); return }
            java.util.Arrays.fill(tl, 0, n, 0.0); java.util.Arrays.fill(tr, 0, n, 0.0)
            proc.render(tl, tr, n)
            val gp = kotlin.math.cos(x * PI / 2)
            for (i in 0 until n) { l[i] += tl[i] * gp; r[i] += tr[i] * gp }
            java.util.Arrays.fill(tl, 0, n, 0.0); java.util.Arrays.fill(tr, 0, n, 0.0)
            lp.render(tl, tr, n)
            val gl = sin(x * PI / 2)
            for (i in 0 until n) { l[i] += tl[i] * gl; r[i] += tr[i] * gl }
            return
        }
        lp.render(l, r, n)
    }
}

/** One recorded bowl strike in flight (sample-based singing bowl), [rate] < 1 = lower pitch. */
internal class BowlSample(val pcm: LoopPcm, val rate: Double, val amp: Double, val pan: Double, sr: Int) {
    var pos = 0.0
    val step = pcm.rate.toDouble() / sr * rate
    val done get() = pos >= pcm.frames - 1
    fun add(l: DoubleArray, r: DoubleArray, n: Int) {
        val c = pcm.channels
        for (i in 0 until n) {
            if (pos >= pcm.frames - 1) return
            val i0 = pos.toInt(); val f = pos - i0
            val a0 = pcm.data[i0 * c] + (pcm.data[(i0 + 1) * c] - pcm.data[i0 * c]) * f
            val a1 = if (c == 2) pcm.data[i0 * c + 1] + (pcm.data[(i0 + 1) * c + 1] - pcm.data[i0 * c + 1]) * f else a0
            l[i] += a0 / 32768.0 * amp * (1.3 - pan)
            r[i] += a1 / 32768.0 * amp * (0.3 + pan)
            pos += step
        }
    }
}

/** Two cascaded one-pole low-passes per channel: takes the edge off the whole ambience bus ("no harsh highs"). */
class SoftTop(private val sr: Int, hz: Double) {
    private val a = 1 - exp(-2 * PI * hz / sr)
    private var l1 = 0.0; private var l2 = 0.0; private var r1 = 0.0; private var r2 = 0.0
    fun process(l: DoubleArray, r: DoubleArray, off: Int, n: Int) {
        for (i in off until off + n) {
            l1 += a * (l[i] - l1); l2 += a * (l1 - l2); l[i] = l2
            r1 += a * (r[i] - r1); r2 += a * (r1 - r2); r[i] = r2
        }
    }
}
