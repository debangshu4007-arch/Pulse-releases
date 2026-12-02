package com.deb.pulse.ui.train

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.deb.pulse.train.TrainMath
import com.deb.pulse.train.Folder
import com.deb.pulse.train.Routine
import com.deb.pulse.train.Workout
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.Tile
import com.deb.pulse.ui.components.TileTitle
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.screens.PillButton
import kotlinx.coroutines.delay
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.PulseMenu
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace

/** The four secondary Train actions, in the order they show. */
val TrainActionLabels = listOf("New routine", "New folder", "Exercises", "Plates")

/**
 * v0.9 "fix-pill": the four secondary pills under Start empty workout. One row of equal pills when every label fits
 * at >= [TRAIN_ROW_MIN_SCALE] of its size (the pill label shrinks to fit the rest), otherwise a 2 x 2 grid, so the
 * labels stay full at 360-412 dp and fontScale 1.0-1.3. Before this, "+ ROUTINE" soft-wrapped inside a 1-line pill
 * and showed only "+".
 */
@Composable
fun TrainActions(onRoutine: () -> Unit, onFolder: () -> Unit, onLibrary: () -> Unit, onPlates: () -> Unit, modifier: Modifier = Modifier) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val gap = 8.dp
    val padH = 10.dp
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val style = com.deb.pulse.ui.fx.glassPillStyle()
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val density = androidx.compose.ui.platform.LocalDensity.current
        val oneRow = remember(maxWidth, density) {
            with(density) {
                val room = ((maxWidth - gap * 3) / 4 - padH * 2).toPx()
                TrainActionLabels.all { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width * TRAIN_ROW_MIN_SCALE <= room }
            }
        }
        val colors = listOf(tk.readable(tk.metric.train), tk.text.primary, tk.text.primary, tk.text.primary)
        val clicks = listOf(onRoutine, onFolder, onLibrary, onPlates)
        @Composable fun pill(i: Int, m: Modifier) = com.deb.pulse.ui.fx.GlassPill(TrainActionLabels[i], colors[i], m.testTag("train-action-$i"), height = 44.dp, upper = false, padH = padH) { clicks[i]() }
        if (oneRow) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) { for (i in 0..3) pill(i, Modifier.weight(1f)) }
        else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
            for (r in 0..1) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) { for (i in r * 2..r * 2 + 1) pill(i, Modifier.weight(1f)) }
        }
    }
}

/** A row of four pills is used only when every label fits at this scale or larger. */
const val TRAIN_ROW_MIN_SCALE = 0.86f

/** Live elapsed clock that ticks once a second. */
@Composable
fun rememberNow(): Long { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000 - now % 1000) } }
    return now
}

@Composable
fun TrainScreen(
    active: Workout?, routines: List<Routine>, folders: List<Folder>, workoutCount: Int, nameOf: (String) -> String,
    onResume: () -> Unit, onStartEmpty: () -> Unit, onStartRoutine: (Routine) -> Unit,
    onEditRoutine: (String?, String?) -> Unit, onDuplicate: (Routine) -> Unit, onDelete: (Routine) -> Unit, onMove: (Routine, Int) -> Unit,
    onMoveToFolder: (Routine, String?) -> Unit,
    onNewFolder: (String) -> Unit, onRenameFolder: (Folder, String) -> Unit, onDeleteFolder: (Folder) -> Unit,
    onLibrary: () -> Unit, onPlates: () -> Unit,
    /** v0.5: the active workout is an unfinished draft from a force-quit session (no clock; Resume / Discard). */
    interrupted: Boolean = false, onDiscard: () -> Unit = {},
    specOf: (String) -> com.deb.pulse.train.MoveSpec? = { null },
    /** v1.1: shown as the Activities → Strength / Saved routines page (back to Activities). */
    onBack: (() -> Unit)? = null,
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    var newFolder by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Folder?>(null) }
    var deletingFolder by remember { mutableStateOf<Folder?>(null) }
    var deleting by remember { mutableStateOf<Routine?>(null) }
    var collapsed by rememberSaveable { mutableStateOf(setOf<String>()) }
    var startConfirm by remember { mutableStateOf<Routine?>(null) }

    var discarding by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(tk.surface.page).verticalScroll(rememberScrollState())) {
      // ---- hero: lime atmosphere, big thin count, gradient start pill
      com.deb.pulse.ui.fx.AtmosHero(tk.atmos.trainHero, Modifier.fillMaxWidth(), sky = tk.atmos.sky.train, fadeTo = 1f, energy = 0.8f) {
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).padding(top = 10.dp, bottom = 18.dp)) {
            if (onBack != null) ScreenHeader("Routines", onBack, subtitle = "Strength") else ScreenHeader("Routines", subtitle = "Strength")
            Row(verticalAlignment = Alignment.Bottom) {
                Text("${com.deb.pulse.ui.components.countUp(workoutCount.toDouble(), 120).toInt()}", style = ty.display)
                Column(Modifier.padding(start = 10.dp, bottom = 14.dp)) {
                    Text("workouts", style = ty.title.copy(color = tk.textDim(0.85f)))
                    Text("logged so far", style = ty.small.copy(color = tk.textDim(0.7f)))
                }
            }
            Gap(14.dp)
            if (active == null) com.deb.pulse.ui.fx.GradientPill("Start empty workout", tk.atmos.train, Modifier.fillMaxWidth()) { onStartEmpty() }
            Gap(10.dp)
            TrainActions(onRoutine = { onEditRoutine(null, null) }, onFolder = { newFolder = true }, onLibrary = onLibrary, onPlates = onPlates)
        }
      }
      Column(Modifier.padding(horizontal = 16.dp)) {
        if (active != null) {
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
                            SmallButton("Discard", tk.status.error, Modifier.weight(1f)) { discarding = true }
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
                        // v1.0: end or throw away the workout without opening it first. End opens the live screen on
                        // the Finish sheet (what will be saved / dropped); Discard asks first.
                        Gap(12.dp)
                        Row(horizontalArrangement = HSpace) {
                            SmallButton("End workout", tk.text.primary, Modifier.weight(1f)) { LiveWorkoutRequests.openFinish = true; onResume() }
                            SmallButton("Discard", tk.status.error, Modifier.weight(1f)) { discarding = true }
                        }
                    }
                }
            }
        }

        val groups: List<Pair<Folder?, List<Routine>>> = folders.map { f -> f to routines.filter { it.folderId == f.id } } +
            listOf(null to routines.filter { r -> r.folderId == null || folders.none { it.id == r.folderId } })
        if (routines.isEmpty() && folders.isEmpty()) {
            Gap(12.dp)
            com.deb.pulse.ui.fx.EmptyState("No routines yet", "Plan sets, target weight and rest once, then start it in one tap.",
                a = tk.atmos.train, glyph = com.deb.pulse.ui.fx.EmptyGlyph.DOTS)
        }
        var idx = 1
        groups.forEach { (folder, list) ->
            if (folder == null && list.isEmpty()) return@forEach
            val key = folder?.id ?: "_none"
            val open = key !in collapsed
            Section(
                (folder?.name ?: if (folders.isEmpty()) "My routines" else "Unfiled") + " · ${list.size}",
                if (folder != null) tk.hue.cyan else tk.text.secondary,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.heightIn(min = 48.dp).clickable { collapsed = if (open) collapsed + key else collapsed - key }.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                        Text(if (open) "Hide" else "Show", style = ty.labelL.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
                    }
                    if (folder != null) FolderMenu(onAdd = { onEditRoutine(null, folder.id) }, onRename = { renaming = folder }, onDelete = { deletingFolder = folder })
                }
            }
            if (open) list.forEach { r ->
                RoutineTile(
                    r, nameOf, specOf, folders, Modifier.staggerIn(idx++),
                    onStart = { if (active == null) onStartRoutine(r) else startConfirm = r },
                    onEdit = { onEditRoutine(r.id, r.folderId) }, onDuplicate = { onDuplicate(r) }, onDelete = { deleting = r },
                    onUp = { onMove(r, -1) }, onDown = { onMove(r, 1) }, onFolder = { onMoveToFolder(r, it) },
                    workoutActive = active != null,
                )
                Gap(PulseSpace.cardGap)
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(com.deb.pulse.ui.shell.AskFab.CONTENT_BOTTOM)) // v1.1.1: clears the Ask Pulse button
      }
    }
    if (discarding) Confirm("Discard workout?", "Everything logged in this workout is deleted.", "Discard", onDiscard, { discarding = false })
    if (newFolder) Prompt("New folder", "", "Create", onNewFolder) { newFolder = false }
    renaming?.let { f -> Prompt("Rename folder", f.name, "Save", { onRenameFolder(f, it) }) { renaming = null } }
    deletingFolder?.let { f -> Confirm("Delete folder ${f.name}?", "Its routines move to Unfiled.", "Delete", { onDeleteFolder(f) }, { deletingFolder = null }) }
    deleting?.let { r -> Confirm("Delete ${r.name}?", "Workouts already logged from it are kept.", "Delete", { onDelete(r) }, { deleting = null }) }
    startConfirm?.let { Confirm("Workout in progress", "Finish or discard the current workout before starting another.", "Resume it", { onResume() }, { startConfirm = null }, destructive = false) }
}

@Composable
private fun FolderMenu(onAdd: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) =
    TrainMenu("Folder menu", listOf(menuItem("Add routine here", onClick = onAdd), menuItem("Rename", onClick = onRename), menuItem("Delete folder", destructive = true, onClick = onDelete)))

@Composable
private fun RoutineTile(
    r: Routine, nameOf: (String) -> String, specOf: (String) -> com.deb.pulse.train.MoveSpec?, folders: List<Folder>, modifier: Modifier,
    onStart: () -> Unit, onEdit: () -> Unit, onDuplicate: () -> Unit, onDelete: () -> Unit, onUp: () -> Unit, onDown: () -> Unit, onFolder: (String?) -> Unit,
    workoutActive: Boolean = false,
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    var folderMenu by remember { mutableStateOf(false) }
    com.deb.pulse.ui.fx.GlassCard(modifier.fillMaxWidth(), a = tk.atmos.train, glow = 0.22f, onClick = onEdit) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(r.name, style = ty.title.copy(fontSize = 17.sp), modifier = Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Box {
                    TrainMenu("Routine menu", listOf(
                        menuItem("Edit", onClick = onEdit), menuItem("Duplicate", onClick = onDuplicate), menuItem("Move up", onClick = onUp),
                        menuItem("Move down", onClick = onDown), menuItem("Move to folder…") { folderMenu = true }, menuItem("Delete", destructive = true, onClick = onDelete)))
                    PulseMenu(folderMenu, { folderMenu = false }, listOf(menuItem("No folder") { onFolder(null) }) + folders.map { f -> menuItem(f.name) { onFolder(f.id) } })
                }
            }
            Text(
                r.exercises.joinToString(" · ") { "${it.sets.size}× ${nameOf(it.exerciseId)}" }.ifEmpty { "No exercises yet" },
                style = ty.small, maxLines = 2,
            )
            Gap(12.dp)
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                // v0.5: a strip of the routine's first movements (ref 4 figures)
                r.exercises.take(4).forEach { x ->
                    val spec = specOf(x.exerciseId)
                    if (spec != null) Box(Modifier.padding(end = 6.dp).size(40.dp).clip(PulseShapes.xs).background(tk.surface.media)) {
                        com.deb.pulse.ui.fx.ExerciseFigure(spec, Modifier.fillMaxSize())
                    }
                }
                Spacer(Modifier.weight(1f))
                SmallButton("Start", tk.metric.train, filled = !workoutActive, modifier = Modifier.width(104.dp)) { onStart() }
            }
        }
    }
}
