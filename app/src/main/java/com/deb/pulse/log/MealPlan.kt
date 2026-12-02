package com.deb.pulse.log

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * v1.3.2 meal plan (roadmap/v1.3.2/coach.md). Daily targets (kcal + protein / carbs / fat) split across breakfast,
 * lunch, dinner and snacks; Meals shows today's plan vs logged per meal and yesterday's plan vs actual.
 *
 * Formula (transparent, shown in the editor):
 *  - BMR, Mifflin-St Jeor (1990): 10 × kg + 6.25 × cm − 5 × age + 5 (male) / − 161 (female).
 *  - TDEE = BMR × activity factor (1.2 / 1.375 / 1.55 / 1.725 / 1.9).
 *  - Goal: lose = TDEE − 500 (about 0.5 kg a week), gain = TDEE + 300 (lean gain), maintain = TDEE. Never below
 *    1,500 kcal (male) / 1,200 kcal (female), the floor MyFitnessPal also uses.
 *  - Protein g/kg: lose 2.0, maintain 1.6, gain 1.8 (same as Alerts' fuel goal). Fat 27 % of kcal (at least 0.6 g/kg).
 *    Carbs = the rest ("balance macros to the calorie goal", as Bevel's editor does).
 *  - Meals: 25 / 35 / 30 / 10 % (breakfast / lunch / dinner / snacks), editable.
 * Everything rounds: kcal to 10, grams to 5. Pure Kotlin + org.json (no reflection, R8-safe).
 */
enum class PlanGoal(val id: String, val label: String, val kcalDelta: Int, val proteinPerKg: Double) {
    LOSE("lose", "Lose", -500, 2.0), MAINTAIN("maintain", "Maintain", 0, 1.6), GAIN("gain", "Gain", 300, 1.8);
    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id?.lowercase() } ?: MAINTAIN }
}

enum class PlanActivity(val id: String, val label: String, val factor: Double, val hint: String) {
    SEDENTARY("sedentary", "Desk", 1.2, "Little exercise"),
    LIGHT("light", "Light", 1.375, "1-3 sessions a week"),
    MODERATE("moderate", "Active", 1.55, "3-5 sessions a week"),
    VERY("very", "Very active", 1.725, "6-7 sessions a week"),
    ATHLETE("athlete", "Athlete", 1.9, "Twice a day / physical job");
    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id?.lowercase() } ?: LIGHT }
}

/** The four plan slots (Health Connect's UNKNOWN is attributed by time of day, see [MealPlanMath.slotOf]). */
enum class PlanMeal(val id: String, val label: String, val type: MealType) {
    BREAKFAST("breakfast", "Breakfast", MealType.BREAKFAST), LUNCH("lunch", "Lunch", MealType.LUNCH),
    DINNER("dinner", "Dinner", MealType.DINNER), SNACKS("snacks", "Snacks", MealType.SNACK);
    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id?.lowercase() || (id == "snack" && it == SNACKS) } }
}

/** [male] null + [otherSex] = Sex.OTHER (v1.3.3): Mifflin-St Jeor uses the mean of the male and female offsets. */
data class PlanProfile(val weightKg: Double?, val heightCm: Double?, val age: Int?, val male: Boolean?, val otherSex: Boolean = false) {
    val complete: Boolean get() = weightKg != null && heightCm != null && age != null && (male != null || otherSex)

    companion object {
        fun of(weightKg: Double?, heightCm: Double?, age: Int?, sex: com.deb.pulse.score.Sex?) = PlanProfile(weightKg, heightCm, age,
            when (sex) { com.deb.pulse.score.Sex.MALE -> true; com.deb.pulse.score.Sex.FEMALE -> false; else -> null }, sex == com.deb.pulse.score.Sex.OTHER)
    }
}

data class MealPlan(
    val kcal: Int,
    val proteinG: Int,
    val carbsG: Int,
    val fatG: Int,
    /** kcal per meal; sums to [kcal] (±10 after rounding). */
    val meals: Map<PlanMeal, Int>,
    val goal: PlanGoal = PlanGoal.MAINTAIN,
    val activity: PlanActivity = PlanActivity.LIGHT,
    /** "formula" | "custom" | "coach". */
    val source: String = SRC_FORMULA,
    val note: String? = null,
    val updatedAt: Long = 0,
) {
    fun mealKcal(m: PlanMeal): Int = meals[m] ?: 0

    fun toJson(): JSONObject = JSONObject().put("kcal", kcal).put("protein_g", proteinG).put("carbs_g", carbsG).put("fat_g", fatG)
        .put("meals", JSONObject().apply { PlanMeal.entries.forEach { put(it.id, mealKcal(it)) } })
        .put("goal", goal.id).put("activity", activity.id).put("source", source).put("note", note ?: JSONObject.NULL).put("updated", updatedAt)

    companion object {
        const val SRC_FORMULA = "formula"; const val SRC_CUSTOM = "custom"; const val SRC_COACH = "coach"
        fun fromJson(o: JSONObject?): MealPlan? = runCatching {
            o ?: return null
            val kcal = o.getInt("kcal"); if (kcal !in 800..6000) return null
            val mo = o.optJSONObject("meals")
            val meals = PlanMeal.entries.associateWith { mo?.optInt(it.id, 0) ?: 0 }
            MealPlan(kcal, o.optInt("protein_g"), o.optInt("carbs_g"), o.optInt("fat_g"),
                if (meals.values.sum() > 0) meals else MealPlanMath.split(kcal, MealPlanMath.DEFAULT_SPLIT),
                PlanGoal.of(o.optString("goal")), PlanActivity.of(o.optString("activity")), o.optString("source", SRC_FORMULA),
                o.optString("note").takeIf { it.isNotBlank() && it != "null" }, o.optLong("updated"))
        }.getOrNull()
    }
}

/** One step of the formula, for the editor's "how this is worked out" lines. */
data class PlanFormula(val bmr: Int, val tdee: Int, val target: Int, val floor: Boolean, val line: String)

/** Logged vs planned for one meal slot. */
data class SlotProgress(val meal: PlanMeal, val targetKcal: Int, val loggedKcal: Double, val entries: Int) {
    val fraction: Float get() = if (targetKcal > 0) (loggedKcal / targetKcal).toFloat().coerceIn(0f, 1.5f) else 0f
}

data class DayVsPlan(
    val date: LocalDate, val plan: MealPlan?, val slots: List<SlotProgress>,
    val kcal: Double, val proteinG: Double, val carbsG: Double, val fatG: Double, val meals: Int,
) {
    val remainingKcal: Int? get() = plan?.let { (it.kcal - kcal).roundToInt() }
}

object MealPlanMath {
    val DEFAULT_SPLIT: Map<PlanMeal, Double> = mapOf(PlanMeal.BREAKFAST to 0.25, PlanMeal.LUNCH to 0.35, PlanMeal.DINNER to 0.30, PlanMeal.SNACKS to 0.10)

    fun bmr(p: PlanProfile): Double? {
        val w = p.weightKg?.takeIf { it in 30.0..300.0 } ?: return null
        val h = p.heightCm?.takeIf { it in 120.0..240.0 } ?: return null
        val a = p.age?.takeIf { it in 14..100 } ?: return null
        val offset = when (p.male) { true -> 5.0; false -> -161.0; null -> if (p.otherSex) -78.0 else return null }
        return 10 * w + 6.25 * h - 5 * a + offset
    }

    fun r10(v: Double) = (v / 10).roundToInt() * 10
    fun r5(v: Double) = (v / 5).roundToInt() * 5

    fun formula(p: PlanProfile, activity: PlanActivity, goal: PlanGoal): PlanFormula? {
        val b = bmr(p) ?: return null
        val tdee = b * activity.factor
        val floorK = when { p.male == true -> 1500; p.otherSex -> 1350; else -> 1200 }
        val raw = tdee + goal.kcalDelta
        val target = r10(maxOf(raw, floorK.toDouble()))
        val w = p.weightKg!!; val h = p.heightCm!!; val a = p.age!!
        val sexPart = when { p.male == true -> "+ 5"; p.otherSex -> "− 78 (male / female average)"; else -> "− 161" }
        val line = "BMR = 10 × ${fmt(w)} kg + 6.25 × ${fmt(h)} cm − 5 × $a $sexPart = ${b.roundToInt()} kcal · × ${activity.factor} (${activity.label.lowercase()}) = ${tdee.roundToInt()} kcal" +
            when (goal) { PlanGoal.LOSE -> " − 500"; PlanGoal.GAIN -> " + 300"; else -> "" } + " → $target kcal" + if (raw < floorK) " (floor $floorK)" else ""
        return PlanFormula(b.roundToInt(), tdee.roundToInt(), target, raw < floorK, line)
    }

    private fun fmt(v: Double) = if (v % 1.0 == 0.0) v.toInt().toString() else String.format(java.util.Locale.US, "%.1f", v)

    /** Macros for [kcal]: protein by g/kg, fat 27 % (≥ 0.6 g/kg), carbs the rest (never negative). */
    fun macros(kcal: Int, weightKg: Double?, goal: PlanGoal): Triple<Int, Int, Int> {
        val w = weightKg?.takeIf { it in 30.0..300.0 }
        val protein = if (w != null) w * goal.proteinPerKg else kcal * 0.25 / 4
        val fat = maxOf(kcal * 0.27 / 9, (w ?: 0.0) * 0.6)
        val carbs = ((kcal - protein * 4 - fat * 9) / 4).coerceAtLeast(0.0)
        return Triple(r5(protein), r5(carbs), r5(fat))
    }

    /** kcal per meal from fractions (normalised), rounded to 10, the rounding error folded into the biggest meal. */
    fun split(kcal: Int, fractions: Map<PlanMeal, Double>): Map<PlanMeal, Int> {
        val tot = fractions.values.filter { it > 0 }.sum().takeIf { it > 0 } ?: return split(kcal, DEFAULT_SPLIT)
        val m = PlanMeal.entries.associateWith { r10(kcal * (fractions[it]?.coerceAtLeast(0.0) ?: 0.0) / tot) }.toMutableMap()
        val diff = kcal - m.values.sum()
        val big = m.maxByOrNull { it.value }!!.key
        m[big] = m.getValue(big) + diff
        return m
    }

    fun fractions(plan: MealPlan): Map<PlanMeal, Double> {
        val tot = plan.meals.values.sum().toDouble()
        return if (tot <= 0) DEFAULT_SPLIT else PlanMeal.entries.associateWith { plan.mealKcal(it) / tot }
    }

    /** A formula plan (null when the profile is incomplete). */
    fun fromProfile(p: PlanProfile, activity: PlanActivity, goal: PlanGoal, split: Map<PlanMeal, Double> = DEFAULT_SPLIT, now: Long = 0): MealPlan? {
        val f = formula(p, activity, goal) ?: return null
        val (pr, c, fa) = macros(f.target, p.weightKg, goal)
        return MealPlan(f.target, pr, c, fa, split(f.target, split), goal, activity, MealPlan.SRC_FORMULA, null, now)
    }

    /**
     * A plan with hand-edited numbers. Blank macros are balanced from the rest ([macros]); a kcal change re-splits meals
     * by the current fractions.
     */
    fun custom(base: MealPlan, kcal: Int, proteinG: Int?, carbsG: Int?, fatG: Int?, weightKg: Double?, now: Long): MealPlan {
        val k = kcal.coerceIn(800, 6000)
        val def = macros(k, weightKg, base.goal)
        val p = proteinG ?: def.first; val f = fatG ?: def.third
        val c = carbsG ?: r5(((k - p * 4 - f * 9) / 4.0).coerceAtLeast(0.0))
        return base.copy(kcal = k, proteinG = p, carbsG = c, fatG = f, meals = split(k, fractions(base)), source = MealPlan.SRC_CUSTOM, updatedAt = now)
    }

    /** The coach's mealplan card as a plan: meal kcal kept when they add up (±15 %), else re-split by the default fractions. */
    fun fromCoach(kcal: Int, proteinG: Int, carbsG: Int, fatG: Int, meals: Map<String, Int>, note: String?, base: MealPlan?, weightKg: Double?, now: Long): MealPlan {
        val k = kcal.coerceIn(800, 6000)
        val def = macros(k, weightKg, base?.goal ?: PlanGoal.MAINTAIN)
        val byMeal = PlanMeal.entries.associateWith { meals[it.id] ?: 0 }
        val sum = byMeal.values.sum()
        val split = if (sum > 0 && kotlin.math.abs(sum - k) <= k * 0.15) split(k, byMeal.mapValues { it.value.toDouble() }) else split(k, DEFAULT_SPLIT)
        val goal = note?.let { n -> PlanGoal.entries.firstOrNull { n.contains(it.label, true) || n.contains(it.id, true) } } ?: base?.goal ?: PlanGoal.MAINTAIN
        return MealPlan(k, proteinG.takeIf { it > 0 } ?: def.first, carbsG.takeIf { it > 0 } ?: def.second, fatG.takeIf { it > 0 } ?: def.third,
            split, goal, base?.activity ?: PlanActivity.LIGHT, MealPlan.SRC_COACH, note, now)
    }

    /**
     * Which slot a logged meal counts toward: its own meal type, else by local clock time (before 10:30 breakfast,
     * before 15:30 lunch, before 18:00 snack, else dinner).
     */
    fun slotOf(type: MealType, ts: Long, zone: ZoneId): PlanMeal = when (type) {
        MealType.BREAKFAST -> PlanMeal.BREAKFAST; MealType.LUNCH -> PlanMeal.LUNCH; MealType.DINNER -> PlanMeal.DINNER; MealType.SNACK -> PlanMeal.SNACKS
        MealType.UNKNOWN -> {
            val t = Instant.ofEpochMilli(ts).atZone(zone).toLocalTime(); val m = t.hour * 60 + t.minute
            when { m < 630 -> PlanMeal.BREAKFAST; m < 930 -> PlanMeal.LUNCH; m < 1080 -> PlanMeal.SNACKS; else -> PlanMeal.DINNER }
        }
    }

    /** One logged meal reduced to what the plan reads. */
    data class Logged(val ts: Long, val type: MealType, val kcal: Double?, val proteinG: Double?, val carbsG: Double?, val fatG: Double?)

    fun logged(records: List<LogRecord>): List<Logged> = records.mapNotNull { r ->
        val m = r.payload as? Meal ?: return@mapNotNull null
        if (r.deletedAt != null) return@mapNotNull null
        val t = m.effectiveTotals
        Logged(r.ts, m.mealType, t.kcal, t.proteinG, t.carbsG, t.fatG)
    }

    fun day(date: LocalDate, plan: MealPlan?, meals: List<Logged>, zone: ZoneId): DayVsPlan {
        val today = meals.filter { Instant.ofEpochMilli(it.ts).atZone(zone).toLocalDate() == date }
        val by = today.groupBy { slotOf(it.type, it.ts, zone) }
        val slots = PlanMeal.entries.map { s -> val l = by[s].orEmpty(); SlotProgress(s, plan?.mealKcal(s) ?: 0, l.sumOf { it.kcal ?: 0.0 }, l.size) }
        return DayVsPlan(date, plan, slots, today.sumOf { it.kcal ?: 0.0 }, today.sumOf { it.proteinG ?: 0.0 }, today.sumOf { it.carbsG ?: 0.0 },
            today.sumOf { it.fatG ?: 0.0 }, today.size)
    }

    /** "On plan" within ±10 %, else "210 under" / "180 over" (past days say under/over, never "left"). */
    fun verdict(actual: Double, target: Int): String {
        if (target <= 0) return ""
        val d = (actual - target).roundToInt()
        return when {
            kotlin.math.abs(d) <= target * 0.10 -> "On plan"
            d < 0 -> "${-d} under"
            else -> "$d over"
        }
    }
}

/**
 * Plan history: each saved plan applies from its day on, so yesterday is compared with the plan that held yesterday
 * even after today's change. Kept as a JSON array of {from, plan}; at most 60 entries.
 */
data class PlanHistory(val entries: List<Pair<LocalDate, MealPlan>> = emptyList()) {
    fun planFor(d: LocalDate): MealPlan? = entries.filter { !it.first.isAfter(d) }.maxByOrNull { it.first }?.second
    val current: MealPlan? get() = entries.maxByOrNull { it.first }?.second

    fun with(from: LocalDate, plan: MealPlan): PlanHistory = PlanHistory((entries.filter { it.first != from } + (from to plan)).sortedBy { it.first }.takeLast(60))
    fun cleared(from: LocalDate): PlanHistory = PlanHistory(entries.filter { it.first.isBefore(from) })

    fun encode(): String = JSONArray(entries.map { (d, p) -> JSONObject().put("from", d.toString()).put("plan", p.toJson()) }).toString()

    companion object {
        fun decode(s: String?): PlanHistory = runCatching {
            val a = JSONArray(s ?: return PlanHistory())
            PlanHistory((0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val d = runCatching { LocalDate.parse(o.getString("from")) }.getOrNull() ?: return@mapNotNull null
                MealPlan.fromJson(o.optJSONObject("plan"))?.let { d to it }
            }.sortedBy { it.first })
        }.getOrDefault(PlanHistory())
    }
}
