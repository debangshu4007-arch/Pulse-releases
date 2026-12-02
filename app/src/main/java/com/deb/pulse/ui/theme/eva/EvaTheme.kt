package com.deb.pulse.ui.theme.eva

import androidx.compose.ui.graphics.Color
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.theme.AtmosTokens
import com.deb.pulse.ui.theme.ChartTokens
import com.deb.pulse.ui.theme.DockTokens
import com.deb.pulse.ui.theme.HueTokens
import com.deb.pulse.ui.theme.MetricTokens
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.theme.SkyTokens
import com.deb.pulse.ui.theme.StatusTokens
import com.deb.pulse.ui.theme.SurfaceTokens
import com.deb.pulse.ui.theme.TextTokens
import com.deb.pulse.ui.theme.ThemeFactory
import com.deb.pulse.ui.theme.XrayTokens
import com.deb.pulse.ui.theme.ButtonFinish
import com.deb.pulse.ui.theme.DataPalette
import com.deb.pulse.ui.theme.FontTokens
import com.deb.pulse.ui.theme.LabelCase
import com.deb.pulse.ui.theme.LookTokens
import com.deb.pulse.ui.theme.NumeralStyle
import com.deb.pulse.ui.theme.PanelSpec
import com.deb.pulse.ui.theme.PanelStyle
import com.deb.pulse.ui.theme.PulseFonts
import com.deb.pulse.ui.theme.TypeSpec
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.theme.eva.EvaPalette as E

/**
 * v1.0.1: the EVA Console token set. It is stored under the old `cyberpunk` preset id (saved choices keep working);
 * only the display name changed. The factory builds the engine-required structure, then EVA replaces every
 * derived colour with the six-token palette: amber = primary readings + controls, mint/teal = stable telemetry,
 * red = warning / critical only. Atmospheres collapse to near-black bodies with a flat accent (no purple, no
 * gradient blobs), glass loses its gloss and blur glow, outlines are thin amber.
 */
object EvaConsole {

    const val NAME = "EVA Console"

    /** Atmosphere for an accent family: near-black body (so amber numerals keep >= 3:1 on it), flat accent as hi/glow. */
    internal fun family(accent: Color, dim: Color, deep: Color): Atmos = Atmos(hi = accent, mid = dim, deep = deep, glow = accent, ink = E.Black)

    val amber get() = family(E.Amber, E.AmberDim, E.AmberDeep)
    val mint get() = family(E.Mint, E.MintDim, E.MintDeep)
    val red get() = family(E.Red, E.RedDim, E.RedDeep)

    fun tokens(id: String): PulseTokens {
        val base = ThemeFactory.build(ThemeFactory.Spec(
            id = id, name = NAME, dark = true,
            surface = SurfaceTokens(
                page = E.Black, tile = E.Tile, raised = E.Raised, sheet = E.Sheet, overlay = E.Sheet.copy(alpha = 0.94f),
                track = E.Track, fade = E.Black, barBase = E.Black, scrim = Color.Black.copy(alpha = 0.72f), media = E.Black,
            ),
            glass = Presets.darkGlass(base = E.Tile, plate = E.Plate, chipPlate = E.Plate, tint = E.Amber, fill = 0.018f,
                knobTop = E.AmberHi, knobBottom = E.Amber, knobDark = Triple(E.Raised, E.Black, E.Tile), glowGain = 0.12f,
                borderTop = E.Amber.copy(alpha = 0.62f), borderMid = E.Amber.copy(alpha = 0.50f), borderBottom = E.Amber.copy(alpha = 0.50f),
                line = E.Amber),
            text = TextTokens(primary = E.Amber, secondary = E.Muted, tertiary = E.Dim, muted = E.Muted, soft = E.Soft, ink = E.Black),
            hue = HUE,
            brand = Atmos(E.AmberHi, E.AmberDim, E.AmberDeep, E.Amber),
            style = ThemeFactory.Style(chroma = 1f, anchors = listOf(55.0, 172.0), pull = 0.5f),
        ))
        // Flat glass: no top gloss / sheen sweeps, a hairline in amber.
        val glass = base.glass.copy(shineGain = 0f, hairline = E.Amber.copy(alpha = 0.26f), chip = E.Amber.copy(alpha = 0.07f))
        val skyC = Color(0xFF070A09)
        return base.copy(
            look = look(),
            glass = glass,
            hue = HUE,
            metric = MetricTokens(
                recovery = E.Mint, strain = E.Amber, sleep = E.Amber, coach = E.Amber, bodyScan = E.Mint, pulseAge = E.Amber,
                meditation = E.Amber, hr = E.Amber, hrv = E.Mint, rhr = E.Amber, spo2 = E.Mint, breathing = E.Mint,
                debt = E.Amber, bedwake = E.Amber, steps = E.Mint, water = E.Mint, weight = E.Mint, meals = E.Amber,
                bp = E.Amber, supplements = E.Mint, checkin = E.Mint, ecg = E.Amber, train = E.Amber, figure = E.Mint,
            ),
            status = StatusTokens(success = E.Mint, warn = E.Red, error = E.Red, info = E.Mint),
            atmos = AtmosTokens(
                recovery = mint, recoveryMid = amber, recoveryLow = red, strain = amber, sleep = amber,
                train = amber, trainHero = amber, dusk = amber, graphite = amber, sunset = amber,
                sunsetCard = amber, sunsetCardStops = listOf(E.Black, E.AmberDeep, E.AmberDim, E.Amber), rest = mint, age = amber,
                xray = mint, heart = amber, mind = mint, bp = amber, ecg = amber,
                medCalm = amber, medFocus = amber, medSleep = amber, medRecovery = mint, medBox = mint, medOpen = amber, medHome = amber,
                sky = SkyTokens(skyC, skyC, skyC, skyC, skyC, skyC, skyC, skyC, skyC, skyC, skyC, skyC, skyC, skyC, skyC),
                ember = E.AmberDeep, vignette = 0f, grain = 0f,
            ),
            chart = ChartTokens(
                grid = E.Amber.copy(alpha = 0.10f), axis = E.Dim,
                heat = listOf(0f to E.Teal, 0.35f to E.Mint, 0.7f to E.Amber, 1f to E.Red),
                sleepMeter = listOf(E.Black, E.AmberDim, E.Amber, E.AmberHi),
                bedWake = listOf(E.Teal, E.Amber),
                protein = E.Mint, carbs = E.Amber, fat = E.Teal, bmiLow = E.MintDim,
                ageYounger = E.Mint, ageOlder = E.Amber, trainGlow = Color.Transparent, barInk = E.Black,
            ),
            dock = DockTokens(
                fill = E.Black.copy(alpha = 0.97f), sheenTop = Color.Transparent, sheenBottom = Color.Transparent,
                borderTop = E.Amber.copy(alpha = 0.70f), borderBottom = E.Amber.copy(alpha = 0.45f), shadow = Color.Black.copy(alpha = 0.8f),
                iconIdle = E.Mint, iconActive = E.Amber, badge = E.Amber,
            ),
            xray = XrayTokens(
                panel = E.Black, flesh = Color(0xFF0B5A4B), fleshMid = Color(0xFF084638), fleshDeep = Color(0xFF052E26), bloom = E.Teal,
                rim = E.Mint, bone = Color(0xFFCFF7EC), region = E.Amber, regionLine = E.AmberHi, scan = E.Amber,
                scanLine = E.AmberHi, chromaA = E.Red, chromaB = E.Mint, ring = E.Teal, tick = E.Amber,
                heatCool = E.Teal, heatGlow = E.Mint,
            ),
        )
    }

    /**
     * Non-colour hooks (v101-themes LookTokens): Rajdhani titles, IBM Plex Mono labels in caps, DSEG7 segmented hero
     * numerals, console panels (EvaPanel painter), amber as the one active-control accent, flat buttons, and a data
     * palette in the EVA family (amber primary series, mint secondary, teal tertiary; red never as a plain series).
     */
    /** True for the EVA Console preset (stored id `cyberpunk`). For the few semantic colour picks where EVA's
     *  amber-warn / red-critical order differs from the hue mapping other themes use (BMI bands). */
    fun isEva(tk: com.deb.pulse.ui.theme.PulseTokens): Boolean = tk.id == com.deb.pulse.ui.theme.Presets.CYBERPUNK

    fun look(): LookTokens = LookTokens(
        type = TypeSpec(
            fonts = FontTokens(display = PulseFonts.Rajdhani, body = PulseFonts.Rajdhani, label = PulseFonts.PlexMono, numeral = EvaFonts.Numeral),
            labelCase = LabelCase.Upper, labelTracking = 0.6.sp, labelWeight = FontWeight.Medium,
            numeral = NumeralStyle.Segmented, numeralWeight = null, numeralTracking = 0.sp,
            numeralShadow = androidx.compose.ui.graphics.Shadow(E.Amber.copy(alpha = 0.40f), androidx.compose.ui.geometry.Offset.Zero, 7f),
            titleWeight = FontWeight.Bold, bodyWeight = FontWeight.Medium, bodyScale = 1.06f,
        ),
        panel = PanelSpec(style = PanelStyle.Console, rim = E.Amber, chamfer = 12f, glowScale = 0f, painter = EvaPanel),
        accent = amber,
        button = ButtonFinish.Flat,
        data = DataPalette(series = listOf(E.Amber, E.Mint, E.Teal, E.Muted), highlight = E.Amber),
        skin = EvaSkin,
    )

    /** Ten named hues folded into the EVA family; each keeps its meaning (green good, red bad). */
    val HUE = HueTokens(
        green = E.Mint, lime = E.Mint, yellow = E.AmberHi, orange = E.Amber, red = E.Red,
        cyan = E.Mint, teal = E.Teal, blue = E.Teal, purple = E.AmberHi, pink = Color(0xFFFF9A5A),
    )
}
