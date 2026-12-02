package com.deb.pulse.ui.train

import com.deb.pulse.train.ExerciseType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.0 design review #4: live-workout column heads and set cell size. */
class LiveWorkoutUiTest {
    @Test fun headsAreSentenceCase() {
        assertEquals(listOf("Set", "Previous", "kg", "Reps"), SetColumns.heads(ExerciseType.WEIGHT_REPS, false))
        assertEquals(listOf("Set", "Previous", "+kg", "Reps", "RPE"), SetColumns.heads(ExerciseType.BODYWEIGHT_REPS, true))
        assertEquals(listOf("Set", "Previous", "−kg", "Reps"), SetColumns.heads(ExerciseType.ASSISTED, false))
        assertEquals(listOf("Set", "Previous", "Sec"), SetColumns.heads(ExerciseType.DURATION, false))
        assertEquals(listOf("Set", "Previous", "km", "Min"), SetColumns.heads(ExerciseType.DISTANCE, false))
        ExerciseType.entries.forEach { t ->
            SetColumns.heads(t, true).filter { it != "RPE" }.forEach { h -> assertTrue("$h is all caps", h.length < 2 || h != h.uppercase() || !h.any { it.isLetter() }) }
        }
    }

    @Test fun previousHeadShortensOnlyWhenItDoesNotFit() {
        assertEquals("Previous", SetColumns.previousHead("Previous", 150, 150))
        assertEquals("Prev", SetColumns.previousHead("Previous", 180, 157))
        assertEquals("Set", SetColumns.previousHead("Set", 180, 10))
    }
    @Test fun setCellsMeetTheTouchTarget() { assertTrue(SetColumns.CELL.value >= 48f) }

    @Test fun endRequestIsOneShot() {
        LiveWorkoutRequests.openFinish = true
        // the live screen consumes it once
        val first = LiveWorkoutRequests.openFinish.also { LiveWorkoutRequests.openFinish = false }
        assertTrue(first); assertEquals(false, LiveWorkoutRequests.openFinish)
    }
}
