package com.deb.pulse.render

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.fx.FxClock
import org.junit.Assume
import org.junit.Before
import org.junit.Rule
import java.io.File

/**
 * Design renders for the v0.5 critic loop (design/screens-v0.5). Runs only with -Ppulse.render (Robolectric native
 * graphics; on the arm64 sandbox inside an x86-64 JVM under qemu). The test clock is driven by hand, so animated
 * parts can be captured at chosen times (frames).
 */
abstract class RenderBase {
    @get:Rule(order = 0) val registerHost = org.junit.rules.TestRule { base, _ ->
        object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                val a = ApplicationProvider.getApplicationContext<android.app.Application>()
                org.robolectric.Shadows.shadowOf(a.packageManager).addActivityIfNotPresent(android.content.ComponentName(a, ComponentActivity::class.java))
                base.evaluate()
            }
        }
    }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<ComponentActivity>()

    protected val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val dir get() = renderRoot

    /** Output folder. With -Dpulse.renderSplit (integrator final renders) each class writes into its area sub-folder. */
    protected val renderRoot: File get() {
        val base = File(System.getProperty("pulse.renderDir") ?: "build/renders")
        val d = if (System.getProperty("pulse.renderSplit") != null) File(base, renderArea(this::class.java.simpleName)) else base
        return d.also { it.mkdirs() }
    }

    @Before fun only() {
        Assume.assumeTrue(System.getProperty("pulse.render") != null)
        FxClock.enabled = true
        FxClock.shadersAllowed = System.getProperty("pulse.noShader") == null
    }

    protected fun show(content: @Composable () -> Unit) {
        rule.mainClock.autoAdvance = false
        rule.setContent { PulseTheme { content() } }
        rule.mainClock.advanceTimeBy(64)
    }

    /** Advances the test clock by [ms] and saves the window as <name>.png. */
    protected fun shot(name: String, ms: Long = 1200) {
        rule.mainClock.advanceTimeBy(ms)
        var bmp: Bitmap? = null
        rule.runOnUiThread {
            val root = rule.activity.window.decorView
            val b = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(android.graphics.Canvas(b)); bmp = b
        }
        File(dir, name + (if (FxClock.shadersAllowed) "" else "-fallback") + ".png").outputStream().use { bmp!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

/** Integrator final-render area per render class (design/screens-v1.0/final/<area>/). */
internal fun renderArea(cls: String): String = when (cls) {
    "V10bTodayRender" -> "today"
    "V10RenderTodayEdit" -> "today-customize"
    "V10InsightsRender" -> "details-regularity"
    "V10BTrainRender" -> "train"
    "V10bMedLogRender" -> "meditation-logs"
    "V10bSettingsRender" -> "settings"
    "V10ThemeRender" -> "theme"
    "V10FoundationRender" -> "components"
    "V10RenderMealFix", "V10BRenderMeal" -> "meal"
    "V10RenderFixes" -> "fixes"
    else -> cls
}
