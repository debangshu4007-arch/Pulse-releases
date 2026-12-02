package com.deb.pulse.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.deb.pulse.ui.P
import com.deb.pulse.ui.fx.Atmo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.random.Random

/** v1.0 theme engine (plain JVM): Pulse identity, preset contrast, image-theme correction, codec, store, controller. */
class ThemeEngineTest {

    private val dir: File = Files.createTempDirectory("pulse_theme").toFile()
    private val scopes = mutableListOf<CoroutineScope>()
    @After fun tearDown() { scopes.forEach { it.cancel() }; dir.deleteRecursively(); ThemeController.resetForTest() }

    private fun report(t: PulseTokens): String = ContrastAudit.failures(t).joinToString("\n  ", prefix = "${t.name}:\n  ")

    // ------------------------------------------------------------------------------------------- colour maths

    @Test fun contrastMatchesWcagReferenceValues() {
        assertEquals(21.0, ColorMath.contrast(Color.Black, Color.White), 0.01)
        assertEquals(1.0, ColorMath.contrast(Color.White, Color.White), 0.001)
        assertEquals(4.48, ColorMath.contrast(Color(0xFF777777), Color.White), 0.02) // the classic "#777 just fails AA"
        assertEquals(4.54, ColorMath.contrast(Color(0xFF767676), Color.White), 0.02)
        // translucent foreground is composited first
        assertEquals(ColorMath.contrast(ColorMath.over(Color.White.copy(alpha = 0.5f), Color.Black), Color.Black),
            ColorMath.contrast(Color.White.copy(alpha = 0.5f), Color.Black), 1e-6)
    }

    @Test fun oklchRoundTripIsStable() {
        listOf(0xFF2BE38B, 0xFFE0218A, 0xFF0B2A3F, 0xFFFFD23F, 0xFF4C7DFF, 0xFF808080).forEach { v ->
            val c = Color(v)
            val back = ColorMath.fromLch(ColorMath.toLch(c))
            assertEquals(ColorMath.hex(c), ColorMath.hex(back))
        }
    }

    @Test fun ensureContrastOnlyMovesLightnessAndReachesTarget() {
        val bg = Color.White
        val fixed = ColorMath.ensureContrast(Color(0xFFFFD23F), bg, 4.5)
        assertTrue(ColorMath.contrast(fixed, bg) >= 4.5)
        assertTrue(ColorMath.hueDistance(ColorMath.toLch(fixed).h, ColorMath.toLch(Color(0xFFFFD23F)).h) < 12)
        // compliant colours are untouched
        assertEquals(Color(0xFF0B2A3F), ColorMath.ensureContrast(Color(0xFF0B2A3F), bg, 4.5))
        // dark surfaces push lighter
        val onDark = ColorMath.ensureContrast(Color(0xFF3B0A50), Color(0xFF0A0A0C), 4.5)
        assertTrue(ColorMath.luminance(onDark) > ColorMath.luminance(Color(0xFF3B0A50)))
        assertTrue(ColorMath.contrast(onDark, Color(0xFF0A0A0C)) >= 4.5)
    }

    // ------------------------------------------------------------------------------------------- Pulse identity

    @Test fun pulseDefaultIsTheV09Look() {
        // v1.3.8: the frozen v0.9 look lives on as PulseV09 (the base derived presets are toned from); the Pulse preset
        // itself is purple (PulsePurpleTest).
        val t = Presets.PulseV09
        assertEquals(P.Bg, t.surface.page); assertEquals(P.Tile, t.surface.tile); assertEquals(P.TileHi, t.surface.raised)
        assertEquals(P.Track, t.surface.track); assertEquals(P.Glass, t.glass.chip); assertEquals(P.Hair, t.glass.hairline)
        assertEquals(P.White, t.text.primary); assertEquals(P.Grey, t.text.secondary); assertEquals(P.DimGrey, t.text.tertiary)
        val h = t.hue
        assertEquals(listOf(P.Green, P.Lime, P.Yellow, P.Orange, P.Red, P.Cyan, P.Teal, P.Blue, P.Purple, P.Pink),
            listOf(h.green, h.lime, h.yellow, h.orange, h.red, h.cyan, h.teal, h.blue, h.purple, h.pink))
        assertEquals(P.Spectrum, h.spectrum); assertEquals(P.Meter, h.meter)
        val a = t.atmos
        assertEquals(Atmo.Recovery, a.recovery); assertEquals(Atmo.RecoveryMid, a.recoveryMid); assertEquals(Atmo.RecoveryLow, a.recoveryLow)
        assertEquals(Atmo.Strain, a.strain); assertEquals(Atmo.Sleep, a.sleep); assertEquals(Atmo.Train, a.train); assertEquals(Atmo.TrainHero, a.trainHero)
        assertEquals(Atmo.Dusk, a.dusk); assertEquals(Atmo.Graphite, a.graphite); assertEquals(Atmo.Sunset, a.sunset); assertEquals(Atmo.SunsetCard, a.sunsetCard)
        assertEquals(Atmo.SunsetCardStops, a.sunsetCardStops); assertEquals(Atmo.Rest, a.rest); assertEquals(Atmo.Age, a.age); assertEquals(Atmo.Xray, a.xray)
        assertEquals(Atmo.SunsetSky, a.sky.sunset)
        assertEquals(com.deb.pulse.ui.log.LogAtmo.Heart, a.heart); assertEquals(com.deb.pulse.ui.log.LogAtmo.Mind, a.mind)
        assertEquals(com.deb.pulse.ui.dash.cards.DashAtmo.Bp, a.bp); assertEquals(com.deb.pulse.ui.dash.cards.DashAtmo.Ecg, a.ecg)
        val m = com.deb.pulse.ui.med.MedTheme
        assertEquals(listOf(m.Calm, m.Focus, m.Sleep, m.Recovery, m.Box, m.Open, m.Home),
            listOf(a.medCalm, a.medFocus, a.medSleep, a.medRecovery, a.medBox, a.medOpen, a.medHome))
        assertEquals(com.deb.pulse.ui.fx.FigureLime, t.metric.figure)
        // byName / gradientStops behave like Atmo's
        listOf("Recovery", "Strain", "Sleep", "SunsetCard", "Xray", null, "nope").forEach { assertEquals(Atmo.byName(it), a.byName(it)) }
        assertEquals(Atmo.gradientStops(Atmo.SunsetCard), a.gradientStops(a.sunsetCard))
        assertEquals(null, a.gradientStops(a.sleep))
        assertEquals(Atmo.recoveryName(50), a.recoveryName(50))
    }

    @Test fun pulseLegacyContrastIsReportedNotEnforced() {
        // The v0.9 look predates the token audit (P.DimGrey labels, white numerals on the lime hero): documented only.
        println("Pulse (legacy) audit, ${ContrastAudit.failures(Presets.PulseDefault).size} known deviations:\n" + report(Presets.PulseDefault))
    }

    // ------------------------------------------------------------------------------------------- presets

    @Test fun everyPresetPassesTheContrastAudit() {
        Presets.all.filter { it.id != Presets.PULSE }.forEach { t ->
            val f = ContrastAudit.failures(t)
            assertTrue(report(t), f.isEmpty())
            // v1.0.1: a saturated-page theme (Barbie) drops the page from the accent surfaces (accents are checked on
            // tiles + cards there, hooks.md), so it has one accent surface fewer → a lower floor.
            val n = ContrastAudit.checks(t).size
            assertTrue("${t.name} has too few checks ($n)", n > if (t.look.saturatedPage) 200 else 250)
        }
    }

    @Test fun presetTextPairsMeetAa() {
        Presets.all.filter { it.id != Presets.PULSE }.forEach { t ->
            ContrastAudit.surfaces(t).forEach { (n, s) ->
                // AAA for primary; v1.0.1 saturated hot-pink page (Barbie, brief p3): AA on the page by design (#4A0B33 on #FF69B4 = 5.7:1, themes.md)
                val min = if (t.look.saturatedPage && n == "page") 4.5 else 7.0
                assertTrue("${t.name} primary/$n", ColorMath.contrast(t.text.primary, s) >= min)
                assertTrue("${t.name} secondary/$n", ColorMath.contrast(t.text.secondary, s) >= 4.5)
            }
        }
    }

    @Test fun presetsHaveTheRightBaseAndAreDistinct() {
        assertEquals(listOf(true, true, true, false, false, false), Presets.all.map { it.dark })
        assertEquals(Presets.all.size, Presets.all.map { it.surface.page }.toSet().size)
        assertEquals(Presets.all.size, Presets.all.map { it.brand.glow }.toSet().size)
        Presets.all.filter { !it.dark }.forEach { t ->
            // v1.0.1: a page-ink theme (Barbie) has a saturated page by design; its cards stay light
            if (t.look.pageInk == null && !t.look.saturatedPage) assertTrue("${t.name} page is light", ColorMath.luminance(t.surface.page) > 0.8)
            assertTrue("${t.name} tile is light", ColorMath.luminance(t.surface.tile) > 0.85)
            assertEquals(0f, t.atmos.vignette)
            assertEquals(t.surface.page, t.surface.fade)
        }
        Presets.all.filter { it.dark }.forEach { t -> assertTrue(ColorMath.luminance(t.surface.page) < 0.01) }
        Presets.ids.forEach { assertEquals(it, Presets.byId(it)!!.id) }
    }

    @Test fun statusPalettesKeepTheirMeaningInEveryTheme() {
        val ref = Presets.PulseV09   // v1.3.8: derived presets keep the v0.9 recovery family; Pulse itself is purple (brand, not status)
        Presets.all.forEach { t ->
            fun near(a: Color, b: Color, tol: Double) = ColorMath.hueDistance(ColorMath.toLch(a).h, ColorMath.toLch(b).h) < tol
            // v1.0.1: page-ink themes tint every hero with the page (Barbie hot pink); status still reads through the status tokens
            if (t.look.pageInk == null && !t.look.saturatedPage && t.id != Presets.PULSE) {
                assertTrue("${t.name} recovery", near(t.atmos.recovery.mid, ref.atmos.recovery.mid, 20.0))
                assertTrue("${t.name} recoveryLow", near(t.atmos.recoveryLow.mid, ref.atmos.recoveryLow.mid, 20.0))
            }
            assertTrue("${t.name} success green", near(t.status.success, ref.hue.green, 30.0))
            assertTrue("${t.name} error red", near(t.status.error, ref.hue.red, 30.0))
            // red must not read as the Barbie pink: keep them apart
            assertTrue("${t.name} red vs pink", ColorMath.hueDistance(ColorMath.toLch(t.hue.red).h, ColorMath.toLch(t.hue.pink).h) > 20)
        }
    }

    @Test fun barbieIsClassicPinkWithBerryText() {
        val b = Presets.BarbiePink
        val pink = ColorMath.toLch(b.brand.glow)
        assertTrue(ColorMath.hueDistance(pink.h, ColorMath.toLch(Color(0xFFE0218A)).h) < 8)
        val txt = ColorMath.toLch(b.text.primary)
        assertTrue(txt.l < 0.35 && ColorMath.hueDistance(txt.h, pink.h) < 20)
    }

    // ------------------------------------------------------------------------------------------- image themes

    private fun seeds(vararg p: Pair<Long, Int>) = p.map { Seed(Color(it.first), it.second) }

    private val samples = mapOf(
        "neon pink night" to seeds(0xFF0B0612 to 900, 0xFFFF2BD6 to 300, 0xFF6A1BFF to 200, 0xFF14F0FF to 80),
        "pastel beach" to seeds(0xFFF7EDE0 to 700, 0xFFAEDFF2 to 500, 0xFFF4C9A8 to 200, 0xFF7FC7B6 to 100),
        "grey concrete dark" to seeds(0xFF2A2A2A to 800, 0xFF555555 to 300, 0xFF8A8A8A to 100),
        "white studio" to seeds(0xFFFFFFFF to 900, 0xFFF0F0F0 to 400, 0xFFDDDDDD to 100),
        "lemon" to seeds(0xFFFFF100 to 900, 0xFFFFD000 to 300, 0xFF3A8C10 to 60),
        "pure black" to seeds(0xFF000000 to 1000),
        "forest" to seeds(0xFF0F2A12 to 600, 0xFF2F6B22 to 400, 0xFF9CC75A to 200, 0xFFE8D7A8 to 50),
        "sunset" to seeds(0xFF1B2A5A to 400, 0xFFFF8A4C to 380, 0xFFFFC46B to 300, 0xFF6B4FA0 to 200),
        "red car" to seeds(0xFFC8102E to 700, 0xFF1A1A1A to 500, 0xFFE6E6E6 to 200),
    )

    @Test fun imageThemesPassTheAuditInEveryMode() {
        samples.forEach { (n, s) ->
            ImageMode.entries.forEach { mode ->
                val ct = CustomTheme(s, mode = mode)
                val t = ImageTheme.build(ct)
                assertEquals(Presets.CUSTOM, t.id)
                assertTrue("$n / $mode\n" + report(t), ContrastAudit.failures(t).isEmpty())
                ImageTheme.accentChoices(s).forEach { i ->
                    val ti = ImageTheme.build(ct.copy(accentIndex = i))
                    assertTrue("$n / $mode / accent $i\n" + report(ti), ContrastAudit.failures(ti).isEmpty())
                }
            }
        }
    }

    @Test fun imageThemeFuzzNeverFailsContrast() {
        val r = Random(1028)
        repeat(300) { k ->
            val s = List(r.nextInt(1, 9)) { Seed(Color(0xFF000000 or r.nextLong(0, 0xFFFFFF)), r.nextInt(1, 1000)) }
            val mode = ImageMode.entries[k % 3]
            val t = ImageTheme.build(CustomTheme(s, accentIndex = if (k % 4 == 0) r.nextInt(s.size) else -1, mode = mode))
            assertTrue("fuzz $k ${s.map { ColorMath.hex(it.color) }} $mode\n" + report(t), ContrastAudit.failures(t).isEmpty())
        }
    }

    @Test fun imageThemeFollowsTheImage() {
        val dark = ImageTheme.build(CustomTheme(samples.getValue("neon pink night")))
        assertTrue(dark.dark)
        // the accent is the vivid magenta, not the dominant near-black
        assertTrue(ColorMath.hueDistance(ColorMath.toLch(dark.brand.glow).h, ColorMath.toLch(Color(0xFFFF2BD6)).h) < 15)
        val light = ImageTheme.build(CustomTheme(samples.getValue("pastel beach")))
        assertFalse(light.dark)
        assertTrue(ImageTheme.build(CustomTheme(samples.getValue("pastel beach"), mode = ImageMode.DARK)).dark)
        assertFalse(ImageTheme.build(CustomTheme(samples.getValue("neon pink night"), mode = ImageMode.LIGHT)).dark)
        // raw image colours are never used as text: the lemon image's yellow is corrected on a light base
        val lemon = ImageTheme.build(CustomTheme(samples.getValue("lemon"), mode = ImageMode.LIGHT))
        assertNotEquals(Color(0xFFFFF100), lemon.brand.glow)
        assertTrue(ColorMath.contrast(lemon.brand.glow, lemon.surface.tile) >= 3.0)
        // picking another accent changes the brand
        val ch = ImageTheme.accentChoices(samples.getValue("sunset"))
        assertTrue(ch.size >= 2)
        assertNotEquals(ImageTheme.build(CustomTheme(samples.getValue("sunset"), ch[0])).brand.glow,
            ImageTheme.build(CustomTheme(samples.getValue("sunset"), ch[1])).brand.glow)
        assertEquals(Presets.PulseDefault, ImageTheme.build(CustomTheme(emptyList())))
    }

    // ------------------------------------------------------------------------------------------- lerp

    @Test fun lerpEndsAndMidpoint() {
        val a = Presets.PulseDefault; val b = Presets.BarbiePink
        assertEquals(a, lerpTokens(a, b, 0f)); assertEquals(b, lerpTokens(a, b, 1f))
        val m = lerpTokens(a, b, 0.5f)
        val la = ColorMath.luminance(a.surface.page); val lb = ColorMath.luminance(b.surface.page); val lm = ColorMath.luminance(m.surface.page)
        assertTrue(lm > la && lm < lb)
        assertEquals(b.id, m.id); assertEquals(b.dark, m.dark)
        assertEquals(a.id, lerpTokens(a, b, 0.49f).id)
    }

    // ------------------------------------------------------------------------------------------- codec / store

    @Test fun codecRoundTrip() {
        val c = ThemeConfig(presetId = Presets.CUSTOM, custom = CustomTheme(samples.getValue("sunset"), 2, ImageMode.LIGHT),
            basePresetId = Presets.CITRUS, imageRef = "custom.jpg", updatedAt = 99)
        assertEquals(c, ThemeCodec.decode(ThemeCodec.encode(c)))
        val p = ThemeConfig(presetId = Presets.CYBERPUNK, basePresetId = Presets.CYBERPUNK, updatedAt = 5)
        assertEquals(p, ThemeCodec.decode(ThemeCodec.encode(p)))
        assertEquals(Presets.Cyberpunk, ThemeCodec.resolve(p))
        assertEquals(ImageTheme.build(c.custom!!), ThemeCodec.resolve(c))
    }

    @Test fun codecDefaultsOnBadData() {
        assertEquals(ThemeConfig(), ThemeCodec.decode(null))
        assertEquals(ThemeConfig(), ThemeCodec.decode("{oops"))
        assertEquals(Presets.PULSE, ThemeCodec.decode("""{"presetId":"vaporwave"}""").presetId)
        assertEquals(Presets.PULSE, ThemeCodec.decode("""{"presetId":"custom","custom":{"seeds":[]}}""").presetId)
        assertEquals(Presets.PulseDefault, ThemeCodec.resolve(ThemeCodec.decode("""{"presetId":"custom"}""")))
        // unknown fields from a newer app are ignored
        assertEquals(Presets.CITRUS, ThemeCodec.decode("""{"schemaVersion":9,"presetId":"citrus","future":[1,2]}""").presetId)
    }

    @Test fun storeRoundTripAndController() = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scopes += it }
        val ds = PreferenceDataStoreFactory.create(scope = scope) { File(dir, "pulse_theme.preferences_pb") }
        val store = ThemeStore(ds)
        assertEquals(ThemeConfig(), store.current())
        ThemeController.resetForTest(store)
        assertEquals(Presets.PulseDefault, ThemeController.tokens)
        ThemeController.select(Presets.FRUTIGER_AERO)
        assertEquals(Presets.FrutigerAero, ThemeController.tokens)
        ThemeController.select("not-a-theme")
        assertEquals(Presets.FRUTIGER_AERO, ThemeController.config.presetId)
        val ct = CustomTheme(samples.getValue("forest"))
        ThemeController.applyCustom(ct, "custom.jpg")
        assertEquals(Presets.CUSTOM, ThemeController.config.presetId)
        assertEquals(Presets.FRUTIGER_AERO, ThemeController.config.basePresetId)
        assertEquals(ImageTheme.build(ct), ThemeController.tokens)
        ThemeController.resetToPreset()
        assertEquals(Presets.FrutigerAero, ThemeController.tokens)
        assertEquals(ct, ThemeController.config.custom) // still saved for later
        ThemeController.selectCustom()
        assertEquals(Presets.CUSTOM, ThemeController.config.presetId)
        ThemeController.forgetCustom()
        assertEquals(Presets.FRUTIGER_AERO, ThemeController.config.presetId)
        assertEquals(null, ThemeController.config.custom)
        // the newest state is what lands on disk
        var saved = store.current()
        repeat(50) { if (saved != ThemeController.config) { kotlinx.coroutines.delay(20); saved = store.current() } }
        assertEquals(ThemeController.config, saved)
    }

    // ------------------------------------------------------------------------------------------- components

    private fun allThemes() = Presets.all + samples.values.flatMap { s -> ImageMode.entries.map { ImageTheme.build(CustomTheme(s, mode = it)) } }

    @Test fun primaryButtonLabelsReadOnEveryAtmosphere() {
        allThemes().forEach { t ->
            (t.atmos.all + ("Brand" to t.brand)).forEach { (n, a) ->
                val stops = t.buttonStops(a)
                val ink = inkOnAll(stops, t.text.ink)
                stops.forEach { s -> assertTrue("${t.name} $n button ${ColorMath.hex(ink)} on ${ColorMath.hex(s)}", ColorMath.contrast(ink, s) >= 4.5) }
            }
        }
    }

    @Test fun controlsAndInksMeetWcag() {
        allThemes().forEach { t ->
            (t.textSurfaces + t.surface.sheet).forEach { s ->
                assertTrue("${t.name} control line", ColorMath.contrast(t.controlLine, s) >= 3.0)
            }
            (t.metric.all.map { it.second } + listOf(t.status.error, t.status.warn, t.hue.cyan)).forEach { c ->
                assertTrue("${t.name} inkOn ${ColorMath.hex(c)}", ColorMath.contrast(t.inkOn(c), c) >= 4.5)
            }
        }
    }

    @Test fun shapeSpaceMotionTokensMatchTheReview() {
        assertEquals(listOf(8, 12, 16, 24, 28), listOf(PulseShapes.xsDp, PulseShapes.sDp, PulseShapes.mDp, PulseShapes.lDp, PulseShapes.xlDp).map { it.value.toInt() })
        assertEquals(16f, PulseSpace.edge.value); assertEquals(16f, PulseSpace.cardPad.value)
        assertEquals(12f, PulseSpace.cardGap.value); assertEquals(24f, PulseSpace.section.value)
        assertEquals(90, PulseMotion.FADE_OUT_MS); assertEquals(210, PulseMotion.FADE_IN_MS); assertEquals(90, PulseMotion.FADE_IN_DELAY_MS)
        assertEquals(0.92f, PulseMotion.TAB_SCALE_FROM)
        assertEquals(15f, com.deb.pulse.ui.T.Button.fontSize.value); assertEquals(11f, com.deb.pulse.ui.T.Overline.fontSize.value)
        assertEquals(11f, com.deb.pulse.ui.T.Dock.fontSize.value)
        assertEquals(androidx.compose.ui.text.font.FontWeight.Medium, com.deb.pulse.ui.T.Button.fontWeight)
        assertEquals(androidx.compose.ui.text.font.FontWeight.Medium, com.deb.pulse.ui.T.Dock.fontWeight)
    }
}
