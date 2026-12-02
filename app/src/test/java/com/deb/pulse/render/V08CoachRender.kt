package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.deb.pulse.coach.CoachPlan
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.P
import com.deb.pulse.ui.screens.AiCoachSettings
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * v0.8.0 multi-provider AI coach states (design/screens-v0.8, -Ppulse.renderOut=design/screens-v0.8):
 * 44 OpenCode selected (key saved, Go plan, Test OK) · 45 OpenRouter selected (key saved, models fetched) ·
 * 46 provider list open (no key yet on the current provider) · 47 Custom with a base URL and a Command Code-style error.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h1100dp-xhdpi")
class V08CoachRender : RenderBase() {
    private val saved = mapOf(CoachProvider.OPENCODE to "•••• 9f2c", CoachProvider.OPENROUTER to "•••• e8f9")

    private fun card(ui: CoachUi, open: Boolean = false) = show {
        Column(Modifier.fillMaxSize().background(P.Bg).statusBarsPadding().padding(14.dp)) {
            AiCoachSettings(ui, {}, {}, {}, {}, {}, {}, pickerOpen = open)
        }
    }

    @Test fun openCodeSelected() {
        card(CoachUi(provider = CoachProvider.OPENCODE, savedKeys = saved, hasKey = true, maskedKey = "•••• 9f2c", plan = CoachPlan.GO,
            modelId = "glm-5.3-flash", testResult = "OK · OpenCode Go · glm-5.3-flash", testOk = true))
        shot("44-aicoach-opencode", 1200)
    }

    @Test fun openRouterSelected() {
        card(CoachUi(provider = CoachProvider.OPENROUTER, savedKeys = saved, hasKey = true, maskedKey = "•••• e8f9", modelId = "z-ai/glm-5.3-flash",
            models = listOf("z-ai/glm-5.3-flash", "deepseek/deepseek-v4.1-flash", "openai/gpt-6-luna", "google/gemini-3.8-flash", "anthropic/claude-haiku-5.5", "openai/gpt-6.1-terra") +
                List(312) { "vendor/model-$it" },
            testResult = "OK · OpenRouter · z-ai/glm-5.3-flash", testOk = true))
        shot("45-aicoach-openrouter", 1200)
    }

    @Config(qualifiers = "w393dp-h1300dp-xhdpi")
    @Test fun providerPickerOpen() {
        card(CoachUi(provider = CoachProvider.GEMINI, savedKeys = saved, hasKey = false, modelId = "gemini-3.8-flash"), open = true)
        shot("46-aicoach-provider-picker", 1200)
    }

    @Test fun customWithError() {
        card(CoachUi(provider = CoachProvider.CUSTOM, savedKeys = saved + (CoachProvider.CUSTOM to "•••• 4c1d"), hasKey = true, maskedKey = "•••• 4c1d",
            base = "https://llm.example.net/v1", modelId = "qwen3.8-27b",
            testResult = com.deb.pulse.coach.Coach.errorText(404, null, provider = CoachProvider.CUSTOM), testOk = false))
        shot("47-aicoach-custom", 1200)
    }
}
