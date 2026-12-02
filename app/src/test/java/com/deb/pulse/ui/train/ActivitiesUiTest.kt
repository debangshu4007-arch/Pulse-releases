package com.deb.pulse.ui.train

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.train.ActLayout
import com.deb.pulse.train.ActSection
import com.deb.pulse.train.ActivityLog
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.Imported
import com.deb.pulse.train.ImportedSession
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.ui.PulseTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import androidx.health.connect.client.records.ExerciseSessionRecord as R

/** v1.1 Activities: tab entry choices, Log activity save, watch sessions in History with edit / hide + undo. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp")
class ActivitiesUiTest {
    @get:Rule(order = 0) val registerHost = org.junit.rules.TestRule { base, _ ->
        object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                val a = ApplicationProvider.getApplicationContext<android.app.Application>()
                org.robolectric.Shadows.shadowOf(a.packageManager).addActivityIfNotPresent(android.content.ComponentName(a, androidx.activity.ComponentActivity::class.java))
                base.evaluate()
            }
        }
    }
    @get:Rule(order = 1) val rule = createComposeRule()

    @org.junit.Before fun noFxLoop() { com.deb.pulse.ui.fx.FxClock.enabled = false }

    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private val watch = listOf(9, 6, 3).map { h -> tennis(now - h * 3_600_000L) }
    /** v1.3.2: the History calendar shows the current month only, so "now − 9 h" fell into the previous month when
     *  the suite ran in the first hours of the 1st (system zone). Anchor at least 1 h after the month start instead;
     *  same 3-hour spacing, always inside YearMonth.now(). */
    private val monthWatch by lazy {
        val monthStart = java.time.YearMonth.now().atDay(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val first = maxOf(now - 9 * 3_600_000L, monthStart + 3_600_000L)
        listOf(0, 3, 6).map { h -> tennis(first + h * 3_600_000L) }
    }
    private fun tennis(st: Long) =
        ImportedSession(Imported.keyOf(st), "Tennis", st, st + 50 * 60_000L, "Fitbit", R.EXERCISE_TYPE_TENNIS, avgHr = 130.0, strain = 9.0)

    @Test fun activitiesTabChoicesAndLibrary() {
        var picked: Any? = "none"; var workout = false; var routines = false
        rule.setContent {
            PulseTheme {
                ActivitiesScreen(null, false, emptyList(), watch, emptyList(), lib, null, ActLayout(), ::nameOf, ::typeOf,
                    onResume = {}, onDiscard = {}, onStartWorkout = { workout = true }, onPick = { picked = it }, onLog = {}, onRoutines = { routines = true },
                    onOpenWorkout = {}, onOpenImported = {}, onLayout = {}, onLibrary = {}, onPlates = {})
            }
        }
        rule.onNodeWithText("Activities").assertExists()
        rule.onNodeWithTag("choice-log").performClick(); assertEquals(null, picked)
        rule.onNodeWithTag("choice-workout").performClick(); assertTrue(workout)
        rule.onNodeWithTag("lib-ROUTINES").performClick(); assertTrue(routines)
        rule.onNodeWithTag("lib-CARDIO").performClick(); assertEquals(com.deb.pulse.train.ActivityCategory.CARDIO, picked)
        rule.onAllNodesWithText("Fitbit", substring = true).fetchSemanticsNodes().let { assertTrue(it.isNotEmpty()) } // recent activities
    }

    @Test fun hiddenSectionsAreNotDrawn() {
        rule.setContent {
            PulseTheme {
                ActivitiesScreen(null, false, emptyList(), emptyList(), emptyList(), lib, null, ActLayout().toggle(ActSection.LIBRARY), ::nameOf, ::typeOf,
                    {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
            }
        }
        rule.onNodeWithText("Library", ignoreCase = true).assertDoesNotExist()
        rule.onNodeWithText("Key metrics", ignoreCase = true).assertExists()
    }

    @Test fun logActivityDurationSaves() {
        var saved: Pair<Long, Long>? = null
        rule.setContent { PulseTheme { ActivityLogScreen(lib.first { it.id == "tennis" }, null, {}, {}, { s, e, _, _ -> saved = s to e }, {}) } }
        rule.onNodeWithText("Enter duration").performClick()
        rule.onNodeWithTag("act-save").performClick()
        assertEquals(60 * 60_000L, saved!!.second - saved!!.first)
        rule.onNodeWithText("Sets", substring = true).assertDoesNotExist()
        rule.onNodeWithText("RPE", substring = true).assertDoesNotExist()
    }

    @Test fun historyShowsWatchSessionsAndUndo() {
        var undone = false
        rule.setContent {
            PulseTheme { HistoryScreen(emptyList(), ::nameOf, ::typeOf, {}, {}, imported = monthWatch, undo = monthWatch[0], onUndo = { undone = true }) }
        }
        rule.onAllNodesWithText("Tennis").assertCountEquals(3)
        rule.onNodeWithText("Your first workout lights this up").assertDoesNotExist()
        rule.onNodeWithText("Undo").performClick(); assertTrue(undone)
        rule.onNodeWithText("Calendar").performClick()
        rule.onAllNodesWithText("Tennis").assertCountEquals(3)
    }

    @Test fun timedWorkoutHasNoVolume() {
        val w = ActivityLog.build("cricket", "Cricket", now - 7_200_000, now, null, "", null, now)!!.copy(strain = 9.5)
        rule.setContent { PulseTheme { HistoryScreen(listOf(w), ::nameOf, ::typeOf, {}, {}) } }
        rule.onNodeWithText("Cricket").assertExists()
        rule.onAllNodesWithText("Volume").assertCountEquals(0)
    }

    @Test fun importedDetailEditAndDelete() {
        var renamed: String? = null; var sport = false; var hidden = false
        rule.setContent { PulseTheme { ImportedDetailScreen(watch[0], {}, { renamed = it }, { sport = true }, { hidden = true }) } }
        rule.onNodeWithText("From Fitbit").assertExists()
        rule.onNodeWithText("Change ›").performClick(); assertTrue(sport)
        rule.onNodeWithTag("imp-delete").performClick()
        rule.onNodeWithText("Delete").performClick(); assertTrue(hidden)
        assertEquals(null, renamed)
    }
}
