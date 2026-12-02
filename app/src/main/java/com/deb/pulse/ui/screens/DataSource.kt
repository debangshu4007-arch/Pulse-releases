package com.deb.pulse.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deb.pulse.data.AppSettings
import com.deb.pulse.diag.ReadState
import com.deb.pulse.gh.CloudReport
import com.deb.pulse.gh.CloudState
import com.deb.pulse.gh.GhStatus
import com.deb.pulse.gh.SourceMode
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace

@Composable
fun cloudColor(s: CloudState): androidx.compose.ui.graphics.Color {
    val tk = PulseTheme.tokens
    return when (s) {
        CloudState.OK -> tk.status.success
        CloudState.PARTIAL, CloudState.OFFLINE, CloudState.NEEDS_CONSENT -> tk.status.warn
        CloudState.NOT_CONNECTED -> tk.text.secondary
        else -> tk.status.error
    }
}

/** Selectable capsule (tokens): selected = brand tint + brand outline. 40 dp visual, 48 dp target. */
@Composable
internal fun ChoiceChip(text: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val line = if (selected) tk.readable(tk.brand.glow, 3.0) else tk.glass.line(0.16f)
    Box(modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.height(40.dp).clip(PulseShapes.full).background(if (selected) tk.brand.mid.copy(alpha = 0.18f) else tk.glass.fill(0.06f))
            .border(1.dp, line, PulseShapes.full).clickable(onClick = onClick).padding(horizontal = PulseSpace.x4)
            .semantics { role = Role.RadioButton; this.selected = selected }, contentAlignment = Alignment.Center) {
            Text(text, style = PulseTheme.type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
        }
    }
}

/**
 * Settings → Data source (v0.6): Auto / Health Connect / Google Health, the Google account whose Google Health data
 * Pulse reads, its sync status, and Connect / Switch account / Disconnect. v1.0: tokens, one neutral card, a status
 * chip only when something is wrong, one primary (Connect) at most.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DataSourceTile(
    settings: AppSettings, cloud: CloudReport?, busy: Boolean, message: String?,
    onMode: (SourceMode) -> Unit, onConnect: () -> Unit, onDisconnect: () -> Unit, onDataCheck: () -> Unit,
    retryAccount: String? = null, onRetry: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    SettingsCard {
        Text("Data source", style = type.labelL.copy(color = tk.text.primary))
        Spacer(Modifier.height(PulseSpace.x1))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PulseSpace.chipGap)) {
            SourceMode.entries.forEach { m -> ChoiceChip(m.label, m == settings.sourceMode) { if (m != settings.sourceMode) onMode(m) } }
        }
        Text(settings.sourceMode.blurb + ".", style = type.bodyS.copy(color = tk.text.secondary))
        Spacer(Modifier.height(PulseSpace.x4))
        SettingsDivider(0.dp)
        Spacer(Modifier.height(PulseSpace.x3))
        FlowRow(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(PulseSpace.x1)) {
            Column(Modifier.weight(1f).padding(end = PulseSpace.x2)) {
                Text("Google Health (cloud, optional)", style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                Text(settings.ghAccount ?: "No account connected", style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val st = if (settings.ghAccount == null) CloudState.NOT_CONNECTED else cloud?.state ?: CloudState.NOT_CONNECTED
            val pending = settings.ghAccount != null && cloud?.account != settings.ghAccount && cloud?.state != CloudState.OK
            if (pending) com.deb.pulse.ui.theme.StatusChip("Pending", tk.status.info, Modifier.align(Alignment.CenterVertically))
            else if (st != CloudState.OK && st != CloudState.NOT_CONNECTED) com.deb.pulse.ui.theme.StatusChip(st.short.lowercase().replaceFirstChar { it.uppercase() }, cloudColor(st), Modifier.align(Alignment.CenterVertically))
        }
        val msg = message ?: com.deb.pulse.gh.GhConsentDiag.friendlyFromReport(cloud?.message)?.takeIf { settings.ghAccount != null && cloud?.state != CloudState.OK }
        msg?.let { Text(it, style = type.bodyS.copy(color = if (cloud?.state == CloudState.OK) tk.text.secondary else tk.readable(tk.status.warn)), modifier = Modifier.padding(top = PulseSpace.x1)) }
        cloud?.at?.takeIf { settings.ghAccount != null }?.let { Text("Last sync ${clockDay(it)}" + (cloud.from?.let { f -> " · days $f – ${cloud.to}" } ?: ""), style = type.bodyS.copy(color = tk.text.secondary)) }
        Spacer(Modifier.height(PulseSpace.x3))
        if (settings.ghAccount == null) {
            PulseButton(if (busy) "Connecting…" else "Connect Google Health", { if (!busy) onConnect() }, Modifier.fillMaxWidth(), height = 44.dp)
            if (retryAccount != null) {
                Spacer(Modifier.height(PulseSpace.x2))
                PulseButton(if (busy) "Working…" else "Retry connect", { if (!busy) onRetry() }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, height = 44.dp)
                Text("Retries $retryAccount without the account chooser.", style = type.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = PulseSpace.x1))
            }
            Text("Optional fallback if your watch app isn't writing to Health Connect. Most users should use Health Connect (local, no Google sign-in). Cloud sync requires your own Google Cloud OAuth project or approved tester access (otherwise Google returns Error 403).",
                style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
        } else {
            if (cloud?.state == CloudState.AUTH_FAILED || cloud?.state == CloudState.NEEDS_CONSENT) {
                PulseButton(if (busy) "Working…" else "Retry connect", { if (!busy) onRetry() }, Modifier.fillMaxWidth(), height = 44.dp)
                Spacer(Modifier.height(PulseSpace.x2))
            }
            // stacked, so neither label is cut at 360 dp × 1.3 (v1.0)
            PulseButton(if (busy) "Working…" else if (cloud?.state == CloudState.NEEDS_CONSENT) "Reconnect" else "Switch account", { if (!busy) onConnect() },
                Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, height = 44.dp)
            Spacer(Modifier.height(PulseSpace.x2))
            PulseButton("Disconnect", { if (!busy) onDisconnect() }, Modifier.fillMaxWidth(), kind = ButtonKind.Destructive, height = 44.dp)
            if (cloud?.state == CloudState.NOT_LINKED) {
                Spacer(Modifier.height(PulseSpace.x2))
                PulseButton("Link Google Health", {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cloud.signupUrl ?: com.deb.pulse.gh.GhApi.SIGNUP_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }, Modifier.fillMaxWidth(), height = 44.dp)
            }
        }
        TextAction("Cloud details in Data check", Modifier.padding(top = PulseSpace.x1), start = true, onClick = onDataCheck)
    }
}

/** Data check section for the cloud source: per kind state, HTTP code, records, time and the error body. */
@Composable
fun CloudCheckTile(cloud: CloudReport?, account: String?, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    SettingsCard(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardEyebrow("Google Health cloud", Modifier.weight(1f))
            val st = cloud?.state ?: CloudState.NOT_CONNECTED
            if (st != CloudState.OK) com.deb.pulse.ui.theme.StatusChip(st.short.lowercase().replaceFirstChar { it.uppercase() }, cloudColor(st))
        }
        Spacer(Modifier.height(PulseSpace.x2))
        kvRow("Account", account ?: cloud?.account ?: "not connected")
        cloud?.healthUserId?.let { kvRow("Health user id", it) }
        cloud?.at?.let { kvRow("Last sync", clockDay(it) + " · ${"%.1f".format(cloud.totalMs / 1000.0)} s") }
        cloud?.from?.let { kvRow("Days fetched", "$it – ${cloud.to}") }
        cloud?.message?.let { Text(it, style = type.bodyS.copy(color = if (cloud.state == CloudState.OK) tk.text.secondary else tk.readable(tk.status.warn)), modifier = Modifier.padding(top = PulseSpace.x1)) }
        val ctx = LocalContext.current
        val setup = androidx.compose.runtime.remember { runCatching { com.deb.pulse.gh.GhAuth.setupLine(ctx) }.getOrElse { "package ${ctx.packageName} · signing SHA-1 unreadable" } }
        Text(setup, style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x1))
        cloud?.detail?.takeIf { it.isNotEmpty() }?.let { d ->
            Text("Last consent result", style = type.labelL.copy(color = tk.text.primary), modifier = Modifier.padding(top = PulseSpace.x2))
            Text(d.joinToString("\n"), style = type.bodyS.copy(color = tk.text.secondary))
        }
        if (cloud == null || cloud.statuses.isEmpty()) Text("No cloud sync yet. Connect in Settings → Data source.", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x1))
        val shown = cloud?.statuses.orEmpty().filter { it.state != ReadState.SKIPPED }
        val skipped = cloud?.statuses.orEmpty().filter { it.state == ReadState.SKIPPED }
        shown.forEach { CloudRow(it) }
        if (skipped.isNotEmpty()) Text(skipped.map { it.kind.dataType }.distinct().let { t -> "${t.size} data types skipped until this is fixed: ${t.joinToString()}" },
            style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
    }
}

@Composable
private fun CloudRow(s: GhStatus) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Column(Modifier.fillMaxWidth().padding(top = PulseSpace.x2)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.kind.label, style = type.body.copy(color = tk.text.primary), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text((s.http?.let { "HTTP $it  " } ?: "") + stateWord(s.state), style = type.labelM.copy(color = tk.readable(stateColor(s.state))), maxLines = 1, softWrap = false)
        }
        val bits = buildList {
            add(s.kind.dataType)
            if (s.ok) add("${s.records} records")
            s.newest?.let { add("newest ${clockDay(it)}") }
            if (s.calls > 0) add("${s.calls} call(s), ${"%.1f".format(s.ms / 1000.0)} s")
        }
        Text(bits.joinToString(" · "), style = type.bodyS.copy(color = tk.text.secondary))
        s.message?.let { Text(it, style = type.bodyS.copy(color = if (s.state == ReadState.SKIPPED) tk.text.secondary else tk.readable(tk.status.warn))) }
        s.body?.takeIf { it.isNotBlank() }?.let { Text(it.take(400), style = type.bodyS.copy(color = tk.text.secondary)) }
    }
}

/** Key/value row whose key never wraps mid-word (v0.5's "Goo/gle Heal/th" bug): key keeps its width, value wraps. */
@Composable
fun kvRow(k: String, v: String, c: androidx.compose.ui.graphics.Color? = null) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Text(k, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
        Text(v, style = type.bodyS.copy(color = c?.let { tk.readable(it) } ?: tk.text.primary), modifier = Modifier.weight(1f).padding(start = PulseSpace.x3), textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}
