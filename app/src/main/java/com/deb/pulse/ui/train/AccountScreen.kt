package com.deb.pulse.ui.train

import android.app.Activity
import android.app.DatePickerDialog
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.score.Sex
import com.deb.pulse.train.TrainMath
import com.deb.pulse.train.data.Cloud
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.RingGauge
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.components.sweep
import com.deb.pulse.ui.screens.CardEyebrow
import com.deb.pulse.ui.screens.Chevron
import com.deb.pulse.ui.screens.SettingsCard
import com.deb.pulse.ui.screens.SettingsField
import com.deb.pulse.ui.screens.TextAction
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import com.deb.pulse.ui.theme.StatusScrim
import com.deb.pulse.ui.theme.tokenGlass

data class ProfileDraft(val name: String, val age: Int, val sex: Sex, val bodyweight: Double?, val birthDate: LocalDate? = null)

/**
 * Name, age, sex, bodyweight (kg). Used on first launch and in Settings → Account. Controlled form (shows [value]
 * exactly). v1.0: tokens only; label above each control so nothing truncates at 360 dp × 1.3; sex is a full-width
 * segmented control; steppers are 48 dp targets.
 */
@Composable
fun ProfileForm(
    value: ProfileDraft,
    /** v1.1 (shell): Height (cm) next to Bodyweight, for BMI; shown when [onHeight] is set (Settings → Profile). */
    height: Double? = null, onHeight: ((Double) -> Unit)? = null, heightNote: String? = null,
    units: com.deb.pulse.log.UnitSystem = com.deb.pulse.log.UnitSystem.METRIC,
    onChange: (ProfileDraft) -> Unit,
) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Column {
        Text("Name", style = type.labelM.copy(color = tk.text.secondary))
        Spacer(Modifier.height(PulseSpace.x1))
        SettingsField(value.name, { onChange(value.copy(name = it)) }, "Your name", Modifier.fillMaxWidth())
        Spacer(Modifier.height(PulseSpace.x4))
        val ctx = LocalContext.current
        FormRow("Date of birth", "${value.age} yrs") {
            val today = LocalDate.now()
            val cur = value.birthDate ?: today.minusYears(value.age.toLong())
            val label = value.birthDate?.format(DateTimeFormatter.ofPattern("d MMM yyyy")) ?: "Set date"
            Box(
                Modifier.heightIn(min = 44.dp).clip(PulseShapes.m)
                    .background(tk.glass.fill(0.08f))
                    .border(1.dp, tk.glass.line(0.18f), PulseShapes.m)
                    .clickable {
                        val minMs = today.minusYears(100).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        val maxMs = today.minusYears(13).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        DatePickerDialog(ctx, { _, y, m, d ->
                            val picked = LocalDate.of(y, m + 1, d)
                            onChange(value.copy(birthDate = picked, age = com.deb.pulse.score.UserProfile.computeAge(picked)))
                        }, cur.year, cur.monthValue - 1, cur.dayOfMonth).apply {
                            datePicker.minDate = minMs
                            datePicker.maxDate = maxMs
                        }.show()
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, style = type.body.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
            }
        }
        Spacer(Modifier.height(PulseSpace.x3))
        FormRow("Bodyweight", "For bodyweight exercises") {
            val imp = units == com.deb.pulse.log.UnitSystem.IMPERIAL
            val dispW = value.bodyweight?.let { com.deb.pulse.train.TrainMath.displayMass(it, units) }
            EditableStepper(
                dispW, decimals = !imp,
                min = if (imp) 66.0 else 30.0, max = if (imp) 550.0 else 250.0,
                step = if (imp) 1.0 else 0.5, unit = com.deb.pulse.train.TrainMath.weightUnit(units),
                fallback = if (imp) 154.0 else 70.0,
            ) { onChange(value.copy(bodyweight = com.deb.pulse.train.TrainMath.storageKg(it, units))) }
        }
        if (onHeight != null) {
            Spacer(Modifier.height(PulseSpace.x3))
            FormRow("Height", heightNote ?: "For BMI") {
                EditableStepper(height, decimals = true, min = 100.0, max = 250.0, step = 0.5, unit = "cm", fallback = 170.0) { onHeight(it) }
            }
        }
        Spacer(Modifier.height(PulseSpace.x3))
        Text("Sex", style = type.labelL.copy(color = tk.text.primary))
        Text("For heart-rate and calorie maths", style = type.bodyS.copy(color = tk.text.secondary))
        Spacer(Modifier.height(PulseSpace.x2))
        // v1.3.3: Other (other genders; maths uses the male / female average)
        SegmentedControl(listOf("Male", "Female", "Other"), value.sex.ordinal, Modifier.fillMaxWidth()) { i ->
            onChange(value.copy(sex = Sex.entries[i]))
        }
    }
}

@Composable
private fun FormRow(label: String, help: String?, control: @Composable () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = PulseSpace.x2)) {
            Text(label, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
            help?.let { Text(it, style = type.bodyS.copy(color = tk.text.secondary)) }
        }
        control()
    }
}

/** Round glass − / + button: 40 dp visual inside a 48 dp target. */
@Composable
private fun StepButton(plus: Boolean, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    Box(Modifier.size(48.dp).clip(PulseShapes.full).clickable(onClick = onClick).semantics { role = Role.Button; contentDescription = if (plus) "Increase" else "Decrease" },
        contentAlignment = Alignment.Center) {
        Box(Modifier.size(40.dp).clip(PulseShapes.full).background(tk.glass.fill(0.08f)).border(1.dp, tk.glass.line(0.18f), PulseShapes.full), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(14.dp)) {
                val w = 1.8.dp.toPx(); val c = tk.text.primary
                drawLine(c, androidx.compose.ui.geometry.Offset(0f, size.height / 2), androidx.compose.ui.geometry.Offset(size.width, size.height / 2), w, StrokeCap.Round)
                if (plus) drawLine(c, androidx.compose.ui.geometry.Offset(size.width / 2, 0f), androidx.compose.ui.geometry.Offset(size.width / 2, size.height), w, StrokeCap.Round)
            }
        }
    }
}

/**
 * − value + where the value is a text field that looks like the number (no box): tap to type, commit on Done or when
 * focus leaves; out-of-range input snaps back to the last valid value.
 */
@Composable
fun EditableStepper(
    value: Double?, decimals: Boolean, min: Double, max: Double, step: Double, unit: String,
    fallback: Double = min, onValue: (Double) -> Unit,
) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val h = rememberHaptics()
    fun fmt(v: Double?) = when { v == null -> ""; decimals -> TrainMath.kg(v); else -> v.toLong().toString() }
    var text by remember(value) { mutableStateOf(fmt(value)) }
    var focused by remember { mutableStateOf(false) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    fun commit() {
        val v = text.replace(',', '.').toDoubleOrNull()
        if (v != null && v in min..max) { val r = if (decimals) Math.round(v * 10) / 10.0 else Math.round(v).toDouble(); if (r != value) onValue(r); text = fmt(r) } else text = fmt(value)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        StepButton(false) { h.tick(); onValue(((value ?: fallback) - step).coerceIn(min, max)) }
        Box(Modifier.widthIn(min = if (decimals) 64.dp else 48.dp), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.text.BasicTextField(
                text, { t -> text = t.filter { it.isDigit() || (decimals && (it == '.' || it == ',')) }.take(5) },
                singleLine = true,
                textStyle = type.num.copy(fontSize = 22.sp, textAlign = TextAlign.Center, color = tk.text.primary),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(tk.readable(tk.brand.glow, 3.0)),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    keyboardType = if (decimals) androidx.compose.ui.text.input.KeyboardType.Decimal else androidx.compose.ui.text.input.KeyboardType.Number,
                    imeAction = androidx.compose.ui.text.input.ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { commit(); focus.clearFocus() }),
                modifier = Modifier.width(if (decimals) 64.dp else 48.dp).onFocusChanged { f -> if (focused && !f.isFocused) commit(); focused = f.isFocused },
                decorationBox = { inner ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(contentAlignment = Alignment.Center) { if (text.isEmpty()) Text("—", style = type.num.copy(fontSize = 22.sp, color = tk.text.secondary)); inner() }
                        Text(unit, style = type.bodyS.copy(color = if (focused) tk.readable(tk.brand.glow) else tk.text.secondary), maxLines = 1, softWrap = false)
                    }
                },
            )
        }
        StepButton(true) { h.tick(); onValue(((value ?: fallback) + step).coerceIn(min, max)) }
    }
}

/** Glass segmented control: the selected thumb is a lit glass capsule that slides between options on a spring. */
@Composable
fun SegmentedControl(options: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val h = rememberHaptics()
    val pos by androidx.compose.animation.core.animateFloatAsState(selected.toFloat(),
        androidx.compose.animation.core.spring(dampingRatio = 0.78f, stiffness = 420f), label = "seg")
    Box(modifier.height(48.dp).clip(PulseShapes.full).background(tk.glass.fill(0.06f)).border(1.dp, tk.glass.line(0.14f), PulseShapes.full).padding(4.dp)) {
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize()) {
            val w = maxWidth / options.size
            // v1.3.2: the thumb's offset is read in layout (no recomposition per spring frame)
            val wPx = with(androidx.compose.ui.platform.LocalDensity.current) { w.roundToPx() }
            Box(Modifier.width(w).fillMaxHeight().offset { androidx.compose.ui.unit.IntOffset((wPx * pos).toInt(), 0) }
                .clip(PulseShapes.full)
                .background(Brush.verticalGradient(listOf(tk.glass.shine(0.22f), tk.glass.fill(0.12f))))
                .border(1.dp, Brush.verticalGradient(listOf(tk.glass.line(0.45f), tk.glass.line(0.10f))), PulseShapes.full))
            Row(Modifier.fillMaxSize()) {
                options.forEachIndexed { i, o ->
                    Box(Modifier.weight(1f).fillMaxHeight().clip(PulseShapes.full).clickable { if (i != selected) { h.tick(); onSelect(i) } }
                        .semantics { role = Role.Tab; this.selected = i == selected }, contentAlignment = Alignment.Center) {
                        Text(o, style = type.labelL.copy(color = if (i == selected) tk.text.primary else tk.text.secondary), maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

/** First-launch choice card: title, one paragraph, a sentence-case action line with a chevron. Whole card tappable. */
@Composable
private fun ChoiceCard(title: String, body: String, action: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Column(modifier.fillMaxWidth().clip(PulseShapes.l).tokenGlass(tk, PulseShapes.l, null, 0f).clickable(onClick = onClick)
        .padding(PulseSpace.cardPad).semantics { role = Role.Button }) {
        Text(title, style = type.title.copy(color = tk.text.primary))
        Spacer(Modifier.height(PulseSpace.x1))
        Text(body, style = type.body.copy(color = tk.text.secondary))
        Spacer(Modifier.height(PulseSpace.x3))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(action, style = type.labelL.copy(color = if (enabled) tk.readable(tk.brand.glow) else tk.text.secondary), modifier = Modifier.weight(1f, fill = false))
            Spacer(Modifier.width(PulseSpace.x1))
            Chevron(if (enabled) tk.readable(tk.brand.glow, 3.0) else tk.text.tertiary)
        }
    }
}

/**
 * First launch: local profile (everything stays on the phone) or Google sign-in with cloud backup. Without a
 * Firebase config the Google option says cloud backup isn't available and continues with the local profile.
 */
@Composable
fun AccountScreen(initial: ProfileDraft, cloudAvailable: Boolean, busy: Boolean, onLocal: (ProfileDraft) -> Unit, onGoogle: (Activity, ProfileDraft, (Cloud.SignIn) -> Unit) -> Unit) {
    val ctx = LocalContext.current
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    var draft by remember { mutableStateOf(initial) }
    var mode by remember { mutableStateOf<String?>(null) } // null = choose, "local", "pending"
    var error by remember { mutableStateOf<String?>(null) }
    val a = sweep(0.72f, 100); val b = sweep(0.48f, 220); val c = sweep(0.86f, 340)
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize().background(tk.surface.page)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll)
                .statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = PulseSpace.edge, vertical = PulseSpace.x4),
        ) {
            Spacer(Modifier.height(PulseSpace.x6))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PulseSpace.x3, Alignment.CenterHorizontally)) {
                RingGauge(a, tk.metric.recovery, size = 64.dp) {}; RingGauge(b, tk.metric.strain, size = 64.dp) {}; RingGauge(c, tk.metric.sleep, size = 64.dp) {}
            }
            Spacer(Modifier.height(PulseSpace.x6))
            Text("Pulse", style = type.hero.copy(color = tk.text.primary), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Text("Recovery, strain, sleep and training", style = type.body.copy(color = tk.text.secondary), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Spacer(Modifier.height(PulseSpace.x6))
            if (mode == null) {
                ChoiceCard("Local profile", "Name, age, sex and bodyweight. Everything stays on this phone. You can turn on cloud backup later.",
                    "Continue", Modifier.staggerIn(0)) { mode = "local" }
                Spacer(Modifier.height(PulseSpace.cardGap))
                ChoiceCard("Sign in with Google", "Back up workouts, routines and your profile to your own cloud space, and sync between phones. Works offline; syncs when online.",
                    if (busy) "Signing in…" else if (cloudAvailable) "Sign in" else "Not available yet, use a local profile", Modifier.staggerIn(1), enabled = cloudAvailable) {
                    if (!cloudAvailable) mode = "pending"
                    else onGoogle(ctx as Activity, draft) { r ->
                        when (r) {
                            is Cloud.SignIn.Ok -> Unit
                            is Cloud.SignIn.Failed -> error = r.message
                            Cloud.SignIn.Cancelled -> error = null
                            Cloud.SignIn.NotConfigured -> mode = "pending"
                        }
                    }
                }
                error?.let { Spacer(Modifier.height(PulseSpace.x3)); Text("Sign-in failed: $it", style = type.bodyS.copy(color = tk.readable(tk.status.error))) }
            } else {
                if (mode == "pending") {
                    SettingsCard {
                        Text("Local only", style = type.labelL.copy(color = tk.text.primary))
                        Spacer(Modifier.height(PulseSpace.x1))
                        Text("Cloud backup isn't available in this version, so Pulse keeps everything on this phone. You can export a backup any time in Settings.",
                            style = type.bodyS.copy(color = tk.text.secondary))
                    }
                    Spacer(Modifier.height(PulseSpace.cardGap))
                }
                SettingsCard {
                    CardEyebrow("Your profile")
                    Spacer(Modifier.height(PulseSpace.x3))
                    ProfileForm(draft) { draft = it }
                }
                Spacer(Modifier.height(PulseSpace.x6))
                PulseButton("Start using Pulse", { onLocal(draft.copy(name = draft.name.trim())) }, Modifier.fillMaxWidth())
                Spacer(Modifier.height(PulseSpace.x2))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TextAction("Back", color = tk.text.secondary) { mode = null } }
            }
        }
        StatusScrim(Modifier.align(Alignment.TopCenter), remember { derivedStateOf { scroll.value.toFloat() } })
    }
}
