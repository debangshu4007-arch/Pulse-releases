package com.deb.pulse.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.fx.Atmos

/**
 * v1.0.1 Barbie Pink and Citrus Calm (brief "UI theme refinement", 29 Oct 2026). Colour core + [LookTokens]; the rest is
 * derived by [ThemeFactory] like every preset. Ids are unchanged (`barbie_pink`, `citrus`) so saved choices still work.
 */
internal object V101Presets {

    private fun c(v: Long) = Color(v)

    // ------------------------------------------------------------------------------------------- Barbie Pink

    /** Brief tokens. */
    val HotPink = c(0xFFF5008F); val Fuchsia = c(0xFFE8008D); val Bubblegum = c(0xFFFF79C8)
    val PearlBlush = c(0xFFFFE6F2); val BerryInk = c(0xFF5B123F); val Highlight = c(0xFFFFF7FB)

    /**
     * The page: saturated hot pink. #FF69B4 (CSS "hotpink") is the deepest hot pink on which berry ink still passes AA
     * for small text (#5B123F 4.95:1, #4A0B33 5.7:1); the brief's #F5008F would leave every page-level label below AA
     * (3.3:1 with berry ink, 3.98:1 with white). #F5008F / #E8008D are used for the glossy primary action, toggles,
     * selected chips, rims and blooms; #FF79C8 for glows; #FFE6F2 / #FFF7FB for the pearl cards.
     */
    val BarbiePage = c(0xFFFF69B4)
    val BarbieInk = c(0xFF4A0B33)

    /**
     * Hero / atmosphere family on the hot-pink page: pearl → bubblegum → page-pink light fields (hue nudged per metric so
     * palettes stay distinguishable), every body tone keeping berry ink at AA. Glow = a saturated fuchsia for rims / blooms.
     */
    private fun pink(shift: Double): Atmos {
        val h = (352.0 + shift + 360.0) % 360.0
        val ink = listOf(BerryInk)
        fun light(l: Double, ch: Double) = ColorMath.ensureContrast(ColorMath.fromLch(l, ch, h), ink, 4.6)
        return Atmos(hi = light(0.93, 0.05), mid = light(0.82, 0.12), deep = light(0.74, 0.15), glow = ColorMath.fromLch(0.62, 0.24, h), ink = c(0xFF3A0722))
    }

    fun barbie(id: String): PulseTokens {
        // translucent fills on the page (pills, inputs, tracks) are pearl-white, strokes berry
        val glass = Presets.lightGlass(base = Highlight, plate = c(0xFFFFF0F7), line = c(0xFF9E1F63), knobBottom = c(0xFFF3D3E3),
            shadow = c(0xFF8A0050), lineGain = 0.8f, borderBottom = 0.22f)
            .copy(fillColor = Color.White, fillGain = 3.2f, borderBottom = Bubblegum.copy(alpha = 0.9f),
                dropShadow = c(0xFFA3005A).copy(alpha = 0.30f), glowGain = 0.35f, chip = Color.White.copy(alpha = 0.30f))
        val panel = PanelSpec(
            style = PanelStyle.Pearl, top = Highlight.copy(alpha = 0.94f), bottom = PearlBlush.copy(alpha = 0.90f),
            rim = Color.White.copy(alpha = 0.95f), sheen = 0.10f, glowScale = 0.8f,
        )
        val accent = Atmos(hi = c(0xFFD0007F), mid = c(0xFFA8005F), deep = c(0xFF7A0046), glow = HotPink, ink = Color.White)
        val tab = Atmos(hi = Color.White, mid = c(0xFFFFC2E2), deep = c(0xFFFFA6D6), glow = Bubblegum, ink = BerryInk)
        val look = LookTokens(
            type = TypeSpec(
                fonts = FontTokens(PulseFonts.Jakarta, PulseFonts.Jakarta, PulseFonts.Jakarta, PulseFonts.Jakarta),
                labelCase = LabelCase.Upper, labelTracking = 1.5.sp, labelWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                numeral = NumeralStyle.Bold, titleWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            ),
            panel = panel, accent = accent, tab = tab, button = ButtonFinish.Glossy, saturatedPage = true,
        )
        val base = ThemeFactory.build(ThemeFactory.Spec(
            id = id, name = "Barbie Pink", dark = false,
            surface = SurfaceTokens(
                page = BarbiePage, tile = c(0xFFFFEAF4), raised = c(0xFFFFD9EC), sheet = c(0xFFFFF4F9), overlay = c(0xF5FFF4F9),
                track = c(0xFFF7C3DD), fade = BarbiePage, barBase = c(0xFFFCE2EF), scrim = c(0xFF4A0B2C).copy(alpha = 0.45f), media = c(0xFFFCE2EF),
            ),
            glass = glass,
            // berry ink: primary a shade deeper than the brief's #5B123F so the hierarchy survives on the hot-pink page,
            // where secondary (= #5B123F) is the lightest ink that still passes AA
            text = TextTokens(primary = BarbieInk, secondary = BerryInk, tertiary = c(0xFF842A5E), muted = BerryInk,
                soft = c(0xFF52103A), ink = c(0xFF3A0722)),
            hue = HueTokens(green = c(0xFF1E9A5C), lime = c(0xFF5F9B16), yellow = c(0xFFB07D00), orange = c(0xFFD9601C), red = c(0xFFC8202F),
                cyan = c(0xFF0E8AB0), teal = c(0xFF13907F), blue = c(0xFF3C64D8), purple = c(0xFF8A3FCF), pink = c(0xFFE0218A)),
            brand = Atmos(c(0xFFFFD6EA), c(0xFFF7A1CB), c(0xFFFFE6F1), c(0xFFE0218A)),
            style = ThemeFactory.Style(chroma = 1f, anchors = listOf(345.0, 300.0), pull = 0.22f),
            look = look,
        ))
        // Heroes sit on the hot-pink page: pearl / bubblegum light fields of the page hue (nudged per metric), not the pale
        // mint / peach light-theme fields that would read as stains on pink.
        val a = base.atmos
        val sky = BarbiePage
        val atmos = a.copy(
            recovery = pink(0.0), recoveryMid = pink(12.0), recoveryLow = pink(18.0), strain = pink(14.0), sleep = pink(-38.0),
            train = pink(-8.0), trainHero = pink(-8.0), dusk = pink(-30.0), graphite = pink(-4.0), sunset = pink(10.0),
            rest = pink(-20.0), age = pink(-14.0), xray = pink(-40.0), heart = pink(6.0), mind = pink(-28.0), bp = pink(4.0), ecg = pink(10.0),
            medCalm = pink(-34.0), medFocus = pink(-22.0), medSleep = pink(-44.0), medRecovery = pink(-6.0), medBox = pink(-18.0),
            medOpen = pink(12.0), medHome = pink(-30.0),
            sky = SkyTokens(sky, sky, sky, sky, sky, sky, sky, sky, sky, sky, sky, sky, sky, sky, sky),
            vignette = 0f, grain = 0.018f,
        )
        // Train's accent (done sets, eyebrows, figures) is the theme's fuchsia, not the light-theme lime (olive on pink)
        val train = ColorMath.ensureContrast(c(0xFFC2187E), listOf(base.surface.tile, base.cardUnder), ColorMath.AA_UI)
        val metric = base.metric.copy(train = train, figure = c(0xFFB8006A))
        return base.copy(atmos = atmos, metric = metric, chart = base.chart.copy(
            sleepMeter = listOf(base.surface.barBase, atmos.sleep.deep, atmos.sleep.mid, atmos.sleep.glow),
            trainGlow = atmos.trainHero.mid.copy(alpha = 0.2f)))
    }

    // ------------------------------------------------------------------------------------------- Citrus Calm

    val Botanical = c(0xFF173F2C); val Leaf = c(0xFF62B94B); val CitrusLime = c(0xFFD8E94A)
    val MintMist = c(0xFF9DE3CF); val Tangerine = c(0xFFFF8A32); val WarmIvory = c(0xFFFFFBEA)

    fun citrus(id: String): PulseTokens {
        val glass = Presets.lightGlass(base = c(0xFFFFFEF8), plate = c(0xFFFAFBEF), line = c(0xFF2E5A3A), knobBottom = c(0xFFE3E8D2),
            shadow = c(0xFF2E5A2A), lineGain = 0.62f, borderBottom = 0.16f)
            .copy(dropShadow = c(0xFF3C6A3A).copy(alpha = 0.10f), glowGain = 0.38f)
        val panel = PanelSpec(
            style = PanelStyle.Pearl, top = c(0xFFFFFFFB).copy(alpha = 0.94f), bottom = c(0xFFF8FAEC).copy(alpha = 0.93f),
            rim = Color.White.copy(alpha = 0.95f), sheen = 0.05f, glowScale = 0.7f,
        )
        val leaf = Atmos(hi = c(0xFF9BD77F), mid = Leaf, deep = c(0xFF3E8E2E), glow = Leaf, ink = c(0xFF0F2A1C))
        val mint = Atmos(hi = c(0xFFF2FBF7), mid = c(0xFFCDF1E4), deep = MintMist, glow = Leaf, ink = Botanical)
        val look = LookTokens(
            type = TypeSpec(labelCase = LabelCase.Upper, labelTracking = 1.4.sp),
            panel = panel, accent = leaf, tab = mint, button = ButtonFinish.Gradient,
            data = DataPalette(series = listOf(Leaf, c(0xFF2F8F7A), CitrusLime, Botanical), highlight = Tangerine),
        )
        val base = ThemeFactory.build(ThemeFactory.Spec(
            id = id, name = "Citrus Calm", dark = false,
            surface = SurfaceTokens(
                page = WarmIvory, tile = c(0xFFFFFEF8), raised = c(0xFFF1F5E2), sheet = c(0xFFFFFDF4), overlay = c(0xF2FFFDF4),
                track = c(0xFFE4EAD2), fade = WarmIvory, barBase = c(0xFFF2F3DE), scrim = Botanical.copy(alpha = 0.38f), media = c(0xFFF2F3DE),
            ),
            glass = glass,
            text = TextTokens(primary = Botanical, secondary = c(0xFF3B5A45), tertiary = c(0xFF6D8573), muted = c(0xFF4A6652),
                soft = c(0xFF274A35), ink = c(0xFF0F2A1C)),
            // green leads; tangerine only for orange (warnings / strain), yellow kept a muted olive so no neon-yellow appears
            hue = HueTokens(green = c(0xFF3E9A33), lime = c(0xFF4E9A2A), yellow = c(0xFFC27A12), orange = c(0xFFE0701A), red = c(0xFFC8402A),
                cyan = c(0xFF1A8C78), teal = c(0xFF1E9A86), blue = c(0xFF2F7F8F), purple = c(0xFF7A5AB0), pink = c(0xFFC04A80)),
            brand = Atmos(c(0xFFF0F8E8), c(0xFFB9E3A5), c(0xFFEAF5E0), Leaf),
            style = ThemeFactory.Style(chroma = 0.92f, anchors = listOf(140.0, 170.0), pull = 0.25f),
            look = look,
        ))
        // Green leads: every hero / card glow is a leaf → mint family tone; tangerine only where the palette means emphasis
        // or warning (strain, sunset, open-awareness meditation). Recovery palettes stay as the factory locks them (status).
        fun leafAtmos(h: Double, chroma: Double = 1.0): Atmos {
            val txt = listOf(Botanical)
            return Atmos(
                hi = ColorMath.fromLch(0.975, 0.03 * chroma, h),
                mid = ColorMath.ensureContrast(ColorMath.fromLch(0.84, 0.10 * chroma, h), txt, ColorMath.AA_TEXT),
                deep = ColorMath.fromLch(0.935, 0.045 * chroma, h),
                glow = ColorMath.fromLch(0.70, 0.14 * chroma, h), ink = c(0xFF0F2A1C),
            )
        }
        val a = base.atmos
        val atmos = a.copy(
            strain = leafAtmos(58.0), sleep = leafAtmos(178.0), train = leafAtmos(132.0), trainHero = leafAtmos(132.0), dusk = leafAtmos(165.0),
            graphite = leafAtmos(150.0, 0.4), sunset = leafAtmos(62.0), rest = leafAtmos(175.0), age = leafAtmos(160.0), heart = leafAtmos(150.0),
            mind = leafAtmos(170.0), bp = leafAtmos(145.0), ecg = leafAtmos(150.0), medCalm = leafAtmos(165.0), medFocus = leafAtmos(155.0),
            medSleep = leafAtmos(182.0), medRecovery = leafAtmos(145.0), medBox = leafAtmos(170.0), medOpen = leafAtmos(68.0), medHome = leafAtmos(160.0),
        )
        return base.copy(atmos = atmos, chart = base.chart.copy(
            sleepMeter = listOf(base.surface.barBase, atmos.sleep.deep, atmos.sleep.mid, atmos.sleep.glow),
            trainGlow = atmos.trainHero.mid.copy(alpha = 0.2f)))
    }
}
