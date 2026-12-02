package com.deb.pulse.sources

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.HeightRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.WeightRecord
import com.deb.pulse.score.Timed

/**
 * v1.1 body composition read from Health Connect (smart scales: EufyLife, Withings, Renpho, Mi Fitness, Garmin Index…),
 * each list resolved to one origin per day. null = permission not granted or the read failed.
 */
data class BodyComp(
    val weightKg: List<Timed>? = null,
    val bodyFatPct: List<Timed>? = null,
    val leanKg: List<Timed>? = null,
    val bmrKcal: List<Timed>? = null,
    val heightM: List<Timed>? = null,
) {
    val latestWeight: Timed? get() = weightKg?.maxByOrNull { it.time }
    val latestBodyFat: Timed? get() = bodyFatPct?.maxByOrNull { it.time }
    val latestLean: Timed? get() = leanKg?.maxByOrNull { it.time }
    val latestBmr: Timed? get() = bmrKcal?.maxByOrNull { it.time }
    val latestHeight: Timed? get() = heightM?.maxByOrNull { it.time }
}

object BodyCompReader {
    /** Optional reads (asked with the rest; none is needed for a score). BMR is new in v1.1 (manifest READ_BASAL_METABOLIC_RATE). */
    val READ_PERMISSIONS: Set<String> = setOf(
        HealthPermission.getReadPermission(WeightRecord::class),
        HealthPermission.getReadPermission(BodyFatRecord::class),
        HealthPermission.getReadPermission(LeanBodyMassRecord::class),
        HealthPermission.getReadPermission(BasalMetabolicRateRecord::class),
        HealthPermission.getReadPermission(HeightRecord::class),
    )
}

/** Latest body composition reading per metric, as Devices & sources and BMI show it (pure codec + prefs). */
data class BodyLatest(val metric: SourceMetric, val value: Double, val at: Long)

object BodyCompCache {
    private const val PREFS = "pulse_bodycomp"
    private val _state = kotlinx.coroutines.flow.MutableStateFlow<List<BodyLatest>>(emptyList())
    val state: kotlinx.coroutines.flow.StateFlow<List<BodyLatest>> = _state
    @Volatile private var loaded = false

    fun of(b: BodyComp): List<BodyLatest> = listOfNotNull(
        b.latestWeight?.let { BodyLatest(SourceMetric.WEIGHT, it.value, it.time.toEpochMilli()) },
        b.latestBodyFat?.let { BodyLatest(SourceMetric.BODY_FAT, it.value, it.time.toEpochMilli()) },
        b.latestLean?.let { BodyLatest(SourceMetric.LEAN_MASS, it.value, it.time.toEpochMilli()) },
        b.latestBmr?.let { BodyLatest(SourceMetric.BMR, it.value, it.time.toEpochMilli()) },
        b.latestHeight?.let { BodyLatest(SourceMetric.HEIGHT, it.value, it.time.toEpochMilli()) },
    )

    fun encode(l: List<BodyLatest>): String = org.json.JSONArray().apply { l.forEach { put(org.json.JSONArray().put(it.metric.name).put(it.value).put(it.at)) } }.toString()
    fun decode(s: String?): List<BodyLatest> = runCatching {
        val a = org.json.JSONArray(s!!)
        (0 until a.length()).mapNotNull { i -> a.getJSONArray(i).let { x -> SourceMetric.parse(x.getString(0))?.let { BodyLatest(it, x.getDouble(1), x.getLong(2)) } } }
    }.getOrDefault(emptyList())

    /** Newer readings replace older ones per metric. */
    fun merge(old: List<BodyLatest>, new: List<BodyLatest>): List<BodyLatest> =
        (old + new).groupBy { it.metric }.map { (_, v) -> v.maxBy { it.at } }.sortedBy { it.metric.ordinal }

    fun init(ctx: android.content.Context): BodyCompCache {
        if (!loaded) { _state.value = decode(ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString("latest", null)); loaded = true }
        return this
    }

    fun save(ctx: android.content.Context, b: BodyComp) {
        init(ctx)
        val m = merge(_state.value, of(b))
        _state.value = m
        ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putString("latest", encode(m)).apply()
    }
}
