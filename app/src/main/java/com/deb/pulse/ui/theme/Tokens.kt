package com.deb.pulse.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.deb.pulse.ui.fx.Atmos

/**
 * v1.0 semantic design tokens. Every screen, chart, dialog, input, dock, empty and error state reads colour from
 * here (via `PulseTheme.tokens`) instead of hard-coded `Color(0x…)` / `P.*` / `Atmo.*`. [PulseDefault] is the exact
 * v0.9 look, so a migrated screen renders pixel-identical under the default theme.
 *
 * Groups:
 *  - [surface]  opaque backgrounds (page, tiles, sheets, tracks, hero fade target)
 *  - [glass]    frosted-glass recipe (base under glass, translucent tint, hairlines, highlights) + alpha helpers
 *  - [text]     primary / secondary / tertiary + muted/soft greys and inks for bright fills
 *  - [hue]      the ten named hues (the old P.Green … P.Pink), tuned per theme but keeping their meaning
 *  - [metric]   one accent per metric card (recovery, strain, sleep, heart …)
 *  - [status]   success / warn / error / info
 *  - [atmos]    atmospheric palettes (hero / card glow) per metric, plus hero sky colours
 *  - [chart]    ramps and chart chrome
 *  - [dock]     the bottom dock
 *  - [xray]     the body-scan instrument (stays a dark instrument surface in every theme)
 */
@Immutable
data class PulseTokens(
    val id: String,
    val name: String,
    /** Dark base (light status-bar icons). Light themes flip system bars and Material's colour scheme. */
    val dark: Boolean,
    val surface: SurfaceTokens,
    val glass: GlassTokens,
    val text: TextTokens,
    val hue: HueTokens,
    val metric: MetricTokens,
    val status: StatusTokens,
    val atmos: AtmosTokens,
    val chart: ChartTokens,
    val dock: DockTokens,
    val xray: XrayTokens,
    /** The theme's own accent (selection rings, primary buttons without a metric, focus). */
    val brand: Atmos,
    /** v1.0.1 non-colour hooks (fonts, label case, panel recipe, active accent, button finish, page ink, data palette). */
    val look: LookTokens = LookTokens.Default,
) {
    /** v1.0.1: the colour text actually sits on inside a card (glass, or pearl composited over the page). */
    val cardUnder: Color get() = look.panel.under(glass, surface.page)

    /** Surfaces card text / accents sit on: page (unless the page has its own ink), tile and the card surface. */
    val textSurfaces: List<Color> get() = if (look.pageInk != null) listOf(surface.tile, cardUnder) else listOf(surface.page, surface.tile, glass.surfaceUnder)

    /** Surfaces accents / data colours are drawn on (cards only on saturated-page themes). */
    val accentSurfaces: List<Color> get() = if (look.pageInk != null || look.saturatedPage) listOf(surface.tile, cardUnder) else listOf(surface.page, surface.tile, glass.surfaceUnder)

    /** [c] as a text colour: unchanged when it already reads at AA (4.5:1) on this theme's tiles, else tone-shifted. */
    fun readable(c: Color, min: Double = ColorMath.AA_TEXT): Color =
        ColorMath.ensureContrast(c, textSurfaces, min)

    /**
     * v1.0.1: de-emphasised text. Dark themes keep the v1.0 `text.primary` at alpha [a] (pixel-identical); light themes use
     * solid `text.secondary` (alpha-reduced dark ink fell below AA on tinted pages / heroes, e.g. Barbie's hot pink).
     */
    fun textDim(a: Float): Color = if (dark) text.primary.copy(alpha = a) else if (a >= 0.88f) text.primary else text.secondary

    /** v1.0.1: the atmosphere active controls use: [LookTokens.accent] when the theme sets one, else [a] (else brand). */
    fun active(a: Atmos?): Atmos = look.accent ?: a?.let { Presets.mapStatic(this, it) } ?: brand

    /** Ink for text / glyphs drawn ON a bright fill [c] (pill labels, check marks on accent discs). */
    fun inkOn(c: Color): Color = ColorMath.inkOnAa(c, text.ink)

    // v1.0 wave B: members (no import needed at call sites); the same-named extensions in Components.kt / ThemeKit.kt
    // are kept for source compatibility and are shadowed by these.
    /** Outline for unselected controls (toggle off, radio rings): ≥ 3:1 on page, tile, glass and sheet (WCAG 1.4.11). */
    val controlLine: Color
        get() = ColorMath.ensureContrast(text.tertiary, textSurfaces + surface.sheet, ColorMath.AA_UI)

    /** The gradient a primary button draws for [a] (also the GlassToggle "on" track); its start-stop ink reads at AA. */
    fun buttonStops(a: Atmos): List<Color> {
        val ink = inkOn(a.mid)
        return listOf(a.mid, ColorMath.ensureContrast(androidx.compose.ui.graphics.lerp(a.mid, a.hi, 0.6f), listOf(ink), ColorMath.AA_TEXT))
    }

    /** A meter / bar gradient for [a]: bar base → deep → mid → hi (replaces `Atmos.bar`). */
    fun bar(a: Atmos): List<Color> = listOf(surface.barBase, a.deep, a.mid, a.hi)
}

@Immutable
data class SurfaceTokens(
    /** Page background (P.Bg). */
    val page: Color,
    /** Plain tile (P.Tile). */
    val tile: Color,
    /** Raised tile / selected row / Material surfaceVariant (P.TileHi). */
    val raised: Color,
    /** Dialogs and bottom sheets (TrainUi 0xFF141417). */
    val sheet: Color,
    /** Floating capsule bars over content (MetricHistory 0xE6141418). */
    val overlay: Color,
    /** Opaque progress / slider track (P.Track). */
    val track: Color,
    /** Atmospheric heroes and gradient tails fade into this (= page). */
    val fade: Color,
    /** First stop of gradient bars and static hero brushes (Fx 0xFF050505). */
    val barBase: Color,
    /** Modal scrim behind sheets / photo viewers (Color.Black.copy(alpha≈0.55–0.72)). */
    val scrim: Color,
    /** Exercise thumbnails / media wells (Color.Black boxes behind figures). */
    val media: Color,
)

@Immutable
data class GlassTokens(
    /** Opaque base drawn under every glass tile (Fx.glass 0xFF0B0B0D). */
    val base: Color,
    /** Opaque plate under glass pills and knobs (Pills 0xFF111114). */
    val plate: Color,
    /** Opaque plate under glass chips (Pills 0xFF101013). */
    val chipPlate: Color,
    /** Translucent tint laid over [base] (White on dark themes). Use with [fillAlpha]. */
    val tint: Color,
    /** Default glass fill alpha (Fx.glass fill = 0.055). */
    val fillAlpha: Float,
    /** Small glass chips / circles (P.Glass 0x14FFFFFF). */
    val chip: Color,
    /** 1 px separators and outlines (P.Hair 0x2EFFFFFF). */
    val hairline: Color,
    /** Glass border gradient: top light, middle, bottom. */
    val borderTop: Color,
    val borderMid: Color,
    val borderBottom: Color,
    /** Colour of strokes / outlines drawn as `Color.White.copy(alpha = a)` (use [line]). */
    val lineColor: Color,
    val lineGain: Float,
    /** Colour of translucent fills / tracks drawn as `Color.White.copy(alpha = a)` (use [fill]). */
    val fillColor: Color,
    val fillGain: Float,
    /** Highlights, sheen sweeps, top gloss (white on every theme; [shineGain] tones it down on light ones). */
    val shineGain: Float,
    /** Shadows and blooms under knobs and the dock (Color.Black). */
    val shadow: Color,
    /** Multiplier for metric inner glows / rim lights (light themes glow softer). */
    val glowGain: Float,
    /** Soft drop shadow under tiles (Transparent on dark themes; light themes use it to bound cards). */
    val dropShadow: Color,
    /** Light knob (Pills/MedKit: White -> 0xFFD9DDE2). */
    val knobTop: Color,
    val knobBottom: Color,
    /** Dark ruler knob (Ruler 0xFF3A3A3F -> 0xFF1C1C20, core 0xFF26262B). */
    val knobDarkTop: Color,
    val knobDarkBottom: Color,
    val knobDarkCore: Color,
) {
    /** Replacement for `Color.White.copy(alpha = a)` used as a translucent fill or track. */
    fun fill(a: Float): Color = fillColor.copy(alpha = (a * fillGain).coerceIn(0f, 1f))
    /** Replacement for `Color.White.copy(alpha = a)` used as a stroke, border or divider. */
    fun line(a: Float): Color = lineColor.copy(alpha = (a * lineGain).coerceIn(0f, 1f))
    /** Replacement for `Color.White.copy(alpha = a)` used as a highlight / sheen / gloss. */
    fun shine(a: Float): Color = Color.White.copy(alpha = (a * shineGain).coerceIn(0f, 1f))
    /** The visible colour of a default glass tile (tint at fill × 1.35 over the base), for contrast checks. */
    val surfaceUnder: Color get() = ColorMath.over(tint.copy(alpha = (fillAlpha * 1.35f).coerceIn(0f, 1f)), base)
}

@Immutable
data class TextTokens(
    /** Values, titles, body (P.White). */
    val primary: Color,
    /** Labels, units, captions (P.Grey). */
    val secondary: Color,
    /** De-emphasised / disabled / future (P.DimGrey). */
    val tertiary: Color,
    /** Quiet numerals in calendars (HistoryScreens 0xFF9AA0AA). */
    val muted: Color,
    /** Neutral glass-pill label (TrainUi 0xFFC9CDD3). */
    val soft: Color,
    /** Near-black ink on bright accent fills (CheckBurst 0xFF0A1402 family). */
    val ink: Color,
)

/** The ten named hues (old P.*). Each keeps its meaning (green good, red bad …) in every theme. */
@Immutable
data class HueTokens(
    val green: Color, val lime: Color, val yellow: Color, val orange: Color, val red: Color,
    val cyan: Color, val teal: Color, val blue: Color, val purple: Color, val pink: Color,
) {
    /** Low -> high (P.Spectrum). */
    val spectrum: List<Color> get() = listOf(red, orange, yellow, lime, green)
    /** Good -> bad (P.Meter). */
    val meter: List<Color> get() = listOf(green, lime, yellow, orange, red)
}

/** One accent per metric card (DashEdit's chip colours, detail headers). */
@Immutable
data class MetricTokens(
    val recovery: Color, val strain: Color, val sleep: Color, val coach: Color, val bodyScan: Color, val pulseAge: Color,
    val meditation: Color, val hr: Color, val hrv: Color, val rhr: Color, val spo2: Color, val breathing: Color,
    val debt: Color, val bedwake: Color, val steps: Color, val water: Color, val weight: Color, val meals: Color,
    val bp: Color, val supplements: Color, val checkin: Color, val ecg: Color, val train: Color,
    /** Exercise stick-figure neon (FigureView FigureLime 0xFFB9FF2C). */
    val figure: Color,
) {
    /** Card-id lookup (DashEdit.metricColor). */
    fun of(id: String): Color? = when (id) {
        "coach" -> coach; "recovery" -> recovery; "strain" -> strain; "sleep" -> sleep; "body_scan" -> bodyScan
        "pulse_age" -> pulseAge; "meditation" -> meditation; "hr" -> hr; "hrv" -> hrv; "rhr" -> rhr
        "spo2" -> spo2; "breathing" -> breathing; "debt" -> debt; "bedwake" -> bedwake; "steps" -> steps
        "water" -> water; "weight" -> weight; "meals" -> meals; "bp" -> bp; "supplements" -> supplements
        "checkin" -> checkin; "ecg" -> ecg; "train" -> train
        else -> null
    }
    val all: List<Pair<String, Color>> get() = listOf("recovery" to recovery, "strain" to strain, "sleep" to sleep, "coach" to coach,
        "body_scan" to bodyScan, "pulse_age" to pulseAge, "meditation" to meditation, "hr" to hr, "hrv" to hrv, "rhr" to rhr,
        "spo2" to spo2, "breathing" to breathing, "debt" to debt, "bedwake" to bedwake, "steps" to steps, "water" to water,
        "weight" to weight, "meals" to meals, "bp" to bp, "supplements" to supplements, "checkin" to checkin, "ecg" to ecg,
        "train" to train, "figure" to figure)
}

@Immutable
data class StatusTokens(val success: Color, val warn: Color, val error: Color, val info: Color)

/**
 * Atmospheric palettes. Field names match the old `Atmo.*`, `LogAtmo.*`, `DashAtmo.*` and `MedTheme.*` objects so
 * migration is mechanical. [byName] / [nameOf] replace `Atmo.byName` / `Atmo.nameOf` (container-transform keys).
 */
@Immutable
data class AtmosTokens(
    val recovery: Atmos, val recoveryMid: Atmos, val recoveryLow: Atmos, val strain: Atmos, val sleep: Atmos,
    val train: Atmos, val trainHero: Atmos, val dusk: Atmos, val graphite: Atmos, val sunset: Atmos,
    val sunsetCard: Atmos, val sunsetCardStops: List<Color>, val rest: Atmos, val age: Atmos, val xray: Atmos,
    /** LogAtmo.Heart */ val heart: Atmos,
    /** LogAtmo.Mind */ val mind: Atmos,
    /** DashAtmo.Bp */ val bp: Atmos,
    /** DashAtmo.Ecg */ val ecg: Atmos,
    /** MedTheme.Calm / Focus / Sleep / Recovery / Box / Open / Home */
    val medCalm: Atmos, val medFocus: Atmos, val medSleep: Atmos, val medRecovery: Atmos, val medBox: Atmos,
    val medOpen: Atmos, val medHome: Atmos,
    val sky: SkyTokens,
    /** Ember tone the gradient-card hero tail passes through on its way to [SurfaceTokens.fade] (Fx 0xFF3A1406). */
    val ember: Color,
    /** Mesh-shader corner vignette (Fx MESH_SKSL 0.35); 0 on light themes, where darkening corners turns them grey. */
    val vignette: Float,
    /** Mesh-shader film grain amplitude (Fx MESH_SKSL 0.035). */
    val grain: Float,
) {
    private val named: Map<String, Atmos> get() = mapOf("Recovery" to recovery, "RecoveryMid" to recoveryMid, "RecoveryLow" to recoveryLow,
        "Strain" to strain, "Sleep" to sleep, "Train" to train, "TrainHero" to trainHero, "Dusk" to dusk, "Graphite" to graphite,
        "Sunset" to sunset, "SunsetCard" to sunsetCard, "Rest" to rest, "Age" to age, "Xray" to xray)
    fun byName(n: String?): Atmos = named[n] ?: recovery
    fun nameOf(a: Atmos): String? = named.entries.firstOrNull { it.value == a }?.key
    fun recoveryName(score: Int?) = when { score == null -> "Recovery"; score >= 67 -> "Recovery"; score >= 34 -> "RecoveryMid"; else -> "RecoveryLow" }
    fun recovery(score: Int?): Atmos = byName(recoveryName(score))
    /** Replaces Atmo.gradientStops: the card's exact stops for gradient cards, else null. */
    fun gradientStops(a: Atmos?): List<Color>? = if (a != null && a == sunsetCard) sunsetCardStops else null
    val all: List<Pair<String, Atmos>> get() = named.entries.map { it.key to it.value } + listOf("Heart" to heart, "Mind" to mind, "Bp" to bp, "Ecg" to ecg,
        "MedCalm" to medCalm, "MedFocus" to medFocus, "MedSleep" to medSleep, "MedRecovery" to medRecovery, "MedBox" to medBox, "MedOpen" to medOpen, "MedHome" to medHome)
}

/** The `sky =` colours passed to AtmosHero at each call site (the top-of-hero tone behind the colour fields). */
@Immutable
data class SkyTokens(
    /** HomeScreen recovery hero, score ≥ 67 (0xFF0E2238) / below (0xFF2A1A10). */
    val recovery: Color, val recoveryLow: Color,
    /** DetailScreen strain (0xFF060303) / every other detail (0xFF0A0A12). */
    val strain: Color, val detail: Color,
    /** MealPhotoFlow (0xFF0A0605). */ val meal: Color,
    /** MetricHistoryScreen (0xFF06070A). */ val history: Color,
    /** SupplementsScreen (0xFF06050C). */ val supplements: Color,
    /** BodyScan (0xFF04040C). */ val bodyScan: Color,
    /** CoachScreens (0xFF07070C). */ val coach: Color,
    /** Settings / onboarding Graphite hero (0xFF0C0E12). */ val settings: Color,
    /** PulseAgeScreen (0xFF6FA3B0). */ val pulseAge: Color,
    /** Train / live workout / history TrainHero (0xFF0B1A05). */ val train: Color,
    /** HistoryScreens week (0xFF060A1C) / month (0xFF07061A). */ val historyWeek: Color, val historyMonth: Color,
    /** Atmo.SunsetSky (0xFF3E86C8). */ val sunset: Color,
)

@Immutable
data class ChartTokens(
    /** Grid lines and axis ticks. */
    val grid: Color,
    /** Axis labels. */
    val axis: Color,
    /** Body heat ramp (BodyScan: 0xFF3B4BFF, 0xFF3AD6F0, 0xFFFFB347, 0xFFFF3B4E). */
    val heat: List<Pair<Float, Color>>,
    /** Sleep score meter (HomeScreen 0xFF050507, 0xFF2B1B6B, 0xFF8F7BFF, 0xFFC9C1FF). */
    val sleepMeter: List<Color>,
    /** Bed & wake bar (DayCharts 0xFF6B4FA0 -> 0xFFFF8A4C). */
    val bedWake: List<Color>,
    /** Meal macros (MealPhotoFlow protein 0xFF7FD6FF, carbs 0xFFFFC46B, fat 0xFFFF8FB1). */
    val protein: Color, val carbs: Color, val fat: Color,
    /** BMI meter low stop (MetricHistory 0xFF0B2E31). */
    val bmiLow: Color,
    /** Pulse Age: younger silver (0xFFD9E4E8) / older warm (0xFFFFB27A). */
    val ageYounger: Color, val ageOlder: Color,
    /** Training-history glow behind the week strip (HistoryScreens 0x332A5A08). */
    val trainGlow: Color,
    /** Label ink on a filled progress bar (Pills 0xFF140A02). */
    val barInk: Color,
)

@Immutable
data class DockTokens(
    /** Dock body fill (Dock 0xF20C0C0F, 95 % so list text reads through). */
    val fill: Color,
    /** Top sheen on the body (White 0.09 -> 0.02). */
    val sheenTop: Color, val sheenBottom: Color,
    /** Body outline (White 0.22 -> 0.05). */
    val borderTop: Color, val borderBottom: Color,
    /** Shadow bloom under the dock (Black @ 0.8). */
    val shadow: Color,
    /** Idle / active icon + label (P.Grey -> White). */
    val iconIdle: Color, val iconActive: Color,
    /** Notification dot (P.Lime). */
    val badge: Color,
)

/** Body scan x-ray instrument (BodyScan.kt). A dark viewer in every theme, only its tint follows the theme. */
@Immutable
data class XrayTokens(
    val panel: Color,
    val flesh: Color, val fleshMid: Color, val fleshDeep: Color, val bloom: Color,
    val rim: Color, val bone: Color, val region: Color, val regionLine: Color,
    val scan: Color, val scanLine: Color, val chromaA: Color, val chromaB: Color, val ring: Color, val tick: Color,
    val heatCool: Color, val heatGlow: Color,
)
