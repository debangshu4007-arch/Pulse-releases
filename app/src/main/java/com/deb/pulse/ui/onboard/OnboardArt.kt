package com.deb.pulse.ui.onboard

import android.graphics.Bitmap
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * v1.3.3 onboarding art (Deb's Screen_1/2/3 mocks, work/onboard-v2): brand colours, the dithered full-bleed gradient,
 * the duotone photo placement, and the PULSE letters as paths. Onboarding is a brand moment, so these colours are fixed
 * (the same under every theme preset); everything else in the app reads PulseTheme.tokens.
 */
object OnboardBrand {
    /** Gradient stops sampled from s3-1.png (column average, 21 rows): violet → plum (mid) → grey → charcoal. */
    val stops: List<Pair<Float, Color>> = listOf(
        0f to Color(0xFF4F32A7),
        0.5f to Color(0xFF664666),
        0.70f to Color(0xFF4C4C4C),
        1f to Color(0xFF262626),
    )
    /** The colour behind the loader's P (screen centre) = the Android 12 splash background (res/values/onboard_colors.xml). */
    val Centre = Color(0xFF664666)
    val Ink = Color(0xFF121212)
    val White = Color.White

    /** Gradient colour at [t] (0 top … 1 bottom). */
    fun at(t: Float): Color {
        val x = t.coerceIn(0f, 1f)
        for (i in 0 until stops.size - 1) {
            val (a, ca) = stops[i]; val (b, cb) = stops[i + 1]
            if (x <= b) return androidx.compose.ui.graphics.lerp(ca, cb, (x - a) / (b - a))
        }
        return stops.last().second
    }

    val brush: Brush get() = Brush.verticalGradient(*stops.toTypedArray())
}

/**
 * The gradient as a bitmap with ±1 LSB triangular dither (fixed 64 × 64 noise tile), so the long violet → charcoal
 * ramp shows no 8-bit bands. Built once per window size off the main thread; the plain brush (same stops) is drawn
 * until it is ready, so the swap is invisible.
 */
object DitheredGradient {
    /** Renders / tests: build the bitmap during composition so the first captured frame is already dithered. */
    @Volatile var syncForTests = false
    private var cached: Pair<IntSize, ImageBitmap>? = null
    private val noise: FloatArray by lazy {
        val r = java.util.Random(0x9E37L)
        FloatArray(64 * 64) { (r.nextFloat() + r.nextFloat()) - 1f } // triangular, −1..1
    }

    fun cachedFor(size: IntSize): ImageBitmap? = cached?.takeIf { it.first == size }?.second

    fun build(size: IntSize): ImageBitmap {
        cachedFor(size)?.let { return it }
        val w = size.width.coerceAtLeast(1); val h = size.height.coerceAtLeast(1)
        val px = IntArray(w * h)
        val n = noise
        for (y in 0 until h) {
            val c = OnboardBrand.at(if (h == 1) 0f else y / (h - 1f))
            val r = c.red * 255f; val g = c.green * 255f; val b = c.blue * 255f
            val row = y * w; val ny = (y and 63) * 64
            for (x in 0 until w) {
                val d = n[ny + (x and 63)]
                val d2 = n[((y + 17) and 63) * 64 + ((x + 31) and 63)]
                val d3 = n[((y + 41) and 63) * 64 + ((x + 7) and 63)]
                val ri = (r + d + 0.5f).toInt().coerceIn(0, 255)
                val gi = (g + d2 + 0.5f).toInt().coerceIn(0, 255)
                val bi = (b + d3 + 0.5f).toInt().coerceIn(0, 255)
                px[row + x] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }
        val bmp = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
        cached = size to bmp
        return bmp
    }
}

/** Full-bleed onboarding gradient (dithered once ready). Shared by the welcome / about-you / loader screens. */
fun Modifier.onboardGradient(): Modifier = this.then(Modifier.onSizeChanged { if (gradientSize.value != it) gradientSize.value = it }.drawBehind { drawOnboardGradient() })

private val gradientSize = mutableStateOf(IntSize.Zero)
private val gradientReady = mutableStateOf<ImageBitmap?>(null)

/** Draws the dithered bitmap when it exists for this size, else the brush (and asks for the bitmap). */
fun DrawScope.drawOnboardGradient() {
    val s = IntSize(size.width.roundToInt(), size.height.roundToInt())
    val bmp = gradientReady.value?.takeIf { it.width == s.width && it.height == s.height } ?: DitheredGradient.cachedFor(s)
    if (bmp != null) drawImage(bmp)
    else drawRect(OnboardBrand.brush)
}

/** Builds the dithered bitmap for the size the gradient asked for (call once near the root of the onboarding UI). */
@Composable
fun DitherWorker() {
    val want by gradientSize
    if (DitheredGradient.syncForTests && want.width > 0 && DitheredGradient.cachedFor(want) == null) gradientReady.value = DitheredGradient.build(want)
    produceState<Unit?>(null, want) {
        if (want.width > 0 && want.height > 0 && DitheredGradient.cachedFor(want) == null) {
            val b = withContext(Dispatchers.Default) { DitheredGradient.build(want) }
            gradientReady.value = b
        }
        value = Unit
    }
}

/**
 * Placement of the baked duotone photo (res/drawable-nodpi/onboard_hero.webp, made by work/onboard-v2/gen/hero.py
 * from Deb's cut-out, cropped to src x 75.., y 902..2205 of 1536 × 2752). Matched to s1-1.png: the full cut-out spans
 * 1.416 × screen width, so the crop is 1.347 W wide, left −0.019 W, top −0.075 H + 0.832 W.
 */
object HeroPlacement {
    const val WIDTH_W = 1.347f
    const val LEFT_W = -0.0189f
    const val TOP_H = -0.075f
    const val TOP_W = 0.8316f
}

/** The PULSE wordmark as one parsed path per letter (P, U, L, S, E) in the 1498 × 326 viewport. */
class LogoShapes {
    val letters: List<Path> = listOf(LogoPaths.P, LogoPaths.U, LogoPaths.L, LogoPaths.S, LogoPaths.E).mapIndexed { i, d ->
        PathParser().parsePathString(d).toPath().also { if (i == 0) it.fillType = PathFillType.EvenOdd }
    }
    /** Horizontal centre of each letter (viewport units). */
    val centres = floatArrayOf(
        (LogoPaths.P_X0 + LogoPaths.P_X1) / 2, (LogoPaths.U_X0 + LogoPaths.U_X1) / 2, (LogoPaths.L_X0 + LogoPaths.L_X1) / 2,
        (LogoPaths.S_X0 + LogoPaths.S_X1) / 2, (LogoPaths.E_X0 + LogoPaths.E_X1) / 2,
    )
    val pWidth = LogoPaths.P_X1 - LogoPaths.P_X0
}

@Composable
fun rememberLogoShapes(): LogoShapes = remember { LogoShapes() }

/**
 * Draws letter [i] of the wordmark with its own centre at [centre] (px), scaled so the whole wordmark is [wordW] px
 * wide (the letter keeps its place relative to the others unless [dx] moves it), at [alpha].
 */
fun DrawScope.drawLetter(shapes: LogoShapes, i: Int, wordCentre: Offset, wordW: Float, dx: Float = 0f, alpha: Float = 1f, color: Color = Color.White) {
    if (alpha <= 0.002f) return
    val s = wordW / LogoPaths.VIEW_W
    withTransform({
        translate(wordCentre.x - wordW / 2 + dx, wordCentre.y - LogoPaths.VIEW_H * s / 2)
        scale(s, s, Offset.Zero)
    }) {
        drawPath(shapes.letters[i], color.copy(alpha = color.alpha * alpha.coerceIn(0f, 1f)))
    }
}

/** Draws the P alone, [pW] px wide, centred at [centre]. */
fun DrawScope.drawP(shapes: LogoShapes, centre: Offset, pW: Float, alpha: Float = 1f, color: Color = Color.White) {
    if (alpha <= 0.002f) return
    val s = pW / shapes.pWidth
    withTransform({
        translate(centre.x - pW / 2, centre.y - LogoPaths.VIEW_H * s / 2)
        scale(s, s, Offset.Zero)
    }) {
        drawPath(shapes.letters[0], color.copy(alpha = color.alpha * alpha.coerceIn(0f, 1f)))
    }
}

