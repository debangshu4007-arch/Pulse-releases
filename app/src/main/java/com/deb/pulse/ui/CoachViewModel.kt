package com.deb.pulse.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.deb.pulse.coach.Coach
import com.deb.pulse.coach.CoachClient
import com.deb.pulse.coach.CoachDb
import com.deb.pulse.coach.CoachLog
import com.deb.pulse.coach.CoachNote
import com.deb.pulse.coach.CoachPlan
import com.deb.pulse.coach.CoachPrefs
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.CoachStore
import com.deb.pulse.coach.CoachSummary
import com.deb.pulse.coach.ChatRow
import com.deb.pulse.coach.KeyVault
import com.deb.pulse.coach.ModelCatalogPolicy
import com.deb.pulse.coach.NoteRow
import com.deb.pulse.coach.Redact
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.coach.UrlCoachHttp
import com.deb.pulse.coach.WorkoutBrief
import com.deb.pulse.score.DailyScore
import com.deb.pulse.ui.screens.Detail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import com.deb.pulse.coach.CoachPlanIntent
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** One chat bubble. v1.1.1: [at] = when it was written (epoch ms, from ChatRow.at; 0 = unknown), for day dividers and history dates. */
data class ChatMsg(val id: Long, val role: String, val text: String, val failed: Boolean = false, val at: Long = 0L,
                   /** v1.3.2: the reply stopped for length (or the stream broke) and wasn't completed → "Continue". In memory only. */
                   val truncated: Boolean = false)

/** Settings → AI coach, the Today Coach card, "What this means" and Ask Pulse. */
data class CoachUi(
    val hasKey: Boolean = false,
    val maskedKey: String = "",
    val enabled: Boolean = true,
    /** v0.8.0: who serves the coach; [hasKey]/[maskedKey]/[modelId] are this provider's. */
    val provider: CoachProvider = CoachProvider.DEFAULT,
    /** Masked key per provider that has one saved (the picker marks them). */
    val savedKeys: Map<CoachProvider, String> = emptyMap(),
    val modelId: String = Coach.DEFAULT.id,
    /** Custom provider's base URL as typed. */
    val base: String = "",
    /** Ids from the provider's GET /models after Test key (empty = only the built-in suggestions). */
    val models: List<String> = emptyList(),
    val loadingModels: Boolean = false,
    val modelsError: String? = null,
    /** v0.7.1: which OpenCode plan the key bills against (Go subscription by default). */
    val plan: CoachPlan = CoachPlan.DEFAULT,
    /** Quiet line after Pulse switched plans on its own (a 402 on one plan, success on the other). */
    val planNote: String? = null,
    val testing: Boolean = false,
    val testResult: String? = null,
    val testOk: Boolean? = null,
    val note: CoachNote? = null,
    val generating: Boolean = false,
    /** Why the note is rule-based right now (no key, error code…), shown small under the card. */
    val noteInfo: String? = null,
    /** v1.3.2: Ask Pulse reply style (Plain default) and whether the coach already asked about it in chat. */
    val replyStyle: com.deb.pulse.coach.ReplyStyle = com.deb.pulse.coach.ReplyStyle.PLAIN,
    val styleAsked: Boolean = false,
    /** v1.3.2: the first-run "I can build you a plan" offer was used or dismissed. */
    val planOfferDone: Boolean = false,
    /** v1.3.8: the vault has been read once (until then [hasKey] is unknown, so Ask Pulse routing stays unchanged). */
    val keysLoaded: Boolean = false,
    /** Local Coach Memory facts shared across Ask Pulse and Pulse Live. */
    val memories: List<com.deb.pulse.coach.MemoryItem> = emptyList(),
) {
    val aiReady: Boolean get() = hasKey && enabled && (provider != CoachProvider.CUSTOM || Coach.normalizeBase(base) != null)
}

/**
 * v1.0 (design review #11, v10b-today request): an AI note's bedtime must agree with the Bed & wake card. When it
 * falls outside [usual bed − 60 min, usual bed + 30 min] (median of the last 7 nights) or isn't a clock, the rule
 * coach's clamped bedtime replaces it. Without a usual bedtime the note is left as it is.
 */
object CoachNoteSanity {
    fun bedtime(n: CoachNote, scores: List<DailyScore>, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): CoachNote {
        val usual = com.deb.pulse.coach.SleepTiming.medianBed(com.deb.pulse.coach.SleepTiming.lastNights(scores), zone) ?: return n
        val m = Regex("""(\d{1,2}):(\d{2})""").find(n.bedtime)
        val at = m?.let { val h = it.groupValues[1].toInt(); val mm = it.groupValues[2].toInt(); if (h in 0..23 && mm in 0..59) com.deb.pulse.coach.SleepTiming.fromNoon(h * 60 + mm) else null }
        if (at != null && at in (usual - 60)..(usual + 30)) return n
        return n.copy(bedtime = RuleCoach.bedtime(scores, zone))
    }
}

data class ChatUi(val messages: List<ChatMsg> = emptyList(), val streaming: String? = null, val sending: Boolean = false, val error: String? = null,
                  /** v1.3.2: plan cards already saved ("<msgId>:<blockIndex>" → the confirmation line). */
                  val saved: Map<String, String> = emptyMap(),
                  /** v1.3.2: the id of the reply a "Continue" is appending to (its bubble shows the stream). */
                  val continuing: Long? = null)

class CoachViewModel(app: Application) : AndroidViewModel(app) {
    private val vault = KeyVault(app)
    private val prefs = CoachPrefs(app)
    private val db by lazy { CoachDb.get(app).dao() }
    private val client = CoachClient(UrlCoachHttp(), Coach.userAgent(com.deb.pulse.BuildConfig.VERSION_NAME)) { CoachLog.line(it) }

    private val _ui = MutableStateFlow(CoachUi())
    val ui = _ui.asStateFlow()
    private val _chat = MutableStateFlow(ChatUi())
    val chat = _chat.asStateFlow()

    private var lastAttempt = 0L
    private val modelAttemptLock = Any()
    private val lastModelAttempt = mutableMapOf<CoachProvider, Long>()
    private val fetchingModels = mutableSetOf<CoachProvider>()

    /** Extra summary sections (Pulse Age, Body scan) published by other features. */
    @Volatile var extras: Map<String, JSONObject> = emptyMap()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            // v0.8.0: the single OpenCode key / model of earlier versions become OpenCode's per-provider entries.
            runCatching { CoachStore.migrate(prefs.kv, vault.kv) }
            val loaded = load(_ui.value.copy(enabled = prefs.enabled, plan = prefs.plan, planNote = prefs.planNote, base = prefs.base,
                replyStyle = prefs.replyStyle, styleAsked = prefs.styleAsked, planOfferDone = prefs.planOfferDone), prefs.provider)
            _ui.value = loaded
            if (loaded.hasKey) refreshModels(force = false)
            val rows = runCatching { db.chat() }.getOrDefault(emptyList())
            // v1.0.1: cut-off replies keep their "Continue" across restarts (ids in CoachPrefs)
            val cut = com.deb.pulse.coach.TruncatedReplies.prune(prefs.truncatedIds, rows.map { it.id })
            _chat.value = ChatUi(rows.map { ChatMsg(it.id, it.role, it.text, it.failed, it.at, truncated = it.id in cut) })
        }
    }

    /** The UI state for provider [p]: its key (masked), model and fetched models. Never holds a plain key. */
    private fun load(u: CoachUi, p: CoachProvider): CoachUi {
        val saved = CoachProvider.entries.mapNotNull { pr -> runCatching { vault.load(pr) }.getOrNull()?.let { pr to Redact.mask(it) } }.toMap()
        val mems = runCatching { com.deb.pulse.coach.CoachMemory.load(prefs.kv) }.getOrDefault(emptyList())
        return u.copy(provider = p, savedKeys = saved, hasKey = saved[p] != null, maskedKey = saved[p].orEmpty(), modelId = prefs.model(p),
            models = prefs.models(p), testResult = null, testOk = null, loadingModels = false, modelsError = null, keysLoaded = true, memories = mems)
    }

    fun refreshMemories() = viewModelScope.launch(Dispatchers.IO) {
        val mems = runCatching { com.deb.pulse.coach.CoachMemory.load(prefs.kv) }.getOrDefault(emptyList())
        _ui.value = _ui.value.copy(memories = mems)
    }

    fun deleteMemory(id: String) = viewModelScope.launch(Dispatchers.IO) {
        val mems = com.deb.pulse.coach.CoachMemory.delete(prefs.kv, id)
        _ui.value = _ui.value.copy(memories = mems)
    }

    fun clearMemories() = viewModelScope.launch(Dispatchers.IO) {
        com.deb.pulse.coach.CoachMemory.clear(prefs.kv)
        _ui.value = _ui.value.copy(memories = emptyList())
    }

    private fun model() = Coach.model(prefs.model(prefs.provider), prefs.provider)
    private val provider get() = prefs.provider
    private val base get() = prefs.base.takeIf { provider == CoachProvider.CUSTOM }

    /** Switching keeps every provider's key; the new provider's own key and model come back. */
    fun setProvider(p: CoachProvider) = viewModelScope.launch(Dispatchers.IO) {
        if (p == prefs.provider) return@launch
        prefs.provider = p
        val loaded = load(_ui.value, p)
        _ui.value = loaded
        if (loaded.hasKey) refreshModels(force = false)
    }

    fun saveKey(k: String) = viewModelScope.launch(Dispatchers.IO) {
        val p = provider
        runCatching { vault.save(p, k) }
        val m = Redact.mask(k.trim())
        val has = k.isNotBlank()
        _ui.value = _ui.value.copy(
            hasKey = has, maskedKey = m,
            savedKeys = if (has) _ui.value.savedKeys + (p to m) else _ui.value.savedKeys - p,
            testResult = null, testOk = null, modelsError = null,
        )
        if (has) refreshModels(force = true)
    }

    fun clearKey() = viewModelScope.launch(Dispatchers.IO) {
        val p = provider
        runCatching { vault.save(p, null) }
        prefs.setModels(p, emptyList())
        synchronized(modelAttemptLock) { lastModelAttempt.remove(p) }
        _ui.value = _ui.value.copy(
            hasKey = false, maskedKey = "", savedKeys = _ui.value.savedKeys - p,
            models = emptyList(), loadingModels = false, modelsError = null,
            testResult = null, testOk = null,
        )
    }

    /** v1.3.2: Settings → AI coach → Reply style. Choosing one there also counts as the in-chat question answered. */
    fun setReplyStyle(st: com.deb.pulse.coach.ReplyStyle) { prefs.replyStyle = st; prefs.styleAsked = true; _ui.value = _ui.value.copy(replyStyle = st, styleAsked = true) }
    /** v1.3.2: the coach's one-time in-chat question ("more visual replies?"). */
    fun answerStyleOffer(visual: Boolean) = setReplyStyle(if (visual) com.deb.pulse.coach.ReplyStyle.VISUAL else com.deb.pulse.coach.ReplyStyle.PLAIN)
    fun dismissPlanOffer() { prefs.planOfferDone = true; _ui.value = _ui.value.copy(planOfferDone = true) }

    fun setEnabled(on: Boolean) { prefs.enabled = on; _ui.value = _ui.value.copy(enabled = on) }
    fun setModel(id: String) { prefs.setModel(provider, id); _ui.value = _ui.value.copy(modelId = id.trim(), testResult = null, testOk = null) }
    fun setBase(b: String) {
        prefs.base = b
        synchronized(modelAttemptLock) { lastModelAttempt.remove(CoachProvider.CUSTOM) }
        _ui.value = _ui.value.copy(base = b.trim(), testResult = null, testOk = null, modelsError = null)
        if (provider == CoachProvider.CUSTOM && Coach.normalizeBase(b) != null && _ui.value.hasKey) refreshModels(force = false)
    }
    fun setPlan(p: CoachPlan) {
        prefs.plan = p; prefs.planNote = null
        _ui.value = _ui.value.copy(plan = p, planNote = null, testResult = null, testOk = null, modelsError = null)
        if (p == CoachPlan.GO && _ui.value.hasKey) refreshModels(force = true)
    }

    /** After the 402 fallback answered on the other plan: remember that plan and say so, quietly. */
    private fun <T> remember(o: CoachClient.Outcome<T>) {
        if (o !is CoachClient.Outcome.Ok || !o.switched) return
        val note = "Switched to ${o.plan.short}: ${o.plan.other.short} returned 402 (no balance)."
        prefs.plan = o.plan; prefs.planNote = note
        _ui.value = _ui.value.copy(plan = o.plan, planNote = note)
    }

    /** Fetch GET …/models for the active provider when stale/missing or when [force] is true. */
    fun refreshModels(force: Boolean = false) {
        viewModelScope.launch {
            val (p, b, pl) = withContext(Dispatchers.IO) { Triple(provider, base, prefs.plan) }
            fetchModels(p, b, pl, force)
        }
    }

    /** Test key, then (on OK or 404 unknown model) GET …/models to fill the model list. */
    fun testKey() = viewModelScope.launch { runTest() }

    /**
     * v1.3.8 / v1.0 Ask Pulse BYOK sheet: switch to [p] (any provider), save [k] (blank = keep the saved one), Custom's [base] / [model] in the same encrypted per-provider store as Settings, then
     * run the same connection test ([runTest]). The sheet continues into the coach when testOk turns true.
     */
    fun setupKey(p: CoachProvider, k: String, base: String? = null, model: String? = null) = viewModelScope.launch {
        _ui.value = _ui.value.copy(testing = true, testResult = null, testOk = null)
        withContext(Dispatchers.IO) {
            prefs.provider = p
            // blank = test the key already saved for this provider (the picker marks it "Key saved")
            if (k.isNotBlank()) runCatching { vault.save(p, k.trim()) }
            if (p == CoachProvider.CUSTOM && base != null) prefs.base = base
            if (!model.isNullOrBlank()) prefs.setModel(p, model)
            _ui.value = load(_ui.value.copy(base = prefs.base), p).copy(testing = true)
        }
        runTest()
    }

    private suspend fun runTest() {
        val p = provider
        val b = base
        val pl = prefs.plan
        _ui.value = _ui.value.copy(testing = true, testResult = null, testOk = null)
        val r = withContext(Dispatchers.IO) { val k = vault.load(p); if (k == null) CoachClient.Outcome.Failed(0, "no key saved") else client.testKey(model(), k, pl, "pulse-test-" + java.util.UUID.randomUUID(), p, b) }
        remember(r)
        val activePlan = prefs.plan
        val shouldFetch = (r is CoachClient.Outcome.Ok || (r is CoachClient.Outcome.Failed && r.code == 404)) &&
            Coach.modelsUrl(Coach.Target(activePlan, provider = p, base = b)) != null
        _ui.value = when (r) {
            is CoachClient.Outcome.Ok -> _ui.value.copy(testing = false, testResult = r.value, testOk = true, loadingModels = shouldFetch)
            is CoachClient.Outcome.Failed -> _ui.value.copy(testing = false, testResult = r.message, testOk = false, loadingModels = shouldFetch)
        }
        if (!shouldFetch) return
        fetchModels(p, b, activePlan, force = true)
    }

    private suspend fun fetchModels(p: CoachProvider, b: String?, pl: CoachPlan, force: Boolean) {
        val hasUrl = Coach.modelsUrl(Coach.Target(pl, provider = p, base = b)) != null
        var alreadyFetching = false
        val shouldRun = withContext(Dispatchers.IO) {
            val hasKey = vault.has(p)
            val cachedCount = prefs.models(p).size
            val fetchedAt = prefs.modelsAt(p)
            val now = System.currentTimeMillis()
            synchronized(modelAttemptLock) {
                if (p in fetchingModels) {
                    alreadyFetching = true
                    return@withContext false
                }
                val last = lastModelAttempt[p] ?: 0L
                val go = ModelCatalogPolicy.shouldRefresh(hasKey, hasUrl, cachedCount, fetchedAt, last, now, force)
                if (go) {
                    fetchingModels += p
                    lastModelAttempt[p] = now
                }
                go
            }
        }
        if (!shouldRun) {
            if (!alreadyFetching && provider == p && _ui.value.loadingModels) {
                _ui.value = _ui.value.copy(loadingModels = false)
            }
            return
        }
        if (provider == p) _ui.value = _ui.value.copy(loadingModels = true, modelsError = if (force) null else _ui.value.modelsError)
        try {
            val m = withContext(Dispatchers.IO) { vault.load(p)?.let { client.models(it, p, pl, b) } }
            when (m) {
                is CoachClient.Outcome.Ok -> {
                    val stillHasKey = withContext(Dispatchers.IO) {
                        val ok = vault.has(p)
                        if (ok) prefs.setModels(p, m.value)
                        ok
                    }
                    if (stillHasKey && provider == p) {
                        _ui.value = _ui.value.copy(loadingModels = false, models = m.value, modelsError = null)
                    }
                }
                is CoachClient.Outcome.Failed -> {
                    if (provider == p) {
                        _ui.value = _ui.value.copy(
                            loadingModels = false,
                            modelsError = if (force) m.message else _ui.value.modelsError,
                        )
                    }
                }
                null -> {
                    if (provider == p) _ui.value = _ui.value.copy(loadingModels = false)
                }
            }
        } finally {
            synchronized(modelAttemptLock) { fetchingModels -= p }
            if (provider == p && _ui.value.loadingModels) {
                _ui.value = _ui.value.copy(loadingModels = false)
            }
        }
    }

    /**
     * Today's note: the cached one for the day (an AI note is kept all day; a rule-based one is upgraded once a key
     * works), otherwise generated once the refresh has finished. [force] = the manual refresh on the card.
     */
    fun ensureNote(scores: List<DailyScore>, workouts: List<WorkoutBrief>, refreshing: Boolean, force: Boolean = false) = viewModelScope.launch {
        val d = scores.lastOrNull() ?: return@launch
        if (_ui.value.generating) return@launch
        val rules = RuleCoach.note(scores)
        val summary = CoachSummary.build(scores, workouts, extras = extras).toString()
        val hash = CoachSummary.hash(summary)
        val cached = withContext(Dispatchers.IO) { runCatching { db.note(d.date.toString()) }.getOrNull() }
        // v1.0.1: a cached note written for a different recovery than today's score is not reused (CoachNoteSync)
        val rec = d.recovery.score
        val cachedNote = cached?.let { CoachNote.fromJson(it.json) }?.takeUnless { com.deb.pulse.coach.CoachNoteSync.stale(it, rec) }
        val ready = _ui.value.aiReady
        when (com.deb.pulse.coach.CoachPolicy.decide(cachedNote, ready, refreshing, force, System.currentTimeMillis() - lastAttempt)) {
            com.deb.pulse.coach.CoachPolicy.Action.USE_CACHED -> { val n = CoachNoteSanity.bedtime(cachedNote!!, scores); _ui.value = _ui.value.copy(note = n, noteInfo = info(n, null)); return@launch }
            com.deb.pulse.coach.CoachPolicy.Action.RULES -> {
                val keep = _ui.value.note?.takeIf { it.source == CoachNote.Source.AI && !com.deb.pulse.coach.CoachNoteSync.stale(it, rec) }
                _ui.value = _ui.value.copy(note = keep ?: rules, noteInfo = info(keep ?: rules, null)); return@launch
            }
            com.deb.pulse.coach.CoachPolicy.Action.GENERATE -> Unit
        }
        lastAttempt = System.currentTimeMillis()
        _ui.value = _ui.value.copy(generating = true, note = _ui.value.note?.takeUnless { com.deb.pulse.coach.CoachNoteSync.stale(it, rec) } ?: rules)
        val r = withContext(Dispatchers.IO) { vault.load(provider)?.let { client.dailyNote(model(), it, summary, prefs.plan, Coach.noteSession(d.date.toString(), prefs.installId), provider, base) } ?: CoachClient.Outcome.Failed(0, "no key saved") }
        remember(r)
        val note = when (r) { is CoachClient.Outcome.Ok -> CoachNoteSanity.bedtime(r.value, scores).withBasis(rec); is CoachClient.Outcome.Failed -> rules }
        withContext(Dispatchers.IO) {
            runCatching {
                if (r is CoachClient.Outcome.Ok || cached == null) db.putNote(NoteRow(d.date.toString(), hash, note.toJson(), note.source.name, System.currentTimeMillis()))
                db.pruneNotes(d.date.minusDays(60).toString())
            }
        }
        _ui.value = _ui.value.copy(generating = false, note = note, noteInfo = info(note, (r as? CoachClient.Outcome.Failed)?.message))
    }

    private fun info(n: CoachNote, err: String?): String? = when {
        n.source == CoachNote.Source.AI -> "AI note · ${n.model ?: model().id}"
        err != null -> "Rule-based note · AI unavailable ($err)"
        !_ui.value.hasKey -> "Rule-based note · add a key in Settings → AI coach for AI notes"
        !_ui.value.enabled -> "Rule-based note · AI coach is off"
        else -> "Rule-based note"
    }

    /** "What this means" for a detail page: the AI note's paragraph when there is one, else the rule-based one. */
    fun meaning(detail: Detail, scores: List<DailyScore>): String? {
        val k = keyOf(detail)
        return _ui.value.note?.meanings?.get(k) ?: RuleCoach.meanings(scores)[k]
    }

    // ------------------------------------------------------------------------------------------ Ask Pulse

    /** v1.1.1: the one clock every Ask Pulse date comes from; null = the system clock in the phone's CURRENT zone (read per send). */
    @Volatile var clock: java.time.Clock? = null

    /**
     * v1.1.1 (chat.md): the context carries "now" (local date/time/zone), today's data status and [lastSync]; history
     * turns are date-prefixed (earlier assistant turns as stale snapshots) and a thread that spans days adds a
     * day-change note to the system prompt. Each message keeps its own timestamp (ChatRow.at).
     */
    fun send(question: String, focus: Detail?, scores: List<DailyScore>, workouts: List<WorkoutBrief>, lastSync: java.time.Instant? = null,
             library: List<com.deb.pulse.train.Exercise> = emptyList()) = viewModelScope.launch {
        val q = question.trim()
        if (q.isEmpty() || _chat.value.sending) return@launch
        if (CoachPlanIntent.isPlanAsk(q) && !prefs.planOfferDone) dismissPlanOffer()
        val clk = clock ?: java.time.Clock.systemDefaultZone()
        val turns = _chat.value.messages.filter { !it.failed }.map { com.deb.pulse.coach.ChatTurn(it.role, it.text, it.at) }
        val history = com.deb.pulse.coach.ChatTime.history(turns, clk)
        val dayNote = com.deb.pulse.coach.ChatTime.dayChangeNote(turns, clk)
        val sentAt = clk.millis()
        val uid = withContext(Dispatchers.IO) { runCatching { db.addChat(ChatRow(role = "user", text = q, focus = focus?.name, at = sentAt)) }.getOrDefault(-System.nanoTime()) }
        _chat.value = _chat.value.copy(messages = _chat.value.messages + ChatMsg(uid, "user", q, at = sentAt), sending = true, streaming = "", error = null)
        val lastReply = _chat.value.messages.lastOrNull { it.role == "assistant" && !it.failed }?.text
        val ctx = withContext(Dispatchers.IO) { context(q, lastReply, focus, scores, workouts, clk, lastSync, library) }
        val sb = StringBuilder()
        val r = withContext(Dispatchers.IO) {
            val k = vault.load(provider) ?: return@withContext CoachClient.Outcome.Failed(0, "no key saved")
            client.chatFull(model(), k, ctx, history, q, prefs.plan, prefs.chatSession, provider, base, dayNote, style = prefs.replyStyle) { delta -> sb.append(delta); _chat.value = _chat.value.copy(streaming = sb.toString()) }
        }
        val (text, failed) = when (r) {
            is CoachClient.Outcome.Ok -> com.deb.pulse.coach.ChatTime.stripEcho(r.value.text) to false
            is CoachClient.Outcome.Failed -> Coach.chatFailure(r.code, r.message) to true
        }
        val truncated = (r as? CoachClient.Outcome.Ok)?.value?.truncated == true
        remember(r)
        val doneAt = clk.millis()
        val aid = withContext(Dispatchers.IO) { runCatching { db.addChat(ChatRow(role = "assistant", text = text, focus = focus?.name, at = doneAt, failed = failed)) }.getOrDefault(-System.nanoTime()) }
        if (truncated) runCatching { prefs.truncatedIds = com.deb.pulse.coach.TruncatedReplies.mark(prefs.truncatedIds, aid, true) }
        _chat.value = _chat.value.copy(messages = _chat.value.messages + ChatMsg(aid, "assistant", text, failed, doneAt, truncated), sending = false, streaming = null, error = if (failed) text else null)
    }

    /**
     * v1.3.2: "Continue" under a cut-off reply: sends the reply so far back with the continue prompt and appends the
     * rest to the same bubble (and its stored row). The question is the user turn right before it.
     */
    fun continueReply(id: Long, focus: Detail?, scores: List<DailyScore>, workouts: List<WorkoutBrief>, lastSync: java.time.Instant? = null,
                      library: List<com.deb.pulse.train.Exercise> = emptyList()) = viewModelScope.launch {
        if (_chat.value.sending) return@launch
        val msgs = _chat.value.messages
        val idx = msgs.indexOfFirst { it.id == id }.takeIf { it > 0 } ?: return@launch
        val m = msgs[idx]
        val qIdx = (idx - 1 downTo 0).firstOrNull { msgs[it].role == "user" } ?: return@launch
        val q = msgs[qIdx].text
        val clk = clock ?: java.time.Clock.systemDefaultZone()
        val turns = msgs.take(qIdx).filter { !it.failed }.map { com.deb.pulse.coach.ChatTurn(it.role, it.text, it.at) }
        val history = com.deb.pulse.coach.ChatTime.history(turns, clk)
        _chat.value = _chat.value.copy(sending = true, continuing = id, streaming = m.text, error = null)
        val ctx = withContext(Dispatchers.IO) { context(q, m.text, focus, scores, workouts, clk, lastSync, library) }
        val sb = StringBuilder(m.text)
        val r = withContext(Dispatchers.IO) {
            val k = vault.load(provider) ?: return@withContext CoachClient.Outcome.Failed(0, "no key saved")
            client.chatFull(model(), k, ctx, history, q, prefs.plan, prefs.chatSession, provider, base, com.deb.pulse.coach.ChatTime.dayChangeNote(turns, clk),
                style = prefs.replyStyle, partial = m.text, autoContinues = 0) { d -> sb.append(d); _chat.value = _chat.value.copy(streaming = sb.toString()) }
        }
        remember(r)
        val upd = when (r) {
            is CoachClient.Outcome.Ok -> m.copy(text = r.value.text, truncated = r.value.truncated)
            is CoachClient.Outcome.Failed -> m // keep the partial reply and its Continue; say why below
        }
        if (r is CoachClient.Outcome.Ok) withContext(Dispatchers.IO) {
            runCatching { db.updateChat(id, upd.text) }
            runCatching { prefs.truncatedIds = com.deb.pulse.coach.TruncatedReplies.mark(prefs.truncatedIds, id, upd.truncated) }
        }
        _chat.value = _chat.value.copy(messages = _chat.value.messages.map { if (it.id == id) upd else it }, sending = false, streaming = null, continuing = null,
            error = (r as? CoachClient.Outcome.Failed)?.let { Coach.chatFailure(it.code, it.message) })
    }

    /** The Ask Pulse context: scores + v1.3.2 profile / nutrition (and the exercise names when it's about a workout plan). */
    private suspend fun context(q: String, lastReply: String?, focus: Detail?, scores: List<DailyScore>, workouts: List<WorkoutBrief>, clk: java.time.Clock,
                                lastSync: java.time.Instant?, library: List<com.deb.pulse.train.Exercise>): String {
        val ex = extras.toMutableMap()
        runCatching {
            val app = getApplication<Application>()
            val n = CoachNutritionSource.read(app, clk)
            ex["profile"] = com.deb.pulse.coach.CoachPlans.profileJson(n.profile)
            ex["nutrition"] = com.deb.pulse.coach.CoachPlans.nutritionJson(n.profile, n.plan, n.today, n.yesterday)
            val mems = com.deb.pulse.coach.CoachMemory.load(prefs.kv)
            if (mems.isNotEmpty()) ex["memories"] = JSONObject().put("items", com.deb.pulse.coach.CoachMemory.toJson(mems))
        }
        if (library.isNotEmpty() && com.deb.pulse.coach.CoachPlans.wantsLibrary(q, lastReply)) ex["exercise_library"] = com.deb.pulse.coach.CoachPlans.libraryJson(library)
        return CoachSummary.chatContext(scores, workouts, focus, ex, clk.zone, clk, lastSync).toString()
    }

    /** v1.3.2: a mealplan card → the saved meal plan (applies from today; yesterday keeps its own plan). */
    fun saveMealPlan(key: String, card: com.deb.pulse.coach.RichReply.Block.MealPlanCard) = viewModelScope.launch(Dispatchers.IO) {
        val app = getApplication<Application>()
        val n = runCatching { CoachNutritionSource.read(app, java.time.Clock.systemDefaultZone()) }.getOrNull()
        val plan = com.deb.pulse.log.MealPlanMath.fromCoach(card.kcal, card.proteinG, card.carbsG, card.fatG, card.meals, card.note,
            com.deb.pulse.ui.log.MealPlanStore.load(app).current, n?.profile?.weightKg, System.currentTimeMillis())
        com.deb.pulse.ui.log.MealPlanStore.save(app, plan)
        markSaved(key, "Saved as your meal plan · see Meals")
    }

    fun markSaved(key: String, line: String) { _chat.value = _chat.value.copy(saved = _chat.value.saved + (key to line)) }

    fun clearChat() = viewModelScope.launch(Dispatchers.IO) { runCatching { db.clearChat() }; prefs.newChatSession(); prefs.truncatedIds = emptySet(); _chat.value = ChatUi() }

    companion object {
        fun keyOf(d: Detail): String = when (d) {
            Detail.RECOVERY, Detail.DRIVERS -> "recovery"; Detail.STRAIN -> "strain"; Detail.SLEEP -> "sleep"; Detail.HR -> "hr"
            Detail.HRV -> "hrv"; Detail.RHR -> "rhr"; Detail.SPO2 -> "spo2"; Detail.BREATHING -> "breathing"; Detail.DEBT -> "debt"
            Detail.BEDWAKE -> "bedwake"; Detail.STEPS -> "steps"
        }

        fun briefs(ws: List<com.deb.pulse.train.Workout>, typeOf: (String) -> com.deb.pulse.train.ExerciseType, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): List<WorkoutBrief> =
            ws.filter { !it.deleted && it.endedAt != null }.map { w ->
                WorkoutBrief(java.time.Instant.ofEpochMilli(w.startedAt).atZone(zone).toLocalDate(), w.name, (w.durationMs() / 60000).toInt(),
                    com.deb.pulse.train.TrainMath.completedSets(w), com.deb.pulse.train.TrainMath.workoutVolume(w, typeOf), w.strain)
            }
    }
}

/**
 * v1.3.2: the profile + meal-plan facts the coach reads, from their existing stores (read only): age and sex from
 * the profile settings ([com.deb.pulse.data.Stores]), weight from the newest weight log else the training profile
 * bodyweight, height from the profile height else the newest height log, the saved meal plan, and today's /
 * yesterday's meals.
 */
object CoachNutritionSource {
    data class Snapshot(val profile: com.deb.pulse.log.PlanProfile, val plan: com.deb.pulse.log.MealPlan?,
                        val today: com.deb.pulse.log.DayVsPlan?, val yesterday: com.deb.pulse.log.DayVsPlan?)

    suspend fun read(app: Application, clk: java.time.Clock): Snapshot {
        val zone = clk.zone
        val store = com.deb.pulse.data.store.LogStore.get(app)
        val settings = runCatching { com.deb.pulse.data.Stores(app).currentSettings().profile }.getOrNull()
        val wLog = runCatching { store.history(com.deb.pulse.log.MetricKey.WEIGHT, limit = 5) }.getOrDefault(emptyList())
            .filter { it.deletedAt == null }.maxByOrNull { it.ts }?.let { (it.payload as? com.deb.pulse.log.Weight)?.kg }
        val bw = wLog ?: runCatching { com.deb.pulse.train.data.AccountStore(app).account.first().bodyweightKg }.getOrNull()
        val hLog = runCatching { store.history(com.deb.pulse.log.MetricKey.HEIGHT, limit = 5) }.getOrDefault(emptyList())
            .filter { it.deletedAt == null }.maxByOrNull { it.ts }?.let { (it.payload as? com.deb.pulse.log.Height)?.cm }
        val h = com.deb.pulse.data.ProfileBody.load(app)?.cm ?: hLog
        val profile = com.deb.pulse.log.PlanProfile.of(bw, h, settings?.age, settings?.sex)
        val hist = com.deb.pulse.ui.log.MealPlanStore.load(app)
        val today = java.time.LocalDate.now(clk)
        val from = today.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val meals = com.deb.pulse.log.MealPlanMath.logged(runCatching { store.history(com.deb.pulse.log.MetricKey.MEAL, from = from) }.getOrDefault(emptyList()))
        return Snapshot(profile, hist.current,
            com.deb.pulse.log.MealPlanMath.day(today, hist.planFor(today), meals, zone),
            com.deb.pulse.log.MealPlanMath.day(today.minusDays(1), hist.planFor(today.minusDays(1)), meals, zone))
    }
}
