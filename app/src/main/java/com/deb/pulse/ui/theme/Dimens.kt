package com.deb.pulse.ui.theme

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.fx.SquircleShape

/**
 * v1.0 non-colour tokens (design-review.md › "Token-level vs per-screen"). They are the same in every theme, so they
 * are plain objects (also reachable as `PulseTheme.shapes / space / motion`). Wave B maps the ten ad-hoc radii and
 * the 5/6/7/10/14/18 dp gaps onto these (theme-migration.md › Shape, spacing, type, motion).
 */
object PulseShapes {
    val xsDp = 8.dp; val sDp = 12.dp; val mDp = 16.dp; val lDp = 24.dp; val xlDp = 28.dp

    /** 8 dp: small chips inside dense rows, thumbnails ≤ 40 dp. */
    val xs: Shape = SquircleShape(xsDp)
    /** 12 dp: icon wells, inputs, 9/10/11 dp legacy radii. */
    val s: Shape = SquircleShape(sDp)
    /** 16 dp: list rows, menus, SquircleS (18) and 15 dp legacy radii. */
    val m: Shape = SquircleShape(mDp)
    /** 24 dp: every card / tile (Squircle 26, 22 and 20 dp cards). */
    val l: Shape = SquircleShape(lDp)
    /** 28 dp: sheets and dialogs (30 dp legacy sheets). */
    val xl: Shape = SquircleShape(xlDp)
    /** Capsule: pills, chips, toggles, dock. */
    val full: Shape = RoundedCornerShape(50)
    /** Top-only 28 dp corners for bottom sheets. */
    val sheet: Shape = RoundedCornerShape(topStart = xlDp, topEnd = xlDp)
}

object PulseSpace {
    val x1: Dp = 4.dp
    val x2: Dp = 8.dp
    val x3: Dp = 12.dp
    val x4: Dp = 16.dp
    val x6: Dp = 24.dp
    val x8: Dp = 32.dp
    val x12: Dp = 48.dp

    /** Horizontal screen edge, every screen. */
    val edge: Dp = 16.dp
    /** Inner padding of a card / tile. */
    val cardPad: Dp = 16.dp
    /** Gap between cards (rows and columns). */
    val cardGap: Dp = 12.dp
    /** Gap between sections (above an overline header). */
    val section: Dp = 24.dp
    /** Gap between chips / pills in a row. */
    val chipGap: Dp = 8.dp
    /** Minimum touch target. */
    val touch: Dp = 48.dp
}

/**
 * Motion tokens. Durations in ms. With Pulse's Animations switch off ([reduce]) every transition is 0 ms (the
 * app's own toggle only; never the system animator scale, see LocalReduceMotion).
 */
object PulseMotion {
    const val FADE_OUT_MS = 90
    const val FADE_IN_MS = 210
    const val FADE_IN_DELAY_MS = 90
    const val TAB_SCALE_FROM = 0.92f
    const val SMALL_MS = 200
    const val MEDIUM_MS = 300
    const val THEME_SWITCH_MS = 450

    fun small(reduce: Boolean = false): TweenSpec<Float> = tween(if (reduce) 0 else SMALL_MS, easing = FastOutSlowInEasing)
    fun medium(reduce: Boolean = false): TweenSpec<Float> = tween(if (reduce) 0 else MEDIUM_MS, easing = FastOutSlowInEasing)

    /** Default UI spring (skill: ζ 0.7–0.85, low stiffness): toggles, knobs, selection blobs. */
    fun <T> springUi(): SpringSpec<T> = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)
    /** Press feedback (GlassCard scale 0.965). */
    fun <T> springPress(): SpringSpec<T> = spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow)
    /** The container transform's bounds spring (Format.kt DetailContainer, v0.8.1+). */
    fun <T> springContainer(): SpringSpec<T> = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)

    /** Tab → tab enter: fade in 210 ms after 90 ms (LinearOutSlowIn) + scale 0.92 → 1. */
    fun fadeThroughIn(reduce: Boolean = false): EnterTransition =
        if (reduce) EnterTransition.None
        else fadeIn(tween(FADE_IN_MS, FADE_IN_DELAY_MS, LinearOutSlowInEasing)) +
            scaleIn(tween(FADE_IN_MS, FADE_IN_DELAY_MS, LinearOutSlowInEasing), initialScale = TAB_SCALE_FROM)

    /** Tab → tab exit: fade out in 90 ms (FastOutLinearIn). */
    fun fadeThroughOut(reduce: Boolean = false): ExitTransition =
        if (reduce) ExitTransition.None else fadeOut(tween(FADE_OUT_MS, easing = FastOutLinearInEasing))

    /**
     * Tab → tab fade-through for the route `AnimatedContent` (design review #1: no double exposure). Use it only
     * when neither side is a detail route; detail routes keep the container-transform spec.
     */
    fun fadeThrough(reduce: Boolean = false): ContentTransform = fadeThroughIn(reduce) togetherWith fadeThroughOut(reduce)
}
