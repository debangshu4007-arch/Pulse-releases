package com.deb.pulse.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deb.pulse.data.Diagnostics
import com.deb.pulse.data.HealthConnectRepository
import com.deb.pulse.diag.BannerKind
import com.deb.pulse.diag.Diagnosis
import com.deb.pulse.diag.ReadState
import com.deb.pulse.diag.Report
import com.deb.pulse.diag.SetupInfo
import com.deb.pulse.diag.Sources
import com.deb.pulse.diag.TypeStatus
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseSpace
import com.deb.pulse.ui.theme.StatusScrim
import java.time.ZoneId

@Composable
fun stateColor(s: ReadState): Color {
    val tk = PulseTheme.tokens
    return when (s) {
        ReadState.OK -> tk.text.secondary   // normal = quiet (review #5: colour only for non-normal states)
        ReadState.EMPTY, ReadState.PARTIAL -> tk.status.warn
        ReadState.PENDING -> tk.status.info
        ReadState.SKIPPED -> tk.text.secondary
        else -> tk.status.error
    }
}

/** "NO PERMISSION" → "No permission" (sentence case for the status words, review #6). */
fun stateWord(s: ReadState): String = s.short.lowercase().replaceFirstChar { it.uppercase() }

/** Everything Pulse knows about the Health Connect setup and the last read, with a copyable text report. */
@Composable
fun DataCheckScreen(diag: Diagnostics, live: List<TypeStatus>?, refreshing: Boolean, onRun: () -> Unit, onBack: () -> Unit, ghAccount: String? = null,
    /** v0.8.2: last sync, background access and what the local store holds. */
    sync: (@Composable () -> Unit)? = null) {
    val ctx = LocalContext.current
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val h = rememberHaptics()
    val statuses = live?.takeIf { it.isNotEmpty() } ?: diag.types
    val setup = diag.setup
    var copied by remember { mutableStateOf(false) }
    val body3d = remember(diag.at, refreshing) { com.deb.pulse.ui.body.BodyRenderDiag.rows(ctx) }
    val report = Report.build(setup, statuses, ZoneId.systemDefault(), diag.at, diag.totalMs, diag.mode,
        listOfNotNull(diag.note?.let { "Note: $it" }) + com.deb.pulse.diag.CloudDiagnosis.reportLines(diag.cloud) +
            ("Google Health setup: " + remember { runCatching { com.deb.pulse.gh.GhAuth.setupLine(ctx) }.getOrElse { "package ${ctx.packageName}" } }) +
            ("3D body:") + body3d.map { (k, v) -> "  $k: $v" } + com.deb.pulse.ui.med.MedDiag.reportLines(ctx))
    val ok: Color? = null; val bad = tk.status.error; val warn = tk.status.warn
    val scroll = rememberScrollState()

    Box(Modifier.fillMaxSize().background(tk.surface.page)) {
    Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
        SettingsHero("Settings", "Data check", "What arrived from Health Connect and Google Health, and why something might be missing.", back = "Settings" to onBack)
        Column(Modifier.padding(horizontal = PulseSpace.edge).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(PulseSpace.cardGap)) {
            val banner = com.deb.pulse.diag.CloudDiagnosis.pick(Diagnosis.banner(statuses, setup, com.deb.pulse.diag.CloudDiagnosis.covered(diag.cloud)), diag.cloud, com.deb.pulse.gh.SourceMode.AUTO)
                ?: Diagnosis.banner(emptyList(), null)
            if (banner.kind != BannerKind.NONE) {
                SettingsCard(Modifier.staggerIn(0)) {
                    Text(banner.title, style = type.labelL.copy(color = tk.readable(warn)))
                    Spacer(Modifier.height(PulseSpace.x1))
                    Text(banner.body, style = type.body.copy(color = tk.text.primary))
                }
            }
            sync?.invoke()
            DiagnosticsTile(diag)
            Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                PulseButton(if (copied) "Copied, paste it in chat" else "Copy report", {
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("Pulse data check", report))
                    copied = true; h.confirm()
                }, Modifier.fillMaxWidth())
                PulseButton(if (refreshing) "Checking…" else "Run check again", { if (!refreshing) { copied = false; onRun() } }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
            }

            SettingsCard(Modifier.staggerIn(1)) {
                CardEyebrow("Health Connect data")
                if (statuses.isEmpty()) Text(if (diag.cloud != null && diag.at != null) "Health Connect wasn't read (Data source is Google Health, or Health Connect is unavailable)." else "No refresh recorded yet. Tap Run check again.",
                    style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
                statuses.forEach { s ->
                    Row(Modifier.fillMaxWidth().padding(top = PulseSpace.x2), verticalAlignment = Alignment.CenterVertically) {
                        Text(s.type.label, style = type.body.copy(color = tk.text.primary), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(stateWord(s.state), style = type.labelM.copy(color = tk.readable(stateColor(s.state))), maxLines = 1, softWrap = false, modifier = Modifier.padding(start = PulseSpace.x2))
                    }
                    val bits = buildList {
                        if (s.answered) add("${s.records} records")
                        s.newest?.let { add("newest ${clockDay(it)}") }
                        if (s.origins.isNotEmpty()) add("from " + s.origins.joinToString { Sources.friendly(it) })
                        if (s.calls > 0) add("${s.calls} call(s), ${"%.1f".format(s.ms / 1000.0)} s")
                    }
                    if (bits.isNotEmpty()) Text(bits.joinToString(" · "), style = type.bodyS.copy(color = tk.text.secondary))
                    s.message?.let { Text(it, style = type.bodyS.copy(color = if (s.answered) tk.text.secondary else tk.readable(warn))) }
                }
            }
            CloudCheckTile(diag.cloud, ghAccount, Modifier.staggerIn(2))
            SettingsCard(Modifier.staggerIn(2)) {
                CardEyebrow("3D body")
                Spacer(Modifier.height(PulseSpace.x2))
                body3d.forEach { (k, v) ->
                    kvRow(k, v, when {
                        k == "Last error" -> warn
                        k == "WebGL" && v.startsWith("yes") -> ok
                        k == "WebGL" && (v == "no" || v.startsWith("no (")) -> bad
                        k == "Renderer" && v.startsWith("baked") -> warn
                        else -> null
                    })
                }
            }
            SettingsCard(Modifier.staggerIn(2)) {
                CardEyebrow("Health Connect")
                Spacer(Modifier.height(PulseSpace.x2))
                if (setup == null) Text("Not checked yet.", style = type.bodyS.copy(color = tk.text.secondary))
                else {
                    kvRow("Status", setup.hcStatus, if (setup.hcStatus == "AVAILABLE") ok else bad)
                    kvRow("Provider", setup.hcProvider)
                    kvRow("Version", setup.hcVersion ?: "unknown")
                    kvRow("Phone", "${setup.device} · Android SDK ${setup.sdkInt}")
                    setup.osBuild?.let { kvRow("System", it) }
                    kvRow("Google Health app", setup.googleHealthVersion ?: "not installed", if (setup.googleHealthVersion == null) bad else null)
                    kvRow("Google Fit", setup.googleFitVersion ?: "not installed")
                    kvRow("History access", if (setup.historyGranted) "granted" else "not granted (30 days only)", if (setup.historyGranted) ok else warn)
                    kvRow("Background access", if (setup.backgroundGranted) "granted" else "not granted", if (setup.backgroundGranted) ok else null)
                    kvRow("Animator scale", setup.animatorScale?.let { "%.1f".format(it) } ?: "?")
                }
            }
            SettingsCard(Modifier.staggerIn(3)) {
                CardEyebrow("Permissions")
                Spacer(Modifier.height(PulseSpace.x2))
                when {
                    setup == null -> Text("Not checked yet.", style = type.bodyS.copy(color = tk.text.secondary))
                    setup.granted == null -> Text("Permission check failed: ${setup.grantError}", style = type.bodyS.copy(color = tk.readable(bad)))
                    setup.requested.isEmpty() -> Text("No permissions requested yet.", style = type.bodyS.copy(color = tk.text.secondary))
                    else -> setup.requested.forEach { p ->
                        val g = p in setup.granted
                        kvRow(SetupInfo.shortPerm(p), if (g) "Granted" else "Missing", if (g) ok else bad)
                    }
                }
            }
            SettingsCard(padding = PulseSpace.x1) {
                SettingsNavRow("Pulse's Health Connect permissions", null) { HealthConnectRepository.openPulsePermissions(ctx) }
                SettingsDivider()
                SettingsNavRow("Google Health in Health Connect", null) { HealthConnectRepository.openGoogleHealthPermissions(ctx) }
                SettingsDivider()
                SettingsNavRow("Open Google Health app", null) { HealthConnectRepository.openGoogleHealth(ctx) }
                if (HealthConnectRepository.isXiaomi) {
                    SettingsDivider()
                    SettingsNavRow("Xiaomi Autostart settings", null) { HealthConnectRepository.openBatterySettings(ctx, ctx.packageName) }
                }
            }
            var showReport by remember { mutableStateOf(false) }
            SettingsCard(padding = PulseSpace.x1) {
                SettingsNavRow("Report preview", "The text Copy report puts on the clipboard", trailing = if (showReport) "Hide" else "Show", open = showReport) { showReport = !showReport }
                androidx.compose.animation.AnimatedVisibility(showReport) {
                    Text(report, style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(horizontal = PulseSpace.x4).padding(bottom = PulseSpace.x3))
                }
            }
            Spacer(Modifier.height(PulseSpace.x8))
        }
    }
    StatusScrim(Modifier.align(Alignment.TopCenter), remember { derivedStateOf { scroll.value.toFloat() } })
    }
}

private val dm = java.time.format.DateTimeFormatter.ofPattern("d MMM HH:mm")
fun clockDay(t: java.time.Instant): String = t.atZone(ZoneId.systemDefault()).format(dm)
