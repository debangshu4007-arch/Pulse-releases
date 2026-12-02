package com.deb.pulse.ui.med

import android.content.Context
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.deb.pulse.coach.Coach
import com.deb.pulse.coach.CoachLog
import com.deb.pulse.coach.CoachPrefs
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.KeyVault
import com.deb.pulse.coach.UrlCoachHttp
import com.deb.pulse.med.MedCoach
import com.deb.pulse.med.MedContext
import com.deb.pulse.med.MedLogStore
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.MedScript
import com.deb.pulse.med.PreparedSession
import com.deb.pulse.med.PreparedStore
import com.deb.pulse.med.SlotPlan
import com.deb.pulse.med.StreamPrep
import com.deb.pulse.med.TimelineBuilder
import com.deb.pulse.med.TtsCache
import com.deb.pulse.med.TtsClient
import com.deb.pulse.med.TtsVoice
import com.deb.pulse.med.TtsVoices
import com.deb.pulse.med.UrlTtsHttp
import com.deb.pulse.med.VoiceStats
import com.deb.pulse.score.DailyScore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import java.util.concurrent.TimeUnit

/** Script + voice choice shared by the live session (MedRuntime) and the background prefetch. */
object MedSessionMaker {
    fun newId(): String = "m" + System.currentTimeMillis().toString(36) + UUID.randomUUID().toString().take(4)

    /** Today's script: the coach writes it when a coach key is set up, else the offline library. Returns (script, note). */
    fun writeScript(app: Context, mode: MedMode, minutes: Int, score: DailyScore?, recent: List<String>, id: String): Pair<MedScript, String?> {
        val ctx = MedContext.from(score, mode, minutes, LocalTime.now(), LocalDate.now(), recent)
        val vault = KeyVault(app)
        val coachPrefs = CoachPrefs(app)
        val cp = coachPrefs.provider
        val coachKey = if (coachPrefs.enabled) runCatching { vault.load(cp) }.getOrNull() else null
        val res = MedCoach(UrlCoachHttp(), Coach.userAgent()) { CoachLog.line(it) }.write(
            ctx, id, if (coachKey != null) Coach.model(coachPrefs.model(cp), cp) else null, coachKey, coachPrefs.plan, cp,
            coachPrefs.base.takeIf { cp == CoachProvider.CUSTOM },
        )
        res.error?.let { CoachLog.line("med script: offline ($it)") }
        return res.script to res.error?.let { "Offline session" }
    }

    /** The narrator for [mode] (constant soft style per mode, v1.0.1) and its key, or nulls. */
    fun voice(app: Context, prefs: MedPrefs, mode: MedMode): Pair<TtsVoice?, String?> {
        if (!prefs.voiceOn || !mode.voiced) return null to null
        val vault = KeyVault(app)
        val v = TtsVoices.pick({ vault.has(it) }, mode, TtsVoices.defaultStyle(mode), preferred = prefs.provider, voice = prefs.voiceName) ?: return null to null
        return v to runCatching { vault.load(v.provider.coach) }.getOrNull()
    }
}

/**
 * v1.0.1: prepares the next meditation in the background so tapping Start is instant. Runs once a day and a few
 * minutes after each session, only on an unmetered network with the battery not low, for the last-used mode / length.
 * Writes the script and every voice clip it can (one spaced request at a time; it stops after ~8 minutes and keeps a
 * partial session when the opening lines are done, the rest streams at play time). Skips while a session is running.
 */
class MedPrefetchWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val app = applicationContext
        if (MedRuntime.busy) return@withContext Result.success()
        val prefs = MedPrefs(app)
        val last = prefs.lastRequest ?: return@withContext Result.success()
        val cache = TtsCache(app.cacheDir)
        val store = PreparedStore(cache)
        val (voice, key) = MedSessionMaker.voice(app, prefs, last.mode)
        val today = LocalDate.now(); val now = System.currentTimeMillis()
        store.peek()?.let { p ->
            val full = p.voiceId == null || p.voicedLines >= p.totalLines
            if (p.mode == last.mode && p.minutes == last.minutes && p.voiceId == voice?.id && p.date == today && now - p.createdAt < PreparedSession.MAX_AGE_MS / 2 && full) {
                return@withContext Result.success()
            }
            store.discard(deleteClips = true)
        }
        val score = runCatching { com.deb.pulse.data.store.HealthStore(app).scores(today.minusDays(2), today).maxByOrNull { it.date } }.getOrNull()
        val recent = runCatching { MedLogStore(app.filesDir).all().sortedByDescending { it.endMs }.take(5).map { it.title } }.getOrDefault(emptyList())
        val id = MedSessionMaker.newId()
        val (script0, note) = MedSessionMaker.writeScript(app, last.mode, last.minutes, score, recent, id)
        val script = script0.copy(sound = last.sound)
        val t0 = TimelineBuilder.build(script)
        val lines = t0.cues().keys.count { !it.startsWith("cue:") }
        var voiced = 0
        if (voice != null && key != null) {
            val stats = VoiceStats()
            val prep = StreamPrep(id, voice, key, TtsClient(UrlTtsHttp()), cache, t0.cues(), SlotPlan.due(t0), stats = stats,
                log = { CoachLog.line("prefetch: $it") }, cfg = StreamPrep.Cfg(minGapMs = 2_500, maxAttempts = 4))
            val deadline = System.currentTimeMillis() + 8 * 60_000L
            prep.run(clock = { null }, sleep = { ms ->
                Thread.sleep(ms)
                if (isStopped || MedRuntime.busy || System.currentTimeMillis() > deadline) prep.cancelled = true
            })
            voiced = prep.clips.keys.count { !it.startsWith("cue:") }
            val head = PreparedStore.headKeys(t0)
            if (!head.all { prep.clips[it] != null }) {
                MedDiag.prefetch(app, "not saved: opening lines not voiced (${stats.summary()})")
                cache.sessionDir(id).deleteRecursively()
                return@withContext Result.success()
            }
            MedDiag.prefetch(app, "voice ${stats.summary()}")
        }
        store.save(PreparedSession(id, System.currentTimeMillis(), today, last.mode, last.minutes, voice?.takeIf { key != null }?.id, script, note, voiced, lines))
        MedDiag.prefetch(app, "prepared ${last.mode.id} ${last.minutes} min · $voiced/$lines lines voiced" + (note?.let { " · $it" } ?: ""))
        Log.d("PulseMed", "prefetch prepared $id $voiced/$lines")
        Result.success()
    }
}

object MedPrefetch {
    private const val DAILY = "pulse-med-prefetch-daily"
    private const val NEXT = "pulse-med-prefetch-next"

    private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).setRequiresBatteryNotLow(true).build()

    /** Once a day (kept if already scheduled). */
    fun ensureDaily(ctx: Context) = runCatching {
        WorkManager.getInstance(ctx.applicationContext).enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<MedPrefetchWorker>(24, TimeUnit.HOURS, 4, TimeUnit.HOURS).setConstraints(constraints()).build())
    }.onFailure { Log.w("PulseMed", "prefetch schedule", it) }

    /** Soon (after a session ends, or when the meditation screen opens without a fresh prepared session). */
    fun soon(ctx: Context, delayMin: Long) = runCatching {
        WorkManager.getInstance(ctx.applicationContext).enqueueUniqueWork(NEXT, ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<MedPrefetchWorker>().setInitialDelay(delayMin, TimeUnit.MINUTES).setConstraints(constraints()).build())
    }.onFailure { Log.w("PulseMed", "prefetch soon", it) }

    /** On opening Meditate: keep the daily job, and top up now if there's no fresh session for the last-used setup. */
    fun onOpen(ctx: Context) {
        val app = ctx.applicationContext
        val last = MedPrefs(app).lastRequest ?: return
        ensureDaily(app)
        val p = PreparedStore(TtsCache(app.cacheDir)).peek()
        val fresh = p != null && p.mode == last.mode && p.minutes == last.minutes && p.date == LocalDate.now() &&
            System.currentTimeMillis() - p.createdAt < PreparedSession.MAX_AGE_MS
        if (!fresh) soon(app, 0)
    }
}
