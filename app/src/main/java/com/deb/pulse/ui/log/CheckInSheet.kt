package com.deb.pulse.ui.log

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.deb.pulse.log.MetricKey
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deb.pulse.log.CheckIn
import com.deb.pulse.log.LogRecord
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassChip
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.GradientPill
import com.deb.pulse.ui.fx.SquircleShape
import com.deb.pulse.ui.fx.glowDot
import com.deb.pulse.ui.train.Stepper
import com.deb.pulse.ui.train.TextInput
import com.deb.pulse.ui.train.forced

// v1.0 wave B (v10b-medlog): theme tokens for this file (composable getters; capture into a local before a draw lambda).
private val tk: com.deb.pulse.ui.theme.PulseTokens
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.tokens
private val ty: com.deb.pulse.ui.PulseType
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.type

/** Daily check-in sheet: energy / stress / soreness 1–5, alcohol, caffeine, context tags, a note. */
@Composable
fun CheckInSheet(initial: LogRecord?, now: Long, onDismiss: () -> Unit, onSave: LogSave, onDelete: (() -> Unit)? = null) {
    LogSheet(onDismiss) { m -> CheckInContent(initial, now, onSave, m, onDelete) }
}

private val SCALE_WORDS = mapOf(
    "energy" to listOf("Drained", "Low", "OK", "Good", "Charged"),
    "stress" to listOf("Calm", "Light", "Some", "High", "Very high"),
    "soreness" to listOf("None", "Light", "Some", "Sore", "Very sore"),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CheckInContent(initial: LogRecord?, now: Long, onSave: LogSave, modifier: Modifier = Modifier, onDelete: (() -> Unit)? = null) {
    val c0 = initial?.payload as? CheckIn
    var energy by remember { mutableStateOf(c0?.energy) }
    var stress by remember { mutableStateOf(c0?.stress) }
    var sore by remember { mutableStateOf(c0?.soreness) }
    var alcohol by remember { mutableStateOf(c0?.alcoholUnits ?: 0.0) }
    var caffeine by remember { mutableStateOf(c0?.caffeineMg ?: 0.0) }
    var tags by remember { mutableStateOf(c0?.tags?.toSet() ?: emptySet()) }
    var notes by remember { mutableStateOf(initial?.notes.orEmpty()) }
    var ts by remember { mutableLongStateOf(initial?.ts ?: now) }
    val gate = remember { SaveGate() }
    val a = logAtmos(MetricKey.CHECKIN)
    val ac = tk.readable(a.hi)
    fun payload() = CheckIn(energy, stress, sore, illness = if ("sick" in tags) true else null, alcoholUnits = alcohol.takeIf { it > 0 },
        caffeineMg = caffeine.takeIf { it > 0 }, tags = tags.toList())
    LogSheetCard(a, modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            LogSheetHeader(if (initial != null) "Edit check-in" else "Check-in", "How are you today?")
            ScaleRow("Energy", energy, SCALE_WORDS.getValue("energy"), a, rising = true) { energy = it }
            ScaleRow("Stress", stress, SCALE_WORDS.getValue("stress"), a, rising = false) { stress = it }
            ScaleRow("Soreness", sore, SCALE_WORDS.getValue("soreness"), a, rising = false) { sore = it }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Alcohol", style = ty.labelL); Text("Standard drinks", style = ty.bodyS, maxLines = 1) }
                Stepper(LogFmt.num(alcohol, 1), { alcohol = (alcohol - 0.5).coerceAtLeast(0.0) }, { alcohol = (alcohol + 0.5).coerceAtMost(40.0) })
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Caffeine", style = ty.labelL); Text("≈ 80 mg per espresso", style = ty.bodyS, maxLines = 1) }
                Stepper("${LogFmt.num(caffeine)} mg", { caffeine = (caffeine - 40).coerceAtLeast(0.0) }, { caffeine = (caffeine + 40).coerceAtMost(2000.0) })
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Context", style = ty.labelL)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CheckIn.KNOWN_TAGS.forEach { t -> GlassChip(LogFmt.tag(t), t in tags, ac, upper = false) { tags = if (t in tags) tags - t else tags + t } }
                }
            }
            TextInput(notes, { notes = it.take(500) }, "Note (optional)", Modifier.fillMaxWidth())
            WhenRow(ts, now, a.hi) { ts = minOf(it, now) }
            LogGateMessage(gate.message, gate.isError)
            LogSaveRow(gate.label, { val p = payload(); gate.attempt(p) { onSave(p, ts, notes.trim().ifEmpty { null }) } }, onDelete)
        }
    }
}

/**
 * One 1–5 scale: five glass segments that fill with the palette up to the choice (spring), the chosen word on the
 * right. Tap the selected segment again to clear. [rising] = high is good (energy); else low is good.
 */
@Composable
private fun ScaleRow(label: String, value: Int?, words: List<String>, a: Atmos, rising: Boolean, onValue: (Int?) -> Unit) {
    val h = rememberHaptics()
    val g = tk.glass
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = ty.labelL, modifier = Modifier.weight(1f))
            Text(value?.let { words[it - 1] } ?: "Tap to rate", style = ty.bodyS.copy(color = if (value != null) tk.text.primary else tk.text.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        // v1.0: 48 dp touch rows (32 dp visual segments)
        Row(Modifier.fillMaxWidth().height(48.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (i in 1..5) {
                val on = forced(if (value != null && i <= value) 1f else 0f, stiffness = 320f, damping = 0.72f)
                val tone = if (rising) i / 5f else 1f - (i - 1) / 5f
                Box(Modifier.weight(1f).height(48.dp).clickable(remember { MutableInteractionSource() }, indication = null) { h.tick(); onValue(if (value == i) null else i) }
                    .semantics { contentDescription = "$label ${words[i - 1]}" }, contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxWidth().height(32.dp)) {
                        val r = CornerRadius(size.height * 0.4f)
                        drawRoundRect(g.fill(0.06f), cornerRadius = r)
                        if (on > 0.01f) {
                            val col = lerp(a.mid, a.hi, tone)
                            drawRoundRect(Brush.verticalGradient(listOf(col.copy(alpha = 0.95f * on), a.mid.copy(alpha = 0.75f * on))), cornerRadius = r)
                            if (value == i) glowDot(Offset(size.width / 2, size.height), size.height * 0.9f, a.glow.copy(alpha = 0.45f * on), size.height * 0.6f)
                        }
                        drawRoundRect(g.line(0.14f + 0.2f * on), cornerRadius = r, style = Stroke(1.dp.toPx()), size = Size(size.width, size.height))
                    }
                }
            }
        }
    }
}

@Suppress("unused") private val keepPad = Modifier.padding(0.dp)
