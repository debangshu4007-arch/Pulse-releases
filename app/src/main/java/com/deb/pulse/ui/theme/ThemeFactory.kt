package com.deb.pulse.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.deb.pulse.ui.fx.Atmos
import kotlin.math.max
import kotlin.math.min

/**
 * Builds a complete [PulseTokens] set from a theme's hand-picked core (surfaces, glass, text, ten hues, brand) and a
 * [Style] that re-tones the Pulse palettes (metric accents, atmospheres, skies, charts, x-ray) for that theme.
 * Presets and image-derived themes both go through here, so they get the same contrast guarantees:
 *  - every metric accent / extra is ≥ 3:1 (WCAG 1.4.11) against page, tile and glass;
 *  - every atmosphere's body colour (`mid`) is ≥ 3:1 against primary text on dark themes (big hero numerals sit on
 *    it) and ≥ 4.5:1 on light themes (light heroes carry labels too);
 *  - recovery green / amber / red keep their hues in every theme (they encode status).
 */
object ThemeFactory {

    /**
     * How a theme re-tones the Pulse palettes. [chroma] scales colourfulness (Dark Silver 0.5, Cyberpunk 1.1);
     * hues move [pull] of the way toward the nearest of [anchors] (OKLCH degrees), except status palettes.
     */
    data class Style(val chroma: Float = 1f, val anchors: List<Double> = emptyList(), val pull: Float = 0f, val deepChroma: Float = chroma)

    data class Spec(
        val id: String, val name: String, val dark: Boolean,
        val surface: SurfaceTokens, val glass: GlassTokens, val text: TextTokens, val hue: HueTokens, val brand: Atmos,
        val style: Style,
        /** v1.0.1 non-colour hooks; default = the v1.0 look. */
        val look: LookTokens = LookTokens.Default,
    )

    // v1.3.8: derive from the frozen v0.9 Pulse look, so the purple Pulse preset never re-tones the other themes
    private val pulse get() = Presets.PulseV09

    fun build(s: Spec): PulseTokens {
        // v1.0.1: a page-ink theme (saturated page, light cards) draws accents inside cards, so they are checked against the card surfaces only
        val surfaces = if (s.look.pageInk != null || s.look.saturatedPage) listOf(s.surface.tile, s.look.panel.under(s.glass, s.surface.page))
                       else listOf(s.surface.page, s.surface.tile, s.glass.surfaceUnder)
        val tone = Toner(s)
        fun ui(c: Color) = ColorMath.ensureContrast(c, surfaces, ColorMath.AA_UI)
        val hue = s.hue.let { h ->
            HueTokens(ui(h.green), ui(h.lime), ui(h.yellow), ui(h.orange), ui(h.red), ui(h.cyan), ui(h.teal), ui(h.blue), ui(h.purple), ui(h.pink))
        }
        val ex = Presets.PulseExtras.mapValues { (_, v) -> ui(tone.accent(v)) }
        val metric = MetricTokens(
            recovery = hue.green, strain = hue.cyan, sleep = hue.blue, coach = ex.getValue("coach"), bodyScan = ex.getValue("body_scan"),
            pulseAge = ex.getValue("pulse_age"), meditation = ex.getValue("meditation"), hr = hue.red, hrv = hue.purple, rhr = hue.pink,
            spo2 = hue.cyan, breathing = hue.teal, debt = hue.purple, bedwake = ex.getValue("bedwake"), steps = hue.lime,
            water = ex.getValue("water"), weight = ex.getValue("weight"), meals = hue.orange, bp = ex.getValue("bp"),
            supplements = hue.lime, checkin = hue.teal, ecg = ex.getValue("ecg"), train = hue.lime, figure = ex.getValue("figure"),
        )
        val pa = pulse.atmos
        val atmos = AtmosTokens(
            recovery = tone.atmos(pa.recovery, locked = true), recoveryMid = tone.atmos(pa.recoveryMid, locked = true),
            recoveryLow = tone.atmos(pa.recoveryLow, locked = true), strain = tone.atmos(pa.strain), sleep = tone.atmos(pa.sleep),
            train = tone.atmos(pa.train), trainHero = tone.atmos(pa.trainHero), dusk = tone.atmos(pa.dusk), graphite = tone.atmos(pa.graphite),
            sunset = tone.atmos(pa.sunset), sunsetCard = tone.atmos(pa.sunsetCard), sunsetCardStops = tone.cardStops(pa.sunsetCardStops),
            rest = tone.atmos(pa.rest), age = tone.atmos(pa.age), xray = tone.atmos(pa.xray), heart = tone.atmos(pa.heart),
            mind = tone.atmos(pa.mind), bp = tone.atmos(pa.bp), ecg = tone.atmos(pa.ecg), medCalm = tone.atmos(pa.medCalm),
            medFocus = tone.atmos(pa.medFocus), medSleep = tone.atmos(pa.medSleep), medRecovery = tone.atmos(pa.medRecovery),
            medBox = tone.atmos(pa.medBox), medOpen = tone.atmos(pa.medOpen), medHome = tone.atmos(pa.medHome),
            sky = pa.sky.let { k ->
                SkyTokens(tone.sky(k.recovery), tone.sky(k.recoveryLow), tone.sky(k.strain), tone.sky(k.detail), tone.sky(k.meal),
                    tone.sky(k.history), tone.sky(k.supplements), tone.sky(k.bodyScan), tone.sky(k.coach), tone.sky(k.settings),
                    tone.sky(k.pulseAge), tone.sky(k.train), tone.sky(k.historyWeek), tone.sky(k.historyMonth), tone.sky(k.sunset))
            },
            ember = if (s.dark) tone.dark(pa.ember, s.style.chroma) else ColorMath.fromLch(0.88, 0.07, tone.pull(55.0, false)),
            vignette = if (s.dark) 0.35f else 0f,
            grain = if (s.dark) 0.035f else 0.018f,
        )
        val brand = tone.brand(s.brand, surfaces)
        val chart = ChartTokens(
            grid = s.glass.line(0.06f), axis = s.text.tertiary,
            heat = listOf(0f to hue.blue, 0.35f to hue.cyan, 0.7f to lerp(hue.orange, hue.yellow, 0.5f), 1f to hue.red),
            sleepMeter = if (s.dark) listOf(s.surface.barBase, atmos.sleep.deep, atmos.sleep.glow, atmos.sleep.hi)
                         else listOf(s.surface.barBase, atmos.sleep.deep, atmos.sleep.mid, atmos.sleep.glow),
            bedWake = listOf(atmos.sunsetCardStops[1], atmos.sunsetCardStops[2]),
            protein = ex.getValue("protein"), carbs = ex.getValue("carbs"), fat = ex.getValue("fat"), bmiLow = atmos.age.deep,
            ageYounger = if (s.dark) ColorMath.ensureContrast(tone.dark(Presets.PulseExtras.getValue("age_younger"), s.style.chroma), surfaces, 4.5) else ex.getValue("age_younger"),
            ageOlder = ex.getValue("age_older"), trainGlow = atmos.trainHero.mid.copy(alpha = 0.2f), barInk = s.text.ink,
        )
        val dock = if (s.dark) DockTokens(
            fill = lerp(s.surface.page, s.surface.tile, 0.5f).copy(alpha = 0.95f), sheenTop = s.glass.shine(0.09f), sheenBottom = s.glass.shine(0.02f),
            borderTop = s.glass.line(0.22f), borderBottom = s.glass.line(0.05f), shadow = Color.Black.copy(alpha = 0.8f),
            iconIdle = s.text.secondary, iconActive = s.text.primary, badge = hue.lime,
        ) else DockTokens(
            fill = s.surface.tile.copy(alpha = 0.94f), sheenTop = s.glass.shine(0.7f), sheenBottom = s.glass.shine(0.0f),
            borderTop = s.glass.line(0.16f), borderBottom = s.glass.line(0.22f), shadow = s.glass.shadow.copy(alpha = 0.22f),
            iconIdle = s.text.secondary, iconActive = s.text.primary, badge = hue.lime,
        )
        return PulseTokens(
            id = s.id, name = s.name, dark = s.dark, surface = s.surface, glass = s.glass, text = s.text, hue = hue, metric = metric,
            status = StatusTokens(success = hue.green, warn = if (s.dark) hue.yellow else hue.orange, error = hue.red, info = if (s.dark) hue.cyan else hue.blue),
            atmos = atmos, chart = chart, dock = dock, xray = tone.xray(Presets.PulseXray), brand = brand, look = s.look,
        )
    }

    /**
     * How much of a style's hue pull applies at hue distance [d] (degrees) from the nearest anchor: full up to 60°,
     * fading smoothly to none at 100°. A far hue is a different colour family, and dragging it part-way produced mud
     * (Barbie's lime train palette turned khaki at 140° from pink).
     */
    internal fun pullFade(d: Double): Double {
        val t = ((d - 60.0) / 40.0).coerceIn(0.0, 1.0)
        return 1.0 - t * t * (3 - 2 * t)
    }

    /** Per-theme colour moves. */
    internal class Toner(private val s: Spec) {
        private val st = s.style
        private val brandHue = ColorMath.toLch(s.brand.glow).h

        fun pull(h: Double, locked: Boolean): Double {
            if (locked || st.anchors.isEmpty() || st.pull <= 0f) return h
            val a = st.anchors.minBy { ColorMath.hueDistance(h, it) }
            var d = (a - h) % 360.0
            if (d > 180) d -= 360.0
            if (d < -180) d += 360.0
            val w = st.pull * pullFade(kotlin.math.abs(d))
            return ((h + d * w) % 360.0 + 360.0) % 360.0
        }

        fun dark(c: Color, chroma: Float, locked: Boolean = false): Color {
            val p = ColorMath.toLch(c); return ColorMath.fromLch(p.l, p.c * chroma, pull(p.h, locked))
        }

        /** A metric accent: same lightness on dark themes; on light themes taken down to a mid tone that reads on white. */
        fun accent(c: Color): Color {
            val p = ColorMath.toLch(c)
            return if (s.dark) ColorMath.fromLch(p.l, p.c * st.chroma, pull(p.h, false))
            else ColorMath.fromLch(min(p.l, 0.60), max(p.c, 0.09) * st.chroma, pull(p.h, false))
        }

        fun atmos(a: Atmos, locked: Boolean = false): Atmos {
            val txt = listOf(s.text.primary)
            return if (s.dark) Atmos(
                hi = dark(a.hi, st.chroma, locked), mid = ColorMath.ensureContrast(dark(a.mid, st.chroma, locked), txt, ColorMath.AA_LARGE),
                deep = dark(a.deep, st.deepChroma, locked), glow = dark(a.glow, st.chroma, locked), ink = s.text.ink,
            ) else {
                val m = ColorMath.toLch(a.mid); val g = ColorMath.toLch(a.glow)
                val h = pull(m.h, locked)
                Atmos(
                    hi = ColorMath.fromLch(0.975, min(m.c * 0.22, 0.035), h),
                    mid = ColorMath.ensureContrast(ColorMath.fromLch(0.83, min(m.c * 0.5, 0.115) * st.chroma, h), txt, ColorMath.AA_TEXT),
                    deep = ColorMath.fromLch(0.935, min(m.c * 0.22, 0.05) * st.chroma, h),
                    glow = ColorMath.fromLch(0.68, min(g.c * 0.85, 0.16) * st.chroma, pull(g.h, locked)),
                    ink = s.text.ink,
                )
            }
        }

        fun cardStops(stops: List<Color>): List<Color> = if (s.dark) stops.map { dark(it, st.chroma) } else {
            val ls = listOf(0.80, 0.83, 0.87, 0.92)
            stops.mapIndexed { i, c ->
                val p = ColorMath.toLch(c)
                ColorMath.ensureContrast(ColorMath.fromLch(ls[i.coerceAtMost(3)], min(p.c * 0.55, 0.12) * st.chroma, pull(p.h, false)), listOf(s.text.primary), ColorMath.AA_TEXT)
            }
        }

        /**
         * Hero sky (the tone above the colour fields). Dark: the Pulse night tone re-toned. Light: the Pulse skies are
         * near-black night colours whose hue means nothing on a light page (recovery's 0E2238 turned into a bluish-grey
         * band on Barbie / Aero), so the light sky is a page-light tone tinted with the theme brand; only the true
         * daylight skies (Pulse Age 6FA3B0, sunset 3E86C8: light and clearly chromatic) keep their own hue.
         */
        fun sky(c: Color): Color {
            if (s.dark) return dark(c, st.deepChroma)
            val p = ColorMath.toLch(c)
            val page = ColorMath.toLch(s.surface.page)
            val daylight = p.l > 0.45 && p.c > 0.06
            val h = if (daylight) pull(p.h, false) else brandHue
            val l = (page.l - 0.015).coerceIn(0.90, 0.975)
            val ch = if (daylight) 0.035 else 0.022
            return ColorMath.fromLch(l, ch * st.chroma, h)
        }

        fun brand(b: Atmos, surfaces: List<Color>): Atmos = Atmos(
            hi = b.hi,
            mid = ColorMath.ensureContrast(b.mid, listOf(s.text.primary), if (s.dark) ColorMath.AA_LARGE else ColorMath.AA_TEXT),
            deep = b.deep,
            glow = ColorMath.ensureContrast(b.glow, surfaces, ColorMath.AA_UI),
            ink = s.text.ink,
        )

        /** The x-ray viewer stays a dark instrument; only its tint follows the theme. */
        fun xray(x: XrayTokens): XrayTokens {
            val cs = if (s.dark) st.chroma else 1f
            fun t(c: Color) = dark(c, cs)
            return XrayTokens(t(x.panel), t(x.flesh), t(x.fleshMid), t(x.fleshDeep), t(x.bloom), t(x.rim), t(x.bone), t(x.region),
                t(x.regionLine), t(x.scan), t(x.scanLine), t(x.chromaA), t(x.chromaB), t(x.ring), t(x.tick), t(x.heatCool), t(x.heatGlow))
        }
    }
}
