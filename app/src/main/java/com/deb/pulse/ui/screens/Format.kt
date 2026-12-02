package com.deb.pulse.ui.screens

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.addOutline
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.RecoveryCalculator
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.ui.P
import com.deb.pulse.ui.fx.drawGradientCardHero
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** v0.6: every Today card opens its own page. */
enum class Detail(val title: String) {
    RECOVERY("Recovery"), STRAIN("Strain"), SLEEP("Sleep"), HR("Heart rate"), HRV("Heart rate variability"),
    RHR("Resting heart rate"), SPO2("Blood oxygen"), BREATHING("Breathing rate"), DEBT("Sleep debt"),
    BEDWAKE("Bed & wake"), STEPS("Steps"), DRIVERS("Recovery drivers"),
}

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalAnimScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** Shared-element bounds between a home tile and its detail header (no-op if scopes absent). */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.shared(key: String): Modifier {
    val s = LocalSharedScope.current ?: return this
    val a = LocalAnimScope.current ?: return this
    return with(s) { this@shared.sharedBounds(rememberSharedContentState(key), animatedVisibilityScope = a) }
}

/**
 * Container transform, card side: the Today card shares bounds with its detail page under [key]. The card's own
 * content is scaled with the travelling box and fades out quickly on top of the page's skin, so the first frames
 * show the card itself growing.
 *
 * v0.8 (video-critique-v070 T1-T4): the page side is [DetailContainer]; it no longer scales a full-size page into
 * the card (which showed a clipped, shrunken slice of the page inside the card for the first ~200 ms).
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.container(key: String, palette: com.deb.pulse.ui.fx.Atmos? = null, detail: Boolean = false): Modifier {
    val s = LocalSharedScope.current ?: return this
    val a = LocalAnimScope.current ?: return this
    val reduce = com.deb.pulse.ui.LocalReduceMotion.current
    val k = if (reduce) 0 else 1
    val clip = androidx.compose.runtime.remember(key) { SlotClip(key, com.deb.pulse.ui.fx.Squircle, card = true) }
    return with(s) {
        this@container
            // the card's resting slot (Today at rest), so the returning box can be clipped to it (see [SlotClip])
            .recordSlot(key, this)
            .sharedBounds(
            rememberSharedContentState("card-$key"), animatedVisibilityScope = a,
            // v0.8.2 fade-through: on Back the card content stays hidden until the page content has gone and the box
            // is back under 35 % of the way (alpha driven by the box's progress in the layer below), no time fade.
            enter = androidx.compose.animation.EnterTransition.None,
            // Open: the card's content is gone by 50 ms, before the page content starts (no double exposure).
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(50 * k, easing = androidx.compose.animation.core.LinearEasing)),
            boundsTransform = { _, _ -> containerSpring(reduce) },
            // v0.8.2: never scaled above 1.0 (no giant ghost labels), anchored top-left inside the travelling box.
            resizeMode = SharedTransitionScope.ResizeMode.ScaleToBounds(androidx.compose.ui.layout.ContentScale.Inside, androidx.compose.ui.Alignment.TopStart),
            clipInOverlayDuringTransition = clip,
            zIndexInOverlay = 2f,
        )
            .graphicsLayer { alpha = ContainerReg.cardAlpha(key) }
    }
}

/**
 * v0.8.2 transform state shared between the Today card and its page: the box's progress (0 card … 1 page) and
 * direction while the page is composed, and each card's resting slot in root coordinates.
 */
object ContainerReg {
    val progress = androidx.compose.runtime.mutableStateMapOf<String, Float>()
    val back = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()
    val slots = HashMap<String, androidx.compose.ui.geometry.Rect>()
    /** v1.0: count progress from the card's real height (tall cards); false = the old fixed 140 dp (renders only). */
    @Volatile var fitCardHeight = true
    /** Card content alpha: v0.8.3 on Back it comes in from 50 % of the way (full by 30 %), overlapping the page
     *  content's exit (gone at 40 %) so the box is never an empty slab (CRITIC-anim-v3 R1). */
    fun cardAlpha(key: String): Float {
        if (back[key] != true) return 1f
        val p = progress[key] ?: return 1f
        val x = ((0.50f - p) / 0.2f).coerceIn(0f, 1f); return x * x * (3 - 2 * x)
    }
    /** v0.8.3 (R3): the card's unit next to a shared numeral stays hidden on Back until the numeral has landed
     *  (progress < 0.05), then fades in, so the travelling number never runs over a static "BPM". */
    fun unitAlpha(key: String): Float {
        if (back[key] != true) return 1f
        val p = progress[key] ?: return 1f
        val x = ((0.05f - p) / 0.04f).coerceIn(0f, 1f); return x * x * (3 - 2 * x)
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
private fun Modifier.recordSlot(key: String, s: SharedTransitionScope): Modifier =
    this.onGloballyPositioned { c ->
        if (!s.isTransitionActive) {
            val o = c.positionInRoot()
            ContainerReg.slots[key] = androidx.compose.ui.geometry.Rect(o.x, o.y, o.x + c.size.width, o.y + c.size.height)
        }
    }

/**
 * v0.8.2 overlay clip for the travelling box and card: the shape at the box's bounds, and on Back, once the box is
 * under 40 % of the way, also the card's resting slot plus a margin that tightens to 8 dp, so the returning box never
 * lies over the neighbouring tiles while the spring settles.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
class SlotClip(private val key: String, private val shape: androidx.compose.ui.graphics.Shape, private val card: Boolean = false) : SharedTransitionScope.OverlayClip {
    private val path = androidx.compose.ui.graphics.Path()
    override fun getClipPath(sharedContentState: SharedTransitionScope.SharedContentState, bounds: androidx.compose.ui.geometry.Rect,
                             layoutDirection: androidx.compose.ui.unit.LayoutDirection, density: androidx.compose.ui.unit.Density): androidx.compose.ui.graphics.Path? {
        path.reset()
        path.addOutline(shape.createOutline(bounds.size, layoutDirection, density))
        path.translate(bounds.topLeft)
        val slot = ContainerReg.slots[key]; val p = ContainerReg.progress[key] ?: 1f
        // v0.8.3 (R2): the margin is at most 8 + q³·24 dp (32 dp at 0.4 → 8 dp at rest) for the box and the card's own
        // content alike; Bed & wake's sunset is held to its slot + 8 dp for the whole Back. (An exact-slot card clip,
        // tried first, cut the card content away while the box still sat above its slot: Steps / Sleep back 100 ms.)
        // v0.8.4 (CRITIC-anim-v4 N1/N3/N4): the card's own content is clipped to the moving box only (never the
        // slot), so it translates with the box instead of being windowed; Bed & wake uses the same p < 0.4 slot
        // clip as the other cards; the box's bottom is capped at slot + 8 dp once p < 0.4 (Steps slab).
        if (card) return path
        if (ContainerReg.back[key] == true && slot != null && p < 0.4f) {
            val q = (p / 0.4f).coerceIn(0f, 1f)
            val pad = with(density) { 8.dp.toPx() + q * q * q * 24.dp.toPx() }
            val cap = with(density) { 8.dp.toPx() }
            val inf = slot.inflate(pad)
            val r = androidx.compose.ui.geometry.Rect(inf.left, inf.top, inf.right, minOf(inf.bottom, slot.bottom + cap)).intersect(bounds)
            if (r.width <= 0f || r.height <= 0f) return path
            val sp = androidx.compose.ui.graphics.Path().apply {
                addRoundRect(androidx.compose.ui.geometry.RoundRect(r, androidx.compose.ui.geometry.CornerRadius(with(density) { 26.dp.toPx() })))
            }
            return androidx.compose.ui.graphics.Path.combine(androidx.compose.ui.graphics.PathOperation.Intersect, path, sp)
        }
        return path
    }
}

/**
 * v0.8.1 shared hero numeral: the card's main value and the page hero's value share bounds (Compose
 * SharedTransitionLayout.sharedBounds, animation 1.9 via BOM 2025.10.01), so the number itself travels and scales
 * from the card into the hero (and back) on the container's spring, cross-fading between the two typesettings,
 * instead of two copies of it fading in and out at different places. Only cards whose value is the page's value.
 */
val SharedNumeral = setOf(Detail.RECOVERY, Detail.STRAIN, Detail.HR, Detail.HRV, Detail.RHR, Detail.SPO2, Detail.BREATHING, Detail.BEDWAKE, Detail.STEPS)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedNum(det: Detail, part: String = "num"): Modifier {
    if (det !in SharedNumeral) return this
    val s = LocalSharedScope.current ?: return this
    val a = LocalAnimScope.current ?: return this
    val reduce = com.deb.pulse.ui.LocalReduceMotion.current
    val k = if (reduce) 0 else 1
    return with(s) {
        this@sharedNum.sharedBounds(
            rememberSharedContentState("$part-${det.name}"), animatedVisibilityScope = a,
            // v0.8.3 (R4): the numeral is opaque for the whole transit: the incoming typesetting is full by 60 ms
            // while the outgoing one holds at full until then and drops out over 40 ms (sum of alphas never < 1).
            // Units (Recovery's "%") keep the plain cross-fade: their two typesettings differ, so holding both
            // opaque drew a doubled "%%" on open 66 ms (v0.8.3 render r93).
            enter = if (part == "num") androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(60 * k, easing = androidx.compose.animation.core.LinearEasing))
                else androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(150 * k, delayMillis = 30 * k)),
            exit = if (part == "num") androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(40 * k, delayMillis = 60 * k, easing = androidx.compose.animation.core.LinearEasing))
                else androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120 * k)),
            boundsTransform = { _, _ -> containerSpring(reduce) },
            resizeMode = SharedTransitionScope.ResizeMode.ScaleToBounds(androidx.compose.ui.layout.ContentScale.Fit, androidx.compose.ui.Alignment.BottomStart),
            zIndexInOverlay = 3f,
        )
    }
}

/**
 * v0.8.1: one spring drives the box's bounds, and from them its corner radius, the page content's scale and the
 * hero background's fade (all derived from the travelling size), both ways. dampingRatio 0.85, medium-low stiffness.
 */
fun containerSpring(reduce: Boolean): androidx.compose.animation.core.FiniteAnimationSpec<androidx.compose.ui.geometry.Rect> =
    if (reduce) androidx.compose.animation.core.snap() else androidx.compose.animation.core.spring(dampingRatio = 0.85f,
        stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow,
        visibilityThreshold = androidx.compose.ui.geometry.Rect(0.5f, 0.5f, 0.5f, 0.5f))

/**
 * The page's final (full-screen) size, captured before the shared bounds shrink the constraints, the hero's
 * measured height, and [progress]: how far the travelling box is from card size (0) to page size (1). The hero
 * reads [progress] in its draw phase to fade its own background in over the matching container skin.
 */
class ContainerInfo {
    var w = 0; var h = 0; var heroH = 0
    private val mb = androidx.compose.runtime.mutableFloatStateOf(-1f)
    var maskBottom: Float get() = mb.floatValue; set(v) { if (mb.floatValue != v) mb.floatValue = v }
    var maskFeather = 0f
    val progress = androidx.compose.runtime.mutableFloatStateOf(1f)
    /** v0.8.2: the hero background's alpha (from progress 0.15, held back while the scaled hero is narrower than the box). */
    val heroAlpha = androidx.compose.runtime.mutableFloatStateOf(1f)
}
val LocalContainer = compositionLocalOf<ContainerInfo?> { null }

/** v1.0: the height progress counts from. Only the Body card (the one tall card) uses its recorded slot height; every
 *  other card keeps the 140 dp its tuned timings and fades were measured against. */
internal val FitHeightCards = setOf("BODY", "RECOVERY") // v1.1.1 (ui): the Recovery hero (~240 dp) starts at its real height too

/**
 * v1.1.1 (ui): cards that sit on the hero's sky instead of a glass tile (the Recovery hero). At card size their
 * container skin is see-through, so the box never shows as a dark rounded slab cut into the sky (Deb's video
 * 30 Oct, refs/recovery-tap-clip.jpg); the page skin comes in as the box grows ([heroSkinAlpha]).
 */
internal val SkyCards = setOf("RECOVERY")
internal fun heroSkinAlpha(key: String, g: Float): Float = if (key !in SkyCards) 1f else smooth01((g - 0.02f) / 0.26f)
internal fun cardBasePx(key: String, minPx: Float): Float =
    if (!ContainerReg.fitCardHeight || key !in FitHeightCards) minPx else maxOf(minPx, ContainerReg.slots[key]?.height ?: 0f)

/** How far the travelling box is from card size (0) to page size (1), from its current height. */
private fun grow(cs: ContainerInfo, height: Float, cardPx: Float): Float =
    if (cs.h <= 0) 1f else ((height - cardPx) / (cs.h - cardPx)).coerceIn(0f, 1f)

private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun smooth01(v: Float): Float { val x = v.coerceIn(0f, 1f); return x * x * (3 - 2 * x) }

/**
 * Container transform, page side (v0.8.1).
 * - The box is remeasured to the travelling bounds and only draws the skin; the page content inside is measured
 *   once at the final screen size (no reflow) and uniformly scaled to fit the box (width, and the hero's height
 *   while the box is shorter than it), so no frame clips a line of text sideways or through the hero numeral.
 * - Cross-fade, no empty frame: the card's content fades out over 0–120 ms while the page content fades and slides
 *   in from 40 ms (linear-out-slow-in, 170 ms). Back mirrors it: page out 0–120 ms, card back in from 40 ms.
 * - The skin is the tapped card's look at card size and morphs into the hero as the box grows: Bed & wake's sunset
 *   keeps its exact stops and grows the same feathered horizon tail as the hero; a glass card's bottom glow rises
 *   into the hero's atmosphere and fades to black at the hero's bottom. The hero's own background fades in on top
 *   only once the box is nearly full size (progress ≥ 0.78), so a scaled-down hero never draws a box inside the box.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun DetailContainer(key: String, palette0: com.deb.pulse.ui.fx.Atmos?, modifier: Modifier = Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    // v1.3.8: the static v0.9 teal Recovery palette becomes the Pulse preset's purple (identity for every other preset)
    val palette = palette0?.let { com.deb.pulse.ui.theme.Presets.mapStatic(tk, it) }
    val s = LocalSharedScope.current
    val a = LocalAnimScope.current
    val reduce = com.deb.pulse.ui.LocalReduceMotion.current
    val cs = androidx.compose.runtime.remember { ContainerInfo() }
    val density = androidx.compose.ui.platform.LocalDensity.current
    // v1.0 (Deb fix 3): progress 0 = the tapped card's real height when it is taller than the 140 dp the timings were
    // tuned on (Body scan is ~270 dp): with 140 dp the Body box started at g ≈ 0.17, so its corners were already
    // sharper than the card's and the hero palette / fades began before the box had moved.
    val cardPx = cardBasePx(key, with(density) { 140.dp.toPx() })
    val heroFallbackPx = with(density) { 340.dp.toPx() }
    val tailPx = with(density) { com.deb.pulse.ui.fx.HeroTail.toPx() }
    val cornerPx = with(density) { 26.dp.toPx() }
    val slidePx = with(density) { 14.dp.toPx() }
    val featherPx = with(density) { (if (key == "STRAIN") 48 else 24).dp.toPx() }
    val k = if (reduce) 0 else 1
    val fade = a?.transition?.let { tr ->
        tr.animateFloat(transitionSpec = {
            if (targetState == androidx.compose.animation.EnterExitState.Visible)
                androidx.compose.animation.core.tween(160 * k, delayMillis = 50 * k, easing = androidx.compose.animation.core.LinearOutSlowInEasing)
            else androidx.compose.animation.core.tween(60 * k, easing = androidx.compose.animation.core.LinearEasing)
        }, label = "page-content") { st -> if (st == androidx.compose.animation.EnterExitState.Visible) 1f else 0f }
    }
    // v0.8.2: direction + progress published for the card side (fade-through gate and slot clip).
    val exiting = a?.transition?.targetState == androidx.compose.animation.EnterExitState.PostExit
    androidx.compose.runtime.SideEffect { ContainerReg.back[key] = exiting }
    androidx.compose.runtime.DisposableEffect(key) { onDispose { ContainerReg.back.remove(key); ContainerReg.progress.remove(key) } }
    val shape = androidx.compose.runtime.remember {
        androidx.compose.foundation.shape.GenericShape { size, _ ->
            val r = cornerPx * (1f - grow(cs, size.height, cardPx))
            addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, androidx.compose.ui.geometry.CornerRadius(r)))
        }
    }
    val shared = if (s != null && a != null) with(s) {
        Modifier.sharedBounds(
            rememberSharedContentState("card-$key"), animatedVisibilityScope = a,
            enter = androidx.compose.animation.EnterTransition.None,
            // v0.8.1: on Back the skin starts dissolving at 80 ms (was 160), so the returning card never sits in a
            // taller opaque slab; the screen underneath shows through as the box closes on the card.
            exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140 * k, delayMillis = 80 * k)),
            boundsTransform = { _, _ -> containerSpring(reduce) },
            resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            clipInOverlayDuringTransition = androidx.compose.runtime.remember(key) { SlotClip(key, shape) },
            zIndexInOverlay = 1f,
        )
    } else Modifier
    androidx.compose.runtime.CompositionLocalProvider(LocalContainer provides cs) {
    androidx.compose.foundation.layout.Box(
        modifier
            .layout { m, c -> if (c.hasBoundedHeight && c.hasBoundedWidth) { cs.w = c.maxWidth; cs.h = c.maxHeight }; val pl = m.measure(c); layout(pl.width, pl.height) { pl.place(0, 0) } }
            .then(shared)
            .drawWithCache {
                val g = grow(cs, size.height, cardPx)
                val stops = tk.atmos.gradientStops(palette)
                val heroH = if (cs.heroH > 0) cs.heroH.toFloat() else heroFallbackPx
                onDrawBehind {
                    // v1.1.1 (ui): a sky card's skin fades in with the box (transparent at card size)
                    val skinA = heroSkinAlpha(key, g)
                    if (skinA <= 0.001f) return@onDrawBehind
                    val skinLayer = skinA < 0.999f
                    if (skinLayer) drawContext.canvas.saveLayer(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height),
                        androidx.compose.ui.graphics.Paint().apply { alpha = skinA })
                    drawRect(tk.surface.page)
                    // v0.8.4 (N3): the sunset skin never paints past the box (no dark band under Bed & wake on Back).
                    if (stops != null) clipRect(0f, 0f, size.width, size.height) {
                        val gold = lerpF(size.height, heroH * com.deb.pulse.ui.fx.HeroGold, g).coerceAtMost(size.height)
                        val tail = lerpF(size.height, heroH + tailPx, g).coerceAtMost(size.height)
                        drawGradientCardHero(stops, 2.4f, gold, tail, glow = g, bg = tk.surface.fade, emberTone = tk.atmos.ember)
                    }
                    if (stops != null) Unit
                    else if (palette != null) {
                        val w = size.width; val h = size.height
                        // v0.8.3 (R1): on Back the palette runs down the whole box until the box is near page size,
                        // so the page's black body never shows as a dark slab inside the returning box.
                        val band = if (exiting) lerpF(h, lerpF(h, heroH, g), smooth01((g - 0.6f) / 0.3f)) else lerpF(h, heroH, g)
                        // Glass card at card size: near-black fill with the palette glow rising from the bottom edge…
                        val cy = h * 1.12f + (band * 0.55f - h * 1.12f) * g
                        val r = maxOf(w * 0.75f, h * 0.9f) + (w * 0.95f - maxOf(w * 0.75f, h * 0.9f)) * g
                        val kk = 0.42f + 0.48f * g
                        drawRect(tk.text.primary.copy(alpha = 0.055f * (1f - g)))
                        drawRect(androidx.compose.ui.graphics.Brush.radialGradient(
                            0f to palette.mid.copy(alpha = 0.85f * kk), 0.45f to palette.deep.copy(alpha = 0.55f * kk), 1f to Color.Transparent,
                            center = androidx.compose.ui.geometry.Offset(w * 0.5f, cy), radius = r))
                        // …that becomes the hero's atmosphere (the hero's shader fades in on top near full size)…
                        drawRect(androidx.compose.ui.graphics.Brush.radialGradient(0f to palette.hi.copy(alpha = 0.40f * kk), 1f to Color.Transparent,
                            center = androidx.compose.ui.geometry.Offset(w * (0.04f + 0.42f * g), cy - h * 0.1f * (1f - g)), radius = w * (0.42f + 0.2f * g)))
                        // …and, like the hero, fades to black over its lower half (so the two match where they meet).
                        // v0.8.2: from progress 0.15 the skin grows the hero's atmosphere itself (palette blobs in the
                        // upper box), so frames 02–03 are never a flat grey box while the page content arrives.
                        val e = smooth01((g - 0.15f) / 0.35f)
                        if (e > 0f) {
                            val top = band.coerceAtMost(h)
                            drawRect(androidx.compose.ui.graphics.Brush.radialGradient(
                                0f to palette.mid.copy(alpha = 0.75f * e), 0.55f to palette.deep.copy(alpha = 0.32f * e), 1f to Color.Transparent,
                                center = androidx.compose.ui.geometry.Offset(w * 0.24f, top * 0.55f), radius = maxOf(w * 0.62f, top * 0.5f)))
                            drawRect(androidx.compose.ui.graphics.Brush.radialGradient(
                                0f to palette.mid.copy(alpha = 0.6f * e), 1f to Color.Transparent,
                                center = androidx.compose.ui.geometry.Offset(w * 0.82f, top * 0.48f), radius = maxOf(w * 0.55f, top * 0.45f)))
                            drawRect(androidx.compose.ui.graphics.Brush.radialGradient(
                                0f to palette.hi.copy(alpha = 0.55f * e), 1f to Color.Transparent,
                                center = androidx.compose.ui.geometry.Offset(w * 0.48f, top * 0.38f), radius = maxOf(w * 0.5f, top * 0.42f)))
                        }
                        if (g > 0f) drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(
                            0f to Color.Transparent, 0.5f to Color.Transparent, 1f to tk.surface.page, startY = 0f, endY = band), alpha = g)
                        if (g > 0f && band < h) drawRect(tk.surface.page, topLeft = androidx.compose.ui.geometry.Offset(0f, band), alpha = g)
                    }
                    if (skinLayer) drawContext.canvas.restore()
                }
            },
    ) {
        androidx.compose.foundation.layout.Box(
            Modifier
                .layout { m, c ->
                    val fixed = if (cs.w > 0 && cs.h > 0) androidx.compose.ui.unit.Constraints.fixed(cs.w, cs.h) else c
                    val pl = m.measure(fixed)
                    val bw = c.maxWidth.toFloat(); val bh = c.maxHeight.toFloat()
                    val gp = grow(cs, bh, cardPx)
                    cs.progress.floatValue = gp
                    if (s != null && s.isTransitionActive) ContainerReg.progress[key] = gp
                    val heroH = if (cs.heroH > 0) cs.heroH.toFloat() else heroFallbackPx
                    val sc = if (cs.w <= 0) 1f else minOf(1f, bw / cs.w, bh / heroH).coerceAtLeast(0.2f)
                    // v0.8.2: the hero's own atmosphere arrives from progress 0.15 (the skin carries the palette
                    // underneath), held back only while the scaled hero is narrower than the box (no box in the box).
                    val cover = if (cs.w <= 0 || bw <= 0f) 1f else (sc * cs.w / bw).coerceIn(0f, 1f)
                    cs.heroAlpha.floatValue = com.deb.pulse.ui.fx.heroFade(gp) * smooth01((cover - 0.82f) / 0.15f)
                    // While the box is smaller than the page, its bottom edge dissolves the content over ~24 dp
                    // instead of cutting a line of text in half (content coordinates: divide by the scale).
                    cs.maskBottom = if (bh < cs.h - 0.5f) bh / sc else -1f
                    cs.maskFeather = featherPx / sc
                    layout(c.maxWidth, c.maxHeight) {
                        pl.placeWithLayer(0, 0) {
                            transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                            scaleX = sc; scaleY = sc
                            // Back: the page content is out first, and gone before the box is under 45 % (the card
                            // content only returns under 35 %), so the two never share a frame at mid alpha.
                            // v0.8.3 (R1): on Back the page content follows the box only (no 60 ms time fade):
                            // full above 0.60, gone at 0.40, overlapping the card content coming in from 0.50.
                            val f = if (exiting) smooth01((cs.progress.floatValue - 0.40f) / 0.20f) else (fade?.value ?: 1f)
                            alpha = f; translationY = (1f - f) * slidePx * sc
                            compositingStrategy = if (cs.maskBottom > 0f) androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                                else androidx.compose.ui.graphics.CompositingStrategy.Auto
                        }
                    }
                }
                .drawWithContent {
                    drawContent()
                    val mb = cs.maskBottom
                    if (mb > 0f) {
                        val top = (mb - cs.maskFeather).coerceAtLeast(0f)
                        drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Black, 1f to Color.Transparent, startY = top, endY = mb),
                            topLeft = androidx.compose.ui.geometry.Offset(0f, top), size = androidx.compose.ui.geometry.Size(size.width, size.height - top),
                            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                    }
                },
            content = content,
        )
    }
    }
}

data class Status(val text: String, val color: Color)

fun recoveryColor(score: Int?): Color = when {
    score == null -> P.Grey
    else -> when (RecoveryCalculator.band(score)) {
        RecoveryCalculator.Band.GREEN -> P.Green
        RecoveryCalculator.Band.YELLOW -> P.Yellow
        RecoveryCalculator.Band.RED -> P.Red
    }
}

fun recoveryStatus(d: DailyScore?): Status = when {
    d == null -> Status("NO DATA", P.Grey)
    d.recovery.status == RecoveryStatus.CALIBRATING -> Status(com.deb.pulse.score.RecoveryLabels.calibrating(d.recovery.baselineDays), P.Grey) // v1.0.1 "Calibrating · day X of 4"
    d.recovery.status == RecoveryStatus.NO_DATA -> Status("NO DATA", P.Grey)
    d.recovery.score!! >= 67 -> Status("OPTIMAL", P.Green)
    d.recovery.score >= 34 -> Status("FAIR", P.Yellow)
    else -> Status("LOW", P.Red)
}

fun strainStatus(s: Double?): Status = when {
    s == null -> Status("NO DATA", P.Grey)
    s < 10 -> Status("LIGHT", P.Cyan)
    s < 14 -> Status("MODERATE", P.Teal)
    s < 18 -> Status("HIGH", P.Orange)
    else -> Status("ALL OUT", P.Red)
}

fun sleepColor(score: Int?): Color = when {
    score == null -> P.Grey
    score >= 85 -> P.Purple
    score >= 70 -> P.Blue
    else -> P.Red
}

fun sleepStatus(score: Int?): Status = when {
    score == null -> Status("NO DATA", P.Grey)
    score >= 85 -> Status("OPTIMAL", P.Purple)
    score >= 70 -> Status("SUFFICIENT", P.Blue)
    else -> Status("POOR", P.Red)
}

fun hrvStatus(d: DailyScore?): Status {
    val v = d?.hrvRmssd ?: return Status("NOT SHARED", P.Grey)
    val lo = d.recovery.hrvBaselineLow; val hi = d.recovery.hrvBaselineHigh
    return when {
        lo == null || hi == null -> Status("CALIBRATING", P.Grey)
        v > hi -> Status("RISING", P.Purple)
        v < lo -> Status("FALLING", P.Orange)
        else -> Status("STABLE", P.Teal)
    }
}

fun rhrStatus(d: DailyScore?): Status {
    val v = d?.restingHr ?: return Status("NO DATA", P.Grey)
    val m = d.recovery.rhrBaselineMean ?: return Status(if (d.restingHrEstimated) "ESTIMATED" else "CALIBRATING", P.Grey)
    return when {
        v - m > 3 -> Status("ELEVATED", P.Red)
        v - m < -2 -> Status("LOW", P.Green)
        else -> Status("NORMAL", P.Teal)
    }
}

fun spo2Status(v: Double?): Status = when {
    v == null -> Status("NOT SHARED", P.Grey)
    v >= 95 -> Status("NORMAL", P.Green)
    v >= 90 -> Status("LOW", P.Yellow)
    else -> Status("VERY LOW", P.Red)
}

private val hm = DateTimeFormatter.ofPattern("HH:mm")
fun clock(t: Instant?): String = t?.atZone(ZoneId.systemDefault())?.format(hm) ?: "--:--"
val shortDate: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM")
val dayHeader: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM")

fun fmt1(v: Double) = "%.1f".format(v)
fun fmt0(v: Double) = "%.0f".format(v)

/**
 * v0.7 single source of truth: the one headline value per metric per day. The Today card, its detail page (hero,
 * trend, baseline) and the AI coach summary all read it, so they can't disagree. Values ≤ 0 count as missing.
 */
fun todayValue(det: Detail, d: DailyScore?): Double? {
    if (d == null) return null
    fun Double?.pos() = this?.takeIf { it > 0 && !it.isNaN() }
    return when (det) {
        Detail.RECOVERY, Detail.DRIVERS -> d.recovery.score?.toDouble()
        Detail.STRAIN -> d.strain.strain
        Detail.SLEEP -> d.sleep.score?.toDouble()
        Detail.HR -> (d.strain.maxHr.pos() ?: d.hrDayMax.pos())
        Detail.HRV -> d.hrvRmssd.pos()
        Detail.RHR -> d.restingHr.pos()
        Detail.SPO2 -> d.spo2.pos()
        Detail.BREATHING -> d.respRate.pos()
        Detail.DEBT -> d.sleep.takeIf { it.inBedMin > 0 }?.debtMin?.div(60)
        Detail.BEDWAKE -> d.sleep.wake?.atZone(ZoneId.systemDefault())?.let { it.hour * 60.0 + it.minute }
        Detail.STEPS -> d.steps?.takeIf { it > 0 }?.toDouble()
    }
}

/**
 * v0.7 transition palette: the one [com.deb.pulse.ui.fx.Atmos] of each metric. The Today card glows in it, the
 * route carries its name ("detail:STRAIN@Strain"), and the detail page's hero and the shared container draw exactly
 * it, so a card never opens into a different shade.
 */
fun paletteOf(det: Detail, d: DailyScore?): com.deb.pulse.ui.fx.Atmos = com.deb.pulse.ui.fx.Atmo.byName(paletteName(det, d))

fun paletteName(det: Detail, d: DailyScore?): String = when (det) {
    Detail.RECOVERY, Detail.DRIVERS -> com.deb.pulse.ui.fx.Atmo.recoveryName(d?.recovery?.score)
    Detail.STRAIN -> "Strain"
    Detail.SLEEP, Detail.DEBT -> "Sleep"
    Detail.HR -> "RecoveryLow"
    Detail.HRV -> "Dusk"
    Detail.RHR -> "Recovery"
    Detail.SPO2, Detail.BREATHING -> "Rest"
    Detail.BEDWAKE -> "SunsetCard"
    Detail.STEPS -> "Train"
}

/** Route for a detail page with the palette of the card that opened it. */
object DetailRoute {
    fun encode(det: Detail, palette: String) = "detail:${det.name}@$palette"
    fun decode(r: String): Pair<Detail, String?>? {
        if (!r.startsWith("detail:")) return null
        val body = r.removePrefix("detail:")
        val det = runCatching { Detail.valueOf(body.substringBefore('@')) }.getOrNull() ?: return null
        return det to body.substringAfter('@', "").ifEmpty { null }
    }
}
