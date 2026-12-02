package com.deb.pulse.train

import androidx.health.connect.client.records.ExerciseSessionRecord as R

/**
 * v1.0.1 sports & activities (tennis, cricket, yoga…). They live in the bundled library (assets/exercises.json) like
 * every other exercise and are logged the same way (DURATION = time, DISTANCE = time + km), so no new screen.
 * This catalog adds what a lift doesn't need: a MET (Compendium of Physical Activities, approximate, used for the
 * body-scan load and as the no-heart-rate intensity of a watch session), weighted body regions, the Health Connect
 * EXERCISE_TYPE both ways, search aliases and the stick-figure template (reused from the existing poses).
 */
data class Activity(
    val id: String,
    val name: String,
    /** Health Connect ExerciseSessionRecord.EXERCISE_TYPE_* written for a session of only this activity
     *  (OTHER_WORKOUT when Health Connect has no such type; the session title still names it). */
    val hcType: Int,
    val met: Double,
    /** Region → weight (strongest region 1.0). */
    val regions: List<Pair<Region, Double>>,
    val spec: MoveSpec,
    /** Extra words that find it (search) and match a watch session title ("soccer", "ping pong"). */
    val aliases: List<String> = emptyList(),
    /** Counts with steps (a hike's steps are already in the day's steps; see BodyLoad on-foot rule). */
    val onFoot: Boolean = false,
) {
    /** 0.15..1 effort from the MET (1 MET = rest, ~12 MET = all-out). */
    val intensity: Double get() = ((met - 1.0) / 11.0).coerceIn(0.15, 1.0)
}

object Activities {
    /** The category chip in the exercise picker; also a primary "muscle" for custom sports. */
    const val SPORTS = "Sports"

    private fun a(id: String, name: String, hc: Int, met: Double, spec: MoveSpec, vararg regions: Pair<Region, Double>, aliases: List<String> = emptyList(), onFoot: Boolean = false) =
        Activity(id, name, hc, met, regions.toList(), spec, aliases, onFoot)

    private val swing = MoveSpec(Move.ARM_ARC, style = "swing")
    private val run = MoveSpec(Move.RUN)

    val all: List<Activity> = listOf(
        // racket sports
        a("tennis", "Tennis", R.EXERCISE_TYPE_TENNIS, 7.3, swing, Region.SHOULDERS to 1.0, Region.QUADS to 0.8, Region.CALVES to 0.8, Region.FOREARMS to 0.7, Region.CORE to 0.5),
        a("table_tennis", "Table Tennis", R.EXERCISE_TYPE_TABLE_TENNIS, 4.0, swing, Region.FOREARMS to 1.0, Region.SHOULDERS to 0.7, Region.CALVES to 0.5, Region.QUADS to 0.4, Region.CORE to 0.3, aliases = listOf("ping pong", "tt")),
        a("badminton", "Badminton", R.EXERCISE_TYPE_BADMINTON, 5.5, swing, Region.SHOULDERS to 1.0, Region.CALVES to 0.9, Region.QUADS to 0.8, Region.FOREARMS to 0.5, Region.CORE to 0.4, aliases = listOf("shuttle")),
        a("squash", "Squash", R.EXERCISE_TYPE_SQUASH, 7.3, swing, Region.QUADS to 1.0, Region.CALVES to 0.8, Region.GLUTES to 0.7, Region.SHOULDERS to 0.7, Region.FOREARMS to 0.5, Region.CORE to 0.5),
        a("pickleball", "Pickleball", R.EXERCISE_TYPE_OTHER_WORKOUT, 4.5, swing, Region.SHOULDERS to 0.8, Region.QUADS to 0.7, Region.CALVES to 0.7, Region.FOREARMS to 0.5, Region.CORE to 0.3),
        // bat, stick and ball sports
        a("cricket", "Cricket", R.EXERCISE_TYPE_CRICKET, 4.8, swing, Region.SHOULDERS to 0.8, Region.QUADS to 0.7, Region.CORE to 0.6, Region.CALVES to 0.5, Region.FOREARMS to 0.4, Region.LOWER_BACK to 0.3),
        a("hockey", "Hockey", R.EXERCISE_TYPE_OTHER_WORKOUT, 7.8, swing, Region.QUADS to 1.0, Region.HAMSTRINGS to 0.7, Region.CALVES to 0.7, Region.LOWER_BACK to 0.5, Region.SHOULDERS to 0.4, Region.CORE to 0.4, aliases = listOf("field hockey", "ice hockey", "roller hockey")),
        a("golf", "Golf", R.EXERCISE_TYPE_GOLF, 4.8, swing, Region.CORE to 1.0, Region.SHOULDERS to 0.7, Region.FOREARMS to 0.6, Region.LOWER_BACK to 0.5, Region.QUADS to 0.4, Region.CALVES to 0.4),
        a("football", "Football", R.EXERCISE_TYPE_SOCCER, 7.0, run, Region.QUADS to 1.0, Region.HAMSTRINGS to 0.8, Region.CALVES to 0.8, Region.GLUTES to 0.7, Region.CORE to 0.4, aliases = listOf("soccer", "futsal")),
        a("basketball", "Basketball", R.EXERCISE_TYPE_BASKETBALL, 6.5, run, Region.QUADS to 1.0, Region.CALVES to 1.0, Region.GLUTES to 0.6, Region.SHOULDERS to 0.6, Region.CORE to 0.4, aliases = listOf("hoops")),
        a("volleyball", "Volleyball", R.EXERCISE_TYPE_VOLLEYBALL, 4.0, MoveSpec(Move.OHP), Region.SHOULDERS to 1.0, Region.QUADS to 0.8, Region.CALVES to 0.8, Region.CORE to 0.4, aliases = listOf("beach volleyball")),
        a("kabaddi", "Kabaddi", R.EXERCISE_TYPE_OTHER_WORKOUT, 6.0, MoveSpec(Move.SQUAT), Region.QUADS to 1.0, Region.GLUTES to 0.8, Region.HAMSTRINGS to 0.7, Region.UPPER_BACK to 0.5, Region.CORE to 0.5, Region.CALVES to 0.5),
        a("frisbee", "Frisbee", R.EXERCISE_TYPE_FRISBEE_DISC, 3.0, run, Region.QUADS to 0.8, Region.CALVES to 0.8, Region.SHOULDERS to 0.6, Region.CORE to 0.3, aliases = listOf("ultimate")),
        // combat
        a("boxing", "Boxing", R.EXERCISE_TYPE_BOXING, 5.5, MoveSpec(Move.SEATED_PRESS, style = "pallof"), Region.SHOULDERS to 1.0, Region.CORE to 0.6, Region.TRICEPS to 0.6, Region.CHEST to 0.5, Region.CALVES to 0.4),
        a("martial_arts", "Martial Arts", R.EXERCISE_TYPE_MARTIAL_ARTS, 5.3, MoveSpec(Move.LUNGE), Region.QUADS to 1.0, Region.GLUTES to 0.8, Region.CORE to 0.7, Region.SHOULDERS to 0.6, Region.HAMSTRINGS to 0.5,
            aliases = listOf("karate", "taekwondo", "judo", "jiu jitsu", "bjj", "mma", "kickboxing", "kung fu", "muay thai")),
        // outdoor, board and wall
        a("rock_climbing", "Rock Climbing", R.EXERCISE_TYPE_ROCK_CLIMBING, 7.3, MoveSpec(Move.PULLUP), Region.UPPER_BACK to 1.0, Region.FOREARMS to 1.0, Region.BICEPS to 0.7, Region.SHOULDERS to 0.5, Region.CORE to 0.5, Region.QUADS to 0.3,
            aliases = listOf("bouldering", "wall climbing")),
        a("surfing", "Surfing", R.EXERCISE_TYPE_SURFING, 3.0, MoveSpec(Move.RUN, style = "swim"), Region.SHOULDERS to 1.0, Region.UPPER_BACK to 0.8, Region.CORE to 0.6, Region.QUADS to 0.4),
        a("skating", "Skating", R.EXERCISE_TYPE_SKATING, 7.0, run, Region.QUADS to 1.0, Region.GLUTES to 0.8, Region.CALVES to 0.4, Region.CORE to 0.3, aliases = listOf("roller skating", "ice skating", "skateboarding", "inline")),
        a("hiking", "Hiking", R.EXERCISE_TYPE_HIKING, 6.0, MoveSpec(Move.RUN, style = "walk"), Region.QUADS to 1.0, Region.CALVES to 1.0, Region.GLUTES to 0.8, Region.HAMSTRINGS to 0.7, aliases = listOf("hike", "trek", "trekking"), onFoot = true),
        // studio
        a("yoga", "Yoga", R.EXERCISE_TYPE_YOGA, 2.5, MoveSpec(Move.PLANK), Region.CORE to 0.6, Region.HAMSTRINGS to 0.5, Region.SHOULDERS to 0.4, Region.GLUTES to 0.3),
        a("pilates", "Pilates", R.EXERCISE_TYPE_PILATES, 3.0, MoveSpec(Move.PLANK, style = "hollow"), Region.CORE to 1.0, Region.GLUTES to 0.5, Region.LOWER_BACK to 0.4, Region.HAMSTRINGS to 0.3, aliases = listOf("reformer")),
        a("dance", "Dance", R.EXERCISE_TYPE_DANCING, 5.0, MoveSpec(Move.RAISE, style = "jack"), Region.QUADS to 0.8, Region.CALVES to 0.8, Region.GLUTES to 0.6, Region.CORE to 0.4, aliases = listOf("dancing", "zumba", "bhangra", "hip hop", "salsa", "bollywood")),
        // v1.3 outdoor walk (distance + time → pace; no GPS). Regions = the existing on-foot mapping, so a watch walk's
        // body load is unchanged (see BodyLoad.externalLoad: no-HR walks keep the 0.45 default).
        a(WALK, "Walk", R.EXERCISE_TYPE_WALKING, 3.5, MoveSpec(Move.RUN, style = "walk"), Region.QUADS to 1.0, Region.CALVES to 1.0, Region.HAMSTRINGS to 0.7, Region.GLUTES to 0.6,
            aliases = listOf("walking", "stroll"), onFoot = true),
    )

    /** v1.3 outdoor walk id (library + catalog). */
    const val WALK = "walk"

    /** Indoor walks keep their own library entries (treadmill / incline): a title with these words isn't an outdoor walk. */
    private val indoorWalk = listOf("treadmill", "incline")

    val byId: Map<String, Activity> = all.associateBy { it.id }

    fun isActivity(id: String) = id in byId

    /** Moves.explicit entries for the catalog. */
    val specs: Map<String, MoveSpec> get() = all.associate { it.id to it.spec }

    fun aliases(id: String): List<String> = byId[id]?.aliases.orEmpty() + legacyAliases[id].orEmpty()

    /** Search words for cardio that was already in the library before v1.0.1. */
    private val legacyAliases = mapOf("jump_rope" to listOf("skipping", "skipping rope"), "rowing_machine_machine" to listOf("rowing", "erg"))

    /** Health Connect type for the library's pre-v1.0.1 cardio (so a run logged in Pulse is written as a run). */
    private val legacyHc = mapOf(
        "running" to R.EXERCISE_TYPE_RUNNING, "treadmill_run_machine" to R.EXERCISE_TYPE_RUNNING_TREADMILL,
        "treadmill_walk_machine" to R.EXERCISE_TYPE_WALKING, "incline_walk_machine" to R.EXERCISE_TYPE_WALKING,
        "cycling" to R.EXERCISE_TYPE_BIKING, "stationary_bike_machine" to R.EXERCISE_TYPE_BIKING_STATIONARY,
        "rowing_machine_machine" to R.EXERCISE_TYPE_ROWING_MACHINE, "elliptical_machine" to R.EXERCISE_TYPE_ELLIPTICAL,
        "stair_climber_machine" to R.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE, "swimming" to R.EXERCISE_TYPE_SWIMMING_POOL,
    )

    /** Health Connect type of one library exercise; null = a lift / other gym exercise. */
    fun hcTypeOf(exerciseId: String): Int? = byId[exerciseId]?.hcType ?: legacyHc[exerciseId]

    /**
     * Type written for a finished workout: a session of one sport / cardio activity is written as that type (Tennis,
     * Running…); anything with a lift in it, or two different activities, stays a strength-training session.
     */
    fun hcTypeFor(exerciseIds: List<String>): Int {
        val ids = exerciseIds.distinct()
        if (ids.isEmpty()) return R.EXERCISE_TYPE_STRENGTH_TRAINING
        val types = ids.map { hcTypeOf(it) }
        if (types.any { it == null }) return R.EXERCISE_TYPE_STRENGTH_TRAINING
        val distinct = types.toSet()
        return if (distinct.size == 1) distinct.first()!! else R.EXERCISE_TYPE_STRENGTH_TRAINING
    }

    /** A quick-started workout ("Workout") that holds a single sport / cardio exercise takes its name ("Tennis"). */
    fun autoName(w: Workout, nameOf: (String) -> String): Workout {
        if (w.name != "Workout" || w.routineId != null) return w
        val ids = w.exercises.map { it.exerciseId }.distinct()
        if (ids.size != 1 || hcTypeOf(ids[0]) == null) return w
        return w.copy(name = nameOf(ids[0]))
    }

    // ------------------------------------------------------------------------------------------ Health Connect → title

    /** Names for every Health Connect exercise type, so a session with no title reads "Tennis", not "Workout". */
    private val hcNames: Map<Int, String> = mapOf(
        R.EXERCISE_TYPE_BADMINTON to "Badminton", R.EXERCISE_TYPE_BASEBALL to "Baseball", R.EXERCISE_TYPE_BASKETBALL to "Basketball",
        R.EXERCISE_TYPE_BIKING to "Cycling", R.EXERCISE_TYPE_BIKING_STATIONARY to "Stationary bike", R.EXERCISE_TYPE_BOOT_CAMP to "Boot camp",
        R.EXERCISE_TYPE_BOXING to "Boxing", R.EXERCISE_TYPE_CALISTHENICS to "Calisthenics", R.EXERCISE_TYPE_CRICKET to "Cricket",
        R.EXERCISE_TYPE_DANCING to "Dance", R.EXERCISE_TYPE_ELLIPTICAL to "Elliptical", R.EXERCISE_TYPE_EXERCISE_CLASS to "Exercise class",
        R.EXERCISE_TYPE_FENCING to "Fencing", R.EXERCISE_TYPE_FOOTBALL_AMERICAN to "American football", R.EXERCISE_TYPE_FOOTBALL_AUSTRALIAN to "Australian football",
        R.EXERCISE_TYPE_FRISBEE_DISC to "Frisbee", R.EXERCISE_TYPE_GOLF to "Golf", R.EXERCISE_TYPE_GUIDED_BREATHING to "Guided breathing",
        R.EXERCISE_TYPE_GYMNASTICS to "Gymnastics", R.EXERCISE_TYPE_HANDBALL to "Handball", R.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING to "HIIT",
        R.EXERCISE_TYPE_HIKING to "Hiking", R.EXERCISE_TYPE_ICE_HOCKEY to "Ice hockey", R.EXERCISE_TYPE_ICE_SKATING to "Ice skating",
        R.EXERCISE_TYPE_MARTIAL_ARTS to "Martial Arts", R.EXERCISE_TYPE_PADDLING to "Paddling", R.EXERCISE_TYPE_PARAGLIDING to "Paragliding",
        R.EXERCISE_TYPE_PILATES to "Pilates", R.EXERCISE_TYPE_RACQUETBALL to "Racquetball", R.EXERCISE_TYPE_ROCK_CLIMBING to "Rock Climbing",
        R.EXERCISE_TYPE_ROLLER_HOCKEY to "Roller hockey", R.EXERCISE_TYPE_ROWING to "Rowing", R.EXERCISE_TYPE_ROWING_MACHINE to "Rowing machine",
        R.EXERCISE_TYPE_RUGBY to "Rugby", R.EXERCISE_TYPE_RUNNING to "Running", R.EXERCISE_TYPE_RUNNING_TREADMILL to "Treadmill run",
        R.EXERCISE_TYPE_SAILING to "Sailing", R.EXERCISE_TYPE_SCUBA_DIVING to "Scuba diving", R.EXERCISE_TYPE_SKATING to "Skating",
        R.EXERCISE_TYPE_SKIING to "Skiing", R.EXERCISE_TYPE_SNOWBOARDING to "Snowboarding", R.EXERCISE_TYPE_SNOWSHOEING to "Snowshoeing",
        R.EXERCISE_TYPE_SOCCER to "Football", R.EXERCISE_TYPE_SOFTBALL to "Softball", R.EXERCISE_TYPE_SQUASH to "Squash",
        R.EXERCISE_TYPE_STAIR_CLIMBING to "Stair climbing", R.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE to "Stair climber",
        R.EXERCISE_TYPE_STRENGTH_TRAINING to "Strength training", R.EXERCISE_TYPE_STRETCHING to "Stretching", R.EXERCISE_TYPE_SURFING to "Surfing",
        R.EXERCISE_TYPE_SWIMMING_OPEN_WATER to "Open-water swim", R.EXERCISE_TYPE_SWIMMING_POOL to "Pool swim", R.EXERCISE_TYPE_TABLE_TENNIS to "Table Tennis",
        R.EXERCISE_TYPE_TENNIS to "Tennis", R.EXERCISE_TYPE_VOLLEYBALL to "Volleyball", R.EXERCISE_TYPE_WALKING to "Walk",
        R.EXERCISE_TYPE_WATER_POLO to "Water polo", R.EXERCISE_TYPE_WEIGHTLIFTING to "Weightlifting", R.EXERCISE_TYPE_WHEELCHAIR to "Wheelchair",
        R.EXERCISE_TYPE_YOGA to "Yoga",
    )

    fun hcName(type: Int): String? = hcNames[type]

    private fun generic(t: String?) = t.isNullOrBlank() || t.trim().equals("workout", true) || t.trim().equals("exercise", true)

    /** Display title of a Health Connect session: its own title, else the name of its type, else "Workout". */
    fun sessionTitle(title: String?, hcType: Int): String = if (!generic(title)) title!!.trim() else hcName(hcType) ?: "Workout"

    /**
     * Google Health exerciseType strings ("TENNIS", "TABLE_TENNIS", "SOCCER") of a catalog sport → its name; null for
     * everything else, which keeps its existing pretty-printed name ("WALKING" → "Walking").
     */
    fun cloudTypeName(type: String): String? {
        val key = type.trim().lowercase().removePrefix("exercise_type_").replace('_', ' ')
        // v1.3: the cloud's "WALKING" keeps its stored name ("Walking"); the session still matches the Walk sport
        return if (key.isEmpty()) null else match(key)?.takeIf { it.id != WALK }?.name
    }

    // ------------------------------------------------------------------------------------------ session title → activity

    /** Words for each activity, longest first ("table tennis" before "tennis"). */
    private val matchWords: List<Pair<String, Activity>> =
        all.flatMap { a -> (listOf(a.name.lowercase(), a.id.replace('_', ' ')) + a.aliases).filter { it.length >= 4 || it == "golf" }.map { it to a } }
            .distinctBy { it.first }.sortedByDescending { it.first.length }

    /** The activity a watch / Health Connect session title is about ("Morning tennis" → Tennis), or null. */
    fun match(title: String): Activity? {
        val t = " " + title.lowercase().replace('_', ' ').replace('-', ' ') + " "
        val indoor = indoorWalk.any { it in t }
        return matchWords.firstOrNull { (w, a) -> t.contains(" $w") && !(indoor && a.id == WALK) }?.second
    }
}
