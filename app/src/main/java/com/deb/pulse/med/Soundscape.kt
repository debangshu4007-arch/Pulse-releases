package com.deb.pulse.med

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

/*
 * Generative soundscapes, synthesised on the phone (PLAN item 5): rain, ocean, wind, drone, singing bowls. No samples
 * and no loops: every drop, wave, gust, chord change and bowl strike is a fresh event drawn from a seeded RNG, and
 * the parameters drift slowly (random targets with long glides), so a 30-minute session never repeats. Pure Kotlin,
 * deterministic for a seed (JVM-tested), rendered in 64-frame control blocks. Output is float stereo; MedMixer adds
 * the voice, ducking, fades and a soft limiter, and MedPlayer streams it to an AudioTrack.
 */

/** xorshift64* : fast, seeded, long period. */
class Rng(seed: Long) {
    private var s: Long = (seed xor -0x61c8864680b583ebL).let { if (it == 0L) 0x2545F4914F6CDD1DL else it }
    fun nextLong(): Long { s = s xor (s ushr 12); s = s xor (s shl 25); s = s xor (s ushr 27); return s * 0x2545F4914F6CDD1DL }
    /** [0, 1) */
    fun next(): Double = (nextLong() ushr 11) * (1.0 / (1L shl 53))
    fun range(a: Double, b: Double) = a + (b - a) * next()
    fun bi(): Double = next() * 2 - 1
    fun int(n: Int): Int = (next() * n).toInt().coerceAtMost(n - 1)
    fun fork(salt: Long) = Rng(nextLong() xor salt)
}

/** Sine via a 4096-entry table with linear interpolation (phase in cycles). */
object SineTable {
    private const val N = 4096
    private val t = FloatArray(N + 1) { kotlin.math.sin(2 * PI * it / N).toFloat() }
    fun sin(phase: Double): Double {
        val p = (phase - floor(phase)) * N
        val i = p.toInt(); val f = p - i
        return t[i] + (t[i + 1] - t[i]) * f
    }
}

/** A slowly evolving parameter: holds, then glides (exponentially) to a fresh random target. Control rate. */
class Drift(private val rng: Rng, private val lo: Double, private val hi: Double,
            private val holdLo: Double, private val holdHi: Double, private val glideLo: Double, private val glideHi: Double, start: Double? = null) {
    var value = start ?: rng.range(lo, hi); private set
    private var target = value
    private var hold = rng.range(holdLo, holdHi)
    private var glide = rng.range(glideLo, glideHi)
    fun step(dt: Double): Double {
        hold -= dt
        if (hold <= 0) { target = rng.range(lo, hi); hold = rng.range(holdLo, holdHi); glide = rng.range(glideLo, glideHi) }
        value += (target - value) * (1 - exp(-dt / glide))
        return value
    }
}

class OnePole(private val sr: Int) {
    private var y = 0.0; private var a = 0.1
    fun cutoff(hz: Double) { a = 1 - exp(-2 * PI * hz.coerceIn(5.0, sr * 0.45) / sr) }
    fun lp(x: Double): Double { y += a * (x - y); return y }
    fun hp(x: Double): Double = x - lp(x)
}

/** Topology-preserving state-variable filter (stable under fast modulation). */
class Svf(private val sr: Int) {
    private var ic1 = 0.0; private var ic2 = 0.0
    private var g = 0.1; private var k = 1.0; private var a1 = 0.0; private var a2 = 0.0; private var a3 = 0.0
    fun set(hz: Double, q: Double) {
        g = tan(PI * hz.coerceIn(20.0, sr * 0.45) / sr); k = 1.0 / q.coerceAtLeast(0.3)
        a1 = 1 / (1 + g * (g + k)); a2 = g * a1; a3 = g * a2
    }
    /** Returns band-pass. */
    fun bp(x: Double): Double {
        val v3 = x - ic2; val v1 = a1 * ic1 + a2 * v3; val v2 = ic2 + a2 * ic1 + a3 * v3
        ic1 = 2 * v1 - ic1; ic2 = 2 * v2 - ic2
        return v1
    }
}

/** Paul Kellet's economy pink noise. */
class Pink(private val rng: Rng) {
    private var b0 = 0.0; private var b1 = 0.0; private var b2 = 0.0
    fun next(): Double {
        val w = rng.bi()
        b0 = 0.99765 * b0 + w * 0.0990460; b1 = 0.96300 * b1 + w * 0.2965164; b2 = 0.57000 * b2 + w * 1.0526913
        return (b0 + b1 + b2 + w * 0.1848) * 0.11
    }
}

/** Brown(ian) noise with a leak so it never wanders off. */
class Brown(private val rng: Rng) {
    private var y = 0.0
    fun next(): Double { y = (y + rng.bi() * 0.02) * 0.998; return y * 1.2 }
}

/** One layer adds into the l / r buffers at unit gain; Soundscape applies the user's mix. */
interface Layer { fun render(l: DoubleArray, r: DoubleArray, n: Int) }

class RainLayer(private val sr: Int, rng: Rng) : Layer {
    private val nL = Pink(rng.fork(1)); private val nR = Pink(rng.fork(2)); private val r = rng.fork(3)
    private val hpL = OnePole(sr).apply { cutoff(350.0) }; private val hpR = OnePole(sr).apply { cutoff(330.0) }
    private val lpL = OnePole(sr); private val lpR = OnePole(sr)
    private val bright = Drift(r, 2400.0, 6500.0, 6.0, 20.0, 4.0, 12.0)
    private val level = Drift(r, 0.45, 1.0, 8.0, 30.0, 6.0, 15.0)
    private val rate = Drift(r, 5.0, 28.0, 5.0, 25.0, 4.0, 12.0)
    private class Drop(val f: Double, var env: Double, val decay: Double, val pan: Double, var ph: Double = 0.0, var age: Int = 0)
    private val drops = ArrayList<Drop>()
    private var dropDebt = 0.0
    override fun render(l: DoubleArray, r2: DoubleArray, n: Int) {
        val dt = n.toDouble() / sr
        lpL.cutoff(bright.step(dt)); lpR.cutoff(bright.value * 0.93)
        val lev = level.step(dt)
        // Poisson-ish drop arrivals.
        dropDebt += rate.step(dt) * dt
        while (dropDebt > r.next() && drops.size < 32) {
            dropDebt -= 1.0
            drops += Drop(r.range(1300.0, 5200.0), 0.04 + 0.30 * r.next().pow(3.0), exp(-1.0 / (r.range(0.004, 0.016) * sr)), r.next())
        }
        if (dropDebt > 2) dropDebt = 2.0
        for (i in 0 until n) {
            var dl = 0.0; var dr = 0.0
            for (d in drops) {
                val s = d.env * (SineTable.sin(d.ph) + if (d.age < sr / 500) this.r.bi() * 0.6 else 0.0)
                d.ph += d.f / sr; d.age++; d.env *= d.decay
                dl += s * (1 - d.pan); dr += s * d.pan
            }
            l[i] += (lpL.lp(hpL.hp(nL.next())) * 0.55 * lev + dl * 0.5)
            r2[i] += (lpR.lp(hpR.hp(nR.next())) * 0.55 * lev + dr * 0.5)
        }
        drops.removeAll { it.env < 1e-4 }
    }
}

class OceanLayer(private val sr: Int, rng: Rng) : Layer {
    private val nL = Brown(rng.fork(11)); private val nR = Brown(rng.fork(12)); private val hiss = rng.fork(13); private val r = rng.fork(14)
    private val lpL = OnePole(sr); private val lpR = OnePole(sr); private val foamHp = OnePole(sr).apply { cutoff(2500.0) }
    private val pan = Drift(r, 0.3, 0.7, 6.0, 18.0, 5.0, 12.0)
    private inner class Wave(val period: Double, val rise: Double, val peak: Double, val tau: Double) {
        var t = 0.0
        fun env(): Double = if (t < rise) peak * kotlin.math.sin(PI / 2 * t / rise).let { it * it } else peak * exp(-(t - rise) / tau)
    }
    private fun newWave() = Wave(r.range(7.0, 14.0), r.range(2.2, 4.5), r.range(0.5, 1.0), r.range(2.0, 4.5))
    private var cur = newWave(); private var prev: Wave? = null
    private var env = 0.15
    override fun render(l: DoubleArray, r2: DoubleArray, n: Int) {
        val dt = n.toDouble() / sr
        cur.t += dt; prev?.let { it.t += dt }
        if (cur.t >= cur.period) { prev = cur; cur = newWave() }
        val e = max(0.12, max(cur.env(), prev?.env() ?: 0.0))
        val p = pan.step(dt)
        for (i in 0 until n) {
            env += (e - env) * (1.0 / (sr * 0.05))
            val fc = 160 + 1700 * env.pow(1.6)
            if (i == 0) { lpL.cutoff(fc); lpR.cutoff(fc * 0.9) }
            val amp = 0.18 + 0.8 * env
            val foam = foamHp.hp(hiss.bi()) * env.pow(3.0) * 0.12
            l[i] += (lpL.lp(nL.next()) * amp * (1.3 - p) + foam * (1 - p)) * 0.6
            r2[i] += (lpR.lp(nR.next()) * amp * (0.3 + p) + foam * p) * 0.6
        }
    }
}

class WindLayer(private val sr: Int, rng: Rng) : Layer {
    private val wl = rng.fork(21); private val wr = rng.fork(22); private val r = rng.fork(23)
    private val bL = Svf(sr); private val bR = Svf(sr); private val whistle = Svf(sr)
    private val center = Drift(r, 220.0, 950.0, 2.0, 9.0, 2.0, 6.0)
    private val q = Drift(r, 0.8, 3.0, 4.0, 12.0, 3.0, 8.0)
    private val gust = Drift(r, 0.12, 1.0, 2.0, 8.0, 1.5, 4.0)
    private val wf = Drift(r, 1500.0, 3000.0, 5.0, 15.0, 4.0, 10.0)
    override fun render(l: DoubleArray, r2: DoubleArray, n: Int) {
        val dt = n.toDouble() / sr
        val c = center.step(dt); val qq = q.step(dt); val g = gust.step(dt)
        bL.set(c, qq); bR.set(c * 1.06, qq); whistle.set(wf.step(dt), 8.0)
        for (i in 0 until n) {
            val a = wl.bi(); val b = wr.bi()
            val w = whistle.bp((a + b) * 0.5) * 0.10 * g * g
            l[i] += (bL.bp(a) * 0.9 * g + w) * 0.7
            r2[i] += (bR.bp(b) * 0.9 * g + w) * 0.7
        }
    }
}

/** Slow, detuned chord drone; chords change every 45-100 s with a 10 s crossfade between two banks. */
class DroneLayer(private val sr: Int, rng: Rng, rootHz: Double = 73.42) : Layer {
    private val r = rng.fork(31)
    private val root = rootHz * 2.0.pow(listOf(0, 2, -3, 5)[r.int(4)] / 12.0)
    private val chords = listOf(intArrayOf(0, 7, 12, 19), intArrayOf(-2, 5, 12, 17), intArrayOf(-5, 7, 12, 14), intArrayOf(0, 7, 14, 19), intArrayOf(-4, 3, 10, 15))
    private inner class Voice(val hz: Double, val pan: Double) {
        var p1 = r.next(); var p2 = r.next(); var p3 = r.next()
        val beat = Drift(r, 0.08, 0.6, 6.0, 20.0, 5.0, 12.0)
        val amp = Drift(r, 0.35, 1.0, 5.0, 15.0, 4.0, 10.0)
    }
    private inner class Bank(chord: IntArray) {
        val voices = chord.mapIndexed { i, s -> Voice(root * 2.0.pow(s / 12.0), (0.2 + 0.6 * i / 3.0)) }
        var gain = 0.0; var target = 1.0
    }
    private var a = Bank(chords[r.int(chords.size)]).apply { gain = 1.0 }
    private var b: Bank? = null
    private var untilChange = r.range(45.0, 100.0)
    private var chordIdx = 0
    private val lp = OnePole(sr).apply { cutoff(1400.0) }
    private val lp2 = OnePole(sr).apply { cutoff(1400.0) }
    override fun render(l: DoubleArray, r2: DoubleArray, n: Int) {
        val dt = n.toDouble() / sr
        untilChange -= dt
        if (untilChange <= 0 && b == null) {
            chordIdx = (chordIdx + 1 + r.int(chords.size - 1)) % chords.size
            b = Bank(chords[chordIdx]).apply { gain = 0.0; target = 1.0 }
            a.target = 0.0
            untilChange = r.range(45.0, 100.0)
        }
        val fade = dt / 10.0
        for (bank in listOfNotNull(a, b)) { bank.gain = if (bank.target > bank.gain) min(1.0, bank.gain + fade) else max(0.0, bank.gain - fade) }
        b?.let { if (it.gain >= 1.0 && a.gain <= 0.0) { a = it; b = null } }
        for (bank in listOfNotNull(a, b)) {
            if (bank.gain <= 0) continue
            for (v in bank.voices) {
                val beat = v.beat.step(dt); val amp = v.amp.step(dt) * bank.gain * 0.11
                val f1 = (v.hz - beat / 2) / sr; val f2 = (v.hz + beat / 2) / sr; val f3 = v.hz * 2 / sr
                for (i in 0 until n) {
                    val s = (SineTable.sin(v.p1) + SineTable.sin(v.p2) + 0.18 * SineTable.sin(v.p3)) * amp
                    v.p1 += f1; v.p2 += f2; v.p3 += f3
                    l[i] += s * (1 - v.pan); r2[i] += s * v.pan
                }
                v.p1 -= floor(v.p1); v.p2 -= floor(v.p2); v.p3 -= floor(v.p3)
            }
        }
        for (i in 0 until n) { l[i] = lp.lp(l[i]); r2[i] = lp2.lp(r2[i]) }
    }
}

/**
 * Singing bowls: inharmonic partials (1, 2.76, 5.40, 8.93), each a beating pair, long exponential decays. Strikes
 * at random 18-55 s intervals when [ambient], and on demand ([strike]) for the session's chimes.
 */
class BowlLayer(private val sr: Int, rng: Rng, private val ambient: Boolean, rootHz: Double = 220.0,
                private val samples: () -> List<LoopPcm> = { emptyList() }) : Layer {
    private val r = rng.fork(41)
    private val notes = listOf(0, 3, 5, 7, 10, 12).map { rootHz * 2.0.pow(it / 12.0) }
    private class Partial(val f1: Double, val f2: Double, var amp: Double, val decay: Double, var p1: Double, var p2: Double)
    private class Bowl(val partials: List<Partial>, val pan: Double, var attack: Int, var noise: Int)
    private val bowls = ArrayList<Bowl>()
    private var untilNext = if (ambient) r.range(2.0, 10.0) else Double.MAX_VALUE
    private val noiseBp = Svf(sr)
    private val ratios = doubleArrayOf(1.0, 2.76, 5.40, 8.93)
    private val amps = doubleArrayOf(1.0, 0.45, 0.22, 0.10)
    private val t60 = doubleArrayOf(22.0, 13.0, 7.0, 4.0)

    /** v1.0.1: recorded bowl strikes in flight (when [samples] has recordings). */
    private val hits = ArrayList<BowlSample>()

    fun strike(kind: ChimeKind) {
        val rec = samples()
        if (rec.isNotEmpty()) {
            // Recorded bowls: the deep one opens and closes, a lighter one marks sections, the softest one keeps company in long silences.
            val (idx, rate, a) = when (kind) {
                ChimeKind.START -> Triple(0, 1.0, 0.55)
                ChimeKind.SECTION -> Triple(1, 1.0, 0.32)
                ChimeKind.END -> Triple(0, 0.94, 0.6)
                ChimeKind.SOFT -> Triple(2, 0.97, 0.16)
            }
            addHit(rec[idx.coerceAtMost(rec.lastIndex)], rate, a, 0.5)
            return
        }
        val (f, a, len) = when (kind) {
            ChimeKind.START -> Triple(notes[2], 0.55, 1.0)
            ChimeKind.SECTION -> Triple(notes[4], 0.30, 0.7)
            ChimeKind.END -> Triple(notes[0], 0.65, 1.2)
            ChimeKind.SOFT -> Triple(notes[3], 0.14, 0.6)
        }
        add(f, a, len)
    }

    private fun addHit(p: LoopPcm, rate: Double, amp: Double, pan: Double) {
        if (hits.size >= 6) hits.removeAt(0)
        hits += BowlSample(p, rate, amp, pan, sr)
    }

    private fun add(f0: Double, amp: Double, len: Double) {
        if (bowls.size >= 6) bowls.removeAt(0)
        val parts = ratios.indices.map { i ->
            val f = f0 * ratios[i] * r.range(0.995, 1.005); val beat = r.range(0.3, 2.5) * (1 + i * 0.5)
            Partial(f / sr, (f + beat) / sr, amp * amps[i] * 0.5, exp(ln(0.001) / (t60[i] * len * sr)), r.next(), r.next())
        }
        noiseBp.set(f0 * 3, 4.0)
        bowls += Bowl(parts, r.range(0.3, 0.7), (0.004 * sr).toInt(), (0.015 * sr).toInt())
    }

    override fun render(l: DoubleArray, r2: DoubleArray, n: Int) {
        if (ambient) {
            untilNext -= n.toDouble() / sr
            if (untilNext <= 0) {
                val rec = samples()
                if (rec.isNotEmpty()) addHit(rec[r.int(rec.size)], r.range(0.9, 1.06), r.range(0.22, 0.4), r.range(0.3, 0.7))
                else add(notes[r.int(notes.size)], r.range(0.18, 0.4), r.range(0.8, 1.2))
                untilNext = r.range(18.0, 55.0)
            }
        }
        if (hits.isNotEmpty()) { hits.forEach { it.add(l, r2, n) }; hits.removeAll { it.done } }
        if (bowls.isEmpty()) return
        for (b in bowls) {
            for (i in 0 until n) {
                var s = 0.0
                val atk = if (b.attack > 0) { b.attack--; 1.0 - b.attack / (0.004 * sr) } else 1.0
                for (p in b.partials) {
                    s += (SineTable.sin(p.p1) + SineTable.sin(p.p2)) * p.amp
                    p.p1 += p.f1; p.p2 += p.f2; p.amp *= p.decay
                }
                if (b.noise > 0) { b.noise--; s += noiseBp.bp(r.bi()) * 0.25 * b.partials[0].amp }
                s *= atk
                l[i] += s * (1 - b.pan); r2[i] += s * b.pan
            }
            for (p in b.partials) { p.p1 -= floor(p.p1); p.p2 -= floor(p.p2) }
        }
        bowls.removeAll { b -> b.partials.all { it.amp < 1e-5 } }
    }
}

/**
 * The ambience: all five layers, mixed by [gains] (smoothed over ~1.5 s so mixer moves never click). Deterministic
 * for [seed]. Renders float stereo into [l]/[r] (overwrites).
 */
class Soundscape(val sr: Int, seed: Long, gains: LayerGains, private val bank: AmbienceBank? = null) {
    private val rng = Rng(seed)
    private val procedural: List<Layer> = listOf(RainLayer(sr, rng.fork(100)), OceanLayer(sr, rng.fork(200)), WindLayer(sr, rng.fork(300)),
        DroneLayer(sr, rng.fork(400)), BowlLayer(sr, rng.fork(500), ambient = true, samples = { bank?.bowls ?: emptyList() }))
    /** v1.0.1: rain / ocean / wind / drone play the recorded loop once it is in [bank] (procedural until then, and as the fallback). */
    private val layers: List<Layer> = procedural.mapIndexed { i, p ->
        val file = AmbienceAssets.LOOPS[i]
        if (file != null && bank != null) HybridLayer(sr, p, file, bank, rng.fork(600L + i), AmbienceAssets.LEVEL[i]) else p
    }
    private val top = SoftTop(sr, 5_200.0)
    /** Which layers are playing a recording right now (Data check report). */
    fun recordedLayers(): List<String> = layers.mapIndexedNotNull { i, l -> if ((l as? HybridLayer)?.recorded == true) AmbienceAssets.LAYER_NAMES[i] else null }
    private val target = DoubleArray(5); private val cur = DoubleArray(5)
    private val tl = DoubleArray(BLOCK); private val tr = DoubleArray(BLOCK)
    var gains: LayerGains = gains.clamp()
        set(v) { field = v.clamp(); load(field) }
    init { load(this.gains); for (i in 0 until 5) cur[i] = target[i] }
    private fun load(g: LayerGains) { target[0] = g.rain; target[1] = g.ocean; target[2] = g.wind; target[3] = g.drone; target[4] = g.bowls }

    fun render(l: DoubleArray, r: DoubleArray, frames: Int) {
        var off = 0
        while (off < frames) {
            val n = min(BLOCK, frames - off)
            for (i in 0 until n) { l[off + i] = 0.0; r[off + i] = 0.0 }
            val k = 1 - exp(-n.toDouble() / (sr * 1.5))
            for (li in layers.indices) {
                cur[li] += (target[li] - cur[li]) * k
                if (cur[li] < 1e-4 && target[li] < 1e-4) continue
                java.util.Arrays.fill(tl, 0, n, 0.0); java.util.Arrays.fill(tr, 0, n, 0.0)
                layers[li].render(tl, tr, n)
                val g = cur[li]
                for (i in 0 until n) { l[off + i] += tl[i] * g; r[off + i] += tr[i] * g }
            }
            top.process(l, r, off, n)
            off += n
        }
    }

    companion object { const val BLOCK = 64 }
}

/** Soft limiter: linear to 0.7, then a tanh knee that never reaches 1.0. */
object Limiter {
    fun soft(x: Double): Double { val a = abs(x); return if (a <= 0.7) x else sign(x) * (0.7 + 0.29 * tanh((a - 0.7) / 0.29)) }
}

/**
 * Voice clips on the mixer clock. Clips (24 kHz mono) are loaded a few seconds before they start and dropped once
 * played, so a 30-minute session never holds all its audio in memory. [loader] reads a clip (TtsCache.read).
 */
class VoiceTrack(items: List<VoiceItem>, private val loader: (Clip) -> ShortArray?) : VoiceSource {
    private val items = items.sortedBy { it.startMs }
    private val loaded = HashMap<Int, ShortArray?>()
    /** First item that may still be playing (frames only move forward between seeks). */
    private var cursor = 0
    override fun activeAt(ms: Long): Boolean = items.any { ms >= it.startMs && ms < it.startMs + it.clip.ms }
    override fun reset() { cursor = 0; loaded.clear() }

    /** Sample in -1..1 at [frame] of an output stream at [sr]. */
    override fun sample(frame: Long, sr: Int): Double {
        val ms = frame * 1000 / sr
        var acc = 0.0
        while (cursor < items.size && ms >= items[cursor].startMs + items[cursor].clip.ms + 50) { loaded.remove(cursor); cursor++ }
        for (i in cursor until items.size) {
            val it = items[i]
            if (it.startMs > ms) break
            if (ms >= it.startMs + it.clip.ms + 50) { loaded.remove(i); continue }
            val pcm = loaded.getOrPut(i) { loader(it.clip) } ?: continue
            val pos = (frame - it.startMs * sr / 1000).toDouble() * TtsProvider.SAMPLE_RATE / sr
            val i0 = pos.toInt()
            if (i0 < 0 || i0 >= pcm.size) continue
            val i1 = min(i0 + 1, pcm.size - 1); val f = pos - i0
            acc += (pcm[i0] * (1 - f) + pcm[i1] * f) / 32768.0
        }
        return acc
    }
}

/**
 * Final mix: ambience × ambienceGain × duck + voice × voiceGain + chime bowls × chimeGain, master fade in / out, soft
 * limiter, 16-bit interleaved stereo out. The ambience ducks (~-6 dB) under the voice with a 250 ms look-ahead.
 * [totalMs] = session end; a short tail lets the closing bowl ring out.
 */
class MedMixer(
    val sr: Int, private val soundscape: Soundscape?, private val voice: VoiceSource?, chimes: List<Chime>, val totalMs: Long,
    seed: Long = 7L, var voiceGain: Double = 1.0, var ambienceGain: Double = 0.55, var chimeGain: Double = 0.8,
    // v1.0.1: deeper duck (voice clearly above the bed) and slower fades in / out.
    private val duckLevel: Double = 0.4, private val fadeInMs: Long = 10_000, private val fadeOutMs: Long = 14_000, private val tailMs: Long = 6_000,
    bowlSamples: () -> List<LoopPcm> = { emptyList() },
) {
    private val chimes = chimes.sortedBy { it.atMs }
    private val bowls = BowlLayer(sr, Rng(seed xor 0x5EED), ambient = false, samples = bowlSamples)
    var frame = 0L; private set
    private var nextChime = 0
    private var duck = 1.0
    private val l = DoubleArray(Soundscape.BLOCK); private val r = DoubleArray(Soundscape.BLOCK)
    private val bl = DoubleArray(Soundscape.BLOCK); private val br = DoubleArray(Soundscape.BLOCK)
    val endFrame: Long get() = (totalMs + tailMs) * sr / 1000
    val positionMs: Long get() = frame * 1000 / sr
    val done: Boolean get() = frame >= endFrame
    /** Highest absolute pre-limiter level seen (QA / tests). */
    var peakIn = 0.0; private set

    fun seek(ms: Long) { voice?.reset(); frame = (ms.coerceIn(0, totalMs) * sr / 1000); nextChime = chimes.indexOfFirst { it.atMs >= ms }.let { if (it < 0) chimes.size else it } }

    /** Renders up to [frames] stereo frames into [out] (interleaved, size >= 2 × frames). Returns frames written (0 = finished). */
    fun render(out: ShortArray, frames: Int): Int {
        var written = 0
        while (written < frames && !done) {
            val n = min(Soundscape.BLOCK.toLong(), min((frames - written).toLong(), endFrame - frame)).toInt()
            if (soundscape != null) soundscape.render(l, r, n) else { java.util.Arrays.fill(l, 0.0); java.util.Arrays.fill(r, 0.0) }
            val ms = frame * 1000 / sr
            while (nextChime < chimes.size && chimes[nextChime].atMs <= ms) { bowls.strike(chimes[nextChime].kind); nextChime++ }
            java.util.Arrays.fill(bl, 0, n, 0.0); java.util.Arrays.fill(br, 0, n, 0.0)
            bowls.render(bl, br, n)
            val duckTarget = if (voice?.activeAt(ms + 250) == true) duckLevel else 1.0
            val tc = if (duckTarget < duck) 0.25 else 0.9
            duck += (duckTarget - duck) * (1 - exp(-n.toDouble() / (sr * tc)))
            for (i in 0 until n) {
                val f = frame + i
                val t = f * 1000.0 / sr
                val fade = min(1.0, t / fadeInMs) * min(1.0, max(0.0, (totalMs - t) / fadeOutMs))
                val amb = ambienceGain * duck * fade
                val v = (voice?.sample(f, sr) ?: 0.0) * voiceGain
                var xl = l[i] * amb + v + bl[i] * chimeGain
                var xr = r[i] * amb + v + br[i] * chimeGain
                peakIn = max(peakIn, max(abs(xl), abs(xr)))
                xl = Limiter.soft(xl); xr = Limiter.soft(xr)
                out[(written + i) * 2] = (xl * 32767).toInt().toShort()
                out[(written + i) * 2 + 1] = (xr * 32767).toInt().toShort()
            }
            frame += n; written += n
        }
        return written
    }

    companion object {
        /** RMS of a float block, for tests and the level meter. */
        fun rms(x: DoubleArray, n: Int = x.size): Double { var s = 0.0; for (i in 0 until n) s += x[i] * x[i]; return sqrt(s / max(1, n)) }
    }
}
