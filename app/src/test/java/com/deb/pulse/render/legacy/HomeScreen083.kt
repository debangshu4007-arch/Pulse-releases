/* Frozen copy of v0.8.3 HomeScreen.kt (today-dash regression baseline: V09RenderTodayDash renders this and the
 * registry-driven Today with the same data and compares the pixels). Do not edit. */
@file:Suppress("unused", "UNUSED_PARAMETER")
package com.deb.pulse.render.legacy

import com.deb.pulse.ui.screens.*

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import com.deb.pulse.diag.BannerKind
import com.deb.pulse.diag.DataType
import com.deb.pulse.diag.Diagnosis
import com.deb.pulse.diag.EmptyReasons
import com.deb.pulse.diag.SetupInfo
import com.deb.pulse.diag.TypeStatus
import com.deb.pulse.diag.ValueFormat
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.size
import com.deb.pulse.ui.fx.glowDot
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.HealthConnectRepository
import androidx.compose.foundation.clickable
import com.deb.pulse.data.RefreshProgress
import com.deb.pulse.score.DailyScore
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.P
import com.deb.pulse.ui.T
import com.deb.pulse.ui.components.Capsules
import com.deb.pulse.ui.components.DotMatrix
import com.deb.pulse.ui.components.DottedArcGauge
import com.deb.pulse.ui.components.GlowWaveform
import com.deb.pulse.ui.components.MiniDonut
import com.deb.pulse.ui.components.RingGauge
import com.deb.pulse.ui.components.SegmentedMeter
import com.deb.pulse.ui.components.SpectrumBar
import com.deb.pulse.ui.components.StatusLabel
import com.deb.pulse.ui.components.Tile
import com.deb.pulse.ui.components.TileTitle
import com.deb.pulse.ui.components.ZoneRings
import com.deb.pulse.ui.components.countUp
import com.deb.pulse.ui.components.durationText
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.components.sweep
import com.deb.pulse.ui.components.valueWithUnit
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen083(
    state: CachedState,
    demo: Boolean,
    refreshing: Boolean,
    error: String?,
    progress: RefreshProgress?,
    statuses: List<TypeStatus>,
    setup: SetupInfo?,
    onRefresh: () -> Unit,
    onOpen: (Detail) -> Unit,
    onSettings: () -> Unit,
    onDataCheck: () -> Unit,
    /** v0.6: "Health Connect", "Google Health" or both, for the empty-tile reasons. */
    srcName: String = "Health Connect",
    /** v0.6: a cloud banner (Google Health not linked / API disabled …) shown when Health Connect has none. */
    cloudBanner: com.deb.pulse.diag.Banner? = null,
    covered: Set<DataType> = emptySet(),
    cloudBlocking: Boolean = false,
    /** v0.6: Google Health cloud isn't connected (and the source mode allows it): suggest it when Health Connect is empty. */
    suggestCloud: Boolean = false,
    /** v0.7: failed reads are being retried automatically (shown as a calm line, not an orange banner). */
    retrying: Boolean = false,
    /** v0.7: the Coach card slot. */
    coach: @Composable () -> Unit = {},
    /** v0.7: Body scan (and Pulse Age) cards, shown in the middle of Today after the score tiles. */
    middle: @Composable () -> Unit = {},
    /** v0.8: the Today column's scroll state (hoisted so renders can scroll to a card without semantics actions). */
    scroll: androidx.compose.foundation.ScrollState = rememberScrollState(),
) {
    val today = state.scores.lastOrNull()
    val st = statuses.associateBy { it.type }
    // While refreshing, only show a banner once a read has actually failed (never a stale one from last time).
    val hcBanner = Diagnosis.banner(statuses, setup, covered).takeIf { it.kind != BannerKind.NONE && !(refreshing && it.kind == BannerKind.NO_GOOGLE_DATA) }
        ?.takeIf { cloudBanner == null || it.kind != BannerKind.NO_GOOGLE_DATA }
    val banner = if (demo) null else if (cloudBanner != null && cloudBlocking) cloudBanner else hcBanner ?: cloudBanner
    val noGoogle = banner?.kind == BannerKind.NO_GOOGLE_DATA && !refreshing
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize().background(P.Bg)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
          TodayHero(today, demo, refreshing, onSettings) { det -> if (today != null) onOpen(det) else onDataCheck() }
          Column(Modifier.padding(horizontal = 14.dp)) {
            if (error != null) {
                Text("Refresh failed: $error", style = T.Small.copy(color = P.Red), modifier = Modifier.padding(bottom = 8.dp))
            }
            // v0.6: Health Connect answered but has no sleep / heart rate / resting HR (Deb's phone: steps only) and the
            // cloud isn't connected yet: point straight at the fix instead of a minor read error.
            val hcCoreEmpty = !demo && listOf(DataType.SLEEP, DataType.HEART_RATE, DataType.RESTING_HR).all { t -> st[t]?.let { it.answered && it.records == 0 } == true }
            if (suggestCloud && hcCoreEmpty) {
                Tile(Modifier.fillMaxWidth().padding(bottom = 10.dp), onClick = onSettings, glow = com.deb.pulse.ui.fx.Atmo.Rest) {
                    Column {
                        Text("Only steps are reaching Health Connect", style = T.Body.copy(color = P.Cyan))
                        Text("Google Health isn't sharing sleep, heart rate, HRV or SpO2 to Health Connect on this phone. Connect Google Health to read them from the cloud.", style = T.Small)
                        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                            Text("CONNECT GOOGLE HEALTH ›", style = T.Label.copy(color = P.Cyan), maxLines = 1, softWrap = false)
                            Text("DATA CHECK ›", style = T.Label.copy(color = P.Grey), maxLines = 1, softWrap = false, modifier = Modifier.clickable(onClick = onDataCheck))
                        }
                    }
                }
            } else if (banner != null && !noGoogle && (banner.kind == BannerKind.PARTIAL || banner.kind == BannerKind.ERRORS)) {
                // v0.7: a few failed reads are not an error: a quiet line, Pulse retries by itself.
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable(onClick = onDataCheck), verticalAlignment = Alignment.CenterVertically) {
                    com.deb.pulse.ui.fx.SyncBars(retrying, color = P.Grey, size = 16.dp)
                    Text("  " + if (retrying) "Some data is still syncing · retrying" else "Some data is still syncing · pull to refresh", style = T.Small, maxLines = 1)
                }
            } else if (banner != null && !noGoogle) {
                Tile(Modifier.fillMaxWidth().padding(bottom = 10.dp), onClick = onDataCheck) {
                    Column {
                        Text(banner.title, style = T.Body.copy(color = P.Orange))
                        Text(banner.body, style = T.Small)
                        Text("OPEN DATA CHECK ›", style = T.Label.copy(color = P.Cyan), modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            if (refreshing && today != null) {
                // Cached scores stay on screen (v0.7: and don't change until every input is in); just a quiet line.
                Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    com.deb.pulse.ui.fx.SyncBars(true, color = P.Grey, size = 16.dp)
                    Text("  Updating", style = T.Small, maxLines = 1)
                }
            }
            if (!state.loaded) {
                Spacer(Modifier.height(160.dp)) // cache still loading from disk (a few ms)
            } else if (noGoogle) {
                NoGoogleDataCard(banner!!.body, setup, onRefresh, onDataCheck)
            } else if (today == null) {
                EmptyState(refreshing, progress)
            } else {
                coach()
                Spacer(Modifier.height(10.dp))
                androidx.compose.runtime.CompositionLocalProvider(LocalSrcName provides srcName) {
                    Dashboard(today, state.scores, st, onOpen, middle)
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "Pull to refresh · updated ${state.updatedAt?.let { clock(it) } ?: "never"}",
                style = T.Small, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
            )
            // Clears the floating dock and the system navigation bar.
            Spacer(Modifier.navigationBarsPadding().height(118.dp))
          }
        }
    }
}

private fun progressText(p: RefreshProgress?): String {
    if (p == null) return ""
    val reading = if (p.reading.isEmpty()) "starting" else "reading " + p.reading.joinToString("… ") + "…"
    val phase = if (p.phases > 1) (if (p.phase == 1) " (newest days first)" else " (backfilling baseline ${p.phase}/${p.phases})") else ""
    return reading + phase
}

@Composable
private fun EmptyState(refreshing: Boolean, progress: RefreshProgress?) {
    Tile(Modifier.fillMaxWidth().height(160.dp)) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            if (refreshing) com.deb.pulse.ui.fx.ArcSpinner(size = 30.dp, color = P.Green) else com.deb.pulse.ui.fx.BouncingDots(color = P.Green)
            Spacer(Modifier.height(8.dp))
            Text(if (refreshing) "Reading your data…" else "No data yet", style = T.Mid)
            if (refreshing && progress != null) {
                Text(progressText(progress).replaceFirstChar { it.uppercase() }, style = T.Small.copy(color = P.Cyan), textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
            }
            Text("Wear your Fitbit Air overnight and let Google Health sync, then pull to refresh.", style = T.Small, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun TileRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)

/** Where Pulse looked for data, for the one-line reasons under empty tiles. */
private val LocalSrcName = androidx.compose.runtime.compositionLocalOf { "Health Connect" }

@Composable
private fun Dashboard(d: DailyScore, all: List<DailyScore>, st: Map<DataType, TypeStatus>, open: (Detail) -> Unit, middle: @Composable () -> Unit = {}) {
    var i = 0
    val hasSleep = d.sleep.inBedMin > 0
    @Composable fun m(det: Detail, data: Boolean): Modifier = Modifier.testTag("card-${det.name}").container(det.name).staggerIn(i++, data)
    // v0.7: one source of truth: each detail page opens on exactly the value its card shows.
    androidx.compose.runtime.SideEffect { Detail.entries.forEach { det -> com.deb.pulse.ui.components.MotionMemory.note("m:${det.name}", todayValue(det, d)) } }
    TileRow {
        RecoveryTile(d, st, Modifier.weight(1f).then(m(Detail.DRIVERS, d.recovery.score != null))) { open(Detail.DRIVERS) }
        StrainTile(d, st, Modifier.weight(1f).then(m(Detail.STRAIN, d.strain.strain != null))) { open(Detail.STRAIN) }
    }
    TileRow { SleepTile(d, st[DataType.SLEEP], Modifier.weight(1f).then(m(Detail.SLEEP, hasSleep))) { open(Detail.SLEEP) } }
    Box(Modifier.fillMaxWidth().padding(bottom = 10.dp).staggerIn(i++)) { Column { middle() } }
    TileRow {
        ZoneTile(d, st, Modifier.weight(1f).then(m(Detail.HR, d.strain.maxHr != null || d.hrDayMax != null))) { open(Detail.HR) }
        HrvTile(d, st[DataType.HRV], Modifier.weight(1f).then(m(Detail.HRV, d.hrvRmssd != null))) { open(Detail.HRV) }
    }
    TileRow {
        RhrTile(d, st[DataType.RESTING_HR], Modifier.weight(1f).then(m(Detail.RHR, d.restingHr != null))) { open(Detail.RHR) }
        Spo2Tile(d, all, st, Modifier.weight(1f).then(m(Detail.SPO2, d.spo2 != null))) { open(Detail.SPO2) }
    }
    TileRow {
        BreathingTile(d, all, st[DataType.RESPIRATORY], Modifier.weight(1f).then(m(Detail.BREATHING, d.respRate != null))) { open(Detail.BREATHING) }
        DebtTile(d, hasSleep || all.any { it.sleep.inBedMin > 0 }, Modifier.weight(1f).then(m(Detail.DEBT, hasSleep))) { open(Detail.DEBT) }
    }
    TileRow { BedWakeTile(d, all, Modifier.weight(1f).then(m(Detail.BEDWAKE, hasSleep))) { open(Detail.BEDWAKE) } }
    TileRow { StepsTile(d, all, st[DataType.STEPS], Modifier.weight(1f).then(m(Detail.STEPS, d.steps != null))) { open(Detail.STEPS) } }
}

/**
 * Title at its natural width (never squeezed) and the status chip at the end. When both don't fit on one line
 * (narrow phone, large font) the chip moves under the title instead of being cut.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun TileHeader(title: String, titleColor: Color = P.Grey, status: Status?) {
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        TileTitle(title, titleColor, Modifier.padding(end = 6.dp))
        status?.let { com.deb.pulse.ui.components.StatusChip(it.text, it.color) }
    }
}

/** Tile height that grows with the system font scale (fixed heights clipped the bottom line at 1.3×). */
@Composable
private fun th(base: Int): androidx.compose.ui.unit.Dp {
    val fs = androidx.compose.ui.platform.LocalDensity.current.fontScale
    return (base + (fs - 1f).coerceAtLeast(0f) * base * 0.5f).dp
}

private fun noData(s: TypeStatus?) = Status(EmptyReasons.chip(s), P.Grey)

@Composable
private fun RecoveryTile(d: DailyScore, st: Map<DataType, TypeStatus>, modifier: Modifier, onClick: () -> Unit) {
    // v0.5 critic: the hero above already shows the big recovery %, so this tile shows what drove it instead
    // (HRV, resting HR and sleep against the personal baseline; each z-score is oriented so right = better).
    val r = d.recovery
    val score = r.score
    Tile(modifier.height(th(140)), onClick = onClick, glow = paletteOf(Detail.DRIVERS, d)) {
        Column {
            val noRec = score == null && r.status == com.deb.pulse.score.RecoveryStatus.NO_DATA
            TileHeader("Drivers", status = if (noRec) Status("NO DATA", P.Grey) else recoveryStatus(d))
            if (noRec) {
                Spacer(Modifier.weight(1f))
                val s = st[DataType.SLEEP]?.takeIf { !it.hasData } ?: st[DataType.RESTING_HR]
                Text(EmptyReasons.line("sleep or resting HR", s, LocalSrcName.current), style = T.Small, maxLines = 3)
            } else Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.SpaceEvenly) {
                DriverRow("HRV", r.zHrv, 0)
                DriverRow("RHR", r.zRhr, 1)
                DriverRow("SLEEP", r.zSleep, 2)
            }
        }
    }
}

/** One recovery driver: label, a bipolar bar centred on the baseline, and a one-word verdict. */
@Composable
private fun DriverRow(label: String, z: Double?, index: Int) {
    val f = sweep(((z ?: 0.0) / 1.5).toFloat().coerceIn(-1f, 1f), 200 + 60 * index)
    val c = when { z == null -> P.DimGrey; z >= 0.5 -> P.Green; z <= -0.5 -> P.Orange; else -> P.Teal }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = T.Label.copy(fontSize = 10.5.sp), modifier = Modifier.width(38.dp), maxLines = 1, softWrap = false)
        androidx.compose.foundation.Canvas(Modifier.weight(1f).height(8.dp)) {
            val h = size.height; val mid = size.width / 2
            drawRoundRect(P.Track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2))
            if (z != null) {
                val w = mid * kotlin.math.abs(f)
                val x0 = if (f >= 0) mid else mid - w
                drawRoundRect(
                    Brush.horizontalGradient(if (f >= 0) listOf(c.copy(alpha = 0.35f), c) else listOf(c, c.copy(alpha = 0.35f)), startX = x0, endX = x0 + w.coerceAtLeast(1f)),
                    topLeft = androidx.compose.ui.geometry.Offset(x0, 0f), size = androidx.compose.ui.geometry.Size(w.coerceAtLeast(h), h),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2),
                )
            }
            drawLine(Color.White.copy(alpha = 0.55f), androidx.compose.ui.geometry.Offset(mid, -2f), androidx.compose.ui.geometry.Offset(mid, h + 2f), 1.5f)
        }
        val word = when { z == null -> "—"; z >= 0.5 -> "BETTER"; z <= -0.5 -> "WORSE"; else -> "TYPICAL" }
        Text(word, style = T.Label.copy(fontSize = 10.5.sp, color = if (z == null) P.Grey else c), textAlign = TextAlign.End,
            modifier = Modifier.padding(start = 6.dp).width(52.dp), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Clip)
    }
}

@Composable
private fun StrainTile(d: DailyScore, st: Map<DataType, TypeStatus>, modifier: Modifier, onClick: () -> Unit) {
    val s = d.strain.strain
    val f = sweep(((s ?: 0.0) / 21.0).toFloat(), 250)
    val v = countUp(s ?: 0.0, 250)
    Tile(modifier.height(th(140)), onClick = onClick, glow = paletteOf(Detail.STRAIN, d)) {
        Column {
            TileHeader("Strain", P.Cyan, if (s == null) noData(st[DataType.HEART_RATE]) else strainStatus(s))
            DottedArcGauge(f, Modifier.fillMaxWidth()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (s == null) "—" else fmt1(v), style = T.Big.copy(color = P.Cyan), maxLines = 1, modifier = Modifier.sharedNum(Detail.STRAIN))
                    Text("OF 21", style = T.Label.copy(color = P.Cyan.copy(alpha = 0.7f)), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SleepTile(d: DailyScore, status: TypeStatus?, modifier: Modifier, onClick: () -> Unit) {
    val sl = d.sleep
    val total = (sl.deepMin + sl.remMin + sl.lightMin + sl.awakeMin).coerceAtLeast(1.0)
    val g = sweep(1f, 300)
    Tile(modifier.height(th(156)), onClick = onClick, glow = paletteOf(Detail.SLEEP, d)) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("ᶻᶻ ", style = T.Mid.copy(color = P.Blue), maxLines = 1)
                Text(durationText(if (sl.inBedMin > 0) sl.asleepMin else null), maxLines = 1, softWrap = false)
                Box(Modifier.weight(1f).padding(start = 6.dp), contentAlignment = Alignment.CenterEnd) {
                    if (sl.score == null && sl.inBedMin <= 0) com.deb.pulse.ui.components.StatusChip(EmptyReasons.chip(status), P.Grey)
                    else com.deb.pulse.ui.components.StatusChip(sleepStatus(sl.score).text + (sl.score?.let { "  $it%" } ?: ""), sleepStatus(sl.score).color)
                }
            }
            Spacer(Modifier.weight(1f))
            if (sl.stagesAvailable) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MiniDonut((sl.awakeMin / total).toFloat() * g, P.Red, "Awake")
                    MiniDonut((sl.remMin / total).toFloat() * g, P.Cyan, "REM")
                    MiniDonut((sl.lightMin / total).toFloat() * g, P.Blue, "Light")
                    MiniDonut((sl.deepMin / total).toFloat() * g, P.Purple, "Deep")
                }
            } else {
                Text(if (sl.inBedMin <= 0) EmptyReasons.line("sleep for last night", status, LocalSrcName.current) else "Sleep stages not shared, duration only", style = T.Small, maxLines = 2)
            }
        }
    }
}

@Composable
private fun ZoneTile(d: DailyScore, st: Map<DataType, TypeStatus>, modifier: Modifier, onClick: () -> Unit) {
    val z = d.strain.zoneMinutes
    val maxZ = (z.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
    val g = sweep(1f, 350)
    val topZone = z.indexOfLast { it >= 5.0 }.let { if (it < 0) null else it + 1 }
    val max = todayValue(Detail.HR, d)
    Tile(modifier.height(th(156)), onClick = onClick, glow = paletteOf(Detail.HR, d)) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("♥ ", style = T.Mid.copy(color = P.Red, fontSize = 16.sp), maxLines = 1)
                SharedValue(Detail.HR, max?.let { fmt0(it) } ?: "—", "BPM", T.Mid)
                Box(Modifier.weight(1f).padding(start = 4.dp), contentAlignment = Alignment.CenterEnd) { TileTitle("MAX") }
            }
            Spacer(Modifier.height(6.dp))
            ZoneRings(z.map { (it / maxZ).toFloat() * g }, Modifier.fillMaxWidth()) {
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(P.Orange.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text(topZone?.let { "ZONE $it" } ?: if (d.strain.coverageMin > 0) "NO ZONES" else EmptyReasons.chip(st[DataType.HEART_RATE]),
                        style = T.Label.copy(color = P.Orange), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun HrvTile(d: DailyScore, status: TypeStatus?, modifier: Modifier, onClick: () -> Unit) {
    val v = d.hrvRmssd
    val st = if (v == null) noData(status) else hrvStatus(d)
    val lo = d.recovery.hrvBaselineLow; val hi = d.recovery.hrvBaselineHigh
    val scaleMax = ((hi ?: v ?: 60.0) * 1.8)
    val pos = sweep(((v ?: 0.0) / scaleMax).toFloat(), 300)
    val n = countUp(v ?: 0.0, 300)
    Tile(modifier.height(th(156)), onClick = onClick, glow = paletteOf(Detail.HRV, d)) {
        Column {
            TileHeader("HRV", status = st)
            Spacer(Modifier.height(6.dp))
            SharedValue(Detail.HRV, if (v == null) "—" else fmt0(n), "MS")
            Spacer(Modifier.weight(1f))
            if (v != null) {
                SpectrumBar(pos, colors = listOf(P.Blue, P.Purple), band = if (lo != null && hi != null) (lo / scaleMax).toFloat()..(hi / scaleMax).toFloat() else null)
                Text(if (lo != null && hi != null) "Baseline ${fmt0(lo)}–${fmt0(hi)} ms" else "Building baseline", style = T.Small, maxLines = 1)
            } else {
                Text(EmptyReasons.line("HRV", status, LocalSrcName.current), style = T.Small, maxLines = 3)
            }
        }
    }
}

@Composable
private fun RhrTile(d: DailyScore, status: TypeStatus?, modifier: Modifier, onClick: () -> Unit) {
    val v = d.restingHr
    val m = d.recovery.rhrBaselineMean
    // Meter: higher is worse (green -> red). No reading = no lit segments.
    val frac = ValueFormat.rhrMeter(v, m)
    val f = sweep(frac, 350)
    val n = countUp(v ?: 0.0, 350)
    Tile(modifier.height(th(150)), onClick = onClick, glow = paletteOf(Detail.RHR, d)) {
        Column {
            TileHeader("Resting HR", status = if (v == null) noData(status) else rhrStatus(d))
            Spacer(Modifier.height(6.dp))
            SharedValue(Detail.RHR, if (v == null) "—" else fmt0(n), if (d.restingHrEstimated) "BPM*" else "BPM")
            Spacer(Modifier.weight(1f))
            SegmentedMeter(f, segments = 18, height = 26.dp)
            Text(if (v == null) "No resting HR yet" else m?.let { "Baseline ${fmt0(it)} bpm" } ?: "Building baseline", style = T.Small, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

/** Mean of the previous [n] days' values (null with fewer than 3). */
private fun priorMean(all: List<DailyScore>, d: DailyScore, n: Int = 30, f: (DailyScore) -> Double?): Double? =
    all.filter { it.date.isBefore(d.date) }.takeLast(n).mapNotNull(f).takeIf { it.size >= 3 }?.average()

@Composable
private fun Spo2Tile(d: DailyScore, all: List<DailyScore>, st: Map<DataType, TypeStatus>, modifier: Modifier, onClick: () -> Unit) {
    val v = d.spo2
    val phase = wavePhase()
    Tile(modifier.height(th(150)), onClick = onClick, glow = paletteOf(Detail.SPO2, d)) {
        Column {
            TileHeader("SpO2", P.Cyan, if (v == null) noData(st[DataType.SPO2]) else spo2Status(v))
            Spacer(Modifier.height(6.dp))
            SharedValue(Detail.SPO2, v?.let { fmt1(it) } ?: "—", "%")
            Spacer(Modifier.weight(1f))
            GlowWaveform(phase, amp = if (v == null) 0.25f else 1f)
            val b = priorMean(all, d) { it.spo2 }
            Text(if (v == null) "No SpO2 yet" else b?.let { "Baseline ${fmt1(it)}%" } ?: "Building baseline", style = T.Small, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

/** Frame-clock phase for the waveforms (rememberInfiniteTransition freezes when the system animator scale is 0). */
@Composable
private fun wavePhase(): Float {
    val reduce = LocalReduceMotion.current
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(reduce) {
        if (reduce) { phase = 0f; return@LaunchedEffect }
        val start = withFrameNanos { it }
        while (true) withFrameNanos { now -> phase = (((now - start) / 1e9 / 3.2) % 1.0 * 2 * Math.PI).toFloat() }
    }
    return phase
}

@Composable
private fun BreathingTile(d: DailyScore, all: List<DailyScore>, status: TypeStatus?, modifier: Modifier, onClick: () -> Unit) {
    val v = d.respRate
    val b = priorMean(all, d) { it.respRate }
    val phase = wavePhase()
    val st = when {
        v == null -> noData(status)
        b == null -> Status("NEW", P.Grey)
        kotlin.math.abs(v - b) < 1.0 -> Status("NORMAL", P.Green)
        else -> Status(if (v > b) "HIGH" else "LOW", P.Yellow)
    }
    Tile(modifier.height(th(150)), onClick = onClick, glow = paletteOf(Detail.BREATHING, d)) {
        Column {
            TileHeader("Breathing", P.Teal, st)
            Spacer(Modifier.height(6.dp))
            SharedValue(Detail.BREATHING, v?.let { fmt1(it) } ?: "—", "RPM")
            Spacer(Modifier.weight(1f))
            GlowWaveform(phase * 0.6f, colors = listOf(P.Teal, P.Cyan, P.Blue), amp = if (v == null) 0.25f else 0.8f)
            Text(if (v == null) "No breathing data yet" else b?.let { "Baseline ${fmt1(it)} rpm" } ?: "Building baseline", style = T.Small, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DebtTile(d: DailyScore, anySleep: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val debt = d.sleep.debtMin
    val f = sweep(if (anySleep) (debt / 120.0 * 6).toFloat() else 0f, 400)
    Tile(modifier.height(th(150)), onClick = onClick, glow = paletteOf(Detail.DEBT, d)) {
        Column {
            TileHeader("Sleep debt", P.Blue, if (!anySleep) Status("NO DATA", P.Grey) else Status(if (debt < 15) "CLEAR" else if (debt < 60) "SOME" else "HIGH", if (debt < 15) P.Green else if (debt < 60) P.Yellow else P.Red))
            Spacer(Modifier.height(6.dp))
            Text(when { !anySleep -> durationText(null, T.Mid); debt < 1 -> valueWithUnit("0", "MIN", T.Mid); else -> durationText(debt, T.Mid) }, maxLines = 1, modifier = Modifier.sharedNum(Detail.DEBT))
            Spacer(Modifier.weight(1f))
            Capsules(f, 6, height = 34.dp)
            Text("Need tonight ${(d.sleep.needMin / 60).let { fmt1(it) }} h", style = T.Small, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BedWakeTile(d: DailyScore, all: List<DailyScore>, modifier: Modifier, onClick: () -> Unit) {
    val sunset = Brush.verticalGradient(com.deb.pulse.ui.fx.Atmo.SunsetCardStops) // same stops as its detail hero (v0.8)
    Tile(modifier.height(th(116)), background = sunset, onClick = onClick) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Wake", style = T.Small.copy(color = Color.White.copy(alpha = 0.85f)), maxLines = 1)
                Text(clock(d.sleep.wake), style = T.Big, maxLines = 1, modifier = Modifier.sharedNum(Detail.BEDWAKE))
            }
            Column(Modifier.weight(1f)) {
                Text("Bed", style = T.Small.copy(color = Color.White.copy(alpha = 0.85f)), maxLines = 1)
                Text(clock(d.sleep.bedtime), style = T.Big, maxLines = 1)
            }
            Column(Modifier.weight(1.35f), horizontalAlignment = Alignment.End) {
                TileTitle("Consistency", Color.White)
                Text(d.sleep.consistency?.let { "${(it * 100).toInt()}%" } ?: "—", style = T.Big, maxLines = 1)
                Text(if (d.sleep.consistency == null) "After 3 nights" else "vs last 7 nights", style = T.Small.copy(color = Color.White.copy(alpha = 0.85f)), maxLines = 1,
                    softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun StepsTile(d: DailyScore, all: List<DailyScore>, status: TypeStatus?, modifier: Modifier, onClick: () -> Unit) {
    val steps = d.steps ?: 0L
    val goal = 10_000.0
    val f = sweep((steps / goal).toFloat(), 450)
    val n = countUp(steps.toDouble(), 450)
    val week = all.takeLast(7)
    val hit = week.count { (it.steps ?: 0) >= goal }
    Tile(modifier.height(th(140)), onClick = onClick, glow = paletteOf(Detail.STEPS, d)) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SharedValue(Detail.STEPS, if (d.steps == null) "—" else "%,d".format(n.toLong()), "STEPS")
                Box(Modifier.weight(1f).padding(start = 6.dp), contentAlignment = Alignment.CenterEnd) {
                    if (d.steps == null) com.deb.pulse.ui.components.StatusChip(EmptyReasons.chip(status), P.Grey)
                    else com.deb.pulse.ui.components.StatusChip("${(steps / goal * 100).toInt()}%", P.Green)
                }
            }
            Spacer(Modifier.weight(1f))
            DotMatrix(f, cols = 40, rows = 5)
            Spacer(Modifier.height(4.dp))
            Text(
                // v0.8.0: short form so all three facts fit at 393 dp ("… ACTIVE KC…" was cut off)
                "${"%,d".format((goal - steps).toLong().coerceAtLeast(0))} TO GOAL  ·  HIT $hit/7 DAYS" +
                    ((d.activeKcal ?: d.totalKcal)?.let { "  ·  ${fmt0(it)} KCAL" } ?: ""),
                style = T.Label.copy(color = P.White), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
    }
}


/**
 * Full-width card shown instead of the dashboard when Health Connect answers but has nothing from Google Health:
 * the exact setup path (Google Health Help Center, 2026) and buttons that jump to each screen.
 */
@Composable
private fun NoGoogleDataCard(body: String, setup: SetupInfo?, onRecheck: () -> Unit, onDataCheck: () -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val ghInstalled = setup?.googleHealthVersion != null
    Tile(Modifier.fillMaxWidth().staggerIn(0)) {
        Column {
            Text("Fitbit data isn't reaching Health Connect", style = T.Mid.copy(color = P.Orange))
            Spacer(Modifier.height(4.dp))
            Text(body, style = T.Small)
            Spacer(Modifier.height(10.dp))
            TileTitle("Fix it in 2 places")
            listOf(
                if (ghInstalled) "1. Google Health app → Connections (top left) → Partner apps → Sync your favorite health apps → Set up → Accept."
                else "1. Install the Google Health app (it replaced the Fitbit app) and sign in, then: Connections → Partner apps → Sync your favorite health apps → Set up → Accept.",
                "2. On the fitness & wellness sheet tap Allow all (Sleep, Heart rate, Resting heart rate, HRV, Breathing, Steps, Exercise, Calories). Allow history and background access too.",
                "3. Check: Partner apps → Manage Health Connect should say \"Synced …\". Tap Sync (top right) to force it.",
                "4. Then Health Connect → App permissions → Health (Google Health) → Allow all.",
                "5. Back here: pull to refresh or tap Re-check.",
            ).forEach { Text(it, style = T.Body, modifier = Modifier.padding(vertical = 3.dp)) }
            Spacer(Modifier.height(10.dp))
            PillButton(if (ghInstalled) "Open Google Health" else "Get Google Health") { HealthConnectRepository.openGoogleHealth(ctx) }
            Spacer(Modifier.height(8.dp))
            PillButton("Health Connect → Google Health", P.TileHi, P.White) { HealthConnectRepository.openGoogleHealthPermissions(ctx) }
            Spacer(Modifier.height(8.dp))
            PillButton("Re-check", P.TileHi, P.White, onClick = onRecheck)
            Spacer(Modifier.height(8.dp))
            Text("DATA CHECK ›", style = T.Label.copy(color = P.Cyan), modifier = Modifier.clickable(onClick = onDataCheck).padding(vertical = 6.dp))
        }
    }
}


// ------------------------------------------------------------------------------------------------ v0.5 hero

/**
 * Today hero (ref 5): a full-bleed atmospheric gradient in the recovery colour, a dashed arc with a glass orb riding
 * to today's recovery, a huge thin numeral, and a frosted card with Strain / Sleep / HRV and their mini bars.
 */
@Composable
private fun TodayHero(d: DailyScore?, demo: Boolean, refreshing: Boolean, onSettings: () -> Unit, onOpen: (Detail) -> Unit) {
    val score = d?.recovery?.score
    val a = com.deb.pulse.ui.fx.Atmo.recovery(score)
    val orb = sweep((score ?: 0) / 100f, 200)
    val n = countUp((score ?: 0).toDouble(), 120)
    val t = com.deb.pulse.ui.fx.fxTime()
    com.deb.pulse.ui.fx.AtmosHero(a, Modifier.fillMaxWidth(), sky = Color(0xFF0E2238).let { if (score != null && score < 67) Color(0xFF2A1A10) else it }, fadeTo = 1f) {
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text((d?.date ?: LocalDate.now()).format(dayHeader).uppercase(), style = T.Label.copy(color = Color.White.copy(alpha = 0.7f)))
                    Text("Today", style = T.Big)
                }
                if (demo) Box(Modifier.padding(end = 8.dp).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Text("DEMO DATA", style = T.Label.copy(color = P.Orange))
                }
                if (refreshing) com.deb.pulse.ui.fx.ArcSpinner(Modifier.padding(end = 8.dp), size = 20.dp)
                com.deb.pulse.ui.fx.IconChip(Modifier.clickable(onClick = onSettings), size = 40.dp) {
                    Icon(Icons.Filled.Settings, "Settings", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
            // dashed arc + glass orb (+ the number below) grow into the Recovery page
            Column(Modifier.container(Detail.RECOVERY.name)) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(128.dp).graphicsLayer().clickable { onOpen(Detail.RECOVERY) }) {
                val w = size.width; val h = size.height
                val arc = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.06f, h * 0.98f)
                    cubicTo(w * 0.24f, -h * 0.22f, w * 0.76f, -h * 0.22f, w * 0.94f, h * 0.98f)
                }
                drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(a.hi.copy(alpha = 0.55f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(w / 2, h * 1.05f), radius = w * 0.34f),
                    radius = w * 0.34f, center = androidx.compose.ui.geometry.Offset(w / 2, h * 1.05f))
                drawPath(arc, Color.White.copy(alpha = 0.55f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx(),
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx()), -t.value * 6f)))
                val pm = androidx.compose.ui.graphics.PathMeasure().apply { setPath(arc, false) }
                val pos = pm.getPosition(pm.length * orb.coerceIn(0f, 1f))
                val r = 13.dp.toPx() * (1f + 0.04f * kotlin.math.sin(t.value * 2f))
                glowDot(pos, r * 1.2f, a.hi.copy(alpha = 0.7f), r * 1.4f)
                drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(Color.White.copy(alpha = 0.75f), a.hi.copy(alpha = 0.45f), Color.White.copy(alpha = 0.12f)), center = pos - androidx.compose.ui.geometry.Offset(r * 0.35f, r * 0.4f), radius = r * 1.5f), r, pos)
                drawCircle(Color.White.copy(alpha = 0.8f), r, pos, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(if (score == null) "—" else "${n.toInt()}", style = T.Display.copy(fontSize = 92.sp, lineHeight = 92.sp), modifier = Modifier.sharedNum(Detail.RECOVERY))
                Column(Modifier.padding(start = 8.dp, bottom = 16.dp)) {
                    Text("%", style = T.Hero.copy(fontSize = 30.sp, color = Color.White.copy(alpha = 0.7f)), modifier = Modifier.sharedNum(Detail.RECOVERY, "unit").graphicsLayer { alpha = ContainerReg.unitAlpha(Detail.RECOVERY.name) })
                }
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(bottom = 18.dp)) {
                    Text("Recovery", style = T.Title)
                    val st = recoveryStatus(d)
                    Text(st.text.uppercase(), style = T.Label.copy(color = Color.White.copy(alpha = 0.75f)), maxLines = 1)
                }
            }
            }
            Spacer(Modifier.height(10.dp))
            com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth(), padding = 14.dp, glow = 0f) {
                Row(Modifier.fillMaxWidth()) {
                    val strain = d?.strain?.strain
                    HeroStat("Strain", strain?.let { fmt1(it) } ?: "—", "/21", ((strain ?: 0.0) / 21.0).toFloat(), com.deb.pulse.ui.fx.Atmo.Strain, Modifier.weight(1f)) { onOpen(Detail.STRAIN) }
                    // v0.5 critic: sleep performance % already has its own meter below, so the card shows time asleep.
                    val asleep = d?.sleep?.takeIf { it.inBedMin > 0 }?.asleepMin
                    HeroStat("Asleep", asleep?.let { "${(it / 60).toInt()}:${"%02d".format((it % 60).toInt())}" } ?: "—", "h",
                        ((asleep ?: 0.0) / (d?.sleep?.needMin?.takeIf { it > 0 } ?: 480.0)).toFloat().coerceIn(0f, 1f), com.deb.pulse.ui.fx.Atmo.Sleep, Modifier.weight(1f)) { onOpen(Detail.SLEEP) }
                    HeroStat("HRV", d?.hrvRmssd?.let { fmt0(it) } ?: "—", "ms", ((d?.hrvRmssd ?: 0.0) / 120.0).toFloat(), paletteOf(Detail.HRV, d), Modifier.weight(1f)) { onOpen(Detail.HRV) }
                }
            }
            if (d?.sleep != null && d.sleep.inBedMin > 0) {
                Spacer(Modifier.height(10.dp))
                Text("Sleep performance", style = T.Small.copy(color = Color.White.copy(alpha = 0.7f)))
                Spacer(Modifier.height(6.dp))
                com.deb.pulse.ui.fx.GradientMeter((d.sleep.score ?: 0) / 100f, listOf(Color(0xFF050507), Color(0xFF2B1B6B), Color(0xFF8F7BFF), Color(0xFFC9C1FF)),
                    label = (d.sleep.score?.let { "$it%" } ?: "—"), height = 42.dp)
            }
        }
    }
}

@Composable
private fun HeroStat(label: String, value: String, unit: String, frac: Float, a: com.deb.pulse.ui.fx.Atmos, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(onClick = onClick)) {
        Text(label, style = T.Small.copy(color = Color.White.copy(alpha = 0.65f)))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = T.Num.copy(fontSize = 26.sp), maxLines = 1)
            Text(" $unit", style = T.Unit, modifier = Modifier.padding(bottom = 4.dp), maxLines = 1)
        }
        Spacer(Modifier.height(4.dp))
        com.deb.pulse.ui.fx.MiniBar(frac, listOf(a.mid, a.hi))
    }
}


/**
 * v0.8.2: a card's main value as two texts, so only the numeral shares bounds with the page hero (the card's unit is
 * "BPM", the page's "bpm"); the unit leaves with the rest of the card content.
 */
@Composable
private fun SharedValue(det: Detail, num: String, unit: String, valueStyle: androidx.compose.ui.text.TextStyle = T.Big) {
    Row {
        Text(num, style = valueStyle, maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline().sharedNum(det))
        // v0.8.3 (R3): on Back the unit waits for the travelling numeral to land.
        if (unit.isNotEmpty()) Text(" $unit", style = T.Unit, maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline()
            .then(if (det in SharedNumeral) Modifier.graphicsLayer { alpha = ContainerReg.unitAlpha(det.name) } else Modifier))
    }
}
