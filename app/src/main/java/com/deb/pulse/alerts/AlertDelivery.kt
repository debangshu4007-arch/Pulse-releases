package com.deb.pulse.alerts

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/** 1.3.6: why a test alert might have been silent. Pure so the wording is unit-tested. */
object SoundCheck {
    /** importance: NotificationManager.IMPORTANCE_* (0 none … 3 default … 4 high). */
    data class Channel(val importance: Int, val hasSound: Boolean)
    data class State(val channel: Channel?, val dnd: Boolean, val ringerSilent: Boolean, val notifVolumeZero: Boolean)

    const val IMPORTANCE_DEFAULT = 3

    /** One short line, or null when nothing on the phone explains a silent alert. First matching cause wins. */
    fun hint(s: State): String? = when {
        s.channel != null && s.channel.importance == 0 -> "Nudges are blocked in Android settings. Turn them on under Notification settings."
        s.channel != null && s.channel.importance < IMPORTANCE_DEFAULT -> "Nudges are set to silent in Android settings. Open Notification settings › Nudges and allow sound."
        s.channel != null && !s.channel.hasSound -> "Nudges have no sound set. Open Notification settings › Nudges › Sound."
        s.dnd -> "Do Not Disturb is on, so alerts arrive silently."
        s.ringerSilent -> "Your phone is on silent or vibrate."
        s.notifVolumeZero -> "Notification volume is at zero."
        else -> null
    }
}

/**
 * 1.3.6 "Make sure alerts arrive": Xiaomi / Redmi / POCO (MIUI, HyperOS) stop background apps and alarms unless
 * Autostart is on and battery is set to No restrictions. Every launcher tries its intents in order and falls back to the
 * app's details page; nothing here can throw.
 */
object OemDelivery {
    private val XIAOMI = setOf("xiaomi", "redmi", "poco")

    fun isXiaomi(manufacturer: String?, brand: String? = null): Boolean =
        listOf(manufacturer, brand).any { it != null && it.trim().lowercase() in XIAOMI }

    fun isXiaomiDevice(): Boolean = isXiaomi(Build.MANUFACTURER, Build.BRAND)

    private fun details(ctx: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))

    /** Starts the first intent that opens. true if one did. */
    fun launchFirst(ctx: Context, intents: List<Intent>): Boolean = intents.any { i ->
        runCatching { ctx.startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
    }

    fun autostartIntents(ctx: Context): List<Intent> = listOf(
        Intent().setComponent(ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")),
        Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
        details(ctx),
    )

    private fun ignoring(ctx: Context): Boolean =
        runCatching { ctx.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(ctx.packageName) == true }.getOrDefault(false)

    @SuppressLint("BatteryLife")
    fun batteryIntents(ctx: Context): List<Intent> {
        val miui = Intent().setComponent(ComponentName("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"))
            .putExtra("package_name", ctx.packageName).putExtra("package_label", "Pulse")
        val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
        val list = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        // Already exempt from Android's optimiser: go straight to MIUI's own per-app battery saver (where "No restrictions" lives).
        return if (ignoring(ctx)) listOf(miui, details(ctx), list) else listOf(ask, miui, list, details(ctx))
    }

    fun notificationIntents(ctx: Context): List<Intent> = listOf(
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName),
        details(ctx),
    )

    fun openAutostart(ctx: Context) = launchFirst(ctx, autostartIntents(ctx))
    fun openBattery(ctx: Context) = launchFirst(ctx, batteryIntents(ctx))
    fun openNotifications(ctx: Context) = launchFirst(ctx, notificationIntents(ctx))
}
