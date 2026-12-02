package com.deb.pulse.live

import com.deb.pulse.coach.WorkoutBrief
import com.deb.pulse.score.DailyScore
import com.deb.pulse.score.RecoveryResult
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.score.SleepResult
import com.deb.pulse.score.StrainResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class LiveContextTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")
    // 2026-11-25T23:30:00+05:30
    private val clock = Clock.fixed(Instant.parse("2026-11-25T18:00:00Z"), kolkata)

    @Test fun firstNameExtractsAndFiltersGenericNames() {
        assertEquals("Debangshu", LiveContext.firstName("  Debangshu Singh "))
        assertNull(LiveContext.firstName(null))
        assertNull(LiveContext.firstName("  "))
        assertNull(LiveContext.firstName("You"))
        assertNull(LiveContext.firstName("user"))
        assertNull(LiveContext.firstName("local"))
    }

    @Test fun systemInstructionIncludesNameTimeTargetsHealthAndDataRule() {
        val today = LocalDate.now(clock)
        val score = DailyScore(
            date = today,
            recovery = RecoveryResult(74, RecoveryStatus.OK, true, 0.4, 0.2, 0.1, 0.0, 14, 62.0, 58.0, 68.0, 54.0),
            strain = StrainResult(11.4, 1850.0, 1400.0, listOf(20.0, 15.0, 5.0, 0.0, 0.0), 142.0, 178.0, 600.0),
            sleep = SleepResult(82, 450.0, 430.0, 450.0, 0.95, 0.95, 0.35, 0.90, 20.0, 90.0, 80.0, 260.0, 20.0, null, null, true),
            restingHr = 54.0,
            restingHrEstimated = false,
            hrvRmssd = 64.0,
            respRate = 14.5,
            spo2 = 98.0,
            steps = 7420L,
            activeKcal = 420.0,
            exerciseMin = 45.0,
        )
        val workout = WorkoutBrief(today, "Upper Body", 45, 16, 4200.0, 9.2)
        val nutrition = JSONObject().put("today_kcal", 1650).put("remaining_kcal", 550)
        val data = LiveContext.LiveUserData(
            name = "Debangshu Singh",
            scores = listOf(score),
            workouts = listOf(workout),
            extras = mapOf("nutrition" to nutrition),
            lastSync = Instant.parse("2026-11-25T17:45:00Z"),
            bedtimeTarget = "22:45",
            strainTarget = "10-13",
            memories = listOf("Vegetarian diet", "Wakes up at 7:00 AM"),
        )

        val prompt = LiveContext.systemInstruction(data, clock)
        assertTrue(prompt.contains("User first name: Debangshu"))
        assertTrue(prompt.contains("11:30 PM"))
        assertTrue(prompt.contains("23:30"))
        assertTrue(prompt.contains("Asia/Kolkata"))
        assertTrue(prompt.contains("Tonight's bedtime target: 22:45"))
        assertTrue(prompt.contains("Today's strain target: 10-13"))
        assertTrue(prompt.contains("Vegetarian diet"))
        assertTrue(prompt.contains("Wakes up at 7:00 AM"))
        assertTrue(prompt.contains("remember_fact"))
        assertTrue(prompt.contains("You DO have access to the user's real Pulse health data"))
        assertTrue(prompt.contains("Always speak and respond in English"))
        assertTrue(prompt.contains("do NOT repeat their name"))
        assertTrue(prompt.contains("never repeat 'Good evening'"))
        assertTrue(prompt.contains("tomorrow / breakfast / later"))
        assertTrue(prompt.contains("\"score_pct\":74"))
        assertTrue(prompt.contains("\"remaining_kcal\":550"))
        assertTrue(prompt.contains("Upper Body"))
    }

    @Test fun greetingPromptIncludesFirstNameAndAvoidsGoodEvening() {
        val withName = LiveContext.greetingPrompt("Debangshu Singh", clock)
        assertTrue(withName.contains("Debangshu"))
        assertTrue(withName.contains("avoid formal phrases like 'Good evening'"))

        val noName = LiveContext.greetingPrompt("You", clock)
        assertFalse(noName.contains("You ("))
        assertTrue(noName.contains("Hey, how are you?"))
    }

    @Test fun clientTextBuildsValidClientContentTurn() {
        val json = JSONObject(LiveProtocol.clientText("Hello Pulse"))
        val cc = json.getJSONObject("clientContent")
        assertTrue(cc.getBoolean("turnComplete"))
        val turn = cc.getJSONArray("turns").getJSONObject(0)
        assertEquals("user", turn.getString("role"))
        assertEquals("Hello Pulse", turn.getJSONArray("parts").getJSONObject(0).getString("text"))
    }

    @Test fun captionMergerAccumulatesSentencesCleanly() {
        var s = ""
        s = CaptionMerger.append(s, " Hey")
        s = CaptionMerger.append(s, "how are")
        s = CaptionMerger.append(s, "you?")
        s = CaptionMerger.append(s, "It is late.")
        assertEquals("Hey how are you? It is late.", s)

        // Cumulative chunk replaces cleanly instead of duplicating
        assertEquals("Hey how are you doing?", CaptionMerger.append("Hey how are you", "Hey how are you doing?"))
    }
}
