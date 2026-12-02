package com.deb.pulse.ui.log

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.log.DayVsPlan
import com.deb.pulse.log.MealPlan
import com.deb.pulse.log.MealPlanMath
import com.deb.pulse.log.PlanActivity
import com.deb.pulse.log.PlanGoal
import com.deb.pulse.log.PlanMeal
import com.deb.pulse.log.PlanProfile
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.screens.MacroChip
import com.deb.pulse.ui.screens.PlanBar
import com.deb.pulse.ui.screens.SegmentBar
import com.deb.pulse.ui.screens.segmentColors
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt

/**
 * v1.3.2 Meals › meal plan (roadmap/v1.3.2/coach.md). Pattern borrowed from the apps Deb compared:
 *  - MyFitnessPal's one equation up top ("1,240 of 2,150 kcal · 910 left") and Premium's calorie goals by meal
 *    (a target per breakfast / lunch / dinner / snacks, so the course correction happens at lunch, not at bedtime);
 *  - MacroFactor / Cronometer macro rows: bold consumed over the lighter target, a bar per macro;
 *  - MacroFactor / Fit Shapes past days: yesterday says "under" / "over" / "on plan", never "left".
 * Stateless: [LogHost] feeds it from [MealPlanStore] and the meal history.
 */
@Composable
fun MealPlanSection(today: DayVsPlan, yesterday: DayVsPlan?, onEdit: () -> Unit, onAskCoach: (() -> Unit)?, modifier: Modifier = Modifier) {
    val plan = today.plan
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (plan == null) EmptyPlanCard(onEdit, onAskCoach)
        else {
            TodayPlanCard(today, plan, onEdit)
            if (yesterday?.plan != null && (yesterday.meals > 0)) YesterdayCard(yesterday, yesterday.plan)
        }
    }
}

@Composable
private fun PlanCard(content: @Composable () -> Unit) {
    val a = logAtmos(com.deb.pulse.log.MetricKey.MEAL)
    GlassCard(Modifier.fillMaxWidth(), a = a, glow = 0.22f, padding = 16.dp) { content() }
}

@Composable
private fun Header(title: String, action: String?, onAction: (() -> Unit)?) {
    val tk = PulseTheme.tokens
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(tk.look.label(title), style = PulseTheme.type.overline.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) PulseButton(action, onAction, kind = ButtonKind.Secondary, height = 36.dp)
    }
}

private fun k(v: Double) = String.format(Locale.US, "%,d", v.roundToInt())
private fun k(v: Int) = String.format(Locale.US, "%,d", v)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyPlanCard(onEdit: () -> Unit, onAskCoach: (() -> Unit)?) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    PlanCard {
        Column {
            Header("Meal plan", null, null)
            Text("Set daily targets", style = type.title.copy(fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = tk.text.primary), modifier = Modifier.padding(top = 4.dp))
            Text("Calories, protein, carbs and fat from your profile and goal, split across breakfast, lunch, dinner and snacks. Then each meal shows planned vs logged.",
                style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = 4.dp))
            FlowRow(Modifier.padding(top = PulseSpace.x3), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PulseButton("Set up plan", onEdit, kind = ButtonKind.Secondary, height = 44.dp) // v1.3.2: Snap a meal is the page's one primary
                if (onAskCoach != null) PulseButton("Ask Pulse to build one", onAskCoach, kind = ButtonKind.Secondary, height = 44.dp)
            }
        }
    }
}

@Composable
private fun TodayPlanCard(d: DayVsPlan, plan: MealPlan, onEdit: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val accent = tk.readable(logAtmos(com.deb.pulse.log.MetricKey.MEAL).hi, 3.0)
    val left = plan.kcal - d.kcal.roundToInt()
    PlanCard {
        Column {
            Header("Today's plan", "Edit", onEdit)
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 2.dp)) {
                Text(k(d.kcal), style = type.hero.copy(fontSize = 40.sp, lineHeight = 44.sp, color = tk.text.primary), maxLines = 1, softWrap = false)
                Text(" of ${k(plan.kcal)} kcal", style = type.title.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 6.dp).weight(1f))
                Text(if (left >= 0) "${k(left)} left" else "${k(-left)} over", style = type.labelL.copy(color = if (left >= 0) tk.text.primary else tk.readable(tk.status.warn), fontFeatureSettings = "tnum"),
                    maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 8.dp))
            }
            PlanBar((d.kcal / plan.kcal).toFloat(), accent, Modifier.padding(top = 6.dp), height = 10.dp, over = left < 0)
            Row(Modifier.fillMaxWidth().padding(top = PulseSpace.x3), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MacroProgress("Protein", d.proteinG, plan.proteinG, tk.chart.protein, Modifier.weight(1f))
                MacroProgress("Carbs", d.carbsG, plan.carbsG, tk.chart.carbs, Modifier.weight(1f))
                MacroProgress("Fat", d.fatG, plan.fatG, tk.chart.fat, Modifier.weight(1f))
            }
            Spacer(Modifier.height(PulseSpace.x3))
            Box(Modifier.fillMaxWidth().height(1.dp).background(tk.glass.line(0.10f)))
            Spacer(Modifier.height(PulseSpace.x2))
            d.slots.forEach { s ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s.meal.label, style = type.labelL.copy(color = tk.text.primary), modifier = Modifier.weight(1f), maxLines = 1)
                        Text(if (s.entries == 0) "— / ${k(s.targetKcal)}" else "${k(s.loggedKcal)} / ${k(s.targetKcal)}",
                            style = type.bodyS.copy(color = if (s.entries == 0) tk.text.secondary else tk.text.primary, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
                        Text(" kcal", style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
                    }
                    PlanBar(s.fraction, accent, Modifier.padding(top = 6.dp), height = 6.dp, over = s.fraction > 1.05f)
                }
            }
            Text(planSource(plan), style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
        }
    }
}

private fun planSource(p: MealPlan) = when (p.source) {
    MealPlan.SRC_COACH -> "Set by Pulse coach" + (p.note?.let { " · $it" } ?: "")
    MealPlan.SRC_CUSTOM -> "Your own targets · ${p.goal.label.lowercase()}"
    else -> "Mifflin-St Jeor · ${p.goal.label.lowercase()} · ${p.activity.label.lowercase()}"
}

@Composable
private fun MacroProgress(label: String, g: Double, target: Int, color: Color, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Column(modifier) {
        Text(label, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(g.roundToInt().toString(), style = type.labelL.copy(color = tk.text.primary, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false)
            Text(" / $target g", style = type.bodyS.copy(color = tk.text.secondary, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        PlanBar(if (target > 0) (g / target).toFloat() else 0f, color, Modifier.padding(top = 4.dp), height = 5.dp)
    }
}

@Composable
private fun YesterdayCard(d: DayVsPlan, plan: MealPlan) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val verdict = MealPlanMath.verdict(d.kcal, plan.kcal)
    val vColor = if (verdict == "On plan") tk.readable(tk.status.success) else tk.text.primary
    PlanCard {
        Column {
            Header("Yesterday · plan vs actual", null, null)
            Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 2.dp)) {
                Text(k(d.kcal), style = type.big.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                Text(" of ${k(plan.kcal)} kcal", style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 4.dp).weight(1f))
                Text(verdict, style = type.labelL.copy(color = vColor, fontFeatureSettings = "tnum"), maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 4.dp))
            }
            Spacer(Modifier.height(PulseSpace.x2))
            Row(Modifier.fillMaxWidth()) {
                listOf("Meal", "Plan", "Actual", "").forEachIndexed { i, h ->
                    Text(h, style = type.labelM.copy(color = tk.text.secondary), modifier = Modifier.weight(if (i == 0) 1.3f else 1f), textAlign = if (i == 0) TextAlign.Start else TextAlign.End, maxLines = 1)
                }
            }
            d.slots.forEach { s ->
                Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(1.dp).background(tk.glass.line(0.08f)))
                Row(Modifier.fillMaxWidth().heightIn(min = 28.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(s.meal.label, style = type.body.copy(color = tk.text.primary), modifier = Modifier.weight(1.3f), maxLines = 1)
                    Text(k(s.targetKcal), style = type.body.copy(color = tk.text.secondary, fontFeatureSettings = "tnum"), modifier = Modifier.weight(1f), textAlign = TextAlign.End, maxLines = 1)
                    Text(if (s.entries == 0) "—" else k(s.loggedKcal), style = type.body.copy(color = tk.text.primary, fontFeatureSettings = "tnum"), modifier = Modifier.weight(1f), textAlign = TextAlign.End, maxLines = 1)
                    val dlt = (s.loggedKcal - s.targetKcal).roundToInt()
                    Text(if (s.entries == 0) "skipped" else if (kotlin.math.abs(dlt) <= s.targetKcal * 0.1) "✓" else (if (dlt > 0) "+" else "−") + k(kotlin.math.abs(dlt)),
                        style = type.bodyS.copy(color = if (s.entries > 0 && kotlin.math.abs(dlt) <= s.targetKcal * 0.1) tk.readable(tk.status.success) else tk.text.secondary, fontFeatureSettings = "tnum"),
                        modifier = Modifier.weight(1f), textAlign = TextAlign.End, maxLines = 1)
                }
            }
            Text("Protein ${d.proteinG.roundToInt()} of ${plan.proteinG} g · carbs ${d.carbsG.roundToInt()} of ${plan.carbsG} g · fat ${d.fatG.roundToInt()} of ${plan.fatG} g",
                style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x2))
        }
    }
}

// ----------------------------------------------------------------------------------------------------- editor

/**
 * The plan editor: goal and activity (Mifflin-St Jeor recalculates live, the formula is written out), editable kcal
 * and grams (blank = balanced from the rest, like Bevel's "balance macros"), and the per-meal split in %.
 * [profile] comes from the Profile screen's data (age, sex, height, weight); without it the numbers are typed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MealPlanEditor(current: MealPlan?, profile: PlanProfile, onSave: (MealPlan) -> Unit, onRemove: (() -> Unit)?, onDismiss: () -> Unit, now: Long = System.currentTimeMillis()) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    var goal by remember { mutableStateOf(current?.goal ?: PlanGoal.MAINTAIN) }
    var act by remember { mutableStateOf(current?.activity ?: PlanActivity.LIGHT) }
    val formula = MealPlanMath.formula(profile, act, goal)
    val auto = remember(goal, act, profile) { MealPlanMath.fromProfile(profile, act, goal, current?.let { MealPlanMath.fractions(it) } ?: MealPlanMath.DEFAULT_SPLIT, now) }
    var kcalT by remember { mutableStateOf((current?.kcal ?: auto?.kcal)?.toString() ?: "") }
    var pT by remember { mutableStateOf(current?.proteinG?.toString() ?: "") }
    var cT by remember { mutableStateOf(current?.carbsG?.toString() ?: "") }
    var fT by remember { mutableStateOf(current?.fatG?.toString() ?: "") }
    val split0 = current?.let { MealPlanMath.fractions(it) } ?: MealPlanMath.DEFAULT_SPLIT
    var pct by remember { mutableStateOf(PlanMeal.entries.associateWith { (split0[it]!! * 100).roundToInt().toString() }) }
    fun useFormula() { auto?.let { kcalT = it.kcal.toString(); pT = it.proteinG.toString(); cT = it.carbsG.toString(); fT = it.fatG.toString() } }
    LogSheet(onDismiss) { m ->
        LogSheetCard(logAtmos(com.deb.pulse.log.MetricKey.MEAL), m) {
            Column(Modifier.heightIn(max = 640.dp).verticalScroll(rememberScrollState())) {
                LogSheetHeader("Meal plan", "Daily targets")
                Spacer(Modifier.height(PulseSpace.x3))
                Text("Goal", style = type.bodyS.copy(color = tk.text.secondary))
                Spacer(Modifier.height(6.dp))
                LogSegmented(PlanGoal.entries.map { it.label }, PlanGoal.entries.indexOf(goal)) { goal = PlanGoal.entries[it] }
                Spacer(Modifier.height(PulseSpace.x3))
                Text("Activity · ${act.hint}", style = type.bodyS.copy(color = tk.text.secondary))
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlanActivity.entries.forEach { a -> Choice(a.label, a == act) { act = a } }
                }
                Spacer(Modifier.height(PulseSpace.x3))
                if (formula != null) {
                    Box(Modifier.fillMaxWidth().clip(PulseShapes.m).background(tk.glass.fill(0.05f)).border(1.dp, tk.glass.line(0.10f), PulseShapes.m).padding(PulseSpace.x3)) {
                        Column {
                            Text("${k(formula.target)} kcal suggested", style = type.labelL.copy(color = tk.text.primary, fontWeight = FontWeight.SemiBold))
                            Text(formula.line, style = type.bodyS.copy(color = tk.text.secondary, fontFeatureSettings = "tnum"), modifier = Modifier.padding(top = 2.dp))
                            Text("Protein ${goal.proteinPerKg} g/kg · fat 27 % · carbs the rest", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = 2.dp))
                            Spacer(Modifier.height(PulseSpace.x2))
                            PulseButton("Use these numbers", { useFormula() }, kind = ButtonKind.Secondary, height = 40.dp)
                        }
                    }
                } else {
                    Text("Add age, sex, height and weight in your Profile for a suggested target (Mifflin-St Jeor). You can type your own numbers meanwhile.",
                        style = type.bodyS.copy(color = tk.text.secondary))
                }
                Spacer(Modifier.height(PulseSpace.x3))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Calories", kcalT, "kcal", Modifier.weight(1.3f)) { kcalT = it }
                    NumField("Protein", pT, "g", Modifier.weight(1f)) { pT = it }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Carbs", cT, "g", Modifier.weight(1f)) { cT = it }
                    NumField("Fat", fT, "g", Modifier.weight(1f)) { fT = it }
                }
                Text("Leave a macro blank and Pulse balances it to the calories.", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = 6.dp))
                Spacer(Modifier.height(PulseSpace.x3))
                Text("Split across meals (%)", style = type.bodyS.copy(color = tk.text.secondary))
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PlanMeal.entries.forEach { pm -> NumField(pm.label, pct[pm].orEmpty(), "%", Modifier.weight(1f)) { v -> pct = pct + (pm to v) } }
                }
                val kcal = kcalT.toIntOrNull()
                val fr = PlanMeal.entries.associateWith { (pct[it]?.toDoubleOrNull() ?: 0.0) }
                val totalPct = fr.values.sum()
                if (kcal != null && kcal in 800..6000 && totalPct > 0) {
                    val split = MealPlanMath.split(kcal, fr)
                    Spacer(Modifier.height(PulseSpace.x2))
                    SegmentBar(PlanMeal.entries.map { split[it]!!.toDouble() }, segmentColors(tk.readable(logAtmos(com.deb.pulse.log.MetricKey.MEAL).hi, 3.0)), height = 8.dp)
                    Text(PlanMeal.entries.joinToString(" · ") { "${it.label} ${split[it]}" } + if (kotlin.math.abs(totalPct - 100) > 0.5) " (normalised from ${totalPct.roundToInt()} %)" else "",
                        style = type.bodyS.copy(color = tk.text.secondary, fontFeatureSettings = "tnum"), modifier = Modifier.padding(top = 6.dp))
                }
                val err = when { kcal == null -> "Enter daily calories."; kcal !in 800..6000 -> "Calories must be between 800 and 6,000."; totalPct <= 0 -> "Give at least one meal a share."; else -> null }
                LogGateMessage(err, true)
                Spacer(Modifier.height(PulseSpace.x3))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onRemove != null) PulseButton("Remove", onRemove, kind = ButtonKind.Destructive, height = 52.dp)
                    PulseButton("Save plan", {
                        if (err == null && kcal != null) {
                            val base = (current ?: auto ?: MealPlan(kcal, 0, 0, 0, emptyMap())).copy(goal = goal, activity = act, meals = MealPlanMath.split(kcal, fr))
                            val fromFormula = auto != null && kcal == auto.kcal && pT.toIntOrNull() == auto.proteinG && cT.toIntOrNull() == auto.carbsG && fT.toIntOrNull() == auto.fatG
                            val plan = if (fromFormula) auto!!.copy(meals = MealPlanMath.split(kcal, fr), updatedAt = now)
                                else MealPlanMath.custom(base, kcal, pT.toIntOrNull(), cT.toIntOrNull(), fT.toIntOrNull(), profile.weightKg, now).copy(meals = MealPlanMath.split(kcal, fr))
                            onSave(plan)
                        }
                    }, Modifier.weight(1f), height = 52.dp, enabled = err == null)
                }
            }
        }
    }
}

@Composable
private fun Choice(text: String, on: Boolean, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    Box(Modifier.heightIn(min = 40.dp).clip(PulseShapes.full).background(tk.glass.fill(if (on) 0.16f else 0.05f))
        .border(1.dp, if (on) tk.text.primary.copy(alpha = 0.55f) else tk.glass.line(0.14f), PulseShapes.full)
        .clickable(onClick = onClick).semantics { role = Role.Button; selected = on }.padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        Text(text, style = PulseTheme.type.labelL.copy(color = if (on) tk.text.primary else tk.text.secondary), maxLines = 1, softWrap = false)
    }
}

@Composable
private fun NumField(label: String, value: String, unit: String, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Column(modifier) {
        Text(label, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp).heightIn(min = 44.dp).clip(PulseShapes.m).background(tk.glass.fill(0.06f)).border(1.dp, tk.glass.line(0.14f), PulseShapes.m)
            .padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(value, { v -> onChange(v.filter { it.isDigit() }.take(4)) }, singleLine = true,
                textStyle = type.labelL.copy(color = tk.text.primary, fontFeatureSettings = "tnum"), cursorBrush = SolidColor(tk.readable(tk.brand.glow, 3.0)),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
            Text(unit, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
        }
    }
}
