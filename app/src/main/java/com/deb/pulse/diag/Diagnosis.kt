package com.deb.pulse.diag

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Package names that mean "this data came from the Fitbit Air via Google". */
object Sources {
    /** The Google Health app (renamed Fitbit app, 2026). Play Store id com.fitbit.FitbitMobile. */
    const val GOOGLE_HEALTH = "com.fitbit.FitbitMobile"
    /** Google Fit (older Google app; also writes to Health Connect if set up). */
    const val GOOGLE_FIT = "com.google.android.apps.fitness"
    val GOOGLE: Set<String> = setOf(GOOGLE_HEALTH, GOOGLE_FIT)
    /** Pulse itself (v0.4 writes finished workouts as exercise sessions). Never counts as a data source. */
    const val SELF = "com.deb.pulse"

    fun friendly(pkg: String): String = when (pkg) {
        GOOGLE_HEALTH -> "Google Health"
        GOOGLE_FIT -> "Google Fit"
        SELF -> "Pulse"
        "com.mi.health", "com.xiaomi.wearable" -> "Mi Fitness"
        "com.sec.android.app.shealth" -> "Samsung Health"
        "com.android.healthconnect.phr", "android" -> "Phone (on-device)"
        "com.hevy" -> "Hevy"
        else -> when {
            pkg.startsWith("com.android.healthconnect") -> "Phone (on-device)"
            pkg.contains('.') && !pkg.contains(' ') -> pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            else -> pkg
        }
    }
}

/** Health Connect setup as seen by Pulse (filled on the Android side; plain data so the report is testable). */
data class SetupInfo(
    val appVersion: String = "",
    val device: String = "",
    val sdkInt: Int = 0,
    val osBuild: String? = null,
    /** Health Connect SDK status name: AVAILABLE / NOT_INSTALLED / UPDATE_REQUIRED / TIMEOUT. */
    val hcStatus: String = "",
    /** "built into Android" (14+) or "Health Connect app" (13 and lower). */
    val hcProvider: String = "",
    val hcVersion: String? = null,
    val googleHealthVersion: String? = null,
    val googleFitVersion: String? = null,
    val requested: List<String> = emptyList(),
    /** null = the permission check itself failed (see [grantError]). */
    val granted: List<String>? = null,
    val grantError: String? = null,
    val historyFeature: String = "",
    val backgroundFeature: String = "",
    val animatorScale: Float? = null,
    val checkedAt: Instant? = null,
) {
    val missing: List<String> get() = granted?.let { g -> requested.filter { it !in g } } ?: emptyList()
    val historyGranted: Boolean get() = granted?.contains(PERM_HISTORY) == true
    val backgroundGranted: Boolean get() = granted?.contains(PERM_BACKGROUND) == true

    companion object {
        const val PERM_HISTORY = "android.permission.health.READ_HEALTH_DATA_HISTORY"
        const val PERM_BACKGROUND = "android.permission.health.READ_HEALTH_DATA_IN_BACKGROUND"
        fun shortPerm(p: String) = p.removePrefix("android.permission.health.")
    }
}

enum class BannerKind { NONE, NO_PERMISSION, HC_NOT_RESPONDING, QUOTA, NO_GOOGLE_DATA, PARTIAL, ERRORS }

data class Banner(val kind: BannerKind, val title: String, val body: String)

object Diagnosis {
    /** Types whose absence makes the app useless. */
    private val CORE = setOf(DataType.SLEEP, DataType.HEART_RATE_DAILY, DataType.HEART_RATE, DataType.STEPS)

    /** Origins seen across all types (data from the last refresh's reads). */
    fun origins(statuses: List<TypeStatus>): Set<String> = statuses.flatMap { it.origins }.toSet()

    /**
     * The one specific message for the home screen, derived from per-type statuses (replaces v0.2's generic
     * "Health Connect was slow"). NONE when everything worked.
     */
    fun banner(statuses: List<TypeStatus>, setup: SetupInfo?, covered: Set<DataType> = emptySet()): Banner {
        if (statuses.isEmpty()) return Banner(BannerKind.NONE, "", "")
        // v0.6: types the Google Health cloud supplied this refresh don't count as Health Connect failures.
        if (covered.isNotEmpty()) {
            val core = statuses.filter { it.type in CORE }
            if (core.all { it.type in covered }) return Banner(BannerKind.NONE, "", "")
            return banner(statuses.map { if (it.type in covered) it.copy(state = ReadState.OK, records = maxOf(it.records, 1), origins = it.origins + Sources.GOOGLE_HEALTH) else it }, setup)
        }
        val core = statuses.filter { it.type in CORE }

        val noPerm = statuses.filter { it.state == ReadState.NO_PERMISSION || it.state == ReadState.SECURITY }
        val bg = noPerm.filter { it.state == ReadState.SECURITY && it.message?.lowercase()?.let { m -> "background" in m || "foreground" in m } == true }
        if (bg.isNotEmpty() && bg.size == noPerm.size) {
            return Banner(
                BannerKind.PARTIAL, "Reading stopped when Pulse left the screen",
                "Health Connect only lets Pulse read while it's open (${names(bg)} didn't finish). Keep Pulse open and pull to refresh.",
            )
        }
        if (noPerm.isNotEmpty() && noPerm.any { it.type in CORE }) {
            return Banner(
                BannerKind.NO_PERMISSION, "Pulse can't read ${names(noPerm)}",
                "Health Connect refused access. Open Health Connect → App permissions → Pulse → Allow all.",
            )
        }
        if (statuses.any { it.state == ReadState.QUOTA }) {
            return Banner(
                BannerKind.QUOTA, "Health Connect read limit reached",
                "Android limits how often an app can read. Showing saved data; pull to refresh in 15–30 minutes.",
            )
        }
        val answered = core.filter { it.answered }
        if (answered.isEmpty() && core.any { it.state == ReadState.TIMEOUT || it.state == ReadState.SKIPPED }) {
            return Banner(
                BannerKind.HC_NOT_RESPONDING, "Health Connect isn't answering",
                "Every read timed out (8 s, tried twice). On Xiaomi: allow Autostart and set Battery saver to \"No restrictions\" " +
                    "for Pulse" + (if ((setup?.sdkInt ?: 34) < 34) " and the Health Connect app" else "") + ", then pull to refresh. Details in Data check.",
            )
        }
        val anyGoogle = origins(statuses).any { it in Sources.GOOGLE }
        if (!anyGoogle && answered.isNotEmpty()) {
            val others = origins(statuses) - Sources.SELF
            return Banner(
                BannerKind.NO_GOOGLE_DATA, "Google Health data isn't reaching Health Connect",
                if (others.isEmpty()) "Health Connect answered, but it has no sleep, heart rate or steps from Google Health in the days Pulse just read."
                else "Health Connect only has data from ${others.joinToString { Sources.friendly(it) }}, nothing from Google Health in the days Pulse just read.",
            )
        }
        val failed = statuses.filter { !it.answered && it.state != ReadState.PENDING }
            .filter { it.state != ReadState.SKIPPED || it.message?.contains("not read") != true }
        if (failed.isNotEmpty()) {
            val timedOut = failed.filter { it.state == ReadState.TIMEOUT || it.state == ReadState.SKIPPED }
            val errors = failed - timedOut.toSet()
            val parts = buildList {
                if (timedOut.isNotEmpty()) add("${names(timedOut)} timed out")
                if (errors.isNotEmpty()) add("${names(errors)} failed (${errors.first().message ?: errors.first().state.short})")
            }
            return Banner(
                if (errors.isNotEmpty()) BannerKind.ERRORS else BannerKind.PARTIAL,
                "Some data didn't load",
                parts.joinToString("; ") + ". Everything else is up to date. Pull to retry.",
            )
        }
        val partial = statuses.filter { it.state == ReadState.PARTIAL }
        if (partial.isNotEmpty()) {
            return Banner(BannerKind.PARTIAL, "Some days didn't load", "${names(partial)}: ${partial.sumOf { it.failedCalls }} of ${partial.sumOf { it.calls }} reads failed. Pull to retry.")
        }
        return Banner(BannerKind.NONE, "", "")
    }

    private fun names(s: List<TypeStatus>) = s.map { shortName(it.type) }.distinct().joinToString()

    fun shortName(t: DataType): String = when (t) {
        DataType.SLEEP -> "sleep"
        DataType.RESTING_HR -> "resting HR"
        DataType.HEART_RATE, DataType.HEART_RATE_DAILY -> "heart rate"
        DataType.STEPS -> "steps"
        DataType.HRV -> "HRV"
        DataType.RESPIRATORY -> "breathing"
        DataType.SPO2 -> "SpO2"
        DataType.EXERCISE -> "exercise"
    }
}

/** Why a tile is empty, in a few words, from that type's status. */
object EmptyReasons {
    /**
     * v0.6: the short chip shown in a tile header (never wraps: at most 9 characters). The longer reason is in [line]
     * under the tile and in Data check.
     */
    fun chip(s: TypeStatus?): String = when (s?.state) {
        null, ReadState.PENDING -> "LOADING"
        ReadState.OK, ReadState.PARTIAL, ReadState.EMPTY -> "NO DATA"
        ReadState.TIMEOUT -> "TIMED OUT"
        ReadState.SKIPPED -> "NOT READ"
        ReadState.NO_PERMISSION, ReadState.SECURITY -> "NO ACCESS"
        ReadState.QUOTA -> "LIMIT"
        ReadState.ERROR -> "ERROR"
    }

    /** Longer status label (Data check, reports). */
    fun label(s: TypeStatus?): String = when (s?.state) {
        null, ReadState.PENDING -> "LOADING"
        ReadState.OK, ReadState.PARTIAL -> "NO DATA TODAY"
        ReadState.EMPTY -> "NOT IN HEALTH CONNECT"
        ReadState.TIMEOUT -> "TIMED OUT"
        ReadState.SKIPPED -> "NOT READ"
        ReadState.NO_PERMISSION, ReadState.SECURITY -> "NO ACCESS"
        ReadState.QUOTA -> "READ LIMIT"
        ReadState.ERROR -> "READ ERROR"
    }

    /** One line under an empty tile, ending with the pointer to Data check. [src] names where Pulse looked. */
    fun line(what: String, s: TypeStatus?, src: String = "Health Connect"): String = when (s?.state) {
        null, ReadState.PENDING -> "Reading $what from $src…"
        ReadState.OK, ReadState.PARTIAL -> "No $what for this day yet. Tap for Data check."
        ReadState.EMPTY -> "No $what in $src. Tap for Data check."
        ReadState.TIMEOUT -> "Reading $what timed out twice. Tap for Data check."
        ReadState.SKIPPED -> "$what wasn't read (${s.message ?: "skipped"}). Tap for Data check."
        ReadState.NO_PERMISSION, ReadState.SECURITY -> "Pulse has no permission for $what. Tap for Data check."
        ReadState.QUOTA -> "Read limit reached. Tap for Data check."
        ReadState.ERROR -> "Couldn't read $what (${s.message ?: "error"}). Tap for Data check."
    }.replaceFirstChar { it.uppercase() }
}

/** Google Health cloud verdicts (pure; the report comes from [com.deb.pulse.gh.GhRepository]). */
object CloudDiagnosis {
    fun banner(c: com.deb.pulse.gh.CloudReport?, mode: com.deb.pulse.gh.SourceMode): Banner? {
        if (c == null || !mode.usesCloud) return null
        return when (c.state) {
            com.deb.pulse.gh.CloudState.NOT_CONNECTED -> if (mode == com.deb.pulse.gh.SourceMode.GOOGLE_HEALTH)
                Banner(BannerKind.NO_PERMISSION, "Google Health isn't connected", "Settings → Data source → Connect Google Health and pick the account your watch syncs to.") else null
            com.deb.pulse.gh.CloudState.OK -> null
            com.deb.pulse.gh.CloudState.NEEDS_CONSENT -> Banner(BannerKind.NO_PERMISSION, "Google Health needs approval", "Open Settings → Data source and tap Connect to approve access again.")
            com.deb.pulse.gh.CloudState.NOT_LINKED -> Banner(BannerKind.NO_PERMISSION, "Google account not linked to Google Health", c.message ?: "Sign in to the Google Health app with this account first.")
            com.deb.pulse.gh.CloudState.AUTH_FAILED -> Banner(BannerKind.ERRORS, "Google Health sign-in failed", com.deb.pulse.gh.GhConsentDiag.friendlyFromReport(c.message) ?: "Couldn't sign in to Google Health. Tap to check Settings.")
            com.deb.pulse.gh.CloudState.OFFLINE -> Banner(BannerKind.PARTIAL, "Google Health cloud unreachable", "No connection. Showing cached cloud data; pull to retry.")
            com.deb.pulse.gh.CloudState.ERROR, com.deb.pulse.gh.CloudState.PARTIAL -> {
                val bad = c.statuses.filter { !it.ok && it.state != ReadState.SKIPPED }
                Banner(BannerKind.ERRORS, if (c.state == com.deb.pulse.gh.CloudState.ERROR) "Google Health cloud failed" else "Some Google Health data didn't load",
                    (bad.firstOrNull()?.let { "${it.kind.label}: HTTP ${it.http ?: "—"}. " } ?: "") + (c.message ?: "See Data check."))
            }
        }
    }

    /** A cloud failure that blocks the whole cloud source (shown before Health Connect's own banner). */
    fun blocking(c: com.deb.pulse.gh.CloudReport?): Boolean = c?.state in setOf(
        com.deb.pulse.gh.CloudState.ERROR, com.deb.pulse.gh.CloudState.AUTH_FAILED, com.deb.pulse.gh.CloudState.NOT_LINKED, com.deb.pulse.gh.CloudState.NEEDS_CONSENT,
    )

    /** Picks the banner to show: a blocking cloud problem first, then Health Connect's, then a minor cloud one. */
    fun pick(hc: Banner?, c: com.deb.pulse.gh.CloudReport?, mode: com.deb.pulse.gh.SourceMode): Banner? {
        val cb = banner(c, mode)
        val h = hc?.takeIf { it.kind != BannerKind.NONE }
        return if (cb != null && blocking(c)) cb else h ?: cb
    }

    /** Health Connect types whose gaps the cloud filled (their HC failures stop being banner-worthy). */
    fun covered(c: com.deb.pulse.gh.CloudReport?): Set<DataType> {
        if (c == null) return emptySet()
        val ok = c.statuses.filter { it.state == ReadState.OK }.map { it.kind }.toSet()
        val map = mapOf(
            com.deb.pulse.gh.GhKind.SLEEP to DataType.SLEEP, com.deb.pulse.gh.GhKind.RESTING_HR to DataType.RESTING_HR,
            com.deb.pulse.gh.GhKind.HR_INTRADAY to DataType.HEART_RATE, com.deb.pulse.gh.GhKind.HR_DAILY to DataType.HEART_RATE_DAILY,
            com.deb.pulse.gh.GhKind.STEPS to DataType.STEPS, com.deb.pulse.gh.GhKind.HRV to DataType.HRV,
            com.deb.pulse.gh.GhKind.RESPIRATORY to DataType.RESPIRATORY, com.deb.pulse.gh.GhKind.SPO2 to DataType.SPO2,
            com.deb.pulse.gh.GhKind.EXERCISE to DataType.EXERCISE,
        )
        return ok.mapNotNull { map[it] }.toSet()
    }

    /** One line per kind for the copyable report. */
    fun reportLines(c: com.deb.pulse.gh.CloudReport?): List<String> {
        if (c == null) return listOf("Google Health cloud: not used")
        return buildList {
            add("Google Health cloud: ${c.state.short} · account ${c.account ?: "none"}" + (c.healthUserId?.let { " · healthUserId $it" } ?: "") +
                (c.from?.let { " · days $it..${c.to}" } ?: "") + " · ${c.totalMs} ms")
            c.message?.let { add("  note: $it") }
            c.detail.forEach { add("  consent: $it") }
            c.statuses.forEach { s ->
                add("- cloud ${s.kind.label} [${s.kind.dataType}]: ${s.state.short}" + (s.http?.let { " HTTP $it" } ?: "") + ", ${s.records} records, ${s.calls} call(s), ${s.ms} ms" +
                    (s.message?.let { " · $it" } ?: "") + (s.body?.let { " · body: ${it.replace('\n', ' ').take(300)}" } ?: ""))
            }
        }
    }
}

/** Pure formatting helpers for values that may be missing. */
object ValueFormat {
    const val DASH = "—"
    /** "8HR 09MIN"-style plain text, or a dash when there is no (or zero) duration. */
    fun duration(min: Double?): String {
        if (min == null || min <= 0.5) return DASH
        val m = min.toInt()
        return "${m / 60}HR ${"%02d".format(m % 60)}MIN"
    }

    /**
     * Resting-HR meter fill. No reading → 0 (no lit segments). With a baseline: baseline−6 → 0, baseline+10 → 1.
     * Without one: 40 bpm → 0, 90 bpm → 1.
     */
    fun rhrMeter(v: Double?, baseline: Double?): Float = when {
        v == null -> 0f
        baseline != null -> ((v - (baseline - 6)) / 16.0).toFloat().coerceIn(0.03f, 1f)
        else -> ((v - 40) / 50.0).toFloat().coerceIn(0.03f, 1f)
    }
}

/** The plain-text report behind "Copy report". */
object Report {
    private val ts = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun build(
        setup: SetupInfo?,
        statuses: List<TypeStatus>,
        zone: ZoneId,
        lastRefreshAt: Instant?,
        lastRefreshMs: Long?,
        mode: String?,
        extra: List<String> = emptyList(),
    ): String = buildString {
        fun t(i: Instant?) = i?.atZone(zone)?.format(ts) ?: "—"
        appendLine("Pulse data check")
        if (setup != null) {
            appendLine("App ${setup.appVersion} · ${setup.device} · Android SDK ${setup.sdkInt}" + (setup.osBuild?.let { " · $it" } ?: ""))
            appendLine("Health Connect: ${setup.hcStatus} · ${setup.hcProvider}" + (setup.hcVersion?.let { " v$it" } ?: ""))
            appendLine("Google Health app: ${setup.googleHealthVersion ?: "not installed"} · Google Fit: ${setup.googleFitVersion ?: "not installed"}")
            if (setup.granted == null) appendLine("Permissions: check failed (${setup.grantError ?: "unknown"})")
            else {
                appendLine("Permissions: ${setup.requested.count { it in setup.granted }}/${setup.requested.size} granted" +
                    (if (setup.missing.isNotEmpty()) " · missing ${setup.missing.joinToString { SetupInfo.shortPerm(it) }}" else ""))
                appendLine("History access: ${if (setup.historyGranted) "yes" else "no (only 30 days before first grant)"} · Background: ${if (setup.backgroundGranted) "yes" else "no"}")
            }
            appendLine("Features: history=${setup.historyFeature} background=${setup.backgroundFeature} · animator scale=${setup.animatorScale ?: "?"}")
        }
        appendLine("Last refresh: ${t(lastRefreshAt)}" + (lastRefreshMs?.let { " · ${"%.1f".format(it / 1000.0)} s" } ?: "") + (mode?.let { " · $it" } ?: ""))
        val origins = Diagnosis.origins(statuses)
        appendLine("Sources seen: " + if (origins.isEmpty()) "none" else origins.joinToString { "${Sources.friendly(it)} ($it)" })
        appendLine("Per type:")
        for (s in statuses) {
            append("- ${s.type.label}: ${s.state.short}")
            if (s.answered) append(", ${s.records} records")
            if (s.newest != null) append(", newest ${t(s.newest)}")
            if (s.origins.isNotEmpty()) append(", from ${s.origins.joinToString { Sources.friendly(it) }}")
            append(", ${s.calls} call(s)/${s.attempts} attempt(s), ${s.ms} ms")
            if (s.message != null) append(" · ${s.message}")
            appendLine()
        }
        val b = Diagnosis.banner(statuses, setup)
        if (b.kind != BannerKind.NONE) appendLine("Verdict: ${b.title}. ${b.body}")
        extra.forEach { appendLine(it) }
    }.trimEnd()
}
