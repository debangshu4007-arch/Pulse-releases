package com.deb.pulse.train.data

import android.content.Context
import com.deb.pulse.data.Stores
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.Doc
import com.deb.pulse.train.DocKind
import com.deb.pulse.train.Exercise
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.Folder
import com.deb.pulse.train.Profile
import com.deb.pulse.train.Routine
import com.deb.pulse.train.SyncMerge
import com.deb.pulse.train.TrainCodec
import com.deb.pulse.train.Workout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Process-wide training repository (Room is the source of truth). The live workout is a separate local-only row
 * ("ACTIVE") written on every change, so it survives the app being killed; it is never synced or exported.
 */
class TrainRepository private constructor(private val ctx: Context) {
    companion object {
        const val ACTIVE = "ACTIVE"
        @Volatile private var inst: TrainRepository? = null
        fun get(ctx: Context): TrainRepository = inst ?: synchronized(this) { inst ?: TrainRepository(ctx.applicationContext).also { inst = it } }
    }

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dao = TrainDb.get(ctx).docs()
    val accounts = AccountStore(ctx)
    val stores = Stores(ctx)
    val bundled: List<Exercise> by lazy { BundledLibrary.load(ctx) }

    /** Parsed-workout cache keyed by id+updatedAt so a keystroke in the live workout doesn't re-parse all history. */
    private val parsed = ConcurrentHashMap<String, Workout>()
    private fun parseWorkout(r: DocRow): Workout? {
        val k = r.id + "@" + r.updatedAt
        return parsed[k] ?: runCatching { TrainCodec.workout(JSONObject(r.json), r.updatedAt, r.deleted) }.getOrNull()?.also { parsed[k] = it }
    }

    val customExercises: StateFlow<List<Exercise>> = dao.observe(DocKind.EXERCISE.name)
        .map { rows -> rows.mapNotNull { runCatching { TrainCodec.exercise(JSONObject(it.json), it.updatedAt, it.deleted) }.getOrNull() } }
        .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    val library: StateFlow<List<Exercise>> = customExercises.map { c -> (bundled + c).sortedBy { it.name.lowercase() } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Finished workouts, newest first. */
    val workouts: StateFlow<List<Workout>> = dao.observe(DocKind.WORKOUT.name)
        .map { rows -> rows.mapNotNull(::parseWorkout).filter { it.endedAt != null } }
        .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    val folders: StateFlow<List<Folder>> = dao.observe(DocKind.FOLDER.name)
        .map { rows -> rows.mapNotNull { runCatching { TrainCodec.folder(JSONObject(it.json), it.updatedAt) }.getOrNull() }.sortedBy { it.order } }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    val routines: StateFlow<List<Routine>> = dao.observe(DocKind.ROUTINE.name)
        .map { rows -> rows.mapNotNull { runCatching { TrainCodec.routine(JSONObject(it.json), it.updatedAt) }.getOrNull() }.sortedWith(compareBy({ it.order }, { it.name.lowercase() })) }
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    // v1.2 (roadmap/v1.2/hevy.md): pinned exercise notes / keypad steps and injuries feed the process-wide Pinboard;
    // its writes come back here through the sink.
    private val pinPrefs = dao.observe(DocKind.EXPREF.name)
        .map { rows -> rows.mapNotNull { runCatching { com.deb.pulse.train.PinCodec.pref(JSONObject(it.json), it.updatedAt, it.deleted) }.getOrNull() } }
        .flowOn(Dispatchers.Default)
    private val pinInjuries = dao.observe(DocKind.INJURY.name)
        .map { rows -> rows.mapNotNull { runCatching { com.deb.pulse.train.PinCodec.injury(JSONObject(it.json), it.updatedAt, it.deleted) }.getOrNull() } }
        .flowOn(Dispatchers.Default)

    init {
        com.deb.pulse.train.Pinboard.sink = { d -> scope.launch { put(d) } }
        scope.launch { pinPrefs.collect { com.deb.pulse.train.Pinboard.loadPrefs(it) } }
        scope.launch { pinInjuries.collect { com.deb.pulse.train.Pinboard.loadInjuries(it) } }
    }

    /**
     * The live workout, held in memory (so rapid edits never read a stale copy) and written through to Room after
     * every change (so it survives the process being killed).
     */
    private val activeMem = kotlinx.coroutines.flow.MutableStateFlow<Workout?>(null)
    val active: StateFlow<Workout?> = activeMem
    private val activeLoaded = kotlinx.coroutines.CompletableDeferred<Unit>()
    private val activeLock = kotlinx.coroutines.sync.Mutex()

    init {
        scope.launch {
            val w = dao.get(ACTIVE, "current")?.let(::parseWorkout)
            if (activeMem.value == null) activeMem.value = w
            // v0.5: a draft found at process start belongs to a session that was cut off (force quit / killed):
            // no service, no notification, ask "Resume workout / Discard" instead.
            WorkoutSession.dispatch(ctx, com.deb.pulse.train.SessionEvent.DraftLoaded(activeMem.value != null))
            activeLoaded.complete(Unit)
        }
    }

    fun exercise(id: String): Exercise? = library.value.firstOrNull { it.id == id } ?: bundled.firstOrNull { it.id == id }
    fun typeOf(id: String): ExerciseType = exercise(id)?.type ?: ExerciseType.WEIGHT_REPS
    fun name(id: String): String = exercise(id)?.name ?: "Unknown exercise"

    /** Set by the cloud layer: called after any synced write so changes upload soon. */
    @Volatile var onLocalChange: (() -> Unit)? = null
    private var syncJob: Job? = null
    fun scheduleSync(delayMs: Long = 4_000) {
        val f = onLocalChange ?: return
        syncJob?.cancel()
        syncJob = scope.launch { delay(delayMs); f() }
    }

    private suspend fun put(d: Doc) {
        dao.upsert(listOf(DocRow(d.kind.name, d.id, d.updatedAt, d.deleted, d.sortKey, d.json)))
        scheduleSync()
    }

    suspend fun saveWorkout(w: Workout) = put(TrainCodec.doc(w))
    suspend fun saveRoutine(r: Routine) = put(TrainCodec.doc(r))
    suspend fun saveFolder(f: Folder) = put(TrainCodec.doc(f))
    suspend fun saveExercise(e: Exercise) = put(TrainCodec.doc(e))

    suspend fun deleteWorkout(w: Workout) = saveWorkout(w.copy(deleted = true, updatedAt = System.currentTimeMillis()))
    suspend fun deleteRoutine(r: Routine) = saveRoutine(r.copy(deleted = true, updatedAt = System.currentTimeMillis()))
    suspend fun deleteFolder(f: Folder) {
        val now = System.currentTimeMillis()
        routines.value.filter { it.folderId == f.id }.forEach { saveRoutine(it.copy(folderId = null, updatedAt = now)) }
        saveFolder(f.copy(deleted = true, updatedAt = now))
    }
    suspend fun deleteExercise(e: Exercise) = saveExercise(e.copy(deleted = true, updatedAt = System.currentTimeMillis()))

    // ---- live workout (local only)
    fun saveActive(w: Workout) { activeMem.value = w; persistActive() }
    fun clearActive() { activeMem.value = null; persistActive() }
    suspend fun loadActive(): Workout? { activeLoaded.await(); return activeMem.value }

    /** Writes whatever is current (order of launches doesn't matter; a cleared workout is deleted). */
    private fun persistActive() {
        scope.launch {
            activeLock.withLockCompat {
                val w = activeMem.value
                if (w == null) dao.hardDelete(ACTIVE, "current")
                else dao.upsert(listOf(DocRow(ACTIVE, "current", w.updatedAt, false, w.startedAt, TrainCodec.workout(w).toString())))
            }
        }
    }

    private suspend inline fun kotlinx.coroutines.sync.Mutex.withLockCompat(block: () -> Unit) { lock(); try { block() } finally { unlock() } }

    // ---- profile (age/sex live in the score settings so Recovery/Strain keep using them)
    suspend fun profile(): Profile {
        val a = accounts.current(); val s = stores.currentSettings().profile
        return Profile(a.name, s.age, s.sex.name, a.bodyweightKg, a.profileUpdatedAt)
    }

    suspend fun saveProfile(name: String, age: Int, sex: Sex, bodyweight: Double?, birthDate: java.time.LocalDate? = null) {
        val s = stores.currentSettings().profile
        val effectiveDob = birthDate ?: s.birthDate
        val effectiveAge = effectiveDob?.let { UserProfile.computeAge(it) } ?: age
        // v1.3.3: the display name lives in the score profile too (UserProfile.name); the account copy syncs / backs up
        if (s.age != effectiveAge || s.sex != sex || s.name != name.trim() || s.birthDate != effectiveDob) {
            stores.saveProfile(UserProfile(effectiveAge, sex, s.sleepNeedOverrideMin, name.trim(), effectiveDob))
        }
        accounts.setProfile(name.trim(), bodyweight)
        scheduleSync()
    }

    private suspend fun applyProfile(p: Profile) {
        val s = stores.currentSettings().profile
        val sex = Sex.parse(p.sex, s.sex)
        val name = p.name.takeIf { it.isNotBlank() } ?: s.name
        val effectiveAge = s.birthDate?.let { UserProfile.computeAge(it) } ?: p.age
        if (s.age != effectiveAge || s.sex != sex || s.name != name) stores.saveProfile(UserProfile(effectiveAge, sex, s.sleepNeedOverrideMin, name, s.birthDate))
        accounts.setProfile(p.name, p.bodyweightKg, p.updatedAt)
    }

    // ---- sync / backup
    // v1.2: exercise prefs (pinned notes, keypad step) and injuries sync / back up like routines
    private val syncedKinds = listOf(DocKind.EXERCISE, DocKind.FOLDER, DocKind.ROUTINE, DocKind.WORKOUT, DocKind.EXPREF, DocKind.INJURY).map { it.name }

    /** Every synced document including tombstones, plus the profile. */
    suspend fun allDocs(): List<Doc> =
        dao.allOf(syncedKinds).mapNotNull { r -> DocKind.parse(r.kind)?.let { Doc(it, r.id, r.updatedAt, r.deleted, r.json, r.sortKey) } } + TrainCodec.doc(profile())

    /** Writes newer documents coming from the cloud or a backup file. */
    suspend fun applyIncoming(docs: List<Doc>) {
        val rows = docs.filter { it.kind != DocKind.PROFILE }.map { DocRow(it.kind.name, it.id, it.updatedAt, it.deleted, it.sortKey, it.json) }
        if (rows.isNotEmpty()) dao.upsert(rows)
        docs.firstOrNull { it.kind == DocKind.PROFILE }?.let { d ->
            runCatching { TrainCodec.profile(JSONObject(d.json), d.updatedAt) }.getOrNull()?.let { applyProfile(it) }
        }
    }

    suspend fun exportJson(): String = TrainCodec.backup(allDocs(), System.currentTimeMillis())

    /** Imports a backup with last-write-wins (newer local data is kept). Returns how many documents changed. */
    suspend fun importJson(text: String): Int {
        val incoming = TrainCodec.parseBackup(text)
        val plan = SyncMerge.merge(allDocs(), incoming)
        applyIncoming(plan.toLocal)
        if (plan.toLocal.isNotEmpty()) scheduleSync()
        return plan.toLocal.size
    }

    /** v1.2 Delete all: tombstones every exercise pref and injury tag (so a cloud backup drops them too). */
    suspend fun clearPins(now: Long) {
        val b = com.deb.pulse.train.Pinboard
        b.prefs.value.values.forEach { put(com.deb.pulse.train.PinCodec.doc(it.copy(deleted = true, updatedAt = now))) }
        b.injuries.value.forEach { put(com.deb.pulse.train.PinCodec.doc(it.copy(deleted = true, updatedAt = now))) }
        b.load(emptyList(), emptyList())
    }

    suspend fun bodyweight(): Double? = accounts.current().bodyweightKg
    suspend fun awaitLoaded() { workouts.first(); routines.first() }
}
