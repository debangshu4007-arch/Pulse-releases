package com.deb.pulse.train

import kotlin.math.abs

/**
 * v1.1 Activities: workouts recorded by another app (the watch via Google Health / Fitbit, Garmin, Samsung Health…)
 * and read from Health Connect or the stored day timelines. They show in History next to Pulse's own workouts and
 * can be renamed, given another sport, or hidden. Pure Kotlin (tested in ImportedTest).
 *
 * Identity: a session is keyed by its start minute ("imp_<epochMinute>"). The same session can reach Pulse twice
 * (a Health Connect read and the Google Health cloud timeline) with start times a few seconds apart, so matching
 * and edits use a ±[NEAR_MIN] minute window, which also keeps an edit attached after a re-sync.
 */
data class ImportedSession(
    val key: String,
    /** Title as shown (source title, or the sport name when the source had none / the user renamed it). */
    val title: String,
    val start: Long,
    val end: Long,
    /** Friendly source app ("Fitbit", "Google Health"). */
    val source: String,
    /** Health Connect EXERCISE_TYPE_* when known. */
    val hcType: Int? = null,
    val avgHr: Double? = null,
    val maxHr: Double? = null,
    val strain: Double? = null,
    val kcal: Double? = null,
    /** Catalog activity id: the user's pick, else matched from the title. */
    val sportId: String? = null,
    /** The user changed the name or sport in Pulse. */
    val edited: Boolean = false,
    /** Health Connect clientRecordId (only used to recognise Pulse's own sessions). */
    val clientId: String? = null,
    /** v1.3: distance when the source gave one (Apple Health workouts). */
    val km: Double? = null,
) {
    val durationMs: Long get() = (end - start).coerceAtLeast(0)
    val minute: Long get() = start / 60_000
}

/** A local edit of an imported session; survives re-sync because it is matched by start minute. */
data class SessionEdit(
    val key: String,
    val name: String? = null,
    val sportId: String? = null,
    val hidden: Boolean = false,
    val updatedAt: Long = 0,
)

/** Heart rate / strain Pulse worked out itself for an imported session (no strain from the source). */
data class SessionHr(val strain: Double?, val avgHr: Double?, val maxHr: Double?)

object Imported {
    const val NEAR_MIN = 2L
    private const val SELF_PKG = "com.deb.pulse"

    fun keyOf(startMs: Long) = "imp_" + (startMs / 60_000)
    fun minuteOf(key: String): Long? = key.removePrefix("imp_").toLongOrNull()

    /** Pulse wrote this session itself (it is already a Pulse workout). */
    fun isPulse(source: String, clientId: String?): Boolean =
        clientId?.startsWith("pulse-") == true || source.equals("Pulse", true) || source == SELF_PKG || source.contains("demo", true)

    private fun near(a: Long, b: Long, minutes: Long = NEAR_MIN) = abs(a - b) <= minutes * 60_000

    /** The same physical session: starts within 2 min and the two spans overlap. */
    fun same(a: ImportedSession, b: ImportedSession) = near(a.start, b.start) && a.start < b.end && b.start < a.end

    private fun generic(t: String) = t.isBlank() || t.equals("Workout", true) || t.equals("Exercise", true)

    private fun mergeTwo(a: ImportedSession, b: ImportedSession): ImportedSession = a.copy(
        title = if (generic(a.title) && !generic(b.title)) b.title else a.title,
        hcType = a.hcType ?: b.hcType,
        avgHr = a.avgHr ?: b.avgHr, maxHr = a.maxHr ?: b.maxHr, strain = a.strain ?: b.strain, kcal = a.kcal ?: b.kcal,
        end = maxOf(a.end, b.end),
        source = if (a.source.isBlank()) b.source else a.source,
        clientId = a.clientId ?: b.clientId,
        km = a.km ?: b.km,
    )

    /** A Pulse workout covers this session (Pulse wrote it to Health Connect and a source copied it back). */
    fun coveredByPulse(s: ImportedSession, pulse: List<Workout>): Boolean = pulse.any { w ->
        !w.deleted && w.endedAt != null && near(w.startedAt, s.start) && near(w.endedAt, s.end, 3)
    }

    fun editFor(s: ImportedSession, edits: Collection<SessionEdit>): SessionEdit? =
        edits.filter { e -> minuteOf(e.key)?.let { abs(it - s.minute) <= NEAR_MIN } == true }.maxByOrNull { it.updatedAt }

    /**
     * Everything to show: [sources] in priority order (Health Connect read first, then timelines), Pulse's own
     * sessions dropped, duplicates merged, user edits applied, hidden ones removed (unless [includeHidden]).
     * Newest first.
     */
    fun merge(
        sources: List<List<ImportedSession>>, pulse: List<Workout>, edits: Collection<SessionEdit>,
        hr: Map<String, SessionHr> = emptyMap(), includeHidden: Boolean = false,
    ): List<ImportedSession> {
        val out = mutableListOf<ImportedSession>()
        sources.flatten().filter { !isPulse(it.source, it.clientId) && it.end > it.start }.forEach { s ->
            val i = out.indexOfFirst { same(it, s) }
            if (i >= 0) out[i] = mergeTwo(out[i], s) else out += s
        }
        return out.filter { !coveredByPulse(it, pulse) }.mapNotNull { s ->
            val e = editFor(s, edits)
            if (e?.hidden == true && !includeHidden) return@mapNotNull null
            val own = hr[s.key] ?: hr.entries.firstOrNull { (k, _) -> minuteOf(k)?.let { abs(it - s.minute) <= NEAR_MIN } == true }?.value
            val sport = e?.sportId ?: s.sportId ?: Activities.match(s.title)?.id
            val title = e?.name?.takeIf { it.isNotBlank() } ?: if (e?.sportId != null) Activities.byId[e.sportId]?.name ?: s.title else s.title
            s.copy(
                title = title, sportId = sport, edited = e != null && (e.name != null || e.sportId != null),
                strain = s.strain ?: own?.strain, avgHr = s.avgHr ?: own?.avgHr, maxHr = s.maxHr ?: own?.maxHr,
            )
        }.sortedByDescending { it.start }
    }

    /** Stored day timelines → sessions (title, span, source, avg HR, strain). */
    fun fromTimelines(timelines: Collection<com.deb.pulse.score.DayTimeline>): List<ImportedSession> =
        timelines.flatMap { it.activities }.map { a ->
            val st = a.info.start.toEpochMilli()
            ImportedSession(keyOf(st), a.info.name, st, a.info.end.toEpochMilli(), a.info.source,
                avgHr = a.avgHr ?: a.info.avgHr, maxHr = a.maxHr, strain = a.strain, kcal = a.info.kcal)
        }

    /** Applies a new edit on top of the existing ones (one edit per session; fields not given are kept). */
    fun upsert(edits: List<SessionEdit>, s: ImportedSession, now: Long, name: String? = null, sportId: String? = null, hidden: Boolean? = null): List<SessionEdit> {
        val old = editFor(s, edits)
        val e = (old ?: SessionEdit(s.key)).let { o ->
            o.copy(name = name ?: o.name, sportId = sportId ?: o.sportId, hidden = hidden ?: o.hidden, updatedAt = now)
        }
        return edits.filter { it !== old } + e
    }

    /**
     * Changes the sport. A name the user typed earlier is kept, unless it was just the old sport's name (then the
     * title follows the new sport).
     */
    fun withSport(edits: List<SessionEdit>, s: ImportedSession, sportId: String, now: Long): List<SessionEdit> {
        val old = editFor(s, edits)
        val oldSportName = (old?.sportId ?: s.sportId)?.let { Activities.byId[it]?.name }
        val keepName = old?.name?.takeIf { it.isNotBlank() && it != oldSportName }
        val e = (old ?: SessionEdit(s.key)).copy(sportId = sportId, name = keepName, updatedAt = now)
        return edits.filter { it !== old } + e
    }

    /** Health Connect type for a sport pick (OTHER_WORKOUT for a sport HC has no type for). */
    fun hcTypeOf(s: ImportedSession): Int? = s.sportId?.let { Activities.hcTypeOf(it) } ?: s.hcType
}

/** v1.1: a timed / sport session (no sets × reps): History, detail and the live header hide "Volume 0 kg". */
object TimedWorkout {
    fun isTimedExercise(id: String, type: ExerciseType): Boolean = Activities.hcTypeOf(id) != null || type.usesTime

    fun isTimed(w: Workout, typeOf: (String) -> ExerciseType): Boolean =
        w.exercises.isNotEmpty() && w.exercises.all { isTimedExercise(it.exerciseId, typeOf(it.exerciseId)) }

    /** Total km of the completed sets, null when none. */
    fun distanceKm(w: Workout): Double? =
        w.exercises.flatMap { it.sets }.filter { it.done }.mapNotNull { it.km }.takeIf { it.isNotEmpty() }?.sum()

    /**
     * v1.3 average pace (seconds per km) over the completed sets that have both a time and a distance; null when there
     * is no such set or the pace is implausible (< 1:30 or > 60:00 per km, i.e. a typo).
     */
    fun paceSecPerKm(w: Workout): Double? = paceOf(w.exercises.flatMap { it.sets }.filter { it.done })

    fun paceOf(sets: List<LoggedSet>): Double? {
        val both = sets.filter { (it.sec ?: 0) > 0 && (it.km ?: 0.0) > 0.0 }
        if (both.isEmpty()) return null
        val p = both.sumOf { it.sec!!.toDouble() } / both.sumOf { it.km!! }
        return p.takeIf { it in 90.0..3600.0 }
    }

    /** "12:05 /km" (rounded to the second). */
    fun formatPace(secPerKm: Double): String {
        val s = Math.round(secPerKm)
        return String.format(java.util.Locale.US, "%d:%02d /km", s / 60, s % 60)
    }

    /** "12:05" without the unit (stat cells put "/km" in the unit slot). */
    fun paceClock(secPerKm: Double): String = formatPace(secPerKm).removeSuffix(" /km")

    /**
     * v1.3: "Volume" belongs only to sessions with a lift in them. Timed / sport sessions and strength sessions whose
     * volume is 0 (bodyweight-free, only timed sets…) never show "0 kg".
     */
    fun showsVolume(w: Workout, typeOf: (String) -> ExerciseType): Boolean =
        !isTimed(w, typeOf) && TrainMath.workoutVolume(w, typeOf) > 0
}

/** v1.1 "Log activity": one sport / cardio session as a finished Workout (no live set grid). */
object ActivityLog {
    /** Shortest session that can be saved. */
    const val MIN_MS = 60_000L

    fun build(activityId: String, name: String, startedAt: Long, endedAt: Long, km: Double?, notes: String, bodyweight: Double?, now: Long): Workout? {
        if (endedAt - startedAt < MIN_MS) return null
        val sec = ((endedAt - startedAt) / 1000).toInt()
        val set = LoggedSet(sec = sec, km = km?.takeIf { it > 0 }, done = true, doneAt = endedAt, entered = true)
        return Workout(
            Ids.new("w_"), name, startedAt = startedAt, endedAt = endedAt,
            exercises = listOf(WorkoutExercise(Ids.new("x_"), activityId, listOf(set), restSec = 0)),
            notes = notes.trim(), bodyweightKg = bodyweight, updatedAt = now,
        )
    }

    /** "Enter duration" mode: a session of [minutes] that ended at [endAt]. */
    fun spanFor(minutes: Int, endAt: Long): Pair<Long, Long> = (endAt - minutes * 60_000L) to endAt

    /** The activity a library exercise is in the Log activity list for: sport / cardio (HC type) or timed. */
    fun loggable(e: Exercise): Boolean = !e.deleted && (Activities.hcTypeOf(e.id) != null || (e.primary.equals(Activities.SPORTS, true) && e.type.usesTime))

    fun usesDistance(type: ExerciseType) = type == ExerciseType.DISTANCE

    /** Recently logged sports / cardio, newest first (quick-start chips). */
    fun recent(workouts: List<Workout>, typeOf: (String) -> ExerciseType, n: Int = 4): List<String> =
        workouts.filter { !it.deleted && it.endedAt != null && TimedWorkout.isTimed(it, typeOf) }.sortedByDescending { it.startedAt }
            .flatMap { w -> w.exercises.map { it.exerciseId } }.distinct().take(n)
}

/** Library categories on the Activities page (generated vector art per card). */
enum class ActivityCategory(val label: String) {
    STRENGTH("Strength"), CARDIO("Cardio"), YOGA("Yoga"), MOBILITY("Mobility & recovery"), SPORTS("Sports"), ROUTINES("Saved routines");

    companion object {
        // v1.3: outdoor Walk ("walk") sits next to Running in Cardio and leads Mobility & recovery
        val CARDIO_IDS = listOf("running", Activities.WALK, "cycling", "swimming", "hiking", "jump_rope", "rowing_machine_machine", "elliptical_machine",
            "stair_climber_machine", "treadmill_run_machine", "treadmill_walk_machine", "incline_walk_machine", "stationary_bike_machine", "dance")
        val YOGA_IDS = listOf("yoga", "pilates")
        val MOBILITY_IDS = listOf(Activities.WALK, "yoga", "pilates", "treadmill_walk_machine", "incline_walk_machine", "hiking", "swimming", "cycling")

        /** Activity ids the Log activity picker shows for [c] (null = everything loggable). */
        fun ids(c: ActivityCategory?): List<String>? = when (c) {
            CARDIO -> CARDIO_IDS
            YOGA -> YOGA_IDS
            MOBILITY -> MOBILITY_IDS
            SPORTS -> Activities.all.map { it.id }.filter { it !in YOGA_IDS && it != "hiking" && it != "dance" && it != Activities.WALK }
            else -> null
        }

        fun of(name: String?): ActivityCategory? = entries.firstOrNull { it.name.equals(name, true) }
    }
}

/** Sections of the Activities page; the pencil sheet reorders / hides them (stored as one string). */
enum class ActSection(val label: String) { QUICK("Quick start"), LIBRARY("Library"), METRICS("Key metrics"), RECENT("Recent activities") }

data class ActLayout(val order: List<ActSection> = ActSection.entries.toList(), val hidden: Set<ActSection> = emptySet()) {
    val visible: List<ActSection> get() = order.filter { it !in hidden }

    fun move(s: ActSection, delta: Int): ActLayout {
        val i = order.indexOf(s); val j = i + delta
        if (i < 0 || j !in order.indices) return this
        val m = order.toMutableList(); m.add(j, m.removeAt(i)); return copy(order = m)
    }

    fun toggle(s: ActSection): ActLayout = copy(hidden = if (s in hidden) hidden - s else hidden + s)

    fun encode(): String = order.joinToString(",") { it.name } + "|" + hidden.joinToString(",") { it.name }

    companion object {
        fun decode(s: String?): ActLayout {
            if (s.isNullOrBlank()) return ActLayout()
            val (o, h) = (s.split('|') + "").let { it[0] to it[1] }
            val order = o.split(',').mapNotNull { n -> ActSection.entries.firstOrNull { it.name == n } }.distinct()
            val full = order + ActSection.entries.filter { it !in order }
            val hidden = h.split(',').mapNotNull { n -> ActSection.entries.firstOrNull { it.name == n } }.toSet()
            return ActLayout(full, hidden)
        }
    }
}
