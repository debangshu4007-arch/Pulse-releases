package com.deb.pulse.data.hcwrite

import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.MindfulnessSessionRecord
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import com.deb.pulse.log.BodyPosition
import com.deb.pulse.log.Bp
import com.deb.pulse.log.BpLocation
import com.deb.pulse.log.Height
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.Meal
import com.deb.pulse.log.MealItem
import com.deb.pulse.log.MealType
import com.deb.pulse.log.MeditationMode
import com.deb.pulse.log.Mindfulness
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

/** Specs become real androidx records (HC's own init range checks run here) with manual-entry metadata. */
@OptIn(androidx.health.connect.client.feature.ExperimentalMindfulnessSessionApi::class)
class HcRecordFactoryTest {
    private val ts = 1_793_000_000_000L
    private fun specs(p: com.deb.pulse.log.LogPayload) = HcLogMapping.map(LogRecords.create(p, ts, ts + 7, ZoneId.of("Asia/Kolkata"), id = "r1")).specs

    @Test fun everyTypeBuildsWithClientIdAndVersion() {
        val all = specs(Water(500.0)) + specs(Weight(80.0, 20.0, 64.0, 55.0)) + specs(Height(178.0)) +
            specs(Bp(120, 80, arm = BpLocation.LEFT_UPPER_ARM, position = BodyPosition.SITTING_DOWN)) +
            specs(Meal(MealType.DINNER, listOf(MealItem("Paneer", kcal = 400.0, proteinG = 20.0, sodiumMg = 500.0)))) +
            specs(Mindfulness(MeditationMode.CALM, 12.0, true))
        assertEquals(HcType.entries.toSet(), all.map { it.type }.toSet())
        all.forEach { s ->
            val r = HcRecordFactory.toRecord(s)
            assertEquals("pulse-log-r1", r.metadata.clientRecordId)
            assertEquals(ts + 7, r.metadata.clientRecordVersion)
            assertEquals(Metadata.RECORDING_METHOD_MANUAL_ENTRY, r.metadata.recordingMethod)
            assertEquals(HcRecordFactory.kclass(s.type), r::class)
        }
    }

    @Test fun valuesAndConstants() {
        val n = HcRecordFactory.toRecord(specs(Meal(MealType.BREAKFAST, listOf(MealItem("Oats", kcal = 350.0, sodiumMg = 200.0)))).single()) as NutritionRecord
        assertEquals(androidx.health.connect.client.records.MealType.MEAL_TYPE_BREAKFAST, n.mealType)
        assertEquals(350.0, n.energy!!.inKilocalories, 1e-6)
        assertEquals(0.2, n.sodium!!.inGrams, 1e-9)
        assertEquals("Oats", n.name)
        val h = HcRecordFactory.toRecord(specs(Water(250.0)).single()) as HydrationRecord
        assertEquals(250.0, h.volume.inMilliliters, 1e-6)
        val bp = HcRecordFactory.toRecord(specs(Bp(118, 76, position = BodyPosition.LYING_DOWN, arm = BpLocation.RIGHT_WRIST)).single()) as BloodPressureRecord
        assertEquals(118.0, bp.systolic.inMillimetersOfMercury, 1e-9)
        assertEquals(BloodPressureRecord.BODY_POSITION_LYING_DOWN, bp.bodyPosition)
        assertEquals(BloodPressureRecord.MEASUREMENT_LOCATION_RIGHT_WRIST, bp.measurementLocation)
        val w = specs(Weight(80.0, waterPct = 55.0)).map(HcRecordFactory::toRecord)
        assertEquals(80.0, (w[0] as WeightRecord).weight.inKilograms, 1e-9)
        assertEquals(44.0, (w[1] as BodyWaterMassRecord).mass.inKilograms, 1e-9)
        val m = HcRecordFactory.toRecord(specs(Mindfulness(MeditationMode.FOCUS, 5.0, true)).single()) as MindfulnessSessionRecord
        assertEquals(MindfulnessSessionRecord.MINDFULNESS_SESSION_TYPE_MEDITATION, m.mindfulnessSessionType)
        assertEquals(300_000L, m.endTime.toEpochMilli() - m.startTime.toEpochMilli())
    }
}
