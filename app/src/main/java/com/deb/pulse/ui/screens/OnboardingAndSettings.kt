package com.deb.pulse.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.deb.pulse.data.AppSettings
import com.deb.pulse.data.CachedState
import com.deb.pulse.data.Diagnostics
import com.deb.pulse.data.HealthConnectRepository
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.Gate
import com.deb.pulse.ui.P
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.RingGauge
import com.deb.pulse.ui.components.sweep
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.GlassToggle
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import com.deb.pulse.ui.theme.StatusScrim
import com.deb.pulse.ui.theme.ThemePicker
import com.deb.pulse.ui.theme.TokenHero
import com.deb.pulse.ui.theme.drawTokenAtmosphere
import com.deb.pulse.ui.theme.tokenGlass
import kotlin.math.abs

/**
 * Legacy-signature button used by many screens. v1.0: drawn with [PulseButton] (tokens only). A raised / tile
 * "colour" means secondary glass; a red / error text colour on it means destructive; anything else is the primary
 * gradient (the theme brand, or the hue's atmosphere for an explicit non-green colour).
 */
@Composable
fun PillButton(text: String, color: Color = P.Green, textColor: Color = P.Bg, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val secondary = color == P.TileHi || color == P.Tile || color == tk.surface.raised || color == tk.surface.tile
    val kind = when {
        secondary && (textColor == P.Red || textColor == tk.status.error) -> ButtonKind.Destructive
        secondary -> ButtonKind.Secondary
        else -> ButtonKind.Primary
    }
    val a: Atmos? = if (kind != ButtonKind.Primary || color == P.Green || color == P.Lime) null else com.deb.pulse.ui.train.atmosFor(color)
    PulseButton(text, onClick, modifier.fillMaxWidth(), kind = kind, a = a)
}

private fun safeStart(ctx: Context, i: Intent) = runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

// ================================================================================================ settings kit
// v1.0 shared building blocks for every Settings surface (main, sub-pages, Data check, Account, AI coach).
// Tokens only: grey overline section headers, neutral glass cards, 56 dp rows, GlassToggle, one accent (brand).

/** Section header: one 11 sp overline in `text.secondary` (never a hue), 24 dp above, 8 dp below. */
@Composable
internal fun SettingsSection(text: String, modifier: Modifier = Modifier, first: Boolean = false) {
    val tk = PulseTheme.tokens
    Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(text), style = PulseTheme.type.overline.copy(color = tk.text.secondary),
        modifier = modifier.padding(start = 4.dp, top = if (first) PulseSpace.x4 else PulseSpace.section, bottom = PulseSpace.x2).semantics { heading() },
        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
}

/** Neutral glass card (24 dp, hairline, no glow) with [padding] inside. */
@Composable
internal fun SettingsCard(modifier: Modifier = Modifier, padding: Dp = PulseSpace.cardPad, content: @Composable ColumnScope.() -> Unit) {
    val tk = PulseTheme.tokens
    // padding ≤ 4 dp = a list card: rows bring their own 16 dp horizontal inset, the card adds 4 dp top/bottom only
    val inner = if (padding <= PulseSpace.x1) Modifier.padding(vertical = PulseSpace.x1) else Modifier.padding(padding)
    // v1.3.2 (Settings jank): each card is its own layer, so a ripple, toggle spring or expanding row re-records only
    // that card instead of the whole scrolling column (hero gradients + every glass card).
    Column(modifier.fillMaxWidth().graphicsLayer().tokenGlass(tk, PulseShapes.l, null, 0f).then(inner), content = content)
}

/** In-card eyebrow (the one caps label a card may carry). */
@Composable
internal fun CardEyebrow(text: String, modifier: Modifier = Modifier, color: Color? = null) {
    val tk = PulseTheme.tokens
    Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(text), style = PulseTheme.type.overline.copy(color = color ?: tk.text.secondary), modifier = modifier,
        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
}

@Composable
internal fun SettingsDivider(inset: Dp = PulseSpace.x4) {
    Box(Modifier.fillMaxWidth().padding(start = inset).height(1.dp).background(PulseTheme.tokens.glass.hairline))
}

/** Navigation row: title, optional one-line help, chevron. ≥ 56 dp, whole row tappable. */
@Composable
internal fun SettingsNavRow(title: String, subtitle: String?, modifier: Modifier = Modifier, trailing: String? = null, open: Boolean? = null, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).clip(PulseShapes.m).clickable(onClick = onClick)
            .padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3).semantics { role = Role.Button },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = PulseSpace.x2)) {
            Text(title, style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = type.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        trailing?.let { Text(it, style = type.labelL.copy(color = if (open != null) tk.readable(tk.brand.glow) else tk.text.secondary), maxLines = 1, softWrap = false,
            modifier = Modifier.padding(end = if (open != null) 0.dp else PulseSpace.x2)) }
        if (open == null) Chevron(tk.text.tertiary)
    }
}

@Composable
internal fun Chevron(c: Color, size: Dp = 16.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val p = androidx.compose.ui.graphics.Path().apply { moveTo(s * 0.38f, s * 0.2f); lineTo(s * 0.68f, s * 0.5f); lineTo(s * 0.38f, s * 0.8f) }
        drawPath(p, c, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/** Toggle row: title + help on the left, the one [GlassToggle] on the right. */
@Composable
internal fun SettingsToggleRow(title: String, subtitle: String?, checked: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = PulseSpace.x4, end = PulseSpace.x3, top = PulseSpace.x1, bottom = PulseSpace.x1),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = PulseSpace.x3)) {
            Text(title, style = type.labelL.copy(color = tk.text.primary), maxLines = 2, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = type.bodyS.copy(color = tk.text.secondary)) }
        }
        GlassToggle(checked, onChange, Modifier.testTag("toggle:$title"))
    }
}

/** Back control for Settings surfaces: glass capsule with a chevron and the destination's name (≥ 48 dp target). */
@Composable
internal fun SettingsBack(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    Box(modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
        Row(
            Modifier.height(36.dp).clip(PulseShapes.full).background(tk.glass.fill(0.08f)).border(1.dp, tk.glass.line(0.18f), PulseShapes.full)
                .clickable(onClick = onClick).padding(start = 10.dp, end = 14.dp).semantics { role = Role.Button },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(14.dp)) {
                val s = size.minDimension
                val p = androidx.compose.ui.graphics.Path().apply { moveTo(s * 0.64f, s * 0.18f); lineTo(s * 0.32f, s * 0.5f); lineTo(s * 0.64f, s * 0.82f) }
                drawPath(p, tk.text.primary, style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            Spacer(Modifier.width(6.dp))
            Text(text, style = PulseTheme.type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
        }
    }
}

/** Static graphite hero for Settings surfaces: optional back, eyebrow, title, one line. The screen's one gradient. */
@Composable
internal fun SettingsHero(eyebrow: String, title: String, subtitle: String?, back: Pair<String, () -> Unit>? = null, a: Atmos? = null,
    /** v1.3.2: top-end slot beside the eyebrow + title (the main tab's profile avatar; the Profile page's big avatar). */
    trailing: (@Composable () -> Unit)? = null) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val atm = a ?: tk.atmos.graphite
    val sky = if (a == null) tk.atmos.sky.settings else atm.deep
    // a page-colour veil over coloured atmospheres keeps the grey eyebrow and subtitle at AA (red / teal heroes)
    val veil = if (a == null) 0f else 0.42f
    // v1.3.2 (Settings jank): the atmosphere is recorded once per size (drawWithCache) and lives in its own layer, so
    // a ripple / toggle / scroll elsewhere never re-runs its five gradients.
    Box(Modifier.fillMaxWidth().graphicsLayer().drawWithCache {
        onDrawBehind {
            drawTokenAtmosphere(tk, atm, sky)
            if (veil > 0f) drawRect(tk.surface.page.copy(alpha = veil))
        }
    }) {
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = PulseSpace.edge).padding(top = PulseSpace.x2, bottom = PulseSpace.x6)) {
            back?.let { (t, f) -> SettingsBack(t, onClick = f) } ?: Spacer(Modifier.height(PulseSpace.x2))
            Spacer(Modifier.height(PulseSpace.x3))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(com.deb.pulse.ui.PulseTheme.tokens.look.label(eyebrow), style = type.overline.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
                    Spacer(Modifier.height(PulseSpace.x1))
                    Text(title, style = type.big.copy(color = tk.text.primary), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                trailing?.let { Spacer(Modifier.width(PulseSpace.x3)); it() }
            }
            subtitle?.let {
                Spacer(Modifier.height(PulseSpace.x1))
                Text(it, style = type.body.copy(color = tk.text.secondary))
            }
        }
    }
}

// ================================================================================================ onboarding

/** v1.3.3 private test builds (BuildConfig.DEVTOOLS): Settings → Developer rows. */
@Composable
fun DeveloperSettings(onReplayOnboarding: () -> Unit) {
    SettingsCard(padding = PulseSpace.x1) {
        SettingsNavRow("Replay onboarding", "Welcome → about you → loading, with your profile filled in. Nothing is wiped.", onClick = onReplayOnboarding)
    }
}

/** Pulse Live Phase 1 (devtools only): entry to the protocol + socket smoke screen. */
@Composable
fun LiveDebugSettingsRow(onOpen: () -> Unit) {
    SettingsCard(padding = PulseSpace.x1) {
        SettingsNavRow("Pulse Live (debug)", "Connect, send 'hello', play the spoken reply", onClick = onOpen)
    }
}

@Composable
fun OnboardingScreen(gate: Gate, onRequestPermissions: () -> Unit, onRecheck: () -> Unit, onDemo: () -> Unit) {
    val ctx = LocalContext.current
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val a = sweep(0.72f, 100); val b = sweep(0.48f, 220); val c = sweep(0.86f, 340)
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize().background(tk.surface.page)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).statusBarsPadding().navigationBarsPadding()
                .padding(horizontal = PulseSpace.edge, vertical = PulseSpace.x4),
        ) {
            Spacer(Modifier.height(PulseSpace.x6))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(PulseSpace.x3, Alignment.CenterHorizontally)) {
                RingGauge(a, tk.metric.recovery, size = 72.dp) {}; RingGauge(b, tk.metric.strain, size = 72.dp) {}; RingGauge(c, tk.metric.sleep, size = 72.dp) {}
            }
            Spacer(Modifier.height(PulseSpace.x6))
            Text("Pulse", style = type.hero.copy(color = tk.text.primary), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Text("Recovery, strain and sleep from your watch", style = type.body.copy(color = tk.text.secondary),
                modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
            Spacer(Modifier.height(PulseSpace.x6))

            SettingsCard {
                CardEyebrow("How data gets here")
                Spacer(Modifier.height(PulseSpace.x3))
                listOf(
                    "Your watch or band syncs to its own app (Google Health, Samsung Health, Garmin Connect…), which shares into Health Connect.",
                    "If you use Google Health: Connections (top left) → Partner apps → Sync your favorite health apps → Set up → Accept. Allow it to write Sleep, Heart rate, Resting heart rate, Heart rate variability, Respiratory rate, Steps, Exercise and Total calories, plus history and background access.",
                    "Grant Pulse read access below. Everything stays on this phone.",
                ).forEachIndexed { i, s -> OnboardStep(i + 1, s) }
            }
            Spacer(Modifier.height(PulseSpace.x6))

            when (gate) {
                Gate.NO_HEALTH_CONNECT, Gate.UPDATE_HEALTH_CONNECT -> {
                    Text(
                        if (gate == Gate.NO_HEALTH_CONNECT) "Health Connect isn't installed on this phone." else "Health Connect needs an update.",
                        style = type.body.copy(color = tk.readable(tk.status.warn)), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(PulseSpace.x3))
                    PulseButton(if (gate == Gate.NO_HEALTH_CONNECT) "Install Health Connect" else "Update Health Connect",
                        { safeStart(ctx, HealthConnectRepository.playStoreIntent()) }, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(PulseSpace.x2))
                    PulseButton("I've installed it, check again", onRecheck, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
                }
                else -> {
                    PulseButton("Connect Health Connect", onRequestPermissions, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(PulseSpace.x2))
                    PulseButton("Open Health Connect", { HealthConnectRepository.openPulsePermissions(ctx) }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
                    Spacer(Modifier.height(PulseSpace.x3))
                    Text(
                        "If the permission sheet doesn't appear, open Health Connect → App permissions → Pulse and allow all." +
                            if (HealthConnectRepository.builtIn) "" else " On this Android version Health Connect is a separate app; on Xiaomi also allow it Autostart.",
                        style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.padding(horizontal = PulseSpace.x1),
                    )
                }
            }
            Spacer(Modifier.height(PulseSpace.x4))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TextAction("Preview with demo data", onClick = onDemo)
            }
            Spacer(Modifier.height(PulseSpace.x4))
        }
        StatusScrim(Modifier.align(Alignment.TopCenter), remember { derivedStateOf { scroll.value.toFloat() } })
    }
}

@Composable
private fun OnboardStep(n: Int, text: String) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Row(Modifier.fillMaxWidth().padding(vertical = PulseSpace.x1)) {
        Box(Modifier.size(24.dp).clip(PulseShapes.full).background(tk.glass.fill(0.10f)), contentAlignment = Alignment.Center) {
            Text("$n", style = type.labelM.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.width(PulseSpace.x3))
        Text(text, style = type.body.copy(color = tk.text.primary), modifier = Modifier.weight(1f).padding(top = 2.dp))
    }
}

/** Tertiary text action (brand-readable, sentence case, ≥ 48 dp tall). */
@Composable
internal fun TextAction(text: String, modifier: Modifier = Modifier, color: Color? = null, start: Boolean = false, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    Box(modifier.heightIn(min = 48.dp).clip(PulseShapes.full).clickable(onClick = onClick).padding(horizontal = if (start) 0.dp else PulseSpace.x3).semantics { role = Role.Button },
        contentAlignment = Alignment.Center) {
        Text(text, style = PulseTheme.type.labelL.copy(color = color ?: tk.readable(tk.brand.glow)), maxLines = 1, softWrap = false)
    }
}

// ================================================================================================ settings main

/** Sleep-need draft on Settings: what to save, and whether "Save & recompute" should show (review #7: only when changed). */
object SleepNeedDraft {
    const val DEFAULT_H = 7.5f
    fun minutes(override: Boolean, needH: Float): Double? = if (override) needH * 60.0 else null
    fun hours(savedMin: Double?): Float = ((savedMin ?: (DEFAULT_H * 60.0)) / 60.0).toFloat()
    /** True when the draft differs from [savedMin] (null = no override) by more than half a minute. */
    fun dirty(savedMin: Double?, override: Boolean, needH: Float): Boolean {
        val now = minutes(override, needH)
        return if (savedMin == null || now == null) (savedMin == null) != (now == null) else abs(savedMin - now) > 0.5
    }
    /** Slider snap: quarter hours inside 6–10 h. */
    fun snap(h: Float): Float = (Math.round(h * 4) / 4f).coerceIn(6f, 10f)
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings, cache: CachedState, granted: Set<String>, diag: Diagnostics,
    onSave: (UserProfile) -> Unit, onDemo: (Boolean) -> Unit, onAnimations: (Boolean) -> Unit, onHaptics: (Boolean) -> Unit,
    onDataCheck: () -> Unit, onBack: () -> Unit,
    /** v0.4: Settings is a bottom-nav tab (no back arrow). */
    showBack: Boolean = true,
    /** Legacy slot (Account + AI coach + Data source in one block). v1.0 callers pass [account] / [coach] / [dataSource] instead. */
    header: (@Composable () -> Unit)? = null,
    /** v0.8.2 Background sync tile (null = not shown). */
    sync: (@Composable () -> Unit)? = null,
    /** v0.9: Meditation voice / Logging / Your data rows; called with the route to open (null = rows not shown). */
    onOpen: ((String) -> Unit)? = null,
    /** v1.0 grouped slots: Account section, AI coach section, Data source card (top of Data & sync). */
    account: (@Composable () -> Unit)? = null,
    coach: (@Composable () -> Unit)? = null,
    dataSource: (@Composable () -> Unit)? = null,
    /** v1.0 Appearance: the theme picker (tests / renders may pass their own). */
    appearance: @Composable () -> Unit = { ThemePicker() },
    scroll: ScrollState = rememberScrollState(),
    /** Theme list open on first composition (renders). */
    themeOpenAtStart: Boolean = false,
    /** v1.3.2: compose the lower sections a couple of frames after entry (see [SettingsStage]); the app passes true. */
    staged: Boolean = false,
    /** v1.3.3: Developer section (private devtools builds only; null = no section, the public default). */
    developer: (@Composable () -> Unit)? = null,
    /** v1.0.1: workout start times (logged + imported) for the tester report's "Workouts" line; read on tap. */
    testerWorkouts: () -> List<Long> = { emptyList() },
) {
    androidx.compose.runtime.SideEffect { SettingsStage.compositions++ }
    var themeOpen by remember { mutableStateOf(themeOpenAtStart) }
    val ctx = LocalContext.current
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val h = com.deb.pulse.ui.components.rememberHaptics()
    val savedMin = settings.profile.sleepNeedOverrideMin
    val age = settings.profile.age
    val sex = settings.profile.sex
    var override by remember(settings) { mutableStateOf(savedMin != null) }
    var needH by remember(settings) { mutableFloatStateOf(SleepNeedDraft.hours(savedMin)) }
    val dirty = SleepNeedDraft.dirty(savedMin, override, needH)
    fun save() = onSave(UserProfile(age, sex, SleepNeedDraft.minutes(override, needH))) // name null = unchanged (v1.3.3)

    Box(Modifier.fillMaxSize().background(tk.surface.page)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            SettingsHero("Pulse ${com.deb.pulse.BuildConfig.VERSION_NAME}", "Settings",
                "Everything stays on this phone unless you sign in.",
                back = if (showBack) "Back" to { if (dirty) save(); onBack() } else null,
                trailing = if (showBack) null else com.deb.pulse.ui.profile.LocalProfileAvatar.current)
            Column(Modifier.padding(horizontal = PulseSpace.edge).navigationBarsPadding()) {
                // ---------------------------------------------------------------- Appearance
                SettingsSection("Appearance", first = true)
                SettingsCard(padding = PulseSpace.x1) {
                    val cfg = com.deb.pulse.ui.theme.ThemeController.config
                    val current = if (cfg.presetId == com.deb.pulse.ui.theme.Presets.CUSTOM) "From a photo" else tk.name
                    SettingsNavRow("Theme", if (themeOpen) "Six looks, or one made from a photo" else current, trailing = if (themeOpen) "Close" else "Change",
                        open = themeOpen) { themeOpen = !themeOpen }
                    // v1.1 (shell): springy expand + staggered tiles that play at animator scale 0 (was AnimatedVisibility: popped in)
                    com.deb.pulse.ui.theme.ForcedExpand(themeOpen) {
                        Box(Modifier.padding(horizontal = PulseSpace.x4).padding(top = PulseSpace.x1, bottom = PulseSpace.x3)) { appearance() }
                    }
                }
                Spacer(Modifier.height(PulseSpace.cardGap))
                SettingsCard(padding = PulseSpace.x1) {
                    SettingsToggleRow("Animations", "Ring sweeps, count-ups and fades. Plays even if Android's animation scale is off.", settings.animations, onChange = onAnimations)
                    SettingsDivider()
                    SettingsToggleRow("Haptics", "Taps, chart scrub ticks, refresh done.", settings.haptics) { onHaptics(it); if (it) h.confirm() }
                    if (settings.haptics) TextAction("Test haptic", Modifier.padding(start = PulseSpace.x4), start = true) { h.confirm() }
                }

                // ---------------------------------------------------------------- Account (+ legacy block)
                if (account != null || header != null) {
                    SettingsSection("Account")
                    account?.invoke() ?: header?.invoke()
                }

                // v1.3.2 (Settings jank, "entering"): everything below the first screen is composed two frames after
                // the tab appears, so the fade-through isn't fighting one long composition frame (the app passes
                // staged = true; renders / tests keep the default false).
                if (!SettingsStage.ready(staged)) { Spacer(Modifier.height(600.dp)); return@Column }

                // ---------------------------------------------------------------- Data & sync
                SettingsSection("Data & sync")
                Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.cardGap)) {
                    dataSource?.invoke()
                    DataArrivingCard(cache)
                    sync?.invoke()
                    SettingsCard(padding = PulseSpace.x1) {
                        SettingsNavRow("Data check", "What arrived, permissions and a report to copy", onClick = onDataCheck)
                        SettingsDivider()
                        SettingsNavRow("Health Connect permissions", "Open Pulse's access in Health Connect") { HealthConnectRepository.openPulsePermissions(ctx) }
                        if (onOpen != null) {
                            // v1.1 data (roadmap/v1.1/data.md): devices & sources, Drive backup, Apple Health import
                            SettingsDivider()
                            SettingsNavRow("Devices & sources", "Watches, scales, chest straps and which one Pulse uses") { onOpen(com.deb.pulse.ui.sources.DataSyncRoutes.DEVICES) }
                            if (com.deb.pulse.ui.sources.DataSyncRoutes.BACKUP_ENABLED) {
                                SettingsDivider()
                                SettingsNavRow("Cloud backup", "Daily to your Google Drive, restore any time") { onOpen(com.deb.pulse.ui.sources.DataSyncRoutes.BACKUP) }
                            }
                            if (com.deb.pulse.ui.sources.DataSyncRoutes.APPLE_IMPORT_ENABLED) {
                                SettingsDivider()
                                SettingsNavRow("Import Apple Health export", "Bring an iPhone / Apple Watch history") { onOpen(com.deb.pulse.ui.sources.DataSyncRoutes.IMPORT_APPLE) }
                            }
                            SettingsDivider()
                            SettingsNavRow("Your data", "Export or delete everything") { onOpen(DATA_CONTROLS_ROUTE) }
                        }
                        SettingsDivider()
                        SettingsToggleRow("Demo data", "Synthetic data to preview the app. Off uses your Health Connect data.", settings.demoMode, onChange = onDemo)
                    }
                }

                // ---------------------------------------------------------------- AI coach
                if (coach != null) {
                    SettingsSection("AI coach")
                    coach()
                }

                // ---------------------------------------------------------------- Preferences
                SettingsSection("Preferences")
                SettingsCard(padding = PulseSpace.x1) {
                    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3)) {
                        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth()) {
                            Text("Heart-rate zones", style = type.labelL.copy(color = tk.text.primary), modifier = Modifier.weight(1f).padding(end = PulseSpace.x2), maxLines = 1, softWrap = false)
                            Text("max ${(208 - 0.7 * age).toInt()} bpm", style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                        }
                        Text("208 − 0.7 × age $age · " + (if (sex == Sex.OTHER) "other (average of male and female)" else sex.word) + " TRIMP weighting. Age and sex are set in Profile.",
                            style = type.bodyS.copy(color = tk.text.secondary))
                    }
                    SettingsDivider()
                    SettingsToggleRow("Sleep need override",
                        if (override) null else "Pulse uses a 7.5 h base plus strain and sleep-debt adjustments.", override) { override = it }
                    if (override) {
                        Column(Modifier.padding(horizontal = PulseSpace.x4).padding(bottom = PulseSpace.x2)) {
                            Text("${"%.2f".format(needH)} h base need", style = type.mid.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
                            Slider(
                                needH, { needH = SleepNeedDraft.snap(it) }, valueRange = 6f..10f, steps = 15,
                                colors = SliderDefaults.colors(thumbColor = tk.glass.knobTop, activeTrackColor = tk.brand.mid, inactiveTrackColor = tk.glass.fill(0.14f),
                                    activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent),
                            )
                        }
                    }
                    if (dirty) {
                        Row(Modifier.fillMaxWidth().padding(start = PulseSpace.x4, end = PulseSpace.x3, bottom = PulseSpace.x2), verticalAlignment = Alignment.CenterVertically) {
                            Text("Not saved yet", style = type.bodyS.copy(color = tk.text.secondary), modifier = Modifier.weight(1f), maxLines = 1, softWrap = false)
                            PulseButton("Save & recompute", { save() }, kind = ButtonKind.Secondary, height = 44.dp)
                        }
                    }
                }
                if (onOpen != null) {
                    Spacer(Modifier.height(PulseSpace.cardGap))
                    SettingsCard(padding = PulseSpace.x1) {
                        // v1.3 alerts (roadmap/v1.3/alerts.md)
                        SettingsNavRow("Alerts", "Nudges, wind-down, quiet hours and a daily limit") { onOpen(com.deb.pulse.ui.alerts.AlertRoutes.SETTINGS) }
                        SettingsDivider()
                        SettingsNavRow("Logging", "Units, BMI bands and meal estimates") { onOpen(SettingsRoutes.LOGGING) }
                        SettingsDivider()
                        SettingsNavRow("Meditation voice", "Google AI Studio voice, key and sample") { onOpen(SettingsRoutes.VOICE) }
                    }
                }

                // ---------------------------------------------------------------- Developer (v1.3.3, -Ppulse.devtools only)
                if (developer != null) {
                    SettingsSection("Developer")
                    developer()
                }

                // ---------------------------------------------------------------- About
                SettingsSection("About")
                SettingsCard {
                    Text("Pulse ${com.deb.pulse.BuildConfig.VERSION_NAME}", style = type.labelL.copy(color = tk.text.primary))
                    Spacer(Modifier.height(PulseSpace.x1))
                    Text("Type: Inter by Rasmus Andersson; Space Grotesk by Florian Karsten and the Space Grotesk Project Authors (both SIL Open Font License 1.1).", style = type.bodyS.copy(color = tk.text.secondary))
                    Spacer(Modifier.height(PulseSpace.x1))
                    Text(com.deb.pulse.ui.body.BodyAssets.CREDIT, style = type.bodyS.copy(color = tk.text.secondary))
                    // v1.0.1: Help & feedback: a plain-text report for testers (no name, email or values)
                    Spacer(Modifier.height(PulseSpace.x3))
                    Text("Testing Pulse? Copy a short report (app, phone, data source, which metrics arrived this week, theme) to paste with your feedback. No personal data or values.",
                        style = type.bodyS.copy(color = tk.text.secondary))
                    Spacer(Modifier.height(PulseSpace.x2))
                    val themeName = if (com.deb.pulse.ui.theme.ThemeController.config.presetId == com.deb.pulse.ui.theme.Presets.CUSTOM) "From a photo" else tk.name
                    PulseButton("Copy tester report", {
                        val report = testerReport(ctx, settings, cache, granted, testerWorkouts(), themeName)
                        val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("Pulse tester report", report))
                        h.click()
                        android.widget.Toast.makeText(ctx, "Tester report copied", android.widget.Toast.LENGTH_SHORT).show()
                    }, kind = ButtonKind.Secondary, height = 44.dp, modifier = Modifier.testTag("copy-tester-report"))
                }
                Spacer(Modifier.height(if (showBack) PulseSpace.x8 else com.deb.pulse.ui.shell.AskFab.CONTENT_BOTTOM)) // v1.1.1: clears the Ask Pulse button
            }
        }
        StatusScrim(Modifier.align(Alignment.TopCenter), remember { derivedStateOf { scroll.value.toFloat() } })
    }
}

/**
 * v1.3.2 Settings performance (Deb 1 Nov #8). [ready] holds the lower sections back for two frames after the
 * screen enters; [compositions] counts root recompositions (SettingsPerfTest asserts scrolling and toggles don't
 * recompose the whole screen).
 */
object SettingsStage {
    @Volatile var compositions = 0
    @Composable
    fun ready(staged: Boolean): Boolean {
        if (!staged) return true
        var ok by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        if (!ok) LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; androidx.compose.runtime.withFrameNanos { }; ok = true }
        return ok
    }
}

/** Data & sync → what is arriving: one summary line and a chip per data type (dot = arriving). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DataArrivingCard(cache: CachedState) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val c = cache.coverage
    val types = listOf(
        "Heart rate" to c.heartRate, "Resting HR" to c.restingHr, "HRV" to c.hrv,
        "Sleep" to c.sleep, "Sleep stages" to c.sleepStages, "Steps" to c.steps,
        "Exercise" to c.exercise, "SpO2" to c.spo2, "Breathing" to c.respRate, "Active kcal" to c.activeKcal, "Total kcal" to c.totalKcal,
    )
    val on = types.count { it.second }
    SettingsCard {
        androidx.compose.foundation.layout.FlowRow(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.Center) {
            Text("Data arriving", style = type.labelL.copy(color = tk.text.primary), modifier = Modifier.weight(1f).padding(end = PulseSpace.x2), maxLines = 1, softWrap = false)
            Text("$on of ${types.size} types", style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.height(PulseSpace.x3))
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(PulseSpace.chipGap), verticalArrangement = Arrangement.spacedBy(PulseSpace.chipGap)) {
            types.forEach { (k, ok) -> DataChip(k, ok) }
        }
        Spacer(Modifier.height(PulseSpace.x3))
        val src = c.sourceApps.filter { it != "demo" }.map { com.deb.pulse.diag.Sources.friendly(it) }.filter { !it.contains('.') }.distinct()
        if (src.isNotEmpty()) Text("From ${src.joinToString()}", style = type.bodyS.copy(color = tk.text.secondary))
        Text("Last refresh ${cache.updatedAt?.let { clock(it) } ?: "never"}", style = type.bodyS.copy(color = tk.text.secondary), maxLines = 1, softWrap = false)
    }
}

/** A data type chip: filled success dot = arriving, hollow outline = nothing yet. */
@Composable
private fun DataChip(name: String, ok: Boolean) {
    val tk = PulseTheme.tokens
    Row(Modifier.height(32.dp).clip(PulseShapes.full).background(tk.glass.fill(0.06f)).border(1.dp, tk.glass.line(0.12f), PulseShapes.full).padding(horizontal = PulseSpace.x3),
        verticalAlignment = Alignment.CenterVertically) {
        val dot = tk.readable(tk.status.success, 3.0)
        val line = tk.text.tertiary
        Canvas(Modifier.size(8.dp)) {
            if (ok) drawCircle(dot, radius = size.minDimension / 2)
            else drawCircle(line, radius = size.minDimension / 2 - 0.7f, style = Stroke(1.4f))
        }
        Spacer(Modifier.width(PulseSpace.x2))
        Text(name, style = PulseTheme.type.bodyS.copy(color = if (ok) tk.text.primary else tk.text.secondary), maxLines = 1, softWrap = false)
    }
}

private fun secs(ms: Long) = "%.1f s".format(ms / 1000.0)

@Composable
internal fun DiagnosticsTile(d: Diagnostics) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    SettingsCard {
        CardEyebrow("Diagnostics")
        Spacer(Modifier.height(PulseSpace.x2))
        if (d.at == null) {
            Text("No refresh recorded yet.", style = type.bodyS.copy(color = tk.text.secondary))
            return@SettingsCard
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text("Last refresh", style = type.body.copy(color = tk.text.primary), modifier = Modifier.weight(1f))
            Text(secs(d.totalMs), style = type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
        }
        Text(
            "${clock(d.at)} · ${d.mode} · ${d.daysRead} days read" + (d.firstDataMs?.let { " · first scores after ${secs(it)}" } ?: ""),
            style = type.bodyS.copy(color = tk.text.secondary),
        )
        Spacer(Modifier.height(PulseSpace.x2))
        d.counts.forEach { (k, v) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                Text(k, style = type.body.copy(color = tk.text.primary), modifier = Modifier.weight(1f))
                Text(if (v < 0) "Failed" else "%,d".format(v), style = type.labelL.copy(color = if (v < 0) tk.readable(tk.status.error) else tk.text.secondary), maxLines = 1, softWrap = false)
            }
        }
        if (d.stepMs.isNotEmpty()) {
            Spacer(Modifier.height(PulseSpace.x1))
            Text("Read time: " + d.stepMs.entries.sortedByDescending { it.value }.joinToString(" · ") { "${it.key} ${secs(it.value)}" }, style = type.bodyS.copy(color = tk.text.secondary))
        }
        d.note?.let { Text(it, style = type.bodyS.copy(color = tk.text.secondary)) }
    }
}

// ------------------------------------------------------------------------------------------------ v0.9 settings rows

/** Routes of the v0.9 Settings sub-pages (MainActivity shows them). "Your data" goes to [DATA_CONTROLS_ROUTE]. */
object SettingsRoutes {
    const val VOICE = "settings:voice"
    const val LOGGING = "settings:logging"
}

/** v0.9 entry rows (kept for callers/renders): one neutral card with Meditation voice, Logging, Your data. */
@Composable
fun V09SettingsRows(onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    SettingsCard(modifier, padding = PulseSpace.x1) {
        SettingsNavRow("Meditation voice", "Google AI Studio voice, key and sample") { onOpen(SettingsRoutes.VOICE) }
        SettingsDivider()
        SettingsNavRow("Logging", "Units, BMI bands and meal estimates") { onOpen(SettingsRoutes.LOGGING) }
        SettingsDivider()
        SettingsNavRow("Your data", "Export or delete everything") { onOpen(DATA_CONTROLS_ROUTE) }
    }
}

/** v0.9: a Settings sub-page (Meditation voice, Logging): back pill, title, one line, then the card. */
@Composable
fun SettingsSubPage(title: String, subtitle: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    androidx.activity.compose.BackHandler { onBack() }
    val tk = PulseTheme.tokens
    val scroll = rememberScrollState()
    Box(Modifier.fillMaxSize().background(tk.surface.page)) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            SettingsHero("Settings", title, subtitle, back = "Settings" to onBack)
            Column(Modifier.padding(horizontal = PulseSpace.edge).navigationBarsPadding()) {
                content()
                Spacer(Modifier.height(PulseSpace.x8 + PulseSpace.x2))
            }
        }
        StatusScrim(Modifier.align(Alignment.TopCenter), remember { derivedStateOf { scroll.value.toFloat() } })
    }
}

/**
 * v1.0 text field for Settings surfaces (tokens only): 12 dp radius glass input, 48 dp min height, placeholder in
 * `text.secondary`, cursor in the brand colour. Same behaviour as train.TextInput (Done action, secret mode).
 */
@Composable
internal fun SettingsField(
    value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    singleLine: Boolean = true, secret: Boolean = false, mono: Boolean = false,
) {
    val tk = PulseTheme.tokens
    val style = PulseTheme.type.body.copy(color = tk.text.primary, fontFeatureSettings = if (mono) "tnum" else null)
    androidx.compose.foundation.text.BasicTextField(
        value, onChange, singleLine = singleLine, textStyle = style, cursorBrush = androidx.compose.ui.graphics.SolidColor(tk.readable(tk.brand.glow, 3.0)),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            imeAction = if (singleLine) androidx.compose.ui.text.input.ImeAction.Done else androidx.compose.ui.text.input.ImeAction.Default,
            keyboardType = if (secret) androidx.compose.ui.text.input.KeyboardType.Password else androidx.compose.ui.text.input.KeyboardType.Unspecified,
            autoCorrectEnabled = if (secret) false else null),
        visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        modifier = modifier,
        decorationBox = { inner ->
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(PulseShapes.s).background(tk.glass.fill(0.06f)).border(1.dp, tk.glass.line(0.16f), PulseShapes.s)
                .padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(placeholder, style = style.copy(color = tk.text.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
                inner()
            }
        },
    )
}


/** v1.0.1: gathers the Android facts for [com.deb.pulse.diag.TesterReport] (no personal data: the cloud account is only yes/no). */
internal fun testerReport(ctx: android.content.Context, settings: AppSettings, cache: CachedState, granted: Set<String>, workoutStarts: List<Long>, theme: String): String {
    val apple = runCatching { com.deb.pulse.importer.apple.AppleHealthStore.meta(ctx) != null }.getOrDefault(false)
    val vc = runCatching { val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0); if (android.os.Build.VERSION.SDK_INT >= 28) pi.longVersionCode else com.deb.pulse.BuildConfig.VERSION_CODE.toLong() }
        .getOrDefault(com.deb.pulse.BuildConfig.VERSION_CODE.toLong())
    return com.deb.pulse.diag.TesterReport.format(com.deb.pulse.diag.TesterReport.Input(
        versionName = com.deb.pulse.BuildConfig.VERSION_NAME, versionCode = vc,
        device = com.deb.pulse.diag.TesterReport.Device(android.os.Build.MANUFACTURER ?: "?", android.os.Build.MODEL ?: "?", android.os.Build.VERSION.RELEASE ?: "?", android.os.Build.VERSION.SDK_INT),
        sourceMode = settings.sourceMode.label, healthConnect = granted.isNotEmpty(), cloudConnected = settings.ghAccount != null,
        appleImport = apple, demo = settings.demoMode, scores = cache.scores, workoutStarts = workoutStarts, theme = theme,
        today = java.time.LocalDate.now(), nowMs = System.currentTimeMillis(),
    ))
}
