package com.deb.pulse.ui.sources

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deb.pulse.ble.FoundStrap
import com.deb.pulse.ble.HrmState
import com.deb.pulse.ble.HrmStatus
import com.deb.pulse.backup.BackupState
import com.deb.pulse.importer.apple.AppleImportMeta
import com.deb.pulse.importer.apple.AppleImportState
import com.deb.pulse.importer.apple.AppleRange
import com.deb.pulse.sources.SourceCatalog
import com.deb.pulse.sources.SourceMetric
import com.deb.pulse.sources.SourcesState
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.screens.CardEyebrow
import com.deb.pulse.ui.screens.ChoiceChip
import com.deb.pulse.ui.screens.SettingsCard
import com.deb.pulse.ui.screens.SettingsDivider
import com.deb.pulse.ui.screens.SettingsNavRow
import com.deb.pulse.ui.screens.SettingsSection
import com.deb.pulse.ui.screens.SettingsToggleRow
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseSpace

/** "just now" / "12 min ago" / "3 h ago" / "2 d ago" (pure, tested). */
object Ago {
    fun of(ms: Long?, now: Long): String {
        if (ms == null || ms <= 0) return "never"
        val m = (now - ms) / 60_000
        return when {
            m < 1 -> "just now"
            m < 60 -> "$m min ago"
            m < 48 * 60 -> "${m / 60} h ago"
            else -> "${m / 1440} d ago"
        }
    }

    fun bytes(b: Long?): String = when {
        b == null -> "—"
        b < 1024 -> "$b B"
        b < 1024 * 1024 -> "%.0f KB".format(b / 1024.0)
        else -> "%.1f MB".format(b / 1048576.0)
    }
}

/** Body composition values for people: 72.4 kg, 18.2 %, 1,640 kcal/day, 178 cm. */
object BodyFmt {
    fun of(b: com.deb.pulse.sources.BodyLatest): String = when (b.metric) {
        SourceMetric.WEIGHT, SourceMetric.LEAN_MASS -> "%.1f kg".format(b.value)
        SourceMetric.BODY_FAT -> "%.1f %%".format(b.value)
        SourceMetric.BMR -> "%,d kcal/day".format(Math.round(b.value))
        SourceMetric.HEIGHT -> "%d cm".format(Math.round(b.value * 100))
        else -> "%.1f".format(b.value)
    }
}

/** What a metric row says: "Auto · Garmin Connect", "Oura · your pick", "No source yet". */
object MetricLine {
    fun of(m: SourceMetric, s: SourcesState): String {
        val ov = s.overrides[m]
        val seen = s.seen[m].orEmpty()
        return when {
            ov != null -> "${SourceCatalog.name(ov)} · your pick" + if (ov !in seen) " (no data yet, Auto fills in)" else ""
            seen.isEmpty() -> "No source yet"
            else -> {
                val active = s.active[m] ?: seen.maxByOrNull { it.value.lastSeen }!!.key
                "Auto · ${SourceCatalog.name(active)}" + if (seen.size > 1) " · ${seen.size} sources" else ""
            }
        }
    }

    /** Origins listed under a metric, best (Auto order) first. */
    fun origins(m: SourceMetric, s: SourcesState): List<String> =
        s.seen[m].orEmpty().keys.sortedWith(compareByDescending<String> { SourceCatalog.rank(m, it) }.thenBy { SourceCatalog.name(it) })
}

/**
 * Settings › Devices & sources: chest strap pairing, every Health Connect source per metric (last seen) with an
 * Auto / pick-one choice, and setup hints for the common brands.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DevicesContent(
    sources: SourcesState, hrm: HrmState, now: Long,
    onOverride: (SourceMetric, String?) -> Unit, onCheckNow: () -> Unit, checking: Boolean,
    onStrapScan: () -> Unit, onStrapPair: (FoundStrap) -> Unit, onStrapConnect: () -> Unit, onStrapDisconnect: () -> Unit,
    onStrapForget: () -> Unit, onStrapPermission: () -> Unit, onBluetoothSettings: () -> Unit,
    installed: Set<String> = emptySet(), onOpenApp: (String) -> Unit = {},
    expandedAtStart: SourceMetric? = null, strapEnabled: Boolean = true,
    body: List<com.deb.pulse.sources.BodyLatest> = emptyList(),
    /** Pulse may write strap heart rate to Health Connect (null = unknown / no strap). */
    hcWrite: Boolean? = null, onAllowHcWrite: () -> Unit = {},
) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    var open by remember { mutableStateOf(expandedAtStart) }
    var hintOpen by remember { mutableStateOf<String?>(null) }

    Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.cardGap)) {
        // ------------------------------------------------------------------ chest strap
        if (strapEnabled) StrapCard(hrm, now, onStrapScan, onStrapPair, onStrapConnect, onStrapDisconnect, onStrapForget, onStrapPermission, onBluetoothSettings, hcWrite, onAllowHcWrite)

        // ------------------------------------------------------------------ body composition (smart scale)
        if (body.isNotEmpty()) SettingsCard {
            CardEyebrow("Body composition")
            Spacer(Modifier.height(PulseSpace.x2))
            body.forEach { b ->
                Row(Modifier.fillMaxWidth().padding(vertical = PulseSpace.x1), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = PulseSpace.x2)) {
                        Text(b.metric.label, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                        Text((sources.active[b.metric]?.let { SourceCatalog.name(it) + " · " } ?: "") + Ago.of(b.at, now),
                            style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    }
                    Text(BodyFmt.of(b), style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                }
            }
        }

        // ------------------------------------------------------------------ per metric
        SettingsSection("Source for each metric")
        SettingsCard(padding = PulseSpace.x1) {
            Text("Auto picks the device built for each metric (a sleep wearable for sleep and HRV, a scale for weight, a chest strap for workout heart rate), then the most complete day. Totals are never added up across apps.",
                style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3))
            SourceMetric.entries.forEachIndexed { i, m ->
                SettingsDivider()
                val origins = MetricLine.origins(m, sources)
                SettingsNavRow(m.label, MetricLine.of(m, sources), trailing = if (open == m) "Close" else if (origins.isEmpty()) null else "Change",
                    open = open == m) { if (origins.isNotEmpty()) open = if (open == m) null else m }
                AnimatedVisibility(open == m && origins.isNotEmpty()) {
                    Column(Modifier.padding(start = PulseSpace.x4, end = PulseSpace.x4, bottom = PulseSpace.x3)) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(PulseSpace.chipGap), verticalArrangement = Arrangement.spacedBy(PulseSpace.chipGap)) {
                            ChoiceChip("Auto", sources.overrides[m] == null) { onOverride(m, null) }
                            origins.forEach { o -> ChoiceChip(SourceCatalog.name(o), sources.overrides[m] == o) { onOverride(m, o) } }
                        }
                        Spacer(Modifier.height(PulseSpace.x2))
                        origins.forEach { o ->
                            val seen = sources.seen[m]?.get(o)
                            Text("${SourceCatalog.name(o)} · last data ${Ago.of(seen?.lastSeen, now)}",
                                style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                if (i == SourceMetric.entries.lastIndex) Spacer(Modifier.height(PulseSpace.x1))
            }
        }

        // ------------------------------------------------------------------ detected
        SettingsSection("Detected in Health Connect")
        SettingsCard {
            val all = sources.origins
            if (all.isEmpty()) Text("Nothing seen yet. Check now, or set up a device below.", style = type.bodyS.copy(color = tk.text.secondary))
            all.forEach { o ->
                val metrics = SourceMetric.entries.filter { sources.seen[it]?.containsKey(o) == true }
                Row(Modifier.fillMaxWidth().padding(vertical = PulseSpace.x1), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = PulseSpace.x2)) {
                        Text(SourceCatalog.name(o), style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        Text(metrics.joinToString { it.label }, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(Ago.of(sources.lastSeen(o), now), style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
                }
            }
            Spacer(Modifier.height(PulseSpace.x3))
            PulseButton(if (checking) "Checking…" else "Check now", onCheckNow, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, height = 44.dp, enabled = !checking)
            sources.probedAt?.let { Text("Checked ${Ago.of(it, now)}", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2), maxLines = 1, softWrap = false) }
        }

        // ------------------------------------------------------------------ setup hints
        SettingsSection("Set up a device")
        SettingsCard(padding = PulseSpace.x1) {
            SourceCatalog.SETUP_BRANDS.forEachIndexed { i, b ->
                if (i > 0) SettingsDivider()
                val has = b.pkg in installed
                SettingsNavRow(b.name, if (has) "Installed" else null, trailing = if (hintOpen == b.pkg) "Close" else "How", open = hintOpen == b.pkg) {
                    hintOpen = if (hintOpen == b.pkg) null else b.pkg
                }
                AnimatedVisibility(hintOpen == b.pkg) {
                    Column(Modifier.padding(start = PulseSpace.x4, end = PulseSpace.x4, bottom = PulseSpace.x3)) {
                        Text(b.hint, style = type.bodyS.copy(color = tk.text.secondary))
                        if (has) PulseButton("Open ${b.name}", { onOpenApp(b.pkg) }, Modifier.padding(top = PulseSpace.x2), kind = ButtonKind.Secondary, height = 44.dp)
                    }
                }
            }
            SettingsDivider()
            Column(Modifier.padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3)) {
                Text("Apple Watch", style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                Text(SourceCatalog.APPLE_WATCH_HINT, style = type.bodyS.copy(color = tk.text.secondary))
            }
        }
    }
}

@Composable
private fun StrapCard(
    hrm: HrmState, now: Long, onScan: () -> Unit, onPair: (FoundStrap) -> Unit, onConnect: () -> Unit, onDisconnect: () -> Unit,
    onForget: () -> Unit, onPermission: () -> Unit, onBtSettings: () -> Unit, hcWrite: Boolean?, onAllowHcWrite: () -> Unit,
) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    SettingsCard {
        CardEyebrow("Chest strap")
        Spacer(Modifier.height(PulseSpace.x1))
        val saved = hrm.saved
        val live = hrm.liveBpm(now)
        Text(saved?.name ?: "No strap paired", style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        val status = when (hrm.status) {
            HrmStatus.UNSUPPORTED -> "This phone has no Bluetooth LE."
            HrmStatus.NO_PERMISSION -> "Pulse needs Nearby devices access to find straps (it never uses your location)."
            HrmStatus.BT_OFF -> "Bluetooth is off. Turn it on to use your strap."
            HrmStatus.SCANNING -> "Looking for heart-rate straps… wear it (wet the electrodes) so it wakes up."
            HrmStatus.CONNECTING -> "Connecting…"
            HrmStatus.RECONNECTING -> hrm.message ?: "Reconnecting…"
            HrmStatus.CONNECTED -> if (hrm.contact == false) "Connected · no skin contact" else "Connected" + if (hrm.rrSupported) " · sends RR intervals (HRV)" else ""
            HrmStatus.IDLE -> hrm.message ?: if (saved != null) "Not connected. It connects by itself when you start a workout." else SourceCatalog.CHEST_STRAP_HINT
        }
        Text(status, style = type.bodyS.copy(color = tk.text.secondary))
        if (live != null) {
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = PulseSpace.x2)) {
                Text("$live", style = type.display.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                Text(" bpm", style = type.labelL.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = PulseSpace.x3))
                hrm.rmssd?.let { Text("   HRV ${it.toInt()} ms", style = type.labelL.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = PulseSpace.x3)) }
            }
        }
        if (hrm.status == HrmStatus.SCANNING || hrm.found.isNotEmpty()) {
            Spacer(Modifier.height(PulseSpace.x2))
            hrm.found.forEach { f ->
                Row(Modifier.fillMaxWidth().padding(vertical = PulseSpace.x1), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = PulseSpace.x2)) {
                        Text(f.name, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        Text("Signal ${f.rssi} dBm", style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
                    }
                    PulseButton("Pair", { onPair(f) }, kind = ButtonKind.Secondary, height = 40.dp)
                }
            }
        }
        Spacer(Modifier.height(PulseSpace.x3))
        Row(horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
            when (hrm.status) {
                HrmStatus.UNSUPPORTED -> {}
                HrmStatus.NO_PERMISSION -> PulseButton("Allow Nearby devices", onPermission, Modifier.weight(1f), kind = ButtonKind.Secondary, height = 44.dp)
                HrmStatus.BT_OFF -> PulseButton("Turn on Bluetooth", onBtSettings, Modifier.weight(1f), kind = ButtonKind.Secondary, height = 44.dp)
                HrmStatus.CONNECTED, HrmStatus.CONNECTING, HrmStatus.RECONNECTING -> {
                    PulseButton("Disconnect", onDisconnect, Modifier.weight(1f), kind = ButtonKind.Secondary, height = 44.dp)
                    PulseButton("Forget", onForget, Modifier.weight(1f), kind = ButtonKind.Destructive, height = 44.dp)
                }
                else -> {
                    if (saved != null) PulseButton("Connect", onConnect, Modifier.weight(1f), kind = ButtonKind.Secondary, height = 44.dp)
                    PulseButton(if (hrm.status == HrmStatus.SCANNING) "Scanning…" else if (saved == null) "Pair a strap" else "Scan", onScan,
                        Modifier.weight(1f), kind = ButtonKind.Secondary, height = 44.dp, enabled = hrm.status != HrmStatus.SCANNING)
                }
            }
        }
        // Two buttons per row at most (360 dp × 1.3 font truncated a third one).
        if (saved != null && hrm.status !in setOf(HrmStatus.CONNECTED, HrmStatus.CONNECTING, HrmStatus.RECONNECTING, HrmStatus.UNSUPPORTED))
            com.deb.pulse.ui.screens.TextAction("Forget this strap", Modifier.padding(top = PulseSpace.x1), color = tk.readable(tk.status.error), start = true, onClick = onForget)
        if (saved != null && hcWrite == false) {
            Text("Strap heart rate is kept with each workout. Allow Health Connect to also save it there (workout strain and other apps use it).",
                style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x3))
            PulseButton("Allow saving heart rate", onAllowHcWrite, Modifier.fillMaxWidth().padding(top = PulseSpace.x2), kind = ButtonKind.Secondary, height = 44.dp)
        }
    }
}

/** Settings › Cloud backup: Google Drive (hidden app folder). */
@Composable
fun CloudBackupContent(
    s: BackupState, now: Long, onToggle: (Boolean) -> Unit, onBackupNow: () -> Unit, onRestore: () -> Unit, onAccount: () -> Unit,
) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.cardGap)) {
        SettingsCard(padding = PulseSpace.x1) {
            SettingsToggleRow("Daily backup to Google Drive", "Once a day on Wi-Fi, into Pulse's private folder in your Drive (you won't see it among your files).", s.enabled, onChange = onToggle)
            SettingsDivider()
            SettingsNavRow("Google account", s.account ?: "Choose an account", trailing = "Change", onClick = onAccount)
        }
        SettingsCard {
            CardEyebrow("Last backup")
            Spacer(Modifier.height(PulseSpace.x1))
            Text(if (s.lastAt == null) "Not backed up yet" else "${Ago.of(s.lastAt, now)} · ${Ago.bytes(s.lastBytes)}",
                style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
            Text("Workouts, routines, custom exercises, profile and your logs (water, weight, meals, supplements…). Health Connect data isn't copied: it re-syncs from your devices.",
                style = type.bodyS.copy(color = tk.text.secondary))
            s.message?.let { Text(it, style = type.bodyS.copy(color = if (it.startsWith("Backup failed") || it.startsWith("Restore failed")) tk.readable(tk.status.error) else tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2)) }
            Spacer(Modifier.height(PulseSpace.x3))
            Row(horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                PulseButton(if (s.running) "Working…" else if (s.needsConsent) "Allow & back up" else "Back up now", onBackupNow, Modifier.weight(1f), kind = ButtonKind.Secondary, height = 44.dp, enabled = !s.running)
                PulseButton("Restore", onRestore, Modifier.weight(1f), kind = ButtonKind.Secondary, height = 44.dp, enabled = !s.running)
            }
            Text("Restore merges like Import: newer entries win and nothing on this phone is deleted.", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
        }
    }
}

/** Settings › Import › Apple Health export. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppleImportContent(
    state: AppleImportState, meta: AppleImportMeta?, range: AppleRange, now: Long,
    onRange: (AppleRange) -> Unit, onPick: () -> Unit, onCancel: () -> Unit,
) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.cardGap)) {
        SettingsCard {
            CardEyebrow("From an iPhone")
            Spacer(Modifier.height(PulseSpace.x1))
            Text("On the iPhone: Health app › your picture › Export All Health Data. Send export.zip to this phone (Drive, Files, Nearby Share), then pick it here.",
                style = type.bodyS.copy(color = tk.text.secondary))
            Spacer(Modifier.height(PulseSpace.x2))
            Text("Brings in heart rate, resting HR, HRV (Apple's SDNN, shown as is; Recovery keeps using RMSSD), steps, active and resting energy, sleep stages, workouts (incl. tennis, cricket and the other sports), weight, height, body fat, VO2 max, blood oxygen and breathing rate. Your Health Connect data always wins where both exist; iPhone and Apple Watch copies are never added up.",
                style = type.bodyS.copy(color = tk.text.secondary))
        }
        when (state) {
            is AppleImportState.Running -> SettingsCard {
                Text(state.phase + (state.fraction?.let { " · ${(it * 100).toInt()} %" } ?: ""), style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                Spacer(Modifier.height(PulseSpace.x2))
                ImportBar(state.fraction ?: 0f)
                Spacer(Modifier.height(PulseSpace.x2))
                Text("%,d samples · %,d workouts".format(state.records, state.workouts), style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
                Text("Big exports (over 1 GB) take a few minutes. Keep Pulse open.", style = type.bodyS.copy(color = tk.text.secondary))
                Spacer(Modifier.height(PulseSpace.x3))
                PulseButton("Cancel", onCancel, Modifier.fillMaxWidth(), kind = ButtonKind.Destructive, height = 44.dp)
            }
            else -> SettingsCard {
                CardEyebrow("What to bring in")
                Spacer(Modifier.height(PulseSpace.x2))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(PulseSpace.chipGap), verticalArrangement = Arrangement.spacedBy(PulseSpace.chipGap)) {
                    AppleRange.entries.forEach { r -> ChoiceChip(r.label, r == range) { onRange(r) } }
                }
                when (state) {
                    is AppleImportState.Done -> Text("Imported %,d days and %,d workouts (%,d new days). Scores update on the next sync.".format(state.meta.days, state.meta.workouts, state.addedDays),
                        style = type.bodyS.copy(color = tk.text.primary), modifier = Modifier.padding(top = PulseSpace.x3))
                    is AppleImportState.Failed -> Text(state.message, style = type.bodyS.copy(color = tk.readable(tk.status.error)), modifier = Modifier.padding(top = PulseSpace.x3))
                    AppleImportState.Cancelled -> Text("Cancelled. Nothing was changed.", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x3))
                    else -> {}
                }
                Spacer(Modifier.height(PulseSpace.x3))
                PulseButton("Choose export.zip", onPick, Modifier.fillMaxWidth(), kind = ButtonKind.Primary, height = 48.dp)
                Text("Importing the same export again replaces those days, nothing doubles.", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
            }
        }
        if (meta != null) SettingsCard {
            CardEyebrow("Imported so far")
            Spacer(Modifier.height(PulseSpace.x1))
            Text("%,d days · %,d workouts".format(meta.days, meta.workouts), style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
            Text(listOfNotNull(meta.first?.let { f -> meta.last?.let { "$f to $it" } }, "imported ${Ago.of(meta.importedAt, now)}").joinToString(" · "),
                style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            if (meta.sources.isNotEmpty()) Text("From " + meta.sources.take(6).joinToString(), style = type.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text("Tagged Apple Health.", style = type.bodyS.copy(color = tk.text.secondary))
        }
    }
}

/** Import progress: brand-tinted fill on a glass track (tokens only). */
@Composable
private fun ImportBar(fraction: Float) {
    val tk = PulseTheme.tokens
    val fill = tk.readable(tk.brand.glow, 3.0)
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        val r = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
        drawRoundRect(tk.glass.fill(0.14f), cornerRadius = r)
        if (fraction > 0f) drawRoundRect(fill, size = androidx.compose.ui.geometry.Size(size.width * fraction.coerceIn(0f, 1f), size.height), cornerRadius = r)
    }
}

/**
 * Live chest-strap heart rate for workout / activity screens: one line ("♥ 142 bpm · HRV 38 ms · Polar H10"),
 * nothing at all when no strap is connected. Activities screens can drop it in the same way.
 */
@Composable
fun LiveStrapLine(modifier: Modifier = Modifier) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val s by remember { HrmStateHolder.flow(ctx) }.collectAsState()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    if (!s.connected) return
    androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(1_000) } }
    val bpm = s.liveBpm(now) ?: return
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Row(modifier.padding(top = PulseSpace.x2), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.Canvas(Modifier.padding(end = PulseSpace.x2).height(10.dp).width(10.dp)) { drawCircle(tk.readable(tk.status.error, 3.0)) }
        Text("$bpm bpm" + (s.rmssd?.let { " · HRV ${it.toInt()} ms" } ?: "") + (s.saved?.name?.let { " · $it" } ?: ""),
            style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

private object HrmStateHolder {
    fun flow(ctx: android.content.Context) = com.deb.pulse.ble.HrmManager.init(ctx).state
}
