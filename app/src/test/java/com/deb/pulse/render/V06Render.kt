package com.deb.pulse.render

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.background
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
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
import com.deb.pulse.score.DailyInputs
import com.deb.pulse.score.ScoreEngine
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.fx.Atmo
import com.deb.pulse.ui.fx.DockIcon
import com.deb.pulse.ui.fx.DockItem
import com.deb.pulse.ui.fx.GlassDock
import com.deb.pulse.ui.screens.DataCheckScreen
import com.deb.pulse.ui.screens.DataSourceTile
import com.deb.pulse.ui.screens.Detail
import com.deb.pulse.ui.screens.DetailScreen
import com.deb.pulse.ui.screens.HomeScreen
import com.deb.pulse.ui.screens.LocalAnimScope
import com.deb.pulse.ui.screens.LocalSharedScope
import com.deb.pulse.ui.screens.SettingsScreen
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * v0.6 renders (design/screens-v0.6): Today with the user's real empty state (only steps from the phone / Google
 * Fit, every other type EMPTY, exercise PARTIAL) and with demo data, all twelve detail pages (demo + empty), the
 * card → page container transform, Settings → Data source and Data check with cloud errors, plus the word-break check
 * for every Today tile at 360 dp and font scale 1.3.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xhdpi")
class V06Render : RenderBase() {
    private val zone = ZoneId.systemDefault()

    private fun demo(): Pair<CachedState, Map<LocalDate, com.deb.pulse.score.DayTimeline>> {
        val inputs = DemoData.generate(120, zone)
        val scores = ScoreEngine.computeAll(inputs, UserProfile(), zone).takeLast(90)
        return CachedState(scores, DemoData.coverage, Instant.now(), loaded = true) to DemoData.timelines(inputs, UserProfile(), zone)
    }

    /** What the user's phone shows: only steps/calories (phone + Google Fit), everything else empty. */
    private fun empty(): CachedState {
        val today = LocalDate.now(zone)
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

    @Composable private fun dock(m: Modifier) {
        Box(m) { GlassDock(listOf(DockItem("Today", DockIcon.TODAY, Atmo.Recovery), DockItem("Train", DockIcon.TRAIN, Atmo.Train), DockItem("History", DockIcon.HISTORY, Atmo.Dusk), DockItem("Settings", DockIcon.SETTINGS, Atmo.Graphite)), 0) {} }
    }

    private fun home(c: CachedState, statuses: List<TypeStatus>, demo: Boolean = false) = show {
        Box(Modifier.fillMaxSize()) {
            HomeScreen(c, demo, false, null, null, statuses, null, {}, {}, {}, {}, suggestCloud = !demo)
            dock(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 14.dp))
        }
    }


    @Test fun todayEmpty() { home(empty(), userStatuses); shot("20-today-empty-a", 400); shot("20-today-empty-b", 2200) }

    @Config(qualifiers = "w393dp-h2300dp-xhdpi")
    @Test fun todayEmptyTall() { home(empty(), userStatuses); shot("20-today-empty-full", 2500) }

    @Test fun todayDemo() { home(demo().first, emptyList(), demo = true); shot("21-today-demo", 2500) }

    @Config(qualifiers = "w393dp-h2300dp-xhdpi")
    @Test fun todayDemoTall() { home(demo().first, emptyList(), demo = true); shot("21-today-demo-full", 2500) }

    private fun detail(det: Detail, emptyData: Boolean, name: String) {
        val (c, tl) = if (emptyData) empty() to emptyMap() else demo()
        show { DetailScreen(det, c.scores, c.coverage, tl, UserProfile(), onBack = {}) }
        shot(name, 2400)
    }

    // Demo data, tall viewport (whole page)
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun dRecovery() = detail(Detail.RECOVERY, false, "30-detail-recovery")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun dStrain() = detail(Detail.STRAIN, false, "31-detail-strain")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun dSleep() = detail(Detail.SLEEP, false, "32-detail-sleep")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun dHr() = detail(Detail.HR, false, "33-detail-hr")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun dHrv() = detail(Detail.HRV, false, "34-detail-hrv")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun dRhr() = detail(Detail.RHR, false, "35-detail-rhr")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun dSpo2() = detail(Detail.SPO2, false, "36-detail-spo2")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun dBreathing() = detail(Detail.BREATHING, false, "37-detail-breathing")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun dDebt() = detail(Detail.DEBT, false, "38-detail-debt")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun dBedwake() = detail(Detail.BEDWAKE, false, "39-detail-bedwake")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun dSteps() = detail(Detail.STEPS, false, "40-detail-steps")
    @Config(qualifiers = "w393dp-h2000dp-xhdpi") @Test fun dDrivers() = detail(Detail.DRIVERS, false, "41-detail-drivers")
    // The user's empty state
    @Config(qualifiers = "w393dp-h1600dp-xhdpi") @Test fun eSleep() = detail(Detail.SLEEP, true, "50-empty-sleep")
    @Config(qualifiers = "w393dp-h1600dp-xhdpi") @Test fun eHrv() = detail(Detail.HRV, true, "51-empty-hrv")
    @Config(qualifiers = "w393dp-h1600dp-xhdpi") @Test fun eStrain() = detail(Detail.STRAIN, true, "52-empty-strain")
    @Config(qualifiers = "w393dp-h1600dp-xhdpi") @Test fun eSteps() = detail(Detail.STEPS, true, "53-empty-steps")
    @Config(qualifiers = "w393dp-h1600dp-xhdpi") @Test fun eRecovery() = detail(Detail.RECOVERY, true, "54-empty-recovery")

    /** Container transform: a Sleep card grows into its page (frames mid-flight), then back. */
    @OptIn(ExperimentalSharedTransitionApi::class)
    @Test fun containerTransform() {
        val (c, tl) = demo()
        val open = mutableStateOf(false)
        show {
            SharedTransitionLayout {
                AnimatedContent(open.value, transitionSpec = { fadeIn(tween(300)) togetherWith fadeOut(tween(300)) }, label = "t") { o ->
                    CompositionLocalProvider(LocalSharedScope provides this@SharedTransitionLayout, LocalAnimScope provides this) {
                        if (!o) Box(Modifier.fillMaxSize()) { HomeScreen(c, true, false, null, null, emptyList(), null, {}, {}, {}, {}) }
                        else DetailScreen(Detail.SLEEP, c.scores, c.coverage, tl, UserProfile(), onBack = {})
                    }
                }
            }
        }
        shot("60-transform-0", 1500)
        open.value = true
        shot("60-transform-1", 90); shot("60-transform-2", 110); shot("60-transform-3", 160); shot("60-transform-4", 900)
        open.value = false
        shot("60-transform-5", 120); shot("60-transform-6", 900)
    }

    private val cloudErr = CloudReport("you@example.com", CloudState.ERROR,
        "Google Health API is not enabled in the Cloud project (403 SERVICE_DISABLED). Enable it, wait a few minutes, then sync.", Instant.now(), 840,
        LocalDate.now().minusDays(29), LocalDate.now(),
        listOf(GhStatus(GhKind.IDENTITY, ReadState.NO_PERMISSION, 403, 0, 1, 410, null, "Google Health API is not enabled in the Cloud project (403 SERVICE_DISABLED). Enable it, wait a few minutes, then sync.",
            "{\"error\":{\"code\":403,\"message\":\"Google Health API has not been used in project 123456789012 before or it is disabled.\",\"status\":\"PERMISSION_DENIED\",\"details\":[{\"reason\":\"SERVICE_DISABLED\"}]}}")) +
            GhKind.entries.drop(1).map { GhStatus(it, ReadState.SKIPPED, message = "skipped: API not enabled") })

    @Config(qualifiers = "w393dp-h2400dp-xhdpi")
    @Test fun dataCheckCloud() {
        val setup = SetupInfo("0.6.0", "Xiaomi 2312DRA50I", 34, "HyperOS OS1.0", "AVAILABLE", "built into Android", "17 (37) · U-ext 23", "5.10.1.health-mobile-1104127814", null, emptyList(), emptyList())
        show { DataCheckScreen(Diagnostics(Instant.now(), 18200, null, "incremental", 120, types = userStatuses, setup = setup, cloud = cloudErr), null, false, {}, {}, ghAccount = "you@example.com") }
        shot("70-datacheck-cloud", 1500)
    }

    @Config(qualifiers = "w393dp-h1300dp-xhdpi")
    @Test fun settingsDataSource() {
        show {
            Column(Modifier.fillMaxSize().background(com.deb.pulse.ui.P.Bg).padding(14.dp)) {
                DataSourceTile(AppSettings(ghAccount = null), null, false, null, {}, {}, {}, {})
                Spacer(Modifier.height(14.dp))
                DataSourceTile(AppSettings(sourceMode = SourceMode.AUTO, ghAccount = "you@example.com"), cloudErr, false, null, {}, {}, {}, {})
                Spacer(Modifier.height(14.dp))
                DataSourceTile(AppSettings(sourceMode = SourceMode.GOOGLE_HEALTH, ghAccount = "you@example.com"),
                    CloudReport("you@example.com", CloudState.OK, null, Instant.now(), 2300, LocalDate.now().minusDays(2), LocalDate.now(), GhKind.entries.map { GhStatus(it, ReadState.OK, 200, 30, 1) }),
                    false, null, {}, {}, {}, {})
            }
        }
        shot("71-settings-datasource", 1500)
    }

    // ---------------------------------------------------------------------------------- word-break check

    /** Lines that end inside a word (letter/digit on both sides of the break) in every visible text. */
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
                        out += "\"${t.substring(maxOf(0, end - 10), minOf(t.length, end + 10)).replace("\n", " ")}\" (break after \"${t.substring(maxOf(0, end - 4), end)}\")"
                }
            }
        }
        return out
    }

    private fun wordCheck(c: CachedState, statuses: List<TypeStatus>, name: String) {
        show {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, 1.3f)) {
                HomeScreen(c, false, false, null, null, statuses, null, {}, {}, {}, {})
            }
        }
        shot(name, 2500)
        val bad = midWordBreaks()
        java.io.File(System.getProperty("pulse.renderDir") ?: "build/renders", "$name.txt").writeText(if (bad.isEmpty()) "no mid-word breaks\n" else bad.joinToString("\n"))
        assertTrue("Mid-word line breaks at 360dp / font 1.3:\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Config(qualifiers = "w360dp-h2600dp-xhdpi") @Test fun wordsEmpty360() = wordCheck(empty(), userStatuses, "80-words-empty-360-fs13")
    @Config(qualifiers = "w360dp-h2600dp-xhdpi") @Test fun wordsDemo360() = wordCheck(demo().first, emptyList(), "81-words-demo-360-fs13")
    @Config(qualifiers = "w360dp-h2600dp-xhdpi") @Test fun wordsLoading360() = wordCheck(empty(), emptyList(), "82-words-loading-360-fs13")
}
