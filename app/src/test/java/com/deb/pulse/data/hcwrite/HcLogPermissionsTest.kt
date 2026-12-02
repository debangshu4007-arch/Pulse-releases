package com.deb.pulse.data.hcwrite

import com.deb.pulse.log.MetricKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HcLogPermissionsTest {
    private val ww = "android.permission.health.WRITE_WEIGHT"

    @Test fun localOnlyNeverAsks() {
        assertTrue(HcLogPermissions.toRequestOnSave(MetricKey.ECG, emptySet(), emptySet()).isEmpty())
        assertTrue(HcLogPermissions.toRequestOnSave(MetricKey.CHECKIN, emptySet(), emptySet()).isEmpty())
    }

    @Test fun firstSaveAsksForThatTypeOnly() {
        val ask = HcLogPermissions.toRequestOnSave(MetricKey.WATER, emptySet(), emptySet())
        assertEquals(setOf("android.permission.health.WRITE_HYDRATION", "android.permission.health.READ_HYDRATION"), ask)
        val w = HcLogPermissions.toRequestOnSave(MetricKey.WEIGHT, setOf("android.permission.health.READ_WEIGHT"), emptySet())
        assertTrue(ww in w && "android.permission.health.WRITE_BODY_FAT" in w)
        assertFalse("android.permission.health.READ_WEIGHT" in w)  // already granted
    }

    @Test fun askedOnceOrGrantedMeansNoPrompt() {
        assertTrue(HcLogPermissions.toRequestOnSave(MetricKey.WATER, emptySet(), setOf(MetricKey.WATER)).isEmpty())
        assertTrue(HcLogPermissions.toRequestOnSave(MetricKey.HEIGHT, setOf("android.permission.health.WRITE_HEIGHT"), emptySet()).isEmpty())
    }

    @Test fun canWriteAndUnlocked() {
        assertTrue(HcLogPermissions.canWrite(MetricKey.WEIGHT, setOf(ww)))
        assertFalse(HcLogPermissions.canWrite(MetricKey.WEIGHT, setOf("android.permission.health.WRITE_BODY_FAT")))
        assertFalse(HcLogPermissions.canWrite(MetricKey.ECG, setOf(ww)))
        assertEquals(setOf(MetricKey.WEIGHT, MetricKey.BODY_FAT),
            HcLogPermissions.metricsUnlockedBy(setOf(ww), setOf(ww, "android.permission.health.WRITE_BODY_FAT")))
    }

    @Test fun manifestDeclaresEveryLogPermission() {
        val f = listOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml")).first { it.exists() }
        val declared = Regex("android:name=\"(android\\.permission\\.health\\.[A-Z_]+)\"").findAll(f.readText()).map { it.groupValues[1] }.toSet()
        val missing = HcLogPermissions.ALL - declared
        assertTrue("missing in manifest: $missing", missing.isEmpty())
    }
}
