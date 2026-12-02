package com.deb.pulse.ui.log

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deb.pulse.log.BodyFat
import com.deb.pulse.log.BodyPosition
import com.deb.pulse.log.Bp
import com.deb.pulse.log.BpLocation
import com.deb.pulse.log.Height
import com.deb.pulse.log.LogPayload
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.log.Units
import com.deb.pulse.log.Validate
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.fx.GlassChip
import com.deb.pulse.ui.fx.StripeBar
import com.deb.pulse.ui.train.NumField

/** Saves a quick-log entry: (payload, entry time, notes). */
typealias LogSave = (LogPayload, Long, String?) -> Unit

/**
 * Quick-log sheet for any ruler metric (water, weight, height, body fat, BP) as a bottom-sheet dialog. Meals,
 * check-ins, supplements and ECG have their own flows ([MealPhotoFlow], [CheckInSheet], [SupplementsScreen],
 * [EcgAttachSheet]); this dispatcher forwards CHECKIN and ECG to theirs so a dashboard "+" can call one entry point.
 * [initial] = edit an existing entry (shows Delete).
 */
@Composable
fun QuickLogSheet(
    key: MetricKey, initial: LogRecord?, units: UnitSystem, now: Long, onDismiss: () -> Unit, onSave: LogSave,
    onDelete: (() -> Unit)? = null, context: QuickLogContext = QuickLogContext(),
) {
    LogSheet(onDismiss) { m -> QuickLogContent(key, initial, units, now, onSave, m, onDelete, context) }
}

/** Extra numbers a sheet shows in its header (today's water so far, the last reading). */
data class QuickLogContext(val todayWaterMl: Double = 0.0, val waterGoalMl: Double = 2500.0, val last: LogRecord? = null)

@Composable
fun QuickLogContent(
    key: MetricKey, initial: LogRecord?, units: UnitSystem, now: Long, onSave: LogSave, modifier: Modifier = Modifier,
    onDelete: (() -> Unit)? = null, context: QuickLogContext = QuickLogContext(),
) {
    when (key) {
        MetricKey.WATER -> WaterContent(initial, units, now, onSave, modifier, onDelete, context)
        MetricKey.WEIGHT -> WeightContent(initial, units, now, onSave, modifier, onDelete, context)
        MetricKey.HEIGHT -> HeightContent(initial, units, now, onSave, modifier, onDelete)
        MetricKey.BODY_FAT -> BodyFatContent(initial, now, onSave, modifier, onDelete, context)
        MetricKey.BP -> BpContent(initial, now, onSave, modifier, onDelete, context)
        MetricKey.CHECKIN -> CheckInContent(initial, now, onSave, modifier, onDelete)
        MetricKey.ECG -> Text("Use EcgAttachSheet for ECG", style = PulseTheme.type.bodyS)
        else -> Text("Use the ${key.name.lowercase()} flow", style = PulseTheme.type.bodyS)
    }
}

/**
 * Validation step shared by the sheets: errors block, warnings ask once ("Save anyway"). Returns the message to show
 * (or null) and a save action that runs [save] when allowed.
 */
class SaveGate {
    var message by mutableStateOf<String?>(null)
    var warned by mutableStateOf(false)
    var isError by mutableStateOf(false)
    val label: String get() = if (warned && !isError && message != null) "Save anyway" else "Save"

    fun attempt(p: LogPayload, save: () -> Unit) {
        val v = Validate.payload(p)
        when {
            v.errors.isNotEmpty() -> { message = v.errors.first().message; isError = true; warned = false }
            v.warnings.isNotEmpty() && !warned -> { message = v.warnings.first().message; isError = false; warned = true }
            else -> { message = null; save() }
        }
    }
}

@Composable private fun rememberTs(initial: LogRecord?, now: Long) = remember { mutableLongStateOf(initial?.ts ?: now) }

// ------------------------------------------------------------------------------------------------ water

private val BEVERAGES = listOf("water", "tea", "coffee", "juice", "other")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WaterContent(initial: LogRecord?, units: UnitSystem, now: Long, onSave: LogSave, modifier: Modifier, onDelete: (() -> Unit)?, ctx: QuickLogContext) {
    val oz = units == UnitSystem.IMPERIAL
    val w = initial?.payload as? Water
    val f = if (oz) RulerField("v", "FL OZ", "fl oz", 1.0, 4, 1.0, 64.0, 0) else RulerField("v", "ML", "ml", 50.0, 5, 50.0, 1500.0, 0)
    var values by remember { mutableStateOf(mapOf("v" to f.snap(w?.ml?.let { if (oz) Units.mlToOz(it) else it } ?: if (oz) 8.0 else 250.0))) }
    var bev by remember { mutableStateOf(w?.beverage ?: "water") }
    var ts by rememberTs(initial, now)
    val gate = remember { SaveGate() }
    val a = logAtmos(MetricKey.WATER)
    val ac = PulseTheme.tokens.readable(a.hi)
    fun payload() = Water(values.getValue("v").let { if (oz) Units.ozToMl(it) else it }, bev.takeIf { it != "water" })
    LogRulerPanel(
        if (initial != null) "Edit entry" else "Log water", "Water", a, listOf(f), values, { values = it }, ts, now, { ts = minOf(it, now) },
        gate.label, { val p = payload(); gate.attempt(p) { onSave(p, ts, initial?.notes) } }, modifier, onDelete = onDelete,
        error = gate.message,
        header = {
            if (initial == null) {
                val after = ctx.todayWaterMl + payload().ml
                StripeBar((after / ctx.waterGoalMl).toFloat(), a, label = "${Units.formatVolume(after, Units.volumeUnit(units))} of ${Units.formatVolume(ctx.waterGoalMl, Units.volumeUnit(units))} today")
            }
        },
    ) {
        // v1.0 (should-fix #19): presets as one row of ≤ 4 chips, the drink type as chips under a label
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val quick = if (oz) listOf(8.0, 12.0, 16.0) else listOf(150.0, 250.0, 330.0, 500.0)
            quick.forEach { q -> GlassChip("${LogFmt.num(q)} ${f.unit}", values["v"] == q, ac, upper = false) { values = mapOf("v" to q) } }
        }
        Text("Drink", style = PulseTheme.type.bodyS)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BEVERAGES.forEach { b -> GlassChip(LogFmt.tag(b), bev == b, ac, upper = false) { bev = b } }
        }
    }
}

// ------------------------------------------------------------------------------------------------ weight

@Composable
private fun WeightContent(initial: LogRecord?, units: UnitSystem, now: Long, onSave: LogSave, modifier: Modifier, onDelete: (() -> Unit)?, ctx: QuickLogContext) {
    val lb = units == UnitSystem.IMPERIAL
    val w0 = initial?.payload as? Weight
    val last = (ctx.last?.payload as? Weight)?.kg
    val f = if (lb) RulerField("v", "LB", "lb", 0.2, 5, 66.0, 440.0, 1) else RulerField("v", "KG", "kg", 0.1, 10, 30.0, 200.0, 1)
    val startKg = w0?.kg ?: last ?: 70.0
    var values by remember { mutableStateOf(mapOf("v" to f.snap(if (lb) Units.kgToLb(startKg) else startKg))) }
    var fat by remember { mutableStateOf(w0?.bodyFatPct) }
    var ts by rememberTs(initial, now)
    val gate = remember { SaveGate() }
    val a = logAtmos(MetricKey.WEIGHT)
    fun kg() = values.getValue("v").let { if (lb) Units.lbToKg(it) else it }
    LogRulerPanel(
        if (initial != null) "Edit entry" else "Log weight", "Weight", a, listOf(f), values, { values = it }, ts, now, { ts = minOf(it, now) },
        gate.label, { val p = Weight(kg(), fat, w0?.leanKg, w0?.waterPct); gate.attempt(p) { onSave(p, ts, initial?.notes) } }, modifier,
        onDelete = onDelete, error = gate.message,
        readoutSuffix = {
            if (last != null && initial == null) {
                val d = kg() - last
                val txt = if (kotlin.math.abs(d) < 0.05) "Same as last time" else (if (d > 0) "+" else "−") + Units.formatMass(kotlin.math.abs(d), Units.massUnit(units)) + " since last"
                Text(txt, style = PulseTheme.type.bodyS, modifier = Modifier.padding(top = 8.dp), maxLines = 2)
            }
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Body fat", style = PulseTheme.type.labelL)
                Text("Optional, from a smart scale", style = PulseTheme.type.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            NumField(fat, { fat = it }, decimals = true, placeholder = "—", width = 72.dp)
            Text("%", style = PulseTheme.type.unit)
        }
    }
}

// ------------------------------------------------------------------------------------------------ height

@Composable
private fun HeightContent(initial: LogRecord?, units: UnitSystem, now: Long, onSave: LogSave, modifier: Modifier, onDelete: (() -> Unit)?) {
    val inch = units == UnitSystem.IMPERIAL
    val h0 = (initial?.payload as? Height)?.cm ?: 175.0
    val f = if (inch) RulerField("v", "IN", "ft / in", 0.5, 12, 48.0, 87.0, 1, fmt = { x -> Units.cmToFtIn(Units.inToCm(x)).let { "${it.feet}′${LogFmt.num(it.inches)}″" } })
        else RulerField("v", "CM", "cm", 0.5, 10, 120.0, 220.0, 1, fmt = { x -> LogFmt.num(x, 1) })
    var values by remember { mutableStateOf(mapOf("v" to f.snap(if (inch) Units.cmToIn(h0) else h0))) }
    var ts by rememberTs(initial, now)
    val gate = remember { SaveGate() }
    LogRulerPanel(
        if (initial != null) "Edit entry" else "Log height", "Height", logAtmos(MetricKey.HEIGHT), listOf(f), values, { values = it }, ts, now, { ts = minOf(it, now) },
        gate.label, { val p = Height(values.getValue("v").let { if (inch) Units.inToCm(it) else it }); gate.attempt(p) { onSave(p, ts, initial?.notes) } },
        modifier, onDelete = onDelete, error = gate.message,
    ) { Text("Used with your latest weight for BMI.", style = PulseTheme.type.bodyS) }
}

// ------------------------------------------------------------------------------------------------ body fat

@Composable
private fun BodyFatContent(initial: LogRecord?, now: Long, onSave: LogSave, modifier: Modifier, onDelete: (() -> Unit)?, ctx: QuickLogContext) {
    val f = RulerField("v", "%", "% body fat", 0.1, 10, 3.0, 60.0, 1)
    val start = (initial?.payload as? BodyFat)?.pct ?: (ctx.last?.payload as? BodyFat)?.pct ?: 20.0
    var values by remember { mutableStateOf(mapOf("v" to f.snap(start))) }
    var ts by rememberTs(initial, now)
    val gate = remember { SaveGate() }
    LogRulerPanel(
        if (initial != null) "Edit entry" else "Log body fat", "Body fat", logAtmos(MetricKey.BODY_FAT), listOf(f), values, { values = it }, ts, now, { ts = minOf(it, now) },
        gate.label, { val p = BodyFat(values.getValue("v")); gate.attempt(p) { onSave(p, ts, initial?.notes) } }, modifier, onDelete = onDelete, error = gate.message,
    )
}

// ------------------------------------------------------------------------------------------------ blood pressure

private val POSITIONS = listOf(BodyPosition.SITTING_DOWN to "Sitting", BodyPosition.STANDING_UP to "Standing", BodyPosition.LYING_DOWN to "Lying")
private val ARMS = listOf(BpLocation.LEFT_UPPER_ARM to "Left arm", BpLocation.RIGHT_UPPER_ARM to "Right arm", BpLocation.LEFT_WRIST to "Left wrist", BpLocation.RIGHT_WRIST to "Right wrist")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BpContent(initial: LogRecord?, now: Long, onSave: LogSave, modifier: Modifier, onDelete: (() -> Unit)?, ctx: QuickLogContext) {
    val b0 = initial?.payload as? Bp ?: ctx.last?.payload as? Bp
    val fields = listOf(
        RulerField("sys", "Systolic", "mmHg", 1.0, 10, 60.0, 260.0, 0),
        RulerField("dia", "Diastolic", "mmHg", 1.0, 10, 30.0, 160.0, 0),
        RulerField("pulse", "Pulse", "bpm", 1.0, 10, 25.0, 250.0, 0),
    )
    var values by remember { mutableStateOf(mapOf("sys" to (b0?.sys ?: 120).toDouble(), "dia" to (b0?.dia ?: 80).toDouble(), "pulse" to (b0?.pulse ?: 70).toDouble())) }
    var pulseOn by remember { mutableStateOf(initial == null || (initial.payload as? Bp)?.pulse != null) }
    var pos by remember { mutableStateOf((initial?.payload as? Bp)?.position ?: b0?.position ?: BodyPosition.SITTING_DOWN) }
    var arm by remember { mutableStateOf((initial?.payload as? Bp)?.arm ?: b0?.arm ?: BpLocation.LEFT_UPPER_ARM) }
    var ts by rememberTs(initial, now)
    val gate = remember { SaveGate() }
    val a = logAtmos(MetricKey.BP)
    val ac = PulseTheme.tokens.readable(a.hi)
    fun payload() = Bp(values.getValue("sys").toInt(), values.getValue("dia").toInt(), values.getValue("pulse").toInt().takeIf { pulseOn }, arm, pos)
    LogRulerPanel(
        if (initial != null) "Edit reading" else "Log blood pressure", "${values.getValue("sys").toInt()} / ${values.getValue("dia").toInt()} mmHg",
        a, fields, values, { if (it["pulse"] != values["pulse"]) pulseOn = true; values = it }, ts, now, { ts = minOf(it, now) },
        gate.label, { val p = payload(); gate.attempt(p) { onSave(p, ts, initial?.notes) } }, modifier, onDelete = onDelete,
        error = gate.message,
    ) {
        // v1.0 (should-fix #19): position as one segmented row, the cuff site as chips, pulse as the one toggle
        LogSegmented(POSITIONS.map { it.second }, POSITIONS.indexOfFirst { it.first == pos }.coerceAtLeast(0)) { pos = POSITIONS[it].first }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ARMS.forEach { (p, l) -> GlassChip(l, arm == p, ac, upper = false) { arm = p } }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Include pulse", style = PulseTheme.type.labelL)
                Text("Most cuffs show it with the reading", style = PulseTheme.type.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            com.deb.pulse.ui.theme.GlassToggle(pulseOn, { pulseOn = it })
        }
    }
}

@Suppress("unused") private val keepFill = Modifier.fillMaxWidth()
