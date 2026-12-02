package com.deb.pulse.train.data

import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import com.deb.pulse.data.HealthConnectRepository
import com.deb.pulse.score.HrSample
import com.deb.pulse.score.StrainCalculator
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.TrainMath
import com.deb.pulse.train.Workout
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.ZoneId

/**
 * Health Connect side of training: writes a finished workout as an ExerciseSessionRecord (clientRecordId = workout
 * id, so re-writing replaces instead of duplicating) and reads Fitbit heart rate in the workout window for strain.
 * Every call is timed (10 s) like the v0.3 reads, so a stuck Health Connect can never hang the summary.
 */
class HealthWorkouts(private val ctx: Context) {
    companion object {
        const val TAG = "PulseTrainHC"
        val WRITE_EXERCISE: String = HealthPermission.getWritePermission(ExerciseSessionRecord::class)
        val READ_HR: String = HealthPermission.getReadPermission(HeartRateRecord::class)
        val READ_EXERCISE: String = HealthPermission.getReadPermission(ExerciseSessionRecord::class)
        private const val TIMEOUT = 10_000L
    }

    private val callScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /** Abandonable timed call (a stuck binder is never waited on), as in the v0.3 reads. Null = timed out. */
    private suspend fun <T> timed(block: suspend () -> T): Result<T>? {
        val d = callScope.async { runCatching { block() } }
        val r = withTimeoutOrNull(TIMEOUT) { d.await() }
        if (r == null) d.cancel()
        return r
    }

    private fun client(): HealthConnectClient? =
        if (HealthConnectRepository.availability(ctx) != com.deb.pulse.data.HcAvailability.AVAILABLE) null
        else runCatching { HealthConnectClient.getOrCreate(ctx, HealthConnectRepository.PROVIDER) }.getOrNull()
            ?: runCatching { HealthConnectClient.getOrCreate(ctx) }.getOrNull()

    suspend fun granted(): Set<String> = withContext(Dispatchers.IO) {
        val c = client() ?: return@withContext emptySet()
        timed { c.permissionController.getGrantedPermissions() }?.getOrNull() ?: emptySet()
    }

    suspend fun canWrite() = WRITE_EXERCISE in granted()

    /** Returns null on success, else a short reason. */
    suspend fun write(w: Workout, exerciseNames: List<String>, exerciseIds: List<String> = w.exercises.map { it.exerciseId }): String? = withContext(Dispatchers.IO) {
        val end = w.endedAt ?: return@withContext "Workout not finished"
        val c = client() ?: return@withContext "Health Connect unavailable"
        if (WRITE_EXERCISE !in granted()) return@withContext "No write permission"
        val zone = ZoneId.systemDefault()
        val s = Instant.ofEpochMilli(w.startedAt); val e = Instant.ofEpochMilli(end.coerceAtLeast(w.startedAt + 60_000))
        val notes = buildString {
            if (w.notes.isNotBlank()) appendLine(w.notes)
            append(exerciseNames.distinct().joinToString(", "))
        }.take(1000)
        val record = ExerciseSessionRecord(
            startTime = s, startZoneOffset = zone.rules.getOffset(s), endTime = e, endZoneOffset = zone.rules.getOffset(e),
            metadata = Metadata.activelyRecorded(Device(type = Device.TYPE_PHONE), clientRecordId = "pulse-${w.id}", clientRecordVersion = w.updatedAt),
            // v1.0.1: a session of one sport / cardio activity is written as that type (Tennis, Running…), else strength
            exerciseType = com.deb.pulse.train.Activities.hcTypeFor(exerciseIds),
            title = w.name.take(100), notes = notes,
        )
        val r = timed { c.insertRecords(listOf(record)) }
        when {
            r == null -> "Health Connect didn't answer"
            r.isFailure -> (r.exceptionOrNull()?.message ?: "write failed").also { Log.w(TAG, "write", r.exceptionOrNull()) }
            else -> null
        }
    }

    /**
     * v1.1: exercise sessions every app wrote to Health Connect in [from, to] (History shows the ones Pulse didn't
     * write). Null = not readable (no Health Connect, no permission, timed out).
     */
    suspend fun readSessions(from: Instant, to: Instant): List<com.deb.pulse.train.ImportedSession>? = withContext(Dispatchers.IO) {
        val c = client() ?: return@withContext null
        if (READ_EXERCISE !in granted()) return@withContext null
        val out = mutableListOf<com.deb.pulse.train.ImportedSession>()
        var token: String? = null; var pages = 0
        do {
            val t = token
            val resp = timed { c.readRecords(ReadRecordsRequest(ExerciseSessionRecord::class, TimeRangeFilter.between(from, to), pageSize = 1000, pageToken = t)) }
                ?.getOrNull() ?: return@withContext if (out.isEmpty()) null else out
            resp.records.forEach { r ->
                val st = r.startTime.toEpochMilli()
                out += com.deb.pulse.train.ImportedSession(
                    com.deb.pulse.train.Imported.keyOf(st), com.deb.pulse.train.Activities.sessionTitle(r.title, r.exerciseType), st, r.endTime.toEpochMilli(),
                    com.deb.pulse.diag.Sources.friendly(r.metadata.dataOrigin.packageName), hcType = r.exerciseType,
                    clientId = r.metadata.clientRecordId,
                )
            }
            token = resp.pageToken; pages++
        } while (!token.isNullOrEmpty() && pages < 10)
        out
    }

    /** v1.1: deletes the session Pulse wrote for workout [workoutId] (Health Connect only lets an app delete its own). */
    suspend fun deleteOwn(workoutId: String): String? = withContext(Dispatchers.IO) {
        val c = client() ?: return@withContext "Health Connect unavailable"
        if (WRITE_EXERCISE !in granted()) return@withContext "No write permission"
        val r = timed { c.deleteRecords(ExerciseSessionRecord::class, emptyList(), listOf("pulse-$workoutId")) }
        when { r == null -> "Health Connect didn't answer"; r.isFailure -> r.exceptionOrNull()?.message ?: "delete failed"; else -> null }
    }

    data class HrResult(val strain: Double?, val avg: Double?, val max: Double?, val coverageMin: Double, val samples: Int, val message: String?,
                        /** v1.3.2: newest sample in the window (the live timer shows it with its zone). */
                        val lastBpm: Double? = null, val lastAt: Long? = null)

    /**
     * Heart rate in [start, end] and the workout's strain (TRIMP mapped to 0–21 like daily strain). Needs ≥ 5 min of
     * covered HR. Watches sync to Health Connect in batches, so right after a workout the HR may not be there yet.
     */
    suspend fun strain(w: Workout, profile: UserProfile, restingHr: Double?): HrResult = withContext(Dispatchers.IO) {
        val end = w.endedAt ?: System.currentTimeMillis()
        val c = client() ?: return@withContext HrResult(null, null, null, 0.0, 0, "Health Connect unavailable")
        if (READ_HR !in granted()) return@withContext HrResult(null, null, null, 0.0, 0, "No heart-rate permission")
        val samples = mutableListOf<HrSample>()
        var token: String? = null; var pages = 0
        do {
            val t = token
            val resp = timed {
                c.readRecords(ReadRecordsRequest(HeartRateRecord::class, TimeRangeFilter.between(Instant.ofEpochMilli(w.startedAt), Instant.ofEpochMilli(end)), pageSize = 5000, pageToken = t))
            }?.getOrNull() ?: return@withContext HrResult(null, null, null, 0.0, samples.size, "Heart-rate read timed out")
            resp.records.forEach { r -> r.samples.forEach { s -> if (s.time.toEpochMilli() in w.startedAt..end) samples += HrSample(s.time, s.beatsPerMinute.toDouble()) } }
            token = resp.pageToken; pages++
        } while (!token.isNullOrEmpty() && pages < 10)
        val last = samples.maxByOrNull { it.time }
        if (samples.size < 2) return@withContext HrResult(null, null, null, 0.0, samples.size, "No heart rate from your watch in Health Connect for this window yet",
            last?.bpm, last?.time?.toEpochMilli())
        val r = StrainCalculator.compute(samples, restingHr, profile)
        val strain = if (r.coverageMin >= 5.0) TrainMath.round1(StrainCalculator.trimpToStrain(r.trimp)) else null
        HrResult(strain, r.avgHr, r.maxHr, r.coverageMin, samples.size, if (strain == null) "Only ${r.coverageMin.toInt()} min of heart rate so far" else null,
            last?.bpm, last?.time?.toEpochMilli())
    }
}
