package com.deb.pulse.render

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.CoachPlan
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.ImagePrep
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.AppSettings
import com.deb.pulse.data.CachedState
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
import com.deb.pulse.log.MealType
import com.deb.pulse.med.MedEntry
import com.deb.pulse.med.MedMode
import com.deb.pulse.med.MedScript
import com.deb.pulse.med.MedStats
import com.deb.pulse.med.WeeklyNote
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.Folder
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.PlannedSet
import com.deb.pulse.train.Routine
import com.deb.pulse.train.RoutineExercise
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutExercise
import com.deb.pulse.train.data.Account
import com.deb.pulse.train.data.AccountMode
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.train.data.RestTimer
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.WorkoutActions
import com.deb.pulse.ui.dash.DashboardLayout
import com.deb.pulse.ui.dash.Layout
import com.deb.pulse.ui.dash.TodayFixtures
import com.deb.pulse.ui.dash.rememberStaticDash
import com.deb.pulse.ui.fx.DockIcon
import com.deb.pulse.ui.fx.DockItem
import com.deb.pulse.ui.fx.GlassDock
import com.deb.pulse.ui.fx.moveSpec
import com.deb.pulse.ui.log.MealActions
import com.deb.pulse.ui.log.MealFlowUi
import com.deb.pulse.ui.log.MealPhoto
import com.deb.pulse.ui.log.MealPhotoFlow
import com.deb.pulse.ui.log.VisionGate
import com.deb.pulse.ui.med.MedHomeScreen
import com.deb.pulse.ui.med.MedHomeUi
import com.deb.pulse.ui.screens.AiCoachSettings
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.DataSourceTile
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.SettingsScreen
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import com.deb.pulse.ui.theme.ThemePicker
import com.deb.pulse.ui.theme.eva.EvaSpecimen
import com.deb.pulse.ui.train.HistoryScreen
import com.deb.pulse.ui.train.LiveWorkoutRequests
import com.deb.pulse.ui.train.LiveWorkoutScreen
import com.deb.pulse.ui.train.TrainScreen
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * v1.0.1 EVA Console renders (preset id "cyberpunk"), 393 dp: Today (top, scrolled, full), Train home, live workout,
 * History, Settings (top + full), Theme picker, Meal pick, Meditation home, plus the console-piece specimen.
 * Run: -Ppulse.render -Ppulse.renderOut=design/screens-v1.0.1/eva --tests 'com.deb.pulse.render.V101EvaRender'.
 * Optional -Ppulse.evaPreset=<id> renders the same set in another preset (comparison only).
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V101EvaRender : RenderBase() {
    @After fun resetTheme() = ThemeController.resetForTest()

    private val presetId get() = System.getProperty("pulse.evaPreset") ?: Presets.CYBERPUNK
    private val tag get() = if (presetId == Presets.CYBERPUNK) "eva" else presetId

    private fun eva(h: Int = 852, content: @Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers("w393dp-h${h}dp-xhdpi")
        ThemeController.resetForTest(null, ThemeConfig(presetId = presetId, basePresetId = presetId))
        show { Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) { content() } }
    }

    @Composable private fun androidx.compose.foundation.layout.BoxScope.dock(sel: Int) {
        val tk = PulseTheme.tokens
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
            GlassDock(listOf(DockItem("Today", DockIcon.TODAY, tk.atmos.recovery), DockItem("Train", DockIcon.TRAIN, tk.atmos.train),
                DockItem("History", DockIcon.HISTORY, tk.atmos.dusk), DockItem("Settings", DockIcon.SETTINGS, tk.atmos.graphite)), sel) {}
        }
    }

    // ------------------------------------------------------------------ Today
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val demo by lazy {
        CachedState(ScoreEngine.computeAll(DemoData.generate(120, zone), UserProfile(), zone).takeLast(90), DemoData.coverage, Instant.now(), loaded = true)
    }
    private val logs by lazy { TodayFixtures.logs(today, zone) }
    private val coachUi get() = CoachUi(hasKey = false, note = RuleCoach.note(demo.scores), noteInfo = "Rule-based note")

    @Composable private fun todayPage(s: ScrollState) {
        val dash = rememberStaticDash(Layout.show(DashboardLayout.default(), "regularity"), logs)
        HomeScreen(demo, true, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = {
            CoachCard(coachUi, paletteOf(Detail.RECOVERY, demo.scores.lastOrNull()), onAsk = {}, onRefresh = {})
        }, scroll = s, dash = dash)
    }

    @Test fun s00Specimen() { eva(900) { EvaSpecimen(Modifier.statusBarsPadding()) }; shot("00-specimen-$tag", 600) }

    @Test fun s01TodayTop() {
        eva { val s = rememberScrollState(); Box(Modifier.fillMaxSize()) { todayPage(s); dock(0) } }
        shot("01-today-top-$tag", 2600)
    }

    @Test fun s02TodayScrolled() {
        var st: ScrollState? = null
        eva { val s = rememberScrollState(); st = s; Box(Modifier.fillMaxSize()) { todayPage(s); dock(0) } }
        rule.mainClock.advanceTimeBy(1200)
        rule.runOnUiThread { st!!.dispatchRawDelta(1500f * 2f) }
        shot("02-today-scrolled-$tag", 1600)
    }

    @Test fun s03TodayFull() { eva(3200) { val s = rememberScrollState(); todayPage(s) }; shot("03-today-full-$tag", 2600) }

    // ------------------------------------------------------------------ Train, live, history
    private val lib by lazy { BundledLibrary.load(app) }
    private val now = System.currentTimeMillis()
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private fun exOf(id: String) = lib.firstOrNull { it.id == id }
    private val bench = "bench_press_barbell"

    private inner class Fake(var w: Workout) : WorkoutActions {
        override fun typeOf(id: String) = this@V101EvaRender.typeOf(id)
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

    @Test fun s04TrainHome() {
        eva { Box(Modifier.fillMaxSize()) {
            TrainScreen(null, routines, folders, 23, ::nameOf, {}, {}, {}, { _, _ -> }, {}, {}, { _, _ -> }, { _, _ -> }, {}, { _, _ -> }, {}, {}, {},
                specOf = { id -> exOf(id)?.moveSpec() })
            dock(1)
        } }
        shot("04-train-home-$tag", 1600)
    }

    @Test fun s05LiveWorkout() {
        RestTimer.skip(); LiveWorkoutRequests.openFinish = false
        eva { val f = Fake(filled); LiveWorkoutScreen(f, f.w, lib, history, false, {}, {}) }
        shot("05-live-workout-$tag", 1600)
    }

    @Test fun s06History() {
        eva { Box(Modifier.fillMaxSize()) { HistoryScreen(history, ::nameOf, ::typeOf, {}, {}); dock(2) } }
        shot("06-history-$tag", 1600)
    }

    // ------------------------------------------------------------------ Settings
    private val statuses = DataType.entries.map {
        when (it) {
            DataType.STEPS -> TypeStatus(it, ReadState.OK, 59, Instant.now(), setOf("com.google.android.apps.fitness"), 500, 3)
            DataType.HEART_RATE, DataType.SLEEP -> TypeStatus(it, ReadState.OK, 1240, Instant.now(), setOf("com.google.android.apps.fitness"), 900, 2)
            else -> TypeStatus(it, ReadState.EMPTY, 0, null, emptySet(), 20, 2)
        }
    }
    private val setup = SetupInfo("1.0", "Xiaomi 2312DRA50I", 34, "HyperOS OS1.0", "AVAILABLE", "built into Android", "17 (37) · U-ext 23", "5.10.1.health-mobile-1104127814", null, emptyList(), emptyList())
    private val diag get() = Diagnostics(Instant.now(), 18200, null, "incremental", 120, types = statuses, setup = setup, cloud = null)
    private val cloudOk get() = CloudReport("you@example.com", CloudState.OK, null, Instant.now(), 2300, LocalDate.now().minusDays(2), LocalDate.now(),
        GhKind.entries.map { GhStatus(it, ReadState.OK, 200, 30, 1) })
    private val coachKey = CoachUi(hasKey = true, maskedKey = "•••• 9f2c", provider = CoachProvider.OPENCODE, plan = CoachPlan.GO,
        savedKeys = mapOf(CoachProvider.OPENCODE to "•••• 9f2c"), testResult = "OK · OpenCode Go · glm-5.3-flash", testOk = true)

    @Composable private fun settingsMain() {
        val vm = androidx.compose.runtime.remember { com.deb.pulse.ui.TrainViewModel(app) }
        SettingsScreen(AppSettings(profile = UserProfile(28, Sex.MALE, null), ghAccount = "you@example.com"), demo, emptySet(), diag, {}, {}, {}, {}, {}, {}, showBack = false,
            onOpen = {},
            account = { com.deb.pulse.ui.train.AccountSettings(vm, Account(AccountMode.LOCAL, "Deb", 65.0, loaded = true), 28, Sex.MALE) },
            coach = { AiCoachSettings(coachKey, {}, {}, {}, {}, {}, {}) },
            dataSource = { DataSourceTile(AppSettings(ghAccount = "you@example.com"), cloudOk, false, null, {}, {}, {}, {}) })
    }

    @Test fun s07SettingsTop() { eva { Box(Modifier.fillMaxSize()) { settingsMain(); dock(3) } }; shot("07-settings-top-$tag", 1600) }
    @Test fun s07bSettingsFull() { eva(4600) { settingsMain() }; shot("07b-settings-full-$tag", 1600) }

    // ------------------------------------------------------------------ Theme picker
    @Test fun s08ThemePicker() {
        eva(1500) {
            Column(Modifier.fillMaxSize().statusBarsPadding().padding(16.dp)) {
                Text("Theme", style = PulseTheme.type.headline, modifier = Modifier.padding(bottom = 16.dp))
                ThemePicker(pickImage = { null })
            }
        }
        shot("08-theme-picker-$tag", 1200)
    }

    // ------------------------------------------------------------------ Meal pick
    private fun res(name: String) = V101EvaRender::class.java.classLoader!!.getResourceAsStream("mealfix/$name")!!.readBytes()
    private val real by lazy {
        val dir = ImagePrep.tempDir(app.filesDir).also { it.mkdirs() }
        listOf("plate1.jpg", "plate2_o6.jpg").map { n ->
            val f = File(dir, "eva-$n").apply { writeBytes(res(n)) }
            ImagePrep.preview(f)!!.asImageBitmap()
        }
    }
    private val gemini = VisionGate(true, providerLabel = "Google AI Studio", modelId = "gemini-3.8-flash", provider = CoachProvider.GEMINI)

    @Test fun s09MealPick() {
        val ts = 1_793_174_100_000L
        val ph = real.mapIndexed { i, b -> MealPhoto("p$i", null, b) }
        eva(1300) { MealPhotoFlow(MealFlowUi(photos = ph, mealType = MealType.LUNCH, gate = gemini, ts = ts, hint = "2 rotis, cooked in ghee"), ts, MealActions()) }
        shot("09-meal-pick-$tag", 1600)
    }

    // ------------------------------------------------------------------ Meditation home
    private val mz = ZoneId.of("Asia/Kolkata")
    private val mday = LocalDate.of(2026, 10, 28)
    private fun entries(): List<MedEntry> {
        val modes = listOf(MedMode.CALM, MedMode.SLEEP, MedMode.FOCUS, MedMode.RECOVERY, MedMode.BODY_SCAN, MedMode.BOX)
        return listOf(0, 1, 2, 3, 6, 9, 10, 13).mapIndexed { i, back ->
            val end = mday.minusDays(back.toLong()).atTime(21, 30).atZone(mz).toInstant().toEpochMilli()
            val sec = listOf(600, 900, 480, 720, 600, 300, 600, 1200)[i]
            MedEntry("e$i", end - sec * 1000L, end, modes[i % modes.size], sec, if (i == 3) sec / 2 else sec,
                listOf("Settling the day", "Into sleep", "A clear start", "Easy exhales", "Head to toe", "Four sides")[i % 6], MedScript.Source.AI)
        }
    }

    @Test fun s10MeditationHome() {
        java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Kolkata"))
        val summary = MedStats.summary(entries(), mday, mz)
        eva { MedHomeScreen(MedHomeUi(MedMode.RECOVERY, 10, "Recovery is low today, so this one leans on long, easy exhales.", 28, 74, summary,
            WeeklyNote.Note.Suppressed("Meditate on 2 more days to compare your sleep.", 1, 9), voiceReady = false, coachWrites = true, today = mday, greeting = "Good evening"),
            {}, {}, {}, {}, {}) }
        shot("10-meditation-home-$tag", 1400)
    }
}
