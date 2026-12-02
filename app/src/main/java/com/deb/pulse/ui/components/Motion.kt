package com.deb.pulse.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.ui.MotionDurationScale
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.HapticFeedbackConstants
import android.view.View
import com.deb.pulse.ui.LocalHaptics

/**
 * Coroutine-context element that pins Compose's animation duration scale to 1. Compose scales every Animatable /
 * spring / tween by the system "Animator duration scale"; at 0 (common on Xiaomi/HyperOS, battery saver, or
 * "Remove animations") they all snap. Running the animation inside withContext(ForceMotion) makes it play anyway.
 * The in-app Animations switch (LocalReduceMotion) is the only off switch.
 */
object ForceMotion : MotionDurationScale {
    override val scaleFactor: Float get() = 1f
}

/**
 * v0.7 motion memory. AnimatedContent recreates Today on every Back, and v0.6 then re-counted every number from 0,
 * so frames caught mid-count looked like score jumps (Recovery 11 % / 0 % / 13 %, strain 0.2, "0 bpm"). Each
 * animated value now remembers what it last showed, process-wide, under its position in the composition (or an
 * explicit key shared by a card and its detail page): a screen that comes back shows its settled values at once,
 * a new value animates from the old one, and a first-ever number rolls up from 82 % of itself, never from 0.
 */
object MotionMemory {
    internal val values = java.util.concurrent.ConcurrentHashMap<Any, Float>()
    internal val seen = java.util.concurrent.ConcurrentHashMap<Any, Any>()
    /** Tests / renders: start from a clean slate. */
    fun clear() { values.clear(); seen.clear() }
    fun last(key: Any): Float? = values[key]
    /** A card records the value it shows, so its detail page opens on exactly that number (no re-count). */
    fun note(key: Any, v: Double?) { if (v != null) values[key] = v.toFloat() }
}

@Composable
private fun memKey(key: Any?): Any = key ?: androidx.compose.runtime.currentCompositeKeyHash

/** Animates to [target] with a soft spring after [delayMs] (from 0 on first show, from the last shown value after). */
@Composable
fun sweep(target: Float, delayMs: Int = 0, key: Any? = null, from: Float = 0f, damping: Float = 0.82f, stiffness: Float = Spring.StiffnessVeryLow): Float {
    val reduce = LocalReduceMotion.current
    val k = memKey(key)
    val a = remember { Animatable(if (reduce) target else MotionMemory.values[k] ?: (target * from)) }
    LaunchedEffect(target, reduce) {
        if (reduce || a.value == target) { a.snapTo(target); MotionMemory.values[k] = target; return@LaunchedEffect }
        try {
            withContext(ForceMotion) {
                if (MotionMemory.values[k] == null) delay(delayMs.toLong())
                a.animateTo(target, spring(dampingRatio = damping, stiffness = stiffness))
            }
        } finally { MotionMemory.values[k] = target }
    }
    return a.value
}

/** Count-up number; re-counts from the previously shown value whenever new data arrives (never from 0). */
@Composable
fun countUp(target: Double, delayMs: Int = 0, key: Any? = null): Double {
    val reduce = LocalReduceMotion.current
    val k = memKey(key)
    val t = target.toFloat()
    val a = remember { Animatable(if (reduce) t else MotionMemory.values[k] ?: (t * 0.82f)) }
    LaunchedEffect(target, reduce) {
        if (reduce || a.value == t) { a.snapTo(t); MotionMemory.values[k] = t; return@LaunchedEffect }
        try {
            withContext(ForceMotion) {
                if (MotionMemory.values[k] == null) delay(delayMs.toLong())
                a.animateTo(t, tween(700, easing = FastOutSlowInEasing))
            }
        } finally { MotionMemory.values[k] = t }
    }
    return a.value.toDouble()
}

/**
 * Stagger-in: fades + lifts a tile in after index * 45 ms, once per process for each tile (coming back to a screen
 * doesn't replay it). [key] changes (e.g. "had data" → "has data") replay a short flash so tiles visibly fill in as
 * progressive loading publishes them.
 */
@Composable
fun Modifier.staggerIn(index: Int, key: Any? = Unit, stepMs: Int = 45, durMs: Int = 420, liftDp: Float = 24f,
                      easing: androidx.compose.animation.core.Easing = FastOutSlowInEasing): Modifier {
    val reduce = LocalReduceMotion.current
    val k = memKey(null)
    val seenKey = MotionMemory.seen[k]
    val a = remember { Animatable(if (reduce || seenKey != null) 1f else 0f) }
    LaunchedEffect(key, reduce) {
        val prev = MotionMemory.seen[k]
        MotionMemory.seen[k] = key ?: Unit
        if (reduce) { a.snapTo(1f); return@LaunchedEffect }
        if (prev != null && prev == (key ?: Unit)) { a.snapTo(1f); return@LaunchedEffect }
        withContext(ForceMotion) {
            if (prev == null) delay(index * stepMs.toLong()) else a.snapTo(0.55f)
            a.animateTo(1f, tween(durMs, easing = easing))
        }
    }
    return this.graphicsLayer { alpha = a.value; translationY = (1f - a.value) * liftDp.dp.toPx() }
}

/**
 * Haptic feedback that survives Xiaomi builds where View/Compose haptics are silently dropped: on Xiaomi/Redmi/
 * POCO (or when the View call reports failure) it vibrates directly through the Vibrator service.
 */
class Haptics(private val view: View, private val enabled: Boolean) {
    private val vibrator: Vibrator? = runCatching {
        if (Build.VERSION.SDK_INT >= 31) (view.context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        else @Suppress("DEPRECATION") (view.context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator)
    }.getOrNull()
    private val directFirst = Build.MANUFACTURER.lowercase() in setOf("xiaomi", "redmi", "poco")

    fun tick() = fire(HapticFeedbackConstants.CLOCK_TICK, if (Build.VERSION.SDK_INT >= 29) VibrationEffect.EFFECT_TICK else -1, 8)
    fun click() = fire(HapticFeedbackConstants.VIRTUAL_KEY, if (Build.VERSION.SDK_INT >= 29) VibrationEffect.EFFECT_CLICK else -1, 14)
    fun confirm() = fire(if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS,
        if (Build.VERSION.SDK_INT >= 29) VibrationEffect.EFFECT_DOUBLE_CLICK else -1, 30)

    private fun fire(constant: Int, effect: Int, fallbackMs: Long) {
        if (!enabled) return
        val viewOk = if (directFirst) false else runCatching { view.performHapticFeedback(constant) }.getOrDefault(false)
        if (!viewOk) vibrate(effect, fallbackMs)
    }

    private fun vibrate(effect: Int, ms: Long) {
        val v = vibrator ?: return
        if (!runCatching { v.hasVibrator() }.getOrDefault(false)) return
        runCatching {
            val supported = Build.VERSION.SDK_INT >= 30 && effect >= 0 &&
                v.areAllEffectsSupported(effect) == Vibrator.VIBRATION_EFFECT_SUPPORT_YES
            when {
                supported -> v.vibrate(VibrationEffect.createPredefined(effect))
                Build.VERSION.SDK_INT >= 29 && effect >= 0 && Build.VERSION.SDK_INT < 30 -> v.vibrate(VibrationEffect.createPredefined(effect))
                else -> v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        }
    }
}

/** The app's haptics (falls back to a disabled instance outside PulseTheme, e.g. previews). */
@Composable
fun rememberHaptics(): Haptics {
    val h = LocalHaptics.current
    val view = LocalView.current
    return h ?: remember(view) { Haptics(view, false) }
}

/**
 * v0.5: frosted glass tile (squircle, hairline lit from the top) with press-scale and a click haptic. [glow] adds
 * the metric's inner glow; a custom [background] brush (e.g. the bed/wake sunset) is painted inside the glass.
 */
@Composable
fun Tile(
    modifier: Modifier = Modifier,
    background: Brush? = null,
    onClick: (() -> Unit)? = null,
    glow: com.deb.pulse.ui.fx.Atmos? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    if (background == null || com.deb.pulse.ui.PulseTheme.tokens.look.skin != null) {
        com.deb.pulse.ui.fx.GlassCard(modifier, a = glow, glow = 0.42f, padding = 14.dp, onClick = onClick, content = content)
        return
    }
    val haptics = rememberHaptics()
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val reduce = LocalReduceMotion.current
    val scale = remember { Animatable(1f) }
    LaunchedEffect(pressed, reduce) {
        val target = if (pressed && !reduce) 0.97f else 1f
        if (reduce) scale.snapTo(1f) else withContext(ForceMotion) { scale.animateTo(target, spring(stiffness = Spring.StiffnessMediumLow)) }
    }
    val shape = com.deb.pulse.ui.fx.Squircle
    Box(
        modifier
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .clip(shape)
            .background(background)
            .then(Modifier.border(1.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.25f), Color.White.copy(alpha = 0.04f))), shape))
            .then(
                if (onClick != null) Modifier.clickable(interactionSource = src, indication = null) {
                    haptics.click()
                    onClick()
                } else Modifier
            )
            .padding(14.dp),
        content = content,
    )
}

/**
 * v1.0 integrator-2: the legacy numeral styles (T.Big / T.Mid / T.Num) bake in P.White, which left Today's numerals
 * white on the light themes' white tiles (Barbie: HRV, resting HR, SpO2, breathing, sleep, streak invisible). Swap that
 * white for the active theme's primary ink (identical on Pulse).
 */
@Composable @androidx.compose.runtime.ReadOnlyComposable
fun themedInk(s: TextStyle): TextStyle = if (s.color == P.White) s.copy(color = com.deb.pulse.ui.PulseTheme.tokens.text.primary) else s

@Composable @androidx.compose.runtime.ReadOnlyComposable
fun valueWithUnit(value: String, unit: String, valueStyle: TextStyle = T.Big, unitStyle: TextStyle = T.Unit): AnnotatedString =
    themedInk(valueStyle).let { vs -> buildAnnotatedString {
        withStyle(vs.toSpanStyle()) { append(value) }
        if (unit.isNotEmpty()) withStyle(unitStyle.toSpanStyle()) { append(" $unit") }
    } }

/** "8 h 09 min" (v1.0: lowercase units, review #6); a dash when there is no duration (no sleep recorded), never "0 h 00 min". */
@Composable @androidx.compose.runtime.ReadOnlyComposable
fun durationText(min: Double?, style: TextStyle = T.Big): AnnotatedString {
    val valueStyle = themedInk(style)
    if (com.deb.pulse.diag.ValueFormat.duration(min) == com.deb.pulse.diag.ValueFormat.DASH) {
        return buildAnnotatedString { withStyle(valueStyle.toSpanStyle()) { append(com.deb.pulse.diag.ValueFormat.DASH) } }
    }
    val m = min!!.toInt().coerceAtLeast(0)
    return buildAnnotatedString {
        withStyle(valueStyle.toSpanStyle()) { append("${m / 60}") }
        withStyle(T.Unit.toSpanStyle()) { append(" h ") }
        withStyle(valueStyle.toSpanStyle()) { append("%02d".format(m % 60)) }
        withStyle(T.Unit.toSpanStyle()) { append(" min") }
    }
}

/**
 * v0.6: labels never wrap (the v0.5 header squeezed "STRAIN" into "STRA/IN" next to a long status). One line, no
 * soft wrap, ellipsis if a translation or a huge font scale still doesn't fit.
 * v1.0 (review #6): a status word is sentence case ("Rising"), 12 sp Medium, its colour lifted to AA ([sentenceCase]).
 */
@Composable
fun StatusLabel(text: String, color: Color, modifier: Modifier = Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    Text(sentenceCase(text), style = com.deb.pulse.ui.PulseTheme.type.labelM.copy(color = tk.readable(color)), modifier = modifier, maxLines = 1, softWrap = false,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

/** Tile eyebrow (the one caps overline a card may have). v1.0 #7: neutral `text.secondary` by default, never a hue. */
@Composable
fun TileTitle(text: String, color: Color = Color.Unspecified, modifier: Modifier = Modifier, header: Boolean = false) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    // v1.0.1 EVA redo: a skin may draw the title itself (EVA: bold condensed caps, header tab when [header])
    if (tk.look.skin?.cardTitle(text, header, modifier) == true) return
    val c = if (color == Color.Unspecified || color == P.Grey) tk.text.secondary else tk.readable(color)
    Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(text), style = com.deb.pulse.ui.PulseTheme.type.overline.copy(color = c), modifier = modifier, maxLines = 1, softWrap = false,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
}

/**
 * The shared status chip used by tiles and Detail pages. v1.0 (review #5): delegates to
 * [com.deb.pulse.ui.theme.StatusChip]: sentence case ("No data", "High"), 11 sp Medium, 20 dp tall, 8 dp padding,
 * fill α0.14, AA text. Callers should show it only for non-normal states, at most one per card.
 */
@Composable
fun StatusChip(text: String, color: Color, modifier: Modifier = Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    com.deb.pulse.ui.theme.StatusChip(sentenceCase(text), if (color == P.Grey) tk.text.secondary else color, modifier)
}

/** Short all-caps tokens that are acronyms / units and stay as written in sentence case. */
private val KeepCaps = setOf("HRV", "HR", "RHR", "BP", "ECG", "BMI", "AI", "PR", "SPO2", "SpO2", "OK", "HC", "VO2", "RPE", "AM", "PM", "UV")

/**
 * v1.0 sentence case for labels that callers still pass in caps ("NO DATA" → "No data", "ZONE 2" → "Zone 2",
 * "HRV LOW" → "HRV low"). Text that already has lowercase letters is returned unchanged.
 */
fun sentenceCase(text: String): String {
    if (text.none { it.isLetter() } || text.any { it.isLowerCase() }) return text
    var first = true
    return text.split(" ").joinToString(" ") { w ->
        val out = when {
            w.isEmpty() -> w
            w in KeepCaps -> w
            first -> w.lowercase().replaceFirstChar { it.uppercase() }
            else -> w.lowercase()
        }
        if (w.any { it.isLetter() }) first = false
        out
    }
}

