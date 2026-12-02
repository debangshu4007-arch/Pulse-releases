package com.deb.pulse.ui

import android.app.Activity
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.deb.pulse.score.Sex
import com.deb.pulse.train.Exercise
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.Folder
import com.deb.pulse.train.Ids
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.Routine
import com.deb.pulse.train.RoutineEditor
import com.deb.pulse.train.Summary
import com.deb.pulse.train.TrainMath
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutOps
import com.deb.pulse.train.WorkoutSummary
import com.deb.pulse.train.data.Account
import com.deb.pulse.train.data.AccountMode
import com.deb.pulse.train.data.Cloud
import com.deb.pulse.train.data.HealthWorkouts
import com.deb.pulse.train.data.RestTimer
import com.deb.pulse.train.data.TrainRepository
import com.deb.pulse.train.data.WorkoutSession
import com.deb.pulse.train.SessionEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the finish screen shows; HR/strain and the Health Connect write fill in after the workout is saved. */
data class FinishState(
    val workoutId: String,
    val summary: WorkoutSummary,
    val strainState: String = "Reading heart rate…",
    val hcState: String = "Saving to Health Connect…",
)

/** What the live-workout screen needs (lets the screen be rendered in JVM tests with a fake). */
interface WorkoutActions {
    fun typeOf(id: String): ExerciseType
    fun name(id: String): String
    fun exercise(id: String): Exercise?
    fun previous(exerciseId: String): List<LoggedSet>
    fun edit(f: (Workout, Long) -> Workout)
    fun toggleSet(uid: String, index: Int, prev: LoggedSet?): Boolean
    fun addExercises(ids: List<String>)
    fun swapExercise(uid: String, id: String)
    fun saveCustomExercise(name: String, primary: String, secondary: List<String>, equipment: String, type: ExerciseType, onSaved: (Exercise) -> Unit)
    fun setShowRpe(on: Boolean)
    fun finishWorkout()
    fun discard()
    fun ensureService()

    // v1.2 (roadmap/v1.2/hevy.md); defaults keep test fakes and renders compiling.
    /** The routine a workout was started from, if it still exists. */
    fun routine(id: String?): Routine? = null
    /** "Update routine" on a swap: swaps in the workout and replaces the slot in its routine too. */
    fun swapForGood(uid: String, id: String) = swapExercise(uid, id)
    /** Pinned routine note for routine slot [slot], edited from the live workout. */
    fun setRoutineNote(routineId: String, slot: String, note: String) {}
}

class TrainViewModel(app: Application) : AndroidViewModel(app), WorkoutActions {
    val repo = TrainRepository.get(app)
    private val hc = HealthWorkouts(app)

    val library = repo.library
    val workouts = repo.workouts
    val routines = repo.routines
    val folders = repo.folders
    val active = repo.active
    val account: StateFlow<Account> = repo.accounts.account.stateIn(viewModelScope, SharingStarted.Eagerly, Account())

    private val _finish = MutableStateFlow<FinishState?>(null)
    val finish = _finish.asStateFlow()

    private val _toast = MutableStateFlow<String?>(null)
    val toast = _toast.asStateFlow()
    fun clearToast() { _toast.value = null }

    /** v1.0: Finish / post-process run once at a time (see OnceGate). */
    private val gate = com.deb.pulse.train.OnceGate()
    private companion object { const val FINISH = "finish" }

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    val cloudAvailable: Boolean get() = Cloud.available(getApplication())

    init {
        repo.onLocalChange = { viewModelScope.launch { if (account.value.mode == AccountMode.GOOGLE) syncNow(quiet = true) } }
        viewModelScope.launch {
            val a = repo.accounts.current()
            if (a.mode == AccountMode.GOOGLE && Cloud.signedIn(getApplication())) syncNow(quiet = true)
            // v0.5: a workout that survived a force quit is NOT resumed silently (no ghost timer): the repository
            // marks it INTERRUPTED and the app shows "Resume workout / Discard".
            repo.loadActive()
            // The Fitbit syncs heart rate to Google Health in batches: retry strain / the Health Connect write for
            // workouts from the last 48 h that are still missing them.
            kotlinx.coroutines.delay(4_000)
            val cutoff = now() - 48 * 3_600_000L
            workouts.value.filter { (it.endedAt ?: 0) > cutoff && (it.avgHr == null || !it.hcWritten) }.take(5).forEach { postProcess(it.id, quiet = true).join() }
        }
    }

    override fun typeOf(id: String): ExerciseType = repo.typeOf(id)
    override fun name(id: String): String = repo.name(id)
    override fun exercise(id: String): Exercise? = repo.exercise(id)

    private fun now() = System.currentTimeMillis()

    // ---------------------------------------------------------------- account
    fun createLocal(name: String, age: Int, sex: Sex, bodyweight: Double?) = viewModelScope.launch {
        repo.saveProfile(name, age, sex, bodyweight)
        repo.accounts.setMode(AccountMode.LOCAL)
    }

    /** Google sign-in (Credential Manager → Firebase Auth). On success the account becomes GOOGLE and local data uploads. */
    fun signInGoogle(activity: Activity, onResult: (Cloud.SignIn) -> Unit) = viewModelScope.launch {
        _busy.value = true
        val r = Cloud.signIn(activity)
        if (r is Cloud.SignIn.Ok) {
            repo.accounts.setMode(AccountMode.GOOGLE, r.email)
            if (repo.accounts.current().name.isBlank() && !r.name.isNullOrBlank()) {
                val p = repo.profile(); repo.saveProfile(r.name, p.age, Sex.parse(p.sex), p.bodyweightKg)
            }
            syncNow()
        }
        _busy.value = false
        onResult(r)
    }

    fun signOut() = viewModelScope.launch {
        Cloud.signOut(getApplication())
        repo.accounts.setMode(AccountMode.LOCAL)
        _toast.value = "Signed out. Your data stays on this phone."
    }

    fun syncNow(quiet: Boolean = false) = viewModelScope.launch {
        val r = Cloud.sync(getApplication(), repo)
        repo.accounts.setSync(if (r.ok) now() else null, r.message)
        if (!quiet) _toast.value = r.message
    }

    fun saveProfile(name: String, age: Int, sex: Sex, bodyweight: Double?, birthDate: java.time.LocalDate? = null) = viewModelScope.launch { repo.saveProfile(name, age, sex, bodyweight, birthDate) }
    override fun setShowRpe(on: Boolean) { viewModelScope.launch { repo.accounts.setShowRpe(on) } }

    fun export(uri: Uri) = viewModelScope.launch {
        val r = runCatching {
            val text = repo.exportJson()
            withContext(Dispatchers.IO) { getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) } }
        }
        _toast.value = if (r.isSuccess) "Backup saved" else "Export failed: ${r.exceptionOrNull()?.message}"
    }

    fun import(uri: Uri) = viewModelScope.launch {
        val r = runCatching {
            val text = withContext(Dispatchers.IO) { getApplication<Application>().contentResolver.openInputStream(uri)!!.use { it.readBytes().decodeToString() } }
            repo.importJson(text)
        }
        _toast.value = r.fold({ "Imported · $it item(s) updated" }, { "Import failed: ${it.message}" })
    }

    // ---------------------------------------------------------------- routines
    fun saveRoutine(r: Routine) = viewModelScope.launch { repo.saveRoutine(r.copy(updatedAt = now())) }
    fun deleteRoutine(r: Routine) = viewModelScope.launch { repo.deleteRoutine(r) }
    fun duplicateRoutine(r: Routine) = viewModelScope.launch {
        repo.saveRoutine(r.copy(id = Ids.new("r_"), name = r.name + " (copy)", exercises = r.exercises.map { it.copy(uid = Ids.new("x_")) }, updatedAt = now()))
    }
    fun moveRoutine(r: Routine, delta: Int) = viewModelScope.launch {
        val list = routines.value.filter { it.folderId == r.folderId }
        val i = list.indexOfFirst { it.id == r.id }; val j = i + delta
        if (i < 0 || j !in list.indices) return@launch
        val m = list.toMutableList(); m.add(j, m.removeAt(i))
        m.forEachIndexed { k, x -> if (x.order != k) repo.saveRoutine(x.copy(order = k, updatedAt = now())) }
    }
    fun newFolder(name: String) = viewModelScope.launch { repo.saveFolder(Folder(Ids.new("f_"), name.ifBlank { "Folder" }, folders.value.size, now())) }
    fun renameFolder(f: Folder, name: String) = viewModelScope.launch { repo.saveFolder(f.copy(name = name, updatedAt = now())) }
    fun deleteFolder(f: Folder) = viewModelScope.launch { repo.deleteFolder(f) }
    override fun saveCustomExercise(name: String, primary: String, secondary: List<String>, equipment: String, type: ExerciseType, onSaved: (Exercise) -> Unit) {
        viewModelScope.launch {
            val e = Exercise(Ids.new("c_"), name.trim(), primary, secondary, equipment, type, custom = true, updatedAt = now())
            repo.saveExercise(e); onSaved(e)
        }
    }
    fun deleteCustomExercise(e: Exercise) = viewModelScope.launch { repo.deleteExercise(e) }

    // ---------------------------------------------------------------- live workout
    private fun write(w: Workout) = repo.saveActive(w)
    private fun cur(): Workout? = active.value

    fun startEmpty() = viewModelScope.launch {
        if (repo.loadActive() != null) return@launch // never overwrite a workout that is still loading from disk
        repo.saveActive(WorkoutOps.empty(now(), repo.bodyweight()))
        WorkoutSession.dispatch(getApplication(), SessionEvent.Start)
    }

    fun startRoutine(r: Routine) = viewModelScope.launch {
        if (repo.loadActive() != null) return@launch
        repo.saveActive(WorkoutOps.fromRoutine(r, workouts.value, now(), repo.bodyweight()))
        WorkoutSession.dispatch(getApplication(), SessionEvent.Start)
    }

    override fun ensureService() { if (cur() != null) WorkoutSession.dispatch(getApplication(), SessionEvent.EnsureService) }

    /** "Resume workout" on the prompt after a force quit. */
    fun resumeInterrupted() { if (cur() != null) WorkoutSession.dispatch(getApplication(), SessionEvent.Resume) }

    val session = WorkoutSession.state

    override fun edit(f: (Workout, Long) -> Workout) { val w = cur() ?: return; write(f(w, now())) }

    override fun previous(exerciseId: String): List<LoggedSet> {
        val w = cur(); return TrainMath.previousSets(workouts.value, exerciseId, w?.startedAt ?: Long.MAX_VALUE, w?.id)
    }

    /** Returns true when the set became done (the screen fires the haptic and starts the rest timer). */
    override fun toggleSet(uid: String, index: Int, prev: LoggedSet?): Boolean {
        val w = cur() ?: return false
        val (nw, done) = WorkoutOps.toggleDone(w, uid, index, prev, now())
        write(nw)
        if (done) {
            val rest = WorkoutOps.restAfter(nw, uid)
            val e = nw.exercises.firstOrNull { it.uid == uid }
            if (rest > 0 && e != null) RestTimer.start(rest, name(e.exerciseId))
        }
        return done
    }

    override fun addExercises(ids: List<String>) = edit { w, t -> ids.fold(w) { acc, id -> WorkoutOps.addExercise(acc, id, workouts.value, t) } }
    override fun swapExercise(uid: String, id: String) = edit { w, t -> WorkoutOps.swapExercise(w, uid, id, workouts.value, t) }

    override fun routine(id: String?): Routine? = id?.let { rid -> routines.value.firstOrNull { it.id == rid } }

    override fun swapForGood(uid: String, id: String) {
        val w = cur() ?: return
        val e = w.exercises.firstOrNull { it.uid == uid } ?: return
        val r = routine(w.routineId)
        swapExercise(uid, id)
        if (r != null) RoutineEditor.swapForGood(r, e.slot, e.exerciseId, id, now())?.let { nr -> viewModelScope.launch { repo.saveRoutine(nr) } }
    }

    override fun setRoutineNote(routineId: String, slot: String, note: String) {
        val r = routine(routineId) ?: return
        viewModelScope.launch { repo.saveRoutine(RoutineEditor.setNote(r, slot, com.deb.pulse.train.Notes.clean(note), now())) }
    }

    /** Stops the elapsed clock, rest timer, service and notification at once and deletes the draft. */
    /** v1.0: refused while a Finish is saving (the draft would be deleted under it). Works from any phase, so the
     *  Train card, the live screen and the resume prompt all end in IDLE with no draft and no prompt. */
    override fun discard() {
        if (gate.busy(FINISH)) return
        com.deb.pulse.ui.train.LiveWorkoutRequests.openFinish = false
        WorkoutSession.dispatch(getApplication(), SessionEvent.Discard)
    }

    override fun finishWorkout() { viewModelScope.launch { finishNow() } }

    private suspend fun finishNow() {
        if (!gate.begin(FINISH)) return // double tap: one save, one post-process, one Health Connect write
        try {
            val w = cur() ?: return
            // v1.0: ticked sets + filled-in unticked sets are saved; untouched / empty ones are dropped.
            // v1.0.1: a quick-started "Workout" of one sport / cardio activity takes its name ("Tennis")
            val done = com.deb.pulse.train.Activities.autoName(WorkoutOps.finish(w, now(), ::typeOf), ::name)
            if (done.exercises.isEmpty()) { _toast.value = "No sets ticked yet: tick a set's ✓ to save it, or discard the workout"; return }
            val summary = Summary.of(done, workouts.value, ::typeOf)
            repo.saveWorkout(done)
            _finish.value = FinishState(done.id, summary) // before clearing, so the screen goes straight to the summary
            WorkoutSession.dispatch(getApplication(), SessionEvent.Finish)
            postProcess(done.id)
        } finally { gate.end(FINISH) }
    }

    fun dismissFinish() { _finish.value = null }

    private fun workout(id: String) = workouts.value.firstOrNull { it.id == id }

    /** Health Connect write + workout strain from Fitbit HR; safe to call again (Retry / workout detail). */
    fun postProcess(id: String, quiet: Boolean = false) = viewModelScope.launch {
        // v1.0: one post-process per workout at a time (the 48 h retry at start, Finish and Retry can overlap).
        if (!gate.begin("pp:$id")) return@launch
        try { postProcessNow(id, quiet) } finally { gate.end("pp:$id") }
    }

    private suspend fun postProcessNow(id: String, quiet: Boolean) {
        // The saved workout reaches the StateFlow through Room; wait briefly for it.
        var w = workout(id)
        var tries = 0
        while (w == null && tries++ < 20) { kotlinx.coroutines.delay(100); w = workout(id) }
        if (w == null) return
        val settings = repo.stores.currentSettings()
        val rhr = runCatching { repo.stores.cache.first().scores.lastOrNull { it.restingHr != null }?.restingHr }.getOrNull()
        val hr = hc.strain(w, settings.profile, rhr)
        var updated = w
        if (hr.strain != null || hr.avg != null) updated = updated.copy(strain = hr.strain, avgHr = hr.avg, maxHr = hr.max, hrCoverageMin = hr.coverageMin)
        val hcMsg = if (settings.demoMode) "Demo mode: not written" else hc.write(updated, updated.exercises.map { name(it.exerciseId) })
        if (hcMsg == null) updated = updated.copy(hcWritten = true)
        if (updated != w) repo.saveWorkout(updated.copy(updatedAt = now()))
        _finish.value?.takeIf { it.workoutId == id }?.let {
            _finish.value = it.copy(
                strainState = hr.message ?: "",
                hcState = if (hcMsg == null) "Saved to Health Connect" else "Health Connect: $hcMsg",
            )
        }
        if (_finish.value?.workoutId != id && !quiet) _toast.value = when {
            hr.strain != null -> "Strain ${"%.1f".format(hr.strain)}" + if (hcMsg == null) " · saved to Health Connect" else ""
            else -> (hr.message ?: "") + (hcMsg?.let { " · $it" } ?: "")
        }
    }

    suspend fun canWriteHc() = hc.canWrite()
    val writePermission = setOf(HealthWorkouts.WRITE_EXERCISE)

    /** v1.1: deleting a workout also deletes the Health Connect session Pulse wrote for it (never another app's). */
    fun deleteWorkout(w: Workout) = viewModelScope.launch {
        repo.deleteWorkout(w)
        if (w.hcWritten) hc.deleteOwn(w.id)?.let { android.util.Log.w(HealthWorkouts.TAG, "delete HC: $it") }
    }
    fun saveAsRoutine(w: Workout) = viewModelScope.launch { repo.saveRoutine(RoutineEditor.fromWorkout(w, now())); _toast.value = "Saved as routine" }
    fun updateWorkout(w: Workout) = viewModelScope.launch { repo.saveWorkout(w.copy(updatedAt = now())) }

    // ---------------------------------------------------------------- v1.1 watch / Health Connect workouts
    private val importedStore = com.deb.pulse.train.data.ImportedStore(app)
    private val roomTimelines = com.deb.pulse.data.store.HealthStore(app).latestTimelines(400)
        .kotlinx_catch()
    private val fileTimelines = com.deb.pulse.data.TimelineStore(app).flow.kotlinx_catch()

    /** Workouts other apps recorded (watch via Google Health / Health Connect), edits applied, newest first. */
    /** v1.3: Apple Health export workouts (Settings › Import), re-read when the import store changes. */
    private val appleWorkouts = MutableStateFlow<List<com.deb.pulse.importer.apple.ImportedWorkout>>(emptyList())
    @Volatile private var appleStamp = -1L

    val imported: StateFlow<List<com.deb.pulse.train.ImportedSession>> = kotlinx.coroutines.flow.combine(
        kotlinx.coroutines.flow.combine(importedStore.hc, roomTimelines, fileTimelines, appleWorkouts) { h, r, f, a ->
            ImportSources(h, com.deb.pulse.train.Imported.fromTimelines((r + f).values), a)
        },
        workouts, importedStore.edits, importedStore.hr,
    ) { src, ws, edits, hr ->
        val h = src.hc
        val tl = src.timelines
        // v1.3: Apple workouts last (lowest priority), minus any another source / a Pulse workout already covers
        val apple = com.deb.pulse.importer.apple.AppleHealthLink.sessions(src.apple, h + tl, ws)
        com.deb.pulse.train.Imported.merge(listOf(h, tl, apple), ws, edits, hr)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** v1.3: reloads the Apple import (workouts → History) and copies its weights into the Weight log once per import. */
    private suspend fun loadApple() = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        val st = com.deb.pulse.importer.apple.AppleHealthStore.stamp(app)
        if (st == appleStamp) return@withContext
        appleStamp = st
        appleWorkouts.value = if (st == 0L) emptyList() else com.deb.pulse.importer.apple.AppleHealthStore.workouts(app)
        runCatching { com.deb.pulse.importer.apple.AppleHealthLink.syncWeights(app) }
    }

    /** The session just hidden from History (undo bar), null when there is nothing to undo. */
    private val _lastHidden = MutableStateFlow<com.deb.pulse.train.ImportedSession?>(null)
    val lastHidden = _lastHidden.asStateFlow()

    private var importedReading = false

    /** Reads the last 120 days of Health Connect sessions (at most every 5 min unless [force]). */
    fun refreshImported(force: Boolean = false) = viewModelScope.launch {
        importedStore.load()
        runCatching { loadApple() }
        if (importedReading || (!force && now() - importedStore.hcReadAt < 5 * 60_000L)) return@launch
        importedReading = true
        try {
            val to = java.time.Instant.ofEpochMilli(now()); val from = to.minus(java.time.Duration.ofDays(120))
            hc.readSessions(from, to)?.let { importedStore.setHc(it, now()) }
        } finally { importedReading = false }
    }

    private fun session(key: String) = imported.value.firstOrNull { it.key == key }

    fun renameImported(key: String, name: String) = viewModelScope.launch {
        val s = session(key) ?: return@launch
        importedStore.setEdits(com.deb.pulse.train.Imported.upsert(importedStore.edits.value, s, now(), name = name.trim()))
    }

    fun changeImportedSport(key: String, sportId: String) = viewModelScope.launch {
        val s = session(key) ?: return@launch
        val list = com.deb.pulse.train.Imported.withSport(importedStore.edits.value, s, sportId, now())
        importedStore.setEdits(list)
    }

    /** Hides a session another app recorded (Pulse can't delete it from Health Connect); [undoHide] brings it back. */
    fun hideImported(key: String) = viewModelScope.launch {
        val s = session(key) ?: return@launch
        importedStore.setEdits(com.deb.pulse.train.Imported.upsert(importedStore.edits.value, s, now(), hidden = true))
        _lastHidden.value = s
    }

    fun undoHide() = viewModelScope.launch {
        val s = _lastHidden.value ?: return@launch
        _lastHidden.value = null
        importedStore.setEdits(com.deb.pulse.train.Imported.upsert(importedStore.edits.value, s, now(), hidden = false))
    }

    fun clearUndo() { _lastHidden.value = null }

    /** Heart rate + strain for a session the source gave none for (read once from Health Connect, kept). */
    fun readImportedHr(key: String) = viewModelScope.launch {
        val s = session(key) ?: return@launch
        if (s.strain != null && s.avgHr != null) return@launch
        if (!gate.begin("imp:$key")) return@launch
        try {
            val settings = repo.stores.currentSettings()
            val rhr = runCatching { repo.stores.cache.first().scores.lastOrNull { it.restingHr != null }?.restingHr }.getOrNull()
            val r = hc.strain(Workout(s.key, s.title, startedAt = s.start, endedAt = s.end), settings.profile, rhr)
            if (r.avg != null) importedStore.putHr(s.key, com.deb.pulse.train.SessionHr(r.strain, r.avg, r.max))
        } finally { gate.end("imp:$key") }
    }

    // ---------------------------------------------------------------- v1.1 Log activity
    private val actPrefs = com.deb.pulse.train.data.ActivityPrefs(app)
    private val _timer = MutableStateFlow(actPrefs.timer)
    /** Running "Log activity" timer: activity id + start (survives leaving the screen / app). */
    val activityTimer = _timer.asStateFlow()
    fun startActivityTimer(id: String) { actPrefs.timer = id to now(); _timer.value = actPrefs.timer }
    fun stopActivityTimer() { actPrefs.timer = null; _timer.value = null }

    private val _layout = MutableStateFlow(actPrefs.layout)
    val activitiesLayout = _layout.asStateFlow()
    fun setActivitiesLayout(l: com.deb.pulse.train.ActLayout) { actPrefs.layout = l; _layout.value = l }

    /** Saves one sport / cardio session, then reads its heart rate / strain and writes it to Health Connect. */
    fun logActivity(id: String, startedAt: Long, endedAt: Long, km: Double?, notes: String, onSaved: (String) -> Unit = {}) = viewModelScope.launch {
        val w = com.deb.pulse.train.ActivityLog.build(id, name(id), startedAt, endedAt, km, notes, repo.bodyweight(), now())
        if (w == null) { _toast.value = "A session needs at least 1 minute"; return@launch }
        repo.saveWorkout(w)
        if (_timer.value?.first == id) stopActivityTimer()
        onSaved(w.id)
        postProcess(w.id, quiet = true)
    }

    /** Live heart rate while the timer runs (Health Connect; the watch syncs in batches, so it can lag). */
    /** v1.3.2: age / sex for the activity timer's zone and strain estimate. */
    suspend fun userProfile(): com.deb.pulse.score.UserProfile = runCatching { repo.stores.currentSettings().profile }.getOrDefault(com.deb.pulse.score.UserProfile())

    suspend fun liveHr(startedAt: Long): HealthWorkouts.HrResult {
        val settings = repo.stores.currentSettings()
        val rhr = runCatching { repo.stores.cache.first().scores.lastOrNull { it.restingHr != null }?.restingHr }.getOrNull()
        return hc.strain(Workout("live", "live", startedAt = startedAt, endedAt = now()), settings.profile, rhr)
    }
}

/** v1.3: the four session sources of [TrainViewModel.imported] (Health Connect read, Room / file timelines, Apple import). */
private data class ImportSources(
    val hc: List<com.deb.pulse.train.ImportedSession>,
    val timelines: List<com.deb.pulse.train.ImportedSession>,
    val apple: List<com.deb.pulse.importer.apple.ImportedWorkout>,
)

private fun <T> kotlinx.coroutines.flow.Flow<Map<java.time.LocalDate, T>>.kotlinx_catch(): kotlinx.coroutines.flow.Flow<Map<java.time.LocalDate, T>> =
    onStart { emit(emptyMap()) }.catch { emit(emptyMap()) }
