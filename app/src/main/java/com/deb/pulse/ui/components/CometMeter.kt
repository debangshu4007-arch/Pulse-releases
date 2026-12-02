package com.deb.pulse.ui.components

import android.graphics.BlurMaskFilter
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.paddingFromBaseline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import com.deb.pulse.R
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.PulseTokens
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

/**
 * v1.3.4 Recovery "comet" meter (Deb's _UI_Meter artboard + the approved mock work/meter/comet-states.png, maths from
 * work/meter/comet.py). A semicircular band (his SVG path, 1080 viewBox), a comet-trail fill that eases from the
 * state's deep base colour to a white-hot tip (s^1.6 ramp, soft head feather) with a 2-layer glow weighted to the
 * head, white-tinted ticks at 25 %, the unfilled track at 10 %, the big number above the band and
 * "RECOVERY · OPTIMAL" in the bowl, both Space Grotesk Medium (OFL, res/font/space_grotesk_medium.ttf).
 * Motion: the fill springs in from 0 ([sweep]), the palette cross-fades when the state changes, the tip glow breathes
 * on the shared fx clock (draw-only, no recomposition per frame).
 */
enum class CometState { OPTIMAL, FAIR, LOW, NONE }

data class CometPalette(val stops: List<Color>, val tick: Color)

object CometMath {
    /** Same thresholds as recoveryStatus (Format.kt): ≥ 67 Optimal, ≥ 34 Fair, else Low (labels renamed from Primed/Moderate in 1.3.5-dev). */
    const val OPTIMAL_MIN = 67
    const val FAIR_MIN = 34

    /** Deb's band (1080 × 1080 artboard) and its gauge centre. */
    const val BAND = "M264.44,639.72l-68.44-28.87c11.75-41.7,45.3-80.53,96.66-110.81,64.89-38.26,152.89-59.75,244.66-59.75.89,0,1.79,0,2.68,0,.89,0,1.79,0,2.68,0,91.77,0,179.77,21.49,244.66,59.75,51.36,30.28,84.91,69.11,96.66,110.81l-68.44,28.87c-2.17-40.56-33.15-79.22-81.96-108-50.64-29.85-119.31-46.63-190.92-46.63-.89,0-1.79,0-2.68,0-.89,0-1.79,0-2.68,0-71.61,0-140.29,16.77-190.92,46.63-48.81,28.78-79.79,67.44-81.96,108Z"
    const val CX = 540f
    const val CY = 642f
    /** Angular extent of the band around (CX, CY), maths degrees (CCW from +x): measured from the path (left 179.5°, right 0.5°). */
    const val A_START = 179.5f
    const val A_END = 0.5f
    /** The meter frame inside the artboard (the mock's crop, top trimmed 30 px). */
    const val FRAME_X = 110f
    const val FRAME_Y = 150f
    const val FRAME_W = 860f
    const val FRAME_H = 510f
    /** Number: 170 px, baseline y 300; label: 34 px, baseline y 600 (artboard px). */
    const val NUM_SIZE = 170f
    const val NUM_BASELINE = 300f
    const val LABEL_SIZE = 34f
    const val LABEL_BASELINE = 600f
    const val TICK_W = 8f
    /** Deb's 11 ticks (x1, y1, x2, y2). */
    val TICKS = floatArrayOf(
        540f, 381.78f, 540f, 427.05f, 609.89f, 435.6f, 615.15f, 390.63f, 685.67f, 449.75f, 697.14f, 405.95f,
        759.41f, 475.75f, 778.24f, 434.58f, 828.49f, 517.64f, 856.95f, 482.42f, 879.26f, 576.13f, 918.86f, 554.19f,
        470.11f, 435.6f, 464.85f, 390.63f, 394.33f, 449.75f, 382.86f, 405.95f, 320.59f, 475.75f, 301.76f, 434.58f,
        251.51f, 517.64f, 223.05f, 482.42f, 200.74f, 576.13f, 161.14f, 554.19f,
    )
    /** Mid-band radius every 10° (0…180), measured from the path (the band is a flattened semicircle). */
    private val MID_R = floatArrayOf(293.3f, 302.0f, 279.3f, 253.5f, 230.1f, 210.9f, 196.7f, 186.9f, 181.3f, 179.4f, 181.3f, 186.9f, 196.7f, 211.0f, 230.0f, 253.5f, 279.3f, 302.0f, 293.3f)
    /** Head feather (fraction of the scale) and the comet ease exponent (comet.py). */
    const val FEATHER = 0.016f
    /** The glow fades out over this much of the scale past the head (no hard ray). */
    const val GLOW_FEATHER = 0.08f
    const val EASE = 1.6f

    fun state(score: Int?): CometState = when {
        score == null -> CometState.NONE
        score >= OPTIMAL_MIN -> CometState.OPTIMAL
        score >= FAIR_MIN -> CometState.FAIR
        else -> CometState.LOW
    }

    /** v1.0.1: label font scale so up to ~20 caps fit the bowl at full size; longer labels shrink (never below 0.72). */
    fun labelScale(chars: Int): Float = (20f / chars.coerceAtLeast(1)).coerceIn(0.72f, 1f)

    fun label(s: CometState): String = when (s) { CometState.OPTIMAL -> "Optimal"; CometState.FAIR -> "Fair"; CometState.LOW -> "Low"; CometState.NONE -> "No data" }

    /** Fill fraction for a 0–100 score. */
    fun fraction(score: Int?): Float = ((score ?: 0) / 100f).coerceIn(0f, 1f)

    /** Maths angle (degrees) of scale position [f]: 0 = left end of the band, 1 = right end. */
    fun angleOf(f: Float): Float = A_START - (A_START - A_END) * f.coerceIn(0f, 1f)

    /** Position on a Compose sweep gradient (0 = 3 o'clock, clockwise, y down) for scale position [f]. */
    fun sweepPos(f: Float): Float = (360f - angleOf(f)) / 360f

    /** Comet ramp position for a point at [f] along a fill that ends at [v] (0 = tail … 1 = head). */
    fun ease(f: Float, v: Float): Float = if (v <= 0f) 0f else (f / v).coerceIn(0f, 1f).pow(EASE)

    fun ramp(stops: List<Color>, s: Float): Color {
        val n = stops.size - 1
        val x = s.coerceIn(0f, 1f) * n
        val i = x.toInt().coerceAtMost(n - 1)
        return lerp(stops[i], stops[i + 1], x - i)
    }

    fun midRadius(angleDeg: Float): Float {
        val a = angleDeg.coerceIn(0f, 180f) / 10f
        val i = a.toInt().coerceAtMost(MID_R.size - 2)
        return MID_R[i] + (MID_R[i + 1] - MID_R[i]) * (a - i)
    }

    /** The head of the fill (artboard px) for scale position [f]. */
    fun tip(f: Float): Offset {
        val a = angleOf(f); val r = midRadius(a); val rad = a * PI.toFloat() / 180f
        return Offset(CX + r * cos(rad), CY - r * sin(rad))
    }

    val Optimal = CometPalette(listOf(Color(0xFF003D2B), Color(0xFF00A86B), Color(0xFF3EF0A0), Color(0xFFD8FFE9)), Color(0xFFE6FFF1))
    val Fair = CometPalette(listOf(Color(0xFF4A3000), Color(0xFFE0A400), Color(0xFFFFD84A), Color(0xFFFFF6D6)), Color(0xFFFFF6DC))
    val Low = CometPalette(listOf(Color(0xFF4A0A12), Color(0xFFE0303A), Color(0xFFFF7A3D), Color(0xFFFFE3CF)), Color(0xFFFFE9E0))
    val Neutral = CometPalette(listOf(Color(0xFF2A2A30), Color(0xFF8A8A96), Color(0xFFC8C8D0), Color(0xFFFFFFFF)), Color(0xFFFFFFFF))

    fun palette(s: CometState): CometPalette = when (s) { CometState.OPTIMAL -> Optimal; CometState.FAIR -> Fair; CometState.LOW -> Low; CometState.NONE -> Neutral }

    fun mix(a: CometPalette, b: CometPalette, t: Float): CometPalette =
        if (t >= 1f) b else if (t <= 0f) a else CometPalette(a.stops.indices.map { lerp(a.stops[it], b.stops[it], t) }, lerp(a.tick, b.tick, t))

    /** Tip-glow breath multiplier (bounded 0.82 … 1, 4.5 s loop). */
    fun breath(t: Float): Float = 0.91f + 0.09f * sin(2f * PI.toFloat() * t / 4.5f)
}

/**
 * Per-theme contrast for the meter: state colours stay semantic; only track / tick / glow / ramp reach adapt.
 * Dark themes = the mock. Light themes (Silver, Aero, Citrus…): darker ticks and track, the ramp stops short of its
 * pale tip (a white-hot head would vanish on a pale hero), a gentler glow. EVA (skin): crisp, tight glow.
 */
data class CometLook(val trackA: Float, val tickA: Float, val tickInk: Boolean, val glow: Float, val rampTop: Float) {
    companion object {
        fun of(tk: PulseTokens): CometLook = when {
            tk.look.skin != null -> CometLook(trackA = 0.16f, tickA = 0.32f, tickInk = false, glow = 0.45f, rampTop = 1f)
            !tk.dark -> CometLook(trackA = 0.16f, tickA = 0.34f, tickInk = true, glow = 0.32f, rampTop = 0.72f)
            else -> CometLook(trackA = 0.10f, tickA = 0.25f, tickInk = false, glow = 1f, rampTop = 1f)
        }
    }
}

val SpaceGrotesk = FontFamily(Font(R.font.space_grotesk_medium, FontWeight.Medium))

/**
 * The meter. [score] 0–100 (null = no data / calibrating: track and ticks only); [label] is the text after
 * "RECOVERY · ". [number] draws the big numeral with the given style so call sites can attach their shared-bounds
 * modifier (Today ↔ Recovery container transform shares the number only).
 */
@Composable
fun CometMeter(
    score: Int?,
    label: String,
    modifier: Modifier = Modifier,
    key: String = "recovery",
    prefix: String = "Recovery",
    delayMs: Int = 120,
    number: @Composable (TextStyle, Modifier) -> Unit,
) {
    val tk = PulseTheme.tokens
    val look = CometLook.of(tk)
    val state = CometMath.state(score)
    val v = sweep(CometMath.fraction(score), delayMs, key = "comet:$key", damping = 0.8f, stiffness = Spring.StiffnessLow)
    // palette cross-fade on a state change (draw-only read of mix)
    val target = CometMath.palette(state)
    var from by remember { mutableStateOf(target) }
    var to by remember { mutableStateOf(target) }
    val mix = remember { Animatable(1f) }
    val reduce = LocalReduceMotion.current
    LaunchedEffect(state, reduce) {
        if (to == target) return@LaunchedEffect
        from = CometMath.mix(from, to, mix.value); to = target
        if (reduce) { mix.snapTo(1f); return@LaunchedEffect }
        mix.snapTo(0f)
        kotlinx.coroutines.withContext(ForceMotion) { mix.animateTo(1f, tween(520)) }
    }
    val t = com.deb.pulse.ui.fx.fxTime()
    val band = remember { PathParser().parsePathString(CometMath.BAND).toPath() }
    val ink = tk.text.primary
    val desc = if (prefix.isBlank()) label else if (score == null) "$prefix, $label" else "$prefix $score percent, $label"
    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(CometMath.FRAME_W / CometMath.FRAME_H).semantics(mergeDescendants = true) { contentDescription = desc }) {
        val dens = LocalDensity.current
        val kDp = maxWidth.value / CometMath.FRAME_W            // dp per artboard px
        Box(Modifier.matchParentSize().drawWithCache {
            val k = size.width / CometMath.FRAME_W
            val px = Path().apply { addPath(band); transform(Matrix().apply { scale(k, k) }); translate(Offset(-CometMath.FRAME_X * k, -CometMath.FRAME_Y * k)) }
            fun at(x: Float, y: Float) = Offset((x - CometMath.FRAME_X) * k, (y - CometMath.FRAME_Y) * k)
            val c = at(CometMath.CX, CometMath.CY)
            val glow1 = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(blurR(18f * k), BlurMaskFilter.Blur.NORMAL) }
            val glow2 = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { maskFilter = BlurMaskFilter(blurR(48f * k), BlurMaskFilter.Blur.NORMAL) }
            val aPath = px.asAndroidPath()
            onDrawBehind {
                val pal = CometMath.mix(from, to, mix.value)
                val stops = pal.stops
                // track
                drawPath(px, stops[1].copy(alpha = look.trackA))
                val fv = v.coerceIn(0f, 1f)
                if (fv > 0.002f) {
                    val n = 20
                    fun col(i: Int) = CometMath.ramp(stops, CometMath.ease(i / n.toFloat(), 1f) * look.rampTop)
                    val fillStops = ArrayList<Pair<Float, Color>>(n + 2)
                    val glowStops = ArrayList<Pair<Float, Color>>(n + 2)
                    for (i in 0..n) {
                        val f = fv * i / n
                        val p = CometMath.sweepPos(f)
                        val s = CometMath.ease(f, fv)
                        fillStops += p to col(i)
                        glowStops += p to col(i).copy(alpha = 0.35f + 0.65f * s)
                    }
                    val endP = CometMath.sweepPos((fv + CometMath.FEATHER).coerceAtMost(1f)).coerceAtLeast(fillStops.last().first + 1e-4f)
                    fillStops += endP to col(n).copy(alpha = 0f)
                    // the glow's shader is evaluated unblurred, so a hard angular cut shows as a ray in the bowl: fade it
                    // out over a wider arc past the head instead
                    val gEnd = CometMath.sweepPos(fv + CometMath.GLOW_FEATHER).coerceAtLeast(glowStops.last().first + 2e-4f)
                    glowStops += ((glowStops.last().first + gEnd) / 2f) to col(n).copy(alpha = 0.35f)
                    glowStops += gEnd to col(n).copy(alpha = 0f)
                    val fill = Brush.sweepGradient(*fillStops.toTypedArray(), center = c)
                    val gl = Brush.sweepGradient(*glowStops.toTypedArray(), center = c)
                    val br = CometMath.breath(t.value)
                    if (look.glow > 0f) drawIntoCanvas { cv ->
                        val sh = (gl as ShaderBrush).createShader(size)
                        glow2.shader = sh; glow2.alpha = (255 * 0.45f * look.glow * br).toInt().coerceIn(0, 255)
                        cv.nativeCanvas.drawPath(aPath, glow2)
                        glow1.shader = sh; glow1.alpha = (255 * 0.55f * look.glow).toInt().coerceIn(0, 255)
                        cv.nativeCanvas.drawPath(aPath, glow1)
                    }
                    drawPath(px, fill)
                    // white-hot head: a soft 2-layer glow that breathes
                    if (look.glow > 0f) {
                        val tp = CometMath.tip(fv).let { at(it.x, it.y) }
                        val hot = if (look.rampTop < 1f) stops[2] else stops[3]
                        val r1 = 34f * k; val r2 = 96f * k
                        drawCircle(Brush.radialGradient(listOf(stops[2].copy(alpha = 0.30f * look.glow * br), Color.Transparent), tp, r2), r2, tp)
                        drawCircle(Brush.radialGradient(listOf(hot.copy(alpha = 0.55f * look.glow * br), Color.Transparent), tp, r1), r1, tp)
                    }
                }
                // ticks
                val tc = if (look.tickInk) lerp(stops[0], ink, 0.35f) else pal.tick
                val tw = CometMath.TICK_W * k
                var i = 0
                while (i < CometMath.TICKS.size) {
                    drawLine(tc.copy(alpha = look.tickA), at(CometMath.TICKS[i], CometMath.TICKS[i + 1]), at(CometMath.TICKS[i + 2], CometMath.TICKS[i + 3]), tw, cap = StrokeCap.Butt)
                    i += 4
                }
            }
        })
        val numSize = with(dens) { (CometMath.NUM_SIZE * kDp).dp.toSp() }
        val numStyle = TextStyle(fontFamily = SpaceGrotesk, fontWeight = FontWeight.Medium, fontSize = numSize, lineHeight = numSize, color = ink, textAlign = TextAlign.Center,
            fontFeatureSettings = "tnum")
        Box(Modifier.fillMaxWidth().paddingFromBaseline(top = ((CometMath.NUM_BASELINE - CometMath.FRAME_Y) * kDp).dp), contentAlignment = Alignment.TopCenter) {
            number(numStyle, Modifier)
        }
        val labSize = with(dens) { (CometMath.LABEL_SIZE * kDp).dp.toSp() }
        // v1.0.1: an empty prefix shows the label alone; a long label (calibrating) steps the size down to stay in the bowl
        val labText = if (prefix.isBlank()) label.uppercase() else "${prefix.uppercase()} · ${label.uppercase()}"
        val labFit = CometMath.labelScale(labText.length)
        Text(labText,
            style = TextStyle(fontFamily = SpaceGrotesk, fontWeight = FontWeight.Medium, fontSize = labSize * labFit, lineHeight = labSize * 1.2f, letterSpacing = 0.04.em,
                color = tk.textDim(0.62f), textAlign = TextAlign.Center),
            maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(0.56f).align(Alignment.TopCenter).paddingFromBaseline(top = ((CometMath.LABEL_BASELINE - CometMath.FRAME_Y) * kDp).dp))
    }
}

private fun blurR(sigma: Float): Float = ((sigma - 0.5f) / 0.57735f).coerceAtLeast(0.5f)
