package com.deb.pulse.sources

/**
 * v1.1 multi-device sources. Every metric Pulse reads from Health Connect, as the Devices & sources screen lists it.
 * Stable names: they are stored as override keys.
 */
enum class SourceMetric(val label: String) {
    SLEEP("Sleep"),
    HEART_RATE("Heart rate"),
    RESTING_HR("Resting HR"),
    HRV("HRV"),
    SPO2("SpO2"),
    RESPIRATORY("Breathing rate"),
    STEPS("Steps"),
    CALORIES("Calories"),
    EXERCISE("Workouts"),
    WEIGHT("Weight"),
    BODY_FAT("Body fat"),
    LEAN_MASS("Lean mass"),
    BMR("BMR"),
    HEIGHT("Height");

    companion object {
        fun parse(s: String?): SourceMetric? = entries.firstOrNull { it.name == s }
    }
}

/** What kind of device / app a Health Connect origin is (drives "device-native for that metric"). */
enum class DeviceKind { SLEEP_WEARABLE, WATCH, BAND, CHEST_STRAP, SCALE, MANUAL, APP, PHONE, UNKNOWN }

/** A known Health Connect writer: name for people, device kinds, the setup hint shown on the Devices screen. */
data class SourceInfo(
    val pkg: String,
    val name: String,
    val kinds: Set<DeviceKind>,
    /** One plain-English line: how to get this brand's data into Health Connect. */
    val hint: String = "",
    /** Metrics this brand is known to export to Health Connect (empty = unknown). */
    val exports: Set<SourceMetric> = emptySet(),
)

/**
 * Known brands (package → info) and the per-metric "device-native" rank used by [SourceResolver].
 * Rank: 0 unknown … 5 the device built for that metric (sleep wearable for sleep/HRV, scale for weight, …).
 */
object SourceCatalog {
    const val SELF = "com.deb.pulse"
    const val APPLE_HEALTH = "apple.health"
    private val M = SourceMetric.entries.toSet()
    private val BODY = setOf(SourceMetric.WEIGHT, SourceMetric.BODY_FAT, SourceMetric.LEAN_MASS, SourceMetric.BMR, SourceMetric.HEIGHT)

    val KNOWN: List<SourceInfo> = listOf(
        SourceInfo("com.garmin.android.apps.connectmobile", "Garmin Connect", setOf(DeviceKind.WATCH),
            "Garmin Connect › More › Settings › Connected apps › Health Connect, then allow the data types (Android 14+, one-way).",
            setOf(SourceMetric.STEPS, SourceMetric.CALORIES, SourceMetric.EXERCISE, SourceMetric.HEART_RATE, SourceMetric.RESTING_HR,
                SourceMetric.SLEEP, SourceMetric.SPO2, SourceMetric.RESPIRATORY, SourceMetric.WEIGHT, SourceMetric.BODY_FAT, SourceMetric.HRV)),
        SourceInfo("fi.polar.polarflow", "Polar Flow", setOf(DeviceKind.WATCH, DeviceKind.CHEST_STRAP),
            "Polar Flow › Settings › General settings › Health Connect: turn on and allow workouts, heart rate, sleep and body data.",
            setOf(SourceMetric.EXERCISE, SourceMetric.HEART_RATE, SourceMetric.RESTING_HR, SourceMetric.SLEEP, SourceMetric.SPO2, SourceMetric.WEIGHT, SourceMetric.HEIGHT)),
        SourceInfo("com.whoop.android", "WHOOP", setOf(DeviceKind.SLEEP_WEARABLE, DeviceKind.BAND),
            "WHOOP › More › App settings › Integrations › Health Connect: allow exercise, calories, steps and sleep.",
            setOf(SourceMetric.EXERCISE, SourceMetric.CALORIES, SourceMetric.STEPS, SourceMetric.SLEEP)),
        SourceInfo("com.ouraring.oura", "Oura", setOf(DeviceKind.SLEEP_WEARABLE),
            "Oura › Settings › Data sharing › Health Connect: allow sleep, heart rate, HRV and activity.",
            setOf(SourceMetric.SLEEP, SourceMetric.HEART_RATE, SourceMetric.HRV, SourceMetric.RESTING_HR, SourceMetric.STEPS, SourceMetric.CALORIES, SourceMetric.EXERCISE, SourceMetric.SPO2)),
        SourceInfo("com.eufylife.smarthome", "EufyLife", setOf(DeviceKind.SCALE),
            "EufyLife › Me › Settings › Connected apps › Health Connect: allow weight, body fat, BMR and height.", BODY),
        SourceInfo("com.withings.wiscale2", "Withings", setOf(DeviceKind.SCALE, DeviceKind.WATCH),
            "Withings › Profile › Settings › Partner apps › Health Connect: allow weight, body composition, sleep and activity.",
            BODY + setOf(SourceMetric.STEPS, SourceMetric.SLEEP, SourceMetric.HEART_RATE)),
        SourceInfo("com.qingniu.renpho", "Renpho", setOf(DeviceKind.SCALE),
            "Renpho › Me › Settings › Health Connect: allow weight and body composition.", BODY),
        SourceInfo("com.huami.watch.hmwatchmanager", "Zepp (Amazfit)", setOf(DeviceKind.WATCH),
            "Zepp › Profile › Add accounts › Health Connect: allow heart rate, sleep, steps and workouts.",
            setOf(SourceMetric.STEPS, SourceMetric.HEART_RATE, SourceMetric.SLEEP, SourceMetric.EXERCISE, SourceMetric.CALORIES, SourceMetric.WEIGHT)),
        SourceInfo("com.xiaomi.hm.health", "Zepp Life", setOf(DeviceKind.BAND, DeviceKind.SCALE),
            "Zepp Life › Profile › Add accounts › Health Connect.", setOf(SourceMetric.STEPS, SourceMetric.HEART_RATE, SourceMetric.SLEEP, SourceMetric.WEIGHT)),
        SourceInfo("com.mi.health", "Mi Fitness", setOf(DeviceKind.BAND, DeviceKind.SCALE),
            "Mi Fitness › Profile › Third-party data › Health Connect: turn on sync.", setOf(SourceMetric.STEPS, SourceMetric.HEART_RATE, SourceMetric.SLEEP, SourceMetric.WEIGHT, SourceMetric.SPO2)),
        SourceInfo("com.xiaomi.wearable", "Mi Fitness", setOf(DeviceKind.BAND, DeviceKind.SCALE),
            "Mi Fitness › Profile › Third-party data › Health Connect: turn on sync.", setOf(SourceMetric.STEPS, SourceMetric.HEART_RATE, SourceMetric.SLEEP, SourceMetric.WEIGHT, SourceMetric.SPO2)),
        SourceInfo("com.sec.android.app.shealth", "Samsung Health", setOf(DeviceKind.WATCH),
            "Samsung Health › Settings › Health Connect: allow the data types you want Pulse to read.", M - setOf(SourceMetric.LEAN_MASS)),
        SourceInfo("com.fitbit.FitbitMobile", "Google Health", setOf(DeviceKind.BAND, DeviceKind.WATCH),
            "Google Health (Fitbit) › You › App settings › Health Connect: turn on and allow all.", M - BODY + setOf(SourceMetric.WEIGHT)),
        SourceInfo("com.google.android.apps.fitness", "Google Fit", setOf(DeviceKind.APP),
            "Google Fit › Profile › Settings › Sync with Health Connect."),
        SourceInfo("com.wahoofitness.fitness", "Wahoo", setOf(DeviceKind.CHEST_STRAP),
            "Wahoo app › Settings › Health Connect, or pair a Wahoo TICKR here directly as a chest strap.", setOf(SourceMetric.EXERCISE, SourceMetric.HEART_RATE)),
        SourceInfo("com.coros.coros", "COROS", setOf(DeviceKind.WATCH), "COROS › Profile › Settings › Third-party apps › Health Connect.",
            setOf(SourceMetric.EXERCISE, SourceMetric.STEPS, SourceMetric.HEART_RATE, SourceMetric.SLEEP)),
        SourceInfo("com.stt.android.suunto", "Suunto", setOf(DeviceKind.WATCH), "Suunto › Profile › Settings › Partner services › Health Connect.",
            setOf(SourceMetric.EXERCISE, SourceMetric.STEPS, SourceMetric.HEART_RATE, SourceMetric.SLEEP)),
        SourceInfo("com.urbandroid.sleep", "Sleep as Android", setOf(DeviceKind.APP), "Sleep as Android › Settings › Services › Health Connect.", setOf(SourceMetric.SLEEP)),
        SourceInfo("com.strava", "Strava", setOf(DeviceKind.APP), "Strava › Settings › Applications, services and devices › Health Connect.", setOf(SourceMetric.EXERCISE)),
        SourceInfo(SELF, "Pulse", setOf(DeviceKind.MANUAL, DeviceKind.CHEST_STRAP), "Your logs, workouts and paired chest strap."),
        SourceInfo("apple.watch", "Apple Watch (import)", setOf(DeviceKind.WATCH)),
        SourceInfo("apple.iphone", "iPhone (import)", setOf(DeviceKind.PHONE)),
        SourceInfo(APPLE_HEALTH, "Apple Health", setOf(DeviceKind.WATCH), "Imported from an iPhone Health export (Settings › Import)."),
    )

    private val byPkg = KNOWN.associateBy { it.pkg }

    /** Apple Watch can't pair with Android; shown as a hint, never as a detected source. */
    const val APPLE_WATCH_HINT = "Apple Watch can't pair with an Android phone. Bring its history over with an Apple Health export (Settings › Import)."
    const val CHEST_STRAP_HINT = "Any Bluetooth heart-rate chest strap (Polar H10 / H9 / Verity Sense, Garmin HRM, Wahoo TICKR, Coospo…) pairs directly in Pulse."

    fun isPhone(pkg: String) = pkg == "android" || pkg.startsWith("com.android.healthconnect") || pkg == "com.google.android.apps.healthdata" ||
        pkg == "com.google.android.healthconnect.controller"

    fun info(pkg: String): SourceInfo = byPkg[pkg] ?: if (isPhone(pkg)) SourceInfo(pkg, "Phone", setOf(DeviceKind.PHONE)) else
        SourceInfo(pkg, friendlyFallback(pkg), setOf(DeviceKind.UNKNOWN))

    fun name(pkg: String): String = info(pkg).name

    private fun friendlyFallback(pkg: String): String =
        if (pkg.contains('.') && !pkg.contains(' ')) pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() } else pkg

    /** Device-native rank of [kind] for [m] (5 = built for it … 1 = phone, 0 = unknown). */
    fun kindRank(m: SourceMetric, kind: DeviceKind): Int = when (m) {
        SourceMetric.SLEEP, SourceMetric.HRV, SourceMetric.RESPIRATORY, SourceMetric.SPO2, SourceMetric.RESTING_HR -> when (kind) {
            DeviceKind.SLEEP_WEARABLE -> 5; DeviceKind.WATCH, DeviceKind.BAND -> 4; DeviceKind.MANUAL -> 2; DeviceKind.APP -> 2
            DeviceKind.SCALE, DeviceKind.CHEST_STRAP -> 1; DeviceKind.PHONE -> 1; DeviceKind.UNKNOWN -> 0
        }
        // Base heart-rate stream for the day; chest straps are laid over it where they recorded ([SourceResolver.overlayHr]).
        SourceMetric.HEART_RATE -> when (kind) {
            DeviceKind.WATCH, DeviceKind.BAND, DeviceKind.SLEEP_WEARABLE -> 4; DeviceKind.CHEST_STRAP -> 3; DeviceKind.APP -> 2
            DeviceKind.MANUAL, DeviceKind.SCALE -> 1; DeviceKind.PHONE -> 1; DeviceKind.UNKNOWN -> 0
        }
        SourceMetric.STEPS, SourceMetric.CALORIES -> when (kind) {
            DeviceKind.WATCH, DeviceKind.BAND -> 4; DeviceKind.SLEEP_WEARABLE -> 3; DeviceKind.PHONE -> 2; DeviceKind.APP -> 2
            DeviceKind.MANUAL, DeviceKind.CHEST_STRAP, DeviceKind.SCALE -> 1; DeviceKind.UNKNOWN -> 0
        }
        SourceMetric.EXERCISE -> when (kind) {
            DeviceKind.MANUAL -> 5; DeviceKind.WATCH, DeviceKind.CHEST_STRAP -> 4; DeviceKind.BAND, DeviceKind.SLEEP_WEARABLE -> 3
            DeviceKind.APP -> 3; DeviceKind.PHONE -> 1; DeviceKind.SCALE -> 0; DeviceKind.UNKNOWN -> 0
        }
        SourceMetric.WEIGHT, SourceMetric.BODY_FAT, SourceMetric.LEAN_MASS, SourceMetric.BMR -> when (kind) {
            DeviceKind.SCALE -> 5; DeviceKind.MANUAL -> 3; DeviceKind.WATCH, DeviceKind.BAND, DeviceKind.APP -> 2
            DeviceKind.SLEEP_WEARABLE, DeviceKind.CHEST_STRAP, DeviceKind.PHONE -> 1; DeviceKind.UNKNOWN -> 0
        }
        SourceMetric.HEIGHT -> when (kind) {
            DeviceKind.MANUAL -> 4; DeviceKind.SCALE -> 3; DeviceKind.WATCH, DeviceKind.BAND, DeviceKind.APP -> 2
            else -> if (kind == DeviceKind.UNKNOWN) 0 else 1
        }
    }

    fun rank(m: SourceMetric, pkg: String): Int = info(pkg).kinds.maxOfOrNull { kindRank(m, it) } ?: 0

    fun isChestStrap(pkg: String) = DeviceKind.CHEST_STRAP in info(pkg).kinds &&
        // Polar Flow is also a watch app: its HR is a base stream, not a strap overlay. Pulse's own HR is the paired strap.
        (pkg == SELF || DeviceKind.WATCH !in info(pkg).kinds)

    /** Brands whose setup hint the Devices screen offers (scales, wearables, straps). */
    val SETUP_BRANDS: List<SourceInfo> get() = KNOWN.filter { it.pkg != SELF && it.pkg != APPLE_HEALTH && it.hint.isNotBlank() && it.pkg != "com.xiaomi.wearable" }
}
