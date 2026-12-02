package com.deb.pulse.log

import com.deb.pulse.log.BmiInputs.Reading
import com.deb.pulse.log.BmiInputs.Source
import com.deb.pulse.log.LogFixtures.T0
import com.deb.pulse.log.LogFixtures.rec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BmiInputsTest {
    private val day = 86_400_000L

    @Test fun profileOnlyGivesBmi() {
        val r = BmiInputs.resolve(emptyList(), profileKg = 72.0, profileHeightCm = 178.0, profileHeightTs = T0)
        assertEquals(Source.PROFILE, r.weight!!.source); assertEquals(Source.PROFILE, r.height!!.source)
        assertEquals(22.7, r.bmi()!!.rounded, 1e-9)
    }

    @Test fun healthConnectWeightBeatsProfileBodyweight() {
        val r = BmiInputs.resolve(emptyList(), hcWeight = Reading(80.0, T0, Source.HEALTH_CONNECT, "EufyLife"), profileKg = 72.0, profileHeightCm = 180.0)
        assertEquals(80.0, r.weight!!.value, 0.0)
        assertEquals("Health Connect · EufyLife", BmiInputs.sourceText(r.weight!!))
        assertEquals(24.7, r.bmi()!!.rounded, 1e-9)
    }

    @Test fun newestWeightWinsBetweenLogAndHealthConnect() {
        val logs = listOf(rec(Weight(75.0), T0 - day, id = "w"))
        assertEquals(Source.LOG, BmiInputs.resolve(logs, hcWeight = Reading(77.0, T0 - 2 * day, Source.HEALTH_CONNECT)).weight!!.source)
        assertEquals(77.0, BmiInputs.resolve(logs, hcWeight = Reading(77.0, T0, Source.HEALTH_CONNECT)).weight!!.value, 0.0)
        // tie: the Pulse log wins
        assertEquals(Source.LOG, BmiInputs.resolve(logs, hcWeight = Reading(77.0, T0 - day, Source.HEALTH_CONNECT)).weight!!.source)
    }

    @Test fun manualHeightNewerThanScaleWins_olderLoses() {
        val hc = Reading(176.0, T0 - 10 * day, Source.HEALTH_CONNECT, "EufyLife")
        assertEquals(178.0, BmiInputs.resolve(emptyList(), hcHeight = hc, profileHeightCm = 178.0, profileHeightTs = T0).height!!.value, 0.0)
        assertEquals(176.0, BmiInputs.resolve(emptyList(), hcHeight = hc, profileHeightCm = 178.0, profileHeightTs = T0 - 20 * day).height!!.value, 0.0)
    }

    @Test fun outOfRangeAndDeletedIgnored_missingInputNoBmi() {
        val logs = listOf(rec(Weight(72.0), T0, id = "w").softDelete(T0), rec(Height(178.0), T0, id = "h"))
        val r = BmiInputs.resolve(logs, hcWeight = Reading(5.0, T0, Source.HEALTH_CONNECT), profileHeightCm = 400.0)
        assertNull(r.weight); assertEquals(Source.LOG, r.height!!.source); assertNull(r.bmi())
        assertNull(BmiInputs.resolve(emptyList(), profileKg = 70.0).bmi())
    }

    @Test fun categoryLabelsWhoAndAsia() {
        assertEquals("Normal 18.5–24.9", BmiInputs.category(BmiBand.HEALTHY, BmiCutoffs.WHO))
        assertEquals("Overweight 25–29.9", BmiInputs.category(BmiBand.OVER, BmiCutoffs.WHO))
        assertEquals("Obese ≥30", BmiInputs.category(BmiBand.HIGH, BmiCutoffs.WHO))
        assertEquals("Underweight <18.5", BmiInputs.category(BmiBand.UNDER, BmiCutoffs.WHO))
        assertEquals("Normal 18.5–22.9", BmiInputs.category(BmiBand.HEALTHY, BmiCutoffs.ASIA_PACIFIC))
        assertEquals("Overweight 23–27.4", BmiInputs.category(BmiBand.OVER, BmiCutoffs.ASIA_PACIFIC))
        assertEquals("Obese ≥27.5", BmiInputs.category(BmiBand.HIGH, BmiCutoffs.ASIA_PACIFIC))
    }

    @Test fun bandFollowsCutoffs() {
        val r = BmiInputs.resolve(emptyList(), profileKg = 74.0, profileHeightCm = 175.0) // 24.2
        assertEquals(BmiBand.HEALTHY, r.bmi(BmiCutoffs.WHO)!!.band)
        assertEquals(BmiBand.OVER, r.bmi(BmiCutoffs.ASIA_PACIFIC)!!.band)
        assertEquals("72.0 kg ÷ (1.78 m)² = 22.7", BmiInputs.resolve(emptyList(), profileKg = 72.0, profileHeightCm = 178.0).bmi()!!.formula)
    }
}
