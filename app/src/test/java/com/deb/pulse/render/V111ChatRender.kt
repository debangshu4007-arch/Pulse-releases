package com.deb.pulse.render

import com.deb.pulse.ui.ChatMsg
import com.deb.pulse.ui.ChatUi
import com.deb.pulse.ui.CoachUi
import com.deb.pulse.ui.screens.AskPulseScreen
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.ThemeConfig
import com.deb.pulse.ui.theme.ThemeController
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * v1.1.1 Ask Pulse (roadmap/v1.1.1/chat.md): the top of the chat with a thread that crosses midnight (day dividers)
 * scrolled to the newest reply, so earlier bubbles sit under the header and must fade out (no hard clip), in a dark
 * and a light theme, plus the dark theme at rest (first bubble clear of the fade). Run with
 * -Ppulse.renderOut=design/screens-v1.1.1/chat.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V111ChatRender : RenderBase() {
    @After fun reset() = ThemeController.resetForTest()

    private val ist = ZoneId.of("Asia/Calcutta")
    private val now = Clock.fixed(LocalDateTime.of(2026, 10, 30, 8, 53).atZone(ist).toInstant(), ist)
    private fun t(d: Int, h: Int, m: Int) = LocalDateTime.of(2026, 10, d, h, m).atZone(ist).toInstant().toEpochMilli()
    private val coach = CoachUi(hasKey = true, maskedKey = "•••• 9f2c")

    private val thread = ChatUi(listOf(
        ChatMsg(-3, "user", "Should I train legs or upper body this evening?", at = t(29, 17, 40)),
        ChatMsg(-2, "assistant", "Upper body: your legs are still recovering from Tuesday's session, while chest and back haven't been trained for 4 days. Keep it to about 45 minutes at a strain of 10–12.", at = t(29, 17, 41)),
        ChatMsg(1, "user", "How did today go?", at = t(29, 22, 8)),
        ChatMsg(2, "assistant", "Thu 29 Oct: recovery was an estimated 38%, HRV 82 ms against your 86 ms baseline and resting heart rate 68 bpm against your usual 65. You slept 7:27, about 2 h short of your 9:53 need. Strain reached 15.4 with 3,997 steps.", at = t(29, 22, 10)),
        ChatMsg(3, "user", "hi", at = t(30, 8, 50)),
        ChatMsg(4, "assistant", "Morning. Today, Fri 30 Oct, recovery is an estimated 43% with HRV at 80 ms against your 86 ms baseline. You slept 8:29, so sleep debt is down to about 46 min.", at = t(30, 8, 51)),
        ChatMsg(5, "user", "how to approach my day today?", at = t(30, 8, 52)),
        ChatMsg(6, "assistant", "Keep it moderate: a strain of 10–13 fits 43% recovery. Your shoulders, forearms and core are still overreached from yesterday, so pick legs or an easy zone 2 session, and aim to be in bed by 22:45.", at = t(30, 8, 53)),
    ))

    private fun chat(preset: String, name: String, ui: ChatUi = thread, ms: Long = 1800) {
        ThemeController.resetForTest(null, ThemeConfig(presetId = preset, basePresetId = preset))
        show { AskPulseScreen(ui, coach, null, {}, {}, {}, {}, clock = now) }
        shot(name, ms)
    }

    @Test fun c1DarkScrolled() = chat(Presets.PULSE, "01-chat-top-pulse-dark")
    @Test fun c2LightScrolled() = chat(Presets.FRUTIGER_AERO, "02-chat-top-frutiger-light")
    @Test fun c3DarkAtRest() = chat(Presets.PULSE, "03-chat-rest-pulse-dark", ChatUi(thread.messages.take(4)))
}
