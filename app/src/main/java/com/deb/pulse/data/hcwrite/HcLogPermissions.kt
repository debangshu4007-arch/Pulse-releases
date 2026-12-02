package com.deb.pulse.data.hcwrite

import android.content.Context
import androidx.activity.result.contract.ActivityResultContract
import androidx.health.connect.client.PermissionController
import com.deb.pulse.log.MetricKey

/**
 * Per-log-type Health Connect permissions (AUDIT §B: "ask per log type on first save, not up front").
 *
 * Flow for the UI (wave 2, log-ui):
 * ```
 * val ask = HcLogPermissions.toRequestOnSave(key, granted = writer.granted(), asked = prefs.asked())
 * if (ask.isNotEmpty()) { prefs.markAsked(key); launcher.launch(ask) }   // launcher from HcLogPermissions.contract()
 * // save locally regardless; then writer.writeNow(record) (or the scheduler retries later)
 * // after the result: writer.resync(HcLogPermissions.metricsUnlockedBy(before, after))
 * ```
 * The first save of a type asks once; a denial is respected (no re-prompt on every save). The user can ask again
 * from settings ([forMetric] gives the full set).
 */
object HcLogPermissions {
    /** Write permissions a metric needs (all types it can produce). Empty = local only. */
    fun writeFor(key: MetricKey): Set<String> = HcLogMapping.typesFor(key).map { it.writePermission }.toSet()

    /** Read permissions for the same types (so the import side can link Pulse's own writes and import other apps'). */
    fun readFor(key: MetricKey): Set<String> = HcLogMapping.typesFor(key).map { it.readPermission }.toSet()

    /** Everything to show on the HC permission sheet for [key]: write + read. */
    fun forMetric(key: MetricKey): Set<String> = writeFor(key) + readFor(key)

    /** Every permission v0.9 logs use (manifest and Play health-apps declaration must list each). */
    val ALL: Set<String> = HcType.entries.flatMap { listOf(it.writePermission, it.readPermission) }.toSet()

    /**
     * What to request on a save of [key]: nothing if local-only, if every write permission is already [granted], or
     * if this metric was already [asked] once (respect a denial). Otherwise the not-yet-granted part of [forMetric].
     */
    fun toRequestOnSave(key: MetricKey, granted: Set<String>, asked: Set<MetricKey>): Set<String> {
        val write = writeFor(key)
        if (write.isEmpty() || granted.containsAll(write) || key in asked) return emptySet()
        return forMetric(key) - granted
    }

    /** Whether the primary record type of [key] may be written (secondary types are checked per spec by the writer). */
    fun canWrite(key: MetricKey, granted: Set<String>): Boolean =
        HcLogMapping.typesFor(key).firstOrNull()?.let { it.writePermission in granted } ?: false

    /** Metrics that gained a write permission between [before] and [after]: their rows should be re-written. */
    fun metricsUnlockedBy(before: Set<String>, after: Set<String>): Set<MetricKey> {
        val gained = after - before
        return MetricKey.entries.filter { k -> writeFor(k).any { it in gained } }.toSet()
    }

    /** Activity-result contract for the HC permission sheet (the provider Pulse reads from). */
    fun contract(): ActivityResultContract<Set<String>, Set<String>> =
        PermissionController.createRequestPermissionResultContract()
}

/** Remembers which metrics were already asked about (own small prefs file, so no shared DataStore is touched). */
class HcLogPermissionPrefs(ctx: Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("pulse_hc_log_perms", Context.MODE_PRIVATE)

    fun asked(): Set<MetricKey> = sp.getStringSet(KEY, emptySet()).orEmpty().mapNotNull { MetricKey.parse(it) }.toSet()

    fun markAsked(key: MetricKey) {
        sp.edit().putStringSet(KEY, asked().map { it.name }.toSet() + key.name).apply()
    }

    /** Cleared by delete-all, so a fresh start asks again. */
    fun clear() { sp.edit().remove(KEY).apply() }

    private companion object { const val KEY = "asked" }
}
