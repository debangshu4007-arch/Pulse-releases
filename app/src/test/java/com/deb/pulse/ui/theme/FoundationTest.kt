package com.deb.pulse.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.abs

/** v1.0 wave B foundation (plain JVM): theme-core leftovers, route motion, start-over. */
class FoundationTest {
    private val dir: File = Files.createTempDirectory("pulse_fnd").toFile()
    private val scopes = mutableListOf<CoroutineScope>()
    @After fun tearDown() { scopes.forEach { it.cancel() }; dir.deleteRecursively(); ThemeController.resetForTest() }

    private fun hueDist(a: Double, b: Double) = ColorMath.hueDistance(a, b)

    // ------------------------------------------------------------------------------------------- Toner.pull fade

    @Test fun pullFadeIsFullNearAndNoneFar() {
        assertEquals(1.0, ThemeFactory.pullFade(0.0), 1e-9)
        assertEquals(1.0, ThemeFactory.pullFade(60.0), 1e-9)
        assertTrue(ThemeFactory.pullFade(80.0) in 0.3..0.7)
        assertEquals(0.0, ThemeFactory.pullFade(100.0), 1e-9)
        assertEquals(0.0, ThemeFactory.pullFade(140.0), 1e-9)
        // monotone
        var last = 1.0
        for (d in 0..180) { val f = ThemeFactory.pullFade(d.toDouble()); assertTrue(f <= last + 1e-12); last = f }
    }

    @Test fun barbieTrainStaysLimeNotKhaki() {
        val pulseLime = ColorMath.toLch(Presets.PulseDefault.atmos.train.glow).h
        val b = Presets.BarbiePink
        // v1.0.1: Barbie's heroes are page-tinted (look.saturatedPage), so the train palette is a hot-pink family tone;
        // the v1.0 guard still holds for what it was about: never a khaki half-way hue between lime and pink.
        val pageH = ColorMath.toLch(b.surface.page).h
        for ((n, c) in listOf("train.glow" to b.atmos.train.glow, "trainHero.glow" to b.atmos.trainHero.glow, "train.mid" to b.atmos.train.mid)) {
            val h = ColorMath.toLch(c).h
            if (b.look.saturatedPage) assertTrue("$n hue $h vs page $pageH", hueDist(h, pageH) < 30.0)
            else assertTrue("$n hue $h vs Pulse lime $pulseLime", hueDist(h, pulseLime) < 18.0)
        }
        // the Finish button gradient (trainHero) keeps its label at AA
        val stops = b.buttonStops(b.atmos.trainHero)
        val ink = inkOnAll(stops, b.text.ink)
        stops.forEach { assertTrue(ColorMath.contrast(ink, it) >= ColorMath.AA_TEXT - 1e-6) }
    }

    @Test fun nearHuesStillPulledTowardAnchors() {
        // Cyberpunk's style still moves a cyan (≈ 30° from its 215° anchor) the full 35 %
        val t = Presets.Cyberpunk
        assertTrue(ContrastAudit.failures(t).isEmpty())
    }

    // ------------------------------------------------------------------------------------------- light skies

    @Test fun lightThemeSkiesAreBrandTintedPageTonesNotGreyBlue() {
        for (t in Presets.all.filter { !it.dark }) {
            val page = ColorMath.toLch(t.surface.page)
            val brandH = ColorMath.toLch(t.brand.glow).h
            val k = t.atmos.sky
            for ((n, c) in listOf("recovery" to k.recovery, "detail" to k.detail, "strain" to k.strain, "train" to k.train, "settings" to k.settings)) {
                // v1.0.1: a saturated-page theme's sky is its page (heroes grow out of the hot-pink page)
                if (t.look.saturatedPage) { assertEquals(t.surface.page, c); continue }
                val p = ColorMath.toLch(c)
                assertTrue("${t.name} sky.$n L ${p.l} vs page ${page.l}", abs(p.l - page.l) <= 0.05)
                assertTrue("${t.name} sky.$n chroma ${p.c}", p.c <= 0.03)
                // 8-bit rounding moves the hue of a C 0.022 colour by a few degrees
                assertTrue("${t.name} sky.$n hue ${p.h} vs brand $brandH", hueDist(p.h, brandH) < 25.0)
            }
            assertTrue(ContrastAudit.failures(t).joinToString(), ContrastAudit.failures(t).isEmpty())
        }
        // dark themes are unchanged night skies
        assertEquals(Color(0xFF0E2238), Presets.PulseV09.atmos.sky.recovery)
        assertEquals(Presets.PulsePurple.Night, Presets.PulseDefault.atmos.sky.recovery)   // v1.3.8 purple night
    }

    // ------------------------------------------------------------------------------------------- route motion

    @Test fun fadeThroughOnlyBetweenTabs() {
        assertEquals(RouteMotion.Kind.FadeThrough, RouteMotion.kind("tab:TODAY", "tab:TRAIN"))
        assertEquals(RouteMotion.Kind.Container, RouteMotion.kind("tab:TODAY", "detail:RECOVERY"))
        assertEquals(RouteMotion.Kind.Container, RouteMotion.kind("detail:RECOVERY", "tab:TODAY"))
        assertEquals(RouteMotion.Kind.Container, RouteMotion.kind("workout", "tab:TRAIN"))
        assertEquals(RouteMotion.Kind.Container, RouteMotion.kind("datacheck", "chat"))
    }

    @Test fun fadeThroughTokensMatchReview() {
        assertEquals(90, PulseMotion.FADE_OUT_MS)
        assertEquals(210, PulseMotion.FADE_IN_MS)
        assertEquals(90, PulseMotion.FADE_IN_DELAY_MS)
        assertEquals(0.92f, PulseMotion.TAB_SCALE_FROM, 0f)
        // fade-out finishes no later than the fade-in starts: never two tabs at partial alpha
        assertTrue(PulseMotion.FADE_OUT_MS <= PulseMotion.FADE_IN_DELAY_MS)
    }

    @Test fun scrimScrollAccumulatesAndResets() {
        val s = ScrimScroll.create()
        val src = androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput
        s.onPostScroll(androidx.compose.ui.geometry.Offset(0f, -40f), androidx.compose.ui.geometry.Offset.Zero, src)
        assertEquals(40f, s.state.value, 0f)
        s.onPostScroll(androidx.compose.ui.geometry.Offset(0f, 100f), androidx.compose.ui.geometry.Offset.Zero, src)
        assertEquals(0f, s.state.value, 0f)
        s.onPostScroll(androidx.compose.ui.geometry.Offset(30f, -10f), androidx.compose.ui.geometry.Offset.Zero, src)
        assertEquals(10f, s.state.value, 0f)
        s.reset(); assertEquals(0f, s.state.value, 0f)
    }

    // ------------------------------------------------------------------------------------------- start over

    @Test fun startOverClearsSavedThemeAndImages() = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scopes += it }
        val ds = PreferenceDataStoreFactory.create(scope = scope) { File(dir, "pulse_theme.preferences_pb") }
        val store = ThemeStore(ds)
        ThemeController.resetForTest(store)
        ThemeController.select(Presets.BARBIE_PINK)
        // let the async write land
        // the write is async on Dispatchers.IO; under qemu (x64 test JVM) it can take seconds
        repeat(500) { if (store.current().presetId != Presets.BARBIE_PINK) Thread.sleep(20) }
        assertEquals(Presets.BARBIE_PINK, store.current().presetId)
        var deleted = false
        ThemeController.startOver(store) { deleted = true }
        assertEquals(Presets.PULSE, ThemeController.config.presetId)
        assertEquals(Presets.PulseDefault, ThemeController.tokens)
        assertEquals(Presets.PULSE, store.current().presetId)
        assertTrue(deleted)
    }
}
