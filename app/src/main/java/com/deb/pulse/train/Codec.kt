package com.deb.pulse.train

import org.json.JSONArray
import org.json.JSONObject

/** Kinds of synced documents. Room stores every one as a row (kind, id, updatedAt, deleted, json). */
enum class DocKind {
    EXERCISE, FOLDER, ROUTINE, WORKOUT, PROFILE,
    /** v1.2: per-exercise preferences (pinned exercise note, keypad weight step), id = exercise id. */
    EXPREF,
    /** v1.2: one tagged injury per body area, id = [BodyArea] name; healed = tombstone. */
    INJURY;

    companion object {
        /** Unknown kinds (a backup or cloud doc from a newer Pulse) are skipped instead of failing the whole import. */
        fun parse(s: String?): DocKind? = entries.firstOrNull { it.name == s }
    }
}

/** The unit of storage, backup and sync. [json] is the entity encoded with [TrainCodec]. */
data class Doc(val kind: DocKind, val id: String, val updatedAt: Long, val deleted: Boolean, val json: String, val sortKey: Long = 0) {
    val key get() = "${kind.name}/$id"
}

data class Profile(
    val name: String = "",
    val age: Int = 28,
    val sex: String = "MALE",
    val bodyweightKg: Double? = null,
    val updatedAt: Long = 0,
)

/** Hand-rolled JSON (no serialization plugin, same as the score cache). Unknown fields are ignored. */
object TrainCodec {
    private fun JSONObject.putN(k: String, v: Any?): JSONObject = put(k, v ?: JSONObject.NULL)
    private fun JSONObject.d(k: String): Double? = if (has(k) && !isNull(k)) getDouble(k) else null
    private fun JSONObject.i(k: String): Int? = if (has(k) && !isNull(k)) getInt(k) else null
    private fun JSONObject.l(k: String): Long? = if (has(k) && !isNull(k)) getLong(k) else null
    private fun JSONObject.s(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null
    private fun <T> JSONArray?.list(f: (JSONObject) -> T): List<T> = if (this == null) emptyList() else (0 until length()).map { f(getJSONObject(it)) }
    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }
    private fun kind(s: String?) = runCatching { SetKind.valueOf(s ?: "NORMAL") }.getOrDefault(SetKind.NORMAL)

    fun exercise(e: Exercise): JSONObject = JSONObject().apply {
        put("id", e.id); put("name", e.name); put("primary", e.primary); put("secondary", JSONArray(e.secondary))
        put("equipment", e.equipment); put("type", e.type.name); put("custom", e.custom)
    }

    fun exercise(o: JSONObject, updatedAt: Long = 0, deleted: Boolean = false) = Exercise(
        o.getString("id"), o.getString("name"), o.optString("primary", "Other"), o.optJSONArray("secondary").strings(),
        o.optString("equipment", "Other"), runCatching { ExerciseType.valueOf(o.getString("type")) }.getOrDefault(ExerciseType.WEIGHT_REPS),
        o.optBoolean("custom", false), updatedAt, deleted,
    )

    private fun planned(p: PlannedSet) = JSONObject().apply { put("k", p.kind.name); putN("kg", p.kg); putN("r", p.reps); putN("s", p.sec); putN("km", p.km) }
    private fun planned(o: JSONObject) = PlannedSet(kind(o.s("k")), o.d("kg"), o.i("r"), o.i("s"), o.d("km"))

    private fun logged(p: LoggedSet) = JSONObject().apply {
        put("k", p.kind.name); putN("kg", p.kg); putN("r", p.reps); putN("s", p.sec); putN("km", p.km); putN("rpe", p.rpe)
        put("done", p.done); putN("at", p.doneAt); if (p.entered) put("en", true)
    }
    private fun logged(o: JSONObject) = LoggedSet(kind(o.s("k")), o.d("kg"), o.i("r"), o.i("s"), o.d("km"), o.d("rpe"), o.optBoolean("done"), o.l("at"), o.optBoolean("en"))

    fun routine(r: Routine): JSONObject = JSONObject().apply {
        put("id", r.id); put("name", r.name); putN("folder", r.folderId); put("notes", r.notes); put("order", r.order)
        put("ex", JSONArray().apply {
            r.exercises.forEach { e ->
                put(JSONObject().apply {
                    put("uid", e.uid); put("ex", e.exerciseId); put("rest", e.restSec); putN("ss", e.supersetId); put("note", e.note)
                    put("sets", JSONArray().apply { e.sets.forEach { put(planned(it)) } })
                })
            }
        })
    }

    fun routine(o: JSONObject, updatedAt: Long = 0, deleted: Boolean = false) = Routine(
        o.getString("id"), o.optString("name"), o.s("folder"),
        o.optJSONArray("ex").list { e ->
            RoutineExercise(e.getString("uid"), e.getString("ex"), e.optJSONArray("sets").list(::planned), e.optInt("rest", 90), e.s("ss"), e.optString("note"))
        },
        o.optString("notes"), o.optInt("order"), updatedAt, deleted,
    )

    fun folder(f: Folder): JSONObject = JSONObject().apply { put("id", f.id); put("name", f.name); put("order", f.order) }
    fun folder(o: JSONObject, updatedAt: Long = 0, deleted: Boolean = false) = Folder(o.getString("id"), o.optString("name"), o.optInt("order"), updatedAt, deleted)

    fun workout(w: Workout): JSONObject = JSONObject().apply {
        put("id", w.id); put("name", w.name); putN("routine", w.routineId); put("start", w.startedAt); putN("end", w.endedAt)
        put("notes", w.notes); putN("bw", w.bodyweightKg); putN("strain", w.strain); putN("avgHr", w.avgHr); putN("maxHr", w.maxHr)
        putN("hrCov", w.hrCoverageMin); put("hc", w.hcWritten)
        put("ex", JSONArray().apply {
            w.exercises.forEach { e ->
                put(JSONObject().apply {
                    put("uid", e.uid); put("ex", e.exerciseId); put("rest", e.restSec); putN("ss", e.supersetId); put("note", e.note)
                    if (e.slot != null) put("slot", e.slot)
                    put("sets", JSONArray().apply { e.sets.forEach { put(logged(it)) } })
                })
            }
        })
    }

    fun workout(o: JSONObject, updatedAt: Long = 0, deleted: Boolean = false) = Workout(
        id = o.getString("id"), name = o.optString("name", "Workout"), routineId = o.s("routine"), startedAt = o.getLong("start"), endedAt = o.l("end"),
        exercises = o.optJSONArray("ex").list { e ->
            WorkoutExercise(e.getString("uid"), e.getString("ex"), e.optJSONArray("sets").list(::logged), e.optInt("rest", 90), e.s("ss"), e.optString("note"), e.s("slot"))
        },
        notes = o.optString("notes"), bodyweightKg = o.d("bw"), strain = o.d("strain"), avgHr = o.d("avgHr"), maxHr = o.d("maxHr"),
        hrCoverageMin = o.d("hrCov"), hcWritten = o.optBoolean("hc"), updatedAt = updatedAt, deleted = deleted,
    )

    fun profile(p: Profile): JSONObject = JSONObject().apply { put("name", p.name); put("age", p.age); put("sex", p.sex); putN("bw", p.bodyweightKg) }
    fun profile(o: JSONObject, updatedAt: Long = 0) = Profile(o.optString("name"), o.optInt("age", 28), o.optString("sex", "MALE"), o.d("bw"), updatedAt)

    // ---- docs
    fun doc(e: Exercise) = Doc(DocKind.EXERCISE, e.id, e.updatedAt, e.deleted, exercise(e).toString())
    fun doc(f: Folder) = Doc(DocKind.FOLDER, f.id, f.updatedAt, f.deleted, folder(f).toString(), f.order.toLong())
    fun doc(r: Routine) = Doc(DocKind.ROUTINE, r.id, r.updatedAt, r.deleted, routine(r).toString(), r.order.toLong())
    fun doc(w: Workout) = Doc(DocKind.WORKOUT, w.id, w.updatedAt, w.deleted, workout(w).toString(), w.startedAt)
    fun doc(p: Profile) = Doc(DocKind.PROFILE, "me", p.updatedAt, false, profile(p).toString())

    // ---- backup file
    const val FORMAT = "pulse-backup"
    const val VERSION = 1

    fun backup(docs: List<Doc>, exportedAt: Long): String = JSONObject().apply {
        put("format", FORMAT); put("version", VERSION); put("exportedAt", exportedAt)
        put("docs", JSONArray().apply {
            docs.forEach { d ->
                put(JSONObject().apply {
                    put("kind", d.kind.name); put("id", d.id); put("updatedAt", d.updatedAt); put("deleted", d.deleted); put("data", JSONObject(d.json))
                })
            }
        })
    }.toString(2)

    /** Parses a backup file; throws IllegalArgumentException when it is not a Pulse backup. */
    fun parseBackup(text: String): List<Doc> {
        val o = JSONObject(text)
        require(o.optString("format") == FORMAT) { "Not a Pulse backup file" }
        return o.optJSONArray("docs").list { it }.mapNotNull { d ->
            val kind = DocKind.parse(d.optString("kind")) ?: return@mapNotNull null
            val data = d.getJSONObject("data")
            val upd = d.getLong("updatedAt")
            val sort = when (kind) {
                DocKind.WORKOUT -> data.optLong("start")
                DocKind.ROUTINE, DocKind.FOLDER -> data.optLong("order")
                else -> 0L
            }
            Doc(kind, d.getString("id"), upd, d.optBoolean("deleted"), data.toString(), sort)
        }
    }
}

/** Last-write-wins merge by [Doc.updatedAt]. Tombstones (deleted = true) merge like any other write. */
object SyncMerge {
    data class Plan(val toLocal: List<Doc>, val toRemote: List<Doc>)

    fun merge(local: List<Doc>, remote: List<Doc>): Plan {
        val l = local.associateBy { it.key }
        val r = remote.associateBy { it.key }
        val toLocal = mutableListOf<Doc>()
        val toRemote = mutableListOf<Doc>()
        for (k in l.keys + r.keys) {
            val a = l[k]; val b = r[k]
            when {
                a != null && b == null -> toRemote += a
                a == null && b != null -> toLocal += b
                a != null && b != null -> when {
                    b.updatedAt > a.updatedAt -> toLocal += b
                    a.updatedAt > b.updatedAt -> toRemote += a
                    else -> Unit // same version on both sides
                }
            }
        }
        return Plan(toLocal, toRemote)
    }
}
