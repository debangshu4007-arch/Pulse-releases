package com.deb.pulse.render

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.view.WindowManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.records.ExerciseSessionRecord as R
import com.deb.pulse.coach.CoachNote
import com.deb.pulse.coach.CoachPlan
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.MealEstimate
import com.deb.pulse.coach.MealItemEstimate
import com.deb.pulse.coach.MealTotals
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.coach.Vision
import com.deb.pulse.data.AppSettings
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DataCoverage
import com.deb.pulse.data.DemoData
import com.deb.pulse.data.Diagnostics
import com.deb.pulse.diag.DataType
import com.deb.pulse.diag.ReadState
import com.deb.pulse.diag.SetupInfo
import com.deb.pulse.diag.TypeStatus
import com.deb.pulse.gh.CloudReport
import com.deb.pulse.gh.CloudState
import com.deb.pulse.gh.GhKind
import com.deb.pulse.gh.GhStatus
import com.deb.pulse.gh.SourceMode
import com.deb.pulse.log.Bmi
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.BodyPosition
import com.deb.pulse.log.Bp
import com.deb.pulse.log.BpLocation
import com.deb.pulse.log.CheckIn
import com.deb.pulse.log.DoseStatus
import com.deb.pulse.log.Ecg
import com.deb.pulse.log.Height
import com.deb.pulse.log.LogHistory
import com.deb.pulse.log.LogPayload
import com.deb.pulse.log.LogRecords
import com.deb.pulse.log.MealType
import com.deb.pulse.log.MetricKey
import com.deb.pulse.log.SourceType
import com.deb.pulse.log.Supplement
import com.deb.pulse.log.SupplementCategory
import com.deb.pulse.log.SupplementSchedule
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.log.Water
import com.deb.pulse.log.Weight
import com.deb.pulse.med.BreathPhase
import com.deb.pulse.med.Clip
import com.deb.pulse.med.Ev
import com.deb.pulse.med.MedContext
import com.deb.pulse.med.MedEntry
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.MedScript
import com.deb.pulse.med.MedStats
import com.deb.pulse.med.OfflineScripts
import com.deb.pulse.med.QueuePlan
import com.deb.pulse.med.TimelineBuilder
import com.deb.pulse.med.TtsProvider
import com.deb.pulse.med.TtsVoice
import com.deb.pulse.med.WeeklyNote
import com.deb.pulse.score.DailyInputs
import com.deb.pulse.score.PulseAge
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.ActLayout
import com.deb.pulse.train.BodyLoad
import com.deb.pulse.train.BodyScan
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.Folder
import com.deb.pulse.train.Imported
import com.deb.pulse.train.ImportedSession
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.PlannedSet
import com.deb.pulse.train.PrHit
import com.deb.pulse.train.PrKind
import com.deb.pulse.train.Region
import com.deb.pulse.train.Routine
import com.deb.pulse.train.RoutineExercise
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutExercise
import com.deb.pulse.train.WorkoutOps
import com.deb.pulse.train.WorkoutSummary
import com.deb.pulse.train.data.Account
import com.deb.pulse.train.data.AccountMode
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.train.data.RestTimer
import com.deb.pulse.ui.ChatMsg
import com.deb.pulse.ui.ChatUi
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.FinishState
import com.deb.pulse.ui.Gate
import com.deb.pulse.ui.P
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.PulseType
import com.deb.pulse.ui.WorkoutActions
import com.deb.pulse.ui.dash.DashboardLayout
import com.deb.pulse.ui.dash.TodayFixtures
import com.deb.pulse.ui.dash.rememberStaticDash
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.DockIcon
import com.deb.pulse.ui.fx.DockItem
import com.deb.pulse.ui.fx.GlassDock
import com.deb.pulse.ui.fx.moveSpec
import com.deb.pulse.ui.log.CheckInContent
import com.deb.pulse.ui.log.EcgAttachContent
import com.deb.pulse.ui.log.EcgFile
import com.deb.pulse.ui.log.LogSettings
import com.deb.pulse.ui.log.MealActions
import com.deb.pulse.ui.log.MealDraft
import com.deb.pulse.ui.log.MealFlowUi
import com.deb.pulse.ui.log.MealPhoto
import com.deb.pulse.ui.log.MealPhotoFlow
import com.deb.pulse.ui.log.MealStep
import com.deb.pulse.ui.log.MetricHistoryScreen
import com.deb.pulse.ui.log.QuickLogContent
import com.deb.pulse.ui.log.QuickLogContext
import com.deb.pulse.ui.log.ScheduleEditorContent
import com.deb.pulse.ui.log.SupplementsScreen
import com.deb.pulse.ui.log.VisionGate
import com.deb.pulse.ui.med.HcSave
import com.deb.pulse.ui.med.MedEndScreen
import com.deb.pulse.ui.med.MedGains
import com.deb.pulse.ui.med.MedHomeScreen
import com.deb.pulse.ui.med.MedHomeUi
import com.deb.pulse.ui.med.MedPlayerScreen
import com.deb.pulse.ui.med.MedPlayerUi
import com.deb.pulse.ui.med.MedPreparingScreen
import com.deb.pulse.ui.med.MedSessionData
import com.deb.pulse.ui.med.MedSetupScreen
import com.deb.pulse.ui.med.MedSetupUi
import com.deb.pulse.ui.med.MedStatsScreen
import com.deb.pulse.ui.med.PrepProgress
import com.deb.pulse.ui.med.PrepStep
import com.deb.pulse.ui.med.RunPhase
import com.deb.pulse.ui.med.VoiceSettingsCard
import com.deb.pulse.ui.med.VoiceUi
import com.deb.pulse.ui.screens.AiCoachSettings
import com.deb.pulse.ui.screens.AskPulseScreen
import com.deb.pulse.ui.screens.BodyScanCard
import com.deb.pulse.ui.screens.BodyScanScreen
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.DataCheckScreen
import com.deb.pulse.ui.screens.DataControlsScreen
import com.deb.pulse.ui.screens.DataControlsUi
import com.deb.pulse.ui.screens.DataSourceTile
import com.deb.pulse.ui.screens.DataSummary
import com.deb.pulse.ui.screens.DeleteAllScreen
import com.deb.pulse.ui.screens.DeleteUi
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.DetailScreen
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.LocalAnimScope
import com.deb.pulse.ui.screens.LocalSharedScope
import com.deb.pulse.ui.screens.OnboardingScreen
import com.deb.pulse.ui.screens.PulseAgeCard
import com.deb.pulse.ui.screens.PulseAgeScreen
import com.deb.pulse.ui.screens.SettingsScreen
import com.deb.pulse.ui.screens.SettingsSubPage
import com.deb.pulse.ui.screens.container
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.shell.AskFab
import com.deb.pulse.ui.shell.AskPulseFab
import com.deb.pulse.ui.shell.BloomGrain
import com.deb.pulse.ui.shell.drawBloom
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import com.deb.pulse.ui.train.AccountScreen
import com.deb.pulse.ui.train.ActivitiesScreen
import com.deb.pulse.ui.train.Confirm
import com.deb.pulse.ui.train.ExercisePicker
import com.deb.pulse.ui.train.ExerciseStatsList
import com.deb.pulse.ui.train.FinishScreen
import com.deb.pulse.ui.train.HistoryScreen
import com.deb.pulse.ui.train.LiveWorkoutRequests
import com.deb.pulse.ui.train.LiveWorkoutScreen
import com.deb.pulse.ui.train.PlateDialog
import com.deb.pulse.ui.train.ProfileDraft
import com.deb.pulse.ui.train.ResumePrompt
import com.deb.pulse.ui.train.RoutineEditorScreen
import com.deb.pulse.ui.train.RulerPickerContent
import com.deb.pulse.ui.train.SetField
import com.deb.pulse.ui.train.TrainScreen
import com.deb.pulse.ui.train.WorkoutDetailScreen
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.TimeZone
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Figma export, stage 2 (roadmap/figma/FIGMA.md): every other main screen, each in the six themes, with the same demo
 * data as the V08 / V10B / V10b / V111 renders. Tests run in name order so a partial run still covers the most
 * important screens first. Output raw/<theme>/<screen>.json|.png|-notext.png (work/figma/pack.py packs them).
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class FigmaExport2 : FigmaExportBase() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val demo by lazy {
        val inputs = DemoData.generate(120, zone)
        val scores = ScoreEngine.computeAll(inputs, UserProfile(), zone).takeLast(90)
        CachedState(scores, DemoData.coverage, Instant.now(), loaded = true) to DemoData.timelines(inputs, UserProfile(), zone)
    }
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private fun exOf(id: String) = lib.firstOrNull { it.id == id }
    private val bench = "bench_press_barbell"

    private val aiNote by lazy {
        CoachNote("Recovery is 75 %, carried by HRV at 64 ms against your usual 53 ms; resting heart rate is steady at 55 bpm.",
            "14–17", "22:45", RuleCoach.meanings(demo.first.scores), CoachNote.Source.AI, "claude-haiku-5-5")
    }

    // ------------------------------------------------------------------ a: the other eleven metric details
    private fun detail(det: Detail) {
        val (c, tl) = demo
        export("detail-" + det.name.lowercase()) {
            DetailScreen(det, c.scores, c.coverage, tl, UserProfile(), onBack = {}, palette = paletteOf(det, c.scores.lastOrNull()),
                coachNote = aiNote.meanings[com.deb.pulse.ui.CoachViewModel.keyOf(det)], onAsk = {})
        }
    }
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun a01Strain() = detail(Detail.STRAIN)
    @Config(qualifiers = "w393dp-h2600dp-xhdpi") @Test fun a02Sleep() = detail(Detail.SLEEP)
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun a03Drivers() = detail(Detail.DRIVERS)
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun a04Hr() = detail(Detail.HR)
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun a05Hrv() = detail(Detail.HRV)
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun a06Rhr() = detail(Detail.RHR)
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun a07Spo2() = detail(Detail.SPO2)
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun a08Breathing() = detail(Detail.BREATHING)
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun a09Debt() = detail(Detail.DEBT)
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun a10Bedwake() = detail(Detail.BEDWAKE)
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun a11Steps() = detail(Detail.STEPS)

    // ------------------------------------------------------------------ b: Train, routines, live workout, rest timer
    private inner class Fake(var w: Workout) : WorkoutActions {
        override fun typeOf(id: String) = this@FigmaExport2.typeOf(id)
        override fun name(id: String) = nameOf(id)
        override fun exercise(id: String) = exOf(id)
        override fun previous(exerciseId: String) = if (exerciseId == bench) listOf(LoggedSet(kg = 77.5, reps = 8), LoggedSet(kg = 77.5, reps = 8), LoggedSet(kg = 77.5, reps = 7)) else emptyList()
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
    private val filled by lazy {
        Workout("live", "Push A", startedAt = now - 1_964_000, exercises = listOf(
            WorkoutExercise("a", bench, listOf(LoggedSet(kg = 80.0, reps = 8, done = true, doneAt = now - 60_000), LoggedSet(kg = 80.0, reps = 8, entered = true),
                LoggedSet(kg = 80.0, reps = 7, entered = true)), restSec = 120),
            WorkoutExercise("b", "pull_up", listOf(LoggedSet(reps = 10, entered = true), LoggedSet(reps = 8))),
            WorkoutExercise("c", "lateral_raise_dumbbell", listOf(LoggedSet(kg = 10.0, reps = 12))),
        ))
    }
    private val routines by lazy {
        listOf(
            Routine("r1", "Push A", folderId = "f1", exercises = listOf(RoutineExercise("e1", bench, List(3) { PlannedSet(kg = 80.0, reps = 8) }),
                RoutineExercise("e2", "overhead_press_barbell", List(3) { PlannedSet(kg = 45.0, reps = 8) }), RoutineExercise("e3", "lateral_raise_dumbbell", List(3) { PlannedSet(kg = 10.0, reps = 12) }))),
            Routine("r2", "Legs", folderId = "f1", exercises = listOf(RoutineExercise("e4", "back_squat_barbell", List(4) { PlannedSet(kg = 100.0, reps = 5) }),
                RoutineExercise("e5", "romanian_deadlift_barbell", List(3) { PlannedSet(kg = 90.0, reps = 8) }))),
        )
    }
    private val folders = listOf(Folder("f1", "Strength block"))
    private val history by lazy {
        val day = 86_400_000L
        (1..9).map { i ->
            val start = now - i * 2 * day - 3_600_000
            Workout("w$i", if (i % 2 == 0) "Legs" else "Push A", startedAt = start, endedAt = start + 3_900_000, strain = 9.0 + i % 4, avgHr = 128.0, maxHr = 171.0,
                hcWritten = true, exercises = if (i % 2 == 0) listOf(
                    WorkoutExercise("a", "back_squat_barbell", List(4) { LoggedSet(SetKind.NORMAL, 95.0 + (9 - i) * 1.25, 5, done = true) }),
                    WorkoutExercise("b", "romanian_deadlift_barbell", List(3) { LoggedSet(SetKind.NORMAL, 90.0, 8, done = true) }))
                else listOf(
                    WorkoutExercise("a", bench, List(3) { LoggedSet(SetKind.NORMAL, 75.0 + (9 - i) * 1.25, 8, done = true) }),
                    WorkoutExercise("b", "pull_up", List(3) { LoggedSet(SetKind.NORMAL, null, 9, done = true) }),
                    WorkoutExercise("c", "lateral_raise_dumbbell", List(3) { LoggedSet(SetKind.NORMAL, 10.0, 12, done = true) })))
        }
    }
    private val watch: List<ImportedSession> by lazy {
        listOf(9, 30, 54).map { h ->
            val st = now - h * 3_600_000L
            ImportedSession(Imported.keyOf(st), "Tennis", st, st + 55 * 60_000L, "Fitbit", R.EXERCISE_TYPE_TENNIS,
                avgHr = 128.0 + h % 9, maxHr = 166.0, strain = 8.0 + h % 5, sportId = "tennis")
        }
    }
    @Composable private fun train(active: Workout? = filled, rs: List<Routine> = routines, fs: List<Folder> = folders, count: Int = 23) =
        TrainScreen(active, rs, fs, count, ::nameOf, {}, {}, {}, { _, _ -> }, {}, {}, { _, _ -> }, { _, _ -> }, {}, { _, _ -> }, {}, {}, {},
            specOf = { id -> exOf(id)?.moveSpec() })
    @Composable private fun live(w: Workout) { val f = Fake(w); LiveWorkoutScreen(f, f.w, lib, history, false, {}, {}) }
    private val summary by lazy { FinishState("live", WorkoutSummary(3_720_000, 6240.0, 14, 3, listOf(PrHit(bench, PrKind.E1RM, 101.3, 0), PrHit(bench, PrKind.HEAVIEST, 82.5, 0))),
        strainState = "", hcState = "Saved to Health Connect") }

    @Config(qualifiers = "w393dp-h1700dp-xhdpi") @Test fun b01TrainHome() = export("train") { train() }
    @Config(qualifiers = "w393dp-h1400dp-xhdpi") @Test fun b02RoutineEditor() = export("routine-editor") {
        RoutineEditorScreen(routines[0].copy(exercises = routines[0].exercises.mapIndexed { i, e -> if (i < 2) e.copy(supersetId = "s1") else e }), folders, lib, ::typeOf, ::nameOf, {}, {}, { _, _, _, _, _, _ -> })
    }
    @Config(qualifiers = "w393dp-h1500dp-xhdpi") @Test fun b03LiveWorkout() { RestTimer.skip(); LiveWorkoutRequests.openFinish = false; export("live-workout") { live(filled) } }
    @Config(qualifiers = "w393dp-h1500dp-xhdpi") @Test fun b04RestTimer() {
        RestTimer.skip(); LiveWorkoutRequests.openFinish = false
        export("rest-timer") { androidx.compose.runtime.LaunchedEffect(Unit) { RestTimer.start(84, "Bench Press (Barbell)") }; live(filled) }
    }
    @Config(qualifiers = "w393dp-h1600dp-xhdpi") @Test fun b05WorkoutDone() = export("workout-done") { FinishScreen(summary, history[0].copy(name = "Push A"), ::nameOf, ::typeOf, {}, {}, {}) }
    @Config(qualifiers = "w393dp-h1500dp-xhdpi") @Test fun b06ExercisePicker() = export("exercise-picker") {
        ExercisePicker(lib, "Add exercises", multi = true, onBack = {}, onPick = {}, onCreate = { _, _, _, _, _, _ -> }, recent = listOf(bench, "pull_up"))
    }

    // ------------------------------------------------------------------ c: History, exercise detail, Activities library
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun c01History() = export("history") { HistoryScreen(history, ::nameOf, ::typeOf, {}, {}) }
    @Config(qualifiers = "w393dp-h2200dp-xhdpi") @Test fun c02ExerciseDetail() = export("exercise-detail") {
        com.deb.pulse.ui.train.ExerciseDetailScreen(bench, history, ::nameOf, ::typeOf, exOf(bench), {}, {})
    }
    @Config(qualifiers = "w393dp-h1800dp-xhdpi") @Test fun c03WorkoutDetail() = export("workout-detail") { WorkoutDetailScreen(history[0], history, ::nameOf, ::typeOf, {}, {}, {}, {}, {}, {}) }
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun c04Activities() = export("activities") {
        Box(Modifier.fillMaxSize()) {
            ActivitiesScreen(null, false, emptyList(), watch, demo.first.scores, lib, null, ActLayout(), ::nameOf, ::typeOf, {}, {}, {}, {}, {}, {}, {}, {}, {}, {}, {})
            AskPulseFab(true, Modifier.align(Alignment.BottomEnd).padding(end = AskFab.END, bottom = AskFab.ABOVE_DOCK)) {}
        }
    }

    // ------------------------------------------------------------------ d: Log and meals
    private val mnow = 1_793_174_100_000L
    private fun rec(p: LogPayload, ts: Long, src: SourceType = SourceType.MANUAL, notes: String? = null) =
        if (src.isImport) LogRecords.imported(p, ts, null, 19800, src, "ref-$ts", if (src == SourceType.IMPORTED_HC) "Health Connect" else "Google Health", mnow)
        else LogRecords.create(p, ts, mnow, sourceType = src, notes = notes)
    @Composable private fun sheet(content: @Composable (Modifier) -> Unit) {
        Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.scrim))
            content(Modifier.navigationBarsPadding().padding(8.dp))
        }
    }
    private val gateOk = VisionGate(true, providerLabel = "OpenCode", modelId = "claude-haiku-5-5")
    private fun estimate() = MealEstimate(
        listOf(
            MealItemEstimate("Chicken curry", "1 bowl (~250 g)", 250.0, 410.0, 32.0, 12.0, 26.0, confidence = 0.8),
            MealItemEstimate("Jeera rice", "1 cup", 180.0, 290.0, 5.5, 58.0, 4.5, confidence = 0.7),
            MealItemEstimate("Roti", "2 pieces", 80.0, 220.0, 7.0, 40.0, 4.0, fiberG = 6.0, confidence = 0.5),
            MealItemEstimate("Cucumber salad", "small side", 80.0, 25.0, 1.0, 5.0, 0.2, confidence = 0.35),
        ),
        MealTotals(945.0, 45.5, 115.0, 34.7), 0.62, "Oil amount is hard to judge from a photo.", partial = false, model = "claude-haiku-5-5",
    )
    @Test fun d01LogWater() = export("log-water") { sheet { m -> QuickLogContent(MetricKey.WATER, null, UnitSystem.METRIC, mnow, { _, _, _ -> }, m, context = QuickLogContext(todayWaterMl = 1250.0)) } }
    @Test fun d02LogCheckIn() = export("log-checkin") { sheet { m -> CheckInContent(rec(CheckIn(energy = 4, stress = 2, soreness = 3, alcoholUnits = 1.0, caffeineMg = 160.0, tags = listOf("travel", "late_screen")), mnow - 3_600_000L), mnow, { _, _, _ -> }, m) } }
    @Config(qualifiers = "w393dp-h1700dp-xhdpi") @Test fun d03MealReview() = export("meal-review") {
        MealPhotoFlow(MealFlowUi(step = MealStep.REVIEW, draft = MealDraft.fromEstimate(estimate(), MealType.LUNCH), gate = gateOk, ts = mnow), mnow, MealActions())
    }
    @Config(qualifiers = "w393dp-h1300dp-xhdpi") @Test fun d04MealStart() = export("meal-start") {
        MealPhotoFlow(MealFlowUi(mealType = MealType.LUNCH, ts = mnow, gate = gateOk), mnow, MealActions())
    }
    @Config(qualifiers = "w393dp-h1800dp-xhdpi") @Test fun d05WeightHistory() {
        val h = 3_600_000L; val d = 24 * h
        export("log-weight-history") {
            val recs = listOf(
                rec(Weight(72.1, bodyFatPct = 18.4), mnow - 2 * h), rec(Weight(72.6), mnow - d - 3 * h), rec(Weight(72.9), mnow - 3 * d, SourceType.IMPORTED_HC),
                rec(Weight(73.2, bodyFatPct = 18.9), mnow - 5 * d, notes = "After travel"),
            ) + (6..40 step 2).map { rec(Weight(73.0 + (it % 5) * 0.15 + it * 0.02), mnow - it * d) }
            val bmi = Bmi.fromRecords(recs + rec(Height(178.0), mnow - 40 * d), BmiCutoffs.ASIA_PACIFIC)
            MetricHistoryScreen(MetricKey.WEIGHT, LogHistory.collapse(recs), UnitSystem.METRIC, mnow, {}, {}, {}, bmi = bmi, onRelated = {})
        }
    }

    // ------------------------------------------------------------------ e: meditation
    private val mday = LocalDate.of(2026, 10, 28)
    private val mz = ZoneId.of("Asia/Kolkata")
    private fun entries(): List<MedEntry> {
        val modes = listOf(MedMode.CALM, MedMode.SLEEP, MedMode.FOCUS, MedMode.RECOVERY, MedMode.BODY_SCAN, MedMode.BOX)
        return listOf(0, 1, 2, 3, 6, 9, 10, 13).mapIndexed { i, back ->
            val end = mday.minusDays(back.toLong()).atTime(21, 30).atZone(mz).toInstant().toEpochMilli()
            val sec = listOf(600, 900, 480, 720, 600, 300, 600, 1200)[i]
            MedEntry("e$i", end - sec * 1000L, end, modes[i % modes.size], sec, if (i == 3) sec / 2 else sec,
                listOf("Settling the day", "Into sleep", "A clear start", "Easy exhales", "Head to toe", "Four sides")[i % 6], MedScript.Source.AI)
        }
    }
    private fun session(mode: MedMode, min: Int): MedSessionData {
        val ctx = MedContext(mode, min, LocalTime.of(20, 30), mday, recovery = 28)
        val script = OfflineScripts.build(ctx, "r-${mode.id}").copy(title = "Long, easy exhales", why = "Recovery is low today, so this one leans on long, easy exhales.")
        val t0 = TimelineBuilder.build(script)
        val clips = t0.cues().mapValues { (k, v) -> Clip(File("none/$k"), TimelineBuilder.estimateMs(v, mode.pace.wpm)) }
        val t = TimelineBuilder.build(script, QueuePlan.spokenMs(clips))
        return MedSessionData(script.id, script, t, QueuePlan.plan(t, clips), TtsVoice(TtsProvider.GEMINI, TtsProvider.GEMINI.defaultModel, "Sulafat", "warm"), null, null, script.sound)
    }
    @Config(qualifiers = "w393dp-h1900dp-xhdpi") @Test fun e01MeditationHome() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
        val summary = MedStats.summary(entries(), mday, mz)
        export("meditation-home") {
            MedHomeScreen(MedHomeUi(MedMode.RECOVERY, 10, "Recovery is low today, so this one leans on long, easy exhales.", 28, 74, summary,
                WeeklyNote.Note.Suppressed("Meditate on 2 more days to compare your sleep.", 1, 9), voiceReady = false, coachWrites = true, today = mday, greeting = "Good evening"),
                {}, {}, {}, {}, {})
        }
    }
    @Test fun e02MeditationPlayer() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"))
        val s = session(MedMode.RECOVERY, 10)
        val pos = s.timeline.events.filterIsInstance<Ev.Breath>().first { it.phase == BreathPhase.INHALE && it.cycle >= 2 }.let { it.startMs + it.durMs - 200 }
        export("meditation-player") {
            MedPlayerScreen(MedPlayerUi(s, RunPhase.PLAYING, haptics = true, captions = true, gains = MedGains(), suggestDnd = false), androidx.compose.runtime.remember { mutableLongStateOf(pos) },
                {}, {}, {}, {}, {}, {}, mixerOpen = false, forceBakedBody = true)
        }
    }

    // ------------------------------------------------------------------ f: Coach chat
    @Test fun f01CoachChat() {
        val ist = ZoneId.of("Asia/Calcutta")
        val clock = Clock.fixed(LocalDateTime.of(2026, 10, 30, 8, 53).atZone(ist).toInstant(), ist)
        fun t(d: Int, h: Int, m: Int) = LocalDateTime.of(2026, 10, d, h, m).atZone(ist).toInstant().toEpochMilli()
        val thread = ChatUi(listOf(
            ChatMsg(1, "user", "How did today go?", at = t(29, 22, 8)),
            ChatMsg(2, "assistant", "Thu 29 Oct: recovery was an estimated 38%, HRV 82 ms against your 86 ms baseline and resting heart rate 68 bpm against your usual 65. You slept 7:27, about 2 h short of your 9:53 need.", at = t(29, 22, 10)),
            ChatMsg(3, "user", "how to approach my day today?", at = t(30, 8, 52)),
            ChatMsg(4, "assistant", "Keep it moderate: a strain of 10–13 fits 43% recovery. Pick legs or an easy zone 2 session, and aim to be in bed by 22:45.", at = t(30, 8, 53)),
        ))
        export("coach-chat") { AskPulseScreen(thread, CoachUi(hasKey = true, maskedKey = "•••• 9f2c"), null, {}, {}, {}, {}, clock = clock) }
    }

    // ------------------------------------------------------------------ g: Settings, Data check, onboarding
    private val statuses = DataType.entries.map {
        when (it) {
            DataType.STEPS -> TypeStatus(it, ReadState.OK, 59, Instant.now(), setOf("com.google.android.apps.fitness"), 500, 3)
            DataType.EXERCISE -> TypeStatus(it, ReadState.PARTIAL, 0, null, emptySet(), 16300, 2, 1, 3, "no answer within 8 s (2 tries)")
            DataType.HEART_RATE, DataType.SLEEP -> TypeStatus(it, ReadState.OK, 1240, Instant.now(), setOf("com.google.android.apps.fitness"), 900, 2)
            else -> TypeStatus(it, ReadState.EMPTY, 0, null, emptySet(), 20, 2)
        }
    }
    private val setup = SetupInfo("1.1.1", "Xiaomi 2312DRA50I", 34, "HyperOS OS1.0", "AVAILABLE", "built into Android", "17 (37) · U-ext 23", "5.10.1.health-mobile-1104127814", null, emptyList(), emptyList())
    private val diag get() = Diagnostics(Instant.now(), 18200, null, "incremental", 120, types = statuses, setup = setup, cloud = null)
    private val cloudOk get() = CloudReport("you@example.com", CloudState.OK, null, Instant.now(), 2300, LocalDate.now().minusDays(2), LocalDate.now(),
        GhKind.entries.map { GhStatus(it, ReadState.OK, 200, 30, 1) })
    private val coachKey = CoachUi(hasKey = true, maskedKey = "•••• 9f2c", provider = CoachProvider.OPENCODE, plan = CoachPlan.GO,
        savedKeys = mapOf(CoachProvider.OPENCODE to "•••• 9f2c"), testResult = "OK · OpenCode Go · claude-haiku-5-5", testOk = true)
    @Config(qualifiers = "w393dp-h4600dp-xhdpi") @Test fun g01Settings() = export("settings") {
        val vm = androidx.compose.runtime.remember { com.deb.pulse.ui.TrainViewModel(app) }
        SettingsScreen(AppSettings(profile = UserProfile(28, Sex.MALE, null), ghAccount = "you@example.com"), demo.first, emptySet(), diag, {}, {}, {}, {}, {}, {}, showBack = false,
            onOpen = {},
            account = { com.deb.pulse.ui.train.AccountSettings(vm, Account(AccountMode.LOCAL, "Deb", 65.0, loaded = true), 28, Sex.MALE) },
            coach = { AiCoachSettings(coachKey, {}, {}, {}, {}, {}, {}) },
            dataSource = { DataSourceTile(AppSettings(ghAccount = "you@example.com"), cloudOk, false, null, {}, {}, {}, {}) })
    }
    @Config(qualifiers = "w393dp-h3600dp-xhdpi") @Test fun g02DataCheck() = export("data-check") { DataCheckScreen(diag.copy(cloud = cloudOk), null, false, {}, {}, ghAccount = "you@example.com") }
    @Config(qualifiers = "w393dp-h1500dp-xhdpi") @Test fun g03Onboarding() = export("onboarding") { OnboardingScreen(Gate.NEEDS_PERMISSION, {}, {}, {}) }
    @Config(qualifiers = "w393dp-h1400dp-xhdpi") @Test fun g04Account() = export("account-choice") { AccountScreen(ProfileDraft("Deb", 28, Sex.MALE, 65.0), false, false, {}, { _, _, _ -> }) }

    // ------------------------------------------------------------------ h: dock + FAB (each tab active), as a component sheet
    @Config(qualifiers = "w393dp-h560dp-xhdpi") @Test fun h01DockFab() = run {
        // Bloom film grain is an AGSL RuntimeShader; the software-canvas capture rejects it, so render the grain-free fallback.
        com.deb.pulse.ui.fx.FxClock.shadersAllowed = false
        export("dock-fab") {
        Column(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) {
            (0..3).forEach { sel -> Box(Modifier.fillMaxWidth().height(110.dp)) { dockBar(Modifier.align(Alignment.BottomCenter), sel) } }
            Box(Modifier.fillMaxWidth().height(110.dp)) { AskPulseFab(true, Modifier.align(Alignment.Center)) {} }
        }
        }
    }

    // ------------------------------------------------------------------ i: empty states
    private fun emptyCache(): CachedState {
        val inputs = (0 until 30).map { i -> val d = today.minusDays(29L - i); DailyInputs(d, steps = if (i % 4 == 3) null else 3000L + i * 97L, totalKcal = 1900.0 + i) }
        val scores = ScoreEngine.computeAll(inputs, UserProfile(), zone)
        return CachedState(scores, DataCoverage(steps = true, totalKcal = true, sourceApps = setOf("com.android.healthconnect.phone", "com.google.android.apps.fitness")), Instant.now(), loaded = true)
    }
    private val userStatuses = DataType.entries.map {
        when (it) {
            DataType.STEPS -> TypeStatus(it, ReadState.OK, 59, Instant.now(), setOf("com.android.healthconnect.phone", "com.google.android.apps.fitness"), 500, 3)
            DataType.EXERCISE -> TypeStatus(it, ReadState.PARTIAL, 0, null, emptySet(), 16300, 2, 1, 3, "no answer within 8 s (2 tries)")
            else -> TypeStatus(it, ReadState.EMPTY, 0, null, emptySet(), 20, 2)
        }
    }
    @Config(qualifiers = "w393dp-h2400dp-xhdpi") @Test fun i01TodayEmpty() = export("today-empty") {
        Box(Modifier.fillMaxSize()) {
            HomeScreen(emptyCache(), false, false, null, null, userStatuses, null, {}, {}, {}, {}, suggestCloud = true)
            dockBar(Modifier.align(Alignment.BottomCenter))
        }
    }
    @Test fun i02HistoryEmpty() = export("history-empty") { HistoryScreen(emptyList(), ::nameOf, ::typeOf, {}, {}) }
    @Config(qualifiers = "w393dp-h1200dp-xhdpi") @Test fun i03TrainEmpty() = export("train-empty") { train(active = null, rs = emptyList(), fs = emptyList(), count = 0) }
}
