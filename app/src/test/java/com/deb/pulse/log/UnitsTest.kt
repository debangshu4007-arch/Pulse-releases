package com.deb.pulse.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UnitsTest {
    private val eps = 1e-9

    @Test fun massExact() {
        assertEquals(0.45359237, Units.lbToKg(1.0), eps)
        assertEquals(220.46226218, Units.kgToLb(100.0), 1e-6)
        listOf(0.1, 50.0, 72.4, 180.0, 350.0).forEach { assertEquals(it, Units.lbToKg(Units.kgToLb(it)), eps) }
        assertEquals(72.4, Units.massToKg(Units.mass(72.4, MassUnit.LB), MassUnit.LB), eps)
        assertEquals(72.4, Units.mass(72.4, MassUnit.KG), 0.0)
    }

    @Test fun lengthAndFeetInches() {
        assertEquals(182.88, Units.ftInToCm(6, 0.0), eps)
        assertEquals(177.8, Units.ftInToCm(5, 10.0), eps)
        assertEquals(FtIn(5, 10.0), Units.cmToFtIn(177.8))
        assertEquals(FtIn(5, 10.0), Units.cmToFtIn(178.0))       // 70.08 in → 70
        assertEquals(FtIn(6, 0.0), Units.cmToFtIn(182.5))        // 71.85 in → 72, carry, never 5'12"
        assertEquals(FtIn(5, 11.5), Units.cmToFtIn(181.6, 0.5))  // 71.496 in → 71.5
        assertEquals(FtIn(0, 0.0), Units.cmToFtIn(0.0))
        // whole-inch round trip stays within half an inch
        (120..220).forEach { cm -> val f = Units.cmToFtIn(cm.toDouble()); assert(kotlin.math.abs(Units.ftInToCm(f.feet, f.inches) - cm) <= 1.27 + eps); assert(f.inches < 12) }
    }

    @Test fun volume() {
        assertEquals(29.5735295625, Units.ozToMl(1.0), eps)
        assertEquals(16.907, Units.mlToOz(500.0), 1e-3)
        assertEquals(500.0, Units.volumeToMl(Units.volume(500.0, VolumeUnit.FL_OZ), VolumeUnit.FL_OZ), eps)
    }

    @Test fun toCanonical() {
        assertEquals(Units.KG, Units.toCanonical(160.0, "lbs")!!.second)
        assertEquals(72.574779, Units.toCanonical(160.0, "lb")!!.first, 1e-6)
        assertEquals(0.5 to Units.KG, Units.toCanonical(500.0, "g"))
        assertEquals(63.5029318, Units.toCanonical(10.0, "st")!!.first, 1e-6)
        assertEquals(178.0 to Units.CM, Units.toCanonical(1.78, " M "))
        assertEquals(17.8 to Units.CM, Units.toCanonical(178.0, "mm"))
        assertEquals(30.48, Units.toCanonical(1.0, "ft")!!.first, eps)
        assertEquals(1500.0 to Units.ML, Units.toCanonical(1.5, "L"))
        assertEquals(29.5735295625, Units.toCanonical(1.0, "fl. oz")!!.first, eps)
        Units.toCanonical(418.4, "kJ")!!.let { assertEquals(100.0, it.first, 1e-9); assertEquals(Units.KCAL, it.second) }
        assertEquals(120.0, Units.toCanonical(16.0, "kPa")!!.first, 0.01)
        assertEquals(90.0 to Units.MIN, Units.toCanonical(1.5, "h"))
        assertEquals(1.0 to Units.MIN, Units.toCanonical(60.0, "s"))
        assertNull(Units.toCanonical(1.0, "cup"))
        assertNull(Units.toCanonical(1.0, "furlong"))
    }

    @Test fun systems() {
        assertEquals(MassUnit.LB, Units.massUnit(UnitSystem.IMPERIAL))
        assertEquals(LengthUnit.CM, Units.lengthUnit(UnitSystem.METRIC))
        assertEquals(VolumeUnit.FL_OZ, Units.volumeUnit(UnitSystem.IMPERIAL))
    }

    @Test fun formatting() {
        assertEquals("72.4 kg", Units.formatMass(72.4, MassUnit.KG))
        assertEquals("80 kg", Units.formatMass(80.0, MassUnit.KG))
        assertEquals("159.6 lb", Units.formatMass(72.4, MassUnit.LB))
        assertEquals("178 cm", Units.formatLength(178.0, LengthUnit.CM))
        assertEquals("5′ 10″", Units.formatLength(178.0, LengthUnit.FT_IN))
        assertEquals("6′ 0″", Units.formatLength(182.5, LengthUnit.FT_IN))
        assertEquals("250 ml", Units.formatVolume(250.0, VolumeUnit.ML))
        assertEquals("1.5 L", Units.formatVolume(1500.0, VolumeUnit.ML))
        assertEquals("2 L", Units.formatVolume(2000.0, VolumeUnit.ML))
        assertEquals("8.5 fl oz", Units.formatVolume(250.0, VolumeUnit.FL_OZ))
    }
}
