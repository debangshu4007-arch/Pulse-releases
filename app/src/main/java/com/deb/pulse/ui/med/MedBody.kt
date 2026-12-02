package com.deb.pulse.ui.med

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.deb.pulse.med.ScanOrder
import com.deb.pulse.train.Region
import com.deb.pulse.ui.body.BodyAssets
import com.deb.pulse.ui.body.BodyHeat
import com.deb.pulse.ui.body.BodyWebState
import com.deb.pulse.ui.body.BodyWebTheme
import com.deb.pulse.ui.body.BodyWebView
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.fx.fxTime
import kotlin.math.sin

/**
 * Body-scan figure: the live three.js body (BodyWebView, auto-rotating, no touches) with the region in focus lit in
 * the mode's colour, the regions already scanned left softly glowing (a trail of settled muscles) and the rest dark.
 * When the WebView isn't available (Robolectric renders, a failed WebView) it draws the baked X-ray stills with the
 * same highlight, choosing the side that shows the region.
 */
@Composable
fun ScanBody(current: Region?, scanned: List<Region>, a: Atmos, modifier: Modifier = Modifier, forceBaked: Boolean = false) {
    val inspection = LocalInspectionMode.current
    val baked = forceBaked || BodyAssets.mode(inspection) == com.deb.pulse.ui.body.Body3DMode.BAKED
    var failed by remember { mutableStateOf(false) }
    if (baked || failed) { BakedScan(current, scanned, a, modifier); return }
    val heat = remember(current, scanned) { scanHeat(current, scanned, a) }
    Box(modifier) {
        BodyWebView(heat = heat, selected = current, onSelect = {}, interactive = false, modifier = Modifier.fillMaxSize(),
            onState = { if (it is BodyWebState.Failed) failed = true }, theme = BodyWebTheme.Default)
    }
}

/** Heat for the page: current = full, scanned = a soft settled glow, everything else in the scan = faint rest. */
fun scanHeat(current: Region?, scanned: List<Region>, a: Atmos): Map<Region, BodyHeat> = buildMap {
    val rest = a.deep.toArgb().toLong() and 0xFFFFFFFFL
    val settled = a.mid.toArgb().toLong() and 0xFFFFFFFFL
    val hot = a.hi.toArgb().toLong() and 0xFFFFFFFFL
    for (r in ScanOrder.ALLOWED) put(r, BodyHeat(0.05f, rest))
    for (r in scanned) put(r, BodyHeat(0.32f, settled))
    current?.let { put(it, BodyHeat(1f, hot)) }
}

private class BakedSide(val base: ImageBitmap, val masks: Map<Region, ImageBitmap>)
private val bakedSides = HashMap<String, BakedSide?>()

@Composable
private fun BakedScan(current: Region?, scanned: List<Region>, a: Atmos, modifier: Modifier) {
    val ctx = LocalContext.current
    fun load(side: String): BakedSide? = bakedSides.getOrPut(side) {
        runCatching {
            val am = ctx.assets
            val base = am.open("body/baked/$side/base.webp").use { BitmapFactory.decodeStream(it) }?.asImageBitmap() ?: return@runCatching null
            val masks = Region.entries.mapNotNull { r -> runCatching { am.open("body/baked/$side/${r.name}.webp").use { BitmapFactory.decodeStream(it) } }.getOrNull()?.let { r to it.asImageBitmap() } }.toMap()
            BakedSide(base, masks)
        }.getOrNull()
    }
    val back = current != null && !current.front && current.back
    val img = remember(back) { load(if (back) "back" else "front") }
    val t = fxTime()
    Canvas(modifier) {
        val b = img ?: return@Canvas
        val iw = b.base.width.toFloat(); val ih = b.base.height.toFloat()
        val s = minOf(size.width / iw, size.height / ih)
        val dw = (iw * s).toInt(); val dh = (ih * s).toInt()
        val off = IntOffset(((size.width - dw) / 2).toInt(), ((size.height - dh) / 2).toInt()); val dst = IntSize(dw, dh)
        drawImage(b.base, dstOffset = off, dstSize = dst, alpha = 0.55f)
        val pulse = 0.82f + 0.18f * sin(t.value * 1.4f)
        for (r in scanned) b.masks[r]?.let { drawImage(it, dstOffset = off, dstSize = dst, alpha = 0.30f, colorFilter = rim(a.mid), blendMode = BlendMode.Plus) }
        current?.let { r ->
            b.masks[r]?.let {
                drawImage(it, dstOffset = off, dstSize = dst, alpha = 0.30f * pulse, colorFilter = fillOf(a.glow), blendMode = BlendMode.SrcOver)
                drawImage(it, dstOffset = off, dstSize = dst, alpha = pulse, colorFilter = rim(a.hi), blendMode = BlendMode.Plus)
            }
        }
    }
}

/** Mask luminance as alpha, painted in [c]. */
private fun fillOf(c: Color) = ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
    0f, 0f, 0f, 0f, c.red * 255f, 0f, 0f, 0f, 0f, c.green * 255f, 0f, 0f, 0f, 0f, c.blue * 255f, 0.2126f, 0.7152f, 0.0722f, 0f, 0f,
)))

/** Tint only the bright fresnel rim of a baked mask (same remap as the Body page). */
private fun rim(c: Color): ColorFilter {
    val g = floatArrayOf(0.2126f, 0.7152f, 0.0722f)
    fun row(k: Float) = floatArrayOf(2.5f * k * g[0], 2.5f * k * g[1], 2.5f * k * g[2], 0f, -1.5f * k * 255f)
    return ColorFilter.colorMatrix(ColorMatrix(row(c.red) + row(c.green) + row(c.blue) + floatArrayOf(0f, 0f, 0f, 1f, 0f)))
}
