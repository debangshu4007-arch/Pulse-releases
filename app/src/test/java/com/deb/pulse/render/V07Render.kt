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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.CoachNote
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.PulseAge
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.train.BodyLoad
import com.deb.pulse.train.BodyScan
import com.deb.pulse.train.ExerciseType
import com.deb.pulse.train.LoggedSet
import com.deb.pulse.train.Region
import com.deb.pulse.train.SetKind
import com.deb.pulse.train.Workout
import com.deb.pulse.train.WorkoutExercise
import com.deb.pulse.train.data.Account
import com.deb.pulse.train.data.AccountMode
import com.deb.pulse.train.data.BundledLibrary
import com.deb.pulse.ui.ChatMsg
import com.deb.pulse.ui.ChatUi
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.P
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.DockIcon
import com.deb.pulse.ui.fx.DockItem
import com.deb.pulse.ui.fx.GlassDock
import com.deb.pulse.ui.screens.AiCoachSettings
import com.deb.pulse.ui.screens.AskPulseScreen
import com.deb.pulse.ui.screens.BodyScanCard
import com.deb.pulse.ui.screens.BodyScanScreen
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.DetailScreen
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.LocalAnimScope
import com.deb.pulse.ui.screens.LocalSharedScope
import com.deb.pulse.ui.screens.PulseAgeCard
import com.deb.pulse.ui.screens.PulseAgeScreen
import com.deb.pulse.ui.screens.container
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.train.AccountScreen
import com.deb.pulse.ui.train.ExerciseStatsList
import com.deb.pulse.ui.train.HistoryScreen
import com.deb.pulse.ui.train.ProfileDraft
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * v0.7 renders (design/screens-v0.7): Today with the Coach card, Body scan and Pulse Age; detail pages with the tapped
 * card's palette and "What this means"; the Strain card → page transform; History and Exercise stats (empty and
 * typical); Settings (Account local-only, AI coach); Ask Pulse; Body scan empty / typical / heavy legs front and back;
 * Pulse Age calibrating and settled.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V07Render : RenderBase() {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private val lib by lazy { BundledLibrary.load(app) }
    private fun typeOf(id: String) = lib.firstOrNull { it.id == id }?.type ?: ExerciseType.WEIGHT_REPS
    private fun nameOf(id: String) = lib.firstOrNull { it.id == id }?.name ?: id
    private fun exOf(id: String) = lib.firstOrNull { it.id == id }

    private val demo by lazy {
        val inputs = DemoData.generate(120, zone)
        val scores = ScoreEngine.computeAll(inputs, UserProfile(), zone).takeLast(90)
        CachedState(scores, DemoData.coverage, Instant.now(), loaded = true) to DemoData.timelines(inputs, UserProfile(), zone)
    }

    private fun s(kg: Double?, reps: Int) = LoggedSet(SetKind.NORMAL, kg, reps, done = true)
    private fun w(id: String, name: String, daysAgo: Long, vararg ex: Pair<String, List<LoggedSet>>): Workout {
        val start = today.minusDays(daysAgo).atTime(18, 30).atZone(zone).toInstant().toEpochMilli()
        return Workout(id, name, startedAt = start, endedAt = start + 3_900_000, exercises = ex.mapIndexed { i, (e, sets) -> WorkoutExercise("u$i", e, sets) }, strain = 9.0 + (daysAgo % 4))
    }
    private fun push(d: Long, k: Double = 1.0) = w("p$d", "Push A", d, "bench_press_barbell" to List(3) { s(80.0 * k, 8) }, "overhead_press_barbell" to List(3) { s(45.0 * k, 8) }, "triceps_rope_pushdown_cable" to List(3) { s(25.0, 12) })
    private fun pull(d: Long) = w("u$d", "Pull", d, "pull_up" to List(3) { s(null, 9) }, "bent_over_row_barbell" to List(3) { s(70.0, 10) }, "bicep_curl_dumbbell" to List(3) { s(14.0, 12) })
    private fun legs(d: Long, k: Double = 1.0, extra: Int = 0) = w("l$d", "Legs", d, "back_squat_barbell" to List(4 + extra) { s(100.0 * k, 5) }, "romanian_deadlift_barbell" to List(3 + extra) { s(80.0 * k, 8) },
        "leg_press_machine" to List(3 + extra) { s(160.0 * k, 10) }, "standing_calf_raise_machine" to List(3) { s(60.0, 12) })

    /** Six weeks of push / pull / legs, three sessions a week. */
    private val typical by lazy { (0 until 42 step 2).mapIndexed { i, d -> val k = 1.0 + (42 - d) / 42.0 * 0.12; when (i % 3) { 0 -> push(d.toLong() + 1, k); 1 -> pull(d.toLong() + 1); else -> legs(d.toLong() + 1, k) } }.sortedByDescending { it.startedAt } }
    /** Same, but the last week is four heavy leg days and nothing else. */
    private val heavyLegs by lazy { (typical.filter { it.startedAt < today.minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli() } +
        listOf(1L, 2L, 4L, 6L).map { legs(it, 1.15, extra = 2) }).sortedByDescending { it.startedAt } }

    private fun scans(ws: List<Workout>): Map<Int, BodyScan> = listOf(7, 30).associateWith { win ->
        BodyLoad.scan(ws, ::exOf, ::typeOf, ::nameOf, 72.0, today, zone, emptyList(), demo.first.scores, UserProfile().maxHr, win)
    }

    private fun age(days: Int = 90): PulseAge.Result {
        val sc = demo.first.scores.takeLast(days)
        val strength = typical.groupBy { Instant.ofEpochMilli(it.startedAt).atZone(zone).toLocalDate() }.mapValues { (_, l) -> l.sumOf { (it.durationMs() / 60000).toDouble() } }
        return PulseAge.compute(sc, UserProfile(age = 28, sex = Sex.MALE), strength)
    }

    private val aiNote by lazy {
        CoachNote("Recovery is 75 %, carried by HRV at 64 ms against your usual 53 ms; resting heart rate is steady at 55 bpm. You've already logged a strain of 18.2, so keep the evening easy, and be in bed by 22:45 to cover a 7 h 50 min need after a hard day.",
            "14–17", "22:45", RuleCoach.meanings(demo.first.scores) + ("recovery" to "75 % means you're well recovered: HRV is about 20 % above your 30-day norm and resting heart rate is at its usual level, so your body handled the last few days well. A hard session fits today; the sleep after it decides tomorrow."),
            CoachNote.Source.AI, "glm-5.3-flash")
    }
    private val coachAi get() = CoachUi(hasKey = true, maskedKey = "•••• 9f2c", note = aiNote, noteInfo = "AI note · glm-5.3-flash")
    private val coachRules get() = CoachUi(hasKey = false, note = RuleCoach.note(demo.first.scores), noteInfo = "Rule-based note · add a key in Settings → AI coach for AI notes")

    @Composable private fun dock(m: Modifier, sel: Int = 0) {
        Box(m) { GlassDock(listOf(DockItem("Today", DockIcon.TODAY, Atmo.Recovery), DockItem("Train", DockIcon.TRAIN, Atmo.Train), DockItem("History", DockIcon.HISTORY, Atmo.Dusk), DockItem("Settings", DockIcon.SETTINGS, Atmo.Graphite)), sel) {} }
    }

    @Composable private fun today(ws: List<Workout>) {
        val c = demo.first
        val sc = scans(ws)
        val pa = age()
        Box(Modifier.fillMaxSize()) {
            HomeScreen(c, true, false, null, null, emptyList(), null, {}, {}, {}, {},
                coach = { CoachCard(coachAi, paletteOf(Detail.RECOVERY, c.scores.lastOrNull()), onAsk = {}, onRefresh = {}) },
                middle = {
                    BodyScanCard(sc.getValue(7), Modifier.container("BODY")) {}
                    Spacer(Modifier.height(10.dp))
                    PulseAgeCard(pa, Modifier.container("AGE")) {}
                })
            dock(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 14.dp))
        }
    }

    // ------------------------------------------------------------------------------------------- Today

    @Test fun todayTop() { show { today(typical) }; shot("01-today-a", 300); shot("01-today-b", 2400) }

    @Config(qualifiers = "w393dp-h2900dp-xhdpi")
    @Test fun todayFull() { show { today(typical) }; shot("02-today-full", 2600) }

    @Config(qualifiers = "w393dp-h1100dp-xhdpi")
    @Test fun coachCards() {
        show {
            Column(Modifier.fillMaxSize().background(P.Bg).statusBarsPadding().padding(14.dp)) {
                CoachCard(coachAi, paletteOf(Detail.RECOVERY, demo.first.scores.lastOrNull()), onAsk = {}, onRefresh = {})
                Spacer(Modifier.height(14.dp))
                CoachCard(coachRules, paletteOf(Detail.RECOVERY, demo.first.scores.lastOrNull()), onAsk = {}, onRefresh = {})
                Spacer(Modifier.height(14.dp))
                CoachCard(coachAi.copy(generating = true), Atmo.Dusk, onAsk = {}, onRefresh = {})
            }
        }
        shot("03-coach-cards", 1800)
    }

    // ------------------------------------------------------------------------------------------- detail

    private fun detail(det: Detail, name: String) {
        val (c, tl) = demo
        val pal = paletteOf(det, c.scores.lastOrNull())
        show { DetailScreen(det, c.scores, c.coverage, tl, UserProfile(), onBack = {}, palette = pal, coachNote = aiNote.meanings[com.deb.pulse.ui.CoachViewModel.keyOf(det)], onAsk = {}) }
        shot(name, 2400)
    }
    @Config(qualifiers = "w393dp-h2100dp-xhdpi") @Test fun dRecovery() = detail(Detail.RECOVERY, "10-detail-recovery")
    @Config(qualifiers = "w393dp-h2100dp-xhdpi") @Test fun dStrain() = detail(Detail.STRAIN, "11-detail-strain")
    @Config(qualifiers = "w393dp-h2100dp-xhdpi") @Test fun dSleep() = detail(Detail.SLEEP, "12-detail-sleep")
    @Config(qualifiers = "w393dp-h2100dp-xhdpi") @Test fun dHr() = detail(Detail.HR, "13-detail-hr")
    @Config(qualifiers = "w393dp-h2100dp-xhdpi") @Test fun dSteps() = detail(Detail.STEPS, "14-detail-steps")

    /** Strain card → page and back; every frame must show the strain palette, never black. */
    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test fun transform() {
        val (c, tl) = demo
        val open = mutableStateOf(false)
        val pal = paletteOf(Detail.STRAIN, c.scores.lastOrNull())
        show {
            SharedTransitionLayout {
                AnimatedContent(open.value, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(200, delayMillis = 180)) }, label = "t") { o ->
                    CompositionLocalProvider(LocalSharedScope provides this@SharedTransitionLayout, LocalAnimScope provides this) {
                        if (!o) Box(Modifier.fillMaxSize()) { HomeScreen(c, true, false, null, null, emptyList(), null, {}, {}, {}, {}) }
                        else DetailScreen(Detail.STRAIN, c.scores, c.coverage, tl, UserProfile(), onBack = {}, palette = pal)
                    }
                }
            }
        }
        shot("20-transform-0", 1500)
        open.value = true
        shot("20-transform-1", 48); shot("20-transform-2", 64); shot("20-transform-3", 96); shot("20-transform-4", 140); shot("20-transform-5", 900)
        open.value = false
        shot("20-transform-6", 80); shot("20-transform-7", 160); shot("20-transform-8", 900)
    }

    // ------------------------------------------------------------------------------------------- History / stats

    @Test fun historyEmpty() { show { Box(Modifier.fillMaxSize()) { HistoryScreen(emptyList(), ::nameOf, ::typeOf, {}, {}); dock(Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp), 2) } }; shot("30-history-empty-a", 300); shot("30-history-empty-b", 1600) }

    @Config(qualifiers = "w393dp-h1700dp-xhdpi")
    @Test fun historyTypical() { show { Box(Modifier.fillMaxSize()) { HistoryScreen(typical, ::nameOf, ::typeOf, {}, {}) } }; shot("31-history-typical", 2000) }

    @Config(qualifiers = "w393dp-h1700dp-xhdpi")
    @Test fun historyCalendar() {
        show { Box(Modifier.fillMaxSize()) { HistoryScreen(typical, ::nameOf, ::typeOf, {}, {}) } }
        rule.mainClock.advanceTimeBy(600)
        runCatching { rule.onNodeWithText("CALENDAR", substring = true, ignoreCase = true).performClick() }
        shot("32-history-calendar", 1600)
    }

    @Config(qualifiers = "w393dp-h1700dp-xhdpi")
    @Test fun statsEmpty() { show { ExerciseStatsList(emptyList(), ::nameOf, ::typeOf, {}, {}, ::exOf) }; shot("33-stats-empty", 1800) }

    @Config(qualifiers = "w393dp-h2400dp-xhdpi")
    @Test fun statsTypical() { show { ExerciseStatsList(typical, ::nameOf, ::typeOf, {}, {}, ::exOf) }; shot("34-stats-typical", 2200) }

    // ------------------------------------------------------------------------------------------- Settings

    @Config(qualifiers = "w393dp-h1500dp-xhdpi")
    @Test fun settingsAiCoach() {
        show {
            Column(Modifier.fillMaxSize().background(P.Bg).statusBarsPadding().padding(14.dp).verticalScroll(rememberScrollState())) {
                AiCoachSettings(CoachUi(), {}, {}, {}, {}, {}, {})
                Spacer(Modifier.height(14.dp))
                AiCoachSettings(CoachUi(hasKey = true, maskedKey = "•••• 9f2c", testResult = "OK · glm-5.3-flash", testOk = true), {}, {}, {}, {}, {}, {})
            }
        }
        shot("40-settings-aicoach", 1500)
    }

    @Config(qualifiers = "w393dp-h1300dp-xhdpi")
    @Test fun settingsAccount() {
        val vm = com.deb.pulse.ui.TrainViewModel(app)
        show {
            Column(Modifier.fillMaxSize().background(P.Bg).statusBarsPadding().padding(14.dp)) {
                com.deb.pulse.ui.train.AccountSettings(vm, Account(AccountMode.LOCAL, "Deb", 65.0), 28, Sex.MALE)
            }
        }
        shot("41-settings-account", 1500)
    }

    @Test fun firstLaunchLocalOnly() {
        show { AccountScreen(ProfileDraft("Deb", 28, Sex.MALE, 65.0), false, false, {}, { _, _, _ -> }) }
        rule.mainClock.advanceTimeBy(600)
        rule.onNodeWithText("NOT AVAILABLE YET · USE LOCAL").performClick()
        shot("42-account-local-only", 1200)
    }

    // ------------------------------------------------------------------------------------------- Ask Pulse

    @Test fun askNoKey() { show { AskPulseScreen(ChatUi(), CoachUi(), null, {}, {}, {}, {}) }; shot("50-ask-nokey", 1500) }

    @Test fun askEmpty() { show { AskPulseScreen(ChatUi(), coachAi, Detail.HRV, {}, {}, {}, {}) }; shot("51-ask-hrv-empty", 1500) }

    @Test fun askChat() {
        val chat = ChatUi(listOf(
            ChatMsg(1, "user", "Why is my recovery lower today?"),
            ChatMsg(2, "assistant", "Mostly HRV: 52 ms last night against your 30-day norm of 61 ms. Resting HR (56 bpm) and sleep (7 h 12 min, 88 %) were normal, so it's likely yesterday's 14.2 strain leg session rather than illness."),
            ChatMsg(3, "user", "Should I train legs again?"),
        ), streaming = "Not today. Your quads are at 1.6× their 4-week load (overreached on the body scan). An upper-body session at strain", sending = true)
        show { AskPulseScreen(chat, coachAi, null, {}, {}, {}, {}) }
        shot("52-ask-chat", 1500)
    }

    // ------------------------------------------------------------------------------------------- Body scan

    private fun body(ws: List<Workout>, name: String, back: Boolean = false, region: Region? = null) {
        val sc = scans(ws)
        show { BodyScanScreen(sc, {}, {}, { BodyLoad.coachLine(it) }, {}, initialRegion = region, initialBack = back) }
        shot("$name-a", 500); shot("$name-b", 1900)
    }
    @Config(qualifiers = "w393dp-h1500dp-xhdpi") @Test fun bodyEmpty() = body(emptyList(), "60-body-empty-front")
    @Config(qualifiers = "w393dp-h1500dp-xhdpi") @Test fun bodyTypicalFront() = body(typical, "61-body-typical-front")
    @Config(qualifiers = "w393dp-h1500dp-xhdpi") @Test fun bodyTypicalBack() = body(typical, "62-body-typical-back", back = true)
    @Config(qualifiers = "w393dp-h1500dp-xhdpi") @Test fun bodyLegsFront() = body(heavyLegs, "63-body-heavylegs-front")
    @Config(qualifiers = "w393dp-h1500dp-xhdpi") @Test fun bodyLegsBack() = body(heavyLegs, "64-body-heavylegs-back", back = true)
    @Test fun bodySheet() = body(heavyLegs, "65-body-sheet-quads", region = Region.QUADS)

    @Config(qualifiers = "w393dp-h1000dp-xhdpi")
    @Test fun bodyCards() {
        show {
            Column(Modifier.fillMaxSize().background(P.Bg).statusBarsPadding().padding(14.dp)) {
                BodyScanCard(scans(heavyLegs).getValue(7)) {}
                Spacer(Modifier.height(14.dp))
                BodyScanCard(scans(emptyList()).getValue(7)) {}
            }
        }
        shot("66-body-cards", 2000)
    }

    // ------------------------------------------------------------------------------------------- Pulse Age

    @Config(qualifiers = "w393dp-h900dp-xhdpi")
    @Test fun ageCards() {
        show {
            Column(Modifier.fillMaxSize().background(P.Bg).statusBarsPadding().padding(14.dp)) {
                PulseAgeCard(age()) {}
                Spacer(Modifier.height(14.dp))
                PulseAgeCard(age(12)) {}
            }
        }
        shot("70-age-cards", 2000)
    }

    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun agePage() { show { PulseAgeScreen(age(), {}, {}) }; shot("71-age-page", 2400) }
    @Config(qualifiers = "w393dp-h1400dp-xhdpi") @Test fun ageCalibrating() { show { PulseAgeScreen(age(12), {}, {}) }; shot("72-age-calibrating", 2000) }
}
