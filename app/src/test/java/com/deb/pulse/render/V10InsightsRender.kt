package com.deb.pulse.render

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.deb.pulse.data.DemoData
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.SleepNight
import com.deb.pulse.score.UserProfile
import com.deb.pulse.score.insights.Baselines
import com.deb.pulse.score.insights.DayValue
import com.deb.pulse.score.insights.InsightMetric
import com.deb.pulse.score.insights.NightTiming
import com.deb.pulse.score.insights.Regularity
import com.deb.pulse.ui.P
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.insights.BaselineRow
import com.deb.pulse.ui.insights.BaselineSection
import com.deb.pulse.ui.insights.RegularityCard
import com.deb.pulse.ui.insights.RegularityScreen
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

/**
 * v1.0 insights renders (-Ppulse.renderOut=design/screens-v1.0/insights): baseline sections in every state, the
 * Schedule regularity card (ready / calibrating / no data), its detail page, and a 360 dp × 1.3 word-break check.
 * Data = DemoData (synthetic, render-only) plus hand-made irregular nights; nothing here ships in the app.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V10InsightsRender : RenderBase() {
    private val zone = ZoneId.systemDefault()
    private val inputs by lazy { DemoData.generate(60, zone) }
    private val scores by lazy { ScoreEngine.computeAll(inputs, UserProfile(), zone) }
    private val today get() = scores.last().date
    private val demoNights by lazy { Regularity.fromNights(inputs.mapNotNull { d -> d.sleep?.let { d.date to it } }.toMap()) }

    /** A shift-worker-ish fortnight: three late weekends, a couple of 02:00 nights and one missing night. */
    private val irregular by lazy {
        (0 until 14).mapNotNull { i ->
            val d = today.minusDays(13L - i)
            if (i == 6) return@mapNotNull null
            val (bh, bm, len) = when {
                d.dayOfWeek.value >= 6 -> Triple(1, 30, 500)
                i % 5 == 2 -> Triple(2, 10, 360)
                else -> Triple(23, 15 + (i % 3) * 20, 430)
            }
            val bedDay = if (bh >= 12) d.minusDays(1) else d
            val s = bedDay.atTime(bh, bm).atZone(zone).toInstant()
            NightTiming(d, SleepNight(s, s.plusSeconds(len * 60L)))
        }
    }

    private fun page(fontScale: Float? = null, content: @Composable () -> Unit) = show {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, fontScale ?: d.fontScale)) {
            Column(Modifier.fillMaxSize().background(P.Bg).verticalScroll(rememberScrollState()).statusBarsPadding().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
        }
    }

    private fun weightLogs(n: Int) = (0 until n).map { DayValue(today.minusDays(2L * (n - it)), 72.4 - it * 0.05 + (it % 3) * 0.2) } + DayValue(today, 71.6)

    @Config(qualifiers = "w393dp-h1900dp-xhdpi")
    @Test fun baselineSections() {
        val all = Baselines.all(scores, today, todayInProgress = true, weight = weightLogs(16))
        page {
            BaselineSection(all.getValue(InsightMetric.RHR), Atmo.Recovery)
            BaselineSection(all.getValue(InsightMetric.HRV), Atmo.Recovery)
            BaselineSection(all.getValue(InsightMetric.STEPS), Atmo.Train)
            BaselineSection(all.getValue(InsightMetric.WEIGHT), Atmo.Dusk)
        }
        shot("01-baseline-sections", 1600)
    }

    @Config(qualifiers = "w393dp-h1500dp-xhdpi")
    @Test fun baselineStates() {
        val short = scores.takeLast(10) // 9 baseline days: provisional
        val tiny = scores.takeLast(5)   // 4 days: calibrating
        val all = Baselines.all(scores, today)
        page {
            BaselineSection(Baselines.compute(InsightMetric.SLEEP_DURATION, Baselines.series(short, InsightMetric.SLEEP_DURATION), today), Atmo.Sleep)
            BaselineSection(Baselines.compute(InsightMetric.RESP_RATE, Baselines.series(tiny, InsightMetric.RESP_RATE), today), Atmo.Rest)
            com.deb.pulse.ui.components.Tile(glow = Atmo.Recovery) {
                Column { listOf(InsightMetric.RHR, InsightMetric.HRV, InsightMetric.SPO2, InsightMetric.RECOVERY, InsightMetric.WEIGHT).forEach { BaselineRow(all.getValue(it), Atmo.Recovery) } }
            }
        }
        shot("02-baseline-states", 1600)
    }

    @Config(qualifiers = "w393dp-h1100dp-xhdpi")
    @Test fun regularityCards() {
        page {
            RegularityCard(Regularity.compute(demoNights, today, zone), demoNights, today, zone)
            RegularityCard(Regularity.compute(irregular, today, zone), irregular, today, zone)
            val few = demoNights.takeLast(4)
            RegularityCard(Regularity.compute(few, today, zone), few, today, zone)
            RegularityCard(Regularity.compute(emptyList(), today, zone), emptyList(), today, zone)
        }
        shot("03-regularity-cards", 1600)
    }

    @Config(qualifiers = "w393dp-h1700dp-xhdpi")
    @Test fun regularityPage() {
        show { RegularityScreen(Regularity.compute(demoNights, today, zone), demoNights, today, zone, onBack = {}) }
        shot("04-regularity-page", 1800)
    }

    @Config(qualifiers = "w393dp-h1700dp-xhdpi")
    @Test fun regularityPageIrregular() {
        show { RegularityScreen(Regularity.compute(irregular, today, zone), irregular, today, zone, onBack = {}) }
        shot("05-regularity-page-irregular", 1800)
    }

    @Config(qualifiers = "w393dp-h1400dp-xhdpi")
    @Test fun regularityPageCalibrating() {
        val few = demoNights.takeLast(4)
        show { RegularityScreen(Regularity.compute(few, today, zone), few, today, zone, onBack = {}) }
        shot("06-regularity-page-calibrating", 1800)
    }

    @Config(qualifiers = "w360dp-h2400dp-xhdpi")
    @Test fun words360() {
        val all = Baselines.all(scores, today, todayInProgress = true, weight = weightLogs(16))
        page(fontScale = 1.3f) {
            RegularityCard(Regularity.compute(demoNights, today, zone), demoNights, today, zone)
            RegularityCard(Regularity.compute(demoNights.takeLast(4), today, zone), demoNights.takeLast(4), today, zone)
            BaselineSection(all.getValue(InsightMetric.RHR), Atmo.Recovery)
            BaselineSection(all.getValue(InsightMetric.STEPS), Atmo.Train)
            BaselineSection(Baselines.compute(InsightMetric.RESP_RATE, Baselines.series(scores.takeLast(5), InsightMetric.RESP_RATE), today), Atmo.Rest)
        }
        shot("07-words-360-fs13", 1800)
        val bad = midWordBreaks()
        java.io.File(System.getProperty("pulse.renderDir") ?: "build/renders", "07-words-360-fs13.txt").writeText(if (bad.isEmpty()) "no mid-word breaks\n" else bad.joinToString("\n"))
        assertTrue("Mid-word line breaks at 360dp / font 1.3:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    private fun midWordBreaks(): List<String> {
        val out = mutableListOf<String>()
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true).fetchSemanticsNodes().forEach { n ->
            val res = mutableListOf<TextLayoutResult>()
            n.config.getOrElseNullable(SemanticsActions.GetTextLayoutResult) { null }?.action?.invoke(res)
            res.forEach { l ->
                val t = l.layoutInput.text.text
                for (line in 0 until l.lineCount - 1) {
                    val end = l.getLineEnd(line, visibleEnd = false)
                    if (end in 1 until t.length && t[end - 1].isLetterOrDigit() && t[end].isLetterOrDigit())
                        out += "\"${t.substring(maxOf(0, end - 10), minOf(t.length, end + 10))}\""
                }
            }
        }
        return out
    }
}
