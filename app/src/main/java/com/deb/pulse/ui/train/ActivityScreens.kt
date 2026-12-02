package com.deb.pulse.ui.train

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.R
import com.deb.pulse.score.DailyScore
import com.deb.pulse.ui.fx.glowDot
import com.deb.pulse.ui.fx.glowPath
import com.deb.pulse.train.ActLayout
import com.deb.pulse.train.ActSection
import com.deb.pulse.train.Activities
import com.deb.pulse.train.ActivityCategory
import com.deb.pulse.train.ActivityLog
import com.deb.pulse.train.Exercise
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.ImportedSession
import com.deb.pulse.train.TrainMath
import com.deb.pulse.train.Workout
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.Tile
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.fx.moveSpec
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseDialog
import com.deb.pulse.ui.theme.DialogAction
import com.deb.pulse.ui.theme.PulseSpace

/** v1.1 routes owned by the Activities area (MainActivity forwards them to [ActivityRoutes]). */
object ActivityRoutes {
    const val ROUTINES = "routines"
    const val PICK = "act:pick:"     // + category name or ""
    const val LOG = "act:log:"       // + activity (exercise) id
    const val SPORT = "act:sport:"   // + imported session key (change sport)
    const val IMPORTED = "imp:"      // + imported session key

    fun handles(r: String) = r == ROUTINES || r.startsWith("act:") || r.startsWith(IMPORTED)
    fun pick(c: ActivityCategory?) = PICK + (c?.name ?: "")
    fun log(id: String) = LOG + id
    fun imported(key: String) = IMPORTED + key
}

/** Generated vector art (Gulab.ai / Recraft text-to-vector → VectorDrawable), white paths tinted at draw time. */
fun artFor(c: ActivityCategory): Int = when (c) {
    ActivityCategory.STRENGTH -> R.drawable.act_art_strength
    ActivityCategory.CARDIO -> R.drawable.act_art_cardio
    ActivityCategory.YOGA -> R.drawable.act_art_yoga
    ActivityCategory.MOBILITY -> R.drawable.act_art_mobility
    ActivityCategory.SPORTS -> R.drawable.act_art_sports
    ActivityCategory.ROUTINES -> R.drawable.act_art_routines
}

@Composable
fun ActArt(c: ActivityCategory, tint: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) =
    Image(painterResource(artFor(c)), contentDescription = null, modifier = modifier, colorFilter = ColorFilter.tint(tint))

// ------------------------------------------------------------------------------------------------ Activities tab

/**
 * v1.1 Activities tab (was Train), inspired by Google Health's Fitness tab: two big choices (Log activity / Start
 * workout), quick-start chips, a library of picture cards, key metrics with 7-day sparklines and recent activities.
 * The pencil reorders / hides the sections. Routines, folders, exercises and plates stay one tap away.
 */
@Composable
fun ActivitiesScreen(
    active: Workout?, interrupted: Boolean, workouts: List<Workout>, imported: List<ImportedSession>, scores: List<DailyScore>,
    library: List<Exercise>, timer: Pair<String, Long>?, layout: ActLayout,
    nameOf: (String) -> String, typeOf: (String) -> ExerciseType,
    onResume: () -> Unit, onDiscard: () -> Unit, onStartWorkout: () -> Unit,
    onPick: (ActivityCategory?) -> Unit, onLog: (String) -> Unit, onRoutines: () -> Unit,
    onOpenWorkout: (String) -> Unit, onOpenImported: (String) -> Unit, onLayout: (ActLayout) -> Unit,
    onLibrary: () -> Unit, onPlates: () -> Unit, onHistory: () -> Unit = {},
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    var editing by remember { mutableStateOf(false) }
    var discarding by remember { mutableStateOf(false) }
    val accent = tk.readable(tk.metric.train)
    Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(rememberScrollState())) {
        com.deb.pulse.ui.fx.AtmosHero(tk.atmos.trainHero, Modifier.fillMaxWidth(), sky = tk.atmos.sky.train, fadeTo = 1f, energy = 0.8f) {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = PulseSpace.edge).padding(top = 10.dp, bottom = 18.dp)) {
                ScreenHeader("Activities", subtitle = "Move, play, lift") {
                    com.deb.pulse.ui.fx.GlassPill("✎", tk.text.primary, Modifier.widthIn(min = 48.dp).testTag("activities-edit").semantics { contentDescription = "Edit Activities page" }, height = 44.dp) { editing = true }
                    com.deb.pulse.ui.profile.TabAvatar(Modifier.padding(start = 4.dp)) // v1.3.2 Profile
                }
                Row(horizontalArrangement = HSpace) {
                    ChoiceCard("Log activity", "Sports & cardio, by time", ActivityCategory.SPORTS, Modifier.weight(1f).testTag("choice-log")) { onPick(null) }
                    ChoiceCard("Start workout", "Strength, sets & reps", ActivityCategory.STRENGTH, Modifier.weight(1f).testTag("choice-workout"), enabled = active == null) {
                        if (active == null) onStartWorkout() else onResume()
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = PulseSpace.edge)) {
            timer?.let { (id, start) ->
                val now = rememberNow()
                com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth().staggerIn(0), a = tk.atmos.train, glow = 0.32f, onClick = { onLog(id) }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        com.deb.pulse.ui.fx.PulseDot(tk.metric.train)
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            Eyebrow("Activity in progress", tk.metric.train)
                            Text(nameOf(id), style = ty.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(Fmt.clock(now - start), style = ty.num.copy(color = accent), maxLines = 1)
                            Text("Open ›", style = ty.labelL.copy(color = accent), maxLines = 1, softWrap = false)
                        }
                    }
                }
                Gap(PulseSpace.cardGap)
            }
            if (active != null) { ActiveWorkoutCard(active, interrupted, onResume, onAskDiscard = { discarding = true }); Gap(PulseSpace.cardGap) }

            layout.visible.forEachIndexed { si, sec ->
                when (sec) {
                    ActSection.QUICK -> {
                        Section(sec.label)
                        val recent = remember(workouts) { ActivityLog.recent(workouts, typeOf) }
                        val ids = (recent + listOf("tennis", com.deb.pulse.train.Activities.WALK, "running", "yoga", "cricket")).distinct() // v1.3: + Walk.filter { id -> library.any { it.id == id } }.take(5)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = HSpace) {
                            ids.forEach { id -> Chip(nameOf(id), false, tk.metric.train, Modifier.testTag("quick-$id")) { onLog(id) } }
                            Chip("Workout", false, tk.metric.train, Modifier.testTag("quick-workout")) { if (active == null) onStartWorkout() else onResume() }
                        }
                    }
                    ActSection.LIBRARY -> {
                        Section(sec.label)
                        ActivityCategory.entries.chunked(2).forEach { pair ->
                            Row(horizontalArrangement = HSpace, modifier = Modifier.fillMaxWidth()) {
                                pair.forEach { c ->
                                    LibraryCard(c, Modifier.weight(1f).staggerIn(si + 1)) {
                                        when (c) {
                                            ActivityCategory.STRENGTH, ActivityCategory.ROUTINES -> onRoutines()
                                            else -> onPick(c)
                                        }
                                    }
                                }
                            }
                            Gap(8.dp)
                        }
                        Row(horizontalArrangement = HSpace) {
                            SmallButton("Exercises", tk.text.primary, Modifier.weight(1f)) { onLibrary() }
                            SmallButton("Plates", tk.text.primary, Modifier.weight(1f)) { onPlates() }
                        }
                    }
                    ActSection.METRICS -> {
                        Section(sec.label)
                        KeyMetrics(scores)
                    }
                    ActSection.RECENT -> {
                        Section(sec.label) {
                            Box(Modifier.heightIn(min = 48.dp).clickable(onClick = onHistory).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                                Text("History ›", style = ty.labelL.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
                            }
                        }
                        val entries = remember(workouts, imported) { HistoryEntry.of(workouts, imported).take(5) }
                        if (entries.isEmpty()) Text("Sessions you log, and the ones your watch records, show up here.", style = ty.small)
                        entries.forEachIndexed { i, e ->
                            when (e) {
                                is HistoryEntry.Pulse -> RecentRow(e.w.name, e.w.startedAt, e.w.durationMs(), e.w.strain, "Pulse", Modifier.staggerIn(i)) { onOpenWorkout(e.w.id) }
                                is HistoryEntry.Other -> RecentRow(e.s.title, e.s.start, e.s.durationMs, e.s.strain, sourceLabel(e.s.source), Modifier.staggerIn(i)) { onOpenImported(e.s.key) }
                            }
                            Gap(8.dp)
                        }
                    }
                }
            }
            Spacer(Modifier.navigationBarsPadding().height(com.deb.pulse.ui.shell.AskFab.CONTENT_BOTTOM)) // v1.1.1: clears the Ask Pulse button
        }
    }
    if (editing) LayoutSheet(layout, onLayout) { editing = false }
    if (discarding) Confirm("Discard workout?", "Everything logged in this workout is deleted.", "Discard", onDiscard, { discarding = false })
}

/** The two big entry choices on the hero. */
@Composable
private fun ChoiceCard(title: String, sub: String, art: ActivityCategory, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    com.deb.pulse.ui.fx.GlassCard(modifier.heightIn(min = 132.dp), a = tk.atmos.train, glow = if (enabled) 0.4f else 0.15f, padding = 14.dp, onClick = onClick) {
        ActArt(art, tk.readable(tk.metric.train).copy(alpha = 0.9f), Modifier.size(56.dp).align(Alignment.TopEnd))
        Column(Modifier.align(Alignment.BottomStart).padding(top = 60.dp)) {
            Text(title, style = ty.title.copy(fontSize = 17.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(sub, style = ty.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A library picture card: generated vector art tinted in the theme's train accent, label bottom-left. */
@Composable
fun LibraryCard(c: ActivityCategory, modifier: Modifier = Modifier, onClick: () -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    com.deb.pulse.ui.fx.GlassCard(modifier.height(116.dp).testTag("lib-${c.name}"), a = tk.atmos.train, glow = 0.22f, padding = 14.dp, onClick = onClick) {
        // v1.1.1 (integrator): the art yields to a two-line label (360 dp × 1.3 "Mobility & recovery" ran into the figure):
        // label measured first, art = the height left above it, 32..64 dp. One-line labels keep the 64 dp art.
        androidx.compose.ui.layout.Layout(content = {
            ActArt(c, tk.readable(tk.metric.train).copy(alpha = 0.85f))
            // two lines rather than "Mobility & re…" at 360 dp × 1.3
            Text(c.label, style = ty.body.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Medium), maxLines = 2,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 8.dp))
        }, modifier = Modifier.fillMaxSize()) { ms, cs ->
            val label = ms[1].measure(cs.copy(minWidth = 0, minHeight = 0))
            val side = (cs.maxHeight - label.height - 4.dp.roundToPx()).coerceIn(32.dp.roundToPx(), 64.dp.roundToPx())
            val art = ms[0].measure(androidx.compose.ui.unit.Constraints.fixed(side, side))
            layout(cs.maxWidth, cs.maxHeight) {
                art.place(cs.maxWidth - side, 0)
                label.place(0, cs.maxHeight - label.height)
            }
        }
    }
}

/** Key metrics: strain, active energy, resting HR, HRV, each with the latest value and a 7-day sparkline. */
@Composable
fun KeyMetrics(scores: List<DailyScore>) { val tk = PulseTheme.tokens;
    val last7 = scores.sortedBy { it.date }.takeLast(7)
    // v1.1.1 (ui): values keep their day, so the sparkline is drawn on the calendar and labelled ("Fri … Today")
    data class M(val label: String, val unit: String, val pts: List<Pair<java.time.LocalDate, Double>>, val a: com.deb.pulse.ui.fx.Atmos, val fmt: (Double) -> String) {
        val values get() = pts.map { it.second }
    }
    fun pts(f: (DailyScore) -> Double?) = last7.mapNotNull { d -> f(d)?.let { d.date to it } }
    val ms = listOf(
        M("Strain", "", pts { it.strain.strain }, tk.atmos.strain) { "%.1f".format(it) },
        M("Energy", "kcal", pts { it.activeKcal }, tk.atmos.sunset) { "%,.0f".format(it) },
        M("Resting HR", "bpm", pts { it.restingHr }, tk.atmos.heart) { "${it.toInt()}" },
        M("HRV", "ms", pts { it.hrvRmssd }, tk.atmos.recovery) { "${it.toInt()}" },
    )
    ms.chunked(2).forEach { pair ->
        Row(horizontalArrangement = HSpace, modifier = Modifier.fillMaxWidth()) {
            pair.forEach { m ->
                Tile(Modifier.weight(1f).testTag("metric-${m.label}"), glow = m.a) {
                    Column {
                        Eyebrow(m.label)
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(m.values.lastOrNull()?.let(m.fmt) ?: "—", style = PulseTheme.type.mid, maxLines = 1, softWrap = false)
                            if (m.unit.isNotEmpty() && m.values.isNotEmpty()) Text(" ${m.unit}", style = PulseTheme.type.unit, maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 2.dp))
                        }
                        if (m.values.size >= 2) TrendSpark(m.pts, m.a, Modifier.testTag("trend-${m.label}"))
                        else Text("Builds over 7 days", style = PulseTheme.type.small, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.height(36.dp).padding(top = 8.dp))
                    }
                }
            }
        }
        Gap(8.dp)
    }
}

/**
 * v1.1.1 (ui): what the key-metric sparklines say, so they read as data, not decoration (Deb 30 Oct: "is this dynamic
 * or static?"). The x axis is the calendar (a missing day leaves a gap in spacing, not a squeezed line); the axis is
 * labelled with the first day's weekday and "Today" (or the last day's weekday when today has no value yet).
 */
object TrendAxis {
    const val TITLE = "7-day trend"
    fun dayLabel(d: java.time.LocalDate, today: java.time.LocalDate): String = when (d) {
        today -> "Today"
        today.minusDays(1) -> "Yest."
        else -> d.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())
    }
    /** (start label, end label) for the points' first and last day. */
    fun labels(days: List<java.time.LocalDate>, today: java.time.LocalDate): Pair<String, String> =
        dayLabel(days.first(), today) to dayLabel(days.last(), today)
    /** x fraction 0…1 of each point by calendar day (first day = 0, last day = 1). */
    fun xs(days: List<java.time.LocalDate>): List<Float> {
        val span = java.time.temporal.ChronoUnit.DAYS.between(days.first(), days.last()).coerceAtLeast(1).toFloat()
        return days.map { java.time.temporal.ChronoUnit.DAYS.between(days.first(), it) / span }
    }
    /** True when the last point is today's (the highlighted dot). */
    fun endsToday(days: List<java.time.LocalDate>, today: java.time.LocalDate) = days.lastOrNull() == today
}

@Composable
private fun TrendSpark(pts: List<Pair<java.time.LocalDate, Double>>, a: com.deb.pulse.ui.fx.Atmos, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens; val ty = PulseTheme.type
    val today = remember { java.time.LocalDate.now() }
    val days = pts.map { it.first }
    val (startL, endL) = TrendAxis.labels(days, today)
    val xs = TrendAxis.xs(days)
    val vs = pts.map { it.second }
    val endsToday = TrendAxis.endsToday(days, today)
    val dotInk = tk.text.primary
    val axisStyle = ty.small.copy(fontSize = 10.sp, color = tk.text.secondary)
    Column(modifier.fillMaxWidth().semantics(mergeDescendants = true) {
        contentDescription = "${TrendAxis.TITLE}, $startL to $endL"
    }) {
        androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(30.dp)) {
            val lo = vs.min(); val hi = vs.max(); val span = (hi - lo).takeIf { it > 1e-9 } ?: 1.0
            val pad = 5.dp.toPx()
            fun pt(i: Int) = androidx.compose.ui.geometry.Offset(pad + (size.width - 2 * pad) * xs[i],
                pad + (size.height - 2 * pad) * (1f - ((vs[i] - lo) / span).toFloat()))
            // faint baseline: the axis the day labels sit on
            drawLine(tk.glass.line(0.14f), androidx.compose.ui.geometry.Offset(pad, size.height - 0.5f), androidx.compose.ui.geometry.Offset(size.width - pad, size.height - 0.5f), 1f)
            val p = androidx.compose.ui.graphics.Path().apply { moveTo(pt(0).x, pt(0).y); for (i in 1 until vs.size) { val a0 = pt(i - 1); val b = pt(i); val mx = (a0.x + b.x) / 2; cubicTo(mx, a0.y, mx, b.y, b.x, b.y) } }
            glowPath(p, a.glow, 3.dp.toPx(), 6.dp.toPx(), alpha = 0.5f)
            drawPath(p, androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(a.mid, a.hi)), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
            val last = pt(vs.size - 1)
            if (endsToday) {
                glowDot(last, 5.dp.toPx(), a.glow.copy(alpha = 0.8f), 6.dp.toPx())
                drawCircle(dotInk, 3.dp.toPx(), last)
            } else drawCircle(a.hi, 2.5.dp.toPx(), last)
        }
        Row(Modifier.fillMaxWidth().padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(startL, style = axisStyle, maxLines = 1, softWrap = false)
            Text(TrendAxis.TITLE, style = axisStyle.copy(color = tk.text.secondary.copy(alpha = 0.8f)), maxLines = 1, softWrap = false,
                overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.weight(1f).padding(horizontal = 4.dp))
            Text(endL, style = axisStyle.copy(color = if (endsToday) tk.text.primary else tk.text.secondary), maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun RecentRow(title: String, start: Long, durationMs: Long, strain: Double?, source: String, modifier: Modifier, onClick: () -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    Tile(modifier.fillMaxWidth(), onClick = onClick, glow = tk.atmos.train) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = ty.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(Fmt.date(start) + " · " + Fmt.duration(durationMs) + " · " + source, style = ty.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            strain?.let { Text("%.1f".format(it), style = ty.mid.copy(color = tk.readable(tk.hue.cyan)), maxLines = 1) }
        }
    }
}

/** Pencil: reorder (up / down) and show / hide the Activities sections. */
@Composable
fun LayoutSheet(layout: ActLayout, onChange: (ActLayout) -> Unit, onDismiss: () -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    var l by remember { mutableStateOf(layout) }
    PulseDialog("Edit Activities", onDismiss, DialogAction("Done", { onChange(l); onDismiss() }), body = "Reorder or hide sections.",
        dismiss = DialogAction(TrainDialogs.CANCEL, onDismiss, ButtonKind.Secondary), a = tk.atmos.train) {
        l.order.forEach { s ->
            val shown = s !in l.hidden
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.label, style = ty.body.copy(color = if (shown) tk.text.primary else tk.text.secondary), maxLines = 1, softWrap = false,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                com.deb.pulse.ui.fx.GlassPill("↑", tk.text.primary, Modifier.widthIn(min = 44.dp).semantics { contentDescription = "Move ${s.label} up" }, height = 40.dp) { l = l.move(s, -1) }
                Spacer(Modifier.width(4.dp))
                com.deb.pulse.ui.fx.GlassPill("↓", tk.text.primary, Modifier.widthIn(min = 44.dp).semantics { contentDescription = "Move ${s.label} down" }, height = 40.dp) { l = l.move(s, 1) }
                Spacer(Modifier.width(4.dp))
                Chip(if (shown) "Shown" else "Hidden", shown, tk.metric.train, Modifier.width(88.dp)) { l = l.toggle(s) }
            }
        }
    }
}

/** v1.1: the in-progress / unfinished strength workout card (shared by Activities and Routines). */
@Composable
fun ActiveWorkoutCard(active: Workout, interrupted: Boolean, onResume: () -> Unit, onAskDiscard: () -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    if (interrupted) {
        com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth().staggerIn(0), a = tk.atmos.recoveryMid, glow = 0.3f) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    com.deb.pulse.ui.fx.IconChip(size = 40.dp, tint = tk.hue.yellow) { com.deb.pulse.ui.fx.Hourglass(0.45f, color = tk.hue.yellow, size = 22.dp) }
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Eyebrow("Unfinished workout", tk.hue.yellow)
                        Text(active.name, style = ty.title, maxLines = 1)
                        Text("${TrainMath.plural(active.exercises.size, "exercise")} · ${active.exercises.sumOf { e -> e.sets.count { it.done } }.let { if (it == 1) "1 set" else "$it sets" }} done · timer stopped", style = ty.small)
                    }
                }
                Gap(12.dp)
                Row(horizontalArrangement = HSpace) {
                    SmallButton("Resume", tk.metric.train, Modifier.weight(1f), filled = true) { onResume() }
                    SmallButton("Discard", tk.status.error, Modifier.weight(1f)) { onAskDiscard() }
                }
            }
        }
    } else {
        val now = rememberNow()
        com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth().staggerIn(0), a = tk.atmos.train, glow = 0.32f, onClick = onResume) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    com.deb.pulse.ui.fx.PulseDot(tk.metric.train)
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Eyebrow("Workout in progress", tk.metric.train)
                        Text(active.name, style = ty.title, maxLines = 1)
                        Text("${TrainMath.plural(active.exercises.size, "exercise")} · ${active.exercises.sumOf { e -> e.sets.count { it.done } }.let { if (it == 1) "1 set" else "$it sets" }} done", style = ty.small, maxLines = 1)
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(Fmt.clock(now - active.startedAt), style = ty.num.copy(color = tk.readable(tk.metric.train)), maxLines = 1)
                        Text("Resume ›", style = ty.labelL.copy(color = tk.readable(tk.metric.train)), maxLines = 1, softWrap = false)
                    }
                }
                Gap(12.dp)
                Row(horizontalArrangement = HSpace) {
                    SmallButton("End workout", tk.text.primary, Modifier.weight(1f)) { LiveWorkoutRequests.openFinish = true; onResume() }
                    SmallButton("Discard", tk.status.error, Modifier.weight(1f)) { onAskDiscard() }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------ picker

/** Pick a sport / cardio activity (Log activity, or Change sport of a watch session). */
@Composable
fun ActivityPicker(
    library: List<Exercise>, category: ActivityCategory?, title: String, onBack: () -> Unit, onPick: (String) -> Unit,
    selected: String? = null,
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    var cat by rememberSaveable { mutableStateOf(category?.name) }
    var q by rememberSaveable { mutableStateOf("") }
    val loggable = remember(library) { library.filter(ActivityLog::loggable) }
    val c = ActivityCategory.of(cat)
    val shown = remember(loggable, cat, q) {
        val ids = ActivityCategory.ids(c)
        val base = if (ids == null) loggable.sortedBy { if (Activities.isActivity(it.id)) 0 else 1 } else ids.mapNotNull { id -> loggable.firstOrNull { it.id == id } }
        val qq = q.trim().lowercase()
        if (qq.isEmpty()) base else base.filter { e -> e.name.lowercase().contains(qq) || Activities.aliases(e.id).any { it.contains(qq) } }
    }
    Column(Modifier.fillMaxSize().background(tk.surface.page).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Column(Modifier.padding(horizontal = PulseSpace.edge)) {
            ScreenHeader(title, onBack, subtitle = "Log activity")
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = HSpace) {
                Chip("All", c == null) { cat = null }
                listOf(ActivityCategory.SPORTS, ActivityCategory.CARDIO, ActivityCategory.YOGA, ActivityCategory.MOBILITY).forEach { k ->
                    Chip(k.label, c == k) { cat = k.name }
                }
            }
            Gap(8.dp)
            TextInput(q, { q = it }, "Search tennis, run, yoga…", Modifier.fillMaxWidth())
            Gap(8.dp)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = PulseSpace.edge)) {
            if (shown.isEmpty()) Text("Nothing matches \"$q\".", style = ty.small, modifier = Modifier.padding(vertical = 12.dp))
            shown.forEach { e ->
                Tile(Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("pick-${e.id}"), onClick = { onPick(e.id) }, glow = if (e.id == selected) tk.atmos.train else null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).background(tk.surface.media, com.deb.pulse.ui.theme.PulseShapes.xs)) {
                            com.deb.pulse.ui.fx.ExerciseFigure(remember(e.id) { e.moveSpec() }, Modifier.fillMaxSize())
                        }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(e.name, style = ty.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(if (e.type == ExerciseType.DISTANCE) "Time & distance" else "Time", style = ty.small, maxLines = 1)
                        }
                        if (e.id == selected) Badge("Current", tk.metric.train)
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

// ------------------------------------------------------------------------------------------------ log a session

/**
 * v1.1 Log activity: one timed session, no sets / reps / RPE grid and no volume. Timer (start / stop, survives
 * leaving the screen) or enter the duration; optional distance for distance activities; notes. While the timer runs,
 * heart rate and strain are read from Health Connect each minute (the watch syncs in batches, so it can lag); after
 * saving, the usual post-process reads them for the whole session and writes it to Health Connect.
 */
@Composable
fun ActivityLogScreen(
    e: Exercise, timer: Pair<String, Long>?, onStartTimer: () -> Unit, onCancelTimer: () -> Unit,
    onSave: (start: Long, end: Long, km: Double?, notes: String) -> Unit, onBack: () -> Unit,
    liveHr: (suspend (Long) -> com.deb.pulse.train.data.HealthWorkouts.HrResult)? = null,
    bodyweightKg: Double? = null, profile: com.deb.pulse.score.UserProfile = com.deb.pulse.score.UserProfile(),
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val running = timer?.first == e.id
    var manual by rememberSaveable { mutableStateOf(!running) }
    var minutes by rememberSaveable { mutableStateOf(60) }
    var endedAgo by rememberSaveable { mutableStateOf(0) }
    var km by rememberSaveable { mutableStateOf<Double?>(null) }
    var notes by rememberSaveable { mutableStateOf("") }
    var cancelAsk by remember { mutableStateOf(false) }
    val now = rememberNow()
    var hr by remember { mutableStateOf<com.deb.pulse.train.data.HealthWorkouts.HrResult?>(null) }
    if (running && liveHr != null) LaunchedEffect(timer?.second) {
        while (true) { hr = runCatching { liveHr(timer!!.second) }.getOrNull(); kotlinx.coroutines.delay(60_000) }
    }
    val distance = ActivityLog.usesDistance(e.type)
    Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(rememberScrollState()).imePadding()) {
        com.deb.pulse.ui.fx.AtmosHero(tk.atmos.trainHero, Modifier.fillMaxWidth(), sky = tk.atmos.sky.train, energy = if (running) 1.1f else 0.8f) {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = PulseSpace.edge).padding(bottom = 16.dp)) {
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    com.deb.pulse.ui.fx.BackPill("Activities", onClick = onBack)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Gap(12.dp)
                        Eyebrow(if (running) "Activity in progress" else "Log activity", tk.text.primary)
                        Text(e.name, style = ty.big, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Box(Modifier.size(96.dp)) { com.deb.pulse.ui.fx.ExerciseFigure(remember(e.id) { e.moveSpec() }, Modifier.fillMaxSize()) }
                }
                if (!running) {
                    Row(horizontalArrangement = HSpace) {
                        Chip("Timer", !manual) { manual = false }
                        Chip("Enter duration", manual) { manual = true }
                    }
                }
                Gap(8.dp)
                if (running) {
                    Text(Fmt.clock(now - timer!!.second), style = ty.display, maxLines = 1, modifier = Modifier.testTag("act-clock"))
                    com.deb.pulse.ui.sources.LiveStrapLine() // v1.1 integrator: strap HR while the timer runs (nothing when no strap)
                } else if (!manual) Text("0:00", style = ty.display.copy(color = tk.text.secondary), maxLines = 1)
            }
        }
        Column(Modifier.padding(horizontal = PulseSpace.edge).navigationBarsPadding()) {
            if (!running && manual) {
                Tile(Modifier.fillMaxWidth()) {
                    Column {
                        Eyebrow("Duration")
                        Stepper(Fmt.duration(minutes * 60_000L), { minutes = (minutes - 5).coerceAtLeast(5) }, { minutes = (minutes + 5).coerceAtMost(600) })
                        Gap(8.dp)
                        Eyebrow("Ended")
                        val end = now - endedAgo * 60_000L
                        Stepper(if (endedAgo == 0) "Just now" else Fmt.time(end), { endedAgo = (endedAgo + 15).coerceAtMost(48 * 60) }, { endedAgo = (endedAgo - 15).coerceAtLeast(0) })
                        Text("Started ${Fmt.date(end - minutes * 60_000L)} · ${Fmt.time(end - minutes * 60_000L)}", style = ty.small, maxLines = 1)
                    }
                }
                Gap(8.dp)
            }
            if (distance) {
                Tile(Modifier.fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // v1.3: the pace appears as soon as there is a distance (time from the timer or the duration)
                        val sec = if (running) ((now - timer!!.second) / 1000).toInt() else minutes * 60
                        val pace = km?.let { com.deb.pulse.train.TimedWorkout.paceOf(listOf(com.deb.pulse.train.LoggedSet(sec = sec, km = it))) }
                        Column(Modifier.weight(1f)) {
                            Eyebrow("Distance")
                            Text(pace?.let { "Pace " + com.deb.pulse.train.TimedWorkout.formatPace(it) } ?: "Optional", style = ty.small, maxLines = 1, softWrap = false,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("act-pace"))
                        }
                        NumField(km, { km = it }, decimals = true, placeholder = "—", width = 96.dp)
                        Text(" km", style = ty.unit)
                    }
                }
                Gap(8.dp)
            }
            val met = remember(e.id) { com.deb.pulse.train.ActivityLive.metFor(e.id, e.type) }
            if (running) ActivityLiveCard(e.name, met, bodyweightKg, profile, timer!!.second, now, hr)
            else Tile(Modifier.fillMaxWidth(), glow = tk.atmos.heart) {
                Column {
                    Eyebrow("Estimate")
                    Text(com.deb.pulse.train.ActivityLive.preview(met, bodyweightKg, (if (manual) minutes else 30) * 60_000L, profile),
                        style = ty.body, modifier = Modifier.testTag("act-preview"))
                    Gap(4.dp)
                    Text("Heart rate and measured strain are read from Health Connect after you save, once your watch has synced.", style = ty.small)
                }
            }
            Gap(8.dp)
            TextInput(notes, { notes = it }, "Notes (optional)", Modifier.fillMaxWidth(), singleLine = false)
            Gap(16.dp)
            when {
                running -> {
                    PulseButton("Stop & save", { onSave(timer!!.second, System.currentTimeMillis(), km, notes) }, Modifier.fillMaxWidth().testTag("act-stop"), a = tk.atmos.train, height = 52.dp)
                    Gap(8.dp)
                    PulseButton("Cancel session", { cancelAsk = true }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
                }
                manual -> PulseButton("Save", {
                    val (s, en) = ActivityLog.spanFor(minutes, System.currentTimeMillis() - endedAgo * 60_000L)
                    onSave(s, en, km, notes)
                }, Modifier.fillMaxWidth().testTag("act-save"), a = tk.atmos.train, height = 52.dp)
                else -> PulseButton("Start", onStartTimer, Modifier.fillMaxWidth().testTag("act-start"), a = tk.atmos.train, height = 52.dp)
            }
            Spacer(Modifier.height(40.dp))
        }
    }
    if (cancelAsk) Confirm("Cancel ${e.name}?", "The timer stops and nothing is saved.", "Cancel session", onCancelTimer, { cancelAsk = false })
}

/**
 * v1.3.2 running card (Deb 1 Nov #7): estimated calories + strain (measured once Health Connect has ≥ 5 min of heart
 * rate), the newest heart rate with its zone, avg / max, or a device-neutral empty state; small print says which
 * numbers are estimates. Elapsed time is the hero clock above.
 */
@Composable
fun ActivityLiveCard(
    name: String, met: Double, bodyweightKg: Double?, profile: com.deb.pulse.score.UserProfile, startedAt: Long, now: Long,
    hr: com.deb.pulse.train.data.HealthWorkouts.HrResult?, modifier: Modifier = Modifier,
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type
    val v = com.deb.pulse.train.ActivityLive.view(met, bodyweightKg, profile, startedAt, now, hr?.strain, hr?.avg, hr?.max, hr?.lastBpm, hr?.lastAt)
    // v1.0.1: the edge glow follows the theme accent (was atmos.heart: a magenta edge fighting the lime page)
    Tile(modifier.fillMaxWidth().testTag("act-live"), glow = tk.active(null)) {
        Column {
            Eyebrow("This session")
            Gap(6.dp)
            Row {
                StatCell("Calories", "${v.kcal}", "kcal est.", modifier = Modifier.weight(1f))
                StatCell("Strain", "%.1f".format(v.strain), if (v.strainMeasured) "" else "est.", color = tk.hue.cyan, modifier = Modifier.weight(1f))
            }
            Gap(12.dp)
            val h = v.hr
            if (h != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatCell(if (h.live) "Heart rate" else "Latest heart rate", "${h.bpm}", "bpm", color = tk.metric.hr, modifier = Modifier.weight(1f))
                    Badge(com.deb.pulse.train.ActivityLive.zoneLabel(h.zone), zoneColor(h.zone))
                }
                Text(listOfNotNull(
                    if (h.live) "From Health Connect" else "From Health Connect · ${h.ageMin} min ago",
                    v.avgHr?.let { a -> "avg $a" + (v.maxHr?.let { m -> " · max $m bpm" } ?: " bpm") },
                ).joinToString(" · "), style = ty.small, maxLines = 2)
            } else {
                Text(com.deb.pulse.train.ActivityLive.NO_HR, style = ty.small, modifier = Modifier.testTag("act-nohr"))
            }
            Gap(10.dp)
            Text(com.deb.pulse.train.ActivityLive.footnote(name, met, bodyweightKg, v), style = ty.small.copy(color = tk.text.secondary))
        }
    }
}

@Composable
private fun zoneColor(z: Int): androidx.compose.ui.graphics.Color { val tk = PulseTheme.tokens
    return when (z) { 0, 1 -> tk.hue.cyan; 2 -> tk.hue.green; 3 -> tk.hue.yellow; 4 -> tk.hue.orange; else -> tk.hue.red }
}

// ------------------------------------------------------------------------------------------------ watch session detail

/**
 * v1.1 detail of a session another app recorded: source, time, heart rate, strain; Rename, Change sport, Delete
 * (hidden in Pulse with undo; Health Connect only lets the app that wrote a session delete it).
 */
@Composable
fun ImportedDetailScreen(
    s: ImportedSession, onBack: () -> Unit, onRename: (String) -> Unit, onChangeSport: () -> Unit, onHide: () -> Unit, onReadHr: () -> Unit = {},
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    LaunchedEffect(s.key) { if (s.strain == null || s.avgHr == null) onReadHr() }
    Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().padding(horizontal = PulseSpace.edge)) {
        ScreenHeader(s.title, onBack, subtitle = Fmt.date(s.start) + " · " + Fmt.time(s.start) + "–" + Fmt.time(s.end)) {
            SmallButton("Rename", tk.text.primary) { renaming = true }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Badge("From ${sourceLabel(s.source)}", tk.hue.cyan)
            if (s.edited) Badge("Edited in Pulse", tk.text.secondary)
        }
        Gap(8.dp)
        Tile(Modifier.fillMaxWidth()) {
            Row {
                StatCell("Time", Fmt.duration(s.durationMs), modifier = Modifier.weight(1.4f))
                StatCell("Avg HR", s.avgHr?.let { "${it.toInt()}" } ?: "—", if (s.avgHr != null) "bpm" else "", modifier = Modifier.weight(1.2f))
                StatCell("Max", s.maxHr?.let { "${it.toInt()}" } ?: "—", modifier = Modifier.weight(0.8f))
                StatCell("Strain", s.strain?.let { "%.1f".format(it) } ?: "—", color = tk.hue.cyan, modifier = Modifier.weight(1f))
            }
        }
        // v1.3: distance + pace when the source gave a distance (Apple Health walks / runs)
        if (s.km != null) {
            val pace = com.deb.pulse.train.TimedWorkout.paceOf(listOf(com.deb.pulse.train.LoggedSet(sec = (s.durationMs / 1000).toInt(), km = s.km)))
            Gap(8.dp)
            Text(listOfNotNull("${com.deb.pulse.train.TrainMath.kg(com.deb.pulse.train.TrainMath.round1(s.km))} km", pace?.let { com.deb.pulse.train.TimedWorkout.formatPace(it) }).joinToString(" · "),
                style = ty.body, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        if (s.kcal != null) { Gap(8.dp); Text("${"%,.0f".format(s.kcal)} kcal · from ${sourceLabel(s.source)}", style = ty.small) }
        if (s.avgHr == null) { Gap(8.dp); Text("No heart rate in Health Connect for this session yet.", style = ty.small) }
        Gap(8.dp)
        Tile(Modifier.fillMaxWidth(), onClick = onChangeSport) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Eyebrow("Sport")
                    Text(s.sportId?.let { Activities.byId[it]?.name } ?: s.title, style = ty.body, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text("Change ›", style = ty.labelL.copy(color = tk.readable(tk.metric.train)), maxLines = 1, softWrap = false)
            }
        }
        Gap(8.dp)
        Text("Recorded by ${sourceLabel(s.source)}. Changes stay in Pulse and survive the next sync.", style = ty.small)
        Gap(16.dp)
        PulseButton("Delete from Pulse", { deleting = true }, Modifier.fillMaxWidth().testTag("imp-delete"), kind = ButtonKind.Destructive)
        Spacer(Modifier.height(30.dp))
    }
    if (renaming) Prompt("Activity name", s.title, "Save", { if (it.isNotBlank()) onRename(it) }) { renaming = false }
    if (deleting) Confirm("Delete ${s.title}?", "It's hidden from Pulse (you can undo). ${sourceLabel(s.source)} keeps its copy: only the app that recorded it can delete it from Health Connect.",
        "Delete", { onHide(); onBack() }, { deleting = false })
}
