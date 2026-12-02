package com.deb.pulse.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.deb.pulse.data.AppSettings
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.Diagnostics
import com.deb.pulse.data.HcAvailability
import com.deb.pulse.data.HealthConnectRepository
import com.deb.pulse.data.Refresher
import com.deb.pulse.data.RefreshProgress
import com.deb.pulse.data.Stores
import com.deb.pulse.score.UserProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class Gate { CHECKING, NO_HEALTH_CONNECT, UPDATE_HEALTH_CONNECT, NEEDS_PERMISSION, READY }

class PulseViewModel(app: Application) : AndroidViewModel(app) {
    private val stores = Stores(app)
    private val repo = HealthConnectRepository(app)
    private val refresher = Refresher(app)

    val cache: StateFlow<CachedState> = stores.cache.stateIn(viewModelScope, SharingStarted.Eagerly, CachedState())
    val settings: StateFlow<AppSettings> = stores.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val diagnostics: StateFlow<Diagnostics> = stores.diagnostics.stateIn(viewModelScope, SharingStarted.Eagerly, Diagnostics())

    /** Live progress + per-type statuses while a refresh runs (null when idle). */
    private val _progress = MutableStateFlow<RefreshProgress?>(null)
    val progress = _progress.asStateFlow()

    private val _gate = MutableStateFlow(Gate.CHECKING)
    val gate = _gate.asStateFlow()

    private val _refreshing = MutableStateFlow(false)
    val refreshing = _refreshing.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    private val _granted = MutableStateFlow<Set<String>>(emptySet())
    val granted = _granted.asStateFlow()

    /** Emits once per completed refresh so the UI can fire the confirm haptic. */
    private val _refreshDone = MutableStateFlow(0)
    val refreshDone = _refreshDone.asStateFlow()

    private val _refreshNotice = MutableStateFlow<com.deb.pulse.data.sync.RefreshNotice.Notice?>(null)
    val refreshNotice = _refreshNotice.asStateFlow()
    private var noticeJob: kotlinx.coroutines.Job? = null

    fun dismissRefreshNotice() {
        noticeJob?.cancel()
        _refreshNotice.value = null
    }

    var permissionsToRequest: Set<String> = HealthConnectRepository.READ_PERMISSIONS
        private set

    /** v0.8.2: last sync / last background run, and what the local store holds (Settings → Data, Data check). */
    val syncStatus: StateFlow<com.deb.pulse.data.SyncStatus> = stores.syncStatus.stateIn(viewModelScope, SharingStarted.Eagerly, com.deb.pulse.data.SyncStatus())
    private val _storeStats = MutableStateFlow<com.deb.pulse.data.store.StoreStats?>(null)
    val storeStats = _storeStats.asStateFlow()
    /** "available" / "unavailable" / null (unknown) for Health Connect's background-read feature. */
    private val _bgFeature = MutableStateFlow<String?>(null)
    val bgFeature = _bgFeature.asStateFlow()

    fun loadStoreStats() = viewModelScope.launch { _storeStats.value = runCatching { com.deb.pulse.data.store.HealthStore(getApplication()).stats() }.getOrNull() }

    fun setSyncInterval(i: com.deb.pulse.data.sync.SyncInterval) = viewModelScope.launch {
        stores.setSyncInterval(i)
        com.deb.pulse.data.sync.SyncScheduler.ensure(getApplication())
    }

    init {
        // v0.8.2: stored data shows at once; Health Connect's permission check (up to 16 s on a stuck binder) no longer
        // holds Today on a blank screen when Pulse already has data of its own.
        viewModelScope.launch {
            val has = runCatching { stores.cache.first { it.loaded }.scores.isNotEmpty() }.getOrDefault(false)
            if (has && _gate.value == Gate.CHECKING) _gate.value = Gate.READY
        }
    }

    fun checkGate() = viewModelScope.launch {
        val s = stores.currentSettings()
        if (s.demoMode) { _gate.value = Gate.READY; return@launch }
        // v0.6: with the Google Health cloud as the only source (or connected in Auto), Today works without Health Connect.
        val cloudOnly = s.sourceMode == com.deb.pulse.gh.SourceMode.GOOGLE_HEALTH
        val hcGate = if (cloudOnly) Gate.READY else when (runCatching { HealthConnectRepository.availability(getApplication()) }.getOrDefault(HcAvailability.NOT_INSTALLED)) {
            HcAvailability.NOT_INSTALLED -> Gate.NO_HEALTH_CONNECT
            HcAvailability.UPDATE_REQUIRED -> Gate.UPDATE_HEALTH_CONNECT
            HcAvailability.AVAILABLE -> {
                permissionsToRequest = runCatching { repo.requestablePermissions() }.getOrDefault(HealthConnectRepository.READ_PERMISSIONS)
                _bgFeature.value = if (HealthConnectRepository.PERM_BACKGROUND in permissionsToRequest) "available" else "unavailable"
                val (g, _) = repo.grantedPermissionsOrNull() // timed (8 s + retry): never leaves the app on a blank screen
                if (g == null) Gate.READY // check itself failed: go on, the Data check reports what happened
                else {
                    _granted.value = g
                    // v0.8.2: with data of its own Pulse stays on Today (the banner says what's missing) instead of onboarding.
                    val hasData = stores.cache.first { it.loaded }.scores.isNotEmpty()
                    if (g.containsAll(HealthConnectRepository.CORE_PERMISSIONS) || hasData) Gate.READY else Gate.NEEDS_PERMISSION
                }
            }
        }
        _gate.value = if (hcGate != Gate.READY && s.cloudOn) Gate.READY else hcGate
        if (_gate.value == Gate.READY) {
            // v0.8.2: sync on every app open (incremental, so cheap), at most once per [OPEN_SYNC_MIN] minutes.
            val c = stores.cache.first()
            val last = stores.syncStatus.first().lastSyncAt
            if (c.scores.isEmpty() || last == null || System.currentTimeMillis() - last.toEpochMilli() > OPEN_SYNC_MIN * 60_000) refresh(auto = true)
        }
    }

    private companion object { const val OPEN_SYNC_MIN = 5L }

    fun onPermissionsResult(granted: Set<String>) {
        _granted.value = granted
        checkGate()
    }

    /** v0.7: a few failed reads retry by themselves (twice, 30 s apart) instead of asking for a pull. */
    private val _retrying = MutableStateFlow(false)
    val retrying = _retrying.asStateFlow()
    private var autoRetries = 0
    /** Set by a source / profile change: the next refresh may legitimately lower values. */
    @Volatile private var skipStabilize = false

    fun refresh(stabilize: Boolean = true, auto: Boolean = false): kotlinx.coroutines.Job = viewModelScope.launch {
        if (_refreshing.value) return@launch
        if (!auto) {
            autoRetries = 0
            dismissRefreshNotice()
        }
        _refreshing.value = true
        val r: Result<com.deb.pulse.data.RefreshOutcome>
        try {
            val stab = stabilize && !skipStabilize
            skipStabilize = false
            r = refresher.refresh(stab) { _progress.value = it }
            _error.value = r.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
        } finally {
            _progress.value = null
            _refreshing.value = false
        }
        _refreshDone.value += 1
        val d = stores.diagnostics.first()
        if (!auto && r.isSuccess) {
            val s = stores.currentSettings()
            val latest = stores.cache.first().scores.lastOrNull()
            val zone = java.time.ZoneId.systemDefault()
            val today = java.time.LocalDate.now(zone)
            val newest = (listOfNotNull(timelines.value[today]?.hr?.lastOrNull()?.time) + d.types.mapNotNull { it.newest }).maxOrNull()
            val tracker = com.deb.pulse.data.sync.TrackerApp.find(getApplication())?.label
            val fmt = java.time.format.DateTimeFormatter.ofPattern("d MMM HH:mm")
            val notice = com.deb.pulse.data.sync.RefreshNotice.evaluate(
                demo = s.demoMode,
                hasError = _error.value != null,
                hasNewData = r.getOrNull()?.hasNewData ?: true,
                todayScore = latest,
                today = today,
                newestData = newest,
                trackerLabel = tracker,
                newestText = { it.atZone(zone).format(fmt) },
            )
            if (notice != null) {
                _refreshNotice.value = notice
                noticeJob?.cancel()
                noticeJob = viewModelScope.launch {
                    kotlinx.coroutines.delay(8_000)
                    _refreshNotice.value = null
                }
            }
        }
        val kind = com.deb.pulse.diag.Diagnosis.banner(d.types, d.setup, com.deb.pulse.diag.CloudDiagnosis.covered(d.cloud)).kind
        val minor = kind == com.deb.pulse.diag.BannerKind.PARTIAL || kind == com.deb.pulse.diag.BannerKind.ERRORS
        if (minor && autoRetries < 2) {
            autoRetries++
            _retrying.value = true
            kotlinx.coroutines.delay(30_000)
            _retrying.value = false
            refresh(stabilize = true, auto = true)
        } else _retrying.value = false
    }

    fun saveProfile(p: UserProfile) = viewModelScope.launch { stores.saveProfile(p); run { skipStabilize = true; refresh(stabilize = false) } }

    fun setDemo(on: Boolean) = viewModelScope.launch { skipStabilize = true; stores.setDemo(on); checkGate(); run { skipStabilize = true; refresh(stabilize = false) } }
    fun setAnimations(on: Boolean) = viewModelScope.launch { stores.setAnimations(on) }
    fun setHaptics(on: Boolean) = viewModelScope.launch { stores.setHaptics(on) }

    fun clearError() { _error.value = null }

    // ------------------------------------------------------------------------------------------ v0.6 Google Health

    private val _ghBusy = MutableStateFlow(false)
    val ghBusy = _ghBusy.asStateFlow()
    /** A consent screen to launch (first authorization for the picked account). */
    private val _ghConsent = MutableStateFlow<android.app.PendingIntent?>(null)
    val ghConsent = _ghConsent.asStateFlow()
    private val _ghMessage = MutableStateFlow<String?>(null)
    val ghMessage = _ghMessage.asStateFlow()
    private var pendingAccount: String? = null
        set(v) { field = v; _ghRetryAccount.value = v }
    /** v0.6.1: the account the last Connect attempt picked (Retry connect re-authorizes it without the chooser). */
    private val _ghRetryAccount = MutableStateFlow<String?>(null)
    val ghRetryAccount = _ghRetryAccount.asStateFlow()

    fun setSourceMode(m: com.deb.pulse.gh.SourceMode) = viewModelScope.launch { skipStabilize = true; stores.setSourceMode(m); checkGate(); run { skipStabilize = true; refresh(stabilize = false) } }

    /** Step 2 of Connect: the account picked in the system chooser → authorize (silently if already granted). */
    fun ghAccountPicked(email: String?) = viewModelScope.launch {
        if (email == null) { _ghMessage.value = "No account picked."; return@launch }
        _ghBusy.value = true; _ghMessage.value = null; pendingAccount = email
        when (val r = com.deb.pulse.gh.GhAuth.authorize(getApplication(), email)) {
            is com.deb.pulse.gh.GhAuth.Result.NeedsConsent -> _ghConsent.value = r.intent
            is com.deb.pulse.gh.GhAuth.Result.Token -> finishConnect(email, r)
            is com.deb.pulse.gh.GhAuth.Result.Failed -> {
                _ghMessage.value = com.deb.pulse.gh.GhConsentDiag.userMessage(r.statusCode, r.message)
                _ghBusy.value = false
                stores.saveCloudReport(com.deb.pulse.gh.CloudReport(email, com.deb.pulse.gh.CloudState.AUTH_FAILED, r.message, java.time.Instant.now()))
            }
        }
    }

    fun ghConsentLaunched() { _ghConsent.value = null }

    /** v0.6.1 "Retry connect": re-runs authorize() for the account already picked (no chooser). False → no account known, use the chooser. */
    fun ghRetryConnect(): Boolean {
        val email = com.deb.pulse.gh.GhConsentDiag.retryAccount(pendingAccount, settings.value.ghAccount, diagnostics.value.cloud?.account) ?: return false
        ghAccountPicked(email)
        return true
    }

    /** Step 3: the consent screen returned. */
    fun ghConsentResult(data: android.content.Intent?, ok: Boolean, resultCode: Int = if (ok) android.app.Activity.RESULT_OK else android.app.Activity.RESULT_CANCELED) = viewModelScope.launch {
        val email = pendingAccount
        if (!ok) {
            // v0.6.1: don't throw the result away; ask Play services for the real status and keep every extra.
            val f = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { com.deb.pulse.gh.GhAuth.consentFailure(getApplication(), resultCode, data) }
            _ghBusy.value = false
            _ghMessage.value = com.deb.pulse.gh.GhConsentDiag.userMessage(f.statusCode, f.message, hasData = data != null)
            stores.saveCloudReport(com.deb.pulse.gh.CloudReport(email ?: stores.currentSettings().ghAccount, com.deb.pulse.gh.CloudState.AUTH_FAILED, f.message, java.time.Instant.now(), detail = f.dump))
            return@launch
        }
        if (email == null) { _ghBusy.value = false; _ghMessage.value = "Consent cancelled."; return@launch }
        when (val r = com.deb.pulse.gh.GhAuth.fromIntent(getApplication(), data)) {
            is com.deb.pulse.gh.GhAuth.Result.Token -> finishConnect(email, r)
            is com.deb.pulse.gh.GhAuth.Result.Failed -> {
                _ghMessage.value = com.deb.pulse.gh.GhConsentDiag.userMessage(r.statusCode, r.message)
                _ghBusy.value = false
            }
            is com.deb.pulse.gh.GhAuth.Result.NeedsConsent -> { _ghConsent.value = r.intent }
        }
    }

    /** Checks the account is linked to Google Health (users.getIdentity), saves it, backfills 30 days. */
    private suspend fun finishConnect(email: String, t: com.deb.pulse.gh.GhAuth.Result.Token) {
        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.deb.pulse.gh.UrlHttp().get(com.deb.pulse.gh.GhApi.IDENTITY_URL, t.token) }
        val missing = com.deb.pulse.gh.GhApi.SCOPES.filter { it !in t.scopes }
        _ghMessage.value = when {
            r.code in 200..299 -> if (missing.isEmpty()) "Connected. Backfilling 30 days…" else "Connected, but ${missing.size} scope(s) weren't granted: ${missing.joinToString { it.substringAfterLast('.') .let { s -> s } }}"
            r.code == -1 -> "Saved; couldn't reach Google (${r.error}). Pulse retries on the next sync."
            else -> com.deb.pulse.gh.GhParse.error(r.code, r.body).let { "Saved, but Google Health answered HTTP ${r.code}: ${it.explain()}" }
        }
        stores.setGhAccount(email)
        if (stores.currentSettings().sourceMode == com.deb.pulse.gh.SourceMode.HEALTH_CONNECT) stores.setSourceMode(com.deb.pulse.gh.SourceMode.AUTO)
        _ghBusy.value = false
        checkGate(); run { skipStabilize = true; refresh(stabilize = false) }
    }

    fun ghDisconnect() = viewModelScope.launch {
        val email = stores.currentSettings().ghAccount ?: return@launch
        _ghBusy.value = true
        com.deb.pulse.gh.GhAuth.revoke(getApplication(), email)
        com.deb.pulse.gh.GhRepository(getApplication()).clear()
        stores.setGhAccount(null)
        stores.saveCloudReport(com.deb.pulse.gh.CloudReport(null, com.deb.pulse.gh.CloudState.NOT_CONNECTED, "Disconnected $email."))
        _ghMessage.value = "Disconnected $email. Cloud data removed from this phone."
        _ghBusy.value = false
        checkGate(); run { skipStabilize = true; refresh(stabilize = false) }
    }

    /** Day breakdowns for the detail pages. */
    val timelines: StateFlow<Map<java.time.LocalDate, com.deb.pulse.score.DayTimeline>> = com.deb.pulse.data.TimelineStore(app).let { ts ->
        viewModelScope.launch { ts.ensureLoaded() }
        ts.flow.catch { emit(emptyMap()) }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())
    }
}
