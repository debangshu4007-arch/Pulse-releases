package com.deb.pulse.log

import com.deb.pulse.log.LogFixtures.full
import com.deb.pulse.log.LogFixtures.minimal
import com.deb.pulse.log.LogFixtures.rec
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LogCodecTest {
    private fun expectCodecError(f: () -> Unit) {
        try { f(); fail("expected LogCodecException") } catch (e: LogCodecException) { /* ok */ }
    }

    @Test fun everyMetricHasFullAndMinimalFixtures() {
        assertEquals(MetricKey.entries.toSet(), full.map { it.key }.toSet())
        assertEquals(MetricKey.entries.toSet(), minimal.map { it.key }.toSet())
    }

    @Test fun payloadRoundTripFull() {
        full.forEach { p -> assertEquals(p.key.name, p, LogCodec.decodePayload(LogCodec.encodePayload(p), p.key).payload) }
    }

    @Test fun payloadRoundTripMinimal() {
        minimal.forEach { p -> assertEquals(p.key.name, p, LogCodec.decodePayload(LogCodec.encodePayload(p)).payload) }
    }

    @Test fun payloadCarriesVersionTypeAndOmitsNulls() {
        val o = JSONObject(LogCodec.encodePayload(Weight(80.0)))
        assertEquals(LogCodec.PAYLOAD_VERSION, o.getInt("payloadVersion"))
        assertEquals("WEIGHT", o.getString("type"))
        assertFalse(o.has("bodyFatPct"))
        assertFalse(o.has("supersedes"))
    }

    @Test fun supersedesTravelsInPayload() {
        val d = LogCodec.decodePayload(LogCodec.encodePayload(Water(300.0), supersedes = "imp:abc"))
        assertEquals("imp:abc", d.supersedes)
        assertEquals(Water(300.0), d.payload)
    }

    @Test fun recordRoundTripAllFields() {
        val r = rec(full[2]).copy(
            hcClientId = "pulse-log-id-weight", hcSyncedVersion = 123L, confidence = 0.9, notes = "after run, \"fasted\"",
            deletedAt = 999L, endTs = LogFixtures.T0 + 1000, supersedes = "imp:x",
        )
        assertEquals(r, LogCodec.decodeRecord(LogCodec.encodeRecord(r)))
        full.forEach { p -> rec(p).let { assertEquals(it, LogCodec.decodeRecord(LogCodec.encodeRecord(it))) } }
        minimal.forEach { p -> rec(p, src = SourceType.IMPORTED_HC).let { assertEquals(it, LogCodec.decodeRecord(LogCodec.encodeRecord(it))) } }
    }

    @Test fun recordAcceptsPayloadAsString() {
        val r = rec(Water(250.0))
        val o = LogCodec.recordToJson(r).put("payload", LogCodec.encodePayload(r.payload))
        assertEquals(r, LogCodec.recordFromJson(o))
    }

    @Test fun missingVersionIsV1AndNewerVersionStillReads() {
        val d1 = LogCodec.decodePayload("""{"type":"HEIGHT","cm":170}""")
        assertEquals(1, d1.payloadVersion); assertEquals(Height(170.0), d1.payload)
        val d9 = LogCodec.decodePayload("""{"payloadVersion":9,"type":"WATER","ml":200,"temperatureC":4,"future":{"x":1}}""")
        assertEquals(9, d9.payloadVersion); assertEquals(Water(200.0), d9.payload)
    }

    @Test fun unknownEnumsFallBack() {
        assertEquals(MealType.UNKNOWN, (LogCodec.decodePayload("""{"type":"MEAL","mealType":"BRUNCH","items":[]}""").payload as Meal).mealType)
        val bp = LogCodec.decodePayload("""{"type":"BP","sys":120,"dia":80,"arm":"ANKLE","position":"HANDSTAND"}""").payload as Bp
        assertEquals(BpLocation.UNKNOWN, bp.arm); assertEquals(BodyPosition.UNKNOWN, bp.position)
        assertNull((LogCodec.decodePayload("""{"type":"BP","sys":120,"dia":80}""").payload as Bp).arm)
        assertEquals(MeditationMode.OPEN_TIMER, (LogCodec.decodePayload("""{"type":"MINDFULNESS","mode":"YOGA","minutes":5}""").payload as Mindfulness).mode)
        assertTrue((LogCodec.decodePayload("""{"type":"MINDFULNESS","mode":"CALM","minutes":5}""").payload as Mindfulness).completed)
    }

    @Test fun nullJsonValuesAreNull() {
        val w = LogCodec.decodePayload("""{"type":"WEIGHT","kg":70,"bodyFatPct":null}""").payload as Weight
        assertNull(w.bodyFatPct)
    }

    @Test fun errors() {
        expectCodecError { LogCodec.decodePayload("not json") }
        expectCodecError { LogCodec.decodePayload("""{"type":"WEIGHT"}""") }           // missing kg
        expectCodecError { LogCodec.decodePayload("""{"type":"WEIGHT","kg":"heavy"}""") }
        expectCodecError { LogCodec.decodePayload("""{"type":"TEMPERATURE","c":36}""") }
        expectCodecError { LogCodec.decodePayload("""{"type":"WATER","ml":1}""", MetricKey.WEIGHT) }
        expectCodecError { LogCodec.decodePayload("""{"type":"MEAL","items":[{"kcal":10}]}""") } // item without name
        expectCodecError { LogCodec.encodePayload(Water(Double.NaN)) }
        expectCodecError { LogCodec.decodeRecord("""{"id":"a","metricKey":"NOPE","ts":1,"payload":{},"sourceType":"MANUAL","createdAt":1,"updatedAt":1}""") }
        expectCodecError { LogCodec.decodeRecord(LogCodec.recordToJson(rec(Water(1.0))).put("sourceType", "FAX").toString()) }
        // payload of another metric inside a record
        expectCodecError { LogCodec.decodeRecord(LogCodec.recordToJson(rec(Water(1.0))).put("metricKey", "WEIGHT").toString()) }
    }

    @Test fun keyMissingTypeUsesExpected() {
        assertEquals(Height(180.0), LogCodec.decodePayload("""{"cm":180}""", MetricKey.HEIGHT).payload)
    }

    @Test fun unicodeAndQuotesSurvive() {
        val m = Meal(MealType.DINNER, listOf(MealItem("Paneer \"butter\" masala — पनीर 🍛, extra\nline")))
        assertEquals(m, LogCodec.decodePayload(LogCodec.encodePayload(m)).payload)
    }

    @Test fun scheduleRoundTrip() {
        val s = SupplementSchedule("s1", "Omega 3", SupplementCategory.SUPPLEMENT, 2.0, "caps", listOf("08:00", "20:00"), setOf(7, 1, 3), true, "2026-10-01", null)
        assertEquals(s, LogCodec.decodeSchedule(LogCodec.encodeSchedule(s)))
        val min = SupplementSchedule("s2", "Iron")
        assertEquals(min, LogCodec.decodeSchedule(LogCodec.encodeSchedule(min)))
        expectCodecError { LogCodec.decodeSchedule("""{"id":"x"}""") }
    }
}
