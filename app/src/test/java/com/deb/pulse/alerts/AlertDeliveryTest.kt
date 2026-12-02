package com.deb.pulse.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.3.6: Xiaomi / Redmi / POCO detection and the silent-test hint. */
class AlertDeliveryTest {
    @Test fun xiaomiFamilyDetected() {
        listOf("Xiaomi", "xiaomi", "XIAOMI", "Redmi", "POCO", " poco ").forEach { assertTrue(it, OemDelivery.isXiaomi(it)) }
        assertTrue(OemDelivery.isXiaomi("unknown", "Redmi"))
        listOf("Google", "samsung", "OnePlus", "", null).forEach { assertFalse("$it", OemDelivery.isXiaomi(it, "google")) }
        assertFalse(OemDelivery.isXiaomi(null, null))
    }

    private fun st(ch: SoundCheck.Channel? = SoundCheck.Channel(3, true), dnd: Boolean = false, silent: Boolean = false, vol0: Boolean = false) =
        SoundCheck.State(ch, dnd, silent, vol0)

    @Test fun silentHint() {
        assertNull(SoundCheck.hint(st()))
        assertNull(SoundCheck.hint(st(SoundCheck.Channel(4, true))))
        assertNull(SoundCheck.hint(st(ch = null)))
        assertTrue(SoundCheck.hint(st(SoundCheck.Channel(0, true)))!!.contains("blocked"))
        assertTrue(SoundCheck.hint(st(SoundCheck.Channel(2, true)))!!.contains("silent"))
        assertTrue(SoundCheck.hint(st(SoundCheck.Channel(3, false)))!!.contains("no sound"))
        assertTrue(SoundCheck.hint(st(dnd = true))!!.contains("Do Not Disturb"))
        assertTrue(SoundCheck.hint(st(silent = true))!!.contains("silent or vibrate"))
        assertTrue(SoundCheck.hint(st(vol0 = true))!!.contains("volume"))
        // channel problems win over phone-wide ones
        assertEquals(SoundCheck.hint(st(SoundCheck.Channel(2, true))), SoundCheck.hint(st(SoundCheck.Channel(2, true), dnd = true, silent = true)))
    }
}
