package com.deb.pulse.live

import com.deb.pulse.log.MealType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM tests for the Live tool layer: declaration shape and argument parsing (no storage). */
class LiveToolsTest {

    @Test fun logMealIsDeclaredWithRequiredNameAndKcal() {
        val fn = LiveTools.declarations().getJSONArray("functionDeclarations").getJSONObject(0)
        assertEquals("log_meal", fn.getString("name"))
        val required = fn.getJSONObject("parameters").getJSONArray("required")
        assertEquals("name", required.getString(0))
        assertEquals("kcal", required.getString(1))
    }

    @Test fun mealFromParsesAllFields() {
        val meal = LiveTools.mealFrom(
            JSONObject()
                .put("name", "Cup of milk tea")
                .put("kcal", 60)
                .put("protein_g", 2.5)
                .put("carbs_g", 9)
                .put("fat_g", 2)
                .put("meal_type", "breakfast")
        )!!
        assertEquals(MealType.BREAKFAST, meal.mealType)
        val item = meal.items.single()
        assertEquals("Cup of milk tea", item.name)
        assertEquals(60.0, item.kcal!!, 0.0)
        assertEquals(2.5, item.proteinG!!, 0.0)
        assertEquals(60.0, meal.effectiveTotals.kcal!!, 0.0)
    }

    @Test fun mealWithoutNameOrKcalIsRejected() {
        assertNull(LiveTools.mealFrom(JSONObject().put("kcal", 100)))
        assertNull(LiveTools.mealFrom(JSONObject().put("name", "Tea")))
        assertNull(LiveTools.mealFrom(JSONObject().put("name", "  ").put("kcal", 100)))
        assertNull(LiveTools.mealFrom(JSONObject().put("name", "Tea").put("kcal", -5)))
    }

    @Test fun unknownMealTypeFallsBackToUnknown() {
        val meal = LiveTools.mealFrom(JSONObject().put("name", "Apple").put("kcal", 80).put("meal_type", "brunch"))!!
        assertEquals(MealType.UNKNOWN, meal.mealType)
    }

    @Test fun unknownToolReportsFailure() {
        val r = LiveTools.unknownTool("launch_rockets")
        assertEquals(false, r.getBoolean("ok"))
        assertTrue(r.getString("error").contains("launch_rockets"))
    }

    @Test fun memoryToolsAreDeclared() {
        val arr = LiveTools.declarations().getJSONArray("functionDeclarations")
        val names = (0 until arr.length()).map { arr.getJSONObject(it).getString("name") }
        assertTrue(names.contains(LiveTools.LOG_MEAL))
        assertTrue(names.contains(LiveTools.REMEMBER_FACT))
        assertTrue(names.contains(LiveTools.FORGET_FACT))
    }
}
