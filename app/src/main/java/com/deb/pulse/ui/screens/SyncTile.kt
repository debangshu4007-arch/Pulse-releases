package com.deb.pulse.ui.screens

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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.deb.pulse.data.HealthConnectRepository
import com.deb.pulse.data.SyncStatus
import com.deb.pulse.data.store.StoreStats
import com.deb.pulse.data.sync.SyncInterval
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.Tile
import com.deb.pulse.ui.components.TileTitle
import java.time.Instant

/** Background-read state for the sync tile and Data check. */
enum class BgAccess(val short: String) { ALLOWED("ALLOWED"), NOT_ALLOWED("NOT ALLOWED"), UNSUPPORTED("UNSUPPORTED"), UNKNOWN("CHECKING") }

fun bgAccess(granted: Set<String>, feature: String?): BgAccess = when {
    HealthConnectRepository.PERM_BACKGROUND in granted -> BgAccess.ALLOWED
    feature == "unavailable" -> BgAccess.UNSUPPORTED
    feature == "available" -> BgAccess.NOT_ALLOWED
    else -> BgAccess.UNKNOWN
}

private fun ago(i: Instant?): String = i?.let { clockDay(it) } ?: "never"

/**
 * v0.8.2 Settings → Data → Background sync: interval (Every hour default / 4 h / 8 h / Daily), last sync, whether
 * Health Connect lets Pulse read in the background, and a button to allow it. Also used in Data check ([stats]).
 */
@Composable
fun SyncTile(
    interval: SyncInterval, status: SyncStatus, access: BgAccess, onInterval: (SyncInterval) -> Unit, onAllowBackground: () -> Unit,
    stats: StoreStats? = null, modifier: Modifier = Modifier,
) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Tile(modifier.fillMaxWidth()) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TileTitle("Background sync", modifier = Modifier.weight(1f))
                if (access != BgAccess.ALLOWED) com.deb.pulse.ui.theme.StatusChip(com.deb.pulse.ui.dash.StatusRule.sentence(access.short), when (access) { BgAccess.ALLOWED -> tk.hue.green; BgAccess.UNKNOWN -> tk.text.secondary; else -> tk.hue.yellow }, Modifier.padding(start = 8.dp))
            }
            Spacer(Modifier.height(8.dp))
            SyncInterval.entries.chunked(2).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    row.forEach { i ->
                        com.deb.pulse.ui.fx.GlassChip(i.label, i == interval, tk.hue.cyan, Modifier.weight(1f), upper = false) { if (i != interval) onInterval(i) }
                    }
                }
            }
            Text("Last synced ${ago(status.lastSyncAt)}" + (status.lastSyncHow?.let { " · $it" } ?: ""), style = ty.small,
                maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            status.lastBgAt?.let {
                Text("Last background run ${ago(it)} · ${status.lastBgResult ?: "?"}", style = ty.small, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            Text(when (access) {
                BgAccess.ALLOWED -> "Pulse reads Health Connect on this schedule and when you open it, and keeps everything on this phone."
                BgAccess.NOT_ALLOWED -> "Health Connect only lets Pulse read while it's open. Allow background access to sync on schedule."
                BgAccess.UNSUPPORTED -> "This Health Connect version can't read in the background. Pulse syncs when you open it."
                BgAccess.UNKNOWN -> "Checking Health Connect…"
            }, style = ty.small, modifier = Modifier.padding(top = 4.dp))
            stats?.let { s ->
                Text("Stored on this phone: ${s.days} days · ${s.scores} scored" + (s.oldest?.let { " · since $it" } ?: ""), style = ty.small,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            }
            if (access == BgAccess.NOT_ALLOWED) {
                Spacer(Modifier.height(10.dp))
                PillButton("Allow background sync", tk.hue.cyan) { onAllowBackground() }
            }
        }
    }
}
