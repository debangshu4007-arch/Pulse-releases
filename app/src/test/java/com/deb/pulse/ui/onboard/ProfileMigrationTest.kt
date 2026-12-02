package com.deb.pulse.ui.onboard

import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.data.Stores
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** v1.3.3: the stored profile from 1.3.2 (age + MALE/FEMALE, no name) reads unchanged; name and OTHER round-trip. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ProfileMigrationTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test fun v132PrefsReadUnchanged() = runBlocking {
        // what 1.3.2 wrote: age + sex only (a null name writes no display_name key)
        Stores(app).saveProfile(UserProfile(34, Sex.FEMALE))
        val p = Stores(app).currentSettings().profile
        assertEquals(34, p.age); assertEquals(Sex.FEMALE, p.sex); assertNull(p.name)
        assertEquals("Account Name", p.displayName("Account Name"))
    }

    @Test fun nameAndOtherRoundTrip() = runBlocking {
        val s = Stores(app)
        s.saveProfile(UserProfile(27, Sex.OTHER, 480.0, " Deb "))
        val p = Stores(app).currentSettings().profile
        assertEquals(27, p.age); assertEquals(Sex.OTHER, p.sex); assertEquals("Deb", p.name); assertEquals(480.0, p.sleepNeedOverrideMin!!, 1e-9)
        // a save without a name (Settings → sleep need) keeps the name
        s.saveProfile(p.copy(sleepNeedOverrideMin = null, name = null))
        assertEquals("Deb", Stores(app).currentSettings().profile.name)
        // clearing the name (blank) removes it again → back to the account name
        s.saveProfile(p.copy(name = ""))
        assertNull(Stores(app).currentSettings().profile.name)
    }

    @Test fun trainRepositorySavesTheNameEverywhere() = runBlocking {
        // TrainRepository opens Room (no linux-aarch64 SQLite in Robolectric): runs under -Ppulse.x64java, like LaunchTest
        org.junit.Assume.assumeFalse(System.getProperty("os.arch") == "aarch64" && System.getProperty("os.name").orEmpty().startsWith("Linux"))
        val repo = com.deb.pulse.train.data.TrainRepository.get(app)
        repo.saveProfile("Deb", 29, Sex.OTHER, null)
        assertEquals("Deb", Stores(app).currentSettings().profile.name)
        assertEquals(Sex.OTHER, Stores(app).currentSettings().profile.sex)
        assertEquals("Deb", com.deb.pulse.train.data.AccountStore(app).current().name)
        assertEquals("OTHER", repo.profile().sex)
    }
}
