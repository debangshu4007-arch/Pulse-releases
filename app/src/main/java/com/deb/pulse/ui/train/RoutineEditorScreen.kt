package com.deb.pulse.ui.train

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.train.Exercise
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.Folder
import com.deb.pulse.train.Routine
import com.deb.pulse.train.RoutineEditor
import com.deb.pulse.train.RoutineExercise
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.TrainMath
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.Tile
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.screens.PillButton
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace

/** Superset bar colours: data encodings (one hue per superset group), theme hues. */
@Composable
fun supersetColor(id: String?, all: List<String?>): androidx.compose.ui.graphics.Color? {
    val tk = PulseTheme.tokens
    val supersetColors = listOf(tk.hue.cyan, tk.hue.pink, tk.metric.train, tk.hue.orange, tk.hue.purple)
    if (id == null) return null
    val i = all.filterNotNull().distinct().indexOf(id)
    return supersetColors[(i.coerceAtLeast(0)) % supersetColors.size]
}

@Composable
fun RoutineEditorScreen(
    initial: Routine, folders: List<Folder>, library: List<Exercise>, typeOf: (String) -> ExerciseType, nameOf: (String) -> String,
    onSave: (Routine) -> Unit, onBack: () -> Unit,
    onCreateExercise: (String, String, List<String>, String, ExerciseType, (Exercise) -> Unit) -> Unit,
    units: UnitSystem = UnitSystem.METRIC,
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    var r by remember { mutableStateOf(initial) }
    var picking by remember { mutableStateOf<String?>(null) } // "add" or "swap:<uid>"
    var discard by remember { mutableStateOf(false) }
    // v1.2 (roadmap/v1.2/hevy.md): keypad for targets, pinned notes, injury cautions
    var focus by remember { mutableStateOf<KeyFocus?>(null) }
    var buf by remember { mutableStateOf(com.deb.pulse.train.Keypad.Buffer("")) }
    var noteFor by remember { mutableStateOf<String?>(null) }
    var saferFor by remember { mutableStateOf<String?>(null) }
    val prefs by com.deb.pulse.train.Pinboard.prefs.collectAsState()
    val injuries by com.deb.pulse.train.Pinboard.injuries.collectAsState()
    fun now() = System.currentTimeMillis()
    val changed = r != initial

    BackHandler(enabled = picking == null) { if (changed) discard = true else onBack() }
    BackHandler(enabled = picking == null && focus != null) { focus = null }

    if (picking != null) {
        val swap = picking!!.startsWith("swap:")
        BackHandler { picking = null }
        ExercisePicker(
            library, if (swap) "Replace exercise" else "Add exercises", multi = !swap, onBack = { picking = null },
            onPick = { ids ->
                r = if (swap) RoutineEditor.replaceExercise(r, picking!!.removePrefix("swap:"), ids.first(), now())
                else ids.fold(r) { acc, id -> RoutineEditor.addExercise(acc, id, now()) }
                picking = null
            },
            onCreate = onCreateExercise,
        )
        return
    }

    Box(Modifier.fillMaxSize()) { // v1.2: in-tree sheets overlay the screen
    Column(Modifier.fillMaxSize().background(tk.surface.page).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = PulseSpace.edge)) {
            ScreenHeader(if (initial.exercises.isEmpty() && initial.name == "New routine") "New routine" else "Edit routine", { if (changed) discard = true else onBack() }) {
                SmallButton("Save", tk.metric.train, filled = true, modifier = Modifier.width(96.dp)) { onSave(r.copy(name = r.name.ifBlank { "Routine" })) }
            }
            TextInput(r.name, { r = RoutineEditor.rename(r, it, now()) }, "Routine name", style = ty.mid)
            Gap(8.dp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = HSpace) {
                Chip("No folder", r.folderId == null, tk.text.primary) { r = RoutineEditor.setFolder(r, null, now()) }
                folders.take(4).forEach { f -> Chip(f.name, r.folderId == f.id) { r = RoutineEditor.setFolder(r, f.id, now()) } }
            }
            Gap(8.dp)
            TextInput(r.notes, { r = RoutineEditor.setNotes(r, it, now()) }, "Notes (optional)", singleLine = false)
            Gap()
            val ids = r.exercises.map { it.supersetId }
            r.exercises.forEachIndexed { i, e ->
                val ex = library.firstOrNull { it.id == e.exerciseId }
                RoutineExerciseCard(
                    e, i, r.exercises.size, typeOf(e.exerciseId), nameOf(e.exerciseId), supersetColor(e.supersetId, ids),
                    linkedToNext = e.supersetId != null && r.exercises.getOrNull(i + 1)?.supersetId == e.supersetId,
                    onEdit = { f -> r = f(r) }, onSwap = { focus = null; picking = "swap:${e.uid}" },
                    focus = focus?.takeIf { it.uid == e.uid }, buffer = buf.text,
                    onFocus = { si, f, v -> focus = KeyFocus(e.uid, si, f); buf = com.deb.pulse.train.Keypad.start(v, f.keyField) },
                    exerciseNote = prefs[e.exerciseId]?.note.orEmpty(), onNote = { focus = null; noteFor = e.uid },
                    flags = ex?.let { remember(ex.id, injuries) { com.deb.pulse.train.InjuryMap.flagged(ex, injuries) } } ?: emptyList(),
                    onSafer = { focus = null; saferFor = e.uid },
                    units = units,
                )
                Gap(PulseSpace.cardGap)
            }
            PulseButton("Add exercise", { focus = null; picking = "add" }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
            Spacer(Modifier.height(40.dp))
        }
        // v1.2: target keypad (Next walks kg → reps → next set; no set completion in the editor)
        val kf = focus
        val ke = kf?.let { f -> r.exercises.firstOrNull { it.uid == f.uid } }
        if (kf != null && (ke == null || kf.set !in ke.sets.indices)) androidx.compose.runtime.LaunchedEffect(kf) { focus = null }
        val shown = remember { arrayOfNulls<Pair<KeyFocus, RoutineExercise>>(1) }
        if (kf != null && ke != null && kf.set in ke.sets.indices) shown[0] = kf to ke
        SlideUpPanel(kf != null && ke != null) {
            shown[0]?.let { (f, e) -> RoutineKeypad(f, e, typeOf(e.exerciseId), nameOf(e.exerciseId), buf, { buf = it }, { focus = it }, units = units) { g -> r = g(r) } }
        }
    }
    noteFor?.let { uid ->
        val e = r.exercises.firstOrNull { it.uid == uid }
        if (e == null) androidx.compose.runtime.LaunchedEffect(uid) { noteFor = null } else {
            BackHandler { noteFor = null }
            NoteEditorSheet(nameOf(e.exerciseId), r.name.ifBlank { null }, com.deb.pulse.train.Notes.scopes(inWorkout = false, hasRoutineSlot = true),
                com.deb.pulse.train.Notes.Scope.ROUTINE,
                mapOf(com.deb.pulse.train.Notes.Scope.EXERCISE to prefs[e.exerciseId]?.note.orEmpty(), com.deb.pulse.train.Notes.Scope.ROUTINE to e.note), "",
                onSave = { changedNotes ->
                    changedNotes.forEach { (sc, text) ->
                        when (sc) {
                            com.deb.pulse.train.Notes.Scope.EXERCISE -> com.deb.pulse.train.Pinboard.setNote(e.exerciseId, text, now())
                            com.deb.pulse.train.Notes.Scope.ROUTINE -> r = RoutineEditor.setNote(r, e.uid, com.deb.pulse.train.Notes.clean(text), now())
                            com.deb.pulse.train.Notes.Scope.WORKOUT -> Unit
                        }
                    }
                }, onDismiss = { noteFor = null })
        }
    }
    saferFor?.let { uid ->
        val e = r.exercises.firstOrNull { it.uid == uid }
        val ex = e?.let { x -> library.firstOrNull { it.id == x.exerciseId } }
        if (e == null || ex == null) androidx.compose.runtime.LaunchedEffect(uid) { saferFor = null } else {
            BackHandler { saferFor = null }
            SaferSwapSheet(ex, com.deb.pulse.train.InjuryMap.flagged(ex, injuries),
                remember(ex.id, injuries, library.size) { com.deb.pulse.train.InjuryMap.saferSwaps(ex, library, injuries) },
                onPick = { alt -> r = RoutineEditor.replaceExercise(r, uid, alt.id, now()); saferFor = null }, onDismiss = { saferFor = null })
        }
    }
    }
    if (discard) Confirm("Discard changes?", "Your edits to this routine will be lost.", "Discard", onBack, { discard = false })
}

@Composable
private fun RoutineExerciseCard(
    e: RoutineExercise, index: Int, count: Int, type: ExerciseType, name: String, ssColor: androidx.compose.ui.graphics.Color?, linkedToNext: Boolean,
    onEdit: ((Routine) -> Routine) -> Unit, onSwap: () -> Unit,
    focus: KeyFocus? = null, buffer: String = "", onFocus: (Int, SetField, Double?) -> Unit = { _, _, _ -> },
    exerciseNote: String = "", onNote: () -> Unit = {}, flags: List<com.deb.pulse.train.Injury> = emptyList(), onSafer: () -> Unit = {},
    units: UnitSystem = UnitSystem.METRIC,
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val h = rememberHaptics()
    val head = ty.labelM.copy(color = tk.text.secondary, letterSpacing = 0.1.sp)
    fun now() = System.currentTimeMillis()
    Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
        if (ssColor != null) Box(Modifier.width(4.dp).fillMaxHeight().clip(RoundedCornerShape(2.dp)).background(ssColor))
        Tile(Modifier.fillMaxWidth().padding(start = if (ssColor != null) 6.dp else 0.dp)) {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        if (ssColor != null) Eyebrow("Superset", ssColor)
                        Text(name, style = ty.title.copy(fontSize = 16.sp, lineHeight = 22.sp), maxLines = 2)
                        CautionMark(flags, onClick = onSafer)
                    }
                    NoteButton(exerciseNote.isNotBlank() || e.note.isNotBlank(), onClick = onNote)
                    TrainMenu("Exercise menu", buildList {
                        if (index > 0) add(menuItem("Move up") { onEdit { RoutineEditor.move(it, index, index - 1, now()) } })
                        if (index < count - 1) add(menuItem("Move down") { onEdit { RoutineEditor.move(it, index, index + 1, now()) } })
                        if (index < count - 1 && !linkedToNext) add(menuItem("Superset with next") { onEdit { RoutineEditor.linkWithNext(it, index, now()) } })
                        if (e.supersetId != null) add(menuItem("Remove from superset") { onEdit { RoutineEditor.unlink(it, e.uid, now()) } })
                        add(menuItem("Replace exercise", onClick = onSwap))
                        add(menuItem("Remove", destructive = true) { onEdit { RoutineEditor.removeExercise(it, e.uid, now()) } })
                    })
                }
                // v1.2: pinned exercise note + this routine's note (edited with the note button)
                PinnedNotes(exerciseNote, e.note, null, "", "", Modifier.padding(top = 8.dp), onOpen = onNote)
                Gap(8.dp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Rest", style = head, modifier = Modifier.weight(1f))
                    Stepper(Fmt.rest(e.restSec), { onEdit { RoutineEditor.setRest(it, e.uid, e.restSec - 15, now()) } }, { onEdit { RoutineEditor.setRest(it, e.uid, e.restSec + 15, now()) } })
                }
                Gap(8.dp)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Set", style = head, modifier = Modifier.width(44.dp))
                    when (type) {
                        ExerciseType.DURATION -> Text("Target sec", style = head, modifier = Modifier.weight(1f))
                        ExerciseType.DISTANCE -> { Text("km", style = head, modifier = Modifier.weight(1f)); Text("Min", style = head, modifier = Modifier.weight(1f)) }
                        else -> {
                            val u = TrainMath.weightUnit(units)
                            Text(if (type == ExerciseType.ASSISTED) "−$u" else if (type == ExerciseType.BODYWEIGHT_REPS) "+$u" else u, style = head, modifier = Modifier.weight(1f))
                            Text("Reps", style = head, modifier = Modifier.weight(1f))
                        }
                    }
                    Spacer(Modifier.width(48.dp))
                }
                var normal = 0
                e.sets.forEachIndexed { si, s ->
                    if (s.kind != SetKind.WARMUP) normal++
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.width(36.dp).heightIn(min = 48.dp).clip(PulseShapes.xs).background(tk.glass.fill(0.07f))
                                .clickable { h.tick(); onEdit { RoutineEditor.updateSet(it, e.uid, si, now()) { p -> p.copy(kind = RoutineEditor.cycleKind(p.kind)) } } }
                                .padding(vertical = 7.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(if (s.kind == SetKind.NORMAL) "$normal" else s.kind.short, style = ty.mid.copy(color = kindColor(s.kind))) }
                        Spacer(Modifier.width(8.dp))
                        val fs = SetField.forType(type)
                        val ls = com.deb.pulse.train.LoggedSet(s.kind, s.kg, s.reps, s.sec, s.km)
                        fs.forEachIndexed { fi, f ->
                            if (fi > 0) Spacer(Modifier.width(8.dp))
                            val disp = f.displayGet(ls, units)
                            KeyCell(disp?.let { f.fmt(it) }, "—", focus?.set == si && focus.field == f, buffer, "${f.displayLabel(units)} target, set ${si + 1}", Modifier.weight(1f)) {
                                h.tick(); onFocus(si, f, disp)
                            }
                        }
                        Box(Modifier.size(48.dp).clickable { h.tick(); onEdit { RoutineEditor.removeSet(it, e.uid, si, now()) } }.semantics { contentDescription = "Remove set" }, contentAlignment = Alignment.Center) {
                            Text("×", style = ty.mid.copy(color = tk.text.secondary))
                        }
                    }
                }
                Text("Tap the set number: W warm-up → 1 normal → D drop → F failure. Empty targets use last session's values.", style = ty.small)
                Gap(8.dp)
                SmallButton("Add set", tk.text.primary, Modifier.fillMaxWidth()) { onEdit { RoutineEditor.addSet(it, e.uid, now()) } }
            }
        }
    }
}

/**
 * v1.2: the routine editor's keypad wiring. Typing writes the planned target; ± steps (weight by the exercise's plate
 * step); Next walks the fields, then the next set's first field, and hides after the last set.
 */
@Composable
private fun RoutineKeypad(
    f: KeyFocus, e: RoutineExercise, type: ExerciseType, name: String, buf: com.deb.pulse.train.Keypad.Buffer,
    setBuf: (com.deb.pulse.train.Keypad.Buffer) -> Unit, setFocus: (KeyFocus?) -> Unit, units: UnitSystem = UnitSystem.METRIC, onEdit: ((Routine) -> Routine) -> Unit,
) {
    val K = com.deb.pulse.train.Keypad
    val fields = SetField.forType(type)
    val p = e.sets[f.set]
    fun asLogged(x: com.deb.pulse.train.PlannedSet) = com.deb.pulse.train.LoggedSet(x.kind, x.kg, x.reps, x.sec, x.km)
    val plate = com.deb.pulse.train.Pinboard.prefs.collectAsState().value[e.exerciseId]?.step ?: K.DEFAULT_STEP
    fun write(v: Double?) = onEdit { r -> RoutineEditor.updateSet(r, e.uid, f.set, System.currentTimeMillis()) { x ->
        val l = f.field.displayPut(asLogged(x), v, units); x.copy(kg = l.kg, reps = l.reps, sec = l.sec, km = l.km) } }
    fun focusOn(si: Int, field: SetField) {
        val ps = e.sets.getOrNull(si) ?: return
        setFocus(KeyFocus(e.uid, si, field)); setBuf(K.start(field.displayGet(asLogged(ps), units), field.keyField))
    }
    var normal = 0; var label = ""
    e.sets.forEachIndexed { i, x -> if (x.kind != SetKind.WARMUP) normal++; if (i == f.set) label = if (x.kind == SetKind.NORMAL) "$normal" else x.kind.short }
    WorkoutKeypad(
        title = "Set $label · ${f.field.displayLabel(units)} target", subtitle = name, field = f.field.keyField, step = plate,
        lastField = fields.indexOf(f.field) == fields.lastIndex, completes = false, showRpe = false, rpe = null,
        onKey = { c -> val nb = K.key(buf, c, f.field.keyField); setBuf(nb); write(K.parse(nb.text)) },
        onBackspace = { val nb = K.backspace(buf); setBuf(nb); write(K.parse(nb.text)) },
        onStep = { dir ->
            val v = K.step(f.field.displayGet(asLogged(p), units), null, dir * K.stepFor(f.field.keyField, plate), f.field.keyField)
            setBuf(K.start(v, f.field.keyField)); write(v)
        },
        onStepLong = if (f.field == SetField.KG) ({ com.deb.pulse.train.Pinboard.setStep(e.exerciseId, K.nextStep(plate), System.currentTimeMillis()) }) else null,
        onNext = {
            when (val a = K.advance(fields.indexOf(f.field), fields.size)) {
                is com.deb.pulse.train.Keypad.Advance.ToField -> focusOn(f.set, fields[a.index])
                com.deb.pulse.train.Keypad.Advance.CompleteSet -> K.nextSet(f.set, e.sets.size)?.let { focusOn(it, fields.first()) } ?: setFocus(null)
            }
        },
        onRpe = {}, onHide = { setFocus(null) },
    )
}

@Suppress("unused") private val unusedSize = Modifier.size(1.dp)
@Suppress("unused") private val unusedArr = Arrangement.Start
