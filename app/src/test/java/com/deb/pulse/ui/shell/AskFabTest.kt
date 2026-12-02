package com.deb.pulse.ui.shell

import com.deb.pulse.log.BmiInputs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AskFabTest {
    @Test fun visibleOnTabsOnly() {
        assertTrue(AskFab.visible(null, overlay = false, imeVisible = false))
        listOf("workout", "meditation", "meditation:start:calm", "log:meal-photo", "chat", "detail:SLEEP|x", "finish").forEach {
            assertFalse(it, AskFab.visible(it, overlay = false, imeVisible = false))
        }
        assertFalse(AskFab.visible(null, overlay = true, imeVisible = false))   // quick-log sheet / resume prompt
        assertFalse(AskFab.visible(null, overlay = false, imeVisible = true))   // keyboard up
    }

    @Test fun blinksBrieflyAndDoubleBlinksEveryThirdCycle() {
        assertEquals(0.12f, AskFab.eyeOpen(0), 0f)
        assertEquals(1f, AskFab.eyeOpen(500), 0f)
        assertEquals(0.12f, AskFab.eyeOpen(4200 + 60), 0f)
        assertEquals(1f, AskFab.eyeOpen(4200 + 250), 0f)          // 2nd cycle: single blink
        assertEquals(0.12f, AskFab.eyeOpen(8400 + 250), 0f)       // 3rd cycle: double blink
        val open = (0 until 12600 step 10).count { AskFab.eyeOpen(it.toLong()) == 1f }
        assertTrue("eyes open >95% of the time", open > 1260 * 0.95)
    }

    @Test fun heightNoteSaysWhereItCameFrom() {
        assertEquals("For BMI", ProfileHeightText.note(null))
        assertEquals("For BMI · entered by you", ProfileHeightText.note(BmiInputs.Reading(178.0, 1, BmiInputs.Source.PROFILE)))
        assertEquals("For BMI · from Health Connect · EufyLife", ProfileHeightText.note(BmiInputs.Reading(178.0, 1, BmiInputs.Source.HEALTH_CONNECT, "EufyLife")))
    }
}
