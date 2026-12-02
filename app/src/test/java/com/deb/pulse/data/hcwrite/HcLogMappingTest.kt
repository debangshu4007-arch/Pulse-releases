package com.deb.pulse.data.hcwrite

import com.deb.pulse.log.BodyFat
import com.deb.pulse.log.BodyPosition
import com.deb.pulse.log.Bp
import com.deb.pulse.log.BpLocation
import com.deb.pulse.log.CheckIn
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.Height
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.Meal
import com.deb.pulse.log.MealItem
import com.deb.pulse.log.MealType
import com.deb.pulse.log.MeditationMode
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.Mindfulness
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.Supplement
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class HcLogMappingTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val ts = 1_793_000_000_000L
    private fun rec(p: com.deb.pulse.log.LogPayload, id: String = "abc", now: Long = ts + 5): LogRecord =
        LogRecords.create(p, ts, now, zone, id = id)

    @Test fun waterIsOneMinuteHydrationWithClientIdAndVersion() {
        val m = HcLogMapping.map(rec(Water(250.0)))
        val s = m.specs.single() as HydrationSpec
        assertEquals("pulse-log-abc", s.clientRecordId)
        assertEquals(ts + 5, s.version)
        assertEquals(0.25, s.liters, 1e-9)
        assertEquals(ts, s.start); assertEquals(ts + 60_000, s.end)
        assertEquals(19800, s.startOffsetSec)
        assertTrue(m.cleanup.isEmpty())
    }

    @Test fun editBumpsVersionSameClientId() {
        val r = rec(Water(250.0))
        val e = r.edit(Water(300.0), now = ts + 100)
        val a = HcLogMapping.map(r).primary!!; val b = HcLogMapping.map(e).primary!!
        assertEquals(a.clientRecordId, b.clientRecordId)
        assertTrue(b.version > a.version)
    }

    @Test fun mealMapsTotalsNameAndUnits() {
        val meal = Meal(
            MealType.LUNCH,
            listOf(MealItem("Dal", kcal = 300.0, proteinG = 15.0, carbsG = 40.0, fatG = 8.0, sodiumMg = 600.0),
                MealItem("Rice", kcal = 200.0, carbsG = 45.0, fiberG = 1.0)),
            caffeineMg = 80.0,
        )
        val s = HcLogMapping.map(rec(meal)).specs.single() as NutritionSpec
        assertEquals(MealType.LUNCH, s.mealType)
        assertEquals("Dal, Rice", s.name)
        assertEquals(500.0, s.kcal!!, 1e-9)
        assertEquals(85.0, s.carbsG!!, 1e-9)
        assertEquals(15.0, s.proteinG!!, 1e-9)
        assertEquals(0.6, s.sodiumG!!, 1e-9)
        assertEquals(0.08, s.caffeineG!!, 1e-9)
        assertNull(s.sugarG)
        assertEquals(ts + 60_000, s.end)
    }

    @Test fun longMealNameIsTruncated() {
        val items = (1..30).map { MealItem("Item number $it") }
        val s = HcLogMapping.map(rec(Meal(items = items))).specs.single() as NutritionSpec
        assertTrue(s.name!!.length <= HcLogMapping.MAX_NAME)
        assertTrue(s.name!!.endsWith("…"))
    }

    @Test fun weightWithCompositionWritesFourTypes() {
        val m = HcLogMapping.map(rec(Weight(80.0, bodyFatPct = 20.0, leanKg = 64.0, waterPct = 55.0)))
        assertEquals(listOf(HcType.WEIGHT, HcType.BODY_FAT, HcType.LEAN_BODY_MASS, HcType.BODY_WATER_MASS), m.specs.map { it.type })
        assertEquals(44.0, (m.specs[3] as BodyWaterMassSpec).kg, 1e-9)
        assertTrue(m.specs.all { it.clientRecordId == "pulse-log-abc" })
        assertTrue(m.cleanup.isEmpty())
    }

    @Test fun plainWeightCleansUpCompositionTypes() {
        val m = HcLogMapping.map(rec(Weight(80.0)))
        assertEquals(HcType.WEIGHT, m.primary!!.type)
        assertEquals(setOf(HcType.BODY_FAT, HcType.LEAN_BODY_MASS, HcType.BODY_WATER_MASS), m.cleanup)
    }

    @Test fun heightInMetersAndBodyFat() {
        assertEquals(1.78, (HcLogMapping.map(rec(Height(178.0))).primary as HeightSpec).meters, 1e-9)
        assertEquals(18.5, (HcLogMapping.map(rec(BodyFat(18.5))).primary as BodyFatSpec).pct, 1e-9)
    }

    @Test fun bpMapsPositionAndArmButNeverPulse() {
        val s = HcLogMapping.map(rec(Bp(122, 81, pulse = 66, arm = BpLocation.LEFT_UPPER_ARM, position = BodyPosition.SITTING_DOWN))).specs.single()
        s as BloodPressureSpec
        assertEquals(122, s.systolic); assertEquals(81, s.diastolic)
        assertEquals(BpLocation.LEFT_UPPER_ARM, s.location); assertEquals(BodyPosition.SITTING_DOWN, s.position)
        val d = HcLogMapping.map(rec(Bp(120, 80))).specs.single() as BloodPressureSpec
        assertEquals(BodyPosition.UNKNOWN, d.position); assertEquals(BpLocation.UNKNOWN, d.location)
    }

    @Test fun bpOutsideHcRangeStaysLocal() {
        val m = HcLogMapping.map(rec(Bp(230, 120)))
        assertTrue(m.specs.isEmpty())
        assertEquals(1, m.skipped.size)
        assertEquals(setOf(HcType.BLOOD_PRESSURE), m.cleanup)
    }

    @Test fun mindfulnessSessionTypes() {
        val r = rec(Mindfulness(MeditationMode.BOX_BREATHING, 10.0, true))
        val s = HcLogMapping.map(r).specs.single() as MindfulnessSpec
        assertEquals(HcMindfulnessType.BREATHING, s.sessionType)
        assertEquals(ts + 600_000, s.end)
        assertEquals("Box breathing", s.title)
        assertEquals(HcMindfulnessType.UNGUIDED, HcLogMapping.sessionType(MeditationMode.OPEN_TIMER))
        assertEquals(HcMindfulnessType.MEDITATION, HcLogMapping.sessionType(MeditationMode.BODY_SCAN))
        assertTrue(HcLogMapping.map(rec(Mindfulness(MeditationMode.CALM, 0.0, false))).specs.isEmpty())
    }

    @Test fun localOnlyMetricsMapToNothing() {
        listOf(Ecg(device = "x"), Supplement("Vitamin D"), CheckIn(energy = 3)).forEach {
            val m = HcLogMapping.map(rec(it))
            assertTrue(m.specs.isEmpty()); assertTrue(m.cleanup.isEmpty())
            assertTrue(HcLogMapping.typesFor(it.key).isEmpty())
        }
    }

    @Test fun importsAndDeletedRowsAreNeverWritten() {
        val imp = LogRecords.imported(Water(250.0), ts, null, 0, SourceType.IMPORTED_HC, "hc-1", "Fitbit", ts)
        assertTrue(HcLogMapping.map(imp).specs.isEmpty())
        assertTrue(HcLogMapping.map(rec(Water(250.0)).softDelete(ts + 10)).specs.isEmpty())
    }

    @Test fun everyHcWritableCatalogueMetricHasTypes() {
        MetricKey.entries.forEach { k ->
            assertEquals(k.name, com.deb.pulse.log.Catalogue.of(k).hcWritable, HcLogMapping.typesFor(k).isNotEmpty())
        }
    }

    @Test fun ownOriginIsLinkedNeverImported() {
        assertEquals(HcOrigin.OwnLog("abc"), HcOwnOrigin.classify("pulse-log-abc", "com.deb.pulse"))
        assertEquals(HcOrigin.OwnLog("abc"), HcOwnOrigin.classify("pulse-log-abc", null))
        assertEquals(HcOrigin.OwnOther, HcOwnOrigin.classify("pulse-w1", "com.deb.pulse"))
        assertEquals(HcOrigin.OwnOther, HcOwnOrigin.classify(null, "com.deb.pulse"))
        assertEquals(HcOrigin.Foreign, HcOwnOrigin.classify("fitbit-9", "com.fitbit.FitbitMobile"))
        assertEquals(HcOrigin.Foreign, HcOwnOrigin.classify(null, null))
        assertFalse(HcOwnOrigin.isOwn("x", "com.google.android.apps.fitness"))
        assertTrue(HcOwnOrigin.isOwn("pulse-log-", "other"))
    }
}
