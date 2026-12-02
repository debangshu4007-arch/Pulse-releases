package com.deb.pulse.train

/**
 * v1.2 injuries, rule-based (no AI; unit-tested). Every exercise is mapped to the joints it stresses from its
 * movement-pattern template ([Moves.specFor], the same one that drives the stick figures) plus its muscle data and
 * equipment. A stress of [FLAG] or more on a tagged area shows the caution marker; safer swaps are library exercises
 * that train the same muscles and stay under [FLAG] on every tagged area. Nothing is ever removed from a routine.
 */
object InjuryMap {
    /** Stress (0..1) at or above which an exercise counts as loading an area. */
    const val FLAG = 0.6

    private fun m(vararg p: Pair<BodyArea, Double>) = p.toMap()
    private val S = BodyArea.SHOULDER; private val E = BodyArea.ELBOW; private val W = BodyArea.WRIST; private val L = BodyArea.LOWER_BACK
    private val K = BodyArea.KNEE; private val A = BodyArea.ANKLE; private val H = BodyArea.HIP; private val N = BodyArea.NECK

    /** Joint stress per movement template (a coaching-literature approximation, documented in roadmap/v1.2/hevy.md). */
    val byMove: Map<Move, Map<BodyArea, Double>> = mapOf(
        Move.SQUAT to m(K to 1.0, H to 0.8, L to 0.6, A to 0.5),
        Move.HINGE to m(L to 1.0, H to 0.9, K to 0.3, W to 0.3),
        Move.BENT_ROW to m(L to 0.8, E to 0.5, S to 0.4, W to 0.3),
        Move.INVERTED_ROW to m(E to 0.5, S to 0.4, W to 0.3),
        Move.BENCH to m(S to 0.8, E to 0.6, W to 0.6),
        Move.SEATED_PRESS to m(S to 0.8, E to 0.6, W to 0.5),
        Move.OHP to m(S to 1.0, E to 0.6, W to 0.6, L to 0.5, N to 0.3),
        Move.PULLUP to m(S to 0.8, E to 0.7, W to 0.4),
        Move.PULLDOWN to m(S to 0.6, E to 0.6, W to 0.3),
        Move.SEATED_ROW to m(E to 0.5, S to 0.4, L to 0.3),
        Move.FACE_PULL to m(S to 0.5, E to 0.3),
        Move.CURL to m(E to 0.9, W to 0.6),
        Move.PUSHDOWN to m(E to 0.9, W to 0.4),
        Move.OVERHEAD_EXT to m(E to 1.0, S to 0.6),
        Move.SKULLCRUSHER to m(E to 1.0, W to 0.4),
        Move.KICKBACK to m(E to 0.7, S to 0.3),
        Move.LUNGE to m(K to 0.9, H to 0.7, A to 0.6),
        Move.STEP_UP to m(K to 0.8, H to 0.6, A to 0.5),
        Move.RAISE to m(S to 0.9, E to 0.2),
        Move.FLY to m(S to 0.9, E to 0.4),
        Move.ARM_ARC to m(S to 0.7),
        Move.PUSHUP to m(W to 0.8, S to 0.6, E to 0.5),
        Move.DIP to m(S to 1.0, E to 0.8, W to 0.5),
        Move.PLANK to m(L to 0.4, S to 0.4, E to 0.3),
        Move.CRUNCH to m(N to 0.5, L to 0.4),
        Move.LEG_RAISE to m(H to 0.6, L to 0.6, S to 0.3),
        Move.HIP_THRUST to m(H to 0.7, L to 0.4, K to 0.3),
        Move.GLUTE_KICK to m(H to 0.6, L to 0.3),
        Move.CALF_RAISE to m(A to 1.0),
        Move.LEG_PRESS to m(K to 0.9, H to 0.6, L to 0.4),
        Move.LEG_EXT to m(K to 1.0),
        Move.LEG_CURL to m(K to 0.7),
        Move.NORDIC to m(K to 0.8),
        Move.BACK_EXT to m(L to 1.0, H to 0.6),
        Move.RUN to m(A to 0.8, K to 0.7, H to 0.5),
        Move.BIKE to m(K to 0.5),
        Move.ROWER to m(L to 0.6, K to 0.4, E to 0.3),
        Move.JUMP to m(A to 0.9, K to 0.8, H to 0.4),
        Move.OLY to m(S to 0.8, W to 0.8, L to 0.8, K to 0.6, H to 0.6, E to 0.5),
        Move.CARRY to m(L to 0.6, W to 0.5, S to 0.4, N to 0.3),
        Move.HANG to m(S to 0.7, W to 0.5, E to 0.4),
        Move.TWIST to m(L to 0.7),
        Move.ROLLOUT to m(L to 0.8, S to 0.6),
        Move.NECK to m(N to 1.0),
    )

    /** Joint stress for [e]: template, then muscle and equipment adjustments. */
    fun areas(e: Exercise): Map<BodyArea, Double> {
        val spec = Moves.specFor(e.id, e.name, e.equipment, e.primary)
        val out = (byMove[spec.move] ?: emptyMap()).toMutableMap()
        fun atLeast(a: BodyArea, v: Double) { out[a] = maxOf(out[a] ?: 0.0, v) }
        when (e.primary) {
            "Neck" -> atLeast(N, 1.0)
            "Traps" -> { atLeast(N, 0.5); atLeast(S, 0.4) }
            "Lower Back" -> atLeast(L, 0.8)
            "Forearms" -> { atLeast(W, 0.7); atLeast(E, 0.4) }
        }
        if ("Lower Back" in e.secondary) atLeast(L, 0.5)
        // racket sports: the classic shoulder / elbow / wrist overuse, plus court footwork
        if (e.equipment == "Racket") { atLeast(S, 0.7); atLeast(E, 0.7); atLeast(W, 0.6); atLeast(K, 0.5); atLeast(A, 0.5) }
        // a fixed machine path supports the back and steadies the shoulder (but not the knee)
        if (e.equipment == "Machine" || e.equipment == "Smith Machine") {
            out[L]?.let { out[L] = it * 0.5 }; out[S]?.let { out[S] = it * 0.7 }
        }
        // a barbell locks the wrists and shoulders into one path
        if (spec.prop == Prop.BARBELL) { out[W]?.let { out[W] = minOf(1.0, it + 0.1) } }
        return out.filterValues { it > 0.0 }
    }

    /** Tagged areas [e] loads (stress ≥ [FLAG]), most stressed first. Empty = no caution marker. */
    fun flagged(e: Exercise, injuries: List<Injury>): List<Injury> {
        if (injuries.isEmpty()) return emptyList()
        val a = areas(e)
        return injuries.filter { !it.deleted && (a[it.area] ?: 0.0) >= FLAG }.sortedByDescending { a[it.area] ?: 0.0 }
    }

    /** "Loads your left shoulder" / "Loads your left shoulder and lower back". */
    fun reason(flags: List<Injury>): String {
        if (flags.isEmpty()) return ""
        val names = flags.map { it.label.replaceFirstChar { c -> c.lowercase() } }
        return "Loads your " + if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " and " + names.last()
    }

    /**
     * Up to [max] safer swaps for [e]: same primary muscle (only those when there are two or more; else also exercises
     * sharing a primary / secondary muscle), every
     * tagged area under [FLAG], ranked by muscle match, then same exercise type, then the lowest stress on the tagged
     * areas. Sports and cardio activities only swap among themselves.
     */
    fun saferSwaps(e: Exercise, library: List<Exercise>, injuries: List<Injury>, max: Int = 4): List<Exercise> {
        val active = injuries.filterNot { it.deleted }
        if (active.isEmpty()) return emptyList()
        val activity = Activities.isActivity(e.id) || e.primary == Activities.SPORTS || e.primary == "Cardio"
        val muscles = setOf(e.primary) + e.secondary
        fun load(x: Exercise): Double { val a = areas(x); return active.sumOf { a[it.area] ?: 0.0 } }
        fun safe(x: Exercise): Boolean { val a = areas(x); return active.all { (a[it.area] ?: 0.0) < FLAG } }
        fun match(x: Exercise): Int = when {
            x.primary == e.primary -> 3
            x.primary in muscles -> 2
            x.secondary.any { it == e.primary } -> 1
            else -> 0
        }
        val ranked = library.asSequence()
            .filter { !it.deleted && it.id != e.id }
            .filter { (Activities.isActivity(it.id) || it.primary == Activities.SPORTS || it.primary == "Cardio") == activity }
            .filter { match(it) > 0 && safe(it) }
            .sortedWith(compareByDescending<Exercise> { match(it) }.thenByDescending { it.type == e.type }.thenBy { load(it) }.thenBy { it.name })
            .toList()
        // two or more same-muscle swaps: offer only those (a face pull is no stand-in for a bench press)
        val same = ranked.filter { match(it) == 3 }
        return (if (same.size >= 2) same else ranked).take(max)
    }

    /** One line for the AI coach's system prompt, or null when nothing is tagged. */
    fun coachContext(injuries: List<Injury>): String? {
        val active = injuries.filterNot { it.deleted }
        if (active.isEmpty()) return null
        return "Injuries the person has tagged in Pulse: " + active.joinToString(", ") { it.label.replaceFirstChar { c -> c.lowercase() } } +
            ". Respect them: don't recommend loading these areas (no heavy or painful work through them), prefer alternatives that " +
            "avoid them, and suggest seeing a physio or doctor if pain persists. Never diagnose."
    }
}
