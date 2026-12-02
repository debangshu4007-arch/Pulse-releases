package com.deb.pulse.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.Coach
import com.deb.pulse.coach.CoachPlan
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.ui.ChatMsg
import com.deb.pulse.ui.ChatUi
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.GlassToggle
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import com.deb.pulse.ui.theme.TokenHero
import com.deb.pulse.ui.theme.tokenGlass

/** The token palette for a legacy [Atmos] (same name in the active theme), else [a] itself. */
@Composable
internal fun themed(a: Atmos): Atmos { val tk = PulseTheme.tokens; return Atmo.nameOf(a)?.let { tk.atmos.byName(it) } ?: a }

/**
 * Today's Coach card: 2-4 sentences, strain target + bedtime chips, "Ask Pulse" and a manual refresh.
 * v1.0: tokens; sentence-case chips; the chips and the Ask button share a FlowRow, so at 360 dp × 1.3 the button
 * drops to its own line instead of being clipped (v0.9 bug); refresh is a 48 dp target.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CoachCard(ui: CoachUi, a: Atmos, modifier: Modifier = Modifier, scores: List<com.deb.pulse.score.DailyScore>? = null, onAsk: () -> Unit, onRefresh: () -> Unit) {
    // v1.0.1: the card follows the hero's recovery (the last DailyScore): a note written for another recovery (e.g.
    // "No recovery yet today" while a refresh has already produced a score) shows the rule note for the current scores.
    val rec = scores?.lastOrNull()?.recovery?.score
    val n = if (scores == null) ui.note ?: return
        else androidx.compose.runtime.remember(ui.note, scores) {
            com.deb.pulse.coach.CoachNoteSync.pick(ui.note, rec) { if (scores.isEmpty()) null else com.deb.pulse.coach.RuleCoach.note(scores) }
        } ?: return
    val swapped = n !== ui.note
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val ta = themed(a)
    GlassCard(modifier.fillMaxWidth(), a = a, glow = 0.32f, padding = 16.dp, breathe = true) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.deb.pulse.ui.fx.CoachGlyph(tk.readable(ta.hi, 3.0))
                Spacer(Modifier.width(PulseSpace.x2))
                CardEyebrow("Coach", Modifier.weight(1f))
                Box(Modifier.size(48.dp).clip(PulseShapes.full).clickable(enabled = !ui.generating, onClick = onRefresh)
                    .semantics { role = Role.Button; contentDescription = "Refresh coach note" }, contentAlignment = Alignment.Center) {
                    if (ui.generating) com.deb.pulse.ui.fx.ArcSpinner(size = 16.dp, color = tk.readable(ta.hi, 3.0), stroke = 1.6.dp)
                    else RefreshGlyph(tk.text.secondary)
                }
            }
            Text(markdown(n.today), style = type.body.copy(color = tk.text.primary), modifier = Modifier.padding(top = PulseSpace.x1))
            FlowRow(Modifier.fillMaxWidth().padding(top = PulseSpace.x3), horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2), verticalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                InfoChip("Strain", n.strainTarget, Modifier.align(Alignment.CenterVertically))
                InfoChip("Bed", n.bedtime, Modifier.align(Alignment.CenterVertically))
                Spacer(Modifier.weight(1f))
                PulseButton("Ask Pulse", onAsk, kind = ButtonKind.Secondary, height = 40.dp)
            }
            (if (swapped) "Rule-based note · updating for today's recovery" else ui.noteInfo)?.let { Text(it, style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable
private fun RefreshGlyph(c: Color) {
    Canvas(Modifier.size(18.dp)) {
        val s = size.minDimension; val st = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawArc(c, -60f, 290f, false, topLeft = androidx.compose.ui.geometry.Offset(s * 0.15f, s * 0.15f), size = androidx.compose.ui.geometry.Size(s * 0.7f, s * 0.7f), style = st)
        val p = Path().apply { moveTo(s * 0.68f, s * 0.06f); lineTo(s * 0.70f, s * 0.26f); lineTo(s * 0.50f, s * 0.24f) }
        drawPath(p, c, style = st)
    }
}

/** v1.0 (review #5/#11): a plain sentence-case label/value pair, no pill (status pills are for non-normal states). */
@Composable
private fun InfoChip(label: String, value: String, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    if (value.isBlank()) return
    Row(modifier.heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = type.labelM.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
        Spacer(Modifier.width(PulseSpace.x1))
        Text(coachRange(value), style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
    }
}

/** "10-13" → "10–13" (numeric ranges take an en dash). */
internal fun coachRange(v: String): String = v.trim().replace(Regex("""(\d)\s*-\s*(\d)"""), "$1–$2")

// ----------------------------------------------------------------------------------------------- Settings tile

/** "z-ai/glm-5.3-flash" → "GLM 5.3 Flash" style chip text (the full id stays in the field below the chips). */
internal fun modelChipLabel(id: String): String {
    val tail = id.substringAfterLast('/')
    Coach.MODELS.firstOrNull { it.id == id || it.id == tail }?.let { return it.label }
    // v0.8.2: true case ("gpt-6-luna" → "GPT 6 Luna"; chips no longer set it in caps)
    val acr = setOf("gpt", "glm", "ai", "oss", "vl", "r1")
    val words = tail.replace('-', ' ').replace('_', ' ').trim().split(' ').filter { it.isNotEmpty() }
    // v1.0 (review #7): a version split by dashes joins back with a dot ("claude-haiku-5-5" → "Claude Haiku 5.5", not "5 5")
    val joined = mutableListOf<String>()
    words.forEach { w ->
        val prev = joined.lastOrNull()
        if (prev != null && w.all { it.isDigit() } && prev.isNotEmpty() && prev.last().isDigit() && prev.all { it.isDigit() || it == '.' }) joined[joined.lastIndex] = "$prev.$w"
        else joined += w
    }
    return joined.joinToString(" ") { w -> if (w.lowercase() in acr) w.uppercase() else w.replaceFirstChar { it.uppercase() } }
}

/** Chip texts for a set of ids (v0.8.2: the family word stays, "Gemini 3.8 Flash", never "3.8 Flash"). */
internal fun chipLabels(ids: List<String>): List<String> = ids.map { modelChipLabel(it) }

/** Two-letter mark in the provider row's glass orb. */
private fun monogram(p: CoachProvider) = when (p) {
    CoachProvider.OPENCODE -> "OC"; CoachProvider.OPENROUTER -> "OR"
    CoachProvider.OPENAI -> "OA"; CoachProvider.GEMINI -> "G"
    CoachProvider.EXPLABS -> "XL"; CoachProvider.COMMANDCODE -> "CC"
    CoachProvider.CUSTOM -> "{ }"
}

/** One provider row: monogram orb, name + tagline, a quiet key mark, and a chevron (header) or check (current). ≥ 48 dp. */
@Composable
internal fun ProviderRow(p: CoachProvider, saved: Boolean, selected: Boolean, header: Boolean, open: Float, error: Boolean = false, tagline: String = p.tagline, taglineLines: Int = if (header) 2 else 1, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val accent = tk.readable(tk.brand.glow, 3.0)
    Row(
        Modifier.fillMaxWidth().heightIn(min = if (header) 56.dp else 48.dp).clip(PulseShapes.m)
            .then(if (header || selected) Modifier.background(tk.glass.fill(0.07f)).border(1.dp, tk.glass.line(0.14f), PulseShapes.m) else Modifier)
            .clickable(onClick = onClick).padding(horizontal = PulseSpace.x3, vertical = if (header) PulseSpace.x2 else 0.dp).semantics { role = Role.Button },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).clip(PulseShapes.full).background(tk.glass.fill(if (selected) 0.14f else 0.08f)), contentAlignment = Alignment.Center) {
            Text(monogram(p), style = type.labelM.copy(color = if (selected) tk.text.primary else tk.text.secondary), maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.width(PulseSpace.x3))
        Column(Modifier.weight(1f)) {
            Text(p.label, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(tagline, style = type.bodyS.copy(color = tk.text.secondary), maxLines = taglineLines, softWrap = taglineLines > 1, overflow = TextOverflow.Ellipsis)
        }
        if (saved) {
            val dc = if (error) tk.readable(tk.status.error) else tk.text.secondary
            Spacer(Modifier.width(PulseSpace.x2))
            Text(if (error) "Error" else "Key saved", style = type.bodyS.copy(color = dc), maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.width(PulseSpace.x2))
        Canvas(Modifier.size(16.dp)) {
            val s = size.minDimension; val st = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val path = Path()
            if (header) {
                val dy = s * 0.16f * (1f - 2f * open)
                path.moveTo(s * 0.2f, s * 0.5f - dy); path.lineTo(s * 0.5f, s * 0.5f + dy); path.lineTo(s * 0.8f, s * 0.5f - dy)
                drawPath(path, tk.text.tertiary, style = st)
            } else if (selected) {
                path.moveTo(s * 0.18f, s * 0.52f); path.lineTo(s * 0.42f, s * 0.75f); path.lineTo(s * 0.84f, s * 0.28f)
                drawPath(path, accent, style = st)
            }
        }
    }
}

/** Field label inside the AI coach card (sentence case; the card's one eyebrow is its title). */
@Composable
internal fun FieldLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = PulseTheme.type.labelM.copy(color = PulseTheme.tokens.text.secondary), modifier = modifier, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
}

/**
 * Settings → AI coach (multi-provider). v1.0: one neutral card, GlassToggle, sentence-case field labels; one primary
 * ("Save key", disabled until something is typed); "Test key" / "Test again" are secondary glass buttons; the model
 * is one row ("Change" opens the list) instead of a grid of chips.
 * Order: provider · plan (OpenCode) · base URL (Custom) · API key · model · test. Every provider keeps its own key.
 */
@Composable
fun AiCoachSettings(
    ui: CoachUi, onSaveKey: (String) -> Unit, onClearKey: () -> Unit, onTest: () -> Unit,
    onEnabled: (Boolean) -> Unit, onModel: (String) -> Unit, onBase: (String) -> Unit,
    onPlan: (CoachPlan) -> Unit = {},
    onProvider: (CoachProvider) -> Unit = {},
    onReplyStyle: (com.deb.pulse.coach.ReplyStyle) -> Unit = {},
    pickerOpen: Boolean = false,
    browseOpen: Boolean = false,
    onRefreshModels: (Boolean) -> Unit = {},
    onDeleteMemory: (String) -> Unit = {},
    onClearMemories: () -> Unit = {},
) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val pr = ui.provider
    val isOc = pr == CoachProvider.OPENCODE
    var keyText by remember(pr) { mutableStateOf("") }
    var modelText by remember(pr, ui.modelId) { mutableStateOf(ui.modelId) }
    var baseText by remember(ui.base) { mutableStateOf(ui.base) }
    var open by remember { mutableStateOf(pickerOpen) }
    var browse by remember { mutableStateOf(browseOpen) }
    val failed = ui.testOk == false && ui.testResult != null
    val openK = com.deb.pulse.ui.train.forced(if (open) 1f else 0f, stiffness = 420f, damping = 0.8f)
    val warn = tk.readable(tk.status.warn)
    LaunchedEffect(ui.provider, ui.hasKey) { if (ui.hasKey) onRefreshModels(false) }
    SettingsCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = PulseSpace.x2)) {
                Text("AI coach", style = type.title.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                Text("Daily notes and Ask Pulse", style = type.bodyS.copy(color = tk.text.secondary))
            }
            GlassToggle(ui.enabled, onEnabled)
        }

        // ---- provider
        Spacer(Modifier.height(PulseSpace.x4))
        FieldLabel("Provider")
        Spacer(Modifier.height(PulseSpace.x2))
        if (!open) ProviderRow(pr, ui.savedKeys.containsKey(pr), selected = true, header = true, open = openK, error = failed) { open = !open }
        androidx.compose.animation.AnimatedVisibility(open) {
            Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.x1)) {
                CoachProvider.entries.forEach { p ->
                    ProviderRow(p, ui.savedKeys.containsKey(p), selected = p == pr, header = false, open = 0f, error = p == pr && failed) { open = false; if (p != pr) onProvider(p) }
                }
                Text("Each provider keeps its own key, encrypted on this phone.", style = type.bodyS.copy(color = tk.text.secondary),
                    modifier = Modifier.padding(start = PulseSpace.x1, top = PulseSpace.x1))
            }
        }

        // ---- plan (OpenCode)
        if (isOc) {
            Spacer(Modifier.height(PulseSpace.x4))
            FieldLabel("Plan")
            Spacer(Modifier.height(PulseSpace.x2))
            com.deb.pulse.ui.train.SegmentedControl(listOf("Go plan", "Pay as you go"), if (ui.plan == CoachPlan.GO) 0 else 1, Modifier.fillMaxWidth()) { i ->
                val p = if (i == 0) CoachPlan.GO else CoachPlan.ZEN
                if (p != ui.plan) onPlan(p)
            }
            Text(if (ui.plan == CoachPlan.GO) "Uses your Go subscription's included usage." else "Uses your Console balance (credits).",
                style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
            ui.planNote?.let { Text(it, style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = 2.dp)) }
        }

        // ---- base URL (Custom)
        if (pr == CoachProvider.CUSTOM) {
            Spacer(Modifier.height(PulseSpace.x4))
            FieldLabel("Base URL")
            Spacer(Modifier.height(PulseSpace.x2))
            SettingsField(baseText, { baseText = it; onBase(it) }, "https://host/v1", Modifier.fillMaxWidth())
            val norm = Coach.normalizeBase(baseText)
            Text(if (baseText.isBlank()) "Pulse calls {base}/chat/completions and {base}/models." else if (norm == null) "That doesn't look like an http(s) URL." else "Calls $norm/chat/completions",
                style = type.bodyS.copy(color = if (baseText.isNotBlank() && norm == null) warn else tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
        }

        // ---- key
        Spacer(Modifier.height(PulseSpace.x4))
        FieldLabel("${pr.short} API key")
        Spacer(Modifier.height(PulseSpace.x2))
        if (ui.hasKey) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(ui.maskedKey, style = type.body.copy(color = tk.text.primary, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
                    Text("Saved, encrypted on this phone", style = type.bodyS.copy(color = tk.text.secondary))
                }
                TextAction("Remove", color = tk.text.secondary, onClick = onClearKey)
            }
            if (ui.testOk == true && !ui.testing) {
                Spacer(Modifier.height(PulseSpace.x2))
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2), verticalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                    ui.testResult?.let { CheckChip(it, Modifier.align(Alignment.CenterVertically).weight(1f, fill = false)) }
                    PulseButton("Test again", onTest, kind = ButtonKind.Secondary, height = 40.dp)
                }
            }
        } else {
            SettingsField(keyText, { keyText = it.trim() }, "Paste your key", Modifier.fillMaxWidth(), secret = true)
            val wrongPrefix = pr == CoachProvider.EXPLABS && keyText.isNotEmpty() && !keyText.startsWith("xpl_")
            val keyHelper = when {
                wrongPrefix -> "Exp Labs keys start with xpl_."
                pr == CoachProvider.GEMINI -> "Needs an API key from aistudio.google.com/apikey — consumer Gemini AI Pro / Google One plans don't include API access."
                else -> "Get one at ${pr.keyHint}."
            }
            Text(keyHelper, style = type.bodyS.copy(color = if (wrongPrefix) warn else tk.text.secondary),
                modifier = Modifier.padding(top = PulseSpace.x2))
            Spacer(Modifier.height(PulseSpace.x3))
            PulseButton("Save key", { if (keyText.isNotEmpty()) { onSaveKey(keyText); keyText = "" } }, Modifier.fillMaxWidth(), enabled = keyText.isNotEmpty())
        }

        // ---- model
        Spacer(Modifier.height(PulseSpace.x4))
        val canFetchModels = ui.hasKey && Coach.modelsUrl(Coach.Target(ui.plan, provider = pr, base = ui.base)) != null
        Row(verticalAlignment = Alignment.CenterVertically) {
            FieldLabel("Model", Modifier.weight(1f))
            if (ui.loadingModels) com.deb.pulse.ui.fx.ArcSpinner(size = 12.dp, color = tk.text.secondary, stroke = 1.4.dp)
            else {
                if (ui.models.isNotEmpty()) Text("${ui.models.size} available", style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
                if (canFetchModels) {
                    if (ui.models.isNotEmpty()) Spacer(Modifier.width(PulseSpace.x2))
                    TextAction("Refresh", color = tk.readable(tk.brand.glow)) { onRefreshModels(true) }
                }
            }
        }
        Spacer(Modifier.height(PulseSpace.x2))
        val chips = (if (ui.models.isNotEmpty()) ui.models else (listOf(Coach.defaultModel(pr)) + pr.suggestions)).filter { it.isNotBlank() }.distinct()
        ModelRow(modelChipLabel(ui.modelId).ifBlank { ui.modelId }, ui.modelId, browse) {
            val next = !browse
            browse = next
            if (next && ui.hasKey && ui.models.isEmpty() && !ui.loadingModels) onRefreshModels(false)
        }
        androidx.compose.animation.AnimatedVisibility(browse && chips.isNotEmpty()) {
            ModelBrowser(chips, ui.modelId, searchable = chips.size > 6) { id -> modelText = id; onModel(id); browse = false }
        }
        Spacer(Modifier.height(PulseSpace.x3))
        FieldLabel("Model id (override)")
        Spacer(Modifier.height(PulseSpace.x1))
        SettingsField(modelText, { modelText = it; onModel(it) }, if (pr == CoachProvider.CUSTOM) "Model id from your provider" else "Model id", Modifier.fillMaxWidth())
        if (failed && ui.hasKey) ErrorLine(friendlyCoachError(ui.testResult!!))
        if (Coach.isFree(modelText)) Text("Free models aren't used for health data; Pulse uses ${modelChipLabel(Coach.defaultModel(pr)).ifEmpty { "your provider's default" }}.",
            style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
        if (isOc) {
            val m = Coach.model(ui.modelId)
            Coach.costCents(m, 1500, 300)?.let { c ->
                Text("≈ \$${"%.4f".format(c / 100)} per daily note · \$${"%.2f".format(m.priceIn)} / \$${"%.2f".format(m.priceOut)} per 1M tokens",
                    style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
            }
            if (m.id.startsWith("deepseek") && ui.plan == CoachPlan.GO)
                Text("DeepSeek on Go needs Console › Privacy › Regions › Global.", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = 2.dp))
        } else if (failed && ui.hasKey) {
            val rawErr = ui.testResult!!
            val notFound = rawErr.startsWith("404")
            val transient = rawErr.startsWith("503") || rawErr.startsWith("529") || rawErr.startsWith("429") ||
                rawErr.contains("no connection", ignoreCase = true) || rawErr.contains("timed out", ignoreCase = true)
            Text(
                when {
                    notFound && ui.models.isNotEmpty() -> "Model not found at this URL. Pick from the list."
                    notFound -> "Check the model id, then test again."
                    transient -> "Wait a moment, then tap Test key again."
                    else -> "Fix the key or model, then test again."
                },
                style = type.bodyS.copy(color = tk.text.secondary),
                modifier = Modifier.padding(top = PulseSpace.x1).then(if (notFound && ui.models.isNotEmpty()) Modifier.clickable { browse = true } else Modifier),
            )
        }
        when {
            ui.loadingModels -> Text("Loading models…", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
            !(failed && ui.hasKey) && ui.models.isEmpty() && ui.modelsError != null ->
                Text(ui.modelsError, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = PulseSpace.x2))
            !(failed && ui.hasKey) && ui.models.isEmpty() && ui.hasKey && ui.testResult == null && canFetchModels ->
                Text("Tap Refresh or Test key to load models.", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
        }

        if (ui.hasKey && !(ui.testOk == true && !ui.testing)) {
            Spacer(Modifier.height(PulseSpace.x3))
            PulseButton(if (ui.testing) "Testing…" else "Test key", { if (!ui.testing) onTest() }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
        }

        // ---- v1.3.2 reply style
        Spacer(Modifier.height(PulseSpace.x4))
        FieldLabel("Reply style")
        Spacer(Modifier.height(PulseSpace.x2))
        val styles = com.deb.pulse.coach.ReplyStyle.entries
        com.deb.pulse.ui.train.SegmentedControl(styles.map { it.label }, styles.indexOf(ui.replyStyle), Modifier.fillMaxWidth()) { i -> if (styles[i] != ui.replyStyle) onReplyStyle(styles[i]) }
        Text(if (ui.replyStyle == com.deb.pulse.coach.ReplyStyle.VISUAL) "Headings, number cards, bars and step-by-step plans in Ask Pulse." else "Short paragraphs, as before. Workout and meal plans still come as cards you can save.",
            style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
        Spacer(Modifier.height(PulseSpace.x4))
        Row(verticalAlignment = Alignment.CenterVertically) {
            FieldLabel("Coach memory", Modifier.weight(1f))
            if (ui.memories.isNotEmpty()) TextAction("Clear all", color = tk.text.secondary, onClick = onClearMemories)
        }
        Spacer(Modifier.height(PulseSpace.x1))
        if (ui.memories.isEmpty()) {
            Text(
                "Things you ask Pulse Live to remember (like your schedule, diet, or goals) appear here, stored locally on this phone.",
                style = type.bodyS.copy(color = tk.text.secondary),
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                ui.memories.forEach { m ->
                    Row(
                        Modifier.fillMaxWidth().clip(PulseShapes.m).background(tk.glass.fill(0.06f)).border(1.dp, tk.glass.line(0.12f), PulseShapes.m)
                            .padding(horizontal = PulseSpace.x3, vertical = PulseSpace.x2),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(m.fact, style = type.bodyS.copy(color = tk.text.primary), modifier = Modifier.weight(1f).padding(end = PulseSpace.x2))
                        TextAction("Remove", color = tk.text.secondary) { onDeleteMemory(m.id) }
                    }
                }
            }
        }
        Spacer(Modifier.height(PulseSpace.x4))
        Text("Only a compact numeric summary is sent: no names or account ids. Scores are computed on the phone; the model only writes the text.",
            style = type.bodyS.copy(color = tk.text.secondary))
    }
}

/** The current model as one row: true-case name over the raw id, "Change" / "Close" on the right. */
@Composable
private fun ModelRow(label: String, id: String, open: Boolean, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(PulseShapes.m).background(tk.glass.fill(0.07f)).border(1.dp, tk.glass.line(0.14f), PulseShapes.m)
        .clickable(onClick = onClick).padding(horizontal = PulseSpace.x3, vertical = PulseSpace.x2).semantics { role = Role.Button },
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = PulseSpace.x2)) {
            Text(label, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (id != label) Text(id, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(if (open) "Close" else "Change", style = type.labelL.copy(color = tk.readable(tk.brand.glow)), maxLines = 1, softWrap = false)
    }
}

/** Passing key test: a quiet check chip (success tint). */
@Composable
private fun CheckChip(text: String, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val ok = tk.readable(tk.status.success)
    Row(modifier.heightIn(min = 32.dp).clip(PulseShapes.full).background(tk.status.success.copy(alpha = 0.12f)).padding(horizontal = PulseSpace.x3, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.size(12.dp)) {
            val s = size.minDimension
            val p = Path().apply { moveTo(s * 0.16f, s * 0.54f); lineTo(s * 0.42f, s * 0.78f); lineTo(s * 0.86f, s * 0.26f) }
            drawPath(p, ok, style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        Spacer(Modifier.width(6.dp))
        Text(text.removePrefix("OK · ").replace(" · ", "\n"), style = PulseTheme.type.bodyS.copy(color = ok), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** Strips leading numeric HTTP status prefixes (e.g. "503 · ") so Settings shows plain-English errors. */
internal fun friendlyCoachError(raw: String): String =
    raw.replace(Regex("""^\d{3}\s*·\s*"""), "").replaceFirstChar { it.uppercase() }

/** Failed key test: the error with a mark, directly under the Model field. */
@Composable
private fun ErrorLine(text: String) {
    val tk = PulseTheme.tokens
    val err = tk.readable(tk.status.error)
    Row(Modifier.padding(top = PulseSpace.x2), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 2.dp).size(16.dp).background(tk.status.error.copy(alpha = 0.16f), PulseShapes.full), contentAlignment = Alignment.Center) {
            Text("!", style = PulseTheme.type.labelM.copy(color = err), maxLines = 1)
        }
        Spacer(Modifier.width(PulseSpace.x2))
        Text(text, style = PulseTheme.type.bodyS.copy(color = err), maxLines = 3, overflow = TextOverflow.Ellipsis)
    }
}

/** Model list: optional search over every id, best 12 matches as 48 dp true-case rows. */
@Composable
private fun ModelBrowser(models: List<String>, current: String, searchable: Boolean, onPick: (String) -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    var q by remember { mutableStateOf("") }
    val hits = remember(q, models) { models.filter { q.isBlank() || it.contains(q.trim(), ignoreCase = true) || modelChipLabel(it).contains(q.trim(), ignoreCase = true) } }
    Column(Modifier.fillMaxWidth().padding(top = PulseSpace.x2)) {
        if (searchable) { SettingsField(q, { q = it }, "Search ${models.size} models", Modifier.fillMaxWidth()); Spacer(Modifier.height(PulseSpace.x1)) }
        hits.take(12).forEach { id ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(PulseShapes.m).clickable { onPick(id) }.padding(horizontal = PulseSpace.x3), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(modelChipLabel(id), style = type.labelL.copy(color = tk.text.primary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(id, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (id == current) Canvas(Modifier.size(16.dp)) {
                    val s = size.minDimension
                    val p = Path().apply { moveTo(s * 0.18f, s * 0.52f); lineTo(s * 0.42f, s * 0.75f); lineTo(s * 0.84f, s * 0.28f) }
                    drawPath(p, tk.readable(tk.brand.glow, 3.0), style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
        }
        if (hits.size > 12) Text("${hits.size - 12} more, keep typing", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(start = PulseSpace.x3, top = 2.dp))
    }
}

// ----------------------------------------------------------------------------------------------- Ask Pulse

val SUGGESTED = listOf("Why is my recovery low?", "Should I train hard today?", "How was my sleep this week?", "What would raise my HRV?")

private fun suggestionsFor(focus: Detail?): List<String> = when (focus) {
    null -> SUGGESTED
    Detail.STRAIN, Detail.HR -> listOf("Is today's strain enough?", "Should I train hard today?", "How does my strain compare to last week?")
    Detail.SLEEP, Detail.DEBT, Detail.BEDWAKE -> listOf("How was my sleep this week?", "When should I go to bed tonight?", "Why is my sleep debt high?")
    Detail.STEPS -> listOf("How active was I this week?", "How many steps should I aim for?", "Should I train hard today?")
    else -> listOf("What does today's ${focus.title.lowercase()} mean?", "Why is my recovery low?", "How has it changed this month?")
}

/**
 * Full-screen chat with streaming replies, suggested prompts, local history and a clear button.
 * v1.0: tokens; static hero in the topic's palette; a 24 dp page-colour fade under the header so messages never cut
 * hard; "Clear" is a sentence-case glass button; avatar aligned with the first text line; Send uses the disabled
 * recipe until there is text (never Modifier.alpha on a gradient).
 * v1.1.1 (chat.md): the message list fades OUT at its top edge (DstIn alpha mask, so the hero shows through instead of
 * a page-colour band over the hero, which read as a hard clip under "Ask Pulse") with a 16 dp top inset; and once a
 * thread is not all from today, day dividers ("Yesterday", "Today", "Thu 29 Oct") separate the days. [clock] is for
 * renders/tests; null = the phone's clock in its current zone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AskPulseScreen(chat: ChatUi, ui: CoachUi, focus: Detail?, onSend: (String) -> Unit, onClear: () -> Unit, onBack: () -> Unit, onSetup: () -> Unit, topic: String? = null,
                   clock: java.time.Clock? = null, actions: AskPulseActions = AskPulseActions(), onLive: (() -> Unit)? = null) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val isAge = topic == "Pulse Age"
    val a = themed(focus?.let { paletteOf(it, null) } ?: if (isAge) Atmo.Age else if (topic != null) Atmo.Xray else Atmo.Dusk)
    val prompts0 = if (isAge) listOf("What's raising my Pulse Age?", "What would lower it fastest?", "How is Pulse Age estimated?") else if (topic != null) listOf("How are my ${topic.lowercase()} recovering?", "Should I train ${topic.lowercase()} today?", "How much ${topic.lowercase()} volume is enough?") else suggestionsFor(focus)
    // v1.3.2: plan builders sit with the suggestions (first chips on the plain chat, after the topic ones elsewhere)
    val planChips = listOf(com.deb.pulse.coach.CoachPlanIntent.WORKOUT, com.deb.pulse.coach.CoachPlanIntent.MEALS)
    val prompts = if (focus == null && topic == null) planChips + prompts0 else prompts0 + planChips
    var text by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    val count = chat.messages.size + (if (chat.streaming != null) 1 else 0)
    LaunchedEffect(count, chat.streaming?.length) { if (count > 0) list.animateScrollToItem(count - 1 + 1) }
    Box(Modifier.fillMaxSize().background(tk.surface.page)) {
        // dimmed (α 0.55 over the page) so the eyebrow / title keep AA on the brightest palettes (Recovery teal, light themes)
        TokenHero(tk, a, Modifier.fillMaxWidth().height(220.dp).graphicsLayer { alpha = 0.55f }, sky = tk.atmos.sky.coach, fadeTo = 0.85f) {}
        Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = PulseSpace.edge, vertical = PulseSpace.x1), verticalAlignment = Alignment.CenterVertically) {
                SettingsBack("Back", onClick = onBack)
                Spacer(Modifier.weight(1f))
                if (chat.messages.isNotEmpty()) PulseButton("Clear", onClear, kind = ButtonKind.Secondary, height = 36.dp)
            }
            Column(Modifier.padding(horizontal = PulseSpace.edge)) {
                // v1.3.2 (Deb 1 Nov): no "AI coach" eyebrow; a page-opened chat keeps its one-line context ("Ask about sleep")
                val eyebrow = if (topic != null) "Ask about ${topic.lowercase()}" else if (focus != null) "Ask about ${focus.title.lowercase()}" else null
                eyebrow?.let { Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(it), style = type.overline.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                Text("Ask Pulse", style = type.big.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                ui.planNote?.let { Text(it, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            Spacer(Modifier.height(PulseSpace.x3))
            if (!ui.hasKey) {
                Column(Modifier.padding(horizontal = PulseSpace.edge)) {
                    SettingsCard {
                        com.deb.pulse.ui.fx.CoachGlyph(tk.readable(a.hi, 3.0), size = 28.dp)
                        Spacer(Modifier.height(PulseSpace.x3))
                        Text("Set up the AI coach", style = type.title.copy(color = tk.text.primary))
                        Spacer(Modifier.height(PulseSpace.x1))
                        Text("Ask Pulse answers from your own numbers. Pick a provider and add its key; only a compact daily summary is sent.",
                            style = type.body.copy(color = tk.text.secondary))
                        Spacer(Modifier.height(PulseSpace.x4))
                        PulseButton("Open AI coach settings", onSetup, Modifier.fillMaxWidth(), a = a)
                    }
                }
                Spacer(Modifier.weight(1f))
            } else {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    val clk = clock ?: java.time.Clock.systemDefaultZone()
                    val dividers = remember(chat.messages, clk.zone, java.time.LocalDate.now(clk)) { com.deb.pulse.coach.ChatTime.dividers(chat.messages.map { it.at }, clk) }
                    val fadePx = with(androidx.compose.ui.platform.LocalDensity.current) { ListFade.toPx() }
                    LazyColumn(Modifier.fillMaxSize()
                        // v1.1.1: fade the list itself to transparent over its top 28 dp while scrolled (hero shows through)
                        .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            if (list.canScrollBackward) drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = fadePx),
                                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
                        },
                        state = list, contentPadding = androidx.compose.foundation.layout.PaddingValues(start = PulseSpace.edge, end = PulseSpace.edge, top = PulseSpace.x4, bottom = PulseSpace.x3),
                        verticalArrangement = Arrangement.spacedBy(PulseSpace.x3)) {
                        if (chat.messages.isEmpty() && chat.streaming == null) item {
                            SettingsCard(Modifier.staggerIn(0)) {
                                Row(verticalAlignment = Alignment.Top) {
                                    com.deb.pulse.ui.fx.CoachGlyph(tk.readable(a.hi, 3.0), Modifier.padding(top = 1.dp), size = 20.dp)
                                    Spacer(Modifier.width(PulseSpace.x3))
                                    Column {
                                        Text("Ask about your recovery, sleep, strain or training.", style = type.body.copy(color = tk.text.primary))
                                        Text("Answers use your last 30 days on this phone. Estimates, not medical advice.", style = type.bodyS.copy(color = tk.text.secondary),
                                            modifier = Modifier.padding(top = PulseSpace.x1))
                                        // v1.3.2: first-run offer to build a plan (saved into Routines / the Meals plan)
                                        if (!ui.planOfferDone) {
                                            Text("I can also build you a custom workout plan or a meal plan, and save it into the app.", style = type.body.copy(color = tk.text.primary),
                                                modifier = Modifier.padding(top = PulseSpace.x3))
                                            FlowRow(Modifier.padding(top = PulseSpace.x2), horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2), verticalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                                                PulseButton("Workout plan", { if (!chat.sending) onSend(com.deb.pulse.coach.CoachPlanIntent.WORKOUT) }, kind = ButtonKind.Secondary, height = 40.dp)
                                                PulseButton("Meal plan", { if (!chat.sending) onSend(com.deb.pulse.coach.CoachPlanIntent.MEALS) }, kind = ButtonKind.Secondary, height = 40.dp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        itemsIndexed(chat.messages, key = { _, m -> m.id }) { i, m ->
                            val label = dividers[i]
                            val shown = if (chat.continuing == m.id && chat.streaming != null) m.copy(text = chat.streaming, truncated = false) else m
                            val canContinue = m.truncated && !chat.sending && i == chat.messages.lastIndex
                            Column {
                                if (label != null) { DayDivider(label); Spacer(Modifier.height(PulseSpace.x3)) }
                                Bubble(shown, a, saved = { idx -> chat.saved["${m.id}:$idx"] }, actions = actions, streaming = chat.continuing == m.id)
                                if (canContinue) ContinueRow(a) { actions.onContinue(m.id) }
                            }
                        }
                        // v1.3.2: the coach asks once, in chat, whether replies should be more visual (Plain stays the default)
                        val answered = chat.messages.any { it.role == "assistant" && !it.failed }
                        if (!ui.styleAsked && ui.replyStyle == com.deb.pulse.coach.ReplyStyle.PLAIN && answered && chat.streaming == null) item(key = "style-offer") {
                            StyleOffer(a, onVisual = { actions.onStyleAnswer(true) }, onPlain = { actions.onStyleAnswer(false) })
                        }
                        chat.streaming?.takeIf { chat.continuing == null }?.let { s -> item(key = "stream") { if (s.isEmpty()) TypingBubble(a) else StreamingBubble(s, a) } }
                    }
                }
                if (chat.messages.size < 2) {
                    androidx.compose.foundation.lazy.LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = PulseSpace.edge), horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                        items(prompts) { q -> PromptChip(q) { if (!chat.sending) onSend(q) } }
                    }
                    Spacer(Modifier.height(PulseSpace.x2))
                }
            }
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = PulseSpace.edge, vertical = PulseSpace.x2), verticalAlignment = Alignment.Bottom) {
                SettingsField(text, { text = it }, if (ui.hasKey) "Ask about your data…" else "Add a key first", Modifier.weight(1f), singleLine = false)
                Spacer(Modifier.width(PulseSpace.x2))
                if (ui.hasKey) {
                    if (text.isBlank() && !chat.sending && onLive != null) {
                        LiveModeButton(a = a, onClick = onLive)
                    } else {
                        PulseButton(if (chat.sending) "Sending" else "Send", { if (text.isNotBlank() && !chat.sending) { onSend(text); text = "" } },
                            a = a, enabled = text.isNotBlank() && !chat.sending, height = 48.dp)
                    }
                } else {
                    PulseButton("Set up", onSetup, kind = ButtonKind.Secondary, height = 48.dp)
                    if (onLive != null) {
                        Spacer(Modifier.width(PulseSpace.x2))
                        LiveModeButton(a = a, onClick = onLive)
                    }
                }
            }
        }
    }
}

/** Thumb-friendly 48 dp Live voice/camera button in the Ask Pulse composer bar. */
@Composable
private fun LiveModeButton(a: Atmos, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val accent = tk.readable(a.hi, 3.0)
    Row(
        Modifier.height(48.dp)
            .clip(PulseShapes.full)
            .background(a.mid.copy(alpha = 0.20f))
            .border(1.dp, accent.copy(alpha = 0.45f), PulseShapes.full)
            .clickable(onClick = onClick)
            .padding(horizontal = PulseSpace.x4)
            .semantics { role = Role.Button; contentDescription = "Start Pulse Live" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2),
    ) {
        Canvas(Modifier.size(16.dp)) {
            val w = size.width
            val h = size.height
            val st = Stroke(width = 1.9.dp.toPx(), cap = StrokeCap.Round)
            val bars = listOf(0.15f to 0.36f, 0.38f to 0.68f, 0.62f to 0.88f, 0.85f to 0.50f)
            bars.forEach { (xf, hf) ->
                val x = w * xf
                val dy = h * hf * 0.5f
                drawLine(accent, androidx.compose.ui.geometry.Offset(x, h * 0.5f - dy), androidx.compose.ui.geometry.Offset(x, h * 0.5f + dy), strokeWidth = st.width, cap = StrokeCap.Round)
            }
        }
        Text("Live", style = PulseTheme.type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
    }
}

@Composable
private fun PromptChip(text: String, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.height(40.dp).clip(PulseShapes.full).background(tk.glass.fill(0.07f)).border(1.dp, tk.glass.line(0.16f), PulseShapes.full)
            .clickable(onClick = onClick).padding(horizontal = PulseSpace.x4).semantics { role = Role.Button }, contentAlignment = Alignment.Center) {
            Text(text, style = PulseTheme.type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
        }
    }
}

/** v1.1.1: height of the list's top fade-out (the 16 dp top inset keeps the first bubble clear of it at rest). */
private val ListFade = 28.dp

/** v1.1.1: "Yesterday" / "Today" / "Thu 29 Oct" between day groups: small secondary label between two hairlines. */
@Composable
private fun DayDivider(label: String) {
    val tk = PulseTheme.tokens
    Row(Modifier.fillMaxWidth().semantics { contentDescription = label }, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).height(1.dp).background(tk.glass.line(0.14f)))
        Text(tk.look.label(label), style = PulseTheme.type.overline.copy(color = tk.text.secondary), maxLines = 1, softWrap = false,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = PulseSpace.x3))
        Box(Modifier.weight(1f).height(1.dp).background(tk.glass.line(0.14f)))
    }
}

/** Avatar top padding so the 14 dp glyph centres on the first 20 sp line of a bubble (10 dp bubble padding). */
private val AvatarTop = 13.dp

/**
 * v1.3.2: callbacks for the Ask Pulse extras (Continue, the one-time style question, saving plan cards). Defaults
 * do nothing, so older call sites and renders keep working.
 */
data class AskPulseActions(
    val onContinue: (Long) -> Unit = {},
    val onStyleAnswer: (Boolean) -> Unit = {},
    val onSaveRoutine: ((Long, Int, com.deb.pulse.coach.RichReply.Block.RoutinePlan) -> Unit)? = null,
    val onSaveMealPlan: ((Long, Int, com.deb.pulse.coach.RichReply.Block.MealPlanCard) -> Unit)? = null,
)

@Composable
private fun Bubble(m: ChatMsg, a: Atmos, saved: (Int) -> String? = { null }, actions: AskPulseActions = AskPulseActions(), streaming: Boolean = false) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val mine = m.role == "user"
    // v1.3.2: an assistant reply with headings / lists / cards renders natively (full-width bubble); plain prose stays one Text
    val blocks = remember(m.text, streaming) { if (mine || m.failed) null else com.deb.pulse.coach.RichReply.parse(m.text, streaming).takeIf { com.deb.pulse.coach.RichReply.isRich(it) } }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
        if (mine) {
            Box(Modifier.widthIn(max = 300.dp).clip(PulseShapes.m).background(tk.glass.fill(0.12f)).border(1.dp, tk.glass.line(0.16f), PulseShapes.m)
                .padding(horizontal = PulseSpace.x4, vertical = 10.dp)) {
                Text(m.text, style = type.body.copy(color = tk.text.primary))
            }
        } else if (blocks != null) {
            Row(Modifier.fillMaxWidth()) {
                com.deb.pulse.ui.fx.CoachGlyph(tk.readable(a.hi, 3.0), Modifier.padding(top = AvatarTop), size = 14.dp)
                Spacer(Modifier.width(PulseSpace.x2))
                Box(Modifier.weight(1f).tokenGlass(tk, PulseShapes.m, null, 0f).padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3)) {
                    RichReplyView(blocks, tk.readable(a.hi, 3.0), saved = saved,
                        onSaveRoutine = actions.onSaveRoutine?.let { f -> { i, b -> f(m.id, i, b) } },
                        onSaveMealPlan = actions.onSaveMealPlan?.let { f -> { i, b -> f(m.id, i, b) } })
                }
            }
        } else {
            Row(Modifier.widthIn(max = 330.dp)) {
                com.deb.pulse.ui.fx.CoachGlyph(if (m.failed) tk.readable(tk.status.warn, 3.0) else tk.readable(a.hi, 3.0), Modifier.padding(top = AvatarTop), size = 14.dp)
                Spacer(Modifier.width(PulseSpace.x2))
                Box(Modifier.tokenGlass(tk, PulseShapes.m, null, 0f).padding(horizontal = PulseSpace.x4, vertical = 10.dp)) {
                    // v1.0.1: inline Markdown (**bold**, *italic*, `code`) instead of raw asterisks; errors stay verbatim
                    if (m.failed) Text(m.text, style = type.body.copy(color = tk.readable(tk.status.warn)))
                    else Text(markdown(com.deb.pulse.coach.RichReply.typeset(m.text)), style = type.body.copy(color = tk.text.primary))
                }
            }
        }
    }
}

/** v1.3.2: under a reply that was cut off for length: a quiet note and a "Continue" button. */
@Composable
private fun ContinueRow(a: Atmos, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    Row(Modifier.fillMaxWidth().padding(start = 22.dp, top = PulseSpace.x2), verticalAlignment = Alignment.CenterVertically) {
        Text("Reply cut off at the length limit.", style = PulseTheme.type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.weight(1f))
        PulseButton("Continue", onClick, kind = ButtonKind.Secondary, height = 40.dp)
    }
}

/** v1.3.2: the coach's one-time question about reply style, as a coach bubble with two answers. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StyleOffer(a: Atmos, onVisual: () -> Unit, onPlain: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Row(Modifier.fillMaxWidth()) {
        com.deb.pulse.ui.fx.CoachGlyph(tk.readable(a.hi, 3.0), Modifier.padding(top = AvatarTop), size = 14.dp)
        Spacer(Modifier.width(PulseSpace.x2))
        Column(Modifier.weight(1f).tokenGlass(tk, PulseShapes.m, null, 0f).padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3)) {
            Text("Would you like my replies in a more visual, easy-to-digest style? Headings, number cards, bars and step-by-step plans.",
                style = type.body.copy(color = tk.text.primary))
            FlowRow(Modifier.padding(top = PulseSpace.x3), horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2), verticalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                PulseButton("Yes, visual", onVisual, a = a, height = 40.dp)
                PulseButton("Keep it plain", onPlain, kind = ButtonKind.Secondary, height = 40.dp)
            }
            Text("You can change this any time in Settings → AI coach.", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
        }
    }
}

/** Waiting for the first token: a glass bubble with three skeleton lines under a slow shimmer; the glyph breathes. */
@Composable
private fun TypingBubble(a: Atmos) {
    val tk = PulseTheme.tokens
    val t = com.deb.pulse.ui.fx.fxTime()
    Row(verticalAlignment = Alignment.Top) {
        com.deb.pulse.ui.fx.CoachGlyph(tk.readable(a.hi, 3.0), Modifier.padding(top = AvatarTop).graphicsLayer { alpha = 0.55f + 0.45f * (0.5f + 0.5f * kotlin.math.sin(t.value * 3.2f)) }, size = 14.dp)
        Spacer(Modifier.width(PulseSpace.x2))
        Box(Modifier.width(232.dp).tokenGlass(tk, PulseShapes.m, null, 0f).padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3)) {
            Canvas(Modifier.fillMaxWidth().height(40.dp)) {
                val lh = 8.dp.toPx(); val gap = 8.dp.toPx()
                val widths = floatArrayOf(1f, 0.86f, 0.55f)
                val sweep = ((t.value * 0.55f) % 1.4f) - 0.2f
                widths.forEachIndexed { i, w ->
                    val y = i * (lh + gap)
                    val r = androidx.compose.ui.geometry.CornerRadius(lh / 2)
                    drawRoundRect(tk.glass.fill(0.10f), topLeft = androidx.compose.ui.geometry.Offset(0f, y), size = androidx.compose.ui.geometry.Size(size.width * w, lh), cornerRadius = r)
                    val cx = (sweep - i * 0.06f) * size.width
                    drawRoundRect(Brush.horizontalGradient(listOf(Color.Transparent, a.hi.copy(alpha = 0.32f), Color.Transparent), startX = cx - size.width * 0.28f, endX = cx + size.width * 0.28f),
                        topLeft = androidx.compose.ui.geometry.Offset(0f, y), size = androidx.compose.ui.geometry.Size(size.width * w, lh), cornerRadius = r)
                }
            }
        }
    }
}

/** A reply that is still streaming: the text so far, newest words fading in, and a pulsing tail dot. */
@Composable
private fun StreamingBubble(text: String, a: Atmos) {
    val tk = PulseTheme.tokens
    val t = com.deb.pulse.ui.fx.fxTime()
    val rich = remember(text) { com.deb.pulse.coach.RichReply.parse(text, streaming = true).takeIf { com.deb.pulse.coach.RichReply.isRich(it) } }
    if (rich != null) {
        Row(Modifier.fillMaxWidth()) {
            com.deb.pulse.ui.fx.CoachGlyph(tk.readable(a.hi, 3.0), Modifier.padding(top = AvatarTop), size = 14.dp)
            Spacer(Modifier.width(PulseSpace.x2))
            Box(Modifier.weight(1f).tokenGlass(tk, PulseShapes.m, null, 0f).padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3)) { RichReplyView(rich, tk.readable(a.hi, 3.0)) }
        }
        return
    }
    Row(Modifier.widthIn(max = 330.dp)) {
        com.deb.pulse.ui.fx.CoachGlyph(tk.readable(a.hi, 3.0), Modifier.padding(top = AvatarTop), size = 14.dp)
        Spacer(Modifier.width(PulseSpace.x2))
        Box(Modifier.tokenGlass(tk, PulseShapes.m, null, 0f).padding(horizontal = PulseSpace.x4, vertical = 10.dp)) {
            // v1.0.1: Markdown while streaming (an unclosed ** styles the rest; a half-arrived marker is held back),
            // then the newest ~24 visible characters fade in as before
            val md = markdown(com.deb.pulse.coach.RichReply.typeset(text), streaming = true)
            val cut = md.length - minOf(24, md.length)
            val styled = androidx.compose.ui.text.buildAnnotatedString {
                append(md)
                addStyle(androidx.compose.ui.text.SpanStyle(color = tk.text.secondary), cut, md.length)
                pushStyle(androidx.compose.ui.text.SpanStyle(color = tk.readable(a.hi, 3.0).copy(alpha = 0.45f + 0.55f * (0.5f + 0.5f * kotlin.math.sin(t.value * 6f))))); append("  ●"); pop()
            }
            Text(styled, style = PulseTheme.type.body.copy(color = tk.text.primary))
        }
    }
}
