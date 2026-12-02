package com.deb.pulse.live

import android.content.Context
import com.deb.pulse.data.hcwrite.HcLogWriter
import com.deb.pulse.data.store.LogStore
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.Meal
import com.deb.pulse.log.MealItem
import com.deb.pulse.log.MealType
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.Validate
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Tools the Live model can call. The model only *requests* a log; the app validates the arguments, writes the
 * record through the same store and Health Connect writer the meal screen uses, and returns the real result.
 * The model is told to say "logged" only after an ok result, so a claim can never happen without a saved record.
 */
object LiveTools {
    const val LOG_MEAL = "log_meal"
    const val REMEMBER_FACT = "remember_fact"
    const val FORGET_FACT = "forget_fact"

    /** The `tools` entry for the setup message (one tool block holding every function declaration). */
    fun declarations(): JSONObject {
        val numberProp = { desc: String -> JSONObject().put("type", "NUMBER").put("description", desc) }
        val logMeal = JSONObject()
            .put("name", LOG_MEAL)
            .put(
                "description",
                "Save a meal or drink the user has eaten or is eating to their Pulse food log. " +
                    "Call this ONLY when the user asks you to log, save or add it. Estimate the numbers from what you " +
                    "see or hear. Pass a single best estimate, not a range."
            )
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject()
                            .put("name", JSONObject().put("type", "STRING").put("description", "Short name, e.g. 'Cup of milk tea'"))
                            .put("kcal", numberProp("Estimated kilocalories"))
                            .put("protein_g", numberProp("Estimated protein in grams"))
                            .put("carbs_g", numberProp("Estimated carbohydrate in grams"))
                            .put("fat_g", numberProp("Estimated fat in grams"))
                            .put(
                                "meal_type",
                                JSONObject().put("type", "STRING")
                                    .put("enum", JSONArray(listOf("breakfast", "lunch", "dinner", "snack")))
                                    .put("description", "Which meal this is, if the user said")
                            )
                    )
                    .put("required", JSONArray().put("name").put("kcal"))
            )
        val rememberFact = JSONObject()
            .put("name", REMEMBER_FACT)
            .put(
                "description",
                "Save a concise, lasting personal fact about the user (e.g. dietary preference, wake-up time, " +
                    "fitness goal, or injury) to local Pulse memory for future conversations."
            )
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject().put(
                            "fact",
                            JSONObject().put("type", "STRING").put("description", "Short, standalone fact, e.g. 'Vegetarian' or 'Wakes up at 7:00 AM'")
                        )
                    )
                    .put("required", JSONArray().put("fact"))
            )
        val forgetFact = JSONObject()
            .put("name", FORGET_FACT)
            .put(
                "description",
                "Remove a saved personal fact from local Pulse memory when the user asks you to forget it."
            )
            .put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put(
                        "properties",
                        JSONObject().put(
                            "query",
                            JSONObject().put("type", "STRING").put("description", "Keyword or phrase matching the memory to remove")
                        )
                    )
                    .put("required", JSONArray().put("query"))
            )
        return JSONObject().put(
            "functionDeclarations",
            JSONArray().put(logMeal).put(rememberFact).put(forgetFact)
        )
    }

    /** Parses the model's arguments into a [Meal]. Null when the name or calories are missing. */
    fun mealFrom(args: JSONObject): Meal? {
        val name = args.optString("name").trim()
        val kcal = args.optDouble("kcal", Double.NaN).takeUnless { it.isNaN() || it < 0 }
        if (name.isEmpty() || kcal == null) return null
        fun grams(key: String) = args.optDouble(key, Double.NaN).takeUnless { it.isNaN() || it < 0 }
        val type = when (args.optString("meal_type").lowercase()) {
            "breakfast" -> MealType.BREAKFAST
            "lunch" -> MealType.LUNCH
            "dinner" -> MealType.DINNER
            "snack" -> MealType.SNACK
            else -> MealType.UNKNOWN
        }
        val item = MealItem(
            name = name,
            kcal = kcal,
            proteinG = grams("protein_g"),
            carbsG = grams("carbs_g"),
            fatG = grams("fat_g"),
        )
        return Meal(mealType = type, items = listOf(item), aiModel = LiveProtocol.MODEL_ID)
    }

    /** What was saved, for the on-screen confirmation with Undo. */
    data class Logged(val recordId: String, val summary: String)

    /**
     * Runs one `log_meal` call. Returns the JSON result sent back to the model, plus the saved record (null on failure).
     */
    suspend fun logMeal(ctx: Context, args: JSONObject, now: Long = System.currentTimeMillis()): Pair<JSONObject, Logged?> {
        val meal = mealFrom(args) ?: return failed("Need a meal name and calories.") to null
        val rec = LogRecords.create(
            meal, now, now, ZoneId.systemDefault(), SourceType.AI_ESTIMATE_EDITED, "Logged by voice in Pulse Live", null
        )
        Validate.record(rec, now).errors.firstOrNull()?.let { return failed(it.message) to null }
        return try {
            val saved = LogStore.get(ctx).save(rec)
            runCatching { HcLogWriter.get(ctx).writeNow(saved) }
            val item = meal.items.first()
            val kcal = meal.effectiveTotals.kcal?.roundToInt()
            val summary = listOfNotNull(item.name, kcal?.let { "$it kcal" }).joinToString(" \u00B7 ")
            val result = JSONObject().put("ok", true).put("logged", item.name).put("kcal", kcal ?: JSONObject.NULL)
            result to Logged(saved.id, summary)
        } catch (e: Exception) {
            failed("Couldn't save the meal: ${e.message ?: e.javaClass.simpleName}") to null
        }
    }

    fun rememberFact(ctx: Context, args: JSONObject): JSONObject {
        val fact = args.optString("fact").trim()
        val saved = com.deb.pulse.coach.CoachMemory.remember(com.deb.pulse.coach.CoachPrefs(ctx).kv, fact, "live")
            ?: return failed("Need a non-empty fact to remember.")
        return JSONObject().put("ok", true).put("remembered", saved.fact)
    }

    fun forgetFact(ctx: Context, args: JSONObject): JSONObject {
        val query = args.optString("query").trim()
        if (query.length < 2) return failed("Need a longer keyword to match a memory.")
        val removed = com.deb.pulse.coach.CoachMemory.forget(com.deb.pulse.coach.CoachPrefs(ctx).kv, query)
        return JSONObject().put("ok", true).put("removed", removed)
    }

    fun unknownTool(name: String): JSONObject = failed("Pulse has no tool called $name.")

    private fun failed(message: String?): JSONObject =
        JSONObject().put("ok", false).put("error", message ?: "Unknown error")
}
