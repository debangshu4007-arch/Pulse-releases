package com.deb.pulse.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.deb.pulse.ui.fx.Atmos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One extracted image colour and how much of the image it covers (androidx.palette Swatch rgb + population). */
@Immutable
data class Seed(val color: Color, val population: Int)

enum class ImageMode { AUTO, DARK, LIGHT }

/**
 * A custom theme as stored: the extracted seeds (not the photo), the accent the user picked among them
 * ([accentIndex] −1 = automatic) and the base mode. Tokens are re-derived from this on every load, so the
 * derivation can improve in a later version without a data migration.
 */
@Immutable
data class CustomTheme(val seeds: List<Seed>, val accentIndex: Int = -1, val mode: ImageMode = ImageMode.AUTO)

/**
 * Custom-from-image theme (roadmap §4): the image's colours are never used directly for text or buttons. The
 * dominant colour only tints the neutrals (low chroma), the most vivid well-represented colour becomes the brand
 * accent, and every text / accent / hero colour is then lightness-corrected until it passes WCAG AA against the
 * derived surfaces (4.5:1 text, 3:1 UI and large numerals). Metric colours keep their meaning (recovery green …).
 */
object ImageTheme {

    /** Mean OKLab lightness (population weighted) below which AUTO picks a dark base. */
    private const val DARK_SPLIT = 0.58

    fun isDark(ct: CustomTheme): Boolean = when (ct.mode) {
        ImageMode.DARK -> true
        ImageMode.LIGHT -> false
        ImageMode.AUTO -> {
            val total = ct.seeds.sumOf { it.population }.coerceAtLeast(1)
            ct.seeds.sumOf { ColorMath.toLch(it.color).l * it.population } / total < DARK_SPLIT
        }
    }

    /** Seed indices ordered by accent suitability: vivid and well represented; near-greys last. */
    fun accentOrder(seeds: List<Seed>): List<Int> {
        val total = seeds.sumOf { it.population }.coerceAtLeast(1).toDouble()
        fun score(s: Seed): Double {
            val p = ColorMath.toLch(s.color)
            val mid = 1.0 - kotlin.math.abs(p.l - 0.65) // very dark / very light colours make weak accents
            return p.c * p.c * sqrt(s.population / total) * (0.4 + mid)
        }
        return seeds.indices.sortedByDescending { score(seeds[it]) }
    }

    /** Distinct candidates for the accent picker (hue ≥ 25° apart or clearly different lightness), best first. */
    fun accentChoices(seeds: List<Seed>, max: Int = 6): List<Int> {
        val out = ArrayList<Int>()
        for (i in accentOrder(seeds)) {
            val p = ColorMath.toLch(seeds[i].color)
            if (p.c < 0.03 && out.isNotEmpty()) continue
            if (out.none { j -> val q = ColorMath.toLch(seeds[j].color); ColorMath.hueDistance(p.h, q.h) < 25 && kotlin.math.abs(p.l - q.l) < 0.18 }) out += i
            if (out.size == max) break
        }
        return out
    }

    fun accentIndex(ct: CustomTheme): Int =
        if (ct.accentIndex in ct.seeds.indices) ct.accentIndex else accentOrder(ct.seeds).firstOrNull() ?: -1

    fun build(ct: CustomTheme): PulseTokens {
        if (ct.seeds.isEmpty()) return Presets.PulseDefault
        val dark = isDark(ct)
        val dominant = ct.seeds.maxBy { it.population }
        val ai = accentIndex(ct)
        val accentSeed = ct.seeds.getOrNull(ai)?.color ?: dominant.color
        val acc = ColorMath.toLch(accentSeed).let {
            // a grey image still needs an accent: a calm steel blue at the image's hue family
            if (it.c < 0.03) ColorMath.Lch(it.l, 0.09, if (it.c < 0.01) 245.0 else it.h) else it
        }
        val acc2 = ct.seeds.asSequence().map { ColorMath.toLch(it.color) }
            .filter { it.c >= 0.05 && ColorMath.hueDistance(it.h, acc.h) >= 35 }.firstOrNull()
        val dom = ColorMath.toLch(dominant.color)
        val nh = if (dom.c < 0.02) acc.h else dom.h
        val nc = (dom.c * 0.25).coerceIn(0.006, 0.022)
        val meanC = ct.seeds.map { ColorMath.toLch(it.color).c }.average()

        fun n(l: Double, cScale: Double = 1.0) = ColorMath.fromLch(l, nc * cScale, nh)
        val surface: SurfaceTokens
        val glass: GlassTokens
        if (dark) {
            surface = SurfaceTokens(page = n(0.145), tile = n(0.185), raised = n(0.225), sheet = n(0.205), overlay = n(0.205).copy(alpha = 0.92f),
                track = n(0.29), fade = n(0.145), barBase = n(0.11), scrim = Color.Black.copy(alpha = 0.6f), media = n(0.10))
            val tint = n(0.95, 0.6)
            glass = Presets.darkGlass(base = n(0.165), plate = n(0.20), chipPlate = n(0.195), tint = tint, fill = 0.055f,
                knobTop = n(0.98, 0.3), knobBottom = n(0.82, 0.6), knobDark = Triple(n(0.34), n(0.21), n(0.27)), glowGain = 0.85f)
        } else {
            surface = SurfaceTokens(page = n(0.965), tile = n(0.99, 0.4), raised = n(0.935), sheet = n(0.98, 0.6), overlay = n(0.98, 0.6).copy(alpha = 0.94f),
                track = n(0.88), fade = n(0.965), barBase = n(0.93), scrim = n(0.25, 2.0).copy(alpha = 0.4f), media = n(0.93))
            glass = Presets.lightGlass(base = n(0.99, 0.4), plate = n(0.965), line = n(0.30, 2.5), knobBottom = n(0.88), shadow = n(0.25, 2.5))
        }
        val surf = listOf(surface.page, surface.tile, surface.raised, surface.sheet, glass.surfaceUnder, glass.plate, glass.chipPlate,
            ColorMath.over(surface.overlay, surface.page))
        fun txt(l: Double, min: Double, cScale: Double = 0.5) = ColorMath.ensureContrast(n(l, cScale), surf, min)
        val text = if (dark) TextTokens(primary = txt(0.97, 7.0), secondary = txt(0.74, 4.6), tertiary = txt(0.56, 3.1),
            muted = txt(0.72, 4.6), soft = txt(0.86, 4.6), ink = n(0.14, 1.5))
        else TextTokens(primary = txt(0.24, 7.0, 2.0), secondary = txt(0.42, 4.6, 2.0), tertiary = txt(0.55, 3.1, 1.5),
            muted = txt(0.45, 4.6, 1.5), soft = txt(0.33, 4.6, 2.0), ink = n(0.16, 2.0))

        val base = Presets.PulseV09.hue
        fun h(c: Color): Color {
            val p = ColorMath.toLch(c)
            return if (dark) c else ColorMath.fromLch(min(p.l, 0.58), p.c, p.h)
        }
        val hue = HueTokens(h(base.green), h(base.lime), h(base.yellow), h(base.orange), h(base.red), h(base.cyan), h(base.teal), h(base.blue), h(base.purple), h(base.pink))

        val brand = if (dark) Atmos(
            hi = ColorMath.fromLch(max(acc.l, 0.86), acc.c * 0.7, acc.h), mid = ColorMath.fromLch(acc.l.coerceIn(0.45, 0.62), acc.c, acc.h),
            deep = ColorMath.fromLch(0.22, acc.c * 0.5, acc.h), glow = ColorMath.fromLch(max(acc.l, 0.74), acc.c, acc.h),
        ) else Atmos(
            hi = ColorMath.fromLch(0.975, min(acc.c * 0.25, 0.035), acc.h), mid = ColorMath.fromLch(0.82, min(acc.c * 0.6, 0.12), acc.h),
            deep = ColorMath.fromLch(0.935, min(acc.c * 0.25, 0.05), acc.h), glow = ColorMath.fromLch(min(acc.l, 0.58), max(acc.c, 0.1), acc.h),
        )
        val anchors = listOfNotNull(acc.h, acc2?.h)
        val style = ThemeFactory.Style(chroma = if (meanC < 0.05) 0.75f else 1f, anchors = anchors, pull = 0.2f, deepChroma = if (meanC < 0.05) 0.7f else 1f)
        return ThemeFactory.build(ThemeFactory.Spec(Presets.CUSTOM, "From image", dark, surface, glass, text, hue, brand, style))
    }
}
