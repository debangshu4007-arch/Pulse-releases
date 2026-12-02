package com.deb.pulse.ui.train

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.TrainMath
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.GradientPill
import com.deb.pulse.ui.fx.LiquidRuler
import com.deb.pulse.ui.fx.RulerMath
import com.deb.pulse.ui.fx.SquircleShape
import com.deb.pulse.ui.PulseTheme
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace

/** One editable number of a set (kg, reps, seconds, km, minutes) and how its ruler is scaled. */
enum class SetField(val label: String, val unit: String, val step: Double, val major: Int, val max: Double, val decimals: Boolean) {
    KG("kg", "kg", 1.25, 4, 400.0, true), REPS("Reps", "reps", 1.0, 5, 100.0, false),
    SEC("Time", "sec", 5.0, 6, 3600.0, false), KM("km", "km", 0.1, 10, 100.0, true), MIN("Min", "min", 0.5, 10, 600.0, true);

    fun get(s: LoggedSet): Double? = when (this) { KG -> s.kg; REPS -> s.reps?.toDouble(); SEC -> s.sec?.toDouble(); KM -> s.km; MIN -> s.sec?.let { it / 60.0 } }
    fun put(s: LoggedSet, v: Double?): LoggedSet = when (this) {
        KG -> s.copy(kg = v); REPS -> s.copy(reps = v?.toInt()); SEC -> s.copy(sec = v?.toInt()); KM -> s.copy(km = v); MIN -> s.copy(sec = v?.let { (it * 60).toInt() })
    }
    fun fmt(v: Double?): String = when {
        v == null -> "—"; this == SEC -> TrainMath.clock(v.toInt()); decimals -> TrainMath.kg(v); else -> v.toLong().toString()
    }

    fun displayLabel(units: UnitSystem): String = if (this == KG && units == UnitSystem.IMPERIAL) "lb" else label
    fun displayUnit(units: UnitSystem): String = if (this == KG && units == UnitSystem.IMPERIAL) "lb" else unit
    fun displayStep(units: UnitSystem): Double = if (this == KG && units == UnitSystem.IMPERIAL) 2.5 else step
    fun displayMax(units: UnitSystem): Double = if (this == KG && units == UnitSystem.IMPERIAL) 900.0 else max
    fun displayGet(s: LoggedSet, units: UnitSystem): Double? =
        if (this == KG) s.kg?.let { TrainMath.displayMass(it, units) } else get(s)
    fun displayPut(s: LoggedSet, v: Double?, units: UnitSystem): LoggedSet =
        if (this == KG) s.copy(kg = v?.let { TrainMath.storageKg(it, units) }) else put(s, v)

    companion object {
        fun forType(t: ExerciseType) = when (t) {
            ExerciseType.DURATION -> listOf(SEC); ExerciseType.DISTANCE -> listOf(KM, MIN); else -> listOf(KG, REPS)
        }
    }
}

/**
 * v0.5 set editor: the ref 1 liquid neon ruler for kg / reps (or time / distance) with a huge thin readout.
 * Drag or fling the ruler, tap the number to type it, or nudge with the ± pills; Done writes the set.
 */
@Composable
fun RulerSheet(title: String, setLabel: String, type: ExerciseType, initial: LoggedSet, prev: LoggedSet?, start: SetField, onDismiss: () -> Unit, units: UnitSystem = UnitSystem.METRIC, onDone: (LoggedSet) -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { onDismiss() }, contentAlignment = Alignment.BottomCenter) {
            RulerPickerContent(title, setLabel, type, initial, prev, start, Modifier.navigationBarsPadding().imePadding().padding(10.dp)
                .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) { }, units, onDone)
        }
    }
}

@Composable
fun RulerPickerContent(title: String, setLabel: String, type: ExerciseType, initial: LoggedSet, prev: LoggedSet?, start: SetField, modifier: Modifier = Modifier, units: UnitSystem = UnitSystem.METRIC, onDone: (LoggedSet) -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val fields = SetField.forType(type)
    var field by remember { mutableStateOf(if (start in fields) start else fields.first()) }
    var set by remember { mutableStateOf(initial.let { s -> fields.fold(s) { acc, f -> if (f.get(acc) == null) f.put(acc, prev?.let { f.get(it) } ?: if (f == SetField.REPS) 8.0 else if (f == SetField.KG) 20.0 else 0.0) else acc } }) }
    val v = field.displayGet(set, units) ?: 0.0
    val step = field.displayStep(units)
    val max = field.displayMax(units)
    fun setV(x: Double) { set = field.displayPut(set, RulerMath.snap(x, step, 0.0, max).let { if (field.decimals) it else Math.round(it).toDouble() }, units) }
    GlassCard(modifier.fillMaxWidth(), a = tk.atmos.train, glow = 0.3f, shape = PulseShapes.xl, padding = 20.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Eyebrow(setLabel, tk.metric.train)
                    Text(title, style = ty.title.copy(fontSize = 16.sp), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                fields.forEach { f -> Chip(f.displayLabel(units), f == field, tk.metric.train, Modifier.padding(start = 8.dp)) { field = f } }
            }
            Row(Modifier.fillMaxWidth().height(300.dp), verticalAlignment = Alignment.CenterVertically) {
                LiquidRuler(
                    v, { setV(it) }, step, 0.0, max, field.major, tk.atmos.train, Modifier.weight(0.56f),
                    labelFmt = { x -> if (field == SetField.SEC) TrainMath.clock(x.toInt()) else if (field.decimals) TrainMath.kg(x) else x.toLong().toString() },
                )
                Column(Modifier.weight(0.44f), horizontalAlignment = Alignment.Start) {
                    Readout(field, v) { setV(it) }
                    Text(field.displayUnit(units), style = ty.title.copy(color = tk.text.secondary))
                    if (prev != null) {
                        Box(Modifier.padding(top = 14.dp)) {
                            GlassPill("Last " + TrainMath.formatSet(prev, type, units), tk.readable(tk.metric.train), height = 44.dp, upper = false) { fields.forEach { f -> f.get(prev)?.let { pv -> set = f.put(set, pv) } } }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val big = step * field.major
                GlassPill("−" + field.fmt(big).removeSuffix(".0"), tk.text.primary, Modifier.weight(1f), height = 48.dp, upper = false) { setV(v - big) }
                GlassPill("−" + field.fmt(step), tk.text.primary, Modifier.weight(1f), height = 48.dp, upper = false) { setV(v - step) }
                GlassPill("+" + field.fmt(step), tk.text.primary, Modifier.weight(1f), height = 48.dp, upper = false) { setV(v + step) }
                GlassPill("+" + field.fmt(big).removeSuffix(".0"), tk.text.primary, Modifier.weight(1f), height = 48.dp, upper = false) { setV(v + big) }
            }
            GradientPill("Done", tk.atmos.train, Modifier.fillMaxWidth(), height = 52.dp, upper = false) { onDone(set) }
        }
    }
}

/** Huge thin lime number; tap it to type the value. */
@Composable
private fun Readout(field: SetField, v: Double, onTyped: (Double) -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    var editing by remember { mutableStateOf(false) }
    var text by remember(field) { mutableStateOf("") }
    val fr = remember { FocusRequester() }
    val style = ty.display.copy(color = tk.readable(tk.metric.train, com.deb.pulse.ui.theme.ColorMath.AA_TEXT), fontSize = ty.display.fontSize * if (field == SetField.SEC) 0.62f else 0.95f)
    if (!editing) {
        Text(field.fmt(v), style = style, maxLines = 1, modifier = Modifier.clickable { text = if (field == SetField.SEC) v.toLong().toString() else field.fmt(v); editing = true })
    } else {
        LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
        BasicTextField(
            text, { t -> text = t.filter { it.isDigit() || (field.decimals && (it == '.' || it == ',')) }.take(6) },
            singleLine = true, textStyle = style.copy(textAlign = TextAlign.Start), cursorBrush = SolidColor(tk.metric.train),
            keyboardOptions = KeyboardOptions(keyboardType = if (field.decimals) KeyboardType.Decimal else KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { text.replace(',', '.').toDoubleOrNull()?.let(onTyped); editing = false }),
            modifier = Modifier.width(150.dp).focusRequester(fr),
        )
    }
}

