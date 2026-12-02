package com.deb.pulse.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * WCAG contrast audit of a token set: every text / surface pair a screen can produce, every accent against the
 * surfaces it is drawn on, and text on atmospheric heroes. Used by the unit tests (every preset must pass), by the
 * image-theme builder (final verification) and by the ThemePicker (the AA badge on the custom preview).
 */
object ContrastAudit {

    data class Check(val name: String, val fg: Color, val bg: Color, val min: Double) {
        val ratio: Double get() = ColorMath.contrast(fg, bg)
        val ok: Boolean get() = ratio + 1e-9 >= min
        override fun toString() = "$name ${ColorMath.hex(fg)} on ${ColorMath.hex(bg)} = ${"%.2f".format(ratio)} (min $min)${if (ok) "" else "  FAIL"}"
    }

    /** Opaque surfaces text can sit on. */
    fun surfaces(t: PulseTokens): List<Pair<String, Color>> = listOfNotNull(
        ("page" to t.surface.page).takeIf { t.look.pageInk == null }, "tile" to t.surface.tile, "raised" to t.surface.raised, "sheet" to t.surface.sheet,
        "glass" to t.cardUnder, "overlay" to ColorMath.over(t.surface.overlay, t.surface.page),
        "plate" to t.glass.plate, "chipPlate" to t.glass.chipPlate,
    )

    /** The surfaces accents are drawn on (UI components, charts, large text: WCAG 1.4.11 / 1.4.3 large). */
    fun accentSurfaces(t: PulseTokens): List<Pair<String, Color>> = listOfNotNull(
        ("page" to t.surface.page).takeIf { t.look.pageInk == null && !t.look.saturatedPage }, "tile" to t.surface.tile, "glass" to t.cardUnder,
    )

    fun checks(t: PulseTokens): List<Check> {
        val out = ArrayList<Check>()
        val all = surfaces(t)
        val acc = accentSurfaces(t)
        listOf("primary" to t.text.primary, "secondary" to t.text.secondary, "muted" to t.text.muted, "soft" to t.text.soft).forEach { (n, c) ->
            all.forEach { (sn, s) -> out += Check("text.$n/$sn", c, s, ColorMath.AA_TEXT) }
        }
        acc.forEach { (sn, s) -> out += Check("text.tertiary/$sn", t.text.tertiary, s, ColorMath.AA_UI) }
        val accents = buildList {
            t.metric.all.forEach { (n, c) -> add("metric.$n" to c) }
            listOf("green" to t.hue.green, "lime" to t.hue.lime, "yellow" to t.hue.yellow, "orange" to t.hue.orange, "red" to t.hue.red,
                "cyan" to t.hue.cyan, "teal" to t.hue.teal, "blue" to t.hue.blue, "purple" to t.hue.purple, "pink" to t.hue.pink)
                .forEach { (n, c) -> add("hue.$n" to c) }
            listOf("success" to t.status.success, "warn" to t.status.warn, "error" to t.status.error, "info" to t.status.info)
                .forEach { (n, c) -> add("status.$n" to c) }
            add("brand.glow" to t.brand.glow)
        }
        accents.forEach { (n, c) ->
            acc.forEach { (sn, s) -> out += Check("$n/$sn", c, s, ColorMath.AA_UI) }
            out += Check("readable($n)/tile", t.readable(c), t.surface.tile, ColorMath.AA_TEXT)
            out += Check("inkOn($n)", t.inkOn(c), c, ColorMath.AA_TEXT)
        }
        val dockBg = ColorMath.over(t.dock.fill, t.surface.page)
        out += Check("dock.iconIdle", t.dock.iconIdle, dockBg, ColorMath.AA_TEXT)
        out += Check("dock.iconActive", t.dock.iconActive, dockBg, ColorMath.AA_TEXT)
        val heroMin = if (t.dark) ColorMath.AA_LARGE else ColorMath.AA_TEXT
        // v1.0.1: page-ink themes (Barbie) — text on the page and on heroes is the page ink
        val pi = t.look.pageInk
        if (pi != null) {
            listOf("primary" to pi.primary, "secondary" to pi.secondary, "muted" to pi.muted, "soft" to pi.soft).forEach { (n, c) ->
                out += Check("pageInk.$n/page", c, t.surface.page, ColorMath.AA_TEXT)
            }
            out += Check("pageInk.tertiary/page", pi.tertiary, t.surface.page, ColorMath.AA_UI)
            t.atmos.all.forEach { (n, a) ->
                out += Check("hero.$n.hi/pageInk", pi.primary, a.hi, ColorMath.AA_TEXT)
                out += Check("hero.$n.mid/pageInk.secondary", pi.secondary, a.mid, ColorMath.AA_TEXT)
            }
        }
        val heroInk = pi?.primary ?: t.text.primary
        t.atmos.all.forEach { (n, a) -> out += Check("hero.$n.mid", heroInk, a.mid, heroMin) }
        out += Check("hero.Brand.mid", t.text.primary, t.brand.mid, heroMin)
        if (!t.dark) {
            t.atmos.sunsetCardStops.forEachIndexed { i, c -> out += Check("sunsetCardStop$i", t.text.primary, c, ColorMath.AA_TEXT) }
            val k = t.atmos.sky
            listOf("recovery" to k.recovery, "detail" to k.detail, "settings" to k.settings, "train" to k.train, "pulseAge" to k.pulseAge)
                .forEach { (n, c) -> out += Check("sky.$n", heroInk, c, ColorMath.AA_TEXT) }
        }
        return out
    }

    fun failures(t: PulseTokens): List<Check> = checks(t).filter { !it.ok }

    /** Primary text contrast on the theme's worst surface (the picker's "AA · 12.4:1" badge). */
    fun worstText(t: PulseTokens): Double = surfaces(t).minOf { ColorMath.contrast(t.text.primary, it.second) }
}
