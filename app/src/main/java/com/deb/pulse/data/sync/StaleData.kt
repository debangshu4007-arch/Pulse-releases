package com.deb.pulse.data.sync

import android.content.Context
import android.content.Intent
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.RecoveryStatus
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * v1.1.1 (roadmap/v1.1.1/sync.md): "today's data hasn't arrived" detection for the Today banner.
 *
 * Pulse reads Health Connect; a Fitbit / Google Health tracker only reaches Health Connect after the Google Health app
 * has synced the band. On HyperOS the Google Health app is often not allowed to sync in the background, so in the
 * morning nothing has arrived until Deb opens it. Pulse can't wake the tracker, so it says so and offers the shortcut.
 */
object StaleData {
    enum class Kind { MISSING_TODAY, STALE }
    data class State(val kind: Kind, val newest: Instant?)

    /** Before this hour last night isn't over, so a missing sleep is expected. */
    const val MORNING_FROM_HOUR = 5
    /** Newest data older than this (daytime only) counts as stale. */
    const val STALE_HOURS = 6L
    /** Stale is only judged in this daytime window (overnight there may legitimately be nothing new). */
    val STALE_HOURS_OF_DAY = 10..22

    /**
     * [latest] = the newest scored day (any date), [newestData] = the newest Health Connect / cloud sample Pulse has,
     * [hasHistory] = Pulse has had real data before (a brand-new install has its own empty state).
     */
    fun check(
        now: ZonedDateTime, latest: DailyScore?, newestData: Instant?, hasHistory: Boolean,
        demo: Boolean = false, refreshing: Boolean = false,
    ): State? {
        if (demo || refreshing || !hasHistory) return null
        if (now.hour < MORNING_FROM_HOUR) return null
        val today = latest?.takeIf { it.date == now.toLocalDate() }
        val sleepMissing = today == null || today.sleep.inBedMin <= 0.0
        val recoveryMissing = today == null || today.recovery.status == RecoveryStatus.NO_DATA
        if (sleepMissing || recoveryMissing) return State(Kind.MISSING_TODAY, newestData)
        if (newestData != null && now.hour in STALE_HOURS_OF_DAY &&
            Duration.between(newestData, now.toInstant()) > Duration.ofHours(STALE_HOURS)) return State(Kind.STALE, newestData)
        return null
    }
}

/** Feedback shown after a manual pull-to-refresh when no new recovery/health data arrived. */
object RefreshNotice {
    enum class Kind { RECOVERY_PENDING, NO_NEW_DATA }
    data class Notice(val kind: Kind, val title: String, val body: String)

    fun evaluate(
        demo: Boolean,
        hasError: Boolean,
        hasNewData: Boolean,
        todayScore: DailyScore?,
        today: LocalDate,
        newestData: Instant?,
        trackerLabel: String?,
        newestText: (Instant) -> String = { "" },
    ): Notice? {
        if (demo || hasError) return null
        val todayMissing = todayScore == null ||
            todayScore.date != today ||
            todayScore.recovery.status == RecoveryStatus.NO_DATA ||
            todayScore.recovery.score == null
        if (todayMissing && !hasNewData) {
            val body = if (trackerLabel != null) {
                "Open $trackerLabel to sync your wearable, then pull to refresh again."
            } else {
                "No new sleep or recovery data has reached Health Connect yet. Sync your wearable app first."
            }
            return Notice(Kind.RECOVERY_PENDING, "Today's recovery data isn't updated yet", body)
        }
        if (!hasNewData) {
            val stamp = newestData?.let(newestText)?.trim().orEmpty()
            val body = if (stamp.isNotEmpty()) "Latest wearable sample is from $stamp." else "Nothing new has synced to Health Connect yet."
            return Notice(Kind.NO_NEW_DATA, "No new data yet", body)
        }
        return null
    }
}

/** The app that syncs a Fitbit / Google Health tracker into Health Connect (renamed Fitbit app keeps its package id). */
object TrackerApp {
    /** Known packages, most likely first. Each also needs a <queries> entry in the manifest (API 30+ visibility). */
    val PACKAGES = listOf(com.deb.pulse.diag.Sources.GOOGLE_HEALTH)

    data class Found(val pkg: String, val label: String)

    /** The first installed, launchable tracker app with its own label ("Google Health", or "Fitbit" on older builds). */
    fun find(ctx: Context, packages: List<String> = PACKAGES): Found? {
        val pm = ctx.packageManager
        for (p in packages) {
            if (pm.getLaunchIntentForPackage(p) == null) continue
            val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(p, 0)).toString() }.getOrNull()?.takeIf { it.isNotBlank() } ?: "Google Health"
            return Found(p, label)
        }
        return null
    }

    fun launchIntent(ctx: Context, found: Found?): Intent? =
        found?.let { ctx.packageManager.getLaunchIntentForPackage(it.pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

    /** Opens the tracker app; false when none could be started (the caller then just refreshes). */
    fun open(ctx: Context, found: Found?): Boolean {
        val i = launchIntent(ctx, found) ?: return false
        return runCatching { ctx.startActivity(i); true }.getOrDefault(false)
    }
}
