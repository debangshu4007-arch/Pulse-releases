package com.deb.pulse.ui.train

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.train.Exercise
import com.deb.pulse.train.ExerciseRecords
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.Plates
import com.deb.pulse.train.Records
import com.deb.pulse.train.RoutineEditor
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.TrainMath
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutExercise
import com.deb.pulse.train.WorkoutOps
import com.deb.pulse.train.data.RestTimer
import com.deb.pulse.train.data.WorkoutService
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.WorkoutActions
import com.deb.pulse.ui.components.Tile
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.screens.PillButton
import com.deb.pulse.ui.fx.glass
import com.deb.pulse.ui.fx.glowPath
import com.deb.pulse.ui.fx.moveSpec
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.DialogAction
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseDialog
import com.deb.pulse.ui.theme.PulseDialogCard
import com.deb.pulse.ui.theme.PulseMenu
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace

@Composable
fun LiveWorkoutScreen(
    vm: WorkoutActions, w: Workout, library: List<Exercise>, history: List<Workout>, showRpe: Boolean,
    onMinimize: () -> Unit, onOpenExercise: (String) -> Unit, units: UnitSystem = UnitSystem.METRIC,
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val h = rememberHaptics()
    val now = rememberNow()
    var picking by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf(false) }
    var finishing by remember { mutableStateOf(false) }
    var discarding by remember { mutableStateOf(false) }
    var plates by remember { mutableStateOf<Double?>(null) }
    var restEdit by remember { mutableStateOf<WorkoutExercise?>(null) }
    // v1.2 (roadmap/v1.2/hevy.md): keypad focus + buffer, note editor, swap today / for good, safer swaps
    var focus by remember { mutableStateOf<KeyFocus?>(null) }
    var buf by remember { mutableStateOf(com.deb.pulse.train.Keypad.Buffer("")) }
    var noteFor by remember { mutableStateOf<String?>(null) }
    var pendingSwap by remember { mutableStateOf<Pair<String, String>?>(null) }
    var saferFor by remember { mutableStateOf<String?>(null) }
    val prefs by com.deb.pulse.train.Pinboard.prefs.collectAsState()
    val injuries by com.deb.pulse.train.Pinboard.injuries.collectAsState()
    val routine = vm.routine(w.routineId)
    /** A swap in a workout from a routine that still holds the slot asks "Just today / Update routine". */
    fun swap(uid: String, id: String) {
        val e = w.exercises.firstOrNull { it.uid == uid } ?: return
        val r = routine
        if (r != null && RoutineEditor.swapForGood(r, e.slot, e.exerciseId, id, 0L) != null) pendingSwap = uid to id else vm.swapExercise(uid, id)
    }
    val rest by RestTimer.state.collectAsState()
    val restDone by RestTimer.finished.collectAsState()
    LaunchedEffect(restDone) { if (restDone > 0 && !WorkoutService.running) h.confirm() }
    LaunchedEffect(Unit) { vm.ensureService() }
    // v1.0: "End" on the Train card opens the live screen straight on the Finish sheet.
    LaunchedEffect(Unit) { if (LiveWorkoutRequests.openFinish) { LiveWorkoutRequests.openFinish = false; finishing = true } }

    if (picking != null) {
        val swap = picking!!.startsWith("swap:")
        BackHandler { picking = null }
        ExercisePicker(
            library, if (swap) "Swap exercise" else "Add exercises", multi = !swap, onBack = { picking = null },
            onPick = { ids -> if (swap) swap(picking!!.removePrefix("swap:"), ids.first()) else vm.addExercises(ids); picking = null },
            onCreate = { n, p, s, e, t, cb -> vm.saveCustomExercise(n, p, s, e, t, cb) },
            recent = history.flatMap { wk -> wk.exercises.map { it.exerciseId } }.distinct(),
        )
        return
    }
    BackHandler { onMinimize() }
    BackHandler(enabled = focus != null) { focus = null } // v1.2: Back closes the keypad first

    val typeOf: (String) -> ExerciseType = { vm.typeOf(it) }
    val volume = TrainMath.workoutVolume(w, typeOf)
    val setsDone = TrainMath.completedSets(w)
    val ids = w.exercises.map { it.supersetId }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(tk.surface.page).imePadding()) {
        // review #2: protect the status bar once the list scrolls under it (the hero is not scrolled)
        // v0.5 hero: lime atmosphere, huge thin elapsed clock, glass stat chips
        com.deb.pulse.ui.fx.AtmosHero(tk.atmos.trainHero, Modifier.fillMaxWidth(), sky = tk.atmos.sky.train, energy = 1.1f) {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = PulseSpace.edge).padding(bottom = 16.dp)) {
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    com.deb.pulse.ui.fx.BackPill("Activities", onClick = onMinimize)
                    Spacer(Modifier.weight(1f))
                    // v1.0: Rename and Discard live in the overflow next to Finish, so ending is always one tap away.
                    TrainMenu("Workout menu", WorkoutMenuItems.items(onRename = { renaming = true }, onDiscard = { discarding = true }), glassButton = true)
                    RowGap()
                    com.deb.pulse.ui.fx.GradientPill("Finish", tk.atmos.train, Modifier.width(104.dp).heightIn(min = 48.dp), height = 44.dp, upper = false) { finishing = true }
                }
                Gap(12.dp)
                Eyebrow("Live workout · ${w.name}", tk.text.primary)
                Text(Fmt.clock(now - w.startedAt), style = ty.display, maxLines = 1)
                Row(horizontalArrangement = HSpace) {
                    // v1.1: a timed session (tennis, a run) has no volume: show its distance (or nothing) instead of "0 kg"
                    if (com.deb.pulse.train.TimedWorkout.isTimed(w, typeOf)) com.deb.pulse.train.TimedWorkout.distanceKm(w)?.let { km ->
                        LiveStat("Distance", TrainMath.kg(TrainMath.round1(km)), "km", Modifier.weight(1f))
                    } else LiveStat("Volume", Fmt.volume(TrainMath.displayVolume(volume, units)), TrainMath.weightUnit(units), Modifier.weight(1f))
                    LiveStat("Sets", "$setsDone", "done", Modifier.weight(1f))
                    LiveStat("Exercises", "${w.exercises.size}", "", Modifier.weight(1f))
                }
                // v1.1 data: paired chest strap's live heart rate (nothing when none is connected)
                com.deb.pulse.ui.sources.LiveStrapLine()
            }
        }
        Column(Modifier.padding(horizontal = PulseSpace.edge)) { rest?.let { r -> Gap(8.dp); RestCard(r, now); Gap(4.dp) } }
        LazyColumn(Modifier.weight(1f).padding(horizontal = PulseSpace.edge)) {
            item { Gap(12.dp) }
            itemsIndexed(w.exercises, key = { _, e -> e.uid }) { i, e ->
                val ex = vm.exercise(e.exerciseId)
                ExerciseCard(
                    vm, w, e, i, history, showRpe, supersetColor(e.supersetId, ids),
                    linkedToNext = e.supersetId != null && w.exercises.getOrNull(i + 1)?.supersetId == e.supersetId,
                    onOpen = { onOpenExercise(e.exerciseId) }, onSwap = { focus = null; picking = "swap:${e.uid}" },
                    onPlates = { plates = it }, onRest = { restEdit = e },
                    focus = focus?.takeIf { it.uid == e.uid }, buffer = buf.text,
                    onFocus = { si, f, v -> focus = KeyFocus(e.uid, si, f); buf = com.deb.pulse.train.Keypad.start(v, f.keyField) },
                    exerciseNote = prefs[e.exerciseId]?.note.orEmpty(), routineNote = com.deb.pulse.train.Notes.routineNote(routine, e), routineName = routine?.name,
                    lastNote = remember(e.exerciseId, history.size) { com.deb.pulse.train.Notes.lastWorkoutNote(history, e.exerciseId, w.startedAt, w.id) },
                    onNote = { focus = null; noteFor = e.uid },
                    flags = ex?.let { remember(ex.id, injuries) { com.deb.pulse.train.InjuryMap.flagged(ex, injuries) } } ?: emptyList(),
                    onSafer = { focus = null; saferFor = e.uid },
                    units = units,
                )
                Gap(PulseSpace.cardGap)
            }
            item {
                PulseButton("Add exercise", { picking = "add" }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
                Gap()
                TextInput(w.notes, { n -> vm.edit { x, t -> x.copy(notes = n, updatedAt = t) } }, "Workout notes", singleLine = false)
                Gap()
                Row(horizontalArrangement = HSpace) {
                    SmallButton(if (showRpe) "Hide RPE" else "Show RPE", tk.text.primary, Modifier.weight(1f)) { vm.setShowRpe(!showRpe) }
                    SmallButton("Plate calculator", tk.text.primary, Modifier.weight(1f)) { plates = 60.0 }
                }
                Spacer(Modifier.height(72.dp).navigationBarsPadding())
            }
        }
        // v1.2: the workout keypad slides up under the list (the list shrinks, so the active row stays in view)
        val kf = focus
        val ke = kf?.let { f -> w.exercises.firstOrNull { it.uid == f.uid } }
        if (kf != null && (ke == null || kf.set !in ke.sets.indices)) LaunchedEffect(kf) { focus = null }
        // keeps the last content while the panel slides away
        val shown = remember { arrayOfNulls<Triple<KeyFocus, WorkoutExercise, ExerciseType>>(1) }
        if (kf != null && ke != null && kf.set in ke.sets.indices) shown[0] = Triple(kf, ke, vm.typeOf(ke.exerciseId))
        SlideUpPanel(kf != null && ke != null) {
            shown[0]?.let { (f, e, type) -> LiveKeypad(vm, w, f, e, type, showRpe, buf, { buf = it }, { focus = it }, units) }
        }
    }

    // v1.0: the Finish sheet is drawn in the screen's own tree (a glass sheet, not a stock dialog window).
    noteFor?.let { uid ->
        val e = w.exercises.firstOrNull { it.uid == uid }
        if (e == null) LaunchedEffect(uid) { noteFor = null } else {
            BackHandler { noteFor = null }
            val hasSlot = routine != null && routine.exercises.any { it.uid == e.slot && it.exerciseId == e.exerciseId }
            val scopes = com.deb.pulse.train.Notes.scopes(inWorkout = true, hasRoutineSlot = hasSlot)
            val last = com.deb.pulse.train.Notes.lastWorkoutNote(history, e.exerciseId, w.startedAt, w.id)
            NoteEditorSheet(vm.name(e.exerciseId), routine?.name, scopes, com.deb.pulse.train.Notes.Scope.WORKOUT,
                mapOf(com.deb.pulse.train.Notes.Scope.EXERCISE to prefs[e.exerciseId]?.note.orEmpty(),
                    com.deb.pulse.train.Notes.Scope.ROUTINE to com.deb.pulse.train.Notes.routineNote(routine, e),
                    com.deb.pulse.train.Notes.Scope.WORKOUT to e.note),
                last,
                onSave = { changed ->
                    val t = System.currentTimeMillis()
                    changed.forEach { (sc, text) ->
                        when (sc) {
                            com.deb.pulse.train.Notes.Scope.EXERCISE -> com.deb.pulse.train.Pinboard.setNote(e.exerciseId, text, t)
                            com.deb.pulse.train.Notes.Scope.ROUTINE -> if (routine != null && e.slot != null) vm.setRoutineNote(routine.id, e.slot, text)
                            com.deb.pulse.train.Notes.Scope.WORKOUT -> vm.edit { x, n -> WorkoutOps.setExerciseNote(x, e.uid, com.deb.pulse.train.Notes.clean(text), n) }
                        }
                    }
                }, onDismiss = { noteFor = null })
        }
    }
    pendingSwap?.let { (uid, id) ->
        val e = w.exercises.firstOrNull { it.uid == uid }
        if (e == null || routine == null) LaunchedEffect(uid) { pendingSwap = null } else {
            BackHandler { pendingSwap = null }
            SwapChoiceSheet(vm.name(e.exerciseId), vm.name(id), routine.name,
                onToday = { vm.swapExercise(uid, id); pendingSwap = null }, onForGood = { vm.swapForGood(uid, id); pendingSwap = null }, onCancel = { pendingSwap = null })
        }
    }
    saferFor?.let { uid ->
        val e = w.exercises.firstOrNull { it.uid == uid }
        val ex = e?.let { vm.exercise(it.exerciseId) }
        if (e == null || ex == null) LaunchedEffect(uid) { saferFor = null } else {
            BackHandler { saferFor = null }
            val flags = com.deb.pulse.train.InjuryMap.flagged(ex, injuries)
            SaferSwapSheet(ex, flags, remember(ex.id, injuries, library.size) { com.deb.pulse.train.InjuryMap.saferSwaps(ex, library, injuries) },
                onPick = { alt -> saferFor = null; swap(uid, alt.id) }, onDismiss = { saferFor = null })
        }
    }
    if (finishing) {
        BackHandler { finishing = false }
        FinishSheet(WorkoutOps.finishPlan(w, typeOf), onFinish = { finishing = false; vm.finishWorkout() },
            onDiscard = { finishing = false; discarding = true }, onDismiss = { finishing = false },
            onTickAll = { finishing = false; vm.edit { x, t -> WorkoutOps.tickFilled(x, t, typeOf) }; vm.finishWorkout() })
    }
    }

    if (renaming) Prompt("Workout name", w.name, "Save", { n -> if (n.isNotBlank()) vm.edit { x, t -> x.copy(name = n, updatedAt = t) } }) { renaming = false }
    if (discarding) Confirm("Discard workout?", "Everything logged in this workout is deleted.", "Discard", { vm.discard(); onMinimize() }, { discarding = false })
    plates?.let { PlateDialog(it) { plates = null } }
    restEdit?.let { e ->
        RestDialog(e.restSec, { sec -> vm.edit { x, t -> WorkoutOps.setRest(x, e.uid, sec, t) } }) { restEdit = null }
    }
}

/** v1.0: one-shot request from the Train card's "End": the next live screen opens on the Finish sheet. */
object LiveWorkoutRequests {
    @Volatile var openFinish = false
}

/** Glass overflow next to Finish (review #4): Rename, then Discard workout (destructive, after a divider). */
object WorkoutMenuItems {
    fun items(onRename: () -> Unit, onDiscard: () -> Unit) = listOf(menuItem("Rename", onClick = onRename), menuItem("Discard workout", destructive = true, onClick = onDiscard))
}

/** Finish sheet copy (pure, unit-tested): title, lines, and whether Finish is possible at all.
 *  v1.3.2 (Deb 1 Nov): "Nothing to save yet" read like an error; the sheet now says no set is ticked and that
 *  ticking a set's check is what saves it, and offers to tick the sets that already show numbers. */
object FinishCopy {
    const val NOTHING_TITLE = "No sets ticked yet"
    fun sets(n: Int) = if (n == 1) "1 set" else "$n sets"
    fun title(p: WorkoutOps.FinishPlan) = if (p.nothing) NOTHING_TITLE else "Finish workout?"
    fun lines(p: WorkoutOps.FinishPlan): List<String> = when {
        p.nothing && p.suggested > 0 -> listOf(
            "Pulse saves a set when you tick its ✓ (or type your own numbers in).",
            "${if (p.suggested == 1) "1 set shows numbers" else "${p.suggested} sets show numbers"} but ${if (p.suggested == 1) "isn't" else "aren't"} ticked. Tick ${if (p.suggested == 1) "it" else "them all"} and finish, or keep going.",
        )
        p.nothing -> listOf(
            "Pulse saves a set when you tick its ✓ (or type your own numbers in). Nothing in this workout is ticked yet.",
            "Keep going and tick each set as you finish it, or discard this workout.",
        )
        else -> buildList {
            add("${sets(p.saved)} will be saved.")
            if (p.filled > 0) add("${if (p.filled == 1) "1 filled set" else "${p.filled} filled sets"} not ticked will be saved too.")
            if (p.suggested > 0) add("${if (p.suggested == 1) "1 unticked set" else "${p.suggested} unticked sets"} with suggested numbers will be left out.")
            if (p.empty > 0) add("${if (p.empty == 1) "1 empty set" else "${p.empty} empty sets"} will be dropped.")
        }
    }
    fun tickAll(n: Int) = if (n == 1) "Tick it & finish" else "Tick all $n & finish"
}

/** The Finish sheet's buttons (pure, unit-tested): something to save = Cancel / Finish; nothing ticked but sets show
 *  numbers = Keep going / Tick all N & finish (Discard stays reachable as a text action, see [FinishSheet]);
 *  nothing at all = Keep going / Discard workout. */
object FinishActions {
    fun of(plan: WorkoutOps.FinishPlan, onFinish: () -> Unit, onDiscard: () -> Unit, onDismiss: () -> Unit, onTickAll: (() -> Unit)? = null): Pair<DialogAction, DialogAction> = when {
        plan.nothing && plan.suggested > 0 && onTickAll != null ->
            DialogAction(FinishCopy.tickAll(plan.suggested), onTickAll) to DialogAction("Keep going", onDismiss, ButtonKind.Secondary)
        plan.nothing -> DialogAction("Discard workout", onDiscard, ButtonKind.Destructive) to DialogAction("Keep going", onDismiss, ButtonKind.Secondary)
        else -> DialogAction("Finish", onFinish) to DialogAction(TrainDialogs.CANCEL, onDismiss, ButtonKind.Secondary)
    }
    /** True when the sheet also needs a separate "Discard workout" text action (the tick-all variant). */
    fun extraDiscard(plan: WorkoutOps.FinishPlan, onTickAll: (() -> Unit)?) = plan.nothing && plan.suggested > 0 && onTickAll != null
}

/**
 * v1.0 Finish sheet: an in-screen sheet (drawn in the live screen's own tree, not a dialog window) over the
 * `surface.scrim`, using the shared PulseDialogCard (28 dp, sheet surface + hairline, 24 dp padding, 20 sp title,
 * 14/20 lines in secondary text, right-aligned 44 dp buttons). It never dead-ends: with nothing to save it offers
 * Keep going / Discard workout (or Tick all & finish, with Discard as a text action).
 */
@Composable
fun FinishSheet(plan: WorkoutOps.FinishPlan, onFinish: () -> Unit, onDiscard: () -> Unit, onDismiss: () -> Unit, onTickAll: (() -> Unit)? = null) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val (ok, cancel) = FinishActions.of(plan, onFinish, onDiscard, onDismiss, onTickAll)
    Box(
        Modifier.fillMaxSize().background(tk.surface.scrim.let { if (it.alpha < 0.5f) it.copy(alpha = 0.6f) else it })
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        PulseDialogCard(FinishCopy.title(plan), ok,
            Modifier.padding(horizontal = 24.dp).clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {},
            dismiss = cancel, a = tk.atmos.train) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                FinishCopy.lines(plan).forEachIndexed { i, l ->
                    Text(l, style = ty.body.copy(color = if (i == 0) tk.text.primary else tk.text.secondary))
                }
            }
            if (FinishActions.extraDiscard(plan, onTickAll)) {
                Text("Discard workout", style = ty.body.copy(color = tk.readable(tk.status.error)),
                    modifier = Modifier.heightIn(min = 44.dp).clickable(onClick = onDiscard).wrapContentHeight(Alignment.CenterVertically).padding(end = 8.dp))
            }
        }
    }
}

@Composable
private fun LiveStat(label: String, value: String, unit: String, modifier: Modifier) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    Box(modifier.glass(PulseShapes.m, fill = 0.07f).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Column {
            Text(label, style = ty.labelM.copy(color = tk.text.secondary, letterSpacing = 0.1.sp), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, style = ty.num.copy(fontSize = ty.num.fontSize * 0.78f), maxLines = 1)
                if (unit.isNotEmpty()) Text(" $unit", style = ty.unit, modifier = Modifier.padding(bottom = 3.dp), maxLines = 1)
            }
        }
    }
}

/**
 * v0.5 rest timer: a gradient ring drains with a soft glow, a pendulum swings beside the thin countdown, and the
 * card's inner glow pulses faster in the last 5 s.
 */
@Composable
fun RestCard(r: RestTimer.State, now: Long) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val left = (r.endAt - now).coerceAtLeast(0)
    LaunchedEffect(left) { if (left == 0L && !WorkoutService.running) RestTimer.complete() }
    val frac = forced((left / 1000f) / r.totalSec.coerceAtLeast(1), stiffness = 120f, damping = 1f)
    val t = com.deb.pulse.ui.fx.fxTime()
    val a = tk.atmos.rest
    val trackC = tk.glass.line(0.14f)
    com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth(), a = a, glow = if (left < 5_000) 0.35f else 0.25f, padding = PulseSpace.cardPad) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(86.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().graphicsLayer()) {
                    val sw = 6.dp.toPx()
                    val inset = sw / 2 + 4.dp.toPx()
                    val sz = Size(size.width - 2 * inset, size.height - 2 * inset)
                    val tl = androidx.compose.ui.geometry.Offset(inset, inset)
                    drawArc(trackC, 0f, 360f, false, tl, sz, style = Stroke(sw))
                    val sweep = 360f * frac
                    val path = androidx.compose.ui.graphics.Path().apply { addArc(androidx.compose.ui.geometry.Rect(tl, sz), -90f, sweep) }
                    glowPath(path, a.glow, sw * 1.4f, sw * 1.8f, alpha = 0.7f)
                    drawArc(androidx.compose.ui.graphics.Brush.sweepGradient(listOf(a.mid, a.hi, a.hi, a.mid)), -90f, sweep, false, tl, sz, style = Stroke(sw, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                    // leading dot breathing
                    val ang = Math.toRadians((-90f + sweep).toDouble())
                    val rr = sz.width / 2
                    val c = center + androidx.compose.ui.geometry.Offset((kotlin.math.cos(ang) * rr).toFloat(), (kotlin.math.sin(ang) * rr).toFloat())
                    if (frac > 0.01f) drawCircle(a.hi, sw * (0.62f + 0.12f * kotlin.math.sin(t.value * 6f)), c)
                }
                com.deb.pulse.ui.fx.Pendulum(color = a.hi, size = 30.dp)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Eyebrow("Rest · ${r.label}", a.hi)
                Text(Fmt.clock(left + 999), style = ty.hero.copy(color = tk.text.primary), maxLines = 1)
                Row(horizontalArrangement = HSpace) {
                    SmallButton("−15 s", tk.text.primary) { RestTimer.adjust(-15) }
                    SmallButton("+15 s", tk.text.primary) { RestTimer.adjust(15) }
                    SmallButton("Skip", tk.text.primary) { RestTimer.skip() }
                }
            }
        }
    }
}

@Composable
private fun ExerciseCard(
    vm: WorkoutActions, w: Workout, e: WorkoutExercise, index: Int, history: List<Workout>, showRpe: Boolean, ssColor: Color?, linkedToNext: Boolean,
    onOpen: () -> Unit, onSwap: () -> Unit, onPlates: (Double) -> Unit, onRest: () -> Unit,
    focus: KeyFocus? = null, buffer: String = "", onFocus: (Int, SetField, Double?) -> Unit = { _, _, _ -> },
    exerciseNote: String = "", routineNote: String = "", routineName: String? = null, lastNote: String = "", onNote: () -> Unit = {},
    flags: List<com.deb.pulse.train.Injury> = emptyList(), onSafer: () -> Unit = {},
    units: UnitSystem = UnitSystem.METRIC,
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val type = vm.typeOf(e.exerciseId)
    val ex = vm.exercise(e.exerciseId)
    val prev = remember(e.exerciseId, history.size) { vm.previous(e.exerciseId) }
    val rec = remember(e.exerciseId, history.size) { Records.records(history, e.exerciseId, type, before = w.startedAt, excludeId = w.id) }
        fun t() = System.currentTimeMillis()
    Row(Modifier.height(IntrinsicSize.Min)) {
        if (ssColor != null) Box(Modifier.width(4.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(ssColor))
        com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth().padding(start = if (ssColor != null) 6.dp else 0.dp), a = tk.atmos.train,
            glow = 0.12f + 0.2f * (e.sets.count { it.done }.toFloat() / e.sets.size.coerceAtLeast(1)), padding = PulseSpace.cardPad) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // v0.5: large looping movement animation (ref 4 scanline figure)
                    if (ex != null) Box(Modifier.size(92.dp).clip(PulseShapes.m).background(tk.surface.media).clickable(onClick = onOpen)) {
                        com.deb.pulse.ui.fx.ExerciseFigure(remember(ex.id) { ex.moveSpec() }, Modifier.fillMaxSize(), large = true)
                    }
                    Column(Modifier.weight(1f).padding(start = 12.dp).clickable(onClick = onOpen)) {
                        if (ssColor != null) Eyebrow("Superset", ssColor)
                        Text(vm.name(e.exerciseId), style = ty.title.copy(fontSize = 16.sp, lineHeight = 22.sp), maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text("Rest ${Fmt.rest(e.restSec)}" + (ex?.let { " · ${it.primary}" } ?: ""), style = ty.small, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        CautionMark(flags, onClick = onSafer)
                        Gap(if (flags.isEmpty()) 8.dp else 4.dp)
                        com.deb.pulse.ui.fx.StripeBar(e.sets.count { it.done }.toFloat() / e.sets.size.coerceAtLeast(1), tk.atmos.train,
                            label = "${e.sets.count { it.done }}/${e.sets.size} sets", height = 20.dp)
                    }
                    // v1.2: right rail: overflow on top, the note button under it (keeps the name column wide)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    TrainMenu("Exercise menu", buildList {
                        add(menuItem("Rest timer…") { onRest() })
                        add(menuItem("Swap exercise") { onSwap() })
                        if (index > 0) add(menuItem("Move up") { vm.edit { x, n -> WorkoutOps.move(x, index, index - 1, n) } })
                        if (index < w.exercises.lastIndex) add(menuItem("Move down") { vm.edit { x, n -> WorkoutOps.move(x, index, index + 1, n) } })
                        if (index < w.exercises.lastIndex && !linkedToNext) add(menuItem("Superset with next") {
                            vm.edit { x, n ->
                                val id = x.exercises[index].supersetId ?: x.exercises[index + 1].supersetId ?: com.deb.pulse.train.Ids.new("s_")
                                x.copy(exercises = x.exercises.mapIndexed { i, it -> if (i == index || i == index + 1) it.copy(supersetId = id) else it }, updatedAt = n)
                            }
                        })
                        if (e.supersetId != null) add(menuItem("Remove from superset") {
                            vm.edit { x, n -> x.copy(exercises = RoutineEditor.cleanSupersetsGeneric(x.exercises.map { if (it.uid == e.uid) it.copy(supersetId = null) else it }, { it.supersetId }) { it.copy(supersetId = null) }, updatedAt = n) }
                        })
                        if (ex?.equipment == "Barbell" || ex?.equipment == "Smith Machine") add(menuItem("Plate calculator") {
                            onPlates(e.sets.lastOrNull { it.kg != null }?.kg ?: prev.lastOrNull()?.kg ?: 60.0)
                        })
                        add(menuItem("History & records") { onOpen() })
                        add(menuItem("Remove exercise", destructive = true) { vm.edit { x, n -> WorkoutOps.removeExercise(x, e.uid, n) } })
                    })
                    NoteButton(exerciseNote.isNotBlank() || routineNote.isNotBlank() || e.note.isNotBlank(), onClick = onNote)
                    }
                }
                // v1.2: pinned exercise / routine notes, this workout's note (swipe to delete) or last time's, faint
                PinnedNotes(exerciseNote, routineNote, routineName, e.note, lastNote, Modifier.padding(top = 12.dp),
                    onDeleteWorkoutNote = { vm.edit { x, tt -> WorkoutOps.setExerciseNote(x, e.uid, "", tt) } }, onOpen = onNote)
                Gap(12.dp)
                HeaderRow(type, showRpe, units)
                var normal = 0
                e.sets.forEachIndexed { si, s ->
                    if (s.kind != SetKind.WARMUP) normal++
                    SetRow(vm, e, si, s, if (s.kind == SetKind.NORMAL) "$normal" else s.kind.short, type, prev.getOrNull(si), rec, showRpe,
                        focus?.takeIf { it.set == si }?.field, buffer, units = units) { f, v -> onFocus(si, f, v) }
                }
                Gap(8.dp)
                SmallButton("Add set", tk.text.primary, Modifier.fillMaxWidth()) { vm.edit { x, n -> WorkoutOps.addSet(x, e.uid, n) } }
            }
        }
    }
}

private val COL_SET = 40.dp
private val COL_CHECK = 48.dp
/** v1.2 fix: the done tick's size. */
private val TICK = COL_CHECK - 2.dp
/**
 * v1.2 fix (Deb's screenshot 31 Oct): the set row's tinted, clipped background had no horizontal inset, so the set
 * chip sat on its left edge and the done tick on its right edge, both cut by the row's rounded corners. The row now
 * insets its content by ROW_INSET on all four sides of the tick (3 dp vertical padding + (CELL − TICK) / 2 = 4 dp);
 * the header row uses the same horizontal inset so the column heads stay over their cells.
 */
private val ROW_INSET = 4.dp

/** Set-number menu (review #3: PulseMenu): the four set types, then Delete set (destructive, last). */
object SetKindMenu {
    val labels = listOf(SetKind.WARMUP to "Warm-up (W)", SetKind.NORMAL to "Normal", SetKind.DROP to "Drop set (D)", SetKind.FAILURE to "Failure (F)")
    fun items(onKind: (SetKind) -> Unit, onDelete: () -> Unit) = labels.map { (k, n) -> menuItem(n) { onKind(k) } } + menuItem("Delete set", destructive = true, onClick = onDelete)
}

/** v1.0 (review #4): column heads 12 sp, sentence case, secondary white. */
object SetColumns {
    fun heads(type: ExerciseType, showRpe: Boolean, units: UnitSystem = UnitSystem.METRIC): List<String> = buildList {
        val u = TrainMath.weightUnit(units)
        add("Set"); add("Previous")
        when (type) {
            ExerciseType.DURATION -> add("Sec")
            ExerciseType.DISTANCE -> { add("km"); add("Min") }
            else -> { add(when (type) { ExerciseType.ASSISTED -> "−$u"; ExerciseType.BODYWEIGHT_REPS -> "+$u"; else -> u }); add("Reps") }
        }
        if (showRpe) add("RPE")
    }
    val CELL = 48.dp
    /** v1.2.1: the "Previous" head shortens to "Prev" when its measured width ([fullPx]) is wider than its column. */
    fun previousHead(head: String, fullPx: Int, availablePx: Int): String =
        if (head == "Previous" && fullPx > availablePx) "Prev" else head
}

@Composable
private fun HeaderRow(type: ExerciseType, showRpe: Boolean, units: UnitSystem = UnitSystem.METRIC) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val st = ty.labelM.copy(fontSize = 12.sp, letterSpacing = 0.1.sp, color = tk.text.secondary)
    val h = SetColumns.heads(type, showRpe, units)
    Row(Modifier.fillMaxWidth().padding(bottom = 2.dp).padding(horizontal = ROW_INSET), verticalAlignment = Alignment.CenterVertically) {
        Text(h[0], style = st, modifier = Modifier.width(COL_SET), maxLines = 1, softWrap = false)
        // v1.2.1: "Previous" never clips. It ellipsizes, and when the column is too narrow for the whole word
        // (e.g. 360 dp wide, font scale 1.3, RPE column on) it reads "Prev".
        // Plain Layout, not BoxWithConstraints: the card measures this row intrinsically (SubcomposeLayout can't).
        androidx.compose.ui.layout.Layout(content = {
            Text(h[1], style = st, maxLines = 1, softWrap = false)
            Text(SetColumns.previousHead(h[1], 1, 0), style = st, maxLines = 1, softWrap = false,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }, modifier = Modifier.weight(1.3f)) { ms, c ->
            val whole = ms[0].measure(c.copy(minWidth = 0, maxWidth = androidx.compose.ui.unit.Constraints.Infinity))
            val avail = if (c.hasBoundedWidth) c.maxWidth else whole.width
            val p = if (SetColumns.previousHead(h[1], whole.width, avail) == h[1]) whole else ms[1].measure(c.copy(minWidth = 0))
            layout(p.width.coerceIn(c.minWidth, c.maxWidth), p.height.coerceIn(c.minHeight, c.maxHeight)) { p.placeRelative(0, 0) }
        }
        val fields = h.drop(2).let { if (showRpe) it.dropLast(1) else it }
        // value heads sit centred over their 48 dp cells (the cells carry 6 dp end padding)
        fields.forEach { Text(it, style = st.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), modifier = Modifier.weight(1f).padding(end = 6.dp), maxLines = 1, softWrap = false) }
        if (showRpe) Text("RPE", style = st.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center), modifier = Modifier.width(48.dp), maxLines = 1, softWrap = false)
        Spacer(Modifier.width(TICK))
    }
}

@Composable
private fun SetRow(
    vm: WorkoutActions, e: WorkoutExercise, si: Int, s: LoggedSet, label: String, type: ExerciseType, prev: LoggedSet?, rec: ExerciseRecords, showRpe: Boolean,
    focused: SetField? = null, buffer: String = "", units: UnitSystem = UnitSystem.METRIC, onFocus: (SetField, Double?) -> Unit = { _, _ -> },
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val h = rememberHaptics()
    var kindMenu by remember { mutableStateOf(false) }
    var ruler by remember { mutableStateOf<SetField?>(null) }
    val tint = forcedTween(if (s.done) 1f else 0f, 240)
    val pop = forced(if (s.done) 1f else 0f, stiffness = 500f, damping = 0.45f)
    fun up(f: (LoggedSet) -> LoggedSet) = vm.edit { x, n -> WorkoutOps.updateSet(x, e.uid, si, n, f) }
    /** A value the user chose (ruler / PREVIOUS cell): the set then counts on Finish even if it isn't ticked. */
    fun enter(f: (LoggedSet) -> LoggedSet) = vm.edit { x, n -> WorkoutOps.enterSet(x, e.uid, si, n, f) }
    val isPr = s.done && s.kind != SetKind.WARMUP && rec.sessions > 0 && (
        ((s.kg ?: 0.0) > 0 && rec.heaviest != null && (s.kg ?: 0.0) > rec.heaviest + 1e-9) ||
            (TrainMath.e1rm(s.kg, s.reps)?.let { v -> rec.e1rm != null && v > rec.e1rm + 1e-9 } == true))
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(PulseShapes.s)
            .background(mix(Color.Transparent, tk.metric.train.copy(alpha = 0.13f), tint))
            .padding(horizontal = ROW_INSET, vertical = ROW_INSET - (SetColumns.CELL - TICK) / 2),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(COL_SET)) {
            Box(
                Modifier.size(width = COL_SET, height = 48.dp).clickable { h.tick(); kindMenu = true }.semantics { contentDescription = "Set type" },
                contentAlignment = Alignment.CenterStart,
            ) {
                Box(Modifier.size(32.dp).clip(PulseShapes.xs).background(tk.glass.fill(0.07f)), contentAlignment = Alignment.Center) {
                    Text(label, style = ty.mid.copy(color = kindColor(s.kind), fontSize = 15.sp), maxLines = 1, softWrap = false)
                }
            }
            PulseMenu(kindMenu, { kindMenu = false }, SetKindMenu.items({ k -> up { it.copy(kind = k) } }) { vm.edit { x, n -> WorkoutOps.removeSet(x, e.uid, si, n) } })
        }
        Row(Modifier.weight(1.3f).clickable(enabled = prev != null) {
            h.tick(); enter { it.copy(kg = prev?.kg ?: it.kg, reps = prev?.reps ?: it.reps, sec = prev?.sec ?: it.sec, km = prev?.km ?: it.km) }
        }, verticalAlignment = Alignment.CenterVertically) {
            Text(TrainMath.formatSet(prev, type, units), style = ty.small.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
            if (isPr) Box(Modifier.padding(start = 4.dp), contentAlignment = Alignment.Center) {
                Badge("PR", tk.hue.yellow)
                com.deb.pulse.ui.fx.Sparks(s.doneAt, Modifier.size(40.dp), count = 16)
            }
        }
        // v1.2: tap = workout keypad, long press = the liquid ruler (kept for drag-to-pick)
        SetField.forType(type).forEach { f ->
            RulerCell(f, f.displayGet(s, units), prev?.let { f.displayGet(it, units) }, s.done, Modifier.weight(1f).padding(end = 6.dp),
                focused = focused == f, buffer = buffer, description = "${f.displayLabel(units)}, set $label", onLong = { h.tick(); ruler = f }) { h.tick(); onFocus(f, f.displayGet(s, units)) }
        }
        if (showRpe) RpeCellRow(s.rpe, s.done, Modifier.padding(end = 6.dp)) { h.tick(); SetField.forType(type).first().let { f -> onFocus(f, f.displayGet(s, units)) } }
        Box(
            Modifier.size(TICK).graphicsLayer { val sc = 1f + 0.18f * pop * (1f - pop) * 4f; scaleX = sc; scaleY = sc }
                .clip(PulseShapes.s).background(mix(tk.glass.fill(0.07f), tk.metric.train, tint))
                .semantics { contentDescription = "Complete set" }
                .clickable {
                    val done = vm.toggleSet(e.uid, si, prev)
                    if (done) h.confirm() else h.tick()
                },
            contentAlignment = Alignment.Center,
        ) { com.deb.pulse.ui.fx.CheckBurst(s.done, size = 30.dp) }
    }
    ruler?.let { f ->
        RulerSheet(vm.name(e.exerciseId), "Set $label".trim(), type, s, prev, f, onDismiss = { ruler = null }, units = units) { ns ->
            enter { cur -> SetField.forType(type).fold(cur) { acc, ff -> ff.put(acc, ff.get(ns)) } }
            ruler = null
        }
    }
}

/**
 * Tap-to-edit value cell; grey placeholder = last session, like Hevy. v1.2: tap opens the workout keypad (the cell
 * shows a lit outline and the typed text), long press opens the liquid ruler. A focused cell scrolls itself above the
 * keypad once the panel has slid up.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun RulerCell(
    f: SetField, v: Double?, prev: Double?, done: Boolean, modifier: Modifier, focused: Boolean = false, buffer: String = "",
    description: String = f.label, onLong: (() -> Unit)? = null, onClick: () -> Unit,
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val bring = remember { androidx.compose.foundation.relocation.BringIntoViewRequester() }
    LaunchedEffect(focused) { if (focused) { kotlinx.coroutines.delay(360); runCatching { bring.bringIntoView() } } }
    val lit = forcedTween(if (focused) 1f else 0f, 160)
    val accent = tk.readable(tk.metric.train)
    Box(
        modifier.heightIn(min = SetColumns.CELL).clip(PulseShapes.s)
            .background(if (focused) tk.glass.fill(0.12f) else if (done) Color.Transparent else tk.glass.fill(0.07f))
            .then(if (lit > 0.01f) Modifier.border(1.5.dp, accent.copy(alpha = lit), PulseShapes.s) else Modifier)
            .bringIntoViewRequester(bring)
            .combinedClickable(onLongClick = onLong, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        when {
            focused && buffer.isNotEmpty() -> Text(if (f == SetField.SEC) buffer + " s" else buffer, style = ty.mid.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
            focused -> Text(prev?.let { f.fmt(it) } ?: "0", style = ty.mid.copy(color = tk.text.secondary), maxLines = 1)
            v == null -> Text(prev?.let { f.fmt(it) } ?: if (f == SetField.KG) "0" else "—", style = ty.mid.copy(color = tk.text.secondary), maxLines = 1)
            else -> Text(f.fmt(v), style = ty.mid.copy(color = tk.text.primary), maxLines = 1)
        }
    }
}

/** v1.2: the RPE cell no longer opens the system keyboard; a tap opens the keypad on this set (RPE row on top). */
@Composable
private fun RpeCellRow(rpe: Double?, done: Boolean, modifier: Modifier, onClick: () -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    Box(modifier.width(42.dp).heightIn(min = SetColumns.CELL).clip(PulseShapes.s).background(if (done) Color.Transparent else tk.glass.fill(0.07f))
        .clickable(onClick = onClick).semantics { contentDescription = "RPE" }, contentAlignment = Alignment.Center) {
        Text(rpe?.let { TrainMath.kg(it) } ?: "—", style = ty.mid.copy(color = if (rpe == null) tk.text.secondary else tk.text.primary, fontSize = ty.mid.fontSize * 0.9f), maxLines = 1)
    }
}

/**
 * v1.2: the live workout's keypad wiring. Typing writes the cell as an entered value (it counts on Finish); ±
 * steps from the value or last session's; Next moves kg → reps, then ticks the set (set-tick animation, haptic and
 * rest timer through [WorkoutActions.toggleSet]) and moves to the next set, hiding after the last one.
 */
@Composable
private fun LiveKeypad(
    vm: WorkoutActions, w: Workout, f: KeyFocus, e: WorkoutExercise, type: ExerciseType, showRpe: Boolean,
    buf: com.deb.pulse.train.Keypad.Buffer, setBuf: (com.deb.pulse.train.Keypad.Buffer) -> Unit, setFocus: (KeyFocus?) -> Unit,
    units: UnitSystem = UnitSystem.METRIC,
) {
    val h = rememberHaptics()
    val K = com.deb.pulse.train.Keypad
    val fields = SetField.forType(type)
    val s = e.sets[f.set]
    val prev = remember(e.exerciseId, f.set) { vm.previous(e.exerciseId).getOrNull(f.set) }
    val plate = com.deb.pulse.train.Pinboard.prefs.collectAsState().value[e.exerciseId]?.step ?: K.DEFAULT_STEP
    var normal = 0; var label = ""
    e.sets.forEachIndexed { i, x -> if (x.kind != SetKind.WARMUP) normal++; if (i == f.set) label = if (x.kind == SetKind.NORMAL) "$normal" else x.kind.short }
    fun write(v: Double?) = vm.edit { x, n -> WorkoutOps.enterSet(x, e.uid, f.set, n) { f.field.displayPut(it, v, units) } }
    fun focusOn(si: Int, field: SetField) {
        val ss = e.sets.getOrNull(si) ?: return
        setFocus(KeyFocus(e.uid, si, field)); setBuf(K.start(field.displayGet(ss, units), field.keyField))
    }
    WorkoutKeypad(
        title = "Set $label · ${f.field.displayLabel(units)}", subtitle = vm.name(e.exerciseId), field = f.field.keyField, step = plate,
        lastField = fields.indexOf(f.field) == fields.lastIndex, completes = true, showRpe = showRpe, rpe = s.rpe,
        onKey = { c -> val nb = K.key(buf, c, f.field.keyField); setBuf(nb); write(K.parse(nb.text)) },
        onBackspace = { val nb = K.backspace(buf); setBuf(nb); write(K.parse(nb.text)) },
        onStep = { dir ->
            val v = K.step(f.field.displayGet(s, units), prev?.let { f.field.displayGet(it, units) }, dir * K.stepFor(f.field.keyField, plate), f.field.keyField)
            setBuf(K.start(v, f.field.keyField)); write(v)
        },
        onStepLong = if (f.field == SetField.KG) ({ com.deb.pulse.train.Pinboard.setStep(e.exerciseId, K.nextStep(plate), System.currentTimeMillis()) }) else null,
        onNext = {
            when (val a = K.advance(fields.indexOf(f.field), fields.size)) {
                is com.deb.pulse.train.Keypad.Advance.ToField -> focusOn(f.set, fields[a.index])
                com.deb.pulse.train.Keypad.Advance.CompleteSet -> {
                    if (!s.done) { if (vm.toggleSet(e.uid, f.set, prev)) h.confirm() }
                    val next = K.nextSet(f.set, e.sets.size)
                    if (next == null) setFocus(null) else focusOn(next, fields.first())
                }
            }
        },
        onRpe = { v -> vm.edit { x, n -> WorkoutOps.updateSet(x, e.uid, f.set, n) { it.copy(rpe = K.rpe(it.rpe, v)) } } },
        onHide = { setFocus(null) },
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RestDialog(current: Int, onSet: (Int) -> Unit, onDismiss: () -> Unit) {
    val tk = PulseTheme.tokens
    var sec by remember { mutableStateOf(current) }
    val (ok, cancel) = TrainDialogs.rest({ sec }, onSet, onDismiss)
    PulseDialog("Rest timer", onDismiss, ok, body = "Rest between sets of this exercise.", dismiss = cancel, a = tk.atmos.train) {
        Stepper(Fmt.rest(sec), { sec = (sec - 15).coerceAtLeast(0) }, { sec = (sec + 15).coerceAtMost(900) })
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = HSpace, verticalArrangement = HSpace) {
            listOf(0, 60, 90, 120, 180).forEach { v -> Chip(Fmt.rest(v), sec == v) { sec = v } }
        }
    }
}

/** Plates per side for a barbell target (20 kg bar by default, standard kg plates). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PlateDialog(initial: Double, onDismiss: () -> Unit) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    var target by remember { mutableStateOf(initial) }
    var bar by remember { mutableStateOf(20.0) }
    val r = Plates.perSide(target, bar)
    PulseDialog("Plate calculator", onDismiss, TrainDialogs.plates(onDismiss), a = tk.atmos.train) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Target", style = ty.body.copy(color = tk.text.secondary), modifier = Modifier.weight(1f))
            Stepper(TrainMath.kg(target) + " kg", { target = (target - 2.5).coerceAtLeast(0.0) }, { target += 2.5 })
        }
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = HSpace, verticalArrangement = HSpace) {
            listOf(20.0, 15.0, 10.0).forEach { b -> Chip("${TrainMath.kg(b)} kg bar", bar == b) { bar = b } }
        }
        Eyebrow("Per side")
        if (r.perSide.isEmpty()) Text("Empty bar", style = ty.mid)
        else Row(verticalAlignment = Alignment.CenterVertically) {
            r.perSide.forEach { p ->
                val hgt = (34 + p * 2.2).dp
                Box(Modifier.padding(end = 4.dp).width(if (p >= 10) 16.dp else 12.dp).height(hgt).clip(PulseShapes.xs).background(plateColor(p))
                    .border(1.dp, tk.glass.line(0.16f), PulseShapes.xs))
            }
            Text("  " + r.perSide.joinToString(" + ") { TrainMath.kg(it) } + " kg", style = ty.body, maxLines = 1)
        }
        Text("Loaded ${TrainMath.kg(r.achieved)} kg" + if (r.remainder > 0) " · ${TrainMath.kg(r.remainder)} kg short" else "", style = ty.small)
    }
}

@Composable private fun plateColor(p: Double): Color { val tk = PulseTheme.tokens; return when (p) { 25.0 -> tk.status.error; 20.0 -> tk.hue.blue; 15.0 -> tk.hue.yellow; 10.0 -> tk.metric.train; 5.0 -> tk.text.primary; else -> tk.text.secondary } }
