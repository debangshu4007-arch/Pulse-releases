package com.deb.pulse.ui.med

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.med.MedEntry
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.MedSummary
import com.deb.pulse.med.SoundPreset
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.ColorMath
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassChip
import com.deb.pulse.ui.fx.atmosphere
import com.deb.pulse.ui.fx.fxTime
import com.deb.pulse.ui.fx.glass

// ------------------------------------------------------------------------------------------------ preparing

/**
 * Preparing (route [MedRoutes.SESSION] while [RunPhase.PREPARING]): the coach writes the script, then every voice
 * clip is fetched before Play, with a progress ring around a breathing orb. Nothing plays until it's all here.
 */
@Composable
fun MedPreparingScreen(mode: MedMode, minutes: Int, title: String?, prep: PrepProgress?, onCancel: () -> Unit) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val a = medAtmos(mode)
    val t = fxTime()
    val f = com.deb.pulse.ui.train.forced(prep?.fraction ?: 0f, stiffness = 60f, damping = 0.9f)
    Box(Modifier.fillMaxSize().background(tk.surface.page).atmosphere(a, t, energy = 0.35f, alpha = 0.7f)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            MedLabel("${mode.label} · $minutes min", color = tk.text.secondary, modifier = Modifier.padding(top = 8.dp))
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
                MiniOrb(a, Modifier.size(200.dp))
                Canvas(Modifier.size(240.dp)) { progressArc(f, a, 2.5.dp.toPx(), tk) }
            }
            Spacer(Modifier.height(24.dp))
            Text(title ?: "Today's session", style = ty.big.copy(fontWeight = FontWeight.Light, textAlign = TextAlign.Center), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(8.dp))
            Text(stepText(prep), style = ty.body.copy(color = tk.text.secondary, textAlign = TextAlign.Center), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text("Everything is fetched first, so playback never waits on the network.", style = ty.bodyS.copy(textAlign = TextAlign.Center),
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.weight(1f))
            PulseButton("Cancel", onCancel, Modifier.width(160.dp), kind = ButtonKind.Secondary)
        }
    }
}

fun stepText(p: PrepProgress?): String = when (p?.step) {
    null, PrepStep.WRITING -> "Writing today's session…"
    PrepStep.VOICE -> if (p.total > 0) "Recording the voice · ${p.done} of ${p.total}" else "Recording the voice…"
    PrepStep.READY -> "Ready"
}

// ------------------------------------------------------------------------------------------------ player

data class MedPlayerUi(
    val session: MedSessionData,
    val phase: RunPhase,
    val haptics: Boolean,
    val captions: Boolean,
    val gains: MedGains,
    /** Show the "turn on Do not disturb" suggestion (notifications not already silenced and not dismissed). */
    val suggestDnd: Boolean = false,
)

/**
 * The immersive player (route [MedRoutes.SESSION]): a slow atmosphere in the mode's palette, the breathing orb on the
 * session timeline (or the live 3D body in body-scan mode), the breath word with its count, one quiet caption line,
 * and three controls: breath haptics, play / pause, mixer. [pos] = heard position in ms (MedRuntime.positionMs()
 * sampled every frame; a fixed value in renders).
 * v1.0: every colour comes from the active theme; text colours come from [MedPlayerLook.ink], which guarantees WCAG AA
 * against the brightest frame of the atmosphere behind each line (MedContrastTest).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MedPlayerScreen(
    ui: MedPlayerUi,
    pos: State<Long>,
    onPlayPause: () -> Unit,
    onEnd: () -> Unit,
    onHaptics: (Boolean) -> Unit,
    onGains: (MedGains) -> Unit,
    onSound: (SoundPreset) -> Unit,
    onCaptions: (Boolean) -> Unit,
    onDnd: () -> Unit = {},
    onDismissDnd: () -> Unit = {},
    mixerOpen: Boolean = false,
    confirmEnd: Boolean = false,
    forceBakedBody: Boolean = false,
) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val s = ui.session
    val a = medAtmos(s.mode)
    val t = fxTime()
    val tl = s.timeline
    var mixer by remember { mutableStateOf(mixerOpen) }
    var confirm by remember { mutableStateOf(confirmEnd) }
    val scale = remember(tl) { derivedStateOf { MedClock.orbScale(tl, pos.value) } }
    val progress = remember(tl) { derivedStateOf { if (tl.totalMs <= 0) 0f else pos.value.toFloat() / tl.totalMs } }
    val phase = remember(tl) { derivedStateOf { MedClock.phaseAt(tl, pos.value)?.phase } }
    val label by remember(tl) { derivedStateOf { MedClock.phaseAt(tl, pos.value)?.let { it.word to it.secondsLeft } } }
    val caption by remember(s.plan) { derivedStateOf { MedClock.captionAt(s.plan.captions, pos.value) } }
    // v1.0.1: a line the voice couldn't deliver in time is shown as a caption even with captions off (no silent gap).
    val captionOnly by remember(s) { derivedStateOf { val c = caption; c != null && pos.value >= c.startMs && s.stream?.stats?.captionOnlyAt?.contains(c.startMs) == true } }
    val sec by remember { derivedStateOf { pos.value / 1000 } }
    val focus by remember(tl) { derivedStateOf { MedClock.focusAt(tl.focus, pos.value)?.region } }
    val scanned by remember(tl) { derivedStateOf { MedClock.scannedBefore(tl.focus, pos.value) } }
    val ready = ui.phase == RunPhase.READY
    val playing = ui.phase == RunPhase.PLAYING
    // the room dims a little more once you're under way (sleep goes darkest)
    // v1.0 (review #9): light palettes (Recovery, Focus, Box, Open) are capped so the text area stays readable.
    val dim = com.deb.pulse.ui.train.forced(remember(tk, a, s.mode, playing) { MedPlayerLook.dim(tk, a, s.mode, playing) }, stiffness = 30f, damping = 1f)
    // AA text colours for this palette / theme / phase (worst case over both phases, so nothing jumps on Play)
    val ink = remember(tk, a, s.mode) { MedPlayerLook.Spot.entries.associateWith { MedPlayerLook.ink(tk, a, s.mode, it) } }
    val scrim = tk.surface.fade

    Box(Modifier.fillMaxSize().background(tk.surface.page)) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = dim }.atmosphere(a, t, energy = 0.28f, fadeTo = 1.1f))
        // v1.0 (review #9): top and bottom scrims keep the title, caption, time and labels at AA on every palette.
        Box(Modifier.fillMaxWidth().height(MedPlayerLook.TopScrim).align(Alignment.TopCenter)
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to scrim.copy(alpha = MedPlayerLook.TOP_ALPHA), 1f to scrim.copy(alpha = 0f))))
        Box(Modifier.fillMaxWidth().height(MedPlayerLook.BottomScrim).align(Alignment.BottomCenter)
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to scrim.copy(alpha = 0f), 0.35f to scrim.copy(alpha = MedPlayerLook.BOTTOM_ALPHA * 0.75f), 1f to scrim.copy(alpha = MedPlayerLook.BOTTOM_ALPHA))))
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
            // ---- top bar
            Row(verticalAlignment = Alignment.CenterVertically) {
                // v1.0: Close is 48 dp; the duplicate top Mixer is gone (the bottom row keeps it), a 48 dp spacer keeps the title centred.
                RoundControl(48.dp, null, palette = a, modifier = Modifier.semantics { contentDescription = "End session" },
                    onClick = { if (ready) onEnd() else confirm = true }) { closeGlyph(MedButton.glassIcon(tk, true)) }
                Column(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    MedLabel(s.mode.label, color = ink.getValue(MedPlayerLook.Spot.LABEL))
                    Text(s.script.title, style = ty.labelL.copy(fontWeight = FontWeight.Normal, color = ink.getValue(MedPlayerLook.Spot.TITLE)), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.size(48.dp))
            }

            // ---- centre: orb or body
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (s.mode == MedMode.BODY_SCAN) {
                    Box(Modifier.fillMaxWidth().aspectRatio(0.72f), contentAlignment = Alignment.Center) {
                        BreathOrb(a, scale, progress, phase, Modifier.fillMaxSize(), ring = true, sphere = false)
                        ScanBody(focus, scanned, a, Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 28.dp), forceBaked = forceBakedBody)
                        focus?.let { r ->
                            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp).height(32.dp).glass(com.deb.pulse.ui.fx.Capsule, a, 0.3f, fill = 0.10f).padding(horizontal = 16.dp),
                                contentAlignment = Alignment.Center) {
                                Text(MedClock.regionName(r), style = ty.labelM.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                            }
                        }
                    }
                } else {
                    BreathOrb(a, scale, progress, phase, Modifier.fillMaxWidth().aspectRatio(1f))
                }
            }

            // ---- breath word + count (fixed height so nothing jumps)
            Box(Modifier.fillMaxWidth().height(40.dp), contentAlignment = Alignment.Center) {
                val l = label
                if (l != null) Row(verticalAlignment = Alignment.Bottom) {
                    Text(l.first, style = ty.mid.copy(fontSize = 22.sp, fontWeight = FontWeight.Light, color = ink.getValue(MedPlayerLook.Spot.BREATH)), maxLines = 1, softWrap = false)
                    Spacer(Modifier.width(12.dp))
                    Text(l.second.toString(), style = ty.mid.copy(fontSize = 22.sp, fontWeight = FontWeight.ExtraLight, color = ink.getValue(MedPlayerLook.Spot.COUNT)), maxLines = 1, softWrap = false)
                } else if (ready) Text("Press play when you're settled", style = ty.body.copy(color = ink.getValue(MedPlayerLook.Spot.NOTE)), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }

            // ---- caption
            Box(Modifier.fillMaxWidth().height(78.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.TopCenter) {
                val c = caption
                if (ready) {
                    val note = listOfNotNull(s.script.why, s.voiceNote?.let { if (s.voiced) it else "$it: captions, bowls and haptics guide this one." }).joinToString("\n")
                    if (note.isNotBlank()) Text(note, style = ty.bodyS.copy(color = ink.getValue(MedPlayerLook.Spot.NOTE), textAlign = TextAlign.Center), maxLines = 4, overflow = TextOverflow.Ellipsis)
                } else if (c != null && (ui.captions || !s.voiced || captionOnly)) {
                    Text(c.text, style = ty.body.copy(fontSize = 18.sp, lineHeight = 26.sp, fontWeight = FontWeight.Light, color = ink.getValue(MedPlayerLook.Spot.CAPTION), textAlign = TextAlign.Center),
                        maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.graphicsLayer { alpha = MedClock.captionAlpha(c, pos.value) })
                }
            }

            // ---- time
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
                val tc = ink.getValue(MedPlayerLook.Spot.TIME)
                Text(MedClock.mmss(sec * 1000), style = ty.bodyS.copy(fontSize = 13.sp, color = tc, fontFeatureSettings = "tnum"), maxLines = 1)
                Spacer(Modifier.weight(1f))
                Text("−" + MedClock.mmss(tl.totalMs - sec * 1000), style = ty.bodyS.copy(fontSize = 13.sp, color = tc, fontFeatureSettings = "tnum"), maxLines = 1)
            }
            Spacer(Modifier.height(12.dp))

            // ---- controls
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                val lc = ink.getValue(MedPlayerLook.Spot.CONTROL)
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    RoundControl(56.dp, if (ui.haptics) a else null, palette = a, modifier = Modifier.semantics { contentDescription = if (ui.haptics) "Breath haptics on" else "Breath haptics off" },
                        onClick = { onHaptics(!ui.haptics) }) { hapticGlyph(if (ui.haptics) MedButton.ink(tk, a) else MedButton.glassIcon(tk, false), ui.haptics) }
                    Spacer(Modifier.height(8.dp))
                    Text(if (ui.haptics) "Haptics on" else "Haptics off", style = ty.bodyS.copy(color = lc), maxLines = 1, softWrap = false)
                }
                RoundControl(if (ready) 84.dp else 76.dp, a, modifier = Modifier.semantics { contentDescription = if (playing) "Pause" else "Play" },
                    onClick = onPlayPause) { playGlyph(MedButton.ink(tk, a), playing) }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    RoundControl(56.dp, null, palette = a, modifier = Modifier.semantics { contentDescription = "Mixer" }, onClick = { mixer = true }) { mixerGlyph(MedButton.glassIcon(tk, true)) }
                    Spacer(Modifier.height(8.dp))
                    Text("Mixer", style = ty.bodyS.copy(color = lc), maxLines = 1, softWrap = false)
                }
            }
            Spacer(Modifier.height(12.dp))
            if (ready && ui.suggestDnd) {
                Row(Modifier.fillMaxWidth().glass(com.deb.pulse.ui.fx.Capsule, fill = 0.06f).padding(start = 16.dp, end = 4.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Silence notifications?", style = ty.bodyS.copy(color = tk.text.primary), modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    Text("Do not disturb", style = ty.labelL.copy(color = tk.readable(a.hi)), modifier = Modifier.clickable(onClick = onDnd).padding(horizontal = 8.dp, vertical = 14.dp), maxLines = 1, softWrap = false)
                    Box(Modifier.size(48.dp).clickable(onClick = onDismissDnd).semantics { contentDescription = "Dismiss" }, contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(20.dp)) { closeGlyph(tk.text.secondary) }
                    }
                }
            }
        }

        // ---- mixer sheet
        Scrim(mixer) { mixer = false }
        AnimatedVisibility(mixer, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
            MixerSheet(ui, a, onGains, onSound, onCaptions) { mixer = false }
        }
        // ---- end confirmation (PulseDialog card, drawn inline over the player's own scrim)
        Scrim(confirm) { confirm = false }
        AnimatedVisibility(confirm, Modifier.align(Alignment.Center), enter = fadeIn(), exit = fadeOut()) {
            val m = (sec / 60).toInt()
            com.deb.pulse.ui.theme.PulseDialogCard(
                "End the session?",
                com.deb.pulse.ui.theme.DialogAction("End", { confirm = false; onEnd() }),
                Modifier.padding(horizontal = 24.dp),
                body = if (m >= 1) "$m min so far will be saved." else "Under a minute won't count toward your streak.",
                dismiss = com.deb.pulse.ui.theme.DialogAction("Keep going", { confirm = false }, ButtonKind.Secondary),
                a = a,
            )
        }
    }
}

@Composable
private fun BoxScope.Scrim(on: Boolean, onDismiss: () -> Unit) {
    val tk = PulseTheme.tokens
    AnimatedVisibility(on, Modifier.matchParentSize(), enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().background(tk.surface.scrim).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MixerSheet(ui: MedPlayerUi, a: Atmos, onGains: (MedGains) -> Unit, onSound: (SoundPreset) -> Unit, onCaptions: (Boolean) -> Unit, onClose: () -> Unit) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val g = ui.gains
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(8.dp)
        .background(tk.surface.sheet, PulseShapes.xl).border(1.dp, tk.glass.hairline, PulseShapes.xl).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Mixer", style = ty.headline, modifier = Modifier.weight(1f))
            PulseButton("Done", onClose, kind = ButtonKind.Secondary, height = 40.dp)
        }
        if (ui.session.mode.voiced) GlassSlider(if (ui.session.voiced) "Voice" else "Voice (off: no voice key)", g.voice, { onGains(g.copy(voice = it)) }, a, max = 1.5f)
        GlassSlider("Soundscape", g.ambience, { onGains(g.copy(ambience = it)) }, a)
        GlassSlider("Bowls", g.chimes, { onGains(g.copy(chimes = it)) }, a)
        Column {
            MedLabel("Sound")
            Spacer(Modifier.height(8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SoundPreset.entries.forEach { s -> GlassChip(s.label, s == ui.session.sound, tk.readable(a.hi), upper = false) { onSound(s) } }
            }
        }
        if (ui.session.voiced) Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Captions", style = ty.labelL)
                Text("Show the words being spoken", style = ty.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            com.deb.pulse.ui.theme.GlassToggle(ui.captions, onCaptions, a = a)
        }
    }
}

// ------------------------------------------------------------------------------------------------ end

/**
 * End screen (route [MedRoutes.SESSION] at [RunPhase.ENDED]): minutes, streak with this week's dots, a gentle
 * check-in, and where the session was saved (Health Connect, or why only Pulse).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MedEndScreen(
    entry: MedEntry,
    summary: MedSummary,
    hc: HcSave?,
    checkIn: String?,
    onCheckIn: (String?) -> Unit,
    onAllowHc: () -> Unit,
    onDone: () -> Unit,
) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val a = medAtmos(entry.mode)
    val t = fxTime()
    val mins = (entry.listenedSec / 60.0)
    val minText = if (mins < 1) "<1" else mins.toInt().toString()
    // v1.0 integrator-2: the eyebrow, unit and title sit on the atmosphere's body (a.mid, brightening toward a.hi);
    // text.secondary measured ~1.8:1 there on Pulse. Lift it to AA against those fields.
    val glowBg = Color(a.mid.red + (a.hi.red - a.mid.red) * 0.15f, a.mid.green + (a.hi.green - a.mid.green) * 0.15f, a.mid.blue + (a.hi.blue - a.mid.blue) * 0.15f)
    val endInk2 = ColorMath.ensureContrast(tk.text.secondary, listOf(a.mid, glowBg), ColorMath.AA_TEXT)
    Box(Modifier.fillMaxSize().background(tk.surface.page).atmosphere(a, t, energy = 0.35f, alpha = 0.8f)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(0.6f))
            MiniOrb(a, Modifier.size(120.dp).staggerIn(0))
            Spacer(Modifier.height(16.dp))
            MedLabel(if (entry.completed) "Session complete" else "Session ended", color = endInk2, modifier = Modifier.staggerIn(1))
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.staggerIn(1)) {
                Text(minText, style = ty.display.copy(fontSize = 84.sp), maxLines = 1, softWrap = false)
                Spacer(Modifier.width(8.dp))
                Text("min", style = ty.unit.copy(fontSize = 17.sp, color = endInk2), modifier = Modifier.padding(bottom = 16.dp))
            }
            Text(entry.title.ifBlank { entry.mode.label }, style = ty.body.copy(color = endInk2, textAlign = TextAlign.Center),
                maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.staggerIn(2))
            Spacer(Modifier.height(24.dp))
            GlassCard(Modifier.fillMaxWidth().staggerIn(3), a = a, glow = 0.3f, padding = 16.dp) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (summary.currentStreak > 0) "${summary.currentStreak}-day streak" else "Streak starts at a minute", style = ty.title, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        Text("${summary.weekMinutes} min this week", style = ty.bodyS, maxLines = 1, softWrap = false)
                    }
                    Spacer(Modifier.height(12.dp))
                    WeekDots(summary.last7, a)
                }
            }
            Spacer(Modifier.height(12.dp))
            GlassCard(Modifier.fillMaxWidth().staggerIn(4), padding = 16.dp) {
                Column {
                    Text("How do you feel?", style = ty.title)
                    Spacer(Modifier.height(12.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("calmer", "same", "restless").forEach { id -> GlassChip(feelingLabel(id), checkIn == id, a.mid, upper = false) { onCheckIn(if (checkIn == id) null else id) } }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            HcLine(hc, a, onAllowHc)
            Spacer(Modifier.weight(1f))
            PulseButton("Done", onDone, Modifier.fillMaxWidth(), a = a, height = 52.dp)
        }
    }
}

@Composable
private fun HcLine(hc: HcSave?, a: Atmos, onAllow: () -> Unit) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    when (hc) {
        null -> {}
        HcSave.Saving -> Row(verticalAlignment = Alignment.CenterVertically) {
            com.deb.pulse.ui.fx.ArcSpinner(size = 12.dp, color = tk.readable(a.hi), stroke = 1.4.dp); Spacer(Modifier.width(8.dp))
            Text("Saving…", style = ty.bodyS, maxLines = 1)
        }
        HcSave.Written -> Row(verticalAlignment = Alignment.CenterVertically) {
            com.deb.pulse.ui.fx.CheckBurst(true, size = 18.dp, color = ColorMath.ensureContrast(a.hi, listOf(a.mid, a.deep, tk.surface.page), ColorMath.AA_UI), burst = a.hi); Spacer(Modifier.width(8.dp))
            Text("Saved to Health Connect as mindfulness", style = ty.bodyS.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        HcSave.NeedsPermission -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Saved in Pulse. Add it to Health Connect too?", style = ty.bodyS, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            PulseButton("Allow in Health Connect", onAllow, kind = ButtonKind.Secondary, height = 44.dp)
        }
        is HcSave.LocalOnly -> Text(hc.reason, style = ty.bodyS, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        HcSave.TooShort -> Text("Under a minute, so this one isn't counted.", style = ty.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}


/**
 * v1.0 design review #9: the player's readability rules (pure, unit-tested). Atmosphere alpha by phase, capped for
 * light palettes (palette mid luminance > 0.15: Recovery, Focus, Box, Open) to 0.55 of the old peak so the area
 * behind the caption, time and labels stays dark; plus the scrim sizes and strengths.
 *
 * v1.0 wave B: text colours per [Spot] are solved against a worst-case backdrop model ([backdrops]): the page, then the
 * atmosphere at its phase alpha showing any of its four stops at full strength (an upper bound on the brightest frame,
 * peak inhale included), the orb's bloom tail where it reaches the breath word, and the scrim alpha that is certain at
 * that spot (the smallest over status/navigation bar heights 24–48 dp). [ink] is then lifted until it clears 4.5:1
 * against every candidate in both READY and PLAYING, so the colour never jumps on Play.
 */
object MedPlayerLook {
    val TopScrim = 120.dp
    val BottomScrim = 300.dp
    const val TOP_ALPHA = 0.45f
    const val BOTTOM_ALPHA = 0.55f
    fun light(a: com.deb.pulse.ui.fx.Atmos) = MedButton.luminance(a.mid) > 0.15f
    fun dim(a: com.deb.pulse.ui.fx.Atmos, mode: MedMode, playing: Boolean): Float {
        val base = if (playing) (if (mode == MedMode.SLEEP) 0.5f else 0.68f) else 0.85f
        return if (light(a)) base * 0.55f else base
    }

    /**
     * v1.0 wave B: [dim] in the active theme, additionally capped so that even the palette's brightest stop at full
     * strength (plus the orb's bloom tail) leaves primary text at ≥ 4.6:1 with no scrim at all. Dark palettes with a
     * bright core (Calm, Sleep) were not covered by the 0.55 light-palette rule: Calm at rest could reach 2.7:1.
     */
    fun dim(tk: PulseTokens, a: Atmos, mode: MedMode, playing: Boolean): Float {
        val base = dim(a, mode, playing)
        fun ok(d: Float): Boolean {
            val page = tk.surface.page
            return listOf(a.hi, a.mid, a.deep, a.glow).all { st ->
                val bg = ColorMath.over(a.glow.copy(alpha = 0.12f), ColorMath.over(st.copy(alpha = d), page))
                ColorMath.contrast(tk.text.primary, bg) >= 4.6
            }
        }
        if (ok(base)) return base
        var lo = 0f; var hi = base
        repeat(18) { val m = (lo + hi) / 2; if (ok(m)) lo = m else hi = m }
        return lo
    }

    /**
     * Every text line on the player. [scrim] = the scrim alpha guaranteed at the line (top scrim for the header, the
     * bottom scrim's curve for the rest, minimum over inset heights); [emphasis] = how close to full primary text the
     * line is meant to look before the AA lift; [orb] = the breath orb's bloom can reach behind it.
     */
    enum class Spot(val scrim: Float, val emphasis: Float, val orb: Boolean = false, val accent: Boolean = false) {
        LABEL(0.15f, 0.72f), TITLE(0.10f, 0.88f), BREATH(0f, 1f, orb = true), COUNT(0f, 1f, orb = true, accent = true),
        NOTE(0f, 0.72f), CAPTION(0.12f, 1f), TIME(0.36f, 0.8f), CONTROL(0.45f, 0.8f),
    }

    /** Candidate background colours behind [spot] (worst-case model above). */
    fun backdrops(tk: PulseTokens, a: Atmos, mode: MedMode, playing: Boolean, spot: Spot): List<Color> {
        val d = dim(tk, a, mode, playing)
        val page = tk.surface.page
        val layer = listOf(page, a.hi, a.mid, a.deep, a.glow).map { ColorMath.over(it.copy(alpha = d), page) }
        val withOrb = if (spot.orb) layer + layer.map { ColorMath.over(a.glow.copy(alpha = 0.12f), it) } else layer
        return withOrb.map { ColorMath.over(tk.surface.fade.copy(alpha = spot.scrim), it) }
    }

    /** The text colour for [spot]: the intended tone, lifted until it clears AA on every backdrop in both phases. */
    fun ink(tk: PulseTokens, a: Atmos, mode: MedMode, spot: Spot): Color {
        val bgs = backdrops(tk, a, mode, false, spot) + backdrops(tk, a, mode, true, spot)
        val want = if (spot.accent) a.hi else androidx.compose.ui.graphics.lerp(tk.surface.page, tk.text.primary, spot.emphasis)
        return ColorMath.ensureContrast(want, bgs, ColorMath.AA_TEXT)
    }

    /** The worst contrast of [spot]'s ink over its backdrops (tests and the report table). */
    fun worst(tk: PulseTokens, a: Atmos, mode: MedMode, spot: Spot): Double {
        val c = ink(tk, a, mode, spot)
        return (backdrops(tk, a, mode, false, spot) + backdrops(tk, a, mode, true, spot)).minOf { ColorMath.contrast(c, it) }
    }
}
