package com.deb.pulse.train.data

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.deb.pulse.MainActivity
import com.deb.pulse.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Rest timer state, shared by the live-workout screen and [WorkoutService]. Times are wall-clock epoch ms so the
 * countdown is right after the screen was off or the activity was recreated.
 */
object RestTimer {
    data class State(val endAt: Long, val totalSec: Int, val label: String)

    private val _state = MutableStateFlow<State?>(null)
    val state = _state.asStateFlow()

    /** Bumped when a rest finishes, so the screen can fire its own haptic/animation. */
    private val _finished = MutableStateFlow(0)
    val finished = _finished.asStateFlow()

    fun start(sec: Int, label: String) { _state.value = if (sec <= 0) null else State(System.currentTimeMillis() + sec * 1000L, sec, label) }
    fun adjust(deltaSec: Int) {
        val s = _state.value ?: return
        val end = s.endAt + deltaSec * 1000L
        _state.value = if (end <= System.currentTimeMillis()) null else s.copy(endAt = end, totalSec = (s.totalSec + deltaSec).coerceAtLeast(1))
    }
    fun skip() { _state.value = null }
    fun complete() { _state.value = null; _finished.value += 1 }
}

/**
 * Foreground service that runs while a workout is in progress: an ongoing notification with the elapsed time, and
 * the rest countdown (system-rendered chronometer, so it keeps counting with the screen off). At the end of a rest
 * it vibrates (if Pulse's Haptics switch is on) and posts a "Rest over" notification. A partial wake lock is held
 * only during a rest so the end alert fires on time in Doze.
 */
class WorkoutService : Service() {
    companion object {
        private const val CH_ONGOING = "workout"
        private const val CH_REST = "rest_done"
        const val ID_ONGOING = 41
        const val ID_REST = 42
        const val ACTION_SKIP = "com.deb.pulse.REST_SKIP"
        const val ACTION_ADD = "com.deb.pulse.REST_ADD"
        const val ACTION_STOP = "com.deb.pulse.WORKOUT_STOP"
        /** True while the service is alive; otherwise the screen ends rests itself (no notification then). */
        @Volatile var running = false
            private set

        fun start(ctx: Context) {
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, WorkoutService::class.java)) }
        }
        /** Stops the service and removes its notifications right away (prefer [WorkoutSession.dispatch]). */
        fun stop(ctx: Context) {
            RestTimer.skip()
            runCatching { ctx.stopService(Intent(ctx, WorkoutService::class.java)) }
            WorkoutSession.cancelNotifications(ctx)
        }

        fun channels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(CH_ONGOING, "Workout in progress", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
            nm.createNotificationChannel(NotificationChannel(CH_REST, "Rest timer finished", NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(false) // Pulse vibrates itself, honouring its own Haptics switch
            })
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var endJob: Job? = null
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        channels(this)
        val repo = TrainRepository.get(this)
        startInForeground(build(repo.active.value?.name, repo.active.value?.startedAt, null))
        scope.launch {
            // Only what the notification shows (not every keystroke in the workout).
            combine(repo.active, RestTimer.state) { w, r -> Triple(w?.name, w?.startedAt, r) }.distinctUntilChanged().collect { (name, start, r) ->
                val w = repo.active.value
                if (!WorkoutSession.running || (w == null && repo.loadActive() == null)) { shutDown(); return@collect }
                notify(build(name, start, r))
            }
        }
        scope.launch { RestTimer.state.collect { scheduleEnd(it) } }
        running = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every startForegroundService() must be answered with startForeground(), even when already running.
        if (intent?.action == null) TrainRepository.get(this).active.value.let { w -> startInForeground(build(w?.name, w?.startedAt, RestTimer.state.value)) }
        // v0.5: a service that runs without a live session (system restart, a late intent after a discard) ends at once.
        WorkoutSession.dispatch(this, com.deb.pulse.train.SessionEvent.ServiceStarted)
        if (!WorkoutSession.running) { shutDown(); return START_NOT_STICKY }
        when (intent?.action) {
            ACTION_SKIP -> RestTimer.skip()
            ACTION_ADD -> RestTimer.adjust(30)
            ACTION_STOP -> { RestTimer.skip(); shutDown() }
        }
        // Not sticky: after a force quit the system must not bring back a ghost notification; the draft stays saved
        // and the app asks "Resume workout / Discard" on the next launch.
        return START_NOT_STICKY
    }

    /** Swiped from recents: stop the timer, the service and the notification; keep the draft for the resume prompt. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        WorkoutSession.dispatch(this, com.deb.pulse.train.SessionEvent.TaskRemoved)
        shutDown()
        super.onTaskRemoved(rootIntent)
    }

    private fun shutDown() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        WorkoutSession.cancelNotifications(this)
        stopSelf()
    }

    private fun startInForeground(n: Notification) {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        runCatching { ServiceCompat.startForeground(this, ID_ONGOING, n, type) }.onFailure { stopSelf() }
    }

    private fun canNotify() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun notify(n: Notification) { if (WorkoutSession.running && canNotify()) runCatching { getSystemService(NotificationManager::class.java).notify(ID_ONGOING, n) } }

    private fun pending(action: String?, req: Int): PendingIntent =
        if (action == null) PendingIntent.getActivity(this, req, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("open", "workout"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        else PendingIntent.getService(this, req, Intent(this, WorkoutService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun build(name: String?, startedAt: Long?, rest: RestTimer.State?): Notification {
        val b = NotificationCompat.Builder(this, CH_ONGOING)
            .setSmallIcon(R.drawable.ic_launcher)
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setContentIntent(pending(null, 1))
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        if (rest != null) {
            b.setContentTitle("Rest · ${rest.label}").setContentText("${name ?: "Workout"} in progress")
                .setUsesChronometer(true).setChronometerCountDown(true).setWhen(rest.endAt).setShowWhen(true)
                .addAction(0, "+30 s", pending(ACTION_ADD, 2)).addAction(0, "Skip", pending(ACTION_SKIP, 3))
        } else {
            b.setContentTitle(name ?: "Workout").setContentText("Workout in progress · tap to open")
                .setUsesChronometer(true).setWhen(startedAt ?: System.currentTimeMillis()).setShowWhen(true)
        }
        return b.build()
    }

    private fun scheduleEnd(r: RestTimer.State?) {
        endJob?.cancel()
        releaseWake()
        if (r == null) return
        val ms = r.endAt - System.currentTimeMillis()
        if (ms <= 0) { restDone(r); return }
        wake = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Pulse:rest").apply {
            setReferenceCounted(false); acquire(ms + 15_000)
        }
        endJob = scope.launch {
            // Wall-clock based: re-check in short steps so a long Doze suspend can't make it fire late.
            while (System.currentTimeMillis() < r.endAt) delay((r.endAt - System.currentTimeMillis()).coerceIn(50, 1_000))
            if (RestTimer.state.value == r) restDone(r)
        }
    }

    private fun restDone(r: RestTimer.State) {
        if (!WorkoutSession.running) return
        RestTimer.complete()
        scope.launch {
            val haptics = runCatching { TrainRepository.get(this@WorkoutService).stores.currentSettings().haptics }.getOrDefault(true)
            if (haptics) vibrate()
        }
        if (canNotify()) runCatching {
            getSystemService(NotificationManager::class.java).notify(ID_REST, NotificationCompat.Builder(this, CH_REST)
                .setSmallIcon(R.drawable.ic_launcher).setContentTitle("Rest over").setContentText("Next set: ${r.label}")
                .setAutoCancel(true).setTimeoutAfter(30_000).setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pending(null, 4)).build())
        }
        releaseWake()
    }

    private fun vibrate() {
        val v: Vibrator? = runCatching {
            if (Build.VERSION.SDK_INT >= 31) (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            else @Suppress("DEPRECATION") (getSystemService(VIBRATOR_SERVICE) as Vibrator)
        }.getOrNull()
        runCatching { v?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 180, 120, 180, 120, 320), -1)) }
    }

    private fun releaseWake() { runCatching { wake?.takeIf { it.isHeld }?.release() }; wake = null }

    override fun onDestroy() {
        running = false
        endJob?.cancel(); releaseWake(); scope.cancel()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        if (!WorkoutSession.running) WorkoutSession.cancelNotifications(this)
        super.onDestroy()
    }

    @Suppress("unused") private fun elapsed() = SystemClock.elapsedRealtime()
}
