package com.deb.pulse.ui.body

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.train.BodyScan
import com.deb.pulse.train.LoadStatus
import com.deb.pulse.train.Region
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.ForceMotion
import com.deb.pulse.ui.fx.fxTime
import com.deb.pulse.ui.screens.heatColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * Body scan figure. A real anatomical body (Écorché, github.com/Charleeh/ecorche, CC BY-SA 4.0, based on
 * BodyParts3D © DBCLS and Z-Anatomy; brain and heart from BodyParts3D), one merged mesh per Pulse [Region].
 *
 * v0.8.3 (see work/app/BODY3D-v0.8.3.md): the live figure is a three.js WebView ([BodyWebView], ui/body/BodyWeb.kt,
 * assets/body/web/). Drag rotates, pinch zooms, tap selects a muscle. The Filament path (BodyGl, v0.8.0–0.8.2) is
 * gone: on a real phone it never showed, and its sticky gl/gl2 "broken" flags kept it off silently.
 * - [Body3DMode.WEB]: always tried first, on every composition. Nothing persisted can switch it off.
 * - [Body3DMode.BAKED]: previews / Robolectric renders, [forceBaked], or when the WebView reports Failed (or isn't
 *   Ready within [BodyAssets.READY_TIMEOUT_MS] of resumed time). Front/back X-ray renders of the same model, baked offline
 *   (work/body3d/xray.py), one luminance mask per region tinted live from [BodyScan] heat, with a small visible reason.
 */
enum class Body3DMode { WEB, BAKED }

object BodyAssets {
    const val MODEL = "body/pulse_body.glb"
    const val CREDIT = "3D anatomy: Écorché (github.com/Charleeh/ecorche), CC BY-SA 4.0, based on BodyParts3D © The Database Center for Life Science (CC BY 4.0) " +
        "and Z-Anatomy by Gauthier Kervyn (CC BY-SA 4.0). Brain and heart: BodyParts3D, © DBCLS, CC BY-SA 2.1 JP. Adapted for Pulse (regions merged, simplified)."
    /** Regions with a mesh / mask (organs: HEAD = brain, HEART; lungs glow from the chest when there is no mesh). */
    val regions = Region.entries
    /** A WebView that hasn't reported Ready by then is treated as failed (baked + reason). */
    const val READY_TIMEOUT_MS = 35_000L

    /** v0.8.3: WEB everywhere except JVM previews / Robolectric. No persisted flag is read here, by design. */
    fun mode(inspection: Boolean, forceBaked: Boolean = false): Body3DMode =
        if (forceBaked || inspection || isRobolectric()) Body3DMode.BAKED else Body3DMode.WEB

    fun isRobolectric() = Build.FINGERPRINT?.contains("robolectric", ignoreCase = true) == true

    // ---- legacy (v0.8.1 gl_* / v0.8.2 gl2_*): kept only so Data check can show what 0.8.2 recorded on the phone.
    // NOTHING reads these for gating any more.
    const val GL_PENDING = "gl2_pending"
    const val GL_BROKEN = "gl2_broken"
    const val GL_OK = "gl2_ok"
    const val GL_REASON = "gl2_reason"
    fun prefs(ctx: Context): android.content.SharedPreferences = ctx.applicationContext.getSharedPreferences("body3d", Context.MODE_PRIVATE)
    /** Called by the crash catcher for 3D-related stacks. Diagnostic only since v0.8.3 (the WebView path ignores it). */
    fun markBroken(ctx: Context, reason: String = "") {
        runCatching {
            val p = prefs(ctx)
            p.edit().putBoolean(GL_BROKEN, true).putString(GL_REASON, reason.ifEmpty { p.getString(GL_REASON, null) ?: "crash" }).commit()
        }
    }
}

/** v0.8.3: what the WebView renderer did last, for Data check / Copy report. */
object BodyRenderDiag {
    private const val STATE = "web_state"
    private const val REASON = "web_reason"
    private const val AT = "web_at"
    private const val WHERE = "web_where"
    private const val READY_EVER = "web_ready_ever"

    fun record(ctx: Context, where: String, state: BodyWebState) {
        runCatching {
            val e = BodyAssets.prefs(ctx).edit()
                .putString(STATE, stateName(state)).putString(WHERE, where).putLong(AT, System.currentTimeMillis())
            when (state) {
                is BodyWebState.Failed -> e.putString(REASON, state.reason)
                is BodyWebState.Ready -> e.putBoolean(READY_EVER, true)
                else -> {}
            }
            e.apply()
        }
    }

    fun stateName(s: BodyWebState): String = when (s) {
        is BodyWebState.Loading -> "Loading"
        is BodyWebState.Ready -> "Ready"
        is BodyWebState.Failed -> "Failed"
    }

    /** WebView provider package + version, or null when there's no WebView (or on the JVM). */
    fun webViewVersion(): String? = runCatching {
        android.webkit.WebView.getCurrentWebViewPackage()?.let { "${it.packageName} ${it.versionName}" }
    }.getOrNull()

    /** Label / value rows for the Data check "3D body" section; [report] = the same rows as text lines. */
    fun rows(ctx: Context): List<Pair<String, String>> {
        val p = BodyAssets.prefs(ctx)
        val state = p.getString(STATE, null)
        val reason = p.getString(REASON, null)
        val at = p.getLong(AT, 0L)
        val readyEver = p.getBoolean(READY_EVER, false)
        val webgl = when {
            state == "Ready" || readyEver && state != "Failed" -> "yes"
            state == "Failed" && reason != null && reason.contains("webgl", ignoreCase = true) -> "no ($reason)"
            readyEver -> "yes (earlier session)"
            else -> "not known yet (open Body scan)"
        }
        val renderer = when (state) {
            null -> "three.js WebView (not opened yet)"
            "Failed" -> "baked still (WebView failed)"
            else -> "three.js WebView"
        }
        val whenStr = if (at > 0) java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault())
            .format(java.time.format.DateTimeFormatter.ofPattern("d MMM HH:mm")) else null
        val legacy = buildList {
            if (p.getBoolean(GL_BROKEN_LEGACY, false)) add("gl2_broken")
            if (p.getBoolean(BodyAssets.GL_PENDING, false)) add("gl2_pending")
            if (p.getBoolean(BodyAssets.GL_OK, false)) add("gl2_ok")
            if (p.getBoolean("gl_broken", false)) add("gl_broken")
            p.getString(BodyAssets.GL_REASON, null)?.let { add("reason=$it") }
        }
        return listOfNotNull(
            "Renderer" to renderer,
            "WebView" to (webViewVersion() ?: "unavailable"),
            "WebGL" to webgl,
            "Last state" to (state?.let { s -> listOfNotNull(s, p.getString(WHERE, null), whenStr).joinToString(" · ") } ?: "none yet"),
            reason?.let { "Last error" to it },
            if (legacy.isNotEmpty()) "Old GL flags (ignored)" to legacy.joinToString(", ") else null,
        )
    }

    fun reportLines(ctx: Context): List<String> = listOf("3D body:") + rows(ctx).map { (k, v) -> "  $k: $v" }

    private const val GL_BROKEN_LEGACY = BodyAssets.GL_BROKEN
}

/** Heat of a region for the figure: muscle load heat, organ state heat; NONE status reads as a cool resting glow. */
fun BodyScan.heatOf(r: Region): Float? = loads[r]?.let { if (it.status == LoadStatus.NONE) null else it.heat } ?: organs[r]?.heat

/** "No data" colour for muscles with status NONE (P.DimGrey, the same grey the Muscles list uses). */
const val NO_DATA_ARGB: Long = 0xFF4A4A50

/** Compose colour → ARGB packed in a Long (0xAARRGGBB, never negative). */
fun Color.argbLong(): Long = toArgb().toLong() and 0xFFFFFFFFL

/**
 * v0.8.3: the scan as [BodyHeat] for the WebView. Every region the scan has gets an entry: muscles with status NONE are
 * level 0 in [NO_DATA_ARGB]; other muscles and organs get their 0..1 heat and the same [heatColor] the chips, rows and
 * legend use. Regions the scan lacks are left out (the renderer shows them at rest).
 */
fun bodyHeatMap(scan: BodyScan): Map<Region, BodyHeat> = buildMap {
    for (r in Region.entries) {
        val l = scan.loads[r]
        val o = scan.organs[r]
        when {
            l != null && l.status == LoadStatus.NONE && o == null -> put(r, BodyHeat(0f, NO_DATA_ARGB, noData = true))
            l != null && l.status != LoadStatus.NONE -> l.heat.coerceIn(0f, 1f).let { h -> put(r, BodyHeat(h, heatColor(h).argbLong())) }
            o != null -> o.heat.coerceIn(0f, 1f).let { h -> put(r, BodyHeat(h, heatColor(h).argbLong())) }
        }
    }
}

/** The three regions worth calling out (hottest muscles first, then organs that need attention). */
fun BodyScan.topRegions(n: Int = 3): List<Region> =
    (loads.values.filter { it.status != LoadStatus.NONE }.sortedByDescending { it.heat }.map { it.region } +
        organs.values.filter { it.heat >= 0.6f }.sortedByDescending { it.heat }.map { it.region }).distinct().take(n)

/**
 * The figure. [interactive] = the Body page (drag / pinch / tap a muscle, [selected] highlighted, [onSelect] with null
 * for a tap on nothing); otherwise the Today card (slow auto-rotate, [onCardClick] takes every touch so the card opens).
 * [resetKey]: bump it to animate the camera back to the front view (PulseBody.resetView, no reload).
 * Falls back to the baked figure with a small reason when the WebView fails or isn't Ready in time.
 */
@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
fun BodyFigure3D(
    scan: BodyScan, modifier: Modifier = Modifier, interactive: Boolean = true, selected: Region? = null,
    onSelect: (Region?) -> Unit = {}, resetKey: Int = 0, forceBaked: Boolean = false, onCardClick: (() -> Unit)? = null,
    onStill: (Boolean) -> Unit = {},
    /** v1.0 (Deb fix 3): the container-transform key this figure sits in ("BODY" on the Today card and the Body
     *  page). While that transform runs, the live WebView is hidden and the baked still (plain Compose drawing, which
     *  follows the morphing rounded clip, the fade and the bottom dissolve) stands in for it. */
    transitionKey: String? = null,
) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val ctx = LocalContext.current
    val inspection = LocalInspectionMode.current
    val mode = remember(forceBaked) { BodyAssets.mode(inspection, forceBaked) }
    var failure by remember { mutableStateOf<String?>(null) }
    // HyperOS kills cached renderer processes and WebView updates restart them: after a failure, retry the live view
    // once when the app comes back to the foreground (a fresh WebView via key(attempt)) before settling on the still.
    var attempt by remember { mutableStateOf(0) }
    val where = if (interactive) "page" else "card"
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    if (mode == Body3DMode.WEB && failure != null && attempt < 1) {
        androidx.compose.runtime.DisposableEffect(owner) {
            val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
                if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME && failure != null && attempt < 1) { attempt++; failure = null }
            }
            // addObserver replays ON_RESUME when already resumed: skip that one, wait for a real return to the app
            var armed = false
            val gate = androidx.lifecycle.LifecycleEventObserver { src, e -> if (armed) obs.onStateChanged(src, e) }
            owner.lifecycle.addObserver(gate); armed = true
            onDispose { owner.lifecycle.removeObserver(gate) }
        }
    }
    val still = mode == Body3DMode.BAKED || failure != null
    LaunchedEffect(still) { onStill(still) }
    if (still) {
        Box(modifier) {
            BodyBakedSelf(scan, Modifier.fillMaxSize(), interactive, selected, resetKey) { onSelect(it) }
            failure?.let { r ->
                Text(if (interactive) "Still image: the 3D view couldn't start ($r)" else "Still image · 3D off",
                    style = ty.small.copy(fontSize = 11.sp, color = tk.textDim(0.5f)), maxLines = if (interactive) 2 else 1,
                    overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp))
            }
            if (onCardClick != null) CardTouch(onCardClick)
        }
        return
    }
    val heat = remember(scan) { bodyHeatMap(scan) }
    var state by remember(attempt) { mutableStateOf<BodyWebState>(BodyWebState.Loading) }
    val loading = state is BodyWebState.Loading
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(loading, attempt) {
        if (!loading) return@LaunchedEffect
        // count only time spent resumed: a backgrounded app pauses the page, which isn't a failure
        var waited = 0L
        while (waited < BodyAssets.READY_TIMEOUT_MS) {
            delay(250)
            if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) waited += 250
        }
        if (state is BodyWebState.Loading) {
            val r = "not ready after ${BodyAssets.READY_TIMEOUT_MS / 1000} s"
            BodyRenderDiag.record(ctx, where, BodyWebState.Failed(r)); failure = r
        }
    }
    val inTransit = BodyTransit.active(transitionKey, com.deb.pulse.ui.screens.LocalSharedScope.current?.isTransitionActive == true)
    Box(modifier) {
        // the still stands in only for a figure that was already live (a page still loading keeps its dots)
        if (inTransit && state is BodyWebState.Ready) BodyBakedSelf(scan, Modifier.fillMaxSize(), false, null, resetKey) {}
        androidx.compose.runtime.key(attempt) { BodyWebView(heat = heat, selected = if (interactive) selected else null, onSelect = { if (interactive) onSelect(it) }, interactive = interactive,
            modifier = Modifier.fillMaxSize(), resetKey = resetKey, hidden = inTransit, onState = { s ->
                state = s
                BodyRenderDiag.record(ctx, where, s)
                if (s is BodyWebState.Failed) failure = s.reason.ifBlank { "WebView error" }
            }) }
        // v1.0 design review #15: a skeleton of the final figure (not a blank violet area) while the model loads.
        AnimatedVisibility(loading, Modifier.matchParentSize(), enter = fadeIn(), exit = fadeOut()) {
            BodySkeleton(Modifier.fillMaxSize(), label = interactive)
        }
        if (onCardClick != null) CardTouch(onCardClick)
    }
}

/** Takes every touch over the card figure (the WebView must not swallow the card's click). */
@Composable
private fun androidx.compose.foundation.layout.BoxScope.CardTouch(onClick: () -> Unit) {
    Box(Modifier.matchParentSize().clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick))
}

/** Baked fallback with its own front/back state (the page no longer has a Front/Back control). */
@Composable
private fun BodyBakedSelf(scan: BodyScan, modifier: Modifier, interactive: Boolean, selected: Region?, resetKey: Int, onSelect: (Region) -> Unit) {
    var back by remember { mutableStateOf(false) }
    LaunchedEffect(resetKey) { back = false }
    BodyBaked(scan, modifier, interactive, back, selected, { back = it }, onSelect)
}

// ------------------------------------------------------------------------------------------------ baked (fallback)

private class Baked(val base: ImageBitmap, val masks: Map<Region, ImageBitmap>, val maskPx: Map<Region, android.graphics.Bitmap>)

private val bakedCache = HashMap<String, Baked?>()

private fun loadBaked(ctx: Context, side: String): Baked? = bakedCache.getOrPut(side) {
    runCatching {
        val am = ctx.assets
        val base = am.open("body/baked/$side/base.webp").use { BitmapFactory.decodeStream(it) } ?: return@runCatching null
        val masks = HashMap<Region, ImageBitmap>(); val px = HashMap<Region, android.graphics.Bitmap>()
        for (r in Region.entries) {
            val b = runCatching { am.open("body/baked/$side/${r.name}.webp").use { BitmapFactory.decodeStream(it) } }.getOrNull() ?: continue
            masks[r] = b.asImageBitmap(); px[r] = b
        }
        Baked(base.asImageBitmap(), masks, px)
    }.getOrNull()
}

@Composable
private fun BodyBaked(scan: BodyScan, modifier: Modifier, interactive: Boolean, back: Boolean, selected: Region?, onBack: (Boolean) -> Unit, onSelect: (Region) -> Unit) {
    val ctx = LocalContext.current
    val front = remember { loadBaked(ctx, "front") }
    val rear = remember { loadBaked(ctx, "back") }
    val reduce = LocalReduceMotion.current
    val flip = remember { Animatable(if (back) 180f else 0f) }
    LaunchedEffect(back, reduce) {
        val target = if (back) 180f else 0f
        if (reduce) flip.snapTo(target) else withContext(ForceMotion) { flip.animateTo(target, spring(dampingRatio = 0.8f, stiffness = 140f)) }
    }
    val t = fxTime()
    var drag by remember { mutableFloatStateOf(0f) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val showBack = flip.value > 90f
    val img = if (showBack) rear else front
    Box(modifier
        .then(if (interactive) Modifier.pointerInput(back) {
            detectTapGestures(
                onDoubleTap = { onBack(!back) },
                onTap = { p -> pick(if (back) rear else front, p, size)?.let(onSelect) },
            )
        }.pointerInput(back) {
            detectDragGestures(onDragEnd = { if (abs(drag) > size.width * 0.18f) onBack(!back); drag = 0f }, onDragCancel = { drag = 0f }) { _, d -> drag += d.x }
        } else Modifier)
    ) {
        Canvas(Modifier.fillMaxSize().graphicsLayer {
            val wobble = if (interactive) (drag / size.width.coerceAtLeast(1)) * 40f else 6f * sin(t.value * 0.35f)
            rotationY = flip.value + wobble + (if (showBack) 180f else 0f) * 0f
            cameraDistance = 18f * density
            scaleX = if (showBack) -1f else 1f
        }) {
            size = IntSize(this.size.width.toInt(), this.size.height.toInt())
            val b = img ?: return@Canvas
            val iw = b.base.width.toFloat(); val ih = b.base.height.toFloat()
            val s = minOf(this.size.width / iw, this.size.height / ih)
            val dw = (iw * s).toInt(); val dh = (ih * s).toInt()
            val off = IntOffset(((this.size.width - dw) / 2).toInt(), ((this.size.height - dh) / 2).toInt())
            val dst = IntSize(dw, dh)
            drawImage(b.base, dstOffset = off, dstSize = dst)
            val pulse = 0.88f + 0.12f * sin(t.value * 1.6f)
            for ((r, m) in b.masks) {
                val h = scan.heatOf(r) ?: continue
                val sel = if (r == selected) 1.35f * pulse else 1f
                val c = heatColor(h)
                // v0.8.1: X-ray first. The baked masks carry a flat ~0.72 silhouette fill under the fresnel rim; painting
                // it for every region turned the body into a solid cyan cut-out with colour over the ribs. Now:
                // - solid heat pass ONLY on muscles with heat > 0.5, ramping from 0 at 0.5 to ≤ 0.55 alpha at 1.0, so
                //   rested/neutral regions never get a fill and the translucent base (skeleton, shell) stays visible;
                // - the additive tint uses the rim only (mask remapped so the flat fill drops out), like the Blender renders.
                if (r.muscle && h > 0.5f) {
                    val a = (((h - 0.5f) / 0.5f).coerceIn(0f, 1f) * 0.55f * if (r == selected) 1.15f else 1f).coerceAtMost(0.55f)
                    drawImage(m, dstOffset = off, dstSize = dst, alpha = a, colorFilter = lumToAlpha(c), blendMode = BlendMode.SrcOver)
                }
                val k = (0.25f + 0.6f * h) * sel
                drawImage(m, dstOffset = off, dstSize = dst, alpha = k.coerceIn(0f, 1f), colorFilter = rimTint(c), blendMode = BlendMode.Plus)
            }
        }
    }
}

/** Paints [c] with the mask's luminance as alpha (greyscale masks have no alpha channel of their own). */
private fun lumToAlpha(c: androidx.compose.ui.graphics.Color) = ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(floatArrayOf(
    0f, 0f, 0f, 0f, c.red * 255f,
    0f, 0f, 0f, 0f, c.green * 255f,
    0f, 0f, 0f, 0f, c.blue * 255f,
    0.2126f, 0.7152f, 0.0722f, 0f, 0f,
)))

/** Tints the mask's rim only: rgb = c * clamp(2.5·lum − 1.5), so the baked ~0.72 silhouette fill contributes ~0.3 and
 *  the bright fresnel rim (≈1) keeps full colour. Keeps the X-ray read instead of a flat filled cut-out. */
private fun rimTint(c: androidx.compose.ui.graphics.Color): ColorFilter {
    val g = floatArrayOf(0.2126f, 0.7152f, 0.0722f)
    fun row(k: Float) = floatArrayOf(2.5f * k * g[0], 2.5f * k * g[1], 2.5f * k * g[2], 0f, -1.5f * k * 255f)
    return ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix(row(c.red) + row(c.green) + row(c.blue) + floatArrayOf(0f, 0f, 0f, 1f, 0f)))
}

/** The region whose mask is brightest under [p] (in the composable's pixels), or null when nothing is there. */
private fun pick(b: Baked?, p: Offset, box: IntSize): Region? {
    b ?: return null
    val iw = b.base.width.toFloat(); val ih = b.base.height.toFloat()
    val s = minOf(box.width / iw, box.height / ih)
    val ox = (box.width - iw * s) / 2; val oy = (box.height - ih * s) / 2
    val x = ((p.x - ox) / s).toInt(); val y = ((p.y - oy) / s).toInt()
    var best: Region? = null; var bv = 40
    for ((r, bm) in b.maskPx) {
        if (x !in 0 until bm.width || y !in 0 until bm.height) continue
        // sample a small cross so thin muscles are still tappable
        var v = 0
        for ((dx, dy) in listOf(0 to 0, 6 to 0, -6 to 0, 0 to 6, 0 to -6)) {
            val xx = (x + dx).coerceIn(0, bm.width - 1); val yy = (y + dy).coerceIn(0, bm.height - 1)
            v = maxOf(v, android.graphics.Color.red(bm.getPixel(xx, yy)))
        }
        if (v > bv) { bv = v; best = r }
    }
    return best
}

internal fun yawOf(t: Float): Float = ((t % (2 * PI.toFloat())) / (2 * PI.toFloat())) * 360f


/** v1.0: whether a body figure's container transform is running (pure; the card and page register under one key). */
object BodyTransit {
    fun active(key: String?, sharedTransitionActive: Boolean, registered: (String) -> Boolean = { com.deb.pulse.ui.screens.ContainerReg.back.containsKey(it) }): Boolean =
        key != null && sharedTransitionActive && registered(key)
}


/**
 * Loading skeleton (design review #15): a neutral silhouette at the figure's final size (glass fill 6 %, a 1.2 s
 * shimmer sweep), plus "Loading body…" on the page. Static under Pulse's Animations switch.
 */
@Composable
fun BodySkeleton(modifier: Modifier = Modifier, label: Boolean = true) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val reduce = com.deb.pulse.ui.LocalReduceMotion.current
    val t = if (reduce) null else androidx.compose.animation.core.rememberInfiniteTransition(label = "skeleton").animateFloat(
        -0.3f, 1.3f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1200, easing = androidx.compose.animation.core.LinearEasing)), label = "sweep")
    val fill = tk.glass.fill(0.06f)
    val shine = tk.glass.shine(0.10f)
    Box(modifier.testTag("body-skeleton")) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize().padding(vertical = 12.dp)) {
            val h = size.height; val u = h / 16f; val cx = size.width / 2
            val p = androidx.compose.ui.graphics.Path().apply {
                addOval(androidx.compose.ui.geometry.Rect(cx - u * 0.9f, 0f, cx + u * 0.9f, u * 2.1f))
                addRoundRect(androidx.compose.ui.geometry.RoundRect(cx - u * 2.1f, u * 2.5f, cx + u * 2.1f, u * 8.2f, u * 0.9f, u * 0.9f))
                for (sx in listOf(-1f, 1f)) {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(cx + sx * u * 2.35f - u * 0.5f, u * 2.7f, cx + sx * u * 2.35f + u * 0.5f, u * 8.6f, u * 0.5f, u * 0.5f))
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(cx + sx * u * 1.05f - u * 0.75f, u * 8.4f, cx + sx * u * 1.05f + u * 0.75f, u * 15.8f, u * 0.7f, u * 0.7f))
                }
            }
            drawPath(p, fill)
            val x = (t?.value ?: 0.5f) * size.width
            drawPath(p, androidx.compose.ui.graphics.Brush.horizontalGradient(
                listOf(androidx.compose.ui.graphics.Color.Transparent, shine, androidx.compose.ui.graphics.Color.Transparent), startX = x - size.width * 0.25f, endX = x + size.width * 0.25f))
        }
        if (label) Text("Loading body…", style = com.deb.pulse.ui.PulseTheme.type.bodyS, modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp))
    }
}
