package com.deb.pulse.ui.screens

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.deb.pulse.data.AndroidDeleteTargets
import com.deb.pulse.data.DeleteAll
import com.deb.pulse.data.DeleteOptions
import com.deb.pulse.data.DeleteOutcome
import com.deb.pulse.data.DeleteStep
import com.deb.pulse.data.ExportCounts
import com.deb.pulse.data.ExportStep
import com.deb.pulse.data.PulseFiles
import com.deb.pulse.data.store.Attachments
import com.deb.pulse.data.store.HealthStore
import com.deb.pulse.data.store.LogStore
import com.deb.pulse.med.MedLogStore
import com.deb.pulse.train.data.TrainRepository
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.GlassToggle
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import com.deb.pulse.ui.theme.StatusScrim
import com.deb.pulse.ui.theme.ThemeController
import com.deb.pulse.ui.theme.TokenHero
import com.deb.pulse.ui.theme.drawTokenMeter
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.fx.ArcSpinner
import com.deb.pulse.ui.fx.Capsule
import com.deb.pulse.ui.fx.CheckBurst
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/*
 * v0.9 Data controls: Export (share-sheet zip) and Delete all (typed DELETE).
 * Entry: [DataControlsRoute] (route name [DATA_CONTROLS_ROUTE]); the integrator adds it to MainActivity and a
 * "Your data" row in Settings. Stateless screens ([DataControlsScreen], [DeleteAllScreen]) take [DataControlsUi]
 * so renders and tests can drive every state.
 */

const val DATA_CONTROLS_ROUTE = "data_controls"

/** What Pulse holds right now (shown on the main card and in the delete list). */
data class DataSummary(
    val logs: Int = 0, val attachments: Int = 0, val attachmentBytes: Long = 0, val inHealthConnect: Int = 0,
    val workouts: Int = 0, val routines: Int = 0, val scoreDays: Int = 0, val medSessions: Int = 0, val liveWorkout: Boolean = false,
)

sealed interface ExportUi {
    data object Idle : ExportUi
    data class Running(val step: ExportStep, val fraction: Float) : ExportUi
    data class Ready(val path: String, val name: String, val bytes: Long, val counts: ExportCounts, val failed: List<String>) : ExportUi
    data class Failed(val message: String) : ExportUi
}

sealed interface DeleteUi {
    data object Closed : DeleteUi
    data class Confirm(val typed: String = "", val keepWorkouts: Boolean = true) : DeleteUi {
        val confirmed get() = DeleteAll.confirmed(typed)
    }
    data class Running(val plan: List<DeleteStep>, val current: Int, val keepWorkouts: Boolean) : DeleteUi
    data class HcFailed(val reason: String, val keepWorkouts: Boolean) : DeleteUi
    data class Done(val steps: List<DeleteStep>, val hcSkipped: Boolean, val keepWorkouts: Boolean) : DeleteUi
    data class Failed(val at: DeleteStep, val reason: String, val keepWorkouts: Boolean) : DeleteUi
}

data class DataControlsUi(val summary: DataSummary? = null, val export: ExportUi = ExportUi.Idle, val delete: DeleteUi = DeleteUi.Closed)

class DataControlsModel(app: Application) : AndroidViewModel(app) {
    private val _ui = MutableStateFlow(DataControlsUi())
    val ui: StateFlow<DataControlsUi> = _ui
    private val ctx get() = getApplication<Application>()

    init { refresh() }

    fun refresh() = viewModelScope.launch {
        val s = runCatching { loadSummary() }.getOrNull()
        _ui.update { it.copy(summary = s ?: it.summary ?: DataSummary()) }
    }

    private suspend fun loadSummary(): DataSummary = withContext(Dispatchers.IO) {
        val store = LogStore.get(ctx)
        val live = store.allLive()
        val train = TrainRepository.get(ctx).also { it.awaitLoaded() }
        DataSummary(
            logs = live.size,
            attachments = live.sumOf { store.attachments(it.id).size },
            attachmentBytes = runCatching { Attachments.forContext(ctx).usedBytes() }.getOrDefault(0),
            inHealthConnect = runCatching { store.hcClientIds().size }.getOrDefault(0),
            workouts = train.workouts.value.size, routines = train.routines.value.size,
            scoreDays = runCatching { HealthStore(ctx).stats().scores }.getOrDefault(0),
            medSessions = runCatching { MedLogStore(ctx.filesDir).all().size }.getOrDefault(0),
            liveWorkout = train.active.value != null,
        )
    }

    fun export() {
        if (_ui.value.export is ExportUi.Running) return
        _ui.update { it.copy(export = ExportUi.Running(ExportStep.LOGS, 0f)) }
        viewModelScope.launch {
            val r = runCatching { PulseFiles.exportZip(ctx) { s, f -> _ui.update { u -> u.copy(export = ExportUi.Running(s, f)) } } }
            _ui.update { u ->
                u.copy(export = r.fold(
                    { (f, res) -> ExportUi.Ready(f.absolutePath, f.name, f.length(), res.counts, res.failed.keys.map { it.label }) },
                    { ExportUi.Failed(it.message ?: "Export failed") }))
            }
        }
    }

    fun exportDone() = _ui.update { it.copy(export = ExportUi.Idle) }

    fun openDelete() = _ui.update { it.copy(delete = DeleteUi.Confirm()) }
    fun closeDelete() { if (_ui.value.delete !is DeleteUi.Running) _ui.update { it.copy(delete = DeleteUi.Closed) }; refresh() }
    fun typed(s: String) = _ui.update { u -> (u.delete as? DeleteUi.Confirm)?.let { u.copy(delete = it.copy(typed = s.take(12))) } ?: u }
    fun keepWorkouts(on: Boolean) = _ui.update { u -> (u.delete as? DeleteUi.Confirm)?.let { u.copy(delete = it.copy(keepWorkouts = on)) } ?: u }

    /** Starts the delete (from Confirm with DELETE typed, or from HcFailed: retry / [skipHc] = phone only). */
    fun delete(skipHc: Boolean = false) {
        val d = _ui.value.delete
        val keep = when (d) {
            is DeleteUi.Confirm -> if (d.confirmed) d.keepWorkouts else return
            is DeleteUi.HcFailed -> d.keepWorkouts
            is DeleteUi.Failed -> d.keepWorkouts
            else -> return
        }
        if (!keep && _ui.value.summary?.liveWorkout == true) return
        val opts = DeleteOptions(keepWorkouts = keep, skipHc = skipHc)
        val plan = DeleteAll.plan(opts)
        _ui.update { it.copy(delete = DeleteUi.Running(plan, 0, keep), export = ExportUi.Idle) }
        viewModelScope.launch {
            val out = DeleteAll.run(AndroidDeleteTargets(ctx), opts) { _, i, _ -> _ui.update { u -> u.copy(delete = DeleteUi.Running(plan, i, keep)) } }
            // v1.0: start over also resets the look (Pulse preset, custom photo theme and its thumbnails removed)
            afterDelete(out) { ThemeController.startOver(ctx) }
            _ui.update { u ->
                u.copy(delete = when (out) {
                    is DeleteOutcome.Done -> DeleteUi.Done(out.steps, out.hcSkipped, keep)
                    is DeleteOutcome.HcFailed -> DeleteUi.HcFailed(out.reason, keep)
                    is DeleteOutcome.Failed -> DeleteUi.Failed(out.at, out.reason, keep)
                })
            }
            refresh()
        }
    }
}

/** v1.0: what a finished delete also resets. Only a completed delete ([DeleteOutcome.Done]) resets the theme. */
internal suspend fun afterDelete(out: DeleteOutcome, resetTheme: suspend () -> Unit): Boolean {
    if (out !is DeleteOutcome.Done) return false
    runCatching { resetTheme() }
    return true
}

/** Entry composable for the integrator: `composable(DATA_CONTROLS_ROUTE) { DataControlsRoute(onBack = { nav.popBackStack() }) }`. */
@Composable
fun DataControlsRoute(onBack: () -> Unit, model: DataControlsModel = viewModel()) {
    val ctx = LocalContext.current
    val ui by model.ui.collectAsState()
    BackHandler(ui.delete !is DeleteUi.Closed) { model.closeDelete() }
    val share = { p: String -> runCatching { ctx.startActivity(PulseFiles.shareIntent(ctx, File(p))) } ; Unit }
    AnimatedContent(ui.delete is DeleteUi.Closed, transitionSpec = { fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) togetherWith fadeOut(spring(stiffness = Spring.StiffnessMedium)) },
        label = "data") { main ->
        if (main) DataControlsScreen(ui, onBack = onBack, onExport = model::export, onShare = share, onExportDone = model::exportDone, onDelete = model::openDelete)
        else DeleteAllScreen(ui, onBack = { model.closeDelete() }, onTyped = model::typed, onKeepWorkouts = model::keepWorkouts,
            onDelete = { model.delete() }, onPhoneOnly = { model.delete(skipHc = true) }, onDone = { model.closeDelete() })
    }
}

// =================================================================================================== main screen

@Composable
fun DataControlsScreen(
    ui: DataControlsUi, onBack: () -> Unit, onExport: () -> Unit, onShare: (String) -> Unit, onExportDone: () -> Unit, onDelete: () -> Unit,
    scroll: ScrollState = rememberScrollState(),
) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val s = ui.summary
    Box(Modifier.fillMaxSize().background(tk.surface.page)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).navigationBarsPadding()) {
            SettingsHero("Data controls", "Your data", "Everything Pulse keeps lives on this phone. Take a copy with you, or wipe it clean.",
                back = "Settings" to onBack, a = tk.atmos.dusk)
            Column(Modifier.padding(horizontal = PulseSpace.edge), verticalArrangement = Arrangement.spacedBy(PulseSpace.cardGap)) {
                SummaryCard(s, Modifier.staggerIn(0))
                ExportCard(ui.export, onExport, onShare, onExportDone, Modifier.staggerIn(1))
                DeleteCard(onDelete, Modifier.staggerIn(2))
                Text("Pulse never deletes what your watch's app or other apps saved in Health Connect.", style = type.bodyS.copy(color = tk.text.secondary),
                    modifier = Modifier.padding(horizontal = PulseSpace.x1))
                Spacer(Modifier.height(PulseSpace.x6))
            }
        }
        StatusScrim(Modifier.align(Alignment.TopCenter), remember { derivedStateOf { scroll.value.toFloat() } })
    }
}

@Composable
private fun SummaryCard(s: DataSummary?, modifier: Modifier) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    SettingsCard(modifier) {
        CardEyebrow("On this phone")
        Spacer(Modifier.height(PulseSpace.x3))
        Row(Modifier.fillMaxWidth()) {
            Stat(s?.logs, "log entries", Modifier.weight(1f))
            Stat(s?.workouts, "workouts", Modifier.weight(1f))
        }
        Spacer(Modifier.height(PulseSpace.x3))
        Row(Modifier.fillMaxWidth()) {
            Stat(s?.scoreDays, "scored days", Modifier.weight(1f))
            Stat(s?.medSessions, "meditations", Modifier.weight(1f))
        }
        if (s != null) {
            Spacer(Modifier.height(PulseSpace.x3))
            Hairline()
            Spacer(Modifier.height(PulseSpace.x3))
            val bits = listOfNotNull(
                "${s.attachments} attachment${if (s.attachments == 1) "" else "s"} · ${bytes(s.attachmentBytes)}",
                if (s.inHealthConnect > 0) "${s.inHealthConnect} also in Health Connect" else null,
            )
            Text(bits.joinToString(" · "), style = type.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Stat(v: Int?, label: String, modifier: Modifier) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Column(modifier) {
        Text(v?.let { "%,d".format(it) } ?: "–", style = type.num.copy(fontSize = 32.sp, color = tk.text.primary), maxLines = 1, softWrap = false)
        Text(label, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun Hairline() = Box(Modifier.fillMaxWidth().height(1.dp).background(PulseTheme.tokens.glass.hairline))

private val exportContents = listOf(
    "Logs & meals" to "JSON + CSV, one row per food",
    "Attachments" to "ECG files and results",
    "Workouts" to "routines, history, custom exercises",
    "Daily scores" to "Recovery, Strain and Sleep per day",
    "Meditation" to "every session, minutes and modes",
)

/** Token progress bar with the step label inside (replaces fx.StripeBar on these screens). */
@Composable
private fun ProgressBar(fraction: Float, label: String, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val stops = listOf(tk.brand.deep, tk.brand.mid, tk.brand.hi)
    Box(modifier.fillMaxWidth().height(32.dp).drawBehind { drawTokenMeter(tk, fraction, stops) }, contentAlignment = Alignment.CenterStart) {
        Text(label, style = PulseTheme.type.labelM.copy(color = tk.text.primary), modifier = Modifier.padding(horizontal = PulseSpace.x3), maxLines = 1, softWrap = false)
    }
}

@Composable
private fun ExportCard(e: ExportUi, onExport: () -> Unit, onShare: (String) -> Unit, onDone: () -> Unit, modifier: Modifier) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    SettingsCard(modifier) {
        CardEyebrow("Export")
        Spacer(Modifier.height(PulseSpace.x1))
        Text("Everything, in one zip", style = type.title.copy(color = tk.text.primary), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(PulseSpace.x2))
        exportContents.forEach { (k, v) ->
            Column(Modifier.fillMaxWidth().padding(vertical = PulseSpace.x1)) {
                Text(k, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                Text(v, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(PulseSpace.x3))
        AnimatedContent(e, contentKey = { it::class }, transitionSpec = { fadeIn(spring(stiffness = Spring.StiffnessMediumLow)) togetherWith fadeOut(spring(stiffness = Spring.StiffnessMedium)) },
            label = "export") { e ->
            when (e) {
                ExportUi.Idle -> Column {
                    PulseButton("Export & share", onExport, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(PulseSpace.x2))
                    Text("The zip isn't encrypted. Share it only somewhere private.", style = type.bodyS.copy(color = tk.text.secondary))
                }
                is ExportUi.Running -> Column {
                    ProgressBar(e.fraction.coerceAtLeast(0.06f), e.step.label)
                    Spacer(Modifier.height(PulseSpace.x2))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ArcSpinner(size = 14.dp, color = tk.text.secondary, stroke = 1.8.dp)
                        Spacer(Modifier.width(PulseSpace.x2))
                        Text("Packing your data…", style = type.bodyS.copy(color = tk.text.secondary))
                    }
                }
                is ExportUi.Ready -> Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val fill = tk.brand.mid
                        CheckBurst(true, color = tk.inkOn(fill), burst = tk.brand.hi, size = 32.dp, modifier = Modifier.background(fill, PulseShapes.full))
                        Spacer(Modifier.width(PulseSpace.x3))
                        Column(Modifier.weight(1f)) {
                            Text(e.name, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            Text("${bytes(e.bytes)} · ${e.counts.logs} entries · ${e.counts.attachments} files", style = type.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (e.failed.isNotEmpty()) {
                        Spacer(Modifier.height(PulseSpace.x2))
                        Text("Couldn't include: " + e.failed.joinToString(", "), style = type.bodyS.copy(color = tk.readable(tk.status.warn)))
                    }
                    Spacer(Modifier.height(PulseSpace.x3))
                    Row(horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                        PulseButton("Done", onDone, Modifier.weight(1f), kind = ButtonKind.Secondary)
                        PulseButton("Share zip", { onShare(e.path) }, Modifier.weight(1.4f))
                    }
                }
                is ExportUi.Failed -> Column {
                    Text(e.message, style = type.bodyS.copy(color = tk.readable(tk.status.warn)))
                    Spacer(Modifier.height(PulseSpace.x3))
                    PulseButton("Try again", onExport, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
                }
            }
        }
    }
}

@Composable
private fun DeleteCard(onDelete: () -> Unit, modifier: Modifier) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    SettingsCard(modifier) {
        CardEyebrow("Delete all")
        Spacer(Modifier.height(PulseSpace.x1))
        Text("Start fresh", style = type.title.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
        Spacer(Modifier.height(PulseSpace.x1))
        Text("Removes your logs, attachments, Today layout, theme and meditation history, plus the entries Pulse wrote to Health Connect. You choose whether workouts stay.",
            style = type.bodyS.copy(color = tk.text.secondary))
        Spacer(Modifier.height(PulseSpace.x3))
        PulseButton("Delete all data…", onDelete, Modifier.fillMaxWidth(), kind = ButtonKind.Destructive)
    }
}

// =================================================================================================== delete screen

@Composable
fun DeleteAllScreen(
    ui: DataControlsUi, onBack: () -> Unit, onTyped: (String) -> Unit, onKeepWorkouts: (Boolean) -> Unit,
    onDelete: () -> Unit, onPhoneOnly: () -> Unit, onDone: () -> Unit, scroll: ScrollState = rememberScrollState(),
) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val d = ui.delete
    val s = ui.summary ?: DataSummary()
    Box(Modifier.fillMaxSize().background(tk.surface.page)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).navigationBarsPadding()) {
            SettingsHero("Data controls",
                when (d) { is DeleteUi.Done -> "All clear"; is DeleteUi.Running -> "Deleting…"; else -> "Delete all data" },
                when (d) {
                    is DeleteUi.Done -> "Pulse's own data is gone from this phone" + (if (d.hcSkipped) "." else " and from Health Connect.")
                    is DeleteUi.Running -> "Keep Pulse open for a moment."
                    else -> "This can't be undone. Export first if you want a copy."
                },
                back = when (d) { is DeleteUi.Running -> null; is DeleteUi.Done -> "Your data" to onDone; else -> "Cancel" to onBack },
                a = if (d is DeleteUi.Done) tk.atmos.recovery else tk.atmos.recoveryLow)
            Column(Modifier.padding(horizontal = PulseSpace.edge), verticalArrangement = Arrangement.spacedBy(PulseSpace.cardGap)) {
                when (d) {
                    is DeleteUi.Confirm, DeleteUi.Closed -> ConfirmBody(d as? DeleteUi.Confirm ?: DeleteUi.Confirm(), s, onTyped, onKeepWorkouts, onDelete)
                    is DeleteUi.Running -> ProgressCard(d.plan, d.current)
                    is DeleteUi.HcFailed -> HcFailedCard(d.reason, onDelete, onPhoneOnly, onBack)
                    is DeleteUi.Failed -> SettingsCard {
                        Text("Stopped at ${d.at.label.lowercase()}", style = type.labelL.copy(color = tk.readable(tk.status.warn)), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(PulseSpace.x1))
                        Text(d.reason, style = type.bodyS.copy(color = tk.text.secondary))
                        Spacer(Modifier.height(PulseSpace.x3))
                        PulseButton("Try again", onDelete, Modifier.fillMaxWidth(), kind = ButtonKind.Destructive)
                    }
                    is DeleteUi.Done -> DoneCard(d, onDone)
                }
                Spacer(Modifier.height(PulseSpace.x4))
            }
        }
        StatusScrim(Modifier.align(Alignment.TopCenter), remember { derivedStateOf { scroll.value.toFloat() } })
    }
}

/** What Delete all removes / keeps (pure, so the list can be tested). */
internal fun deleteLists(s: DataSummary, keepWorkouts: Boolean): Pair<List<Pair<String, String>>, List<Pair<String, String>>> {
    val gone = buildList {
        add("Logs" to "${s.logs} entries, meals, supplements, check-ins")
        add("Attachments" to "${s.attachments} files · ${bytes(s.attachmentBytes)}")
        add("In Health Connect" to if (s.inHealthConnect > 0) "${s.inHealthConnect} entries Pulse wrote" else "entries Pulse wrote")
        add("Today layout" to "back to the default cards")
        add("Theme" to "back to Pulse; a photo theme is removed")
        add("Meditation" to "${s.medSessions} sessions, streak, voice cache")
        add("Log & meditation preferences" to "units, BMI bands, voice choice")
        if (!keepWorkouts) add("Workouts" to "${s.workouts} workouts, ${s.routines} routines, here and in Health Connect")
    }
    val stays = buildList {
        add("Your watch & other apps" to "their data in Health Connect")
        add("Scores & sync history" to "rebuilt from Health Connect")
        add("Settings" to "AI coach & voice keys, profile, sync")
        if (keepWorkouts) add("Workouts" to "${s.workouts} workouts, ${s.routines} routines")
    }
    return gone to stays
}

@Composable
private fun ConfirmBody(c: DeleteUi.Confirm, s: DataSummary, onTyped: (String) -> Unit, onKeep: (Boolean) -> Unit, onDelete: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val (gone, stays) = deleteLists(s, c.keepWorkouts)
    SettingsCard(Modifier.staggerIn(0)) {
        CardEyebrow("Will be deleted")
        Spacer(Modifier.height(PulseSpace.x2))
        gone.forEach { (k, v) -> ListRow(k, v) }
        Spacer(Modifier.height(PulseSpace.x3)); Hairline(); Spacer(Modifier.height(PulseSpace.x3))
        Text("Stays", style = type.labelM.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
        Spacer(Modifier.height(PulseSpace.x1))
        stays.forEach { (k, v) -> ListRow(k, v) }
    }
    SettingsCard(Modifier.staggerIn(1), padding = PulseSpace.x1) {
        SettingsToggleRow("Keep workouts & routines",
            if (c.keepWorkouts) "Training history stays as it is." else "Also removed from Health Connect and, if you're signed in, from cloud backup.",
            c.keepWorkouts, onChange = onKeep)
    }
    val blocked = !c.keepWorkouts && s.liveWorkout
    SettingsCard(Modifier.staggerIn(2)) {
        Text("Type DELETE to confirm", style = type.labelL.copy(color = tk.text.primary), maxLines = 2)
        Spacer(Modifier.height(PulseSpace.x2))
        ConfirmField(c.typed, c.confirmed, onTyped)
        Spacer(Modifier.height(PulseSpace.x3))
        val enabled = c.confirmed && !blocked
        PulseButton("Delete everything", { if (enabled) onDelete() }, Modifier.fillMaxWidth(), kind = ButtonKind.Destructive, enabled = enabled)
        if (blocked) {
            Spacer(Modifier.height(PulseSpace.x2))
            Text("A workout is in progress. Finish or discard it first, or keep workouts.", style = type.bodyS.copy(color = tk.readable(tk.status.warn)))
        }
    }
}

@Composable
private fun ListRow(k: String, v: String) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Column(Modifier.fillMaxWidth().padding(vertical = PulseSpace.x1)) {
        Text(k, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Text(v, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ConfirmField(value: String, ok: Boolean, onChange: (String) -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val err = tk.readable(tk.status.error)
    BasicTextField(
        value, onChange, singleLine = true,
        textStyle = type.mid.copy(fontSize = 20.sp, letterSpacing = 4.sp, fontWeight = FontWeight.Medium, color = if (ok) err else tk.text.primary),
        cursorBrush = SolidColor(err),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false, imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth(),
        decorationBox = { inner ->
            Row(Modifier.fillMaxWidth().height(52.dp).clip(PulseShapes.s).background(tk.glass.fill(0.06f))
                .border(1.dp, if (ok) tk.status.error.copy(alpha = 0.6f) else tk.glass.line(0.18f), PulseShapes.s).padding(horizontal = PulseSpace.x4),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) Text("DELETE", style = type.mid.copy(fontSize = 20.sp, letterSpacing = 4.sp, color = tk.text.secondary), maxLines = 1, softWrap = false)
                    inner()
                }
                if (ok) CheckBurst(true, color = tk.inkOn(tk.status.error), burst = tk.status.error, size = 26.dp, modifier = Modifier.background(tk.status.error, PulseShapes.full))
            }
        },
    )
}

@Composable
private fun ProgressCard(plan: List<DeleteStep>, current: Int) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    SettingsCard {
        ProgressBar(((current + 0.5f) / plan.size.coerceAtLeast(1)).coerceIn(0.06f, 1f), "${current.coerceAtMost(plan.size)} of ${plan.size}")
        Spacer(Modifier.height(PulseSpace.x3))
        plan.forEachIndexed { i, step ->
            Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    when {
                        i < current -> CheckBurst(true, color = tk.inkOn(tk.brand.mid), burst = tk.brand.hi, size = 22.dp, modifier = Modifier.background(tk.brand.mid, PulseShapes.full))
                        i == current -> ArcSpinner(size = 18.dp, color = tk.text.primary, stroke = 2.dp)
                        else -> Canvas(Modifier.size(8.dp)) { drawCircle(tk.text.tertiary) }
                    }
                }
                Spacer(Modifier.width(PulseSpace.x3))
                Text(step.label, style = type.body.copy(color = if (i <= current) tk.text.primary else tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun HcFailedCard(reason: String, onRetry: () -> Unit, onPhoneOnly: () -> Unit, onCancel: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    SettingsCard {
        Text("Health Connect didn't answer", style = type.labelL.copy(color = tk.readable(tk.status.warn)), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(PulseSpace.x1))
        Text("Nothing has been deleted yet.", style = type.title.copy(color = tk.text.primary))
        Spacer(Modifier.height(PulseSpace.x1))
        Text("Pulse couldn't remove the entries it wrote to Health Connect ($reason). Try again, or delete on this phone only: " +
            "those entries then stay in Health Connect, where you can remove them under App permissions › Pulse.", style = type.bodyS.copy(color = tk.text.secondary))
        Spacer(Modifier.height(PulseSpace.x3))
        PulseButton("Try again", onRetry, Modifier.fillMaxWidth())
        Spacer(Modifier.height(PulseSpace.x2))
        Row(horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
            PulseButton("Cancel", onCancel, Modifier.weight(1f), kind = ButtonKind.Secondary)
            PulseButton("Phone only", onPhoneOnly, Modifier.weight(1f), kind = ButtonKind.Destructive)
        }
    }
}

@Composable
private fun DoneCard(d: DeleteUi.Done, onDone: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    SettingsCard {
        val fill = tk.status.success
        CheckBurst(true, color = tk.inkOn(fill), burst = fill, size = 48.dp, modifier = Modifier.background(fill, PulseShapes.full))
        Spacer(Modifier.height(PulseSpace.x3))
        Text("Deleted", style = type.title.copy(color = tk.text.primary))
        Spacer(Modifier.height(PulseSpace.x2))
        d.steps.forEach { st -> Text(st.label, style = type.bodyS.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(vertical = 2.dp)) }
        if (d.hcSkipped) {
            Spacer(Modifier.height(PulseSpace.x2))
            Text("Health Connect was skipped: entries Pulse wrote there are still in the Health Connect app.", style = type.bodyS.copy(color = tk.readable(tk.status.warn)))
        }
        if (d.keepWorkouts) {
            Spacer(Modifier.height(PulseSpace.x2))
            Text("Your workouts and routines were kept.", style = type.bodyS.copy(color = tk.text.secondary))
        }
        Spacer(Modifier.height(PulseSpace.x4))
        PulseButton("Done", onDone, Modifier.fillMaxWidth())
    }
}

internal fun bytes(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1024 * 1024 -> "%.0f KB".format(b / 1024.0)
    else -> "%.1f MB".format(b / (1024.0 * 1024.0))
}
