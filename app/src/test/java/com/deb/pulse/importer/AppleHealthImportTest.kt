package com.deb.pulse.importer

import android.util.Xml
import com.deb.pulse.importer.apple.AppleFilter
import com.deb.pulse.importer.apple.AppleHealthAggregator
import com.deb.pulse.importer.apple.AppleHealthParser
import com.deb.pulse.importer.apple.AppleHealthStore
import com.deb.pulse.importer.apple.AppleRecord
import com.deb.pulse.importer.apple.AppleSleep
import com.deb.pulse.importer.apple.AppleType
import com.deb.pulse.importer.apple.AppleWorkout
import com.deb.pulse.score.DailyInputs
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import androidx.health.connect.client.records.ExerciseSessionRecord as R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.CancellationException

/** Apple Health export.xml: streaming parser, unit conversion, overlap resolution, day building. Synthetic export. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppleHealthImportTest {
    private val zone = ZoneId.of("Asia/Kolkata")
    private val profile = UserProfile(28, Sex.MALE)

    private fun rec(type: String, src: String, start: String, end: String, value: String, unit: String? = null) =
        """  <Record type="$type" sourceName="$src" sourceVersion="17.0" ${unit?.let { "unit=\"$it\" " } ?: ""}creationDate="$end" startDate="$start" endDate="$end" value="$value">
    <MetadataEntry key="HKMetadataKeyHeartRateMotionContext" value="0"/>
  </Record>
"""

    /** A small but realistic export: DOCTYPE with internal DTD, Me element, iPhone + Watch duplicates, sleep stages, workouts. */
    private fun export(): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE HealthData [
<!ELEMENT HealthData (ExportDate,Me,(Record|Correlation|Workout|ActivitySummary|ClinicalRecord)*)>
<!ATTLIST HealthData locale CDATA #REQUIRED>
]>
<HealthData locale="en_IN">
 <ExportDate value="2026-10-29 21:00:00 +0530"/>
 <Me HKCharacteristicTypeIdentifierDateOfBirth="1998-04-10" HKCharacteristicTypeIdentifierBiologicalSex="HKBiologicalSexMale"/>
""")
        // Heart rate: Watch, a few samples on Oct 28, two in the same minute.
        append(rec("HKQuantityTypeIdentifierHeartRate", "Ravi’s Apple Watch", "2026-10-28 10:00:05 +0530", "2026-10-28 10:00:05 +0530", "70", "count/min"))
        append(rec("HKQuantityTypeIdentifierHeartRate", "Ravi’s Apple Watch", "2026-10-28 10:00:40 +0530", "2026-10-28 10:00:40 +0530", "80", "count/min"))
        append(rec("HKQuantityTypeIdentifierHeartRate", "Ravi’s Apple Watch", "2026-10-28 18:30:00 +0530", "2026-10-28 18:30:00 +0530", "150", "count/min"))
        append(rec("HKQuantityTypeIdentifierRestingHeartRate", "Ravi’s Apple Watch", "2026-10-28 00:00:00 +0530", "2026-10-28 23:59:00 +0530", "55", "count/min"))
        append(rec("HKQuantityTypeIdentifierHeartRateVariabilitySDNN", "Ravi’s Apple Watch", "2026-10-28 03:00:00 +0530", "2026-10-28 03:01:00 +0530", "48.5", "ms"))
        // Steps: iPhone and Watch record the same hour; the iPhone alone the next hour.
        append(rec("HKQuantityTypeIdentifierStepCount", "Ravi’s iPhone", "2026-10-28 09:00:00 +0530", "2026-10-28 10:00:00 +0530", "1000", "count"))
        append(rec("HKQuantityTypeIdentifierStepCount", "Ravi’s Apple Watch", "2026-10-28 09:00:00 +0530", "2026-10-28 10:00:00 +0530", "1200", "count"))
        append(rec("HKQuantityTypeIdentifierStepCount", "Ravi’s iPhone", "2026-10-28 11:00:00 +0530", "2026-10-28 12:00:00 +0530", "500", "count"))
        // Energy in kJ on one record.
        append(rec("HKQuantityTypeIdentifierActiveEnergyBurned", "Ravi’s Apple Watch", "2026-10-28 18:00:00 +0530", "2026-10-28 19:00:00 +0530", "418.4", "kJ"))
        append(rec("HKQuantityTypeIdentifierBasalEnergyBurned", "Ravi’s Apple Watch", "2026-10-28 00:00:00 +0530", "2026-10-28 23:59:00 +0530", "1600", "kcal"))
        // Body.
        append(rec("HKQuantityTypeIdentifierBodyMass", "Withings", "2026-10-28 07:00:00 +0530", "2026-10-28 07:00:00 +0530", "165", "lb"))
        append(rec("HKQuantityTypeIdentifierHeight", "Health", "2026-01-01 07:00:00 +0530", "2026-01-01 07:00:00 +0530", "178", "cm"))
        append(rec("HKQuantityTypeIdentifierBodyFatPercentage", "Withings", "2026-10-28 07:00:00 +0530", "2026-10-28 07:00:00 +0530", "0.18", "%"))
        append(rec("HKQuantityTypeIdentifierOxygenSaturation", "Ravi’s Apple Watch", "2026-10-29 03:00:00 +0530", "2026-10-29 03:00:00 +0530", "0.97", "%"))
        append(rec("HKQuantityTypeIdentifierRespiratoryRate", "Ravi’s Apple Watch", "2026-10-29 03:00:00 +0530", "2026-10-29 03:00:00 +0530", "14.5", "count/min"))
        append(rec("HKQuantityTypeIdentifierVO2Max", "Ravi’s Apple Watch", "2026-10-28 19:00:00 +0530", "2026-10-28 19:00:00 +0530", "44.1", "mL/min·kg"))
        // Unsupported types are skipped quietly.
        append(rec("HKQuantityTypeIdentifierDietaryWater", "Ravi’s iPhone", "2026-10-28 09:00:00 +0530", "2026-10-28 09:00:00 +0530", "250", "mL"))
        // Sleep night of Oct 28→29 from the Watch (stages) and the iPhone (in bed only, asleep unspecified).
        val sl = "HKCategoryTypeIdentifierSleepAnalysis"
        append(rec(sl, "Ravi’s Apple Watch", "2026-10-28 23:30:00 +0530", "2026-10-29 01:00:00 +0530", "HKCategoryValueSleepAnalysisAsleepCore"))
        append(rec(sl, "Ravi’s Apple Watch", "2026-10-29 01:00:00 +0530", "2026-10-29 02:00:00 +0530", "HKCategoryValueSleepAnalysisAsleepDeep"))
        append(rec(sl, "Ravi’s Apple Watch", "2026-10-29 02:00:00 +0530", "2026-10-29 02:10:00 +0530", "HKCategoryValueSleepAnalysisAwake"))
        append(rec(sl, "Ravi’s Apple Watch", "2026-10-29 02:10:00 +0530", "2026-10-29 06:30:00 +0530", "HKCategoryValueSleepAnalysisAsleepREM"))
        append(rec(sl, "Ravi’s iPhone", "2026-10-28 23:00:00 +0530", "2026-10-29 06:45:00 +0530", "HKCategoryValueSleepAnalysisInBed"))
        append(rec(sl, "Ravi’s iPhone", "2026-10-28 23:20:00 +0530", "2026-10-29 06:40:00 +0530", "HKCategoryValueSleepAnalysisAsleepUnspecified"))
        // Workouts: tennis from the Watch (iOS 16+ statistics child), the same session again from a third-party app, and a run.
        append("""  <Workout workoutActivityType="HKWorkoutActivityTypeTennis" duration="60" durationUnit="min" sourceName="Ravi’s Apple Watch" startDate="2026-10-28 18:00:00 +0530" endDate="2026-10-28 19:00:00 +0530">
    <WorkoutEvent type="HKWorkoutEventTypePause" date="2026-10-28 18:20:00 +0530"/>
    <WorkoutStatistics type="HKQuantityTypeIdentifierActiveEnergyBurned" startDate="2026-10-28 18:00:00 +0530" endDate="2026-10-28 19:00:00 +0530" sum="420" unit="kcal"/>
  </Workout>
  <Workout workoutActivityType="HKWorkoutActivityTypeTennis" duration="58" durationUnit="min" sourceName="SwingVision" startDate="2026-10-28 18:01:00 +0530" endDate="2026-10-28 18:59:00 +0530"/>
  <Workout workoutActivityType="HKWorkoutActivityTypeRunning" duration="30" durationUnit="min" totalDistance="3.1" totalDistanceUnit="mi" totalEnergyBurned="300" totalEnergyBurnedUnit="kcal" sourceName="Ravi’s Apple Watch" startDate="2025-01-05 07:00:00 +0530" endDate="2025-01-05 07:30:00 +0530"/>
  <ActivitySummary dateComponents="2026-10-28" activeEnergyBurned="420" activeEnergyBurnedGoal="500" activeEnergyBurnedUnit="Cal"/>
</HealthData>
""")
    }

    private fun parse(xml: String, filter: AppleFilter = AppleFilter(), cancelled: () -> Boolean = { false }): Triple<List<AppleRecord>, List<AppleWorkout>, AppleHealthParser> {
        val rs = mutableListOf<AppleRecord>(); val ws = mutableListOf<AppleWorkout>()
        val xp = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false); setInput(xml.byteInputStream(), "UTF-8") }
        val p = AppleHealthParser(filter, cancelled)
        p.parse(xp, { rs += it }, { ws += it })
        return Triple(rs, ws, p)
    }

    @Test fun parsesRecordsWorkoutsAndUnits() {
        val (rs, ws, p) = parse(export())
        assertEquals(3, ws.size)
        val tennis = ws.first()
        assertEquals("HKWorkoutActivityTypeTennis", tennis.activityType)
        assertEquals(420.0, tennis.kcal!!, 1e-9)
        assertEquals(3.1 * 1.609344, ws[2].distanceKm!!, 1e-9)
        assertEquals(165 * 0.45359237, rs.first { it.type == AppleType.WEIGHT }.value, 1e-9)
        assertEquals(1.78, rs.first { it.type == AppleType.HEIGHT }.value, 1e-9)
        assertEquals(18.0, rs.first { it.type == AppleType.BODY_FAT }.value, 1e-9)
        assertEquals(97.0, rs.first { it.type == AppleType.SPO2 }.value, 1e-9)
        assertEquals(100.0, rs.first { it.type == AppleType.ACTIVE_ENERGY }.value, 1e-6) // 418.4 kJ
        assertEquals(AppleSleep.DEEP, rs.filter { it.type == AppleType.SLEEP }[1].sleep)
        assertTrue(rs.none { it.source.isEmpty() })
        assertEquals(rs.size.toLong(), p.records)
        assertEquals(Instant.parse("2026-10-28T04:30:05Z"), rs.first { it.type == AppleType.HEART_RATE }.start)
    }

    @Test fun dateRangeFilter() {
        val from = LocalDate.of(2026, 1, 2).atStartOfDay(zone).toInstant()
        val (rs, ws, _) = parse(export(), AppleFilter(from))
        assertTrue(ws.none { it.start.isBefore(from) })
        assertEquals(2, ws.size)
        assertTrue(rs.none { it.type == AppleType.HEIGHT })
    }

    @Test fun cancelStops() {
        val big = export().replace("</HealthData>", buildString {
            repeat(AppleHealthParser.CHECK_EVERY + 10) { append(rec("HKQuantityTypeIdentifierHeartRate", "W", "2026-10-27 10:00:00 +0530", "2026-10-27 10:00:00 +0530", "60", "count/min")) }
            append("</HealthData>")
        })
        try { parse(big, cancelled = { true }); fail("should cancel") } catch (_: CancellationException) {}
    }

    @Test fun aggregatesWithoutDoubleCounting() {
        val (rs, ws, _) = parse(export())
        val a = AppleHealthAggregator(zone)
        rs.forEach(a::add); ws.forEach(a::add)
        val r = a.build(profile)
        val d28 = r.days.first { it.inputs.date == LocalDate.of(2026, 10, 28) }.inputs
        // 09-10: Watch 1200 (not 2200); 11-12: iPhone 500.
        assertEquals(1700L, d28.steps)
        assertEquals(100.0, d28.activeKcal!!, 1e-6)
        assertEquals(1700.0, d28.totalKcal!!, 1e-6)
        assertEquals(55.0, d28.restingHr!!, 1e-9)
        assertNull("SDNN must not become RMSSD", d28.hrvRmssd)
        assertEquals(60.0, d28.exerciseMin!!, 1e-6) // tennis once, not twice
        assertNotNull(d28.hrDayAvg)
        assertEquals(2, r.workouts.size)
        val t = r.workouts.first { it.hcType == R.EXERCISE_TYPE_TENNIS }
        assertEquals("Tennis", t.title)
        assertEquals("Ravi’s Apple Watch", t.source)
        // Night of 28→29 wakes on the 29th: the Watch's staged night wins over the iPhone's.
        val d29 = r.days.first { it.inputs.date == LocalDate.of(2026, 10, 29) }.inputs
        val n = d29.sleep!!
        assertTrue(n.hasStages)
        assertEquals(Instant.parse("2026-10-28T18:00:00Z"), n.start)
        assertEquals(97.0, d29.spo2!!, 1e-9)
        assertEquals(14.5, d29.respRate!!, 1e-9)
        assertEquals(1, r.hrvSdnn.size)
        assertEquals(165 * 0.45359237, r.body[AppleType.WEIGHT]!!.single().value, 1e-9)
        assertTrue(r.sources.contains("Ravi’s iPhone"))
        assertEquals(LocalDate.of(2025, 1, 5), r.first)
    }

    @Test fun workoutTypeMapping() {
        assertEquals(R.EXERCISE_TYPE_TENNIS, AppleHealthAggregator.hcType("HKWorkoutActivityTypeTennis"))
        assertEquals(R.EXERCISE_TYPE_CRICKET, AppleHealthAggregator.hcType("HKWorkoutActivityTypeCricket"))
        assertEquals(R.EXERCISE_TYPE_SOCCER, AppleHealthAggregator.hcType("HKWorkoutActivityTypeSoccer"))
        assertEquals(R.EXERCISE_TYPE_ROCK_CLIMBING, AppleHealthAggregator.hcType("HKWorkoutActivityTypeClimbing"))
        assertEquals(R.EXERCISE_TYPE_STRENGTH_TRAINING, AppleHealthAggregator.hcType("HKWorkoutActivityTypeTraditionalStrengthTraining"))
        assertEquals(R.EXERCISE_TYPE_OTHER_WORKOUT, AppleHealthAggregator.hcType("HKWorkoutActivityTypePickleball"))
        assertEquals("Pickleball", AppleHealthAggregator.title("HKWorkoutActivityTypePickleball", R.EXERCISE_TYPE_OTHER_WORKOUT))
        assertEquals("Football", AppleHealthAggregator.title("HKWorkoutActivityTypeSoccer", R.EXERCISE_TYPE_SOCCER))
        assertEquals("Wheelchair Walk Pace".isNotEmpty(), true)
        assertEquals("apple.watch", AppleHealthAggregator.originOf("Ravi’s Apple Watch"))
        assertEquals("apple.iphone", AppleHealthAggregator.originOf("Ravi’s iPhone"))
        assertEquals("com.ouraring.oura", AppleHealthAggregator.originOf("Oura"))
    }

    @Test fun fillKeepsHealthConnectFirst() {
        val d = LocalDate.of(2026, 10, 28)
        val hc = DailyInputs(d, restingHr = 52.0, steps = 0)
        val ap = DailyInputs(d, restingHr = 55.0, steps = 1700, spo2 = 97.0)
        val f = AppleHealthStore.fill(hc, ap)!!
        assertEquals(52.0, f.restingHr!!, 1e-9)
        assertEquals(1700L, f.steps)
        assertEquals(97.0, f.spo2!!, 1e-9)
        assertEquals(ap, AppleHealthStore.fill(null, ap))
        assertEquals(hc, AppleHealthStore.fill(hc, null))
    }

    @Test fun dates() {
        assertEquals(Instant.parse("2024-03-01T01:42:44Z"), AppleHealthParser.date("2024-03-01 07:12:44 +0530"))
        assertNull(AppleHealthParser.date("nonsense"))
        assertEquals(60.0, AppleHealthParser.convert(AppleType.HEART_RATE, 1.0, "count/s")!!, 1e-9)
        assertNull(AppleHealthParser.convert(AppleType.WEIGHT, 1.0, "furlong"))
    }
}
