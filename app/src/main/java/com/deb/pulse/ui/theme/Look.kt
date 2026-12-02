package com.deb.pulse.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import com.deb.pulse.R
import com.deb.pulse.ui.LocalPulseTokens
import com.deb.pulse.ui.LocalPulseType
import com.deb.pulse.ui.PulseType
import com.deb.pulse.ui.fx.Atmos

/**
 * v1.0.1 non-colour theme hooks ("look"): what a preset may choose beyond colour. Every field defaults to the v1.0
 * look, so a preset that does not set [PulseTokens.look] renders pixel-identically to v1.0 (Pulse, Dark Silver,
 * Frutiger Aero, custom image themes). Documented in roadmap/v1.0.1/hooks.md.
 *
 *  - [type]    font families per role, label case + tracking, numeral style / weight
 *  - [panel]   card surface recipe (glass, pearl glass, console frame, or a custom [PanelPainter])
 *  - [accent]  one atmosphere for every *active control* (primary button, dock active tab, toggle on, selected chip)
 *  - [button]  primary button finish (gradient, glossy, flat)
 *  - [pageInk] text colours for content that sits directly on the page (only for themes whose page is a saturated
 *              mid-tone, e.g. Barbie hot pink, where card ink and page ink must differ); see [OnPage] / [OnCard]
 *  - [data]    chart / data-encoding palette (series, selected segment highlight)
 */
@Immutable
data class LookTokens(
    val type: TypeSpec = TypeSpec(),
    val panel: PanelSpec = PanelSpec(),
    val accent: Atmos? = null,
    val button: ButtonFinish = ButtonFinish.Gradient,
    val pageInk: TextTokens? = null,
    val data: DataPalette? = null,
    /** Dock active-tab blob (light themes want a pale blob behind dark ink); null = [accent] ?: the tab's own atmosphere. */
    val tab: Atmos? = null,
    /** v1.0.1 draw-only component skin (EVA Console); null = v1.0 components. See Skin.kt. */
    val skin: Skin? = null,
    /**
     * The page is a saturated mid-tone (Barbie hot pink) and heroes take its hue instead of the per-metric palettes.
     * Accents (charts, metric colours) are then contrast-checked against the cards they are drawn in, not the page;
     * text is still checked against the page.
     */
    val saturatedPage: Boolean = false,
) {
    /** [s] as a card label / overline in this theme's label case (callers used to `.uppercase()` themselves). */
    fun label(s: String): String = if (type.labelCase == LabelCase.Upper) s.uppercase() else s

    companion object { val Default = LookTokens() }
}

enum class LabelCase { Upper, Sentence }

/** Hero / metric numerals. Thin = v1.0 (ExtraLight/Light huge numerals). */
enum class NumeralStyle { Thin, Bold, Segmented, Mono }

/** Card surface recipe drawn by `Modifier.glass` / `tokenGlass` (GlassCard, tiles, Today cards, sheets' cards). */
enum class PanelStyle { Glass, Pearl, Console }

enum class ButtonFinish { Gradient, Glossy, Flat }

/** Font family per text role. [display]: titles, headlines; [body]: body, small, units, buttons, dock; [label]: caps labels / overlines; [numeral]: hero values. */
@Immutable
data class FontTokens(val display: FontFamily, val body: FontFamily, val label: FontFamily, val numeral: FontFamily) {
    companion object {
        val Inter: FontTokens get() = FontTokens(PulseFonts.Inter, PulseFonts.Inter, PulseFonts.Inter, PulseFonts.Inter)
    }
}

/** Bundled families (SIL OFL 1.1; licences in assets/licenses). */
object PulseFonts {
    val Inter: FontFamily get() = com.deb.pulse.ui.Sans
    val Jakarta = FontFamily(
        Font(R.font.jakarta_light, FontWeight.Light), Font(R.font.jakarta_regular, FontWeight.Normal),
        Font(R.font.jakarta_medium, FontWeight.Medium), Font(R.font.jakarta_semibold, FontWeight.SemiBold),
        Font(R.font.jakarta_bold, FontWeight.Bold), Font(R.font.jakarta_extrabold, FontWeight.ExtraBold),
    )
    val Rajdhani = FontFamily(
        Font(R.font.rajdhani_regular, FontWeight.Normal), Font(R.font.rajdhani_medium, FontWeight.Medium),
        Font(R.font.rajdhani_semibold, FontWeight.SemiBold), Font(R.font.rajdhani_bold, FontWeight.Bold),
    )
    val PlexMono = FontFamily(
        Font(R.font.plexmono_regular, FontWeight.Normal), Font(R.font.plexmono_medium, FontWeight.Medium),
        Font(R.font.plexmono_semibold, FontWeight.SemiBold),
    )
    /** DSEG7 Classic: digits, '-', '.', ':' and a few letters only. Use for numerals, never for words. */
    val Seg7 = FontFamily(
        Font(R.font.dseg7_light, FontWeight.Light), Font(R.font.dseg7_regular, FontWeight.Normal), Font(R.font.dseg7_bold, FontWeight.Bold),
    )
}

/**
 * Typography choices. All-null / Inter / Upper / Thin = the v1.0 type ramp exactly.
 * [labelTracking] replaces the letter spacing of the caps roles (label, overline); [labelWeight] their weight.
 * [numeralWeight] overrides the weight of the numeral roles (display, hero, big, num); [titleWeight] of title/headline.
 * [fontScale] multiplies font sizes per role family (e.g. Rajdhani runs small: 1.08) — keep 1 unless the face needs it.
 */
@Immutable
data class TypeSpec(
    val fonts: FontTokens? = null,
    val labelCase: LabelCase = LabelCase.Upper,
    val labelTracking: TextUnit = TextUnit.Unspecified,
    val labelWeight: FontWeight? = null,
    val numeral: NumeralStyle = NumeralStyle.Thin,
    val numeralWeight: FontWeight? = null,
    val numeralTracking: TextUnit = TextUnit.Unspecified,
    val titleWeight: FontWeight? = null,
    val bodyWeight: FontWeight? = null,
    val numeralScale: Float = 1f,
    val bodyScale: Float = 1f,
    /** v1.0.1 EVA: a tight text bloom on the numeral roles (primary readouts); null = none (every other preset). */
    val numeralShadow: androidx.compose.ui.graphics.Shadow? = null,
) {
    val isDefault: Boolean get() = this == TypeSpec()

    enum class Role { Numeral, Title, Body, Label }

    /** Applies this spec to a base v1.0 style of [role]. Returns [base] itself when nothing changes (pixel identity). */
    fun apply(base: TextStyle, role: Role): TextStyle {
        if (isDefault) return base
        var s = base
        val f = fonts
        when (role) {
            Role.Numeral -> {
                if (f != null) s = s.copy(fontFamily = f.numeral)
                val w = numeralWeight ?: when (numeral) { NumeralStyle.Bold -> FontWeight.Bold; else -> null }
                if (w != null) s = s.copy(fontWeight = w)
                if (numeralTracking.isSpecified) s = s.copy(letterSpacing = numeralTracking)
                else if (numeral == NumeralStyle.Bold) s = s.copy(letterSpacing = base.letterSpacing * 0.5f)
                if (numeral == NumeralStyle.Segmented || numeral == NumeralStyle.Mono) s = s.copy(fontFeatureSettings = null)
                if (numeralScale != 1f && base.fontSize.isSpecified) s = s.copy(fontSize = base.fontSize * numeralScale)
                if (numeralShadow != null) s = s.copy(shadow = numeralShadow)
            }
            Role.Title -> {
                if (f != null) s = s.copy(fontFamily = f.display)
                if (titleWeight != null) s = s.copy(fontWeight = titleWeight)
                if (bodyScale != 1f && base.fontSize.isSpecified) s = s.copy(fontSize = base.fontSize * bodyScale)
            }
            Role.Body -> {
                if (f != null) s = s.copy(fontFamily = f.body)
                if (bodyWeight != null && (base.fontWeight ?: FontWeight.Normal) == FontWeight.Normal) s = s.copy(fontWeight = bodyWeight)
                if (bodyScale != 1f && base.fontSize.isSpecified) s = s.copy(fontSize = base.fontSize * bodyScale)
            }
            Role.Label -> {
                if (f != null) s = s.copy(fontFamily = f.label)
                if (labelWeight != null) s = s.copy(fontWeight = labelWeight)
                if (labelTracking.isSpecified) s = s.copy(letterSpacing = labelTracking)
                if (bodyScale != 1f && base.fontSize.isSpecified) s = s.copy(fontSize = base.fontSize * bodyScale)
            }
        }
        return s
    }
}

/**
 * Card surface recipe. [Glass] = v1.0 frosted glass (tokens.glass). [Pearl]: translucent pearl gradient [top] → [bottom]
 * over the page, a fine light [rim] all round (brightest at the top), a soft coloured drop shadow ([GlassTokens.dropShadow])
 * and a faint diagonal pearl [sheen]; metric inner glows are scaled by [glowScale]. [Console]: flat [GlassTokens.base],
 * chamfered corners ([chamfer] dp) with a 1 dp [rim] outline and corner ticks. [painter] (optional) replaces the whole
 * recipe: it is called inside the card bounds with the card's outline path (EVA owns its own painter).
 */
@Immutable
data class PanelSpec(
    val style: PanelStyle = PanelStyle.Glass,
    val top: Color = Color.Unspecified,
    val bottom: Color = Color.Unspecified,
    val rim: Color = Color.Unspecified,
    val sheen: Float = 0f,
    val glowScale: Float = 1f,
    val chamfer: Float = 10f,
    val painter: PanelPainter? = null,
) {
    /** The opaque-equivalent colour text sits on (for contrast checks), given the [page] behind it. */
    fun under(g: GlassTokens, page: Color): Color = when (style) {
        PanelStyle.Pearl -> ColorMath.over(androidx.compose.ui.graphics.lerp(top, bottom, 0.5f), page)
        else -> ColorMath.over(g.surfaceUnder, page)
    }
}

/** A custom card painter (EVA console). Draw the background + frame of a card of [size] whose outline is [path]. */
fun interface PanelPainter {
    fun DrawScope.paint(path: Path, size: Size, a: Atmos?, glow: Float, g: GlassTokens)
}

/** Chart / data palette: [series] for multi-series charts, [highlight] for the selected segment / point (Citrus tangerine). */
@Immutable
data class DataPalette(val series: List<Color>, val highlight: Color)

// ----------------------------------------------------------------------------------------------- page vs card ink

/** The card-ink tokens while inside an [OnPage] scope (null outside, or when the theme has no page ink). */
internal val LocalCardTokens = staticCompositionLocalOf<PulseTokens?> { null }

/**
 * Content that sits directly on the page (screen titles, heroes, section labels on the page). On themes with
 * [LookTokens.pageInk] (Barbie: light ink on the hot-pink page) the text tokens / type inside switch to page ink; on every
 * other theme this is a no-op. Glass components inside (GlassCard, pills, chips, dock) switch back with [OnCard].
 */
@Composable
fun OnPage(content: @Composable () -> Unit) {
    val tk = LocalPulseTokens.current
    val ink = tk.look.pageInk
    if (ink == null || LocalCardTokens.current != null) { content(); return }
    val pt = remember(tk) { tk.copy(text = ink) }
    val ty = remember(pt) { PulseType.of(pt) }
    CompositionLocalProvider(LocalPulseTokens provides pt, LocalPulseType provides ty, LocalCardTokens provides tk, content = content)
}

/** Restores card ink inside an [OnPage] scope (every glass surface wraps its content in this). No-op elsewhere. */
@Composable
fun OnCard(content: @Composable () -> Unit) {
    val card = LocalCardTokens.current
    if (card == null) { content(); return }
    val ty = remember(card) { PulseType.of(card) }
    CompositionLocalProvider(LocalPulseTokens provides card, LocalPulseType provides ty, LocalCardTokens provides null, content = content)
}

/** The card-ink tokens wherever you are (inside an [OnPage] scope too): for glass components that compute their own colours. */
@Composable
fun cardTokens(): PulseTokens = LocalCardTokens.current ?: LocalPulseTokens.current

/** True inside an [OnPage] scope of a page-ink theme. */
@Composable
fun onPageInk(): Boolean = LocalCardTokens.current != null

/** [PulseType] in card ink wherever you are (see [cardTokens]). */
@Composable
fun cardType(): PulseType {
    val card = LocalCardTokens.current ?: return LocalPulseType.current
    return remember(card) { PulseType.of(card) }
}
