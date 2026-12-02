package com.deb.pulse.ui.body

import com.deb.pulse.train.BodyLoad
import com.deb.pulse.train.LoadStatus
import com.deb.pulse.train.Region
import com.deb.pulse.ui.screens.heatColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** v0.8.3: BodyScan → BodyHeat for the WebView renderer (pure JVM). */
class BodyHeatMapTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun emptyScan() = BodyLoad.scan(emptyList(), { null }, { com.deb.pulse.train.ExerciseType.WEIGHT_REPS }, { it }, 70.0, LocalDate.of(2026, 10, 28), zone)

    @Test fun argbLongIsUnsignedOpaque() {
        val c = heatColor(1f).argbLong()
        assertTrue(c > 0)
        assertEquals(0xFFL, c ushr 24)
        assertEquals(0xFF3B4BFFL, heatColor(0f).argbLong())
    }

    @Test fun noDataMusclesAreZeroAndGrey() {
        val scan = emptyScan()
        val m = bodyHeatMap(scan)
        scan.loads.values.filter { it.status == LoadStatus.NONE }.forEach { l ->
            assertEquals("${l.region}", BodyHeat(0f, NO_DATA_ARGB, noData = true), m[l.region])
        }
    }

    @Test fun loadedMusclesUseStatusRampColour() {
        val base = emptyScan()
        val q = base.loads.getValue(Region.QUADS).copy(status = LoadStatus.HIGH, heat = 0.8f)
        val s = base.copy(loads = base.loads + (Region.QUADS to q))
        val h = bodyHeatMap(s).getValue(Region.QUADS)
        assertEquals(0.8f, h.level, 1e-6f)
        assertEquals(heatColor(0.8f).argbLong(), h.color)
    }

    @Test fun levelsAreClamped() {
        val base = emptyScan()
        val q = base.loads.getValue(Region.CORE).copy(status = LoadStatus.OVERREACHED, heat = 1.7f)
        val h = bodyHeatMap(base.copy(loads = base.loads + (Region.CORE to q))).getValue(Region.CORE)
        assertEquals(1f, h.level, 0f)
        assertEquals(heatColor(1f).argbLong(), h.color)
    }

    @Test fun organsMappedAndMissingRegionsOmitted() {
        val base = emptyScan().let { it.copy(organs = it.organs + (Region.HEART to com.deb.pulse.train.OrganState(Region.HEART, "62", "RELAXED", 0.3f, "x"))) }
        val m = bodyHeatMap(base.copy(loads = base.loads - Region.CALVES))
        assertFalse(m.containsKey(Region.CALVES))
        assertTrue(m.containsKey(Region.HEART))
        base.organs.values.forEach { o -> assertEquals(BodyHeat(o.heat.coerceIn(0f, 1f), heatColor(o.heat.coerceIn(0f, 1f)).argbLong()), m[o.region]) }
    }

    @Test fun modeNeverReadsLegacyFlags() {
        // inspection / robolectric → baked; otherwise WEB (no prefs argument at all any more)
        assertEquals(Body3DMode.BAKED, BodyAssets.mode(inspection = true))
        assertEquals(Body3DMode.BAKED, BodyAssets.mode(inspection = false, forceBaked = true))
    }
}
