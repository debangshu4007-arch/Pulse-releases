package com.deb.pulse.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class DiagnosisTest {
    private fun s(t: DataType, st: ReadState, n: Int = 0, o: Set<String> = emptySet(), msg: String? = null) =
        TypeStatus(t, st, n, if (n > 0) Instant.parse("2026-10-25T01:30:00Z") else null, o, 10, 1, if (st in setOf(ReadState.TIMEOUT, ReadState.ERROR, ReadState.SECURITY, ReadState.QUOTA)) 1 else 0, 1, msg)

    private fun all(st: ReadState, n: Int = 0, o: Set<String> = emptySet()) = DataType.entries.map { s(it, st, n, o) }
    private val gh = setOf(Sources.GOOGLE_HEALTH)

    @Test fun allGoodNoBanner() {
        assertEquals(BannerKind.NONE, Diagnosis.banner(all(ReadState.OK, 5, gh), null).kind)
        assertEquals(BannerKind.NONE, Diagnosis.banner(emptyList(), null).kind)
    }

    @Test fun everythingEmptyMeansFitbitNotReachingHc() {
        val b = Diagnosis.banner(all(ReadState.EMPTY), SetupInfo(sdkInt = 35))
        assertEquals(BannerKind.NO_GOOGLE_DATA, b.kind)
        assertEquals("Google Health data isn't reaching Health Connect", b.title)
    }

    @Test fun dataFromOtherAppOnlyStillFlagsGoogleMissing() {
        val b = Diagnosis.banner(all(ReadState.OK, 3, setOf("com.mi.health")), null)
        assertEquals(BannerKind.NO_GOOGLE_DATA, b.kind)
        assertTrue(b.body.contains("Mi Fitness"))
    }

    @Test fun pulsesOwnWorkoutsDontCountAsASource() {
        // v0.4 writes workouts as exercise sessions; they must not look like "data from another app".
        val b = Diagnosis.banner(all(ReadState.OK, 3, setOf(Sources.SELF)), null)
        assertEquals(BannerKind.NO_GOOGLE_DATA, b.kind)
        assertTrue(!b.body.contains("only has data from"))
        assertEquals(BannerKind.NONE, Diagnosis.banner(all(ReadState.OK, 3, setOf(Sources.SELF, Sources.GOOGLE_HEALTH)), null).kind)
    }

    @Test fun allTimeoutsMeansHcNotResponding() {
        val b = Diagnosis.banner(all(ReadState.TIMEOUT), SetupInfo(sdkInt = 33))
        assertEquals(BannerKind.HC_NOT_RESPONDING, b.kind)
        assertTrue(b.body.contains("Health Connect app")) // Android 13: HC is a separate app
        val b14 = Diagnosis.banner(all(ReadState.TIMEOUT), SetupInfo(sdkInt = 35))
        assertTrue(!b14.body.contains("Health Connect app"))
    }

    @Test fun specificPartialBannerNamesTheType() {
        val st = all(ReadState.OK, 4, gh).map { if (it.type == DataType.HRV) s(DataType.HRV, ReadState.TIMEOUT, msg = "no answer") else it }
        val b = Diagnosis.banner(st, null)
        assertEquals(BannerKind.PARTIAL, b.kind)
        assertTrue(b.body, b.body.startsWith("HRV timed out"))
    }

    @Test fun permissionAndQuota() {
        val p = all(ReadState.OK, 4, gh).map { if (it.type == DataType.SLEEP) s(DataType.SLEEP, ReadState.NO_PERMISSION) else it }
        assertEquals(BannerKind.NO_PERMISSION, Diagnosis.banner(p, null).kind)
        val bg = all(ReadState.OK, 4, gh).map { if (it.type == DataType.SLEEP) s(DataType.SLEEP, ReadState.SECURITY, msg = "SecurityException: Caller doesn't have permission to read data in background") else it }
        assertEquals("Reading stopped when Pulse left the screen", Diagnosis.banner(bg, null).title)
        val q = all(ReadState.OK, 4, gh).map { if (it.type == DataType.STEPS) s(DataType.STEPS, ReadState.QUOTA) else it }
        assertEquals(BannerKind.QUOTA, Diagnosis.banner(q, null).kind)
    }

    @Test fun emptyStateFormatting() {
        assertEquals("—", ValueFormat.duration(null))
        assertEquals("—", ValueFormat.duration(0.0))
        assertEquals("8HR 09MIN", ValueFormat.duration(489.4))
        assertEquals("0HR 45MIN", ValueFormat.duration(45.0))
        assertEquals(0f, ValueFormat.rhrMeter(null, 55.0), 0f)
        assertEquals(0f, ValueFormat.rhrMeter(null, null), 0f)
        assertEquals(0.375f, ValueFormat.rhrMeter(55.0, 55.0), 1e-6f)
        assertTrue(ValueFormat.rhrMeter(60.0, null) > 0f)
        assertEquals("NOT IN HEALTH CONNECT", EmptyReasons.label(s(DataType.SLEEP, ReadState.EMPTY)))
        assertEquals("TIMED OUT", EmptyReasons.label(s(DataType.SLEEP, ReadState.TIMEOUT)))
        assertEquals("LOADING", EmptyReasons.label(null))
        assertTrue(EmptyReasons.line("sleep", s(DataType.SLEEP, ReadState.EMPTY)).endsWith("Tap for Data check."))
        assertTrue(EmptyReasons.line("sleep", s(DataType.SLEEP, ReadState.TIMEOUT)).startsWith("Reading sleep timed out"))
    }

    @Test fun reportHasEveryTypeAndVerdict() {
        val setup = SetupInfo(
            appVersion = "0.3.0 (3)", device = "Xiaomi 23078PND5G", sdkInt = 35, osBuild = "HyperOS OS2.0", hcStatus = "AVAILABLE",
            hcProvider = "built into Android", requested = listOf("android.permission.health.READ_SLEEP", SetupInfo.PERM_HISTORY),
            granted = listOf("android.permission.health.READ_SLEEP"), historyFeature = "available", backgroundFeature = "available",
        )
        val r = Report.build(setup, all(ReadState.EMPTY), ZoneId.of("Asia/Kolkata"), Instant.parse("2026-10-25T01:30:00Z"), 4200, "first run")
        DataType.entries.forEach { assertTrue(it.label, r.contains(it.label)) }
        assertTrue(r.contains("missing READ_HEALTH_DATA_HISTORY"))
        assertTrue(r.contains("History access: no"))
        assertTrue(r.contains("Verdict: Google Health data isn't reaching Health Connect"))
        assertTrue(r.contains("2026-10-25 07:00"))
        assertTrue(r.contains("Google Health app: not installed"))
    }
}
