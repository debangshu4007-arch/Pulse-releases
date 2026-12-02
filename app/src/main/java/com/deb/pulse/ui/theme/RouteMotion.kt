package com.deb.pulse.ui.theme

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource

/**
 * v1.0 route motion (design review #1). MainActivity's route `AnimatedContent` asks [spec] for every change:
 *  - tab → tab: M3 fade-through ([PulseMotion.fadeThrough]: out 90 ms, in 210 ms after 90 ms, scale 0.92 → 1), so the
 *    two tabs are never visible at partial alpha together (no double exposure);
 *  - anything that involves an overlay route (card → detail, Back, pushed pages): the v0.7+ container-transform
 *    cross-fade, unchanged (`fadeIn 160` with the outgoing route fading late, 200 ms after 180 ms).
 * Routes are MainActivity's strings: tabs are `"tab:<NAME>"`.
 */
object RouteMotion {
    enum class Kind { FadeThrough, Container }

    fun isTab(route: String) = route.startsWith("tab:")

    fun kind(from: String, to: String): Kind = if (isTab(from) && isTab(to)) Kind.FadeThrough else Kind.Container

    /** The legacy container spec (kept exactly as v0.9 so the card → detail transform is unchanged). */
    fun containerSpec(reduce: Boolean): ContentTransform {
        val k = if (reduce) 0 else 1
        return ContentTransform(fadeIn(tween(160 * k)), fadeOut(tween(200 * k, delayMillis = 180 * k)), sizeTransform = SizeTransform(clip = false))
    }

    fun spec(from: String, to: String, reduce: Boolean): ContentTransform = when (kind(from, to)) {
        Kind.FadeThrough -> ContentTransform(PulseMotion.fadeThroughIn(reduce), PulseMotion.fadeThroughOut(reduce), sizeTransform = SizeTransform(clip = false))
        Kind.Container -> containerSpec(reduce)
    }

    /** For `AnimatedContent(transitionSpec = { RouteMotion.spec(this, reduce) })`. */
    fun spec(scope: AnimatedContentTransitionScope<String>, reduce: Boolean): ContentTransform = spec(scope.initialState, scope.targetState, reduce)

    /**
     * The dock lives outside the routes (it must not fade through on a tab switch). It appears with a returning
     * tab exactly like the old in-route dock did (fade in 160 ms) and leaves quickly (90 ms) so it never sits over
     * an opening detail page.
     */
    fun dockEnter(reduce: Boolean): EnterTransition = if (reduce) EnterTransition.None else fadeIn(tween(160))
    fun dockExit(reduce: Boolean): ExitTransition = if (reduce) ExitTransition.None else fadeOut(tween(PulseMotion.FADE_OUT_MS))
}

/**
 * Feeds the one global [StatusScrim]: accumulates the vertical scroll offset of whatever scrolls inside the root
 * (verticalScroll and lazy lists both dispatch nested scroll), so the scrim fades in once content moves under the
 * status bar and is gone again at the top. Reset it on every route change ([reset]).
 */
class ScrimScroll internal constructor(private val offset: MutableFloatState) : NestedScrollConnection {
    /** Scrolled distance in px (≥ 0). Read it in draw only. */
    val state: androidx.compose.runtime.State<Float> get() = offset

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (consumed.y != 0f) offset.floatValue = (offset.floatValue - consumed.y).coerceAtLeast(0f)
        return Offset.Zero
    }

    fun reset() { offset.floatValue = 0f }

    companion object {
        /** Plain constructor for tests. */
        fun create(): ScrimScroll = ScrimScroll(mutableFloatStateOf(0f))
    }
}

@Composable
fun rememberScrimScroll(): ScrimScroll = remember { ScrimScroll.create() }
