package com.deb.pulse.ui.theme

import android.app.Activity
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import android.view.PixelCopy
import android.view.ViewGroup
import android.widget.ImageView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.components.ForceMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * v1.1 (shell) theme picker motion (Deb: "themes just pop in"). Everything here plays at HyperOS animator scale 0
 * (Compose motion runs in [ForceMotion]; the crossfade drives its own Choreographer frames, which no scale touches),
 * and turns off with Pulse's own Animations switch.
 *
 * - [ForcedExpand]: the theme grid opens and closes as a springy expand (height follows a spring, content fades).
 * - [staggerReveal]: each tile rises in 45 ms after the previous one.
 * - [ThemeCrossfade]: a theme change takes one screenshot of the window, lays it over the app, switches the theme
 *   instantly underneath ([ThemeSwitch]) and fades the screenshot out, so the whole screen crossfades old → new with
 *   no mid-way flash (fonts, EVA frames and light/dark used to flip at the half-way point of the token blend).
 */
object ThemeReveal {
    const val STAGGER_MS = 45L
    const val CROSSFADE_MS = 380L
    /** Frames the screenshot stays fully opaque while the new theme draws its first frame underneath. */
    const val HOLD_FRAMES = 3

    /** Crossfade alpha of the old-theme overlay at [ms] since the fade began (ease-out cubic). */
    fun overlayAlpha(ms: Long): Float {
        val t = (ms.toFloat() / CROSSFADE_MS).coerceIn(0f, 1f)
        val e = 1f - (1f - t) * (1f - t) * (1f - t)
        return 1f - e
    }

    fun staggerDelay(index: Int): Long = (index.coerceAtLeast(0) * STAGGER_MS).coerceAtMost(8 * STAGGER_MS)
}

/** One-shot "snap the next theme change" request, read by PulseTheme's token animation (Theme.kt). */
object ThemeSwitch {
    @Volatile private var requestedAt = 0L
    fun requestSnap(now: Long = System.currentTimeMillis()) { requestedAt = now }
    /** True once if a snap was requested in the last second. */
    fun consumeSnap(now: Long = System.currentTimeMillis()): Boolean {
        val ok = requestedAt != 0L && now - requestedAt < 1_000L
        requestedAt = 0L
        return ok
    }
}

/** Springy expand / collapse that ignores the system animator scale. Content stays composed only while visible. */
@Composable
fun ForcedExpand(open: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val reduce = LocalReduceMotion.current
    val p = remember { Animatable(if (open) 1f else 0f) }
    LaunchedEffect(open, reduce) {
        val t = if (open) 1f else 0f
        if (reduce) p.snapTo(t)
        else withContext(ForceMotion) { p.animateTo(t, spring(dampingRatio = if (open) 0.82f else 1f, stiffness = if (open) 260f else 520f)) }
    }
    if (!open && p.value <= 0.001f) return
    Box(modifier.clipToBounds().layout { m, c ->
        val pl = m.measure(c.copy(minHeight = 0, maxHeight = androidx.compose.ui.unit.Constraints.Infinity))
        val h = (pl.height * p.value.coerceIn(0f, 1.04f)).roundToInt().coerceAtLeast(0)
        layout(pl.width, h) { pl.placeRelative(0, 0) }
    }.graphicsLayer { alpha = (p.value * 1.6f - 0.25f).coerceIn(0f, 1f) }) { content() }
}

/** Tile entrance: fade + rise + slight scale, [index] × 45 ms after the container appears. */
@Composable
fun Modifier.staggerReveal(index: Int): Modifier {
    val reduce = LocalReduceMotion.current
    val a = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(reduce) {
        if (reduce) { a.snapTo(1f); return@LaunchedEffect }
        withContext(ForceMotion) {
            delay(60 + ThemeReveal.staggerDelay(index))
            a.animateTo(1f, spring(dampingRatio = 0.72f, stiffness = 300f))
        }
    }
    return this.graphicsLayer {
        val v = a.value
        alpha = v.coerceIn(0f, 1f)
        translationY = (1f - v) * 18.dp.toPx()
        val s = 0.94f + 0.06f * v
        scaleX = s; scaleY = s
    }
}

/** Whole-window crossfade for a theme change (see [ThemeReveal]). Falls back to the plain token blend on failure. */
object ThemeCrossfade {
    fun run(activity: Activity?, reduce: Boolean, change: () -> Unit) {
        if (reduce || activity == null || Build.VERSION.SDK_INT < 26) { change(); return }
        val window = activity.window ?: run { change(); return }
        val decor = window.decorView as? ViewGroup ?: run { change(); return }
        val w = decor.width; val h = decor.height
        if (w <= 0 || h <= 0) { change(); return }
        val bmp = runCatching { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) }.getOrNull() ?: run { change(); return }
        try {
            PixelCopy.request(window, bmp, { res ->
                if (res != PixelCopy.SUCCESS || activity.isFinishing) { bmp.recycle(); change(); return@request }
                val iv = ImageView(activity).apply {
                    setImageBitmap(bmp); scaleType = ImageView.ScaleType.FIT_XY
                    isClickable = false; isFocusable = false; importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }
                decor.addView(iv, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                ThemeSwitch.requestSnap()
                change()
                fade(iv, decor, bmp)
            }, Handler(Looper.getMainLooper()))
        } catch (t: Throwable) {
            bmp.recycle(); change()
        }
    }

    private fun fade(iv: ImageView, parent: ViewGroup, bmp: Bitmap) {
        var frames = 0
        var start = -1L
        val ch = Choreographer.getInstance()
        val cb = object : Choreographer.FrameCallback {
            override fun doFrame(nanos: Long) {
                frames++
                if (frames <= ThemeReveal.HOLD_FRAMES) { ch.postFrameCallback(this); return }
                if (start < 0) start = nanos
                val ms = (nanos - start) / 1_000_000L
                val a = ThemeReveal.overlayAlpha(ms)
                iv.alpha = a
                if (a <= 0f) {
                    parent.removeView(iv); iv.setImageDrawable(null); bmp.recycle()
                } else ch.postFrameCallback(this)
            }
        }
        ch.postFrameCallback(cb)
    }
}
