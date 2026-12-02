package com.deb.pulse.ui.med

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.med.MedEntry
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.MedSummary
import com.deb.pulse.med.SoundPreset
import com.deb.pulse.med.WeeklyNote
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.fx.AtmosHero
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.BackPill
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.GlassChip
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.fx.LiquidRuler
import com.deb.pulse.ui.fx.Squircle
import com.deb.pulse.ui.fx.SquircleS
import com.deb.pulse.ui.fx.fxTime
import com.deb.pulse.ui.fx.glass
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

// v1.0 wave B (v10b-medlog): theme tokens for this file (composable getters; capture into a local before a draw lambda).
private val tk: com.deb.pulse.ui.theme.PulseTokens
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.tokens
private val ty: com.deb.pulse.ui.PulseType
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.type

/** Everything the meditation home shows (built by [MedViewModel], or by hand in renders). */
data class MedHomeUi(
    val suggested: MedMode = MedMode.CALM,
    val suggestedMinutes: Int = 10,
    val reason: String? = null,
    val recovery: Int? = null,
    val sleepScore: Int? = null,
    val summary: MedSummary = MedSummary(0, 0, false, 0, 0, 0, emptyMap(), List(7) { 0 }),
    val note: WeeklyNote.Note? = null,
    val voiceReady: Boolean = false,
    val voiceLabel: String? = null,
    val coachWrites: Boolean = false,
    val recent: List<MedEntry> = emptyList(),
    val today: LocalDate = LocalDate.now(),
    val greeting: String = "Take a breath",
)

/**
 * Meditation home (route [MedRoutes.HOME]): today's suggested session from recovery / sleep / time of day, the
 * streak and minutes, the seven modes, the weekly sleep note, and the voice hint when no voice key is set.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MedHomeScreen(
    ui: MedHomeUi,
    onBack: () -> Unit,
    onMode: (MedMode) -> Unit,
    onBeginSuggested: () -> Unit,
    onStats: () -> Unit,
    onVoice: () -> Unit,
    scroll: ScrollState = rememberScrollState(),
) {
    // v1.0 (#12): one accent per screen. The home hero's aurora (tk.atmos.medHome, re-toned per theme) also drives
    // today's card and its Begin, so no mint Begin on a purple page; the suggested mode shows as its glyph + name.
    val home = tk.atmos.medHome
    val sug = home
    val t = fxTime()
    Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(scroll)) {
        AtmosHero(home, Modifier.fillMaxWidth().height(330.dp), energy = 0.45f, fadeTo = 0.98f) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BackPill("Today", onClick = onBack)
                    Spacer(Modifier.weight(1f))
                    // v1.0 (should-fix #23): neutral glass, not a warning colour (no voice key is a choice, not an error)
                    PulseButton(if (ui.voiceReady) "Voice" else "Voice off", onVoice, kind = ButtonKind.Secondary, height = 40.dp)
                }
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        MedLabel("Meditate", color = tk.text.primary.copy(alpha = 0.7f))
                        Spacer(Modifier.height(4.dp))
                        Text(ui.greeting, style = ty.hero.copy(fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.ExtraLight), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    MiniOrb(home, Modifier.size(104.dp))
                }
                Spacer(Modifier.height(16.dp))
            }
        }
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // ---- today's session
            val glyphC = tk.readable(sug.hi)
            GlassCard(Modifier.fillMaxWidth().staggerIn(0), a = sug, glow = 0.35f, breathe = true, padding = 16.dp, onClick = onBeginSuggested) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MedLabel("Today's session", modifier = Modifier.weight(1f))
                        Canvas(Modifier.size(32.dp)) { modeGlyph(ui.suggested, glyphC, t.value, 1.6.dp.toPx()) }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("${ui.suggested.label} · ${ui.suggestedMinutes} min", style = ty.big.copy(fontWeight = FontWeight.Light, fontSize = 28.sp), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Text(ui.reason ?: ui.suggested.tagline, style = ty.body.copy(color = tk.text.secondary), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    val chips = listOfNotNull(ui.recovery?.let { "Recovery $it%" }, ui.sleepScore?.let { "Sleep $it" })
                    if (chips.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips.forEach { Chip(it, sug) } }
                    }
                    Spacer(Modifier.height(16.dp))
                    PulseButton("Begin", onBeginSuggested, Modifier.fillMaxWidth(), a = sug, height = 50.dp)
                    Spacer(Modifier.height(4.dp))
                    Text(if (ui.coachWrites) "Your coach writes it for today when you begin" else "A guided session from Pulse's library",
                        style = ty.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.align(Alignment.CenterHorizontally))
                }
            }

            // ---- streak + minutes
            // stats share the page accent (no second / third palette on one screen)
            Row(Modifier.fillMaxWidth().staggerIn(1), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MedStat("Streak", ui.summary.currentStreak.toString(), if (ui.summary.currentStreak == 1) "day" else "days", home, Modifier.weight(1f)) {
                    WeekDots(ui.summary.last7, home)
                }
                MedStat("This week", ui.summary.weekMinutes.toString(), "min", home, Modifier.weight(1f)) {
                    Text("${ui.summary.totalMinutes} min all time", style = ty.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }

            // ---- voice hint (no key)
            if (!ui.voiceReady) {
                GlassCard(Modifier.fillMaxWidth().staggerIn(2), padding = 16.dp, onClick = onVoice) {
                    Column {
                        Text("Add a natural voice", style = ty.title)
                        Spacer(Modifier.height(4.dp))
                        Text("Sessions run on captions, singing bowls and breath haptics until a voice key is added. A free Google AI Studio key is enough.",
                            style = ty.bodyS, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(12.dp))
                        PulseButton("Set up voice", onVoice, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary, height = 44.dp)
                    }
                }
            }

            // ---- modes
            MedLabel("Modes", modifier = Modifier.padding(start = 4.dp, top = 12.dp))
            val modes = MedTheme.ORDER
            modes.chunked(2).forEachIndexed { row, pair ->
                Row(Modifier.fillMaxWidth().staggerIn(3 + row), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    pair.forEach { m -> ModeCard(m, Modifier.weight(1f), wide = pair.size == 1) { onMode(m) } }
                }
            }

            // ---- weekly note
            ui.note?.let { NoteCard(it, Modifier.fillMaxWidth().staggerIn(8)) }

            MedRow("History & stats", if (ui.summary.sessions == 0) "Your sessions will show here" else "${ui.summary.sessions} sessions · best streak ${ui.summary.bestStreak} days",
                Modifier.staggerIn(9), onClick = onStats) { Chevron() }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Chip(text: String, a: com.deb.pulse.ui.fx.Atmos) {
    Box(Modifier.height(28.dp).glass(com.deb.pulse.ui.fx.Capsule, fill = 0.08f).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(text, style = ty.labelM.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
    }
}


/** One mode: glyph, name, blurb, default length, in the mode's own glow. */
@Composable
fun ModeCard(m: MedMode, modifier: Modifier = Modifier, wide: Boolean = false, onClick: () -> Unit) {
    val a = medAtmos(m)
    val t = fxTime()
    val gc = tk.readable(a.hi)
    GlassCard(modifier.height(if (wide) 96.dp else 140.dp), a = a, glow = 0.35f, padding = 16.dp, onClick = onClick) {
        if (wide) Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(40.dp)) { modeGlyph(m, gc, t.value, 1.6.dp.toPx()) }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(m.label, style = ty.title.copy(fontSize = 16.sp), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                Text(MedTheme.blurb(m), style = ty.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            Text("${m.defaultMin} min", style = ty.bodyS, maxLines = 1, softWrap = false)
        } else Column(Modifier.fillMaxSize()) {
            Row(verticalAlignment = Alignment.Top) {
                Canvas(Modifier.size(32.dp)) { modeGlyph(m, gc, t.value, 1.5.dp.toPx()) }
                Spacer(Modifier.weight(1f))
                Text("${m.defaultMin} min", style = ty.bodyS, maxLines = 1, softWrap = false)
            }
            Spacer(Modifier.weight(1f))
            Text(m.label, style = ty.title.copy(fontSize = 16.sp), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(MedTheme.blurb(m), style = ty.bodyS, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Weekly note: nights after meditating vs not (pattern only, with the caveat). */
@Composable
fun NoteCard(note: WeeklyNote.Note, modifier: Modifier = Modifier) {
    val sl = tk.atmos.sleep
    GlassCard(modifier, a = sl, glow = 0.3f, padding = 16.dp) {
        Column {
            MedLabel("Sleep after meditating")
            Spacer(Modifier.height(8.dp))
            when (note) {
                is WeeklyNote.Note.Shown -> {
                    Row(verticalAlignment = Alignment.Bottom) {
                        NightCol("After meditating", WeeklyNote.hm(note.avgAsleepMed), note.meditatedNights, tk.readable(sl.hi), Modifier.weight(1f))
                        NightCol("Other nights", WeeklyNote.hm(note.avgAsleepOther), note.otherNights, tk.text.secondary, Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(note.text, style = ty.body.copy(fontSize = 13.sp, color = tk.textDim(0.85f)), maxLines = 5, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    Text(note.caveat, style = ty.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                is WeeklyNote.Note.Suppressed -> {
                    Text(note.reason, style = ty.body.copy(fontSize = 13.sp, color = tk.textDim(0.8f)), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    Text("Pulse compares your sleep on nights after a session with the nights without, over 4 weeks.",
                        style = ty.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun NightCol(label: String, value: String, n: Int, c: Color, modifier: Modifier) {
    Column(modifier) {
        Text(value, style = ty.num.copy(fontSize = 24.sp, color = c), maxLines = 1, softWrap = false)
        Text("$label · $n", style = ty.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

// ------------------------------------------------------------------------------------------------ setup

data class MedSetupUi(
    val mode: MedMode,
    val minutes: Int,
    val sound: SoundPreset,
    val voiceReady: Boolean,
    val voiceLabel: String?,
    val haptics: Boolean,
    val reason: String? = null,
)

/**
 * Session setup (route [MedRoutes.SETUP]): length on the liquid ruler (3-30 min), soundscape, voice, breath haptics.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MedSetupScreen(
    ui: MedSetupUi,
    onMinutes: (Int) -> Unit,
    onSound: (SoundPreset) -> Unit,
    onHaptics: (Boolean) -> Unit,
    onVoice: () -> Unit,
    onBegin: () -> Unit,
    onBack: () -> Unit,
    scroll: ScrollState = rememberScrollState(),
) {
    val a = medAtmos(ui.mode)
    val t = fxTime()
    val gc = tk.readable(a.hi)
    Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(scroll)) {
        AtmosHero(a, Modifier.fillMaxWidth().height(250.dp), energy = 0.5f) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                BackPill("Meditate", onClick = onBack)
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Canvas(Modifier.size(48.dp)) { modeGlyph(ui.mode, gc, t.value, 1.8.dp.toPx()) }
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(ui.mode.label, style = ty.hero.copy(fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.ExtraLight), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        Text(ui.reason ?: ui.mode.tagline, style = ty.body.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // ---- length
            GlassCard(Modifier.fillMaxWidth().staggerIn(0), a = a, glow = 0.35f, padding = 16.dp) {
                Row(Modifier.fillMaxWidth().height(200.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(0.48f)) {
                        MedLabel("Length")
                        Spacer(Modifier.height(4.dp))
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(ui.minutes.toString(), style = ty.display.copy(fontSize = 76.sp), maxLines = 1, softWrap = false)
                            Spacer(Modifier.width(6.dp))
                            Text("min", style = ty.unit.copy(fontSize = 17.sp), modifier = Modifier.padding(bottom = 14.dp), maxLines = 1)
                        }
                        Text(lengthHint(ui.mode, ui.minutes), style = ty.bodyS, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    LiquidRuler(ui.minutes.toDouble(), { onMinutes(it.toInt()) }, 1.0, MedMode.MIN_MINUTES.toDouble(), MedMode.MAX_MINUTES.toDouble(), 5, a,
                        Modifier.weight(0.52f).fillMaxSize(), unit = "min", labelFmt = { it.toInt().toString() })
                }
            }
            // ---- soundscape
            GlassCard(Modifier.fillMaxWidth().staggerIn(1), padding = 16.dp) {
                Column {
                    MedLabel("Soundscape")
                    Spacer(Modifier.height(4.dp))
                    Text("Made live on your phone. It never loops.", style = ty.bodyS, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(12.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SoundPreset.entries.forEach { s -> GlassChip(s.label, s == ui.sound, gc, upper = false) { onSound(s) } }
                    }
                }
            }
            // ---- voice + haptics
            if (ui.mode.voiced) MedRow("Voice", if (ui.voiceReady) ui.voiceLabel ?: "Natural AI voice" else "Captions + bowls (no voice key yet)", Modifier.staggerIn(2), onClick = onVoice) {
                // v1.0 (#12): no orange link on a mode-tinted page; neutral text + chevron
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (ui.voiceReady) "Change" else "Set up", style = ty.labelL.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
                    Spacer(Modifier.width(8.dp)); Chevron()
                }
            }
            MedRow("Breath haptics", "Feel each inhale and exhale, eyes closed", Modifier.staggerIn(3)) {
                com.deb.pulse.ui.theme.GlassToggle(ui.haptics, onHaptics, a = a)
            }
            Spacer(Modifier.height(4.dp))
            PulseButton("Begin ${ui.minutes} min", onBegin, Modifier.fillMaxWidth().staggerIn(4), a = a, height = 54.dp)
            Text("Nothing is tracked: no camera, microphone or motion sensors.", style = ty.bodyS,
                modifier = Modifier.align(Alignment.CenterHorizontally), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun lengthHint(m: MedMode, min: Int): String = when {
    m == MedMode.OPEN -> "A bell to begin, one to end"
    min <= 5 -> "A short reset"
    min <= 12 -> "A full session with quiet in the middle"
    min <= 20 -> "Longer silences, fewer words"
    else -> "Deep practice: mostly silence"
}

// ------------------------------------------------------------------------------------------------ stats

/** Stats + history (route [MedRoutes.STATS]). */
@Composable
fun MedStatsScreen(
    summary: MedSummary,
    note: WeeklyNote.Note?,
    entries: List<MedEntry>,
    checkIns: Map<String, String>,
    today: LocalDate,
    onBack: () -> Unit,
    zone: ZoneId = ZoneId.systemDefault(),
    scroll: ScrollState = rememberScrollState(),
) {
    val a = tk.atmos.medHome
    Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(scroll)) {
        AtmosHero(a, Modifier.fillMaxWidth().height(280.dp), energy = 0.4f) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                BackPill("Meditate", onClick = onBack)
                Spacer(Modifier.weight(1f))
                MedLabel("Minutes meditated")
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(summary.totalMinutes.toString(), style = ty.display, maxLines = 1, softWrap = false)
                    Spacer(Modifier.width(8.dp))
                    Text("min", style = ty.unit.copy(fontSize = 17.sp), modifier = Modifier.padding(bottom = 12.dp))
                }
                Spacer(Modifier.height(16.dp))
            }
        }
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth().staggerIn(0), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MedStat("Streak", summary.currentStreak.toString(), "days", a, Modifier.weight(1f))
                MedStat("Best", summary.bestStreak.toString(), "days", a, Modifier.weight(1f))
                MedStat("Sessions", summary.sessions.toString(), "", a, Modifier.weight(1f))
            }
            GlassCard(Modifier.fillMaxWidth().staggerIn(1), a = a, glow = 0.3f, padding = 16.dp) {
                Column {
                    Row { MedLabel("Last 7 days", modifier = Modifier.weight(1f)); Text("${summary.weekMinutes} min", style = ty.bodyS.copy(color = tk.text.primary), maxLines = 1) }
                    Spacer(Modifier.height(12.dp))
                    val labels = (6 downTo 0).map { today.minusDays(it.toLong()).dayOfWeek.getDisplayName(TextStyle.NARROW, Locale.getDefault()) }
                    WeekBars(summary.last7, labels, a)
                }
            }
            if (summary.minutesByMode.isNotEmpty()) GlassCard(Modifier.fillMaxWidth().staggerIn(2), padding = 16.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    MedLabel("By mode")
                    val max = (summary.minutesByMode.values.maxOrNull() ?: 1).coerceAtLeast(1)
                    MedTheme.ORDER.filter { (summary.minutesByMode[it] ?: 0) > 0 }.forEach { m ->
                        val v = summary.minutesByMode[m] ?: 0
                        val ma = medAtmos(m)
                        ModeBar(m.label, "$v min", v / max.toFloat(), ma)
                    }
                }
            }
            note?.let { NoteCard(it, Modifier.fillMaxWidth().staggerIn(3)) }
            if (entries.isNotEmpty()) {
                MedLabel("Recent", modifier = Modifier.padding(start = 4.dp, top = 4.dp))
                val fmt = remember { DateTimeFormatter.ofPattern("EEE d MMM · HH:mm") }
                entries.sortedByDescending { it.endMs }.take(20).forEach { e ->
                    val day = Instant.ofEpochMilli(e.endMs).atZone(zone)
                    val mins = (e.listenedSec / 60.0).let { if (it < 1) "<1" else it.toInt().toString() }
                    val feel = checkIns[e.id]?.let { " · " + feelingLabel(it) } ?: ""
                    MedRow(e.title.ifBlank { e.mode.label }, "${e.mode.label} · $mins min · ${fmt.format(day)}$feel") {
                        Box(Modifier.size(10.dp).background(medAtmos(e.mode).hi.copy(alpha = if (e.completed) 1f else 0.35f), com.deb.pulse.ui.fx.Capsule))
                    }
                }
            } else {
                com.deb.pulse.ui.fx.EmptyState("No sessions yet", "Your first one starts the streak.", a = a)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

fun feelingLabel(id: String): String = when (id) { "calmer" -> "Calmer"; "same" -> "About the same"; "restless" -> "Still restless"; else -> id }

@Suppress("unused") private val keepSquircle = Squircle to SquircleS
