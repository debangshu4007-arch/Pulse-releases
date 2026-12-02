package com.deb.pulse.ui.screens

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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.layout.layout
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
import com.deb.pulse.ui.dash.CardId
import com.deb.pulse.ui.dash.CardRegistry
import com.deb.pulse.ui.dash.DashRoutes
import com.deb.pulse.ui.dash.DashRow
import com.deb.pulse.ui.dash.DashboardLayout
import com.deb.pulse.ui.dash.CustomizeToday
import com.deb.pulse.ui.dash.EditTodayButton
import com.deb.pulse.ui.dash.EmptyDashboard
import com.deb.pulse.ui.dash.Layout
import com.deb.pulse.ui.dash.Sizing
import com.deb.pulse.ui.dash.TodayDash

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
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
    /**
     * v0.9 today-dash: the user-owned layout, log/meditation summaries and routes ([com.deb.pulse.ui.dash.rememberTodayDash]).
     * null = the fixed v0.8.3 layout (no v0.9 cards, no edit mode), which older render tests rely on.
     */
    dash: TodayDash? = null,
    /** v1.1.1 sync: "today's data hasn't arrived from Google Health yet" banner slot (null = none). */
    staleBanner: (@Composable () -> Unit)? = null,
    /** Manual pull-to-refresh feedback banner when today's recovery or wearable data hasn't updated yet (null = none). */
    refreshNotice: (@Composable () -> Unit)? = null,
) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val today = state.scores.lastOrNull()
    // v1.0 today-edit: Customize Today opens ONLY from the Edit Today pill (no long-press: Deb's finger resting on a
    // card kept opening edit mode). It is a full-screen page over Today (Dialog; it handles Back itself), so the grid
    // below, its container transform and staggerIn are untouched and show every change live once it closes.
    var editing by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(dash?.startEditing == true || dash?.startCatalogue == true) }
    var jumpToAdd by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(dash?.startCatalogue == true) }
    if (dash == null) editing = false
    val openEdit = { editing = true; jumpToAdd = false }
    val openAdd = { editing = true; jumpToAdd = true }
    val st = statuses.associateBy { it.type }
    // v1.0 insights: Schedule regularity (stored Health Connect nights, scored bed/wake as fallback); real data only.
    val reg = if (dash != null) com.deb.pulse.ui.insights.rememberRegularity(state.scores) else null
    val regAvail = reg != null && reg.result.status != com.deb.pulse.score.insights.RegularityStatus.NO_DATA
    // While refreshing, only show a banner once a read has actually failed (never a stale one from last time).
    val hcBanner = Diagnosis.banner(statuses, setup, covered).takeIf { it.kind != BannerKind.NONE && !(refreshing && it.kind == BannerKind.NO_GOOGLE_DATA) }
        ?.takeIf { cloudBanner == null || it.kind != BannerKind.NO_GOOGLE_DATA }
    val banner = if (demo) null else if (cloudBanner != null && cloudBlocking) cloudBanner else hcBanner ?: cloudBanner
    val noGoogle = banner?.kind == BannerKind.NO_GOOGLE_DATA && !refreshing
    PullToRefreshBox(isRefreshing = refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize().background(tk.surface.page)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
          TodayHero(today, demo, refreshing, onSettings) { det -> if (today != null) onOpen(det) else onDataCheck() }
          Column(Modifier.padding(horizontal = 14.dp)) {
            if (error != null) {
                Text("Refresh failed: $error", style = ty.small.copy(color = tk.readable(tk.hue.red)), modifier = Modifier.padding(bottom = 8.dp))
            }
            refreshNotice?.invoke()
            if (refreshNotice == null) staleBanner?.invoke() // v1.1.1 sync
            // v0.6: Health Connect answered but has no sleep / heart rate / resting HR (Deb's phone: steps only) and the
            // cloud isn't connected yet: point straight at the fix instead of a minor read error.
            val hcCoreEmpty = !demo && listOf(DataType.SLEEP, DataType.HEART_RATE, DataType.RESTING_HR).all { t -> st[t]?.let { it.answered && it.records == 0 } == true }
            if (suggestCloud && hcCoreEmpty) {
                Tile(Modifier.fillMaxWidth().padding(bottom = 10.dp), onClick = onSettings, glow = tk.atmos.rest) {
                    Column {
                        Text("Only steps are reaching Health Connect", style = ty.body.copy(color = tk.readable(tk.hue.cyan)))
                        Text("Check that Health Connect sync is enabled in Fitbit / Google Health (Connections → Partner apps) and all permissions are allowed for Pulse. Google Health cloud in Settings → Data source is an optional fallback.", style = ty.small)
                        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                            Text("DATA SOURCE ›", style = ty.label.copy(color = tk.readable(tk.hue.cyan)), maxLines = 1, softWrap = false)
                            Text("DATA CHECK ›", style = ty.label.copy(color = tk.text.secondary), maxLines = 1, softWrap = false, modifier = Modifier.clickable(onClick = onDataCheck))
                        }
                    }
                }
            } else if (banner != null && !noGoogle && (banner.kind == BannerKind.PARTIAL || banner.kind == BannerKind.ERRORS)) {
                // v0.7: a few failed reads are not an error: a quiet line, Pulse retries by itself.
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable(onClick = onDataCheck), verticalAlignment = Alignment.CenterVertically) {
                    com.deb.pulse.ui.fx.SyncBars(retrying, color = tk.text.secondary, size = 16.dp)
                    Text("  " + if (retrying) "Some data is still syncing · retrying" else "Some data is still syncing · pull to refresh", style = ty.small, maxLines = 1)
                }
            } else if (banner != null && !noGoogle) {
                Tile(Modifier.fillMaxWidth().padding(bottom = 10.dp), onClick = onDataCheck) {
                    Column {
                        Text(banner.title, style = ty.body.copy(color = tk.readable(tk.hue.orange)))
                        Text(banner.body, style = ty.small)
                        Text("OPEN DATA CHECK ›", style = ty.label.copy(color = tk.readable(tk.hue.cyan)), modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            if (refreshing && today != null) {
                // Cached scores stay on screen (v0.7: and don't change until every input is in); just a quiet line.
                Row(Modifier.padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    com.deb.pulse.ui.fx.SyncBars(true, color = tk.text.secondary, size = 16.dp)
                    Text("  Updating", style = ty.small, maxLines = 1)
                }
            }
            if (!state.loaded) {
                Spacer(Modifier.height(160.dp)) // cache still loading from disk (a few ms)
            } else if (noGoogle) {
                NoGoogleDataCard(banner!!.body, setup, onRefresh, onDataCheck)
            } else if (today == null) {
                EmptyState(refreshing, progress)
                // v0.9: logging doesn't need health data, so the log cards are there from day one.
                if (dash != null) {
                    Spacer(Modifier.height(10.dp))
                    Dashboard(null, state.scores, st, onOpen, coach, middle, dash, onEdit = openEdit, onAdd = openAdd, reg = reg)
                }
            } else {
                androidx.compose.runtime.CompositionLocalProvider(LocalSrcName provides srcName) {
                    Dashboard(today, state.scores, st, onOpen, coach, middle, dash, onEdit = openEdit, onAdd = openAdd, reg = reg)
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                "Pull to refresh · updated ${state.updatedAt?.let { clock(it) } ?: "never"}",
                style = ty.small, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
            )
            // Clears the floating dock and the system navigation bar.
            Spacer(Modifier.navigationBarsPadding().height(com.deb.pulse.ui.shell.AskFab.CONTENT_BOTTOM)) // v1.1.1: was 118 dp (FAB covered the last row)
          }
        }
        // v1.1 quick-log: Undo for a one-tap log, above the dock
        dash?.quick?.let { q -> com.deb.pulse.ui.dash.cards.QuickSnackbar(q, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 14.dp, end = 84.dp, bottom = 100.dp)) }
        if (dash != null && editing) CustomizeToday(
            dash, available = { id -> cardAvailable(id, today, dash, regAvail) }, onClose = { editing = false; jumpToAdd = false },
            inline = dash.startEditing || dash.startCatalogue, jumpToAdd = jumpToAdd,
        )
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
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    Tile(Modifier.fillMaxWidth().height(160.dp)) {
        Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
            if (refreshing) com.deb.pulse.ui.fx.ArcSpinner(size = 30.dp, color = tk.hue.green) else com.deb.pulse.ui.fx.BouncingDots(color = tk.hue.green)
            Spacer(Modifier.height(8.dp))
            Text(if (refreshing) "Reading your data…" else "No data yet", style = ty.mid)
            if (refreshing && progress != null) {
                Text(progressText(progress).replaceFirstChar { it.uppercase() }, style = ty.small.copy(color = tk.readable(tk.hue.cyan)), textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
            }
            Text("Wear your watch overnight and let its app sync to Health Connect, then pull to refresh.", style = ty.small, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun TileRow(content: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), content = content)

/** Where Pulse looked for data, for the one-line reasons under empty tiles. */
internal val LocalSrcName = androidx.compose.runtime.compositionLocalOf { "Health Connect" }

/** v0.9 ids the fixed v0.8.3 layout leaves out (dash == null). */
private val V09_ONLY = listOf("meditation", "water", "weight", "meals", "bp", "supplements", "checkin", "ecg")
/** The v0.8.3 Today as a registry layout: the default with the v0.9 cards hidden. */
private val LEGACY_LAYOUT by lazy { V09_ONLY.fold(DashboardLayout.default()) { l, id -> Layout.hide(l, id) } }

private val SCORE_CARDS = mapOf(
    "recovery" to Detail.DRIVERS, "strain" to Detail.STRAIN, "sleep" to Detail.SLEEP, "hr" to Detail.HR, "hrv" to Detail.HRV,
    "rhr" to Detail.RHR, "spo2" to Detail.SPO2, "breathing" to Detail.BREATHING, "debt" to Detail.DEBT, "bedwake" to Detail.BEDWAKE, "steps" to Detail.STEPS,
)

/** Whether a card has a renderer and something to show right now (else it is skipped and its half neighbour re-pairs). */
private fun cardAvailable(id: CardId, d: DailyScore?, dash: TodayDash?, regularityHasData: Boolean = false): Boolean = when (id) {
    "coach" -> d != null
    "body_scan" -> d != null || dash?.bodyScan != null
    "pulse_age" -> dash?.pulseAge != null
    // v1.0 insights: hidden from the grid (empty hint in Customize) until there is any sleep timing to show.
    "regularity" -> dash != null && d != null && regularityHasData
    in SCORE_CARDS -> d != null
    else -> dash != null && CardRegistry.contains(id)
}

/**
 * v0.9: the Today grid, driven by the card registry and the user's layout (pinned first, HALF cards paired, FULL
 * cards break the row). With the default layout the v0.8.3 cards come out in exactly their v0.8.3 rows, with the same
 * modifiers (test tag, container key, staggerIn), so the container transform and the entrance are unchanged.
 * [d] null = no health data yet: only the log / meditation cards render.
 */
@Composable
private fun Dashboard(
    d: DailyScore?, all: List<DailyScore>, st: Map<DataType, TypeStatus>, open: (Detail) -> Unit,
    coach: @Composable () -> Unit = {}, middle: @Composable () -> Unit = {}, dash: TodayDash? = null,
    onEdit: (() -> Unit)? = null, onAdd: (() -> Unit)? = null,
    reg: com.deb.pulse.ui.insights.RegularityData? = null,
) {
    var i = 0
    val layout = dash?.layout ?: LEGACY_LAYOUT
    val fs = androidx.compose.ui.platform.LocalDensity.current.fontScale
    val width = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp.toFloat()
    // v1.0 insights: Schedule regularity from stored nights (scored bed/wake as fallback); real data only.
    val regOk = reg != null && reg.result.status != com.deb.pulse.score.insights.RegularityStatus.NO_DATA
    val rows = Layout.rows(layout, width, fs) { cardAvailable(it, d, dash, regOk) }
    // v0.7: one source of truth: each detail page opens on exactly the value its card shows.
    if (d != null) androidx.compose.runtime.SideEffect { Detail.entries.forEach { det -> com.deb.pulse.ui.components.MotionMemory.note("m:${det.name}", todayValue(det, d)) } }
    if (rows.isEmpty() && dash != null) {
        if (d != null) EmptyDashboard(onAdd = { onAdd?.invoke() }, onReset = { dash.edit { Layout.reset(now = System.currentTimeMillis()) } })
        return
    }

    @Composable fun card(id: CardId, w: Modifier) {
        val det = SCORE_CARDS[id]
        if (det != null && d != null) {
            val hasSleep = d.sleep.inBedMin > 0
            @Composable fun m(data: Boolean): Modifier = w.testTag("card-${det.name}").container(det.name).staggerIn(i++, data)
            when (id) {
                "recovery" -> RecoveryTile(d, st, m(d.recovery.score != null)) { open(Detail.DRIVERS) }
                "strain" -> StrainTile(d, st, m(d.strain.strain != null)) { open(Detail.STRAIN) }
                "sleep" -> SleepTile(d, st[DataType.SLEEP], m(hasSleep)) { open(Detail.SLEEP) }
                "hr" -> ZoneTile(d, st, m(d.strain.maxHr != null || d.hrDayMax != null)) { open(Detail.HR) }
                "hrv" -> HrvTile(d, st[DataType.HRV], m(d.hrvRmssd != null)) { open(Detail.HRV) }
                "rhr" -> RhrTile(d, st[DataType.RESTING_HR], m(d.restingHr != null)) { open(Detail.RHR) }
                "spo2" -> Spo2Tile(d, all, st, m(d.spo2 != null)) { open(Detail.SPO2) }
                "breathing" -> BreathingTile(d, all, st[DataType.RESPIRATORY], m(d.respRate != null)) { open(Detail.BREATHING) }
                "debt" -> DebtTile(d, hasSleep || all.any { it.sleep.inBedMin > 0 }, m(hasSleep)) { open(Detail.DEBT) }
                "bedwake" -> BedWakeTile(d, all, m(hasSleep)) { open(Detail.BEDWAKE) }
                "steps" -> StepsTile(d, all, st[DataType.STEPS], m(d.steps != null)) { open(Detail.STEPS) }
            }
            return
        }
        val dd = dash ?: return
        val spec = CardRegistry[id] ?: return
        val logs = dd.logs
        val go = { DashRoutes.of(spec)?.let(dd.onRoute) ?: Unit }
        val ql = { spec.quickLog?.let { dd.onRoute(DashRoutes.quickLog(it)) } ?: Unit }
        val mm = w.testTag("card-$id").staggerIn(i++)
        when (id) {
            "meditation" -> com.deb.pulse.ui.dash.cards.MeditationCard(logs, mm, go) { mode -> dd.onRoute(DashRoutes.startMeditation(mode.id)) }
            "water" -> com.deb.pulse.ui.dash.cards.WaterCard(logs.water, mm, go, ql)
            "weight" -> com.deb.pulse.ui.dash.cards.WeightCard(logs.weight, logs.date, mm, go, ql, bmiFallback = logs.bmi, units = logs.units)
            "meals" -> com.deb.pulse.ui.dash.cards.MealsCard(logs.meals, logs.date, mm, go, ql)
            "bp" -> com.deb.pulse.ui.dash.cards.BpCard(logs.bp, logs.date, mm, go, ql)
            "supplements" -> com.deb.pulse.ui.dash.cards.SupplementsCard(logs.supplements, mm, go, ql)
            "checkin" -> com.deb.pulse.ui.dash.cards.CheckInCard(logs.checkin, logs.date, mm, go, ql)
            "ecg" -> com.deb.pulse.ui.dash.cards.EcgCard(logs.ecg, logs.date, mm, go, ql)
            "regularity" -> reg?.let { r -> com.deb.pulse.ui.insights.RegularityCard(r.result, r.nights, r.today, r.zone, mm, onClick = { go() }) }
            // v1.1 (shell): optional BMI card + quick-log action tiles
            "bmi" -> com.deb.pulse.ui.dash.cards.BmiCard(logs.bmi, logs.bmiInputs, logs.bmi?.cutoffs ?: com.deb.pulse.log.BmiCutoffs.ASIA_PACIFIC, mm, go, units = logs.units)
            else -> com.deb.pulse.ui.dash.QuickAction.of(id)?.let { a ->
                com.deb.pulse.ui.dash.cards.ActionTile(a, logs, mm) {
                    val r = com.deb.pulse.ui.dash.QuickActions.route(a, logs)
                    if (r != null) dd.onRoute(r) else dd.quick?.run(a)
                }
            }
        }
    }

    /** Pair of HALF cards whose base heights differ: both take the taller one so the row stays even. */
    @Composable fun pairH(row: DashRow.Pair): Modifier {
        val a = CardRegistry[row.left]?.baseHeightDp ?: 0; val b = CardRegistry[row.right]?.baseHeightDp ?: 0
        return if (a > 0 && b > 0 && a != b) Modifier.height(Sizing.rowHeightDp(row, fs).dp) else Modifier
    }

    rows.forEach { row ->
        when (row) {
            is DashRow.Full -> when (row.id) {
                // v0.8.3: the coach card sat above the grid with a 10 dp gap and no entrance.
                "coach" -> Box(Modifier.fillMaxWidth().padding(bottom = 10.dp)) { coach() }
                "body_scan" -> {
                    val slot = dash?.bodyScan
                    if (slot == null) {
                        // v0.8.3 middle slot (body scan + Pulse Age together)
                        Box(Modifier.fillMaxWidth().padding(bottom = 10.dp).staggerIn(i++)) { Column { middle() } }
                    } else Box(Modifier.fillMaxWidth().padding(bottom = 10.dp).staggerIn(i++)) { slot(Modifier) }
                }
                "pulse_age" -> dash?.pulseAge?.let { slot -> Box(Modifier.fillMaxWidth().padding(bottom = 10.dp).staggerIn(i++)) { slot(Modifier) } }
                else -> TileRow { card(row.id, Modifier.weight(1f)) }
            }
            is DashRow.Pair -> { val h = pairH(row); TileRow { card(row.left, Modifier.weight(1f).then(h)); card(row.right, Modifier.weight(1f).then(h)) } }
            // v1.0 design review #10: a half card with no partner takes the full width (never an empty column).
            is DashRow.LoneHalf -> TileRow { card(row.id, Modifier.weight(1f)) }
        }
    }
    if (onEdit != null && dash != null) EditTodayButton(onEdit, Modifier.padding(top = 6.dp))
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
        TileTitle(title, com.deb.pulse.ui.PulseTheme.tokens.text.secondary, Modifier.padding(end = 6.dp), header = true) // v1.0 final: no rainbow overlines
        // v1.0 design review #5: one pill, only for a notable state, sentence case.
        status?.takeIf { com.deb.pulse.ui.dash.StatusRule.notable(it.text) }?.let { com.deb.pulse.ui.dash.cards.DashChip(it.text, it.color) }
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
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    // v0.5 critic: the hero above already shows the big recovery %, so this tile shows what drove it instead
    // (HRV, resting HR and sleep against the personal baseline; each z-score is oriented so right = better).
    val r = d.recovery
    val score = r.score
    Tile(modifier.height(th(140)), onClick = onClick, glow = paletteOf(Detail.DRIVERS, d)) {
        Column {
            val noRec = score == null && r.status == com.deb.pulse.score.RecoveryStatus.NO_DATA
            TileHeader("Drivers", status = if (noRec) Status("NO DATA", tk.text.secondary) else recoveryStatus(d))
            if (noRec) {
                Spacer(Modifier.weight(1f))
                val s = st[DataType.SLEEP]?.takeIf { !it.hasData } ?: st[DataType.RESTING_HR]
                Text(EmptyReasons.line("sleep or resting HR", s, LocalSrcName.current), style = ty.small, maxLines = 3)
            } else Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.SpaceEvenly) {
                DriverRow("HRV", r.zHrv, 0)
                DriverRow("RHR", r.zRhr, 1)
                DriverRow("Sleep", r.zSleep, 2)
            }
        }
    }
}

/** One recovery driver: label, a bipolar bar centred on the baseline, and a one-word verdict. */
@Composable
private fun DriverRow(label: String, z: Double?, index: Int) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val f = sweep(((z ?: 0.0) / 1.5).toFloat().coerceIn(-1f, 1f), 200 + 60 * index)
    val c = when { z == null -> tk.text.tertiary; z >= 0.5 -> tk.hue.green; z <= -0.5 -> tk.hue.orange; else -> tk.hue.teal }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val skin = tk.look.skin
        Text(label, style = if (skin != null) skin.controlStyle(ty.labelL).copy(color = tk.text.primary, letterSpacing = 0.2.sp) else ty.labelM.copy(color = tk.text.secondary),
            modifier = Modifier.width(48.dp), maxLines = 1, softWrap = false)
        androidx.compose.foundation.Canvas(Modifier.weight(1f).height(8.dp)) {
            if (skin?.run { driver(f, z != null) } == true) return@Canvas
            val h = size.height; val mid = size.width / 2
            drawRoundRect(tk.surface.track, cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2))
            if (z != null) {
                val w = mid * kotlin.math.abs(f)
                val x0 = if (f >= 0) mid else mid - w
                drawRoundRect(
                    Brush.horizontalGradient(if (f >= 0) listOf(c.copy(alpha = 0.35f), c) else listOf(c, c.copy(alpha = 0.35f)), startX = x0, endX = x0 + w.coerceAtLeast(1f)),
                    topLeft = androidx.compose.ui.geometry.Offset(x0, 0f), size = androidx.compose.ui.geometry.Size(w.coerceAtLeast(h), h),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2),
                )
            }
            drawLine(tk.glass.line(0.55f), androidx.compose.ui.geometry.Offset(mid, -2f), androidx.compose.ui.geometry.Offset(mid, h + 2f), 1.5f)
        }
        // v1.0 design review #5: a 6 dp coloured dot + a grey sentence-case word (no coloured caps verdicts).
        val word = when { z == null -> "—"; z >= 0.5 -> "Better"; z <= -0.5 -> "Worse"; else -> "Typical" }
        val level = when { z == null -> null; z >= 0.5 -> 1; z <= -0.5 -> -1; else -> 0 }
        if (skin?.verdict(word, level, Modifier.padding(start = 6.dp).width(62.dp)) == true) return@Row
        Row(Modifier.padding(start = 6.dp).width(62.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (z != null) Box(Modifier.size(6.dp).clip(RoundedCornerShape(50)).background(c))
            Spacer(Modifier.width(4.dp))
            Text(word, style = ty.small.copy(fontSize = 11.sp, color = tk.text.secondary), maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Clip)
        }
    }
}

@Composable
private fun StrainTile(d: DailyScore, st: Map<DataType, TypeStatus>, modifier: Modifier, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val s = d.strain.strain
    val f = sweep(((s ?: 0.0) / 21.0).toFloat(), 250)
    val v = countUp(s ?: 0.0, 250)
    // v1.3.8: Pulse's strain accent is its sunset orange (metric.strain); every other preset keeps hue.cyan here
    val sc = if (tk.id == com.deb.pulse.ui.theme.Presets.PULSE) tk.metric.strain else tk.hue.cyan
    Tile(modifier.height(th(140)), onClick = onClick, glow = paletteOf(Detail.STRAIN, d)) {
        Column {
            TileHeader("Strain", sc, if (s == null) noData(st[DataType.HEART_RATE]) else strainStatus(s))
            DottedArcGauge(f, Modifier.fillMaxWidth()) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (s == null) "—" else fmt1(v), style = ty.big.copy(color = tk.readable(sc)), maxLines = 1, modifier = Modifier.sharedNum(Detail.STRAIN))
                    Text("OF 21", style = ty.label.copy(color = tk.readable(sc).copy(alpha = 0.7f)), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SleepTile(d: DailyScore, status: TypeStatus?, modifier: Modifier, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val sl = d.sleep
    val total = (sl.deepMin + sl.remMin + sl.lightMin + sl.awakeMin).coerceAtLeast(1.0)
    val g = sweep(1f, 300)
    Tile(modifier.height(th(156)), onClick = onClick, glow = paletteOf(Detail.SLEEP, d)) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("ᶻᶻ ", style = ty.mid.copy(color = tk.readable(tk.hue.blue)), maxLines = 1)
                Text(durationText(if (sl.inBedMin > 0) sl.asleepMin else null), maxLines = 1, softWrap = false)
                Box(Modifier.weight(1f).padding(start = 6.dp), contentAlignment = Alignment.CenterEnd) {
                    // v1.0: the sleep % lives in the hero's Sleep performance meter; the pill is the notable state only.
                    val ss = if (sl.score == null && sl.inBedMin <= 0) Status(EmptyReasons.chip(status), tk.text.secondary) else sleepStatus(sl.score)
                    if (com.deb.pulse.ui.dash.StatusRule.notable(ss.text)) com.deb.pulse.ui.dash.cards.DashChip(ss.text, ss.color)
                }
            }
            Spacer(Modifier.weight(1f))
            if (sl.stagesAvailable) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    MiniDonut((sl.awakeMin / total).toFloat() * g, tk.hue.red, "Awake")
                    MiniDonut((sl.remMin / total).toFloat() * g, tk.hue.cyan, "REM")
                    MiniDonut((sl.lightMin / total).toFloat() * g, tk.hue.blue, "Light")
                    MiniDonut((sl.deepMin / total).toFloat() * g, tk.hue.purple, "Deep")
                }
            } else {
                Text(if (sl.inBedMin <= 0) EmptyReasons.line("sleep for last night", status, LocalSrcName.current) else "Sleep stages not shared, duration only", style = ty.small, maxLines = 2)
            }
        }
    }
}

@Composable
private fun ZoneTile(d: DailyScore, st: Map<DataType, TypeStatus>, modifier: Modifier, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val z = d.strain.zoneMinutes
    val maxZ = (z.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
    val g = sweep(1f, 350)
    val topZone = z.indexOfLast { it >= 5.0 }.let { if (it < 0) null else it + 1 }
    val max = todayValue(Detail.HR, d)
    Tile(modifier.height(th(156)), onClick = onClick, glow = paletteOf(Detail.HR, d)) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("♥ ", style = ty.mid.copy(color = tk.readable(tk.hue.red), fontSize = 16.sp), maxLines = 1)
                SharedValue(Detail.HR, max?.let { fmt0(it) } ?: "—", "bpm", ty.mid)
                Box(Modifier.weight(1f).padding(start = 4.dp), contentAlignment = Alignment.CenterEnd) { TileTitle("Max") }
            }
            Spacer(Modifier.height(6.dp))
            ZoneRings(z.map { (it / maxZ).toFloat() * g }, Modifier.fillMaxWidth()) {
                val zoneText = topZone?.let { "Zone $it" } ?: if (d.strain.coverageMin > 0) "No zones" else com.deb.pulse.ui.dash.StatusRule.sentence(EmptyReasons.chip(st[DataType.HEART_RATE]))
                if (tk.look.skin?.statusChip(zoneText, if (topZone == 5) tk.status.error else tk.hue.orange, Modifier) == true) return@ZoneRings   // v1.0.1 EVA: boxed banner
                Row(
                    Modifier.clip(RoundedCornerShape(50)).background(tk.hue.orange.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text(topZone?.let { "Zone $it" } ?: if (d.strain.coverageMin > 0) "No zones" else com.deb.pulse.ui.dash.StatusRule.sentence(EmptyReasons.chip(st[DataType.HEART_RATE])),
                        style = ty.small.copy(color = tk.readable(tk.hue.orange), fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, letterSpacing = 0.2.sp), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun HrvTile(d: DailyScore, status: TypeStatus?, modifier: Modifier, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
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
            SharedValue(Detail.HRV, if (v == null) "—" else fmt0(n), "ms")
            Spacer(Modifier.weight(1f))
            if (v != null) {
                SpectrumBar(pos, colors = listOf(tk.hue.blue, tk.hue.purple), band = if (lo != null && hi != null) (lo / scaleMax).toFloat()..(hi / scaleMax).toFloat() else null)
                Text(if (lo != null && hi != null) "Baseline ${fmt0(lo)}–${fmt0(hi)} ms" else "Building baseline", style = ty.small, maxLines = 1)
            } else {
                Text(EmptyReasons.line("HRV", status, LocalSrcName.current), style = ty.small, maxLines = 3)
            }
        }
    }
}

@Composable
private fun RhrTile(d: DailyScore, status: TypeStatus?, modifier: Modifier, onClick: () -> Unit) {
    val ty = com.deb.pulse.ui.PulseTheme.type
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
            SharedValue(Detail.RHR, if (v == null) "—" else fmt0(n), if (d.restingHrEstimated) "bpm*" else "bpm")
            Spacer(Modifier.weight(1f))
            SegmentedMeter(f, segments = 18, height = 26.dp)
            Text(if (v == null) "No resting HR yet" else m?.let { "Baseline ${fmt0(it)} bpm" } ?: "Building baseline", style = ty.small, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

/** Mean of the previous [n] days' values (null with fewer than 3). */
internal fun priorMean(all: List<DailyScore>, d: DailyScore, n: Int = 30, f: (DailyScore) -> Double?): Double? =
    all.filter { it.date.isBefore(d.date) }.takeLast(n).mapNotNull(f).takeIf { it.size >= 3 }?.average()

@Composable
private fun Spo2Tile(d: DailyScore, all: List<DailyScore>, st: Map<DataType, TypeStatus>, modifier: Modifier, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val v = d.spo2
    val phase = wavePhase()
    Tile(modifier.height(th(150)), onClick = onClick, glow = paletteOf(Detail.SPO2, d)) {
        Column {
            TileHeader("SpO2", tk.hue.cyan, if (v == null) noData(st[DataType.SPO2]) else spo2Status(v))
            Spacer(Modifier.height(6.dp))
            SharedValue(Detail.SPO2, v?.let { fmt1(it) } ?: "—", "%")
            Spacer(Modifier.weight(1f))
            GlowWaveform(phase, amp = if (v == null) 0.25f else 1f)
            val b = priorMean(all, d) { it.spo2 }
            Text(if (v == null) "No SpO2 yet" else b?.let { "Baseline ${fmt1(it)}%" } ?: "Building baseline", style = ty.small, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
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
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val v = d.respRate
    val b = priorMean(all, d) { it.respRate }
    val phase = wavePhase()
    val st = when {
        v == null -> noData(status)
        b == null -> Status("NEW", tk.text.secondary)
        kotlin.math.abs(v - b) < 1.0 -> Status("NORMAL", tk.hue.green)
        else -> Status(if (v > b) "HIGH" else "LOW", tk.hue.yellow)
    }
    Tile(modifier.height(th(150)), onClick = onClick, glow = paletteOf(Detail.BREATHING, d)) {
        Column {
            TileHeader("Breathing", tk.hue.teal, st)
            Spacer(Modifier.height(6.dp))
            SharedValue(Detail.BREATHING, v?.let { fmt1(it) } ?: "—", "rpm")
            Spacer(Modifier.weight(1f))
            GlowWaveform(phase * 0.6f, colors = listOf(tk.hue.teal, tk.hue.cyan, tk.hue.blue), amp = if (v == null) 0.25f else 0.8f)
            Text(if (v == null) "No breathing data yet" else b?.let { "Baseline ${fmt1(it)} rpm" } ?: "Building baseline", style = ty.small, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun DebtTile(d: DailyScore, anySleep: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val debt = d.sleep.debtMin
    val f = sweep(if (anySleep) (debt / 120.0 * 6).toFloat() else 0f, 400)
    Tile(modifier.height(th(150)), onClick = onClick, glow = paletteOf(Detail.DEBT, d)) {
        Column {
            TileHeader("Sleep debt", tk.hue.blue, if (!anySleep) Status("NO DATA", tk.text.secondary) else Status(if (debt < 15) "CLEAR" else if (debt < 60) "SOME" else "HIGH", if (debt < 15) tk.hue.green else if (debt < 60) tk.hue.yellow else tk.hue.red))
            Spacer(Modifier.height(6.dp))
            Text(when { !anySleep -> durationText(null, ty.mid); debt < 1 -> valueWithUnit("0", "min", ty.mid); else -> durationText(debt, ty.mid) }, maxLines = 1, modifier = Modifier.sharedNum(Detail.DEBT))
            Spacer(Modifier.weight(1f))
            Capsules(f, 6, height = 28.dp)
            Spacer(Modifier.height(8.dp))
            Text("Need tonight ${(d.sleep.needMin / 60).let { fmt1(it) }} h", style = ty.small, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun BedWakeTile(d: DailyScore, all: List<DailyScore>, modifier: Modifier, onClick: () -> Unit) {
    // v1.0 design review #12: a glass card, never louder than the hero. The sunset survives only as a soft band in
    // the top 40 % (α 0.35 over the tile), numerals in primary text. #11: consistency shows "—" until 3 nights.
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val stops = tk.atmos.sunsetCardStops
    val base = tk.surface.tile
    val band = remember(stops, base) {
        fun at(f: Float) = androidx.compose.ui.graphics.lerp(base, stops[((stops.size - 1) * f).toInt().coerceIn(0, stops.size - 1)], 0.35f)
        Brush.verticalGradient(0f to at(0f), 0.22f to at(0.5f), 0.4f to base, 1f to base)
    }
    val cons = com.deb.pulse.coach.SleepTiming.consistencyShown(all)
    Tile(modifier.height(th(116)), background = band, onClick = onClick) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Wake", style = ty.small, maxLines = 1)
                Text(clock(d.sleep.wake), style = ty.big, maxLines = 1, modifier = Modifier.sharedNum(Detail.BEDWAKE))
            }
            Column(Modifier.weight(1f)) {
                Text("Bed", style = ty.small, maxLines = 1)
                Text(clock(d.sleep.bedtime), style = ty.big, maxLines = 1)
            }
            Column(Modifier.weight(1.35f), horizontalAlignment = Alignment.End) {
                Text("Consistency", style = ty.small, maxLines = 1, softWrap = false)
                Text(cons?.let { "${(it * 100).toInt()}\u00A0%" } ?: "—", style = ty.big, maxLines = 1)
                Text(if (cons == null) "Needs ${com.deb.pulse.coach.SleepTiming.MIN_NIGHTS} nights" else "vs last 7 nights", style = ty.small, maxLines = 1,
                    softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun StepsTile(d: DailyScore, all: List<DailyScore>, status: TypeStatus?, modifier: Modifier, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val steps = d.steps ?: 0L
    val goal = 10_000.0
    val f = sweep((steps / goal).toFloat(), 450)
    val n = countUp(steps.toDouble(), 450)
    val week = all.takeLast(7)
    val hit = week.count { (it.steps ?: 0) >= goal }
    Tile(modifier.height(th(140)), onClick = onClick, glow = paletteOf(Detail.STEPS, d)) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                SharedValue(Detail.STEPS, if (d.steps == null) "—" else "%,d".format(n.toLong()), "steps")
                Box(Modifier.weight(1f).padding(start = 6.dp), contentAlignment = Alignment.CenterEnd) {
                    // v1.0: progress is the dot matrix + "to goal" line; the pill only for no data or a met goal.
                    if (d.steps == null) com.deb.pulse.ui.dash.cards.DashChip(EmptyReasons.chip(status), tk.text.secondary)
                    else if (steps >= goal) com.deb.pulse.ui.dash.cards.DashChip("Goal met", tk.hue.green)
                }
            }
            Spacer(Modifier.weight(1f))
            DotMatrix(f, cols = 40, rows = 5)
            Spacer(Modifier.height(4.dp))
            Text(
                // v0.8.0: short form so all three facts fit at 393 dp ("… ACTIVE KC…" was cut off)
                "${"%,d".format((goal - steps).toLong().coerceAtLeast(0))} to goal · hit $hit/7 days" +
                    ((d.activeKcal ?: d.totalKcal)?.let { " · ${fmt0(it)} kcal" } ?: ""),
                style = ty.bodyS.copy(color = tk.text.primary), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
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
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val ghInstalled = setup?.googleHealthVersion != null
    Tile(Modifier.fillMaxWidth().staggerIn(0)) {
        Column {
            Text("Google Health data isn't reaching Health Connect", style = ty.mid.copy(color = tk.readable(tk.hue.orange)))
            Spacer(Modifier.height(4.dp))
            Text(body, style = ty.small)
            Spacer(Modifier.height(10.dp))
            TileTitle("Fix it in 2 places")
            listOf(
                if (ghInstalled) "1. Google Health app → Connections (top left) → Partner apps → Sync your favorite health apps → Set up → Accept."
                else "1. Install the Google Health app and sign in, then: Connections → Partner apps → Sync your favorite health apps → Set up → Accept.",
                "2. On the fitness & wellness sheet tap Allow all (Sleep, Heart rate, Resting heart rate, HRV, Breathing, Steps, Exercise, Calories). Allow history and background access too.",
                "3. Check: Partner apps → Manage Health Connect should say \"Synced …\". Tap Sync (top right) to force it.",
                "4. Then Health Connect → App permissions → Health (Google Health) → Allow all.",
                "5. Back here: pull to refresh or tap Re-check.",
            ).forEach { Text(it, style = ty.body, modifier = Modifier.padding(vertical = 3.dp)) }
            Spacer(Modifier.height(10.dp))
            PillButton(if (ghInstalled) "Open Google Health" else "Get Google Health") { HealthConnectRepository.openGoogleHealth(ctx) }
            Spacer(Modifier.height(8.dp))
            PillButton("Health Connect → Google Health", tk.surface.raised, tk.text.primary) { HealthConnectRepository.openGoogleHealthPermissions(ctx) }
            Spacer(Modifier.height(8.dp))
            PillButton("Re-check", tk.surface.raised, tk.text.primary, onClick = onRecheck)
            Spacer(Modifier.height(8.dp))
            Text("DATA CHECK ›", style = ty.label.copy(color = tk.readable(tk.hue.cyan)), modifier = Modifier.clickable(onClick = onDataCheck).padding(vertical = 6.dp))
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
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    val score = d?.recovery?.score
    val a = tk.atmos.recovery(score)
    val orb = sweep((score ?: 0) / 100f, 200)
    val n = countUp((score ?: 0).toDouble(), 120)
    val t = com.deb.pulse.ui.fx.fxTime()
    com.deb.pulse.ui.fx.AtmosHero(a, Modifier.fillMaxWidth(), sky = com.deb.pulse.ui.PulseTheme.tokens.atmos.sky.let { if (score != null && score < 67) it.recoveryLow else it.recovery }, fadeTo = 1f) {
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text((d?.date ?: LocalDate.now()).format(dayHeader).uppercase(), style = ty.label.copy(color = tk.textDim(0.7f)))
                    Text("Today", style = ty.big)
                }
                if (demo) Box(Modifier.padding(end = 8.dp).then(tk.look.skin?.let { sk -> Modifier.drawBehind { with(sk) { pill(0f, true, tk.hue.orange) } } }
                    ?: Modifier.clip(RoundedCornerShape(50)).background(tk.glass.fill(0.12f))).padding(horizontal = 10.dp, vertical = 4.dp)) {
                    Text("DEMO DATA", style = ty.label.copy(color = tk.readable(tk.hue.orange)))
                }
                if (refreshing) com.deb.pulse.ui.fx.ArcSpinner(Modifier.padding(end = 8.dp), size = 20.dp)
                // v1.3.2: the profile avatar (Settings stays one tap away in the dock); the gear only where no shell provides it
                val avatar = com.deb.pulse.ui.profile.LocalProfileAvatar.current
                if (avatar != null) avatar()
                else com.deb.pulse.ui.fx.IconChip(Modifier.clickable(onClick = onSettings), size = 40.dp) {
                    Icon(Icons.Filled.Settings, "Settings", tint = tk.text.primary, modifier = Modifier.size(20.dp))
                }
            }
            // dashed arc + glass orb (+ the number below) grow into the Recovery page
            // v1.1.1 (ui): the whole hero block opens Recovery (was the arc canvas only: taps on the numeral did nothing).
            Box(Modifier.fillMaxWidth().testTag("hero-RECOVERY").heroTap(Detail.RECOVERY, onOpen)) {
            Column(Modifier.container(Detail.RECOVERY.name)) {
            // v1.1.1 hero meter (roadmap/v1.1.1/meter.md): NONE (shipped default) keeps the arc + orb below.
            val heroGauge = com.deb.pulse.ui.components.HeroGaugeFlag.style()
            if (heroGauge != com.deb.pulse.ui.components.HeroGaugeStyle.NONE) TodayGaugeBlock(d, score, n, heroGauge, onOpen) else {
            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(128.dp).graphicsLayer().clickable { onOpen(Detail.RECOVERY) }) {
                val w = size.width; val h = size.height
                val arc = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.06f, h * 0.98f)
                    cubicTo(w * 0.24f, -h * 0.22f, w * 0.76f, -h * 0.22f, w * 0.94f, h * 0.98f)
                }
                val skinned = tk.look.skin != null
                if (!skinned) drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(a.hi.copy(alpha = 0.55f), Color.Transparent), center = androidx.compose.ui.geometry.Offset(w / 2, h * 1.05f), radius = w * 0.34f),
                    radius = w * 0.34f, center = androidx.compose.ui.geometry.Offset(w / 2, h * 1.05f))
                if (!skinned) drawPath(arc, tk.glass.line(0.55f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx(),
                    pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx()), -t.value * 6f)))
                val pm = androidx.compose.ui.graphics.PathMeasure().apply { setPath(arc, false) }
                val pos = pm.getPosition(pm.length * orb.coerceIn(0f, 1f))
                val r = 13.dp.toPx() * (1f + 0.04f * kotlin.math.sin(t.value * 2f))
                if (tk.look.skin?.run { heroArc(arc, pos, r, a, t.value) } == true) return@Canvas
                glowDot(pos, r * 1.2f, a.hi.copy(alpha = 0.7f), r * 1.4f)
                drawCircle(androidx.compose.ui.graphics.Brush.radialGradient(listOf(tk.glass.fill(0.75f), a.hi.copy(alpha = 0.45f), tk.glass.fill(0.12f)), center = pos - androidx.compose.ui.geometry.Offset(r * 0.35f, r * 0.4f), radius = r * 1.5f), r, pos)
                drawCircle(tk.glass.line(0.8f), r, pos, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(if (score == null) "—" else "${n.toInt()}", style = ty.display.copy(fontSize = 92.sp, lineHeight = 92.sp), modifier = Modifier.sharedNum(Detail.RECOVERY))
                Column(Modifier.padding(start = 8.dp, bottom = 16.dp)) {
                    Text("%", style = ty.hero.copy(fontSize = 30.sp, color = tk.textDim(0.7f)), modifier = Modifier.sharedNum(Detail.RECOVERY, "unit").graphicsLayer { alpha = ContainerReg.unitAlpha(Detail.RECOVERY.name) })
                }
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(bottom = 18.dp)) {
                    Text("Recovery", style = ty.title)
                    val st = recoveryStatus(d)
                    Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(st.text), style = ty.label.copy(color = tk.textDim(0.75f)), maxLines = 1)
                }
            }
            }   // v1.1.1 (ui): end of the hero tap Box
            }   // v1.1.1 hero meter: end of the NONE branch
            }
            Spacer(Modifier.height(10.dp))
            com.deb.pulse.ui.fx.GlassCard(Modifier.fillMaxWidth(), padding = 14.dp, glow = 0f) {
                Row(Modifier.fillMaxWidth()) {
                    val strain = d?.strain?.strain
                    HeroStat("Strain", strain?.let { fmt1(it) } ?: "—", "/21", ((strain ?: 0.0) / 21.0).toFloat(), tk.atmos.strain, Modifier.weight(1f), first = true) { onOpen(Detail.STRAIN) }
                    // v0.5 critic: sleep performance % already has its own meter below, so the card shows time asleep.
                    val asleep = d?.sleep?.takeIf { it.inBedMin > 0 }?.asleepMin
                    HeroStat("Asleep", asleep?.let { "${(it / 60).toInt()}:${"%02d".format((it % 60).toInt())}" } ?: "—", "h",
                        ((asleep ?: 0.0) / (d?.sleep?.needMin?.takeIf { it > 0 } ?: 480.0)).toFloat().coerceIn(0f, 1f), tk.atmos.sleep, Modifier.weight(1f)) { onOpen(Detail.SLEEP) }
                    HeroStat("HRV", d?.hrvRmssd?.let { fmt0(it) } ?: "—", "ms", ((d?.hrvRmssd ?: 0.0) / 120.0).toFloat(), paletteOf(Detail.HRV, d), Modifier.weight(1f), last = true) { onOpen(Detail.HRV) }
                }
            }
            if (d?.sleep != null && d.sleep.inBedMin > 0) {
                Spacer(Modifier.height(10.dp))
                // v1.1.1 (ui): label + meter are one tap target for the Sleep page
                Column(Modifier.fillMaxWidth().testTag("hero-SLEEPPERF").heroTap(Detail.SLEEP, onOpen)) {
                Text("Sleep performance", style = ty.small.copy(color = tk.textDim(0.7f)))
                Spacer(Modifier.height(6.dp))
                com.deb.pulse.ui.fx.GradientMeter((d.sleep.score ?: 0) / 100f, com.deb.pulse.ui.PulseTheme.tokens.chart.sleepMeter,
                    label = (d.sleep.score?.let { "$it%" } ?: "—"), height = 42.dp)
                }
            }
        }
    }
}

/** v1.1.1 (ui): a hero tap target: no ripple (the hero has its own glow), a click haptic, a Button role. */
@Composable
private fun Modifier.heroTap(det: Detail, onOpen: (Detail) -> Unit): Modifier {
    val h = com.deb.pulse.ui.components.rememberHaptics()
    return this.clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null,
        role = androidx.compose.ui.semantics.Role.Button, onClickLabel = "Open ${det.title}") { h.click(); onOpen(det) }
}

/**
 * v1.1.1 (ui): a hero stat's tap target reaches out over the stats card's 14 dp padding (top, bottom, and the outer
 * side for the first / last cell), so the card has no dead strips. Layout is unchanged: the cell reports its normal
 * size and draws its content in the same place.
 */
private fun Modifier.heroCell(first: Boolean = false, last: Boolean = false): Modifier = this.then(Modifier.layout { m, c ->
    val p = 14.dp.roundToPx()
    val l = if (first) p else 0; val r = if (last) p else 0
    val pl = m.measure(c.offset(l + r, 2 * p))
    layout((pl.width - l - r).coerceAtLeast(0), (pl.height - 2 * p).coerceAtLeast(0)) { pl.place(-l, -p) }
})

@Composable
private fun HeroStat(label: String, value: String, unit: String, frac: Float, a: com.deb.pulse.ui.fx.Atmos, modifier: Modifier,
                     first: Boolean = false, last: Boolean = false, onClick: () -> Unit) {
    val tk = com.deb.pulse.ui.PulseTheme.tokens
    val ty = com.deb.pulse.ui.PulseTheme.type
    // v1.1.1 (ui): [heroCell] in [modifier] widens the target, this padding puts the content back where it was
    val p = 14.dp
    Column(modifier.heroCell(first, last).testTag("hero-stat-$label").clickable(onClick = onClick)
        .padding(start = if (first) p else 0.dp, end = if (last) p else 0.dp, top = p, bottom = p)) {
        Text(label, style = ty.small.copy(color = tk.textDim(0.65f)))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = ty.num.copy(fontSize = 26.sp), maxLines = 1)
            Text(" $unit", style = ty.unitLegacy, modifier = Modifier.padding(bottom = 4.dp), maxLines = 1)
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
    val ty = com.deb.pulse.ui.PulseTheme.type
    Row {
        Text(num, style = com.deb.pulse.ui.components.themedInk(valueStyle), maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline().sharedNum(det))
        // v0.8.3 (R3): on Back the unit waits for the travelling numeral to land.
        if (unit.isNotEmpty()) Text(" $unit", style = ty.unitLegacy, maxLines = 1, softWrap = false, modifier = Modifier.alignByBaseline()
            .then(if (det in SharedNumeral) Modifier.graphicsLayer { alpha = ContainerReg.unitAlpha(det.name) } else Modifier))
    }
}
