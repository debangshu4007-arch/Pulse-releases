package com.deb.pulse.ble

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HrmProtocolTest {
    private fun b(vararg x: Int) = ByteArray(x.size) { x[it].toByte() }

    @Test fun uint8NoExtras() {
        val r = HrmProtocol.parse(b(0x00, 72))!!
        assertEquals(72, r.bpm); assertNull(r.contact); assertNull(r.energyKj); assertTrue(r.rrMs.isEmpty())
    }

    @Test fun uint16Value() {
        assertEquals(300, HrmProtocol.parse(b(0x01, 0x2C, 0x01))!!.bpm)
    }

    @Test fun contactBits() {
        assertEquals(true, HrmProtocol.parse(b(0x06, 80))!!.contact)   // supported + detected
        assertEquals(false, HrmProtocol.parse(b(0x04, 80))!!.contact)  // supported, not detected
        assertNull(HrmProtocol.parse(b(0x02, 80))!!.contact)           // detected bit without supported bit → unknown
    }

    @Test fun rrIntervalsPolarH10Style() {
        // flags 0x10 (RR present), HR 64, RR 1024 (=1000 ms) and 922 (≈900.4 ms)
        val r = HrmProtocol.parse(b(0x10, 64, 0x00, 0x04, 0x9A, 0x03))!!
        assertEquals(64, r.bpm)
        assertEquals(2, r.rrMs.size)
        assertEquals(1000.0, r.rrMs[0], 1e-9)
        assertEquals(922 * 1000.0 / 1024, r.rrMs[1], 1e-9)
    }

    @Test fun energyThenRr() {
        // flags 0x19: uint16 HR, energy, RR. HR 150, energy 0x0102 = 258 kJ, RR 512 = 500 ms
        val r = HrmProtocol.parse(b(0x19, 150, 0x00, 0x02, 0x01, 0x00, 0x02))!!
        assertEquals(150, r.bpm); assertEquals(258, r.energyKj); assertEquals(listOf(500.0), r.rrMs)
    }

    @Test fun trailingOddByteIgnored() {
        val r = HrmProtocol.parse(b(0x10, 60, 0x00, 0x04, 0x01))!!
        assertEquals(1, r.rrMs.size)
    }

    @Test fun malformed() {
        assertNull(HrmProtocol.parse(null))
        assertNull(HrmProtocol.parse(ByteArray(0)))
        assertNull(HrmProtocol.parse(b(0x01, 0x40)))      // says uint16 but one byte
        assertNull(HrmProtocol.parse(b(0x08, 70, 0x01))) // energy flag, half an energy field
    }

    @Test fun rmssd() {
        val rr = listOf(800.0, 810.0, 790.0, 805.0, 795.0, 800.0, 812.0, 798.0, 803.0, 799.0, 801.0)
        val v = HrmProtocol.rmssd(rr)
        assertNotNull(v)
        // diffs: 10,-20,15,-10,5,12,-14,5,-4,2 → mean sq = 113.5... compute exactly
        val d = rr.zipWithNext { a, c -> c - a }
        assertEquals(Math.sqrt(d.sumOf { it * it } / d.size), v!!, 1e-9)
    }

    @Test fun rmssdRejectsArtefactsAndNeedsEnoughBeats() {
        assertNull(HrmProtocol.rmssd(listOf(800.0, 810.0, 790.0)))
        val rr = listOf(800.0, 810.0, 1600.0, 805.0, 795.0, 800.0, 812.0, 798.0, 803.0, 799.0, 801.0, 802.0, 100.0, 798.0)
        val v = HrmProtocol.rmssd(rr)!!
        assertTrue("artefacts excluded: $v", v < 20)
    }

    @Test fun strapCodecAndChunks() {
        val s = listOf(StrapSample(1000, 80, listOf(750.0)), StrapSample(2000, 82), StrapSample(500_000, 90))
        val back = StrapCodec.decode(StrapCodec.encode("w1", "Polar H10", s))
        assertEquals(s, back)
        assertEquals(2, StrapCodec.chunks(s).size)
        val (avg, max, _) = StrapCodec.summary(s)
        assertEquals(84.0, avg!!, 1e-9); assertEquals(90, max)
        assertTrue(StrapCodec.decode("nope").isEmpty())
    }

    @Test fun rrWindowDropsOld() {
        val w = RrWindow(10_000)
        w.add(1_000, List(12) { 800.0 + (it % 2) * 10 })
        assertNotNull(w.rmssd())
        w.add(100_000, listOf(800.0))
        assertNull(w.rmssd())
    }
}
