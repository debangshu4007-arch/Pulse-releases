package com.deb.pulse.ui.train

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deb.pulse.ui.fx.glass
import com.deb.pulse.train.PrKind
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.TrainMath
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.ForceMotion
import com.deb.pulse.ui.components.rememberHaptics
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.DialogAction
import com.deb.pulse.ui.theme.MenuItem
import com.deb.pulse.ui.theme.PulseDialog
import com.deb.pulse.ui.theme.PulseMenu
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Float animated with Pulse's own motion rules (plays at system animator scale 0; snaps when Animations is off). */
@Composable
fun forced(target: Float, stiffness: Float = Spring.StiffnessMediumLow, damping: Float = 0.8f): Float {
    val reduce = LocalReduceMotion.current
    val a = remember { Animatable(target) }
    LaunchedEffect(target, reduce) {
        if (reduce) a.snapTo(target) else withContext(ForceMotion) { a.animateTo(target, spring(dampingRatio = damping, stiffness = stiffness)) }
    }
    return a.value
}

/** 0→1 progress for a colour/tint change, same rules as [forced]. */
@Composable
fun forcedTween(target: Float, ms: Int = 260): Float {
    val reduce = LocalReduceMotion.current
    val a = remember { Animatable(target) }
    LaunchedEffect(target, reduce) {
        if (reduce) a.snapTo(target) else withContext(ForceMotion) { a.animateTo(target, tween(ms, easing = FastOutSlowInEasing)) }
    }
    return a.value
}

fun mix(a: Color, b: Color, t: Float) = lerp(a, b, t.coerceIn(0f, 1f))

/** Legacy (v0.9) atmosphere for an accent colour. Kept for callers outside ui/train; train code uses [atmosOf]. */
fun atmosFor(c: Color): com.deb.pulse.ui.fx.Atmos = when (c) {
    P.Green, P.Lime -> com.deb.pulse.ui.fx.Atmo.Train
    P.Cyan, P.Teal, P.Blue -> com.deb.pulse.ui.fx.Atmo.Rest
    P.Orange, P.Yellow -> com.deb.pulse.ui.fx.Atmo.Strain
    P.Purple, P.Pink -> com.deb.pulse.ui.fx.Atmo.Sleep
    P.Red -> com.deb.pulse.ui.fx.Atmo.RecoveryLow
    else -> com.deb.pulse.ui.fx.Atmo.Graphite
}

/** v1.0: the theme's atmosphere for a token accent (train accents map to the Train palette of the active theme). */
@Composable
fun atmosOf(c: Color): com.deb.pulse.ui.fx.Atmos {
    val tk = PulseTheme.tokens
    return when (c) {
        tk.metric.train, tk.hue.lime, tk.hue.green -> tk.atmos.train
        tk.hue.cyan, tk.hue.teal, tk.hue.blue -> tk.atmos.rest
        tk.hue.orange, tk.hue.yellow -> tk.atmos.strain
        tk.hue.purple, tk.hue.pink -> tk.atmos.sleep
        tk.status.error -> tk.atmos.recoveryLow
        else -> tk.atmos.train
    }
}

/** v1.0 header: glass back pill, one 11 sp overline eyebrow (the screen's only caps), headline title. */
@Composable
fun ScreenHeader(title: String, onBack: (() -> Unit)? = null, subtitle: String? = null, actions: @Composable () -> Unit = {}) =
    com.deb.pulse.ui.theme.OnPage { ScreenHeaderInk(title, onBack, subtitle, actions) }

@Composable
private fun ScreenHeaderInk(title: String, onBack: (() -> Unit)?, subtitle: String?, actions: @Composable () -> Unit) {
    val ty = PulseTheme.type
    val tk = PulseTheme.tokens
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp)) {
        if (onBack != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.deb.pulse.ui.fx.BackPill("Back", onClick = onBack)
                Spacer(Modifier.weight(1f))
                actions()
            }
            Gap(12.dp)
            if (!subtitle.isNullOrEmpty()) Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(subtitle), style = ty.overline.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(title, style = ty.big, maxLines = 2)
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (!subtitle.isNullOrEmpty()) Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(subtitle), style = ty.overline.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                Text(title, style = ty.big, maxLines = 1)
            }
            actions()
        }
    }
}

/** Filter / choice chip (sentence case). Neutral colours select in the theme's train accent. */
@Composable
fun Chip(text: String, selected: Boolean = false, color: Color = Color.Unspecified, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val c = if (color == Color.Unspecified || color == tk.text.primary || color == tk.text.secondary || color == P.White || color == P.Grey) tk.metric.train else color
    com.deb.pulse.ui.fx.GlassChip(text, selected, c, modifier.heightIn(min = 40.dp), upper = false, onClick = onClick)
}

/**
 * Secondary (glass) or primary ([filled], gradient in the accent's atmosphere) pill, sentence case. A neutral
 * [color] gives primary-text glass; an accent is drawn AA-readable on the glass.
 */
@Composable
fun SmallButton(text: String, color: Color = Color.Unspecified, modifier: Modifier = Modifier, filled: Boolean = false, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    if (filled) com.deb.pulse.ui.fx.GradientPill(text, atmosOf(color), modifier, height = 44.dp, upper = false, onClick = onClick)
    else {
        val accent = when (color) {
            Color.Unspecified, tk.text.primary -> tk.text.primary
            tk.text.secondary -> tk.text.secondary
            else -> tk.readable(color)
        }
        com.deb.pulse.ui.fx.GlassPill(text, accent, modifier, height = 44.dp, upper = false, onClick = onClick)
    }
}

/** Small tag (PR, Custom, muscle). Sentence case, 11 sp Medium, capsule, AA text on its tint. */
@Composable
fun Badge(text: String, color: Color, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val fill = color.copy(alpha = 0.14f)
    val ink = com.deb.pulse.ui.theme.ColorMath.ensureContrast(color, listOf(com.deb.pulse.ui.theme.ColorMath.over(fill, tk.surface.tile),
        com.deb.pulse.ui.theme.ColorMath.over(fill, tk.glass.surfaceUnder)), com.deb.pulse.ui.theme.ColorMath.AA_TEXT)
    Box(modifier.height(20.dp).clip(PulseShapes.full).background(fill).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, style = ty.labelM.copy(fontSize = 11.sp, letterSpacing = 0.2.sp, color = ink), maxLines = 1, softWrap = false)
    }
}

/** PR kind → data hue (a chart-like encoding, not decoration). */
@Composable
fun prColor(k: PrKind): Color {
    val tk = PulseTheme.tokens
    return when (k) {
        PrKind.HEAVIEST -> tk.hue.orange; PrKind.E1RM -> tk.hue.yellow; PrKind.SET_VOLUME -> tk.hue.cyan; PrKind.SESSION_VOLUME -> tk.hue.teal
        PrKind.REPS -> tk.hue.pink; PrKind.DURATION, PrKind.DISTANCE -> tk.hue.purple
    }
}

/** Set kind → text colour (AA on tiles): warm-up, normal, drop, failure. */
@Composable
fun kindColor(k: SetKind): Color {
    val tk = PulseTheme.tokens
    return when (k) {
        SetKind.WARMUP -> tk.readable(tk.hue.yellow); SetKind.NORMAL -> tk.text.primary
        SetKind.DROP -> tk.readable(tk.hue.purple); SetKind.FAILURE -> tk.readable(tk.status.error)
    }
}

/** Text input on glass (radius 12, 48 dp tall). */
@Composable
fun TextInput(
    value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    style: TextStyle = PulseTheme.type.body, singleLine: Boolean = true, secret: Boolean = false,
) {
    val tk = PulseTheme.tokens
    Box(modifier.heightIn(min = 48.dp).clip(PulseShapes.s).background(tk.glass.fill(0.06f)).border(1.dp, tk.glass.line(0.12f), PulseShapes.s)
        .padding(horizontal = 16.dp, vertical = 12.dp), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) Text(placeholder, style = style.copy(color = tk.text.secondary), maxLines = 1)
        BasicTextField(
            value, onChange, singleLine = singleLine, textStyle = style.copy(color = tk.text.primary), cursorBrush = SolidColor(tk.readable(tk.metric.train)),
            keyboardOptions = KeyboardOptions(imeAction = if (singleLine) ImeAction.Done else ImeAction.Default,
                keyboardType = if (secret) androidx.compose.ui.text.input.KeyboardType.Password else androidx.compose.ui.text.input.KeyboardType.Unspecified,
                autoCorrectEnabled = if (secret) false else null),
            visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Numeric cell (kg / reps / seconds). Keeps its own text while typing ("72." stays "72."), resyncs when the value
 * changes from outside (pre-fill, PREVIOUS tap). [placeholder] shows the previous-session value in grey, like Hevy.
 */
@Composable
fun NumField(
    value: Double?, onValue: (Double?) -> Unit, decimals: Boolean, placeholder: String,
    modifier: Modifier = Modifier, width: Dp = 64.dp, done: Boolean = false,
) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    fun fmt(v: Double?) = when { v == null -> ""; decimals -> TrainMath.kg(v); else -> v.toLong().toString() }
    fun parse(s: String): Double? = s.replace(',', '.').toDoubleOrNull()
    var text by remember { mutableStateOf(fmt(value)) }
    LaunchedEffect(value) { if (parse(text) != value) text = fmt(value) }
    val bg = if (done) Color.Transparent else tk.glass.fill(0.07f)
    Box(modifier.width(width).heightIn(min = 48.dp).clip(PulseShapes.s).background(bg).padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        if (text.isEmpty()) Text(placeholder, style = ty.mid.copy(color = tk.text.secondary, fontSize = ty.mid.fontSize * 0.9f), textAlign = TextAlign.Center)
        BasicTextField(
            text,
            { t ->
                val clean = t.filter { it.isDigit() || (decimals && (it == '.' || it == ',')) }.take(7)
                text = clean; onValue(parse(clean))
            },
            singleLine = true,
            textStyle = ty.mid.copy(color = tk.text.primary, textAlign = TextAlign.Center, fontSize = ty.mid.fontSize * 0.9f),
            cursorBrush = SolidColor(tk.readable(tk.metric.train)),
            keyboardOptions = KeyboardOptions(keyboardType = if (decimals) KeyboardType.Decimal else KeyboardType.Number, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** − value + with 48 dp glass buttons. */
@Composable
fun Stepper(text: String, onMinus: () -> Unit, onPlus: () -> Unit, modifier: Modifier = Modifier) {
    val h = rememberHaptics()
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        com.deb.pulse.ui.fx.GlassPill("−", tk.text.primary, Modifier.widthIn(min = 48.dp), height = 44.dp, upper = false) { h.tick(); onMinus() }
        Text(text, style = ty.num.copy(fontSize = ty.num.fontSize * 0.8f), modifier = Modifier.padding(horizontal = 12.dp), maxLines = 1, softWrap = false)
        com.deb.pulse.ui.fx.GlassPill("+", tk.text.primary, Modifier.widthIn(min = 48.dp), height = 44.dp, upper = false) { h.tick(); onPlus() }
    }
}

/**
 * v1.0 (review #3): what each train dialog's buttons do, pure so it is unit-tested. Confirm runs the action and
 * then closes; Cancel only closes. Labels are sentence case.
 */
object TrainDialogs {
    const val CANCEL = "Cancel"
    fun confirm(text: String, destructive: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) =
        DialogAction(text, { onConfirm(); onDismiss() }, if (destructive) ButtonKind.Destructive else ButtonKind.Primary) to
            DialogAction(CANCEL, onDismiss, ButtonKind.Secondary)
    fun prompt(text: String, value: () -> String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) =
        DialogAction(text, { onConfirm(value().trim()); onDismiss() }) to DialogAction(CANCEL, onDismiss, ButtonKind.Secondary)
    fun rest(sec: () -> Int, onSet: (Int) -> Unit, onDismiss: () -> Unit) =
        DialogAction("Set", { onSet(sec()); onDismiss() }) to DialogAction(CANCEL, onDismiss, ButtonKind.Secondary)
    fun plates(onDismiss: () -> Unit) = DialogAction("Done", onDismiss)
    fun custom(name: String, onSave: () -> Unit, onDismiss: () -> Unit) =
        DialogAction("Save", onSave, enabled = name.isNotBlank()) to DialogAction(CANCEL, onDismiss, ButtonKind.Secondary)
}

/** Confirm dialog (stock AlertDialog replaced by PulseDialog). [destructive] tints the confirm button error. */
@Composable
fun Confirm(title: String, body: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, destructive: Boolean = true) {
    val tk = PulseTheme.tokens
    val (ok, cancel) = TrainDialogs.confirm(confirm, destructive, onConfirm, onDismiss)
    PulseDialog(title, onDismiss, ok, body = body, dismiss = cancel, a = tk.atmos.train)
}

/** Simple name prompt (new folder, rename). */
@Composable
fun Prompt(title: String, initial: String, confirm: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    val tk = PulseTheme.tokens
    var v by remember { mutableStateOf(initial) }
    val (ok, cancel) = TrainDialogs.prompt(confirm, { v }, onConfirm, onDismiss)
    PulseDialog(title, onDismiss, ok, dismiss = cancel, a = tk.atmos.train) {
        TextInput(v, { v = it }, "Name", Modifier.fillMaxWidth())
    }
}

/** Menu row for [TrainMenu]. */
fun menuItem(text: String, destructive: Boolean = false, onClick: () -> Unit) = MenuItem(text, onClick, destructive)

/** 48 dp glass ⋮ button that opens a [PulseMenu] (stock DropdownMenu replaced). */
@Composable
fun TrainMenu(description: String, items: List<MenuItem>, modifier: Modifier = Modifier, glassButton: Boolean = false) {
    val tk = PulseTheme.tokens
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Box(
            Modifier.size(48.dp).then(if (glassButton) Modifier.glass(androidx.compose.foundation.shape.CircleShape, fill = 0.08f) else Modifier)
                .clip(androidx.compose.foundation.shape.CircleShape).clickable { open = true }
                .semantics { contentDescription = description; role = Role.Button },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.MoreVert, null, tint = if (glassButton) tk.text.primary else tk.text.secondary, modifier = Modifier.size(20.dp)) }
        PulseMenu(open, { open = false }, items)
    }
}

/** Section header: one 11 sp overline in secondary text (never a hue; [color] kept for old call sites). */
@Composable
fun Section(text: String, @Suppress("UNUSED_PARAMETER") color: Color = Color.Unspecified, action: (@Composable () -> Unit)? = null) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(top = 12.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(text), style = ty.overline.copy(color = tk.text.secondary), modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        action?.invoke()
    }
}

/** Card eyebrow: the card's one caps label (11 sp overline, secondary or an AA accent). */
@Composable
fun Eyebrow(text: String, color: Color = Color.Unspecified, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(text), style = ty.overline.copy(color = if (color == Color.Unspecified) tk.text.secondary else tk.readable(color)), modifier = modifier,
        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
}

/** Stat: sentence-case 12 sp label, numeral, lowercase 13 sp unit. */
@Composable
fun StatCell(label: String, value: String, unit: String = "", color: Color = Color.Unspecified, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    Column(modifier) {
        Text(label, style = ty.labelM.copy(color = tk.text.secondary, letterSpacing = 0.1.sp), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = ty.num.copy(color = if (color == Color.Unspecified) tk.text.primary else tk.readable(color), fontSize = ty.num.fontSize * 0.8f), maxLines = 1, softWrap = false)
            if (unit.isNotEmpty()) Text(" $unit", style = ty.unit, modifier = Modifier.padding(bottom = 3.dp), maxLines = 1, softWrap = false)
        }
    }
}

@Composable
fun Gap(h: Dp = 12.dp) = Spacer(Modifier.height(h))

object Fmt {
    private val day = DateTimeFormatter.ofPattern("EEE d MMM")
    private val dayYear = DateTimeFormatter.ofPattern("EEE d MMM yyyy")
    private val hm = DateTimeFormatter.ofPattern("HH:mm")
    fun date(ms: Long): String {
        val d = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
        return if (d.year == java.time.LocalDate.now().year) d.format(day) else d.format(dayYear)
    }
    fun time(ms: Long): String = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(hm)
    /** v1.0 units: "1 h 05 min" / "42 min" (lowercase, spaced). */
    fun duration(ms: Long): String {
        val m = (ms / 60_000).coerceAtLeast(0)
        return if (m >= 60) "${m / 60} h ${"%02d".format(m % 60)} min" else "$m min"
    }
    fun clock(ms: Long): String = TrainMath.clock((ms / 1000).toInt().coerceAtLeast(0))
    fun volume(kg: Double): String = if (kg >= 10_000) "%,.0f".format(kg) else TrainMath.kg(TrainMath.round1(kg))
    fun rest(sec: Int): String = if (sec <= 0) "Off" else if (sec < 60) "$sec s" else if (sec % 60 == 0) "${sec / 60} min" else "${sec / 60} min ${sec % 60} s"
}

@Composable
fun Divider() { val tk = PulseTheme.tokens; Box(Modifier.fillMaxWidth().height(1.dp).background(tk.glass.line(0.08f))) }

@Composable
fun RowGap() = Spacer(Modifier.width(8.dp))

val HSpace = Arrangement.spacedBy(8.dp)
