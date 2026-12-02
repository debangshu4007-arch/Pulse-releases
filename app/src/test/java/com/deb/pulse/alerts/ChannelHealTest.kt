package com.deb.pulse.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.3.6 self-healing alert channels (pure decision logic). */
class ChannelHealTest {
    private val pkg = "com.deb.pulse"
    private val expected: Map<AlertCategory, String?> = AlertCategory.entries.associateWith { c -> AlertSounds.names[c]?.let { AlertSounds.uriString(pkg, it) } }
    private fun old(c: AlertCategory, gen: Int = 1, imp: Int = if (c == AlertCategory.DATA) 2 else 3, sound: String? = "android.resource://$pkg/${2131689472 + c.ordinal}") =
        ChannelSnap(ChannelHeal.id(c, gen), if (c == AlertCategory.DATA) "content://settings/system/notification_sound" else sound, imp)
    private fun fresh(c: AlertCategory, gen: Int) = ChannelSnap(ChannelHeal.id(c, gen), expected[c] ?: "content://settings/system/notification_sound", 3)

    @Test fun freshInstallCreatesFirstGeneration() {
        val p = ChannelHeal.plan(emptyList(), expected, null)
        AlertCategory.entries.forEach { assertEquals("pulse_alert_${it.id}_s2", p.ids[it]) }
        assertTrue(p.delete.isEmpty()); assertTrue(p.minted)
        assertTrue(p.create.none { it.blocked })
    }

    @Test fun upgradeFrom135ReplacesIntegerIdChannelsAndKeepsData() {
        val p = ChannelHeal.plan(AlertCategory.entries.map { old(it) }, expected, null)
        listOf(AlertCategory.NUDGES, AlertCategory.WIND_DOWN, AlertCategory.READINESS, AlertCategory.WINS).forEach {
            assertEquals("pulse_alert_${it.id}_s2", p.ids[it]); assertTrue("pulse_alert_${it.id}_s1" in p.delete)
        }
        assertEquals("pulse_alert_data_s1", p.ids[AlertCategory.DATA])   // no custom sound: nothing to heal
        assertFalse("pulse_alert_data_s1" in p.delete)
        assertTrue(p.minted)
    }

    @Test fun blockedChannelStaysBlocked() {
        val existing = AlertCategory.entries.map { if (it == AlertCategory.WINS) old(it, imp = 0) else old(it) }
        val p = ChannelHeal.plan(existing, expected, null)
        assertTrue(p.create.single { it.category == AlertCategory.WINS }.blocked)
        assertTrue(p.create.filter { it.category != AlertCategory.WINS }.none { it.blocked })
    }

    @Test fun matchingChannelsAreKeptNoChurn() {
        val existing = AlertCategory.entries.map { fresh(it, 2) }
        val p = ChannelHeal.plan(existing, expected, null)
        AlertCategory.entries.forEach { assertEquals("pulse_alert_${it.id}_s2", p.ids[it]) }
        assertTrue(p.delete.isEmpty()); assertFalse(p.minted)
    }

    @Test fun soundChangeBumpsGeneration() {
        val existing = AlertCategory.entries.map { fresh(it, 2) }
        val changed = expected + (AlertCategory.NUDGES to AlertSounds.uriString(pkg, "alert_nudge2"))
        val p = ChannelHeal.plan(existing, changed, ChannelHeal.key(expected))
        assertEquals("pulse_alert_nudges_s3", p.ids[AlertCategory.NUDGES])
        assertEquals(listOf("pulse_alert_nudges_s2"), p.delete)
        assertEquals("pulse_alert_wins_s2", p.ids[AlertCategory.WINS])
    }

    @Test fun rewrittenUriAfterMintIsTrustedNotLooped() {
        // an OEM that rewrites the stored URI must not make Pulse recreate (and reset) channels on every launch
        val existing = AlertCategory.entries.map { ChannelSnap(ChannelHeal.id(it, 2), "content://media/internal/audio/7", 3) }
        val p = ChannelHeal.plan(existing, expected, ChannelHeal.key(expected))
        assertFalse(p.minted); assertTrue(p.delete.isEmpty())
        val again = ChannelHeal.plan(existing, expected, null)
        assertTrue(again.minted)
    }

    @Test fun legacyAndDuplicateChannelsAreDeleted() {
        val existing = listOf(ChannelSnap("pulse_alert_nudges", null, 3), old(AlertCategory.NUDGES, 1), fresh(AlertCategory.NUDGES, 2)) +
            AlertCategory.entries.filter { it != AlertCategory.NUDGES }.map { fresh(it, 2) } + ChannelSnap("other_channel", null, 3)
        val p = ChannelHeal.plan(existing, expected, null)
        assertEquals("pulse_alert_nudges_s2", p.ids[AlertCategory.NUDGES])
        assertEquals(setOf("pulse_alert_nudges", "pulse_alert_nudges_s1"), p.delete.toSet())
        assertFalse(p.minted)
    }

    @Test fun parseAndMatch() {
        assertEquals("wind_down" to 4, ChannelHeal.parse("pulse_alert_wind_down_s4"))
        assertNull(ChannelHeal.parse("pulse_alert_nudges"))
        assertTrue(ChannelHeal.soundMatches("android.resource://p/raw/a/", "android.resource://p/raw/a"))
        assertFalse(ChannelHeal.soundMatches("android.resource://p/2131689472", "android.resource://p/raw/a"))
        assertFalse(ChannelHeal.soundMatches(null, "android.resource://p/raw/a"))
        assertTrue(ChannelHeal.soundMatches(null, null))
        assertEquals(ChannelHeal.key(expected), ChannelHeal.key(HashMap(expected)))
    }
}
