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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.RecoveryStatus
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.Gate
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.HeroGaugeFlag
import com.deb.pulse.ui.components.MotionMemory
import com.deb.pulse.ui.dash.DashboardLayout
import com.deb.pulse.ui.dash.TodayFixtures
import com.deb.pulse.ui.dash.rememberStaticDash
import com.deb.pulse.ui.onboard.DitheredGradient
import com.deb.pulse.ui.onboard.GlassWordmark
import com.deb.pulse.ui.onboard.OnboardActions
import com.deb.pulse.ui.onboard.OnboardDriver
import com.deb.pulse.ui.onboard.OnboardMotionSpec
import com.deb.pulse.ui.onboard.OnboardReveal
import com.deb.pulse.ui.onboard.OnboardScene
import com.deb.pulse.ui.onboard.OnboardSceneState
import com.deb.pulse.ui.onboard.OnboardStage
import com.deb.pulse.ui.onboard.OnboardUi
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.DetailScreen
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.LocalAnimScope
import com.deb.pulse.ui.screens.LocalSharedScope
import com.deb.pulse.ui.screens.paletteOf
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * v1.3.4-dev: glass wordmark on the welcome (3 breathing frames, 1 → 2 cross-fade frames, a plain-glass render for
 * the side-by-side with glass-reference.webp) and the comet Recovery meter (Today top + Recovery detail at 82 / 55 / 24
 * in Pulse, Today top in the other 5 themes, the Today → Recovery container transform).
 * → -Ppulse.renderOut=design/screens-v1.3.4-dev
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V134Render : RenderBase() {
    @After fun reset() { HeroGaugeFlag.override = null; ThemeController.resetForTest() }

    // ------------------------------------------------------------------ A · glass wordmark
    private fun welcome(stage: OnboardStage = OnboardStage.WELCOME): OnboardSceneState {
        DitheredGradient.syncForTests = true
        val st = OnboardSceneState(OnboardStage.WELCOME).also { it.snap(stage, fromAbout = true) }
        show {
            OnboardDriver(st)
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                OnboardScene(st, OnboardUi(Gate.NEEDS_PERMISSION, canSkip = true), OnboardActions())
            }
        }
        return st
    }

    /** Welcome + the breathing fill at three points of its 7 s loop. */
    @Test fun a1WelcomeGlass() {
        welcome()
        shot("a1-welcome-glass", 600)
        shot("a1-breath-b", 2333)
        shot("a1-breath-c", 2333)
    }

    /** 1 → 2: the glass cross-fades to the flat wordmark while it glides. */
    @Test fun a2Transition() {
        val st = welcome()
        shot("a2-t12-000", 400)
        rule.runOnUiThread { st.stage = OnboardStage.ABOUT }
        shot("a2-t12-025", 175); shot("a2-t12-050", 175); shot("a2-t12-075", 175); shot("a2-t12-100", 300); shot("a2-t12-settled", 500)
        rule.runOnUiThread { st.stage = OnboardStage.WELCOME }
        shot("a2-t21-050", 300); shot("a2-t21-100", 700)
    }

    /** Plain (non-breathing) glass on the reference's #1E1E1E at the reference's size/position (top wordmark: x 105, y 85, 840 px wide). */
    @Config(qualifiers = "w1085dp-h400dp-mdpi")
    @Test fun a3GlassVsReference() {
        show {
            Box(Modifier.fillMaxSize().background(Color(0xFF1E1E1E))) {
                GlassWordmark(Modifier.offset(105.dp, 86.dp).width(840.dp), breathe = false)
            }
        }
        shot("a3-glass-plain-1085", 300)
    }

    // ------------------------------------------------------------------ B · comet meter
    private val zone = ZoneId.systemDefault()
    private val base by lazy {
        val raw = DemoData.generate(120, zone)
        CachedState(ScoreEngine.computeAll(raw, UserProfile(), zone).takeLast(90), DemoData.coverage, Instant.now(), loaded = true)
    }
    private fun withScore(v: Int): CachedState {
        val s = base.scores
        val last = s.last()
        return CachedState(s.dropLast(1) + last.copy(recovery = last.recovery.copy(score = v, status = RecoveryStatus.OK)), base.coverage, Instant.now(), loaded = true)
    }

    /** One composition per theme; [plan] = (screen 0 Today / 1 Recovery, score). */
    private fun meter(preset: String, tag: String, plan: List<Pair<Int, Int>>, frameA: Boolean = false) {
        MotionMemory.clear()
        ThemeController.resetForTest(null, ThemeConfig(presetId = preset, basePresetId = preset))
        var which by mutableStateOf(plan.first())
        show {
            Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) {
                val (screen, v) = which
                val c = withScore(v)
                if (screen == 0) HomeScreen(c, false, false, null, null, emptyList(), null, {}, {}, {}, {}, scroll = rememberScrollState())
                else DetailScreen(Detail.RECOVERY, c.scores, c.coverage, emptyMap(), UserProfile(), onBack = {})
            }
        }
        plan.forEachIndexed { k, p ->
            if (k > 0) { rule.runOnUiThread { which = p }; rule.mainClock.advanceTimeBy(32) }
            val name = (if (p.first == 0) "b-today" else "b-recovery") + "-${p.second}-$tag"
            if (frameA && k == 0) shot("$name-a", 260)
            shot(name, 2600)
        }
    }

    @Test fun b1Pulse() = meter(Presets.PULSE, "pulse", listOf(0 to 82, 0 to 55, 0 to 24, 1 to 82, 1 to 55, 1 to 24), frameA = true)
    @Test fun b2Silver() = meter(Presets.DARK_SILVER, "silver", listOf(0 to 82, 0 to 24))
    @Test fun b3Eva() = meter(Presets.CYBERPUNK, "eva", listOf(0 to 82, 0 to 24))
    @Test fun b4Aero() = meter(Presets.FRUTIGER_AERO, "aero", listOf(0 to 82, 0 to 24))
    @Test fun b5Barbie() = meter(Presets.BARBIE_PINK, "barbie", listOf(0 to 82, 0 to 24))
    @Test fun b6Citrus() = meter(Presets.CITRUS, "citrus", listOf(0 to 82, 0 to 24))

    /** Today → Recovery container transform with the comet on both sides (number shared). */
    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test fun b7Transform() {
        MotionMemory.clear()
        val c = withScore(82)
        val open = mutableStateOf(false)
        val pal = paletteOf(Detail.RECOVERY, c.scores.lastOrNull())
        show {
            SharedTransitionLayout {
                AnimatedContent(open.value, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(200, delayMillis = 180)) }, label = "t") { o ->
                    CompositionLocalProvider(LocalSharedScope provides this@SharedTransitionLayout, LocalAnimScope provides this) {
                        if (!o) Box(Modifier.fillMaxSize()) { HomeScreen(c, false, false, null, null, emptyList(), null, {}, {}, {}, {}, scroll = rememberScrollState()) }
                        else DetailScreen(Detail.RECOVERY, c.scores, c.coverage, emptyMap(), UserProfile(), onBack = {}, palette = pal)
                    }
                }
            }
        }
        rule.mainClock.advanceTimeBy(1600)
        shot("b7-t-00", 400)
        open.value = true
        listOf(66, 66, 66, 66, 66).forEachIndexed { i, ms -> shot("b7-t-%02d".format(i + 1), ms.toLong()) }
        shot("b7-t-settled", 900)
        open.value = false
        listOf(66, 66, 66).forEachIndexed { i, ms -> shot("b7-back-%02d".format(i + 1), ms.toLong()) }
        shot("b7-back-settled", 900)
    }

    // ------------------------------------------------------------------ flow video v2 (hdpi, 30 fps) with a breathing hold
    @Config(qualifiers = "w393dp-h852dp-hdpi")
    @Test fun v2FlowFrames() {
        DitheredGradient.syncForTests = true
        val inputs = DemoData.generate(120, zone)
        val demo = CachedState(ScoreEngine.computeAll(inputs, UserProfile(), zone).takeLast(90), DemoData.coverage, Instant.now(), loaded = true)
        val logs = TodayFixtures.logs(LocalDate.now(zone), zone)
        var name by mutableStateOf(""); var age by mutableStateOf(""); var sex by mutableStateOf(Sex.MALE)
        val st = OnboardSceneState(OnboardStage.LOADING)
        var overlay by mutableStateOf(true)
        OnboardReveal.content.floatValue = 0f
        show {
            Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page)) {
                Box(with(OnboardReveal) { Modifier.fillMaxSize().revealed() }) {
                    val dash = rememberStaticDash(DashboardLayout.default(), logs)
                    HomeScreen(demo, true, false, null, null, emptyList(), null, {}, {}, {}, {}, coach = {
                        CoachCard(CoachUi(hasKey = false, note = RuleCoach.note(demo.scores), noteInfo = "Rule-based note"), paletteOf(Detail.RECOVERY, demo.scores.lastOrNull()), onAsk = {}, onRefresh = {})
                    }, dash = dash)
                }
                if (overlay) {
                    OnboardDriver(st)
                    OnboardScene(st, OnboardUi(Gate.NEEDS_PERMISSION, canSkip = false, name = name, age = age, sex = sex),
                        OnboardActions(onName = { name = it }, onAge = { age = it }, onSex = { sex = it }))
                }
            }
        }
        val dir = File(renderRoot, "flow-frames-v2").also { it.deleteRecursively(); it.mkdirs() }
        var n = 0
        fun frame() { rule.mainClock.advanceTimeBy(33); capture(File(dir, "f%04d.png".format(n++))) }
        fun hold(ms: Int) = repeat(ms / 33) { frame() }
        fun ui(b: () -> Unit) = rule.runOnUiThread(b)
        hold(500)                                          // cold-start loader
        ui { st.stage = OnboardStage.WELCOME }; hold(1300)   // opens into the welcome (P → glass wordmark)
        hold(4200)                                         // the glass breathes
        ui { st.stage = OnboardStage.ABOUT }; hold(1000)     // glass → flat while it glides
        listOf("D", "De", "Deb").forEach { s -> ui { name = s }; hold(160) }
        hold(200)
        listOf("2", "28").forEach { s -> ui { age = s }; hold(160) }
        hold(250)
        ui { sex = Sex.OTHER }; hold(600)
        ui { st.stage = OnboardStage.LOADING }; hold(2000)
        val frames = OnboardMotionSpec.EXIT_MS / 33
        for (i in 1..frames) { val v = i / frames.toFloat(); ui { st.exit.floatValue = v; OnboardReveal.content.floatValue = OnboardMotionSpec.EmphDecel.transform(v) }; frame() }
        ui { overlay = false; OnboardReveal.content.floatValue = 1f }
        hold(800)
    }

    private fun capture(file: File) {
        var bmp: android.graphics.Bitmap? = null
        rule.runOnUiThread {
            val root = rule.activity.window.decorView
            val b = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
            root.draw(android.graphics.Canvas(b)); bmp = b
        }
        file.outputStream().use { bmp!!.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
