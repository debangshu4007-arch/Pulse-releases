package com.deb.pulse.alerts

import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.Build
import androidx.core.app.NotificationManagerCompat

/**
 * 1.3.7-dev: Pulse-played alert sounds. Deb's HyperOS phone shows alerts with the channel allowed, sound set, ringer on
 * normal and no DND, yet plays nothing: HyperOS ignores custom channel sounds for some sideloaded apps. So when
 * "Play alert sounds through Pulse" is on (default on Xiaomi / Redmi / POCO), Pulse plays the category sound itself
 * through a MediaPlayer on the notification stream and posts the notification silently (no double sound where the
 * channel sound does work). Pure so every rule is unit-tested.
 */
object SoundRoute {
    const val IMPORTANCE_DEFAULT = 3
    const val FILTER_ALL = 1 // NotificationManager.INTERRUPTION_FILTER_ALL
    const val RINGER_NORMAL = 2 // AudioManager.RINGER_MODE_NORMAL

    data class Input(
        /** The category has a Pulse sound (Data uses the system sound and is never played by Pulse). */
        val hasPulseSound: Boolean,
        /** Settings › Alerts › Play alert sounds through Pulse. */
        val throughPulse: Boolean,
        val xiaomi: Boolean,
        /** The live channel's sound URI (null = no sound / channel unreadable). */
        val channelSound: String?,
        /** Live channel importance; null when the channel can't be read (pre-O / missing) = treat as default. */
        val channelImportance: Int?,
        val channelBypassesDnd: Boolean,
        val notificationsEnabled: Boolean,
        val interruptionFilter: Int,
        val ringerMode: Int,
    )

    enum class Why { PLAY, OFF, NO_PULSE_SOUND, CHANNEL_WORKS, NOTIFS_OFF, CHANNEL_QUIET, DND, RINGER }

    /** playSelf → Pulse plays the sound and the post is silent; otherwise the channel decides as usual. */
    data class Decision(val playSelf: Boolean, val why: Why) { val silentPost: Boolean get() = playSelf }

    fun decide(i: Input): Decision {
        fun no(w: Why) = Decision(false, w)
        if (!i.hasPulseSound) return no(Why.NO_PULSE_SOUND)
        if (!i.throughPulse) return no(Why.OFF)
        // Xiaomi: always (the channel sound is unreliable there). Elsewhere only when the channel has no sound to play.
        if (!i.xiaomi && i.channelSound != null) return no(Why.CHANNEL_WORKS)
        if (!i.notificationsEnabled) return no(Why.NOTIFS_OFF)
        if ((i.channelImportance ?: IMPORTANCE_DEFAULT) < IMPORTANCE_DEFAULT) return no(Why.CHANNEL_QUIET)
        if (i.interruptionFilter > FILTER_ALL && !i.channelBypassesDnd) return no(Why.DND)
        if (i.ringerMode != RINGER_NORMAL) return no(Why.RINGER)
        return Decision(true, Why.PLAY)
    }

    /** Default for the toggle when the user never set it. */
    fun defaultOn(xiaomi: Boolean) = xiaomi
}

/** Plays a category sound through MediaPlayer with USAGE_NOTIFICATION. One at a time; never throws. */
object AlertPlayer {
    @Volatile private var current: MediaPlayer? = null

    private fun attrs() = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    /** null on success, else a short error. */
    fun play(ctx: Context, c: AlertCategory = AlertCategory.NUDGES): String? {
        val id = AlertSounds.raw[c] ?: return "No Pulse sound for ${c.label}"
        return try {
            stop()
            val app = ctx.applicationContext
            val afd = app.resources.openRawResourceFd(id) ?: return "Sound file not readable"
            val mp = MediaPlayer()
            mp.setAudioAttributes(attrs())
            afd.use { mp.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
            mp.setOnCompletionListener { p -> runCatching { p.release() }; if (current === p) current = null }
            mp.setOnErrorListener { p, what, extra -> runCatching { p.release() }; if (current === p) current = null; android.util.Log.w("PulseAlerts", "player error $what/$extra"); true }
            mp.prepare()
            mp.start()
            current = mp
            null
        } catch (t: Throwable) {
            android.util.Log.w("PulseAlerts", "play failed", t)
            stop()
            t.javaClass.simpleName + (t.message?.let { ": $it" } ?: "")
        }
    }

    fun stop() { current?.let { runCatching { it.release() } }; current = null }
}

/**
 * 1.3.7-dev "Copy alert diagnostics": everything that decides whether an alert rings, as plain text Deb can paste.
 * [format] is pure (tested); [collect] reads the phone.
 */
object AlertDiagnostics {
    data class Chan(val id: String, val importance: Int?, val sound: String?, val usage: Int?, val vibration: Boolean?,
                    val bypassDnd: Boolean?, val lockscreen: Int?, val state: String)
    data class Diag(
        val app: String, val manufacturer: String, val brand: String, val model: String, val android: String, val sdk: Int,
        val miui: String?, val hyperOs: String?, val notificationsEnabled: Boolean, val interruptionFilter: Int?, val ringerMode: Int?,
        val notifVolume: Int?, val notifMax: Int?, val throughPulse: Boolean, val throughPulseSet: Boolean, val xiaomi: Boolean,
        val expected: Map<String, String?>, val channels: List<Chan>, val lastSound: String?, val lastPlay: String?,
    )

    fun importanceName(i: Int?) = when (i) { null -> "?"; 0 -> "NONE(0)"; 1 -> "MIN(1)"; 2 -> "LOW(2)"; 3 -> "DEFAULT(3)"; 4 -> "HIGH(4)"; 5 -> "MAX(5)"; -1000 -> "UNSPECIFIED"; else -> "$i" }
    fun filterName(f: Int?) = when (f) { null -> "?"; 0 -> "UNKNOWN(0)"; 1 -> "ALL(1)"; 2 -> "PRIORITY(2)"; 3 -> "NONE(3)"; 4 -> "ALARMS(4)"; else -> "$f" }
    fun ringerName(r: Int?) = when (r) { null -> "?"; 0 -> "SILENT(0)"; 1 -> "VIBRATE(1)"; 2 -> "NORMAL(2)"; else -> "$r" }
    fun usageName(u: Int?) = when (u) { null -> "?"; 5 -> "NOTIFICATION(5)"; 4 -> "ALARM(4)"; 6 -> "RINGTONE(6)"; 1 -> "MEDIA(1)"; 0 -> "UNKNOWN(0)"; else -> "$u" }
    fun visName(v: Int?) = when (v) { null -> "?"; 1 -> "PUBLIC(1)"; 0 -> "PRIVATE(0)"; -1 -> "SECRET(-1)"; -1000 -> "NO_OVERRIDE"; else -> "$v" }

    fun format(d: Diag): String = buildString {
        appendLine("Pulse alert diagnostics")
        appendLine("app=${d.app} device=${d.manufacturer}/${d.brand} ${d.model} android=${d.android} (sdk ${d.sdk})")
        appendLine("hyperos=${d.hyperOs ?: "-"} miui=${d.miui ?: "-"} xiaomi=${d.xiaomi}")
        appendLine("notificationsEnabled=${d.notificationsEnabled} interruptionFilter=${filterName(d.interruptionFilter)} ringer=${ringerName(d.ringerMode)} notifVolume=${d.notifVolume ?: "?"}/${d.notifMax ?: "?"}")
        appendLine("playThroughPulse=${d.throughPulse}${if (d.throughPulseSet) "" else " (default)"}")
        appendLine("lastSound=${d.lastSound ?: "-"} lastPlay=${d.lastPlay ?: "-"}")
        appendLine("expected: " + d.expected.entries.joinToString(" ") { "${it.key}=${it.value ?: "system"}" })
        if (d.channels.isEmpty()) appendLine("channels: none readable")
        d.channels.forEach { c ->
            appendLine("- ${c.id} [${c.state}] imp=${importanceName(c.importance)} sound=${c.sound ?: "null"} usage=${usageName(c.usage)} vib=${c.vibration ?: "?"} bypassDnd=${c.bypassDnd ?: "?"} lock=${visName(c.lockscreen)}")
        }
    }.trimEnd()

    /** SystemProperties.get via reflection (hidden API, read-only props). */
    fun sysProp(name: String): String? = runCatching {
        val c = Class.forName("android.os.SystemProperties")
        (c.getMethod("get", String::class.java).invoke(null, name) as? String)?.takeIf { it.isNotBlank() }
    }.getOrNull()

    fun collect(ctx: Context): String = runCatching { format(read(ctx)) }.getOrElse { "Pulse alert diagnostics failed: ${it.javaClass.simpleName} ${it.message}" }

    fun read(ctx: Context): Diag {
        AlertNotifier.ensureChannels(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val am = ctx.getSystemService(AudioManager::class.java)
        val store = AlertStore.get(ctx)
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
        val chans = mutableListOf<Chan>()
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            val listed = runCatching { nm.notificationChannels.filter { it.id.startsWith(ChannelHeal.PREFIX) } }.getOrDefault(emptyList())
            val ids = (AlertCategory.entries.map { AlertNotifier.channelId(it) } + listed.map { it.id }).distinct()
            ids.forEach { id ->
                val ch = runCatching { nm.getNotificationChannel(id) }.getOrNull()
                chans += if (ch == null) Chan(id, null, null, null, null, null, null, "null")
                else Chan(id, ch.importance, ch.sound?.toString(), ch.audioAttributes?.usage, ch.shouldVibrate(), ch.canBypassDnd(),
                    ch.lockscreenVisibility, if (ch.importance == NotificationManager.IMPORTANCE_NONE) "blocked" else "ok")
            }
        }
        return Diag(
            app = version, manufacturer = Build.MANUFACTURER ?: "?", brand = Build.BRAND ?: "?", model = Build.MODEL ?: "?",
            android = Build.VERSION.RELEASE ?: "?", sdk = Build.VERSION.SDK_INT,
            miui = sysProp("ro.miui.ui.version.name"), hyperOs = sysProp("ro.mi.os.version.name"),
            notificationsEnabled = NotificationManagerCompat.from(ctx).areNotificationsEnabled(),
            interruptionFilter = runCatching { nm?.currentInterruptionFilter }.getOrNull(),
            ringerMode = runCatching { am?.ringerMode }.getOrNull(),
            notifVolume = runCatching { am?.getStreamVolume(AudioManager.STREAM_NOTIFICATION) }.getOrNull(),
            notifMax = runCatching { am?.getStreamMaxVolume(AudioManager.STREAM_NOTIFICATION) }.getOrNull(),
            throughPulse = store.throughPulse(OemDelivery.isXiaomiDevice()), throughPulseSet = store.throughPulseSet,
            xiaomi = OemDelivery.isXiaomiDevice(),
            expected = AlertCategory.entries.associate { it.id to AlertSounds.uriString(ctx, it) },
            channels = chans, lastSound = AlertNotifier.lastSound, lastPlay = AlertNotifier.lastPlay,
        )
    }

    fun copy(ctx: Context, text: String): Boolean = runCatching {
        ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Pulse alert diagnostics", text)) != null
    }.getOrDefault(false)
}
