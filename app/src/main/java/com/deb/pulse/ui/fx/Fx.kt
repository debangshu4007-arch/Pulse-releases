package com.deb.pulse.ui.fx

import android.graphics.BlurMaskFilter
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.components.ForceMotion
import com.deb.pulse.ui.components.rememberHaptics
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

// ------------------------------------------------------------------------------------------------ time

/**
 * One app-wide animation clock (seconds) driven by the frame clock. Continuous effects (breathing gradients, sheen,
 * stripes, loaders, figures) read it only inside draw lambdas, so a frame invalidates drawing, never composition.
 * With Pulse's Animations switch off it stays frozen on a pleasant still frame.
 */
val LocalFxTime = staticCompositionLocalOf<State<Float>> { mutableFloatStateOf(2.4f) }

object FxClock {
    /** JVM smoke tests switch the loop off (an endless frame loop never lets the test clock go idle). */
    @Volatile var enabled = true
    /** Set false to force the API 28-32 gradient fallbacks (also used when a shader fails to build). */
    @Volatile var shadersAllowed = true
}

@Composable
fun rememberFxClock(reduce: Boolean): State<Float> {
    val t: MutableFloatState = remember { mutableFloatStateOf(2.4f) }
    LaunchedEffect(reduce) {
        if (reduce || !FxClock.enabled) { t.floatValue = 2.4f; return@LaunchedEffect }
        withContext(ForceMotion) {
            var start = -1L
            while (true) withFrameNanos { n -> if (start < 0) start = n; t.floatValue = 2.4f + (n - start) / 1e9f }
        }
    }
    return t
}

@Composable
fun fxTime(): State<Float> = LocalFxTime.current

// ------------------------------------------------------------------------------------------------ palettes

/** Atmospheric palette: [hi] bright core, [mid] body, [deep] shadow, [glow] edge light. */
data class Atmos(val hi: Color, val mid: Color, val deep: Color, val glow: Color, val ink: Color = Color.Black) {
    val bar get() = listOf(Color(0xFF050505), deep, mid, hi)
}

object Atmo {
    val Recovery = Atmos(Color(0xFF46F2B4), Color(0xFF0E9E8C), Color(0xFF07343F), Color(0xFF2BE3A0))
    val RecoveryMid = Atmos(Color(0xFFFFD86B), Color(0xFFE09A1F), Color(0xFF3F2606), Color(0xFFFFC53D))
    val RecoveryLow = Atmos(Color(0xFFFF7A6B), Color(0xFFD9302F), Color(0xFF3D0A0B), Color(0xFFFF4D4D))
    /** v0.8.1: clean orange → deep red on black (the old brown 0x4A1205 shadow made the hero look muddy). */
    val Strain = Atmos(Color(0xFFFF9A3A), Color(0xFFE5321C), Color(0xFF3A0508), Color(0xFFFF6A2A))
    val Sleep = Atmos(Color(0xFFA99BFF), Color(0xFF5B3FE0), Color(0xFF170E48), Color(0xFF8F7BFF))
    val Train = Atmos(Color(0xFFDFFF4F), Color(0xFF79D61C), Color(0xFF15330A), Color(0xFFC6FF3A))
    /** Deeper lime for full-bleed heroes (the bright Train palette is for pills and glows). */
    val TrainHero = Atmos(Color(0xFFA6D936), Color(0xFF3B7612), Color(0xFF0E2206), Color(0xFFC6FF3A))
    val Dusk = Atmos(Color(0xFF7FB2FF), Color(0xFF3A57D6), Color(0xFF0E1440), Color(0xFF6E9BFF))
    val Graphite = Atmos(Color(0xFF7E8995), Color(0xFF3A434D), Color(0xFF101317), Color(0xFFAFC0D0))
    /** Ref 5: sky blue → orange → deep brown → black. */
    val Sunset = Atmos(Color(0xFFF59A45), Color(0xFFD9572A), Color(0xFF3A1406), Color(0xFFFF9B4A))
    val SunsetSky = Color(0xFF3E86C8)
    /**
     * v0.8: the Bed & wake card's own sunset (navy → violet → orange → gold). The card, the travelling container and
     * the detail hero all draw these exact stops ([gradientStops]); the hi/mid/deep fields drive chips and charts.
     */
    val SunsetCard = Atmos(Color(0xFFFFC46B), Color(0xFFFF8A4C), Color(0xFF6B4FA0), Color(0xFFFF9B4A))
    val SunsetCardStops = listOf(Color(0xFF1B2A5A), Color(0xFF6B4FA0), Color(0xFFFF8A4C), Color(0xFFFFC46B))
    /** Gradient cards (not glass + glow): the palette's exact card stops, else null. */
    fun gradientStops(a: Atmos?): List<Color>? = if (a == SunsetCard) SunsetCardStops else null
    val Rest = Atmos(Color(0xFF7DF3FF), Color(0xFF1FA6D6), Color(0xFF062B3D), Color(0xFF4FD8FF))

    fun recovery(score: Int?) = byName(recoveryName(score))
    fun recoveryName(score: Int?) = when { score == null -> "Recovery"; score >= 67 -> "Recovery"; score >= 34 -> "RecoveryMid"; else -> "RecoveryLow" }
    /** Teal / silver (v0.7 Pulse Age). */
    val Age = Atmos(Color(0xFFB8F1EA), Color(0xFF3FA9A0), Color(0xFF0B2E31), Color(0xFF9FE8E0))
    /** X-ray indigo (v0.7 Body scan). */
    val Xray = Atmos(Color(0xFF9FB8FF), Color(0xFF3B4BD8), Color(0xFF0A0E3A), Color(0xFF7FD6FF))
    private val named by lazy { mapOf("Recovery" to Recovery, "RecoveryMid" to RecoveryMid, "RecoveryLow" to RecoveryLow, "Strain" to Strain, "Sleep" to Sleep,
        "Train" to Train, "TrainHero" to TrainHero, "Dusk" to Dusk, "Graphite" to Graphite, "Sunset" to Sunset, "SunsetCard" to SunsetCard, "Rest" to Rest, "Age" to Age, "Xray" to Xray) }
    fun byName(n: String?): Atmos = named[n] ?: Recovery
    fun nameOf(a: Atmos): String? = named.entries.firstOrNull { it.value == a }?.key
    /** Cheap static version of the atmosphere (no shader): what the shared container draws while it travels. */
    fun staticBrush(a: Atmos, fade: Color = Color(0xFF050505)): Brush = Brush.verticalGradient(0f to a.deep, 0.13f to a.mid, 0.3f to a.deep, 0.48f to fade, 1f to fade)
}

// ------------------------------------------------------------------------------------------------ shapes

/** Smooth-cornered squircle (continuous curvature look, like iOS app tiles). [r] is the visual corner size. */
class SquircleShape(private val r: Dp) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val k = with(density) { r.toPx() }.times(1.55f).coerceAtMost(size.minDimension / 2f)
        val w = size.width; val h = size.height
        val c = 0.08f // smaller = squarer, smoother onset
        val p = Path().apply {
            moveTo(k, 0f); lineTo(w - k, 0f)
            cubicTo(w - k * c, 0f, w, k * c, w, k)
            lineTo(w, h - k)
            cubicTo(w, h - k * c, w - k * c, h, w - k, h)
            lineTo(k, h)
            cubicTo(k * c, h, 0f, h - k * c, 0f, h - k)
            lineTo(0f, k)
            cubicTo(0f, k * c, k * c, 0f, k, 0f)
            close()
        }
        return Outline.Generic(p)
    }
}

/** Card shape. v1.0 (review #13): the shape scale's l = 24 dp (was 26). Same as `PulseShapes.l`. */
val Squircle = SquircleShape(24.dp)
/** Row / small-card shape. v1.0 (review #13): m = 16 dp (was 18). Same as `PulseShapes.m`. */
val SquircleS = SquircleShape(16.dp)
val Capsule = androidx.compose.foundation.shape.RoundedCornerShape(50)

// ------------------------------------------------------------------------------------------------ glow helpers

/** Soft blurred copy of a path (bloom) drawn with a framework BlurMaskFilter (hardware-supported since API 28). */
fun DrawScope.glowPath(path: Path, color: Color, width: Float, blur: Float, alpha: Float = 1f, cap: StrokeCap = StrokeCap.Round) {
    if (blur <= 0.5f || alpha <= 0f) return
    drawIntoCanvas { c ->
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = width
            strokeCap = if (cap == StrokeCap.Round) android.graphics.Paint.Cap.ROUND else android.graphics.Paint.Cap.BUTT
            strokeJoin = android.graphics.Paint.Join.ROUND
            this.color = color.copy(alpha = (color.alpha * alpha).coerceIn(0f, 1f)).toArgb()
            maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        c.nativeCanvas.drawPath(path.asAndroidPath(), p)
    }
}

/** Blurred filled circle (light bloom). */
fun DrawScope.glowDot(center: Offset, radius: Float, color: Color, blur: Float) {
    drawIntoCanvas { c ->
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color.toArgb()
            if (blur > 0.5f) maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        c.nativeCanvas.drawCircle(center.x, center.y, radius, p)
    }
}

// ------------------------------------------------------------------------------------------------ atmosphere

private const val MESH_SKSL = """
uniform float2 res;
uniform float t;
layout(color) uniform half4 cHi;
layout(color) uniform half4 cMid;
layout(color) uniform half4 cDeep;
layout(color) uniform half4 cSky;
uniform float fadeTo;
uniform float energy;
layout(color) uniform half4 cFade;
uniform float vignette;
uniform float grain;
float hash(float2 p) { return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453); }
float blob(float2 uv, float2 c, float r) { float2 d = uv - c; return exp(-dot(d, d) / (r * r)); }
half4 main(float2 p) {
    float2 uv = p / res;
    float asp = res.x / max(res.y, 1.0);
    float2 q = float2(uv.x * asp, uv.y);
    float s = t * energy;
    float2 a = float2((0.46 + 0.10 * sin(s * 0.21)) * asp, 0.40 + 0.05 * cos(s * 0.17));
    float2 b = float2((0.80 + 0.10 * cos(s * 0.15 + 1.7)) * asp, 0.50 + 0.07 * sin(s * 0.19));
    float2 c = float2((0.18 + 0.12 * sin(s * 0.11 + 0.6)) * asp, 0.58 + 0.05 * cos(s * 0.23));
    float wa = blob(q, a, 0.30);
    float wb = blob(q, b, 0.30);
    float wc = blob(q, c, 0.34);
    half3 col = mix(half3(cSky.rgb), half3(cDeep.rgb), half(smoothstep(0.05, 0.6, uv.y)));
    // vignette: darker top corners
    float vig = smoothstep(0.35, 1.05, length(float2((uv.x - 0.5) * 1.2, uv.y * 0.8 - 0.05)));
    col *= half(1.0 - vignette * vig);
    col = mix(col, half3(cMid.rgb), half(clamp(wc * 0.95, 0.0, 1.0)));
    col = mix(col, half3(cMid.rgb), half(clamp(wb * 0.85, 0.0, 1.0)));
    col = mix(col, half3(cHi.rgb), half(clamp(wa * 0.9, 0.0, 1.0)));
    col = mix(col, half3(cHi.rgb), half(clamp(wb * wb * 0.5, 0.0, 1.0)));
    float fade = smoothstep(fadeTo * 0.45, fadeTo, uv.y);
    col = mix(col, half3(cFade.rgb), half(fade));
    float g = (hash(p + fract(t) * 91.0) - 0.5) * grain;
    col += half3(g);
    return half4(col, 1.0);
}
"""

private object ShaderCache {
    @Volatile var broken = false
}

/** True when the AGSL path is used (API 33+); otherwise animated gradient layers stand in. */
fun shadersOn(): Boolean = Build.VERSION.SDK_INT >= 33 && FxClock.shadersAllowed && !ShaderCache.broken

/**
 * v0.7: one compiled mesh shader per hero, kept across size changes. v0.6 built a new RuntimeShader inside
 * drawWithCache, which is invalidated on every size change, so during the container transform (bounds change each
 * frame) the hero had no gradient for the first frames while each new shader compiled: the black flash in Deb's
 * recording (mean luma 46 → 8 for four frames).
 */
class MeshHolder {
    private var mesh: Any? = null
    internal fun get(): MeshShader? {
        if (!shadersOn()) return null
        if (mesh == null) mesh = runCatching { MeshShader() }.onFailure { ShaderCache.broken = true }.getOrNull()
        return mesh as MeshShader?
    }
}

/**
 * Full-bleed atmospheric gradient (ref 5 hero): soft moving colour fields over black, fading to black at [fadeTo]
 * of the height. API 33+: one AGSL mesh shader with film grain; 28-32: three drifting radial gradients.
 * [alphaState] (read in the draw phase only) fades it in over the shared container's static gradient.
 */
fun Modifier.atmosphere(a: Atmos, time: State<Float>, sky: Color? = null, fadeTo: Float = 1f, energy: Float = 1f, alpha: Float = 1f,
                        alphaState: State<Float>? = null, holder: MeshHolder? = null): Modifier = this.composed {
    // v1.0: the fade target, vignette and grain come from the theme (light heroes fade into the page, not black)
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    atmosphere(com.deb.pulse.ui.theme.Presets.mapStatic(tk, a), time, sky, fadeTo, energy, alpha, alphaState, holder, AtmosLook(tk.surface.fade, tk.atmos.vignette, tk.atmos.grain, tk.look.skin))
}

/** Theme inputs of the atmosphere (v1.0 migration §3). [Pulse] = the v0.9 constants. */
data class AtmosLook(val fade: Color, val vignette: Float, val grain: Float, val skin: com.deb.pulse.ui.theme.Skin? = null) {
    companion object { val Pulse = AtmosLook(Color.Black, 0.35f, 0.035f) }
}

/** [atmosphere] with explicit theme inputs (DrawScope / non-composable callers, renders). */
fun Modifier.atmosphere(a: Atmos, time: State<Float>, sky: Color?, fadeTo: Float, energy: Float, alpha: Float,
                        alphaState: State<Float>?, holder: MeshHolder?, look: AtmosLook): Modifier {
    val h = holder ?: MeshHolder()
    return this.drawWithCache {
        val skyC = sky ?: a.deep
        onDrawBehind {
            val al = alpha * (alphaState?.value ?: 1f)
            if (al <= 0.002f) return@onDrawBehind
            look.skin?.run { if (hero(a, skyC, fadeTo, al)) return@onDrawBehind }
            val t = time.value
            val mesh = if (!ShaderCache.broken) h.get() else null
            if (mesh != null) {
                val ok = runCatching { mesh.draw(this, a, skyC, t, fadeTo, energy, al, look) }.isSuccess
                if (ok) return@onDrawBehind
                ShaderCache.broken = true
            }
            drawAtmosFallback(a, skyC, t * energy, fadeTo, al, look.fade)
        }
    }
}

/** AGSL mesh gradient; only instantiated on API 33+ so older devices never resolve RuntimeShader. */
internal class MeshShader {
    private val shader = RuntimeShader(MESH_SKSL)
    private val brush = ShaderBrush(shader)
    fun draw(d: DrawScope, a: Atmos, sky: Color, t: Float, fadeTo: Float, energy: Float, alpha: Float, look: AtmosLook = AtmosLook.Pulse) {
        shader.setFloatUniform("res", d.size.width, d.size.height)
        shader.setFloatUniform("t", t)
        shader.setColorUniform("cHi", a.hi.toArgb())
        shader.setColorUniform("cMid", a.mid.toArgb())
        shader.setColorUniform("cDeep", a.deep.toArgb())
        shader.setColorUniform("cSky", sky.toArgb())
        shader.setFloatUniform("fadeTo", fadeTo)
        shader.setFloatUniform("energy", energy)
        shader.setColorUniform("cFade", look.fade.toArgb())
        shader.setFloatUniform("vignette", look.vignette)
        shader.setFloatUniform("grain", look.grain)
        d.drawRect(brush, alpha = alpha)
    }
}

fun DrawScope.drawAtmosFallback(a: Atmos, sky: Color, t: Float, fadeTo: Float, alpha: Float, fade: Color = Color.Black) {
    val w = size.width; val h = size.height
    drawRect(Brush.verticalGradient(0f to sky, 0.55f to a.deep, 1f to a.deep.copy(alpha = 0.6f)), alpha = alpha)
    fun blob(cx: Float, cy: Float, r: Float, c: Color, k: Float) =
        drawRect(Brush.radialGradient(0f to c.copy(alpha = k), 0.55f to c.copy(alpha = k * 0.35f), 1f to Color.Transparent, center = Offset(cx, cy), radius = r), alpha = alpha)
    val m = max(w, h * 0.8f)
    blob(w * (0.18f + 0.12f * sin(t * 0.11f + 0.6f)), h * (0.58f + 0.05f * cos(t * 0.23f)), m * 0.48f, a.mid, 0.85f)
    blob(w * (0.80f + 0.10f * cos(t * 0.15f + 1.7f)), h * (0.50f + 0.07f * sin(t * 0.19f)), m * 0.44f, a.mid, 0.8f)
    blob(w * (0.46f + 0.10f * sin(t * 0.21f)), h * (0.40f + 0.05f * cos(t * 0.17f)), m * 0.46f, a.hi, 0.9f)
    drawRect(Brush.verticalGradient(0f to Color.Transparent, (fadeTo * 0.45f) to Color.Transparent, fadeTo.coerceAtMost(1f) to fade, 1f to fade), alpha = alpha)
}

/**
 * Atmospheric hero box: gradient fills the box and fades to black at the bottom; content on top.
 * [fadeIn] (v0.7, detail pages): the shader fades in over ~260 ms on top of the shared container's static brush
 * of the same palette, instead of popping in over black.
 */
@Composable
fun AtmosHero(a: Atmos, modifier: Modifier = Modifier, sky: Color? = null, fadeTo: Float = 1f, energy: Float = 1f, fadeIn: Boolean = false,
              progress: State<Float>? = null, content: @Composable BoxScope.() -> Unit) {
    val t = fxTime()
    val holder = remember { MeshHolder() }
    val reduce = LocalReduceMotion.current
    val timed = fadeIn && !reduce && progress == null
    val alpha = remember { Animatable(if (timed) 0f else 1f) }
    if (timed) LaunchedEffect(Unit) { withContext(ForceMotion) { alpha.animateTo(1f, androidx.compose.animation.core.tween(260, delayMillis = 40)) } }
    // v0.8.1: inside a container transform the shader follows the box's progress (see [heroFade]) instead of a timer.
    // v0.8.2: [progress] is the container's hero alpha (ContainerInfo.heroAlpha), already eased.
    val al = remember(progress) { progress ?: alpha.asState() }
    // The gradient redraws every frame in its own layer, so the hero's content is not re-drawn with it.
    Box(modifier) {
        // v0.8.3 (R5): inside a container the hero's bottom feathers out over 96 dp (no seam where the hero ends).
        val feather = if (progress != null) Modifier.graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                val f = 96.dp.toPx().coerceAtMost(size.height * 0.4f)
                drawRect(Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent, startY = size.height - f, endY = size.height),
                    blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
            } else Modifier
        Box(Modifier.matchParentSize().then(feather).graphicsLayer().atmosphere(a, t, sky, fadeTo, energy, alphaState = al, holder = holder))
        // v1.0.1: hero content sits on the page (page ink on saturated-page themes; no-op elsewhere)
        val scope = this
        com.deb.pulse.ui.theme.OnPage { scope.content() }
    }
}

/**
 * v0.7 shader pre-warm: draws the mesh once into a 2 px box at app start so the GPU program is compiled before the
 * first card opens (the first transform was the worst in the recording).
 */
@Composable
fun ShaderWarmup(modifier: Modifier = Modifier) {
    if (!shadersOn()) return
    val t = fxTime()
    val holder = remember { MeshHolder() }
    Box(modifier.padding(0.dp).graphicsLayer { alpha = 0.01f }.then(Modifier.atmosphere(Atmo.Recovery, t, holder = holder)))
}

// ------------------------------------------------------------------------------------------------ glass

/**
 * Frosted glass surface: translucent white fill, 1px hairline border lit from the top, and an inner glow in the
 * metric colour rising from the bottom edge (ref 2). [glow] 0..1 scales the inner glow; it breathes slowly.
 */
fun Modifier.glass(shape: Shape = Squircle, a: Atmos? = null, glow: Float = 0.55f, time: State<Float>? = null, fill: Float = 0.055f, press: Float = 0f): Modifier =
    this.composed { com.deb.pulse.ui.PulseTheme.tokens.let { tk -> glass(tk.glass, shape, a?.let { com.deb.pulse.ui.theme.Presets.mapStatic(tk, it) }, glow, time, fill, press, tk.look.panel) } }

/**
 * [glass] from explicit glass tokens (v1.0 migration §3, ThemeKit.tokenGlass is the reference): base, tint fill
 * (scaled by the theme's fill alpha), metric inner glow × glowGain, rim light, border stops, and on light themes a
 * soft drop shadow. With the Pulse tokens it draws exactly the v0.9 glass.
 */
fun Modifier.glass(g: com.deb.pulse.ui.theme.GlassTokens, shape: Shape = Squircle, a: Atmos? = null, glow: Float = 0.55f, time: State<Float>? = null,
                   fill: Float = 0.055f, press: Float = 0f, panel: com.deb.pulse.ui.theme.PanelSpec = com.deb.pulse.ui.theme.PanelSpec()): Modifier =
    if (panel.style != com.deb.pulse.ui.theme.PanelStyle.Glass || panel.painter != null) this.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val path = Path().apply { addOutline(outline) }
        onDrawBehind {
            val breathe = time?.let { 0.88f + 0.12f * sin(it.value * 0.9f) } ?: 1f
            com.deb.pulse.ui.theme.drawPanel(this, panel, g, path, a, (glow * breathe + press * 0.35f), fill)
        }
    } else this.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val path = Path().apply { addOutline(outline) }
        val hair = 1.dp.toPx()
        val f = fill * (g.fillAlpha / 0.055f)
        val border = Brush.verticalGradient(0f to g.borderTop, 0.35f to g.borderMid,
            1f to (if (a != null) g.borderBottom.copy(alpha = (g.borderBottom.alpha * 1.25f).coerceAtMost(1f)) else g.borderBottom))
        val fillB = Brush.verticalGradient(0f to g.tint.copy(alpha = (f * 1.35f).coerceIn(0f, 1f)), 1f to g.tint.copy(alpha = (f * 0.7f).coerceIn(0f, 1f)))
        onDrawBehind {
            val breathe = time?.let { 0.88f + 0.12f * sin(it.value * 0.9f) } ?: 1f
            if (g.dropShadow.alpha > 0f) with(com.deb.pulse.ui.theme.ThemeKitAccess) { shadow(path, g.dropShadow, 10.dp.toPx(), Offset(0f, 3.dp.toPx())) }
            clipPath(path) {
                drawRect(g.base)
                drawRect(fillB)
                if (a != null && glow > 0f) {
                    val k = ((glow * breathe + press * 0.35f) * g.glowGain).coerceIn(0f, 1.2f)
                    val w = size.width; val h = size.height
                    drawRect(Brush.radialGradient(
                        0f to a.mid.copy(alpha = 0.85f * k), 0.45f to a.deep.copy(alpha = 0.55f * k), 1f to Color.Transparent,
                        center = Offset(w * 0.5f, h * 1.12f), radius = max(w * 0.75f, h * 0.9f)))
                    drawRect(Brush.radialGradient(0f to a.hi.copy(alpha = 0.45f * k), 1f to Color.Transparent, center = Offset(w * 0.04f, h * 1.02f), radius = w * 0.42f))
                    drawRect(Brush.radialGradient(0f to a.hi.copy(alpha = 0.32f * k), 1f to Color.Transparent, center = Offset(w * 0.97f, h * 0.98f), radius = w * 0.36f))
                    // rim light: blurred border copy in the metric colour, strongest at the bottom
                    glowPath(path, a.glow, hair * 6f, hair * 9f, alpha = 0.28f * k)
                }
            }
            drawPath(path, border, style = Stroke(hair))
        }
    }

/** Glass card with press-scale + glow brighten and a click haptic. */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier, a: Atmos? = null, glow: Float = 0.55f, shape: Shape = Squircle, padding: Dp = 16.dp,
    onClick: (() -> Unit)? = null, breathe: Boolean = false, content: @Composable BoxScope.() -> Unit,
) {
    val h = rememberHaptics()
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val reduce = LocalReduceMotion.current
    val scale = remember { Animatable(1f) }
    LaunchedEffect(pressed, reduce) {
        val target = if (pressed && !reduce) 0.965f else 1f
        if (reduce) scale.snapTo(1f) else withContext(ForceMotion) { scale.animateTo(target, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow)) }
    }
    val time = fxTime()
    Box(
        modifier
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .glass(shape, a, glow, if (breathe) time else null, press = if (pressed) 1f else 0f)
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable(interactionSource = src, indication = null) { h.click(); onClick() } else Modifier)
            .padding(padding),
    ) { val scope = this; com.deb.pulse.ui.theme.OnCard { scope.content() } }
}

// ------------------------------------------------------------------------------------------------ sheen / stripes

/** Diagonal highlight band sweeping across every [period] s (pills, bars). */
fun DrawScope.sheen(t: Float, period: Float = 4.2f, strength: Float = 0.32f) {
    val ph = ((t % period) / period)
    val w = size.width; val h = size.height
    val x = -w * 0.4f + ph * w * 2.2f
    drawRect(Brush.linearGradient(
        0f to Color.Transparent, 0.45f to Color.White.copy(alpha = strength), 0.55f to Color.White.copy(alpha = strength), 1f to Color.Transparent,
        start = Offset(x - h * 1.2f, 0f), end = Offset(x + h * 1.2f, h)))
}

/** Diagonal stripes drifting sideways (ref 2 progress pill). */
fun DrawScope.stripes(t: Float, color: Color, spacing: Float, speed: Float = 18f) {
    val h = size.height
    val off = (t * speed) % spacing
    var x = -h - spacing + off
    val w = spacing * 0.42f
    val p = Path()
    while (x < size.width + h) {
        p.moveTo(x, h); p.lineTo(x + w, h); p.lineTo(x + w + h, 0f); p.lineTo(x + h, 0f); p.close()
        x += spacing
    }
    drawPath(p, color)
}

@Suppress("unused") private const val TAU = (2 * PI).toFloat()

/** v0.8.1 Bed & wake hero: the gold horizon sits at this fraction of the hero's height… */
const val HeroGold = 0.78f
/** …and the sunset feathers into the page black over this distance below the hero (no seam at its edge). */
val HeroTail = 120.dp

/**
 * v0.8 hero for gradient cards (Bed & wake): the card's exact stops stretched over the hero, the gold horizon with a
 * slow breathing sun glow, then a long feathered tail that runs past the hero's bottom edge into the page black.
 * [progress] (the container transform's, read in draw only): the hero's background fades in over the matching
 * container skin only near full size, so a scaled-down hero never shows a second gradient box.
 */
@Composable
fun GradientHero(stops: List<Color>, modifier: Modifier = Modifier, fadeIn: Boolean = false, progress: State<Float>? = null, content: @Composable BoxScope.() -> Unit) {
    val t = fxTime()
    val tkFade = com.deb.pulse.ui.PulseTheme.tokens.surface.fade
    val tkEmber = com.deb.pulse.ui.PulseTheme.tokens.atmos.ember
    val reduce = LocalReduceMotion.current
    val alpha = remember { Animatable(if (fadeIn && !reduce && progress == null) 0f else 1f) }
    if (fadeIn && !reduce && progress == null) LaunchedEffect(Unit) { withContext(ForceMotion) { alpha.animateTo(1f, androidx.compose.animation.core.tween(260, delayMillis = 40)) } }
    Box(modifier) {
        Box(Modifier.matchParentSize().drawBehind {
            val al = progress?.value ?: alpha.value
            if (al > 0.002f) drawGradientCardHero(stops, t.value, size.height * HeroGold, size.height + HeroTail.toPx(), alpha = al, bg = tkFade, emberTone = tkEmber)
        })
        content()
    }
}

/** v0.8.2 hero background alpha from the container's progress: in from 0.15, full by 0.65 (was 0.78–0.98). */
fun heroFade(p: Float): Float { val x = ((p - 0.15f) / 0.5f).coerceIn(0f, 1f); return x * x * (3 - 2 * x) }

/**
 * The gradient-card hero background, also drawn by the travelling container so the two match frame for frame.
 * The stops run from the top to [goldY]; from there an eased tail fades through an ember tone to black at
 * [tailEnd] (which may lie below this box: drawBehind is not clipped, the tail runs under the next sections).
 */
fun DrawScope.drawGradientCardHero(stops: List<Color>, t: Float, goldY: Float = size.height * HeroGold, tailEnd: Float = size.height,
                                   glow: Float = 1f, alpha: Float = 1f, bg: Color = com.deb.pulse.ui.P.Bg, emberTone: Color = Color(0xFF3A1406)) {
    val w = size.width
    val n = stops.size
    val end = max(tailEnd, goldY + 1f)
    val cs = ArrayList<Pair<Float, Color>>()
    stops.forEachIndexed { i, c -> cs += (goldY * i / (n - 1)) / end to c }
    if (tailEnd > goldY + 1f) {
        // v1.0: callers pass tk.surface.fade / tk.atmos.ember (defaults = the v0.9 Pulse literals)
        val ember = androidx.compose.ui.graphics.lerp(stops[n - 2], emberTone, 0.55f)
        val steps = 12
        for (i in 1..steps) {
            val f = i / steps.toFloat()
            // gold → ember over the first third, then a smooth ease that reaches the page black by 85 % of the tail
            // (exactly black, not near-black, so wherever the tail is cut there is no step).
            val toEmber = (f / 0.38f).coerceIn(0f, 1f)
            val fb = (f / 0.85f).coerceIn(0f, 1f)
            val toBlack = (fb * fb * (3 - 2 * fb))
            val c = androidx.compose.ui.graphics.lerp(androidx.compose.ui.graphics.lerp(stops.last(), ember, toEmber), bg, toBlack)
            cs += (goldY + (end - goldY) * f) / end to c
        }
    }
    drawRect(Brush.verticalGradient(*cs.toTypedArray(), startY = 0f, endY = end), size = Size(w, end), alpha = alpha)
    if (glow > 0f) {
        // the sun glow ends inside the drawn area (a radial cut by the rect's bottom edge was a faint step)
        val b = 0.85f + 0.15f * sin(t * 0.7f)
        drawRect(Brush.radialGradient(0f to stops.last().copy(alpha = 0.50f * b * glow), 0.5f to stops[n - 2].copy(alpha = 0.16f * b * glow), 1f to Color.Transparent,
            center = Offset(w * 0.5f, goldY), radius = max(1f, minOf(w * 0.75f, end - goldY))), topLeft = Offset(0f, 0f), size = Size(w, end), alpha = alpha)
    }
}
