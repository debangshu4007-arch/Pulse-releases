package com.deb.pulse.log

import com.deb.pulse.log.LogFixtures.IST
import com.deb.pulse.log.LogFixtures.T0
import com.deb.pulse.log.LogFixtures.rec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class BmiTest {
    private val day = 86_400_000L

    @Test fun formula() {
        assertEquals(22.85, Bmi.compute(72.4, 178.0)!!, 0.01)
        assertEquals(25.0, Bmi.compute(81.0, 180.0)!!, 1e-9)
        assertNull(Bmi.compute(null, 178.0)); assertNull(Bmi.compute(72.0, null))
        assertNull(Bmi.compute(Double.NaN, 178.0)); assertNull(Bmi.compute(72.0, 0.0))
        assertNull(Bmi.compute(5.0, 178.0)); assertNull(Bmi.compute(72.0, 400.0))
    }

    @Test fun bandsWhoAndAsia() {
        assertEquals(BmiBand.UNDER, Bmi.band(18.4))
        assertEquals(BmiBand.HEALTHY, Bmi.band(18.5))
        assertEquals(BmiBand.HEALTHY, Bmi.band(24.99))
        assertEquals(BmiBand.OVER, Bmi.band(25.0))
        assertEquals(BmiBand.HIGH, Bmi.band(30.0))
        assertEquals(BmiBand.OVER, Bmi.band(23.5, BmiCutoffs.ASIA_PACIFIC))
        assertEquals(BmiBand.HIGH, Bmi.band(27.5, BmiCutoffs.ASIA_PACIFIC))
    }

    @Test fun fromLatestValidRecords() {
        val recs = listOf(
            rec(Weight(75.0), T0 - 10 * day, id = "w-old"),
            rec(Weight(72.4), T0 - 1 * day, id = "w-new"),
            rec(Weight(72.4), T0, id = "w-del").softDelete(T0),           // deleted: ignored
            rec(Height(178.0), T0 - 400 * day, id = "h"),                  // old height still used
            rec(Water(500.0), T0, id = "water"),
        )
        val b = Bmi.fromRecords(recs)!!
        assertEquals("w-new", b.weightRecordId); assertEquals("h", b.heightRecordId)
        assertEquals(22.9, b.rounded, 1e-9)
        assertEquals(BmiBand.HEALTHY, b.band)
        assertEquals(T0 - day, b.asOfTs)
        assertEquals(LocalDate.of(2026, 10, 27), b.asOfDate(IST))
        assertEquals("72.4 kg ÷ (1.78 m)² = 22.9", b.formula)
        assertEquals("BMI = weight (kg) ÷ height (m)²", BmiResult.FORMULA)
    }

    @Test fun missingInputsGiveNull() {
        assertNull(Bmi.fromRecords(listOf(rec(Weight(70.0)))))
        assertNull(Bmi.fromRecords(listOf(rec(Height(170.0)))))
        assertNull(Bmi.fromRecords(emptyList()))
    }

    @Test fun ownBeatsImportOnSameTimestampAndAtOrBefore() {
        val recs = listOf(
            rec(Weight(70.0), T0, SourceType.IMPORTED_HC, id = "imp"),
            rec(Weight(71.0), T0, id = "own"),
            rec(Weight(90.0), T0 + day, id = "later"),
            rec(Height(175.0), T0 - day, id = "h"),
        )
        assertEquals("later", Bmi.fromRecords(recs)!!.weightRecordId)
        val past = Bmi.fromRecords(recs, atOrBefore = T0)
        assertNotNull(past); assertEquals("own", past!!.weightRecordId)
        assertNull(Bmi.fromRecords(recs, atOrBefore = T0 - 2 * day))
    }

    @Test fun neverStoredAsAMetric() {
        assertNull(Catalogue.BMI.key)
        assert(Catalogue.BMI.isDerived && !Catalogue.BMI.hcWritable && Catalogue.BMI.allowedSources.isEmpty())
    }
}
