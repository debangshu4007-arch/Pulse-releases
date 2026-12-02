package com.deb.pulse.ui

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.deb.pulse.coach.Coach
import com.deb.pulse.coach.CoachClient
import com.deb.pulse.coach.CoachLog
import com.deb.pulse.coach.CoachPrefs
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.ImagePrep
import com.deb.pulse.coach.KeyVault
import com.deb.pulse.coach.UrlCoachHttp
import com.deb.pulse.coach.Vision
import com.deb.pulse.coach.VisionClient
import com.deb.pulse.coach.VisionImage
import com.deb.pulse.data.HcAvailability
import com.deb.pulse.data.HealthConnectRepository
import com.deb.pulse.data.hcwrite.AndroidHcLogClient
import com.deb.pulse.data.hcwrite.HcLogPermissionPrefs
import com.deb.pulse.data.hcwrite.HcLogPermissions
import com.deb.pulse.data.hcwrite.HcLogWriter
import com.deb.pulse.data.store.AttachmentKind
import com.deb.pulse.data.store.AttachmentRow
import com.deb.pulse.data.store.DeleteOutcome
import com.deb.pulse.data.store.LogStore
import com.deb.pulse.log.Bmi
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.BmiResult
import com.deb.pulse.log.DoseStatus
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.HistoryEntry
import com.deb.pulse.log.LogHistory
import com.deb.pulse.log.LogIds
import com.deb.pulse.log.LogPayload
import com.deb.pulse.log.LogRecord
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.Meal
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.Supplement
import com.deb.pulse.log.SupplementSchedule
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.log.Validate
import com.deb.pulse.ui.log.DoseSlot
import com.deb.pulse.ui.log.EcgFile
import com.deb.pulse.ui.log.LogPrefs
import com.deb.pulse.ui.log.MealDraft
import com.deb.pulse.ui.log.MealEngine
import com.deb.pulse.ui.log.MealError
import com.deb.pulse.ui.log.MealProviderOption
import com.deb.pulse.ui.log.MealRun
import com.deb.pulse.ui.log.MealVisionPick
import com.deb.pulse.ui.log.MealVisionPrefs
import com.deb.pulse.ui.log.MealFlowUi
import com.deb.pulse.ui.log.MealPhoto
import com.deb.pulse.ui.log.MealStep
import com.deb.pulse.ui.log.VisionGate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/**
 * v0.9 logging: CRUD for every log metric, Health Connect write-through, the meal photo → AI estimate flow, ECG files
 * and supplement schedules. Every save goes LogStore.save → HcLogWriter.writeNow (background); the first save of an
 * HC-typed metric asks for that metric's HC permissions once ([permAsk] → the host launches the HC sheet →
 * [onPermResult] resyncs). Meal photos live in memory (previews) and `filesDir/logs/tmp` (camera shots) only until the
 * estimate returns or the flow is cancelled; then [wipePhotos] deletes them.
 */
class LogViewModel(app: Application) : AndroidViewModel(app) {
    private val store by lazy { LogStore.get(app) }
    private val writer by lazy { HcLogWriter.get(app) }
    private val hc by lazy { AndroidHcLogClient(app) }
    private val permPrefs by lazy { HcLogPermissionPrefs(app) }
    private val coachPrefs by lazy { CoachPrefs(app) }
    private val vault by lazy { KeyVault(app) }
    val prefs = LogPrefs(app)
    private val zone get() = ZoneId.systemDefault()

    private val _units = MutableStateFlow(prefs.units)
    val units = _units.asStateFlow()
    private val _cutoffs = MutableStateFlow(prefs.bmiCutoffs)
    val bmiCutoffs = _cutoffs.asStateFlow()
    fun setUnits(u: UnitSystem) { prefs.units = u; _units.value = u }
    fun setBmiCutoffs(c: BmiCutoffs) { prefs.bmiCutoffs = c; _cutoffs.value = c }

    // ------------------------------------------------------------------------------------------- reads

    private val historyFlows = mutableMapOf<MetricKey, StateFlow<List<HistoryEntry>>>()

    /** Collapsed, newest-first history of [key] (deleted + superseded hidden, ±2 min duplicates merged). */
    fun history(key: MetricKey): StateFlow<List<HistoryEntry>> = historyFlows.getOrPut(key) {
        if (key == MetricKey.BP) {
            viewModelScope.launch { runCatching { com.deb.pulse.data.BpHc.refresh(getApplication()) } }
            combine(store.observeHistory(key), com.deb.pulse.data.BpHc.records) { local, hc ->
                LogHistory.collapse(local + hc)
            }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
        } else {
            store.observeHistory(key).map { LogHistory.collapse(it) }.flowOn(Dispatchers.IO)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
        }
    }

    /** Derived BMI from the latest weight + height (never stored). */
    val bmi: StateFlow<BmiResult?> by lazy {
        bmiInputs.combine(_cutoffs) { r, c -> r.bmi(c) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    /**
     * v1.1 (shell): BMI inputs with their sources: newest weight of (logs, Health Connect) else profile bodyweight;
     * newest height of (logs, Health Connect, Settings → Profile height). See [com.deb.pulse.log.BmiInputs].
     */
    val bmiInputs: StateFlow<com.deb.pulse.log.BmiInputs.Resolved> by lazy {
        val app = getApplication<Application>()
        com.deb.pulse.data.ProfileBody.load(app)
        viewModelScope.launch { runCatching { com.deb.pulse.data.BodyHc.refresh(app) } }
        val logs = combine(store.observeHistory(MetricKey.WEIGHT, limit = 60), store.observeHistory(MetricKey.HEIGHT, limit = 20)) { w, h -> w + h }
        combine(logs, com.deb.pulse.data.BodyHc.latest, com.deb.pulse.data.ProfileBody.height,
            com.deb.pulse.train.data.AccountStore(app).account) { recs, hc, ph, acc ->
            com.deb.pulse.log.BmiInputs.resolve(recs, hc.weight, hc.height, acc.bodyweightKg, ph?.cm, ph?.ts ?: 0L)
        }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), com.deb.pulse.log.BmiInputs.Resolved(null, null))
    }

    /**
     * v1.3.2 meal plan: the Mifflin-St Jeor inputs, read from the profile's existing stores (weight/height as BMI resolves
     * them, age and sex from the profile settings). Read-only here; the Profile screen edits them.
     */
    val planProfile: StateFlow<com.deb.pulse.log.PlanProfile> by lazy {
        val app = getApplication<Application>()
        combine(bmiInputs, com.deb.pulse.data.Stores(app).settings) { b, st ->
            com.deb.pulse.log.PlanProfile.of(b.weight?.value, b.height?.value, st.profile.age, st.profile.sex)
        }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), com.deb.pulse.log.PlanProfile(null, null, null, null))
    }

    /** v1.3.2: the saved meal plans (each from its day on). */
    val mealPlans: StateFlow<com.deb.pulse.log.PlanHistory> by lazy {
        com.deb.pulse.ui.log.MealPlanStore.load(getApplication())
        com.deb.pulse.ui.log.MealPlanStore.history
    }
    fun saveMealPlan(p: com.deb.pulse.log.MealPlan) = viewModelScope.launch(Dispatchers.IO) { com.deb.pulse.ui.log.MealPlanStore.save(getApplication(), p) }
    fun clearMealPlan() = viewModelScope.launch(Dispatchers.IO) { com.deb.pulse.ui.log.MealPlanStore.clear(getApplication()) }

    val schedules: StateFlow<List<SupplementSchedule>> by lazy {
        store.observeSchedules().flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    }

    fun startOfToday(now: Long = System.currentTimeMillis()): Long = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()

    // ------------------------------------------------------------------------------------------- HC permission

    private val _permAsk = MutableStateFlow<Set<String>?>(null)
    /** Non-null = the host should launch [HcLogPermissions.contract] with these permissions now. */
    val permAsk = _permAsk.asStateFlow()
    private var permBefore: Set<String> = emptySet()

    fun onPermResult(after: Set<String>) {
        _permAsk.value = null
        val unlocked = HcLogPermissions.metricsUnlockedBy(permBefore, after)
        if (unlocked.isNotEmpty()) viewModelScope.launch(Dispatchers.IO) { runCatching { writer.resync(unlocked) } }
    }

    private suspend fun maybeAskPermissions(key: MetricKey) {
        if (HcLogPermissions.writeFor(key).isEmpty()) return
        val avail = runCatching { HealthConnectRepository.availability(getApplication()) }.getOrDefault(HcAvailability.NOT_INSTALLED)
        if (avail != HcAvailability.AVAILABLE) return
        val granted = runCatching { hc.granted() }.getOrDefault(emptySet())
        val ask = HcLogPermissions.toRequestOnSave(key, granted, permPrefs.asked())
        if (ask.isNotEmpty()) { permPrefs.markAsked(key); permBefore = granted; _permAsk.value = ask }
    }

    // ------------------------------------------------------------------------------------------- save / delete

    /**
     * Saves a new entry or an edit (an edit of an import forks into a MANUAL row that hides it, rule 4). Returns an
     * error message, or null on success. Validation errors block; warnings were already confirmed by the sheet.
     */
    suspend fun save(
        payload: LogPayload, ts: Long, notes: String?, existing: LogRecord? = null, source: SourceType = SourceType.MANUAL,
        confidence: Double? = null, attachments: List<AttachmentRow> = emptyList(), id: String? = null,
    ): String? = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val rec = when {
            existing == null -> LogRecords.create(payload, ts, now, zone, source, notes, confidence, id ?: LogIds.newId())
            existing.sourceType.isImport -> existing.forkAsManual(payload, now).let { it.copy(ts = ts, notes = notes) }
            else -> existing.edit(payload, now, ts, notes)
        }
        Validate.record(rec, now).errors.firstOrNull()?.let { return@withContext it.message }
        val saved = runCatching { store.save(rec, attachments) }.getOrElse { return@withContext "Couldn't save: ${it.message ?: it.javaClass.simpleName}" }
        maybeAskPermissions(saved.metricKey)
        viewModelScope.launch(Dispatchers.IO) { runCatching { writer.writeNow(saved) } }
        null
    }

    /** Fire-and-forget save for sheets; [done] gets the error (or null) on the main thread. */
    fun saveAsync(payload: LogPayload, ts: Long, notes: String?, existing: LogRecord? = null, done: (String?) -> Unit = {}) =
        viewModelScope.launch { done(save(payload, ts, notes, existing)) }

    data class Undo(val record: LogRecord, val outcome: DeleteOutcome, val text: String)
    private val _undo = MutableStateFlow<Undo?>(null)
    val undo = _undo.asStateFlow()
    private var undoJob: Job? = null

    /** Deletes an entry (soft until HC confirms, hard if it was never in HC) and offers Undo for 6 s. */
    fun delete(r: LogRecord) = viewModelScope.launch(Dispatchers.IO) {
        val out = runCatching { store.delete(r.id) }.getOrDefault(DeleteOutcome.NOT_FOUND)
        if (out == DeleteOutcome.NOT_FOUND) return@launch
        _undo.value = Undo(r, out, "Entry deleted")
        undoJob?.cancel()
        undoJob = viewModelScope.launch(Dispatchers.IO) {
            delay(6_000)
            _undo.value = null
            if (out == DeleteOutcome.PENDING_HC) runCatching { writer.syncPending() }
        }
    }

    fun undoDelete() = viewModelScope.launch(Dispatchers.IO) {
        val u = _undo.value ?: return@launch
        undoJob?.cancel(); _undo.value = null
        when (u.outcome) {
            DeleteOutcome.PENDING_HC, DeleteOutcome.TOMBSTONE -> runCatching { store.restore(u.record.id) }
            // Hard-deleted (never in HC): put it back as it was; it is dirty again, so the writer re-syncs it.
            else -> runCatching { store.save(u.record.copy(deletedAt = null, hcClientId = null, hcSyncedVersion = null), store.attachments(u.record.id)) }
        }
    }

    // ------------------------------------------------------------------------------------------- supplements

    fun saveSchedule(s: SupplementSchedule) = viewModelScope.launch(Dispatchers.IO) { runCatching { store.saveSchedule(s) } }
    fun deleteSchedule(s: SupplementSchedule) = viewModelScope.launch(Dispatchers.IO) { runCatching { store.deleteSchedule(s) } }

    /** Tick a dose taken / skipped, or clear it (status null). */
    fun dose(slot: DoseSlot, status: DoseStatus?) = viewModelScope.launch {
        val r = slot.record
        when {
            status == null && r != null -> withContext(Dispatchers.IO) { runCatching { store.delete(r.id) } }
            status == null -> Unit
            r != null -> save((r.payload as Supplement).copy(status = status), r.ts, r.notes, r)
            else -> {
                val s = slot.schedule
                save(Supplement(s.name, s.category, s.dose, s.unit, status, s.id), System.currentTimeMillis(), null)
            }
        }
    }

    // ------------------------------------------------------------------------------------------- ECG

    private val _ecgFiles = MutableStateFlow<List<EcgFile>>(emptyList())
    val ecgFiles = _ecgFiles.asStateFlow()
    private var ecgRemoved = mutableListOf<String>()

    fun startEcg(r: LogRecord?) = viewModelScope.launch(Dispatchers.IO) {
        ecgRemoved = mutableListOf()
        _ecgFiles.value = if (r == null) emptyList() else runCatching { store.attachments(r.id) }.getOrDefault(emptyList())
            .map { EcgFile(it.path.substringAfterLast('/'), it.mime, it.bytes, attachmentId = it.id) }
    }

    fun pickEcg(uris: List<Uri>) = viewModelScope.launch(Dispatchers.IO) {
        val cr = getApplication<Application>().contentResolver
        val picked = uris.map { u ->
            var name = "ECG file"; var size: Long? = null
            runCatching {
                cr.query(u, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                    if (c.moveToFirst()) { name = c.getString(0) ?: name; size = c.getLong(1).takeIf { it > 0 } }
                }
            }
            EcgFile(name, cr.getType(u) ?: "application/octet-stream", size, uri = u)
        }
        _ecgFiles.value = (_ecgFiles.value + picked).take(Validate.MAX_ATTACHMENTS)
    }

    fun removeEcgFile(f: EcgFile) { f.attachmentId?.let { ecgRemoved += it }; _ecgFiles.value = _ecgFiles.value - f }

    /** Copies the newly picked files into app storage (atomic), then saves the ECG entry with every kept file id. */
    suspend fun saveEcg(p: Ecg, ts: Long, notes: String?, existing: LogRecord?, newFiles: List<EcgFile>): String? = withContext(Dispatchers.IO) {
        val id = existing?.id ?: LogIds.newId()
        val cr = getApplication<Application>().contentResolver
        val staged = newFiles.mapNotNull { f ->
            runCatching {
                val kind = if (f.mime.contains("pdf")) AttachmentKind.ECG_PDF else AttachmentKind.ECG_IMG
                cr.openInputStream(f.uri!!)!!.use { store.stageAttachment(id, kind, f.mime, it) }
            }.getOrNull()
        }
        if (staged.size < newFiles.size) return@withContext "Couldn't copy one of the files. Try attaching it again."
        val err = save(p.copy(attachmentIds = p.attachmentIds + staged.map { it.id }), ts, notes, existing, attachments = staged, id = id)
        if (err == null && ecgRemoved.isNotEmpty()) runCatching { store.removeAttachments(ecgRemoved.toList()) }
        err
    }

    // ------------------------------------------------------------------------------------------- meal flow

    private val _meal = MutableStateFlow(MealFlowUi())
    val meal = _meal.asStateFlow()
    private var mealJob: Job? = null
    private var mealExisting: LogRecord? = null
    private val tmpDir: File get() = ImagePrep.tempDir(getApplication<Application>().filesDir)
    private val mealPrefs by lazy { MealVisionPrefs(getApplication()) }

    /** v1.0: Settings → Logs → Meal estimate ("auto" or a provider id). */
    private val _mealProvider = MutableStateFlow(MealVisionPick.AUTO)
    val mealProvider: StateFlow<String> = _mealProvider.asStateFlow()
    init { viewModelScope.launch(Dispatchers.IO) { _mealProvider.value = mealPrefs.provider } }
    // v1.0 wave B (R-meal-2): the photo slots survive process death. Every change to the photos / meal type / hint is
    // written to the session manifest in logs/tmp. drop(1): the fresh VM's empty initial state must not delete the
    // manifest before [ensureMeal] restores it.
    init {
        viewModelScope.launch(Dispatchers.IO) {
            meal.map { Triple(it.photos.map { p -> p.file }, it.mealType, it.hint) }.distinctUntilChanged().drop(1)
                .collect { runCatching { com.deb.pulse.ui.log.MealSession.save(tmpDir, _meal.value) } }
        }
    }
    fun setMealProvider(id: String) {
        mealPrefs.provider = id; _mealProvider.value = mealPrefs.provider
        viewModelScope.launch(Dispatchers.IO) { val g = visionGate(); _meal.value = _meal.value.copy(gate = g) }
    }

    /** Providers with a saved key, for the Meal estimate chips. */
    fun mealProviderOptions(): List<MealProviderOption> = CoachProvider.entries.filter { vault.has(it) }
        .map { MealProviderOption(it.id, it.short, coachPrefs.model(it)) }

    /** Who meal photos go to right now ("Google AI Studio · gemini-3.8-flash"), null when none can read them. */
    fun mealProviderNow(): String? = visionGate().takeIf { it.ok }?.let { "${it.providerLabel} · ${it.modelId}" }

    private fun mealEnv() = MealVisionPick.Env(
        coachEnabled = coachPrefs.enabled, coachProvider = coachPrefs.provider,
        hasKey = { p -> !runCatching { vault.load(p) }.getOrNull().isNullOrBlank() },
        model = { p -> coachPrefs.model(p) }, base = coachPrefs.base,
        support = { p, m -> Vision.support(p, m, coachPrefs.kv, coachPrefs.base.takeIf { p == CoachProvider.CUSTOM }) },
    )

    /** Dynamically follows the active AI Coach provider (falling back to another saved vision provider if needed). */
    fun visionGate(): VisionGate = MealVisionPick.choose(MealVisionPick.AUTO, mealEnv())

    /** v1.0: the key field on the "needs a vision model" card saves a Google AI Studio key (shared with voice + coach). */
    fun saveMealKey(key: String) = viewModelScope.launch(Dispatchers.IO) {
        val k = key.trim(); if (k.isEmpty()) return@launch
        runCatching { vault.save(CoachProvider.GEMINI, k) }
        val g = visionGate()
        val cur = _meal.value
        _meal.value = cur.copy(gate = g, step = if (cur.step == MealStep.ERROR && cur.errorInfo?.kind == MealError.Kind.NO_VISION) MealStep.PICK else cur.step,
            error = if (cur.errorInfo?.kind == MealError.Kind.NO_VISION) null else cur.error,
            errorInfo = if (cur.errorInfo?.kind == MealError.Kind.NO_VISION) null else cur.errorInfo)
    }

    /**
     * Opens the photo flow fresh. Only this flow's own leftover photos are deleted, never the whole temp dir: a camera
     * shot can land there while the flow restarts (process death on HyperOS); wipeStale at app start sweeps orphans.
     */
    fun startMeal(cameraAvailable: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        mealJob?.cancel(); mealJob = null
        _meal.value.photos.forEach { p -> runCatching { ImagePrep.deleteStaged(p.file, tmpDir) } }
        mealExisting = null
        val now = System.currentTimeMillis()
        _meal.value = MealFlowUi(mealType = MealDraft.guessType(now, zone), gate = visionGate(), ts = now, cameraAvailable = cameraAvailable)
    }

    /** Returning to the flow after a recreation: a fresh ViewModel (process death) gets its gate; nothing is reset. */
    fun ensureMeal(cameraAvailable: Boolean) = viewModelScope.launch(Dispatchers.IO) {
        if (_meal.value.ts != 0L) return@launch
        val now = System.currentTimeMillis()
        val g = visionGate()
        // v1.0 wave B (R-meal-2): bring back the photos a killed process left staged (never resumes an estimate)
        val saved = runCatching { com.deb.pulse.ui.log.MealSession.restore(tmpDir) }.getOrNull()
        _meal.update { cur ->
            if (cur.ts != 0L) cur
            else com.deb.pulse.ui.log.MealEngine.restore(cur.copy(mealType = MealDraft.guessType(now, zone), gate = g, ts = now, cameraAvailable = cameraAvailable),
                saved, LogIds::newId) { f -> ImagePrep.preview(f)?.asImageBitmap() }
        }
    }

    /** Opens the editor for a typed meal (no photos). */
    fun startManualMeal() {
        val now = System.currentTimeMillis()
        mealJob?.cancel(); mealJob = null
        wipePhotos()
        val cur = _meal.value
        mealExisting = null
        _meal.value = cur.copy(step = MealStep.REVIEW, photos = emptyList(), draft = MealDraft.manual(if (cur.ts == 0L) MealDraft.guessType(now, zone) else cur.mealType),
            ts = if (cur.ts == 0L) now else cur.ts, error = null, errorInfo = null, pickError = null)
    }

    /** Opens an existing meal entry in the editor. */
    fun editMeal(r: LogRecord) {
        val m = r.payload as? Meal ?: return
        mealExisting = r
        _meal.value = MealFlowUi(step = MealStep.REVIEW, draft = MealDraft.of(r.id, m, r.sourceType, r.confidence, r.notes), ts = r.ts, mealType = m.mealType)
    }

    val editingMeal: LogRecord? get() = mealExisting

    fun mealType(t: com.deb.pulse.log.MealType) { _meal.value = _meal.value.copy(mealType = t) }
    fun mealHint(h: String) { _meal.value = _meal.value.copy(hint = h) }
    fun mealDraft(d: MealDraft) { _meal.value = _meal.value.copy(draft = d) }
    fun mealTs(ts: Long) { _meal.value = _meal.value.copy(ts = ts) }

    /** A file in logs/tmp for TakePicture (the host turns it into a FileProvider uri). */
    fun newCameraFile(): File = File(tmpDir.also { it.mkdirs() }, "meal-${LogIds.newId()}.jpg")

    /**
     * v1.0 fix: each picked photo is staged (copied into logs/tmp while the picker's read grant is fresh; a camera
     * shot is already there) and previewed from that file. A photo that can't be read or decoded isn't added and the
     * reason is shown under the slots, before anything is sent.
     */
    fun addPhotos(uris: List<Uri>, fromCamera: Boolean) {
        if (uris.isEmpty()) return
        _meal.value = _meal.value.copy(staging = true, pickError = null)
        viewModelScope.launch(Dispatchers.IO) {
            val app = getApplication<Application>()
            val room = (Vision.MAX_IMAGES - _meal.value.photos.size).coerceAtLeast(0)
            val added = ArrayList<MealPhoto>()
            var err: String? = if (uris.size > room) Vision.MSG_CAP else null
            for (u in uris.take(room)) {
                when (val st = ImagePrep.stage(app, u, tmpDir)) {
                    is ImagePrep.Staged.Failed -> err = st.reason
                    is ImagePrep.Staged.Ok -> {
                        val pv = runCatching { ImagePrep.decodeUpright(st.file, 384) }.getOrNull()
                        if (pv is ImagePrep.Decoded.Ok) added += MealPhoto(LogIds.newId(), u, pv.bitmap.asImageBitmap(), fromCamera, st.file)
                        else { err = (pv as? ImagePrep.Decoded.Failed)?.reason ?: ImagePrep.MSG_FORMAT; st.file.delete() }
                    }
                }
            }
            CoachLog.line("meal photos: picked=${uris.size} added=${added.size}${err?.let { " err=${it.take(40)}" } ?: ""}")
            _meal.update { cur ->
                cur.copy(photos = (cur.photos + added).take(Vision.MAX_IMAGES), staging = false, pickError = err,
                    step = if (cur.step == MealStep.ERROR || cur.step == MealStep.PICK) MealStep.PICK else cur.step,
                    error = if (cur.step == MealStep.ERROR) null else cur.error, errorInfo = if (cur.step == MealStep.ERROR) null else cur.errorInfo)
            }
        }
    }

    /** TakePicture cancelled: delete the empty target file. */
    fun wipeStaleCamera(u: Uri?) { u?.lastPathSegment?.let { runCatching { ImagePrep.deleteStaged(File(tmpDir, it), tmpDir) } } }

    fun removePhoto(id: String) {
        val p = _meal.value.photos.firstOrNull { it.id == id } ?: return
        runCatching { ImagePrep.deleteStaged(p.file, tmpDir) }
        _meal.value = _meal.value.copy(photos = _meal.value.photos - p, pickError = null)
    }

    /** Estimate tapped: consent first (once per provider that receives the photos), then analyse. */
    fun analyse() {
        val ui = _meal.value
        if (ui.photos.isEmpty() || ui.staging) return
        if (!ui.gate.ok) { _meal.value = MealEngine.after(ui, MealEngine.run(ui.gate, emptyList(), ui.mealType, { ImagePrep.Result.Failed("") }) { CoachClient.Outcome.Failed(0, "") }); return }
        val pid = ui.gate.provider?.id ?: return
        if (!prefs.mealConsent(pid)) { _meal.value = ui.copy(step = MealStep.CONSENT); return }
        runEstimate()
    }

    /** Retry after a failed estimate: the same photos (they're kept), no re-pick. */
    fun retryMeal() = analyse()

    fun consent(accept: Boolean) {
        val pid = _meal.value.gate.provider?.id
        if (accept && pid != null) { prefs.setMealConsent(pid, true); runEstimate() }
        else _meal.value = _meal.value.copy(step = MealStep.PICK)
    }

    private fun runEstimate() {
        val start = _meal.value
        _meal.value = start.copy(step = MealStep.ANALYSING, analysingSince = System.currentTimeMillis(), error = null, errorInfo = null)
        mealJob?.cancel()
        mealJob = viewModelScope.launch(Dispatchers.IO) {
            val freshGate = visionGate()
            if (freshGate != start.gate) _meal.update { it.copy(gate = freshGate) }
            val runUi = start.copy(gate = freshGate)
            val r = runCatching { estimate(runUi) }.getOrElse { MealRun.Failed(MealError(MealError.Kind.PROVIDER, "Couldn't estimate", "Something went wrong (${it.javaClass.simpleName}). Tap Retry.")) }
            if (!isActive) return@launch
            val next = if (r is MealRun.Failed && r.error.kind == MealError.Kind.NO_VISION) visionGate() else null
            CoachLog.line("meal estimate: ${if (r is MealRun.Failed) "failed ${r.error.kind}" else "ok"} via ${runUi.gate.provider?.id}/${runUi.gate.modelId}")
            _meal.value = MealEngine.after(_meal.value, r, next)   // photos kept either way
        }
    }

    private fun estimate(ui: MealFlowUi): MealRun {
        val g = ui.gate
        val p = g.provider ?: return MealEngine.run(g.copy(ok = false), emptyList(), ui.mealType, { ImagePrep.Result.Failed("") }) { CoachClient.Outcome.Failed(0, "") }
        val model = Vision.modelFor(g.modelId, p) ?: return MealRun.Failed(MealError(MealError.Kind.PROVIDER, "Free model", Vision.MSG_FREE))
        val key = runCatching { vault.load(p) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return MealRun.Failed(MealError(MealError.Kind.PROVIDER, "No key", "The ${g.providerLabel} key is missing. Add it in Settings → AI coach, or type the meal in."))
        val base = coachPrefs.base.takeIf { p == CoachProvider.CUSTOM }
        val plan = if (p == CoachProvider.OPENCODE) coachPrefs.plan else com.deb.pulse.coach.CoachPlan.DEFAULT
        val client = VisionClient(UrlCoachHttp(), Coach.userAgent(com.deb.pulse.BuildConfig.VERSION_NAME), coachPrefs.kv) { CoachLog.line(it) }
        val session = Coach.mealSession(java.util.UUID.randomUUID().toString())
        val probe: (() -> Boolean?) = {
            if (Vision.cachedProbe(coachPrefs.kv, p, model.id, base) != null) null
            else when (client.probe(model, key, plan, session, p, base).result) {
                VisionClient.Probe.NO_VISION, VisionClient.Probe.WRONG -> false
                VisionClient.Probe.OK -> true
                VisionClient.Probe.ERROR -> null
            }
        }
        return MealEngine.run(g, ui.photos.mapNotNull { it.file }, ui.mealType, { f -> ImagePrep.prepare(f) }, probe) { images ->
            client.estimate(model, key, images, ui.hint.trim().ifEmpty { null }, plan, session, p, base)
        }
    }

    /** Cancel on the analysing screen (or the consent sheet): stop the estimate, KEEP the photos (v1.0). */
    fun cancelMeal() {
        mealJob?.cancel(); mealJob = null
        _meal.value = com.deb.pulse.ui.log.MealEngine.cancel(_meal.value)
    }

    /** Leaving the meal flow: cancel, delete the photos, forget the draft. */
    fun closeMeal() { mealJob?.cancel(); mealJob = null; wipePhotos(); mealExisting = null; _meal.value = MealFlowUi() }

    /** Deletes every staged photo (camera shots and picker copies) and drops the previews (Deb: photos never kept). */
    fun wipePhotos() {
        runCatching { ImagePrep.wipeTemp(tmpDir) }
        _meal.value = _meal.value.copy(photos = emptyList())
    }

    /** Saves the reviewed meal. Returns an error or null; on success the flow resets. */
    suspend fun saveMeal(): String? {
        val ui = _meal.value
        val d = ui.draft ?: return "Nothing to save"
        _meal.value = ui.copy(saving = true)
        val err = save(d.toPayload(), ui.ts, d.notes.trim().ifEmpty { null }, mealExisting, d.sourceType, d.confidence)
        if (err == null) wipePhotos() // v1.0: photos go once the estimate is saved
        _meal.value = if (err == null) MealFlowUi() else _meal.value.copy(saving = false, error = err)
        if (err == null) mealExisting = null
        return err
    }

    override fun onCleared() { wipePhotos() }
}
