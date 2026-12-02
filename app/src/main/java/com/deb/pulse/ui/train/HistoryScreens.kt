package com.deb.pulse.ui.train

import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import com.deb.pulse.ui.fx.moveSpec
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.deb.pulse.train.ExerciseHistory
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.PrHit
import com.deb.pulse.train.PrKind
import com.deb.pulse.train.Records
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.TrainMath
import com.deb.pulse.train.Workout
import com.deb.pulse.ui.FinishState
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.ChartPoint
import com.deb.pulse.ui.components.RingGauge
import com.deb.pulse.ui.components.Tile
import com.deb.pulse.ui.components.TileTitle
import com.deb.pulse.ui.components.TrendChart
import com.deb.pulse.ui.components.countUp
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.components.sweep
import com.deb.pulse.ui.screens.PillButton
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as JTextStyle
import java.util.Locale
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace

private fun Long.day(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate()

fun prLabel(p: PrHit, type: ExerciseType): String = when (p.kind) {
    PrKind.HEAVIEST -> "Heaviest ${TrainMath.kg(p.value)} kg"
    PrKind.E1RM -> "Best 1RM ${TrainMath.kg(TrainMath.round1(p.value))} kg"
    PrKind.SET_VOLUME -> "Best set ${Fmt.volume(p.value)} kg"
    PrKind.SESSION_VOLUME -> "Session volume ${Fmt.volume(p.value)} kg"
    PrKind.REPS -> if (type == ExerciseType.ASSISTED) "${p.value.toInt()} reps" else "${p.value.toInt()} reps @ ${TrainMath.kg(p.atKg)} kg"
    PrKind.DURATION -> "Longest ${TrainMath.clock(p.value.toInt())}"
    PrKind.DISTANCE -> "Longest ${TrainMath.kg(p.value)} km"
}

// ------------------------------------------------------------------------------------------------ finish summary

@Composable
fun FinishScreen(f: FinishState, w: Workout?, nameOf: (String) -> String, typeOf: (String) -> ExerciseType, onRetry: () -> Unit, onSaveRoutine: () -> Unit, onDone: () -> Unit, units: UnitSystem = UnitSystem.METRIC) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val s = f.summary
    val vol = countUp(TrainMath.displayVolume(s.volumeKg, units), 150)
    val strainP = sweep(((w?.strain ?: 0.0) / 21.0).toFloat(), 300)
    Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(rememberScrollState())) {
      Box(Modifier.fillMaxWidth()) {
        com.deb.pulse.ui.fx.AtmosHero(tk.atmos.trainHero, Modifier.fillMaxWidth(), sky = tk.atmos.sky.train, energy = 1.2f) {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 18.dp)) {
                ScreenHeader("Workout done", subtitle = w?.name ?: "")
                Text(Fmt.duration(s.durationMs), style = ty.display, maxLines = 1)
                Text(if (w != null && com.deb.pulse.train.TimedWorkout.isTimed(w, typeOf)) "active" else "in the gym", style = ty.body.copy(color = tk.text.secondary))
                Gap(12.dp)
                com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth(), padding = 14.dp, glow = 0f) {
                    Row {
                        // v1.1: a timed session (sport / cardio) has no volume; v1.3: nor a lift-free one (no "0 kg"), and a
                        // distance session shows its pace instead of "Sets 1"
                        val timed = w != null && com.deb.pulse.train.TimedWorkout.isTimed(w, typeOf)
                        val pace = if (timed) com.deb.pulse.train.TimedWorkout.paceSecPerKm(w!!) else null
                        if (timed) StatCell("Distance", com.deb.pulse.train.TimedWorkout.distanceKm(w!!)?.let { TrainMath.kg(TrainMath.round1(it)) } ?: "—", "km", modifier = Modifier.weight(1.3f))
                        else if (s.volumeKg > 0 || w == null) StatCell("Volume", Fmt.volume(vol), TrainMath.weightUnit(units), modifier = Modifier.weight(1.3f))
                        else StatCell("Exercises", "${w?.exercises?.size ?: 0}", modifier = Modifier.weight(1.3f))
                        if (pace != null) StatCell("Pace", com.deb.pulse.train.TimedWorkout.paceClock(pace), "/km", modifier = Modifier.weight(1f))
                        else StatCell("Sets", "${s.sets}", modifier = Modifier.weight(1f))
                        StatCell("PRs", "${s.prs.size}", color = if (s.prs.isNotEmpty()) tk.hue.yellow else tk.text.primary, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        if (s.prs.isNotEmpty()) com.deb.pulse.ui.fx.Sparks(f.workoutId, Modifier.align(Alignment.Center).size(220.dp), count = 34)
      }
      Column(Modifier.padding(horizontal = PulseSpace.edge).navigationBarsPadding()) {
        Gap(4.dp)
        Tile(Modifier.fillMaxWidth().staggerIn(4), glow = tk.atmos.rest) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RingGauge(strainP, tk.hue.cyan, size = 86.dp) {
                    Text(w?.strain?.let { "%.1f".format(it) } ?: "—", style = ty.mid.copy(color = tk.readable(tk.hue.cyan)))
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Eyebrow("Workout strain", tk.hue.cyan)
                    if (w?.avgHr != null) Text("Avg ${w.avgHr.toInt()} · max ${w.maxHr?.toInt() ?: "—"} bpm · ${w.hrCoverageMin?.toInt() ?: 0} min of HR", style = ty.small)
                    if (f.strainState.isNotEmpty()) Text(f.strainState, style = ty.small.copy(color = tk.readable(tk.status.warn)))
                    Text(f.hcState, style = ty.small)
                    if (w?.strain == null || !w.hcWritten) Box(Modifier.heightIn(min = 48.dp).clickable(onClick = onRetry), contentAlignment = Alignment.CenterStart) {
                        Text("Retry ›", style = ty.labelL.copy(color = tk.readable(tk.hue.cyan)), maxLines = 1)
                    }
                }
            }
        }
        if (s.prs.isNotEmpty()) {
            Section("Personal records", tk.hue.yellow)
            s.prs.groupBy { it.exerciseId }.entries.forEachIndexed { i, (id, hits) ->
                Tile(Modifier.fillMaxWidth().padding(bottom = 6.dp).staggerIn(5 + i), glow = tk.atmos.train) {
                    Column {
                        Text(nameOf(id), style = ty.body)
                        Gap(4.dp)
                        hits.forEach { p -> Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Badge("PR", prColor(p.kind)); Text("  " + prLabel(p, typeOf(id)), style = ty.small.copy(color = tk.text.primary))
                        } }
                    }
                }
            }
        }
        Gap(16.dp)
        PulseButton("Done", onDone, Modifier.fillMaxWidth(), a = tk.atmos.train, height = 52.dp)
        Gap(8.dp)
        PulseButton("Save as routine", onSaveRoutine, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
        Spacer(Modifier.height(30.dp))
      }
    }
}

// ------------------------------------------------------------------------------------------------ history tab

/**
 * v0.7 History: dusk-blue atmospheric hero, glass stat card, a designed empty state (animated barbell + one line +
 * "Start a workout"), and a calendar on glass: today ringed, workout days as glowing orbs with a dot per workout,
 * a month summary under the grid.
 */
/** v1.1: one History row: a Pulse workout or a session another app recorded (watch / Health Connect). */
sealed interface HistoryEntry {
    val start: Long
    val durationMs: Long
    data class Pulse(val w: Workout) : HistoryEntry { override val start get() = w.startedAt; override val durationMs get() = w.durationMs() }
    data class Other(val s: com.deb.pulse.train.ImportedSession) : HistoryEntry { override val start get() = s.start; override val durationMs get() = s.durationMs }

    companion object {
        fun of(workouts: List<Workout>, imported: List<com.deb.pulse.train.ImportedSession>): List<HistoryEntry> =
            (workouts.map { Pulse(it) } + imported.map { Other(it) }).sortedByDescending { it.start }
    }
}

@Composable
fun HistoryScreen(
    workouts: List<Workout>, nameOf: (String) -> String, typeOf: (String) -> ExerciseType,
    onOpen: (String) -> Unit, onExercises: () -> Unit, onStart: () -> Unit = {},
    /** v1.1: sessions other apps recorded (shown with their source), and the hide-undo bar. */
    imported: List<com.deb.pulse.train.ImportedSession> = emptyList(), onOpenImported: (String) -> Unit = {},
    undo: com.deb.pulse.train.ImportedSession? = null, onUndo: () -> Unit = {}, onUndoDismiss: () -> Unit = {},
    units: UnitSystem = UnitSystem.METRIC,
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    var calendar by rememberSaveable { mutableStateOf(false) }
    var month by remember { mutableStateOf(YearMonth.now()) }
    var day by remember { mutableStateOf<LocalDate?>(null) }
    val prCounts = remember(workouts) { Records.prCounts(workouts, typeOf) }
    val entries = remember(workouts, imported) { HistoryEntry.of(workouts, imported) }
    val thisMonthW = workouts.filter { YearMonth.from(it.startedAt.day()) == YearMonth.now() }
    val thisMonth = entries.filter { YearMonth.from(it.start.day()) == YearMonth.now() }
    val monthVol = thisMonthW.sumOf { TrainMath.workoutVolume(it, typeOf) }
    val monthPrs = thisMonthW.sumOf { prCounts[it.id] ?: 0 }
    val a = tk.atmos.dusk
    @Composable fun row(e: HistoryEntry, i: Int) = when (e) {
        is HistoryEntry.Pulse -> WorkoutTile(e.w, nameOf, typeOf, prCounts[e.w.id] ?: 0, Modifier.staggerIn(i), units) { onOpen(e.w.id) }
        is HistoryEntry.Other -> ImportedTile(e.s, Modifier.staggerIn(i)) { onOpenImported(e.s.key) }
    }
    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(rememberScrollState())) {
      com.deb.pulse.ui.fx.AtmosHero(a, Modifier.fillMaxWidth(), sky = tk.atmos.sky.historyWeek) {
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 16.dp)) {
            ScreenHeader("History", subtitle = if (entries.isEmpty()) "Your activity log" else TrainMath.plural(entries.size, "session")) {
                com.deb.pulse.ui.profile.TabAvatar() // v1.3.2 Profile
            }
            if (entries.isEmpty()) {
                Text("Every workout and activity lands here, including the ones your watch records: time, heart rate, strain and PRs.",
                    style = ty.body.copy(color = tk.textDim(0.78f)), modifier = Modifier.padding(top = 2.dp, bottom = 6.dp))
            } else {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text("${com.deb.pulse.ui.components.countUp(thisMonth.size.toDouble(), 100).toInt()}", style = ty.display)
                    Column(Modifier.padding(start = 10.dp, bottom = 14.dp)) {
                        Text("this month", style = ty.title.copy(color = tk.textDim(0.85f)))
                        Text(YearMonth.now().format(DateTimeFormatter.ofPattern("MMMM yyyy")), style = ty.small.copy(color = tk.textDim(0.7f)))
                    }
                }
                Gap(8.dp)
                com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth(), padding = 14.dp, glow = 0f) {
                    Row {
                        // v1.1: no "Volume 0 kg" when the month has only timed activities
                        if (monthVol > 0) StatCell("Volume", Fmt.volume(TrainMath.displayVolume(monthVol, units)), TrainMath.weightUnit(units), modifier = Modifier.weight(1f))
                        else StatCell("Activities", "${thisMonth.size}", modifier = Modifier.weight(1f))
                        StatCell("PRs", "$monthPrs", color = if (monthPrs > 0) tk.hue.yellow else tk.text.primary, modifier = Modifier.weight(1f))
                        StatCell("Time", Fmt.duration(thisMonth.sumOf { it.durationMs }), modifier = Modifier.weight(1f))
                    }
                }
            }
        }
      }
      Column(Modifier.padding(horizontal = PulseSpace.edge)) {
        Row(horizontalArrangement = HSpace, verticalAlignment = Alignment.CenterVertically) {
            Chip("List", !calendar, a.hi) { calendar = false }
            Chip("Calendar", calendar, a.hi) { calendar = true }
            Spacer(Modifier.weight(1f))
            SmallButton("Exercise stats", tk.text.primary) { onExercises() }
        }
        Gap()
        if (calendar) {
            val byDay = entries.groupBy { it.start.day() }
            MonthCalendar(month, byDay, day, a, onMonth = { month = it; day = null }, onDay = { day = if (day == it) null else it })
            Gap()
            val shown = day?.let { byDay[it].orEmpty() } ?: entries.filter { YearMonth.from(it.start.day()) == month }
            if (shown.isEmpty()) {
                if (entries.isNotEmpty()) Text(day?.let { "Rest day · nothing logged on ${it.format(DateTimeFormatter.ofPattern("d MMM"))}" } ?: "No activities this month",
                    style = ty.small, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), textAlign = TextAlign.Center)
            }
            shown.forEachIndexed { i, e -> row(e, i); Gap(8.dp) }
        } else if (entries.isEmpty()) {
            TrainEmpty(onStart)
        } else {
            var lastMonth: YearMonth? = null
            entries.forEachIndexed { i, e ->
                val m = YearMonth.from(e.start.day())
                if (m != lastMonth) { Section(m.format(DateTimeFormatter.ofPattern("MMMM yyyy"))); lastMonth = m }
                row(e, i.coerceAtMost(12))
                Gap(8.dp)
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(com.deb.pulse.ui.shell.AskFab.CONTENT_BOTTOM)) // v1.1.1: clears the Ask Pulse button
      }
    }
    if (undo != null) UndoBar("Hidden ${undo.title}", onUndo, onUndoDismiss, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 96.dp))
    }
}

/** v1.1: glass "Hidden · Undo" bar that dismisses itself after 6 s. */
@Composable
fun UndoBar(text: String, onUndo: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    androidx.compose.runtime.LaunchedEffect(text) { kotlinx.coroutines.delay(6_000); onDismiss() }
    com.deb.pulse.ui.fx.GlassCard(modifier.padding(horizontal = PulseSpace.edge).fillMaxWidth().then(Modifier.testTag("undo-bar")), glow = 0.2f, padding = 12.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text, style = ty.body, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 4.dp))
            SmallButton("Undo", tk.metric.train) { onUndo() }
        }
    }
}

/** v1.1: History row for a session another app recorded: source badge, time, heart rate, strain. */
@Composable
fun ImportedTile(s: com.deb.pulse.train.ImportedSession, modifier: Modifier = Modifier, onClick: () -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    Tile(modifier.fillMaxWidth(), onClick = onClick, glow = tk.atmos.dusk) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Eyebrow(Fmt.date(s.start) + " · " + Fmt.time(s.start))
                    Text(s.title, style = ty.title.copy(fontSize = 17.sp), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                Badge(sourceLabel(s.source), tk.hue.cyan)
            }
            Gap(4.dp)
            Row {
                StatCell("Time", Fmt.duration(s.durationMs), modifier = Modifier.weight(1.5f))
                // v1.3: an imported walk / run with a distance and no heart rate shows the distance
                if (s.avgHr == null && s.km != null) StatCell("Distance", TrainMath.kg(TrainMath.round1(s.km)), "km", modifier = Modifier.weight(1f))
                else StatCell("Avg HR", s.avgHr?.let { "${it.toInt()}" } ?: "—", if (s.avgHr != null) "bpm" else "", modifier = Modifier.weight(1f))
                StatCell("Strain", s.strain?.let { "%.1f".format(it) } ?: "—", color = if (s.strain != null) tk.hue.cyan else tk.text.secondary, modifier = Modifier.weight(1f))
            }
        }
    }
}

/** "Fitbit" → "From Fitbit"; blank → "Health Connect". */
fun sourceLabel(source: String): String = source.ifBlank { "Health Connect" }

/** The designed empty state for History and Exercise stats: a lifting barbell, one line, a CTA to Train. */
@Composable
fun TrainEmpty(onStart: () -> Unit, title: String = "Your first workout lights this up", body: String = "Log a session in Train and it shows up here with PRs, volume and strain.") { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val a = tk.atmos.dusk
    com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth().staggerIn(0), a = a, glow = 0.4f, padding = 22.dp, breathe = true) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            com.deb.pulse.ui.fx.BarbellLift(color = a.hi, modifier = Modifier.padding(bottom = 6.dp))
            Text(title, style = ty.title, textAlign = TextAlign.Center)
            Text(body, style = ty.small, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp, bottom = 14.dp))
            com.deb.pulse.ui.fx.GradientPill("Start a workout", tk.atmos.train, Modifier.fillMaxWidth(0.72f), height = 46.dp, onClick = onStart)
        }
    }
}

@Composable
private fun MonthCalendar(month: YearMonth, byDay: Map<LocalDate, List<HistoryEntry>>, selected: LocalDate?, a: com.deb.pulse.ui.fx.Atmos, onMonth: (YearMonth) -> Unit, onDay: (LocalDate) -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val today = LocalDate.now()
    com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth(), a = a, glow = 0.3f, padding = 14.dp) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.deb.pulse.ui.fx.GlassPill("‹", tk.text.primary, Modifier.widthIn(min = 48.dp), height = 44.dp, upper = false) { onMonth(month.minusMonths(1)) }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(month.month.getDisplayName(JTextStyle.FULL, Locale.getDefault()) + " ${month.year}", style = ty.title)
                    val days = byDay.keys.count { YearMonth.from(it) == month }
                    Text(if (days == 0) "No workout days yet" else "$days workout day${if (days == 1) "" else "s"}", style = ty.small) // test-pinned wording
                }
                com.deb.pulse.ui.fx.GlassPill("›", tk.text.primary, Modifier.widthIn(min = 48.dp), height = 44.dp, upper = false) { onMonth(month.plusMonths(1)) }
            }
            Gap(10.dp)
            Row { listOf("M", "T", "W", "T", "F", "S", "S").forEachIndexed { i, l -> Text(l, style = ty.labelM.copy(color = tk.text.secondary), modifier = Modifier.weight(1f), textAlign = TextAlign.Center) } }
            Gap(4.dp)
            val first = month.atDay(1)
            val offset = first.dayOfWeek.value - 1
            val cells = offset + month.lengthOfMonth()
            for (row in 0 until (cells + 6) / 7) {
                Row {
                    for (col in 0 until 7) {
                        val n = row * 7 + col - offset + 1
                        Box(Modifier.weight(1f).aspectRatio(1f).padding(3.dp), contentAlignment = Alignment.Center) {
                            if (n in 1..month.lengthOfMonth()) {
                                val d = month.atDay(n)
                                val has = byDay[d].orEmpty()
                                val sel = d == selected
                                val isToday = d == today
                                val future = d.isAfter(today)
                                Box(
                                    Modifier.fillMaxSize().drawBehind {
                                        val r = size.minDimension / 2
                                        if (has.isNotEmpty() || sel) {
                                            drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(a.hi.copy(alpha = if (sel) 0.95f else 0.55f), a.mid.copy(alpha = if (sel) 0.9f else 0.35f), Color.Transparent), radius = r * 1.25f), r * 1.2f)
                                        } else drawCircle(tk.glass.fill(if (future) 0.015f else 0.035f), r * 0.92f)
                                        if (isToday) drawCircle(tk.text.primary.copy(alpha = 0.85f), r * 0.92f, style = androidx.compose.ui.graphics.drawscope.Stroke(1.3.dp.toPx()))
                                        val dots = has.size.coerceAtMost(3)
                                        for (k in 0 until dots) drawCircle(tk.text.primary, 1.6.dp.toPx(), androidx.compose.ui.geometry.Offset(size.width / 2 + (k - (dots - 1) / 2f) * 5.dp.toPx(), size.height - 5.dp.toPx()))
                                    }.clip(CircleShape).clickable { onDay(d) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("$n", style = ty.body.copy(fontSize = ty.body.fontSize * 0.9f, color = when {
                                        sel -> tk.inkOn(a.hi); has.isNotEmpty() -> tk.text.primary; isToday -> tk.text.primary; future -> tk.text.tertiary.copy(alpha = 0.7f); else -> tk.text.secondary
                                    }))
                                }
                            }
                        }
                    }
                }
            }
            val inMonth = byDay.filterKeys { YearMonth.from(it) == month }.values.flatten()
            if (inMonth.isNotEmpty()) {
                Gap(8.dp)
                Text("${TrainMath.plural(inMonth.size, "session")} · ${Fmt.duration(inMonth.sumOf { it.durationMs })} active", style = ty.small, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
private fun WorkoutTile(w: Workout, nameOf: (String) -> String, typeOf: (String) -> ExerciseType, prs: Int, modifier: Modifier, units: UnitSystem = UnitSystem.METRIC, onClick: () -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val timed = com.deb.pulse.train.TimedWorkout.isTimed(w, typeOf)
    Tile(modifier.fillMaxWidth(), onClick = onClick, glow = tk.atmos.dusk) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Eyebrow(Fmt.date(w.startedAt) + " · " + Fmt.time(w.startedAt))
                    Text(w.name, style = ty.title.copy(fontSize = 17.sp), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
                if (prs > 0) Box(contentAlignment = Alignment.Center) {
                    Badge("$prs PR${if (prs > 1) "s" else ""}", tk.hue.yellow)
                    com.deb.pulse.ui.fx.Sparks(w.id, Modifier.size(44.dp), count = 14)
                }
            }
            Gap(4.dp)
            Row {
                StatCell("Time", Fmt.duration(w.durationMs()), modifier = Modifier.weight(1.5f))
                // v1.1: a timed activity (tennis, a run) shows heart rate / distance instead of "Volume 0 kg"
                if (timed) {
                    val km = com.deb.pulse.train.TimedWorkout.distanceKm(w)
                    if (km != null) StatCell("Distance", TrainMath.kg(TrainMath.round1(km)), "km", modifier = Modifier.weight(1f))
                    else StatCell("Avg HR", w.avgHr?.let { "${it.toInt()}" } ?: "—", if (w.avgHr != null) "bpm" else "", modifier = Modifier.weight(1f))
                } else if (com.deb.pulse.train.TimedWorkout.showsVolume(w, typeOf)) StatCell("Volume", Fmt.volume(TrainMath.displayVolume(TrainMath.workoutVolume(w, typeOf), units)), TrainMath.weightUnit(units), modifier = Modifier.weight(1f))
                else StatCell("Sets", "${TrainMath.completedSets(w)}", modifier = Modifier.weight(1f)) // v1.3: never "0 kg"
                StatCell("Strain", w.strain?.let { "%.1f".format(it) } ?: "—", color = if (w.strain != null) tk.hue.cyan else tk.text.secondary, modifier = Modifier.weight(1f))
            }
            Gap(4.dp)
            // v1.3: a distance session (walk, run, hike) shows its average pace under the stats
            if (timed) com.deb.pulse.train.TimedWorkout.paceSecPerKm(w)?.let { Text("Pace " + com.deb.pulse.train.TimedWorkout.formatPace(it), style = ty.small, maxLines = 1) }
            if (!timed) w.exercises.take(4).forEach { e -> Text("${e.sets.size} × ${nameOf(e.exerciseId)}", style = ty.small, maxLines = 1) }
            if (w.exercises.size > 4) Text("+${w.exercises.size - 4} more", style = ty.small)
        }
    }
}

// ------------------------------------------------------------------------------------------------ workout detail

@Composable
fun WorkoutDetailScreen(
    w: Workout, history: List<Workout>, nameOf: (String) -> String, typeOf: (String) -> ExerciseType, onBack: () -> Unit,
    onExercise: (String) -> Unit, onDelete: () -> Unit, onSaveRoutine: () -> Unit, onRetryHr: () -> Unit, onRename: (String) -> Unit,
    units: UnitSystem = UnitSystem.METRIC,
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    var deleting by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    val prs = remember(w, history.size) { Records.detect(history, w, typeOf) }
    val timed = com.deb.pulse.train.TimedWorkout.isTimed(w, typeOf)
    Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(horizontal = PulseSpace.edge)) {
        ScreenHeader(w.name, onBack, subtitle = Fmt.date(w.startedAt) + " · " + Fmt.time(w.startedAt) + "–" + (w.endedAt?.let { Fmt.time(it) } ?: "")) {
            SmallButton("Rename", tk.text.primary) { renaming = true }
        }
        Tile(Modifier.fillMaxWidth()) {
            Row {
                StatCell("Time", Fmt.duration(w.durationMs()), modifier = Modifier.weight(1.5f))
                if (timed) {
                    com.deb.pulse.train.TimedWorkout.distanceKm(w)?.let { km -> StatCell("Distance", TrainMath.kg(TrainMath.round1(km)), "km", modifier = Modifier.weight(1f)) }
                    // v1.3 walk / run / hike: average pace
                    com.deb.pulse.train.TimedWorkout.paceSecPerKm(w)?.let { p -> StatCell("Pace", com.deb.pulse.train.TimedWorkout.paceClock(p), "/km", modifier = Modifier.weight(1f)) }
                } else {
                    // v1.3: no "Volume 0 kg" for a lift-free session
                    if (com.deb.pulse.train.TimedWorkout.showsVolume(w, typeOf)) StatCell("Volume", Fmt.volume(TrainMath.displayVolume(TrainMath.workoutVolume(w, typeOf), units)), TrainMath.weightUnit(units), modifier = Modifier.weight(1f))
                    StatCell("Sets", "${TrainMath.completedSets(w)}", modifier = Modifier.weight(1f))
                }
                StatCell("Strain", w.strain?.let { "%.1f".format(it) } ?: "—", color = tk.hue.cyan, modifier = Modifier.weight(1f))
            }
        }
        Gap(8.dp)
        Text(
            (if (w.avgHr != null) "Avg HR ${w.avgHr.toInt()} · max ${w.maxHr?.toInt() ?: "—"} bpm · " else "No heart rate yet · ") +
                (if (w.hcWritten) "in Health Connect" else "not in Health Connect"),
            style = ty.small,
        )
        if (w.strain == null || !w.hcWritten) Box(Modifier.heightIn(min = 48.dp).clickable(onClick = onRetryHr), contentAlignment = Alignment.CenterStart) {
            Text("Read heart rate and save to Health Connect ›", style = ty.labelL.copy(color = tk.readable(tk.hue.cyan)), maxLines = 2)
        }
        if (w.notes.isNotBlank()) { Gap(8.dp); Text(w.notes, style = ty.body) }
        w.exercises.forEach { e ->
            val type = typeOf(e.exerciseId)
            Gap(8.dp)
            Tile(Modifier.fillMaxWidth(), onClick = { onExercise(e.exerciseId) }) {
                if (timed) Column {
                    // v1.1: a timed activity is one session, not a set grid
                    Text(nameOf(e.exerciseId), style = ty.title.copy(fontSize = 16.sp))
                    val sec = e.sets.filter { it.done }.sumOf { it.sec ?: 0 }
                    val km = e.sets.filter { it.done }.mapNotNull { it.km }.takeIf { it.isNotEmpty() }?.sum()
                    val pace = com.deb.pulse.train.TimedWorkout.paceOf(e.sets.filter { it.done })
                    Text(listOfNotNull(if (sec > 0) Fmt.duration(sec * 1000L) else null, km?.let { "${TrainMath.kg(TrainMath.round1(it))} km" },
                        pace?.let { com.deb.pulse.train.TimedWorkout.formatPace(it) }).joinToString(" · ").ifEmpty { "—" }, style = ty.body)
                    if (e.note.isNotBlank()) Text(e.note, style = ty.small)
                } else Column {
                    Text(nameOf(e.exerciseId), style = ty.title.copy(fontSize = 16.sp))
                    if (e.note.isNotBlank()) Text(e.note, style = ty.small)
                    var normal = 0
                    e.sets.forEachIndexed { i, s ->
                        if (s.kind != SetKind.WARMUP) normal++
                        Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(if (s.kind == SetKind.NORMAL) "$normal" else s.kind.short, style = ty.labelM.copy(color = kindColor(s.kind)), modifier = Modifier.width(28.dp))
                            Text(TrainMath.formatSet(s, type, units) + (s.rpe?.let { " @ RPE ${TrainMath.kg(it)}" } ?: ""), style = ty.body, modifier = Modifier.weight(1f))
                            }
                        prs.filter { it.exerciseId == e.exerciseId && it.setIndex == i }.takeIf { it.isNotEmpty() }?.let { hits ->
                            Row(Modifier.padding(start = 28.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) { hits.take(2).forEach { Badge(it.kind.label, prColor(it.kind)) } }
                        }
                    }
                    prs.filter { it.exerciseId == e.exerciseId && it.kind == PrKind.SESSION_VOLUME }.forEach { Badge("Session volume PR", prColor(it.kind), Modifier.padding(top = 4.dp)) }
                }
            }
        }
        Gap(16.dp)
        PulseButton("Save as routine", onSaveRoutine, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
        Gap(8.dp)
        PulseButton("Delete workout", { deleting = true }, Modifier.fillMaxWidth(), kind = ButtonKind.Destructive)
        Spacer(Modifier.height(30.dp))
    }
    if (deleting) Confirm("Delete workout?", if (w.hcWritten) "It's removed from history, records, the cloud (if signed in) and Health Connect." else "It's removed from history, records and (if signed in) the cloud.", "Delete", { onDelete(); onBack() }, { deleting = false })
    if (renaming) Prompt("Workout name", w.name, "Save", { if (it.isNotBlank()) onRename(it) }) { renaming = false }
}

// ------------------------------------------------------------------------------------------------ exercise detail

@Composable
fun ExerciseDetailScreen(
    exerciseId: String, history: List<Workout>, nameOf: (String) -> String, typeOf: (String) -> ExerciseType,
    exercise: com.deb.pulse.train.Exercise?, onBack: () -> Unit, onOpenWorkout: (String) -> Unit,
    units: UnitSystem = UnitSystem.METRIC,
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val type = typeOf(exerciseId)
    val pts = remember(history, exerciseId) { ExerciseHistory.points(history, exerciseId, type) }
    val rec = remember(history, exerciseId) { Records.records(history, exerciseId, type) }
    var metric by rememberSaveable { mutableStateOf(0) }
    val growth = sweep(1f, 100)
    Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
      Box(Modifier.fillMaxWidth().background(tk.surface.media)) {
        // soft lime haze behind the figure
        Box(Modifier.matchParentSize().drawBehind {
            drawRect(androidx.compose.ui.graphics.Brush.radialGradient(listOf(tk.atmos.train.deep.copy(alpha = 0.2f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(size.width / 2, size.height * 0.55f), radius = size.width * 0.7f))
        })
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp)) {
            ScreenHeader(nameOf(exerciseId), onBack, subtitle = exercise?.let { "${it.primary} · ${it.equipment}" })
            if (exercise != null) {
                Box(Modifier.fillMaxWidth().height(250.dp)) {
                    com.deb.pulse.ui.fx.ExerciseFigure(remember(exercise.id) { exercise.moveSpec() }, Modifier.fillMaxSize(), large = true, phaseOffset = 0f)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 16.dp)) {
                    Badge(exercise.primary, tk.metric.train); exercise.secondary.forEach { Badge(it, tk.text.secondary) }; Badge(exercise.type.label, tk.text.secondary)
                }
            }
        }
      }
      Column(Modifier.padding(horizontal = PulseSpace.edge)) {
        if (pts.isEmpty()) {
            com.deb.pulse.ui.fx.EmptyState("No sets yet", "Records and charts appear after your first session.", a = tk.atmos.train, glyph = com.deb.pulse.ui.fx.EmptyGlyph.DOTS)
        } else {
            if (type == ExerciseType.WEIGHT_REPS || type == ExerciseType.BODYWEIGHT_REPS) {
                Row(horizontalArrangement = HSpace) {
                    Chip("Best e1RM", metric == 0) { metric = 0 }
                    Chip("Volume", metric == 1) { metric = 1 }
                    Chip("Max weight", metric == 2) { metric = 2 }
                }
                Gap(8.dp)
                val color = tk.readable(tk.metric.train, com.deb.pulse.ui.theme.ColorMath.AA_UI)
                val u = TrainMath.weightUnit(units)
                val last = pts.takeLast(20)
                val values = last.map { p -> when (metric) { 0 -> p.bestE1rm?.let { TrainMath.displayMass(it, units) }; 1 -> TrainMath.displayVolume(p.volume, units); else -> p.maxKg?.let { TrainMath.displayMass(it, units) } } }
                Tile(Modifier.fillMaxWidth()) {
                    Column {
                        Eyebrow(listOf("Best set e1RM (Epley) · $u", "Session volume · $u", "Max weight · $u")[metric], color)
                        Gap(8.dp)
                        TrendChart(
                            points = last.mapIndexed { i, p -> ChartPoint(Instant.ofEpochMilli(p.at).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d/M")), values[i], color) },
                            maxValue = (values.filterNotNull().maxOrNull() ?: 1.0) * 1.1, format = { Fmt.volume(it) }, growth = growth,
                            modifier = Modifier.fillMaxWidth().height(170.dp),
                        )
                    }
                }
            }
            Section("Personal records", tk.hue.yellow)
            Tile(Modifier.fillMaxWidth()) {
                Column {
                    fun line(label: String, v: String?, c: Color) = @Composable {
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                            Text(label, style = ty.body, modifier = Modifier.weight(1f)); Text(v ?: "—", style = ty.labelL.copy(color = c), maxLines = 1)
                        }
                    }
                    when (type) {
                        ExerciseType.WEIGHT_REPS, ExerciseType.BODYWEIGHT_REPS -> {
                            val u = TrainMath.weightUnit(units)
                            line("Heaviest weight", rec.heaviest?.let { "${TrainMath.kg(TrainMath.displayMass(it, units))} $u" }, tk.text.primary)()
                            line("Best 1RM (Epley)", rec.e1rm?.let { "${TrainMath.kg(TrainMath.displayMass(it, units))} $u" }, tk.text.primary)()
                            line("Best set volume", rec.setVolume?.let { "${Fmt.volume(TrainMath.displayVolume(it, units))} $u" }, tk.text.primary)()
                            line("Best session volume", rec.sessionVolume?.let { "${Fmt.volume(TrainMath.displayVolume(it, units))} $u" }, tk.text.primary)()
                        }
                        ExerciseType.ASSISTED -> line("Most reps", rec.maxReps?.toString(), tk.text.primary)()
                        ExerciseType.DURATION -> line("Longest", rec.longestSec?.let { TrainMath.clock(it) }, tk.text.primary)()
                        ExerciseType.DISTANCE -> line("Longest distance", rec.longestKm?.let { "${TrainMath.kg(it)} km" }, tk.text.primary)()
                    }
                    line("Sessions", "${rec.sessions}", tk.text.primary)()
                    if (rec.repsAtKg.isNotEmpty() && type != ExerciseType.DURATION && type != ExerciseType.DISTANCE) {
                        Gap(8.dp)
                        Eyebrow("Rep records")
                        val u = TrainMath.weightUnit(units)
                        rec.repsAtKg.entries.sortedByDescending { it.key }.take(10).forEach { (kg, reps) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                                Text(if (kg > 0) "${TrainMath.kg(TrainMath.displayMass(kg, units))} $u" else "Bodyweight", style = ty.small.copy(color = tk.text.primary), modifier = Modifier.weight(1f))
                                Text("$reps reps", style = ty.small.copy(color = tk.text.primary))
                            }
                        }
                    }
                }
            }
            Section("History")
            pts.reversed().forEach { p ->
                val w = history.firstOrNull { it.id == p.workoutId } ?: return@forEach
                Tile(Modifier.fillMaxWidth().padding(bottom = 6.dp), onClick = { onOpenWorkout(w.id) }) {
                    Column {
                        Eyebrow(Fmt.date(w.startedAt) + " · " + w.name)
                        w.exercises.filter { it.exerciseId == exerciseId }.flatMap { it.sets }.forEach { s ->
                            Text((if (s.kind != SetKind.NORMAL) s.kind.short + "  " else "") + TrainMath.formatSet(s, type, units) +
                                (TrainMath.e1rm(s.kg, s.reps)?.let { "  · e1RM ${TrainMath.kg(TrainMath.displayMass(it, units))}" } ?: ""), style = ty.small.copy(color = tk.text.primary))
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(30.dp))
      }
    }
}

/** List of every exercise you have logged, for History → Exercise stats. */
/**
 * v0.7 Exercise stats (was a bare black list): violet hero, then glass sections: Top lifts (best e1RM), e1RM trend
 * of the top lift, Volume by muscle (30 days, primary 1.0 / secondary 0.5), recent PRs, and every exercise. Each
 * section shows a quiet placeholder until there is data, plus the same "Start a workout" CTA.
 */
@Composable
fun ExerciseStatsList(
    history: List<Workout>, nameOf: (String) -> String, typeOf: (String) -> ExerciseType, onBack: () -> Unit, onOpen: (String) -> Unit,
    exerciseOf: (String) -> com.deb.pulse.train.Exercise? = { null }, onStart: () -> Unit = {},
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val a = tk.atmos.sleep
    val ids = remember(history) {
        history.flatMap { w -> w.exercises.map { it.exerciseId to w.startedAt } }.groupBy({ it.first }, { it.second })
            .entries.sortedByDescending { it.value.max() }.map { it.key to it.value.size }
    }
    val records = remember(history) { ids.associate { (id, _) -> id to Records.records(history, id, typeOf(id)) } }
    val top = ids.mapNotNull { (id, n) -> records[id]?.e1rm?.let { Triple(id, it, n) } }.sortedByDescending { it.second }.take(3)
    val muscles = remember(history) { StatsMath.muscleVolume(history, typeOf, exerciseOf, System.currentTimeMillis()) }
    val prs = remember(history) { StatsMath.recentPrs(history, typeOf, 6) }
    Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(rememberScrollState())) {
      com.deb.pulse.ui.fx.AtmosHero(a, Modifier.fillMaxWidth(), sky = tk.atmos.sky.historyMonth) {
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 18.dp)) {
            com.deb.pulse.ui.fx.BackPill("History", onClick = onBack)
            Gap(16.dp)
            Eyebrow(if (ids.isEmpty()) "Strength" else "${TrainMath.plural(ids.size, "exercise")} logged", tk.text.primary)
            Text("Exercise stats", style = ty.big)
            Text(if (ids.isEmpty()) "Top lifts, estimated 1RM trends, volume per muscle and your PRs appear as you train."
                // v1.3: no "0 kg lifted" when every session so far is timed (walks, sports)
                else history.sumOf { TrainMath.workoutVolume(it, typeOf) }.let { v -> "${history.size} workouts" + if (v > 0) " · ${Fmt.volume(v)} kg lifted" else "" },
                style = ty.body.copy(color = tk.text.secondary), modifier = Modifier.padding(top = 4.dp))
        }
      }
      Column(Modifier.padding(horizontal = PulseSpace.edge).navigationBarsPadding()) {
        if (ids.isEmpty()) { TrainEmpty(onStart, "No lifts yet", "Finish a workout and your top lifts, trends and records fill in here."); Gap() }
        StatsSection("Top lifts", a, 1) {
            if (top.isEmpty()) GhostRows(3, a)
            else top.forEachIndexed { i, (id, e, n) ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(id) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", style = ty.mid.copy(color = a.hi), modifier = Modifier.width(26.dp))
                    Column(Modifier.weight(1f)) { Text(nameOf(id), style = ty.body, maxLines = 1); Text("$n sessions", style = ty.small) }
                    Text(TrainMath.kg(TrainMath.round1(e)), style = ty.num.copy(fontSize = ty.num.fontSize * 0.8f)); Text(" kg e1RM", style = ty.unit)
                }
            }
        }
        StatsSection("e1RM trend" + (top.firstOrNull()?.let { " · " + nameOf(it.first) } ?: ""), a, 2) {
            val pts = top.firstOrNull()?.let { (id, _, _) -> ExerciseHistory.points(history, id, typeOf(id)).takeLast(12) }.orEmpty()
            if (pts.size < 2) GhostChart(a)
            else {
                val g = sweep(1f, 120)
                val mx = (pts.mapNotNull { it.bestE1rm }.maxOrNull() ?: 1.0) * 1.15
                TrendChart(pts.map { ChartPoint(Fmt.date(it.at).takeLast(6), it.bestE1rm, a.hi) }, mx, { TrainMath.kg(TrainMath.round1(it)) }, g)
            }
        }
        StatsSection("Volume by muscle · 30 days", a, 3) {
            val rows = if (muscles.isEmpty()) listOf("Chest", "Back", "Quads", "Shoulders").map { it to 0.0 } else muscles.entries.sortedByDescending { it.value }.take(8).map { it.key to it.value }
            val mx = (rows.maxOfOrNull { it.second } ?: 1.0).coerceAtLeast(1.0)
            val g = sweep(1f, 200)
            rows.forEach { (m, v) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(m.replaceFirstChar { it.uppercase() }, style = ty.body.copy(color = if (v > 0) tk.text.primary else tk.text.secondary), modifier = Modifier.width(96.dp), maxLines = 1)
                    Box(Modifier.weight(1f).height(12.dp)) {
                        com.deb.pulse.ui.fx.MiniBar(if (v > 0) (v / mx * g).toFloat().coerceIn(0.03f, 1f) else 0f, listOf(a.deep, a.mid, a.hi), Modifier.fillMaxWidth())
                    }
                    Text(if (v > 0) Fmt.volume(v) else "—", style = ty.small.copy(color = if (v > 0) tk.text.primary else tk.text.secondary), modifier = Modifier.width(64.dp), textAlign = TextAlign.End)
                }
            }
            if (muscles.isEmpty()) Text("Sets × reps × kg per muscle: primary muscles count fully, secondary half.", style = ty.small, modifier = Modifier.padding(top = 4.dp))
        }
        StatsSection("Personal records", a, 4) {
            if (prs.isEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                com.deb.pulse.ui.fx.Sparks(Unit, Modifier.size(34.dp), count = 10)
                Text("  PRs appear from your second session of an exercise.", style = ty.small)
            } else prs.forEach { (w, p) ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(p.exerciseId) }.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Badge("PR", prColor(p.kind))
                    Column(Modifier.weight(1f).padding(start = 8.dp)) { Text(nameOf(p.exerciseId), style = ty.body, maxLines = 1); Text(prLabel(p, typeOf(p.exerciseId)), style = ty.small) }
                    Text(Fmt.date(w.startedAt), style = ty.small)
                }
            }
        }
        if (ids.isNotEmpty()) {
            Section("All exercises")
            ids.forEachIndexed { i, (id, n) ->
                val rec = records[id]
                Tile(Modifier.fillMaxWidth().padding(bottom = 6.dp).staggerIn(5 + i.coerceAtMost(10)), onClick = { onOpen(id) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(nameOf(id), style = ty.body); Text("$n sessions", style = ty.small) }
                        rec?.e1rm?.let { Text(TrainMath.kg(TrainMath.round1(it)), style = ty.mid); Text(" kg e1RM", style = ty.unit) }
                    }
                }
            }
        }
        Spacer(Modifier.height(30.dp))
      }
    }
}

@Composable
private fun StatsSection(title: String, a: com.deb.pulse.ui.fx.Atmos, index: Int, content: @Composable () -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth().padding(bottom = PulseSpace.cardGap).staggerIn(index), a = a, glow = 0.22f, padding = PulseSpace.cardPad) {
        Column { Eyebrow(title); Gap(8.dp); content() }
    }
}

/** Placeholder rows: soft bars with a slow sheen, so an empty section still reads as designed. */
@Composable
private fun GhostRows(n: Int, a: com.deb.pulse.ui.fx.Atmos) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val t = com.deb.pulse.ui.fx.fxTime()
    repeat(n) { i ->
        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}", style = ty.mid.copy(color = a.hi.copy(alpha = 0.35f)), modifier = Modifier.width(26.dp))
            Box(Modifier.weight(1f).height(12.dp).clip(RoundedCornerShape(50)).drawBehind {
                drawRect(tk.glass.fill(0.05f))
                val ph = ((t.value * 0.35f + i * 0.2f) % 1.4f) - 0.2f
                drawRect(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color.Transparent, a.hi.copy(alpha = 0.16f), Color.Transparent),
                    startX = size.width * ph - size.width * 0.3f, endX = size.width * ph + size.width * 0.3f))
            })
            Spacer(Modifier.width(18.dp))
            Box(Modifier.width(54.dp).height(12.dp).clip(RoundedCornerShape(50)).background(tk.glass.fill(0.05f)))
        }
    }
}

/** Placeholder chart: a dashed rising line on faint grid lines. */
@Composable
private fun GhostChart(a: com.deb.pulse.ui.fx.Atmos) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(110.dp)) {
        val w = size.width; val h = size.height
        for (k in 1..3) drawLine(tk.glass.fill(0.06f), androidx.compose.ui.geometry.Offset(0f, h * k / 4), androidx.compose.ui.geometry.Offset(w, h * k / 4), 1f)
        val p = androidx.compose.ui.graphics.Path().apply {
            moveTo(0f, h * 0.8f); cubicTo(w * 0.3f, h * 0.75f, w * 0.45f, h * 0.55f, w * 0.6f, h * 0.5f); cubicTo(w * 0.75f, h * 0.45f, w * 0.85f, h * 0.3f, w, h * 0.25f)
        }
        drawPath(p, a.hi.copy(alpha = 0.35f), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(10f, 10f))))
    }
    Text("Your estimated 1RM (Epley) per session will draw here.", style = ty.small, modifier = Modifier.padding(top = 4.dp))
}

/** Pure helpers for the stats sections (tested in TrainTest). */
object StatsMath {
    /** kg volume per primary (1.0) / secondary (0.5) muscle over the last [days] days. */
    fun muscleVolume(history: List<Workout>, typeOf: (String) -> ExerciseType, exerciseOf: (String) -> com.deb.pulse.train.Exercise?, now: Long, days: Int = 30): Map<String, Double> {
        val from = now - days * 86_400_000L
        val out = mutableMapOf<String, Double>()
        history.filter { !it.deleted && it.endedAt != null && it.startedAt >= from }.forEach { w ->
            w.exercises.forEach { e ->
                val v = TrainMath.exerciseVolume(e, typeOf(e.exerciseId))
                if (v <= 0) return@forEach
                val ex = exerciseOf(e.exerciseId) ?: return@forEach
                out[ex.primary.lowercase()] = (out[ex.primary.lowercase()] ?: 0.0) + v
                ex.secondary.forEach { m -> out[m.lowercase()] = (out[m.lowercase()] ?: 0.0) + v * 0.5 }
            }
        }
        return out
    }

    fun recentPrs(history: List<Workout>, typeOf: (String) -> ExerciseType, n: Int): List<Pair<Workout, PrHit>> =
        history.filter { !it.deleted && it.endedAt != null }.sortedByDescending { it.startedAt }.take(20)
            .flatMap { w -> Records.detect(history, w, typeOf).filter { it.kind == PrKind.E1RM || it.kind == PrKind.HEAVIEST || it.kind == PrKind.REPS }.map { w to it } }
            .distinctBy { it.second.exerciseId to it.second.kind }.take(n)
}

@Suppress("unused") private val unusedSize = Modifier.size(1.dp).clip(RoundedCornerShape(1.dp))
