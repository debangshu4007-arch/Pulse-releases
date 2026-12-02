package com.deb.pulse.ui.onboard

import com.deb.pulse.score.HrSample
import com.deb.pulse.score.Sex
import com.deb.pulse.score.StrainCalculator
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.Gate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/** v1.3.3 onboarding: form validation, prefill, Other maths, welcome actions, motion curves, devtools default. */
class OnboardModelTest {

    @Test fun ageValidation13to100() {
        assertNull(OnboardForm.ageOf(""))
        assertNull(OnboardForm.ageOf("12"))
        assertEquals(13, OnboardForm.ageOf("13"))
        assertEquals(100, OnboardForm.ageOf("100"))
        assertNull(OnboardForm.ageOf("101"))
        assertNull(OnboardForm.ageError(""))          // nothing typed yet: no error
        assertNull(OnboardForm.ageError("28"))
        assertEquals("Age must be 13–100", OnboardForm.ageError("9"))
        assertEquals("Age must be 13–100", OnboardForm.ageError("130"))
        // number-pad input is cleaned: digits only, 3 max
        assertEquals("28", OnboardForm.cleanAge("2 8"))
        assertEquals("123", OnboardForm.cleanAge("12345"))
        assertEquals("", OnboardForm.cleanAge("-.,"))
    }

    @Test fun nameValidation() {
        assertFalse(OnboardForm.nameValid(""))
        assertFalse(OnboardForm.nameValid("   "))
        assertTrue(OnboardForm.nameValid("Deb"))
        assertEquals("Deb ", OnboardForm.cleanName("  Deb\n"))
        assertEquals(OnboardForm.NAME_MAX, OnboardForm.cleanName("x".repeat(80)).length)
        assertTrue(OnboardForm.valid("Deb", "28"))
        assertFalse(OnboardForm.valid("Deb", "12"))
        assertFalse(OnboardForm.valid(" ", "28"))
    }

    @Test fun prefillFirstRunVsReplay() {
        val p = UserProfile(31, Sex.FEMALE, name = "Debangshu")
        assertEquals(OnboardForm.Prefill("", "", Sex.FEMALE), OnboardForm.prefill(UserProfile(), "", firstRun = true).copy(sex = Sex.FEMALE))
        assertEquals(OnboardForm.Prefill("Google Name", "", Sex.MALE), OnboardForm.prefill(UserProfile(), " Google Name ", firstRun = true))
        // replay: the current profile, display name first
        assertEquals(OnboardForm.Prefill("Debangshu", "31", Sex.FEMALE), OnboardForm.prefill(p, "Google Name", firstRun = false))
        val dob = java.time.LocalDate.of(1995, 5, 12)
        val pDob = UserProfile(31, Sex.FEMALE, name = "Debangshu", birthDate = dob)
        assertEquals(OnboardForm.Prefill("Debangshu", "31", Sex.FEMALE, dob), OnboardForm.prefill(pDob, "Google Name", firstRun = false))
        // replay on an install from before 1.3.3 (no profile name): the account / Google name
        assertEquals("Google Name", OnboardForm.prefill(UserProfile(31, Sex.MALE), "Google Name", firstRun = false).name)
    }

    @Test fun displayNameFallsBackToAccountName() {
        assertEquals("Deb", UserProfile(name = "Deb").displayName("Debangshu Singh"))
        assertEquals("Debangshu Singh", UserProfile(name = null).displayName("Debangshu Singh"))
        assertEquals("Debangshu Singh", UserProfile(name = "  ").displayName("Debangshu Singh"))
    }

    @Test fun otherUsesTheMaleFemaleAverage() {
        assertEquals(1.92, Sex.MALE.trimpK, 1e-12)
        assertEquals(1.67, Sex.FEMALE.trimpK, 1e-12)
        assertEquals((1.92 + 1.67) / 2, Sex.OTHER.trimpK, 1e-12)
        // strain for the same heart rate lies between the male and female results
        val t0 = Instant.parse("2026-11-01T06:00:00Z")
        val hr = (0..60).map { HrSample(t0.plusSeconds(it * 60L), 120.0 + (it % 10) * 5) }
        fun trimp(s: Sex) = StrainCalculator.compute(hr, 60.0, UserProfile(30, s)).trimp
        val m = trimp(Sex.MALE); val f = trimp(Sex.FEMALE); val o = trimp(Sex.OTHER)
        assertTrue("male $m > other $o > female $f", m > o && o > f)
        // VO2 norm and Mifflin-St Jeor: the average too
        assertEquals(43.0, com.deb.pulse.score.PulseAge.vo2Norm(25, Sex.OTHER), 1e-9)
        val other = com.deb.pulse.log.PlanProfile.of(65.0, 175.0, 28, Sex.OTHER)
        assertTrue(other.complete)
        val b = com.deb.pulse.log.MealPlanMath.bmr(other)!!
        val bm = com.deb.pulse.log.MealPlanMath.bmr(com.deb.pulse.log.PlanProfile.of(65.0, 175.0, 28, Sex.MALE))!!
        val bf = com.deb.pulse.log.MealPlanMath.bmr(com.deb.pulse.log.PlanProfile.of(65.0, 175.0, 28, Sex.FEMALE))!!
        assertEquals((bm + bf) / 2, b, 1e-9)
        assertTrue(com.deb.pulse.log.MealPlanMath.formula(other, com.deb.pulse.log.PlanActivity.LIGHT, com.deb.pulse.log.PlanGoal.MAINTAIN)!!.line.contains("average"))
    }

    @Test fun sexParseKeepsOldValuesAndDefaults() {
        assertEquals(Sex.MALE, Sex.parse("MALE"))
        assertEquals(Sex.FEMALE, Sex.parse("FEMALE"))
        assertEquals(Sex.OTHER, Sex.parse("OTHER"))
        assertEquals(Sex.MALE, Sex.parse(null))
        assertEquals(Sex.FEMALE, Sex.parse("garbage", Sex.FEMALE))
        assertEquals("other", Sex.OTHER.word)
        assertEquals("24 yrs · other · 65 kg", com.deb.pulse.ui.profile.ProfileInitials.summary(24, Sex.OTHER, 65.0))
    }

    @Test fun welcomeButtonFollowsGate() {
        assertEquals("Install Health Connect", WelcomeAction.of(Gate.NO_HEALTH_CONNECT).label)
        assertEquals("Update Health Connect", WelcomeAction.of(Gate.UPDATE_HEALTH_CONNECT).label)
        assertEquals("Connect Health Connect", WelcomeAction.of(Gate.NEEDS_PERMISSION).label)
        assertEquals("Connect Health Connect", WelcomeAction.of(Gate.READY).label) // replay: re-asks (instant when granted), then continues
    }

    @Test fun computeAgeFromDobEdgeCases() {
        val today = java.time.LocalDate.of(2026, 12, 2)
        // birthday already passed this year
        assertEquals(28, UserProfile.computeAge(java.time.LocalDate.of(1998, 5, 12), today))
        // birthday is tomorrow
        assertEquals(27, UserProfile.computeAge(java.time.LocalDate.of(1998, 12, 3), today))
        // birthday is today
        assertEquals(28, UserProfile.computeAge(java.time.LocalDate.of(1998, 12, 2), today))
        // leap-year birthday (Feb 29, 2000 -> 26 on Dec 2, 2026)
        assertEquals(26, UserProfile.computeAge(java.time.LocalDate.of(2000, 2, 29), today))
        // clamps to 13..100
        assertEquals(13, UserProfile.computeAge(java.time.LocalDate.of(2020, 1, 1), today))
        assertEquals(100, UserProfile.computeAge(java.time.LocalDate.of(1900, 1, 1), today))
    }

    @Test fun motionCurvesAreMonotonicAndStaggered() {
        // each field starts later than the one before, all settle by t = 1
        for (i in 0..5) { assertEquals(0f, OnboardMotionSpec.fieldIn(0f, i), 1e-6f); assertEquals(1f, OnboardMotionSpec.fieldIn(1f, i), 1e-6f) }
        assertTrue(OnboardMotionSpec.fieldIn(0.3f, 0) > OnboardMotionSpec.fieldIn(0.3f, 3))
        var last = 0f
        for (k in 0..100) { val v = OnboardMotionSpec.fieldIn(k / 100f, 2); assertTrue(v + 1e-6f >= last); last = v }
        assertEquals(1f, OnboardMotionSpec.letterOut(1f, 3), 1e-6f)
        assertTrue(OnboardMotionSpec.letterOut(0.3f, 0) > OnboardMotionSpec.letterOut(0.3f, 3))
        // stagger inside the 40–60 ms the brief asks for
        assertTrue(OnboardMotionSpec.STAGGER in 40..60 && OnboardMotionSpec.LETTER_STAGGER in 40..60 && OnboardMotionSpec.OUT_STAGGER in 40..60)
    }

    @Test fun heartbeatLoops() {
        assertEquals(1f, Heartbeat.scale(0f), 1e-6f)
        val peak = (0..110).maxOf { Heartbeat.scale(it / 100f) }
        assertEquals(1.06f, peak, 0.002f)
        // 1.1 s period
        for (k in 0..20) assertEquals(Heartbeat.scale(k * 0.05f), Heartbeat.scale(k * 0.05f + 1.1f), 1e-4f)
        val (r0, a0) = Heartbeat.ring(0f); val (r1, a1) = Heartbeat.ring(0.7f)
        assertTrue(r1 > r0 && a1 < a0)
    }

    @Test fun devtoolsOffByDefault() {
        // unit tests build without -Ppulse.devtools: the public default must be false (no Developer section)
        if (System.getProperty("pulse.devtools") == null) assertFalse(com.deb.pulse.BuildConfig.DEVTOOLS)
    }
}
