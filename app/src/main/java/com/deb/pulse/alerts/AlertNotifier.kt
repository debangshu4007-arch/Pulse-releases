package com.deb.pulse.alerts

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import com.deb.pulse.R

/**
 * Custom alert sounds (Deb's picks, 1.3.0): res/raw/alert_<category>.ogg (Ogg Vorbis since 1.3.1; Opus in 1.3.0 did not play on Android 9). Data keeps the default system sound.
 *
 * 1.3.6: the channel sound URI names the resource (android.resource://<pkg>/raw/alert_nudge) instead of carrying the
 * integer id, so it can never point at a different resource after a rebuild. The name is read back from the resource
 * table via the R id (getResourceTypeName/EntryName), so it is exactly what the APK holds (raw names are not collapsed
 * by R8's resource shrinker; keep.xml keeps the files). Channels heal themselves when the expected URI changes, see [ChannelHeal].
 */
object AlertSounds {
    /** Category → R.raw id. Missing = default system sound. */
    val raw: Map<AlertCategory, Int> = mapOf(
        AlertCategory.NUDGES to R.raw.alert_nudge,
        AlertCategory.WIND_DOWN to R.raw.alert_winddown,
        AlertCategory.READINESS to R.raw.alert_readiness,
        AlertCategory.WINS to R.raw.alert_win,
    )
    /** Category → raw entry name (the fallback when the resource table can't be asked). */
    val names: Map<AlertCategory, String> = mapOf(
        AlertCategory.NUDGES to "alert_nudge",
        AlertCategory.WIND_DOWN to "alert_winddown",
        AlertCategory.READINESS to "alert_readiness",
        AlertCategory.WINS to "alert_win",
    )

    /** android.resource://<pkg>/<type>/<name>, the by-name form ContentResolver resolves with getIdentifier. */
    fun uriString(pkg: String, name: String, type: String = "raw"): String = "${ContentResolver.SCHEME_ANDROID_RESOURCE}://$pkg/$type/$name"

    /** The expected URI string for [c], or null for the system default. */
    fun uriString(ctx: Context, c: AlertCategory): String? {
        val id = raw[c] ?: return null
        val res = ctx.resources
        val type = runCatching { res.getResourceTypeName(id) }.getOrNull() ?: "raw"
        val name = runCatching { res.getResourceEntryName(id) }.getOrNull() ?: names[c] ?: return null
        return uriString(ctx.packageName, name, type)
    }

    fun uri(ctx: Context, c: AlertCategory): Uri? = uriString(ctx, c)?.let(Uri::parse)
}

/** One existing notification channel, as [ChannelHeal] sees it. */
data class ChannelSnap(val id: String, val sound: String?, val importance: Int)

/**
 * 1.3.6 self-healing channels (pure, unit-tested). A channel's sound can't be changed after it is created, so when an
 * existing pulse_alert_<cat>_s<N> channel doesn't carry the expected sound URI, a new generation is created and the
 * old one deleted. A channel the user blocked comes back blocked. [healedKey] is the expected-set key channels were last minted
 * for: if the system rewrites a channel's URI we then trust that channel instead of re-creating it on every launch.
 */
object ChannelHeal {
    const val PREFIX = "pulse_alert_"
    /** 1.3.0–1.3.5 used _s1 with integer-id URIs, so the first by-name generation is 2. */
    const val MIN_GEN = 2
    const val IMPORTANCE_NONE = 0

    data class Create(val category: AlertCategory, val id: String, val blocked: Boolean)
    data class Plan(val ids: Map<AlertCategory, String>, val create: List<Create>, val delete: List<String>, val minted: Boolean)

    fun id(c: AlertCategory, gen: Int) = "$PREFIX${c.id}_s$gen"

    private val pattern = Regex("^${PREFIX}([a-z_]+)_s(\\d+)$")
    fun parse(id: String): Pair<String, Int>? = pattern.matchEntire(id)?.let { it.groupValues[1] to it.groupValues[2].toInt() }

    /** Stable key for an expected sound set (stored after a heal). */
    fun key(expected: Map<AlertCategory, String?>): String =
        AlertCategory.entries.joinToString("|") { "${it.id}=${expected[it] ?: "-"}" }.hashCode().toUInt().toString(16)

    fun soundMatches(actual: String?, expected: String?): Boolean =
        expected == null || (actual != null && actual.trim().trimEnd('/') == expected.trim().trimEnd('/'))

    fun plan(existing: List<ChannelSnap>, expected: Map<AlertCategory, String?>, healedKey: String?): Plan {
        val ours = existing.filter { it.id.startsWith(PREFIX) }
        val trustHealed = healedKey != null && healedKey == key(expected)
        val maxGen = ours.mapNotNull { parse(it.id)?.second }.maxOrNull() ?: 0
        val nextGen = maxOf(maxGen + 1, MIN_GEN)
        val ids = LinkedHashMap<AlertCategory, String>()
        val create = mutableListOf<Create>()
        var minted = false
        AlertCategory.entries.forEach { c ->
            val current = ours.mapNotNull { ch -> parse(ch.id)?.takeIf { it.first == c.id }?.let { ch to it.second } }.maxByOrNull { it.second }
            val keep = current != null && (soundMatches(current.first.sound, expected[c]) || (trustHealed && current.second >= MIN_GEN))
            if (keep) {
                ids[c] = current!!.first.id
                create += Create(c, current.first.id, blocked = current.first.importance == IMPORTANCE_NONE)
            } else {
                val newId = id(c, nextGen)
                minted = true
                ids[c] = newId
                create += Create(c, newId, blocked = current?.first?.importance == IMPORTANCE_NONE)
            }
        }
        val delete = ours.map { it.id }.filter { it !in ids.values }
        return Plan(ids, create, delete, minted)
    }
}

object AlertNotifier {
    /** Pulse "ultra" violet, the notification accent. */
    const val ACCENT = 0xFF5B3BFF.toInt()
    const val GROUP = "pulse_alerts"
    private const val PREFS = "pulse_alert_channels"
    private const val K_HEALED = "healed_key"
    private const val TEST_BASE = 7390

    @Volatile private var live: Map<AlertCategory, String> = emptyMap()

    /** The channel id [c] posts on (the live one after [ensureChannels]; the first by-name generation before). */
    fun channelId(c: AlertCategory) = live[c] ?: ChannelHeal.id(c, ChannelHeal.MIN_GEN)

    fun importance(c: AlertCategory) = when (c) {
        AlertCategory.DATA -> NotificationManager.IMPORTANCE_LOW
        else -> NotificationManager.IMPORTANCE_DEFAULT
    }

    private fun attrs() = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()

    fun ensureChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        runCatching {
            nm.createNotificationChannelGroup(NotificationChannelGroup(GROUP, "Pulse alerts"))
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val expected = AlertCategory.entries.associateWith { AlertSounds.uriString(ctx, it) }
            val existing = nm.notificationChannels.filter { it.id.startsWith(ChannelHeal.PREFIX) }
                .map { ChannelSnap(it.id, it.sound?.toString(), it.importance) }
            val plan = ChannelHeal.plan(existing, expected, prefs.getString(K_HEALED, null))
            plan.create.forEach { cr ->
                val imp = if (cr.blocked) NotificationManager.IMPORTANCE_NONE else importance(cr.category)
                nm.createNotificationChannel(NotificationChannel(cr.id, cr.category.label, imp).apply {
                    description = cr.category.help
                    group = GROUP
                    expected[cr.category]?.let { setSound(Uri.parse(it), attrs()) }
                })
            }
            plan.delete.forEach { nm.deleteNotificationChannel(it) }
            if (plan.minted) prefs.edit().putString(K_HEALED, ChannelHeal.key(expected)).apply()
            live = plan.ids
        }
    }

    /** What the live channel for [c] would do: null when it can't be read (pre-O or no channel). */
    fun channelState(ctx: Context, c: AlertCategory): SoundCheck.Channel? = runCatching {
        val ch = ctx.getSystemService(NotificationManager::class.java)?.getNotificationChannel(channelId(c)) ?: return null
        SoundCheck.Channel(importance = ch.importance, hasSound = ch.sound != null)
    }.getOrNull()

    fun permissionGranted(ctx: Context): Boolean = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun canPost(ctx: Context): Boolean = permissionGranted(ctx) && NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    fun notificationId(ruleId: String): Int = 7300 + (PHASE1_RULES.indexOfFirst { it.id == ruleId }.takeIf { it >= 0 } ?: 20)

    private fun broadcast(ctx: Context, action: String, ruleId: String, mutable: Boolean, key: String? = null): PendingIntent {
        val i = Intent(ctx, AlertReceiver::class.java).setAction(action).putExtra(AlertReceiver.EXTRA_RULE, ruleId)
        key?.let { i.putExtra(AlertReceiver.EXTRA_KEY, it) }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (mutable && Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else if (!mutable) PendingIntent.FLAG_IMMUTABLE else 0)
        return PendingIntent.getBroadcast(ctx, (action + ruleId).hashCode(), i, flags)
    }

    /** Posts [c] on its category's channel. false when notifications are blocked. */
    fun post(ctx: Context, c: Candidate): Boolean = post(ctx, c, notificationId(c.ruleId), onlyAlertOnce = true)

    /** Smart Alerts: a meal reminder opens the meal camera (MainActivity pushes the "pulse_route" extra). */
    const val MEAL_PHOTO_ROUTE = com.deb.pulse.ui.log.LogRoutes.MEAL_PHOTO
    const val ROUTE_EXTRA = com.deb.pulse.ui.med.MedRoutes.EXTRA

    private fun post(ctx: Context, c: Candidate, nid: Int, onlyAlertOnce: Boolean): Boolean {
        if (!canPost(ctx)) return false
        ensureChannels(ctx)
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let {
            it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (c.meal != null) it.putExtra(ROUTE_EXTRA, MEAL_PHOTO_ROUTE)
            PendingIntent.getActivity(ctx, if (c.meal != null) 7301 else 7300, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val b = NotificationCompat.Builder(ctx, channelId(c.category))
            .setSmallIcon(R.drawable.ic_launcher)
            .setColor(ACCENT)
            .setContentTitle(c.title)
            .setContentText(c.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(c.body))
            .setAutoCancel(true)
            .setOnlyAlertOnce(onlyAlertOnce)
            .setCategory(if (c.category == AlertCategory.WINS) NotificationCompat.CATEGORY_SOCIAL else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(if (c.category == AlertCategory.DATA) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_DEFAULT)
            .setGroup(GROUP)
        open?.let { b.setContentIntent(it) }
        if (c.replies) {
            // Android shows at most three action buttons, so the five replies ride on one reply action as choices
            // (shown as tappable chips on Android 9+; the reply box also takes free text, mapped by AlertReason.parse).
            val input = RemoteInput.Builder(AlertReceiver.KEY_REASON).setLabel("What got in the way?")
                .setChoices(AlertReceiver.CHOICES.map { it.label }.toTypedArray<CharSequence>()).setAllowFreeFormInput(true).build()
            b.addAction(NotificationCompat.Action.Builder(R.drawable.ic_launcher, "Tell Pulse", broadcast(ctx, AlertReceiver.ACTION_REPLY, c.ruleId, mutable = true))
                .addRemoteInput(input).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY).setAllowGeneratedReplies(false).setShowsUserInterface(false).build())
            b.addAction(NotificationCompat.Action.Builder(R.drawable.ic_launcher, "Rest day", broadcast(ctx, AlertReceiver.ACTION_REST, c.ruleId, mutable = false)).build())
        }
        if (c.meal != null) {
            // Tapping the notification opens the meal camera, so the buttons are the two ways to answer without logging.
            b.addAction(NotificationCompat.Action.Builder(R.drawable.ic_launcher, "Skipped it", broadcast(ctx, AlertReceiver.ACTION_SKIP, c.ruleId, mutable = false, key = c.key)).build())
            if (!c.key.endsWith(MealLog.LATER))
                b.addAction(NotificationCompat.Action.Builder(R.drawable.ic_launcher, "Later", broadcast(ctx, AlertReceiver.ACTION_LATER, c.ruleId, mutable = false, key = c.key)).build())
        }
        // 1.3.7-dev: HyperOS can drop the channel sound; Pulse plays it itself and posts silently (see SoundRoute).
        val route = soundRoute(ctx, c.category)
        if (route.silentPost) b.setSilent(true)
        if (c.ruleId != "test") {
            b.addAction(NotificationCompat.Action.Builder(R.drawable.ic_launcher, "Not useful", broadcast(ctx, AlertReceiver.ACTION_NOT_USEFUL, c.ruleId, mutable = false, key = c.key)).build())
            b.setDeleteIntent(broadcast(ctx, AlertReceiver.ACTION_DISMISS, c.ruleId, mutable = false, key = c.key))
        }
        val ok = runCatching { NotificationManagerCompat.from(ctx).notify(nid, b.build()); true }.getOrDefault(false)
        lastSound = "${c.category.id}:${route.why.name.lowercase()}"
        if (ok && route.playSelf) lastPlay = AlertPlayer.play(ctx, c.category)?.let { "error $it" } ?: "pulse played ${c.category.id}"
        else if (ok) lastPlay = "channel"
        return ok
    }

    /** Last post's sound decision and what happened (diagnostics + the test result line). */
    @Volatile var lastSound: String? = null
    @Volatile var lastPlay: String? = null

    /** Reads the live channel, ringer and DND and asks [SoundRoute.decide]. */
    fun soundRoute(ctx: Context, c: AlertCategory): SoundRoute.Decision = runCatching {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        val ch = if (Build.VERSION.SDK_INT >= 26) runCatching { nm?.getNotificationChannel(channelId(c)) }.getOrNull() else null
        val xiaomi = OemDelivery.isXiaomiDevice()
        SoundRoute.decide(SoundRoute.Input(
            hasPulseSound = AlertSounds.raw[c] != null,
            throughPulse = AlertStore.get(ctx).throughPulse(xiaomi),
            xiaomi = xiaomi,
            channelSound = if (Build.VERSION.SDK_INT >= 26) ch?.sound?.toString() else AlertSounds.uriString(ctx, c),
            channelImportance = ch?.importance,
            channelBypassesDnd = ch?.canBypassDnd() == true,
            notificationsEnabled = NotificationManagerCompat.from(ctx).areNotificationsEnabled(),
            interruptionFilter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL,
            ringerMode = am?.ringerMode ?: android.media.AudioManager.RINGER_MODE_NORMAL,
        ))
    }.getOrElse { SoundRoute.Decision(false, SoundRoute.Why.OFF) }

    fun cancel(ctx: Context, ruleId: String) = runCatching { NotificationManagerCompat.from(ctx).cancel(notificationId(ruleId)) }

    @Volatile private var testSeq = 0

    /** The "Send a test alert" button in Settings › Alerts (not recorded, doesn't count toward the cap).
     *  Posts on the Nudges channel, so it plays that category's sound. 1.3.6: the earlier test is cancelled and every tap
     *  posts a NEW notification id without onlyAlertOnce, so a repeat tap is never treated as a silent update. */
    fun test(ctx: Context, category: AlertCategory = AlertCategory.NUDGES): Boolean {
        cancel(ctx, "test")
        runCatching { NotificationManagerCompat.from(ctx).cancel(TEST_BASE + testSeq % 8) }
        testSeq = (testSeq + 1) % 8
        return post(ctx, Candidate("test", category, 0, "Pulse alerts are on",
            "This is how a nudge looks. Pulse keeps them few and friendly, and stays quiet while you sleep.", "test"),
            TEST_BASE + testSeq, onlyAlertOnce = false)
    }

    /** Why the last test might have been silent (null = nothing found), read from the Nudges channel, DND and volumes. */
    fun silentHint(ctx: Context, category: AlertCategory = AlertCategory.NUDGES): String? = runCatching {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        SoundCheck.hint(SoundCheck.State(
            channel = channelState(ctx, category),
            dnd = (nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL) > NotificationManager.INTERRUPTION_FILTER_ALL,
            ringerSilent = am != null && am.ringerMode != android.media.AudioManager.RINGER_MODE_NORMAL,
            notifVolumeZero = am != null && am.getStreamVolume(android.media.AudioManager.STREAM_NOTIFICATION) == 0,
        ))
    }.getOrNull()
}
