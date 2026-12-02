package com.deb.pulse.ui.dash

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.TileTitle
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.GradientPill

/**
 * Shared pieces of Today's customisation: card accents, glyphs, catalogue blurbs, the empty Today and the Edit
 * Today pill. v1.0: there is no long-press entry any more (Deb: resting a finger on a card kept opening edit mode);
 * the pill below the grid opens [CustomizeToday].
 */

/** Palette per card, for the edit rows and catalogue dots (the cards themselves pick theirs). */
fun dashAccent(id: CardId, cat: CardCategory?, tk: com.deb.pulse.ui.theme.PulseTokens? = null): Color = when (id) {
    // v1.0.1: the coach accent follows the theme (Pulse: lilac; v0.9 teal #46F2B4 only without tokens)
    "coach" -> tk?.metric?.coach ?: Color(0xFF46F2B4); "recovery" -> P.Green; "strain" -> P.Cyan; "sleep" -> P.Blue; "body_scan" -> Color(0xFF7FD6FF)
    "pulse_age" -> Color(0xFF9FE8E0); "meditation" -> Color(0xFFA99BFF); "hr" -> P.Red; "hrv" -> P.Purple; "rhr" -> P.Pink
    "spo2" -> P.Cyan; "breathing" -> P.Teal; "debt" -> P.Purple; "bedwake" -> Color(0xFFFFC46B); "steps" -> P.Lime
    "water" -> Color(0xFF7DF3FF); "weight" -> Color(0xFF7FB2FF); "meals" -> P.Orange; "bp" -> Color(0xFFFF9CC8)
    "supplements" -> P.Lime; "checkin" -> P.Teal; "ecg" -> Color(0xFFFF8A96)
    "bmi" -> Color(0xFF7FB2FF); "act_water" -> Color(0xFF7DF3FF); "act_meal" -> P.Orange; "act_weight" -> Color(0xFF7FB2FF)
    "act_checkin" -> P.Teal; "act_meditate" -> Color(0xFFA99BFF); "act_workout" -> P.Lime
    else -> when (cat) { CardCategory.HEART -> P.Red; CardCategory.SLEEP -> P.Blue; else -> P.Grey }
}

internal enum class Glyph { PIN, HIDE, HALF, FULL, CHECK, PLUS }

internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawGlyph(g: Glyph, c: Color, r: Float) {
    val s = 1.6.dp.toPx(); val cx = center.x; val cy = center.y; val u = r * 0.42f
    val st = androidx.compose.ui.graphics.drawscope.Stroke(s, cap = StrokeCap.Round)
    when (g) {
        Glyph.PIN -> {
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(cx - u * 0.55f, cy - u); lineTo(cx + u * 0.55f, cy - u); lineTo(cx + u * 0.4f, cy - u * 0.1f)
                lineTo(cx + u * 0.85f, cy + u * 0.3f); lineTo(cx - u * 0.85f, cy + u * 0.3f); lineTo(cx - u * 0.4f, cy - u * 0.1f); close()
            }
            drawPath(p, c, style = st)
            drawLine(c, Offset(cx, cy + u * 0.3f), Offset(cx, cy + u * 1.05f), s, StrokeCap.Round)
        }
        Glyph.HIDE -> {
            val p = androidx.compose.ui.graphics.Path().apply {
                moveTo(cx - u, cy); quadraticTo(cx, cy - u * 1.1f, cx + u, cy); quadraticTo(cx, cy + u * 1.1f, cx - u, cy); close()
            }
            drawPath(p, c, style = st)
            drawCircle(c, u * 0.3f, center, style = st)
            drawLine(c, Offset(cx - u * 0.9f, cy + u * 0.9f), Offset(cx + u * 0.9f, cy - u * 0.9f), s, StrokeCap.Round)
        }
        Glyph.HALF, Glyph.FULL -> {
            val w = u * 2f; val hh = u * 1.3f
            drawRoundRect(c.copy(alpha = 0.5f), Offset(cx - u, cy - hh / 2), Size(w, hh), CornerRadius(3.dp.toPx()), style = st)
            val fw = if (g == Glyph.HALF) w * 0.45f else w
            drawRoundRect(c, Offset(cx - u, cy - hh / 2), Size(fw, hh), CornerRadius(3.dp.toPx()))
        }
        Glyph.PLUS -> {
            drawLine(c, Offset(cx - u * 0.75f, cy), Offset(cx + u * 0.75f, cy), s * 1.2f, StrokeCap.Round)
            drawLine(c, Offset(cx, cy - u * 0.75f), Offset(cx, cy + u * 0.75f), s * 1.2f, StrokeCap.Round)
        }
        Glyph.CHECK -> {
            drawLine(c, Offset(cx - u * 0.7f, cy), Offset(cx - u * 0.15f, cy + u * 0.55f), s * 1.2f, StrokeCap.Round)
            drawLine(c, Offset(cx - u * 0.15f, cy + u * 0.55f), Offset(cx + u * 0.8f, cy - u * 0.6f), s * 1.2f, StrokeCap.Round)
        }
    }
}

@Composable
internal fun Grip(c: Color) {
    Canvas(Modifier.size(18.dp, 14.dp)) {
        for (i in 0 until 3) drawLine(c, Offset(0f, size.height * i / 2f), Offset(size.width, size.height * i / 2f), 1.8.dp.toPx(), StrokeCap.Round)
    }
}

/** One line on what a card shows, for the catalogue (the registry's emptyHint is for the card itself). */
fun catalogueBlurb(s: CardSpec): String = when (s.id) {
    "coach" -> "Today's note from your AI coach"; "recovery" -> "What drove today's recovery"; "strain" -> "Today's strain out of 21"
    "sleep" -> "Last night's sleep and stages"; "body_scan" -> "Muscle load from your workouts"; "pulse_age" -> "Your fitness age estimate"
    "meditation" -> "Streak, minutes and a session for today"; "hr" -> "Max heart rate and zones"; "hrv" -> "Overnight HRV vs baseline"
    "rhr" -> "Resting heart rate vs baseline"; "spo2" -> "Overnight blood oxygen"; "breathing" -> "Overnight breathing rate"
    "debt" -> "Sleep owed and tonight's need"; "bedwake" -> "Bed and wake times, consistency"; "steps" -> "Steps toward your goal"
    "water" -> "Quick log · today's water vs goal"; "weight" -> "Quick log · weight, trend and BMI"; "meals" -> "Quick log · photo estimate, kcal and macros"
    "bp" -> "Quick log · your latest cuff reading"; "supplements" -> "Quick log · today's doses ticked off"; "checkin" -> "Quick log · energy, stress, soreness, tags"
    "ecg" -> "Quick log · attach an ECG file or result"
    "bmi" -> "BMI from your latest weight and height, with its category"
    else -> QuickAction.of(s.id)?.blurb ?: s.emptyHint
}

// ------------------------------------------------------------------------------------------------ empty dashboard

/** Every card hidden: a calm empty state with the way back. */
@Composable
fun EmptyDashboard(onAdd: () -> Unit, onReset: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    GlassCard(Modifier.fillMaxWidth().height(200.dp), a = tk.atmos.graphite, glow = 0.3f, padding = 18.dp) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            com.deb.pulse.ui.fx.BouncingDots(color = tk.hue.green)
            Spacer(Modifier.height(10.dp))
            Text("Your Today is empty", style = ty.mid)
            Text("Every card is hidden. Your data keeps syncing.", style = ty.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GlassPill("+ Add cards", tk.hue.green, height = 38.dp, upper = false, onClick = onAdd)
                GlassPill("Reset", tk.text.secondary, height = 38.dp, upper = false, onClick = onReset)
            }
        }
    }
}

/** The quiet "Edit Today" pill at the bottom of the grid: the only way into [CustomizeToday] (v1.0: no long-press). */
@Composable
fun EditTodayButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        GlassPill("Edit Today", tk.text.primary, Modifier.testTag("edit-today"), height = 38.dp, upper = false, onClick = onClick)
    }
}


// ------------------------------------------------------------------------------------------------ card glyphs

/**
 * v1.0 design review #17: a line glyph per card for the Add cards rows (same 1.6 dp round-cap stroke family as the
 * dock icons), drawn centred in the current DrawScope at about 20 dp.
 */
internal fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCardGlyph(id: CardId, cat: CardCategory?, c: Color) {
    val s = 1.6.dp.toPx(); val cx = center.x; val cy = center.y; val u = size.minDimension * 0.5f * 0.82f
    val st = androidx.compose.ui.graphics.drawscope.Stroke(s, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)
    fun path(b: androidx.compose.ui.graphics.Path.() -> Unit) = drawPath(androidx.compose.ui.graphics.Path().apply(b), c, style = st)
    when {
        id == "water" || id == "act_water" -> path { // drop
            moveTo(cx, cy - u); cubicTo(cx + u * 0.2f, cy - u * 0.55f, cx + u * 0.75f, cy - u * 0.05f, cx + u * 0.75f, cy + u * 0.3f)
            cubicTo(cx + u * 0.75f, cy + u * 0.75f, cx + u * 0.4f, cy + u, cx, cy + u)
            cubicTo(cx - u * 0.4f, cy + u, cx - u * 0.75f, cy + u * 0.75f, cx - u * 0.75f, cy + u * 0.3f)
            cubicTo(cx - u * 0.75f, cy - u * 0.05f, cx - u * 0.2f, cy - u * 0.55f, cx, cy - u)
        }
        id == "act_meal" -> { // camera
            drawRoundRect(c, Offset(cx - u * 0.9f, cy - u * 0.5f), Size(u * 1.8f, u * 1.3f), CornerRadius(u * 0.3f), style = st)
            path { moveTo(cx - u * 0.35f, cy - u * 0.5f); lineTo(cx - u * 0.2f, cy - u * 0.8f); lineTo(cx + u * 0.2f, cy - u * 0.8f); lineTo(cx + u * 0.35f, cy - u * 0.5f) }
            drawCircle(c, u * 0.33f, Offset(cx, cy + u * 0.15f), style = st)
        }
        id == "act_meditate" -> { // lotus-ish breath circle + play
            drawCircle(c, u * 0.85f, center, style = st)
            path { moveTo(cx - u * 0.25f, cy - u * 0.4f); lineTo(cx + u * 0.45f, cy); lineTo(cx - u * 0.25f, cy + u * 0.4f); close() }
        }
        id == "act_workout" -> { // dumbbell: bar + two plates a side
            drawLine(c, Offset(cx - u * 0.5f, cy), Offset(cx + u * 0.5f, cy), s, StrokeCap.Round)
            drawRoundRect(c, Offset(cx - u * 0.78f, cy - u * 0.55f), Size(u * 0.28f, u * 1.1f), CornerRadius(u * 0.1f), style = st)
            drawRoundRect(c, Offset(cx + u * 0.5f, cy - u * 0.55f), Size(u * 0.28f, u * 1.1f), CornerRadius(u * 0.1f), style = st)
            drawLine(c, Offset(cx - u * 0.98f, cy - u * 0.28f), Offset(cx - u * 0.98f, cy + u * 0.28f), s, StrokeCap.Round)
            drawLine(c, Offset(cx + u * 0.98f, cy - u * 0.28f), Offset(cx + u * 0.98f, cy + u * 0.28f), s, StrokeCap.Round)
        }
        id == "act_checkin" -> { // smile
            drawCircle(c, u * 0.85f, center, style = st)
            path { moveTo(cx - u * 0.4f, cy + u * 0.15f); quadraticTo(cx, cy + u * 0.55f, cx + u * 0.4f, cy + u * 0.15f) }
            drawCircle(c, s * 0.7f, Offset(cx - u * 0.3f, cy - u * 0.25f)); drawCircle(c, s * 0.7f, Offset(cx + u * 0.3f, cy - u * 0.25f))
        }
        id == "meals" -> { // fork + knife
            drawLine(c, Offset(cx - u * 0.45f, cy - u), Offset(cx - u * 0.45f, cy + u), s, StrokeCap.Round)
            path { moveTo(cx - u * 0.8f, cy - u); lineTo(cx - u * 0.8f, cy - u * 0.25f); quadraticTo(cx - u * 0.45f, cy + u * 0.05f, cx - u * 0.1f, cy - u * 0.25f); lineTo(cx - u * 0.1f, cy - u) }
            path { moveTo(cx + u * 0.55f, cy + u); lineTo(cx + u * 0.55f, cy - u); quadraticTo(cx + u * 0.95f, cy - u * 0.4f, cx + u * 0.55f, cy + u * 0.05f) }
        }
        id == "weight" || id == "act_weight" || id == "bmi" -> { // scale
            drawRoundRect(c, Offset(cx - u * 0.85f, cy - u * 0.85f), Size(u * 1.7f, u * 1.7f), CornerRadius(u * 0.45f), style = st)
            path { moveTo(cx - u * 0.4f, cy - u * 0.2f); quadraticTo(cx, cy - u * 0.6f, cx + u * 0.4f, cy - u * 0.2f) }
            drawLine(c, Offset(cx, cy - u * 0.35f), Offset(cx + u * 0.15f, cy - u * 0.05f), s, StrokeCap.Round)
        }
        id == "supplements" -> { // capsule
            rotate(-40f) {
                drawRoundRect(c, Offset(cx - u * 0.38f, cy - u * 0.95f), Size(u * 0.76f, u * 1.9f), CornerRadius(u * 0.38f), style = st)
                drawLine(c, Offset(cx - u * 0.38f, cy), Offset(cx + u * 0.38f, cy), s, StrokeCap.Round)
            }
        }
        id == "ecg" || id == "hr" || id == "bp" || cat == CardCategory.HEART -> { // pulse line
            path { moveTo(cx - u, cy); lineTo(cx - u * 0.45f, cy); lineTo(cx - u * 0.2f, cy - u * 0.7f); lineTo(cx + u * 0.15f, cy + u * 0.75f); lineTo(cx + u * 0.4f, cy); lineTo(cx + u, cy) }
        }
        cat == CardCategory.SLEEP -> path { // moon
            moveTo(cx + u * 0.35f, cy - u * 0.9f)
            cubicTo(cx - u * 0.75f, cy - u * 0.8f, cx - u * 0.8f, cy + u * 0.95f, cx + u * 0.45f, cy + u * 0.75f)
            cubicTo(cx - u * 0.15f, cy + u * 0.45f, cx - u * 0.2f, cy - u * 0.45f, cx + u * 0.35f, cy - u * 0.9f)
        }
        cat == CardCategory.MIND -> { // breath circle + wave
            drawCircle(c, u * 0.85f, center, style = st)
            path { moveTo(cx - u * 0.5f, cy); quadraticTo(cx - u * 0.25f, cy - u * 0.35f, cx, cy); quadraticTo(cx + u * 0.25f, cy + u * 0.35f, cx + u * 0.5f, cy) }
        }
        cat == CardCategory.WELLBEING -> { // smile
            drawCircle(c, u * 0.85f, center, style = st)
            path { moveTo(cx - u * 0.4f, cy + u * 0.15f); quadraticTo(cx, cy + u * 0.55f, cx + u * 0.4f, cy + u * 0.15f) }
            drawCircle(c, s * 0.7f, Offset(cx - u * 0.3f, cy - u * 0.25f)); drawCircle(c, s * 0.7f, Offset(cx + u * 0.3f, cy - u * 0.25f))
        }
        cat == CardCategory.COACH -> path { // speech bubble
            moveTo(cx - u * 0.9f, cy - u * 0.5f); quadraticTo(cx - u * 0.9f, cy - u * 0.85f, cx - u * 0.55f, cy - u * 0.85f)
            lineTo(cx + u * 0.55f, cy - u * 0.85f); quadraticTo(cx + u * 0.9f, cy - u * 0.85f, cx + u * 0.9f, cy - u * 0.5f)
            lineTo(cx + u * 0.9f, cy + u * 0.15f); quadraticTo(cx + u * 0.9f, cy + u * 0.5f, cx + u * 0.55f, cy + u * 0.5f)
            lineTo(cx - u * 0.1f, cy + u * 0.5f); lineTo(cx - u * 0.55f, cy + u * 0.9f); lineTo(cx - u * 0.5f, cy + u * 0.5f)
            quadraticTo(cx - u * 0.9f, cy + u * 0.5f, cx - u * 0.9f, cy + u * 0.15f); close()
        }
        cat == CardCategory.ACTIVITY -> { // footprints
            drawOval(c, Offset(cx - u * 0.75f, cy - u * 0.9f), Size(u * 0.6f, u * 0.95f), style = st)
            drawOval(c, Offset(cx + u * 0.15f, cy - u * 0.3f), Size(u * 0.6f, u * 0.95f), style = st)
        }
        cat == CardCategory.BODY -> { // figure
            drawCircle(c, u * 0.28f, Offset(cx, cy - u * 0.65f), style = st)
            path { moveTo(cx - u * 0.75f, cy - u * 0.1f); lineTo(cx + u * 0.75f, cy - u * 0.1f) }
            path { moveTo(cx, cy - u * 0.3f); lineTo(cx, cy + u * 0.3f); lineTo(cx - u * 0.45f, cy + u); moveTo(cx, cy + u * 0.3f); lineTo(cx + u * 0.45f, cy + u) }
        }
        else -> { // score ring
            drawArc(c.copy(alpha = 0.35f), 0f, 360f, false, Offset(cx - u * 0.85f, cy - u * 0.85f), Size(u * 1.7f, u * 1.7f), style = st)
            drawArc(c, -90f, 250f, false, Offset(cx - u * 0.85f, cy - u * 0.85f), Size(u * 1.7f, u * 1.7f), style = st)
        }
    }
}
