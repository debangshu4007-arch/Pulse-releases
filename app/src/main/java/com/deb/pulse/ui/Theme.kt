package com.deb.pulse.ui

import android.app.Activity
import android.content.ContextWrapper
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalInspectionMode
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.ThemeController
import com.deb.pulse.ui.theme.lerpTokens
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.deb.pulse.R

/**
 * v0.x palette constants. Since v1.0 these are the *Pulse default* values only: new and migrated code reads
 * `PulseTheme.tokens` (see roadmap/v1.0/theme-migration.md); P stays until wave B has migrated every screen.
 */
object P {
    val Bg = Color(0xFF000000)
    val Tile = Color(0xFF0E0E10)
    val Glass = Color(0x14FFFFFF)
    val Hair = Color(0x2EFFFFFF)
    val TileHi = Color(0xFF17171A)
    val Track = Color(0xFF26262B)
    val White = Color(0xFFFFFFFF)
    val Grey = Color(0xFF9C9CA1)
    val DimGrey = Color(0xFF4A4A50)

    val Green = Color(0xFF2BE38B)
    val Lime = Color(0xFF9BEA3A)
    val Yellow = Color(0xFFFFD23F)
    val Orange = Color(0xFFFF8A1F)
    val Red = Color(0xFFFF3B4E)
    val Cyan = Color(0xFF3AD6F0)
    val Teal = Color(0xFF22C7B8)
    val Blue = Color(0xFF4C7DFF)
    val Purple = Color(0xFFB45CFF)
    val Pink = Color(0xFFFF4FA3)

    val Spectrum = listOf(Red, Orange, Yellow, Lime, Green)
    val Meter = listOf(Green, Lime, Yellow, Orange, Red)
}

/**
 * v0.8: Inter (rsms/inter 4.1, SIL OFL 1.1, bundled; licence in assets/licenses/Inter-OFL.txt) everywhere, with
 * tabular figures on every numeric style. [Condensed] is kept as a name for the small caps labels but is Inter too.
 */
val Sans = FontFamily(
    Font(R.font.inter_extralight, FontWeight.ExtraLight),
    Font(R.font.inter_light, FontWeight.Light),
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)
val Condensed = Sans

/** v1.0 base type ramp (Inter). [T] / [PulseType] apply the active theme's [com.deb.pulse.ui.theme.TypeSpec] on top. */
object TBase {
    /** Inter's tnum also makes - . , : and space tabular ("heart - rate"), so only the numeric styles use it. */
    internal const val TNUM = "tnum"
    /** Huge thin numerals (hero values, live clock, ruler readout). */
    val Display = TextStyle(fontFamily = Sans, fontWeight = FontWeight.ExtraLight, fontSize = 72.sp, color = P.White, fontFeatureSettings = TNUM, letterSpacing = (-2.4).sp, lineHeight = 76.sp)
    val Hero = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Light, fontSize = 50.sp, color = P.White, fontFeatureSettings = TNUM, letterSpacing = (-1.6).sp, lineHeight = 54.sp)
    val Big = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, color = P.White, fontFeatureSettings = TNUM, letterSpacing = (-0.6).sp)
    val Mid = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 17.sp, color = P.White, fontFeatureSettings = TNUM, letterSpacing = (-0.2).sp)
    val Num = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Light, fontSize = 28.sp, color = P.White, fontFeatureSettings = TNUM, letterSpacing = (-0.8).sp)
    val Unit = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 12.sp, color = P.Grey, letterSpacing = 0.sp)
    val Label = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 10.5.sp, letterSpacing = 0.9.sp, color = P.Grey)
    val Small = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 12.sp, color = P.Grey, lineHeight = 16.sp)
    val Body = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 14.sp, color = P.White, lineHeight = 20.sp, letterSpacing = (-0.1).sp)
    /** Sentence-case card title (ref 5 "Today's Sunset"). */
    val Title = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 15.sp, color = P.White, letterSpacing = (-0.2).sp)

    // ---- v1.0 type roles (design-review.md). Sentence case everywhere; Overline is the ONLY caps style, one per card.
    /** 11 sp SemiBold +0.9, caps: the single eyebrow / section header per card (callers uppercase the text). */
    val Overline = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 11.sp, letterSpacing = 0.9.sp, color = P.Grey, lineHeight = 14.sp)
    /** 14/20 Medium +0.1: list-row titles, segmented labels, glass pills. */
    val LabelL = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.1.sp, color = P.White)
    /** 12/16 Medium +0.4: chips, small tags, status chip text (11 sp variant in [StatusChip]). */
    val LabelM = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.4.sp, color = P.White)
    /** 12/16 Regular: captions, attributions (no text below 12 sp). */
    val BodyS = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp, color = P.Grey)
    /** 15 sp Medium +0.1: every button label (gradient + glass pills, dialog buttons), sentence case. */
    val Button = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 15.sp, letterSpacing = 0.1.sp, color = P.White)
    /** 11 sp Medium: dock labels, sentence case ("Today"). */
    val Dock = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.1.sp, color = P.Grey)
    /** 13 sp lowercase units ("bpm", "6 h 37 min"); v1.0 replacement for [Unit] (12 sp). */
    val UnitL = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 13.sp, color = P.Grey, letterSpacing = 0.sp)
    /** 20 sp Medium: dialog / sheet titles. */
    val Headline = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = (-0.2).sp, color = P.White)
}

/**
 * The type ramp as static styles (legacy call sites: `T.Small`, `T.Label` …). v1.0.1: each style is [TBase]'s with the
 * active theme's [com.deb.pulse.ui.theme.TypeSpec] applied (fonts, label tracking, numeral weight); under the default
 * spec these are the exact [TBase] objects. The active spec is set by [PulseTheme] as it composes.
 */
object T {
    @Volatile internal var spec: com.deb.pulse.ui.theme.TypeSpec = com.deb.pulse.ui.theme.TypeSpec()
    private fun r(base: TextStyle, role: com.deb.pulse.ui.theme.TypeSpec.Role) = spec.apply(base, role)
    val Display: TextStyle get() = r(TBase.Display, com.deb.pulse.ui.theme.TypeSpec.Role.Numeral)
    val Hero: TextStyle get() = r(TBase.Hero, com.deb.pulse.ui.theme.TypeSpec.Role.Numeral)
    val Big: TextStyle get() = r(TBase.Big, com.deb.pulse.ui.theme.TypeSpec.Role.Numeral)
    val Mid: TextStyle get() = r(TBase.Mid, com.deb.pulse.ui.theme.TypeSpec.Role.Body)
    val Num: TextStyle get() = r(TBase.Num, com.deb.pulse.ui.theme.TypeSpec.Role.Numeral)
    val Unit: TextStyle get() = r(TBase.Unit, com.deb.pulse.ui.theme.TypeSpec.Role.Body)
    val Label: TextStyle get() = r(TBase.Label, com.deb.pulse.ui.theme.TypeSpec.Role.Label)
    val Small: TextStyle get() = r(TBase.Small, com.deb.pulse.ui.theme.TypeSpec.Role.Body)
    val Body: TextStyle get() = r(TBase.Body, com.deb.pulse.ui.theme.TypeSpec.Role.Body)
    val Title: TextStyle get() = r(TBase.Title, com.deb.pulse.ui.theme.TypeSpec.Role.Title)
    val Overline: TextStyle get() = r(TBase.Overline, com.deb.pulse.ui.theme.TypeSpec.Role.Label)
    val LabelL: TextStyle get() = r(TBase.LabelL, com.deb.pulse.ui.theme.TypeSpec.Role.Body)
    val LabelM: TextStyle get() = r(TBase.LabelM, com.deb.pulse.ui.theme.TypeSpec.Role.Body)
    val BodyS: TextStyle get() = r(TBase.BodyS, com.deb.pulse.ui.theme.TypeSpec.Role.Body)
    val Button: TextStyle get() = r(TBase.Button, com.deb.pulse.ui.theme.TypeSpec.Role.Body)
    val Dock: TextStyle get() = r(TBase.Dock, com.deb.pulse.ui.theme.TypeSpec.Role.Body)
    val UnitL: TextStyle get() = r(TBase.UnitL, com.deb.pulse.ui.theme.TypeSpec.Role.Body)
    val Headline: TextStyle get() = r(TBase.Headline, com.deb.pulse.ui.theme.TypeSpec.Role.Title)

    /** The role each named style belongs to (fonts / weights a theme's TypeSpec changes). */
    internal val roles = mapOf("Display" to com.deb.pulse.ui.theme.TypeSpec.Role.Numeral, "Hero" to com.deb.pulse.ui.theme.TypeSpec.Role.Numeral, "Big" to com.deb.pulse.ui.theme.TypeSpec.Role.Numeral, "Mid" to com.deb.pulse.ui.theme.TypeSpec.Role.Body, "Num" to com.deb.pulse.ui.theme.TypeSpec.Role.Numeral, "Unit" to com.deb.pulse.ui.theme.TypeSpec.Role.Body, "Label" to com.deb.pulse.ui.theme.TypeSpec.Role.Label, "Small" to com.deb.pulse.ui.theme.TypeSpec.Role.Body, "Body" to com.deb.pulse.ui.theme.TypeSpec.Role.Body, "Title" to com.deb.pulse.ui.theme.TypeSpec.Role.Title, "Overline" to com.deb.pulse.ui.theme.TypeSpec.Role.Label, "LabelL" to com.deb.pulse.ui.theme.TypeSpec.Role.Body, "LabelM" to com.deb.pulse.ui.theme.TypeSpec.Role.Body, "BodyS" to com.deb.pulse.ui.theme.TypeSpec.Role.Body, "Button" to com.deb.pulse.ui.theme.TypeSpec.Role.Body, "Dock" to com.deb.pulse.ui.theme.TypeSpec.Role.Body, "UnitL" to com.deb.pulse.ui.theme.TypeSpec.Role.Body, "Headline" to com.deb.pulse.ui.theme.TypeSpec.Role.Title)
}

/**
 * True when the user turned animations off in Pulse's own Settings. Since v0.3 the system animator scale is NOT
 * used: Xiaomi/HyperOS (and battery savers) often report 0, which silently killed every animation. Pulse's key
 * animations run with [com.deb.pulse.ui.components.ForceMotion] so they play regardless of that scale.
 */
val LocalReduceMotion = staticCompositionLocalOf { false }

/** Haptics that also work on Xiaomi builds that ignore View/Compose haptic feedback. */
val LocalHaptics = staticCompositionLocalOf<com.deb.pulse.ui.components.Haptics?> { null }

/** v1.0: the active design tokens (animated during a theme switch). Default: the exact v0.9 look. */
val LocalPulseTokens = compositionLocalOf { Presets.PulseDefault }

/** v1.0: [T] recoloured with the active tokens (primary text for values / body, secondary for labels / units). */
val LocalPulseType = compositionLocalOf { PulseType.of(Presets.PulseDefault) }

@Immutable
data class PulseType(
    val display: TextStyle, val hero: TextStyle, val big: TextStyle, val mid: TextStyle, val num: TextStyle,
    /** v1.0 unit: 13 sp lowercase, secondary (T.UnitL). [unitLegacy] is the 12 sp v0.9 T.Unit. */
    val unit: TextStyle, val unitLegacy: TextStyle,
    /** v0.9 caps label (T.Label 10.5 sp). New code uses [overline] (one per card) or [labelM]. */
    val label: TextStyle,
    val small: TextStyle, val body: TextStyle, val title: TextStyle,
    val overline: TextStyle, val labelL: TextStyle, val labelM: TextStyle, val bodyS: TextStyle, val button: TextStyle,
    val dock: TextStyle, val headline: TextStyle,
) {
    companion object {
        fun of(t: PulseTokens): PulseType {
            val p = t.text.primary; val s = t.text.secondary
            val sp = t.look.type
            fun n(b: TextStyle) = sp.apply(b, com.deb.pulse.ui.theme.TypeSpec.Role.Numeral)
            fun ti(b: TextStyle) = sp.apply(b, com.deb.pulse.ui.theme.TypeSpec.Role.Title)
            fun bo(b: TextStyle) = sp.apply(b, com.deb.pulse.ui.theme.TypeSpec.Role.Body)
            fun la(b: TextStyle) = sp.apply(b, com.deb.pulse.ui.theme.TypeSpec.Role.Label)
            return PulseType(n(TBase.Display).copy(color = p), n(TBase.Hero).copy(color = p), n(TBase.Big).copy(color = p), bo(TBase.Mid).copy(color = p), n(TBase.Num).copy(color = p),
                bo(TBase.UnitL).copy(color = s), bo(TBase.Unit).copy(color = s), la(TBase.Label).copy(color = s), bo(TBase.Small).copy(color = s), bo(TBase.Body).copy(color = p), ti(TBase.Title).copy(color = p),
                la(TBase.Overline).copy(color = s), bo(TBase.LabelL).copy(color = p), bo(TBase.LabelM).copy(color = p), bo(TBase.BodyS).copy(color = s), bo(TBase.Button).copy(color = p),
                bo(TBase.Dock).copy(color = t.dock.iconIdle), ti(TBase.Headline).copy(color = p))
        }
    }
}

/**
 * v1.0 entry point for themed code, like `MaterialTheme.colorScheme`:
 * `val tk = PulseTheme.tokens` then `tk.surface.page`, `tk.text.secondary`, `tk.atmos.sleep`, `tk.glass.line(0.2f)` …
 */
object PulseTheme {
    val tokens: PulseTokens
        @Composable @ReadOnlyComposable get() = LocalPulseTokens.current
    val type: PulseType
        @Composable @ReadOnlyComposable get() = LocalPulseType.current
    /** Theme-independent shape / spacing / motion tokens. */
    val shapes get() = com.deb.pulse.ui.theme.PulseShapes
    val space get() = com.deb.pulse.ui.theme.PulseSpace
    val motion get() = com.deb.pulse.ui.theme.PulseMotion
}

/** Theme switch: 450 ms OKLab cross-blend of every token (snaps with Pulse's Animations switch off). */
private const val SWITCH_MS = com.deb.pulse.ui.theme.PulseMotion.THEME_SWITCH_MS

/**
 * App theme. [tokens] overrides the saved choice (renders, previews, the picker's live preview); otherwise the
 * tokens come from [ThemeController] (call `ThemeController.init(context)` once at start-up to load the saved theme).
 */
@Composable
fun PulseTheme(animations: Boolean = true, haptics: Boolean = true, tokens: PulseTokens? = null, content: @Composable () -> Unit) {
    val reduce = !animations
    val view = androidx.compose.ui.platform.LocalView.current
    val h = remember(view, haptics) { com.deb.pulse.ui.components.Haptics(view, haptics) }
    val target = tokens ?: ThemeController.tokens
    val shown = animatedTokens(target, reduce)
    val type = remember(shown.text.primary, shown.text.secondary, shown.look) { PulseType.of(shown) }
    T.spec = shown.look.type
    val scheme = remember(shown) { colorSchemeOf(shown) }
    if (!LocalInspectionMode.current) SystemBarsFor(shown.dark)
    MaterialTheme(colorScheme = scheme) {
        val time = com.deb.pulse.ui.fx.rememberFxClock(reduce)
        CompositionLocalProvider(
            LocalReduceMotion provides reduce, LocalHaptics provides h, com.deb.pulse.ui.fx.LocalFxTime provides time,
            LocalPulseTokens provides shown, LocalPulseType provides type, content = content,
        )
    }
}

@Composable
private fun animatedTokens(target: PulseTokens, reduce: Boolean): PulseTokens {
    var from by remember { mutableStateOf(target) }
    var to by remember { mutableStateOf(target) }
    val p = remember { Animatable(1f) }
    LaunchedEffect(target, reduce) {
        if (target == to) return@LaunchedEffect
        // start from what is on screen right now (a switch during a switch continues smoothly)
        from = lerpTokens(from, to, p.value)
        to = target
        // v1.1 (shell): a picker crossfade (ThemeCrossfade) covers the switch with a screenshot, so snap underneath
        if (reduce || com.deb.pulse.ui.theme.ThemeSwitch.consumeSnap()) { p.snapTo(1f); from = target; return@LaunchedEffect }
        p.snapTo(0f)
        withContext(com.deb.pulse.ui.components.ForceMotion) { p.animateTo(1f, tween(SWITCH_MS, easing = FastOutSlowInEasing)) }
        from = target
    }
    val k = p.value
    return if (k >= 1f || from == to) to else lerpTokens(from, to, k)
}

/** The v0.9 scheme exactly for Pulse; otherwise derived from the tokens (dialogs, text fields, ripples). */
internal fun colorSchemeOf(t: PulseTokens): ColorScheme {
    if (t == Presets.PulseDefault) return darkColorScheme(
        background = P.Bg, surface = P.Tile, primary = Presets.PulsePurple.Lilac, onPrimary = P.Bg,   // v1.3.8 purple (was P.Green)
        secondary = P.Cyan, onBackground = P.White, onSurface = P.White, surfaceVariant = P.TileHi,
    )
    val primary = t.brand.glow
    return if (t.dark) darkColorScheme(
        background = t.surface.page, surface = t.surface.tile, primary = primary, onPrimary = t.inkOn(primary),
        secondary = t.hue.cyan, onSecondary = t.inkOn(t.hue.cyan), onBackground = t.text.primary, onSurface = t.text.primary,
        surfaceVariant = t.surface.raised, onSurfaceVariant = t.text.secondary, outline = t.glass.hairline, error = t.status.error,
        surfaceContainer = t.surface.sheet, surfaceContainerHigh = t.surface.sheet,
    ) else lightColorScheme(
        background = t.surface.page, surface = t.surface.tile, primary = primary, onPrimary = t.inkOn(primary),
        secondary = t.hue.cyan, onSecondary = t.inkOn(t.hue.cyan), onBackground = t.text.primary, onSurface = t.text.primary,
        surfaceVariant = t.surface.raised, onSurfaceVariant = t.text.secondary, outline = t.glass.hairline, error = t.status.error,
        surfaceContainer = t.surface.sheet, surfaceContainerHigh = t.surface.sheet,
    )
}

/** Status / navigation bar icon colour follows the theme (dark icons on light themes). */
@Composable
private fun SystemBarsFor(dark: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    SideEffect {
        var c = view.context
        while (c is ContextWrapper && c !is Activity) c = c.baseContext
        val window = (c as? Activity)?.window ?: return@SideEffect
        runCatching {
            androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
}
