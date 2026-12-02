package com.deb.pulse.data

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.records.ExerciseSessionRecord
import com.deb.pulse.data.hcwrite.HcLogPermissionPrefs
import com.deb.pulse.data.hcwrite.HcLogWriter
import com.deb.pulse.data.store.Attachments
import com.deb.pulse.data.store.LogStore
import com.deb.pulse.med.MedLogStore
import com.deb.pulse.med.TtsCache
import com.deb.pulse.train.DocKind
import com.deb.pulse.train.data.HealthWorkouts
import com.deb.pulse.train.data.TrainRepository
import com.deb.pulse.ui.dash.LayoutStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * v0.9 Delete all (Data controls, typed "DELETE"). Order matters and is fixed:
 *  1. Health Connect first: the log records Pulse wrote (LogStore.hcClientIds → HcLogWriter.deleteFromHc, which also
 *     range-deletes Pulse's own records of every log type, meditation sessions included), and, when workouts are not
 *     kept, the ExerciseSessionRecords Pulse wrote ("pulse-<workoutId>"). Health Connect only lets an app delete its
 *     own records, and we only ever pass Pulse's clientRecordIds, so data from Fitbit or any other app is never touched.
 *     If this step fails, nothing local is deleted (the ids would be lost); the user can retry or continue on the phone only.
 *  2. LogStore.deleteAll (records, attachment rows, schedules)  3. attachment files (logs/, incl. tmp)
 *  4. LayoutStore.clear (Today layout back to default)  5. meditation history + voice cache (filesDir/med, cacheDir/med)
 *  6. workouts / routines / custom exercises, only when not kept  7. small prefs (HC "asked" set) + export zips.
 * Imported health data (hc_raw, daily scores, Google Health days) is not deleted: it is Fitbit's, and re-syncs.
 */
interface DeleteTargets {
    /** False when Health Connect isn't installed / needs an update. */
    suspend fun hcAvailable(): Boolean
    suspend fun logHcClientIds(): List<String>
    /** null = ok, else a reason. */
    suspend fun deleteLogsFromHc(clientIds: List<String>): String?
    suspend fun workoutHcClientIds(): List<String>
    suspend fun deleteWorkoutsFromHc(clientIds: List<String>): String?
    suspend fun deleteLogStore()
    suspend fun deleteAttachmentFiles()
    suspend fun clearLayout()
    suspend fun clearMeditation()
    suspend fun deleteWorkouts()
    suspend fun clearPrefs()
}

enum class DeleteStep(val label: String) {
    HC_LOGS("Health Connect: Pulse logs"),
    HC_WORKOUTS("Health Connect: Pulse workouts"),
    LOGS("Logs"),
    ATTACHMENTS("Attachments"),
    LAYOUT("Today layout"),
    MEDITATION("Meditation history"),
    WORKOUTS("Workouts & routines"),
    PREFS("Settings cleanup");
}

data class DeleteOptions(val keepWorkouts: Boolean = true, /** Skip Health Connect after a failed attempt (user chose "phone only"). */ val skipHc: Boolean = false)

sealed interface DeleteOutcome {
    data class Done(val steps: List<DeleteStep>, val hcSkipped: Boolean, val warnings: List<String>) : DeleteOutcome
    /** Stopped before any local delete: Health Connect could not remove Pulse's records. */
    data class HcFailed(val reason: String) : DeleteOutcome
    /** A local step threw; the steps before it are done. */
    data class Failed(val at: DeleteStep, val reason: String, val done: List<DeleteStep>) : DeleteOutcome
}

object DeleteAll {
    const val CONFIRM_WORD = "DELETE"

    /** Typed confirmation: exactly DELETE (surrounding spaces ignored, case-sensitive so it's deliberate). */
    fun confirmed(typed: String) = typed.trim() == CONFIRM_WORD

    fun plan(o: DeleteOptions): List<DeleteStep> = DeleteStep.entries.filter {
        when (it) {
            DeleteStep.HC_LOGS -> !o.skipHc
            DeleteStep.HC_WORKOUTS -> !o.skipHc && !o.keepWorkouts
            DeleteStep.WORKOUTS -> !o.keepWorkouts
            else -> true
        }
    }

    suspend fun run(t: DeleteTargets, o: DeleteOptions, progress: (DeleteStep, Int, Int) -> Unit = { _, _, _ -> }): DeleteOutcome {
        val steps = plan(o)
        val done = mutableListOf<DeleteStep>()
        val warnings = mutableListOf<String>()
        for ((i, s) in steps.withIndex()) {
            progress(s, i, steps.size)
            when (s) {
                DeleteStep.HC_LOGS, DeleteStep.HC_WORKOUTS -> {
                    val r = runCatching {
                        val ids = if (s == DeleteStep.HC_LOGS) t.logHcClientIds() else t.workoutHcClientIds()
                        when {
                            !t.hcAvailable() -> if (ids.isEmpty()) null.also { warnings += "Health Connect unavailable; Pulse had nothing recorded there" }
                                                else "Health Connect is unavailable"
                            s == DeleteStep.HC_LOGS -> t.deleteLogsFromHc(ids)
                            ids.isEmpty() -> null
                            else -> t.deleteWorkoutsFromHc(ids)
                        }
                    }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it; it.message ?: it.javaClass.simpleName }
                    if (r != null) return DeleteOutcome.HcFailed(r)
                }
                else -> {
                    val r = runCatching {
                        when (s) {
                            DeleteStep.LOGS -> t.deleteLogStore()
                            DeleteStep.ATTACHMENTS -> t.deleteAttachmentFiles()
                            DeleteStep.LAYOUT -> t.clearLayout()
                            DeleteStep.MEDITATION -> t.clearMeditation()
                            DeleteStep.WORKOUTS -> t.deleteWorkouts()
                            DeleteStep.PREFS -> t.clearPrefs()
                            else -> Unit
                        }
                    }
                    r.exceptionOrNull()?.let {
                        if (it is kotlinx.coroutines.CancellationException) throw it
                        return DeleteOutcome.Failed(s, it.message ?: it.javaClass.simpleName, done.toList())
                    }
                }
            }
            done += s
        }
        progress(steps.lastOrNull() ?: DeleteStep.PREFS, steps.size, steps.size)
        return DeleteOutcome.Done(done, o.skipHc, warnings)
    }
}

/** The real targets. */
class AndroidDeleteTargets(private val ctx: Context) : DeleteTargets {
    private val app = ctx.applicationContext
    private val store get() = LogStore.get(app)
    private val train get() = TrainRepository.get(app)

    override suspend fun hcAvailable(): Boolean =
        runCatching { HealthConnectClient.getSdkStatus(app) == HealthConnectClient.SDK_AVAILABLE }.getOrDefault(false)

    override suspend fun logHcClientIds() = store.hcClientIds()
    override suspend fun deleteLogsFromHc(clientIds: List<String>) = HcLogWriter.get(app).deleteFromHc(clientIds, purgeOwn = true)

    override suspend fun workoutHcClientIds(): List<String> =
        train.allDocs().filter { it.kind == DocKind.WORKOUT }.map { "pulse-" + it.id }.distinct()

    override suspend fun deleteWorkoutsFromHc(clientIds: List<String>): String? = withContext(Dispatchers.IO) {
        val c = runCatching { HealthConnectClient.getOrCreate(app) }.getOrNull() ?: return@withContext "Health Connect unavailable"
        val granted = runCatching { c.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
        if (HealthWorkouts.WRITE_EXERCISE !in granted) return@withContext null // Pulse can't have written any (or HC refuses anyway)
        val r = withTimeoutOrNull(20_000) {
            runCatching { clientIds.chunked(200).forEach { c.deleteRecords(ExerciseSessionRecord::class, emptyList(), it) } }
        }
        when {
            r == null -> "Health Connect didn't answer"
            r.isFailure -> r.exceptionOrNull()?.message ?: "delete failed"
            else -> null
        }
    }

    override suspend fun deleteLogStore() { store.deleteAll() }
    override suspend fun deleteAttachmentFiles() { withContext(Dispatchers.IO) { Attachments.forContext(app).deleteAll() } }
    override suspend fun clearLayout() = LayoutStore.of(app).clear()
    override suspend fun clearMeditation() = withContext(Dispatchers.IO) {
        MedLogStore(app.filesDir).clear()
        File(app.filesDir, "med").deleteRecursively()
        TtsCache(app.cacheDir).clearAll()
        // v0.9 integrator: meditation preferences + check-ins (no keys live here; voice/coach keys are in KeyVault and stay).
        com.deb.pulse.ui.med.MedPrefs(app).clear()
        com.deb.pulse.ui.med.MedDiag.clear(app)           // v1.0.1 meditation voice/sound report (prepared sessions live in the TTS cache cleared above)
        Unit
    }

    override suspend fun deleteWorkouts() {
        val r = train
        val now = System.currentTimeMillis()
        // Tombstones (not hard deletes) so a signed-in cloud backup removes them too instead of restoring them.
        r.workouts.value.forEach { r.saveWorkout(it.copy(deleted = true, updatedAt = now)) }
        r.routines.value.forEach { r.saveRoutine(it.copy(deleted = true, updatedAt = now)) }
        r.folders.value.forEach { r.saveFolder(it.copy(deleted = true, updatedAt = now)) }
        r.customExercises.value.filter { !it.deleted }.forEach { r.saveExercise(it.copy(deleted = true, updatedAt = now)) }
        r.clearPins(now) // v1.2: pinned exercise notes / keypad steps and injury tags
    }

    override suspend fun clearPrefs() {
        HcLogPermissionPrefs(app).clear()
        // v0.9 integrator: log units, BMI bands, water goal, per-provider meal-photo consent.
        com.deb.pulse.ui.log.LogPrefs(app).clear()
        // v1.3 alerts: settings, guardrail history, missed-session replies (roadmap/v1.3/alerts.md).
        runCatching { com.deb.pulse.alerts.AlertStore.get(app).clear() }
        PulseFiles.clearExports(app)
        // v1.1 data: chest-strap workout samples, the Apple Health import, per-metric source choices, backup settings.
        runCatching { java.io.File(app.filesDir, "hrm").deleteRecursively() }
        runCatching { com.deb.pulse.importer.apple.AppleHealthStore.clear(app) }
        runCatching { com.deb.pulse.sources.SourceStore.update(app) { com.deb.pulse.sources.SourcesState() } }
    }
}
