package com.deb.pulse.ui.screens

import com.deb.pulse.ui.fx.glass
import com.deb.pulse.ui.body.topRegions
import com.deb.pulse.ui.body.heatOf
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.train.BodyLoad
import com.deb.pulse.train.BodyScan
import com.deb.pulse.train.LoadStatus
import com.deb.pulse.train.Region
import com.deb.pulse.train.RegionLoad
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.ForceMotion
import com.deb.pulse.ui.components.TileTitle
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassChip
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.fxTime
import com.deb.pulse.ui.fx.glowPath
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// =============================================================================================== geometry

/**
 * v0.7 Body scan figure: about 16 vector regions (plus flesh and bones) in a 200 × 420 design box, front and back.
 * Pure geometry; [BodyFigure] scales it to its canvas.
 */
object BodyGeometry {
    const val W = 200f
    const val H = 420f

    private fun oval(cx: Float, cy: Float, rx: Float, ry: Float, rot: Float = 0f): Path {
        val p = Path().apply { addOval(Rect(cx - rx, cy - ry, cx + rx, cy + ry)) }
        if (rot != 0f) p.transform(Matrix().apply { translate(cx, cy); rotateZ(rot); translate(-cx, -cy) })
        return p
    }

    private fun poly(vararg pts: Float): Path = Path().apply {
        moveTo(pts[0], pts[1])
        var i = 2
        while (i + 3 < pts.size) { quadraticTo(pts[i], pts[i + 1], pts[i + 2], pts[i + 3]); i += 4 }
        close()
    }

    /** Mirror around the vertical centre line. */
    private fun mirror(p: Path): Path = Path().apply { addPath(p); transform(Matrix().apply { translate(W, 0f); scale(-1f, 1f) }) }
    private fun both(p: Path): Path = Path().apply { addPath(p); addPath(mirror(p)) }

    // ---- shared limbs
    private val shoulderL = oval(63f, 97f, 17f, 15f)
    private val upperArmL = oval(55f, 137f, 10.5f, 31f, 8f)
    private val forearmL = oval(47f, 200f, 8.8f, 31f, 6f)
    private val handL = oval(42f, 243f, 7f, 11f, 4f)
    private val thighL = oval(84f, 258f, 15.5f, 45f, 2f)
    private val calfL = oval(82f, 346f, 10.5f, 37f, 1f)
    private val footL = oval(80f, 395f, 9f, 6f)

    private val head = oval(100f, 38f, 22f, 28f)
    private val neck = poly(90f, 60f, 100f, 58f, 110f, 60f, 112f, 72f, 116f, 84f, 100f, 86f, 84f, 84f, 88f, 72f, 90f, 60f)
    private val torso = poly(70f, 86f, 100f, 80f, 130f, 86f, 136f, 140f, 126f, 198f, 100f, 206f, 74f, 198f, 64f, 140f, 70f, 86f)
    private val hips = poly(74f, 194f, 100f, 192f, 126f, 194f, 134f, 214f, 120f, 226f, 100f, 230f, 80f, 226f, 66f, 214f, 74f, 194f)

    /** Whole silhouette (flesh). */
    val silhouette: Path by lazy {
        val parts = listOf(head, neck, torso, hips, both(shoulderL), both(upperArmL), both(forearmL), both(handL), both(thighL), both(calfL), both(footL))
        parts.drop(1).fold(Path().apply { addPath(parts.first()) }) { acc, p -> Path().apply { op(acc, p, PathOperation.Union) } }
    }

    private val chestL = poly(100f, 90f, 86f, 86f, 72f, 92f, 66f, 108f, 74f, 122f, 88f, 128f, 100f, 124f, 100f, 107f, 100f, 90f)
    private val core = poly(78f, 128f, 100f, 124f, 122f, 128f, 126f, 160f, 122f, 196f, 100f, 202f, 78f, 196f, 74f, 160f, 78f, 128f)
    private val upperBack = poly(70f, 88f, 100f, 82f, 130f, 88f, 136f, 118f, 124f, 150f, 100f, 166f, 76f, 150f, 64f, 118f, 70f, 88f)
    private val lowerBack = poly(80f, 160f, 100f, 168f, 120f, 160f, 124f, 182f, 120f, 202f, 100f, 206f, 80f, 202f, 76f, 182f, 80f, 160f)
    private val gluteL = oval(88f, 216f, 15f, 15f)
    private val hamL = oval(84f, 264f, 14f, 38f, 2f)

    fun region(r: Region, front: Boolean): Path? = when (r) {
        Region.HEAD -> oval(100f, 33f, 16f, 17f)
        Region.NECK -> neck
        Region.SHOULDERS -> both(shoulderL)
        Region.CHEST -> if (front) both(chestL) else null
        Region.UPPER_BACK -> if (!front) upperBack else null
        Region.BICEPS -> if (front) both(upperArmL) else null
        Region.TRICEPS -> if (!front) both(upperArmL) else null
        Region.FOREARMS -> both(forearmL)
        Region.CORE -> if (front) core else null
        Region.LOWER_BACK -> if (!front) lowerBack else null
        Region.GLUTES -> if (!front) both(gluteL) else null
        Region.QUADS -> if (front) both(thighL) else null
        Region.HAMSTRINGS -> if (!front) both(hamL) else null
        Region.CALVES -> both(calfL)
        Region.HEART -> if (front) oval(109f, 112f, 8.5f, 10f, -20f) else null
        Region.LUNGS -> if (front) Path().apply { addPath(oval(85f, 113f, 12f, 22f, 6f)); addPath(oval(116f, 111f, 11f, 20f, -6f)) } else null
    }

    /** Where a region's callout line starts (design box), per side of the body. */
    fun anchor(r: Region, front: Boolean): Offset = when (r) {
        Region.HEAD -> Offset(100f, 33f); Region.NECK -> Offset(100f, 72f); Region.SHOULDERS -> Offset(138f, 97f)
        Region.CHEST -> Offset(86f, 108f); Region.UPPER_BACK -> Offset(100f, 116f); Region.BICEPS -> Offset(145f, 137f)
        Region.TRICEPS -> Offset(55f, 137f); Region.FOREARMS -> Offset(153f, 200f); Region.CORE -> Offset(100f, 165f)
        Region.LOWER_BACK -> Offset(100f, 185f); Region.GLUTES -> Offset(112f, 216f); Region.QUADS -> Offset(84f, 258f)
        Region.HAMSTRINGS -> Offset(116f, 264f); Region.CALVES -> Offset(if (front) 118f else 82f, 346f)
        Region.HEART -> Offset(109f, 112f); Region.LUNGS -> Offset(85f, 113f)
    }

    /** Bone-like inner structure (ref: cyan-white skeleton inside the flesh). */
    fun bones(front: Boolean): List<Path> = buildList {
        add(oval(100f, 36f, 16.5f, 21f))                              // skull
        if (front) { add(oval(93f, 36f, 4f, 3.4f)); add(oval(107f, 36f, 4f, 3.4f)); add(poly(92f, 50f, 100f, 58f, 108f, 50f, 100f, 54f, 92f, 50f)) }
        // spine
        add(Path().apply { var y = 62f; while (y < 204f) { addRoundRect(androidx.compose.ui.geometry.RoundRect(Rect(97f, y, 103f, y + 5f), androidx.compose.ui.geometry.CornerRadius(2f))); y += 7f } })
        // clavicles / scapulae
        if (front) add(Path().apply { moveTo(100f, 86f); quadraticTo(84f, 82f, 66f, 89f); moveTo(100f, 86f); quadraticTo(116f, 82f, 134f, 89f) })
        else { add(poly(76f, 96f, 88f, 92f, 92f, 104f, 86f, 124f, 78f, 116f, 74f, 106f, 76f, 96f)); add(mirror(poly(76f, 96f, 88f, 92f, 92f, 104f, 86f, 124f, 78f, 116f, 74f, 106f, 76f, 96f))) }
        // ribs
        add(Path().apply {
            for (k in 0 until 7) {
                val y = 94f + k * 7.5f; val w = 26f + 4f * sin(k / 6f * PI.toFloat()) * 2f
                moveTo(100f, y); quadraticTo(100f - w, y + 2f, 100f - w + 4f, y + 12f)
                moveTo(100f, y); quadraticTo(100f + w, y + 2f, 100f + w - 4f, y + 12f)
            }
        })
        add(poly(76f, 200f, 90f, 192f, 100f, 206f, 110f, 192f, 124f, 200f, 128f, 214f, 112f, 220f, 100f, 226f, 88f, 220f, 72f, 214f, 76f, 200f)) // pelvis
        fun limb(x1: Float, y1: Float, x2: Float, y2: Float) = Path().apply { moveTo(x1, y1); lineTo(x2, y2); moveTo(W - x1, y1); lineTo(W - x2, y2) }
        add(limb(59f, 104f, 51f, 166f)); add(limb(50f, 172f, 44f, 228f)); add(limb(46f, 172f, 41f, 226f))
        add(limb(88f, 220f, 83f, 298f)); add(limb(83f, 308f, 82f, 384f)); add(limb(79f, 310f, 78f, 380f))
        add(Path().apply { addOval(Rect(78f, 297f, 88f, 307f)); addOval(Rect(112f, 297f, 122f, 307f)) })
    }
}

// =============================================================================================== colours

/** Heat ramp: cool blue → cyan → amber → red. */
fun heatColor(h: Float): Color {
    val stops = listOf(0f to Color(0xFF3B4BFF), 0.35f to Color(0xFF3AD6F0), 0.7f to Color(0xFFFFB347), 1f to Color(0xFFFF3B4E))
    val x = h.coerceIn(0f, 1f)
    for (i in 1 until stops.size) {
        val (a, ca) = stops[i - 1]; val (b, cb) = stops[i]
        if (x <= b) { val t = (x - a) / (b - a); return androidx.compose.ui.graphics.lerp(ca, cb, t) }
    }
    return stops.last().second
}

private val Flesh = Color(0xFF3438C8)
private val Rim = Color(0xFF8EA6FF)
private val Bone = Color(0xFFCFF6FF)

// =============================================================================================== AGSL post

private const val XRAY_SKSL = """
uniform shader content;
uniform float2 res;
uniform float t;
uniform float energy;
float hash(float2 p) { return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453); }
float noise(float2 p) { float2 i = floor(p); float2 f = fract(p); f = f * f * (3.0 - 2.0 * f);
  return mix(mix(hash(i), hash(i + float2(1, 0)), f.x), mix(hash(i + float2(0, 1)), hash(i + float2(1, 1)), f.x), f.y); }
half4 main(float2 p) {
  half4 c = content.eval(p);
  // chromatic offset: red pulled left, blue right
  half r = content.eval(p + float2(-1.6, 0)).r;
  half b = content.eval(p + float2(1.6, 0)).b;
  c = half4(r, c.g, b, c.a);
  // fresnel-like rim from the alpha gradient
  float ax = content.eval(p + float2(2.5, 0)).a - content.eval(p - float2(2.5, 0)).a;
  float ay = content.eval(p + float2(0, 2.5)).a - content.eval(p - float2(0, 2.5)).a;
  float rim = clamp(length(float2(ax, ay)) * 1.6, 0.0, 1.0);
  c.rgb += half3(0.45, 0.55, 1.0) * half(rim * 0.55) * c.a;
  // inner density noise
  float n = noise(p / 9.0 + float2(0.0, t * 0.15));
  c.rgb *= half(0.86 + 0.28 * n);
  // slow scan line sweeping down
  float sy = fract(t * 0.09) * res.y;
  float band = exp(-pow((p.y - sy) / 10.0, 2.0));
  c.rgb += half3(0.35, 0.85, 1.0) * half(band * 0.55 * energy) * c.a;
  // grain
  c.rgb += half3((hash(p + fract(t) * 37.0) - 0.5) * 0.06) * c.a;
  return c;
}
"""

private object XrayFx { @Volatile var broken = false }

private fun xrayOn() = Build.VERSION.SDK_INT >= 33 && com.deb.pulse.ui.fx.FxClock.shadersAllowed && !XrayFx.broken

/** API 33+ only: the AGSL post pass (kept in its own class so older devices never resolve RuntimeShader). */
private class XrayPost {
    private val shader = RuntimeShader(XRAY_SKSL)
    fun effect(w: Float, h: Float, t: Float, energy: Float): androidx.compose.ui.graphics.RenderEffect {
        shader.setFloatUniform("res", w, h)
        shader.setFloatUniform("t", t)
        shader.setFloatUniform("energy", energy)
        return RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }
}

// =============================================================================================== figure

/**
 * The X-ray body. Static layer (flesh, heat, organs, bones) redraws only when the data changes; the live layer
 * (scan sweep, scanlines, pulse, ring) reads the shared clock in the draw phase only. API 33+ adds an AGSL post
 * pass (chromatic offset, fresnel rim, density noise, scan band, grain) through a RenderEffect on the static layer.
 */
@Composable
fun BodyFigure(scan: BodyScan?, front: Boolean, modifier: Modifier = Modifier, dim: Boolean = false, selected: Region? = null, onRegion: ((Region) -> Unit)? = null) {
    val t = fxTime()
    val reduce = LocalReduceMotion.current
    val shader = remember { if (xrayOn()) runCatching { XrayPost() }.onFailure { XrayFx.broken = true }.getOrNull() else null }
    Box(modifier.aspectRatio(BodyGeometry.W / BodyGeometry.H)) {
        // static + AGSL post
        Canvas(Modifier.fillMaxSize().graphicsLayer {
            if (shader != null && !XrayFx.broken) runCatching {
                renderEffect = shader.effect(size.width, size.height, if (reduce) 2.4f else t.value, if (dim) 0.4f else 1f)
            }.onFailure { XrayFx.broken = true; renderEffect = null }
        }.pointerInput(front, onRegion) {
            if (onRegion != null) detectTapGestures { o ->
                val k = min(size.width / BodyGeometry.W, size.height / BodyGeometry.H)
                val x = (o.x - (size.width - BodyGeometry.W * k) / 2) / k; val y = (o.y - (size.height - BodyGeometry.H * k) / 2) / k
                val hit = Region.entries.filter { it.muscle || it == Region.HEAD || it == Region.HEART }
                    .mapNotNull { r -> BodyGeometry.region(r, front)?.let { p -> r to p.getBounds() } }
                    .filter { (_, b) -> b.contains(Offset(x, y)) }.minByOrNull { (_, b) -> b.width * b.height }?.first
                hit?.let(onRegion)
            }
        }) { drawBody(scan, front, dim, selected) }
        // live layer
        Canvas(Modifier.fillMaxSize().graphicsLayer()) { drawLive(scan, front, if (reduce) 2.4f else t.value, dim, shader != null && !XrayFx.broken) }
    }
}

private inline fun DrawScope.inBox(block: DrawScope.() -> Unit) {
    val k = min(size.width / BodyGeometry.W, size.height / BodyGeometry.H)
    withTransform({ translate((size.width - BodyGeometry.W * k) / 2, (size.height - BodyGeometry.H * k) / 2); scale(k, k, Offset.Zero) }) { block() }
}

private fun DrawScope.drawBody(scan: BodyScan?, front: Boolean, dim: Boolean, selected: Region?) {
    val sil = BodyGeometry.silhouette
    val a = if (dim) 0.45f else 1f
    inBox {
        // flesh: translucent indigo volume, brighter toward the core
        glowPath(sil, Rim, 6f, 9f, alpha = 0.55f * a)
        drawPath(sil, Brush.verticalGradient(0f to Flesh.copy(alpha = 0.62f * a), 0.5f to Color(0xFF2A2FA0).copy(alpha = 0.55f * a), 1f to Color(0xFF1B1E7A).copy(alpha = 0.6f * a), startY = 0f, endY = BodyGeometry.H))
        clipPath(sil) {
            drawRect(Brush.radialGradient(0f to Color(0xFF6E7BFF).copy(alpha = 0.35f * a), 1f to Color.Transparent, center = Offset(100f, 140f), radius = 150f), size = Size(BodyGeometry.W, BodyGeometry.H))
            // lungs (behind), then heat per region
            if (front) BodyGeometry.region(Region.LUNGS, true)?.let { p ->
                val h = scan?.organs?.get(Region.LUNGS)?.heat ?: 0.2f
                drawPath(p, Brush.radialGradient(listOf(heatColor(h).copy(alpha = 0.45f * a), Color(0xFF7FD6FF).copy(alpha = 0.12f * a)), center = Offset(100f, 112f), radius = 40f))
            }
            Region.entries.filter { it.muscle }.forEach { r ->
                val p = BodyGeometry.region(r, front) ?: return@forEach
                val l = scan?.loads?.get(r)
                val h = l?.heat ?: 0f
                val b = p.getBounds()
                if (h > 0.02f && !dim) {
                    val c = heatColor(h)
                    drawPath(p, Brush.radialGradient(0f to c.copy(alpha = 0.25f + 0.65f * h), 0.7f to c.copy(alpha = 0.18f + 0.3f * h), 1f to c.copy(alpha = 0.04f),
                        center = b.center, radius = max(b.width, b.height) * 0.62f))
                    if (h > 0.55f) glowPath(p, c, 2.5f, 7f, alpha = 0.35f * h)
                } else drawPath(p, Color(0xFF5866FF).copy(alpha = 0.10f * a))
                drawPath(p, Color(0xFFAFC3FF).copy(alpha = (if (r == selected) 0.9f else 0.18f) * a), style = Stroke(if (r == selected) 1.6f else 0.6f))
            }
            // brain
            BodyGeometry.region(Region.HEAD, front)?.let { p ->
                val h = scan?.organs?.get(Region.HEAD)?.heat ?: 0.2f
                drawPath(p, Brush.radialGradient(listOf(heatColor(h).copy(alpha = 0.55f * a), heatColor(h).copy(alpha = 0.06f)), center = Offset(100f, 31f), radius = 18f))
            }
        }
        // bones: cyan-white, glowing
        BodyGeometry.bones(front).forEach { p ->
            glowPath(p, Bone, 2.2f, 3.5f, alpha = 0.55f * a)
            drawPath(p, Bone.copy(alpha = 0.78f * a), style = Stroke(1.1f, cap = StrokeCap.Round))
        }
    }
}

private fun DrawScope.drawLive(scan: BodyScan?, front: Boolean, t: Float, dim: Boolean, shaderPost: Boolean) {
    val sil = BodyGeometry.silhouette
    inBox {
        // heart pulses (front)
        if (front) BodyGeometry.region(Region.HEART, true)?.let { p ->
            val h = scan?.organs?.get(Region.HEART)?.heat ?: 0.35f
            val beat = (sin(t * 7.2f).coerceAtLeast(0f)).let { it * it }
            val c = heatColor(h)
            glowPath(p, c, 4f, 7f + beat * 6f, alpha = (0.45f + 0.4f * beat) * (if (dim) 0.4f else 1f))
            drawPath(p, c.copy(alpha = (0.65f + 0.3f * beat) * (if (dim) 0.4f else 1f)))
        }
        clipPath(sil) {
            // scanlines
            var y = 0f
            while (y < BodyGeometry.H) { drawLine(Color.White.copy(alpha = 0.045f), Offset(0f, y), Offset(BodyGeometry.W, y), 0.6f); y += 3f }
            // sweep (the AGSL pass draws its own band; the fallback draws it here)
            if (!shaderPost) {
                val sy = ((t * 0.09f) % 1f) * BodyGeometry.H
                drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.5f to Color(0xFF7FE8FF).copy(alpha = if (dim) 0.12f else 0.28f), 1f to Color.Transparent, startY = sy - 14f, endY = sy + 14f),
                    topLeft = Offset(0f, sy - 14f), size = Size(BodyGeometry.W, 28f))
                // chromatic fringe
                withTransform({ translate(-1.2f, 0f) }) { drawPath(sil, Color(0xFFFF4D6D).copy(alpha = 0.06f), style = Stroke(1.2f)) }
                withTransform({ translate(1.2f, 0f) }) { drawPath(sil, Color(0xFF4DD2FF).copy(alpha = 0.08f), style = Stroke(1.2f)) }
            }
        }
        val sy = ((t * 0.09f) % 1f) * BodyGeometry.H
        drawLine(Color(0xFFBDF3FF).copy(alpha = if (dim) 0.25f else 0.6f), Offset(14f, sy), Offset(BodyGeometry.W - 14f, sy), 0.7f)
    }
}

// =============================================================================================== HUD

/** v1.0 #15: callouts in Inter 12 sp (was 9 sp monospace caps); the x-ray HUD stays a dark instrument (tk.xray). */
private val Mono = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.sp, color = Color(0xFFCFF6FF))

/** The regions worth calling out: hottest muscles first, then organs, max [n]. */
fun calloutRegions(scan: BodyScan, front: Boolean, n: Int): List<Region> {
    val muscles = scan.loads.values.filter { it.status != LoadStatus.NONE && BodyGeometry.region(it.region, front) != null }.sortedByDescending { it.heat }.map { it.region }
    val organs = listOf(Region.HEAD, Region.HEART, Region.LUNGS).filter { scan.organs.containsKey(it) && (front || it == Region.HEAD) }
    return (muscles.take(n - 1) + organs).take(n)
}

fun calloutText(scan: BodyScan, r: Region): String = (scan.loads[r]?.let { BodyLoad.callout(it) }
    ?: scan.organs[r]?.let { "${r.label} · ${it.value} · ${it.status}" } ?: r.label).let { BodyScanText.sentenceCallout(it) }

/**
 * Cyberpunk HUD (secondary ref): rotating dashed arc ring and tick ladder behind the body, thin monospace callouts on
 * leader lines that type themselves in with a glitch, scanline ticks.
 */
@Composable
fun BodyHud(scan: BodyScan, front: Boolean, modifier: Modifier = Modifier, maxCallouts: Int = 4, figureFrac: Float = 0.5f, key: Any = Unit, compact: Boolean = false) {
    val t = fxTime()
    val reduce = LocalReduceMotion.current
    val tm = rememberTextMeasurer()
    val type = remember(key, front) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(key, front, reduce) { if (!reduce) withContext(ForceMotion) { type.snapTo(0f); type.animateTo(1f, tween(1100, 250, FastOutSlowInEasing)) } }
    val regions = calloutRegions(scan, front, maxCallouts)
    Canvas(modifier.graphicsLayer()) {
        val tt = if (reduce) 2.4f else t.value
        // figure box inside this canvas (centered, [figureFrac] of the width)
        val fw = size.width * figureFrac; val fh = fw * BodyGeometry.H / BodyGeometry.W
        val fx = (size.width - fw) / 2; val fy = (size.height - fh) / 2
        val k = fw / BodyGeometry.W
        val c = Offset(size.width / 2, fy + fh * 0.42f)
        // ring
        rotate(tt * 9f % 360f, c) {
            drawArc(Color(0xFF3B4BFF).copy(alpha = 0.55f), -60f, 250f, false, topLeft = Offset(c.x - fw * 0.78f, c.y - fw * 0.78f), size = Size(fw * 1.56f, fw * 1.56f),
                style = Stroke(5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 3.dp.toPx()))))
        }
        rotate(-tt * 5f % 360f, c) {
            drawArc(Color(0xFF7FE8FF).copy(alpha = 0.35f), 30f, 80f, false, topLeft = Offset(c.x - fw * 0.9f, c.y - fw * 0.9f), size = Size(fw * 1.8f, fw * 1.8f), style = Stroke(1.dp.toPx()))
        }
        // tick ladder (right edge)
        for (i in 0 until 18) {
            val y = fy + fh * (0.1f + i * 0.045f)
            val long = i % 3 == 0
            drawLine(Color(0xFF9BEA3A).copy(alpha = if (long) 0.6f else 0.3f), Offset(size.width - (if (long) 22.dp.toPx() else 12.dp.toPx()), y), Offset(size.width - 4.dp.toPx(), y), 1.dp.toPx())
        }
        // callouts
        val p = type.value
        regions.forEachIndexed { i, r ->
            val an = BodyGeometry.anchor(r, front)
            val ax = fx + an.x * k; val ay = fy + an.y * k
            val left = an.x < 100f || (an.x == 100f && i % 2 == 0)
            val lx = if (left) 6.dp.toPx() else size.width - 6.dp.toPx()
            val ly = fy + fh * (0.12f + i * (0.78f / max(1, regions.size - 1).toFloat()))
            val local = ((p * (regions.size + 1)) - i).coerceIn(0f, 1f)
            if (local <= 0f) return@forEachIndexed
            val heat = scan.loads[r]?.heat ?: scan.organs[r]?.heat ?: 0.3f
            val col = heatColor(heat)
            val elbowX = if (left) fx - 6.dp.toPx() else fx + fw + 6.dp.toPx()
            val line = Path().apply { moveTo(ax, ay); lineTo(elbowX, ly); lineTo(lx + (if (left) 4.dp.toPx() else -4.dp.toPx()), ly) }
            drawPath(line, col.copy(alpha = 0.75f * local), style = Stroke(0.8.dp.toPx()))
            drawCircle(col, 2.2.dp.toPx() * local, Offset(ax, ay))
            drawCircle(col.copy(alpha = 0.35f), 5.dp.toPx() * local, Offset(ax, ay), style = Stroke(0.8.dp.toPx()))
            val full = calloutText(scan, r)
            val parts = full.split(" · ")
            val first = parts.first()
            // Card: just the load and the status; page: everything. Text stays inside the space beside the figure.
            val rest = if (compact) parts.drop(1).filterNot { it.contains("SESSION") }.joinToString(" · ")
                else parts.drop(1).joinToString(" · ")
            val shown = (local * (first.length + rest.length + 4)).toInt()
            val maxW = ((size.width - fw) / 2 - 12.dp.toPx()).toInt().coerceAtLeast(40)
            val t1 = tm.measure(first.take(shown), Mono.copy(color = col, fontSize = 12.sp), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxW))
            val t2 = tm.measure(rest.take((shown - first.length).coerceAtLeast(0)), Mono, maxLines = if (compact) 2 else 3, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, constraints = androidx.compose.ui.unit.Constraints(maxWidth = maxW))
            val tx = if (left) lx else lx - max(t1.size.width, t2.size.width)
            drawText(t1, topLeft = Offset(tx, ly - t1.size.height - 1.dp.toPx()))
            drawText(t2, topLeft = Offset(tx, ly + 2.dp.toPx()))
            // glitch blocks while typing
            if (local < 1f) {
                val rnd = kotlin.random.Random((tt * 30).toInt() + i * 7)
                repeat(3) {
                    drawRect(col.copy(alpha = 0.5f), topLeft = Offset(tx + rnd.nextFloat() * maxW * 0.6f, ly - 10.dp.toPx() + rnd.nextFloat() * 18.dp.toPx()), size = Size(rnd.nextFloat() * 18.dp.toPx() + 4.dp.toPx(), 2.dp.toPx()))
                }
            }
        }
    }
}

// =============================================================================================== Today card

/**
 * v0.8 Body scan card on Today: a small, slowly turning 3D body on the left and only the top three regions on the
 * right (dot, name, status). Nothing else, so the card reads at a glance. Opens the full page.
 */
@Composable
fun BodyScanCard(scan: BodyScan, modifier: Modifier = Modifier, forceBaked: Boolean = false, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val top = scan.topRegions(3)
    GlassCard(modifier.fillMaxWidth(), a = tk.atmos.xray, glow = 0.32f, padding = 16.dp, onClick = onClick) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TileTitle("Body scan", tk.atmos.xray.hi, Modifier.weight(1f))
                Text(when { scan.calibration.none -> "No data yet"; scan.calibration.calibrated -> "Last 7 days"; else -> "Estimate" },
                    style = ty.small.copy(color = tk.textDim(0.55f)), maxLines = 1, softWrap = false)
            }
            scan.calibration.label?.let { CalibrationLine(scan.calibration, Modifier.padding(top = 8.dp)) }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth().height(216.dp), verticalAlignment = Alignment.CenterVertically) {
                com.deb.pulse.ui.body.BodyFigure3D(scan, Modifier.weight(0.46f).fillMaxSize(), interactive = false, forceBaked = forceBaked, onCardClick = onClick, transitionKey = "BODY")
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(0.54f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (top.isEmpty()) {
                        Text(if (scan.calibration.none) "No data yet. Wear your watch or log a workout and the muscles it works light up."
                            else "Log a workout to light up the muscles it trains.", style = ty.body.copy(color = tk.textDim(0.85f)))
                    } else top.forEach { r -> TopRegionLine(scan, r) }
                }
            }
        }
    }
}

@Composable
private fun TopRegionLine(scan: BodyScan, r: Region) {
    val ty = com.deb.pulse.ui.PulseTheme.type
    val h = scan.heatOf(r) ?: 0f
    val status = scan.loads[r]?.let { BodyLoad.statusLabel(it) } ?: scan.organs[r]?.status ?: ""
    Row(verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(10.dp)) { drawCircle(heatColor(h).copy(alpha = 0.28f), radius = size.minDimension); drawCircle(heatColor(h), radius = size.minDimension / 2) }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(r.label, style = ty.mid.copy(fontSize = 16.sp), maxLines = 1, softWrap = false)
            Text(status.lowercase().replaceFirstChar { it.uppercase() }, style = ty.small.copy(color = heatColor(h).copy(alpha = 0.9f)), maxLines = 1, softWrap = false)
        }
    }
}

/** "Estimate · calibrating, day N of 7" with seven segments, the first N lit. */
@Composable
fun CalibrationLine(c: com.deb.pulse.train.Calibration, modifier: Modifier = Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val label = c.label ?: return
    Column(modifier.fillMaxWidth()) {
        Text(label, style = ty.small.copy(color = tk.atmos.xray.hi), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            repeat(BodyLoad.CALIBRATION_DAYS) { i ->
                Box(Modifier.weight(1f).height(4.dp).background(if (i < c.day) tk.atmos.xray.hi.copy(alpha = 0.9f) else tk.glass.fill(0.10f), androidx.compose.foundation.shape.CircleShape))
            }
        }
    }
}

// =============================================================================================== page

/**
 * v0.8 Body scan page: a calm header (Inter, one title + one line), the rotatable 3D body with only the top three
 * regions as chips under it, then one card per idea (muscles, inside, how it's read). Even 16 dp side margins and
 * 12 dp between blocks; nothing floats over the figure except the selection highlight.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun BodyScanScreen(
    scans: Map<Int, BodyScan>, onBack: () -> Unit, onStart: () -> Unit, coachLine: (RegionLoad) -> String, onAsk: (Region) -> Unit,
    initialRegion: Region? = null,
    /** v0.8.3: ignored (no Front/Back any more); kept so older render tests still compile. */
    @Suppress("UNUSED_PARAMETER") initialBack: Boolean = false, forceBaked: Boolean = false,
) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    var window by remember { mutableStateOf(7) }
    var resetKey by remember { mutableStateOf(0) }
    var still by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf(initialRegion) }
    var showAll by remember { mutableStateOf(false) }
    val scan = scans[window] ?: scans.values.first()
    val a = tk.atmos.xray
    DetailContainer("BODY", a, Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            com.deb.pulse.ui.fx.AtmosHero(a, Modifier.fillMaxWidth(), sky = com.deb.pulse.ui.PulseTheme.tokens.atmos.sky.bodyScan, energy = 0.5f, fadeIn = true) {
                Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        com.deb.pulse.ui.fx.BackPill("Today", onClick = onBack)
                        Spacer(Modifier.weight(1f))
                        com.deb.pulse.ui.train.SegmentedControl(listOf("7D", "30D"), if (window == 7) 0 else 1, Modifier.width(116.dp)) { window = if (it == 0) 7 else 30 }
                    }
                    Spacer(Modifier.height(18.dp))
                    Text("Body scan", style = ty.big)
                    Text(when {
                        scan.calibration.none -> "No data yet"
                        !scan.calibration.calibrated -> "Estimated load by muscle so far"
                        else -> "Training load by muscle, last $window days"
                    },
                        style = ty.small.copy(color = tk.textDim(0.65f)), modifier = Modifier.padding(top = 2.dp), maxLines = 1)
                    // v0.8: the figure lives inside the hero, so the atmosphere fades to black behind it instead of ending in a
                    // hard edge under the title. 12 dp above (title → figure), 4 dp below (figure → Reset view).
                    Box(Modifier.fillMaxWidth().padding(top = 12.dp).height(500.dp)) {
                        com.deb.pulse.ui.body.BodyFigure3D(scan, Modifier.fillMaxSize(), interactive = true, selected = sheet,
                            onSelect = { sheet = it }, resetKey = resetKey, forceBaked = forceBaked, onStill = { still = it }, transitionKey = "BODY")
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                // v0.8.3: the figure turns freely, so Front/Back is gone; one small glass pill puts the camera back.
                GlassPill("Reset view", com.deb.pulse.ui.PulseTheme.tokens.text.primary, height = 32.dp, upper = false) { resetKey++; sheet = null }
                // the baked still has no pinch and a drag flips it: say what it actually does
                Text(if (still) "Drag to turn · tap a muscle" else "Drag to rotate · pinch to zoom · tap a muscle", style = ty.small.copy(color = tk.textDim(0.45f)), modifier = Modifier.padding(top = 8.dp),
                    maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                // v1.0 #15: the top-3 chips duplicated the Muscles list below; the list is the one representation.
            }
            Spacer(Modifier.height(16.dp))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                scan.calibration.label?.let {
                    GlassCard(Modifier.fillMaxWidth().staggerIn(0), a = a, glow = 0.18f, padding = 16.dp) {
                        Column {
                            CalibrationLine(scan.calibration)
                            Text("Pulse needs 7 days of data to compare this week with your usual load. Until then the body shows estimates from your steps, " +
                                "watch sessions and heart rate${if (scan.workouts) " plus your logged workouts" else ""}. Muscles with no signal say No data.",
                                style = ty.small.copy(color = tk.textDim(0.75f)), modifier = Modifier.padding(top = 10.dp))
                        }
                    }
                }
                if (!scan.workouts) BodyEmptyCard(onStart, if (scan.anyTraining) "Log workouts to add the rest" else "No data yet",
                    if (scan.anyTraining) "Legs are estimated from your steps and watch sessions. Each finished workout adds load to the muscles it trains."
                    else "Each finished workout adds load to the muscles it trains, and steps and watch sessions add to the legs. Brain, heart and lungs read from your sleep and heart data.", a)
                val rows = scan.loads.values.filter { it.status != LoadStatus.NONE }.sortedByDescending { it.heat }
                if (rows.isNotEmpty()) GlassCard(Modifier.fillMaxWidth().staggerIn(1), a = a, glow = 0.18f, padding = 16.dp) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TileTitle("Muscles", modifier = Modifier.weight(1f))
                            Text(if (scan.calibration.calibrated) "vs your 4-week norm" else "estimated load", style = ty.small, maxLines = 1)
                        }
                        Spacer(Modifier.height(8.dp))
                        val same = BodyScanText.allSame(rows.map { BodyLoad.statusLabel(it) })
                        if (same != null) {
                            // v1.0 #11: ten rows that all say "Balanced" read as fake data; one sentence says it.
                            Text(BodyScanText.allSameSentence(same, rows.size, window), style = ty.body, modifier = Modifier.testTag("muscles-summary"))
                        } else {
                            (if (showAll) rows else rows.take(5)).forEach { l -> RegionRow(l) { sheet = l.region } }
                            if (rows.size > 5) Text(if (showAll) "Show less" else "Show all ${rows.size}", style = ty.body.copy(color = tk.readable(a.hi)),
                                modifier = Modifier.heightIn(min = 48.dp).wrapContentHeight().clickable { showAll = !showAll })
                        }
                        val none = scan.loads.values.filter { it.status == LoadStatus.NONE }.map { it.region.label }
                        if (none.isNotEmpty()) Text("No data: ${none.joinToString(", ")}", style = ty.small.copy(color = tk.text.secondary), modifier = Modifier.padding(top = 8.dp))
                    }
                }
                if (scan.organs.isNotEmpty()) GlassCard(Modifier.fillMaxWidth().staggerIn(2), a = a, glow = 0.18f, padding = 16.dp) {
                    Column {
                        TileTitle("Inside")
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            scan.organs.values.forEach { o ->
                                Column(Modifier.weight(1f).clickable { sheet = o.region }) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Box(Modifier.size(8.dp).background(heatColor(o.heat), androidx.compose.foundation.shape.CircleShape))
                                        Spacer(Modifier.width(6.dp))
                                        Text(o.region.label, style = ty.body, maxLines = 1, softWrap = false)
                                    }
                                    Text(o.status.lowercase().replaceFirstChar { it.uppercase() }, style = ty.small.copy(color = tk.readable(heatColor(o.heat))), modifier = Modifier.padding(top = 2.dp), maxLines = 1)
                                    if (o.estimated) Text("Estimate", style = ty.small, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                HeatLegend()
                GlassCard(Modifier.fillMaxWidth().staggerIn(3), padding = 16.dp, glow = 0f) {
                    var howOpen by remember { mutableStateOf(false) }
                    Column {
                        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { howOpen = !howOpen }.testTag("how-read"), verticalAlignment = Alignment.CenterVertically) {
                            Text("How it's read", style = ty.body, modifier = Modifier.weight(1f))
                            Text(if (howOpen) "Hide" else "Show", style = ty.small, maxLines = 1)
                        }
                        if (howOpen) Text("Load per muscle = sets × reps × kg from your Pulse workouts (primary muscles fully, secondary half; bodyweight moves use your profile weight), plus watch sessions by duration × heart-rate intensity and steps for the legs (marked ~). " +
                            "For the first 7 days of data it's an estimate (light / moderate / heavy per day). After that, status compares the 7-day average with the 4-week one: under 0.8× undertrained, 0.8–1.3× balanced, 1.3–1.5× high, over 1.5× overreached. " +
                            "Brain = sleep debt, consistency and deep + REM. Heart = resting HR and HRV vs baseline. Lungs = breathing rate and SpO2. Estimates, not medical advice.",
                            style = ty.small.copy(color = tk.textDim(0.75f)), modifier = Modifier.padding(top = 6.dp))
                        if (howOpen) Text(com.deb.pulse.ui.body.BodyAssets.CREDIT, style = ty.small, modifier = Modifier.padding(top = 8.dp))
                    }
                }
                Spacer(Modifier.navigationBarsPadding().height(24.dp))
            }
        }
        sheet?.let { r -> scan.loads[r]?.let { l -> RegionSheet(l, coachLine(l), onDismiss = { sheet = null }, onAsk = { onAsk(r) }) } ?: run { if (scan.organs[r] == null) sheet = null else OrganSheet(scan.organs[r]!!) { sheet = null } } }
    }
}

@Composable
private fun RegionChip(scan: BodyScan, r: Region, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val ty = com.deb.pulse.ui.PulseTheme.type
    val h = scan.heatOf(r) ?: 0f
    val st = scan.loads[r]?.let { BodyLoad.statusLabel(it) } ?: scan.organs[r]?.status ?: ""
    Column(modifier.then(Modifier.glass(com.deb.pulse.ui.fx.Capsule, null, 0f, fill = 0.06f)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).background(heatColor(h), androidx.compose.foundation.shape.CircleShape))
            Spacer(Modifier.width(6.dp))
            Text(r.label, style = ty.body.copy(fontSize = 13.sp), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
        Text(st.lowercase().replaceFirstChar { it.uppercase() }, style = ty.small.copy(color = heatColor(h)), maxLines = 1, softWrap = false,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
    }
}

/** Rest → balanced → high → overreached, the same ramp the body uses. */
@Composable
private fun HeatLegend() {
    val ty = com.deb.pulse.ui.PulseTheme.type
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            drawRoundRect(Brush.horizontalGradient((0..10).map { heatColor(it / 10f) }), cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2))
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            listOf("Rest", "Balanced", "High", "Overreached").forEachIndexed { i, s ->
                Text(s, style = ty.small, modifier = Modifier.weight(1f), maxLines = 1,
                    textAlign = when (i) { 0 -> androidx.compose.ui.text.style.TextAlign.Start; 3 -> androidx.compose.ui.text.style.TextAlign.End; else -> androidx.compose.ui.text.style.TextAlign.Center })
            }
        }
    }
}

@Composable
private fun RegionRow(l: RegionLoad, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(if (l.status == LoadStatus.NONE) tk.text.tertiary else heatColor(l.heat), androidx.compose.foundation.shape.CircleShape))
        Text(l.region.label + if (l.estimated) " ~" else "", style = ty.body, modifier = Modifier.padding(start = 10.dp).width(104.dp), maxLines = 1)
        com.deb.pulse.ui.fx.MiniBar(l.heat, listOf(Color(0xFF3B4BFF), heatColor(l.heat)), Modifier.weight(1f))
        Text(if (l.status == LoadStatus.NONE) "—" else StatusRuleText(BodyLoad.statusLabel(l)), style = ty.small.copy(color = if (l.status == LoadStatus.NONE) tk.text.secondary else tk.readable(heatColor(l.heat))),
            modifier = Modifier.padding(start = 10.dp).width(92.dp), maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
private fun SheetFrame(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)).clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, onClick = onDismiss)) {
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp).navigationBarsPadding()
            .clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) {}) {
            GlassCard(Modifier.fillMaxWidth(), a = tk.atmos.xray, glow = 0.4f, padding = 18.dp) { content() }
        }
    }
}

@Composable
fun RegionSheet(l: RegionLoad, coach: String, onDismiss: () -> Unit, onAsk: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    SheetFrame(onDismiss) {
        Column {
            // the title right below already names the muscle, so the kicker drops it and stays on one line
            val kicker = BodyLoad.callout(l).let { c -> if (c.startsWith(l.region.label, ignoreCase = true)) c.substringAfter(" · ", c) else c }
            Text(kicker, style = Mono.copy(fontSize = 11.sp, color = heatColor(l.heat)), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Text(l.region.label, style = ty.big, modifier = Modifier.padding(top = 4.dp))
            Text(listOfNotNull(if (l.calibrating) "Estimate · calibrating" else l.ratio?.let { "7-day load ${"%.2f".format(it)}× your 4-week norm" }, l.daysSince?.let { if (it == 0) "trained today" else "last trained $it day${if (it == 1) "" else "s"} ago" }).joinToString(" · ").ifEmpty { "No data" },
                style = ty.small)
            Spacer(Modifier.height(12.dp))
            TileTitle("30-day load")
            Spacer(Modifier.height(6.dp))
            val mx = (l.daily30.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
            Canvas(Modifier.fillMaxWidth().height(70.dp)) {
                val n = l.daily30.size.coerceAtLeast(1); val bw = size.width / n
                l.daily30.forEachIndexed { i, v ->
                    val h = (v / mx).toFloat() * size.height
                    drawRoundRect(if (v > 0) Brush.verticalGradient(listOf(heatColor(l.heat), Color(0xFF3B4BFF)), startY = size.height - h, endY = size.height) else Brush.verticalGradient(listOf(tk.glass.fill(0.06f), tk.glass.fill(0.06f))),
                        topLeft = Offset(i * bw + bw * 0.18f, size.height - h.coerceAtLeast(2f)), size = Size(bw * 0.64f, h.coerceAtLeast(2f)), cornerRadius = androidx.compose.ui.geometry.CornerRadius(bw * 0.3f))
                }
            }
            if (l.topExercises.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                TileTitle("Top exercises")
                l.topExercises.forEach { (n, v) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) { Text(n, style = ty.body, modifier = Modifier.weight(1f), maxLines = 1); Text("${"%,d".format(v.toLong())} kg", style = ty.small) }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.Top) {
                com.deb.pulse.ui.fx.CoachGlyph(tk.atmos.xray.hi, Modifier.padding(top = 2.dp), size = 14.dp)
                Spacer(Modifier.width(8.dp))
                Text(coach, style = ty.body.copy(color = tk.textDim(0.9f)))
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPill("Ask Pulse", tk.atmos.xray.hi, height = 36.dp, onClick = onAsk)
                GlassPill("Close", tk.text.secondary, height = 36.dp, onClick = onDismiss)
            }
        }
    }
}

@Composable
private fun OrganSheet(o: com.deb.pulse.train.OrganState, onDismiss: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    SheetFrame(onDismiss) {
        Column {
            Text("${o.region.label.uppercase()} · ${o.value} · ${o.status}", style = Mono.copy(fontSize = 11.sp, color = heatColor(o.heat)))
            Text(o.region.label, style = ty.big, modifier = Modifier.padding(top = 4.dp))
            Text(o.detail, style = ty.body, modifier = Modifier.padding(top = 6.dp))
            Spacer(Modifier.height(10.dp))
            GlassPill("Close", tk.text.secondary, height = 36.dp, onClick = onDismiss)
        }
    }
}



private fun StatusRuleText(t: String) = com.deb.pulse.ui.dash.StatusRule.sentence(t)

/** v1.0 Body scan copy rules (design review #11 / #15), pure so they are unit-tested. */
object BodyScanText {
    /** The one status every row shares (sentence case), or null when they differ / fewer than 2 rows. */
    fun allSame(labels: List<String>): String? =
        labels.map { com.deb.pulse.ui.dash.StatusRule.sentence(it) }.distinct().singleOrNull()?.takeIf { labels.size >= 2 }

    fun allSameSentence(status: String, n: Int, window: Int): String =
        "All $n muscle groups ${status.lowercase()} ${if (window == 7) "this week" else "over the last $window days"}."

    /** "QUADS · LOAD 104% · 3 SESSIONS/30D · BALANCED" → "Quads · load 104% · 3 sessions/30d · balanced". */
    fun sentenceCallout(t: String): String = t.split(" · ").mapIndexed { i, part ->
        val p = if (part.any { it.isLowerCase() }) part else part.lowercase()
        if (i == 0) p.replaceFirstChar { it.uppercase() } else p
    }.joinToString(" · ")
}

/** Empty / partial state with a neutral secondary CTA (a lime Train button on the violet x-ray page competed, #12). */
@Composable
private fun BodyEmptyCard(onStart: () -> Unit, title: String, body: String, a: com.deb.pulse.ui.fx.Atmos) {
    val ty = com.deb.pulse.ui.PulseTheme.type
    GlassCard(Modifier.fillMaxWidth().staggerIn(0), a = a, glow = 0.18f, padding = 16.dp) {
        Column(Modifier.fillMaxWidth()) {
            Text(title, style = ty.title)
            Text(body, style = ty.small, modifier = Modifier.padding(top = 6.dp, bottom = 12.dp))
            com.deb.pulse.ui.theme.PulseButton("Start a workout", onClick = onStart, kind = com.deb.pulse.ui.theme.ButtonKind.Secondary)
        }
    }
}
