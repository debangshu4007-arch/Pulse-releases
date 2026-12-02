package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.RuleCoach
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.Gate
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.dash.DashboardLayout
import com.deb.pulse.ui.dash.TodayFixtures
import com.deb.pulse.ui.dash.rememberStaticDash
import com.deb.pulse.ui.onboard.DitheredGradient
import com.deb.pulse.ui.onboard.OnboardActions
import com.deb.pulse.ui.onboard.OnboardDriver
import com.deb.pulse.ui.onboard.OnboardMotionSpec
import com.deb.pulse.ui.onboard.OnboardReveal
import com.deb.pulse.ui.onboard.OnboardScene
import com.deb.pulse.ui.onboard.OnboardSceneState
import com.deb.pulse.ui.onboard.OnboardStage
import com.deb.pulse.ui.onboard.OnboardUi
import com.deb.pulse.ui.onboard.OnboardWelcomeTab
import com.deb.pulse.ui.screens.CoachCard
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.paletteOf
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * v1.3.3 onboarding (Deb's Screen_1/2/3, work/onboard-v2): settled screens, transition frames driven by the real
 * OnboardDriver on the manual clock, the keyboard state, the loader's heartbeat, and a 30 fps frame sequence of the
 * whole flow for work/onboard-v2/flow-preview.mp4.
 * → -Ppulse.renderOut=design/screens-onboard-v2
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V133OnboardRender : RenderBase() {
    private class Form { var name by mutableStateOf(""); var age by mutableStateOf(""); var sex by mutableStateOf(Sex.MALE) }

    @Composable private fun Harness(st: OnboardSceneState, f: Form, gate: Gate = Gate.NEEDS_PERMISSION, failed: Boolean = false,
                                    ime: Boolean = false, focus: Int? = null, canSkip: Boolean = true, drive: Boolean = true, black: Boolean = true) {
        if (drive) OnboardDriver(st)
        // flow frames: no black backing, so the exit shows Today underneath exactly as the app's overlay does
        Box(Modifier.fillMaxSize().then(if (black) Modifier.background(Color.Black) else Modifier)) {
            OnboardScene(st, OnboardUi(gate, permissionFailed = failed, canSkip = canSkip, name = f.name, age = f.age, sex = f.sex,
                imeOverride = if (ime) KEYBOARD else null, focusField = focus),
                OnboardActions(onName = { f.name = it }, onAge = { f.age = it }, onSex = { f.sex = it }))
            if (ime) FakeKeyboard(Modifier.align(Alignment.BottomCenter))
        }
    }

    /** Robolectric has no IME: a neutral keyboard-sized block shows where it would be (the layout pads by its height). */
    @Composable private fun FakeKeyboard(m: Modifier) = Box(m.fillMaxWidth().height(KEYBOARD).background(Color(0xFF1C1B1F)))

    private fun scene(stage: OnboardStage, f: Form = Form(), gate: Gate = Gate.NEEDS_PERMISSION, failed: Boolean = false, ime: Boolean = false, focus: Int? = null): OnboardSceneState {
        DitheredGradient.syncForTests = true
        val st = OnboardSceneState(OnboardStage.WELCOME).also { it.snap(stage, fromAbout = true) }
        show { Harness(st, f, gate, failed, ime, focus) }
        return st
    }

    private fun filled() = Form().apply { name = "Deb"; age = "28"; sex = Sex.MALE }

    // ------------------------------------------------------------------ settled screens
    @Test fun s1Welcome() { scene(OnboardStage.WELCOME); shot("s1-welcome", 600) }
    @Test fun s1WelcomeFailed() { scene(OnboardStage.WELCOME, failed = true); shot("s1-welcome-permission-failed", 900) }
    @Test fun s1WelcomeNoHc() { scene(OnboardStage.WELCOME, gate = Gate.NO_HEALTH_CONNECT); shot("s1-welcome-no-health-connect", 600) }
    @Test fun s1WelcomeTab() {
        DitheredGradient.syncForTests = true
        show { Box(Modifier.fillMaxSize()) { OnboardWelcomeTab(Gate.NEEDS_PERMISSION, 0, {}, {}, {}, {}) } }
        shot("s1-welcome-in-tab-above-dock", 600)
    }
    @Test fun s2AboutEmpty() { scene(OnboardStage.ABOUT); shot("s2-about-empty", 900) }
    @Test fun s2AboutFilled() { scene(OnboardStage.ABOUT, filled()); shot("s2-about-filled", 900) }
    @Test fun s2AboutOther() { scene(OnboardStage.ABOUT, filled().apply { sex = Sex.OTHER }); shot("s2-about-other", 900) }
    @Test fun s2AboutAgeError() { scene(OnboardStage.ABOUT, Form().apply { name = "Deb"; age = "9"; sex = Sex.FEMALE }); shot("s2-about-age-error", 900) }
    @Test fun s2AboutKeyboard() { scene(OnboardStage.ABOUT, Form().apply { name = "Deb"; age = "28" }, ime = true, focus = 1); shot("s2-about-keyboard", 900) }
    @Test fun s3Loader() { scene(OnboardStage.LOADING); shot("s3-loader", 400) }

    // ------------------------------------------------------------------ transitions (real driver, manual clock)
    @Test fun t12WelcomeToAbout() {
        val f = filled().apply { name = ""; age = "" }
        val st = scene(OnboardStage.WELCOME, f)
        shot("t12-000", 400)
        rule.runOnUiThread { st.stage = OnboardStage.ABOUT }
        // 0 / 33 / 66 / 100 % of the ~700 ms move (spring + staggered fields)
        shot("t12-033", 232); shot("t12-066", 232); shot("t12-100", 300); shot("t12-settled", 500)
    }

    @Test fun t23AboutToLoader() {
        val st = scene(OnboardStage.ABOUT, filled())
        shot("t23-000", 900)
        rule.runOnUiThread { st.stage = OnboardStage.LOADING }
        shot("t23-025", 160); shot("t23-050", 160); shot("t23-075", 160); shot("t23-100", 320)
        // heartbeat: rest, lub peak, dub, ring fading
        shot("t3-beat-a", 400); shot("t3-beat-b", 110); shot("t3-beat-c", 150); shot("t3-beat-d", 330)
    }

    @Test fun t21Back() {
        val st = scene(OnboardStage.ABOUT, filled())
        shot("t21-000", 900)
        rule.runOnUiThread { st.stage = OnboardStage.WELCOME }
        shot("t21-050", 300); shot("t21-100", 600)
    }

    // ------------------------------------------------------------------ whole flow at 30 fps (hdpi, for the preview video)
    @Config(qualifiers = "w393dp-h852dp-hdpi")
    @Test fun v01FlowFrames() {
        DitheredGradient.syncForTests = true
        val zone = ZoneId.systemDefault()
        val inputs = DemoData.generate(120, zone)
        val demo = CachedState(ScoreEngine.computeAll(inputs, UserProfile(), zone).takeLast(90), DemoData.coverage, Instant.now(), loaded = true)
        val logs = TodayFixtures.logs(LocalDate.now(zone), zone)
        val f = Form()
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
                if (overlay) Harness(st, f, canSkip = false, black = false)
            }
        }
        val dir = File(renderRoot, "flow-frames").also { it.deleteRecursively(); it.mkdirs() }
        var n = 0
        fun frame() { rule.mainClock.advanceTimeBy(33); capture(File(dir, "f%04d.png".format(n++))) }
        fun hold(ms: Int) = repeat(ms / 33) { frame() }
        fun ui(b: () -> Unit) = rule.runOnUiThread(b)
        hold(500)                                         // cold-start loader (heartbeat)
        ui { st.stage = OnboardStage.WELCOME }; hold(1300)  // opens into the welcome (P → wordmark, letters slide in)
        ui { st.stage = OnboardStage.ABOUT }; hold(1000)    // Connect → about you
        listOf("D", "De", "Deb").forEach { s -> ui { f.name = s }; hold(160) }
        hold(200)
        listOf("2", "28").forEach { s -> ui { f.age = s }; hold(160) }
        hold(250)
        ui { f.sex = Sex.FEMALE }; hold(500)
        ui { f.sex = Sex.OTHER }; hold(600)
        ui { st.stage = OnboardStage.LOADING }; hold(2400)  // Continue → loader, two heartbeats
        // exit into Today (same curve as OnboardOverlay.open)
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

    private companion object { val KEYBOARD = 300.dp }
}
