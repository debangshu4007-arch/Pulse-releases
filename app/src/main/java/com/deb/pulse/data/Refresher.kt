package com.deb.pulse.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import android.os.SystemClock
import android.util.Log
import com.deb.pulse.data.HealthConnectRepository.Companion.TAG
import com.deb.pulse.diag.BannerKind
import com.deb.pulse.diag.DataType
import com.deb.pulse.diag.Diagnosis
import com.deb.pulse.diag.HangGuard
import com.deb.pulse.diag.ReadPlanner
import com.deb.pulse.diag.ReadState
import com.deb.pulse.diag.StatusAggregator
import com.deb.pulse.diag.TypeStatus
import com.deb.pulse.diag.ErrorClassifier
import com.deb.pulse.score.DayTimeline
import com.deb.pulse.score.CachedDay
import com.deb.pulse.score.DayBuilder
import com.deb.pulse.score.PhaseData
import com.deb.pulse.score.DailyInputs
import com.deb.pulse.score.Incremental
import com.deb.pulse.score.Kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.Instant
import com.deb.pulse.score.HrSample
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.Stage
import com.deb.pulse.score.StageSpan
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlin.math.sin
import kotlin.random.Random

/** Live progress of a refresh, for the UI. [statuses] = per-type outcome so far (published after every call). */
data class RefreshProgress(
    val phase: Int,
    val phases: Int,
    val reading: List<String>,
    val firstRun: Boolean,
    val statuses: List<TypeStatus> = emptyList(),
)

/** How a refresh ended. [note] is the specific banner text derived from the per-type statuses (null = all good). */
data class RefreshOutcome(val note: String?, val hasNewData: Boolean = true)

/**
 * Reads Health Connect (or demo data), computes scores, writes the cache. Used by UI and worker.
 *
 * v0.3: reads run one at a time in priority order (sleep → resting HR → heart rate → steps → the rest), each
 * with its own 8 s timeout and one retry (see [ReadPlanner] / [HealthConnectRepository.run]). After every call
 * the scores are recomputed and published, so a slow or failing type never hides the ones that worked. Each
 * type's outcome is kept for the Data check screen and the home banner.
 */
class Refresher(private val context: Context) {
    private val stores = Stores(context)
    private val repo = HealthConnectRepository(context)
    private val gh = com.deb.pulse.gh.GhRepository(context)
    private val timelines = TimelineStore(context)
    private val store = com.deb.pulse.data.store.HealthStore(context)

    /** Demo: days generated. */
    private val readDays = 120
    private val keepDays = 90
    /** Google Health cloud backfill on first connect. */
    private val cloudBackfill = 30
    /** Timelines are rebuilt for at most this many of the newest rescored days. */
    private val timelineDays = 120L

    enum class Trigger(val label: String) { APP("app"), BACKGROUND("background") }

    companion object {
        private val lock = Mutex() // UI refresh and the background worker never run concurrently
        const val CLOUD_SOURCE = "Google Health (cloud)"
        const val K_SCORE_KEY = "score.key"
        const val K_APPLE_STAMP = "apple.importStamp"
        const val K_BODY_AT = "body.readAt"
    }

    /**
     * v0.8.2: a sync. Health Connect (and the Google Health cloud) are read incrementally into the local store
     * ([com.deb.pulse.data.sync.SyncEngine]); scores are recomputed from the store only for the days whose inputs changed.
     * [stabilize] (v0.7): keep the last good value of a score whose inputs are less complete this time; off after a
     * source-mode / profile change. [allowHc] = false skips Health Connect (background without background access).
     */
    suspend fun refresh(
        stabilize: Boolean = true, trigger: Trigger = Trigger.APP, allowHc: Boolean = true,
        onProgress: (RefreshProgress) -> Unit = {},
    ): Result<RefreshOutcome> = lock.withLock {
        withContext(Dispatchers.Default) {
            runCatching { doRefresh(onProgress, stabilize, trigger, allowHc) }.onSuccess { stores.markSynced(trigger.label) }
        }
    }

    private suspend fun doRefresh(onProgress: (RefreshProgress) -> Unit, stabilize: Boolean, trigger: Trigger, allowHc: Boolean): RefreshOutcome {
        val t0 = SystemClock.elapsedRealtime()
        val settings = stores.currentSettings()
        val zone = ZoneId.systemDefault()
        if (settings.demoMode) {
            val demo = DemoData.generate(readDays, zone)
            val scores = ScoreEngine.computeAll(demo, settings.profile, zone).takeLast(keepDays)
            stores.saveCache(scores, DemoData.coverage)
            timelines.save(DemoData.timelines(demo, settings.profile, zone))
            stores.saveDiagnostics(Diagnostics(Instant.now(), SystemClock.elapsedRealtime() - t0, null, "demo", readDays))
            return RefreshOutcome(null, hasNewData = true)
        }
        runCatching { store.importLegacy() }.onFailure { Log.w(TAG, "legacy import failed", it) }
        val mode = settings.sourceMode
        val hcOk = allowHc && mode.usesHc && runCatching { HealthConnectRepository.availability(context) }.getOrNull() == HcAvailability.AVAILABLE
        val prevDiag = runCatching { stores.diagnostics.first() }.getOrDefault(Diagnostics())

        onProgress(RefreshProgress(0, 1, listOf("setup"), false))
        val setup = if (hcOk) repo.setupInfo() else null
        val granted = setup?.granted?.toSet() // null = check failed: try the reads anyway and record what happens
        val today = LocalDate.now(zone)
        val scoreKey = "${settings.profile.age}-${settings.profile.sex}-${settings.profile.sleepNeedOverrideMin}-$mode-${settings.cloudOn}-${settings.ghAccount}"
        val setupChanged = store.get(K_SCORE_KEY) != scoreKey
        val lastGood = if (stabilize && !setupChanged) runCatching { store.scores(today.minusDays(readDays.toLong()), today) }.getOrDefault(emptyList()) else emptyList()
        val sources = store.get(com.deb.pulse.data.store.HealthStore.K_SOURCES)?.split("\n")?.filter { it.isNotBlank() }.orEmpty().toMutableSet()

        val changed = sortedSetOf<LocalDate>()
        var firstDataMs: Long? = null
        var hcResult: com.deb.pulse.data.sync.SyncEngine.Result? = null
        if (hcOk) {
            val engine = com.deb.pulse.data.sync.SyncEngine(repo, store)
            hcResult = engine.run(today, zone, granted, settings.profile,
                onProgress = { pr -> onProgress(RefreshProgress(pr.phase, pr.phases + if (settings.cloudOn) 1 else 0, listOf(Diagnosis.shortName(pr.type)), false,
                    StatusAggregator.complete(pr.statuses, "waiting").map { if (it.calls == 0 && it.state == ReadState.SKIPPED) it.copy(state = ReadState.PENDING, message = null) else it })) },
                onChanged = { days ->
                    changed += days
                    // Progressive: the newest phase lands on screen before older days are read.
                    if (days.isNotEmpty()) publish(days.min(), today, zone, settings, lastGood, sources, final = false)
                    if (firstDataMs == null) firstDataMs = SystemClock.elapsedRealtime() - t0
                })
            sources += hcResult.origins
            store.put(com.deb.pulse.data.store.HealthStore.K_SOURCES, sources.joinToString("\n"))
            // v1.1: smart-scale body composition (weight, body fat, lean mass, BMR, height), at most every 6 h.
            val lastBody = store.get(K_BODY_AT)?.toLongOrNull() ?: 0L
            if (hcResult.stopReason == null && System.currentTimeMillis() - lastBody > 6 * 3_600_000L) runCatching {
                com.deb.pulse.sources.BodyCompCache.save(context, repo.readBodyComp(today.minusDays(90), today, zone, granted))
                store.put(K_BODY_AT, System.currentTimeMillis().toString())
            }.onFailure { Log.w(TAG, "body composition read failed", it) }
        }

        // Google Health cloud (Auto fills what Health Connect lacks; "Google Health" mode uses only this).
        var cloud: com.deb.pulse.gh.CloudReport? = null
        if (settings.cloudOn) {
            onProgress(RefreshProgress(1, 1, listOf("Google Health cloud"), false, StatusAggregator.complete(hcResult?.statuses.orEmpty())))
            val since = today.minusDays(cloudBackfill.toLong() + 5)
            val before = runCatching { gh.load(since) }.getOrDefault(emptyMap()).mapValues { it.value.copy(fetchedAt = 0) }
            cloud = runCatching { gh.sync(settings.ghAccount!!, today, zone, cloudBackfill) }
                .getOrElse { com.deb.pulse.gh.CloudReport(settings.ghAccount, com.deb.pulse.gh.CloudState.ERROR, ErrorClassifier.message(it), Instant.now()) }
            val after = runCatching { gh.load(since) }.getOrDefault(emptyMap()).mapValues { it.value.copy(fetchedAt = 0) }
            changed += after.filter { (d, c) -> before[d] != c }.keys
            if (firstDataMs == null && cloud.hasData) firstDataMs = SystemClock.elapsedRealtime() - t0
        } else if (settings.ghAccount == null && mode.usesCloud) {
            cloud = com.deb.pulse.gh.CloudReport(null, com.deb.pulse.gh.CloudState.NOT_CONNECTED, "Not connected. Settings → Data source → Connect Google Health.")
        }

        // v1.1: a new Apple Health import rescoring from its oldest day.
        val appleStamp = runCatching { com.deb.pulse.importer.apple.AppleHealthStore.stamp(context) }.getOrDefault(0L).toString()
        if (store.get(K_APPLE_STAMP) != appleStamp) runCatching { com.deb.pulse.importer.apple.AppleHealthStore.firstDay(context) }.getOrNull()?.let { changed += it }

        // One final publish once every input is in (the intermediate ones only filled gaps).
        val from = com.deb.pulse.data.sync.Rescore.from(changed, today, setupChanged, store.firstDay(), store.lastScored())
        if (from != null) publish(from, today, zone, settings, lastGood, sources, final = true)
        else refreshCacheCopy(today, zone, settings, sources) // nothing changed: keep "updated" fresh
        store.put(K_SCORE_KEY, scoreKey)
        store.put(K_APPLE_STAMP, appleStamp)

        val statuses = hcResult?.statuses.orEmpty()
        val final = if (hcOk) StatusAggregator.complete(statuses, "not read (unchanged since the last sync)") else emptyList()
        val banner = Diagnosis.banner(final.filter { it.calls > 0 }, setup, covered = com.deb.pulse.diag.CloudDiagnosis.covered(cloud))
        val cloudBanner = com.deb.pulse.diag.CloudDiagnosis.banner(cloud, mode)
        val note = listOfNotNull(
            if (banner.kind == BannerKind.NONE) null else "${banner.title}. ${banner.body}",
            cloudBanner?.let { "${it.title}. ${it.body}" },
        ).joinToString(" ").ifEmpty { null }
        val total = SystemClock.elapsedRealtime() - t0
        Log.d(TAG, "sync ($trigger) done in ${total}ms hc=$hcOk changed=${changed.size} from=$from cloud=${cloud?.state} statuses=${final.map { "${it.type}:${it.state}:${it.records}" }}")
        onProgress(RefreshProgress(1, 1, emptyList(), false, final))
        if (!hcOk && trigger == Trigger.BACKGROUND) {
            // Background without Health Connect access: keep the last foreground read's Health Connect details.
            stores.saveDiagnostics(prevDiag.copy(cloud = cloud ?: prevDiag.cloud))
        } else stores.saveDiagnostics(
            Diagnostics(
                Instant.now(), total, firstDataMs, (if (hcResult?.firstRun == true) "first sync" else "incremental") + " · ${trigger.label}", hcResult?.daysRead ?: 0,
                counts = final.associate { it.type.label to (if (it.answered || it.calls == 0) it.records else -1) },
                stepMs = final.associate { it.type.label to it.ms },
                note = note, types = final, setup = setup, cloud = cloud,
            )
        )
        return RefreshOutcome(note, hasNewData = changed.isNotEmpty())
    }

    /**
     * Rescores days [from]..today from the local store (Health Connect days merged with the Google Health cloud days per
     * [AppSettings.sourceMode]); the [com.deb.pulse.data.sync.Rescore.HISTORY] days before [from] are loaded as baseline.
     */
    private suspend fun publish(from: LocalDate, today: LocalDate, zone: ZoneId, settings: AppSettings, lastGood: List<com.deb.pulse.score.DailyScore>, sources: Set<String>, final: Boolean) {
        val profile = settings.profile; val mode = settings.sourceMode
        val window = com.deb.pulse.data.sync.Rescore.days(from, today)
        val first = window.first()
        val hcDays = if (mode.usesHc) store.hcDays(first, today) else emptyMap()
        // v1.1: days imported from an Apple Health export fill only what Health Connect left empty.
        val appleDays = if (mode.usesHc) runCatching { com.deb.pulse.importer.apple.AppleHealthStore.days(context) }.getOrDefault(emptyMap()) else emptyMap()
        val hcAll = window.map { com.deb.pulse.importer.apple.AppleHealthStore.fill(hcDays[it]?.inputs, appleDays[it]) ?: DailyInputs(it) }
        val cloudDays = if (settings.cloudOn) runCatching { gh.load(first) }.getOrDefault(emptyMap()).filterKeys { !it.isAfter(today) } else emptyMap()
        val cloudIn = if (cloudDays.isNotEmpty()) withContext(Dispatchers.Default) {
            val raw = com.deb.pulse.gh.CloudInputs.build(cloudDays, first, today, zone)
            ScoreEngine.attachStrain(raw, profile, raw.filter { it.hrSamples.isNotEmpty() }.map { it.date }.toSet())
        } else emptyList()
        val cloudBy = cloudIn.associateBy { it.date }
        val hcBy = hcAll.associateBy { it.date }
        val merged = window.map { d ->
            com.deb.pulse.gh.SourceMerge.merge(hcBy[d].takeIf { mode.usesHc }, cloudBy[d], mode).first ?: DailyInputs(d)
        }
        val computed = withContext(Dispatchers.Default) { ScoreEngine.computeAll(merged, profile, zone) }.filter { !it.date.isBefore(from) }
        val scores = com.deb.pulse.score.ScoreStability.stabilize(lastGood.filter { !it.date.isBefore(from) }, computed, final)
        store.putScores(scores)
        runCatching { saveTimelines(maxOf(from, today.minusDays(timelineDays - 1)), today, settings, merged, cloudDays) }.onFailure { Log.w(TAG, "timeline save failed", it) }
        refreshCacheCopy(today, zone, settings, sources)
    }

    /** Coverage + the DataStore copy of the newest 90 days (fallback / downgrade safety). */
    private suspend fun refreshCacheCopy(today: LocalDate, zone: ZoneId, settings: AppSettings, sources: Set<String>) {
        val last = store.scores(today.minusDays(keepDays.toLong() - 1), today)
        val days = store.hcDays(today.minusDays(keepDays.toLong() - 1), today).values.map { it.inputs }
        val anyCloud = settings.cloudOn && runCatching { gh.load(today.minusDays(keepDays.toLong() - 1)) }.getOrDefault(emptyMap()).values.any { it.hasAnything }
        val cov = coverageFrom(days, last, if (anyCloud) sources + CLOUD_SOURCE else sources)
        stores.saveCache(last, cov)
    }

    /** Day breakdowns: sleep stages, 5-min heart rate (stored minute HR or cloud), activities with strain, hourly steps. */
    private suspend fun saveTimelines(from: LocalDate, today: LocalDate, settings: AppSettings, merged: List<DailyInputs>, cloudDays: Map<LocalDate, com.deb.pulse.gh.CloudDay>) {
        if (from.isAfter(today)) return
        val mode = settings.sourceMode
        val rows = if (mode.usesHc) store.rawRows(from, today) else emptyMap()
        val old = store.timelines(from, today)
        val out = mutableListOf<DayTimeline>()
        for (d in merged.filter { !it.date.isBefore(from) }) {
            val c = cloudDays[d.date].takeIf { settings.cloudOn }
            val hcMin = rows[com.deb.pulse.data.store.RawKind.HR to d.date]?.let { j ->
                com.deb.pulse.data.store.RawCodec.decodeHr(j).map { com.deb.pulse.score.HrSample(it.time, it.avg, it.max) } }
            val minute = when {
                !hcMin.isNullOrEmpty() && (c == null || hcMin.size >= c.hr.size) -> hcMin
                c != null && c.hr.isNotEmpty() -> c.hr
                else -> null
            }
            val hcActs = rows[com.deb.pulse.data.store.RawKind.EXERCISE to d.date]?.let { j ->
                com.deb.pulse.data.store.RawCodec.decodeExercise(j).map { com.deb.pulse.gh.ActivityInfo(it.title, it.start, it.end, source = com.deb.pulse.diag.Sources.friendly(it.origin)) }
            }.orEmpty()
            val acts = hcActs + (c?.exercises ?: emptyList())
            val prev = old[d.date]
            val uniqueActs = acts.sortedBy { it.start }.fold(mutableListOf<com.deb.pulse.gh.ActivityInfo>()) { l, a ->
                if (l.none { kotlin.math.abs(it.start.epochSecond - a.start.epochSecond) < 600 }) l += a; l
            }
            val t = DayTimeline(
                date = d.date,
                sleep = d.sleep ?: prev?.sleep,
                hr = minute?.let { com.deb.pulse.score.TimelineBuilder.downsample(it) } ?: prev?.hr.orEmpty(),
                activities = if (minute != null || uniqueActs.isNotEmpty())
                    com.deb.pulse.score.TimelineBuilder.activities(uniqueActs, minute ?: emptyList(), d.restingHr, settings.profile)
                else prev?.activities.orEmpty(),
                hourlySteps = c?.hourlySteps ?: prev?.hourlySteps,
                source = if (minute != null && minute === c?.hr) CLOUD_SOURCE else "Health Connect",
            )
            if (t != prev && (t.sleep != null || t.hr.isNotEmpty() || t.activities.isNotEmpty() || t.hourlySteps != null)) out += t
        }
        if (out.isNotEmpty()) store.putTimelines(out)
    }

    private fun coverageFrom(days: List<DailyInputs>, scores: List<com.deb.pulse.score.DailyScore>, sources: Set<String>) = DataCoverage(
        heartRate = scores.any { it.strain.coverageMin > 0 || it.hrDayAvg != null },
        restingHr = scores.any { it.restingHr != null && !it.restingHrEstimated },
        hrv = scores.any { it.hrvRmssd != null },
        sleep = scores.any { it.sleep.inBedMin > 0 },
        sleepStages = scores.any { it.sleep.stagesAvailable } || days.any { it.sleep?.hasStages == true },
        steps = scores.any { (it.steps ?: 0) > 0 },
        spo2 = scores.any { it.spo2 != null },
        respRate = scores.any { it.respRate != null },
        activeKcal = scores.any { (it.activeKcal ?: 0.0) > 0 },
        exercise = scores.any { it.exerciseMin != null },
        sourceApps = sources,
        totalKcal = scores.any { (it.totalKcal ?: 0.0) > 0 },
    )
}

/** v0.3–v0.8.1 worker class name (work already enqueued under it still runs; v0.8.2 reschedules as "pulse-sync"). */
class DailyRefreshWorker(ctx: Context, params: WorkerParameters) : com.deb.pulse.data.sync.SyncWorker(ctx, params)

/** Synthetic data for previewing the UI without a watch. Clearly labelled DEMO in the app. */
object DemoData {
    val coverage = DataCoverage(true, true, true, true, true, true, true, true, true, true, setOf("demo"), true)

    /** Breakdowns for the demo days (same synthetic HR, an evening strength session on training days). */
    fun timelines(days: List<DailyInputs>, profile: com.deb.pulse.score.UserProfile, zone: ZoneId): Map<LocalDate, DayTimeline> =
        days.takeLast(TimelineStore.KEEP).associate { d ->
            val start = d.date.atTime(17, 30).atZone(zone).toInstant()
            val acts = if (d.exerciseMin != null) listOf(
                com.deb.pulse.gh.ActivityInfo("Strength training", start, start.plusSeconds(3600), kcal = 410.0, source = "demo"),
                com.deb.pulse.gh.ActivityInfo("Walk", d.date.atTime(8, 10).atZone(zone).toInstant(), d.date.atTime(8, 40).atZone(zone).toInstant(), kcal = 120.0, source = "demo"),
            ) else listOf(com.deb.pulse.gh.ActivityInfo("Walk", d.date.atTime(12, 20).atZone(zone).toInstant(), d.date.atTime(13, 5).atZone(zone).toInstant(), kcal = 160.0, source = "demo"))
            val rnd = Random(d.date.toEpochDay())
            val w = (0 until 24).map { h -> if (h < 7 || h > 22) 0.0 else (0.2 + rnd.nextDouble()) * (if (h == 8 || h == 12 || h == 18) 3 else 1) }
            val hours = w.map { x -> ((d.steps ?: 0L) * x / w.sum()).toLong() }
            d.date to DayTimeline(d.date, d.sleep, com.deb.pulse.score.TimelineBuilder.downsample(d.hrSamples),
                com.deb.pulse.score.TimelineBuilder.activities(acts, d.hrSamples, d.restingHr, profile), hours, "demo")
        }

    fun generate(days: Int, zone: ZoneId): List<DailyInputs> {
        val rnd = Random(42)
        val today = LocalDate.now(zone)
        return (0 until days).map { i ->
            val d = today.minusDays((days - 1 - i).toLong())
            val bed = d.minusDays(1).atTime(23, 0).plusMinutes(rnd.nextLong(-40, 50)).atZone(zone).toInstant()
            val sleepMin = 380 + rnd.nextInt(0, 110)
            var t = bed
            val spans = mutableListOf<StageSpan>()
            var left = sleepMin
            while (left > 0) {
                val stage = listOf(Stage.LIGHT, Stage.DEEP, Stage.LIGHT, Stage.REM, Stage.AWAKE)[spans.size % 5]
                val cycle = spans.size / 5 // deep sleep front-loaded, REM grows toward morning (like a real night)
                val len = when (stage) {
                    Stage.DEEP -> (42 - cycle * 9).coerceAtLeast(6) + rnd.nextInt(0, 8)
                    Stage.REM -> 10 + cycle * 7 + rnd.nextInt(0, 8)
                    Stage.AWAKE -> 2 + rnd.nextInt(0, 5)
                    else -> 22 + rnd.nextInt(0, 18)
                }.coerceAtMost(left)
                val e = t.plusSeconds(len * 60L)
                spans += StageSpan(t, e, stage); t = e; left -= len
            }
            val trainDay = (days - 1 - i) % 3 != 1 // counted from today, so the demo "today" is a training day
            val samples = mutableListOf<HrSample>()
            val dayStart = d.atTime(7, 30).atZone(zone).toInstant()
            for (m in 0 until 15 * 60 step 2) {
                var hr = 72 + 8 * sin(m / 50.0) + rnd.nextDouble(-4.0, 4.0)
                if (trainDay && m in 600..660) hr = 145 + rnd.nextDouble(0.0, 30.0)
                samples += HrSample(dayStart.plusSeconds(m * 60L), hr)
            }
            DailyInputs(
                date = d,
                sleep = SleepNight(bed, t, spans),
                restingHr = 55.0 + rnd.nextDouble(-3.0, 4.0),
                hrvRmssd = 52.0 + rnd.nextDouble(-14.0, 14.0),
                respRate = 14.6 + rnd.nextDouble(-0.6, 0.6),
                spo2 = 96.0 + rnd.nextDouble(-1.5, 1.5),
                steps = 4000L + rnd.nextLong(0, 9000),
                activeKcal = 300.0 + rnd.nextDouble(0.0, 500.0),
                exerciseMin = if (trainDay) 60.0 else null,
                hrSamples = samples,
            )
        }
    }
}
