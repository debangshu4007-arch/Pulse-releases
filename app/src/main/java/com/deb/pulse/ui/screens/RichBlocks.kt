package com.deb.pulse.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.coach.RichReply.Block
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import java.util.Locale
import kotlin.math.roundToInt

/**
 * v1.3.2: native rendering of Ask Pulse "Visual" replies ([com.deb.pulse.coach.RichReply]). Everything reads the active
 * theme's tokens (text, glass, hues, chart macro colours), so the six presets (and EVA's skin) need no special cases.
 * Cards sit inside the reply bubble as quiet inner surfaces (glass fill + hairline), numbers in the theme's numeral
 * face, accents through tk.readable so text stays AA. [accent] is the chat's palette highlight.
 */
@Composable
fun RichReplyView(
    blocks: List<Block>, accent: Color, modifier: Modifier = Modifier,
    saved: (Int) -> String? = { null },
    onSaveRoutine: ((Int, Block.RoutinePlan) -> Unit)? = null,
    onSaveMealPlan: ((Int, Block.MealPlanCard) -> Unit)? = null,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        blocks.forEachIndexed { i, b ->
            val topGap = if (b is Block.Heading && i > 0) Modifier.padding(top = 6.dp) else Modifier
            when (b) {
                is Block.Heading -> RichHeading(b, topGap)
                is Block.Para -> Text(inline(b.text), style = PulseTheme.type.body.copy(color = PulseTheme.tokens.text.primary))
                is Block.Bullets -> RichList(b.items, null, accent)
                is Block.Numbered -> RichList(b.items, 1, accent)
                is Block.Stat -> StatCard(b, accent)
                is Block.Progress -> ProgressCard(b, accent)
                is Block.Split -> SplitCard(b, accent)
                is Block.Steps -> StepsCard(b, accent)
                is Block.Table -> TableCard(b)
                is Block.RoutinePlan -> RoutineCard(b, accent, saved(i), onSaveRoutine?.let { f -> { f(i, b) } })
                is Block.MealPlanCard -> MealPlanReplyCard(b, accent, saved(i), onSaveMealPlan?.let { f -> { f(i, b) } })
                Block.Pending -> PendingCard(accent)
            }
        }
    }
}

/** v1.0.1: **bold**, *italic* and `code` runs (ChatMarkdown) for paragraphs and list items. */
@Composable
private fun inline(s: String): AnnotatedString = markdown(com.deb.pulse.coach.RichReply.typeset(s))

/**
 * v1.0.1: inline Markdown as an AnnotatedString in the theme's tokens: bold = SemiBold, italic, code = monospace on a
 * faint glass chip. Used by the plain Ask Pulse bubble, the streaming bubble and the rich blocks above.
 */
@Composable
internal fun markdown(s: String, streaming: Boolean = false): AnnotatedString {
    val codeBg = PulseTheme.tokens.glass.fill(0.12f)
    return androidx.compose.runtime.remember(s, streaming, codeBg) { markdownOf(s, streaming, codeBg) }
}

/** Pure builder behind [markdown] (unit-tested without a composition). */
internal fun markdownOf(s: String, streaming: Boolean, codeBg: Color): AnnotatedString {
    val runs = com.deb.pulse.coach.ChatMarkdown.inline(s, streaming)
    return buildAnnotatedString {
        runs.forEach { r ->
            if (!r.bold && !r.italic && !r.code) { append(r.text); return@forEach }
            pushStyle(SpanStyle(
                fontWeight = if (r.bold) FontWeight.SemiBold else null,
                fontStyle = if (r.italic) androidx.compose.ui.text.font.FontStyle.Italic else null,
                fontFamily = if (r.code) androidx.compose.ui.text.font.FontFamily.Monospace else null,
                background = if (r.code) codeBg else Color.Unspecified,
            ))
            append(r.text); pop()
        }
    }
}

@Composable
private fun RichHeading(b: Block.Heading, modifier: Modifier) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val st = if (b.level <= 2) type.title.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, lineHeight = 22.sp) else type.labelL.copy(fontWeight = FontWeight.SemiBold)
    Text(b.text, style = st.copy(color = tk.text.primary), modifier = modifier)
}

@Composable
private fun RichList(items: List<String>, start: Int?, accent: Color) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEachIndexed { i, t ->
            Row(verticalAlignment = Alignment.Top) {
                if (start == null) Box(Modifier.padding(top = 7.dp, end = 10.dp).size(6.dp).clip(PulseShapes.full).background(accent))
                else Text("${start + i}.", style = type.labelL.copy(color = tk.readable(accent), fontFeatureSettings = "tnum"), modifier = Modifier.width(22.dp))
                Text(inline(t), style = type.body.copy(color = tk.text.primary), modifier = Modifier.weight(1f))
            }
        }
    }
}

/** The quiet inner surface every card shares. */
@Composable
private fun CardSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val tk = PulseTheme.tokens
    Box(modifier.fillMaxWidth().clip(PulseShapes.m).background(tk.glass.fill(0.06f)).border(1.dp, tk.glass.line(0.12f), PulseShapes.m)
        .padding(horizontal = PulseSpace.x3, vertical = PulseSpace.x3)) { content() }
}

@Composable
private fun Eyebrow(text: String, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    Text(tk.look.label(text), style = PulseTheme.type.overline.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

private fun num(v: Double): String = if (v % 1.0 == 0.0 || kotlin.math.abs(v) >= 100) String.format(Locale.US, "%,d", v.roundToInt()) else String.format(Locale.US, "%.1f", v)

@Composable
private fun StatCard(b: Block.Stat, accent: Color) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    CardSurface {
        Column {
            if (b.label.isNotBlank()) Eyebrow(b.label)
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 2.dp)) {
                Text(b.value, style = type.hero.copy(fontSize = 40.sp, lineHeight = 44.sp, color = tk.text.primary), maxLines = 1, softWrap = false)
                b.unit?.let { Text(" $it", style = type.title.copy(color = tk.text.secondary), maxLines = 1, modifier = Modifier.padding(bottom = 6.dp)) }
            }
            b.delta?.let { d ->
                val c = when (b.tone) { "up" -> tk.readable(tk.status.success); "down" -> tk.readable(tk.status.warn); else -> tk.text.secondary }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    if (b.tone != "neutral") Canvas(Modifier.size(10.dp)) {
                        val s = size.minDimension; val up = b.tone == "up"
                        val p = androidx.compose.ui.graphics.Path().apply {
                            if (up) { moveTo(s * 0.5f, s * 0.15f); lineTo(s * 0.9f, s * 0.8f); lineTo(s * 0.1f, s * 0.8f) } else { moveTo(s * 0.5f, s * 0.85f); lineTo(s * 0.9f, s * 0.2f); lineTo(s * 0.1f, s * 0.2f) }
                            close()
                        }
                        drawPath(p, c)
                    }
                    if (b.tone != "neutral") Spacer(Modifier.width(6.dp))
                    Text(d, style = type.bodyS.copy(color = c), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Rounded track + gradient fill (accent, slightly lifted at the end); over-target fills the track. */
@Composable
internal fun PlanBar(fraction: Float, color: Color, modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 8.dp, over: Boolean = false) {
    val tk = PulseTheme.tokens
    val track = tk.glass.fill(0.10f)
    val sheen = tk.glass.line(0.35f)
    Canvas(modifier.fillMaxWidth().height(height)) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        val f = fraction.coerceIn(0f, 1f)
        if (f > 0f) {
            val w = maxOf(size.height, size.width * f)
            drawRoundRect(Brush.horizontalGradient(listOf(color.copy(alpha = 0.75f), color), endX = w), size = Size(w, size.height), cornerRadius = r)
        }
        if (over) drawRoundRect(sheen, topLeft = Offset(size.width - size.height * 2.2f, 0f), size = Size(size.height * 2.2f, size.height), cornerRadius = r)
    }
}

@Composable
private fun ProgressCard(b: Block.Progress, accent: Color) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    CardSurface {
        Column {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(b.label, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("${num(b.value)} / ${num(b.target)}${b.unit?.let { " $it" } ?: ""}", style = type.bodyS.copy(color = tk.text.secondary, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
            }
            Spacer(Modifier.height(PulseSpace.x2))
            PlanBar(b.fraction.toFloat(), accent, Modifier.semantics { contentDescription = "${b.label} ${(b.fraction * 100).roundToInt()} percent" })
            Text("${(b.value / b.target * 100).roundToInt()} % of target", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = 6.dp))
        }
    }
}

/** Distinct segment colours from the theme's hues, starting with the chat accent. */
@Composable
internal fun segmentColors(accent: Color): List<Color> {
    val h = PulseTheme.tokens.hue
    return listOf(accent, h.cyan, h.orange, h.purple, h.lime, h.pink, h.yellow, h.blue).distinct()
}

@Composable
internal fun SegmentBar(values: List<Double>, colors: List<Color>, modifier: Modifier = Modifier, height: androidx.compose.ui.unit.Dp = 12.dp) {
    val tk = PulseTheme.tokens
    val total = values.sum().takeIf { it > 0 } ?: 1.0
    val track = tk.glass.fill(0.10f)
    Canvas(modifier.fillMaxWidth().height(height)) {
        val gap = 2.dp.toPx(); val r = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = r)
        val n = values.count { it > 0 }
        val usable = size.width - gap * (n - 1).coerceAtLeast(0)
        var x = 0f
        values.forEachIndexed { i, v ->
            if (v <= 0) return@forEachIndexed
            val w = (usable * (v / total)).toFloat().coerceAtLeast(size.height * 0.5f)
            drawRoundRect(colors[i % colors.size], topLeft = Offset(x, 0f), size = Size(minOf(w, size.width - x), size.height), cornerRadius = r)
            x += w + gap
        }
    }
}

@Composable
private fun SplitCard(b: Block.Split, accent: Color) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val colors = segmentColors(accent)
    val sum = b.sum
    CardSurface {
        Column {
            Row(verticalAlignment = Alignment.Bottom) {
                Eyebrow(b.title ?: "Breakdown", Modifier.weight(1f))
                Text("${num(b.total ?: sum)}${b.unit?.let { " $it" } ?: ""}", style = type.labelL.copy(color = tk.text.primary, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
            }
            Spacer(Modifier.height(PulseSpace.x2))
            SegmentBar(b.items.map { it.value }, colors)
            Spacer(Modifier.height(PulseSpace.x2))
            b.items.forEachIndexed { i, s ->
                Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(PulseShapes.full).background(colors[i % colors.size]))
                    Spacer(Modifier.width(10.dp))
                    Text(s.label, style = type.body.copy(color = tk.text.primary), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text("${(s.value / sum * 100).roundToInt()} %", style = type.bodyS.copy(color = tk.text.secondary, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false,
                        modifier = Modifier.padding(end = PulseSpace.x3))
                    Text("${num(s.value)}${b.unit?.let { " $it" } ?: ""}", style = type.labelL.copy(color = tk.text.primary, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun NumberBadge(n: Int, accent: Color) {
    val tk = PulseTheme.tokens
    Box(Modifier.size(26.dp).clip(PulseShapes.full).background(accent), contentAlignment = Alignment.Center) {
        Text("$n", style = PulseTheme.type.labelM.copy(color = tk.inkOn(accent), fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), maxLines = 1)
    }
}

@Composable
private fun StepsCard(b: Block.Steps, accent: Color) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
        b.title?.let { Eyebrow(it) }
        b.items.forEachIndexed { i, s ->
            CardSurface {
                Row(verticalAlignment = Alignment.Top) {
                    NumberBadge(i + 1, accent)
                    Spacer(Modifier.width(PulseSpace.x3))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(s.title, style = type.labelL.copy(color = tk.text.primary, fontWeight = FontWeight.SemiBold), modifier = Modifier.weight(1f).padding(top = 3.dp))
                            s.meta?.let { Text(it, style = type.bodyS.copy(color = tk.readable(accent), fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false, modifier = Modifier.padding(start = PulseSpace.x2, top = 3.dp)) }
                        }
                        s.detail?.let { Text(inline(it), style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = 2.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun TableCard(b: Block.Table) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    CardSurface {
        Column {
            Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                b.columns.forEachIndexed { i, c ->
                    Text(c, style = type.labelM.copy(color = tk.text.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(if (i == 0) 1.4f else 1f), textAlign = if (i == 0) null else androidx.compose.ui.text.style.TextAlign.End)
                }
            }
            b.rows.forEach { r ->
                Box(Modifier.fillMaxWidth().height(1.dp).background(tk.glass.line(0.10f)))
                Row(Modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                    r.forEachIndexed { i, c ->
                        Text(com.deb.pulse.coach.RichReply.stripInline(c), style = (if (i == 0) type.body else type.body.copy(fontFeatureSettings = "tnum")).copy(color = tk.text.primary),
                            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(if (i == 0) 1.4f else 1f),
                            textAlign = if (i == 0) null else androidx.compose.ui.text.style.TextAlign.End)
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedLine(text: String) {
    val tk = PulseTheme.tokens
    val ok = tk.readable(tk.status.success)
    Row(Modifier.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(14.dp)) {
            val s = size.minDimension
            val p = androidx.compose.ui.graphics.Path().apply { moveTo(s * 0.16f, s * 0.54f); lineTo(s * 0.42f, s * 0.78f); lineTo(s * 0.86f, s * 0.26f) }
            drawPath(p, ok, style = androidx.compose.ui.graphics.drawscope.Stroke(1.8.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
        Spacer(Modifier.width(PulseSpace.x2))
        Text(text, style = PulseTheme.type.bodyS.copy(color = ok))
    }
}

@Composable
private fun RoutineCard(b: Block.RoutinePlan, accent: Color, saved: String?, onSave: (() -> Unit)?) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    CardSurface {
        Column {
            Eyebrow("Workout plan")
            Text(b.name, style = type.title.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = tk.text.primary), modifier = Modifier.padding(top = 2.dp))
            b.note?.let { Text(it, style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = 2.dp)) }
            Spacer(Modifier.height(PulseSpace.x2))
            b.exercises.forEachIndexed { i, e ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(tk.glass.line(0.08f)))
                Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", style = type.labelM.copy(color = tk.readable(accent), fontFeatureSettings = "tnum"), modifier = Modifier.width(22.dp))
                    Column(Modifier.weight(1f)) {
                        Text(e.name, style = type.body.copy(color = tk.text.primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        e.note?.let { Text(it, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text("${e.sets} × ${e.reps}", style = type.labelL.copy(color = tk.text.primary, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
                        e.restSec?.let { Text("rest ${it / 60}:${"%02d".format(it % 60)}", style = type.bodyS.copy(color = tk.text.secondary, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false) }
                    }
                }
            }
            Spacer(Modifier.height(PulseSpace.x2))
            if (saved != null) SavedLine(saved)
            else if (onSave != null) PulseButton("Save to routines", onSave, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, height = 44.dp)
        }
    }
}

@Composable
private fun MealPlanReplyCard(b: Block.MealPlanCard, accent: Color, saved: String?, onSave: (() -> Unit)?) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val colors = segmentColors(accent)
    val meals = com.deb.pulse.log.PlanMeal.entries.map { it.label to (b.meals[it.id] ?: 0) }.filter { it.second > 0 }
    CardSurface {
        Column {
            Eyebrow("Meal plan" + (b.note?.let { " · $it" } ?: ""))
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 2.dp)) {
                Text(String.format(Locale.US, "%,d", b.kcal), style = type.hero.copy(fontSize = 40.sp, lineHeight = 44.sp, color = tk.text.primary), maxLines = 1, softWrap = false)
                Text(" kcal a day", style = type.title.copy(color = tk.text.secondary), maxLines = 1, modifier = Modifier.padding(bottom = 6.dp))
            }
            if (b.proteinG + b.carbsG + b.fatG > 0) Row(Modifier.fillMaxWidth().padding(top = PulseSpace.x2), horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                MacroChip("Protein", b.proteinG, tk.chart.protein, Modifier.weight(1f))
                MacroChip("Carbs", b.carbsG, tk.chart.carbs, Modifier.weight(1f))
                MacroChip("Fat", b.fatG, tk.chart.fat, Modifier.weight(1f))
            }
            if (meals.size >= 2) {
                Spacer(Modifier.height(PulseSpace.x3))
                SegmentBar(meals.map { it.second.toDouble() }, colors)
                Spacer(Modifier.height(PulseSpace.x1))
                meals.forEachIndexed { i, (label, k) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(PulseShapes.full).background(colors[i % colors.size]))
                        Spacer(Modifier.width(10.dp))
                        Text(label, style = type.body.copy(color = tk.text.primary), modifier = Modifier.weight(1f), maxLines = 1)
                        Text("$k kcal", style = type.labelL.copy(color = tk.text.primary, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
                    }
                }
            }
            Spacer(Modifier.height(PulseSpace.x2))
            if (saved != null) SavedLine(saved)
            else if (onSave != null) PulseButton("Use as my meal plan", onSave, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, height = 44.dp)
        }
    }
}

@Composable
internal fun MacroChip(label: String, grams: Int, color: Color, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Column(modifier.clip(PulseShapes.s).background(tk.glass.fill(0.05f)).padding(horizontal = PulseSpace.x2, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(6.dp).clip(PulseShapes.full).background(color))
            Spacer(Modifier.width(6.dp))
            Text(label, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        Text("$grams g", style = type.labelL.copy(color = tk.text.primary, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
    }
}

@Composable
private fun PendingCard(accent: Color) {
    val tk = PulseTheme.tokens
    val t = com.deb.pulse.ui.fx.fxTime()
    CardSurface {
        Column {
            Text("Building a card…", style = PulseTheme.type.bodyS.copy(color = tk.text.secondary))
            Spacer(Modifier.height(PulseSpace.x2))
            Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                val r = CornerRadius(size.height / 2)
                drawRoundRect(tk.glass.fill(0.10f), cornerRadius = r)
                val cx = (((t.value * 0.5f) % 1.4f) - 0.2f) * size.width
                drawRoundRect(Brush.horizontalGradient(listOf(Color.Transparent, accent.copy(alpha = 0.45f), Color.Transparent), startX = cx - size.width * 0.3f, endX = cx + size.width * 0.3f), cornerRadius = r)
            }
        }
    }
}
