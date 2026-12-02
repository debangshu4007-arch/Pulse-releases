package com.deb.pulse.ui.train

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.deb.pulse.train.Workout
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassPill
import com.deb.pulse.ui.fx.GradientPill
import com.deb.pulse.ui.fx.Hourglass
import com.deb.pulse.ui.fx.IconChip
import com.deb.pulse.ui.fx.SquircleShape
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace

/**
 * v0.5 (Hevy-like): shown on launch when an unfinished workout survived a force quit or a killed process. Nothing
 * ticks behind it; the elapsed clock and the notification only come back after "Resume workout".
 */
@Composable
fun ResumePrompt(w: Workout, now: Long, onResume: () -> Unit, onDiscard: () -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    var confirm by remember { mutableStateOf(false) }
    val k = com.deb.pulse.ui.components.sweep(1f).coerceIn(0f, 1.05f)
    BackHandler { }
    Box(
        Modifier.fillMaxSize().background(tk.surface.scrim.copy(alpha = tk.surface.scrim.alpha.coerceAtLeast(0.6f) * k.coerceIn(0f, 1f)))
            .clickable(remember { MutableInteractionSource() }, indication = null) { },
        contentAlignment = Alignment.BottomCenter,
    ) {
        GlassCard(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(12.dp).graphicsLayer { translationY = (1f - k) * 220.dp.toPx(); alpha = k },
            a = tk.atmos.train, glow = 0.3f, shape = PulseShapes.xl, padding = 24.dp,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconChip(size = 48.dp, tint = tk.metric.train) { Hourglass(0.45f, color = tk.readable(tk.metric.train), size = 24.dp) }
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Eyebrow("Unfinished workout", tk.metric.train)
                        Text(w.name, style = ty.headline, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                }
                val sets = w.exercises.sumOf { e -> e.sets.count { it.done } }
                Text(
                    "Started ${Fmt.time(w.startedAt)} · ${Fmt.duration(now - w.startedAt)} ago · ${w.exercises.size} ${if (w.exercises.size == 1) "exercise" else "exercises"} · $sets ${if (sets == 1) "set" else "sets"} logged. " +
                        "Pulse was closed, so the timer stopped.",
                    style = ty.body.copy(color = tk.text.secondary),
                )
                Gap(4.dp)
                PulseButton("Resume workout", onResume, Modifier.fillMaxWidth(), a = tk.atmos.train, height = 52.dp)
                PulseButton("Discard workout", { confirm = true }, Modifier.fillMaxWidth(), kind = ButtonKind.Destructive)
            }
        }
    }
    if (confirm) Confirm("Discard workout?", "Everything logged in this workout is deleted.", "Discard", onDiscard, { confirm = false })
}
