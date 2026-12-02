package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.ImagePrep
import com.deb.pulse.log.BmiCutoffs
import com.deb.pulse.log.MealType
import com.deb.pulse.log.UnitSystem
import com.deb.pulse.ui.P
import com.deb.pulse.ui.log.LogSettings
import com.deb.pulse.ui.log.MealActions
import com.deb.pulse.ui.log.MealErrors
import com.deb.pulse.ui.log.MealFlowUi
import com.deb.pulse.ui.log.MealPhoto
import com.deb.pulse.ui.log.MealPhotoFlow
import com.deb.pulse.ui.log.MealProviderOption
import com.deb.pulse.ui.log.MealStep
import com.deb.pulse.ui.log.VisionGate
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.TimeZone

/**
 * v1.0 meal-fix renders (design/screens-v1.0/meal-fix, -Ppulse.renderOut=design/screens-v1.0/meal-fix):
 * pick with Gemini, photos-kept error states (couldn't read, network, bad reply, model can't see), the AI Studio key
 * card (coach model blind / no key at all), consent and analysing copy, Settings → Logs with Meal estimate, and a
 * slot preview decoded by the real ImagePrep pipeline from an EXIF-6 photo (must be upright: red on top).
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h1000dp-xhdpi")
class V10RenderMealFix : RenderBase() {
    private val now = 1_793_174_100_000L // 2026-10-28 13:25 IST
    @Before fun tz() { TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata")) }

    // (not inside File.apply {}: there javaClass is File's, whose class loader is null)
    private fun res(name: String) = V10RenderMealFix::class.java.classLoader!!.getResourceAsStream("mealfix/$name")!!.readBytes()

    /** The user's own photos, through the real pipeline: staged JPEGs (one with camera EXIF 6) → ImagePrep.preview. */
    private val real by lazy {
        val dir = ImagePrep.tempDir(app.filesDir).also { it.mkdirs() }
        listOf("plate1.jpg", "plate2_o6.jpg", "plate1.jpg").map { n ->
            val f = File(dir, "pick-$n").apply { writeBytes(res(n)) }
            ImagePrep.preview(f)!!.asImageBitmap()
        }
    }

    private val gemini = VisionGate(true, providerLabel = "Google AI Studio", modelId = "gemini-3.8-flash", provider = CoachProvider.GEMINI)
    private fun photos(n: Int) = (0 until n).map { MealPhoto("p$it", null, real[it]) }
    private fun meal(ui: MealFlowUi) = show { MealPhotoFlow(ui, now, MealActions()) }

    @Test fun pickEmptyDisabledEstimate() { meal(MealFlowUi(mealType = MealType.LUNCH, gate = gemini, ts = now)); shot("00-pick-empty-disabled", 1600) }

    @Test fun pickGemini() { meal(MealFlowUi(photos = photos(2), mealType = MealType.LUNCH, gate = gemini, ts = now)); shot("01-pick-gemini", 1600) }

    @Test fun errorReadFile() {
        val e = MealErrors.readFile(ImagePrep.MSG_FORMAT)
        meal(MealFlowUi(step = MealStep.ERROR, photos = photos(2), mealType = MealType.LUNCH, gate = gemini, ts = now, error = e.body, errorInfo = e))
        shot("02-error-read-file", 1600)
    }

    @Test fun errorNetwork() {
        val e = MealErrors.classify(-1, "no connection", "Google AI Studio", "gemini-3.8-flash")
        meal(MealFlowUi(step = MealStep.ERROR, photos = photos(3), mealType = MealType.DINNER, gate = gemini, ts = now, error = e.body, errorInfo = e))
        shot("03-error-network-photos-kept", 1600)
    }

    @Test fun errorBadReply() {
        val e = MealErrors.classify(200, MealErrors.BAD_FORMAT, "OpenCode", "glm-5.3-flash")
        meal(MealFlowUi(step = MealStep.ERROR, photos = photos(1), mealType = MealType.SNACK, ts = now, error = e.body, errorInfo = e,
            gate = VisionGate(true, providerLabel = "OpenCode", modelId = "glm-5.3-flash", provider = CoachProvider.OPENCODE)))
        shot("04-error-bad-reply", 1600)
    }

    @Config(qualifiers = "w393dp-h1200dp-xhdpi")
    @Test fun errorNoVisionWithKeyCard() {
        val e = MealErrors.noVision("OpenCode", "glm-5.3-flash")
        meal(MealFlowUi(step = MealStep.ERROR, photos = photos(2), mealType = MealType.LUNCH, ts = now, error = e.body, errorInfo = e,
            gate = VisionGate(false, reason = e.body, providerLabel = "OpenCode", modelId = "glm-5.3-flash", needsKey = true)))
        shot("05-error-model-cant-see", 1600)
    }

    @Test fun coachBlindKeyCard() {
        meal(MealFlowUi(mealType = MealType.DINNER, ts = now, gate = VisionGate(false, reason = VisionGate.msgCoachBlind("glm-5.3"), providerLabel = "OpenCode", modelId = "glm-5.3", needsKey = true)))
        shot("06-coach-model-blind-key-card", 1600)
    }

    @Test fun noKeyAtAll() {
        meal(MealFlowUi(mealType = MealType.BREAKFAST, ts = now, gate = VisionGate(false, reason = VisionGate.MSG_NEED_ANY, needsKey = true)))
        shot("07-no-key-any", 1600)
    }

    @Test fun pickErrorUnderSlots() {
        meal(MealFlowUi(photos = photos(1), mealType = MealType.LUNCH, gate = gemini, ts = now, pickError = ImagePrep.MSG_READ))
        shot("08-pick-error-read", 1600)
    }

    @Test fun consent() {
        meal(MealFlowUi(step = MealStep.CONSENT, photos = photos(1), mealType = MealType.LUNCH, gate = gemini, ts = now))
        shot("09-consent-gemini", 1600)
    }

    @Test fun analysing() {
        meal(MealFlowUi(step = MealStep.ANALYSING, photos = photos(2), mealType = MealType.LUNCH, gate = gemini, ts = now, analysingSince = now))
        shot("10-analysing-a", 900)
        shot("10-analysing-b", 1300)
    }

    @Test fun realPipelinePreview() {
        // EXIF-6 photo (400×200, red left / blue right) staged and previewed by ImagePrep: must show red on TOP.
        val dir = ImagePrep.tempDir(app.filesDir).also { it.mkdirs() }
        val f = File(dir, "pick-o6.jpg").apply { writeBytes(res("rb_o6_gps.jpg")) }
        val h = File(dir, "pick-huge.jpg").apply { writeBytes(res("huge.jpg")) }
        val ph = listOf(f, h).mapIndexed { i, x -> MealPhoto("r$i", null, ImagePrep.preview(x)?.asImageBitmap(), file = x) }
        meal(MealFlowUi(photos = ph, mealType = MealType.LUNCH, gate = gemini, ts = now))
        shot("11-real-pipeline-preview", 1600)
    }

    @Config(qualifiers = "w393dp-h900dp-xhdpi")
    @Test fun settings() {
        show {
            Box(Modifier.fillMaxSize().background(P.Bg).statusBarsPadding().padding(14.dp)) {
                LogSettings(UnitSystem.METRIC, BmiCutoffs.ASIA_PACIFIC, {}, {}, mealProvider = "auto",
                    mealOptions = listOf(MealProviderOption("gemini", "Google AI Studio"), MealProviderOption("opencode", "OpenCode")),
                    mealNow = "Google AI Studio · gemini-3.8-flash", onMealProvider = {})
            }
        }
        shot("12-settings-meal-estimate", 1400)
    }

    @Config(qualifiers = "w360dp-h1100dp-xhdpi", fontScale = 1.3f)
    @Test fun keyCardLargeFont() {
        meal(MealFlowUi(mealType = MealType.DINNER, ts = now, gate = VisionGate(false, reason = VisionGate.msgCoachBlind("glm-5.3"), providerLabel = "OpenCode", modelId = "glm-5.3", needsKey = true)))
        shot("13-key-card-360-fs13", 1600)
    }
}
