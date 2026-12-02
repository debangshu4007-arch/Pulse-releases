package com.deb.pulse.ui.log

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.GradientPill
import com.deb.pulse.ui.fx.LiquidRuler
import com.deb.pulse.ui.fx.RulerMath
import com.deb.pulse.ui.fx.SquircleShape
import com.deb.pulse.ui.fx.glass
import com.deb.pulse.ui.fx.glowDot
import com.deb.pulse.ui.fx.glowPath
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

// ------------------------------------------------------------------------------------------------ routes

/**
 * v0.9 log routes (registered by the integrator in MainActivity). `log:<MetricKey>` matches the dash-model
 * CardSpec.target strings; the meal card's target opens the meal history, its quick-log opens [MEAL_PHOTO].
 */
object LogRoutes {
    const val PREFIX = "log:"
    /** Meal photo → estimate → review flow. */
    const val MEAL_PHOTO = "log:meal-photo"
    /** Meal typed by hand (same review editor, empty). */
    const val MEAL_MANUAL = "log:meal-manual"
    /** Pills & supplements: today's doses + schedules (same as history("SUPPLEMENT")). */
    const val SUPPLEMENTS = "log:SUPPLEMENT"
    /** BMI has no records of its own: it opens the weight history (BMI card on top). */
    const val BMI = "log:bmi"

    fun history(key: MetricKey) = PREFIX + key.name
    fun isLog(route: String?) = route?.startsWith(PREFIX) == true
    /** The metric a `log:<KEY>` route shows (BMI → WEIGHT), null for the meal flows / unknown. */
    fun keyOf(route: String?): MetricKey? = when (route) {
        null, MEAL_PHOTO, MEAL_MANUAL -> null
        BMI -> MetricKey.WEIGHT
        else -> if (route.startsWith(PREFIX)) MetricKey.parse(route.removePrefix(PREFIX)) else null
    }
}

// ------------------------------------------------------------------------------------------------ palettes

/** One atmospheric palette per log metric (pure black base, glow from the edges, like the score pages). */
object LogAtmo {
    val Water = Atmo.Rest
    val Body = Atmo.Age
    val Meal = Atmo.Sunset
    // v1.0: Heart / Mind are the Pulse preset's tokens (no literals); screens use [logAtmos] for the active theme.
    val Heart: Atmos get() = com.deb.pulse.ui.theme.Presets.PulseDefault.atmos.heart
    val Meds = Atmo.Sleep
    val CheckIn = Atmo.Dusk
    val Mind: Atmos get() = com.deb.pulse.ui.theme.Presets.PulseDefault.atmos.mind

    fun of(key: MetricKey): Atmos = when (key) {
        MetricKey.WATER -> Water
        MetricKey.WEIGHT, MetricKey.HEIGHT, MetricKey.BODY_FAT -> Body
        MetricKey.MEAL -> Meal
        MetricKey.BP, MetricKey.ECG -> Heart
        MetricKey.SUPPLEMENT -> Meds
        MetricKey.CHECKIN -> CheckIn
        MetricKey.MINDFULNESS -> Mind
    }
}

/** v1.0: the log metric's palette in the active theme (same mapping as [LogAtmo.of], via tk.atmos). */
fun logAtmos(tk: com.deb.pulse.ui.theme.PulseTokens, key: MetricKey): Atmos = when (key) {
    MetricKey.WATER -> tk.atmos.rest
    MetricKey.WEIGHT, MetricKey.HEIGHT, MetricKey.BODY_FAT -> tk.atmos.age
    MetricKey.MEAL -> tk.atmos.sunset
    MetricKey.BP, MetricKey.ECG -> tk.atmos.heart
    MetricKey.SUPPLEMENT -> tk.atmos.sleep
    MetricKey.CHECKIN -> tk.atmos.dusk
    MetricKey.MINDFULNESS -> tk.atmos.mind
}

@Composable
@androidx.compose.runtime.ReadOnlyComposable
fun logAtmos(key: MetricKey): Atmos = logAtmos(PulseTheme.tokens, key)

// ------------------------------------------------------------------------------------------------ prefs

/** Log display settings (own prefs file). Metric by default: Deb logs in kg / cm / ml. */
class LogPrefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("pulse_log_prefs", Context.MODE_PRIVATE)
    var units: UnitSystem
        get() = runCatching { UnitSystem.valueOf(sp.getString("units", null) ?: "METRIC") }.getOrDefault(UnitSystem.METRIC)
        set(v) { sp.edit().putString("units", v.name).apply() }
    /** PLAN-v0.9: BMI bands default Asia-Pacific (23 / 27.5), WHO as the option. */
    var bmiCutoffs: BmiCutoffs
        get() = runCatching { BmiCutoffs.valueOf(sp.getString("bmi", null) ?: "ASIA_PACIFIC") }.getOrDefault(BmiCutoffs.ASIA_PACIFIC)
        set(v) { sp.edit().putString("bmi", v.name).apply() }
    var waterGoalMl: Int
        get() = sp.getInt("water_goal", 2500)
        set(v) { sp.edit().putInt("water_goal", v).apply() }
    /** Meal-photo consent is per provider: the sheet names who receives the photos. */
    fun mealConsent(providerId: String): Boolean = sp.getBoolean("meal_consent_$providerId", false)
    fun setMealConsent(providerId: String, v: Boolean) { sp.edit().putBoolean("meal_consent_$providerId", v).apply() }
    fun clear() { sp.edit().clear().apply() }
}

// ------------------------------------------------------------------------------------------------ formatting

object LogFmt {
    private val hm: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val dayFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM", Locale.US)

    fun num(v: Double?, decimals: Int = 0): String = when {
        v == null -> "—"
        decimals == 0 -> Math.round(v).toString()
        else -> String.format(Locale.US, "%.${decimals}f", v).let { if (it.contains('.')) it.trimEnd('0').trimEnd('.') else it }
    }
    /** v1.0.1: a whole number with the locale's grouping ("1,130" in en, "1.130" in de), for the Meals hero kcal. */
    fun grouped(v: Double?, locale: Locale = Locale.getDefault()): String =
        if (v == null) "—" else java.text.NumberFormat.getIntegerInstance(locale).apply { isGroupingUsed = true }.format(Math.round(v))
    /** One decimal always ("72.0"), for the big weight readout. */
    fun fixed(v: Double, decimals: Int) = String.format(Locale.US, "%.${decimals}f", v)

    fun time(ts: Long, zone: ZoneId = ZoneId.systemDefault()): String = Instant.ofEpochMilli(ts).atZone(zone).format(hm)

    fun day(date: LocalDate, today: LocalDate): String = when (date) {
        today -> "Today"
        today.minusDays(1) -> "Yesterday"
        else -> date.format(dayFmt)
    }

    /** "Today 13:25" / "Yesterday 21:40" / "Mon 26 Oct 08:05". */
    fun whenText(ts: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        val d = Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()
        return day(d, Instant.ofEpochMilli(now).atZone(zone).toLocalDate()) + " " + time(ts, zone)
    }

    fun tag(slug: String): String = slug.replace('_', ' ').replaceFirstChar { it.uppercase() }

    fun sourceColor(s: SourceType): Color = sourceColor(com.deb.pulse.ui.theme.Presets.PulseDefault, s)
    /** v1.0: the source dot colour in the active theme. */
    fun sourceColor(tk: com.deb.pulse.ui.theme.PulseTokens, s: SourceType): Color = when (s) {
        SourceType.MANUAL -> tk.text.primary
        SourceType.AI_ESTIMATE_EDITED -> tk.hue.orange
        SourceType.IMPORTED_HC -> tk.hue.cyan
        SourceType.IMPORTED_GH -> tk.hue.blue
        SourceType.IMPORTED_APPLE -> tk.hue.pink // v1.3 Apple Health import
    }
}

// ------------------------------------------------------------------------------------------------ small components

/** Small glass capsule naming where an entry came from ("Manual", "AI estimate", "Health Connect"). */
@Composable
fun SourceChip(text: String, color: Color, modifier: Modifier = Modifier, dim: Boolean = false) {
    val tk = PulseTheme.tokens
    // v1.0: a quiet source label (dot + 12 sp word), not a pill; the dot carries the colour
    Row(
        modifier.height(20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(6.dp).drawBehind { drawCircle(color.copy(alpha = if (dim) 0.5f else 1f)) })
        Text(text, style = PulseTheme.type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

/** Simple line glyphs per metric (stroke icons in the frosted icon chip). */
@Composable
fun MetricGlyph(key: MetricKey, color: Color, modifier: Modifier = Modifier, size: Dp = 20.dp) {
    Canvas(modifier.size(size)) { drawMetricGlyph(key, color) }
}

fun DrawScope.drawMetricGlyph(key: MetricKey, c: Color) {
    val w = size.width; val h = size.height
    val st = Stroke(w * 0.085f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    when (key) {
        MetricKey.WATER -> drawPath(Path().apply {
            moveTo(w * 0.5f, h * 0.08f); cubicTo(w * 0.78f, h * 0.42f, w * 0.86f, h * 0.56f, w * 0.86f, h * 0.64f)
            cubicTo(w * 0.86f, h * 0.84f, w * 0.7f, h * 0.94f, w * 0.5f, h * 0.94f); cubicTo(w * 0.3f, h * 0.94f, w * 0.14f, h * 0.84f, w * 0.14f, h * 0.64f)
            cubicTo(w * 0.14f, h * 0.56f, w * 0.22f, h * 0.42f, w * 0.5f, h * 0.08f); close()
        }, c, style = st)
        MetricKey.WEIGHT, MetricKey.BODY_FAT -> {
            drawRoundRect(c, Offset(w * 0.1f, h * 0.14f), Size(w * 0.8f, h * 0.76f), CornerRadius(w * 0.2f), style = st)
            drawArc(c, 200f, 140f, false, Offset(w * 0.28f, h * 0.28f), Size(w * 0.44f, h * 0.44f), style = st)
            drawLine(c, Offset(w * 0.5f, h * 0.5f), Offset(w * 0.6f, h * 0.36f), st.width, StrokeCap.Round)
        }
        MetricKey.HEIGHT -> {
            drawLine(c, Offset(w * 0.3f, h * 0.08f), Offset(w * 0.3f, h * 0.92f), st.width, StrokeCap.Round)
            for (i in 0..4) { val y = h * (0.14f + i * 0.18f); drawLine(c, Offset(w * 0.3f, y), Offset(w * (if (i % 2 == 0) 0.72f else 0.56f), y), st.width, StrokeCap.Round) }
        }
        MetricKey.MEAL -> {
            drawCircle(c, w * 0.3f, Offset(w * 0.56f, h * 0.52f), style = st)
            drawLine(c, Offset(w * 0.12f, h * 0.14f), Offset(w * 0.12f, h * 0.88f), st.width, StrokeCap.Round)
            drawLine(c, Offset(w * 0.04f, h * 0.14f), Offset(w * 0.04f, h * 0.38f), st.width * 0.8f, StrokeCap.Round)
            drawLine(c, Offset(w * 0.2f, h * 0.14f), Offset(w * 0.2f, h * 0.38f), st.width * 0.8f, StrokeCap.Round)
        }
        MetricKey.BP -> {
            drawPath(Path().apply {
                moveTo(w * 0.5f, h * 0.86f); cubicTo(w * 0.1f, h * 0.6f, w * 0.04f, h * 0.36f, w * 0.18f, h * 0.22f)
                cubicTo(w * 0.32f, h * 0.08f, w * 0.46f, h * 0.16f, w * 0.5f, h * 0.28f); cubicTo(w * 0.54f, h * 0.16f, w * 0.68f, h * 0.08f, w * 0.82f, h * 0.22f)
                cubicTo(w * 0.96f, h * 0.36f, w * 0.9f, h * 0.6f, w * 0.5f, h * 0.86f); close()
            }, c, style = st)
        }
        MetricKey.ECG -> drawPath(Path().apply {
            moveTo(0f, h * 0.55f); lineTo(w * 0.28f, h * 0.55f); lineTo(w * 0.38f, h * 0.3f); lineTo(w * 0.5f, h * 0.85f)
            lineTo(w * 0.62f, h * 0.12f); lineTo(w * 0.72f, h * 0.55f); lineTo(w, h * 0.55f)
        }, c, style = st)
        MetricKey.SUPPLEMENT -> {
            val p = Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(w * 0.08f, h * 0.32f, w * 0.92f, h * 0.68f, CornerRadius(h * 0.18f))) }
            rotateGlyph(-35f) { drawPath(p, c, style = st); drawLine(c, Offset(w * 0.5f, h * 0.32f), Offset(w * 0.5f, h * 0.68f), st.width, StrokeCap.Round) }
        }
        MetricKey.CHECKIN -> {
            drawCircle(c, w * 0.42f, center, style = st)
            drawCircle(c, w * 0.045f, Offset(w * 0.36f, h * 0.42f)); drawCircle(c, w * 0.045f, Offset(w * 0.64f, h * 0.42f))
            drawArc(c, 25f, 130f, false, Offset(w * 0.3f, h * 0.36f), Size(w * 0.4f, h * 0.36f), style = st)
        }
        MetricKey.MINDFULNESS -> {
            drawCircle(c, w * 0.16f, Offset(w * 0.5f, h * 0.24f), style = st)
            drawArc(c, 200f, 140f, false, Offset(w * 0.1f, h * 0.44f), Size(w * 0.8f, h * 0.5f), style = st)
        }
    }
}

private fun DrawScope.rotateGlyph(deg: Float, block: DrawScope.() -> Unit) = rotate(deg, center) { block() }

/** Bottom sheet chrome shared by every quick-log sheet (same Dialog pattern as the set RulerSheet). */
@Composable
fun LogSheet(onDismiss: () -> Unit, content: @Composable (Modifier) -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null) { onDismiss() }, contentAlignment = Alignment.BottomCenter) {
            content(Modifier.navigationBarsPadding().imePadding().padding(10.dp).clickable(remember { MutableInteractionSource() }, indication = null) { })
        }
    }
}

/** "When" row: the entry time with quick nudges (−1 h, −15 min, Now). Never lets the time go into the future. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun WhenRow(ts: Long, now: Long, accent: Color, onTs: (Long) -> Unit) {
    // v1.0 (should-fix #19): label above, the time at 15 sp, the nudges in a FlowRow, so "Today 13:25" never truncates
    // at 360 dp × 1.3. "Now" is the selected nudge when the entry time is now (no accent colour).
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.padding(end = 8.dp)) {
            Text("When", style = ty.bodyS)
            Text(LogFmt.whenText(ts, now), style = ty.title, maxLines = 1, softWrap = false)
        }
        androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Nudge("−1 h") { onTs(ts - 3_600_000L) }
            Nudge("−15 min") { onTs(ts - 15 * 60_000L) }
            Nudge("Now", selected = abs(now - ts) < 60_000) { onTs(now) }
        }
    }
}

/** A small glass nudge chip (40 dp visual, 48 dp target). */
@Composable
private fun Nudge(text: String, selected: Boolean = false, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    Box(Modifier.height(48.dp).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.height(36.dp).background(tk.glass.fill(if (selected) 0.16f else 0.06f), PulseShapes.full)
            .border(1.dp, if (selected) tk.text.primary.copy(alpha = 0.6f) else tk.glass.line(0.16f), PulseShapes.full).padding(horizontal = 12.dp),
            contentAlignment = Alignment.Center) {
            Text(text, style = PulseTheme.type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
        }
    }
}

/**
 * v1.0 (design review #12/#14): one action row for every quick-log sheet. Save is the one primary button, in the
 * theme brand on every sheet (never a per-metric colour), Delete (when editing) is the destructive one. [saveLabel]
 * comes from [SaveGate.label] ("Save" / "Save anyway").
 */
@Composable
fun LogSaveRow(saveLabel: String, onSave: () -> Unit, onDelete: (() -> Unit)? = null, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onDelete != null) PulseButton("Delete", onDelete, kind = ButtonKind.Destructive, height = 52.dp)
        PulseButton(saveLabel, onSave, Modifier.weight(1f), height = 52.dp)
    }
}

/** v1.0: a sheet's validation message, error in `status.error`, warning in `status.warn`, both AA. */
@Composable
fun LogGateMessage(message: String?, isError: Boolean) {
    if (message == null) return
    val tk = PulseTheme.tokens
    Text(message, style = PulseTheme.type.bodyS.copy(color = tk.readable(if (isError) tk.status.error else tk.status.warn)), maxLines = 3)
}

/** v1.0: every quick-log sheet's surface: neutral sheet glass with one soft edge glow of the metric (≤ 0.35), 28 dp. */
@Composable
fun LogSheetCard(a: Atmos, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    GlassCard(modifier.fillMaxWidth(), a = a, glow = 0.3f, shape = PulseShapes.xl, padding = 16.dp) { content() }
}

/** v1.0: sheet header: the 11 sp eyebrow (sentence → caps overline, secondary) and the title. */
@Composable
fun LogSheetHeader(overline: String, title: String) {
    Column {
        Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(overline), style = PulseTheme.type.overline, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Text(title, style = PulseTheme.type.headline, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

/** One number the ruler panel edits. Values are in the field's display unit. */
data class RulerField(
    val id: String, val label: String, val unit: String, val step: Double, val major: Int, val min: Double, val max: Double,
    val decimals: Int, val fmt: ((Double) -> String)? = null,
) {
    fun snap(v: Double) = RulerMath.snap(v, step, min, max)
    fun show(v: Double) = fmt?.invoke(v) ?: LogFmt.fixed(v, decimals)
}

/**
 * The quick-log ruler panel: the set editor's liquid neon ruler (ref 1) generalised to any metric. Field chips on the
 * right of the header pick which number the ruler drives (BP: SYS / DIA / PULSE), a huge thin readout you can tap to
 * type, ± nudges, [extra] content (chips, toggles), the When row and one Save pill.
 */
@Composable
fun LogRulerPanel(
    overline: String, title: String, a: Atmos, fields: List<RulerField>, values: Map<String, Double>, onValues: (Map<String, Double>) -> Unit,
    ts: Long, now: Long, onTs: (Long) -> Unit, saveLabel: String, onSave: () -> Unit, modifier: Modifier = Modifier,
    start: String = fields.first().id, header: (@Composable () -> Unit)? = null, onDelete: (() -> Unit)? = null,
    error: String? = null, readoutSuffix: (@Composable () -> Unit)? = null, extra: @Composable () -> Unit = {},
) {
    var fieldId by remember { mutableStateOf(start) }
    val field = fields.firstOrNull { it.id == fieldId } ?: fields.first()
    val v = values[field.id] ?: field.min
    val tk = PulseTheme.tokens
    fun setV(x: Double) { onValues(values + (field.id to field.snap(x))) }
    LogSheetCard(a, modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LogSheetHeader(overline, title)
            // v0.9: field chips get their own row (at 360 dp / font 1.3 they squeezed the title to "120 / 80 …")
            if (fields.size > 1) LogSegmented(fields.map { it.label }, fields.indexOfFirst { it.id == field.id }) { fieldId = fields[it].id }
            header?.invoke()
            Row(Modifier.fillMaxWidth().height(240.dp), verticalAlignment = Alignment.CenterVertically) {
                LiquidRuler(v, { setV(it) }, field.step, field.min, field.max, field.major, a, Modifier.weight(0.52f), labelFmt = { x -> field.show(x).let { s -> if (field.decimals > 0) s.removeSuffix(".0") else s } })
                Column(Modifier.weight(0.48f), horizontalAlignment = Alignment.Start) {
                    Readout(field, v, tk.text.primary) { setV(it) }
                    Text(field.unit, style = PulseTheme.type.unit.copy(fontSize = 15.sp), maxLines = 1)
                    readoutSuffix?.invoke()
                    androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
                    // v1.0 (should-fix #19): one −/+ stepper (48 dp); long-press steps by the ruler's major tick
                    val big = field.step * field.major
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StepButton(false, "Decrease ${field.unit} by ${LogFmt.num(field.step, field.decimals)}", { setV(v - field.step) }) { setV(v - big) }
                        StepButton(true, "Increase ${field.unit} by ${LogFmt.num(field.step, field.decimals)}", { setV(v + field.step) }) { setV(v + big) }
                    }
                }
            }
            extra()
            WhenRow(ts, now, a.hi, onTs)
            if (error != null) LogGateMessage(error, isError = true)
            LogSaveRow(saveLabel, onSave, onDelete)
        }
    }
}

/** Huge thin number in the metric colour; tap to type it. */
@Composable
private fun Readout(field: RulerField, v: Double, color: Color, onTyped: (Double) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    var text by remember(field.id) { mutableStateOf("") }
    val fr = remember { FocusRequester() }
    val shown = field.show(v)
    val style = PulseTheme.type.display.copy(color = color, fontSize = PulseTheme.type.display.fontSize * when { shown.length >= 6 -> 0.62f; shown.length >= 5 -> 0.74f; else -> 0.9f })
    if (!editing) {
        Text(shown, style = style, maxLines = 1, softWrap = false, modifier = Modifier.clickable { text = LogFmt.num(v, field.decimals); editing = true })
    } else {
        LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
        BasicTextField(
            text, { t -> text = t.filter { it.isDigit() || (field.decimals > 0 && (it == '.' || it == ',')) }.take(7) },
            singleLine = true, textStyle = style.copy(textAlign = TextAlign.Start), cursorBrush = SolidColor(color),
            keyboardOptions = KeyboardOptions(keyboardType = if (field.decimals > 0) KeyboardType.Decimal else KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { text.replace(',', '.').toDoubleOrNull()?.let(onTyped); editing = false }),
            modifier = Modifier.width(150.dp).focusRequester(fr),
        )
    }
}

/** Tiny gradient sparkline with a glow (history hero). Values oldest → newest. */
@Composable
fun Sparkline(values: List<Double>, a: Atmos, modifier: Modifier = Modifier) {
    val dot = PulseTheme.tokens.text.primary
    Canvas(modifier) {
        if (values.size < 2) return@Canvas
        val lo = values.min(); val hi = values.max(); val span = (hi - lo).takeIf { it > 1e-9 } ?: 1.0
        val pad = 6.dp.toPx()
        fun pt(i: Int) = Offset(pad + (size.width - 2 * pad) * i / (values.size - 1), pad + (size.height - 2 * pad) * (1f - ((values[i] - lo) / span).toFloat()))
        val p = Path().apply { moveTo(pt(0).x, pt(0).y); for (i in 1 until values.size) { val a0 = pt(i - 1); val b = pt(i); val mx = (a0.x + b.x) / 2; cubicTo(mx, a0.y, mx, b.y, b.x, b.y) } }
        glowPath(p, a.glow, 3.dp.toPx(), 6.dp.toPx(), alpha = 0.6f)
        drawPath(p, Brush.horizontalGradient(listOf(a.mid, a.hi)), style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round))
        val last = pt(values.size - 1)
        glowDot(last, 5.dp.toPx(), a.glow.copy(alpha = 0.8f), 6.dp.toPx())
        drawCircle(dot, 3.dp.toPx(), last)
    }
}

/** Small uppercase label + value block used in summaries. */
@Composable
fun MiniStat(label: String, value: String, unit: String = "", modifier: Modifier = Modifier, color: Color = PulseTheme.tokens.text.primary) {
    Column(modifier) {
        Text(label, style = PulseTheme.type.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = PulseTheme.type.mid.copy(color = PulseTheme.tokens.readable(color)), maxLines = 1, softWrap = false)
            if (unit.isNotEmpty()) Text(" $unit", style = PulseTheme.type.unit, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 2.dp))
        }
    }
}

/** v1.0 (should-fix #19): a segmented row of 2–4 options (one glass capsule, the selected segment lit). 48 dp tall. */
@Composable
fun LogSegmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val tk = PulseTheme.tokens
    Row(Modifier.fillMaxWidth().height(44.dp).background(tk.glass.fill(0.05f), PulseShapes.full).border(1.dp, tk.glass.line(0.14f), PulseShapes.full).padding(3.dp)) {
        options.forEachIndexed { i, o ->
            val on = i == selected
            Box(Modifier.weight(1f).fillMaxHeight().clip(PulseShapes.full).background(if (on) tk.glass.fill(0.16f) else Color.Transparent, PulseShapes.full)
                .clickable { onSelect(i) }.semantics { role = androidx.compose.ui.semantics.Role.Tab; this.selected = on },
                contentAlignment = Alignment.Center) {
                Text(o, style = PulseTheme.type.labelL.copy(color = if (on) tk.text.primary else tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** v1.0 (should-fix #19): a 48 dp round −/+ step button; tap = one step, long-press = [onLong] (a big step). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun StepButton(plus: Boolean, description: String, onClick: () -> Unit, onLong: () -> Unit) {
    val tk = PulseTheme.tokens
    val ink = tk.text.primary
    Box(Modifier.size(48.dp).clip(PulseShapes.full).background(tk.glass.fill(0.08f), PulseShapes.full).border(1.dp, tk.glass.line(0.18f), PulseShapes.full)
        .combinedClickable(onClick = onClick, onLongClick = onLong).semantics { contentDescription = description }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(16.dp)) {
            val st = 2.dp.toPx()
            drawLine(ink, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), st, StrokeCap.Round)
            if (plus) drawLine(ink, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), st, StrokeCap.Round)
        }
    }
}
