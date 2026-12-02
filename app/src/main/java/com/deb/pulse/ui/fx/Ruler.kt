package com.deb.pulse.ui.fx

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.components.ForceMotion
import com.deb.pulse.ui.components.rememberHaptics
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/** Pure ruler maths (unit-tested): snapping and value ↔ offset. */
object RulerMath {
    fun snap(v: Double, step: Double, min: Double, max: Double): Double {
        val s = (Math.round((v - min) / step) * step + min).coerceIn(min, max)
        return Math.round(s * 1000.0) / 1000.0
    }
    /** Where a fling lands: current value moved by velocity (steps/s) × a short glide, then snapped. */
    fun flingTarget(v: Double, stepsPerSec: Double, step: Double, min: Double, max: Double): Double =
        snap(v + stepsPerSec * 0.22 * step, step, min, max)
}

/**
 * Ref 1 liquid neon ruler (vertical). The scale scrolls under a fixed knob; the neon line bends around the knob in a
 * gaussian bulge that swells while you drag, bleeds a soft glow, and is lit below the value (0 → value) and grey
 * above. Drag or fling to change; it springs onto the nearest [step] with a haptic tick per step crossed.
 */
@Composable
fun LiquidRuler(
    value: Double, onValue: (Double) -> Unit, step: Double, min: Double, max: Double, majorEvery: Int,
    a: Atmos, modifier: Modifier = Modifier, unit: String = "", stepGap: Dp = 13.dp, labelFmt: (Double) -> String = { com.deb.pulse.train.TrainMath.kg(it) },
) {
    val reduce = LocalReduceMotion.current
    val h = rememberHaptics()
    val pos = remember { Animatable(value.toFloat()) }
    val swell = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val lastTick = remember { mutableFloatStateOf(value.toFloat()) }
    val dragging = remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(value) {
        if (!dragging.value && kotlin.math.abs(pos.value - value.toFloat()) > 1e-4f && !pos.isRunning) {
            if (reduce) pos.snapTo(value.toFloat()) else withContext(ForceMotion) { pos.animateTo(value.toFloat(), spring(dampingRatio = 0.75f, stiffness = 260f)) }
        }
    }
    val t = fxTime()
    val ctx = LocalContext.current
    val tf = remember { androidx.core.content.res.ResourcesCompat.getFont(ctx, com.deb.pulse.R.font.inter_light) }
    Canvas(
        modifier.fillMaxHeight().graphicsLayer().pointerInput(step, min, max) {
            val gap = stepGap.toPx()
            val vt = VelocityTracker()
            detectVerticalDragGestures(
                onDragStart = { dragging.value = true; vt.resetTracking(); scope.launch { if (!reduce) withContext(ForceMotion) { swell.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 300f)) } } },
                onDragEnd = {
                    val vy = vt.calculateVelocity().y
                    val target = RulerMath.flingTarget(pos.value.toDouble(), (-vy / gap).toDouble(), step, min, max)
                    scope.launch {
                        launch { withContext(ForceMotion) { swell.animateTo(0f, spring(dampingRatio = 0.45f, stiffness = 140f)) } }
                        if (reduce) pos.snapTo(target.toFloat()) else withContext(ForceMotion) {
                            pos.animateTo(target.toFloat(), spring(dampingRatio = 0.8f, stiffness = 220f)) {
                                val cur = floor(this.value / step.toFloat())
                                if (cur != floor(lastTick.floatValue / step.toFloat())) { lastTick.floatValue = this.value; h.tick() }
                            }
                        }
                        onValue(target)
                        dragging.value = false
                    }
                },
                onDragCancel = { dragging.value = false; scope.launch { swell.snapTo(0f) } },
            ) { change, dy ->
                vt.addPosition(change.uptimeMillis, change.position)
                val nv = (pos.value - dy / gap * step.toFloat()).coerceIn(min.toFloat(), max.toFloat())
                scope.launch { pos.snapTo(nv) }
                onValue(RulerMath.snap(nv.toDouble(), step, min, max))
                if (floor(nv / step.toFloat()) != floor(lastTick.floatValue / step.toFloat())) { lastTick.floatValue = nv; h.tick() }
                change.consume()
            }
        },
    ) {
        val gap = stepGap.toPx()
        val W = size.width; val H = size.height; val cy = H / 2
        val lineX = W * 0.56f
        val knobR = 21.dp.toPx()
        val v = pos.value
        val tt = t.value
        val breathe = 0.5f + 0.5f * sin(tt * 1.4f)
        val depth = 21.dp.toPx() * (1f + 0.35f * swell.value + 0.05f * breathe)
        val sigma = 32.dp.toPx() * (1f + 0.25f * swell.value)
        fun bump(y: Float) = depth * exp(-((y - cy) / sigma) * ((y - cy) / sigma))

        // ticks + labels
        val first = floor((v - (cy / gap) * step.toFloat()) / step.toFloat()).toInt() - 1
        val last = first + (H / gap).toInt() + 3
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 15.sp.toPx(); textAlign = android.graphics.Paint.Align.RIGHT; typeface = tf
        }
        for (i in first..last) {
            val tv = i * step
            if (tv < min - 1e-6 || tv > max + 1e-6) continue
            val y = cy - ((tv.toFloat() - v) / step.toFloat()) * gap
            if (y < -gap || y > H + gap) continue
            val edge = (1f - kotlin.math.abs(y - cy) / (H / 2)).coerceIn(0f, 1f)
            val major = (Math.round(tv / step) % majorEvery).toInt() == 0
            val x0 = lineX - bump(y) - 10.dp.toPx()
            val len = if (major) 14.dp.toPx() else 8.dp.toPx()
            drawLine(Color.White.copy(alpha = (if (major) 0.55f else 0.28f) * edge), Offset(x0 - len, y), Offset(x0, y), 1.4.dp.toPx(), StrokeCap.Round)
            if (major) {
                val near = (1f - kotlin.math.abs(y - cy) / (gap * majorEvery)).coerceIn(0f, 1f)
                paint.color = androidx.compose.ui.graphics.lerp(Color.White.copy(alpha = 0.32f * edge), Color.White.copy(alpha = 0.95f), near).toArgb()
                drawIntoCanvas { it.nativeCanvas.drawText(labelFmt(tv), x0 - len - 8.dp.toPx(), y + 5.dp.toPx(), paint) }
            }
        }
        // neon line: grey above the knob, lit below
        val above = Path(); val below = Path()
        var y = 0f
        above.moveTo(lineX - bump(0f), 0f)
        while (y <= cy) { above.lineTo(lineX - bump(y), y); y += 2f }
        below.moveTo(lineX - bump(cy), cy)
        y = cy
        while (y <= H) { below.lineTo(lineX - bump(y), y); y += 2f }
        drawPath(above, Brush.verticalGradient(0f to Color.White.copy(alpha = 0f), 0.5f to Color.White.copy(alpha = 0.35f)), style = Stroke(2.dp.toPx()))
        // radial glow bleeding off the bulge
        glowDot(Offset(lineX - depth * 1.1f, cy), sigma * 0.95f, a.glow.copy(alpha = 0.38f + 0.18f * swell.value + 0.06f * breathe), sigma * 0.9f)
        glowPath(below, a.glow, 6.dp.toPx(), 7.dp.toPx(), alpha = 0.7f)
        drawPath(below, Brush.verticalGradient(0f to a.hi, 1f to a.hi.copy(alpha = 0.35f), startY = cy, endY = H), style = Stroke(2.4.dp.toPx(), cap = StrokeCap.Round))
        // knob
        val kc = Offset(lineX + knobR * 0.15f, cy)
        glowDot(kc + Offset(0f, 3.dp.toPx()), knobR, Color.Black.copy(alpha = 0.8f), 6.dp.toPx())
        drawCircle(Brush.radialGradient(listOf(Color(0xFF3A3A3F), Color(0xFF1C1C20)), center = kc - Offset(knobR * 0.3f, knobR * 0.4f), radius = knobR * 1.4f), knobR, kc)
        drawCircle(Color.White.copy(alpha = 0.10f), knobR, kc, style = Stroke(1.dp.toPx()))
        drawCircle(Color(0xFF26262B), knobR * 0.62f, kc)
        val tri = 5.dp.toPx()
        drawPath(Path().apply { moveTo(kc.x, kc.y - tri * 2.0f); lineTo(kc.x - tri, kc.y - tri * 0.6f); lineTo(kc.x + tri, kc.y - tri * 0.6f); close() }, Color.White.copy(alpha = 0.7f))
        drawPath(Path().apply { moveTo(kc.x, kc.y + tri * 2.0f); lineTo(kc.x - tri, kc.y + tri * 0.6f); lineTo(kc.x + tri, kc.y + tri * 0.6f); close() }, Color.White.copy(alpha = 0.7f))
    }
}

@Suppress("unused") private fun unusedRound(x: Float) = x.roundToInt()
@Suppress("unused") @Composable private fun RulerSpacer() = Box(Modifier.width(1.dp).fillMaxSize())
