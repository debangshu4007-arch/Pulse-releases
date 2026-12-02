package com.deb.pulse.train

import com.deb.pulse.ui.fx.RulerMath
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** v0.5 exercise animations: every bundled exercise has a hand-picked template, and every pose is sane. */
class MovesTest {
    private val lib: List<Exercise> by lazy {
        val a = JSONArray(File("src/main/assets/exercises.json").readText())
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Exercise(it.getString("id"), it.getString("name"), it.getString("primary"), emptyList(), it.getString("equipment"), ExerciseType.valueOf(it.getString("type"))) } }
    }

    @Test fun everyBundledExerciseHasExplicitSpec() {
        val missing = lib.filter { !Moves.isExplicit(it.id) }.map { it.id }
        assertTrue("missing: $missing", missing.isEmpty())
        assertTrue(lib.size >= 150)
    }

    @Test fun allTemplatesUsed() {
        val used = lib.map { Moves.specFor(it.id, it.name, it.equipment, it.primary).move }.toSet()
        val unused = Move.entries.toSet() - used
        assertTrue("unused templates: $unused", unused.isEmpty())
        assertTrue(Move.entries.size >= 25)
    }

    @Test fun posesAreFiniteAndLimbLengthsHold() {
        lib.forEach { e ->
            val spec = Moves.specFor(e.id, e.name, e.equipment, e.primary)
            for (i in 0..12) {
                val (sk, shapes) = Moves.frame(spec, i / 12f)
                sk.points().forEach { assertTrue("${e.id} NaN", it.x.isFinite() && it.y.isFinite()) }
                assertEquals("${e.id} thigh", Rig.TH, (sk.kneeN - sk.hipN).len, 2e-3f)
                assertEquals("${e.id} shin", Rig.SH, (sk.ankleN - sk.kneeN).len, 2e-3f)
                assertEquals("${e.id} upper arm", Rig.UA, (sk.elbowN - sk.shN).len, 2e-3f)
                assertEquals("${e.id} forearm", Rig.FA, (sk.wristN - sk.elbowN).len, 2e-3f)
                assertEquals("${e.id} torso", Rig.TO, (sk.neck - sk.hip).len, 2e-3f)
                shapes.forEach { s -> when (s) { is Seg -> assertTrue(s.a.x.isFinite() && s.b.y.isFinite()); is Disc -> assertTrue(s.c.x.isFinite()) } }
            }
            val b = Moves.bounds(spec)
            assertTrue("${e.id} bounds ${b.toList()}", b[2] - b[0] in 0.15f..2.2f && b[3] - b[1] in 0.15f..1.8f)
        }
    }

    @Test fun plantedFeetStayOnTheFloor() {
        listOf("back_squat_barbell", "deadlift_barbell", "bicep_curl_dumbbell", "overhead_press_barbell", "bent_over_row_barbell").forEach { id ->
            val e = lib.first { it.id == id }
            val spec = Moves.specFor(e.id, e.name, e.equipment, e.primary)
            for (i in 0..10) {
                val (sk, _) = Moves.frame(spec, i / 10f)
                assertEquals("$id ankle y", -Rig.AH, sk.ankleN.y, 0.02f)
            }
        }
    }

    @Test fun barStaysInHandsOnPullUp() {
        val spec = MoveSpec(Move.PULLUP)
        for (i in 0..10) { val (sk, _) = Moves.frame(spec, i / 10f); assertEquals(-1.02f, sk.wristN.y, 0.02f) }
    }

    @Test fun squatGoesDeepAndReturns() {
        val spec = MoveSpec(Move.SQUAT, Prop.BARBELL, "back")
        val top = Moves.frame(spec, 0f).first.hip.y
        val bottom = Moves.frame(spec, 0.5f).first.hip.y
        assertTrue("hip lowers: $top → $bottom", bottom - top > 0.18f)
    }

    @Test fun customExercisesFallBackSensibly() {
        assertEquals(Move.SQUAT, Moves.specFor("c_1", "Box squat", "Barbell", "Quads").move)
        assertEquals(Move.CURL, Moves.specFor("c_2", "Zottman curl", "Dumbbell", "Biceps").move)
        assertEquals(Move.LEG_CURL, Moves.specFor("c_3", "Single leg curl", "Machine", "Hamstrings").move)
        assertEquals(Move.BENT_ROW, Moves.specFor("c_4", "Seal thing", "Barbell", "Upper Back").move)
        assertEquals(Move.RUN, Moves.specFor("c_5", "Hill sprints", "None", "Cardio").move)
    }

    @Test fun rulerSnapsAndFlings() {
        assertEquals(62.5, RulerMath.snap(61.4, 2.5, 0.0, 300.0), 1e-9)
        assertEquals(0.0, RulerMath.snap(-3.0, 2.5, 0.0, 300.0), 1e-9)
        assertEquals(300.0, RulerMath.snap(999.0, 2.5, 0.0, 300.0), 1e-9)
        assertEquals(8.0, RulerMath.snap(8.4, 1.0, 0.0, 100.0), 1e-9)
        assertTrue(RulerMath.flingTarget(60.0, 20.0, 2.5, 0.0, 300.0) > 60.0)
        assertTrue(RulerMath.flingTarget(60.0, -20.0, 2.5, 0.0, 300.0) < 60.0)
        assertEquals(0.0, RulerMath.flingTarget(60.0, 0.0, 2.5, 0.0, 300.0) % 2.5, 1e-9)
    }
}
