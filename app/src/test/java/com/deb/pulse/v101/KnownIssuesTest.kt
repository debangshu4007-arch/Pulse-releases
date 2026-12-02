package com.deb.pulse.v101

import com.deb.pulse.backup.BackupMerge
import com.deb.pulse.coach.TruncatedReplies
import com.deb.pulse.log.LogExport
import com.deb.pulse.log.MealPlan
import com.deb.pulse.log.PlanHistory
import com.deb.pulse.log.PlanMeal
import com.deb.pulse.ui.dash.dashAccent
import com.deb.pulse.ui.fx.aaPillAtmos
import com.deb.pulse.ui.fx.pillContrast
import com.deb.pulse.ui.fx.pillInk
import com.deb.pulse.ui.fx.pillStops
import com.deb.pulse.ui.log.LogFmt
import com.deb.pulse.ui.theme.ColorMath
import com.deb.pulse.ui.theme.Presets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

/** v1.0.1 known-issue fixes (a)–(f). */
class KnownIssuesTest {
    // (a) the Customize Today coach accent follows the theme
    @Test fun coachAccentFollowsTheme() {
        val pulse = Presets.PulseDefault
        assertEquals(androidx.compose.ui.graphics.Color(0xFFB39CFF), dashAccent("coach", null, pulse)) // lilac, not #46F2B4
        Presets.all.forEach { tk -> assertEquals(tk.id, tk.metric.coach, dashAccent("coach", null, tk)) }
    }

    // (b) Customize "Done" (GradientPill on the theme's primary atmosphere) label reaches AA in every preset
    @Test fun donePillLabelIsAa() {
        Presets.all.forEach { tk ->
            val a = aaPillAtmos(tk, tk.atmos.recovery, null)
            val worst = pillContrast(tk, a)
            assertTrue("${tk.id}: ${"%.2f".format(worst)}:1", worst >= 4.5 || tk.look.accent != null)
        }
        // Pulse: off the recovery glow (white 3.8:1) onto its lilac/iris brand, deepened just enough for dark ink at AA
        val p = aaPillAtmos(Presets.PulseDefault, Presets.PulseDefault.atmos.recovery, null)!!
        assertTrue(p != Presets.PulseDefault.atmos.recovery)
        assertEquals(Presets.PulseDefault.brand.deep, p.deep)
        // the 1.0 recipe (recovery glow) was below AA on Pulse: documents why it moved
        val old = pillStops(Presets.PulseDefault.atmos.recovery)
        assertTrue(old.minOf { ColorMath.contrast(pillInk(old, true, Presets.PulseDefault.text.ink), it) } < 4.5)
    }

    // (c) kcal in the Meals hero gets the locale's grouping
    @Test fun mealsHeroGroupsThousands() {
        assertEquals("1,130", LogFmt.grouped(1130.0, Locale.US))
        assertEquals("1.130", LogFmt.grouped(1130.0, Locale.GERMANY))
        assertEquals("980", LogFmt.grouped(979.6, Locale.US))
        assertEquals("12,345", LogFmt.grouped(12345.0, Locale.UK))
    }

    // (e) meal plan in the Drive backup's logs file + merge on restore
    private fun plan(kcal: Int, at: Long) = MealPlan(kcal, 120, 200, 60, mapOf(PlanMeal.BREAKFAST to kcal / 4, PlanMeal.LUNCH to kcal / 4, PlanMeal.DINNER to kcal / 4, PlanMeal.SNACKS to kcal / 4), updatedAt = at)

    @Test fun mealPlanRoundTripsThroughBackupFile() {
        val h = PlanHistory().with(LocalDate.of(2026, 10, 1), plan(2200, 10)).with(LocalDate.of(2026, 11, 1), plan(2000, 20))
        val json = LogExport.toJson(emptyList(), emptyList(), 1L, mealPlan = h)
        assertEquals(h, LogExport.fromJson(json).mealPlan)
        assertNull(LogExport.fromJson(LogExport.toJson(emptyList(), emptyList(), 1L)).mealPlan) // no plan / pre-1.0.1 file
    }

    @Test fun mealPlanMergeOnRestore() {
        val d1 = LocalDate.of(2026, 10, 1); val d2 = LocalDate.of(2026, 11, 1); val d3 = LocalDate.of(2026, 11, 4)
        val backup = PlanHistory().with(d1, plan(2200, 10)).with(d2, plan(2000, 50))
        // new phone: everything comes back
        assertEquals(backup, BackupMerge.mealPlan(PlanHistory(), backup))
        // phone has a newer edit for d2 and its own d3: kept; d1 added from the backup
        val local = PlanHistory().with(d2, plan(1900, 90)).with(d3, plan(1800, 95))
        val m = BackupMerge.mealPlan(local, backup)
        assertEquals(listOf(d1, d2, d3), m.entries.map { it.first })
        assertEquals(1900, m.planFor(d2)!!.kcal)
        // an older phone edit loses to the backup's newer one
        assertEquals(2000, BackupMerge.mealPlan(PlanHistory().with(d2, plan(1700, 5)), backup).planFor(d2)!!.kcal)
        assertEquals(local, BackupMerge.mealPlan(local, null))
    }

    // (f) "Continue" survives a restart
    @Test fun truncatedIdsPersist() {
        var ids = TruncatedReplies.decode(null)
        ids = TruncatedReplies.mark(ids, 41, true)
        ids = TruncatedReplies.mark(ids, -5, true)        // unsaved row: never stored
        assertEquals(setOf(41L), TruncatedReplies.decode(TruncatedReplies.encode(ids)))
        ids = TruncatedReplies.mark(ids, 41, false)       // continued to the end
        assertTrue(ids.isEmpty())
        assertEquals(setOf(7L), TruncatedReplies.prune(setOf(3L, 7L), listOf(7L, 8L)))
        val many = (1L..50L).toSet()
        assertEquals((31L..50L).toSet(), TruncatedReplies.decode(TruncatedReplies.encode(many)))
        assertEquals(emptySet<Long>(), TruncatedReplies.decode("x,,-2"))
    }
}
