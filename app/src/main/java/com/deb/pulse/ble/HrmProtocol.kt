package com.deb.pulse.ble

import java.util.UUID
import kotlin.math.abs
import kotlin.math.sqrt

/** One Heart Rate Measurement notification (Bluetooth SIG characteristic 0x2A37). */
data class HrmReading(
    val bpm: Int,
    /** null = the strap doesn't report skin contact; false = supported but no contact (strap off / dry). */
    val contact: Boolean?,
    /** Energy expended since the last reset, kJ (rarely sent). */
    val energyKj: Int?,
    /** RR intervals in milliseconds (1/1024 s resolution on the wire). */
    val rrMs: List<Double>,
)

/**
 * Standard Bluetooth Heart Rate Profile (service 0x180D) as chest straps implement it: Polar H10 / H9 / Verity Sense,
 * Garmin HRM-Dual / HRM-Pro, Wahoo TICKR, Coospo, Magene… Pure, unit-tested.
 */
object HrmProtocol {
    private fun uuid16(x: Int): UUID = UUID.fromString("0000%04x-0000-1000-8000-00805f9b34fb".format(x))
    val HR_SERVICE: UUID = uuid16(0x180D)
    val HR_MEASUREMENT: UUID = uuid16(0x2A37)
    val BODY_SENSOR_LOCATION: UUID = uuid16(0x2A38)
    val BATTERY_SERVICE: UUID = uuid16(0x180F)
    val BATTERY_LEVEL: UUID = uuid16(0x2A19)
    /** Client Characteristic Configuration descriptor (write 0x0001 to enable notifications). */
    val CCCD: UUID = uuid16(0x2902)

    private const val FLAG_UINT16 = 0x01
    private const val FLAG_CONTACT_DETECTED = 0x02
    private const val FLAG_CONTACT_SUPPORTED = 0x04
    private const val FLAG_ENERGY = 0x08
    private const val FLAG_RR = 0x10

    /**
     * Parses a 0x2A37 value. Returns null for a malformed packet (too short for its own flags). Flags: bit 0 = 16-bit
     * HR, bits 1-2 = sensor contact (bit 2 supported, bit 1 detected), bit 3 = energy expended (uint16 kJ), bit 4 = RR
     * intervals follow (uint16 each, little-endian, units 1/1024 s).
     */
    fun parse(v: ByteArray?): HrmReading? {
        if (v == null || v.isEmpty()) return null
        val flags = v[0].toInt() and 0xFF
        var i = 1
        fun u8(): Int? = if (i < v.size) (v[i++].toInt() and 0xFF) else null
        fun u16(): Int? = if (i + 1 < v.size) ((v[i].toInt() and 0xFF) or ((v[i + 1].toInt() and 0xFF) shl 8)).also { i += 2 } else null
        val bpm = (if (flags and FLAG_UINT16 != 0) u16() else u8()) ?: return null
        val contact = if (flags and FLAG_CONTACT_SUPPORTED != 0) (flags and FLAG_CONTACT_DETECTED != 0) else null
        val energy = if (flags and FLAG_ENERGY != 0) (u16() ?: return null) else null
        val rr = mutableListOf<Double>()
        if (flags and FLAG_RR != 0) {
            while (i + 1 < v.size) rr += u16()!! * 1000.0 / 1024.0
        }
        return HrmReading(bpm, contact, energy, rr)
    }

    /** Plausible RR interval (30–200 bpm). */
    fun plausibleRr(ms: Double) = ms in 300.0..2000.0

    /**
     * RMSSD (ms) of successive RR intervals with simple artefact rejection: implausible intervals are dropped and a
     * successive difference over 20 % of the previous interval (ectopic beat / missed beat) is skipped. Needs at least
     * [minPairs] clean pairs, else null.
     */
    fun rmssd(rrMs: List<Double>, minPairs: Int = 10): Double? {
        val clean = rrMs.filter(::plausibleRr)
        var sum = 0.0; var n = 0
        for (k in 1 until clean.size) {
            val d = clean[k] - clean[k - 1]
            if (abs(d) > 0.2 * clean[k - 1]) continue
            sum += d * d; n++
        }
        return if (n >= minPairs) sqrt(sum / n) else null
    }
}

/** Rolling RR window (the last [windowMs] of beats) for live RMSSD on the workout screen. */
class RrWindow(private val windowMs: Long = 60_000) {
    private val beats = ArrayDeque<Pair<Long, Double>>()

    @Synchronized fun add(atMs: Long, rr: List<Double>) {
        // Each notification's RR values end at [atMs]; spread them backwards so the window cut is right.
        var t = atMs
        for (x in rr.asReversed()) { beats.addFirst(t to x); t -= x.toLong() }
        val sorted = beats.sortedBy { it.first }
        beats.clear(); beats.addAll(sorted)
        while (beats.isNotEmpty() && beats.first().first < atMs - windowMs) beats.removeFirst()
    }

    @Synchronized fun rmssd(): Double? = HrmProtocol.rmssd(beats.map { it.second })
    @Synchronized fun clear() = beats.clear()
}
