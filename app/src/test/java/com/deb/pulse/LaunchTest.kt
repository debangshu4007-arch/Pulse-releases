package com.deb.pulse

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeFalse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * v0.8.1 launch-crash regression: start the real MainActivity (debug variant, PulseApp as the Application) over the
 * state a v0.7.0 install leaves behind (local account, demo data on, the single legacy OpenCode key/model in the
 * coach prefs, an existing v1 Room database) and run it through first composition and a few seconds of frames.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp")
class LaunchTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Before fun setUp() {
        com.deb.pulse.ui.fx.FxClock.enabled = false
        com.deb.pulse.train.data.RestTimer.skip()
        CrashLog.clear(app)
    }

    @After fun tearDown() { CrashLog.clear(app) }

    private fun seedV07() = runBlocking {
        com.deb.pulse.train.data.AccountStore(app).setProfile("Deb", 72.0)
        com.deb.pulse.train.data.AccountStore(app).setMode(com.deb.pulse.train.data.AccountMode.LOCAL)
        com.deb.pulse.data.Stores(app).setDemo(true)
        // v0.7 coach storage (schema 1): one key under ct/iv (undecryptable here: no Keystore), model + custom
        app.getSharedPreferences("coach_vault", Context.MODE_PRIVATE).edit().putString("ct", "AAAA").putString("iv", "BBBB").commit()
        app.getSharedPreferences("coach_prefs", Context.MODE_PRIVATE).edit().putString("model", "glm-5.3-flash").putString("custom", "").commit()
        // existing v1 databases from 0.7 (schemas unchanged in 0.8)
        com.deb.pulse.train.data.TrainDb.get(app).openHelper.writableDatabase.version.let { assertEquals(1, it) }
    }

    @Test fun launchesOverV07State() {
        // Room needs Robolectric's SQLite (sqlite4java / nativeruntime), which ships no linux-arm64 library. On the
        // arm64 build sandbox run this under the x86-64 JDK: -Ppulse.x64java=<work/tools/x64home/bin/java>.
        assumeFalse("no SQLite native lib for linux-aarch64; run with -Ppulse.x64java",
            System.getProperty("os.arch") == "aarch64" && System.getProperty("os.name").orEmpty().startsWith("Linux"))
        // On a device androidx-startup's InitializationProvider runs WorkManagerInitializer (it is in the merged
        // manifest); Robolectric does not run that provider, so initialise WorkManager the same default way here.
        // (Only in this test: WorkManager opens its Room DB in the background, which needs the SQLite native lib.)
        runCatching { androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build()) }
        seedV07()
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        repeat(8) { shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(500)) }
        val a = c.get()
        assertFalse("activity finished", a.isFinishing)
        assertNotNull(a.window.decorView)
        assertTrue("no crash written", !CrashLog.file(app).exists())
        // coach migration ran (schema 2, key moved per provider)
        val prefs = app.getSharedPreferences("coach_prefs", Context.MODE_PRIVATE)
        repeat(20) { if (prefs.getString("schema", null) == null) { Thread.sleep(100); shadowOf(android.os.Looper.getMainLooper()).idle() } }
        assertEquals("2", prefs.getString("schema", null))
        c.pause().stop().destroy()
    }

    @Test fun crashLastTimeScreen() {
        CrashLog.file(app).writeText("java.lang.IllegalStateException: boom\n\tat com.deb.pulse.Fake.x(Fake.kt:1)")
        val c = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(android.os.Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertFalse(c.get().isFinishing)
        assertTrue(CrashLog.file(app).exists())
        c.pause().stop().destroy()
    }

    @Test fun handlerWritesReport() {
        CrashLog.write(app, Thread.currentThread(), RuntimeException("x", IllegalStateException("filament engine")))
        val r = CrashLog.read(app)!!
        assertTrue(r.contains("RuntimeException") && r.contains("Pulse "))
        assertTrue(com.deb.pulse.ui.body.BodyAssets.prefs(app).getBoolean(com.deb.pulse.ui.body.BodyAssets.GL_BROKEN, false))
    }
}
