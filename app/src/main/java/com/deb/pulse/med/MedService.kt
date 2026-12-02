package com.deb.pulse.med

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import com.deb.pulse.MainActivity
import com.deb.pulse.R
import com.deb.pulse.ui.med.MedRuntime
import com.deb.pulse.ui.med.RunPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * v0.9 meditation foreground media service (foregroundServiceType="mediaPlayback"). Keeps the session playing with
 * the screen off (partial wake lock while playing, so the breath haptics stay on time), and gives the lock screen,
 * notification shade and Bluetooth buttons real controls through a framework [MediaSession] + MediaStyle
 * notification (play / pause, end). Pauses when headphones are unplugged. Stops itself when the session ends.
 * The audio itself is [MedRuntime] → [MedPlayer] (one AudioTrack stream).
 */
class MedService : Service() {
    companion object {
        private const val CH = "meditation"
        const val ID = 51
        const val ACTION_TOGGLE = "com.deb.pulse.MED_TOGGLE"
        const val ACTION_STOP = "com.deb.pulse.MED_STOP"
        @Volatile var running = false
            private set

        fun start(ctx: Context) { runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, MedService::class.java)) } }
        fun stop(ctx: Context) { runCatching { ctx.stopService(Intent(ctx, MedService::class.java)) } }

        fun channel(ctx: Context) {
            ctx.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CH, "Meditation playing", NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false); enableVibration(false); setSound(null, null)
                })
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var session: MediaSession? = null
    private var wake: PowerManager.WakeLock? = null
    private var noisyOn = false
    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) { if (i?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) MedRuntime.pause() }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        channel(this)
        session = MediaSession(this, "PulseMeditation").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() { MedRuntime.resume() }
                override fun onPause() { MedRuntime.pause() }
                override fun onStop() { MedRuntime.stop() }
            })
            setSessionActivity(openApp())
            isActive = true
        }
        startInForeground(build())
        running = true
        runCatching { ContextCompat.registerReceiver(this, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED); noisyOn = true }
        scope.launch {
            MedRuntime.state.map { it.phase to it.session?.id }.distinctUntilChanged().collect { (ph, _) ->
                when (ph) {
                    RunPhase.PLAYING, RunPhase.PAUSED -> { holdWake(ph == RunPhase.PLAYING); publish(); notifyNow() }
                    else -> shutDown()
                }
            }
        }
        // keep the lock-screen position honest (pauses and seeks are reflected via publish)
        scope.launch { while (true) { delay(5_000); if (MedRuntime.state.value.phase == RunPhase.PLAYING) publish() } }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground(build())
        when (intent?.action) {
            ACTION_TOGGLE -> MedRuntime.toggle(this)
            ACTION_STOP -> MedRuntime.stop()
        }
        val ph = MedRuntime.state.value.phase
        if (ph != RunPhase.PLAYING && ph != RunPhase.PAUSED && ph != RunPhase.READY) shutDown()
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // swiping Pulse away ends the session (logged with the time listened)
        MedRuntime.stop()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        running = false
        scope.cancel()
        holdWake(false)
        if (noisyOn) runCatching { unregisterReceiver(noisy) }
        runCatching { session?.release() }
        session = null
        super.onDestroy()
    }

    private fun shutDown() {
        holdWake(false)
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun startInForeground(n: Notification) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, n)
        }
    }

    private fun notifyNow() { runCatching { getSystemService(NotificationManager::class.java)?.notify(ID, build()) } }

    private fun holdWake(on: Boolean) {
        if (on) {
            if (wake?.isHeld == true) return
            wake = runCatching {
                (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pulse:meditation").apply {
                    setReferenceCounted(false); acquire(35 * 60_000L) // the longest session + its tail
                }
            }.getOrNull()
        } else { runCatching { if (wake?.isHeld == true) wake?.release() }; wake = null }
    }

    private fun publish() {
        val st = MedRuntime.state.value
        val s = st.session ?: return
        val ms = session ?: return
        runCatching {
            ms.setMetadata(MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, s.script.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Pulse · ${s.mode.label}")
                .putString(MediaMetadata.METADATA_KEY_ALBUM, "Pulse meditation")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, s.timeline.totalMs).build())
            val playing = st.phase == RunPhase.PLAYING
            ms.setPlaybackState(PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_STOP)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, MedRuntime.positionMs(), if (playing) 1f else 0f)
                .build())
        }
    }

    private fun openApp(): PendingIntent = PendingIntent.getActivity(this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra("pulse_route", "meditation"),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun action(a: String, req: Int) = PendingIntent.getService(this, req, Intent(this, MedService::class.java).setAction(a),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun build(): Notification {
        val st = MedRuntime.state.value
        val s = st.session
        val playing = st.phase == RunPhase.PLAYING
        val toggle = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
            if (playing) "Pause" else "Play", action(ACTION_TOGGLE, 1)).build()
        val end = Notification.Action.Builder(
            android.graphics.drawable.Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "End", action(ACTION_STOP, 2)).build()
        val b = Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(s?.script?.title ?: "Meditation")
            .setContentText(s?.let { "${it.mode.label} · ${it.script.minutes} min" } ?: "Pulse")
            .setContentIntent(openApp())
            .setOngoing(playing)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .addAction(toggle).addAction(end)
        session?.let { b.setStyle(Notification.MediaStyle().setMediaSession(it.sessionToken).setShowActionsInCompactView(0, 1)) }
        return b.build()
    }
}
