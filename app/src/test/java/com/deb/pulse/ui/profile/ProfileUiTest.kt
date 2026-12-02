package com.deb.pulse.ui.profile

import com.deb.pulse.score.Sex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.3.2 Profile (Deb 1 Nov #9): avatar initials, Settings row summary, route aliases. */
class ProfileUiTest {
    @Test fun initials() {
        assertEquals("DS", ProfileInitials.of("Debangshu Singh"))
        assertEquals("DS", ProfileInitials.of("  debangshu  kumar   singh "))
        assertEquals("D", ProfileInitials.of("Deb"))
        assertEquals("Y", ProfileInitials.of("", "you@example.com"))
        assertEquals("?", ProfileInitials.of(null, null))
        assertEquals("A", ProfileInitials.of("🙂 Amrita"))
    }

    @Test fun summary() {
        assertEquals("24 yrs · male · 65 kg", ProfileInitials.summary(24, Sex.MALE, 65.0))
        assertEquals("31 yrs · female", ProfileInitials.summary(31, Sex.FEMALE, null))
    }

    @Test fun oldPlacesStillOpenProfile() {
        assertTrue(ProfileRoutes.isProfile("profile"))
        listOf("settings:profile", "settings:account", "injuries", "settings:injuries").forEach { assertTrue(it, ProfileRoutes.isProfile(it)) }
        assertFalse(ProfileRoutes.isProfile("settings"))
        assertFalse(ProfileRoutes.isProfile("datacheck"))
    }
}
