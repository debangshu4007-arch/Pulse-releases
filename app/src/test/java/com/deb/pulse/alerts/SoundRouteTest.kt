package com.deb.pulse.alerts

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.3.7-dev: when Pulse plays the alert sound itself (and posts silently) vs leaving it to the channel. */
class SoundRouteTest {
    private val uri = "android.resource://com.deb.pulse/raw/alert_nudge"
    private fun inp(has: Boolean = true, on: Boolean = true, xiaomi: Boolean = true, sound: String? = uri, imp: Int? = 3, bypass: Boolean = false,
                    enabled: Boolean = true, filter: Int = 1, ringer: Int = 2) =
        SoundRoute.Input(has, on, xiaomi, sound, imp, bypass, enabled, filter, ringer)

    @Test fun xiaomiAlwaysPlaysThroughPulseWhenAllowed() {
        val d = SoundRoute.decide(inp())
        assertTrue(d.playSelf); assertTrue(d.silentPost); assertEquals(SoundRoute.Why.PLAY, d.why)
        assertTrue(SoundRoute.decide(inp(sound = null)).playSelf)
        assertTrue(SoundRoute.decide(inp(imp = 4)).playSelf)
        assertTrue("unreadable channel counts as default", SoundRoute.decide(inp(imp = null)).playSelf)
    }

    @Test fun elsewhereOnlyWhenChannelHasNoSound() {
        val works = SoundRoute.decide(inp(xiaomi = false))
        assertFalse(works.playSelf); assertFalse(works.silentPost); assertEquals(SoundRoute.Why.CHANNEL_WORKS, works.why)
        assertTrue(SoundRoute.decide(inp(xiaomi = false, sound = null)).playSelf)
    }

    @Test fun toggleOffLeavesItToTheChannel() {
        assertEquals(SoundRoute.Why.OFF, SoundRoute.decide(inp(on = false)).why)
        assertFalse(SoundRoute.decide(inp(on = false, sound = null)).silentPost)
    }

    @Test fun dataHasNoPulseSound() = assertEquals(SoundRoute.Why.NO_PULSE_SOUND, SoundRoute.decide(inp(has = false)).why)

    @Test fun respectsPhoneState() {
        assertEquals(SoundRoute.Why.NOTIFS_OFF, SoundRoute.decide(inp(enabled = false)).why)
        assertEquals(SoundRoute.Why.CHANNEL_QUIET, SoundRoute.decide(inp(imp = 2)).why)
        assertEquals(SoundRoute.Why.CHANNEL_QUIET, SoundRoute.decide(inp(imp = 0)).why)
        assertEquals(SoundRoute.Why.DND, SoundRoute.decide(inp(filter = 2)).why)
        assertEquals(SoundRoute.Why.DND, SoundRoute.decide(inp(filter = 3)).why)
        assertTrue("channel that bypasses DND still plays", SoundRoute.decide(inp(filter = 2, bypass = true)).playSelf)
        assertEquals(SoundRoute.Why.RINGER, SoundRoute.decide(inp(ringer = 1)).why)
        assertEquals(SoundRoute.Why.RINGER, SoundRoute.decide(inp(ringer = 0)).why)
        // never silenced and not played: when Pulse doesn't play, the post keeps the channel's own sound
        listOf(inp(enabled = false), inp(imp = 2), inp(filter = 2), inp(ringer = 0)).forEach { assertFalse(SoundRoute.decide(it).silentPost) }
    }

    @Test fun defaultOnOnlyOnXiaomi() { assertTrue(SoundRoute.defaultOn(true)); assertFalse(SoundRoute.defaultOn(false)) }

    @Test fun diagnosticsFormat() {
        val t = AlertDiagnostics.format(AlertDiagnostics.Diag(
            app = "1.3.7-dev", manufacturer = "Xiaomi", brand = "Redmi", model = "23090RA98I", android = "14", sdk = 34, miui = "V816", hyperOs = "OS1.0.5.0",
            notificationsEnabled = true, interruptionFilter = 1, ringerMode = 2, notifVolume = 5, notifMax = 15, throughPulse = true, throughPulseSet = false,
            xiaomi = true, expected = mapOf("nudges" to uri, "data" to null),
            channels = listOf(AlertDiagnostics.Chan("pulse_alert_nudges_s2", 3, uri, 5, false, false, -1000, "ok"),
                AlertDiagnostics.Chan("pulse_alert_wins_s2", 0, null, null, null, null, null, "blocked"),
                AlertDiagnostics.Chan("pulse_alert_data_s9", null, null, null, null, null, null, "null")),
            lastSound = "nudges:play", lastPlay = "pulse played nudges"))
        assertTrue(t, t.startsWith("Pulse alert diagnostics"))
        listOf("app=1.3.7-dev", "device=Xiaomi/Redmi 23090RA98I", "android=14 (sdk 34)", "hyperos=OS1.0.5.0", "miui=V816",
            "interruptionFilter=ALL(1)", "ringer=NORMAL(2)", "notifVolume=5/15", "playThroughPulse=true (default)", "lastPlay=pulse played nudges",
            "data=system", "- pulse_alert_nudges_s2 [ok] imp=DEFAULT(3) sound=$uri usage=NOTIFICATION(5) vib=false bypassDnd=false lock=NO_OVERRIDE",
            "- pulse_alert_wins_s2 [blocked] imp=NONE(0) sound=null", "- pulse_alert_data_s9 [null] imp=?").forEach { assertTrue(it, t.contains(it)) }
    }
}
