package com.deb.pulse.live

import android.media.AudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM tests for [LiveAudioRouting] loudspeaker vs headset selection. */
class LiveAudioRoutingTest {

    @Test fun picksSpeakerWhenOnlyEarpieceAndSpeakerAreAvailable() {
        val types = listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)
        assertEquals(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, LiveAudioRouting.pickCommunicationDeviceType(types))
        assertTrue(LiveAudioRouting.shouldEnableSpeakerphone(types))
    }

    @Test fun returnsNullWhenNoSpeakerOrExternalHeadsetExists() {
        assertNull(LiveAudioRouting.pickCommunicationDeviceType(listOf(AudioDeviceInfo.TYPE_BUILTIN_EARPIECE)))
    }

    @Test fun prefersExternalHeadsetOrEarbudsOverLoudspeaker() {
        val externalTypes = listOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_HEARING_AID,
        )
        for (ext in externalTypes) {
            val available = listOf(
                AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                ext,
            )
            assertEquals("ext=$ext", ext, LiveAudioRouting.pickCommunicationDeviceType(available))
            assertFalse("ext=$ext", LiveAudioRouting.shouldEnableSpeakerphone(available))
        }
        // Legacy A2DP-only output also avoids forcing the phone loudspeaker.
        assertFalse(
            LiveAudioRouting.shouldEnableSpeakerphone(
                listOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            )
        )
    }
}
