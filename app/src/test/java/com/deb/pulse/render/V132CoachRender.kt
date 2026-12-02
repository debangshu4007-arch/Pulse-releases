package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.ReplyStyle
import com.deb.pulse.log.HistoryEntry
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.Meal
import com.deb.pulse.log.MealItem
import com.deb.pulse.log.MealPlanMath
import com.deb.pulse.log.MealTotals
import com.deb.pulse.log.MealType
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.PlanActivity
import com.deb.pulse.log.PlanGoal
import com.deb.pulse.log.PlanHistory
import com.deb.pulse.log.PlanProfile
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.ui.ChatMsg
import com.deb.pulse.ui.ChatUi
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.log.MealPlanSection
import com.deb.pulse.ui.log.MetricHistoryScreen
import com.deb.pulse.ui.screens.AiCoachSettings
import com.deb.pulse.ui.screens.AskPulseActions
import com.deb.pulse.ui.screens.AskPulseScreen
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * v1.3.2 coach (roadmap/v1.3.2/coach.md): Ask Pulse with a Visual day plan and a meal plan, the Plain reply (with the
 * one-time style question), a cut-off reply with Continue, the meal plan on Meals, and Settings › Reply style, in
 * Pulse and Frutiger Aero (light). Run with -Ppulse.renderOut=design/screens-v1.3.2/coach.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V132CoachRender : RenderBase() {
    @After fun reset() = ThemeController.resetForTest()

    private val ist = ZoneId.of("Asia/Calcutta")
    private val now = Clock.fixed(LocalDateTime.of(2026, 11, 1, 10, 28).atZone(ist).toInstant(), ist)
    private fun t(h: Int, m: Int) = LocalDateTime.of(2026, 11, 1, h, m).atZone(ist).toInstant().toEpochMilli()
    private val coach = CoachUi(hasKey = true, maskedKey = "•••• 9f2c", styleAsked = true, planOfferDone = true)

    private val dayPlan = """
## Today at a glance
Recovery is **47 %**, in the yellow: HRV 85 ms against your 86 ms baseline, resting HR 68 bpm against your usual 66.

```pulse
{"type":"stat","label":"Recovery","value":"47","unit":"%","delta":"-12 vs your 30-day average","tone":"down"}
```

```pulse
{"type":"progress","label":"Strain so far","value":3.2,"target":11.5,"unit":""}
```

## Your day
```pulse
{"type":"steps","items":[{"title":"Easy zone 2 ride","detail":"30-40 min, heart rate under 140 bpm","meta":"18:00"},{"title":"Core and glutes","detail":"Planks, dead bugs, hip thrusts. Skip heavy hinging: your lower back is still loaded from Thursday.","meta":"20 min"},{"title":"Wind down","detail":"Screens off, lights low","meta":"22:30"}]}
```

```pulse
{"type":"split","title":"Time in heart-rate zones today","unit":"min","items":[{"label":"Zone 1","value":42},{"label":"Zone 2","value":31},{"label":"Zone 3","value":9},{"label":"Zone 4","value":2}]}
```

- Strain target **10-13**
- In bed by **23:00** to cut the 46 min of sleep debt
""".trimIndent()

    private val mealPlan = """
## Your meal plan
Built for **maintain** at 65 kg and a light activity week, from your Mifflin-St Jeor numbers (BMR 1,609 kcal × 1.375).

```pulse
{"type":"mealplan","kcal":2210,"protein_g":105,"carbs_g":300,"fat_g":65,"meals":{"breakfast":550,"lunch":780,"dinner":660,"snacks":220},"note":"Maintain"}
```

## How to hit it
1. Breakfast: eggs or paneer bhurji with two rotis, 25 g protein.
2. Lunch is the big meal: rice, dal, a palm of chicken or tofu.
3. Keep snacks to fruit and curd, about 220 kcal.

```pulse
{"type":"table","columns":["Meal","kcal","Protein"],"rows":[["Breakfast","550","25 g"],["Lunch","780","35 g"],["Dinner","660","35 g"],["Snacks","220","10 g"]]}
```
""".trimIndent()

    private val plainReply = "Plan for a moderate day: recovery is 47 %, HRV is 85 ms against your 86 ms baseline and resting heart rate is 68 bpm against your usual 66. " +
        "Your strain is 3.2 so far against a target of 10-13, so you have room for an easy cardio session or a light upper-body workout. " +
        "Skip heavy hinging because your lower back is still loaded from Thursday's deadlifts, and aim to be in bed by 23:00."

    private fun theme(preset: String) = ThemeController.resetForTest(null, ThemeConfig(presetId = preset, basePresetId = preset))

    private fun chat(preset: String, name: String, ui: ChatUi, c: CoachUi = coach, ms: Long = 1800) {
        theme(preset)
        show { AskPulseScreen(ui, c, null, {}, {}, {}, {}, clock = now, actions = AskPulseActions(onSaveRoutine = { _, _, _ -> }, onSaveMealPlan = { _, _, _ -> })) }
        shot(name, ms)
    }

    private fun visualDay() = ChatUi(listOf(ChatMsg(1, "user", "How should I plan the day?", at = t(10, 26)), ChatMsg(2, "assistant", dayPlan, at = t(10, 27))))
    private fun visualMeal() = ChatUi(listOf(ChatMsg(1, "user", "Build me a meal plan", at = t(10, 26)), ChatMsg(2, "assistant", mealPlan, at = t(10, 27))))
    private fun plain() = ChatUi(listOf(ChatMsg(1, "user", "How should I plan the day?", at = t(10, 26)), ChatMsg(2, "assistant", plainReply, at = t(10, 27))))
    private fun cut() = ChatUi(listOf(ChatMsg(1, "user", "How should I plan the day?", at = t(10, 26)),
        ChatMsg(2, "assistant", plainReply.substringBefore(" because your lower back"), at = t(10, 27), truncated = true)))

    @Config(qualifiers = "w393dp-h1750dp-xhdpi") @Test fun a1DayPlanPulse() = chat(Presets.PULSE, "01-visual-day-plan-pulse", visualDay())
    @Config(qualifiers = "w393dp-h1750dp-xhdpi") @Test fun a2DayPlanFrutiger() = chat(Presets.FRUTIGER_AERO, "02-visual-day-plan-frutiger", visualDay())
    @Config(qualifiers = "w393dp-h1500dp-xhdpi") @Test fun a3MealPlanPulse() = chat(Presets.PULSE, "03-visual-meal-plan-pulse", visualMeal())
    @Config(qualifiers = "w393dp-h1500dp-xhdpi") @Test fun a4MealPlanFrutiger() = chat(Presets.FRUTIGER_AERO, "04-visual-meal-plan-frutiger", visualMeal())
    @Test fun a5PlainPulse() = chat(Presets.PULSE, "05-plain-reply-style-question-pulse", plain(), coach.copy(styleAsked = false))
    @Test fun a6PlainFrutiger() = chat(Presets.FRUTIGER_AERO, "06-plain-reply-style-question-frutiger", plain(), coach.copy(styleAsked = false))
    @Test fun a7CutPulse() = chat(Presets.PULSE, "07-cut-off-continue-pulse", cut())
    @Test fun a8FirstRunPulse() = chat(Presets.PULSE, "08-first-run-plan-offer-pulse", ChatUi(), coach.copy(planOfferDone = false))

    // ------------------------------------------------------------------ Meals

    private fun meal(type: MealType, day: LocalDate, h: Int, m: Int, name: String, kcal: Double, p: Double, c: Double, f: Double, z: ZoneId) =
        LogRecords.create(Meal(type, listOf(MealItem(name, kcal = kcal, proteinG = p, carbsG = c, fatG = f)), MealTotals(kcal, p, c, f)),
            day.atTime(h, m).atZone(z).toInstant().toEpochMilli(), System.currentTimeMillis(), z, SourceType.AI_ESTIMATE_EDITED)

    private fun meals(preset: String, name: String) {
        theme(preset)
        val z = ZoneId.systemDefault()
        val today = LocalDate.now(z)
        val y = today.minusDays(1)
        val recs = listOf(
            meal(MealType.BREAKFAST, today, 8, 10, "Paneer bhurji, 2 rotis", 520.0, 26.0, 48.0, 22.0, z),
            meal(MealType.LUNCH, today, 13, 20, "Rice, dal, chicken curry", 610.0, 34.0, 78.0, 16.0, z),
            meal(MealType.BREAKFAST, y, 8, 30, "Eggs, toast", 390.0, 22.0, 30.0, 18.0, z),
            meal(MealType.LUNCH, y, 13, 40, "Shawarma wrap", 620.0, 28.0, 64.0, 26.0, z),
            meal(MealType.SNACK, y, 17, 0, "Fresh ginger soda", 120.0, 0.0, 30.0, 0.0, z),
            meal(MealType.DINNER, y, 21, 0, "Biryani", 840.0, 30.0, 110.0, 28.0, z),
        )
        val prof = PlanProfile(65.0, 175.0, 28, true)
        val plan = MealPlanMath.fromProfile(prof, PlanActivity.LIGHT, PlanGoal.MAINTAIN, now = 1L)!!
        val hist = PlanHistory().with(today.minusDays(3), plan)
        val logged = MealPlanMath.logged(recs)
        show {
            MetricHistoryScreen(MetricKey.MEAL, recs.sortedByDescending { it.ts }.map { HistoryEntry(it) }, UnitSystem.METRIC, System.currentTimeMillis(), {}, {}, {},
                secondaryAction = "Type it in" to {},
                top = { MealPlanSection(MealPlanMath.day(today, hist.planFor(today), logged, z), MealPlanMath.day(y, hist.planFor(y), logged, z), {}, {}) })
        }
        shot(name, 1800)
    }

    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun m1MealsPulse() = meals(Presets.PULSE, "09-meals-plan-pulse")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun m2MealsFrutiger() = meals(Presets.FRUTIGER_AERO, "10-meals-plan-frutiger")

    @Test fun m3MealsEmptyPulse() {
        theme(Presets.PULSE)
        val z = ZoneId.systemDefault(); val today = LocalDate.now(z)
        show {
            MetricHistoryScreen(MetricKey.MEAL, emptyList(), UnitSystem.METRIC, System.currentTimeMillis(), {}, {}, {}, secondaryAction = "Type it in" to {},
                top = { MealPlanSection(MealPlanMath.day(today, null, emptyList(), z), null, {}, {}) })
        }
        shot("11-meals-no-plan-pulse", 1800)
    }

    // ------------------------------------------------------------------ Settings

    private fun settings(preset: String, name: String, st: ReplyStyle) {
        theme(preset)
        show {
            Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page).statusBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp)) {
                AiCoachSettings(coach.copy(replyStyle = st, modelId = "claude-haiku-5-5"), {}, {}, {}, {}, {}, {})
            }
        }
        shot(name, 1500)
    }

    @Config(qualifiers = "w393dp-h1600dp-xhdpi") @Test fun s1SettingsPulse() = settings(Presets.PULSE, "12-settings-reply-style-pulse", ReplyStyle.PLAIN)
    @Config(qualifiers = "w393dp-h1600dp-xhdpi") @Test fun s2SettingsFrutiger() = settings(Presets.FRUTIGER_AERO, "13-settings-reply-style-frutiger", ReplyStyle.VISUAL)
}
