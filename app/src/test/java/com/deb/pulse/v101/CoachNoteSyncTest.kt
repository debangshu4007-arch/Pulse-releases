package com.deb.pulse.v101

import com.deb.pulse.coach.CoachNote
import com.deb.pulse.coach.CoachNoteSync
import com.deb.pulse.coach.RuleCoach
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** v1.0.1: the Coach card never says "No recovery yet today" under a scored hero. */
class CoachNoteSyncTest {
    private val today = LocalDate.now()
    private fun note(text: String) = CoachNote(text, "10–13", "22:30", emptyMap(), CoachNote.Source.AI)

    @Test fun basisMismatchIsStale() {
        val n = note("No recovery yet today.").withBasis(null)
        assertTrue(CoachNoteSync.stale(n, 72))
        assertFalse(CoachNoteSync.stale(n, null))
        assertTrue(CoachNoteSync.stale(note("Recovery is 60%.").withBasis(60), 72))
        assertFalse(CoachNoteSync.stale(note("Recovery is 72%.").withBasis(72), 72))
    }

    @Test fun legacyNotesOnlyFlagTheObviousMismatch() {
        assertTrue(CoachNoteSync.stale(note("No recovery yet today. It needs last night's resting heart rate or HRV."), 72))
        assertTrue(CoachNoteSync.stale(note("Recovery is still calibrating (2/4 nights)."), 72))
        assertFalse(CoachNoteSync.stale(note("Recovery is 72%, Optimal."), 72))
        assertFalse(CoachNoteSync.stale(note("No recovery yet today."), null))
    }

    @Test fun cardShowsRuleNoteForTheHeroScore() {
        val scores = (6 downTo 0).map { V101Fixtures.day(today.minusDays(it.toLong()), V101Fixtures.rec(72)) }
        val stale = note("No recovery yet today.").withBasis(null)
        val shown = CoachNoteSync.pick(stale, 72) { RuleCoach.note(scores) }!!
        assertFalse(shown.today.contains("No recovery yet"))
        assertTrue(shown.today, shown.today.contains("72%"))
        val fresh = note("Recovery is 72%.").withBasis(72)
        assertSame(fresh, CoachNoteSync.pick(fresh, 72) { error("not needed") })
    }

    @Test fun ruleNotesCarryTheirBasisAndRoundTrip() {
        val scores = listOf(V101Fixtures.day(today, V101Fixtures.rec(41)))
        val r = RuleCoach.note(scores)
        assertTrue(r.basisKnown); assertEquals(41, r.recBasis)
        assertEquals(r, CoachNote.fromJson(r.toJson()))
        val legacy = CoachNote.fromJson("""{"today":"x","strain_target":"8","bedtime":"22:30","meanings":{},"source":"AI","model":null}""")!!
        assertFalse(legacy.basisKnown)
        val nullBasis = note("No recovery yet today.").withBasis(null)
        assertEquals(nullBasis, CoachNote.fromJson(nullBasis.toJson()))
    }
}
