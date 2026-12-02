package com.deb.pulse.ui.shell

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.ForceMotion
import com.deb.pulse.ui.theme.PulseTokens
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Ask Pulse mascot mark: luminous theme-tinted orb with the cute fruit/sprout character from
 * `ic_ask_pulse_mascot` and `Minimalist_2d_Flat.mp4`.
 *
 * Pure pose & palette helpers live here so unit tests can verify theme contrast, idle blink/squint
 * cadence, and tap burst behavior deterministically.
 */
object AskMascot {

    data class Palette(
        val hi: Color,
        val mid: Color,
        val deep: Color,
        val glow: Color,
        val ink: Color,
    )

    enum class EyeStyle { OPEN, BLINK, HAPPY_SQUINT }

    data class Pose(
        val eyeOpen: Float,
        val squint: Float,
        val tiltDeg: Float,
        val breathScale: Float,
        val stemBobDeg: Float,
    )

    /**
     * Derives a luminous sunlit radial orb gradient from the active theme's [PulseTokens.brand]
     * and computes a WCAG-AA [Palette.ink] against [Palette.mid].
     */
    fun palette(tk: PulseTokens): Palette {
        val b = tk.brand
        val hi = lerp(b.hi, Color.White, if (tk.dark) 0.42f else 0.50f)
        val mid = lerp(b.hi, b.mid, 0.45f)
        val deep = lerp(b.mid, b.deep, 0.55f)
        val ink = tk.inkOn(mid)
        return Palette(hi = hi, mid = mid, deep = deep, glow = b.glow, ink = ink)
    }

    /** Neutral resting pose used when reduced motion is enabled or [com.deb.pulse.ui.fx.FxClock.enabled] is false. */
    val REST_POSE = Pose(
        eyeOpen = 1f,
        squint = 0f,
        tiltDeg = 0f,
        breathScale = 1f,
        stemBobDeg = 0f,
    )

    /**
     * Idle animation matching `Minimalist_2d_Flat.mp4`:
     * - Gentle breathing (~3.6s cycle, livelier when [thinking] is true).
     * - Periodic blink every ~4.2s (140ms smooth close/open).
     * - Playful happy-squint + gentle head tilt (~8.8s cycle, or livelier when [thinking] is true).
     * - Secondary stem/leaf bobbing lagging slightly behind head tilt.
     */
    fun idlePose(tMs: Long, thinking: Boolean): Pose {
        val t = tMs.coerceAtLeast(0L)
        val breathPeriodMs = if (thinking) 1800.0 else 3600.0
        val breathAmp = if (thinking) 0.036f else 0.022f
        val breathPhase = 2.0 * PI * (t % breathPeriodMs.toLong()) / breathPeriodMs
        val breathScale = 1f + breathAmp * sin(breathPhase).toFloat()

        // Blink every 4200 ms (140 ms smooth close/open)
        val blinkCycle = t % 4200L
        val blinkWeight = if (blinkCycle < 140L) {
            // 0 -> 1 -> 0 sine bell
            sin(PI * blinkCycle / 140.0).toFloat()
        } else {
            0f
        }
        val eyeOpen = (1f - 0.88f * blinkWeight).coerceIn(0.12f, 1f)

        // Playful happy squint + head tilt every 8800 ms (window of 1100 ms)
        val playCycle = t % 8800L
        val squint: Float
        val playTilt: Float
        if (playCycle in 1600L..2700L) {
            val u = (playCycle - 1600L) / 1100f
            val env = sin(PI * u).toFloat().coerceIn(0f, 1f)
            squint = env
            playTilt = sin(2.0 * PI * u).toFloat() * 9f
        } else {
            squint = 0f
            playTilt = 0f
        }

        val thinkTilt = if (thinking) {
            sin(2.0 * PI * (t % 1200L) / 1200.0).toFloat() * 7.5f
        } else {
            0f
        }
        val tiltDeg = playTilt + thinkTilt

        val lagPhase = 2.0 * PI * ((t + 220L) % 3600L) / 3600.0
        val stemBobDeg = tiltDeg * 0.45f + sin(lagPhase).toFloat() * (if (thinking) 6f else 2.5f)

        return Pose(
            eyeOpen = eyeOpen,
            squint = squint.coerceIn(0f, 1f),
            tiltDeg = tiltDeg,
            breathScale = breathScale,
            stemBobDeg = stemBobDeg,
        )
    }

    /**
     * Combines [base] idle pose with interactive [tapBurst] (0..1)
     * for tap bounce and happy-squint.
     */
    fun interactivePose(base: Pose, tapBurst: Float): Pose {
        val tap = tapBurst.coerceIn(0f, 1f)

        val squint = max(base.squint, tap)
        val tapTilt = if (tap > 0f) sin(tap * PI).toFloat() * -8f else 0f
        val tiltDeg = base.tiltDeg + tapTilt

        val tapSwell = 0.06f * sin(tap * PI).toFloat()
        val breathScale = base.breathScale + tapSwell

        val stemBobDeg = base.stemBobDeg + tapTilt * 0.5f

        return Pose(
            eyeOpen = base.eyeOpen,
            squint = squint.coerceIn(0f, 1f),
            tiltDeg = tiltDeg,
            breathScale = breathScale,
            stemBobDeg = stemBobDeg,
        )
    }
}

/**
 * Animated Ask Pulse mascot mark.
 * - [thinking]: livelier breathing & tilt while the coach is streaming/generating.
 * - [live]: false draws a still neutral frame.
 * - [tapBurst]: 0..1 transient pop & happy squint on tap.
 */
@Composable
fun AskMascotMark(
    modifier: Modifier,
    thinking: Boolean = false,
    live: Boolean = true,
    tapBurst: Float = 0f,
) {
    val tk = PulseTheme.tokens
    val reduce = LocalReduceMotion.current
    val pal = remember(tk) { AskMascot.palette(tk) }
    val timeMs = remember { mutableLongStateOf(0L) }

    val animateLoop = live && !reduce && com.deb.pulse.ui.fx.FxClock.enabled
    LaunchedEffect(animateLoop) {
        if (!animateLoop) return@LaunchedEffect
        withContext(ForceMotion) {
            var startNs = -1L
            while (isActive) {
                androidx.compose.runtime.withFrameNanos { now ->
                    if (startNs < 0L) startNs = now
                    timeMs.longValue = (now - startNs) / 1_000_000L
                }
            }
        }
    }

    val t = timeMs.longValue
    val basePose = if (animateLoop) AskMascot.idlePose(t, thinking) else AskMascot.REST_POSE
    val pose = if (reduce) {
        AskMascot.REST_POSE
    } else {
        AskMascot.interactivePose(basePose, tapBurst)
    }

    Canvas(modifier) {
        drawAskMascot(tk = tk, pal = pal, pose = pose)
    }
}

/** Draws the theme-tinted mascot orb and animated face/crown. */
fun DrawScope.drawAskMascot(
    tk: PulseTokens,
    pal: AskMascot.Palette,
    pose: AskMascot.Pose,
) {
    val c = center
    val r = size.minDimension / 2f * 0.92f

    // 1. Soft contact shadow under the orb (matches Bloom's light/dark separation)
    val shadow = if (tk.dark) Color.Black.copy(alpha = 0.42f) else tk.text.primary.copy(alpha = 0.14f)
    drawCircle(
        brush = Brush.radialGradient(
            0f to shadow,
            0.62f to shadow.copy(alpha = shadow.alpha * 0.45f),
            1f to Color.Transparent,
            center = c + Offset(0f, r * 0.06f),
            radius = r * 1.08f,
        ),
        radius = r * 1.08f,
        center = c + Offset(0f, r * 0.06f),
    )

    // 2. Theme-tinted luminous orb + 3. Animated mascot line-art
    scale(pose.breathScale, pose.breathScale, pivot = c) {
        drawCircle(
            brush = Brush.radialGradient(
                0f to pal.hi,
                0.48f to pal.mid,
                1f to pal.deep,
                center = Offset(c.x, c.y - r * 0.36f),
                radius = r * 1.48f,
            ),
            radius = r,
            center = c,
        )
        // Subtle inner rim highlight
        drawCircle(
            brush = Brush.verticalGradient(
                listOf(Color.White.copy(alpha = 0.34f), Color.Transparent),
                startY = c.y - r,
                endY = c.y + r * 0.2f,
            ),
            radius = r - 0.8.dp.toPx(),
            center = c,
            style = Stroke(width = 1.dp.toPx()),
        )

        rotate(pose.tiltDeg, pivot = c) {
            drawMascotCharacter(c = c, r = r, ink = pal.ink, pose = pose)
        }
    }
}

private fun DrawScope.drawMascotCharacter(
    c: Offset,
    r: Float,
    ink: Color,
    pose: AskMascot.Pose,
) {
    // Map 108x108 normalized coordinates (orb radius 49 around center 54,54) into canvas radius `r`
    val unit = r / 49f
    fun pt(vx: Float, vy: Float): Offset = Offset(c.x + (vx - 54f) * unit, c.y + (vy - 54f) * unit)

    val stroke = Stroke(
        width = 4.6f * unit,
        cap = StrokeCap.Round,
        join = StrokeJoin.Round,
    )

    // Left cheek contour
    val leftCheek = Path().apply {
        val p0 = pt(34.0f, 35.5f)
        moveTo(p0.x, p0.y)
        val c1 = pt(23.5f, 42.5f); val c2 = pt(21.0f, 58.5f); val p1 = pt(27.5f, 69.5f)
        cubicTo(c1.x, c1.y, c2.x, c2.y, p1.x, p1.y)
        val c3 = pt(30.5f, 74.5f); val c4 = pt(34.5f, 76.5f); val p2 = pt(39.0f, 76.0f)
        cubicTo(c3.x, c3.y, c4.x, c4.y, p2.x, p2.y)
    }
    drawPath(leftCheek, ink, style = stroke)

    // Right cheek sweeping into bottom-right curly swirl loop and downward tail
    val rightSwirl = Path().apply {
        val p0 = pt(71.5f, 34.8f)
        moveTo(p0.x, p0.y)
        val c1 = pt(83.5f, 41.5f); val c2 = pt(86.0f, 59.5f); val p1 = pt(78.5f, 70.5f)
        cubicTo(c1.x, c1.y, c2.x, c2.y, p1.x, p1.y)
        val c3 = pt(71.5f, 79.5f); val c4 = pt(53.5f, 79.5f); val p2 = pt(51.5f, 68.5f)
        cubicTo(c3.x, c3.y, c4.x, c4.y, p2.x, p2.y)
        val c5 = pt(50.0f, 60.5f); val c6 = pt(60.5f, 58.0f); val p3 = pt(64.5f, 65.0f)
        cubicTo(c5.x, c5.y, c6.x, c6.y, p3.x, p3.y)
        val c7 = pt(68.0f, 71.5f); val c8 = pt(62.5f, 80.0f); val p4 = pt(55.5f, 83.5f)
        cubicTo(c7.x, c7.y, c8.x, c8.y, p4.x, p4.y)
    }
    drawPath(rightSwirl, ink, style = stroke)

    // 3-lobe leaf / calyx crown + curved top stem (with secondary bobbing)
    val crownPivot = pt(53.5f, 27.5f)
    withTransform({ rotate(pose.stemBobDeg, pivot = crownPivot) }) {
        val stem = Path().apply {
            val s0 = pt(53.5f, 27.5f)
            moveTo(s0.x, s0.y)
            val sc1 = pt(53.5f, 24.0f); val sc2 = pt(54.8f, 21.5f); val s1 = pt(57.5f, 19.5f)
            cubicTo(sc1.x, sc1.y, sc2.x, sc2.y, s1.x, s1.y)
        }
        drawPath(stem, ink, style = stroke)

        val crown = Path().apply {
            val k0 = pt(53.5f, 27.5f)
            moveTo(k0.x, k0.y)
            val kc1 = pt(46.0f, 25.5f); val kc2 = pt(34.5f, 26.5f); val k1 = pt(30.5f, 32.5f)
            cubicTo(kc1.x, kc1.y, kc2.x, kc2.y, k1.x, k1.y)
            val kc3 = pt(29.0f, 34.8f); val kc4 = pt(33.5f, 36.8f); val k2 = pt(39.5f, 35.2f)
            cubicTo(kc3.x, kc3.y, kc4.x, kc4.y, k2.x, k2.y)
            val kc5 = pt(43.0f, 34.2f); val kc6 = pt(44.5f, 38.8f); val k3 = pt(49.5f, 40.5f)
            cubicTo(kc5.x, kc5.y, kc6.x, kc6.y, k3.x, k3.y)
            val kc7 = pt(54.5f, 41.8f); val kc8 = pt(59.5f, 37.0f); val k4 = pt(62.5f, 34.5f)
            cubicTo(kc7.x, kc7.y, kc8.x, kc8.y, k4.x, k4.y)
            val kc9 = pt(67.0f, 35.8f); val kc10 = pt(74.5f, 35.5f); val k5 = pt(75.5f, 32.0f)
            cubicTo(kc9.x, kc9.y, kc10.x, kc10.y, k5.x, k5.y)
            val kc11 = pt(76.5f, 27.5f); val kc12 = pt(63.0f, 25.5f)
            cubicTo(kc11.x, kc11.y, kc12.x, kc12.y, k0.x, k0.y)
            close()
        }
        drawPath(crown, ink, style = stroke)
    }

    // Eyes: happy-squint arcs (`⌒ ⌒`) when squint > 0.5, otherwise vertical pills squashed by eyeOpen
    val eyeCenters = listOf(pt(41.5f, 48.9f), pt(56.5f, 48.9f))
    if (pose.squint > 0.5f) {
        val archLift = (4.2f + 1.4f * (pose.squint - 0.5f) * 2f) * unit
        val halfW = 4.6f * unit
        val squintStroke = Stroke(width = 3.8f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        eyeCenters.forEach { ec ->
            val arc = Path().apply {
                moveTo(ec.x - halfW, ec.y + 1.4f * unit)
                quadraticTo(ec.x, ec.y - archLift, ec.x + halfW, ec.y + 1.4f * unit)
            }
            drawPath(arc, ink, style = squintStroke)
        }
    } else {
        val ew = 6.6f * unit
        val eh = (9.8f * unit * pose.eyeOpen).coerceAtLeast(2.2f * unit)
        val radius = CornerRadius(ew / 2f, ew / 2f)
        eyeCenters.forEach { ec ->
            drawRoundRect(
                color = ink,
                topLeft = Offset(ec.x - ew / 2f, ec.y - eh / 2f),
                size = Size(ew, eh),
                cornerRadius = radius,
            )
        }
    }
}
