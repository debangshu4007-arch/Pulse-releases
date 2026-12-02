package com.deb.pulse.ui.train

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.deb.pulse.train.Exercise
import com.deb.pulse.ui.fx.moveSpec
import androidx.compose.ui.graphics.Color
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.screens.PillButton
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseDialog
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace

@Composable
fun muscleColor(m: String): Color { val tk = PulseTheme.tokens; return when (m) {
    "Chest" -> tk.status.error; "Shoulders" -> tk.hue.orange; "Triceps", "Biceps", "Forearms" -> tk.hue.yellow
    "Lats", "Upper Back", "Traps", "Lower Back" -> tk.hue.cyan; "Abs", "Obliques" -> tk.metric.train
    "Quads", "Hamstrings", "Glutes", "Calves", "Adductors", "Abductors" -> tk.hue.purple
    "Cardio", com.deb.pulse.train.Activities.SPORTS -> tk.hue.pink; else -> tk.hue.teal
} }

fun filterExercises(all: List<Exercise>, query: String, muscle: String?, equipment: String?): List<Exercise> {
    val q = query.trim().lowercase()
    return all.filter { e ->
        (q.isEmpty() || q.split(' ').all { w -> e.name.lowercase().contains(w) || e.primary.lowercase().contains(w) || e.equipment.lowercase().contains(w) ||
            com.deb.pulse.train.Activities.aliases(e.id).any { it.contains(w) } }) &&
            // v1.0.1: the Sports chip shows every sport & activity (yoga, hiking, dance too)
            (muscle == null || e.primary == muscle || muscle in e.secondary || (muscle == com.deb.pulse.train.Activities.SPORTS && com.deb.pulse.train.Activities.isActivity(e.id))) &&
            (equipment == null || e.equipment == equipment)
    }
}

/**
 * Search + muscle/equipment filters + custom exercises. [multi] lets you tick several (adding to a routine or
 * workout); otherwise the first tap picks (swap). With [onPick] null it is a browse-only library.
 */
@Composable
fun ExercisePicker(
    library: List<Exercise>, title: String, multi: Boolean, onBack: () -> Unit,
    onPick: ((List<String>) -> Unit)?, onCreate: (String, String, List<String>, String, ExerciseType, (Exercise) -> Unit) -> Unit,
    onOpen: ((String) -> Unit)? = null, onDeleteCustom: ((Exercise) -> Unit)? = null, recent: List<String> = emptyList(),
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val h = rememberHaptics()
    var q by remember { mutableStateOf("") }
    var muscle by remember { mutableStateOf<String?>(null) }
    var equip by remember { mutableStateOf<String?>(null) }
    val picked = remember { mutableStateListOf<String>() }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Exercise?>(null) }
    // v1.2: injury caution marks + safer swaps
    val injuries by com.deb.pulse.train.Pinboard.injuries.collectAsState()
    var safer by remember { mutableStateOf<Exercise?>(null) }
    fun flagsOf(e: Exercise) = com.deb.pulse.train.InjuryMap.flagged(e, injuries)
    val list = filterExercises(library, q, muscle, equip)
    val recentEx = if (q.isEmpty() && muscle == null && equip == null) recent.mapNotNull { id -> library.firstOrNull { it.id == id } }.take(8) else emptyList()

    Box(Modifier.fillMaxSize()) { // v1.2: in-tree sheets overlay the screen
    Column(Modifier.fillMaxSize().background(tk.surface.page).statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = PulseSpace.edge)) {
        ScreenHeader(title, onBack, subtitle = "${library.size} exercises") { SmallButton("Custom", tk.metric.train) { creating = true } }
        TextInput(q, { q = it }, "Search ${library.size} exercises")
        Gap(8.dp)
        Row(Modifier.horizontalScroll(rememberScrollState()).endFade(), horizontalArrangement = HSpace) {
            Chip("All muscles", muscle == null, tk.metric.train) { muscle = null }
            BundledLibrary.MUSCLES.forEach { m -> Chip(m, muscle == m) { muscle = if (muscle == m) null else m } }
        }
        Gap(8.dp)
        Row(Modifier.horizontalScroll(rememberScrollState()).endFade(), horizontalArrangement = HSpace) {
            Chip("All equipment", equip == null, tk.metric.train) { equip = null }
            BundledLibrary.EQUIPMENT.forEach { e -> Chip(e, equip == e) { equip = if (equip == e) null else e } }
        }
        Gap(6.dp)
        LazyColumn(Modifier.weight(1f)) {
            if (recentEx.isNotEmpty()) {
                item { Section("Recent") }
                items(recentEx, key = { "r_" + it.id }) { e -> ExerciseRow(e, e.id in picked, onPick != null, flags = remember(e.id, injuries) { flagsOf(e) }, onCaution = { safer = e }) { tap(e, multi, picked, onPick, onOpen, h::tick) } }
                item { Section("All") }
            }
            items(list, key = { it.id }) { e ->
                ExerciseRow(e, e.id in picked, onPick != null, onLong = if (e.custom && onDeleteCustom != null) ({ deleting = e }) else null,
                    flags = remember(e.id, injuries) { flagsOf(e) }, onCaution = { safer = e }) {
                    tap(e, multi, picked, onPick, onOpen, h::tick)
                }
            }
            if (list.isEmpty()) item { Gap(12.dp); com.deb.pulse.ui.fx.EmptyState("No match", "Nothing in the library matches. Add it as a custom exercise.", a = tk.atmos.train, glyph = com.deb.pulse.ui.fx.EmptyGlyph.BALL) }
        }
        if (multi && onPick != null && picked.isNotEmpty()) {
            Gap(6.dp)
            PulseButton("Add ${picked.size} exercise${if (picked.size > 1) "s" else ""}", { onPick(picked.toList()) }, Modifier.fillMaxWidth(), a = tk.atmos.train)
            Gap(8.dp)
        }
    }
    if (creating) CustomExerciseDialog(q, onDismiss = { creating = false }) { n, p, s, e, t ->
        onCreate(n, p, s, e, t) { ex -> if (multi) picked += ex.id else onPick?.invoke(listOf(ex.id)) }
        creating = false
    }
    safer?.let { e ->
        androidx.activity.compose.BackHandler { safer = null }
        SaferSwapSheet(e, flagsOf(e), remember(e.id, injuries, library.size) { com.deb.pulse.train.InjuryMap.saferSwaps(e, library, injuries) },
            onPick = { alt ->
                safer = null; h.tick()
                when {
                    onPick == null -> onOpen?.invoke(alt.id)
                    multi -> { picked.remove(e.id); if (alt.id !in picked) picked.add(alt.id) }
                    else -> onPick(listOf(alt.id))
                }
            }, onDismiss = { safer = null })
    }
    }
    deleting?.let { e -> Confirm("Delete ${e.name}?", "Past workouts keep their sets; the exercise is removed from the library.", "Delete", { onDeleteCustom?.invoke(e) }, { deleting = null }) }
}

private fun tap(e: Exercise, multi: Boolean, picked: MutableList<String>, onPick: ((List<String>) -> Unit)?, onOpen: ((String) -> Unit)?, tick: () -> Unit) {
    tick()
    when {
        onPick == null -> onOpen?.invoke(e.id)
        multi -> if (e.id in picked) picked.remove(e.id) else picked.add(e.id)
        else -> onPick(listOf(e.id))
    }
}

@Composable
private fun ExerciseRow(
    e: Exercise, selected: Boolean, selectable: Boolean, onLong: (() -> Unit)? = null,
    flags: List<com.deb.pulse.train.Injury> = emptyList(), onCaution: () -> Unit = {}, onClick: () -> Unit,
) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    val t = forced(if (selected) 1f else 0f, stiffness = 420f, damping = 0.7f)
    com.deb.pulse.ui.fx.GlassCard(
        Modifier.fillMaxWidth().padding(vertical = 4.dp), a = if (selected) tk.atmos.train else null, glow = 0.3f * t,
        shape = PulseShapes.m, padding = 12.dp, onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // v0.5: small looping stick-figure animation of the movement (ref 4 scanline style)
            Box(Modifier.size(56.dp).clip(PulseShapes.s).background(tk.surface.media)) {
                com.deb.pulse.ui.fx.ExerciseFigure(remember(e.id) { e.moveSpec() }, Modifier.fillMaxSize())
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(e.name, style = ty.labelL.copy(fontSize = 15.sp), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${e.primary}${if (e.secondary.isNotEmpty()) " · " + e.secondary.joinToString() else ""} · ${e.equipment}", style = ty.small, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
            if (flags.isNotEmpty()) CautionMark(flags, Modifier.padding(start = 4.dp), compact = true, onClick = onCaution)
            if (e.custom) Badge("Custom", tk.text.secondary, Modifier.padding(start = 8.dp).clickable { onLong?.invoke() })
            if (selectable) Box(Modifier.padding(start = 8.dp).size(32.dp).clip(CircleShape).background(mix(tk.glass.fill(0.08f), tk.metric.train, t)).border(1.dp, tk.glass.line(0.2f * (1f - t)), CircleShape), contentAlignment = Alignment.Center) {
                com.deb.pulse.ui.fx.CheckBurst(selected, Modifier, size = 26.dp)
            }
        }
    }
}

@Composable
private fun CustomExerciseDialog(initial: String, onDismiss: () -> Unit, onSave: (String, String, List<String>, String, ExerciseType) -> Unit) { val tk = PulseTheme.tokens; val ty = PulseTheme.type;
    var name by remember { mutableStateOf(initial) }
    var primary by remember { mutableStateOf("Chest") }
    var secondary by remember { mutableStateOf(setOf<String>()) }
    var equip by remember { mutableStateOf("Barbell") }
    var type by remember { mutableStateOf(ExerciseType.WEIGHT_REPS) }
    val (ok, cancel) = TrainDialogs.custom(name, { onSave(name, primary, secondary.toList(), equip, type) }, onDismiss)
    PulseDialog("Custom exercise", onDismiss, ok, dismiss = cancel, a = tk.atmos.train) {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            TextInput(name, { name = it }, "Name", Modifier.fillMaxWidth())
            Section("Primary muscle")
            Row(Modifier.horizontalScroll(rememberScrollState()).endFade(), horizontalArrangement = HSpace) {
                BundledLibrary.MUSCLES.forEach { m -> Chip(m, primary == m) { primary = m; secondary = secondary - m } }
            }
            Section("Secondary (optional)")
            Row(Modifier.horizontalScroll(rememberScrollState()).endFade(), horizontalArrangement = HSpace) {
                BundledLibrary.MUSCLES.filter { it != primary }.forEach { m -> Chip(m, m in secondary) { secondary = if (m in secondary) secondary - m else secondary + m } }
            }
            Section("Equipment")
            Row(Modifier.horizontalScroll(rememberScrollState()).endFade(), horizontalArrangement = HSpace) {
                BundledLibrary.EQUIPMENT.forEach { e -> Chip(e, equip == e) { equip = e } }
            }
            Section("Type")
            Row(Modifier.horizontalScroll(rememberScrollState()).endFade(), horizontalArrangement = HSpace) {
                ExerciseType.entries.forEach { t -> Chip(t.label, type == t) { type = t } }
            }
        }
    }
}

/** v1.0 final: soft end fade so horizontally scrolling chip rows read as scrollers, not clipped text. */
internal fun Modifier.endFade(w: androidx.compose.ui.unit.Dp = 24.dp): Modifier =
    this.graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val stop = (1f - w.toPx() / size.width).coerceIn(0f, 1f)
            drawRect(
                androidx.compose.ui.graphics.Brush.horizontalGradient(0f to Color.Black, stop to Color.Black, 1f to Color.Transparent),
                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
            )
        }
