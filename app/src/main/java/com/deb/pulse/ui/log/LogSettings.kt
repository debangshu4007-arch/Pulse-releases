package com.deb.pulse.ui.log

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import com.deb.pulse.ui.theme.tokenGlass

/**
 * v1.0 meal-fix: which provider estimates meal photos ("auto" default, see [MealVisionPick]). Stored in the log prefs
 * file, so Delete-all's `LogPrefs.clear()` resets it.
 */
class MealVisionPrefs(ctx: android.content.Context) {
    private val sp = ctx.applicationContext.getSharedPreferences("pulse_log_prefs", android.content.Context.MODE_PRIVATE)
    var provider: String
        get() = sp.getString("meal_provider", null)?.takeIf { it.isNotBlank() } ?: MealVisionPick.AUTO
        set(v) { sp.edit().putString("meal_provider", v.ifBlank { MealVisionPick.AUTO }).apply() }
}

/** One choice in the Meal estimate row: setting id ("auto" or a provider id), label, and the model it would use. */
data class MealProviderOption(val id: String, val label: String, val detail: String? = null)

/**
 * Settings → Logs card for the integrator to place: units (metric default), BMI bands (Asia-Pacific default) and,
 * v1.0, the Meal estimate provider (shown when [onMealProvider] is given; [mealOptions] from
 * `LogViewModel.mealProviderOptions()`, [mealProvider] = `LogViewModel.mealProvider`).
 * v1.0 wave B: on tokens (glass card, one overline eyebrow in text.secondary, sentence-case titles, 48 dp chips);
 * the signature is unchanged.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun LogSettings(units: UnitSystem, cutoffs: BmiCutoffs, onUnits: (UnitSystem) -> Unit, onCutoffs: (BmiCutoffs) -> Unit, modifier: Modifier = Modifier,
                mealProvider: String = MealVisionPick.AUTO, mealOptions: List<MealProviderOption> = emptyList(), mealNow: String? = null,
                onMealProvider: ((String) -> Unit)? = null) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val a = tk.atmos.age
    val gap = Arrangement.spacedBy(PulseSpace.chipGap)
    val rows = Arrangement.spacedBy(0.dp)
    Box(modifier.fillMaxWidth().tokenGlass(tk, PulseShapes.l, a, glow = 0.2f).padding(PulseSpace.cardPad)) {
        Column {
            Text("LOGS", style = ty.overline.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
            Text("Units", style = ty.title, modifier = Modifier.padding(top = PulseSpace.x3))
            FlowRow(horizontalArrangement = gap, verticalArrangement = rows) {
                MtChip("kg · cm · ml", units == UnitSystem.METRIC, a) { onUnits(UnitSystem.METRIC) }
                MtChip("lb · ft/in · fl oz", units == UnitSystem.IMPERIAL, a) { onUnits(UnitSystem.IMPERIAL) }
            }
            Text("BMI bands", style = ty.title, modifier = Modifier.padding(top = PulseSpace.x3))
            FlowRow(horizontalArrangement = gap, verticalArrangement = rows) {
                MtChip("Asia-Pacific 23 / 27.5", cutoffs == BmiCutoffs.ASIA_PACIFIC, a) { onCutoffs(BmiCutoffs.ASIA_PACIFIC) }
                MtChip("WHO 25 / 30", cutoffs == BmiCutoffs.WHO, a) { onCutoffs(BmiCutoffs.WHO) }
            }
            Text("Everything is stored in metric; this switches how Logs, Workouts, and Profile display and enter weights and measures.", style = ty.bodyS.copy(color = tk.text.secondary),
                modifier = Modifier.padding(top = PulseSpace.x1))
            if (onMealProvider != null) {
                Text("Meal estimate", style = ty.title, modifier = Modifier.padding(top = PulseSpace.x6))
                FlowRow(horizontalArrangement = gap, verticalArrangement = rows) {
                    (listOf(MealProviderOption(MealVisionPick.AUTO, "Auto")) + mealOptions).forEach { o ->
                        MtChip(o.label, mealProvider == o.id, a) { onMealProvider(o.id) }
                    }
                }
                Text(mealNow?.let { "Photos go to $it. " }.orEmpty() + "Auto uses Google AI Studio (Gemini) when its key is saved, else the first provider whose model can read photos.",
                    style = ty.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(top = PulseSpace.x1))
            }
        }
    }
}
