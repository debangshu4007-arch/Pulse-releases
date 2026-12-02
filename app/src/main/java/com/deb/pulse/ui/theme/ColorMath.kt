package com.deb.pulse.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * v1.0 theme engine colour maths (pure Kotlin, JVM-testable): WCAG 2.x relative luminance / contrast ratio, sRGB
 * alpha compositing, and OKLab / OKLCH (Björn Ottosson 2020) for perceptual tone moves. Contrast correction only
 * moves lightness (keeping hue, trimming chroma to stay in the sRGB gamut), so a corrected colour still reads as the
 * same colour, just lighter or darker.
 */
object ColorMath {

    /** WCAG AA targets. */
    const val AA_TEXT = 4.5
    const val AA_LARGE = 3.0
    const val AA_UI = 3.0

    private fun lin(c: Float): Double { val v = c.toDouble(); return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }
    private fun gam(v: Double): Double = if (v <= 0.0031308) 12.92 * v else 1.055 * v.pow(1 / 2.4) - 0.055

    /** WCAG relative luminance of the opaque colour (alpha ignored: composite first with [over]). */
    fun luminance(c: Color): Double = 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)

    /** WCAG contrast ratio 1..21. Translucent [fg] is composited over [bg] first. */
    fun contrast(fg: Color, bg: Color): Double {
        val f = if (fg.alpha < 0.999f) over(fg, bg) else fg
        val a = luminance(f); val b = luminance(bg)
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }

    /** Source-over alpha compositing of [top] onto an opaque [bottom] (sRGB, like the framework blend). */
    fun over(top: Color, bottom: Color): Color {
        val a = top.alpha
        return Color(top.red * a + bottom.red * (1 - a), top.green * a + bottom.green * (1 - a), top.blue * a + bottom.blue * (1 - a), 1f)
    }

    // ------------------------------------------------------------------------------------------- OKLab / OKLCH

    data class Lch(val l: Double, val c: Double, val h: Double)

    fun toOklab(c: Color): DoubleArray {
        val r = lin(c.red); val g = lin(c.green); val b = lin(c.blue)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        return doubleArrayOf(
            0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s,
            1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s,
            0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s,
        )
    }

    /** Linear sRGB of an OKLab colour (may be out of gamut). */
    private fun oklabToLinear(L: Double, a: Double, b: Double): DoubleArray {
        val l = (L + 0.3963377774 * a + 0.2158037573 * b).let { it * it * it }
        val m = (L - 0.1055613458 * a - 0.0638541728 * b).let { it * it * it }
        val s = (L - 0.0894841775 * a - 1.2914855480 * b).let { it * it * it }
        return doubleArrayOf(
            4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
        )
    }

    fun toLch(c: Color): Lch { val (l, a, b) = toOklab(c); return Lch(l, hypot(a, b), Math.toDegrees(atan2(b, a)).let { if (it < 0) it + 360 else it }) }

    private fun inGamut(v: DoubleArray) = v.all { it >= -1e-4 && it <= 1 + 1e-4 }

    /** OKLCH -> sRGB, reducing chroma (binary search) until the colour fits the gamut. */
    fun fromLch(l: Double, c: Double, h: Double, alpha: Float = 1f): Color {
        val L = l.coerceIn(0.0, 1.0)
        val hr = Math.toRadians(h)
        fun lin(ch: Double) = oklabToLinear(L, ch * cos(hr), ch * sin(hr))
        var v = lin(c)
        if (!inGamut(v)) {
            var lo = 0.0; var hi = c
            repeat(24) { val mid = (lo + hi) / 2; if (inGamut(lin(mid))) lo = mid else hi = mid }
            v = lin(lo)
        }
        fun ch(x: Double) = gam(x.coerceIn(0.0, 1.0)).toFloat().coerceIn(0f, 1f)
        return Color(ch(v[0]), ch(v[1]), ch(v[2]), alpha)
    }

    fun fromLch(p: Lch, alpha: Float = 1f) = fromLch(p.l, p.c, p.h, alpha)

    /** Same hue and chroma (as far as the gamut allows) at OKLab lightness [l]. */
    fun withLightness(c: Color, l: Double): Color { val p = toLch(c); return fromLch(l, p.c, p.h, c.alpha) }

    fun hueDistance(a: Double, b: Double): Double { val d = abs(a - b) % 360; return if (d > 180) 360 - d else d }

    // ------------------------------------------------------------------------------------------- correction

    /**
     * [fg] adjusted (lightness only) until it reaches [min] contrast against every colour in [bgs]. It first moves
     * away from the backgrounds' mean luminance (lighter on dark surfaces, darker on light ones), and tries the other
     * direction if that cannot reach the target. Falls back to pure white / near-black if no tint can. Already
     * compliant colours are returned unchanged.
     */
    fun ensureContrast(fg: Color, bgs: List<Color>, min: Double): Color {
        val opaque = if (fg.alpha < 0.999f) fg.copy(alpha = 1f) else fg
        fun worst(c: Color) = bgs.minOf { contrast(c, it) }
        if (worst(opaque) >= min) return opaque
        val p = toLch(opaque)
        val bgL = bgs.map { luminance(it) }.average()
        val preferLighter = bgL < 0.18
        for (dir in if (preferLighter) listOf(1, -1) else listOf(-1, 1)) {
            var l = p.l
            var c = p.c
            while (l in 0.0..1.0) {
                l += 0.005 * dir
                // high-lightness / low-lightness tones carry less chroma (keeps tints clean, never neon on text)
                val cand = fromLch(l.coerceIn(0.0, 1.0), c, p.h)
                if (worst(cand) >= min) return cand
                if (l > 0.93 || l < 0.12) c *= 0.96
            }
        }
        val w = Color.White; val k = Color(0xFF0A0A0C)
        return if (worst(w) >= worst(k)) w else k
    }

    fun ensureContrast(fg: Color, bg: Color, min: Double) = ensureContrast(fg, listOf(bg), min)

    /** Highest-contrast of near-black / white on [bg] (ink for text drawn on a bright accent fill). */
    fun inkOn(bg: Color, dark: Color = Color(0xFF0A0A0C), light: Color = Color.White): Color =
        if (contrast(dark, bg) >= contrast(light, bg)) dark else light

    /**
     * AA ink for text on a fill [bg]: the theme's tinted [dark] ink when it reaches 4.5:1, else white, else pure
     * black. White or black always reaches 4.5:1 on any opaque colour (their ranges overlap at luminance ≈ 0.18),
     * so this never fails, even for mid-tone accents on light themes.
     */
    fun inkOnAa(bg: Color, dark: Color): Color = when {
        contrast(dark, bg) >= AA_TEXT -> dark
        contrast(Color.White, bg) >= AA_TEXT -> Color.White
        else -> Color.Black
    }

    fun hex(c: Color): String {
        fun b(x: Float) = (x * 255f + 0.5f).toInt().coerceIn(0, 255)
        val a = b(c.alpha)
        val rgb = String.format("%02X%02X%02X", b(c.red), b(c.green), b(c.blue))
        return if (a == 255) "#$rgb" else String.format("#%02X", a) + rgb
    }
}
