package com.deb.pulse.ui.train

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.train.BodyArea
import com.deb.pulse.train.Exercise
import com.deb.pulse.train.Injury
import com.deb.pulse.train.InjuryMap
import com.deb.pulse.train.Keypad
import com.deb.pulse.train.Notes
import com.deb.pulse.train.Side
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.ForceMotion
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.fx.moveSpec
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.DialogAction
import com.deb.pulse.ui.theme.PulseDialogCard
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * v1.2 (roadmap/v1.2/hevy.md): the Hevy-inspired pieces shared by the live workout, routine editor, exercise picker
 * and Settings: workout keypad, pinned-note lines + editor, swap "Just today / Update routine" sheet, injury caution
 * marker + safer-swap sheet, Settings › Injuries card. Colours from PulseTheme.tokens, type from PulseTheme.type;
 * EVA Console draws its keys / buttons through LookTokens.skin.
 */

/** SetField → the keypad's pure field (decimals + ± step rules live in [Keypad]). */
val SetField.keyField: Keypad.Field get() = when (this) {
    SetField.KG -> Keypad.Field.KG; SetField.REPS -> Keypad.Field.REPS; SetField.SEC -> Keypad.Field.SEC
    SetField.KM -> Keypad.Field.KM; SetField.MIN -> Keypad.Field.MIN
}

/** Which cell the keypad is typing into: exercise slot [uid], set [set], [field]. */
data class KeyFocus(val uid: String, val set: Int, val field: SetField)

// ------------------------------------------------------------------------------------------------ glyphs

/** 1.6 dp line glyphs drawn in the theme's ink (core icons have no note / pin / backspace). */
enum class Glyph { NOTE, PIN, CAUTION, BACKSPACE, CHEVRON_DOWN, ARROW, CHECK }

@Composable
fun GlyphIcon(g: Glyph, color: Color, size: Dp = 20.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) { drawGlyph(g, color) }
}

fun DrawScope.drawGlyph(g: Glyph, c: Color) {
    val w = size.width; val h = size.height
    val st = Stroke(width = (w * 0.085f).coerceAtLeast(1.4f), cap = StrokeCap.Round, join = StrokeJoin.Round)
    when (g) {
        Glyph.NOTE -> {
            val p = Path().apply {
                moveTo(w * 0.22f, h * 0.12f); lineTo(w * 0.62f, h * 0.12f); lineTo(w * 0.80f, h * 0.30f); lineTo(w * 0.80f, h * 0.88f)
                lineTo(w * 0.22f, h * 0.88f); close()
            }
            drawPath(p, c, style = st)
            drawLine(c, Offset(w * 0.34f, h * 0.48f), Offset(w * 0.66f, h * 0.48f), st.width, StrokeCap.Round)
            drawLine(c, Offset(w * 0.34f, h * 0.66f), Offset(w * 0.58f, h * 0.66f), st.width, StrokeCap.Round)
        }
        Glyph.PIN -> {
            // push pin, tilted 40°: a cap, a waisted body, a collar and a needle
            rotate(40f, Offset(w * 0.5f, h * 0.5f)) {
                drawRoundRect(c, Offset(w * 0.30f, h * 0.06f), Size(w * 0.40f, h * 0.12f), CornerRadius(w * 0.05f))
                val body = Path().apply {
                    moveTo(w * 0.38f, h * 0.18f); lineTo(w * 0.62f, h * 0.18f); lineTo(w * 0.58f, h * 0.44f)
                    lineTo(w * 0.74f, h * 0.58f); lineTo(w * 0.26f, h * 0.58f); lineTo(w * 0.42f, h * 0.44f); close()
                }
                drawPath(body, c)
                drawLine(c, Offset(w * 0.5f, h * 0.58f), Offset(w * 0.5f, h * 0.96f), st.width, StrokeCap.Round)
            }
        }
        Glyph.CAUTION -> {
            val p = Path().apply { moveTo(w * 0.5f, h * 0.1f); lineTo(w * 0.94f, h * 0.88f); lineTo(w * 0.06f, h * 0.88f); close() }
            drawPath(p, c, style = st)
            drawLine(c, Offset(w * 0.5f, h * 0.40f), Offset(w * 0.5f, h * 0.60f), st.width, StrokeCap.Round)
            drawCircle(c, st.width * 0.7f, Offset(w * 0.5f, h * 0.74f))
        }
        Glyph.BACKSPACE -> {
            val p = Path().apply {
                moveTo(w * 0.34f, h * 0.22f); lineTo(w * 0.90f, h * 0.22f); lineTo(w * 0.90f, h * 0.78f); lineTo(w * 0.34f, h * 0.78f)
                lineTo(w * 0.08f, h * 0.5f); close()
            }
            drawPath(p, c, style = st)
            drawLine(c, Offset(w * 0.50f, h * 0.38f), Offset(w * 0.72f, h * 0.62f), st.width, StrokeCap.Round)
            drawLine(c, Offset(w * 0.72f, h * 0.38f), Offset(w * 0.50f, h * 0.62f), st.width, StrokeCap.Round)
        }
        Glyph.CHEVRON_DOWN -> {
            val p = Path().apply { moveTo(w * 0.22f, h * 0.38f); lineTo(w * 0.5f, h * 0.64f); lineTo(w * 0.78f, h * 0.38f) }
            drawPath(p, c, style = st)
        }
        Glyph.ARROW -> {
            drawLine(c, Offset(w * 0.18f, h * 0.5f), Offset(w * 0.80f, h * 0.5f), st.width, StrokeCap.Round)
            val p = Path().apply { moveTo(w * 0.56f, h * 0.26f); lineTo(w * 0.82f, h * 0.5f); lineTo(w * 0.56f, h * 0.74f) }
            drawPath(p, c, style = st)
        }
        Glyph.CHECK -> {
            val p = Path().apply { moveTo(w * 0.18f, h * 0.52f); lineTo(w * 0.42f, h * 0.74f); lineTo(w * 0.84f, h * 0.28f) }
            drawPath(p, c, style = st)
        }
    }
}

// ------------------------------------------------------------------------------------------------ keypad

private enum class KeyKind { PLAIN, ACTION, PRIMARY }

/**
 * One key: glass (radius 12) or, in EVA, the skin's chamfered pill; the primary key is the theme's button gradient
 * (EVA: the skin's striped button). Press = scale 0.96 + brighter fill; long press optional.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun KeyCap(
    modifier: Modifier, kind: KeyKind, description: String, onLong: (() -> Unit)? = null, onClick: () -> Unit,
    content: @Composable BoxScope.(ink: Color) -> Unit,
) {
    val tk = PulseTheme.tokens
    val skin = tk.look.skin
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val press = forced(if (pressed) 1f else 0f, stiffness = 900f, damping = 0.8f)
    val atm = tk.active(tk.atmos.train)
    val stops = tk.buttonStops(atm)
    val ink = when (kind) {
        KeyKind.PRIMARY -> skin?.buttonInk(atm, true) ?: com.deb.pulse.ui.theme.inkOnAll(stops, tk.text.ink)
        else -> tk.text.primary
    }
    Box(
        modifier.heightIn(min = 48.dp)
            .graphicsLayer { val s = 1f - 0.04f * press; scaleX = s; scaleY = s }
            .drawBehind {
                if (skin != null) {
                    val done = with(skin) { if (kind == KeyKind.PRIMARY) button(atm, true, pressed) else pill(if (kind == KeyKind.ACTION) 0.25f + 0.5f * press else 0.6f * press, true, atm.glow) }
                    if (done) return@drawBehind
                }
                val r = CornerRadius(PulseShapes.sDp.toPx())
                if (kind == KeyKind.PRIMARY) {
                    drawRoundRect(Brush.horizontalGradient(stops), cornerRadius = r)
                    drawRoundRect(Brush.verticalGradient(0f to tk.glass.shine(0.22f + 0.12f * press), 0.55f to Color.Transparent), cornerRadius = r)
                } else {
                    drawRoundRect(tk.glass.chipPlate, cornerRadius = r)
                    drawRoundRect(tk.glass.fill((if (kind == KeyKind.ACTION) 0.10f else 0.06f) + 0.10f * press), cornerRadius = r)
                    drawRoundRect(tk.glass.line(0.14f + 0.10f * press), cornerRadius = r, style = Stroke(1.dp.toPx()))
                }
            }
            .combinedClickable(interactionSource = src, indication = null, onLongClick = onLong, onClick = onClick)
            .semantics { contentDescription = description; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) { content(ink) }
}

/**
 * v1.2 workout keypad: replaces the system keyboard for kg / reps / time / distance. Digits, decimal point and
 * backspace; ± steps (weight by the exercise's plate step, long-press cycles it; reps by 1); Next moves to the next
 * field and on the last field completes the set ([completes]) or moves to the next set; optional RPE row; hide.
 * Drawn as a bottom panel in the screen's own column, so the list above shrinks and the active row stays visible.
 */
@Composable
fun WorkoutKeypad(
    title: String, subtitle: String, field: Keypad.Field, step: Double, lastField: Boolean, completes: Boolean,
    showRpe: Boolean, rpe: Double?,
    onKey: (Char) -> Unit, onBackspace: () -> Unit, onStep: (Int) -> Unit, onStepLong: (() -> Unit)?, onNext: () -> Unit,
    onRpe: (Double) -> Unit, onHide: () -> Unit, modifier: Modifier = Modifier,
) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val h = rememberHaptics()
    val skin = tk.look.skin
    val shape = if (skin != null) androidx.compose.ui.graphics.RectangleShape else PulseShapes.sheet
    val gap = PulseSpace.x2
    val stepText = Keypad.fmt(Keypad.stepFor(field, step), if (field == Keypad.Field.SEC || field == Keypad.Field.REPS) field else Keypad.Field.KG)
    val unit = when (field) { Keypad.Field.SEC -> " s"; Keypad.Field.MIN -> " min"; Keypad.Field.KM -> " km"; else -> "" }
    Column(
        modifier.fillMaxWidth().clip(shape).background(tk.surface.sheet)
            .drawBehind { drawLine(tk.glass.hairline, Offset(0f, 0.5f), Offset(size.width, 0.5f), 1.dp.toPx()) }
            .navigationBarsPadding()
            .padding(start = PulseSpace.x3, end = PulseSpace.x3, top = PulseSpace.x2, bottom = PulseSpace.x3)
            .semantics { contentDescription = "Workout keypad" },
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        Row(Modifier.fillMaxWidth().padding(start = PulseSpace.x1), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = ty.labelL, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = ty.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.size(48.dp).clip(PulseShapes.full).clickable { h.tick(); onHide() }.semantics { contentDescription = "Hide keypad"; role = Role.Button },
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp).drawBehind {
                    if (skin != null && with(skin) { pill(0f, true, tk.active(tk.atmos.train).glow) }) return@drawBehind
                    drawCircle(tk.glass.fill(0.08f)); drawCircle(tk.glass.line(0.14f), style = Stroke(1.dp.toPx()))
                }, contentAlignment = Alignment.Center) {
                    GlyphIcon(Glyph.CHEVRON_DOWN, tk.text.primary, 20.dp)
                }
            }
        }
        if (showRpe) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("RPE", style = ty.labelM.copy(color = tk.text.secondary), modifier = Modifier.width(32.dp).padding(start = PulseSpace.x1), maxLines = 1, softWrap = false)
            Keypad.RPE.forEach { v ->
                val sel = rpe != null && abs(rpe - v) < 1e-9
                RpeCell(TrainFmtRpe(v), sel, Modifier.weight(1f)) { h.tick(); onRpe(v) }
            }
        }
        val keyH = 52.dp
        @Composable fun digit(c: Char, m: Modifier) =
            KeyCap(m.height(keyH), KeyKind.PLAIN, if (c == '.') "Decimal point" else "$c", onClick = { h.tick(); onKey(c) }) { ink ->
                Text(if (c == '.') "." else "$c", style = ty.num.copy(fontSize = 24.sp, color = if (c == '.' && !field.decimals) tk.text.tertiary else ink), maxLines = 1)
            }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            digit('1', Modifier.weight(1f)); digit('2', Modifier.weight(1f)); digit('3', Modifier.weight(1f))
            KeyCap(Modifier.weight(1f).height(keyH), KeyKind.ACTION, "Minus $stepText$unit", onLong = onStepLong?.let { l -> { h.click(); l() } }, onClick = { h.tick(); onStep(-1) }) { ink ->
                Text("−$stepText", style = ty.labelL.copy(color = ink, fontSize = 16.sp), maxLines = 1, softWrap = false)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            digit('4', Modifier.weight(1f)); digit('5', Modifier.weight(1f)); digit('6', Modifier.weight(1f))
            KeyCap(Modifier.weight(1f).height(keyH), KeyKind.ACTION, "Plus $stepText$unit", onLong = onStepLong?.let { l -> { h.click(); l() } }, onClick = { h.tick(); onStep(1) }) { ink ->
                Text("+$stepText", style = ty.labelL.copy(color = ink, fontSize = 16.sp), maxLines = 1, softWrap = false)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            digit('7', Modifier.weight(1f)); digit('8', Modifier.weight(1f)); digit('9', Modifier.weight(1f))
            KeyCap(Modifier.weight(1f).height(keyH), KeyKind.ACTION, "Backspace", onClick = { h.tick(); onBackspace() }) { ink -> GlyphIcon(Glyph.BACKSPACE, ink, 24.dp) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            // halves, so the two digit keys line up with the columns above
            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) { digit('.', Modifier.weight(1f)); digit('0', Modifier.weight(1f)) }
            // one wide primary key: "Next →" between fields, "✓ Log set" on the last field of a live set
            val complete = lastField && completes
            KeyCap(Modifier.weight(1f).height(keyH), KeyKind.PRIMARY, if (complete) "Keypad: log set" else "Keypad: next", onClick = { h.click(); onNext() }) { ink ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (complete) { GlyphIcon(Glyph.CHECK, ink, 22.dp); Spacer(Modifier.width(PulseSpace.x2)) }
                    val label = if (complete) "Log set" else if (lastField) "Next set" else "Next"
                    val skinLabel = tk.look.skin?.controlLabel(label) ?: label
                    Text(skinLabel, style = (tk.look.skin?.controlStyle(ty.button.copy(color = ink)) ?: ty.button.copy(color = ink)), maxLines = 1, softWrap = false)
                    if (!complete) { Spacer(Modifier.width(PulseSpace.x2)); GlyphIcon(Glyph.ARROW, ink, 22.dp) }
                }
            }
        }
    }
}

private fun TrainFmtRpe(v: Double) = if (v == Math.floor(v)) v.toInt().toString() else v.toString()

@Composable
private fun RpeCell(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val skin = tk.look.skin
    val k = forced(if (selected) 1f else 0f, stiffness = 500f, damping = 0.8f)
    val accent = tk.readable(tk.metric.train)
    val fill = tk.metric.train
    Box(
        modifier.height(48.dp).clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .semantics { contentDescription = "RPE $text"; role = Role.Button; this.selected = selected },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxWidth().height(36.dp).drawBehind {
            if (skin != null && with(skin) { pill(k, true, tk.active(tk.atmos.train).glow) }) return@drawBehind
            val r = CornerRadius(PulseShapes.xsDp.toPx())
            drawRoundRect(tk.glass.fill(0.06f), cornerRadius = r)
            if (k > 0.01f) drawRoundRect(fill.copy(alpha = k), cornerRadius = r)
            drawRoundRect(if (k > 0.5f) fill else tk.glass.line(0.14f), cornerRadius = r, style = Stroke(1.dp.toPx()))
        }, contentAlignment = Alignment.Center) {
            val ink = if (selected && skin == null) tk.inkOn(fill) else if (selected) accent else tk.text.primary
            Text(text, style = ty.labelM.copy(color = ink, fontSize = 13.sp, letterSpacing = 0.sp), maxLines = 1, softWrap = false)
        }
    }
}

/**
 * Keeps [content] composed while it slides away and reveals it with a spring as the panel's height grows (so the
 * list above shrinks with it). Snaps when Pulse's Animations switch is off.
 */
@Composable
fun SlideUpPanel(visible: Boolean, content: @Composable () -> Unit) {
    val k = forced(if (visible) 1f else 0f, stiffness = Spring.StiffnessMediumLow, damping = 0.86f)
    if (k <= 0.001f && !visible) return
    Box(Modifier.fillMaxWidth().clipToBounds().layout { m, c ->
        val p = m.measure(c)
        val hh = (p.height * k.coerceIn(0f, 1f)).roundToInt()
        layout(p.width, hh) { p.place(0, 0) }
    }) { content() }
}

// ------------------------------------------------------------------------------------------------ notes

/** Small note button on an exercise card (lit when any note exists). 48 dp target, 20 dp glyph. */
@Composable
fun NoteButton(hasNote: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val h = rememberHaptics()
    Box(modifier.size(48.dp).clip(PulseShapes.full).clickable { h.tick(); onClick() }.semantics { contentDescription = "Exercise notes"; role = Role.Button },
        contentAlignment = Alignment.Center) {
        GlyphIcon(Glyph.NOTE, if (hasNote) tk.readable(tk.metric.train) else tk.text.secondary, 20.dp)
    }
}

/**
 * The pinned lines under an exercise: exercise note (pin, accent), routine note (pin, secondary, prefixed with the
 * routine's name), this workout's note (note glyph, swipe to delete) or, when empty, last session's note as a faint
 * italic placeholder (swipe to dismiss). Nothing renders when there's nothing to show.
 */
@Composable
fun PinnedNotes(
    exerciseNote: String, routineNote: String, routineName: String?, workoutNote: String, lastNote: String,
    modifier: Modifier = Modifier, onDeleteWorkoutNote: (() -> Unit)? = null, onOpen: (() -> Unit)? = null,
) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    var lastDismissed by remember(lastNote) { mutableStateOf(false) }
    val showLast = workoutNote.isBlank() && lastNote.isNotBlank() && !lastDismissed
    if (exerciseNote.isBlank() && routineNote.isBlank() && workoutNote.isBlank() && !showLast) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (exerciseNote.isNotBlank()) NoteLine(Glyph.PIN, tk.readable(tk.metric.train), onOpen) {
            Text(exerciseNote, style = ty.bodyS.copy(color = tk.text.primary), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (routineNote.isNotBlank()) NoteLine(Glyph.PIN, tk.text.secondary, onOpen) {
            Text(buildAnnotatedString {
                if (!routineName.isNullOrBlank()) withStyle(SpanStyle(color = tk.text.secondary)) { append(routineName); append(" · ") }
                withStyle(SpanStyle(color = tk.text.primary)) { append(routineNote) }
            }, style = ty.bodyS, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (workoutNote.isNotBlank()) SwipeAway(onDeleteWorkoutNote, "Delete") {
            NoteLine(Glyph.NOTE, tk.text.secondary, onOpen) {
                Text(workoutNote, style = ty.bodyS.copy(color = tk.text.primary), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        } else if (showLast) SwipeAway({ lastDismissed = true }, "Hide") {
            NoteLine(Glyph.NOTE, tk.text.secondary.copy(alpha = 0.6f), onOpen) {
                Text("Last time · $lastNote", style = ty.bodyS.copy(color = tk.text.secondary, fontStyle = FontStyle.Italic), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun NoteLine(g: Glyph, glyph: Color, onClick: (() -> Unit)?, text: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 24.dp).then(if (onClick != null) Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(g, glyph, 14.dp)
        Spacer(Modifier.width(PulseSpace.x2))
        Box(Modifier.weight(1f)) { text() }
    }
}

/** Horizontal swipe past 35 % of the width deletes ([onSwiped]); a short swipe springs back. A tinted "Delete" shows behind. */
@Composable
fun SwipeAway(onSwiped: (() -> Unit)?, label: String, content: @Composable () -> Unit) {
    if (onSwiped == null) { content(); return }
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val reduce = LocalReduceMotion.current
    val scope = rememberCoroutineScope()
    val x = remember { Animatable(0f) }
    var w by remember { mutableStateOf(1) }
    val h = rememberHaptics()
    val err = tk.status.error
    Box(Modifier.fillMaxWidth().onSizeChanged { w = it.width.coerceAtLeast(1) }) {
        val p = min(1f, abs(x.value) / (w * 0.35f))
        if (p > 0.01f) Box(Modifier.matchParentSize().clip(PulseShapes.xs).background(err.copy(alpha = 0.14f * p)).padding(horizontal = PulseSpace.x2),
            contentAlignment = if (x.value < 0) Alignment.CenterEnd else Alignment.CenterStart) {
            Text(label, style = ty.labelM.copy(color = tk.readable(err).copy(alpha = p)), maxLines = 1, softWrap = false)
        }
        Box(Modifier.offset { IntOffset(x.value.roundToInt(), 0) }.draggable(
            rememberDraggableState { d -> scope.launch { x.snapTo(x.value + d) } }, Orientation.Horizontal,
            onDragStopped = {
                if (abs(x.value) > w * 0.35f) {
                    h.click()
                    if (!reduce) withContext(ForceMotion) { x.animateTo(if (x.value < 0) -w.toFloat() else w.toFloat(), spring(stiffness = Spring.StiffnessMedium)) }
                    onSwiped(); x.snapTo(0f)
                } else if (reduce) x.snapTo(0f) else withContext(ForceMotion) { x.animateTo(0f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium)) }
            },
        )) { content() }
    }
}

/**
 * Compact note editor (in-screen bottom sheet over the scrim, the shared dialog card): type selector
 * (exercise / routine / this workout), one-line field, Save; Clear empties the selected note. [initial] = current
 * text per scope; [placeholderLast] = last session's workout note for the "This workout" placeholder.
 */
@Composable
fun NoteEditorSheet(
    exerciseName: String, routineName: String?, scopes: List<Notes.Scope>, start: Notes.Scope, initial: Map<Notes.Scope, String>,
    placeholderLast: String, onSave: (Map<Notes.Scope, String>) -> Unit, onDismiss: () -> Unit,
) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    var scope by remember { mutableStateOf(if (start in scopes) start else scopes.first()) }
    val drafts = remember { mutableStateMapOf<Notes.Scope, String>().apply { scopes.forEach { put(it, initial[it].orEmpty()) } } }
    val cur = drafts[scope].orEmpty()
    val changed = { scopes.associateWith { drafts[it].orEmpty() }.filter { (k, v) -> Notes.clean(v) != Notes.clean(initial[k].orEmpty()) } }
    val save = DialogAction("Save", { onSave(changed()); onDismiss() })
    val clear = if (cur.isNotBlank()) DialogAction("Clear", { drafts[scope] = ""; onSave(changed()); onDismiss() }, ButtonKind.Secondary)
        else DialogAction(TrainDialogs.CANCEL, onDismiss, ButtonKind.Secondary)
    BottomSheetScrim(onDismiss) { m ->
        PulseDialogCard("Note", save, m, body = exerciseName, dismiss = clear, a = tk.atmos.train) {
            Row(horizontalArrangement = Arrangement.spacedBy(PulseSpace.chipGap)) {
                scopes.forEach { s -> Chip(s.label, s == scope) { scope = s } }
            }
            Text(Notes.help(scope, exerciseName, routineName), style = ty.bodyS.copy(color = tk.text.secondary))
            TextInput(cur, { drafts[scope] = it.take(Notes.MAX) }, when (scope) {
                Notes.Scope.EXERCISE -> "e.g. bench on 4, pulley 12"
                Notes.Scope.ROUTINE -> "e.g. 3 s down, pause at the bottom"
                Notes.Scope.WORKOUT -> placeholderLast.takeIf { it.isNotBlank() }?.let { "Last time: $it" } ?: "How did it feel?"
            }, Modifier.fillMaxWidth())
        }
    }
}

/** Scrim + a bottom-aligned card slot (in the screen's own tree, like the Finish sheet). Tap outside dismisses. */
@Composable
fun BottomSheetScrim(onDismiss: () -> Unit, content: @Composable (Modifier) -> Unit) {
    val tk = PulseTheme.tokens
    val reduce = LocalReduceMotion.current
    val a = remember { Animatable(0f) }
    LaunchedEffect(reduce) { if (reduce) a.snapTo(1f) else withContext(ForceMotion) { a.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)) } }
    val k = a.value
    Box(
        Modifier.fillMaxSize().background(tk.surface.scrim.let { if (it.alpha < 0.5f) it.copy(alpha = 0.6f) else it }.let { it.copy(alpha = it.alpha * k) })
            .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        content(
            Modifier.navigationBarsPadding().imePadding().padding(PulseSpace.x2)
                .graphicsLayer { translationY = (1f - k) * 80.dp.toPx(); alpha = k }
                .clickable(remember { MutableInteractionSource() }, indication = null) {},
        )
    }
}

// ------------------------------------------------------------------------------------------------ swap

/** "Just today" or "Update routine" after picking a swap in a workout started from a routine. Scrim tap cancels. */
@Composable
fun SwapChoiceSheet(fromName: String, toName: String, routineName: String, onToday: () -> Unit, onForGood: () -> Unit, onCancel: () -> Unit) {
    val tk = PulseTheme.tokens
    BottomSheetScrim(onCancel) { m ->
        PulseDialogCard("Swap for today or for good?", DialogAction("Update routine", onForGood), m,
            body = "$toName replaces $fromName. Update $routineName too, or just this workout?",
            dismiss = DialogAction("Just today", onToday, ButtonKind.Secondary), a = tk.atmos.train)
    }
}

// ------------------------------------------------------------------------------------------------ injuries

/** Small caution marker: triangle + the area ("Left shoulder") in the warning colour; tap opens safer swaps. */
@Composable
fun CautionMark(flags: List<Injury>, modifier: Modifier = Modifier, compact: Boolean = false, onClick: () -> Unit) {
    if (flags.isEmpty()) return
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val c = tk.readable(tk.status.warn)
    val desc = InjuryMap.reason(flags) + ". Swap for safer"
    if (compact) {
        Box(modifier.size(width = 32.dp, height = 48.dp).clip(PulseShapes.full).clickable(onClick = onClick).semantics { contentDescription = desc; role = Role.Button }, contentAlignment = Alignment.Center) {
            GlyphIcon(Glyph.CAUTION, c, 18.dp)
        }
        return
    }
    Row(modifier.heightIn(min = 32.dp).clip(PulseShapes.full).clickable(onClick = onClick).semantics { contentDescription = desc; role = Role.Button }
        .padding(end = PulseSpace.x2), verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(Glyph.CAUTION, c, 14.dp)
        Spacer(Modifier.width(6.dp))
        Text(flags.first().label + if (flags.size > 1) " +${flags.size - 1}" else "", style = ty.labelM.copy(color = c, letterSpacing = 0.1.sp), maxLines = 1, softWrap = false)
        Text(" · Swap", style = ty.labelM.copy(color = tk.text.secondary, letterSpacing = 0.1.sp), maxLines = 1, softWrap = false)
    }
}

/** Safer swaps for an exercise that loads a tagged area: up to four alternatives, or an honest "none" line. */
@Composable
fun SaferSwapSheet(e: Exercise, flags: List<Injury>, alternatives: List<Exercise>, onPick: (Exercise) -> Unit, onDismiss: () -> Unit) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    BottomSheetScrim(onDismiss) { m ->
        PulseDialogCard("Safer swaps", DialogAction("Keep it", onDismiss, ButtonKind.Secondary), m,
            body = "${e.name}: ${InjuryMap.reason(flags).replaceFirstChar { it.lowercase() }}." +
                if (alternatives.isEmpty()) "" else " These train the same muscles with less load there.", a = tk.atmos.train) {
            if (alternatives.isEmpty()) Text("No safer swap in your library. Go light and pain-free, or ask your coach.", style = ty.body.copy(color = tk.text.secondary))
            else Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.x1)) {
                alternatives.forEach { a ->
                    Row(Modifier.fillMaxWidth().clip(PulseShapes.m).background(tk.glass.fill(0.05f)).clickable { onPick(a) }
                        .padding(PulseSpace.x2), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).clip(PulseShapes.xs).background(tk.surface.media)) {
                            com.deb.pulse.ui.fx.ExerciseFigure(remember(a.id) { a.moveSpec() }, Modifier.fillMaxSize())
                        }
                        Column(Modifier.weight(1f).padding(start = PulseSpace.x3)) {
                            Text(a.name, style = ty.labelL, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${a.primary} · ${a.equipment}", style = ty.bodyS, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        GlyphIcon(Glyph.ARROW, tk.text.secondary, 18.dp)
                    }
                }
            }
        }
    }
}

/**
 * Settings › Profile › Injuries: tagged areas with Left / Right / Both and Healed; untagged areas as add chips.
 * Rule-based: Pulse marks exercises that load a tagged area and offers safer swaps; routines are never changed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InjuriesCard(injuries: List<Injury>, onSet: (BodyArea, Side) -> Unit, onHeal: (BodyArea) -> Unit) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    com.deb.pulse.ui.screens.SettingsCard {
        com.deb.pulse.ui.screens.CardEyebrow("Injuries")
        Spacer(Modifier.height(PulseSpace.x1))
        Text("Exercises that load a tagged area get a caution mark and safer swaps. Nothing is removed from your routines.",
            style = ty.bodyS.copy(color = tk.text.secondary))
        injuries.forEach { i ->
            Spacer(Modifier.height(PulseSpace.x3))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(Glyph.CAUTION, tk.readable(tk.status.warn), 16.dp)
                Spacer(Modifier.width(PulseSpace.x2))
                Text(i.label, style = ty.labelL, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                com.deb.pulse.ui.screens.TextAction("Healed") { onHeal(i.area) }
            }
            if (i.area.sided) Row(Modifier.padding(start = 24.dp), horizontalArrangement = Arrangement.spacedBy(PulseSpace.chipGap)) {
                Side.entries.forEach { s -> Chip(s.label, i.side == s) { onSet(i.area, s) } }
            }
        }
        val free = BodyArea.entries.filter { a -> injuries.none { it.area == a } }
        if (free.isNotEmpty()) {
            Spacer(Modifier.height(PulseSpace.x3))
            Text(if (injuries.isEmpty()) "Tag an area" else "Add another", style = ty.labelM.copy(color = tk.text.secondary))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(PulseSpace.chipGap)) {
                free.forEach { a -> Chip("+ " + a.label, false) { onSet(a, Side.BOTH) } }
            }
        }
    }
}

/** Live wrapper for Settings: reads and writes the Pinboard. */
@Composable
fun InjuriesSettings() {
    val injuries by com.deb.pulse.train.Pinboard.injuries.collectAsState()
    InjuriesCard(injuries, { a, s -> com.deb.pulse.train.Pinboard.setInjury(a, s, System.currentTimeMillis()) }) { a ->
        com.deb.pulse.train.Pinboard.heal(a, System.currentTimeMillis())
    }
}


@Suppress("unused") private val unusedAlign = TextAlign.Center

/**
 * Keypad value cell for the routine editor (same look as the live set cells): lit outline + typed text while
 * focused; scrolls itself above the keypad once the panel is up.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun KeyCell(text: String?, placeholder: String, focused: Boolean, buffer: String, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val bring = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    LaunchedEffect(focused) { if (focused) { kotlinx.coroutines.delay(360); runCatching { bring.bringIntoView() } } }
    val lit = forcedTween(if (focused) 1f else 0f, 160)
    val accent = tk.readable(tk.metric.train)
    Box(
        modifier.heightIn(min = 48.dp).clip(PulseShapes.s).background(tk.glass.fill(if (focused) 0.12f else 0.07f))
            .then(if (lit > 0.01f) Modifier.border(1.5.dp, accent.copy(alpha = lit), PulseShapes.s) else Modifier)
            .bringIntoViewRequester(bring)
            .clickable(onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        val shown = if (focused) buffer else text.orEmpty()
        if (shown.isEmpty()) Text(placeholder, style = ty.mid.copy(color = tk.text.secondary), maxLines = 1)
        else Text(shown, style = ty.mid.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
    }
}

