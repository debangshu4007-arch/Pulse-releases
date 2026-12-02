package com.deb.pulse.alerts

import android.app.NotificationChannel
import android.app.NotificationManager
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 1.3.6 on a real (Robolectric) resource table + NotificationManager: by-name URIs resolve, 1.3.5 channels heal once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AlertChannelsRoboTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val nm get() = app.getSystemService(NotificationManager::class.java)

    @Test fun uriByNameResolvesToTheSameRawResource() {
        AlertSounds.raw.forEach { (c, id) ->
            val u = AlertSounds.uriString(app, c)!!
            assertEquals("android.resource://${app.packageName}/raw/${AlertSounds.names[c]}", u)
            val seg = Uri.parse(u).pathSegments
            assertEquals(id, app.resources.getIdentifier(seg[1], seg[0], app.packageName))
        }
        assertNull(AlertSounds.uriString(app, AlertCategory.DATA))
        assertTrue(app.resources.openRawResource(R.raw.alert_nudge).use { it.readBytes().size } > 1000)
    }

    @Test fun upgradeHealsOnceThenStable() {
        // what 1.3.5 left behind: _s1 channels with integer-id sounds, Wins blocked by the user
        AlertCategory.entries.forEach { c ->
            nm.createNotificationChannel(NotificationChannel("pulse_alert_${c.id}_s1", c.label, if (c == AlertCategory.WINS) 0 else 3).apply {
                AlertSounds.raw[c]?.let { setSound(Uri.parse("android.resource://${app.packageName}/$it"), null) }
            })
        }
        AlertNotifier.ensureChannels(app)
        val nudges = nm.getNotificationChannel(AlertNotifier.channelId(AlertCategory.NUDGES))
        assertNotNull(nudges)
        assertEquals("pulse_alert_nudges_s2", nudges.id)
        assertEquals(AlertSounds.uriString(app, AlertCategory.NUDGES), nudges.sound.toString())
        assertNull(nm.getNotificationChannel("pulse_alert_nudges_s1"))
        assertEquals(0, nm.getNotificationChannel(AlertNotifier.channelId(AlertCategory.WINS)).importance)
        val after = nm.notificationChannels.map { it.id }.toSet()
        AlertNotifier.ensureChannels(app)
        assertEquals(after, nm.notificationChannels.map { it.id }.toSet())
        assertFalse(after.any { it.endsWith("_s3") })
        val st = AlertNotifier.channelState(app, AlertCategory.NUDGES)!!
        assertTrue(st.hasSound); assertEquals(3, st.importance)
    }
}
