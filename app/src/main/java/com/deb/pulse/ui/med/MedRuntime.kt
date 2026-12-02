package com.deb.pulse.ui.med

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.util.Log
import com.deb.pulse.coach.Coach
import com.deb.pulse.coach.CoachPrefs
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.KeyVault
import com.deb.pulse.coach.UrlCoachHttp
import com.deb.pulse.data.hcwrite.HcLogWriter
import com.deb.pulse.data.hcwrite.HcWriteStatus
import com.deb.pulse.data.store.LogStore
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.MeditationMode
import com.deb.pulse.log.Mindfulness
import com.deb.pulse.coach.CoachLog
import com.deb.pulse.med.AmbienceAssets
import com.deb.pulse.med.Clip
import com.deb.pulse.med.PreparedStore
import com.deb.pulse.med.SlotPlan
import com.deb.pulse.med.SlotSizing
import com.deb.pulse.med.StreamPrep
import com.deb.pulse.med.StreamVoiceTrack
import com.deb.pulse.med.VoiceSource
import com.deb.pulse.med.VoiceStats
import com.deb.pulse.med.VoiceStream
import com.deb.pulse.med.Ev
import com.deb.pulse.med.MedCoach
import com.deb.pulse.med.MedContext
import com.deb.pulse.med.MedEntry
import com.deb.pulse.med.MedLogStore
import com.deb.pulse.med.MedMixer
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.MedPlayer
import com.deb.pulse.med.MedScript
import com.deb.pulse.med.MedService
import com.deb.pulse.med.MedVibrator
import com.deb.pulse.med.QueuePlan
import com.deb.pulse.med.SoundPreset
import com.deb.pulse.med.Soundscape
import com.deb.pulse.med.Timeline
import com.deb.pulse.med.TimelineBuilder
import com.deb.pulse.med.TtsCache
import com.deb.pulse.med.TtsClient
import com.deb.pulse.med.TtsPrep
import com.deb.pulse.med.TtsVoice
import com.deb.pulse.med.TtsVoices
import com.deb.pulse.med.UrlTtsHttp
import com.deb.pulse.med.VoicePlan
import com.deb.pulse.med.VoiceTrack
import com.deb.pulse.score.DailyScore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID

/** A session ready to play: the script, its timeline built with the real clip lengths, and the voice queue. */
data class MedSessionData(
    val id: String,
    val script: MedScript,
    val timeline: Timeline,
    val plan: VoicePlan,
    val voice: TtsVoice?,
    /** Why there's no voice (no key, offline, a failed key), or null when voiced. */
    val voiceNote: String?,
    /** Why the offline script is used (no coach key, network), or null for an AI-written one. */
    val scriptNote: String?,
    val sound: SoundPreset,
    /** v1.0.1: streaming voice (lines still being voiced while it plays), or null for a fully prepared / unvoiced session. */
    val stream: VoiceStream? = null,
    /** v1.0.1: whether a pre-prepared session was used, for the Data check report. */
    val prepNote: String? = null,
) {
    val mode: MedMode get() = script.mode
    val voiced: Boolean get() = plan.items.isNotEmpty() || stream != null
}

enum class RunPhase { IDLE, PREPARING, READY, PLAYING, PAUSED, ENDED }
enum class PrepStep { WRITING, VOICE, READY }

data class PrepProgress(val step: PrepStep, val done: Int = 0, val total: Int = 0) {
    val fraction: Float get() = when (step) {
        PrepStep.WRITING -> 0.06f
        PrepStep.VOICE -> 0.12f + 0.86f * (if (total <= 0) 0f else done.toFloat() / total)
        PrepStep.READY -> 1f
    }
}

data class MedGains(val voice: Float = 1f, val ambience: Float = 0.55f, val chimes: Float = 0.8f)

/** Where the finished session went: Health Connect, or only Pulse (and why). */
sealed interface HcSave {
    data object Saving : HcSave
    data object Written : HcSave
    /** Mindfulness write permission not granted yet: the end screen offers to allow it. */
    data object NeedsPermission : HcSave
    data class LocalOnly(val reason: String) : HcSave
    /** Too short to count (under a minute). */
    data object TooShort : HcSave
}

data class MedRun(
    val phase: RunPhase = RunPhase.IDLE,
    val mode: MedMode? = null,
    val minutes: Int = 0,
    val prep: PrepProgress? = null,
    val prepTitle: String? = null,
    val session: MedSessionData? = null,
    val entry: MedEntry? = null,
    val hc: HcSave? = null,
    val haptics: Boolean = true,
    val captions: Boolean = true,
    val gains: MedGains = MedGains(),
    val error: String? = null,
)

/** What the user picked on the setup screen. */
data class MedRequest(val mode: MedMode, val minutes: Int, val sound: SoundPreset, val score: DailyScore?, val recentTitles: List<String> = emptyList())

/**
 * The meditation engine on the phone (process singleton, shared by the UI and [MedService]): writes today's script,
 * fetches every voice clip before Play, then plays one gapless stream (voice + generative ambience + bowls) through
 * [MedPlayer], drives the breath haptics from the timeline, and logs the session (history + Health Connect).
 */
object MedRuntime {
    private const val TAG = "PulseMed"
    /** Audio written to the track is heard this much later (buffer); the UI and haptics follow the heard position. */
    const val LATENCY_MS = 120L
    /** Longest wait for the opening lines before Play is offered anyway (phone voice / captions cover the rest). */
    const val HEAD_WAIT_MS = 30_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(MedRun())
    val state: StateFlow<MedRun> = _state.asStateFlow()

    private var prepJob: Job? = null
    /** v1.0.1: the background voice preparation of the current session (keeps running during playback). */
    @Volatile private var streamPrep: StreamPrep? = null
    private var deviceVoice: DeviceVoice? = null
    /** True while a session is preparing, playing or paused (the background prefetch stays out of the way). */
    val busy: Boolean get() = _state.value.phase.let { it == RunPhase.PREPARING || it == RunPhase.READY || it == RunPhase.PLAYING || it == RunPhase.PAUSED }
    private var hapticJob: Job? = null
    private var player: MedPlayer? = null
    private var soundscape: Soundscape? = null
    private var vibrator: MedVibrator? = null
    private var appCtx: Context? = null
    private var startedAt = 0L
    private var focus: AudioFocusRequest? = null
    @Volatile private var finishing = false

    /** The heard playback position (ms), for the orb, captions and body highlight. */
    fun positionMs(): Long = player?.let { (it.positionMs - LATENCY_MS).coerceAtLeast(0) } ?: 0L

    private fun update(f: (MedRun) -> MedRun) { _state.value = f(_state.value) }

    // ------------------------------------------------------------------------------------------------ prepare

    fun prepare(ctx: Context, req: MedRequest) {
        val app = ctx.applicationContext; appCtx = app
        releasePlayer()
        prepJob?.cancel(); stopStream()
        val prefs = MedPrefs(app)
        prefs.lastRequest = MedPrefs.LastRequest(req.mode, req.minutes, req.sound)
        if (deviceVoice == null && req.mode.voiced && prefs.voiceOn) deviceVoice = runCatching { DeviceVoice(app) }.getOrNull()
        _state.value = MedRun(RunPhase.PREPARING, req.mode, req.minutes, PrepProgress(PrepStep.WRITING),
            haptics = prefs.haptics, captions = prefs.captions, gains = MedGains(prefs.voiceGain, prefs.ambienceGain, prefs.chimeGain))
        prepJob = scope.launch {
            val r = runCatching { build(app, req, prefs) }
            r.onFailure { Log.w(TAG, "prepare failed", it) }
            if (!isActive) return@launch
            val s = r.getOrNull()
            if (s == null) update { it.copy(phase = RunPhase.IDLE, error = "Couldn't prepare the session. Try again.") }
            else update { it.copy(phase = RunPhase.READY, session = s, prep = PrepProgress(PrepStep.READY), prepTitle = s.script.title) }
        }
    }

    /**
     * v1.0.1: (1) a fresh pre-prepared session for this mode / length is taken as is (instant); else the coach writes
     * today's script. (2) Only the opening lines are voiced before Play ([PreparedStore.HEAD_MS]); [StreamPrep] keeps
     * voicing the rest ahead of the playhead, retries failures with spaced backoff and falls back to the phone's voice.
     * (3) The timeline uses real clip lengths where known and padded slots elsewhere, so it still ends exactly on time.
     */
    private suspend fun build(app: Context, req: MedRequest, prefs: MedPrefs): MedSessionData = withContext(Dispatchers.IO) {
        val cache = TtsCache(app.cacheDir)
        val (voice, key) = MedSessionMaker.voice(app, prefs, req.mode)
        // 1) script: prepared ahead, or written now
        val id: String; val script: MedScript; val scriptNote: String?; val prepNote: String
        when (val tk = runCatching { PreparedStore(cache).take(req.mode, req.minutes, voice?.takeIf { key != null }, LocalDate.now(), System.currentTimeMillis()) }
            .getOrElse { PreparedStore.Take.Miss("read failed") }) {
            is PreparedStore.Take.Hit -> { id = tk.p.id; script = tk.p.script.copy(sound = req.sound); scriptNote = tk.p.scriptNote; prepNote = "used (${tk.p.voicedLines}/${tk.p.totalLines} lines voiced ahead)" }
            is PreparedStore.Take.Miss -> {
                id = MedSessionMaker.newId()
                val w = MedSessionMaker.writeScript(app, req.mode, req.minutes, req.score, req.recentTitles, id)
                script = w.first.copy(sound = req.sound); scriptNote = w.second; prepNote = "not used: ${tk.why}"
            }
        }
        update { it.copy(prepTitle = script.title) }
        var voiceNote: String? = when {
            !req.mode.voiced -> null
            !prefs.voiceOn -> "Voice is off in settings"
            voice == null || key == null -> "No voice key yet"
            else -> null
        }
        fun offline(note: String?): MedSessionData {
            val t = TimelineBuilder.build(script)
            return MedSessionData(id, script, t, QueuePlan.plan(t, emptyMap()), null, note, scriptNote, req.sound, prepNote = prepNote)
        }
        if (voice == null || key == null) return@withContext offline(voiceNote)

        // 2) the opening lines now, the rest in the background
        val t0 = TimelineBuilder.build(script)
        val stats = VoiceStats()
        val prep = StreamPrep(id, voice, key, TtsClient(UrlTtsHttp()), cache, t0.cues(), SlotPlan.due(t0), local = deviceVoice,
            stats = stats, log = { CoachLog.line(it) })
        streamPrep = prep
        Thread({ runCatching { prep.run(clock = { streamClock() }) }.onFailure { Log.w(TAG, "voice stream", it) } }, "pulse-med-voice").apply { isDaemon = true; start() }
        val head = PreparedStore.headKeys(t0)
        val t1 = System.currentTimeMillis()
        update { it.copy(prep = PrepProgress(PrepStep.VOICE, head.size - prep.waiting(head), head.size)) }
        while (isActive) {
            val w = prep.waiting(head)
            update { it.copy(prep = PrepProgress(PrepStep.VOICE, head.size - w, head.size)) }
            if (w == 0 || prep.finished || System.currentTimeMillis() - t1 > HEAD_WAIT_MS) break
            delay(150)
        }
        if (!isActive) { prep.cancelled = true; return@withContext offline(null) }
        stats.headReady.set(head.count { prep.clips[it] != null })
        if (prep.clips.isEmpty() && (prep.fatal != null || deviceVoice == null)) {
            prep.cancelled = true; streamPrep = null
            return@withContext offline(prep.fatal?.let { "Voice unavailable: $it" } ?: "Voice unavailable offline")
        }
        // learn this voice's real pace from online clips (not the phone-voice fallbacks)
        val estMs = t0.events.filterIsInstance<Ev.Speak>().associate { it.key to it.durMs }
        val online = prep.clips.filter { (k, c) -> !k.startsWith("cue:") && !c.file.name.startsWith("dev_") }.mapValues { it.value.ms }
        val ratio = SlotSizing.learnedRatio(online, estMs)?.let { r -> (r + prefs.paceRatio(voice.id)) / 2 } ?: prefs.paceRatio(voice.id)
        if (online.isNotEmpty()) prefs.setPaceRatio(voice.id, ratio)
        // 3) the timeline with real lengths + slots, re-timed queue
        val real = prep.clips.filterKeys { !it.startsWith("cue:") }.mapValues { it.value.ms }
        val t = SlotSizing.timeline(script, real, ratio)
        prep.setDue(SlotPlan.due(t))
        val p0 = QueuePlan.plan(t, prep.clips.toMap())
        val plan = p0.copy(captions = p0.captions.map { it.copy(voiced = true) }, extraChimes = emptyList())
        if (prep.fatal != null) voiceNote = "Online voice unavailable (${prep.fatal}): using the phone's voice"
        runCatching { cache.prune(keep = id) }
        MedSessionData(id, script, t, plan, voice, voiceNote, scriptNote, req.sound, VoiceStream(SlotPlan.slots(t), prep.clips, stats), prepNote)
    }

    /** Heard position for the voice queue's deadlines while a session plays (null before Play). */
    private fun streamClock(): Long? = when (_state.value.phase) {
        RunPhase.PLAYING, RunPhase.PAUSED -> positionMs()
        RunPhase.PREPARING, RunPhase.READY -> null
        else -> { streamPrep?.cancelled = true; null }
    }

    private fun stopStream() { streamPrep?.cancelled = true; streamPrep = null }

    fun cancelPrepare() {
        prepJob?.cancel(); prepJob = null; stopStream()
        _state.value = MedRun()
    }

    // ------------------------------------------------------------------------------------------------ playback

    fun play(ctx: Context) {
        val app = ctx.applicationContext; appCtx = app
        val st = _state.value
        val s = st.session ?: return
        when (st.phase) {
            RunPhase.PAUSED -> { resume(); return }
            RunPhase.PLAYING -> return
            RunPhase.READY -> {}
            else -> return
        }
        finishing = false
        val cache = TtsCache(app.cacheDir)
        // v1.0.1: recorded ambience decodes in the background; the procedural layers play (and crossfade over) meanwhile.
        loadAmbience(app, s.sound)
        val sc = Soundscape(MedPlayer.SAMPLE_RATE, s.id.hashCode().toLong(), s.sound.gains, MedAmbience.bank)
        soundscape = sc
        val voice: VoiceSource = s.stream?.let { st ->
            StreamVoiceTrack(st.slots, st.clips, { cache.read(it.file) }) { slot, out -> if (!slot.cue) onSlot(st.stats, slot, out) }
        } ?: VoiceTrack(s.plan.items) { cache.read(it.file) }
        val mixer = MedMixer(MedPlayer.SAMPLE_RATE, sc, voice, s.timeline.chimes + s.plan.extraChimes,
            s.timeline.totalMs, seed = s.id.hashCode().toLong() xor 0x1234, voiceGain = st.gains.voice.toDouble(),
            ambienceGain = st.gains.ambience.toDouble(), chimeGain = st.gains.chimes.toDouble(), bowlSamples = { MedAmbience.bank.bowls })
        val p = runCatching { MedPlayer(mixer) { scope.launch { finish(completed = true) } } }.getOrElse {
            Log.w(TAG, "audio track failed", it); update { u -> u.copy(error = "Audio couldn't start on this phone.") }; return
        }
        player = p
        vibrator = MedVibrator(app)
        startedAt = System.currentTimeMillis()
        requestFocus(app)
        p.play()
        update { it.copy(phase = RunPhase.PLAYING, error = null) }
        MedService.start(app)
        startHaptics(s.timeline)
    }

    fun pause() {
        if (_state.value.phase != RunPhase.PLAYING) return
        player?.pause(); vibrator?.cancel()
        update { it.copy(phase = RunPhase.PAUSED) }
    }

    fun resume() {
        if (_state.value.phase != RunPhase.PAUSED) return
        appCtx?.let { requestFocus(it) }
        player?.play()
        update { it.copy(phase = RunPhase.PLAYING) }
        _state.value.session?.let { startHaptics(it.timeline) }
    }

    fun toggle(ctx: Context) = when (_state.value.phase) {
        RunPhase.PLAYING -> pause()
        RunPhase.PAUSED -> resume()
        RunPhase.READY -> play(ctx)
        else -> {}
    }

    /** Ends the session now (it is logged with the time actually listened). */
    fun stop() { scope.launch { finish(completed = false) } }

    /** Leave a prepared-but-unplayed session, or the end screen. */
    fun close() {
        if (_state.value.phase == RunPhase.PLAYING || _state.value.phase == RunPhase.PAUSED) { stop(); return }
        prepJob?.cancel(); stopStream(); releasePlayer(); _state.value = MedRun()
        deviceVoice?.shutdown(); deviceVoice = null
    }

    fun setHaptics(on: Boolean) {
        appCtx?.let { MedPrefs(it).haptics = on }
        if (!on) vibrator?.cancel()
        update { it.copy(haptics = on) }
    }

    fun setCaptions(on: Boolean) { appCtx?.let { MedPrefs(it).captions = on }; update { it.copy(captions = on) } }

    fun setGains(g: MedGains) {
        appCtx?.let { MedPrefs(it).apply { voiceGain = g.voice; ambienceGain = g.ambience; chimeGain = g.chimes } }
        player?.setGains(g.voice.toDouble(), g.ambience.toDouble(), g.chimes.toDouble())
        update { it.copy(gains = g) }
    }

    private fun onSlot(stats: VoiceStats, slot: com.deb.pulse.med.Slot, out: StreamVoiceTrack.SlotOutcome) {
        val key = slot.key
        if (out == StreamVoiceTrack.SlotOutcome.MISSING || out == StreamVoiceTrack.SlotOutcome.TOO_LONG) stats.captionOnlyAt += slot.startMs
        when (out) {
            StreamVoiceTrack.SlotOutcome.PLAYED -> stats.played.incrementAndGet()
            StreamVoiceTrack.SlotOutcome.PLAYED_LATE -> { stats.played.incrementAndGet(); stats.playedLate.incrementAndGet() }
            StreamVoiceTrack.SlotOutcome.MISSING -> { stats.missed.incrementAndGet(); CoachLog.line("med voice: $key caption only (no clip in time; last error ${stats.lastError ?: "none"})") }
            StreamVoiceTrack.SlotOutcome.TOO_LONG -> { stats.tooLong.incrementAndGet(); CoachLog.line("med voice: $key caption only (clip longer than its slot)") }
        }
    }

    private fun loadAmbience(app: Context, p: SoundPreset) {
        val names = AmbienceAssets.needed(p.gains)
        if (names.all { MedAmbience.bank.has(it) || MedAmbience.bank.failed.containsKey(it) }) return
        scope.launch(Dispatchers.IO) { runCatching { MedAmbience.load(app, names) }.onFailure { Log.w(TAG, "ambience", it) } }
    }

    fun setSound(p: SoundPreset) {
        appCtx?.let { loadAmbience(it, p) }
        soundscape?.gains = p.gains
        update { it.copy(session = it.session?.copy(sound = p)) }
    }

    /** Breath haptics: one waveform per breath phase, fired as the heard position crosses into it. */
    private fun startHaptics(t: Timeline) {
        hapticJob?.cancel()
        hapticJob = scope.launch {
            var last = -1
            val strength = appCtx?.let { MedPrefs(it).hapticStrength.toDouble() } ?: 0.7
            while (isActive && _state.value.phase == RunPhase.PLAYING) {
                val ms = positionMs()
                val i = MedClock.indexAt(t, ms)
                if (i != last && i >= 0) {
                    val e = t.events[i]
                    val into = ms - e.startMs
                    if (e is Ev.Breath && _state.value.haptics && into < 350) vibrator?.cue(e.phase, e.durMs - into, strength)
                    last = i
                }
                delay(25)
            }
        }
    }

    private suspend fun finish(completed: Boolean) {
        if (finishing) return
        finishing = true
        val st = _state.value
        val s = st.session ?: run { finishing = false; return }
        if (st.phase != RunPhase.PLAYING && st.phase != RunPhase.PAUSED) { finishing = false; return }
        val heard = if (completed) s.timeline.totalMs else positionMs().coerceAtMost(s.timeline.totalMs)
        hapticJob?.cancel(); vibrator?.cancel()
        appCtx?.let { writeDiag(it, s, heard) }
        stopStream()
        releasePlayer()
        abandonFocus()
        val now = System.currentTimeMillis()
        val entry = MedEntry(s.id, startedAt.takeIf { it > 0 } ?: (now - heard), now, s.mode, s.script.minutes * 60, (heard / 1000).toInt(),
            s.script.title, s.script.source)
        update { it.copy(phase = RunPhase.ENDED, entry = entry, hc = if (entry.qualifies) HcSave.Saving else HcSave.TooShort) }
        val app = appCtx ?: return
        MedPrefetch.ensureDaily(app); MedPrefetch.soon(app, 3)
        withContext(Dispatchers.IO) {
            val store = MedLogStore(app.filesDir)
            runCatching { store.upsert(entry) }
            if (!entry.qualifies) return@withContext
            val hc = runCatching { saveToHealth(app, entry) }.getOrElse { Log.w(TAG, "log save failed", it); HcSave.LocalOnly("Saved in Pulse") }
            if (hc == HcSave.Written) runCatching { store.upsert(entry.copy(hcClientId = com.deb.pulse.log.LogIds.hcClientId(logId(entry)))) }
            update { it.copy(hc = hc) }
        }
    }

    private fun writeDiag(app: Context, s: MedSessionData, heardMs: Long) {
        val lines = buildList {
            add("session ${s.mode.id} ${s.script.minutes} min · heard ${heardMs / 1000} s · script ${s.script.source.name.lowercase()}${s.scriptNote?.let { " ($it)" } ?: ""}")
            add("prepared ahead: ${s.prepNote ?: "n/a"}")
            add("voice: " + (s.voice?.let { "${it.provider.id} ${it.model} ${it.voice}" } ?: "none") + (s.voiceNote?.let { " · $it" } ?: "") +
                (deviceVoice?.label?.let { " · phone voice $it" } ?: ""))
            s.stream?.stats?.let { st ->
                add("voice lines: ${st.summary()}")
                st.reasons().takeIf { it.isNotEmpty() }?.let { r -> add("voice failures: " + r.entries.joinToString { "${it.key} ×${it.value}" }) }
            }
            add("ambience: ${MedAmbience.bank.describe(s.sound.gains)}")
        }
        MedDiag.session(app, lines)
    }

    /** The Pulse log row for a session ("med-<id>", so a re-save is idempotent). */
    fun logId(e: MedEntry) = "med-" + e.id

    fun logMode(m: MedMode): MeditationMode = when (m) {
        MedMode.CALM -> MeditationMode.CALM; MedMode.FOCUS -> MeditationMode.FOCUS; MedMode.SLEEP -> MeditationMode.SLEEP_WIND_DOWN
        MedMode.RECOVERY -> MeditationMode.RECOVERY; MedMode.BOX -> MeditationMode.BOX_BREATHING; MedMode.BODY_SCAN -> MeditationMode.BODY_SCAN
        MedMode.OPEN -> MeditationMode.OPEN_TIMER
    }

    /** Writes the session as a MINDFULNESS log (shows in history and the Today card) and to Health Connect. */
    suspend fun saveToHealth(app: Context, e: MedEntry): HcSave {
        val listenedMs = e.listenedSec * 1000L
        val payload = Mindfulness(logMode(e.mode), e.listenedSec / 60.0, e.completed)
        val now = System.currentTimeMillis()
        val rec = LogRecords.create(payload, ts = e.endMs - listenedMs, now = now, zone = ZoneId.systemDefault(), id = logId(e), notes = e.title)
        val stored = LogStore.get(app).save(rec)
        val r = HcLogWriter.get(app).writeNow(stored)
        return when (r.status) {
            HcWriteStatus.WRITTEN -> HcSave.Written
            HcWriteStatus.NO_PERMISSION -> HcSave.NeedsPermission
            HcWriteStatus.FEATURE_UNAVAILABLE -> HcSave.LocalOnly("Your Health Connect version doesn't take mindfulness sessions yet")
            HcWriteStatus.UNAVAILABLE -> HcSave.LocalOnly("Health Connect isn't available")
            HcWriteStatus.SKIPPED, HcWriteStatus.DELETED_MEANWHILE -> HcSave.LocalOnly("Saved in Pulse")
            HcWriteStatus.FAILED -> HcSave.LocalOnly("Saved in Pulse · Health Connect will be retried")
        }
    }

    /** After the user allowed the mindfulness permission on the end screen. */
    fun retryHealth(ctx: Context) {
        val app = ctx.applicationContext
        val e = _state.value.entry ?: return
        update { it.copy(hc = HcSave.Saving) }
        scope.launch(Dispatchers.IO) {
            val hc = runCatching {
                val w = HcLogWriter.get(app).resync(setOf(com.deb.pulse.log.MetricKey.MINDFULNESS))
                val mine = w.firstOrNull { it.id == logId(e) }
                if (mine?.status == HcWriteStatus.WRITTEN) HcSave.Written else saveToHealth(app, e)
            }.getOrElse { HcSave.LocalOnly("Saved in Pulse") }
            update { it.copy(hc = hc) }
        }
    }

    private fun releasePlayer() {
        hapticJob?.cancel(); hapticJob = null
        player?.let { p -> runCatching { p.release() } }
        player = null; soundscape = null
        MedAmbience.bank.clear()          // ~20 MB of decoded loops: freed between sessions
    }

    // ------------------------------------------------------------------------------------------------ audio focus

    private fun requestFocus(ctx: Context) {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        val req = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setOnAudioFocusChangeListener { ch ->
                // a call or another player: pause, and let the user resume (never auto-resume a meditation)
                if (ch == AudioManager.AUDIOFOCUS_LOSS || ch == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause()
            }.build().also { focus = it }
        runCatching { am.requestAudioFocus(req) }
    }

    private fun abandonFocus() {
        val ctx = appCtx ?: return
        focus?.let { f -> runCatching { ctx.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(f) } }
    }

    /** Render / test hook: put the runtime in a given state without audio. */
    internal fun debugSet(run: MedRun) { _state.value = run }
}
