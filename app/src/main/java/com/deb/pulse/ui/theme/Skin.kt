package com.deb.pulse.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.deb.pulse.ui.fx.Atmos

/**
 * v1.0.1 draw-only component skin (LookTokens.skin, see roadmap/v1.0.1/eva-hook-requests.md). Every member defaults to
 * "not handled" (false / null), so a theme without a skin, or a skin that skips a member, draws the v1.0 component.
 * Members draw inside the component's existing bounds only: no layout, size, semantics or behaviour change.
 * Used by EVA Console (ui/theme/eva/EvaSkin).
 */
interface Skin {
    /** Hero background (Modifier.atmosphere, drawTokenAtmosphere). true = drawn, the mesh / colour fields are skipped. */
    fun DrawScope.hero(a: Atmos, sky: Color, fadeTo: Float, alpha: Float): Boolean = false

    /** Primary button body (GradientPill, PulseButton primary, disabled buttons) in its bounds. true = drawn. */
    fun DrawScope.button(a: Atmos, enabled: Boolean, pressed: Boolean): Boolean = false

    /** Label colour on a skinned button ([button] returned true); null = keep the v1.0 ink. */
    fun buttonInk(a: Atmos, enabled: Boolean): Color? = null

    /** Dock body; [active] = bounds of the selected item (null while none). true = drawn (no blob / glow / sheen). */
    fun DrawScope.dock(active: Rect?, a: Atmos?): Boolean = false

    /** Toggle track + knob, [on] 0..1 (animated). true = drawn. */
    fun DrawScope.toggle(on: Float, enabled: Boolean, a: Atmos?): Boolean = false

    /** Smooth progress bar (GlowBar, GradientMeter, drawTokenMeter), [f] 0..1. true = drawn. */
    fun DrawScope.bar(f: Float, a: Atmos?): Boolean = false

    /** Labelled tall meter (GradientMeter, e.g. sleep performance). true = drawn; the label then uses [meterInk]. */
    fun DrawScope.meter(f: Float, colors: List<Color>): Boolean = false

    /** Labelled striped progress track (StripeBar, e.g. live-workout "1/3 sets"). true = drawn; the label then uses [meterInk]. */
    fun DrawScope.track(f: Float, a: Atmos): Boolean = false

    /** Label colour inside a skinned [meter]; null = keep the v1.0 ink. */
    fun meterInk(): Color? = null

    /** Position-on-a-scale bar (SpectrumBar) with an optional band (e.g. baseline range). true = drawn. */
    fun DrawScope.spectrum(position: Float, band: ClosedFloatingPointRange<Float>?): Boolean = false

    /** Capsules: [filled] of [count] lit (sleep debt, water). true = drawn. */
    fun DrawScope.capsules(filled: Float, count: Int, color: Color): Boolean = false

    /** dB-style segmented meter (resting HR), [f] 0..1 lit. true = drawn. */
    fun DrawScope.segments(f: Float, count: Int): Boolean = false

    /** Decorative waveform (SpO2 / breathing). true = drawn. */
    fun DrawScope.waveform(amp: Float, colors: List<Color>): Boolean = false

    /** Secondary glass pill / filter chip body, [selected] 0..1 (animated). true = drawn. */
    fun DrawScope.pill(selected: Float, enabled: Boolean, accent: Color): Boolean = false

    /** Breathing orb (meditation card), [breath] 0..1 phase. true = drawn. */
    fun DrawScope.orb(breath: Float, a: Atmos): Boolean = false

    /** Today hero dashed arc + position orb (and the soft glow under it). [arc] = the arc path, [pos] / [r] = orb centre /
     *  radius, [t] = fx time (dash drift). true = drawn; the glow, dashed line and glass orb are skipped. */
    fun DrawScope.heroArc(arc: androidx.compose.ui.graphics.Path, pos: androidx.compose.ui.geometry.Offset, r: Float, a: Atmos, t: Float): Boolean = false

    /** Small round icon chip body (QuickAdd "+"); the glyph is still drawn by the caller. true = drawn. */
    fun DrawScope.chip(color: Color): Boolean = false

    /** Status chip replacement (StatusChip). true = handled (the skin emitted its own composable). */
    @Composable fun statusChip(text: String, color: Color, modifier: Modifier): Boolean = false

    // ---- v1.0.1 EVA redo (Deb 29 Oct 14:46): instrument headers, heat ramps, control labels. All default to "not handled".

    /** Card title (TileTitle). [header] = the title opens a card (TileHeader / DashHeader), so the skin may frame it as a
     *  header tab. true = handled (the skin emitted its own composable in place of the overline Text). */
    @Composable fun cardTitle(text: String, header: Boolean, modifier: Modifier): Boolean = false

    /** Value-progression heat ramp colour at [t] 0..1 (strain arc dots, step bars); null = keep the caller's colour. */
    fun heat(t: Float): Color? = null

    /** Unlit dot of a dotted gauge at [c] radius [r]. true = drawn. */
    fun DrawScope.dotOff(c: androidx.compose.ui.geometry.Offset, r: Float): Boolean = false

    /** Bipolar driver bar (recovery drivers), [f] -1..1 (right = better), [hasValue] false = no data. true = drawn. */
    fun DrawScope.driver(f: Float, hasValue: Boolean): Boolean = false

    /** Driver verdict word ([level] 1 better, 0 typical, -1 worse, null no data). true = handled. */
    @Composable fun verdict(word: String, level: Int?, modifier: Modifier): Boolean = false

    /** Last-7 bar row ([v] each 0..1 of the row max, last = today), [f] entrance sweep. true = drawn. */
    fun DrawScope.weekBars(v: List<Float>, f: Float): Boolean = false

    /** Label text of a primary button / dock tab (e.g. caps); default unchanged. */
    fun controlLabel(text: String): String = text

    /** Text style of a primary button / dock tab label; default unchanged. */
    fun controlStyle(s: androidx.compose.ui.text.TextStyle): androidx.compose.ui.text.TextStyle = s
}
