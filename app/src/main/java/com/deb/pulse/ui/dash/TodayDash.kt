package com.deb.pulse.ui.dash

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.SupplementSchedule
import com.deb.pulse.med.MedEntry
import com.deb.pulse.med.MedLogStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/**
 * Route strings the Today cards push (MainActivity `push(route)`, wired by the integrator). The card's own target is
 * the registry's [CardSpec.target] (`log:<KEY>` history pages from v09-log-ui, `meditation` from v09-med-ui); the
 * quick-log "+" and the meditation Start button use the two below.
 */
object DashRoutes {
    /** Opens v09-log-ui's quick-log sheet for a `log.MetricKey` name (the registry's [CardSpec.quickLog]). */
    fun quickLog(key: String) = "quicklog:$key"
    /** Starts a meditation of a `med.MedMode.id` straight away (v09-med-ui session setup with that mode chosen). */
    fun startMeditation(modeId: String) = "meditation:start:$modeId"
    /** The registry target as a route (Detail pages are opened through `onOpen(Detail)` instead, so they keep the transform). */
    fun of(spec: CardSpec): String? = (spec.target as? CardTarget.Route)?.route
}

/**
 * Everything the registry-driven Today grid needs beyond the scores: the stored layout and how to change it, the
 * log/meditation summaries, where routes go, and the two app-owned card slots. [HomeScreen] takes one of these;
 * `null` there means the legacy fixed layout (v0.8.3 cards only, no edit), which old render tests use.
 */
class TodayDash(
    val layout: DashboardLayout,
    /** Apply an edit (all edits are pure [Layout] functions); the app persists it through [LayoutStore.update]. */
    val edit: ((DashboardLayout) -> DashboardLayout) -> Unit,
    val logs: TodayLogs,
    val onRoute: (String) -> Unit,
    /** Body scan card (app owns the scan); null = not available yet (no workout), the slot is skipped. */
    val bodyScan: (@Composable (Modifier) -> Unit)? = null,
    /** Pulse Age card; null = not enough data yet. */
    val pulseAge: (@Composable (Modifier) -> Unit)? = null,
    /** Renders/tests: open straight in Customize Today (drawn inline) / scrolled to its Add cards section. */
    val startEditing: Boolean = false,
    val startCatalogue: Boolean = false,
    /** v1.1: one-tap quick logs (+250 ml water) and their Undo snackbar; null = action tiles only route. */
    val quick: QuickLogger? = null,
)

/**
 * The app's [TodayDash]: layout from DataStore `pulse_layout` (migrated on read), logs from [com.deb.pulse.data.store.LogStore]
 * (last 30 days + schedules, live Flows) and meditation history from [MedLogStore] (re-read on every resume). Returns
 * null until the stored layout has loaded (a few ms) so a customised Today never flashes the default first.
 */
@Composable
fun rememberTodayDash(
    onRoute: (String) -> Unit,
    recovery: Int? = null,
    bodyScan: (@Composable (Modifier) -> Unit)? = null,
    pulseAge: (@Composable (Modifier) -> Unit)? = null,
    bmiCutoffs: BmiCutoffs = BmiCutoffs.ASIA_PACIFIC,
    /** log-ui LogPrefs water goal (ml). */
    waterGoalMl: Double = TodayLogs.DEFAULT_WATER_GOAL_ML,
    context: Context = LocalContext.current,
): TodayDash? {
    val zone = remember { ZoneId.systemDefault() }
    val store = remember(context) { LayoutStore.of(context) }
    val today = LocalDate.now(zone)
    val logStore = remember(context) { runCatching { com.deb.pulse.data.store.LogStore.get(context) }.getOrNull() }
    val from = today.minusDays(30).atStartOfDay(zone).toInstant().toEpochMilli()
    val to = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val logsFlow = remember(logStore, from) {
        if (logStore == null) flowOf(emptyList<LogRecord>() to emptyList<SupplementSchedule>())
        else combine(logStore.observeRange(from, to), logStore.observeSchedules()) { r, s -> r to s }
    }
    val logs by logsFlow.collectAsState(initial = emptyList<LogRecord>() to emptyList<SupplementSchedule>())
    var med by remember { mutableStateOf(emptyList<MedEntry>()) }
    var height by remember { mutableStateOf<LogRecord?>(null) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, logStore) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            withContext(Dispatchers.IO) {
                med = runCatching { MedLogStore(context.filesDir).all() }.getOrDefault(emptyList())
                height = runCatching { logStore?.latest(com.deb.pulse.log.MetricKey.HEIGHT) }.getOrNull()
            }
        }
    }
    // v1.1 (shell): BMI inputs from logs + Health Connect (scale) + Settings → Profile height / bodyweight.
    val logVm: com.deb.pulse.ui.LogViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    val bmiInputs by logVm.bmiInputs.collectAsState()
    val units by logVm.units.collectAsState()
    LaunchedEffect(owner) { owner.repeatOnLifecycle(Lifecycle.State.RESUMED) { runCatching { com.deb.pulse.data.BodyHc.refresh(context) } } }
    val summary = remember(logs, med, height, today, recovery, bmiCutoffs, waterGoalMl, bmiInputs, units) {
        TodayLogs.from(logs.first, logs.second, med, today, zone, recovery = recovery, bmiCutoffs = bmiCutoffs, waterGoalMl = waterGoalMl, extraHeight = height,
            bmiInputs = bmiInputs, units = units)
    }
    val scope = rememberCoroutineScope()
    val quick = remember(logVm) {
        QuickLogger(scope,
            save = { a ->
                when (a) {
                    QuickAction.WATER -> {
                        val id = com.deb.pulse.log.LogIds.newId()
                        val err = logVm.save(com.deb.pulse.log.Water(QuickActions.WATER_ML), System.currentTimeMillis(), null, id = id)
                        if (err == null) Result.success(id) else Result.failure(IllegalStateException(err))
                    }
                    else -> Result.failure(IllegalArgumentException("not a one-tap action"))
                }
            },
            remove = { id -> withContext(Dispatchers.IO) { logStore?.get(id) }?.let { logVm.delete(it) } })
    }
    return rememberStoreDash(store, summary, onRoute, bodyScan, pulseAge, quick)
}

/**
 * A [TodayDash] whose layout lives in [store]: every edit is one atomic [LayoutStore.update] (read-migrate-transform-
 * write), so rapid edits apply in order on the latest stored value. Null until the stored layout has loaded. The app
 * uses it through [rememberTodayDash]; interaction tests use it with a temp DataStore to check persistence.
 */
@Composable
fun rememberStoreDash(
    store: LayoutStore,
    logs: TodayLogs,
    onRoute: (String) -> Unit,
    bodyScan: (@Composable (Modifier) -> Unit)? = null,
    pulseAge: (@Composable (Modifier) -> Unit)? = null,
    quick: QuickLogger? = null,
): TodayDash? {
    val layout by remember(store) { store.layout }.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val l = layout ?: return null
    return TodayDash(l, { f -> scope.launch { store.update(transform = f) } }, logs, onRoute, bodyScan, pulseAge, quick = quick)
}

/** In-memory [TodayDash] for renders and previews: edits apply to local state. */
@Composable
fun rememberStaticDash(
    initial: DashboardLayout,
    logs: TodayLogs,
    onRoute: (String) -> Unit = {},
    bodyScan: (@Composable (Modifier) -> Unit)? = null,
    pulseAge: (@Composable (Modifier) -> Unit)? = null,
    startEditing: Boolean = false,
    startCatalogue: Boolean = false,
): TodayDash {
    var l by remember { mutableStateOf(initial) }
    var n by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    // renders: a one-tap log shows its snackbar without touching any store
    val quick = remember { QuickLogger(scope, save = { Result.success("preview") }, remove = {}) }
    return TodayDash(l, { f -> l = f(l); n++ }, logs, onRoute, bodyScan, pulseAge, startEditing, startCatalogue, quick)
}
