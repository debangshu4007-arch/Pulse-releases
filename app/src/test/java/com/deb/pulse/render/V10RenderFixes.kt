package com.deb.pulse.render

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.deb.pulse.data.DemoData
import com.deb.pulse.med.BreathPhase
import com.deb.pulse.med.Clip
import com.deb.pulse.med.Ev
import com.deb.pulse.med.MedContext
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.OfflineScripts
import com.deb.pulse.med.QueuePlan
import com.deb.pulse.med.TimelineBuilder
import com.deb.pulse.med.TtsProvider
import com.deb.pulse.med.TtsVoice
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.BodyLoad
import com.deb.pulse.train.BodyScan
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.Folder
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.PlannedSet
import com.deb.pulse.train.Routine
import com.deb.pulse.train.RoutineExercise
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutExercise
import com.deb.pulse.train.WorkoutOps
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.train.data.RestTimer
import com.deb.pulse.ui.P
import com.deb.pulse.ui.WorkoutActions
import com.deb.pulse.ui.fx.GlassCard
import com.deb.pulse.ui.fx.moveSpec
import com.deb.pulse.ui.med.MedGains
import com.deb.pulse.ui.med.MedPlayerScreen
import com.deb.pulse.ui.med.MedPlayerUi
import com.deb.pulse.ui.med.MedSessionData
import com.deb.pulse.ui.med.RunPhase
import com.deb.pulse.ui.screens.BodyScanCard
import com.deb.pulse.ui.screens.BodyScanScreen
import com.deb.pulse.ui.screens.LocalAnimScope
import com.deb.pulse.ui.screens.LocalSharedScope
import com.deb.pulse.ui.screens.container
import com.deb.pulse.ui.train.LiveWorkoutRequests
import com.deb.pulse.ui.train.LiveWorkoutScreen
import com.deb.pulse.ui.train.TrainScreen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * v1.0 v10-fixes renders → design/screens-v1.0/fixes (-Ppulse.render -Ppulse.renderOut=design/screens-v1.0/fixes):
 * live workout (top bar, 48 dp set cells, sentence-case heads, Finish sheet with filled sets / nothing to save,
 * overflow), Train in-progress card (End / Discard), meditation player (card-gradient circle buttons, scrims, light
 * palette cap), Body card container transform frames (open + back).
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V10RenderFixes : RenderBase() {
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private fun exOf(id: String) = lib.firstOrNull { it.id == id }
    private val bench = "bench_press_barbell"

    private inner class Fake(var w: Workout) : WorkoutActions {
        override fun typeOf(id: String) = this@V10RenderFixes.typeOf(id)
        override fun name(id: String) = nameOf(id)
        override fun exercise(id: String) = exOf(id)
        override fun previous(exerciseId: String) = emptyList<LoggedSet>()
        override fun edit(f: (Workout, Long) -> Workout) { w = f(w, System.currentTimeMillis()) }
        override fun toggleSet(uid: String, index: Int, prev: LoggedSet?) = false
        override fun addExercises(ids: List<String>) {}
        override fun swapExercise(uid: String, id: String) {}
        override fun saveCustomExercise(name: String, primary: String, secondary: List<String>, equipment: String, type: ExerciseType, onSaved: (com.deb.pulse.train.Exercise) -> Unit) {}
        override fun setShowRpe(on: Boolean) {}
        override fun finishWorkout() {}
        override fun discard() {}
        override fun ensureService() {}
    }

    /** 1 ticked, 3 filled-not-ticked (entered), 2 untouched prefills. */
    private val filled by lazy {
        Workout("live", "Push A", startedAt = now - 1_964_000, exercises = listOf(
            WorkoutExercise("a", bench, listOf(LoggedSet(kg = 80.0, reps = 8, done = true, doneAt = now - 60_000), LoggedSet(kg = 80.0, reps = 8, entered = true),
                LoggedSet(kg = 80.0, reps = 7, entered = true)), restSec = 120),
            WorkoutExercise("b", "pull_up", listOf(LoggedSet(reps = 10, entered = true), LoggedSet(reps = 8))),
            WorkoutExercise("c", "lateral_raise_dumbbell", listOf(LoggedSet(kg = 10.0, reps = 12))),
        ))
    }
    /** Fresh from a routine: prefilled targets only (nothing to save). */
    private val untouched by lazy {
        WorkoutOps.fromRoutine(Routine("r", "New routine", exercises = listOf(
            RoutineExercise("x1", "ab_wheel_rollout", List(2) { PlannedSet(reps = 10) }),
            RoutineExercise("x2", "bent_over_row_barbell", List(2) { PlannedSet(kg = 60.0, reps = 8) }))), emptyList(), now - 47_000, null)
    }

    private fun live(w: Workout, finish: Boolean = false) {
        RestTimer.skip()
        LiveWorkoutRequests.openFinish = finish
        val f = Fake(w)
        show { LiveWorkoutScreen(f, f.w, lib, emptyList(), false, {}, {}) }
    }

    @Test fun live01() { live(filled); shot("01-live-top", 1400) }
    @Test fun live02FinishFilled() { live(filled, finish = true); shot("02-live-finish-filled", 1400) }
    @Test fun live03FinishNothing() { live(untouched, finish = true); shot("03-live-finish-nothing", 1400) }
    @Test fun live04Overflow() {
        live(filled); rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithContentDescription("Workout menu").performClick()
        shot("04-live-overflow", 800)
    }

    @Test fun train05Active() {
        show {
            TrainScreen(filled, emptyList(), emptyList<Folder>(), 0, ::nameOf, {}, {}, {}, { _, _ -> }, {}, {}, { _, _ -> }, { _, _ -> }, {}, { _, _ -> }, {}, {}, {},
                specOf = { id -> exOf(id)?.moveSpec() })
        }
        shot("05-train-in-progress", 1600)
    }

    // ------------------------------------------------------------------ meditation player

    private val today = LocalDate.of(2026, 10, 28)
    private fun session(mode: MedMode, min: Int): MedSessionData {
        val ctx = MedContext(mode, min, LocalTime.of(20, 30), today, recovery = 28)
        val script = OfflineScripts.build(ctx, "r10-${mode.id}").copy(title = if (mode == MedMode.RECOVERY) "Long, easy exhales" else "Settling the evening",
            why = "Recovery is low today, so this one leans on long, easy exhales.")
        val t0 = TimelineBuilder.build(script)
        val clips = t0.cues().mapValues { (k, v) -> Clip(File("none/$k"), TimelineBuilder.estimateMs(v, mode.pace.wpm)) }
        val t = TimelineBuilder.build(script, QueuePlan.spokenMs(clips))
        return MedSessionData(script.id, script, t, QueuePlan.plan(t, clips), TtsVoice(TtsProvider.GEMINI, TtsProvider.GEMINI.defaultModel, "Sulafat", "warm"), null, null, script.sound)
    }
    private fun player(s: MedSessionData, phase: RunPhase, posMs: Long, haptics: Boolean) = show {
        MedPlayerScreen(MedPlayerUi(s, phase, haptics = haptics, captions = true, gains = MedGains()), mutableLongStateOf(posMs),
            {}, {}, {}, {}, {}, {}, forceBakedBody = true)
    }
    private fun inhale(s: MedSessionData) = s.timeline.events.filterIsInstance<Ev.Breath>().first { it.phase == BreathPhase.INHALE && it.cycle >= 2 }.let { it.startMs + it.durMs * 3 / 4 }
    private fun speaking(s: MedSessionData) = s.timeline.events.filterIsInstance<Ev.Speak>()[2].let { it.startMs + it.durMs / 2 }

    @Test fun med06ReadyRecovery() { player(session(MedMode.RECOVERY, 10), RunPhase.READY, 0, haptics = true); shot("06-med-ready-recovery", 1400) }
    @Test fun med07InhaleRecovery() { val s = session(MedMode.RECOVERY, 10); player(s, RunPhase.PLAYING, inhale(s), haptics = true); shot("07-med-inhale-recovery", 1400) }
    @Test fun med08CaptionRecovery() { val s = session(MedMode.RECOVERY, 10); player(s, RunPhase.PLAYING, speaking(s), haptics = true); shot("08-med-caption-recovery", 1400) }
    @Test fun med09CalmHapticsOff() { val s = session(MedMode.CALM, 10); player(s, RunPhase.PLAYING, inhale(s), haptics = false); shot("09-med-calm-haptics-off", 1400) }
    @Test fun med10FocusPaused() { val s = session(MedMode.FOCUS, 8); player(s, RunPhase.PAUSED, speaking(s), haptics = true); shot("10-med-focus-paused", 1400) }

    // ------------------------------------------------------------------ Body card container transform

    private val zone = ZoneId.systemDefault()
    private val scans: Map<Int, BodyScan> by lazy {
        val d = LocalDate.now(zone)
        val sc = ScoreEngine.computeAll(DemoData.generate(60, zone), UserProfile(), zone).takeLast(30)
        val ws = (1..20 step 2).map { i ->
            val start = d.minusDays(i.toLong()).atTime(18, 30).atZone(zone).toInstant().toEpochMilli()
            Workout("w$i", "W", startedAt = start, endedAt = start + 3_600_000, exercises = listOf(
                WorkoutExercise("a", bench, List(3) { LoggedSet(SetKind.NORMAL, 80.0, 8, done = true) }),
                WorkoutExercise("b", "back_squat_barbell", List(3) { LoggedSet(SetKind.NORMAL, 100.0, 5, done = true) })))
        }
        listOf(7, 30).associateWith { win -> BodyLoad.scan(ws, ::exOf, ::typeOf, ::nameOf, 72.0, d, zone, emptyList(), sc, UserProfile().maxHr, win) }
    }

    @Test fun body11Transform() = bodyTransform("11-body-t", "12-body-back")
    /** The same frames with the old fixed 140 dp progress base, for comparison. */
    @Test fun body11Legacy() {
        com.deb.pulse.ui.screens.ContainerReg.fitCardHeight = false
        try { bodyTransform("11L-body-t", "12L-body-back") } finally { com.deb.pulse.ui.screens.ContainerReg.fitCardHeight = true }
    }

    @OptIn(ExperimentalSharedTransitionApi::class)
    private fun bodyTransform(openName: String, backName: String) {
        val open = mutableStateOf(false)
        show {
            SharedTransitionLayout {
                AnimatedContent(open.value, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(200, delayMillis = 180)) }, label = "t") { o ->
                    CompositionLocalProvider(LocalSharedScope provides this@SharedTransitionLayout, LocalAnimScope provides this) {
                        if (!o) Column(Modifier.fillMaxSize().background(P.Bg).statusBarsPadding().padding(horizontal = 16.dp)) {
                            GlassCard(Modifier.fillMaxWidth().height(150.dp)) {}
                            Spacer(Modifier.height(10.dp))
                            BodyScanCard(scans.getValue(7), Modifier.container("BODY"), forceBaked = true) {}
                            Spacer(Modifier.height(10.dp))
                            GlassCard(Modifier.fillMaxWidth().height(130.dp)) {}
                        } else BodyScanScreen(scans, {}, {}, { BodyLoad.coachLine(it) }, {}, forceBaked = true)
                    }
                }
            }
        }
        shot("$openName-00", 1500)
        open.value = true
        // 60 fps for the first 200 ms (where Deb saw the clip), then 33 ms steps
        var t = 0
        listOf(16, 16, 17, 16, 17, 17, 16, 17, 17, 16, 17, 17, 33, 33, 33, 33, 33).forEach { ms -> t += ms; shot("$openName-%03d".format(t), ms.toLong()) }
        shot("$openName-settled", 700)
        open.value = false
        t = 0
        listOf(33, 33, 34, 33, 33, 34, 33, 33, 34).forEach { ms -> t += ms; shot("$backName-%03d".format(t), ms.toLong()) }
        shot("$backName-done", 700)
    }

    @Config(qualifiers = "w360dp-h780dp-xhdpi", fontScale = 1.3f)
    @Test fun live13Small() { live(filled); shot("13-live-360x1.3", 1400) }
}
