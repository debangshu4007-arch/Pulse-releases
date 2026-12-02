package com.deb.pulse.ui.log

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.deb.pulse.log.MetricKey
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.controlLine
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.log.DoseStatus
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.Supplement
import com.deb.pulse.log.SupplementCategory
import com.deb.pulse.log.SupplementSchedule
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.fx.AtmosHero
import com.deb.pulse.ui.fx.BackPill
import com.deb.pulse.ui.fx.CheckBurst
import com.deb.pulse.ui.fx.EmptyGlyph
import com.deb.pulse.ui.fx.EmptyState
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassChip
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.GlassToggle
import com.deb.pulse.ui.fx.GradientPill
import com.deb.pulse.ui.fx.SquircleShape
import com.deb.pulse.ui.fx.StripeBar
import com.deb.pulse.ui.train.NumField
import com.deb.pulse.ui.train.TextInput
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

// v1.0 wave B (v10b-medlog): theme tokens for this file (composable getters; capture into a local before a draw lambda).
private val tk: com.deb.pulse.ui.theme.PulseTokens
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.tokens
private val ty: com.deb.pulse.ui.PulseType
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.type

/** One due dose today: a schedule × one of its times, and the record that answered it (if any). */
data class DoseSlot(val schedule: SupplementSchedule, val time: String, val record: LogRecord?) {
    val status: DoseStatus? get() = (record?.payload as? Supplement)?.status
}

object Doses {
    /**
     * Today's slots: every active schedule due [date], one slot per time (or one "Any time" slot), sorted by time.
     * Logged doses with a scheduleId fill that schedule's slots in time order (pure, unit-tested).
     */
    fun slots(schedules: List<SupplementSchedule>, todays: List<LogRecord>, date: LocalDate): List<DoseSlot> {
        val byId = todays.filter { it.payload is Supplement && !it.isDeleted }.groupBy { (it.payload as Supplement).scheduleId }
        return schedules.filter { it.dueOn(date) }.flatMap { s ->
            val times = s.times.sorted().ifEmpty { listOf("") }
            val logged = byId[s.id].orEmpty().sortedBy { it.ts }
            times.mapIndexed { i, t -> DoseSlot(s, t, logged.getOrNull(i)) }
        }.sortedBy { it.time.ifEmpty { "99" } }
    }
}

/**
 * Route `log:SUPPLEMENT`: today's doses (tap the check to mark taken with the burst; Skip marks skipped), progress
 * bar, one-off doses, and the schedules list (add / edit). Local only (no Health Connect type).
 */
@Composable
fun SupplementsScreen(
    schedules: List<SupplementSchedule>, todays: List<LogRecord>, now: Long, onBack: () -> Unit,
    onDose: (DoseSlot, DoseStatus?) -> Unit, onEditSchedule: (SupplementSchedule?) -> Unit, onOneOff: () -> Unit,
    onHistory: () -> Unit, modifier: Modifier = Modifier, scroll: ScrollState = rememberScrollState(),
) {
    val a = logAtmos(MetricKey.SUPPLEMENT)
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val slots = Doses.slots(schedules, todays, today)
    val done = slots.count { it.status != null }
    val oneOffs = todays.filter { (it.payload as? Supplement)?.scheduleId == null }
    Column(modifier.fillMaxSize().background(tk.surface.page).verticalScroll(scroll)) {
        AtmosHero(a, Modifier.fillMaxWidth(), sky = tk.atmos.sky.supplements, energy = 0.6f, fadeIn = true) {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BackPill("Today", onClick = onBack)
                    Spacer(Modifier.weight(1f))
                    PulseButton("History", onHistory, kind = ButtonKind.Secondary, height = 40.dp)
                }
                Spacer(Modifier.height(24.dp))
                Text(com.deb.pulse.ui.PulseTheme.tokens.look.label("Pills & supplements"), style = ty.overline.copy(color = tk.textDim(0.75f)))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("$done", style = ty.display, maxLines = 1)
                    Text(" of ${slots.size} today", style = ty.unit.copy(fontSize = 17.sp, color = tk.textDim(0.75f)), modifier = Modifier.padding(bottom = 12.dp))
                }
                if (slots.isNotEmpty()) StripeBar(done / slots.size.toFloat(), a, Modifier.padding(top = 8.dp), label = if (done == slots.size) "All done" else "${slots.size - done} to go", height = 28.dp)
            }
        }
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 60.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Today", style = ty.labelL.copy(color = tk.text.secondary), modifier = Modifier.padding(start = 4.dp, top = 8.dp))
            if (slots.isEmpty()) EmptyState("Nothing scheduled today", "Add what you take and when; Pulse lists each dose here to tick off.", a = a, glyph = EmptyGlyph.RING)
            slots.forEachIndexed { i, s -> DoseRow(s, Modifier.staggerIn(i, "doses"), onDose) }
            oneOffs.forEach { r ->
                val p = r.payload as Supplement
                GlassCard(Modifier.fillMaxWidth(), glow = 0f, shape = PulseShapes.m, padding = 16.dp) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(LogFmt.time(r.ts, r.zone()), style = ty.bodyS, modifier = Modifier.padding(end = 12.dp))
                        Column(Modifier.weight(1f)) { Text(p.name, style = ty.title, maxLines = 1); Text(LogText.detail(p), style = ty.bodyS, maxLines = 1) }
                        SourceChip("One-off", a.hi)
                    }
                }
            }
            PulseButton("Log a one-off dose", onOneOff, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, height = 44.dp)
            Row(Modifier.padding(top = 12.dp, start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Schedules", style = ty.labelL.copy(color = tk.text.secondary), modifier = Modifier.weight(1f))
            }
            schedules.sortedBy { !it.active }.forEach { s -> ScheduleRow(s) { onEditSchedule(s) } }
            PulseButton("Add a pill or supplement", { onEditSchedule(null) }, Modifier.fillMaxWidth(), a = a, height = 52.dp)
            Text("Pulse only reminds you of your own plan. It doesn't give dosing advice.", style = ty.bodyS, modifier = Modifier.padding(4.dp))
        }
    }
}

@Composable
private fun DoseRow(s: DoseSlot, modifier: Modifier, onDose: (DoseSlot, DoseStatus?) -> Unit) {
    val a = logAtmos(MetricKey.SUPPLEMENT)
    val taken = s.status == DoseStatus.TAKEN
    val skipped = s.status == DoseStatus.SKIPPED
    val fillOff = tk.glass.fill(0.07f); val lineOff = tk.controlLine
    GlassCard(modifier.fillMaxWidth(), a = a, glow = if (taken) 0.3f else 0f, shape = PulseShapes.m, padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.time.ifEmpty { "Any" }, style = ty.mid.copy(fontSize = 15.sp, color = if (s.status != null) tk.text.secondary else tk.text.primary), modifier = Modifier.padding(start = 4.dp, end = 12.dp), maxLines = 1)
            Column(Modifier.weight(1f)) {
                Text(s.schedule.name, style = ty.title.copy(color = if (skipped) tk.text.secondary else tk.text.primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(doseText(s.schedule), if (s.schedule.category == SupplementCategory.MEDICATION) "Medication" else null,
                    if (skipped) "Skipped" else null, s.record?.takeIf { !skipped }?.let { "at " + LogFmt.time(it.ts, it.zone()) }).joinToString(" · "), style = ty.bodyS, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (s.status == null) PulseButton("Skip", { onDose(s, DoseStatus.SKIPPED) }, kind = ButtonKind.Secondary, height = 36.dp)
            else if (skipped) PulseButton("Undo", { onDose(s, null) }, kind = ButtonKind.Secondary, height = 36.dp)
            Box(Modifier.padding(start = 4.dp).size(48.dp).clip(com.deb.pulse.ui.fx.Capsule)
                .clickable { onDose(s, if (taken) null else DoseStatus.TAKEN) }
                .semantics { contentDescription = if (taken) "Taken, tap to undo" else "Mark taken" }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(40.dp).clip(com.deb.pulse.ui.fx.Capsule).background(if (taken) a.hi else fillOff)
                    .then(if (taken) Modifier else Modifier.border(1.5.dp, lineOff, com.deb.pulse.ui.fx.Capsule)), contentAlignment = Alignment.Center) {
                    CheckBurst(taken, color = tk.inkOn(a.hi), burst = a.hi, size = 32.dp)
                }
            }
        }
    }
}

fun doseText(s: SupplementSchedule): String? = s.dose?.let { "${LogFmt.num(it, 2)} ${s.unit.orEmpty()}".trim() }

private val DAY_LETTERS = listOf("M", "T", "W", "T", "F", "S", "S")

@Composable
private fun ScheduleRow(s: SupplementSchedule, onClick: () -> Unit) {
    GlassCard(Modifier.fillMaxWidth(), glow = 0f, shape = PulseShapes.m, padding = 16.dp, onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(s.name, style = ty.title.copy(color = if (s.active) tk.text.primary else tk.text.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(doseText(s), s.times.sorted().joinToString(", ").ifEmpty { "Any time" }, daysText(s.daysOfWeek), if (!s.active) "Paused" else null).joinToString(" · "),
                    style = ty.bodyS, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            // v1.0 (review #16): no "Supplement" tag on every row; only a medication is marked
            if (s.category == SupplementCategory.MEDICATION) SourceChip("Medication", tk.atmos.sleep.hi, dim = !s.active)
            Spacer(Modifier.width(8.dp)); com.deb.pulse.ui.med.Chevron()
        }
    }
}

fun daysText(d: Set<Int>): String = when {
    d.isEmpty() || d.size == 7 -> "Daily"
    d == setOf(1, 2, 3, 4, 5) -> "Weekdays"
    d == setOf(6, 7) -> "Weekends"
    else -> d.sorted().joinToString(" ") { listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")[it - 1] }
}

private val DOSE_UNITS = listOf("mg", "g", "mcg", "IU", "ml", "tablet", "capsule")

/** Add / edit a schedule: name, kind, dose + unit, times (± 30 min each), days, active, delete. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ScheduleEditorContent(initial: SupplementSchedule?, newId: String, onSave: (SupplementSchedule) -> Unit, onDelete: (() -> Unit)?, modifier: Modifier = Modifier) {
    val a = logAtmos(MetricKey.SUPPLEMENT)
    val ac = tk.readable(a.hi)
    var name by remember { mutableStateOf(initial?.name.orEmpty()) }
    var cat by remember { mutableStateOf(initial?.category ?: SupplementCategory.SUPPLEMENT) }
    var dose by remember { mutableStateOf(initial?.dose) }
    var unit by remember { mutableStateOf(initial?.unit ?: "mg") }
    var times by remember { mutableStateOf(initial?.times ?: listOf("08:00")) }
    var days by remember { mutableStateOf(initial?.daysOfWeek ?: emptySet()) }
    var active by remember { mutableStateOf(initial?.active ?: true) }
    var err by remember { mutableStateOf<String?>(null) }
    LogSheetCard(a, modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LogSheetHeader(if (initial == null) "New schedule" else "Edit schedule", name.ifBlank { "Pill or supplement" })
            TextInput(name, { name = it.take(80) }, "Name (e.g. Vitamin D3)", Modifier.fillMaxWidth())
            LogSegmented(listOf("Supplement", "Medication"), if (cat == SupplementCategory.MEDICATION) 1 else 0) {
                cat = if (it == 1) SupplementCategory.MEDICATION else SupplementCategory.SUPPLEMENT
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Dose", style = ty.labelL, modifier = Modifier.weight(1f))
                NumField(dose, { dose = it }, decimals = true, placeholder = "—", width = 80.dp)
                Text(unit, style = ty.unit)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DOSE_UNITS.forEach { u -> GlassChip(u, unit == u, ac, upper = false) { unit = u } }
            }
            Text("Times", style = ty.labelL)
            times.forEachIndexed { i, t ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(t, style = ty.num.copy(fontSize = 22.sp), modifier = Modifier.weight(1f))
                    // v1.0: −/+ 30 min as the shared 48 dp stepper (long-press = 2 h)
                    StepButton(false, "30 minutes earlier", { times = times.toMutableList().also { it[i] = shift(t, -30) } }) { times = times.toMutableList().also { it[i] = shift(t, -120) } }
                    StepButton(true, "30 minutes later", { times = times.toMutableList().also { it[i] = shift(t, 30) } }) { times = times.toMutableList().also { it[i] = shift(t, 120) } }
                    if (times.size > 1) PulseButton("Remove", { times = times.filterIndexed { j, _ -> j != i } }, kind = ButtonKind.Secondary, height = 36.dp)
                }
            }
            if (times.size < 6) PulseButton("Add a time", { times = times + shift(times.lastOrNull() ?: "07:30", 240) }, kind = ButtonKind.Secondary, height = 40.dp)
            Text("Days", style = ty.labelL)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                DAY_LETTERS.forEachIndexed { i, l ->
                    val d = i + 1
                    GlassChip(l, days.isEmpty() || d in days, ac, Modifier.weight(1f)) {
                        val cur = if (days.isEmpty()) (1..7).toSet() else days
                        val next = if (d in cur) cur - d else cur + d
                        days = if (next.size == 7) emptySet() else next
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Active", style = ty.labelL); Text(if (active) "Shown on Today" else "Paused, kept in history", style = ty.bodyS) }
                com.deb.pulse.ui.theme.GlassToggle(active, { active = it })
            }
            LogGateMessage(err, isError = true)
            LogSaveRow("Save", {
                if (name.isBlank()) err = "Give it a name." else onSave(SupplementSchedule(initial?.id ?: newId, name.trim(), cat, dose, unit, times.distinct().sorted(), days, active,
                    initial?.startDate, initial?.endDate))
            }, onDelete)
        }
    }
}

private fun shift(t: String, min: Int): String = runCatching { LocalTime.parse(t).plusMinutes(min.toLong()).toString() }.getOrDefault("08:00")

/** One-off dose: name, kind, dose, taken/skipped. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OneOffDoseContent(now: Long, onSave: LogSave, modifier: Modifier = Modifier) {
    val a = logAtmos(MetricKey.SUPPLEMENT)
    val ac = tk.readable(a.hi)
    var name by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf(SupplementCategory.SUPPLEMENT) }
    var dose by remember { mutableStateOf<Double?>(null) }
    var unit by remember { mutableStateOf("mg") }
    var ts by remember { mutableStateOf(now) }
    val gate = remember { SaveGate() }
    LogSheetCard(a, modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LogSheetHeader("One-off dose", "What did you take?")
            TextInput(name, { name = it.take(80) }, "What did you take?", Modifier.fillMaxWidth())
            LogSegmented(listOf("Supplement", "Medication"), if (cat == SupplementCategory.MEDICATION) 1 else 0) {
                cat = if (it == 1) SupplementCategory.MEDICATION else SupplementCategory.SUPPLEMENT
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Dose", style = ty.labelL, modifier = Modifier.weight(1f))
                NumField(dose, { dose = it }, decimals = true, placeholder = "—", width = 80.dp)
                Text(unit, style = ty.unit)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DOSE_UNITS.forEach { u -> GlassChip(u, unit == u, ac, upper = false) { unit = u } }
            }
            WhenRow(ts, now, a.hi) { ts = minOf(it, now) }
            LogGateMessage(gate.message, gate.isError)
            LogSaveRow("Mark taken", {
                val p = Supplement(name.trim(), cat, dose, unit.takeIf { dose != null }, DoseStatus.TAKEN)
                gate.attempt(p) { onSave(p, ts, null) }
            })
        }
    }
}
