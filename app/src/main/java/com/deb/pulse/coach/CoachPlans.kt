package com.deb.pulse.coach

import com.deb.pulse.log.DayVsPlan
import com.deb.pulse.log.MealPlan
import com.deb.pulse.log.MealPlanMath
import com.deb.pulse.log.PlanActivity
import com.deb.pulse.log.PlanGoal
import com.deb.pulse.log.PlanProfile
import com.deb.pulse.train.Exercise
import com.deb.pulse.train.PlannedSet
import com.deb.pulse.train.Routine
import com.deb.pulse.train.RoutineExercise
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * v1.3.2 (coach.md): what the coach needs to build plans, and turning its plan cards into app data.
 * - [profileJson] / [nutritionJson]: "profile" and "nutrition" context sections (the saved meal plan, the
 *   Mifflin-St Jeor targets for each goal, today's and yesterday's intake vs plan).
 * - [wantsLibrary] + [libraryJson]: the bundled exercise names, sent only when the question is about a workout plan.
 * - [toRoutine]: a routine card → a saved [Routine], each exercise matched to the library by name.
 */
object CoachPlans {

    fun profileJson(p: PlanProfile): JSONObject = JSONObject()
        .put("age", p.age ?: JSONObject.NULL).put("sex", p.male?.let { if (it) "male" else "female" } ?: (if (p.otherSex) "other" else JSONObject.NULL))
        .put("weight_kg", p.weightKg?.let { (it * 10).roundToInt() / 10.0 } ?: JSONObject.NULL)
        .put("height_cm", p.heightCm?.roundToInt() ?: JSONObject.NULL)

    fun nutritionJson(profile: PlanProfile, plan: MealPlan?, today: DayVsPlan?, yesterday: DayVsPlan?): JSONObject {
        val o = JSONObject()
        o.put("plan", plan?.toJson() ?: JSONObject.NULL)
        val act = plan?.activity ?: PlanActivity.LIGHT
        if (profile.complete) {
            val f = JSONObject()
            PlanGoal.entries.forEach { g -> MealPlanMath.formula(profile, act, g)?.let { f.put(g.id, it.target) } }
            MealPlanMath.formula(profile, act, PlanGoal.MAINTAIN)?.let { f.put("bmr", it.bmr).put("tdee", it.tdee).put("activity", act.id) }
            o.put("formula", f)
        } else o.put("formula", "profile incomplete (needs age, sex, weight, height)")
        fun day(d: DayVsPlan?) = d?.let { v ->
            JSONObject().put("date", v.date.toString()).put("kcal", v.kcal.roundToInt()).put("protein_g", v.proteinG.roundToInt())
                .put("carbs_g", v.carbsG.roundToInt()).put("fat_g", v.fatG.roundToInt()).put("meals_logged", v.meals)
                .put("by_meal", JSONObject().apply { v.slots.forEach { s -> put(s.meal.id, JSONObject().put("kcal", s.loggedKcal.roundToInt()).put("target", s.targetKcal)) } })
        } ?: JSONObject.NULL
        o.put("today", day(today)).put("yesterday", day(yesterday))
        return o
    }

    private val PLAN_Q = Regex("""(?i)\b(plan|routine|program|programme|split|workout|work out|training|exercises?|gym|lift|ppl|upper|lower)\b""")
    /** The library (≈190 names, ~1.5k tokens) is sent only when the question or the last reply is about training plans. */
    fun wantsLibrary(question: String, lastReply: String? = null): Boolean = PLAN_Q.containsMatchIn(question) || (lastReply?.let { PLAN_Q.containsMatchIn(it) } ?: false)

    fun libraryJson(lib: List<Exercise>): JSONObject = JSONObject().put("names", JSONArray(lib.filter { !it.deleted }.map { it.name }.distinct().sorted()))

    private fun norm(s: String) = s.lowercase().replace(Regex("""[^a-z0-9 ]"""), " ").replace(Regex("""\bdb\b"""), "dumbbell").replace(Regex("""\bbb\b"""), "barbell")
        .split(' ').filter { it.isNotBlank() && it !in setOf("the", "a", "with", "and") }.map { it.removeSuffix("s") }.toSet()

    /** Best library match for a coach-written name: exact (case-insensitive), else the highest word overlap (≥ 60 %). */
    fun match(name: String, lib: List<Exercise>): Exercise? {
        val live = lib.filter { !it.deleted }
        live.firstOrNull { it.name.equals(name.trim(), true) }?.let { return it }
        val n = norm(name)
        if (n.isEmpty()) return null
        return live.map { e -> val w = norm(e.name); e to (n.intersect(w).size.toDouble() / maxOf(n.size, w.size)) }
            .filter { it.second >= 0.6 }.maxByOrNull { it.second }?.first
    }

    /** "8-12" → 10 (the middle), "5" → 5, "AMRAP" → null. */
    fun reps(s: String): Int? {
        val nums = Regex("""\d+""").findAll(s).map { it.value.toInt() }.toList()
        return when { nums.isEmpty() -> null; nums.size == 1 -> nums[0]; else -> ((nums[0] + nums[1]) / 2.0).roundToInt() }.takeIf { it in 1..100 }
    }

    /** A routine card as a Routine. Exercises the library doesn't have are listed in the routine's notes (never dropped silently). */
    fun toRoutine(card: RichReply.Block.RoutinePlan, lib: List<Exercise>, id: String, now: Long, order: Int): Pair<Routine, List<String>> {
        val missing = mutableListOf<String>()
        val ex = card.exercises.mapIndexedNotNull { i, e ->
            val m = match(e.name, lib) ?: run { missing += e.name; return@mapIndexedNotNull null }
            val r = reps(e.reps)
            val sec = if (m.type.usesTime) r?.takeIf { e.reps.contains("s", true) || e.reps.contains("min", true) }?.let { if (e.reps.contains("min", true)) it * 60 else it } else null
            RoutineExercise("$id-$i", m.id, List(e.sets) { PlannedSet(reps = if (m.type.usesReps) r else null, sec = sec) }, e.restSec ?: 90, note = e.note.orEmpty())
        }
        val notes = listOfNotNull(card.note, missing.takeIf { it.isNotEmpty() }?.let { "Not in your library: " + it.joinToString(", ") }).joinToString("\n")
        return Routine(id, card.name, null, ex, notes, order, now) to missing
    }
}

/** v1.3.2: questions that ask the coach to build a plan (the first-run offer goes away once one is asked). */
object CoachPlanIntent {
    const val WORKOUT = "Build me a custom workout plan"
    const val MEALS = "Build me a meal plan"
    private val ASK = Regex("""(?i)\b(build|make|create|design|write|give)\b.*\b(plan|routine|program|programme|split)\b""")
    fun isPlanAsk(q: String): Boolean = ASK.containsMatchIn(q)
}
