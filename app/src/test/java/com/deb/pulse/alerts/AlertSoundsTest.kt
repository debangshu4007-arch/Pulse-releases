package com.deb.pulse.alerts

import com.deb.pulse.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.3.0 custom alert sounds: Deb's four picks are mapped, Data keeps the system sound. 1.3.6: URIs by name, ids by generation. */
class AlertSoundsTest {
    @Test fun picksAreMappedAndDataKeepsDefault() {
        assertEquals(R.raw.alert_nudge, AlertSounds.raw[AlertCategory.NUDGES])
        assertEquals(R.raw.alert_winddown, AlertSounds.raw[AlertCategory.WIND_DOWN])
        assertEquals(R.raw.alert_readiness, AlertSounds.raw[AlertCategory.READINESS])
        assertEquals(R.raw.alert_win, AlertSounds.raw[AlertCategory.WINS])
        assertFalse(AlertCategory.DATA in AlertSounds.raw)
        assertEquals(AlertSounds.raw.keys, AlertSounds.names.keys)
    }

    @Test fun uriIsByNameNotByIntegerId() {
        val u = AlertSounds.uriString("com.deb.pulse", "alert_nudge")
        assertEquals("android.resource://com.deb.pulse/raw/alert_nudge", u)
        assertFalse(u.substringAfterLast('/').all { it.isDigit() })
        AlertSounds.names.values.forEach { assertTrue(it.startsWith("alert_")) }
    }

    @Test fun channelIdsCarryTheGeneration() {
        AlertCategory.entries.forEach { assertEquals("pulse_alert_${it.id}_s${ChannelHeal.MIN_GEN}", AlertNotifier.channelId(it)) }
        assertEquals(AlertCategory.entries.size, AlertCategory.entries.map { AlertNotifier.channelId(it) }.toSet().size)
        assertTrue(ChannelHeal.MIN_GEN >= 2)
    }
}
