package com.deb.pulse.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.deb.pulse.data.sync.RefreshNotice
import com.deb.pulse.data.sync.StaleData
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.Tile
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseSpace
import java.time.Instant

/**
 * v1.1.1 (roadmap/v1.1.1/sync.md) Today banner: today's sleep / recovery hasn't reached Health Connect (or nothing new
 * for hours) because the Google Health app hasn't synced the tracker. Offers to open it; when the user comes back
 * (ON_RESUME) Pulse refreshes, and once more [RETRY_MS] later in case Google Health was still writing.
 *
 * [appLabel] = the installed tracker app's own name (null = none found: the button just refreshes).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StaleDataBanner(
    state: StaleData.State, appLabel: String?, onOpenApp: () -> Unit, onRefresh: () -> Unit, onDismiss: () -> Unit,
    modifier: Modifier = Modifier, newestText: (Instant) -> String = { clockDay(it) },
) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val app = appLabel ?: "Google Health"
    // Armed after "Open Google Health"; the next ON_RESUME (a real return, never the replay on addObserver) refreshes.
    var armed by rememberSaveable { mutableStateOf(false) }
    var returns by rememberSaveable { mutableIntStateOf(0) }
    val refresh by rememberUpdatedState(onRefresh)
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME && armed) { armed = false; returns++; refresh() } }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(returns) {
        if (returns == 0) return@LaunchedEffect
        kotlinx.coroutines.delay(RETRY_MS) // the composable leaves (and this cancels) as soon as the data lands
        if (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) refresh()
    }

    val title = when (state.kind) {
        StaleData.Kind.MISSING_TODAY -> "Today's data hasn't arrived from $app yet"
        StaleData.Kind.STALE -> "No new data from $app since ${state.newest?.let(newestText) ?: "this morning"}"
    }
    val body = if (appLabel != null) "Your tracker syncs through $app. Open it for a moment, then come back and Pulse updates."
        else "Your tracker's app hasn't sent new data to Health Connect yet. Pull to refresh once it has synced."
    Tile(modifier.fillMaxWidth().padding(bottom = 10.dp).testTag("stale-banner"), glow = tk.atmos.sleep) {
        Column {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.size(32.dp).background(tk.glass.fill(0.10f), CircleShape), contentAlignment = Alignment.Center) {
                    com.deb.pulse.ui.fx.SyncBars(false, color = tk.readable(tk.metric.sleep), size = 16.dp)
                }
                Spacer(Modifier.width(PulseSpace.x3))
                Column(Modifier.weight(1f)) {
                    Text(title, style = ty.labelL.copy(color = tk.text.primary), maxLines = 3, overflow = TextOverflow.Ellipsis) // 2 lines at 1.0, 3 at 360 dp × 1.3
                    Text(body, style = ty.bodyS.copy(color = tk.text.secondary), maxLines = 4, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp))
                }
                // "Not now": hides the banner for the rest of the day (48 dp target, 12 dp glyph, top-right like a notification).
                Box(Modifier.size(48.dp).offset(x = 14.dp, y = (-12).dp).clip(CircleShape).clickable(onClick = onDismiss)
                    .semantics { contentDescription = "Not now"; role = Role.Button }, contentAlignment = Alignment.Center) {
                    val c = tk.text.secondary
                    Canvas(Modifier.size(12.dp)) {
                        val w = 1.6.dp.toPx()
                        drawLine(c, Offset(0f, 0f), Offset(size.width, size.height), w, StrokeCap.Round)
                        drawLine(c, Offset(size.width, 0f), Offset(0f, size.height), w, StrokeCap.Round)
                    }
                }
            }
            val btn = Modifier.fillMaxWidth().padding(top = PulseSpace.x3)
            if (appLabel != null) PulseButton("Open $app", { armed = true; onOpenApp() }, btn, a = tk.atmos.sleep, height = 44.dp)
            else PulseButton("Refresh", onRefresh, btn, a = tk.atmos.sleep, height = 44.dp)
        }
    }
}

/** A later second refresh after returning from Google Health (it can still be writing to Health Connect). */
const val RETRY_MS = 40_000L

/** Prompt shown after a manual pull-to-refresh when today's recovery or wearable sync hasn't produced new data yet. */
@Composable
fun RefreshNoticeCard(
    notice: RefreshNotice.Notice,
    appLabel: String?,
    onOpenApp: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val glow = if (notice.kind == RefreshNotice.Kind.RECOVERY_PENDING) tk.atmos.sleep else tk.brand
    val iconColor = if (notice.kind == RefreshNotice.Kind.RECOVERY_PENDING) tk.readable(tk.metric.sleep) else tk.text.secondary
    Tile(modifier.fillMaxWidth().padding(bottom = 10.dp).testTag("refresh-notice"), glow = glow) {
        Column {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.size(32.dp).background(tk.glass.fill(0.10f), CircleShape), contentAlignment = Alignment.Center) {
                    com.deb.pulse.ui.fx.SyncBars(false, color = iconColor, size = 16.dp)
                }
                Spacer(Modifier.width(PulseSpace.x3))
                Column(Modifier.weight(1f)) {
                    Text(notice.title, style = ty.labelL.copy(color = tk.text.primary), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(notice.body, style = ty.bodyS.copy(color = tk.text.secondary), maxLines = 4, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp))
                }
                Box(Modifier.size(48.dp).offset(x = 14.dp, y = (-12).dp).clip(CircleShape).clickable(onClick = onDismiss)
                    .semantics { contentDescription = "Dismiss"; role = Role.Button }, contentAlignment = Alignment.Center) {
                    val c = tk.text.secondary
                    Canvas(Modifier.size(12.dp)) {
                        val w = 1.6.dp.toPx()
                        drawLine(c, Offset(0f, 0f), Offset(size.width, size.height), w, StrokeCap.Round)
                        drawLine(c, Offset(size.width, 0f), Offset(0f, size.height), w, StrokeCap.Round)
                    }
                }
            }
            if (notice.kind == RefreshNotice.Kind.RECOVERY_PENDING && appLabel != null) {
                PulseButton("Open $appLabel", onOpenApp, Modifier.fillMaxWidth().padding(top = PulseSpace.x3), a = tk.atmos.sleep, height = 44.dp)
            }
        }
    }
}

/** One step of the background-sync help: [text] with the path parts in order. */
data class SyncStep(val text: String)

/** Plain-English steps (also in roadmap/v1.1.1/sync.md, keep the two in step). */
fun backgroundSyncSteps(hyperOs: Boolean, app: String = "Google Health"): List<SyncStep> = if (hyperOs) listOf(
    SyncStep("Open Settings › Apps › Manage apps › $app (may still be called Fitbit)."),
    SyncStep("Turn Autostart on."),
    SyncStep("Battery saver › No restrictions."),
    SyncStep("Do the same for Pulse: Autostart on, Battery saver › No restrictions."),
    SyncStep("Open recent apps, long-press $app and tap the lock so HyperOS doesn't close it."),
) else listOf(
    SyncStep("Open Settings › Apps › $app (may still be called Fitbit)."),
    SyncStep("Battery › Unrestricted (allow background usage)."),
    SyncStep("Do the same for Pulse."),
)

/**
 * v1.1.1 Settings › Data & sync › "Background sync" help: why mornings can be empty and the system settings that fix
 * it. Collapsed to one row; open shows the steps and buttons to the two apps' system details pages.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BackgroundSyncHelpCard(
    hyperOs: Boolean, appLabel: String?, onOpenTrackerSettings: (() -> Unit)?, onOpenPulseSettings: () -> Unit, onOpenAutostart: (() -> Unit)?,
    modifier: Modifier = Modifier, openAtStart: Boolean = false,
) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val app = appLabel ?: "Google Health"
    var open by rememberSaveable { mutableStateOf(openAtStart) }
    SettingsCard(modifier.testTag("sync-help"), padding = PulseSpace.x1) {
        SettingsNavRow("Keep data syncing", if (hyperOs) "HyperOS can pause $app, so mornings stay empty" else "Let $app sync in the background",
            trailing = if (open) "Hide" else "Steps", open = open) { open = !open }
        com.deb.pulse.ui.theme.ForcedExpand(open) {
            Column(Modifier.padding(horizontal = PulseSpace.x4).padding(bottom = PulseSpace.x3)) {
                Text("Your tracker reaches Pulse through the $app app. Pulse can't wake the tracker, so if $app isn't allowed to run in the background, nothing arrives until you open it.",
                    style = ty.bodyS.copy(color = tk.text.secondary))
                Spacer(Modifier.height(PulseSpace.x3))
                backgroundSyncSteps(hyperOs, app).forEachIndexed { i, s ->
                    Row(Modifier.fillMaxWidth().padding(bottom = PulseSpace.x2), verticalAlignment = Alignment.Top) {
                        Box(Modifier.size(22.dp).background(tk.glass.fill(0.10f), CircleShape), contentAlignment = Alignment.Center) {
                            Text("${i + 1}", style = ty.labelM.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                        }
                        Spacer(Modifier.width(PulseSpace.x3))
                        Text(s.text, style = ty.bodyS.copy(color = tk.text.primary), modifier = Modifier.weight(1f).padding(top = 1.dp))
                    }
                }
                Spacer(Modifier.height(PulseSpace.x1))
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2), verticalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                    if (onOpenTrackerSettings != null) PulseButton("$app settings", onOpenTrackerSettings, kind = ButtonKind.Secondary, height = 40.dp)
                    PulseButton("Pulse settings", onOpenPulseSettings, kind = ButtonKind.Secondary, height = 40.dp)
                }
                if (onOpenAutostart != null) TextAction("Open Autostart list", start = true) { onOpenAutostart() }
            }
        }
    }
}
