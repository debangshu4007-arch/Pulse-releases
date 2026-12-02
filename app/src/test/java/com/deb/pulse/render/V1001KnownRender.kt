package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deb.pulse.log.LogHistory
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.Meal
import com.deb.pulse.log.MealItem
import com.deb.pulse.log.MealType
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.MotionMemory
import com.deb.pulse.ui.dash.CardRegistry
import com.deb.pulse.ui.dash.CustomizeToday
import com.deb.pulse.ui.dash.DashboardLayout
import com.deb.pulse.ui.dash.TodayFixtures
import com.deb.pulse.ui.dash.rememberStaticDash
import com.deb.pulse.ui.log.MetricHistoryScreen
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

/**
 * v1.0.1 known issues, Pulse (purple) theme: (a) Customize Today coach accent, (b) its "Done" pill, (c) the Meals
 * hero kcal, (d) the Log activity "This session" card glow and the rest-timer card. The same class runs against the
 * 1.0 source (before) and 1.0.1 (after): -Ppulse.renderOut=design/screens-v1.0.1-vc29/<before|after>.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V1001KnownRender : RenderBase() {
    @After fun reset() = ThemeController.resetForTest()
    private fun pulse() { MotionMemory.clear(); ThemeController.resetForTest(null, ThemeConfig(presetId = Presets.PULSE, basePresetId = Presets.PULSE)) }
    private val zone = ZoneId.systemDefault()

    @Test fun k1Customize() {
        pulse()
        val logs = TodayFixtures.logs(LocalDate.now(zone), zone)
        show {
            Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) {
                CustomizeToday(rememberStaticDash(DashboardLayout.default(), logs, startEditing = true), available = { CardRegistry.contains(it) }, onClose = {}, inline = true)
            }
        }
        shot("k1-customize-today", 1500)
    }

    @Test fun k2MealsHero() {
        pulse()
        val now = System.currentTimeMillis()
        val h = 3_600_000L
        val recs = listOf(
            LogRecords.create(Meal(MealType.BREAKFAST, listOf(MealItem("Masala dosa", "1", kcal = 420.0), MealItem("Filter coffee", kcal = 90.0))), now - 5 * h, now),
            LogRecords.create(Meal(MealType.LUNCH, listOf(MealItem("Rajma chawal", "1 plate", kcal = 620.0))), now - 1 * h, now),
        )
        show { MetricHistoryScreen(MetricKey.MEAL, LogHistory.collapse(recs), UnitSystem.METRIC, now, {}, {}, {}) }
        shot("k2-meals-hero", 1500)
    }

    @Test fun k3SessionAndRest() {
        pulse()
        val now = System.currentTimeMillis()
        show {
            Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    com.deb.pulse.ui.train.ActivityLiveCard("Outdoor walk", 3.5, 72.0, UserProfile(), now - 23 * 60_000L, now,
                        com.deb.pulse.train.data.HealthWorkouts.HrResult(null, 108.0, 131.0, 20.0, 40, null, lastBpm = 112.0, lastAt = now - 30_000L))
                    com.deb.pulse.ui.train.RestCard(com.deb.pulse.train.data.RestTimer.State(now + 75_000L, 120, "Bench press"), now)
                }
            }
        }
        shot("k3-session-and-rest", 1500)
    }
}
