package com.deb.pulse

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.deb.pulse.data.DailyRefreshWorker
import com.deb.pulse.data.HealthConnectRepository
import com.deb.pulse.diag.ReadState
import com.deb.pulse.score.Sex
import com.deb.pulse.train.Routine
import com.deb.pulse.train.RoutineEditor
import com.deb.pulse.train.data.AccountMode
import com.deb.pulse.ui.Gate
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.P
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.PulseViewModel
import com.deb.pulse.ui.T
import com.deb.pulse.ui.TrainViewModel
import com.deb.pulse.ui.components.rememberHaptics
import com.deb.pulse.ui.screens.DataCheckScreen
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.DetailScreen
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.LocalAnimScope
import com.deb.pulse.ui.screens.LocalSharedScope
import com.deb.pulse.ui.screens.container
import com.deb.pulse.ui.screens.SettingsScreen
import com.deb.pulse.ui.train.AccountScreen
import com.deb.pulse.ui.train.AccountSettings
import com.deb.pulse.ui.train.ExerciseDetailScreen
import com.deb.pulse.ui.train.ExercisePicker
import com.deb.pulse.ui.train.ExerciseStatsList
import com.deb.pulse.ui.train.FinishScreen
import com.deb.pulse.ui.train.HistoryScreen
import com.deb.pulse.ui.train.LiveWorkoutScreen
import com.deb.pulse.ui.train.PlateDialog
import com.deb.pulse.ui.train.ResumePrompt
import com.deb.pulse.ui.train.ProfileDraft
import com.deb.pulse.ui.train.RoutineEditorScreen
import com.deb.pulse.ui.train.TrainScreen
import com.deb.pulse.ui.train.WorkoutDetailScreen
import com.deb.pulse.ui.train.forced
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope

class MainActivity : ComponentActivity() {
    private val vm: PulseViewModel by viewModels()
    private val train: TrainViewModel by viewModels()
    private val coach: com.deb.pulse.ui.CoachViewModel by viewModels()
    /** Set when the workout notification was tapped. */
    val openWorkout = MutableStateFlow(0)
    /** v0.9: a route asked for by an intent (extra "pulse_route", e.g. the meditation notification); consumed by App. */
    val routeReq = MutableStateFlow<String?>(null)
    /** v0.8.1: showing the "crashed last time" screen; nothing else is loaded. */
    private var crashMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // v1.3.3: the manifest starts on Theme.Pulse.Launch (gradient + P, matching the in-app loader); the real window
        // theme takes over before the first frame so later window resizes never show the launch picture.
        setTheme(R.style.Theme_Pulse)
        super.onCreate(savedInstanceState)
        // Android 12+: the system splash (plum + P) fades into the loader's gradient instead of cutting to it
        if (Build.VERSION.SDK_INT >= 31) runCatching {
            splashScreen.setOnExitAnimationListener { v ->
                v.animate().alpha(0f).setDuration(220L).withEndAction { v.remove() }.start()
            }
        }
        // v1.0: load the saved theme (Pulse until it arrives); bars follow its light / dark base.
        com.deb.pulse.ui.theme.ThemeController.init(applicationContext)
        applySystemBars()
        // v0.8.1: the previous run crashed → show the report before loading anything else (no view models touched).
        CrashLog.install(application)
        val crash = CrashLog.read(this)
        crashMode = crash != null
        if (crash != null) {
            setContent { CrashScreen(crash) { CrashLog.clear(this); recreate() } }
            return
        }
        // v0.8.2: periodic background sync (Settings → Data, default every hour); replaces the 09:30 daily job.
        lifecycleScope.launch { com.deb.pulse.data.sync.SyncScheduler.ensure(applicationContext) }
        // v1.3 alerts: 15-min evaluation job + notification channels (roadmap/v1.3/alerts.md)
        runCatching { com.deb.pulse.alerts.AlertScheduler.ensure(applicationContext) }
        if (intent?.getStringExtra("open") == "workout") openWorkout.value++
        intent?.getStringExtra(com.deb.pulse.ui.med.MedRoutes.EXTRA)?.let { routeReq.value = it }
        // v0.9 safety nets: meal photos never outlive an estimate; orphaned attachment/tmp files go; pending HC log writes retry.
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { com.deb.pulse.coach.ImagePrep.wipeStale(com.deb.pulse.coach.ImagePrep.tempDir(filesDir)) }
            runCatching { com.deb.pulse.data.store.LogStore.get(applicationContext).sweepFiles() }
            runCatching { com.deb.pulse.data.hcwrite.HcLogWriter.get(applicationContext).syncPending() }
        }
        setContent {
            val s by vm.settings.collectAsStateWithLifecycle()
            // a theme switch between dark and light re-applies the window bars (icons + the pre-35 nav bar colour)
            val darkTheme = com.deb.pulse.ui.theme.ThemeController.tokens.dark
            LaunchedEffect(darkTheme) { applySystemBars() }
            PulseTheme(animations = s.animations, haptics = s.haptics) { App(vm, train, coach, openWorkout, routeReq) }
        }
    }

    /**
     * v0.6: the 3-button navigation bar was white (enableEdgeToEdge's default light scrim). Both bars are now dark and
     * transparent, contrast enforcement is off, and the legacy colours are set to black as a fallback for HyperOS,
     * which ignores some of these flags. The dock and scroll content pad themselves above the bar.
     */
    @Suppress("DEPRECATION")
    private fun applySystemBars() {
        // v1.0: icons follow the theme (dark icons on Barbie / Aero / Citrus / light custom themes).
        val tk = com.deb.pulse.ui.theme.ThemeController.tokens
        val dark = tk.dark
        val style = if (dark) androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            else androidx.activity.SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
            window.isStatusBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT < 35) window.navigationBarColor = if (dark) android.graphics.Color.BLACK else tk.surface.page.toArgb()
        if (Build.VERSION.SDK_INT >= 28) window.navigationBarDividerColor = android.graphics.Color.TRANSPARENT
        androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightNavigationBars = !dark
            isAppearanceLightStatusBars = !dark
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applySystemBars() // HyperOS can reset the bar colour after dialogs / the permission sheet
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getStringExtra("open") == "workout") openWorkout.value++
        intent.getStringExtra(com.deb.pulse.ui.med.MedRoutes.EXTRA)?.let { routeReq.value = it }
    }

    override fun onResume() {
        super.onResume()
        if (!crashMode) vm.checkGate()
    }

    override fun onStop() {
        super.onStop()
        if (crashMode) return
        // Leaving the app normally keeps the workout clock and notification running.
        com.deb.pulse.train.data.WorkoutSession.dispatch(this, com.deb.pulse.train.SessionEvent.AppBackground)
    }
}

private enum class Tab(val label: String) { TODAY("Today"), TRAIN("Activities"), HISTORY("History"), SETTINGS("Settings") }

/**
 * v0.4 navigation: first-launch account choice, then four tabs (Today / Train / History / Settings) with a stack
 * of overlay routes (detail screens, Data check, routine editor, live workout, workout/exercise detail…). The
 * Health Connect onboarding (v0.3) now lives inside the Today tab, so training works without Health Connect.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun App(vm: PulseViewModel, tv: TrainViewModel, cv: com.deb.pulse.ui.CoachViewModel, openWorkout: MutableStateFlow<Int>, routeReq: MutableStateFlow<String?>) {
    val gate by vm.gate.collectAsStateWithLifecycle()
    val cache by vm.cache.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val refreshing by vm.refreshing.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val granted by vm.granted.collectAsStateWithLifecycle()
    val refreshDone by vm.refreshDone.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val diagnostics by vm.diagnostics.collectAsStateWithLifecycle()
    val refreshNotice by vm.refreshNotice.collectAsStateWithLifecycle()

    val account by tv.account.collectAsStateWithLifecycle()
    val library by tv.library.collectAsStateWithLifecycle()
    val workouts by tv.workouts.collectAsStateWithLifecycle()
    val routines by tv.routines.collectAsStateWithLifecycle()
    val folders by tv.folders.collectAsStateWithLifecycle()
    val active by tv.active.collectAsStateWithLifecycle()
    val finish by tv.finish.collectAsStateWithLifecycle()
    val toast by tv.toast.collectAsStateWithLifecycle()
    val busy by tv.busy.collectAsStateWithLifecycle()
    val openReq by openWorkout.collectAsStateWithLifecycle()
    val session by tv.session.collectAsStateWithLifecycle()
    val interrupted = session.phase == com.deb.pulse.train.SessionPhase.INTERRUPTED && active != null

    val coachUi by cv.ui.collectAsStateWithLifecycle()
    val chat by cv.chat.collectAsStateWithLifecycle()
    val retrying by vm.retrying.collectAsStateWithLifecycle()
    val briefs = remember(workouts) { com.deb.pulse.ui.CoachViewModel.briefs(workouts, tv::typeOf) }
    // v0.7: the coach note is (re)made once a refresh has finished; scores are final then.
    LaunchedEffect(cache.updatedAt, refreshing, coachUi.hasKey, coachUi.enabled) {
        if (!refreshing && cache.scores.isNotEmpty()) cv.ensureNote(cache.scores, briefs, refreshing)
    }
    val haptics = rememberHaptics()
    val reduce = LocalReduceMotion.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
    var stackStr by rememberSaveable { mutableStateOf("") }
    val stack = stackStr.split('|').filter { it.isNotEmpty() }
    // Always read the live value: effects of a route that is animating out may run after the stack changed.
    fun live() = stackStr.split('|').filter { it.isNotEmpty() }
    fun pushRaw(r: String) { stackStr = (live().filter { it != r } + r).joinToString("|") }
    // v1.3.8 (public v1): an Ask Pulse entry with no AI key opens the setup sheet instead of the chat (AskRoute).
    var askSetup by rememberSaveable { mutableStateOf<String?>(null) }
    // Pulse Live Phase 2: Live needs a Gemini key specifically (chat keeps working with any provider).
    // Without one, long-press opens the existing Ask setup preselected to Google AI Studio (KeyVault, no 2nd store).
    var liveSetup by rememberSaveable { mutableStateOf(false) }
    val liveKeyVault = remember(ctx) { com.deb.pulse.coach.KeyVault(ctx.applicationContext) }
    fun push(r: String) {
        if (com.deb.pulse.coach.AskRoute.decide(r, coachUi.keysLoaded, coachUi.provider, coachUi.savedKeys.keys) == com.deb.pulse.coach.AskRoute.Go.SETUP) { askSetup = r; return }
        pushRaw(r)
    }
    fun openLive() {
        if (!liveKeyVault.has(com.deb.pulse.coach.CoachProvider.GEMINI)) { liveSetup = true; return }
        push("live")
    }
    fun pop() { stackStr = live().dropLast(1).joinToString("|") }
    fun remove(r: String) { stackStr = live().filter { it != r }.joinToString("|") }
    fun clear() { stackStr = "" }
    val top = stack.lastOrNull()
    var plates by remember { mutableStateOf(false) }
    // v0.9 logs: one LogViewModel for every log screen + the quick-log sheet; the HC permission ask lives here (app level)
    // so it survives the sheet / meal flow closing right after the first save.
    val logVm: com.deb.pulse.ui.LogViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
    com.deb.pulse.ui.log.HcPermissionEffect(logVm)
    val bmiCutoffs by logVm.bmiCutoffs.collectAsStateWithLifecycle()
    val logUnits by logVm.units.collectAsStateWithLifecycle()
    var quickLog by rememberSaveable { mutableStateOf<String?>(null) }
    val waterGoal = remember { com.deb.pulse.ui.log.LogPrefs(ctx).waterGoalMl.toDouble() }
    val routeAsk by routeReq.collectAsStateWithLifecycle()
    LaunchedEffect(routeAsk) { routeAsk?.let { r -> routeReq.value = null; if (r.isNotBlank()) push(r) } }
    var askedHcWrite by rememberSaveable { mutableStateOf(false) }

    // v1.3.3 onboarding: each return of the permission sheet is counted (the welcome shows its helper after a denied / empty result)
    var permResults by rememberSaveable { mutableStateOf(0) }
    var replayOnboarding by rememberSaveable { mutableStateOf(0) }
    val launcher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { vm.onPermissionsResult(it); permResults++ }
    // v0.6 Google Health connect: system account picker (any Google account) → consent screen when needed.
    val ghChooser = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        vm.ghAccountPicked(com.deb.pulse.gh.GhAuth.accountFromChooser(res.data))
    }
    val ghConsentLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { res ->
        vm.ghConsentResult(res.data, res.resultCode == android.app.Activity.RESULT_OK, res.resultCode)
    }
    val ghConsent by vm.ghConsent.collectAsStateWithLifecycle()
    val ghBusy by vm.ghBusy.collectAsStateWithLifecycle()
    val ghMessage by vm.ghMessage.collectAsStateWithLifecycle()
    val ghRetry by vm.ghRetryAccount.collectAsStateWithLifecycle()
    val timelines by vm.timelines.collectAsStateWithLifecycle()
    val syncStatus by vm.syncStatus.collectAsStateWithLifecycle()
    val storeStats by vm.storeStats.collectAsStateWithLifecycle()
    val bgFeature by vm.bgFeature.collectAsStateWithLifecycle()
    val syncTile: @Composable (Boolean) -> Unit = { withStats ->
        com.deb.pulse.ui.screens.SyncTile(settings.syncInterval, syncStatus, com.deb.pulse.ui.screens.bgAccess(granted, bgFeature),
            onInterval = { vm.setSyncInterval(it) }, onAllowBackground = { launcher.launch(vm.permissionsToRequest) },
            stats = if (withStats) storeStats else null)
    }
    // v1.1.1 sync (roadmap/v1.1.1/sync.md): "today's data hasn't arrived" banner + HyperOS background-sync help.
    val tracker = remember(refreshing) { com.deb.pulse.data.sync.TrackerApp.find(ctx) }
    var staleHiddenFor by rememberSaveable { mutableStateOf<String?>(null) }
    val staleState = run {
        val now = java.time.ZonedDateTime.now()
        val newest = listOfNotNull(timelines[now.toLocalDate()]?.hr?.lastOrNull()?.time) + diagnostics.types.mapNotNull { it.newest }
        com.deb.pulse.data.sync.StaleData.check(now, cache.scores.lastOrNull(), newest.maxOrNull(), cache.scores.isNotEmpty(), settings.demoMode, refreshing)
            ?.takeIf { staleHiddenFor != now.toLocalDate().toString() }
    }
    val staleBanner: (@Composable () -> Unit)? = staleState?.let { st -> {
        com.deb.pulse.ui.screens.StaleDataBanner(st, tracker?.label,
            onOpenApp = { if (!com.deb.pulse.data.sync.TrackerApp.open(ctx, tracker)) vm.refresh() },
            onRefresh = { vm.refresh() },
            onDismiss = { staleHiddenFor = java.time.LocalDate.now().toString() })
    } }
    val syncHelp: @Composable () -> Unit = {
        com.deb.pulse.ui.screens.BackgroundSyncHelpCard(HealthConnectRepository.isXiaomi, tracker?.label,
            onOpenTrackerSettings = tracker?.let { t -> { HealthConnectRepository.startFirst(ctx, HealthConnectRepository.appDetailsIntent(t.pkg)) } },
            onOpenPulseSettings = { HealthConnectRepository.startFirst(ctx, HealthConnectRepository.appDetailsIntent(ctx.packageName)) },
            onOpenAutostart = if (HealthConnectRepository.isXiaomi) ({ HealthConnectRepository.startFirst(ctx, HealthConnectRepository.miuiAutostartIntent(), HealthConnectRepository.appDetailsIntent(ctx.packageName)) }) else null)
    }
    // v0.7 Body scan (7D and 30D windows), recomputed when workouts, scores or day breakdowns change.
    // v0.8.2: real inputs only (demo leftovers dropped unless Demo mode is on); steps feed the legs; under 7 data days
    // the scan is a labelled estimate (see BodyLoad / ALGORITHMS.md).
    val scans = remember(workouts, cache.scores, cache.coverage, timelines, account.bodyweightKg, library, settings.demoMode) {
        val zone = java.time.ZoneId.systemDefault()
        val ext = com.deb.pulse.train.BodyInputs.sessions(timelines.values, settings.demoMode)
        val sc = com.deb.pulse.train.BodyInputs.scores(cache.scores, cache.coverage.sourceApps, settings.demoMode)
        listOf(7, 30).associateWith { w ->
            com.deb.pulse.train.BodyLoad.scan(workouts, tv::exercise, tv::typeOf, tv::name, account.bodyweightKg, java.time.LocalDate.now(zone), zone, ext,
                sc, settings.profile.maxHr, w)
        }
    }
    LaunchedEffect(scans) { cv.extras = cv.extras + ("body_scan" to com.deb.pulse.coach.CoachExtras.bodyScan(scans[7])) }
    // v0.7 Pulse Age: 90-day averages; strength minutes from Pulse workouts plus strength sessions from the watch.
    val pulseAge = remember(cache.scores, settings.profile, briefs, timelines) {
        val zone = java.time.ZoneId.systemDefault()
        val strength = HashMap<java.time.LocalDate, Double>()
        briefs.forEach { b -> strength[b.date] = (strength[b.date] ?: 0.0) + b.minutes }
        timelines.values.flatMap { it.activities }.filter { a -> !a.info.source.contains("pulse", true) && Regex("(?i)strength|weight|lift|gym").containsMatchIn(a.info.name) }
            .forEach { a -> val d = a.info.start.atZone(zone).toLocalDate(); strength[d] = (strength[d] ?: 0.0) + java.time.Duration.between(a.info.start, a.info.end).toMinutes() }
        if (cache.scores.isEmpty()) null else com.deb.pulse.score.PulseAge.compute(cache.scores, settings.profile, strength)
    }
    // v1.3 alerts: missed-session replies (busy / tired / sore / sick / rest day) go to the coach context
    val alertState by remember { com.deb.pulse.alerts.AlertStore.get(ctx) }.state.collectAsStateWithLifecycle()
    LaunchedEffect(alertState.replies) { cv.extras = cv.extras + ("alert_replies" to com.deb.pulse.alerts.AlertCodec.coach(alertState, java.time.LocalDate.now())) }
    LaunchedEffect(pulseAge) { pulseAge?.let { cv.extras = cv.extras + ("pulse_age" to com.deb.pulse.score.PulseAge.summary(it)) } }
    LaunchedEffect(ghConsent) {
        ghConsent?.let { pi ->
            vm.ghConsentLaunched()
            runCatching { ghConsentLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(pi.intentSender).build()) }
        }
    }
    fun connectGh() { runCatching { ghChooser.launch(com.deb.pulse.gh.GhAuth.chooserIntent(settings.ghAccount)) } }
    val srcName = when {
        settings.sourceMode == com.deb.pulse.gh.SourceMode.GOOGLE_HEALTH -> "Google Health"
        settings.cloudOn -> "Health Connect or Google Health"
        else -> "Health Connect"
    }
    val writeLauncher = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        finish?.let { f -> tv.postProcess(f.workoutId) }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tv.ensureService() }
    fun askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            runCatching { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    LaunchedEffect(refreshDone) { if (refreshDone > 0) haptics.confirm() }
    LaunchedEffect(openReq) { if (openReq > 0 && active != null && !interrupted) push("workout") }
    LaunchedEffect(finish?.workoutId) {
        if (finish != null) {
            stackStr = "finish"
            // Ask once per session for Health Connect write access, then save the workout there.
            if (!askedHcWrite && HealthConnectRepository.availability(ctx) == com.deb.pulse.data.HcAvailability.AVAILABLE && !tv.canWriteHc()) {
                askedHcWrite = true
                runCatching { writeLauncher.launch(tv.writePermission) }
            }
        }
    }
    LaunchedEffect(toast) { if (toast != null) { android.widget.Toast.makeText(ctx, toast, android.widget.Toast.LENGTH_SHORT).show(); tv.clearToast() } }
    BackHandler(enabled = top == null && tab != Tab.TODAY) { tab = Tab.TODAY }
    BackHandler(enabled = top != null && top != "workout" && !top.startsWith("routine") && top != "library" && top != "stats" && top != "finish") { pop() }

    // v0.9 today-dash: user-owned layout + log/meditation cards (null until the stored layout has loaded).
    val dash = com.deb.pulse.ui.dash.rememberTodayDash(
        onRoute = { r ->
            when {
                r.startsWith("quicklog:") -> quickLog = r.removePrefix("quicklog:").takeIf { com.deb.pulse.log.MetricKey.parse(it) != null }
                else -> push(r)
            }
        },
        recovery = cache.scores.lastOrNull()?.recovery?.score,
        bodyScan = scans[7]?.let { sc -> { m -> com.deb.pulse.ui.screens.BodyScanCard(sc, m.container("BODY")) { push("body") } } },
        pulseAge = pulseAge?.let { pa -> { m -> com.deb.pulse.ui.screens.PulseAgeCard(pa, m.container("AGE")) { push("age") } } },
        bmiCutoffs = bmiCutoffs,
        waterGoalMl = waterGoal,
    )

    val tk = PulseTheme.tokens
    val routeKey = top ?: "tab:${tab.name}"
    // v1.0 #2: one status-bar scrim for every route, faded in by whatever scrolls (reset per route)
    val scrimScroll = com.deb.pulse.ui.theme.rememberScrimScroll()
    LaunchedEffect(routeKey) { scrimScroll.reset() }
    // v1.3.2 Profile: the avatar every main tab shows in its top bar (initials, or the Google photo) opens Profile.
    val avatarPhoto = com.deb.pulse.ui.profile.rememberAccountPhoto(account)
    // v1.3.3: the onboarding username (profile display name) wherever the app shows the person, else the account / Google name
    val shownName = settings.profile.displayName(account.name)
    val profileAvatar: @Composable () -> Unit = remember(shownName, account.email, avatarPhoto) { {
        com.deb.pulse.ui.profile.ProfileAvatar(shownName, account.email, avatarPhoto, 40.dp) { push(com.deb.pulse.ui.profile.ProfileRoutes.PROFILE) }
    } }
    val openHc: () -> Unit = { HealthConnectRepository.openPulsePermissions(ctx) }
    val installHc: () -> Unit = { HealthConnectRepository.startFirst(ctx, HealthConnectRepository.playStoreIntent()) }
    val askHc: () -> Unit = { if (runCatching { launcher.launch(vm.permissionsToRequest) }.isFailure) permResults++ }
    Box(Modifier.fillMaxSize().background(tk.surface.page)) {
    Box(Modifier.fillMaxSize().then(with(com.deb.pulse.ui.onboard.OnboardReveal) { Modifier.revealed() }).background(tk.surface.page).nestedScroll(scrimScroll)) {
        if (!account.loaded) return@Box
        // v1.3.3: a fresh install runs the onboarding overlay (welcome → about you → loader) instead of the v0.4 account choice
        if (account.mode == AccountMode.NONE) return@Box
        SharedTransitionLayout { Box(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = routeKey,
                // Detail pages expand out of their card (shared bounds). v0.7: the screen underneath stays fully
                // visible until the container has covered it (the outgoing route fades late), so no frame is black.
                // v1.0 #1: tab → tab is a fade-through (out 90, in 210 after 90, scale 0.92 → 1); see RouteMotion.
                transitionSpec = { com.deb.pulse.ui.theme.RouteMotion.spec(this, reduce) },
                label = "route",
            ) { r ->
                CompositionLocalProvider(LocalSharedScope provides this@SharedTransitionLayout, LocalAnimScope provides this,
                    com.deb.pulse.ui.profile.LocalProfileAvatar provides (if (r.startsWith("tab:")) profileAvatar else null)) {
                    when {
                        r.startsWith("tab:") -> Box(Modifier.fillMaxSize()) {
                            Box(Modifier.fillMaxSize()) {
                                when (Tab.valueOf(r.removePrefix("tab:"))) {
                                    Tab.TODAY -> when (gate) {
                                        Gate.CHECKING -> {}
                                        // v1.3.3: the new welcome (same art as onboarding) above the dock
                                        Gate.NO_HEALTH_CONNECT, Gate.UPDATE_HEALTH_CONNECT, Gate.NEEDS_PERMISSION -> com.deb.pulse.ui.onboard.OnboardWelcomeTab(
                                            gate, permResults, onConnect = askHc, onInstall = installHc, onOpenHealthConnect = openHc, onDemo = { vm.setDemo(true) },
                                        )
                                        Gate.READY -> HomeScreen(
                                            state = cache, demo = settings.demoMode, refreshing = refreshing, error = error, progress = progress,
                                            statuses = progress?.statuses?.filter { it.state != ReadState.PENDING && it.state != ReadState.SKIPPED || it.calls > 0 }
                                                ?.takeIf { refreshing } ?: diagnostics.types,
                                            setup = diagnostics.setup,
                                            onRefresh = { vm.refresh() },
                                            onOpen = { push(com.deb.pulse.ui.screens.DetailRoute.encode(it, com.deb.pulse.ui.screens.paletteName(it, cache.scores.lastOrNull()))) },
                                            onSettings = { tab = Tab.SETTINGS },
                                            onDataCheck = { push("datacheck") },
                                            srcName = srcName,
                                            cloudBanner = com.deb.pulse.diag.CloudDiagnosis.banner(diagnostics.cloud, settings.sourceMode),
                                            covered = com.deb.pulse.diag.CloudDiagnosis.covered(diagnostics.cloud),
                                            cloudBlocking = com.deb.pulse.diag.CloudDiagnosis.blocking(diagnostics.cloud),
                                            suggestCloud = settings.ghAccount == null && settings.sourceMode.usesCloud,
                                            retrying = retrying,
                                            middle = {
                                                scans[7]?.let { sc -> com.deb.pulse.ui.screens.BodyScanCard(sc, Modifier.container("BODY")) { push("body") } }
                                                pulseAge?.let { pa -> Spacer(Modifier.height(10.dp)); com.deb.pulse.ui.screens.PulseAgeCard(pa, Modifier.container("AGE")) { push("age") } }
                                            },
                                            coach = {
                                                com.deb.pulse.ui.screens.CoachCard(coachUi, com.deb.pulse.ui.screens.paletteOf(Detail.RECOVERY, cache.scores.lastOrNull()), scores = cache.scores,
                                                    onAsk = { push("chat") }, onRefresh = { cv.ensureNote(cache.scores, briefs, refreshing, force = true) })
                                            },
                                            dash = dash,
                                            staleBanner = staleBanner, // v1.1.1 sync
                                            refreshNotice = refreshNotice?.let { n -> {
                                                com.deb.pulse.ui.screens.RefreshNoticeCard(
                                                    n,
                                                    tracker?.label,
                                                    onOpenApp = { if (!com.deb.pulse.data.sync.TrackerApp.open(ctx, tracker)) vm.refresh() },
                                                    onDismiss = { vm.dismissRefreshNotice() },
                                                )
                                            } },
                                        )
                                    }
                                    // v1.1 Activities tab (was Train); the routines page is the "routines" route below
                                    Tab.TRAIN -> com.deb.pulse.ui.train.ActivityHost.Tab(tv, cache.scores, interrupted, push = { push(it) },
                                        onStartWorkout = { askNotifications(); tv.startEmpty(); push("workout") },
                                        onResume = { if (interrupted) tv.resumeInterrupted(); push("workout") }, onPlates = { plates = true },
                                        onHistory = { tab = Tab.HISTORY })
                                    Tab.HISTORY -> com.deb.pulse.ui.train.ActivityHost.History(tv, push = { push(it) }, onStart = { tab = Tab.TRAIN }, units = logUnits)
                                    Tab.SETTINGS -> SettingsScreen(
                                        settings, cache, granted, diagnostics, onSave = { vm.saveProfile(it) }, onDemo = { vm.setDemo(it) },
                                        onAnimations = { vm.setAnimations(it) }, onHaptics = { vm.setHaptics(it) },
                                        onDataCheck = { push("datacheck") }, onBack = { tab = Tab.TODAY }, showBack = false, staged = true, // v1.3.2 Settings jank
                                        sync = { syncTile(false); syncHelp() }, // v1.1.1 sync: + HyperOS help (Data & sync column spaces them)
                                        onOpen = { push(it) },
                                        // v1.0 (v10b-settings): grouped slots instead of the legacy header block
                                        account = { AccountSettings(tv, account.copy(name = shownName), settings.profile.age, settings.profile.sex, onProfile = { push(com.deb.pulse.ui.profile.ProfileRoutes.PROFILE) }, units = logUnits, birthDate = settings.profile.birthDate) },
                                        // v1.3.3 private test builds only (-Ppulse.devtools): Developer → Replay onboarding
                                        // Pulse Live Phase 1: devtools-only protocol + socket smoke screen.
                                        testerWorkouts = { workouts.map { it.startedAt } + tv.imported.value.map { it.start } }, // v1.0.1 tester report
                                        developer = if (com.deb.pulse.BuildConfig.DEVTOOLS) ({
                                            com.deb.pulse.ui.screens.DeveloperSettings { replayOnboarding++ }
                                            com.deb.pulse.ui.screens.LiveDebugSettingsRow { push(com.deb.pulse.ui.screens.LiveDebugRoute.HOME) }
                                        }) else null,
                                        coach = {
                                            com.deb.pulse.ui.screens.AiCoachSettings(coachUi, onSaveKey = { cv.saveKey(it) }, onClearKey = { cv.clearKey() }, onTest = { cv.testKey() },
                                                onEnabled = { cv.setEnabled(it) }, onModel = { cv.setModel(it) }, onBase = { cv.setBase(it) }, onPlan = { cv.setPlan(it) },
                                                onProvider = { cv.setProvider(it) }, onReplyStyle = { cv.setReplyStyle(it) },
                                                onRefreshModels = { cv.refreshModels(it) },
                                                onDeleteMemory = { cv.deleteMemory(it) },
                                                onClearMemories = { cv.clearMemories() })
                                        },
                                        dataSource = {
                                            com.deb.pulse.ui.screens.DataSourceTile(settings, diagnostics.cloud, ghBusy, ghMessage,
                                                onMode = { vm.setSourceMode(it) }, onConnect = { connectGh() }, onDisconnect = { vm.ghDisconnect() },
                                                onDataCheck = { push("datacheck") },
                                                retryAccount = com.deb.pulse.gh.GhConsentDiag.retryAccount(ghRetry, null,
                                                    diagnostics.cloud?.takeIf { it.state == com.deb.pulse.gh.CloudState.AUTH_FAILED || it.state == com.deb.pulse.gh.CloudState.NEEDS_CONSENT }?.account),
                                                onRetry = { if (!vm.ghRetryConnect()) connectGh() })
                                        },
                                    )
                                }
                            }
                        }
                        // v1.3.2 Profile (name, age, sex, bodyweight, height, injuries); old names alias here
                        com.deb.pulse.ui.profile.ProfileRoutes.isProfile(r) -> com.deb.pulse.ui.profile.ProfileScreen(account.copy(name = shownName), avatarPhoto, onBack = { pop() }) {
                            com.deb.pulse.ui.train.ProfileSection(tv, account, settings.profile.age, settings.profile.sex, units = logUnits, birthDate = settings.profile.birthDate)
                        }
                        r == "datacheck" -> DataCheckScreen(diagnostics, progress?.statuses?.takeIf { refreshing }, refreshing, onRun = { vm.refresh() }, onBack = { pop() }, ghAccount = settings.ghAccount,
                            sync = { androidx.compose.runtime.LaunchedEffect(refreshing) { vm.loadStoreStats() }; syncTile(true) })
                        r.startsWith("detail:") -> {
                            val (det, pal) = com.deb.pulse.ui.screens.DetailRoute.decode(r) ?: (Detail.RECOVERY to null)
                            DetailScreen(
                                det, cache.scores, cache.coverage, timelines, settings.profile,
                                onDataCheck = { push("datacheck") }, onBack = { pop() }, onRoute = { push(it) },
                                palette = pal?.let { com.deb.pulse.ui.fx.Atmo.byName(it) },
                                coachNote = coachUi.note?.let { cv.meaning(det, cache.scores) } ?: cv.meaning(det, cache.scores),
                                onAsk = { push("chat:${det.name}") },
                            )
                        }
                        r == "body" -> com.deb.pulse.ui.screens.BodyScanScreen(scans, onBack = { pop() }, onStart = { clear(); tab = Tab.TRAIN },
                            coachLine = { com.deb.pulse.train.BodyLoad.coachLine(it) }, onAsk = { reg -> push("chat:BODY_${reg.name}") })
                        r == "age" -> pulseAge?.let { pa -> com.deb.pulse.ui.screens.PulseAgeScreen(pa, onBack = { pop() }, onAsk = { push("chat:AGE") }) }
                        r == "chat" || r.startsWith("chat:") -> {
                            val focusKey = r.removePrefix("chat").removePrefix(":")
                            val focus = focusKey.takeIf { it.isNotEmpty() }?.let { runCatching { Detail.valueOf(it) }.getOrNull() }
                            val topic = if (focusKey == "AGE") "Pulse Age" else focusKey.takeIf { it.startsWith("BODY_") }?.let { k -> runCatching { com.deb.pulse.train.Region.valueOf(k.removePrefix("BODY_")).label }.getOrNull() }
                            com.deb.pulse.ui.screens.AskPulseScreen(chat, coachUi, focus, topic = topic,
                                onSend = { q -> cv.send(q, focus, cache.scores, briefs, syncStatus.lastSyncAt ?: cache.updatedAt, library) /* v1.1.1 chat: last sync for today_status */ }, onClear = { cv.clearChat() }, onBack = { pop() },
                                onSetup = { clear(); tab = Tab.SETTINGS },
                                // v1.3.2 (coach.md): Continue, the one-time style question, and saving plan cards into Routines / Meals
                                actions = com.deb.pulse.ui.screens.AskPulseActions(
                                    onContinue = { id -> cv.continueReply(id, focus, cache.scores, briefs, syncStatus.lastSyncAt ?: cache.updatedAt, library) },
                                    onStyleAnswer = { cv.answerStyleOffer(it) },
                                    onSaveRoutine = { mid, idx, card ->
                                        val now = System.currentTimeMillis()
                                        val (r, missing) = com.deb.pulse.coach.CoachPlans.toRoutine(card, library, "coach-" + java.util.UUID.randomUUID().toString().take(12), now, routines.size)
                                        if (r.exercises.isNotEmpty()) tv.saveRoutine(r)
                                        cv.markSaved("$mid:$idx", if (r.exercises.isEmpty()) "None of these exercises are in your library yet" else "Saved to Routines" + (if (missing.isNotEmpty()) " · ${missing.size} not in your library (listed in its notes)" else ""))
                                    },
                                    onSaveMealPlan = { mid, idx, card -> cv.saveMealPlan("$mid:$idx", card) },
                                ),
                                onLive = { openLive() })
                        }
                        r.startsWith("routine:") -> {
                            val initial: Routine = remember(r) {
                                if (r.startsWith("routine:new:")) RoutineEditor.new("New routine", r.removePrefix("routine:new:").ifEmpty { null }, System.currentTimeMillis())
                                    .copy(order = routines.size)
                                else routines.firstOrNull { it.id == r.removePrefix("routine:") } ?: RoutineEditor.new("New routine", null, System.currentTimeMillis())
                            }
                            RoutineEditorScreen(
                                initial, folders, library, tv::typeOf, tv::name,
                                onSave = { tv.saveRoutine(it); pop() }, onBack = { pop() },
                                onCreateExercise = { n, p, s, e, t, cb -> tv.saveCustomExercise(n, p, s, e, t, cb) },
                                units = logUnits,
                            )
                        }
                        r == "library" -> {
                            BackHandler { pop() }
                            ExercisePicker(
                                library, "Exercises", multi = false, onBack = { pop() }, onPick = null,
                                onCreate = { n, p, s, e, t, cb -> tv.saveCustomExercise(n, p, s, e, t, cb) },
                                onOpen = { push("ex:$it") }, onDeleteCustom = tv::deleteCustomExercise,
                            )
                        }
                        r == "workout" -> {
                            val w = active
                            if (w == null || interrupted) LaunchedEffect(Unit) { remove("workout") }
                            else LiveWorkoutScreen(tv, w, library, workouts, account.showRpe, onMinimize = { clear(); tab = Tab.TRAIN }, onOpenExercise = { push("ex:$it") }, units = logUnits)
                        }
                        r == "finish" -> {
                            val f = finish
                            BackHandler { tv.dismissFinish(); clear(); tab = Tab.HISTORY }
                            if (f == null) LaunchedEffect(Unit) { remove("finish") }
                            else FinishScreen(
                                f, workouts.firstOrNull { it.id == f.workoutId }, tv::name, tv::typeOf,
                                onRetry = {
                                    scope.launch {
                                        if (!tv.canWriteHc() && HealthConnectRepository.availability(ctx) == com.deb.pulse.data.HcAvailability.AVAILABLE) runCatching { writeLauncher.launch(tv.writePermission) }
                                        else tv.postProcess(f.workoutId)
                                    }
                                },
                                onSaveRoutine = { workouts.firstOrNull { it.id == f.workoutId }?.let(tv::saveAsRoutine) },
                                onDone = { tv.dismissFinish(); clear(); tab = Tab.HISTORY },
                                units = logUnits,
                            )
                        }
                        r.startsWith("w:") -> {
                            val w = workouts.firstOrNull { it.id == r.removePrefix("w:") }
                            if (w == null) LaunchedEffect(Unit) { remove(r) }
                            else WorkoutDetailScreen(
                                w, workouts, tv::name, tv::typeOf, onBack = { pop() }, onExercise = { push("ex:$it") },
                                onDelete = { tv.deleteWorkout(w) }, onSaveRoutine = { tv.saveAsRoutine(w) },
                                onRetryHr = {
                                    scope.launch {
                                        if (!tv.canWriteHc() && HealthConnectRepository.availability(ctx) == com.deb.pulse.data.HcAvailability.AVAILABLE) runCatching { writeLauncher.launch(tv.writePermission) }
                                        tv.postProcess(w.id)
                                    }
                                },
                                onRename = { n -> tv.updateWorkout(w.copy(name = n)) },
                                units = logUnits,
                            )
                        }
                        // v1.1 Activities routes: routines page, Log activity, watch / Health Connect sessions
                        com.deb.pulse.ui.train.ActivityRoutes.handles(r) -> com.deb.pulse.ui.train.ActivityHost.Route(r, tv, pop = { pop() }, push = { push(it) }, remove = { remove(it) }) { back ->
                                    TrainScreen(
                                            active, routines, folders, workouts.size, tv::name,
                                            onResume = { if (interrupted) tv.resumeInterrupted(); push("workout") },
                                            onStartEmpty = { askNotifications(); tv.startEmpty(); push("workout") },
                                            onStartRoutine = { askNotifications(); tv.startRoutine(it); push("workout") },
                                            onEditRoutine = { id, folder -> push(if (id != null) "routine:$id" else "routine:new:${folder ?: ""}") },
                                            onDuplicate = tv::duplicateRoutine, onDelete = tv::deleteRoutine, onMove = tv::moveRoutine,
                                            onMoveToFolder = { rt, f -> tv.saveRoutine(RoutineEditor.setFolder(rt, f, System.currentTimeMillis())) },
                                            onNewFolder = tv::newFolder, onRenameFolder = tv::renameFolder, onDeleteFolder = tv::deleteFolder,
                                            onLibrary = { push("library") }, onPlates = { plates = true },
                                            interrupted = interrupted, onDiscard = { tv.discard() },
                                            specOf = { id -> tv.exercise(id)?.let { e -> com.deb.pulse.train.Moves.specFor(e.id, e.name, e.equipment, e.primary) } },
                                            onBack = back,
                                        )
                        }
                        r.startsWith("ex:") -> {
                            val id = r.removePrefix("ex:")
                            ExerciseDetailScreen(id, workouts, tv::name, tv::typeOf, tv.exercise(id), onBack = { pop() }, onOpenWorkout = { push("w:$it") }, units = logUnits)
                        }
                        r == "stats" -> {
                            BackHandler { pop() }
                            ExerciseStatsList(workouts, tv::name, tv::typeOf, onBack = { pop() }, onOpen = { push("ex:$it") }, exerciseOf = tv::exercise, onStart = { clear(); tab = Tab.TRAIN })
                        }
                        // ---- v0.9 routes
                        com.deb.pulse.ui.log.LogRoutes.isLog(r) -> com.deb.pulse.ui.log.LogHost(r, logVm, onBack = { pop() }, onRoute = { push(it) })
                        r == com.deb.pulse.ui.med.MedRoutes.HOME -> com.deb.pulse.ui.med.MeditationRoute(cache.scores, onBack = { pop() })
                        r.startsWith("meditation:start:") -> com.deb.pulse.ui.med.MeditationRoute(cache.scores, onBack = { pop() },
                            startMode = com.deb.pulse.med.MedMode.of(r.removePrefix("meditation:start:")))
                        r == com.deb.pulse.ui.screens.DATA_CONTROLS_ROUTE -> com.deb.pulse.ui.screens.DataControlsRoute(onBack = { pop() })
                        // v1.1 data: Devices & sources, Cloud backup, Apple Health import
                        com.deb.pulse.ui.sources.DataSyncRoutes.isMine(r) -> com.deb.pulse.ui.sources.DataSyncHost(r, onBack = { pop() })
                        r == com.deb.pulse.ui.alerts.AlertRoutes.SETTINGS -> com.deb.pulse.ui.alerts.AlertsRoute(onBack = { pop() }) // v1.3 alerts
                        r == com.deb.pulse.ui.screens.SettingsRoutes.VOICE -> com.deb.pulse.ui.screens.SettingsSubPage("Meditation voice",
                            "The natural voice that guides your sessions. One Google AI Studio key works for the coach too.", onBack = { pop() }) {
                            com.deb.pulse.ui.med.VoiceSettings()
                        }
                        r == com.deb.pulse.ui.screens.SettingsRoutes.LOGGING -> com.deb.pulse.ui.screens.SettingsSubPage("Logging",
                            "How weight, height and water are shown, and which BMI bands to use.", onBack = { pop() }) {
                            com.deb.pulse.ui.log.LogSettings(logUnits, bmiCutoffs, logVm::setUnits, logVm::setBmiCutoffs)
                        }
                        // Pulse Live Phase 2: voice loop (personalized with health, nutrition, and local clock context).
                        r == "live" -> com.deb.pulse.ui.live.LiveScreen(
                            onOpenSetup = { liveSetup = true },
                            onLeave = { cv.refreshMemories(); pop() },
                            contextProvider = {
                                val sc = cache.scores
                                val rec = sc.lastOrNull()?.recovery?.score
                                com.deb.pulse.live.LiveContext.LiveUserData(
                                    name = shownName,
                                    scores = sc,
                                    workouts = briefs,
                                    extras = cv.extras,
                                    lastSync = syncStatus.lastSyncAt ?: cache.updatedAt,
                                    bedtimeTarget = coachUi.note?.bedtime ?: com.deb.pulse.coach.RuleCoach.bedtime(sc),
                                    strainTarget = coachUi.note?.strainTarget ?: com.deb.pulse.coach.RuleCoach.strainTarget(rec),
                                )
                            },
                        )
                        // Pulse Live Phase 1: devtools-only protocol + socket smoke screen (behind -Ppulse.devtools).
                        r == com.deb.pulse.ui.screens.LiveDebugRoute.HOME -> com.deb.pulse.ui.screens.LiveDebugScreen(onBack = { pop() })
                        // v1.0 (v10b-today): schedule regularity page (Today card + Bed & wake link)
                        r == com.deb.pulse.ui.insights.InsightsRoutes.REGULARITY -> com.deb.pulse.ui.insights.RegularityRoute(cache.scores, onBack = { pop() })
                        else -> LaunchedEffect(Unit) { remove(r) }
                    }
                }
            }
            // v1.0: the dock sits outside the routes so a tab switch never fades it; inside the shared-transition
            // layout so an expanding detail container (drawn in its overlay) still covers it.
            androidx.compose.animation.AnimatedVisibility(
                visible = top == null, modifier = Modifier.align(Alignment.BottomCenter),
                enter = com.deb.pulse.ui.theme.RouteMotion.dockEnter(reduce), exit = com.deb.pulse.ui.theme.RouteMotion.dockExit(reduce),
                label = "dock",
            ) { BottomBar(tab, active != null) { t -> if (t != tab) haptics.tick(); tab = t } }
            // v1.1 (shell): Ask Pulse floating button on every tab, above the dock (hidden on pushed routes, sheets, keyboard).
            @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
            val imeOpen = WindowInsets.isImeVisible
            com.deb.pulse.ui.shell.AskPulseFab(
                visible = com.deb.pulse.ui.shell.AskFab.visible(top, overlay = quickLog != null || plates || (interrupted && finish == null) || askSetup != null || liveSetup, imeVisible = imeOpen),
                modifier = Modifier.align(Alignment.BottomEnd).navigationBarsPadding()
                    .padding(end = com.deb.pulse.ui.shell.AskFab.END, bottom = com.deb.pulse.ui.shell.AskFab.ABOVE_DOCK),
                thinking = coachUi.generating || chat.sending, // v1.1.1 (ui): Bloom fans out while Pulse is writing
            ) { push("chat") }
            // v1.0: Ask Pulse bring-your-own-key sheet (active provider has no key): over every tab and route, above the dock and the FAB
            askSetup?.let { pending ->
                BackHandler { askSetup = null }
                val uri = androidx.compose.ui.platform.LocalUriHandler.current
                com.deb.pulse.ui.screens.AskSetupSheet(coachUi,
                    onOpenLink = { url -> runCatching { uri.openUri(url) } },
                    onProvider = { p -> cv.setProvider(p) },
                    onSave = { p, k, b, m -> cv.setupKey(p, k, b, m) },
                    onAllSettings = { askSetup = null; clear(); tab = Tab.SETTINGS },
                    onContinue = { askSetup = null; pushRaw(pending) },
                    onDismiss = { askSetup = null })
            }
            // Pulse Live Phase 2: no Gemini key → the same Ask setup sheet, preselected to Google AI Studio.
            if (liveSetup) {
                BackHandler { liveSetup = false }
                val uri = androidx.compose.ui.platform.LocalUriHandler.current
                val gem = com.deb.pulse.coach.CoachProvider.GEMINI
                val gemUi = coachUi.copy(
                    provider = gem,
                    modelId = com.deb.pulse.coach.Coach.defaultModel(gem),
                    hasKey = coachUi.savedKeys.containsKey(gem),
                    maskedKey = coachUi.savedKeys[gem] ?: "",
                    base = ""
                )
                com.deb.pulse.ui.screens.AskSetupSheet(gemUi,
                    onOpenLink = { url -> runCatching { uri.openUri(url) } },
                    onProvider = { p -> cv.setProvider(p) },
                    onSave = { p, k, b, m -> cv.setupKey(p, k, b, m) },
                    onAllSettings = { liveSetup = false; clear(); tab = Tab.SETTINGS },
                    onContinue = { liveSetup = false; pop(); openLive() },
                    onDismiss = { liveSetup = false })
            }
        } }
        com.deb.pulse.ui.theme.StatusScrim(Modifier.align(Alignment.TopCenter), scrimScroll.state)
        com.deb.pulse.ui.fx.ShaderWarmup(Modifier.size(2.dp))
        if (plates) PlateDialog(60.0) { plates = false }
        // v0.9: a Today card's quick-log "+" (meal / supplements / mindfulness forward to their routes).
        quickLog?.let { k -> com.deb.pulse.log.MetricKey.parse(k)?.let { key ->
            com.deb.pulse.ui.log.QuickLogHost(key, logVm, onDismiss = { quickLog = null }, onRoute = { push(it) })
        } }
        // v0.5: an unfinished workout from a force-quit / killed session asks first; nothing ticks until Resume.
        if (interrupted && finish == null) ResumePrompt(active!!, System.currentTimeMillis(), onResume = { tv.resumeInterrupted(); push("workout") }, onDiscard = { tv.discard() })
    }
        // v1.3.3 onboarding overlay: cold-start loader, the first-run flow, and the devtools replay (ui/onboard)
        com.deb.pulse.ui.onboard.OnboardOverlay(
            com.deb.pulse.ui.onboard.OnboardInputs(
                accountLoaded = account.loaded, needsProfile = account.loaded && account.mode == AccountMode.NONE, gate = gate,
                profile = settings.profile, accountName = account.name, bodyweightKg = account.bodyweightKg,
                permissionResults = permResults, refreshDone = refreshDone, refreshing = refreshing, hasScores = cache.scores.isNotEmpty(),
                replayRequests = replayOnboarding,
            ),
            com.deb.pulse.ui.onboard.OnboardCallbacks(
                requestPermissions = askHc, installHealthConnect = installHc, openHealthConnect = openHc, demo = { vm.setDemo(true) },
                saveProfile = { n, a, sx, dob, first ->
                    if (first) tv.createLocal(n, a, sx, null) else tv.saveProfile(n, a, sx, account.bodyweightKg, dob)
                    val p = settings.profile
                    if (first || p.age != a || p.sex != sx || p.name != n || p.birthDate != dob) vm.saveProfile(p.copy(age = a, sex = sx, name = n, birthDate = dob))
                },
                finished = { clear(); tab = Tab.TODAY },
            ),
        )
    }
}

/** v0.5 floating glass dock with a morphing gradient blob (ref 2), over a soft black scrim. */
@Composable
private fun BottomBar(tab: Tab, workoutActive: Boolean, modifier: Modifier = Modifier, onSelect: (Tab) -> Unit) {
    val tk = PulseTheme.tokens
    val items = Tab.entries.map { t ->
        when (t) {
            Tab.TODAY -> com.deb.pulse.ui.fx.DockItem("Today", com.deb.pulse.ui.fx.DockIcon.TODAY, tk.atmos.recovery)
            Tab.TRAIN -> com.deb.pulse.ui.fx.DockItem("Activities", com.deb.pulse.ui.fx.DockIcon.TRAIN, tk.atmos.train, dot = workoutActive)
            Tab.HISTORY -> com.deb.pulse.ui.fx.DockItem("History", com.deb.pulse.ui.fx.DockIcon.HISTORY, tk.atmos.dusk)
            Tab.SETTINGS -> com.deb.pulse.ui.fx.DockItem("Settings", com.deb.pulse.ui.fx.DockIcon.SETTINGS, tk.atmos.graphite)
        }
    }
    val fade = tk.surface.page
    Box(modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(fade.copy(alpha = 0f), fade.copy(alpha = 0.92f), fade)))
        .navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 8.dp)) {
        com.deb.pulse.ui.fx.GlassDock(items, tab.ordinal) { i -> onSelect(Tab.entries[i]) }
    }
}

@Suppress("unused") private val keepSex = Sex.MALE
