package com.deb.pulse.ui.dash

import com.deb.pulse.log.Water
import com.deb.pulse.log.LogFixtures
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class QuickActionsTest {
    private val today = LocalDate.of(2026, 10, 29)
    private val empty = TodayLogs.empty(today)

    @Test fun everyActionIsACatalogueTileOutsideTheDefaultLayout() {
        QuickAction.entries.forEach { a ->
            val s = CardRegistry[a.id]!!
            assertEquals(CardCategory.QUICK, s.category)
            assertFalse(s.defaultVisible)
            assertEquals(ACTION_TILE_DP, s.baseHeightDp)
            assertFalse(DashboardLayout.default().isVisible(a.id))
        }
        assertFalse(DashboardLayout.default().isVisible("bmi"))
        assertTrue(Customize.addable(DashboardLayout.default()).containsAll(QuickAction.entries.map { it.id } + "bmi"))
    }

    @Test fun routesOpenTheExistingSheets_waterIsOneTap() {
        assertNull(QuickActions.route(QuickAction.WATER, empty))
        assertEquals("log:meal-photo", QuickActions.route(QuickAction.MEAL, empty))
        assertEquals("quicklog:WEIGHT", QuickActions.route(QuickAction.WEIGHT, empty))
        assertEquals("quicklog:CHECKIN", QuickActions.route(QuickAction.CHECKIN, empty))
        assertEquals("meditation:start:${empty.medSuggest.id}", QuickActions.route(QuickAction.MEDITATE, empty))
    }

    @Test fun startWorkoutTileOpensTheRoutinesPage() {
        val a = QuickAction.WORKOUT
        assertEquals("act_workout", a.id)
        assertEquals(a, QuickAction.of("act_workout"))
        // the Routines page = routine picker + "Start empty workout"; MainActivity's ActivityRoutes branch draws it
        assertEquals(com.deb.pulse.ui.train.ActivityRoutes.ROUTINES, QuickActions.route(a, empty))
        assertTrue(com.deb.pulse.ui.train.ActivityRoutes.handles(QuickActions.route(a, empty)!!))
        assertEquals("Routine or empty", QuickActions.subtitle(a, empty))
        assertEquals("Start a workout", a.a11y)
        val s = CardRegistry["act_workout"]!!
        assertEquals(CardCategory.QUICK, s.category); assertFalse(s.defaultVisible)
        assertEquals("act_meditate", s.defaultAfter)
    }

    @Test fun actionTilesPackLikeHalfCards() {
        val l = Layout.show(Layout.show(DashboardLayout.default(), "act_water"), "act_meal")
        val rows = Layout.rows(l, 360f, 1f)
        assertEquals(DashRow.Pair("act_water", "act_meal"), rows.last())
        val moved = Layout.move(l, "act_water", 0)
        assertEquals("act_water", Layout.editList(moved).first())
    }

    @Test fun subtitles() {
        assertEquals("Water · none yet", QuickActions.subtitle(QuickAction.WATER, empty))
        val w = empty.copy(water = TodayLogs.WaterDay(ml = 1250.0))
        assertEquals("1.25 L today", QuickActions.subtitle(QuickAction.WATER, w))
        assertEquals("Log a reading", QuickActions.subtitle(QuickAction.WEIGHT, empty))
    }

    @Test fun oneTapLogShowsUndoThenExpires() = runBlocking {
        val saved = mutableListOf<QuickAction>(); val removed = mutableListOf<String>()
        val q = QuickLogger(this, save = { saved += it; Result.success("rec-1") }, remove = { removed += it }, showMs = 80)
        q.run(QuickAction.WATER); delay(20)
        assertEquals(listOf(QuickAction.WATER), saved)
        assertEquals("+250 ml water logged", q.snack!!.text)
        assertEquals("rec-1", q.snack!!.token)
        delay(200)
        assertNull(q.snack)
        assertTrue(removed.isEmpty())
    }

    @Test fun undoRemovesTheSavedEntry() = runBlocking {
        val removed = mutableListOf<String>()
        val q = QuickLogger(this, save = { Result.success("rec-9") }, remove = { removed += it }, showMs = 80)
        q.run(QuickAction.WATER); delay(20)
        q.undo(); delay(20)
        assertNull(q.snack); assertEquals(listOf("rec-9"), removed)
        q.undo(); delay(20)
        assertEquals(1, removed.size) // nothing left to undo
    }

    @Test fun failedSaveShowsErrorWithoutUndo() = runBlocking {
        val q = QuickLogger(this, save = { Result.failure(IllegalStateException("disk full")) }, remove = { error("never") }, showMs = 80)
        q.run(QuickAction.WATER); delay(20)
        assertEquals("Couldn't log: disk full", q.snack!!.text); assertNull(q.snack!!.token)
        q.undo(); delay(20)
    }

    @Test fun todayLogsCarriesResolvedBmiWithoutWeightLog() {
        val inputs = com.deb.pulse.log.BmiInputs.resolve(emptyList(), profileKg = 72.0, profileHeightCm = 178.0)
        val t = TodayLogs.from(listOf(LogFixtures.rec(Water(250.0))), emptyList(), emptyList(), today, LogFixtures.IST, bmiInputs = inputs)
        assertNull(t.weight)
        assertEquals(22.7, t.bmi!!.rounded, 1e-9)
        assertEquals(22.7, TodayLogs.from(emptyList(), emptyList(), emptyList(), today, LogFixtures.IST, bmiInputs = inputs).bmi!!.rounded, 1e-9)
    }
}
