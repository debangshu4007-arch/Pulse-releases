package com.deb.pulse.ui.theme.eva

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Path
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.theme.ColorMath
import com.deb.pulse.ui.theme.Skin
import kotlin.math.min
import com.deb.pulse.ui.theme.eva.EvaPalette as E

/**
 * EVA Console component skin: flat, hard-edged instrument controls. Glow (a crisp 3-4 dp halo, never a blur) appears
 * only on pressed / active / alert states. Every member draws inside the component's existing bounds.
 */
object EvaSkin : Skin {

    // ------------------------------------------------------------------------------------------- hero

    /** Flat black hero with a faint calibration grid and a ruler line where the hero meets the page. */
    override fun DrawScope.hero(a: Atmos, sky: Color, fadeTo: Float, alpha: Float): Boolean {
        drawRect(E.Black.copy(alpha = alpha))
        val step = 24.dp.toPx()
        val grid = E.Amber.copy(alpha = 0.045f * alpha)
        val bottom = size.height * fadeTo.coerceIn(0.2f, 1f)
        var x = step
        while (x < size.width) { drawLine(grid, Offset(x, 0f), Offset(x, bottom * 0.92f), 1f); x += step }
        var y = step
        while (y < bottom * 0.92f) { drawLine(grid, Offset(0f, y), Offset(size.width, y), 1f); y += step }
        drawScanlines(Color.Black, 0.05f * alpha)
        return true
    }

    // ------------------------------------------------------------------------------------------- heat ramp

    /** Value-progression ramp (the ONLY place EVA uses gradients): mint → yellow → amber → red. */
    private val RampYellow = Color(0xFFFFD23A)
    fun ramp(t: Float): Color {
        val x = t.coerceIn(0f, 1f)
        return when {
            x < 0.40f -> lerpC(E.Mint, RampYellow, x / 0.40f)
            x < 0.70f -> lerpC(RampYellow, E.Amber, (x - 0.40f) / 0.30f)
            else -> lerpC(E.Amber, E.Red, (x - 0.70f) / 0.30f)
        }
    }
    override fun heat(t: Float): Color = ramp(t)

    override fun DrawScope.dotOff(c: Offset, r: Float): Boolean {
        drawCircle(E.Red.copy(alpha = 0.80f), r * 0.82f, c, style = Stroke(1.3.dp.toPx()))
        return true
    }

    // ------------------------------------------------------------------------------------------- controls

    /** Primary button: heavy chamfered amber frame + inner hairline, a red → amber diagonal hatch block at the start,
     *  a chevron at the end (wide buttons), amber-tinted body when pressed. */
    override fun buttonInk(a: Atmos, enabled: Boolean): Color = if (enabled) E.Amber else E.Dim

    override fun controlLabel(text: String): String = text.uppercase()

    override fun controlStyle(s: androidx.compose.ui.text.TextStyle): androidx.compose.ui.text.TextStyle =
        s.copy(fontFamily = EvaFonts.Bold, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, letterSpacing = 0.8.sp)

    override fun DrawScope.button(a: Atmos, enabled: Boolean, pressed: Boolean): Boolean {
        val line = if (enabled) E.Amber else E.Dim
        val sw = 2.dp.toPx(); val hair = 1.dp.toPx()
        val cut = min(10.dp.toPx(), size.height * 0.3f)
        val outer = polygon(chamferPoints(size.width, size.height, cut))
        drawPath(outer, if (pressed && enabled) E.AmberDim else E.Black)
        if (pressed && enabled) drawPath(polygon(chamferPoints(size.width, size.height, cut, sw / 2f)), E.Amber.copy(alpha = 0.24f), style = Stroke(sw * 3f))
        val wide = size.width > 200.dp.toPx()
        clipPath(outer) {
            val bw = if (wide) min(size.width * 0.16f, 46.dp.toPx()) else min(size.width * 0.09f, 12.dp.toPx())
            val gap = 4.5.dp.toPx()
            var k = -size.height
            while (k < bw) {
                val c = if (enabled) lerpC(E.Red, E.Amber, ((k + size.height) / (bw + size.height)).coerceIn(0f, 1f)) else E.Dim
                drawLine(c.copy(alpha = if (enabled) 0.9f else 0.35f), Offset(k, size.height), Offset(k + size.height, 0f), 2.dp.toPx()); k += gap
            }
            if (!wide) { drawLine(line, Offset(bw, 0f), Offset(bw, size.height), hair * 1.5f); return@clipPath }
            // diagonal end of the hatch block
            val blk = Path().apply { moveTo(bw, 0f); lineTo(bw + size.height * 0.45f, 0f); lineTo(bw, size.height); close() }
            drawPath(blk, E.Black)
            drawLine(line, Offset(bw + size.height * 0.45f, 0f), Offset(bw, size.height), hair * 1.5f)
        }
        drawPath(polygon(chamferPoints(size.width, size.height, cut, 4.dp.toPx())), line.copy(alpha = 0.35f), style = Stroke(hair))
        drawPath(polygon(chamferPoints(size.width, size.height, cut, sw / 2f)), line, style = Stroke(sw))
        if (wide) {
            val cx = size.width - 18.dp.toPx(); val cy = size.height / 2f; val ch = min(7.dp.toPx(), size.height * 0.2f)
            val chev = Path().apply { moveTo(cx - ch * 0.6f, cy - ch); lineTo(cx + ch * 0.4f, cy); lineTo(cx - ch * 0.6f, cy + ch) }
            drawPath(chev, line, style = Stroke(2.dp.toPx()))
        }
        return true
    }

    /** Console dock: black body, 1.5 dp amber chamfered frame + inner hairline, vertical dividers between tabs, a hash
     *  strip on the bottom edge; the active tab is a FILLED amber-tinted chamfered block with a heavy amber frame. */
    override fun DrawScope.dock(active: Rect?, a: Atmos?): Boolean {
        val sw = 1.5.dp.toPx(); val hair = 1.dp.toPx()
        val cut = min(12.dp.toPx(), size.height * 0.25f)
        drawPath(polygon(chamferPoints(size.width, size.height, cut)), E.Black)
        drawPath(polygon(chamferPoints(size.width, size.height, cut, 4.dp.toPx())), E.Amber.copy(alpha = 0.30f), style = Stroke(hair))
        drawPath(polygon(chamferPoints(size.width, size.height, cut, sw / 2f)), E.Amber, style = Stroke(sw))
        val pad = 6.dp.toPx()
        if (active != null && active.width > 0f) {
            val slot = active.width + 4.dp.toPx()
            val n = ((size.width - 2 * pad) / slot).let { kotlin.math.round(it).toInt() }.coerceIn(2, 6)
            val sl = (size.width - 2 * pad) / n
            for (i in 1 until n) {
                val x = pad + i * sl
                drawLine(E.Amber.copy(alpha = 0.40f), Offset(x, size.height * 0.24f), Offset(x, size.height * 0.76f), hair)
            }
            // hash strip on the bottom edge, centred
            val hw = 3.dp.toPx(); val gap = 3.dp.toPx(); val cnt = 10
            val y0 = size.height - 4.dp.toPx(); val y1 = size.height - sw
            var x = size.width * 0.5f - cnt * (hw + gap) / 2f
            repeat(cnt) {
                drawPath(polygon(listOf(Offset(x + (y1 - y0), y0), Offset(x + (y1 - y0) + hw, y0), Offset(x + hw, y1), Offset(x, y1))), E.Amber.copy(alpha = 0.8f))
                x += hw + gap
            }
            val r = active.deflate(4.dp.toPx())
            translate(r.left, r.top) {
                val c = min(9.dp.toPx(), r.height * 0.28f)
                drawPath(polygon(chamferPoints(r.width, r.height, c)), E.Amber.copy(alpha = 0.17f))
                drawPath(polygon(chamferPoints(r.width, r.height, c, 3.5.dp.toPx())), E.Amber.copy(alpha = 0.45f), style = Stroke(hair))
                drawPath(polygon(chamferPoints(r.width, r.height, c, 1.dp.toPx())), E.Amber, style = Stroke(2.dp.toPx()))
                val wd = 6.dp.toPx()
                drawPath(polygon(listOf(Offset(r.width - wd, 0f), Offset(r.width, 0f), Offset(r.width, wd))), E.Amber)
                drawPath(polygon(listOf(Offset(0f, r.height - wd), Offset(wd, r.height), Offset(0f, r.height))), E.Amber)
            }
        }
        return true
    }

    /** Square-cornered toggle: outlined track, square knob; on = dim amber track + amber knob at the end. */
    override fun DrawScope.toggle(on: Float, enabled: Boolean, a: Atmos?): Boolean {
        val sw = 1.5.dp.toPx()
        val line = if (!enabled) E.Dim.copy(alpha = 0.6f) else lerpC(E.Dim, E.Amber, on)
        val trackH = size.height * 0.62f
        val top = (size.height - trackH) / 2f
        translate(0f, top) {
            val c = 3.dp.toPx()
            drawPath(polygon(chamferPoints(size.width, trackH, c)), E.AmberDim.copy(alpha = 0.8f * on))
            drawPath(polygon(chamferPoints(size.width, trackH, c, sw / 2f)), line, style = Stroke(sw))
            val k = trackH - 6.dp.toPx()
            val x = 3.dp.toPx() + (size.width - k - 6.dp.toPx()) * on
            drawRect(if (enabled) lerpC(E.Dim, E.Amber, on) else E.Dim.copy(alpha = 0.6f), Offset(x, 3.dp.toPx()), Size(k, k))
        }
        return true
    }

    // ------------------------------------------------------------------------------------------- gauges

    /** Cell meter: lit cells in the bar's accent (a.glow) rising in intensity to the value; unlit cells dark track. */
    override fun DrawScope.bar(f: Float, a: Atmos?): Boolean {
        val on = a?.glow ?: E.Amber
        val cells = (size.width / 5.dp.toPx()).toInt().coerceIn(6, 80)
        val slot = size.width / cells
        val lit = (f.coerceIn(0f, 1f) * cells).toInt()
        for (i in 0 until cells) {
            val c = if (i < lit) on.copy(alpha = 0.45f + 0.55f * (i + 1) / lit.coerceAtLeast(1)) else E.Track
            drawRect(c, Offset(i * slot, 0f), Size(slot * 0.66f, size.height))
        }
        return true
    }

    /** Tall labelled meter: chamfered amber frame, block cells along the bottom strip, label (amber) above them. */
    override fun DrawScope.meter(f: Float, colors: List<Color>): Boolean {
        val sw = 1.5.dp.toPx()
        val c = min(8.dp.toPx(), size.height * 0.25f)
        drawPath(polygon(chamferPoints(size.width, size.height, c)), E.Black)
        drawPath(polygon(chamferPoints(size.width, size.height, c, sw / 2f)), E.Amber, style = Stroke(sw))
        val pad = 12.dp.toPx(); val h = 4.dp.toPx()
        translate(pad, size.height - 6.dp.toPx() - h) {
            val w = size.width - 2 * pad
            val cells = (w / 5.dp.toPx()).toInt().coerceIn(8, 80)
            val slot = w / cells
            val lit = (f.coerceIn(0f, 1f) * cells).toInt()
            for (i in 0 until cells) drawRect(if (i < lit) E.Amber else E.Track, Offset(i * slot, 0f), Size(slot * 0.62f, h))
        }
        return true
    }

    override fun meterInk(): Color = E.Amber

    /** Labelled track: black chamfered body, dim-amber cells up to [f] (amber label stays >= 4.5:1 on them). */
    override fun DrawScope.track(f: Float, a: Atmos): Boolean {
        val sw = 1.2.dp.toPx(); val c = min(6.dp.toPx(), size.height * 0.3f)
        drawPath(polygon(chamferPoints(size.width, size.height, c)), E.Black)
        val inset = 3.dp.toPx()
        val w = size.width - 2 * inset
        val slot = 5.dp.toPx()
        val cells = (w / slot).toInt().coerceAtLeast(4)
        val lit = (f.coerceIn(0f, 1f) * cells).toInt()
        val fill = E.Amber.copy(alpha = 0.26f)
        for (i in 0 until lit) drawRect(fill, Offset(inset + i * slot, inset), Size(slot * 0.7f, size.height - 2 * inset))
        drawPath(polygon(chamferPoints(size.width, size.height, c, sw / 2f)), E.Amber.copy(alpha = 0.8f), style = Stroke(sw))
        return true
    }

    /** Baseline scale (HRV): a solid mint gradient bar (deep teal → mint, a graph progression) in a thin frame, the
     *  baseline band bracketed above and below, an amber/yellow position marker with a crisp halo. */
    override fun DrawScope.spectrum(position: Float, band: ClosedFloatingPointRange<Float>?): Boolean {
        val h = min(16.dp.toPx(), size.height - 8.dp.toPx())
        val top = (size.height - h) / 2f
        val sw = 1.dp.toPx()
        translate(0f, top) {
            drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(E.MintDim, E.Teal, E.Mint)), Offset.Zero, Size(size.width, h))
            // pixel cell gaps
            val slot = 5.dp.toPx(); var x = slot
            while (x < size.width) { drawLine(E.Black.copy(alpha = 0.55f), Offset(x, 0f), Offset(x, h), sw); x += slot }
            if (band != null) {
                val x0 = band.start.coerceIn(0f, 1f) * size.width; val x1 = band.endInclusive.coerceIn(0f, 1f) * size.width
                drawLine(E.Mint, Offset(x0, -3.dp.toPx()), Offset(x1, -3.dp.toPx()), sw * 1.5f)
                drawLine(E.Mint, Offset(x0, h + 3.dp.toPx()), Offset(x1, h + 3.dp.toPx()), sw * 1.5f)
                drawLine(E.Mint, Offset(x0, -3.dp.toPx()), Offset(x0, h + 3.dp.toPx()), sw)
                drawLine(E.Mint, Offset(x1, -3.dp.toPx()), Offset(x1, h + 3.dp.toPx()), sw)
            }
            drawRect(E.Mint.copy(alpha = 0.6f), Offset(sw / 2, sw / 2), Size(size.width - sw, h - sw), style = Stroke(sw))
        }
        val x = position.coerceIn(0f, 1f) * size.width
        drawRect(RampYellow.copy(alpha = 0.30f), Offset(x - 3.5.dp.toPx(), 0f), Size(7.dp.toPx(), size.height))
        drawRect(RampYellow, Offset(x - 1.5.dp.toPx(), 0f), Size(3.dp.toPx(), size.height))
        return true
    }

    /** Block-step scale: solid blocks, hatched partial, outlined empties. */
    override fun DrawScope.capsules(filled: Float, count: Int, color: Color): Boolean {
        val c = if (color == E.Red) E.Red else E.Amber
        drawBlockSteps(if (count > 0) filled / count else 0f, count, c, c.copy(alpha = 0.55f))
        return true
    }

    /** Step bars rising left to right, lit bars coloured along the heat ramp (mint → yellow → amber → red); unlit bars
     *  are dim outlines. */
    override fun DrawScope.segments(f: Float, count: Int): Boolean {
        val n = count.coerceAtLeast(1)
        val lit = f.coerceIn(0f, 1f) * n
        val slot = size.width / n
        val bw = slot * 0.62f
        val sw = 1.dp.toPx()
        for (i in 0 until n) {
            val t = i / (n - 1f).coerceAtLeast(1f)
            val bh = size.height * (0.32f + 0.68f * t)
            val x = i * slot + (slot - bw) / 2f
            if (i < lit) drawRect(ramp(t), Offset(x, size.height - bh), Size(bw, bh))
            else drawRect(E.Red.copy(alpha = 0.40f), Offset(x + sw / 2, size.height - bh + sw / 2), Size(bw - sw, bh - sw), style = Stroke(sw))
        }
        drawLine(E.Mint.copy(alpha = 0.6f), Offset(0f, size.height - 0.5.dp.toPx()), Offset(size.width, size.height - 0.5.dp.toPx()), sw)
        return true
    }

    /** SpO2 / breathing: a mint stepped pixel spectrum (columns of square cells following a smooth breathing curve),
     *  brightest at the crest, on a mint dotted baseline. Decorative like the v1.0 waveform it replaces. */
    override fun DrawScope.waveform(amp: Float, colors: List<Color>): Boolean {
        val cell = 4.dp.toPx(); val gap = 1.5.dp.toPx(); val pitch = cell + gap
        val cols = (size.width / pitch).toInt().coerceAtLeast(4)
        val maxRows = ((size.height - cell) / pitch).toInt().coerceIn(1, 6)
        val live = amp >= 0.5f
        val base = size.height - cell
        for (i in 0 until cols) {
            val u = i / (cols - 1f)
            val wave = 0.5f + 0.5f * kotlin.math.sin(u * 6.2832f * 2.2f - 1.2f) * (0.55f + 0.45f * kotlin.math.sin(u * 3.1416f))
            val rows = 1 + (wave * (maxRows - 1) * (if (live) 1f else 0.4f)).toInt()
            val x = i * pitch
            for (r in 0 until rows) {
                val top = r == rows - 1
                val c = if (top) E.Mint else E.Teal.copy(alpha = 0.55f + 0.1f * r)
                drawRect(c, Offset(x, base - r * pitch), Size(cell, cell))
            }
        }
        return true
    }

    /** Last-7 bars: stepped mint pixel columns rising to today (today solid mint, earlier days teal), empty days a dim
     *  outlined cell, a thin mint baseline. */
    override fun DrawScope.weekBars(v: List<Float>, f: Float): Boolean {
        val n = v.size.coerceAtLeast(1)
        val gap = 3.dp.toPx(); val bw = (size.width - gap * (n - 1)) / n
        val cell = bw.coerceAtMost(6.dp.toPx()); val pitch = cell + 1.5.dp.toPx()
        val rowsMax = (size.height / pitch).toInt().coerceAtLeast(1)
        v.forEachIndexed { i, x ->
            val today = i == v.lastIndex
            val left = i * (bw + gap) + (bw - cell) / 2f
            val rows = if (x <= 0f) 0 else (x * f * rowsMax).toInt().coerceAtLeast(1)
            if (rows == 0) drawRect(E.Teal.copy(alpha = 0.5f), Offset(left + 0.5f, size.height - cell + 0.5f), Size(cell - 1f, cell - 1f), style = Stroke(1.dp.toPx()))
            for (r in 0 until rows) drawRect(if (today) E.Mint else E.Teal.copy(alpha = 0.55f + 0.45f * (r + 1) / rows), Offset(left, size.height - cell - r * pitch), Size(cell, cell))
        }
        return true
    }

    /** Secondary pill / chip: black chamfered body, 1 dp outline; selected = dim-amber fill + amber outline. */
    override fun DrawScope.pill(selected: Float, enabled: Boolean, accent: Color): Boolean {
        val sw = 1.dp.toPx(); val c = min(6.dp.toPx(), size.height * 0.28f)
        drawPath(polygon(chamferPoints(size.width, size.height, c)), E.Black)
        if (selected > 0.01f) drawPath(polygon(chamferPoints(size.width, size.height, c)), E.AmberDim.copy(alpha = 0.85f * selected))
        val line = if (!enabled) E.Dim.copy(alpha = 0.6f) else lerpC(E.Amber.copy(alpha = 0.55f), E.Amber, selected)
        drawPath(polygon(chamferPoints(size.width, size.height, c, sw / 2f)), line, style = Stroke(if (selected > 0.5f) sw * 1.5f else sw))
        return true
    }

    /** Wireframe globe (instrument reticle) instead of a glossy orb; its radius still breathes with [breath]. */
    override fun DrawScope.orb(breath: Float, a: Atmos): Boolean {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = size.minDimension / 2f * (0.70f + 0.18f * breath)
        val sw = 1.dp.toPx()
        val line = E.Mint
        drawCircle(E.Black, r, c)
        drawCircle(line, r, c, style = Stroke(sw * 1.4f))
        for (k in listOf(0.35f, 0.7f)) {               // meridians
            drawOval(line.copy(alpha = 0.55f), Offset(c.x - r * k, c.y - r), Size(2 * r * k, 2 * r), style = Stroke(sw))
        }
        for (k in listOf(-0.5f, 0f, 0.5f)) {            // parallels
            val y = c.y + r * k
            val hw = r * kotlin.math.sqrt(1f - k * k)
            drawLine(line.copy(alpha = 0.55f), Offset(c.x - hw, y), Offset(c.x + hw, y), sw)
        }
        drawLine(E.Amber, Offset(c.x - r - 4.dp.toPx(), c.y), Offset(c.x - r + 3.dp.toPx(), c.y), sw * 1.5f)
        drawLine(E.Amber, Offset(c.x + r - 3.dp.toPx(), c.y), Offset(c.x + r + 4.dp.toPx(), c.y), sw * 1.5f)
        return true
    }

    /** Today hero arc → instrument gauge: square cells along the arc, lit up to the orb in the metric colour (a.glow),
     *  unlit as dim amber outlines; the orb becomes a crisp reticle (outline + crosshair + 3 dp core, no blur, no glow field). */
    override fun DrawScope.heroArc(arc: androidx.compose.ui.graphics.Path, pos: Offset, r: Float, a: Atmos, t: Float): Boolean {
        val pm = androidx.compose.ui.graphics.PathMeasure().apply { setPath(arc, false) }
        val len = pm.length
        if (len <= 0f) return true
        // orb fraction along the arc = nearest sample to pos
        var best = 0f; var bd = Float.MAX_VALUE
        for (i in 0..120) { val q = pm.getPosition(len * i / 120f); val d = (q - pos).getDistanceSquared(); if (d < bd) { bd = d; best = i / 120f } }
        val step = 11.dp.toPx(); val cell = 5.dp.toPx(); val sw = 1.dp.toPx()
        val n = (len / step).toInt().coerceAtLeast(2)
        val on = a.glow
        for (i in 0..n) {
            val f = i / n.toFloat()
            val c = pm.getPosition(len * f)
            val tl = Offset(c.x - cell / 2f, c.y - cell / 2f)
            // value progression along the arc: low = red, high = mint (recovery: higher is better)
            if (f <= best) drawRect(ramp(1f - f), tl, Size(cell, cell))
            else drawRect(E.Amber.copy(alpha = 0.40f), tl, Size(cell, cell), style = Stroke(sw))
        }
        drawCircle(E.Black, r, pos)
        drawCircle(on, r, pos, style = Stroke(1.5.dp.toPx()))
        drawCircle(on.copy(alpha = 0.22f), r + 3.dp.toPx(), pos, style = Stroke(sw))
        val ext = r + 6.dp.toPx(); val inner = r * 0.45f
        drawLine(on, Offset(pos.x - ext, pos.y), Offset(pos.x - inner, pos.y), sw)
        drawLine(on, Offset(pos.x + inner, pos.y), Offset(pos.x + ext, pos.y), sw)
        drawLine(on, Offset(pos.x, pos.y - ext), Offset(pos.x, pos.y - inner), sw)
        drawLine(on, Offset(pos.x, pos.y + inner), Offset(pos.x, pos.y + ext), sw)
        drawRect(on, Offset(pos.x - 1.5.dp.toPx(), pos.y - 1.5.dp.toPx()), Size(3.dp.toPx(), 3.dp.toPx()))
        return true
    }

    /** Icon chip: small chamfered square, black fill, 1 dp outline in the chip colour. */
    override fun DrawScope.chip(color: Color): Boolean {
        val sw = 1.dp.toPx(); val c = min(4.dp.toPx(), size.minDimension / 4f)
        drawPath(polygon(chamferPoints(size.width, size.height, c)), E.Black)
        drawPath(polygon(chamferPoints(size.width, size.height, c, sw / 2f)), color, style = Stroke(sw))
        return true
    }

    // ------------------------------------------------------------------------------------------- status

    /** Status chip → outlined square banner: red for warn/error colours, mint for good, amber otherwise. */
    @Composable
    override fun statusChip(text: String, color: Color, modifier: Modifier): Boolean {
        EvaStatusBanner(text, levelOf(color), modifier)
        return true
    }

    /** Card title: bold condensed caps (Rajdhani) in amber. A card header ([header]) sits in a framed tab: a rule under
     *  the title from the inner border, a 45° notch rising to the top frame, and a solid amber bar on the top border. */
    @Composable
    override fun cardTitle(text: String, header: Boolean, modifier: Modifier): Boolean {
        val style = androidx.compose.ui.text.TextStyle(
            fontFamily = EvaFonts.Bold, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
            fontSize = if (header) 19.sp else 15.sp, lineHeight = if (header) 20.sp else 17.sp, letterSpacing = 0.5.sp, color = E.Amber,
            lineHeightStyle = androidx.compose.ui.text.style.LineHeightStyle(androidx.compose.ui.text.style.LineHeightStyle.Alignment.Center,
                androidx.compose.ui.text.style.LineHeightStyle.Trim.Both),
        )
        val m = if (!header) modifier else modifier.drawBehind {   // callers give the title a 6 dp end padding: the notch lives in it
            val sw = 1.5.dp.toPx()
            val pad = 14.dp.toPx() - EvaPanel.INNER_DP.dp.toPx()     // card padding minus the inner-border inset
            val yb = size.height + 4.dp.toPx()
            val xr = size.width + 1.dp.toPx()
            val notch = 5.dp.toPx()
            val top = -14.dp.toPx() - 8.dp.toPx()                    // up to (and past) the card top; the card clips it
            val tab = Path().apply { moveTo(-pad, yb); lineTo(xr, yb); lineTo(xr + notch, yb - notch); lineTo(xr + notch, top) }
            drawPath(tab, E.Amber, style = Stroke(sw))
            // solid bar hanging on the top inner border, right of the tab
            val by = -pad
            drawRect(E.Amber, Offset(xr + notch + 8.dp.toPx(), by), Size(34.dp.toPx(), 4.dp.toPx()))
            drawRect(E.Amber.copy(alpha = 0.55f), Offset(xr + notch + 46.dp.toPx(), by), Size(6.dp.toPx(), 4.dp.toPx()))
            // minor ticks hanging under the rule, at the left
            var x = 0f
            while (x < size.width * 0.6f) { drawLine(E.Amber.copy(alpha = 0.55f), Offset(x, yb), Offset(x, yb + 2.5.dp.toPx()), 1.dp.toPx()); x += 4.dp.toPx() }
        }
        androidx.compose.material3.Text(text.uppercase(), style = style, modifier = m, maxLines = 1, softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        return true
    }

    /** Recovery driver bar: thin amber frame with a centre (baseline) mark; better = mint gradient to the right,
     *  worse = amber → red gradient to the left (a value progression), pixel cell gaps, a crisp end marker. */
    override fun DrawScope.driver(f: Float, hasValue: Boolean): Boolean {
        val sw = 1.dp.toPx()
        val grow = 3.dp.toPx()   // the bar reads 14 dp tall: 3 dp above and below its 8 dp slot (the row is taller)
        translate(0f, -grow) { drawDriver(f, hasValue, size.height + 2 * grow, sw) }
        return true
    }

    private fun DrawScope.drawDriver(f: Float, hasValue: Boolean, h: Float, sw: Float) {
        val mid = size.width / 2f
        drawRect(E.Black, Offset.Zero, Size(size.width, h))
        if (hasValue) {
            val w = mid * kotlin.math.abs(f).coerceIn(0f, 1f)
            if (f >= 0f) drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(E.MintDim, E.Teal, E.Mint), startX = mid, endX = mid + mid),
                Offset(mid, 0f), Size(w.coerceAtLeast(2.dp.toPx()), h))
            else drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(E.Red, E.Amber, RampYellow), startX = 0f, endX = mid),
                Offset(mid - w, 0f), Size(w.coerceAtLeast(2.dp.toPx()), h))
            val slot = 4.dp.toPx(); var x = slot
            while (x < size.width) { drawLine(E.Black.copy(alpha = 0.6f), Offset(x, 0f), Offset(x, h), sw); x += slot }
            val ex = if (f >= 0f) mid + w else mid - w
            drawRect(Color(0xFFFFE9C8), Offset(ex - sw, -2.dp.toPx()), Size(2 * sw, h + 4.dp.toPx()))
        }
        drawRect(E.Amber.copy(alpha = 0.7f), Offset(sw / 2, sw / 2), Size(size.width - sw, h - sw), style = Stroke(sw))
        drawLine(E.Amber, Offset(mid, -2.dp.toPx()), Offset(mid, h + 2.dp.toPx()), 1.5.dp.toPx())
    }

    /** Driver verdict: a small square dot + caps word coloured by meaning (better / typical mint, worse red). */
    @Composable
    override fun verdict(word: String, level: Int?, modifier: Modifier): Boolean {
        val c = when (level) { null -> E.Dim; -1 -> E.Red; else -> E.Mint }
        androidx.compose.foundation.layout.Row(modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            if (level != null) androidx.compose.foundation.layout.Box(Modifier.size(7.dp).drawBehind { drawCircle(c) })
            androidx.compose.foundation.layout.Spacer(Modifier.width(5.dp))
            androidx.compose.material3.Text(word.uppercase(), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Clip,
                style = androidx.compose.ui.text.TextStyle(fontFamily = EvaFonts.Bold, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                    fontSize = 13.sp, letterSpacing = 0.3.sp, color = c))
        }
        return true
    }

    fun levelOf(color: Color): EvaLevel {
        val p = ColorMath.toLch(color)
        return when {
            p.c < 0.04 -> EvaLevel.Info
            color == E.Red || ColorMath.hueDistance(p.h, ColorMath.toLch(E.Red).h) < 12 -> EvaLevel.Alert
            ColorMath.hueDistance(p.h, ColorMath.toLch(E.Mint).h) < 25 -> EvaLevel.Stable
            else -> EvaLevel.Notice
        }
    }

    internal fun lerpC(a: Color, b: Color, t: Float) = androidx.compose.ui.graphics.lerp(a, b, t.coerceIn(0f, 1f))
}
