package com.deb.pulse.log

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

class LogCodecException(msg: String, cause: Throwable? = null) : Exception(msg, cause)

/**
 * JSON codec for log payloads and whole records (org.json only, like `RawCodec`, so it is JVM-tested and identical on
 * Android). Payload JSON = `{"payloadVersion":1,"type":"WEIGHT", …fields…, "supersedes"?}`; nulls are omitted.
 *
 * Compatibility rules: unknown fields are ignored; a missing optional field decodes to null; an unknown enum value
 * decodes to its UNKNOWN/default; a newer `payloadVersion` is still read best-effort (known fields only); a missing
 * `payloadVersion` is version 1. A missing required field or a type mismatch throws [LogCodecException].
 */
object LogCodec {
    const val PAYLOAD_VERSION = 1

    // ---- helpers -------------------------------------------------------------------------------------------------
    private fun JSONObject.putOpt2(k: String, v: Any?): JSONObject = if (v == null) this else put(k, v)
    private fun JSONObject.d(k: String): Double? = if (has(k) && !isNull(k)) getDouble(k) else null
    private fun JSONObject.i(k: String): Int? = if (has(k) && !isNull(k)) getDouble(k).toInt() else null
    private fun JSONObject.l(k: String): Long? = if (has(k) && !isNull(k)) getLong(k) else null
    private fun JSONObject.s(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null
    private fun JSONObject.b(k: String): Boolean? = if (has(k) && !isNull(k)) getBoolean(k) else null
    private fun JSONObject.req(k: String): Nothing = throw LogCodecException("missing field '$k'")
    private fun JSONObject.strList(k: String): List<String> = optJSONArray(k)?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
    private inline fun <reified E : Enum<E>> parseEnum(s: String?, default: E): E = enumValues<E>().firstOrNull { it.name == s } ?: default
    private inline fun <reified E : Enum<E>> parseEnumOrNull(s: String?): E? = s?.let { v -> enumValues<E>().firstOrNull { it.name == v } }
    private fun strArray(l: Collection<String>) = JSONArray().apply { l.forEach { put(it) } }

    private inline fun <T> guard(what: String, f: () -> T): T = try { f() } catch (e: LogCodecException) { throw e }
        catch (e: JSONException) { throw LogCodecException("bad $what: ${e.message}", e) }
        catch (e: IllegalArgumentException) { throw LogCodecException("bad $what: ${e.message}", e) }

    // ---- payloads ------------------------------------------------------------------------------------------------
    private fun item(i: MealItem) = JSONObject().put("name", i.name).putOpt2("portion", i.portion).putOpt2("grams", i.grams)
        .putOpt2("kcal", i.kcal).putOpt2("proteinG", i.proteinG).putOpt2("carbsG", i.carbsG).putOpt2("fatG", i.fatG)
        .putOpt2("fiberG", i.fiberG).putOpt2("sugarG", i.sugarG).putOpt2("sodiumMg", i.sodiumMg).putOpt2("confidence", i.confidence)

    private fun item(o: JSONObject) = MealItem(
        o.s("name") ?: o.req("name"), o.s("portion"), o.d("grams"), o.d("kcal"), o.d("proteinG"), o.d("carbsG"), o.d("fatG"),
        o.d("fiberG"), o.d("sugarG"), o.d("sodiumMg"), o.d("confidence"),
    )

    private fun totals(t: MealTotals) = JSONObject().putOpt2("kcal", t.kcal).putOpt2("proteinG", t.proteinG).putOpt2("carbsG", t.carbsG)
        .putOpt2("fatG", t.fatG).putOpt2("fiberG", t.fiberG).putOpt2("sugarG", t.sugarG).putOpt2("sodiumMg", t.sodiumMg)

    private fun totals(o: JSONObject) = MealTotals(o.d("kcal"), o.d("proteinG"), o.d("carbsG"), o.d("fatG"), o.d("fiberG"), o.d("sugarG"), o.d("sodiumMg"))

    fun payloadToJson(p: LogPayload, supersedes: String? = null): JSONObject = guard("payload ${p.key}") {
        val o = JSONObject().put("payloadVersion", PAYLOAD_VERSION).put("type", p.key.name)
        when (p) {
            is Meal -> o.put("mealType", p.mealType.name).put("items", JSONArray().apply { p.items.forEach { put(item(it)) } })
                .putOpt2("totals", p.totals?.let(::totals)).putOpt2("caffeineMg", p.caffeineMg)
                .putOpt2("aiModel", p.aiModel).putOpt2("aiRaw", p.aiRaw)
            is Water -> o.put("ml", p.ml).putOpt2("beverage", p.beverage)
            is Weight -> o.put("kg", p.kg).putOpt2("bodyFatPct", p.bodyFatPct).putOpt2("leanKg", p.leanKg).putOpt2("waterPct", p.waterPct)
            is Height -> o.put("cm", p.cm)
            is BodyFat -> o.put("pct", p.pct)
            is Bp -> o.put("sys", p.sys).put("dia", p.dia).putOpt2("pulse", p.pulse).putOpt2("arm", p.arm?.name).putOpt2("position", p.position?.name)
            is Ecg -> o.putOpt2("device", p.device).putOpt2("vendorResult", p.vendorResult).putOpt2("avgHr", p.avgHr)
                .put("attachmentIds", strArray(p.attachmentIds))
            is Supplement -> o.put("name", p.name).put("category", p.category.name).putOpt2("dose", p.dose).putOpt2("unit", p.unit)
                .put("status", p.status.name).putOpt2("scheduleId", p.scheduleId)
            is CheckIn -> o.putOpt2("energy", p.energy).putOpt2("stress", p.stress).putOpt2("soreness", p.soreness)
                .putOpt2("illness", p.illness).putOpt2("alcoholUnits", p.alcoholUnits).putOpt2("caffeineMg", p.caffeineMg)
                .put("tags", strArray(p.tags))
            is Mindfulness -> o.put("mode", p.mode.name).put("minutes", p.minutes).put("completed", p.completed)
        }
        o.putOpt2("supersedes", supersedes)
    }

    /** Payload JSON string for `metric_records.payload`. */
    fun encodePayload(p: LogPayload, supersedes: String? = null): String = payloadToJson(p, supersedes).toString()

    /** Decoded payload + the `supersedes` id it carries. */
    data class Decoded(val payload: LogPayload, val supersedes: String?, val payloadVersion: Int)

    fun payloadFromJson(o: JSONObject, expected: MetricKey? = null): Decoded = guard("payload") {
        val type = MetricKey.parse(o.s("type")) ?: expected ?: throw LogCodecException("unknown payload type '${o.s("type")}'")
        if (expected != null && type != expected) throw LogCodecException("payload type $type, expected $expected")
        val p: LogPayload = when (type) {
            MetricKey.MEAL -> Meal(
                parseEnum(o.s("mealType"), MealType.UNKNOWN),
                o.optJSONArray("items")?.let { a -> (0 until a.length()).map { item(a.getJSONObject(it)) } } ?: emptyList(),
                o.optJSONObject("totals")?.let(::totals), o.d("caffeineMg"), o.s("aiModel"), o.s("aiRaw"),
            )
            MetricKey.WATER -> Water(o.d("ml") ?: o.req("ml"), o.s("beverage"))
            MetricKey.WEIGHT -> Weight(o.d("kg") ?: o.req("kg"), o.d("bodyFatPct"), o.d("leanKg"), o.d("waterPct"))
            MetricKey.HEIGHT -> Height(o.d("cm") ?: o.req("cm"))
            MetricKey.BODY_FAT -> BodyFat(o.d("pct") ?: o.req("pct"))
            MetricKey.BP -> Bp(o.i("sys") ?: o.req("sys"), o.i("dia") ?: o.req("dia"), o.i("pulse"),
                parseEnumOrNull<BpLocation>(o.s("arm")) ?: o.s("arm")?.let { BpLocation.UNKNOWN },
                parseEnumOrNull<BodyPosition>(o.s("position")) ?: o.s("position")?.let { BodyPosition.UNKNOWN })
            MetricKey.ECG -> Ecg(o.s("device"), o.s("vendorResult"), o.i("avgHr"), o.strList("attachmentIds"))
            MetricKey.SUPPLEMENT -> Supplement(
                o.s("name") ?: o.req("name"), parseEnum(o.s("category"), SupplementCategory.SUPPLEMENT), o.d("dose"), o.s("unit"),
                parseEnum(o.s("status"), DoseStatus.TAKEN), o.s("scheduleId"),
            )
            MetricKey.CHECKIN -> CheckIn(o.i("energy"), o.i("stress"), o.i("soreness"), o.b("illness"), o.d("alcoholUnits"),
                o.d("caffeineMg"), o.strList("tags"))
            MetricKey.MINDFULNESS -> Mindfulness(parseEnum(o.s("mode"), MeditationMode.OPEN_TIMER), o.d("minutes") ?: o.req("minutes"),
                o.b("completed") ?: true)
        }
        Decoded(p, o.s("supersedes"), o.i("payloadVersion") ?: 1)
    }

    fun decodePayload(json: String, expected: MetricKey? = null): Decoded = guard("payload JSON") { payloadFromJson(JSONObject(json), expected) }

    // ---- whole records (export / backup) -------------------------------------------------------------------------
    fun recordToJson(r: LogRecord): JSONObject = guard("record ${r.id}") {
        JSONObject().put("id", r.id).put("metricKey", r.metricKey.name).put("ts", r.ts).putOpt2("endTs", r.endTs)
            .putOpt2("zoneOffsetSec", r.zoneOffsetSec).putOpt2("value", r.value).putOpt2("unit", r.unit)
            .put("payload", payloadToJson(r.payload, r.supersedes)).put("sourceType", r.sourceType.name)
            .putOpt2("sourceRef", r.sourceRef).putOpt2("sourceName", r.sourceName).putOpt2("hcClientId", r.hcClientId)
            .putOpt2("hcSyncedVersion", r.hcSyncedVersion).putOpt2("confidence", r.confidence).putOpt2("notes", r.notes)
            .put("createdAt", r.createdAt).put("updatedAt", r.updatedAt).putOpt2("deletedAt", r.deletedAt)
    }

    fun recordFromJson(o: JSONObject): LogRecord = guard("record") {
        val key = MetricKey.parse(o.s("metricKey")) ?: throw LogCodecException("unknown metricKey '${o.s("metricKey")}'")
        val dec = o.optJSONObject("payload")?.let { payloadFromJson(it, key) }
            ?: o.s("payload")?.let { decodePayload(it, key) } ?: o.req("payload")
        LogRecord(
            id = o.s("id") ?: o.req("id"), metricKey = key, ts = o.l("ts") ?: o.req("ts"), endTs = o.l("endTs"),
            zoneOffsetSec = o.i("zoneOffsetSec"), value = o.d("value"), unit = o.s("unit"), payload = dec.payload,
            sourceType = SourceType.parse(o.s("sourceType")) ?: throw LogCodecException("unknown sourceType '${o.s("sourceType")}'"),
            sourceRef = o.s("sourceRef"), sourceName = o.s("sourceName"), hcClientId = o.s("hcClientId"),
            hcSyncedVersion = o.l("hcSyncedVersion"), confidence = o.d("confidence"), notes = o.s("notes"),
            createdAt = o.l("createdAt") ?: o.req("createdAt"), updatedAt = o.l("updatedAt") ?: o.req("updatedAt"),
            deletedAt = o.l("deletedAt"), supersedes = dec.supersedes,
        )
    }

    fun encodeRecord(r: LogRecord): String = recordToJson(r).toString()
    fun decodeRecord(json: String): LogRecord = guard("record JSON") { recordFromJson(JSONObject(json)) }

    // ---- supplement schedules ------------------------------------------------------------------------------------
    fun scheduleToJson(s: SupplementSchedule): JSONObject = guard("schedule ${s.id}") {
        JSONObject().put("payloadVersion", PAYLOAD_VERSION).put("id", s.id).put("name", s.name).put("category", s.category.name)
            .putOpt2("dose", s.dose).putOpt2("unit", s.unit).put("times", strArray(s.times))
            .put("daysOfWeek", JSONArray().apply { s.daysOfWeek.sorted().forEach { put(it) } }).put("active", s.active)
            .putOpt2("startDate", s.startDate).putOpt2("endDate", s.endDate)
    }

    fun scheduleFromJson(o: JSONObject): SupplementSchedule = guard("schedule") {
        SupplementSchedule(
            o.s("id") ?: o.req("id"), o.s("name") ?: o.req("name"), parseEnum(o.s("category"), SupplementCategory.SUPPLEMENT),
            o.d("dose"), o.s("unit"), o.strList("times"),
            o.optJSONArray("daysOfWeek")?.let { a -> (0 until a.length()).map { a.getInt(it) }.toSet() } ?: emptySet(),
            o.b("active") ?: true, o.s("startDate"), o.s("endDate"),
        )
    }

    fun encodeSchedule(s: SupplementSchedule) = scheduleToJson(s).toString()
    fun decodeSchedule(json: String) = guard("schedule JSON") { scheduleFromJson(JSONObject(json)) }
}
