package com.deb.pulse.ui.onboard

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.deb.pulse.R
import com.deb.pulse.score.Sex
import com.deb.pulse.ui.Gate
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.Sans
import com.deb.pulse.ui.components.ForceMotion
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * v1.3.3 onboarding scene: ONE continuous composition over one gradient (it never redraws between screens).
 * Every moving part reads these float states inside graphicsLayer / draw lambdas, so frames don't recompose:
 * - [p12]    0 = welcome, 1 = about you (spring ζ 0.85, StiffnessMediumLow): photo fades / drifts down, wordmark glides.
 * - [fields] 0 → 1 linear driver for the about-you items (each eased emphasized-decelerate, 50 ms stagger).
 * - [p23]    0 → 1 linear driver for "about you → loader": items fall away, U L S E slide out (40–50 ms stagger).
 * - [pc]     0 → 1 spring: the P re-centres and grows to the loader size.
 * - [beat]   seconds for the heartbeat loop; [exit] 0 → 1 the scene opens into Today (scale up + fade).
 */
class OnboardSceneState(stage: OnboardStage = OnboardStage.LOADING) {
    var stage by mutableStateOf(stage)
    val p12: MutableFloatState = mutableFloatStateOf(if (stage == OnboardStage.ABOUT) 1f else 0f)
    val fields: MutableFloatState = mutableFloatStateOf(if (stage == OnboardStage.ABOUT) 1f else 0f)
    val p23: MutableFloatState = mutableFloatStateOf(if (stage == OnboardStage.LOADING) 1f else 0f)
    val pc: MutableFloatState = mutableFloatStateOf(if (stage == OnboardStage.LOADING) 1f else 0f)
    val beat: MutableFloatState = mutableFloatStateOf(0f)
    /** 0 → 1 once the P has settled at the centre: the heartbeat and its glow fade in (never while it travels). */
    val beatIn: MutableFloatState = mutableFloatStateOf(if (stage == OnboardStage.LOADING) 1f else 0f)
    val exit: MutableFloatState = mutableFloatStateOf(0f)

    /** Jump straight to a stage (no animation): renders and state restore. */
    fun snap(s: OnboardStage, fromAbout: Boolean = false) {
        stage = s
        p12.floatValue = if (s == OnboardStage.ABOUT || (s == OnboardStage.LOADING && fromAbout)) 1f else 0f
        fields.floatValue = p12.floatValue
        p23.floatValue = if (s == OnboardStage.LOADING) 1f else 0f
        pc.floatValue = p23.floatValue
        beatIn.floatValue = p23.floatValue
    }
}

/** Animates [st] towards its stage (plays at animator scale 0 via ForceMotion; snaps when Animations is off). */
@Composable
fun OnboardDriver(st: OnboardSceneState) {
    val reduce = LocalReduceMotion.current
    val stage = st.stage
    LaunchedEffect(stage, reduce) {
        if (reduce) { st.snap(stage, fromAbout = st.p12.floatValue > 0.5f); return@LaunchedEffect }
        val pos = spring<Float>(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
        suspend fun go(s: MutableFloatState, to: Float, spec: androidx.compose.animation.core.AnimationSpec<Float>) {
            if (s.floatValue != to) animate(s.floatValue, to, animationSpec = spec) { v, _ -> s.floatValue = v }
        }
        withContext(ForceMotion) {
            coroutineScope {
                when (stage) {
                    OnboardStage.WELCOME -> {
                        // back from about you (mirror) or the cold-start loader opening into the welcome
                        launch { go(st.beatIn, 0f, tween(160)) }
                        launch { go(st.pc, 0f, pos) }
                        launch { go(st.p23, 0f, tween((OnboardMotionSpec.OUT_TOTAL * st.p23.floatValue).roundToInt().coerceAtLeast(1), easing = LinearEasing)) }
                        launch { go(st.p12, 0f, pos) }
                        launch { go(st.fields, 0f, tween((OnboardMotionSpec.FIELDS_TOTAL * 0.6f * st.fields.floatValue).roundToInt().coerceAtLeast(1), easing = LinearEasing)) }
                    }
                    OnboardStage.ABOUT -> {
                        launch { go(st.beatIn, 0f, tween(160)) }
                        launch { go(st.pc, 0f, pos) }
                        launch { go(st.p23, 0f, tween(OnboardMotionSpec.OUT_TOTAL, easing = LinearEasing)) }
                        launch { go(st.p12, 1f, pos) }
                        launch { go(st.fields, 1f, tween(OnboardMotionSpec.FIELDS_TOTAL, easing = LinearEasing)) }
                    }
                    OnboardStage.LOADING -> {
                        launch { go(st.p23, 1f, tween(OnboardMotionSpec.OUT_TOTAL, easing = LinearEasing)) }
                        // letters + fields leave first; the P starts its glide 180 ms in, then the beat fades in once it has settled
                        launch { delay(OnboardMotionSpec.P_DELAY); go(st.pc, 1f, pos); go(st.beatIn, 1f, tween(320, easing = OnboardMotionSpec.EmphDecel)) }
                    }
                }
            }
        }
    }
    // heartbeat clock: only while the loader is up (no endless frames on the welcome / form)
    LaunchedEffect(stage == OnboardStage.LOADING, reduce) {
        if (stage != OnboardStage.LOADING || reduce || !com.deb.pulse.ui.fx.FxClock.enabled) return@LaunchedEffect
        androidx.compose.runtime.snapshotFlow { st.beatIn.floatValue > 0f }.first { it }
        withContext(ForceMotion) {
            var start = -1L
            val base = 0f
            while (true) androidx.compose.runtime.withFrameNanos { n -> if (start < 0) start = n; st.beat.floatValue = base + (n - start) / 1e9f }
        }
    }
}

/** Callbacks + data for the scene. */
data class OnboardUi(
    val gate: Gate,
    /** The permission sheet was tried and Pulse still has no access → show the Health Connect helper. */
    val permissionFailed: Boolean = false,
    /** First run: offer "Skip for now" once Health Connect failed / is missing (Activities work without it). */
    val canSkip: Boolean = false,
    val name: String = "",
    val age: String = "",
    val birthDate: java.time.LocalDate? = null,
    val sex: Sex = Sex.MALE,
    /** Renders: pretend a keyboard of this height is open (Robolectric has no IME). */
    val imeOverride: Dp? = null,
    /** Bottom padding under the welcome buttons (the in-tab welcome sits above the dock). */
    val bottomInset: Dp = 0.dp,
    /** Renders: focus this field index (0 name, 1 age) on first composition. */
    val focusField: Int? = null,
    /** In-tab welcome (no about-you step, no Skip). */
    val standalone: Boolean = false,
)

data class OnboardActions(
    val onConnect: () -> Unit = {},
    val onInstall: () -> Unit = {},
    val onOpenHealthConnect: () -> Unit = {},
    val onDemo: () -> Unit = {},
    val onSkip: () -> Unit = {},
    val onName: (String) -> Unit = {},
    val onAge: (String) -> Unit = {},
    val onBirthDate: (java.time.LocalDate) -> Unit = {},
    val onSex: (Sex) -> Unit = {},
    val onContinue: () -> Unit = {},
    val onBack: () -> Unit = {},
)

private val Field = RoundedCornerShape(12.dp)
private val Pill = RoundedCornerShape(percent = 50)

/** Welcome / about-you / loader in one scene. */
@Composable
fun OnboardScene(st: OnboardSceneState, ui: OnboardUi, act: OnboardActions, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val shapes = rememberLogoShapes()
    val hero = androidx.compose.ui.graphics.ImageBitmap.imageResource(R.drawable.onboard_hero)
    // logo slots (scene coordinates) laid out by the welcome / about-you layouts; read only in the canvas' draw
    var root by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val welcomeSlot = remember { mutableStateOf<Rect?>(null) }
    val aboutSlot = remember { mutableStateOf<Rect?>(null) }
    fun Modifier.slot(into: androidx.compose.runtime.MutableState<Rect?>) = onGloballyPositioned { c ->
        root?.let { r -> if (r.isAttached && c.isAttached) into.value = r.localBoundingBoxOf(c, clipBounds = false) }
    }
    val p12 = st.p12; val fields = st.fields; val p23 = st.p23; val pc = st.pc; val exit = st.exit
    val welcomeShown by remember { derivedStateOf { (1f - p12.floatValue) * (1f - p23.floatValue) > 0.002f } }
    val aboutShown by remember { derivedStateOf { p12.floatValue > 0.002f && p23.floatValue < 0.999f && !ui.standalone } }

    DitherWorker()
    LightBarIcons()
    BoxWithConstraints(
        modifier.fillMaxSize()
            .onGloballyPositioned { root = it }
            .graphicsLayer { val e = OnboardMotionSpec.Emph.transform(exit.floatValue); alpha = 1f - e; scaleX = 1f + 0.08f * e; scaleY = scaleX }
            .onboardGradient()
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }, // nothing underneath gets touches
    ) {
        val W = constraints.maxWidth.toFloat(); val H = constraints.maxHeight.toFloat()
        val wDp = maxWidth; val hDp = maxHeight
        // ---------------------------------------------------------------- photo (duotone, lower 2/3)
        if (welcomeShown) Canvas(Modifier.fillMaxSize().graphicsLayer {
            val q = p12.floatValue.coerceIn(0f, 1f)
            alpha = (1f - q) * (1f - OnboardMotionSpec.EmphDecel.transform(p23.floatValue))
            translationY = q * 0.07f * H + p23.floatValue * 0.03f * H
        }) {
            val pw = HeroPlacement.WIDTH_W * W
            val ph = pw * hero.height / hero.width
            drawImage(hero, dstOffset = IntOffset((HeroPlacement.LEFT_W * W).roundToInt(), (HeroPlacement.TOP_H * H + HeroPlacement.TOP_W * W).roundToInt()),
                dstSize = androidx.compose.ui.unit.IntSize(pw.roundToInt(), ph.roundToInt()), filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
        }

        // ---------------------------------------------------------------- 1 · welcome
        if (welcomeShown) {
            val slotW = wDp * 0.512f
            val slotH = slotW * (LogoPaths.VIEW_H / LogoPaths.VIEW_W)
            Box(Modifier.offset(x = (wDp - slotW) / 2, y = hDp * 0.283f - slotH / 2).size(slotW, slotH).slot(welcomeSlot)
                .semantics { contentDescription = "Pulse" })
            // v1.3.4: the tagline gets the same subtle glass at its size (Deb's mock): a bright top → lavender body and the
            // wordmark's deep-violet drop shadow; no inner blur at 19 sp (it would only soften the glyphs).
            Text("Personalized health",
                style = GlassText.tagline(density),
                maxLines = 1, softWrap = false,
                modifier = Modifier.fillMaxWidth().offset { IntOffset(0, ((hDp * 0.283f + slotH / 2 + 22.dp).toPx() - p12.floatValue * 18.dp.toPx()).roundToInt()) }
                    .graphicsLayer { alpha = (1f - p12.floatValue * 2.2f).coerceIn(0f, 1f) * (1f - (p23.floatValue * 2.5f).coerceIn(0f, 1f)); compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha })
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(bottom = ui.bottomInset)
                    .padding(horizontal = 30.dp).padding(bottom = 20.dp)
                    .offset { IntOffset(0, (p12.floatValue.coerceIn(0f, 1f) * 28.dp.toPx() + p23.floatValue * 24.dp.toPx()).roundToInt()) }
                    .graphicsLayer {
                        val q = p12.floatValue.coerceIn(0f, 1f)
                        alpha = (1f - q * 1.8f).coerceIn(0f, 1f) * (1f - (p23.floatValue * 2.2f).coerceIn(0f, 1f))
                        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val action = WelcomeAction.of(ui.gate)
                if (action == WelcomeAction.INSTALL || action == WelcomeAction.UPDATE) {
                    Text(if (action == WelcomeAction.INSTALL) "Health Connect isn't installed on this phone." else "Health Connect needs an update.",
                        style = body(15.sp, 0.86f), textAlign = TextAlign.Center, modifier = Modifier.padding(bottom = 14.dp))
                }
                val enabled = st.stage == OnboardStage.WELCOME
                PillButton(action.label, enabled = true, interactive = enabled, modifier = Modifier.fillMaxWidth()) {
                    if (action == WelcomeAction.CONNECT) act.onConnect() else act.onInstall()
                }
                androidx.compose.animation.AnimatedVisibility(ui.permissionFailed && action == WelcomeAction.CONNECT,
                    enter = androidx.compose.animation.fadeIn(tween(260)) + androidx.compose.animation.expandVertically(tween(300, easing = OnboardMotionSpec.EmphDecel)),
                    exit = androidx.compose.animation.fadeOut(tween(150)) + androidx.compose.animation.shrinkVertically(tween(220))) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Spacer(Modifier.height(14.dp))
                        Text("If the permission sheet doesn't appear, open Health Connect → App permissions → Pulse and allow all.",
                            style = body(14.sp, 0.86f).copy(lineHeight = 20.sp), textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 340.dp))
                        TextLink("Open Health Connect", enabled, act.onOpenHealthConnect)
                    }
                }
                Spacer(Modifier.height(if (ui.permissionFailed) 2.dp else 10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextLink("Try with demo data", enabled, act.onDemo)
                    if (ui.canSkip && !ui.standalone && (ui.permissionFailed || action != WelcomeAction.CONNECT)) {
                        Text("·", style = body(15.sp, 0.5f))
                        TextLink("Skip for now", enabled, act.onSkip)
                    }
                }
            }
        }

        // ---------------------------------------------------------------- 2 · about you
        if (aboutShown) AboutYou(st, ui, act, Modifier.slot(aboutSlot))

        // ---------------------------------------------------------------- wordmark → P → loader (one canvas)
        val loaderW = with(density) { 92.dp.toPx() }
        val ringW = with(density) { 1.5.dp.toPx() }
        // v1.3.4: screen 1 shows Deb's glass wordmark (breathing tint on the fx clock, read only in this draw lambda);
        // screen 2 and the loader keep the flat white letters; the 1 → 2 glide cross-fades glass → flat.
        val glass = remember(shapes) { GlassRenderer(shapes) }
        val fx = com.deb.pulse.ui.fx.fxTime()
        Canvas(Modifier.fillMaxSize()) {
            val q = p12.floatValue.coerceIn(0f, 1f)
            val a = welcomeSlot.value; val b = aboutSlot.value
            val from = a ?: b; val to = b ?: a
            val loaderC = Offset(size.width / 2, size.height / 2)
            val wc: Offset; val ww: Float
            if (from == null || to == null) { wc = loaderC; ww = loaderW * LogoPaths.VIEW_W / shapes.pWidth }
            else { wc = androidx.compose.ui.geometry.lerp(from.center, to.center, q); ww = lerp(from.width, to.width, q) }
            val out = p23.floatValue
            val c = pc.floatValue
            val g = GlassBlend.amount(q, c, ui.standalone)
            val ws = ww / LogoPaths.VIEW_W
            // U L S E
            for (i in 1..4) {
                val o = OnboardMotionSpec.letterOut(out, i - 1)
                val dx = o * (0.10f * size.width + i * 6.dp.toPx())
                if (g > 0.002f) glass.set(i, wc.x - ww / 2 + dx, wc.y - LogoPaths.VIEW_H * ws / 2, ws, (1f - o) * g) else glass.hide(i)
                drawLetter(shapes, i, wc, ww, dx = dx, alpha = (1f - o) * (1f - g))
            }
            // P: from its place in the wordmark to the loader centre
            val pIn = Offset(wc.x - ww / 2 + shapes.centres[0] / LogoPaths.VIEW_W * ww, wc.y)
            val pwIn = ww * shapes.pWidth / LogoPaths.VIEW_W
            val centre = androidx.compose.ui.geometry.lerp(pIn, loaderC, c)
            var pw = lerp(pwIn, loaderW, c)
            val beatAmt = st.beatIn.floatValue.coerceIn(0f, 1f)
            val e = OnboardMotionSpec.Emph.transform(exit.floatValue)
            if (beatAmt > 0f) {
                val t = st.beat.floatValue
                pw *= lerp(1f, Heartbeat.scale(t), beatAmt)
                val (r, ra) = Heartbeat.ring(t)
                val alpha = ra * beatAmt * (1f - e)
                // soft standing glow + the ring that expands and fades with each beat
                drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.10f * beatAmt * (1f - e)), Color.Transparent), centre, pw * 1.05f), pw * 1.05f, centre)
                if (alpha > 0.003f) {
                    drawCircle(Brush.radialGradient(0.55f to Color.Transparent, 0.85f to Color.White.copy(alpha = alpha * 0.35f), 1f to Color.Transparent,
                        center = centre, radius = r * pw * 1.12f), r * pw * 1.12f, centre)
                    drawCircle(Color.White.copy(alpha = alpha), r * pw, centre, style = Stroke(ringW))
                }
            }
            val pwe = pw * (1f + 0.25f * e)
            if (g > 0.002f) {
                val sp = pwe / shapes.pWidth
                glass.set(0, centre.x - pwe / 2, centre.y - LogoPaths.VIEW_H * sp / 2, sp, g)
                glass.draw(this, GlassBreath.tint(fx.value))
            }
            drawP(shapes, centre, pwe, alpha = 1f - g)
        }
    }
}

@Composable
private fun AboutYou(st: OnboardSceneState, ui: OnboardUi, act: OnboardActions, logoSlot: Modifier) {
    val fields = st.fields; val p23 = st.p23
    val focus = LocalFocusManager.current
    val interactive = st.stage == OnboardStage.ABOUT
    val nameFocus = remember { FocusRequester() }; val ageFocus = remember { FocusRequester() }
    LaunchedEffect(ui.focusField) { when (ui.focusField) { 0 -> runCatching { nameFocus.requestFocus() }; 1 -> runCatching { ageFocus.requestFocus() } } }
    LaunchedEffect(interactive) { if (!interactive) focus.clearFocus(force = true) }
    androidx.activity.compose.BackHandler(enabled = interactive && !ui.standalone) { focus.clearFocus(force = true); act.onBack() }
    val valid = OnboardForm.valid(ui.name, ui.age)
    // entrance (rise + fade, staggered) and exit (fall + fade) for item i
    // movement is a placement offset (layout-phase lambda: no recomposition, never clipped to the old bounds)
    fun Modifier.item(i: Int) = offset {
        val inn = OnboardMotionSpec.fieldIn(fields.floatValue, i)
        val o = OnboardMotionSpec.fieldOut(p23.floatValue, i)
        IntOffset(0, ((1f - inn) * 28.dp.toPx() + o * 36.dp.toPx()).roundToInt())
    }.graphicsLayer {
        val inn = OnboardMotionSpec.fieldIn(fields.floatValue, i)
        val o = OnboardMotionSpec.fieldOut(p23.floatValue, i)
        alpha = inn * (1f - o)
        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
    }
    val imeMod = if (ui.imeOverride != null) Modifier.padding(bottom = ui.imeOverride) else Modifier.imePadding()
    // Keyboard open: tighten the vertical rhythm (logo gap 64 → 24, form padding 20 → 6, intro gap 28 → 18) so the
    // whole form, SEX included, stays above the keyboard on a ~850 dp phone instead of being cut by the scroll fade.
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val imeOpen = ui.imeOverride?.let { it > 0.dp } ?: androidx.compose.foundation.layout.WindowInsets.isImeVisible
    val compact = com.deb.pulse.ui.train.forcedTween(if (imeOpen) 1f else 0f, 260)
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().then(imeMod), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(64.dp - 40.dp * compact))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val w = maxWidth * 0.42f
            Box(Modifier.align(Alignment.Center).size(w, w * (LogoPaths.VIEW_H / LogoPaths.VIEW_W)).then(logoSlot))
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val minH = maxHeight
            val scroll = rememberScrollState()
            Column(Modifier.fillMaxWidth().fadeEdges(scroll).verticalScroll(scroll)) {
                Column(Modifier.fillMaxWidth().heightIn(min = minH).padding(vertical = 20.dp - 14.dp * compact), verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Column(Modifier.widthIn(min = 280.dp, max = 400.dp).fillMaxWidth(0.70f)) {
                        Text("A bit about you", style = TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 32.sp, color = Color.White),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.item(0).semantics { heading() })
                        Spacer(Modifier.height(6.dp))
                        Text("For heart-rate zones and strain. Stays on your phone.", style = body(15.sp, 0.82f).copy(lineHeight = 21.sp), modifier = Modifier.item(1))
                        Spacer(Modifier.height(28.dp - 10.dp * compact))
                        FrostField("USERNAME", ui.name, { act.onName(OnboardForm.cleanName(it)) }, interactive, nameFocus,
                            KeyboardOptions(capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Words, keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
                            KeyboardActions(onDone = { focus.clearFocus() }), null, Modifier.item(2))
                        Spacer(Modifier.height(20.dp))
                        DobFrostField(ui.birthDate, ui.age, interactive, Modifier.item(3)) { picked ->
                            act.onBirthDate(picked)
                        }
                        Spacer(Modifier.height(20.dp))
                        Column(Modifier.item(4)) {
                            FieldLabel("SEX")
                            Spacer(Modifier.height(8.dp))
                            SexControl(ui.sex, interactive) { act.onSex(it) }
                        }
                    }
                }
            }
        }
        PillButton("Continue", enabled = valid, interactive = interactive && valid,
            modifier = Modifier.padding(horizontal = 30.dp).padding(bottom = 20.dp, top = 8.dp).fillMaxWidth().item(5)) {
            focus.clearFocus(force = true); act.onContinue()
        }
    }
}

private fun body(size: androidx.compose.ui.unit.TextUnit, a: Float) =
    TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = size, lineHeight = (size.value * 1.35f).sp, color = Color.White.copy(alpha = a))

@Composable
private fun FieldLabel(text: String) = Text(text, style = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 13.sp, lineHeight = 16.sp,
    letterSpacing = 0.9.sp, color = Color.White.copy(alpha = 0.86f)), maxLines = 1, softWrap = false)

@Composable
private fun DobFrostField(
    birthDate: java.time.LocalDate?,
    ageText: String,
    enabled: Boolean,
    modifier: Modifier,
    onPicked: (java.time.LocalDate) -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val today = java.time.LocalDate.now()
    val display = when {
        birthDate != null -> {
            val yrs = com.deb.pulse.score.UserProfile.computeAge(birthDate, today)
            birthDate.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")) + " · $yrs yrs"
        }
        ageText.isNotEmpty() -> "$ageText yrs · tap to set date of birth"
        else -> ""
    }
    Column(modifier) {
        FieldLabel("DATE OF BIRTH")
        Spacer(Modifier.height(8.dp))
        Box(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clip(Field)
                .background(Color.White.copy(alpha = 0.08f))
                .border(1.dp, Color.White.copy(alpha = 0.18f), Field)
                .clickable(enabled = enabled) {
                    val cur = birthDate ?: today.minusYears(ageText.toLongOrNull() ?: 25L)
                    val zone = java.time.ZoneId.systemDefault()
                    android.app.DatePickerDialog(ctx, { _, y, m, d ->
                        onPicked(java.time.LocalDate.of(y, m + 1, d))
                    }, cur.year, cur.monthValue - 1, cur.dayOfMonth).apply {
                        datePicker.minDate = today.minusYears(100).atStartOfDay(zone).toInstant().toEpochMilli()
                        datePicker.maxDate = today.minusYears(13).atStartOfDay(zone).toInstant().toEpochMilli()
                    }.show()
                }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(
                if (display.isNotEmpty()) display else "Tap to select",
                style = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 22.sp,
                    color = if (display.isNotEmpty()) Color.White else Color.White.copy(alpha = 0.45f)),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Frosted filled field: translucent white fill, hairline border, brighter ring + fill on focus. */
@Composable
private fun FrostField(
    label: String, value: String, onValue: (String) -> Unit, enabled: Boolean, fr: FocusRequester,
    keyboard: KeyboardOptions, actions: KeyboardActions, error: String?, modifier: Modifier,
) {
    val src = remember { MutableInteractionSource() }
    val focused by src.collectIsFocusedAsState()
    val f = com.deb.pulse.ui.train.forcedTween(if (focused) 1f else 0f, 180)
    Column(modifier) {
        FieldLabel(label)
        Spacer(Modifier.height(8.dp))
        BasicTextField(
            value, onValue, enabled = enabled, singleLine = true, interactionSource = src,
            textStyle = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 22.sp, color = Color.White),
            cursorBrush = SolidColor(Color.White), keyboardOptions = keyboard, keyboardActions = actions,
            modifier = Modifier.fillMaxWidth().height(52.dp).focusRequester(fr).semantics { contentDescription = label.lowercase().replaceFirstChar { it.uppercase() } },
            decorationBox = { inner ->
                Box(Modifier.fillMaxSize().clip(Field).background(Color.White.copy(alpha = 0.10f + 0.07f * f))
                    .border((1f + f).dp, Color.White.copy(alpha = 0.62f + 0.38f * f), Field)
                    .padding(horizontal = 16.dp), contentAlignment = Alignment.CenterStart) { inner() }
            },
        )
        if (error != null && (!focused || value.length >= 3)) {
            Spacer(Modifier.height(6.dp))
            Text(error, style = body(13.sp, 1f).copy(color = Color(0xFFFFD9DE)), maxLines = 1, softWrap = false)
        }
    }
}

/** Male / Female / Other: equal segments, a white pill that slides on a spring; labels under the pill turn ink. */
@Composable
private fun SexControl(value: Sex, enabled: Boolean, onChange: (Sex) -> Unit) {
    val reduce = LocalReduceMotion.current
    val haptics = com.deb.pulse.ui.components.rememberHaptics()
    val pos = remember { Animatable(value.ordinal.toFloat()) }
    LaunchedEffect(value, reduce) {
        if (reduce) pos.snapTo(value.ordinal.toFloat())
        else withContext(ForceMotion) { pos.animateTo(value.ordinal.toFloat(), spring(dampingRatio = 0.78f, stiffness = 520f)) }
    }
    val labels = listOf("Male", "Female", "Other")
    val inset = 3.dp
    BoxWithConstraints(Modifier.fillMaxWidth().height(52.dp).clip(Field).background(Color.White.copy(alpha = 0.10f)).border(1.dp, Color.White.copy(alpha = 0.62f), Field)) {
        val segW = maxWidth / 3
        val segPx = constraints.maxWidth / 3f
        Box(Modifier.offset { IntOffset((pos.value * segPx).roundToInt(), 0) }.width(segW).fillMaxHeight().padding(inset)
            .clip(RoundedCornerShape(10.dp)).background(Color.White))
        @Composable fun row(color: Color, mod: Modifier) = Row(mod.fillMaxSize()) {
            labels.forEachIndexed { i, l ->
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Text(l, style = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 17.sp, color = color), maxLines = 1, softWrap = false)
                }
            }
        }
        row(Color.White, Modifier)
        row(OnboardBrand.Ink, Modifier.drawWithContent {
            val l = pos.value * segPx + inset.toPx()
            clipRect(left = l, right = l + segPx - 2 * inset.toPx()) { this@drawWithContent.drawContent() }
        })
        // touch targets
        Row(Modifier.fillMaxSize()) {
            labels.forEachIndexed { i, l ->
                val src = remember { MutableInteractionSource() }
                Box(Modifier.weight(1f).fillMaxHeight().pressScale(src)
                    .semantics { role = Role.RadioButton; selected = value.ordinal == i; contentDescription = l }
                    .clickable(src, indication = null, enabled = enabled) { if (value.ordinal != i) { haptics.tick(); onChange(Sex.entries[i]) } })
            }
        }
    }
}

/** Press = spring to 0.96 (skill), released = back to 1; ForceMotion so it plays at animator scale 0. */
@Composable
fun Modifier.pressScale(src: MutableInteractionSource): Modifier {
    val pressed by src.collectIsPressedAsState()
    val reduce = LocalReduceMotion.current
    val a = remember { Animatable(1f) }
    LaunchedEffect(pressed, reduce) {
        val t = if (pressed) 0.96f else 1f
        if (reduce) a.snapTo(t) else withContext(ForceMotion) { a.animateTo(t, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium)) }
    }
    return this.graphicsLayer { scaleX = a.value; scaleY = a.value }
}

/** White capsule (Deb's mock), ink label; dimmed when not [enabled]. */
@Composable
fun PillButton(text: String, enabled: Boolean, interactive: Boolean = enabled, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val haptics = com.deb.pulse.ui.components.rememberHaptics()
    val on = com.deb.pulse.ui.train.forcedTween(if (enabled) 1f else 0f, 220)
    Box(modifier.heightIn(min = 52.dp).pressScale(src).clip(Pill).background(Color.White.copy(alpha = 0.30f + 0.70f * on))
        .semantics { role = Role.Button }
        .clickable(src, indication = null, enabled = interactive) { haptics.click(); onClick() }
        .padding(horizontal = 20.dp, vertical = 14.dp), contentAlignment = Alignment.Center) {
        Text(text, style = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 17.sp, lineHeight = 22.sp, color = OnboardBrand.Ink.copy(alpha = 0.45f + 0.55f * on)),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun TextLink(text: String, enabled: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Box(Modifier.heightIn(min = 48.dp).pressScale(src).clickable(src, indication = null, enabled = enabled, onClick = onClick).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center) {
        Text(text, style = TextStyle(fontFamily = Sans, fontWeight = FontWeight.Medium, fontSize = 15.sp, color = Color.White.copy(alpha = 0.86f)), maxLines = 1, softWrap = false)
    }
}

/** The gradient is dark under every theme: light status / navigation icons while the scene is up (restored after). */
@Composable
private fun LightBarIcons() {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.DisposableEffect(view) {
        val w = (view.context as? android.app.Activity)?.window
        val c = w?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        val s0 = c?.isAppearanceLightStatusBars; val n0 = c?.isAppearanceLightNavigationBars
        c?.isAppearanceLightStatusBars = false; c?.isAppearanceLightNavigationBars = false
        onDispose { if (c != null) { c.isAppearanceLightStatusBars = s0 ?: false; c.isAppearanceLightNavigationBars = n0 ?: false } }
    }
}

/** Feathers the top / bottom 24 dp of a scroll area when there is more content that way (keyboard open). */
private fun Modifier.fadeEdges(scroll: androidx.compose.foundation.ScrollState): Modifier = this
    .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val e = 24.dp.toPx()
        if (scroll.value < scroll.maxValue) drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = size.height - e, endY = size.height),
            topLeft = Offset(0f, size.height - e), size = androidx.compose.ui.geometry.Size(size.width, e), blendMode = androidx.compose.ui.graphics.BlendMode.DstOut)
        if (scroll.value > 0) drawRect(Brush.verticalGradient(listOf(Color.Black, Color.Transparent), startY = 0f, endY = e),
            size = androidx.compose.ui.geometry.Size(size.width, e), blendMode = androidx.compose.ui.graphics.BlendMode.DstOut)
    }

/** How much of the wordmark is glass: all of it on the welcome, cross-fading to flat over the 1 → 2 glide and while the
 *  P travels to / from the loader. The in-tab welcome is always the welcome. */
object GlassBlend {
    fun amount(p12: Float, pc: Float, standalone: Boolean = false): Float {
        val q = if (standalone) 0f else p12.coerceIn(0f, 1f)
        val x = ((q - 0.05f) / 0.70f).coerceIn(0f, 1f)
        val glide = 1f - x * x * (3f - 2f * x)
        val c = 1f - pc.coerceIn(0f, 1f)
        return glide * c * c
    }
}

/** Glass tagline style (white 97 % → lavender 86 % top → bottom + the wordmark's violet drop shadow, scaled). */
object GlassText {
    val Top = Color.White.copy(alpha = 0.97f)
    val Bottom = Color(0xFFEDE6FF).copy(alpha = 0.88f)
    fun tagline(d: androidx.compose.ui.unit.Density): TextStyle = with(d) {
        TextStyle(fontFamily = Sans, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, lineHeight = 24.sp, letterSpacing = 0.1.sp, textAlign = TextAlign.Center,
            brush = Brush.verticalGradient(listOf(Top, Bottom)),
            shadow = androidx.compose.ui.graphics.Shadow(GlassSpec.Drop.copy(alpha = 0.45f), Offset(0f, 2.dp.toPx()), 5.dp.toPx()))
    }
}
