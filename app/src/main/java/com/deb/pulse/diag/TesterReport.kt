package com.deb.pulse.diag

import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.RecoveryStatus
import java.time.LocalDate

/**
 * v1.0.1 Settings › About › "Copy tester report": a plain-text block a tester pastes into a bug report. It says what
 * build and phone this is, where data comes from, WHICH metrics arrived in the last 7 days (yes/no only), how far the
 * recovery baseline has got, and the theme. Never personal data: no name, email, Google account, or metric values.
 * Pure (Android facts come in through [Input]) so the format is unit-tested.
 */
object TesterReport {

    data class Device(val manufacturer: String, val model: String, val androidRelease: String, val sdk: Int)

    data class Input(
        val versionName: String,
        val versionCode: Long,
        val device: Device,
        /** SourceMode.label ("Auto" / "Phone" / "Cloud"). */
        val sourceMode: String,
        val healthConnect: Boolean,
        val cloudConnected: Boolean,
        val appleImport: Boolean,
        val demo: Boolean,
        val scores: List<DailyScore>,
        /** Logged + watch/Health Connect/imported workout start times (epoch ms). */
        val workoutStarts: List<Long>,
        val theme: String,
        val today: LocalDate,
        val nowMs: Long,
    )

    /** Metric → had data on at least one of the last 7 days (today included). Order is the report's order. */
    fun metrics7d(scores: List<DailyScore>, workoutStarts: List<Long>, today: LocalDate, nowMs: Long): LinkedHashMap<String, Boolean> {
        val from = today.minusDays(6)
        val week = scores.filter { !it.date.isBefore(from) && !it.date.isAfter(today) }
        val weekAgo = nowMs - 7L * 24 * 3_600_000
        return linkedMapOf(
            "HRV" to week.any { (it.hrvRmssd ?: 0.0) > 0 },
            "Resting HR" to week.any { (it.restingHr ?: 0.0) > 0 },
            "Sleep" to week.any { it.sleep.inBedMin > 0 },
            "Resp rate" to week.any { (it.respRate ?: 0.0) > 0 },
            "Steps" to week.any { (it.steps ?: 0L) > 0 },
            "Workouts" to workoutStarts.any { it in weekAgo..nowMs },
        )
    }

    /** "Health Connect + Google Health cloud", "Health Connect", "Google Health cloud" (+ " + Apple Health import"). */
    fun sources(i: Input): String {
        val mode = i.sourceMode.lowercase()
        val usesHc = mode != "cloud"
        val usesCloud = mode != "phone"
        val parts = buildList {
            if (usesHc) add(if (i.healthConnect) "Health Connect" else "Health Connect (not granted)")
            if (usesCloud && i.cloudConnected) add("Google Health cloud")
            else if (usesCloud && mode == "cloud") add("Google Health cloud (not connected)")
            if (i.appleImport) add("Apple Health import")
        }
        return parts.joinToString(" + ").ifEmpty { "none" }
    }

    /** "calibrating, 2 of 4 nights" / "30 days (scored)" / "no data". */
    fun baselineText(scores: List<DailyScore>): String {
        val r = scores.lastOrNull()?.recovery ?: return "no data"
        val n = r.baselineDays.coerceIn(0, com.deb.pulse.score.RecoveryLabels.MAX_BASELINE)
        return when (r.status) {
            RecoveryStatus.CALIBRATING -> "calibrating, $n of ${com.deb.pulse.score.RecoveryLabels.TARGET} nights"
            RecoveryStatus.OK -> "$n ${if (n == 1) "day" else "days"} (scored)"
            RecoveryStatus.NO_DATA -> "no data today ($n days so far)"
        }
    }

    fun format(i: Input): String {
        val m = metrics7d(i.scores, i.workoutStarts, i.today, i.nowMs)
        val d = i.device
        return buildString {
            appendLine("Pulse tester report")
            appendLine("App: ${i.versionName} (${i.versionCode})")
            appendLine("Phone: ${d.manufacturer.trim().replaceFirstChar { it.uppercase() }} ${d.model.trim()} · Android ${d.androidRelease} (API ${d.sdk})")
            appendLine("Data source: ${i.sourceMode} · ${sources(i)}${if (i.demo) " · DEMO DATA ON" else ""}")
            appendLine("Data in the last 7 days:")
            m.forEach { (k, v) -> appendLine("  $k: ${if (v) "yes" else "no"}") }
            appendLine("Recovery baseline: ${baselineText(i.scores)}")
            append("Theme: ${i.theme}")
        }
    }
}
