package com.deb.pulse.ui.log

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.deb.pulse.data.hcwrite.HcLogPermissions
import com.deb.pulse.log.Catalogue
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.LogIds
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.SupplementSchedule
import com.deb.pulse.log.Water
import com.deb.pulse.ui.LogViewModel
import com.deb.pulse.ui.train.Confirm
import kotlinx.coroutines.launch

// v1.0 wave B (v10b-medlog): theme tokens for this file (composable getters; capture into a local before a draw lambda).
private val tk: com.deb.pulse.ui.theme.PulseTokens
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.tokens
private val ty: com.deb.pulse.ui.PulseType
    @androidx.compose.runtime.Composable @androidx.compose.runtime.ReadOnlyComposable get() = com.deb.pulse.ui.PulseTheme.type

/**
 * Route entry for every `log:*` route (integrator: `if (LogRoutes.isLog(route)) LogHost(route, logVm, onBack, navigate)`).
 * `log:<KEY>` → [MetricHistoryScreen] (SUPPLEMENT → [SupplementsScreen]), `log:meal-photo` / `log:meal-manual` →
 * [MealPhotoFlow]. [onRoute] navigates to another route (e.g. weight → height history, meal history → photo flow).
 */
@Composable
fun LogHost(route: String, vm: LogViewModel, onBack: () -> Unit, onRoute: (String) -> Unit) {
    // v0.9 integrator: the HC permission ask (HcPermissionEffect) is hosted once at app level in MainActivity, so it
    // survives this screen / the quick-log sheet closing right after the first save (and never launches twice).
    when (route) {
        LogRoutes.MEAL_PHOTO, LogRoutes.MEAL_MANUAL -> MealRoute(route, vm, onBack)
        LogRoutes.SUPPLEMENTS -> SupplementsRoute(vm, onBack, onRoute)
        else -> {
            val key = LogRoutes.keyOf(route)
            if (key == null) Text("Unknown log page", style = ty.body) else HistoryRoute(key, vm, onBack, onRoute)
        }
    }
}

/**
 * Today-card quick-log ("+") entry: shows the right sheet for [key] over whatever is on screen. Meals open the photo
 * flow, supplements their screen and mindfulness the meditation route via [onRoute]; then [onDismiss] is called.
 */
@Composable
fun QuickLogHost(key: MetricKey, vm: LogViewModel, onDismiss: () -> Unit, onRoute: (String) -> Unit) {
    when (key) {
        MetricKey.MEAL -> LaunchedEffect(Unit) { onRoute(LogRoutes.MEAL_PHOTO); onDismiss() }
        MetricKey.SUPPLEMENT -> LaunchedEffect(Unit) { onRoute(LogRoutes.SUPPLEMENTS); onDismiss() }
        MetricKey.MINDFULNESS -> LaunchedEffect(Unit) { onRoute("meditation"); onDismiss() }
        else -> EntrySheet(key, null, vm, onDismiss)
    }
}

/** Launches the HC permission sheet when the first save of a metric needs it. */
@Composable
fun HcPermissionEffect(vm: LogViewModel) {
    val ask by vm.permAsk.collectAsState()
    val launcher = rememberLauncherForActivityResult(HcLogPermissions.contract()) { vm.onPermResult(it) }
    LaunchedEffect(ask) { ask?.let { runCatching { launcher.launch(it) }.onFailure { vm.onPermResult(emptySet()) } } }
}

/** The add/edit sheet for one entry of a non-meal metric. */
@Composable
private fun EntrySheet(key: MetricKey, initial: LogRecord?, vm: LogViewModel, onDismiss: () -> Unit) {
    val units by vm.units.collectAsState()
    val scope = rememberCoroutineScope()
    var confirmDelete by remember { mutableStateOf(false) }
    val now = remember { System.currentTimeMillis() }
    val save: LogSave = { p, ts, notes -> scope.launch { if (vm.save(p, ts, notes, initial) == null) onDismiss() } }
    val del: (() -> Unit)? = initial?.let { { confirmDelete = true } }
    when (key) {
        MetricKey.CHECKIN -> CheckInSheet(initial, now, onDismiss, save, del)
        MetricKey.ECG -> {
            val files by vm.ecgFiles.collectAsState()
            LaunchedEffect(initial?.id) { vm.startEcg(initial) }
            val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { vm.pickEcg(it) }
            EcgAttachSheet(initial, files, now, onDismiss, { pick.launch(arrayOf("application/pdf", "image/*")) }, { vm.removeEcgFile(it) },
                { p, ts, notes, newFiles -> scope.launch { if (vm.saveEcg(p, ts, notes, initial, newFiles) == null) onDismiss() } }, del)
        }
        else -> {
            val hist by vm.history(key).collectAsState()
            val water by vm.history(MetricKey.WATER).collectAsState()
            val start = vm.startOfToday()
            val ctx = QuickLogContext(
                todayWaterMl = water.filter { it.record.ts >= start }.sumOf { (it.record.payload as? Water)?.ml ?: 0.0 },
                waterGoalMl = vm.prefs.waterGoalMl.toDouble(), last = hist.firstOrNull()?.record,
            )
            QuickLogSheet(key, initial, units, now, onDismiss, save, del, ctx)
        }
    }
    if (confirmDelete && initial != null) Confirm("Delete this entry?", deleteBody(initial), "Delete", { vm.delete(initial); onDismiss() }, { confirmDelete = false })
}

private fun deleteBody(r: LogRecord) = if (r.sourceType.isImport) "It's hidden here and won't be imported again. The copy in ${r.sourceLabel} stays."
    else if (Catalogue.of(r.metricKey).hcWritable) "It's removed from Pulse and from Health Connect." else "It's removed from Pulse."

@Composable
private fun HistoryRoute(key: MetricKey, vm: LogViewModel, onBack: () -> Unit, onRoute: (String) -> Unit) {
    val entries by vm.history(key).collectAsState()
    val units by vm.units.collectAsState()
    val bmi by vm.bmi.collectAsState()
    val cutoffs by vm.bmiCutoffs.collectAsState()
    val undo by vm.undo.collectAsState()
    var sheet by remember { mutableStateOf<Pair<Boolean, LogRecord?>?>(null) }
    // v1.3.2: Meals shows the meal plan (today vs logged per meal, yesterday plan vs actual) above the history
    var planEditor by remember { mutableStateOf(false) }
    val plans = if (key == MetricKey.MEAL) vm.mealPlans.collectAsState().value else null
    val planProfile = if (key == MetricKey.MEAL) vm.planProfile.collectAsState().value else null
    BackHandler { onBack() }
    Box {
        MetricHistoryScreen(
            key, entries, units, System.currentTimeMillis(), onBack,
            onAdd = { if (key == MetricKey.MEAL) onRoute(LogRoutes.MEAL_PHOTO) else sheet = true to null },
            onOpen = { r -> if (key == MetricKey.MEAL) { vm.editMeal(r); onRoute(LogRoutes.MEAL_MANUAL) } else sheet = true to r },
            bmi = bmi, bmiCutoffs = cutoffs, onRelated = { onRoute(LogRoutes.history(it)) },
            undo = undo?.text, onUndo = { vm.undoDelete() },
            secondaryAction = if (key == MetricKey.MEAL) "Type it in" to { vm.startManualMeal(); onRoute(LogRoutes.MEAL_MANUAL) } else null,
            top = {
                if (plans != null) {
                    val zone = java.time.ZoneId.systemDefault()
                    val today = java.time.LocalDate.now(zone)
                    val logged = androidx.compose.runtime.remember(entries) { com.deb.pulse.log.MealPlanMath.logged(entries.map { it.record }) }
                    MealPlanSection(
                        com.deb.pulse.log.MealPlanMath.day(today, plans.planFor(today), logged, zone),
                        com.deb.pulse.log.MealPlanMath.day(today.minusDays(1), plans.planFor(today.minusDays(1)), logged, zone),
                        onEdit = { planEditor = true }, onAskCoach = { onRoute("chat") })
                }
            },
        )
    }
    sheet?.let { (_, r) -> EntrySheet(key, r, vm) { sheet = null } }
    if (planEditor && plans != null && planProfile != null) MealPlanEditor(plans.current, planProfile,
        onSave = { vm.saveMealPlan(it); planEditor = false }, onRemove = plans.current?.let { { vm.clearMealPlan(); planEditor = false } }, onDismiss = { planEditor = false })
}

@Composable
private fun SupplementsRoute(vm: LogViewModel, onBack: () -> Unit, onRoute: (String) -> Unit) {
    val schedules by vm.schedules.collectAsState()
    val hist by vm.history(MetricKey.SUPPLEMENT).collectAsState()
    val start = vm.startOfToday()
    var editing by remember { mutableStateOf<Pair<Boolean, SupplementSchedule?>?>(null) }
    var oneOff by remember { mutableStateOf(false) }
    var history by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    BackHandler { if (history) history = false else onBack() }
    if (history) {
        MetricHistoryScreen(MetricKey.SUPPLEMENT, hist, vm.units.collectAsState().value, System.currentTimeMillis(), { history = false }, { oneOff = true }, { })
    } else {
        SupplementsScreen(schedules, hist.map { it.record }.filter { it.ts >= start }, System.currentTimeMillis(), onBack,
            onDose = { s, st -> vm.dose(s, st) }, onEditSchedule = { editing = true to it }, onOneOff = { oneOff = true }, onHistory = { history = true })
    }
    editing?.let { (_, s) ->
        val newId = remember { LogIds.newId() }
        LogSheet({ editing = null }) { m ->
            ScheduleEditorContent(s, newId, { vm.saveSchedule(it); editing = null }, s?.let { { vm.deleteSchedule(it); editing = null } }, m)
        }
    }
    if (oneOff) LogSheet({ oneOff = false }) { m ->
        OneOffDoseContent(System.currentTimeMillis(), { p, ts, n -> scope.launch { if (vm.save(p, ts, n) == null) oneOff = false } }, m)
    }
}

@Composable
private fun MealRoute(route: String, vm: LogViewModel, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val ui by vm.meal.collectAsState()
    val scope = rememberCoroutineScope()
    val authority = com.deb.pulse.data.PulseFiles.authority(ctx) // the app's single FileProvider (pulse_file_paths.xml)
    val cameraOk = remember {
        runCatching { androidx.core.content.FileProvider.getUriForFile(ctx, authority, vm.newCameraFile().also { it.delete() }) }.isSuccess
    }
    // v1.0 meal-fix: start the flow once per visit. Rotation or HyperOS killing Pulse while the camera app is open
    // must not reset the flow (that wiped the photos), so the "started" flag and the camera target uri are saveable;
    // after a process death the flow is rebuilt around the staged files (ensureMeal) instead of starting over.
    var started by androidx.compose.runtime.saveable.rememberSaveable(route) { mutableStateOf(false) }
    LaunchedEffect(route) {
        if (!started) {
            started = true
            if (route == LogRoutes.MEAL_PHOTO) vm.startMeal(cameraOk)
            if (route == LogRoutes.MEAL_MANUAL && ui.draft == null) vm.startManualMeal()
        } else if (route == LogRoutes.MEAL_PHOTO) vm.ensureMeal(cameraOk)
    }
    var pendingCamera by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = pendingCamera; pendingCamera = null
        if (ok && u != null) vm.addPhotos(listOf(u), fromCamera = true) else vm.wipeStaleCamera(u)
    }
    val remaining = (com.deb.pulse.coach.Vision.MAX_IMAGES - ui.photos.size).coerceAtLeast(0)
    val pickMany = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(com.deb.pulse.coach.Vision.MAX_IMAGES)) { vm.addPhotos(it, false) }
    val pickOne = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let { u -> vm.addPhotos(listOf(u), false) } }
    val leave = { vm.closeMeal(); onBack() }
    BackHandler {
        when (ui.step) {
            MealStep.ANALYSING, MealStep.CONSENT -> vm.cancelMeal()
            else -> leave()
        }
    }
    val existing = vm.editingMeal
    var confirmDelete by remember { mutableStateOf(false) }
    MealPhotoFlow(ui, System.currentTimeMillis(), MealActions(
        onBack = leave,
        onGallery = {
            if (remaining > 1) pickMany.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            else if (remaining == 1) pickOne.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        onCamera = {
            if (remaining > 0) runCatching {
                val u = androidx.core.content.FileProvider.getUriForFile(ctx, authority, vm.newCameraFile())
                pendingCamera = u; camera.launch(u)
            }
        },
        onRemovePhoto = { vm.removePhoto(it) }, onMealType = { vm.mealType(it) }, onHint = { vm.mealHint(it) },
        onAnalyse = { vm.analyse() }, onConsent = { vm.consent(it) }, onCancel = { vm.cancelMeal() },
        onManual = { vm.startManualMeal() }, onDraft = { vm.mealDraft(it) }, onTs = { vm.mealTs(it) },
        onSave = { scope.launch { if (vm.saveMeal() == null) onBack() } }, onRetry = { vm.retryMeal() },
        onSaveKey = { vm.saveMealKey(it) },
        onOpenUrl = { u -> runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(u)).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } },
        onDelete = existing?.let { { confirmDelete = true } },
    ))
    if (confirmDelete && existing != null) Confirm("Delete this meal?", deleteBody(existing), "Delete", { vm.delete(existing); vm.closeMeal(); onBack() }, { confirmDelete = false })
}
