package com.deb.pulse.ui.theme

import androidx.compose.ui.graphics.Color
import com.deb.pulse.ui.fx.Atmos

/**
 * The built-in themes. [PulseV09] is the exact v0.9 look (every value is the literal it replaces); [PulseDefault] is
 * that look with the v1.3.8 purple Recovery / brand (the Pulse preset users see). The five
 * presets are declared by their hand-tuned surfaces, text, hues and brand accent; everything else (metric accents,
 * atmospheres, skies, charts, dock) is derived by [ThemeFactory] from the Pulse palettes, so each metric keeps its
 * identity (recovery green, sleep indigo …) while taking the theme's tone. Every derived colour is contrast-checked
 * against the theme's own surfaces (see [ContrastAudit]).
 */
object Presets {

    const val PULSE = "pulse"
    const val DARK_SILVER = "dark_silver"
    const val CYBERPUNK = "cyberpunk"
    const val FRUTIGER_AERO = "frutiger_aero"
    const val BARBIE_PINK = "barbie_pink"
    const val CITRUS = "citrus"
    const val CUSTOM = "custom"

    private fun c(v: Long) = Color(v)
    private fun w(a: Float) = Color.White.copy(alpha = a)

    // ------------------------------------------------------------------------------------------- Pulse (v0.9)

    val PulseAtmos = AtmosTokens(
        recovery = Atmos(c(0xFF46F2B4), c(0xFF0E9E8C), c(0xFF07343F), c(0xFF2BE3A0)),
        recoveryMid = Atmos(c(0xFFFFD86B), c(0xFFE09A1F), c(0xFF3F2606), c(0xFFFFC53D)),
        recoveryLow = Atmos(c(0xFFFF7A6B), c(0xFFD9302F), c(0xFF3D0A0B), c(0xFFFF4D4D)),
        strain = Atmos(c(0xFFFF9A3A), c(0xFFE5321C), c(0xFF3A0508), c(0xFFFF6A2A)),
        sleep = Atmos(c(0xFFA99BFF), c(0xFF5B3FE0), c(0xFF170E48), c(0xFF8F7BFF)),
        train = Atmos(c(0xFFDFFF4F), c(0xFF79D61C), c(0xFF15330A), c(0xFFC6FF3A)),
        trainHero = Atmos(c(0xFFA6D936), c(0xFF3B7612), c(0xFF0E2206), c(0xFFC6FF3A)),
        dusk = Atmos(c(0xFF7FB2FF), c(0xFF3A57D6), c(0xFF0E1440), c(0xFF6E9BFF)),
        graphite = Atmos(c(0xFF7E8995), c(0xFF3A434D), c(0xFF101317), c(0xFFAFC0D0)),
        sunset = Atmos(c(0xFFF59A45), c(0xFFD9572A), c(0xFF3A1406), c(0xFFFF9B4A)),
        sunsetCard = Atmos(c(0xFFFFC46B), c(0xFFFF8A4C), c(0xFF6B4FA0), c(0xFFFF9B4A)),
        sunsetCardStops = listOf(c(0xFF1B2A5A), c(0xFF6B4FA0), c(0xFFFF8A4C), c(0xFFFFC46B)),
        rest = Atmos(c(0xFF7DF3FF), c(0xFF1FA6D6), c(0xFF062B3D), c(0xFF4FD8FF)),
        age = Atmos(c(0xFFB8F1EA), c(0xFF3FA9A0), c(0xFF0B2E31), c(0xFF9FE8E0)),
        xray = Atmos(c(0xFF9FB8FF), c(0xFF3B4BD8), c(0xFF0A0E3A), c(0xFF7FD6FF)),
        heart = Atmos(c(0xFFFF8FB1), c(0xFFE0336E), c(0xFF3A0A1E), c(0xFFFF5C93)),
        mind = Atmos(c(0xFFB8F0FF), c(0xFF5A8CFF), c(0xFF101A44), c(0xFF8FC8FF)),
        bp = Atmos(c(0xFFFF9CC8), c(0xFFE0397A), c(0xFF3A0820), c(0xFFFF6AA8)),
        ecg = Atmos(c(0xFFFF8A96), c(0xFFD9304A), c(0xFF3D0A12), c(0xFFFF5468)),
        medCalm = Atmos(c(0xFFB9A8FF), c(0xFF5B4AD0), c(0xFF120C3A), c(0xFF8FB8FF)),
        medFocus = Atmos(c(0xFF9FE4FF), c(0xFF2A78D8), c(0xFF061A3A), c(0xFF7FD6FF)),
        medSleep = Atmos(c(0xFF9C8CFF), c(0xFF3A2A9E), c(0xFF0A0624), c(0xFF7F6BFF)),
        medRecovery = Atmos(c(0xFF8CF5D2), c(0xFF13917F), c(0xFF042A2C), c(0xFF4FE3B8)),
        medBox = Atmos(c(0xFF8CEBFF), c(0xFF168CB8), c(0xFF04243A), c(0xFF4FD8FF)),
        medOpen = Atmos(c(0xFFFFD49A), c(0xFFB8681E), c(0xFF2A1404), c(0xFFFFB45A)),
        medHome = Atmos(c(0xFFA9C2FF), c(0xFF4A47C8), c(0xFF0B0B30), c(0xFF7FE0D8)),
        sky = SkyTokens(
            recovery = c(0xFF0E2238), recoveryLow = c(0xFF2A1A10), strain = c(0xFF060303), detail = c(0xFF0A0A12),
            meal = c(0xFF0A0605), history = c(0xFF06070A), supplements = c(0xFF06050C), bodyScan = c(0xFF04040C),
            coach = c(0xFF07070C), settings = c(0xFF0C0E12), pulseAge = c(0xFF6FA3B0), train = c(0xFF0B1A05),
            historyWeek = c(0xFF060A1C), historyMonth = c(0xFF07061A), sunset = c(0xFF3E86C8),
        ),
        ember = c(0xFF3A1406),
        vignette = 0.35f,
        grain = 0.035f,
    )

    private val PulseHue = HueTokens(
        green = c(0xFF2BE38B), lime = c(0xFF9BEA3A), yellow = c(0xFFFFD23F), orange = c(0xFFFF8A1F), red = c(0xFFFF3B4E),
        cyan = c(0xFF3AD6F0), teal = c(0xFF22C7B8), blue = c(0xFF4C7DFF), purple = c(0xFFB45CFF), pink = c(0xFFFF4FA3),
    )

    /** The non-hue metric accents of v0.9 (DashEdit literals), the seeds every preset re-tones. */
    internal val PulseExtras = mapOf(
        "coach" to c(0xFF46F2B4), "body_scan" to c(0xFF7FD6FF), "pulse_age" to c(0xFF9FE8E0), "meditation" to c(0xFFA99BFF),
        "bedwake" to c(0xFFFFC46B), "water" to c(0xFF7DF3FF), "weight" to c(0xFF7FB2FF), "bp" to c(0xFFFF9CC8),
        "ecg" to c(0xFFFF8A96), "figure" to c(0xFFB9FF2C), "protein" to c(0xFF7FD6FF), "carbs" to c(0xFFFFC46B),
        "fat" to c(0xFFFF8FB1), "age_younger" to c(0xFFD9E4E8), "age_older" to c(0xFFFFB27A),
    )

    internal val PulseXray = XrayTokens(
        panel = c(0xFF04040C), flesh = c(0xFF3438C8), fleshMid = c(0xFF2A2FA0), fleshDeep = c(0xFF1B1E7A), bloom = c(0xFF6E7BFF),
        rim = c(0xFF8EA6FF), bone = c(0xFFCFF6FF), region = c(0xFF5866FF), regionLine = c(0xFFAFC3FF), scan = c(0xFF7FE8FF),
        scanLine = c(0xFFBDF3FF), chromaA = c(0xFFFF4D6D), chromaB = c(0xFF4DD2FF), ring = c(0xFF3B4BFF), tick = c(0xFF9BEA3A),
        heatCool = c(0xFF3B4BFF), heatGlow = c(0xFF7FD6FF),
    )

    /**
     * The exact v0.9 Pulse look (teal Recovery / brand). Kept as the base every derived preset is toned from
     * ([ThemeFactory], [ImageTheme]), so recolouring the Pulse preset itself (v1.3.8, [PulseDefault]) leaves the other
     * five themes byte-identical.
     */
    val PulseV09 = PulseTokens(
        id = PULSE, name = "Pulse", dark = true,
        surface = SurfaceTokens(
            page = c(0xFF000000), tile = c(0xFF0E0E10), raised = c(0xFF17171A), sheet = c(0xFF141417), overlay = c(0xE6141418),
            track = c(0xFF26262B), fade = c(0xFF000000), barBase = c(0xFF050505), scrim = Color.Black.copy(alpha = 0.55f), media = c(0xFF000000),
        ),
        glass = GlassTokens(
            base = c(0xFF0B0B0D), plate = c(0xFF111114), chipPlate = c(0xFF101013), tint = Color.White, fillAlpha = 0.055f,
            chip = c(0x14FFFFFF), hairline = c(0x2EFFFFFF), borderTop = w(0.26f), borderMid = w(0.09f), borderBottom = w(0.04f),
            lineColor = Color.White, lineGain = 1f, fillColor = Color.White, fillGain = 1f, shineGain = 1f, shadow = Color.Black,
            glowGain = 1f, dropShadow = Color.Transparent, knobTop = Color.White, knobBottom = c(0xFFD9DDE2),
            knobDarkTop = c(0xFF3A3A3F), knobDarkBottom = c(0xFF1C1C20), knobDarkCore = c(0xFF26262B),
        ),
        text = TextTokens(
            primary = c(0xFFFFFFFF), secondary = c(0xFF9C9CA1), tertiary = c(0xFF4A4A50), muted = c(0xFF9AA0AA), soft = c(0xFFC9CDD3),
            ink = c(0xFF0A1402),
        ),
        hue = PulseHue,
        metric = MetricTokens(
            recovery = PulseHue.green, strain = PulseHue.cyan, sleep = PulseHue.blue, coach = c(0xFF46F2B4), bodyScan = c(0xFF7FD6FF),
            pulseAge = c(0xFF9FE8E0), meditation = c(0xFFA99BFF), hr = PulseHue.red, hrv = PulseHue.purple, rhr = PulseHue.pink,
            spo2 = PulseHue.cyan, breathing = PulseHue.teal, debt = PulseHue.purple, bedwake = c(0xFFFFC46B), steps = PulseHue.lime,
            water = c(0xFF7DF3FF), weight = c(0xFF7FB2FF), meals = PulseHue.orange, bp = c(0xFFFF9CC8), supplements = PulseHue.lime,
            checkin = PulseHue.teal, ecg = c(0xFFFF8A96), train = PulseHue.lime, figure = c(0xFFB9FF2C),
        ),
        status = StatusTokens(success = PulseHue.green, warn = PulseHue.yellow, error = PulseHue.red, info = PulseHue.cyan),
        atmos = PulseAtmos,
        chart = ChartTokens(
            grid = w(0.06f), axis = c(0xFF4A4A50),
            heat = listOf(0f to c(0xFF3B4BFF), 0.35f to c(0xFF3AD6F0), 0.7f to c(0xFFFFB347), 1f to c(0xFFFF3B4E)),
            sleepMeter = listOf(c(0xFF050507), c(0xFF2B1B6B), c(0xFF8F7BFF), c(0xFFC9C1FF)),
            bedWake = listOf(c(0xFF6B4FA0), c(0xFFFF8A4C)),
            protein = c(0xFF7FD6FF), carbs = c(0xFFFFC46B), fat = c(0xFFFF8FB1), bmiLow = c(0xFF0B2E31),
            ageYounger = c(0xFFD9E4E8), ageOlder = c(0xFFFFB27A), trainGlow = c(0x332A5A08), barInk = c(0xFF140A02),
        ),
        dock = DockTokens(
            fill = c(0xF20C0C0F), sheenTop = w(0.09f), sheenBottom = w(0.02f), borderTop = w(0.22f), borderBottom = w(0.05f),
            shadow = Color.Black.copy(alpha = 0.8f), iconIdle = c(0xFF9C9CA1), iconActive = Color.White, badge = PulseHue.lime,
        ),
        xray = PulseXray,
        brand = PulseAtmos.recovery,
    )

    // ------------------------------------------------------------------------------------------- Pulse (v1.3.8 purple)

    /**
     * v1.3.8 (Deb, 3 Nov): the base Pulse theme takes the onboarding welcome's sunset purple instead of the v0.9 teal.
     * About 80 % purple (the welcome gradient's violet, the glass wordmark's violet), 20 % the welcome's sunset plum
     * lifted to a warm rose for halos and the hero's lower band. Recovery STATE colours (comet meter green / gold /
     * red-orange, recoveryMid / recoveryLow, hue.green) are semantic and unchanged.
     */
    object PulsePurple {
        /** OnboardBrand.stops[0] / pulse_onboard_top: the welcome gradient's violet. */
        val Violet = c(0xFF4F32A7)
        /** OnboardBrand.stops[1] / pulse_splash_bg: the welcome's sunset plum. */
        val Plum = c(0xFF664666)
        /** GlassBreath.Violet: the breathing wordmark's violet tint. */
        val GlassViolet = c(0xFFD7C8FF)
        /** Hero centre glow: Violet lifted toward GlassViolet (white numerals 3.8:1, large-text AA). */
        val Glow = c(0xFF8E6CF0)
        /** Light violet accent: readable on black 9.1:1 (links, coach accent, Material primary). */
        val Lilac = c(0xFFB39CFF)
        /** Button / avatar mid: dark ink 4.5:1 on it (primary buttons keep dark labels like v0.9). */
        val Iris = c(0xFF8266EA)
        /** Plum lifted to a rose-plum: the hero's lower band and card bottoms (sunset, white text 5.8:1). */
        val RosePlum = c(0xFF9A4A78)
        /** Plum warmed to rose: rim light / bloom halos (the 20 % sunset highlight). */
        val Rose = c(0xFFE58AC0)
        /** Night violet above the hero (sky). */
        val Night = c(0xFF1E1250)
        /** Strain accent: the existing Pulse sunset orange (Atmo.Sunset.hi), matching the strain tile's own glow. */
        val SunsetOrange = c(0xFFF59A45)

        val recovery = com.deb.pulse.ui.fx.Atmos(Glow, Violet, RosePlum, Rose)
        val brand = com.deb.pulse.ui.fx.Atmos(Lilac, Iris, Violet, Lilac)
    }

    /** The Pulse preset (v1.3.8): the v0.9 look with the purple Recovery / brand atmosphere, coach + strain accents. */
    val PulseDefault: PulseTokens = PulseV09.copy(
        metric = PulseV09.metric.copy(coach = PulsePurple.Lilac, strain = PulsePurple.SunsetOrange),
        atmos = PulseAtmos.copy(recovery = PulsePurple.recovery, sky = PulseAtmos.sky.copy(recovery = PulsePurple.Night)),
        brand = PulsePurple.brand,
    )

    /**
     * v1.3.8: static palettes (`Atmo.byName`, paletteOf) still carry the v0.9 teal Recovery into glass / hero draws.
     * Under the Pulse preset that one palette is swapped for the purple token; every other preset gets [a] back as is.
     */
    fun mapStatic(tk: PulseTokens, a: com.deb.pulse.ui.fx.Atmos): com.deb.pulse.ui.fx.Atmos =
        if (tk.id == PULSE && a == com.deb.pulse.ui.fx.Atmo.Recovery) tk.atmos.recovery else a

    // ------------------------------------------------------------------------------------------- Dark Silver

    /** Graphite and charcoal, silver text, restrained metallic accents; atmospheres desaturated to a brushed sheen. */
    val DarkSilver: PulseTokens by lazy {
        ThemeFactory.build(ThemeFactory.Spec(
            id = DARK_SILVER, name = "Dark Silver", dark = true,
            surface = SurfaceTokens(
                page = c(0xFF0E0F11), tile = c(0xFF16181B), raised = c(0xFF1F2226), sheet = c(0xFF1A1C20), overlay = c(0xEB1A1C20),
                track = c(0xFF2C3036), fade = c(0xFF0E0F11), barBase = c(0xFF0A0B0C), scrim = Color.Black.copy(alpha = 0.6f), media = c(0xFF08090A),
            ),
            glass = darkGlass(base = c(0xFF131518), plate = c(0xFF181A1E), chipPlate = c(0xFF17191C), tint = c(0xFFDDE3EA), fill = 0.06f,
                knobTop = c(0xFFF4F6F8), knobBottom = c(0xFFB9C0C8), knobDark = Triple(c(0xFF3C4046), c(0xFF1D1F23), c(0xFF2A2D32)), glowGain = 0.62f),
            text = TextTokens(primary = c(0xFFE9ECEF), secondary = c(0xFFA1A8B1), tertiary = c(0xFF737A84), muted = c(0xFF9AA1AA),
                soft = c(0xFFC5CBD2), ink = c(0xFF0B0C0E)),
            hue = HueTokens(green = c(0xFF5BD69E), lime = c(0xFFB5DA6A), yellow = c(0xFFE8CC6A), orange = c(0xFFE8A060), red = c(0xFFE8606E),
                cyan = c(0xFF7CC8DC), teal = c(0xFF63BFB4), blue = c(0xFF8CA6E8), purple = c(0xFFB49AE6), pink = c(0xFFE08AB4)),
            brand = Atmos(c(0xFFE6EBF0), c(0xFF5E6874), c(0xFF1B1F24), c(0xFFC9D3DE)),
            style = ThemeFactory.Style(chroma = 0.52f, anchors = emptyList(), pull = 0f, deepChroma = 0.45f),
        ))
    }

    // ------------------------------------------------------------------------------------------- EVA Console (id "cyberpunk")

    /**
     * v1.0.1: EVA Console, a retro-futurist biomedical instrument panel (black negative space, amber readouts, mint
     * telemetry, red only for alerts). It replaces the v1.0 Cyberpunk look but keeps the stored id [CYBERPUNK], so a
     * saved "cyberpunk" choice opens EVA. Tokens + console pieces live in ui/theme/eva/ (EvaConsole).
     */
    val Cyberpunk: PulseTokens by lazy { com.deb.pulse.ui.theme.eva.EvaConsole.tokens(CYBERPUNK) }

    // ------------------------------------------------------------------------------------------- Frutiger Aero

    /** Airy white and light blue, glass-like surfaces, aqua and soft green accents; legible in bright light. */
    val FrutigerAero: PulseTokens by lazy {
        ThemeFactory.build(ThemeFactory.Spec(
            id = FRUTIGER_AERO, name = "Frutiger Aero", dark = false,
            surface = SurfaceTokens(
                page = c(0xFFEAF4FA), tile = c(0xFFFAFDFF), raised = c(0xFFDDEEF8), sheet = c(0xFFF4FAFE), overlay = c(0xF0F4FAFE),
                track = c(0xFFC9DFEC), fade = c(0xFFEAF4FA), barBase = c(0xFFDCEBF4), scrim = c(0xFF284A60).copy(alpha = 0.42f), media = c(0xFFDCEBF4),
            ),
            glass = lightGlass(base = c(0xFFF8FCFF), plate = c(0xFFEFF7FC), line = c(0xFF0B3A5A), knobBottom = c(0xFFD6E6F0), shadow = c(0xFF0B3A5A)),
            text = TextTokens(primary = c(0xFF0B2A3F), secondary = c(0xFF3D5A6E), tertiary = c(0xFF5F7A8C), muted = c(0xFF4D687B),
                soft = c(0xFF2E4A5E), ink = c(0xFF062033)),
            hue = HueTokens(green = c(0xFF1F9D57), lime = c(0xFF4F8F0C), yellow = c(0xFF9E7600), orange = c(0xFFD9661A), red = c(0xFFD7263D),
                cyan = c(0xFF0089B8), teal = c(0xFF0F9488), blue = c(0xFF2F6FDB), purple = c(0xFF7A4FD6), pink = c(0xFFD63A8A)),
            brand = Atmos(c(0xFFE6FAFF), c(0xFF8ED8F0), c(0xFFD3EFFA), c(0xFF0FA3D1)),
            style = ThemeFactory.Style(chroma = 1f, anchors = listOf(205.0, 150.0), pull = 0.15f),
        ))
    }

    // ------------------------------------------------------------------------------------------- Barbie Pink

    /** v1.0.1: saturated hot-pink page, pearl-pink cards, glossy fuchsia actions, berry ink, Plus Jakarta Sans (V101Presets). */
    val BarbiePink: PulseTokens by lazy { V101Presets.barbie(BARBIE_PINK) }

    // ------------------------------------------------------------------------------------------- Citrus Calm

    /** v1.0.1 "Citrus Calm" (stored id still `citrus`): warm ivory, pearl cards, leaf green leads, tangerine only as emphasis. */
    val Citrus: PulseTokens by lazy { V101Presets.citrus(CITRUS) }

    val all: List<PulseTokens> get() = listOf(PulseDefault, DarkSilver, Cyberpunk, FrutigerAero, BarbiePink, Citrus)
    val ids: List<String> get() = listOf(PULSE, DARK_SILVER, CYBERPUNK, FRUTIGER_AERO, BARBIE_PINK, CITRUS)
    fun byId(id: String?): PulseTokens? = when (id) {
        PULSE -> PulseDefault; DARK_SILVER -> DarkSilver; CYBERPUNK -> Cyberpunk; FRUTIGER_AERO -> FrutigerAero
        BARBIE_PINK -> BarbiePink; CITRUS -> Citrus; else -> null
    }

    // ------------------------------------------------------------------------------------------- glass recipes

    internal fun darkGlass(
        base: Color, plate: Color, chipPlate: Color, tint: Color, fill: Float, knobTop: Color, knobBottom: Color,
        knobDark: Triple<Color, Color, Color>, glowGain: Float,
        borderTop: Color = tint.copy(alpha = 0.28f), borderMid: Color = tint.copy(alpha = 0.09f), borderBottom: Color = tint.copy(alpha = 0.05f),
        line: Color = tint,
    ) = GlassTokens(
        base = base, plate = plate, chipPlate = chipPlate, tint = tint, fillAlpha = fill, chip = tint.copy(alpha = 0.08f),
        hairline = line.copy(alpha = 0.18f), borderTop = borderTop, borderMid = borderMid, borderBottom = borderBottom,
        lineColor = line, lineGain = 1f, fillColor = tint, fillGain = 1f, shineGain = 0.9f, shadow = Color.Black, glowGain = glowGain,
        dropShadow = Color.Transparent, knobTop = knobTop, knobBottom = knobBottom,
        knobDarkTop = knobDark.first, knobDarkBottom = knobDark.second, knobDarkCore = knobDark.third,
    )

    /**
     * Light glass: an (almost) opaque bright card whose edge is a dark hairline (strongest at the bottom) with a soft
     * drop shadow, so cards stay clearly bounded in bright light; white highlights remain as gloss on top.
     */
    internal fun lightGlass(base: Color, plate: Color, line: Color, knobBottom: Color, shadow: Color, lineGain: Float = 0.62f, borderBottom: Float = 0.18f) = GlassTokens(
        base = base, plate = plate, chipPlate = plate, tint = Color.White, fillAlpha = 0.055f, chip = line.copy(alpha = 0.06f),
        hairline = line.copy(alpha = 0.14f), borderTop = Color.White.copy(alpha = 0.95f), borderMid = line.copy(alpha = 0.08f),
        borderBottom = line.copy(alpha = borderBottom), lineColor = line, lineGain = lineGain, fillColor = line, fillGain = 0.75f,
        shineGain = 0.85f, shadow = shadow, glowGain = 0.42f, dropShadow = shadow.copy(alpha = 0.10f),
        knobTop = Color.White, knobBottom = knobBottom,
        knobDarkTop = Color.White, knobDarkBottom = knobBottom, knobDarkCore = plate,
    )
}
