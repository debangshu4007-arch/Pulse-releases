package com.deb.pulse.ui.screens

import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.AskRoute
import com.deb.pulse.coach.Coach
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace

/**
 * Public v1.0: the bring-your-own-key sheet an Ask Pulse entry opens when the active provider has no AI key.
 * v1.0 (Deb, 3 Nov): the provider is a compact single-row dropdown ([ProviderDropdown]: monogram, name, one-line
 * subtitle, chevron) whose anchored menu lists every provider Settings › AI coach supports ([CoachProvider.entries],
 * same rows), each with its "Get a key" page; picking one makes it the active provider ([onProvider]). Takes the pasted key (plus base URL and model id for
 * Custom, which has no defaults), saves it in the same encrypted per-provider store and runs the same connection test as
 * Settings ([onSave] → CoachViewModel.setupKey), and on a passing test continues into the tapped entry ([onContinue]).
 * Google AI Studio is marked as the free option, not the only path. Scrim tap / Back / Not now dismiss it.
 */
@Composable
fun AskSetupSheet(
    ui: CoachUi,
    onOpenLink: (String) -> Unit,
    onProvider: (CoachProvider) -> Unit,
    onSave: (provider: CoachProvider, key: String, base: String?, model: String?) -> Unit,
    onAllSettings: () -> Unit,
    onContinue: () -> Unit,
    onDismiss: () -> Unit,
) {
    com.deb.pulse.ui.train.BottomSheetScrim(onDismiss) { m ->
        AskSetupCard(ui, m, onOpenLink, onProvider, onSave, onAllSettings, onContinue, onDismiss)
    }
}

/** The sheet's card on its own (renders draw it inline). [submittedAtStart] = a save + test is in flight or done (renders). */
@Composable
fun AskSetupCard(
    ui: CoachUi, modifier: Modifier = Modifier,
    onOpenLink: (String) -> Unit = {}, onProvider: (CoachProvider) -> Unit = {},
    onSave: (CoachProvider, String, String?, String?) -> Unit = { _, _, _, _ -> },
    onAllSettings: () -> Unit = {}, onContinue: () -> Unit = {}, onDismiss: () -> Unit = {},
    initialKey: String = "", submittedAtStart: Boolean = false, pickerOpen: Boolean = false,
) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    var pr by remember(ui.provider) { mutableStateOf(ui.provider) }
    var open by remember { mutableStateOf(pickerOpen) }
    var key by remember { mutableStateOf(initialKey) }
    var base by remember { mutableStateOf(ui.base) }
    var model by remember(pr) { mutableStateOf(if (pr == ui.provider) ui.modelId else Coach.defaultModel(pr)) }
    var submitted by remember { mutableStateOf(submittedAtStart) }
    val mine = ui.provider == pr
    val testing = submitted && mine && ui.testing
    val ok = submitted && mine && ui.testOk == true && ui.hasKey && !ui.testing
    val failed = submitted && mine && ui.testOk == false && !ui.testing
    // a passing test continues into the tapped Ask entry (a beat later, so the check is seen)
    LaunchedEffect(ok) { if (ok) { kotlinx.coroutines.delay(650); onContinue() } }
    val accent = tk.readable(tk.brand.glow)
    val warn = tk.readable(tk.status.warn)
    val savedHere = ui.savedKeys.containsKey(pr)
    val needsBase = AskRoute.needsBase(pr)
    val needsModel = AskRoute.needsModel(pr)
    val baseOk = !needsBase || Coach.normalizeBase(base) != null
    val modelOk = !needsModel || model.isNotBlank()
    val canSave = (key.isNotEmpty() || savedHere) && baseOk && modelOk && !testing
    fun tagline(p: CoachProvider) = if (p == AskRoute.FREE_PROVIDER) "Free tier · ${p.tagline}" else p.tagline

    GlassCard(modifier.widthIn(max = 480.dp).fillMaxWidth().testTag("ask-setup").semantics { paneTitle = "Connect your AI" },
        a = tk.brand, glow = 0.42f, padding = 20.dp) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(PulseSpace.x3)) {
            // grab handle
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp, 4.dp).clip(PulseShapes.full).background(tk.glass.line(0.22f)))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.deb.pulse.ui.fx.CoachGlyph(tk.readable(tk.brand.glow, 3.0))
                Spacer(Modifier.width(PulseSpace.x2))
                CardEyebrow("Ask Pulse")
            }
            Text("Connect your AI", style = type.headline, maxLines = 2)
            Text("Ask Pulse runs on an AI provider you choose. Bring your own API key; it stays encrypted on this phone. No key yet? Google AI Studio has a free tier.",
                style = type.body.copy(color = tk.text.secondary))

            // ---- provider (same rows as Settings › AI coach)
            FieldLabel("Provider", Modifier.padding(top = PulseSpace.x1))
            ProviderDropdown(pr, open, { open = it }, saved = { ui.savedKeys.containsKey(it) }, tagline = ::tagline) { p ->
                open = false
                if (p != pr) { pr = p; key = ""; submitted = false; onProvider(p) }
            }

            // ---- base URL + model id (Custom only: it has no defaults)
            if (needsBase) {
                FieldLabel("Base URL")
                SettingsField(base, { base = it.trim(); if (failed) submitted = false }, "https://host/v1", Modifier.fillMaxWidth().testTag("ask-setup-base"))
                if (base.isNotBlank() && Coach.normalizeBase(base) == null)
                    Text("That doesn't look like an http(s) URL.", style = type.bodyS.copy(color = warn), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            if (needsModel) {
                FieldLabel("Model id")
                SettingsField(model, { model = it.trim(); if (failed) submitted = false }, "Model id from your provider", Modifier.fillMaxWidth().testTag("ask-setup-model"))
            }

            // ---- key
            Row(Modifier.fillMaxWidth().padding(top = PulseSpace.x1), verticalAlignment = Alignment.CenterVertically) {
                FieldLabel("${pr.short} API key", Modifier.weight(1f))
                AskRoute.keyUrl(pr)?.let { url ->
                    TextAction("Get a key ›", Modifier.testTag("ask-setup-get-key"), color = accent) { onOpenLink(url) }
                }
            }
            SettingsField(key, { key = it.trim(); if (failed) submitted = false },
                if (savedHere) "Saved key · paste a new one to replace it" else "Paste your key", Modifier.fillMaxWidth().testTag("ask-setup-key"), secret = true)
            val hint = if (failed) null else AskRoute.prefixHint(pr, key)
            hint?.let { Text(it, style = type.bodyS.copy(color = warn), maxLines = 2) }
            if (pr == CoachProvider.GEMINI && !ok && !failed && hint == null) {
                Text("Needs an API key from aistudio.google.com/apikey — consumer Gemini AI Pro / Google One plans don't include API access.",
                    style = type.bodyS.copy(color = tk.text.secondary))
            }
            if (!needsModel && !ok && !failed && hint == null)
                Text("Model: ${modelChipLabel(model).ifBlank { model }} · change it later in Settings",
                    style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            if (failed) Text("That key didn't connect: ${ui.testResult ?: "no reply"}. Check it and try again.",
                style = type.bodyS.copy(color = tk.readable(tk.status.error)), maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (ok) Text("Connected to ${pr.short}. Opening Ask Pulse…", style = type.bodyS.copy(color = tk.readable(tk.status.success)),
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)

            if (!ok) PulseButton(
                when { testing -> "Testing…"; key.isEmpty() && savedHere -> "Test saved key"; else -> "Save and test" },
                { if (canSave) { submitted = true; onSave(pr, key, base.takeIf { needsBase }, model.takeIf { needsModel }) } },
                Modifier.fillMaxWidth().testTag("ask-setup-save"),
                enabled = canSave,
            )
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                TextAction("All AI settings", color = tk.text.secondary, start = true, onClick = onAllSettings)
                TextAction("Not now", color = tk.text.secondary, onClick = onDismiss)
            }
        }
    }
}

/**
 * Compact provider picker: the closed field is one [ProviderRow] header (monogram, name, one-line subtitle, chevron);
 * tapping it opens an anchored menu (a focusable Popup, the anchor's width, below it or flipped above when there's no
 * room, clamped to the window) listing every provider with the same rows; the current one carries the check.
 */
@Composable
internal fun ProviderDropdown(
    selected: CoachProvider, expanded: Boolean, onExpanded: (Boolean) -> Unit,
    saved: (CoachProvider) -> Boolean, tagline: (CoachProvider) -> String, onPick: (CoachProvider) -> Unit,
) {
    val tk = PulseTheme.tokens
    val density = LocalDensity.current
    var anchorW by remember { mutableStateOf(0) }
    val chevron by animateFloatAsState(if (expanded) 1f else 0f, tween(180), label = "chevron")
    Box(Modifier.fillMaxWidth().onGloballyPositioned { anchorW = it.size.width }
        .testTag("ask-setup-provider").semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" }) {
        ProviderRow(selected, saved(selected), selected = true, header = true, open = chevron, tagline = tagline(selected), taglineLines = 1) {
            onExpanded(!expanded)
        }
        if (expanded && anchorW > 0) {
            val gap = with(density) { 6.dp.roundToPx() }
            val margin = with(density) { 8.dp.roundToPx() }
            Popup(
                popupPositionProvider = remember(gap, margin) { AnchoredBelow(gap, margin) },
                onDismissRequest = { onExpanded(false) },
                properties = PopupProperties(focusable = true),
            ) {
                Column(
                    Modifier.width(with(density) { anchorW.toDp() }).heightIn(max = 420.dp)
                        .clip(PulseShapes.m).background(tk.surface.raised).border(1.dp, tk.glass.hairline, PulseShapes.m)
                        .verticalScroll(rememberScrollState()).padding(PulseSpace.x1)
                        .testTag("ask-setup-providers").semantics { paneTitle = "Providers" },
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    CoachProvider.entries.forEach { p ->
                        ProviderRow(p, saved(p), selected = p == selected, header = false, open = 0f, tagline = tagline(p)) { onPick(p) }
                    }
                }
            }
        }
    }
}

/** Below the anchor at its left edge, flipped above when it would leave the window, clamped [margin] from its edges. */
private class AnchoredBelow(private val gap: Int, private val margin: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val maxX = (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin)
        val x = anchorBounds.left.coerceIn(margin, maxX)
        var y = anchorBounds.bottom + gap
        if (y + popupContentSize.height > windowSize.height - margin) {
            val above = anchorBounds.top - gap - popupContentSize.height
            y = if (above >= margin) above else (windowSize.height - margin - popupContentSize.height).coerceAtLeast(margin)
        }
        return IntOffset(x, y)
    }
}
