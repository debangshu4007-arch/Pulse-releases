package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.ImagePrep
import com.deb.pulse.coach.MealEstimate
import com.deb.pulse.coach.MealItemEstimate
import com.deb.pulse.coach.MealTotals
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.MealType
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.log.LogSettings
import com.deb.pulse.ui.log.MealActions
import com.deb.pulse.ui.log.MealDraft
import com.deb.pulse.ui.log.MealErrors
import com.deb.pulse.ui.log.MealFlowUi
import com.deb.pulse.ui.log.MealPhoto
import com.deb.pulse.ui.log.MealPhotoFlow
import com.deb.pulse.ui.log.MealProviderOption
import com.deb.pulse.ui.log.MealStep
import com.deb.pulse.ui.log.VisionGate
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseSpace
import com.deb.pulse.ui.theme.PulseTokens
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.TimeZone

/**
 * v1.0 wave B (v10b-meal): the token-migrated meal flow and Settings → Logs in Pulse, Barbie Pink (light),
 * Cyberpunk and Pulse at 360 dp × font 1.3. One composition per test; the theme and screen are swapped through
 * state (PulseTheme cross-blends tokens in 450 ms, every shot advances 1.2 s+), so a full sheet costs one
 * Robolectric start. Output: -Ppulse.renderOut=design/screens-v1.0/wave-b/v10b-meal.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h1300dp-xhdpi")
class V10BRenderMeal : RenderBase() {
    private val now = 1_793_174_100_000L // 2026-10-28 13:25 IST
    @Before fun tz() { TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata")) }

    private fun res(name: String) = V10BRenderMeal::class.java.classLoader!!.getResourceAsStream("mealfix/$name")!!.readBytes()
    private val real by lazy {
        val dir = ImagePrep.tempDir(app.filesDir).also { it.mkdirs() }
        listOf("plate1.jpg", "plate2_o6.jpg", "plate1.jpg").map { n ->
            val f = File(dir, "wb-$n").apply { writeBytes(res(n)) }
            ImagePrep.preview(f)!!.asImageBitmap()
        }
    }
    private fun photos(n: Int) = (0 until n).map { MealPhoto("p$it", null, real[it]) }
    private val gemini = VisionGate(true, providerLabel = "Google AI Studio", modelId = "gemini-3.8-flash", provider = CoachProvider.GEMINI)
    private val est = MealEstimate(listOf(
        MealItemEstimate("Dal tadka", "1 bowl", 200.0, 230.0, 12.0, 30.0, 7.0, fiberG = 6.0, confidence = 0.8),
        MealItemEstimate("Jeera rice", "1 cup", 160.0, 210.0, 4.0, 45.0, 2.5, fiberG = 1.0, confidence = 0.7),
        MealItemEstimate("Roti with ghee", "2 pieces", 80.0, 240.0, 6.0, 36.0, 8.0, fiberG = 4.0, confidence = 0.4),
    ), MealTotals(680.0, 22.0, 111.0, 17.5, fiberG = 11.0), 0.65, "Ghee estimated from the shine on the rotis.")

    private val screen = mutableStateOf<@Composable () -> Unit>({})
    private val theme = mutableStateOf(Presets.PulseDefault)
    private var started = false

    private fun meal(ui: MealFlowUi): @Composable () -> Unit = { MealPhotoFlow(ui, now, MealActions()) }

    private val screens: List<Pair<String, @Composable () -> Unit>> by lazy {
        val net = MealErrors.classify(-1, "no connection", "Google AI Studio", "gemini-3.8-flash")
        val bad = MealErrors.classify(200, MealErrors.BAD_FORMAT, "OpenCode", "glm-5.3-flash")
        val read = MealErrors.readFile(ImagePrep.MSG_FORMAT)
        listOf(
            "01-pick-empty" to meal(MealFlowUi(mealType = MealType.LUNCH, gate = gemini, ts = now)),
            "02-pick-photos" to meal(MealFlowUi(photos = photos(2), mealType = MealType.LUNCH, gate = gemini, ts = now, hint = "2 rotis, cooked in ghee")),
            "03-consent" to meal(MealFlowUi(step = MealStep.CONSENT, photos = photos(1), mealType = MealType.LUNCH, gate = gemini, ts = now)),
            "04-analysing" to meal(MealFlowUi(step = MealStep.ANALYSING, photos = photos(2), mealType = MealType.LUNCH, gate = gemini, ts = now, analysingSince = now)),
            "05-review" to meal(MealFlowUi(step = MealStep.REVIEW, draft = MealDraft.fromEstimate(est, MealType.LUNCH), gate = gemini, ts = now)),
            "06-error-network" to meal(MealFlowUi(step = MealStep.ERROR, photos = photos(3), mealType = MealType.DINNER, gate = gemini, ts = now, error = net.body, errorInfo = net)),
            "07-error-read" to meal(MealFlowUi(step = MealStep.ERROR, photos = photos(2), mealType = MealType.LUNCH, gate = gemini, ts = now, error = read.body, errorInfo = read)),
            "08-error-bad-reply" to meal(MealFlowUi(step = MealStep.ERROR, photos = photos(1), mealType = MealType.SNACK, ts = now, error = bad.body, errorInfo = bad,
                gate = VisionGate(true, providerLabel = "OpenCode", modelId = "glm-5.3-flash", provider = CoachProvider.OPENCODE))),
            "09-pick-error" to meal(MealFlowUi(photos = photos(1), mealType = MealType.LUNCH, gate = gemini, ts = now, pickError = ImagePrep.MSG_READ)),
            "10-no-vision-key" to meal(MealFlowUi(mealType = MealType.DINNER, ts = now,
                gate = VisionGate(false, reason = VisionGate.msgCoachBlind("glm-5.3"), providerLabel = "OpenCode", modelId = "glm-5.3", needsKey = true))),
            "11-settings" to {
                Box(Modifier.fillMaxSize().background(PulseTheme.tokens.surface.page).statusBarsPadding().padding(PulseSpace.edge)) {
                    LogSettings(UnitSystem.METRIC, BmiCutoffs.ASIA_PACIFIC, {}, {}, mealProvider = "auto",
                        mealOptions = listOf(MealProviderOption("gemini", "Google AI Studio"), MealProviderOption("opencode", "OpenCode")),
                        mealNow = "Google AI Studio · gemini-3.8-flash", onMealProvider = {})
                }
            },
        )
    }

    private fun render(t: PulseTokens, suffix: String, only: Set<String>? = null) {
        if (!started) {
            rule.mainClock.autoAdvance = false
            rule.setContent { PulseTheme(tokens = theme.value) { screen.value() } }
            rule.mainClock.advanceTimeBy(64)
            started = true
        }
        theme.value = t
        for ((name, s) in screens) {
            if (only != null && name !in only) continue
            screen.value = {}
            rule.mainClock.advanceTimeBy(100)
            screen.value = s
            shot("$name-$suffix", 1500)
        }
    }

    @Test fun pulse() = render(Presets.PulseDefault, "pulse")
    @Test fun barbie() = render(Presets.BarbiePink, "barbie")
    @Test fun cyberpunk() = render(Presets.Cyberpunk, "cyberpunk")

    @Config(qualifiers = "w360dp-h1500dp-xhdpi", fontScale = 1.3f)
    @Test fun pulse360() = render(Presets.PulseDefault, "pulse-360-fs13")


    // ------------------------------------------------------------------ v1.0.1 themes
    @Config(qualifiers = "w393dp-h852dp-xhdpi") @Test fun v101Barbie() = render(Presets.BarbiePink, "v101barbie", setOf("01-pick-empty", "02-pick-photos", "05-review"))
    @Config(qualifiers = "w393dp-h852dp-xhdpi") @Test fun v101Citrus() = render(Presets.Citrus, "v101citrus", setOf("01-pick-empty", "02-pick-photos", "05-review"))
}
