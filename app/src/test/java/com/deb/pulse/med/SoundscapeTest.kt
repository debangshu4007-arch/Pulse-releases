package com.deb.pulse.med

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.max

/** On-device synthesis: determinism, no clipping, no NaN, slow evolution without loops, mixer ducking / fades. */
class SoundscapeTest {
    private val sr = 48_000

    private fun render(seed: Long, gains: LayerGains, seconds: Double): Pair<DoubleArray, DoubleArray> {
        val s = Soundscape(sr, seed, gains)
        val n = (sr * seconds).toInt()
        val l = DoubleArray(n); val r = DoubleArray(n)
        // Odd chunk sizes on purpose (the engine must not depend on the caller's buffer size).
        var off = 0
        val tl = DoubleArray(1000); val tr = DoubleArray(1000)
        while (off < n) { val k = minOf(997, n - off); s.render(tl, tr, k); System.arraycopy(tl, 0, l, off, k); System.arraycopy(tr, 0, r, off, k); off += k }
        return l to r
    }

    private val all = LayerGains(1.0, 1.0, 1.0, 1.0, 1.0)

    @Test fun deterministicForASeedAndDifferentAcrossSeeds() {
        val a = render(42, all, 3.0); val b = render(42, all, 3.0); val c = render(43, all, 3.0)
        assertArrayEquals(a.first, b.first, 0.0); assertArrayEquals(a.second, b.second, 0.0)
        assertFalse(a.first.contentEquals(c.first))
    }

    @Test fun everyLayerIsAudibleFiniteAndBounded() {
        val layers = listOf(LayerGains(rain = 1.0), LayerGains(ocean = 1.0), LayerGains(wind = 1.0), LayerGains(drone = 1.0), LayerGains(bowls = 1.0))
        layers.forEachIndexed { i, g ->
            val (l, r) = render(7L + i, g, 12.0)
            assertTrue("layer $i finite", l.all { it.isFinite() } && r.all { it.isFinite() })
            val peak = max(l.maxOf { abs(it) }, r.maxOf { abs(it) })
            val rms = MedMixer.rms(l)
            assertTrue("layer $i audible rms=$rms", rms > 0.003)
            assertTrue("layer $i peak=$peak", peak < 1.0)
        }
    }

    @Test fun presetsStayUnderTheLimiterKnee() {
        SoundPreset.entries.filter { it != SoundPreset.SILENCE }.forEach { p ->
            val (l, r) = render(11, p.gains, 20.0)
            val peak = max(l.maxOf { abs(it) }, r.maxOf { abs(it) }) * 0.55          // default ambience gain
            assertTrue("${p.id} peak $peak", peak < 0.7)
        }
        val (l, _) = render(1, SoundPreset.SILENCE.gains, 1.0)
        assertTrue(l.all { it == 0.0 })
    }

    @Test fun evolvesSlowlyWithoutLooping() {
        val (l, _) = render(5, SoundPreset.NIGHT_RAIN.gains, 60.0)
        val sec = (0 until 60).map { s -> MedMixer.rms(l.copyOfRange(s * sr, (s + 1) * sr)) }
        val mean = sec.average()
        val spread = sec.maxOrNull()!! / sec.minOrNull()!!
        assertTrue("moves: $spread", spread > 1.05)
        assertTrue("but slowly (no jumps): $spread", spread < 6.0)
        // No two 1-second windows are identical sample for sample (no loops).
        val w0 = l.copyOfRange(0, sr)
        (1 until 60).forEach { s -> assertFalse(w0.contentEquals(l.copyOfRange(s * sr, (s + 1) * sr))) }
        assertTrue(mean > 0.005)
        // Wave envelope of the ocean is aperiodic: successive wave peaks are not evenly spaced.
        val (o, _) = render(9, LayerGains(ocean = 1.0), 60.0)
        val env = (0 until 120).map { k -> MedMixer.rms(o.copyOfRange(k * sr / 2, (k + 1) * sr / 2)) }
        val peaks = (1 until env.size - 1).filter { env[it] > env[it - 1] && env[it] >= env[it + 1] && env[it] > env.average() }
        val gaps = peaks.zipWithNext { a, b -> b - a }
        assertTrue("several waves", peaks.size >= 3)
        assertTrue("uneven spacing $gaps", gaps.toSet().size > 1)
    }

    @Test fun mixerNeverClipsDucksUnderVoiceAndFades() {
        val loud = ShortArray(24_000 * 3) { if (it % 2 == 0) 30_000 else -30_000 }   // worst-case voice clip
        val clip = Clip(java.io.File("x"), 3_000)
        val voice = VoiceTrack(listOf(VoiceItem(10_000, "k", clip))) { loud }
        val m = MedMixer(sr, Soundscape(sr, 3, all), voice, listOf(Chime(1_000, ChimeKind.START), Chime(12_000, ChimeKind.END)), totalMs = 20_000,
            voiceGain = 1.4, ambienceGain = 1.0, chimeGain = 1.0, tailMs = 2_000)
        val out = ShortArray(2 * 4096)
        val frames = ArrayList<Short>()
        var total = 0
        while (true) { val n = m.render(out, 4096); if (n == 0) break; total += n; for (i in 0 until n * 2) frames += out[i] }
        assertEquals(sr * 22, total)
        assertTrue("limiter in range", frames.all { it in -32767..32767 })
        // Fade-in: first 50 ms nearly silent (only the start bowl's attack).
        val first = (0 until sr / 20).maxOf { abs(frames[it * 2].toInt()) }
        assertTrue("fade in $first", first < 8000)
        assertTrue(m.peakIn > 1.0)                 // the test did push it into the limiter
        assertTrue(m.done)
    }

    @Test fun duckingLowersAmbienceUnderTheVoice() {
        fun ambLevel(withVoice: Boolean): Double {
            val silentVoice = ShortArray(24_000 * 4)                       // a "voice" of zeros: only the duck shows
            val v = if (withVoice) VoiceTrack(listOf(VoiceItem(8_000, "k", Clip(java.io.File("x"), 4_000)))) { silentVoice } else null
            val m = MedMixer(sr, Soundscape(sr, 21, LayerGains(wind = 1.0)), v, emptyList(), totalMs = 30_000)
            val buf = ShortArray(2 * sr)
            var sec = 0; var level = 0.0
            while (sec < 11) { m.render(buf, sr); if (sec == 10) level = buf.map { abs(it.toInt()).toDouble() }.average(); sec++ }
            return level
        }
        val ducked = ambLevel(true); val open = ambLevel(false)
        assertTrue("ducked $ducked vs $open", ducked < open * 0.75)
    }

    @Test fun limiterIsMonotonicAndBounded() {
        var prev = -10.0
        for (i in -400..400) { val x = i / 100.0; val y = Limiter.soft(x); assertTrue(abs(y) < 1.0); assertTrue(y >= prev); prev = y }
        assertEquals(0.5, Limiter.soft(0.5), 1e-12)
    }
}
