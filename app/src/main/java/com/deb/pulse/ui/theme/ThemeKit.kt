package com.deb.pulse.ui.theme

import android.graphics.BlurMaskFilter
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.fx.Squircle
import com.deb.pulse.ui.fx.glowPath
import kotlin.math.max

/**
 * Token-driven reference versions of the fx primitives (glass, static atmosphere, gradient bar). They are the
 * spec for wave B: `fx.glass` / `fx.atmosphere` / `GradientMeter` should end up drawing exactly this, with the
 * literals replaced by the same token reads (see theme-migration.md › ui/fx). Under [Presets.PulseDefault] they
 * produce the v0.9 values. Used by the ThemePicker previews and the theme renders.
 */

/** Frosted glass from tokens (Fx.glass recipe): base, tint fill, metric inner glow, rim light, border; light themes add a soft drop shadow. */
fun Modifier.tokenGlass(tk: PulseTokens, shape: Shape = Squircle, a: Atmos? = null, glow: Float = 0.55f, fill: Float = tk.glass.fillAlpha): Modifier =
    this.drawWithCache {
        val outline = shape.createOutline(size, layoutDirection, this)
        val path = Path().apply { addOutline(outline) }
        val hair = 1.dp.toPx()
        val g = tk.glass
        val border = Brush.verticalGradient(0f to g.borderTop, 0.35f to g.borderMid, 1f to (if (a != null) g.borderBottom.copy(alpha = g.borderBottom.alpha * 1.25f) else g.borderBottom))
        val fillB = Brush.verticalGradient(0f to g.tint.copy(alpha = fill * 1.35f), 1f to g.tint.copy(alpha = fill * 0.7f))
        onDrawBehind {
            if (tk.look.panel.style != PanelStyle.Glass || tk.look.panel.painter != null) { drawPanel(this, tk.look.panel, g, path, a, glow, fill); return@onDrawBehind }
            if (g.dropShadow.alpha > 0f) drawShadowPath(path, g.dropShadow, 10.dp.toPx(), Offset(0f, 3.dp.toPx()))
            clipPath(path) {
                drawRect(g.base)
                drawRect(fillB)
                if (a != null && glow > 0f) {
                    val k = (glow * g.glowGain).coerceIn(0f, 1.2f)
                    val w = size.width; val h = size.height
                    drawRect(Brush.radialGradient(0f to a.mid.copy(alpha = 0.85f * k), 0.45f to a.deep.copy(alpha = 0.55f * k), 1f to Color.Transparent,
                        center = Offset(w * 0.5f, h * 1.12f), radius = max(w * 0.75f, h * 0.9f)))
                    drawRect(Brush.radialGradient(0f to a.hi.copy(alpha = 0.45f * k), 1f to Color.Transparent, center = Offset(w * 0.04f, h * 1.02f), radius = w * 0.42f))
                    drawRect(Brush.radialGradient(0f to a.hi.copy(alpha = 0.32f * k), 1f to Color.Transparent, center = Offset(w * 0.97f, h * 0.98f), radius = w * 0.36f))
                    glowPath(path, a.glow, hair * 6f, hair * 9f, alpha = 0.28f * k)
                }
            }
            drawPath(path, border, style = Stroke(hair))
        }
    }

internal fun DrawScope.drawShadowPath(path: Path, color: Color, blur: Float, offset: Offset) {
    drawIntoCanvas { c ->
        val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color.toArgb(); maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
        }
        translate(offset.x, offset.y) { c.nativeCanvas.drawPath(path.asAndroidPath(), p) }
    }
}

/**
 * Static atmosphere from tokens (the drawAtmosFallback recipe at a fixed time): sky -> deep, three colour fields,
 * then a fade into [SurfaceTokens.fade] (black on dark themes, the page tint on light ones) from [fadeTo].
 */
fun DrawScope.drawTokenAtmosphere(tk: PulseTokens, a: Atmos, sky: Color = a.deep, fadeTo: Float = 1f, t: Float = 2.4f) {
    tk.look.skin?.run { if (hero(a, sky, fadeTo, 1f)) return }
    val w = size.width; val h = size.height
    drawRect(Brush.verticalGradient(0f to sky, 0.55f to a.deep, 1f to a.deep))
    fun blob(cx: Float, cy: Float, r: Float, c: Color, k: Float) =
        drawRect(Brush.radialGradient(0f to c.copy(alpha = k), 0.55f to c.copy(alpha = k * 0.35f), 1f to Color.Transparent, center = Offset(cx, cy), radius = r))
    val m = max(w, h * 0.8f)
    blob(w * (0.18f + 0.12f * kotlin.math.sin(t * 0.11f + 0.6f)), h * 0.58f, m * 0.48f, a.mid, 0.85f)
    blob(w * (0.80f + 0.10f * kotlin.math.cos(t * 0.15f + 1.7f)), h * 0.50f, m * 0.44f, a.mid, 0.8f)
    blob(w * (0.46f + 0.10f * kotlin.math.sin(t * 0.21f)), h * 0.40f, m * 0.46f, a.hi, 0.9f)
    if (tk.atmos.vignette > 0f) drawRect(Brush.radialGradient(0f to Color.Transparent, 0.7f to Color.Transparent, 1f to Color.Black.copy(alpha = tk.atmos.vignette * 0.6f),
        center = Offset(w * 0.5f, h * 0.55f), radius = max(w, h) * 0.75f))
    val fade = tk.surface.fade
    drawRect(Brush.verticalGradient(0f to fade.copy(alpha = 0f), (fadeTo * 0.45f) to fade.copy(alpha = 0f), fadeTo.coerceAtMost(1f) to fade, 1f to fade))
}

/** Hero box with a static token atmosphere behind [content]. */
@Composable
fun TokenHero(tk: PulseTokens, a: Atmos, modifier: Modifier = Modifier, sky: Color = a.deep, fadeTo: Float = 1f, content: @Composable BoxScope.() -> Unit) =
    Box(modifier.drawBehind { drawTokenAtmosphere(tk, a, sky, fadeTo) }, content = content)

/** Gradient bar from tokens (GradientMeter): track, fill colours, gloss. */
fun DrawScope.drawTokenMeter(tk: PulseTokens, fraction: Float, colors: List<Color>) {
    tk.look.skin?.run { if (bar(fraction, null)) return }
    val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
    drawRoundRect(tk.glass.fill(0.06f), cornerRadius = r)
    drawRoundRect(tk.glass.line(0.08f), cornerRadius = r, style = Stroke(1.dp.toPx()))
    val fw = size.width * fraction.coerceIn(0f, 1f)
    if (fw > 0f) {
        drawRoundRect(Brush.horizontalGradient(colors, endX = fw), size = size.copy(width = fw), cornerRadius = r)
        drawRoundRect(Brush.verticalGradient(0f to tk.glass.shine(0.18f), 0.45f to Color.Transparent), size = size.copy(width = fw), cornerRadius = r)
    }
}

/** Atmos.bar replacement: the bar ramp starting from the theme's bar base instead of near-black. */
@Suppress("EXTENSION_SHADOWED_BY_MEMBER")
fun PulseTokens.bar(a: Atmos): List<Color> = this.bar(a)

/** Glass container with padding (picker panels, sample cards). */
@Composable
fun TokenGlassBox(tk: PulseTokens, modifier: Modifier = Modifier, a: Atmos? = null, glow: Float = 0.4f, shape: Shape = Squircle, padding: Dp = 16.dp,
                  content: @Composable BoxScope.() -> Unit) =
    Box(modifier.tokenGlass(tk, shape, a, glow).padding(padding)) { val scope = this; OnCard { scope.content() } }

/** Lets ui/fx draw the theme's soft drop shadow without widening ThemeKit's API. */
object ThemeKitAccess {
    fun DrawScope.shadow(path: Path, color: Color, blur: Float, offset: Offset) = drawShadowPath(path, color, blur, offset)
}
