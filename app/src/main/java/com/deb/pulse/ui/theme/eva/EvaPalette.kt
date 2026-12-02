package com.deb.pulse.ui.theme.eva

import androidx.compose.ui.graphics.Color

/**
 * v1.0.1 EVA Console palette (brief p5-6, "amber-first, not gradient-first"). Six flat tokens; every other EVA colour
 * is one of these at an alpha, or a dark tint of one for a fill that must stay behind amber text.
 *
 *  - [Black]  negative space, panel fill
 *  - [Amber]  primary readings, titles, controls, panel outlines
 *  - [Red]    warning / critical status ONLY (banners, alert outlines)
 *  - [Mint]   stable / secondary telemetry (side readouts, bars, dock idle)
 *  - [Teal]   deep teal: secondary series, empty-but-present segments
 *  - [Muted]  muted text (secondary labels)
 */
object EvaPalette {
    val Black = Color(0xFF050706)
    val Amber = Color(0xFFFF7A18)
    val Red = Color(0xFFFF2D38)
    val Mint = Color(0xFF42E8BF)
    val Teal = Color(0xFF00A98B)
    val Muted = Color(0xFFB8C7C4)

    // Surfaces: kept dark enough that Amber primary text stays >= 7:1 (AAA) on every one of them.
    val Tile = Color(0xFF0B0A07)   // warm near-black panel fill (redo 29 Oct): separates the hardware panel from the page
    val Raised = Color(0xFF101412)
    val Sheet = Color(0xFF0D110F)
    val Plate = Color(0xFF0B0E0D)
    val Track = Color(0xFF1A201D)

    /** Tertiary text / unselected control outline (4.6:1 on black, >= 3:1 on every surface). */
    val Dim = Color(0xFF6E7C79)
    /** Neutral pill label. */
    val Soft = Color(0xFFC9D6D3)

    // Dark tints used where the engine needs an Atmos body colour behind amber text (>= 3:1 against Amber).
    val AmberDeep = Color(0xFF140902)
    val AmberDim = Color(0xFF3A1A04)
    val AmberHi = Color(0xFFFFA45C)
    val MintDeep = Color(0xFF02120E)
    val MintDim = Color(0xFF06302A)
    val RedDeep = Color(0xFF160304)
    val RedDim = Color(0xFF420A0E)

    val all: List<Pair<String, Color>> get() = listOf("black" to Black, "amber" to Amber, "red" to Red, "mint" to Mint, "teal" to Teal, "muted" to Muted)
}
