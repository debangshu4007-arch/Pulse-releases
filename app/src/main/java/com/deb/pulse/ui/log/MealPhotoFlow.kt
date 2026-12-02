package com.deb.pulse.ui.log

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.log.MealType
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.components.staggerIn
import com.deb.pulse.ui.fx.ArcSpinner
import com.deb.pulse.ui.fx.AtmosHero
import com.deb.pulse.ui.fx.Atmos
import com.deb.pulse.ui.fx.fxTime
import com.deb.pulse.ui.fx.glowPath
import com.deb.pulse.ui.theme.ButtonKind
import com.deb.pulse.ui.theme.ColorMath
import com.deb.pulse.ui.theme.Presets
import com.deb.pulse.ui.theme.PulseButton
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace
import com.deb.pulse.ui.theme.PulseTokens
import com.deb.pulse.ui.theme.TokenHero
import com.deb.pulse.ui.theme.controlLine
import com.deb.pulse.ui.theme.tokenGlass

enum class MealStep { PICK, CONSENT, ANALYSING, REVIEW, ERROR }

/**
 * A photo picked for this meal. [file] is its staged copy in `filesDir/logs/tmp` (made the moment it was picked);
 * [preview] a small in-memory bitmap. Kept until the meal is saved or the flow is left, so Retry never needs a re-pick.
 */
data class MealPhoto(val id: String, val uri: android.net.Uri?, val preview: ImageBitmap?, val fromCamera: Boolean = false, val file: java.io.File? = null)

/** Meal flow state (owned by [com.deb.pulse.ui.LogViewModel]). */
data class MealFlowUi(
    val step: MealStep = MealStep.PICK,
    val photos: List<MealPhoto> = emptyList(),
    val mealType: MealType = MealType.UNKNOWN,
    val hint: String = "",
    val gate: VisionGate = VisionGate(false),
    val draft: MealDraft? = null,
    val error: String? = null,
    val ts: Long = 0L,
    val saving: Boolean = false,
    /** Camera capture available (FileProvider registered); gallery always is. */
    val cameraAvailable: Boolean = true,
    val analysingSince: Long = 0L,
    /** v1.0: what went wrong (specific title + body); [error] keeps the body for older callers. */
    val errorInfo: MealError? = null,
    /** v1.0: a photo couldn't be added (couldn't read / decode it); shown under the slots. */
    val pickError: String? = null,
    /** Staging picked photos (copy + preview) is running. */
    val staging: Boolean = false,
)

/** Everything the meal flow can ask its owner to do. */
class MealActions(
    val onBack: () -> Unit = {},
    val onGallery: () -> Unit = {},
    val onCamera: () -> Unit = {},
    val onRemovePhoto: (String) -> Unit = {},
    val onMealType: (MealType) -> Unit = {},
    val onHint: (String) -> Unit = {},
    val onAnalyse: () -> Unit = {},
    val onConsent: (Boolean) -> Unit = {},
    val onCancel: () -> Unit = {},
    val onManual: () -> Unit = {},
    val onDraft: (MealDraft) -> Unit = {},
    val onTs: (Long) -> Unit = {},
    val onSave: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onDelete: (() -> Unit)? = null,
    /** v1.0: save a Google AI Studio key from the "needs a vision model" card. */
    val onSaveKey: (String) -> Unit = {},
    /** v1.0: open a link (aistudio.google.com/apikey). */
    val onOpenUrl: (String) -> Unit = {},
)

private val MEAL_TYPES = listOf(MealType.BREAKFAST, MealType.LUNCH, MealType.DINNER, MealType.SNACK)

/**
 * Route `log:meal-photo`: pick or take up to 3 photos → first-use consent ("photos are sent to <provider>") →
 * analysing → fully editable review (add/remove items, kcal and macros) → Save as AI_ESTIMATE_EDITED. A model that
 * can't read photos (or no coach key) shows the reason and a "Type it in" path into the same editor.
 *
 * v1.0 wave B: every colour, text style, radius and spacing comes from the theme tokens (`PulseTheme.tokens / type`,
 * `PulseShapes`, `PulseSpace`), so the flow is correct in all six presets and the custom theme, light ones included.
 * One gradient hero per screen (the meal sunset), glass cards with at most one edge glow, the shared [PulseButton]
 * for every action (one primary per view, real disabled state), sentence case except one eyebrow per card.
 */
@Composable
fun MealPhotoFlow(ui: MealFlowUi, now: Long, act: MealActions, modifier: Modifier = Modifier, scroll: ScrollState = rememberScrollState()) {
    val tk = PulseTheme.tokens
    Box(modifier.fillMaxSize().background(tk.surface.page)) {
        when (ui.step) {
            MealStep.PICK, MealStep.CONSENT -> MealPick(ui, act, scroll)
            MealStep.ANALYSING -> MealAnalysing(ui, now, act)
            MealStep.REVIEW -> ui.draft?.let { MealReview(it, ui.ts, now, ui.saving, act, scroll = scroll) }
            MealStep.ERROR -> MealPick(ui, act, scroll)
        }
        if (ui.step == MealStep.CONSENT) {
            Box(Modifier.fillMaxSize().background(tk.surface.scrim).clickable(remember { MutableInteractionSource() }, indication = null) { act.onConsent(false) },
                contentAlignment = Alignment.BottomCenter) {
                MealConsentContent(ui.gate.providerLabel, { act.onConsent(true) }, { act.onConsent(false) },
                    Modifier.navigationBarsPadding().padding(PulseSpace.x3)
                        .clickable(remember { MutableInteractionSource() }, indication = null) { })
            }
        }
    }
}

/** The meal atmosphere (sunset) from the active theme. */
private val PulseTokens.meal: Atmos get() = atmos.sunset

/** Text that sits on the hero: primary ink lifted to AA against the hero's colour fields (light themes: dark ink). */
private fun PulseTokens.heroInk(a: Atmos, base: Color = text.primary): Color =
    ColorMath.ensureContrast(base, listOf(a.deep, atmos.sky.meal, surface.page), ColorMath.AA_TEXT)

/** Secondary hero text (lead lines, captions): secondary ink, still AA on the hero. */
private fun PulseTokens.heroInk2(a: Atmos): Color = heroInk(a, text.secondary)

/** Veil strength under hero text that sits on the bright middle band (pick title block 0.55, analysing status 0.72). */
internal const val VEIL_PICK = 0.55f
internal const val VEIL_STATUS = 0.72f
/** Inks are checked as if the veil were only this share of its alpha (measured: the blurred edge of the veil lets a
 *  little more band through near the block's sides than the nominal alpha). */
internal const val VEIL_MARGIN = 0.85f

/**
 * Every colour the hero can put behind veiled text (bright core, body, glow, shadow, sky, page), composited under
 * the page-colour veil of alpha [k] in sRGB like the framework blends. The veil guarantees at least [k] coverage
 * inside the text's bounds ([heroVeil] only adds more), so ink checked against this list is AA at any band frame.
 */
internal fun PulseTokens.veiledBand(a: Atmos, k: Float): List<Color> {
    val pg = surface.page
    return listOf(a.hi, a.mid, a.glow, a.deep, atmos.sky.meal, pg).map { c ->
        Color(c.red * (1 - k) + pg.red * k, c.green * (1 - k) + pg.green * k, c.blue * (1 - k) + pg.blue * k)
    }
}

/** Ink for text on the veiled band: [base] lifted to AA against [veiledBand]. */
internal fun PulseTokens.veilInk(a: Atmos, k: Float, base: Color): Color = ColorMath.ensureContrast(base, veiledBand(a, k * VEIL_MARGIN), ColorMath.AA_TEXT)

/**
 * Text protection: the page colour at alpha [k] behind the content, feathered [feather] beyond its bounds with a
 * blurred, inflated round rect (no hard panel edge). Coverage inside the bounds is >= [k].
 */
internal fun Modifier.heroVeil(color: Color, k: Float, feather: Dp = 36.dp): Modifier = this.drawBehind {
    val f = feather.toPx()
    drawIntoCanvas { cv ->
        val paint = android.graphics.Paint().apply {
            isAntiAlias = true
            this.color = color.copy(alpha = 1f).toArgb()
            maskFilter = android.graphics.BlurMaskFilter(f, android.graphics.BlurMaskFilter.Blur.NORMAL)
            // inflated by ~2 blur sigmas, so coverage at the content's own edge is still >= 0.95 of the drawn alpha
            alpha = ((k / 0.95f).coerceAtMost(1f) * 255).toInt()
        }
        val g = f * 1.2f
        cv.nativeCanvas.drawRoundRect(-g, -g, size.width + g, size.height + g, f * 2f, f * 2f, paint)
    }
}

/**
 * The one gradient hero. Pulse keeps the v0.9 living atmosphere (AtmosHero: shader mesh fading to black, its page);
 * every other theme draws the token atmosphere, which fades into that theme's own page colour.
 */
@Composable
private fun MealHero(tk: PulseTokens, modifier: Modifier, energy: Float, fadeIn: Boolean = false, content: @Composable BoxScope.() -> Unit) {
    if (tk.id == Presets.PULSE) AtmosHero(tk.meal, modifier, sky = tk.atmos.sky.meal, energy = energy, fadeIn = fadeIn, content = content)
    else TokenHero(tk, tk.meal, modifier, sky = tk.atmos.sky.meal, content = content)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MealPick(ui: MealFlowUi, act: MealActions, scroll: ScrollState) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val a = tk.meal
    val vision = ui.gate.ok
    Column(Modifier.fillMaxSize().verticalScroll(scroll).imePadding()) {
        MealHero(tk, Modifier.fillMaxWidth(), energy = 0.65f, fadeIn = true) {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = PulseSpace.edge).padding(top = PulseSpace.x2, bottom = PulseSpace.x6)) {
                MtBackPill("Today", onClick = act.onBack)
                Spacer(Modifier.height(PulseSpace.x6))
                // v1.0: title block over the bright band: feathered veil + inks checked against the veiled band.
                Column(Modifier.heroVeil(tk.surface.page, VEIL_PICK)) {
                    Text("LOG A MEAL", style = ty.overline.copy(color = tk.veilInk(a, VEIL_PICK, tk.text.secondary)), maxLines = 1, softWrap = false)
                    Text("Snap your plate", style = ty.hero.copy(fontSize = 36.sp, lineHeight = 42.sp, color = tk.veilInk(a, VEIL_PICK, tk.text.primary)), maxLines = 2)
                    Spacer(Modifier.height(PulseSpace.x1))
                    Text("Up to 3 photos. A second angle helps with portions.", style = ty.body.copy(color = tk.veilInk(a, VEIL_PICK, tk.text.secondary)), maxLines = 3)
                }
                Spacer(Modifier.height(PulseSpace.x4))
                Row(horizontalArrangement = Arrangement.spacedBy(PulseSpace.x3)) {
                    for (i in 0 until 3) {
                        val p = ui.photos.getOrNull(i)
                        PhotoSlot(p, i, enabled = vision, modifier = Modifier.weight(1f).staggerIn(i, "slots"), onAdd = act.onGallery) { p?.let { act.onRemovePhoto(it.id) } }
                    }
                }
            }
        }
        Column(Modifier.padding(horizontal = PulseSpace.edge).navigationBarsPadding().padding(bottom = PulseSpace.x12),
            verticalArrangement = Arrangement.spacedBy(PulseSpace.cardGap)) {
            ui.pickError?.let { PickNote(it) }
            // the "can't see photos" case is fully explained by the vision card below; don't say it twice
            if (ui.step == MealStep.ERROR && ui.error != null && !(ui.errorInfo?.kind == MealError.Kind.NO_VISION && !vision)) ErrorCard(ui)
            if (!vision) {
                NeedVisionCard(ui.gate, act)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                    if (ui.cameraAvailable) PulseButton("Camera", act.onCamera, Modifier.weight(1f), kind = ButtonKind.Secondary)
                    PulseButton("Gallery", act.onGallery, Modifier.weight(1f), kind = ButtonKind.Secondary)
                }
            }
            Column(Modifier.padding(top = PulseSpace.x2), verticalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                MtLabel("Meal")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(PulseSpace.chipGap), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    MEAL_TYPES.forEach { t -> MtChip(LogText.mealType(t), ui.mealType == t, a) { act.onMealType(t) } }
                }
            }
            if (vision) {
                Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                    MtLabel("Anything the photo can't show?")
                    MtInput(ui.hint, { act.onHint(it.take(200)) }, "e.g. cooked in ghee, 2 rotis, no sugar", Modifier.fillMaxWidth())
                }
                Text("Estimated by ${ui.gate.providerLabel} · ${ui.gate.modelId}", style = ty.bodyS.copy(color = tk.text.secondary), maxLines = 2,
                    overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = PulseSpace.x1))
                val retry = ui.step == MealStep.ERROR && ui.photos.isNotEmpty() && ui.errorInfo?.retryable != false
                PulseButton(if (ui.staging) "Adding photo…" else if (retry) "Retry" else "Estimate", { if (retry) act.onRetry() else act.onAnalyse() },
                    Modifier.fillMaxWidth(), a = a, enabled = ui.photos.isNotEmpty() && !ui.staging, height = 54.dp)
                PulseButton("Type it in instead", act.onManual, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
            } else {
                PulseButton("Type the meal in", act.onManual, Modifier.fillMaxWidth().padding(top = PulseSpace.x2), kind = ButtonKind.Secondary)
            }
        }
    }
}

/** A photo that couldn't be added: one warning line under the slots (sentence, warn colour lifted to AA). */
@Composable
private fun PickNote(text: String) {
    val tk = PulseTheme.tokens
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
        AlertGlyph(tk.readable(tk.status.warn, ColorMath.AA_UI), Modifier.padding(top = 2.dp).size(16.dp))
        Text(text, style = PulseTheme.type.bodyS.copy(color = tk.readable(tk.status.warn)), maxLines = 3)
    }
}

@Composable
private fun AlertGlyph(c: Color, modifier: Modifier) {
    Canvas(modifier) {
        val w = 1.6.dp.toPx()
        drawCircle(c, radius = size.minDimension / 2 - w / 2, style = Stroke(w))
        drawLine(c, Offset(size.width / 2, size.height * 0.27f), Offset(size.width / 2, size.height * 0.58f), w, StrokeCap.Round)
        drawCircle(c, radius = w * 0.75f, center = Offset(size.width / 2, size.height * 0.74f))
    }
}

/**
 * Error card (design review #14): raised surface with a thin error hairline and an alert glyph, sentence-case title,
 * never pink caps on the orange meal screen. Photos are kept, so it says so when there are any.
 */
@Composable
private fun ErrorCard(ui: MealFlowUi) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val e = ui.errorInfo
    val shape = PulseShapes.l
    val err = tk.status.error
    Row(Modifier.fillMaxWidth().clip(shape).background(tk.surface.raised).border(1.dp, err.copy(alpha = 0.45f), shape).padding(PulseSpace.cardPad)
        .semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(PulseSpace.x3), verticalAlignment = Alignment.Top) {
        AlertGlyph(ColorMath.ensureContrast(err, tk.surface.raised, ColorMath.AA_UI), Modifier.padding(top = 2.dp).size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(PulseSpace.x1)) {
            Text(e?.title ?: "Couldn't estimate", style = ty.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(ui.error ?: "", style = ty.body.copy(color = tk.text.secondary), maxLines = 6, overflow = TextOverflow.Ellipsis)
            if (ui.photos.isNotEmpty()) Text(
                if (e?.retryable == false) "Remove that photo and add it again, or pick another one." else "Your photos are still here. Tap Retry, or type the meal in.",
                style = ty.bodyS.copy(color = tk.text.secondary), maxLines = 3, modifier = Modifier.padding(top = PulseSpace.x1))
        }
    }
}

/**
 * No model that can read photos: says why, and (when the fix is an AI Studio key) offers a key field and the
 * free-key link right here. The same key works for the meditation voice and the coach. "Save key" is the one
 * primary action (disabled until a key is pasted); everything else is secondary.
 */
@Composable
private fun NeedVisionCard(g: VisionGate, act: MealActions) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val a = tk.meal
    val key = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    Box(Modifier.fillMaxWidth().tokenGlass(tk, PulseShapes.l, a, glow = 0.25f).padding(PulseSpace.cardPad)) {
        Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
            Text("PHOTOS NEED A VISION MODEL", style = ty.overline.copy(color = tk.readable(a.hi)), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(g.reason ?: VisionGate.MSG_NEED_ANY, style = ty.body)
            if (g.modelId.isNotEmpty() && !g.needsKey) Text("Now: ${g.providerLabel} · ${g.modelId}", style = ty.bodyS.copy(color = tk.text.secondary), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (g.needsKey) {
                Spacer(Modifier.height(PulseSpace.x1))
                MtLabel("Google AI Studio key")
                MtInput(key.value, { key.value = it.trim().take(200) }, "Paste a key (starts with AIza)", Modifier.fillMaxWidth(), secret = false)
                // Large text: the two buttons stack (side by side "Get a free key" truncated at 360 dp × 1.3).
                val getKey = @Composable { m: Modifier -> PulseButton("Get a free key", { act.onOpenUrl(VisionGate.AI_STUDIO_URL) }, m, kind = ButtonKind.Secondary) }
                val saveKey = @Composable { m: Modifier -> PulseButton("Save key", { if (key.value.length >= 20) { act.onSaveKey(key.value); key.value = "" } }, m, a = a, enabled = key.value.length >= 20) }
                if (LocalDensity.current.fontScale >= 1.2f) Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                    saveKey(Modifier.fillMaxWidth()); getKey(Modifier.fillMaxWidth())
                } else Row(horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                    getKey(Modifier.weight(1f)); saveKey(Modifier.weight(1f))
                }
                Text("Free tier at aistudio.google.com/apikey. The same key also runs the meditation voice.", style = ty.bodyS.copy(color = tk.text.secondary), maxLines = 3)
            }
        }
    }
}

/** One square photo slot: the picked photo (× to remove, 48 dp target) or a dashed "+" target. */
@Composable
private fun PhotoSlot(p: MealPhoto?, index: Int, enabled: Boolean, modifier: Modifier, onAdd: () -> Unit, onRemove: () -> Unit) {
    val tk = PulseTheme.tokens
    val shape = PulseShapes.m
    val line = if (enabled) tk.controlLine else tk.glass.line(0.18f)
    val glyph = if (enabled) tk.text.primary else tk.text.tertiary
    Box(modifier.aspectRatio(1f).clip(shape).background(tk.glass.fill(0.06f))
        .then(if (p == null) Modifier.clickable(enabled = enabled, role = Role.Button, onClickLabel = "Add photo ${index + 1}") { onAdd() } else Modifier),
        contentAlignment = Alignment.Center) {
        if (p?.preview != null) {
            Image(p.preview, "Meal photo ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.align(Alignment.TopEnd).size(PulseSpace.touch).clickable(role = Role.Button, onClickLabel = "Remove photo ${index + 1}") { onRemove() },
                contentAlignment = Alignment.Center) {
                Box(Modifier.size(28.dp).background(tk.surface.raised.copy(alpha = 0.88f), PulseShapes.full).border(1.dp, tk.glass.line(0.2f), PulseShapes.full),
                    contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(10.dp)) {
                        drawLine(tk.text.primary, Offset.Zero, Offset(size.width, size.height), 1.6.dp.toPx(), StrokeCap.Round)
                        drawLine(tk.text.primary, Offset(size.width, 0f), Offset(0f, size.height), 1.6.dp.toPx(), StrokeCap.Round)
                    }
                }
            }
        } else {
            Canvas(Modifier.fillMaxSize()) {
                drawRoundRect(line, cornerRadius = CornerRadius(PulseShapes.mDp.toPx()),
                    style = Stroke(1.2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx()))))
                val c = center; val l = 9.dp.toPx()
                drawLine(glyph, Offset(c.x - l, c.y), Offset(c.x + l, c.y), 1.8.dp.toPx(), StrokeCap.Round)
                drawLine(glyph, Offset(c.x, c.y - l), Offset(c.x, c.y + l), 1.8.dp.toPx(), StrokeCap.Round)
            }
        }
    }
}

/** First-use privacy sheet, per provider. */
@Composable
fun MealConsentContent(providerLabel: String, onAccept: () -> Unit, onDecline: () -> Unit, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val a = tk.meal
    Box(modifier.fillMaxWidth().tokenGlass(tk, PulseShapes.xl, a, glow = 0.3f).padding(PulseSpace.x6)) {
        Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.x3)) {
            Text("BEFORE YOUR FIRST PHOTO", style = ty.overline.copy(color = tk.readable(a.hi)), maxLines = 1, softWrap = false)
            Text("Photos are sent to $providerLabel", style = ty.headline, maxLines = 2)
            val dot = ColorMath.ensureContrast(a.hi, listOf(tk.glass.surfaceUnder, tk.surface.sheet), ColorMath.AA_UI)
            listOf(
                "Pulse sends up to 3 photos to $providerLabel, the meal estimate provider, for one estimate.",
                "Location and camera details are stripped first, and photos are shrunk to 1024 px.",
                "Photos stay on this phone only until you save the meal or leave. They're never synced or backed up.",
                "Estimates are approximate. You can change everything before saving.",
            ).forEach { line ->
                Row(verticalAlignment = Alignment.Top) {
                    Box(Modifier.padding(top = 8.dp).size(6.dp).background(dot, PulseShapes.full))
                    Text(line, style = ty.body.copy(color = tk.text.secondary), modifier = Modifier.padding(start = PulseSpace.x3))
                }
            }
            Spacer(Modifier.height(PulseSpace.x1))
            PulseButton("Send photos", onAccept, Modifier.fillMaxWidth(), a = a, height = 54.dp)
            PulseButton("Not now", onDecline, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
        }
    }
}

/** Photos under a slow scanning band, an arc spinner and rotating status lines; Cancel keeps the photos. */
@Composable
private fun MealAnalysing(ui: MealFlowUi, now: Long, act: MealActions) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val a = tk.meal
    val t = fxTime()
    val lines = listOf("Finding the foods…", "Judging portions…", "Adding up calories…", "Checking macros…")
    val elapsed = ((now - ui.analysingSince).coerceAtLeast(0) / 2500).toInt()
    val ink = tk.heroInk(a); val ink2 = tk.heroInk2(a)
    MealHero(tk, Modifier.fillMaxSize(), energy = 1f) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(PulseSpace.edge), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(PulseSpace.x12 + PulseSpace.x3))
            Row(horizontalArrangement = Arrangement.spacedBy(PulseSpace.x3), modifier = Modifier.fillMaxWidth()) {
                val lead = (3 - ui.photos.size).coerceAtLeast(0)
                if (lead > 0) Spacer(Modifier.weight(lead / 2f))
                ui.photos.forEachIndexed { i, p ->
                    Box(Modifier.weight(1f).aspectRatio(0.8f).clip(PulseShapes.l).background(tk.glass.fill(0.06f)).drawWithContent {
                        drawContent()
                        val ph = ((t.value * 0.45f + i * 0.21f) % 1f)
                        val y = size.height * (ph * 1.3f - 0.15f)
                        drawRect(Brush.verticalGradient(0f to Color.Transparent, 0.5f to a.hi.copy(alpha = 0.5f), 1f to Color.Transparent, startY = y - 40.dp.toPx(), endY = y + 40.dp.toPx()))
                        drawLine(tk.glass.shine(0.85f), Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx())
                        val frame = androidx.compose.ui.graphics.Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, size.width, size.height, CornerRadius(PulseShapes.lDp.toPx()))) }
                        glowPath(frame, a.glow, 2.dp.toPx(), 6.dp.toPx(), alpha = 0.3f + 0.15f * kotlin.math.sin(t.value * 2f + i))
                    }) { p.preview?.let { Image(it, "Meal photo ${i + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } }
                }
                val empty = (3 - ui.photos.size).coerceAtLeast(0)
                if (empty > 0) Spacer(Modifier.weight(empty / 2f))
            }
            Spacer(Modifier.height(PulseSpace.x12))
            // v1.0: the status block sits on the hero's brightest band; a feathered page veil keeps it AA at every frame.
            val vInk = tk.veilInk(a, VEIL_STATUS, tk.text.primary); val vInk2 = tk.veilInk(a, VEIL_STATUS, tk.text.secondary)
            Column(Modifier.heroVeil(tk.surface.page, VEIL_STATUS).padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3),
                horizontalAlignment = Alignment.CenterHorizontally) {
                ArcSpinner(size = 32.dp, color = ColorMath.ensureContrast(a.hi, tk.veiledBand(a, VEIL_STATUS * VEIL_MARGIN), ColorMath.AA_UI), stroke = 2.5.dp)
                Spacer(Modifier.height(PulseSpace.x4))
                Text("Estimating your ${LogText.mealType(ui.mealType).lowercase()}", style = ty.headline.copy(color = vInk), maxLines = 2, textAlign = TextAlign.Center)
                Text(lines[elapsed % lines.size], style = ty.body.copy(color = vInk2), modifier = Modifier.padding(top = PulseSpace.x2), maxLines = 1)
                Text("${ui.gate.providerLabel} · ${ui.gate.modelId}", style = ty.bodyS.copy(color = vInk2), modifier = Modifier.padding(top = PulseSpace.x1), maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.weight(1f))
            PulseButton("Cancel", act.onCancel, Modifier.widthIn(min = 200.dp), kind = ButtonKind.Secondary)
            Text("Cancel keeps your photos until you save or leave.", style = ty.bodyS.copy(color = ink2), textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = PulseSpace.x3, bottom = PulseSpace.x2))
        }
    }
}

/** Editable review of an AI estimate or a typed meal. Totals are always the sum of the items. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MealReview(d: MealDraft, ts: Long, now: Long, saving: Boolean, act: MealActions, modifier: Modifier = Modifier, scroll: ScrollState = rememberScrollState()) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val a = tk.meal
    val tot = d.totals
    Column(modifier.fillMaxSize().background(tk.surface.page).verticalScroll(scroll).imePadding()) {
        MealHero(tk, Modifier.fillMaxWidth(), energy = 0.55f) {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = PulseSpace.edge).padding(top = PulseSpace.x2, bottom = PulseSpace.x6)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MtBackPill(if (d.recordId != null) "Meals" else "Back", onClick = act.onBack)
                    Spacer(Modifier.weight(1f))
                    MtSourceChip(if (d.fromAi) "AI estimate" + (d.confidenceWord?.let { " · $it confidence" } ?: "") else "Manual", if (d.fromAi) a.hi else null)
                }
                Spacer(Modifier.height(PulseSpace.x6))
                Text(((if (d.recordId != null) "Edit " else "") + LogText.mealType(d.mealType)).uppercase(), style = ty.overline.copy(color = tk.heroInk2(a)), maxLines = 1, softWrap = false)
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(LogFmt.num(tot.kcal ?: 0.0), style = ty.display.copy(color = tk.heroInk(a)), maxLines = 1)
                    Text(" kcal", style = ty.title.copy(color = tk.heroInk2(a), fontWeight = FontWeight.Normal), modifier = Modifier.padding(bottom = PulseSpace.x3))
                }
                Spacer(Modifier.height(PulseSpace.x1))
                MacroBar(tot.proteinG, tot.carbsG, tot.fatG)
                Row(Modifier.padding(top = PulseSpace.x3), horizontalArrangement = Arrangement.spacedBy(PulseSpace.x4)) {
                    MtStat("Protein", LogFmt.num(tot.proteinG), "g", tk.chart.protein)
                    MtStat("Carbs", LogFmt.num(tot.carbsG), "g", tk.chart.carbs)
                    MtStat("Fat", LogFmt.num(tot.fatG), "g", tk.chart.fat)
                    tot.fiberG?.let { MtStat("Fibre", LogFmt.num(it), "g", null) }
                }
            }
        }
        Column(Modifier.padding(horizontal = PulseSpace.edge).navigationBarsPadding().padding(bottom = PulseSpace.x12), verticalArrangement = Arrangement.spacedBy(PulseSpace.cardGap)) {
            if (d.fromAi && d.recordId == null) {
                val note = listOfNotNull(
                    if (d.partial) "The reply was cut short, so some items may be missing." else null,
                    d.aiNotes?.takeIf { it.isNotBlank() },
                ).joinToString(" ")
                Text("Check the foods and portions. Estimates are approximate." + if (note.isNotEmpty()) " $note" else "",
                    style = ty.bodyS.copy(color = if (d.partial) tk.readable(tk.status.warn) else tk.text.secondary))
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(PulseSpace.chipGap), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                MEAL_TYPES.forEach { t -> MtChip(LogText.mealType(t), d.mealType == t, a) { act.onDraft(d.type(t)) } }
            }
            Row(Modifier.padding(top = PulseSpace.x3), verticalAlignment = Alignment.CenterVertically) {
                MtLabel("Foods", Modifier.weight(1f))
                Text(d.items.count { !it.isBlank }.let { if (it == 1) "1 item" else "$it items" }, style = ty.bodyS.copy(color = tk.text.secondary), maxLines = 1)
            }
            d.items.forEachIndexed { i, it -> ItemCard(it, Modifier.staggerIn(i, "items"), { n -> act.onDraft(d.update(n)) }) { act.onDraft(d.remove(it.key)) } }
            PulseButton("Add food", { act.onDraft(d.add()) }, Modifier.fillMaxWidth(), kind = ButtonKind.Secondary)
            MtInput(d.notes, { act.onDraft(d.copy(notes = it.take(500))) }, "Note (optional)", Modifier.fillMaxWidth())
            MtWhenRow(ts, now) { act.onTs(minOf(it, now)) }
            Row(Modifier.padding(top = PulseSpace.x3), horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2), verticalAlignment = Alignment.CenterVertically) {
                act.onDelete?.let { del -> PulseButton("Delete", del, kind = ButtonKind.Destructive, height = 54.dp) }
                PulseButton(if (saving) "Saving…" else "Save meal", act.onSave, Modifier.weight(1f), a = a, enabled = d.canSave && !saving, height = 54.dp)
            }
        }
    }
}

/** Protein / carbs / fat as one segmented capsule, by calories (4 / 4 / 9 kcal per g), in the chart macro colours. */
@Composable
private fun MacroBar(p: Double?, c: Double?, f: Double?) {
    val tk = PulseTheme.tokens
    val kp = (p ?: 0.0) * 4; val kc = (c ?: 0.0) * 4; val kf = (f ?: 0.0) * 9
    val sum = kp + kc + kf
    Canvas(Modifier.fillMaxWidth().height(10.dp).semantics { contentDescription = "Calories by macro" }) {
        val r = CornerRadius(size.height / 2)
        drawRoundRect(tk.glass.fill(0.12f), cornerRadius = r)
        if (sum <= 0) return@Canvas
        var x = 0f
        listOf(kp to tk.chart.protein, kc to tk.chart.carbs, kf to tk.chart.fat).forEach { (k, col) ->
            val w = (size.width * (k / sum)).toFloat()
            if (w > 0f) {
                drawRoundRect(col, Offset(x, 0f), Size((w - 2.dp.toPx()).coerceAtLeast(1f), size.height), r)
                x += w
            }
        }
    }
}

@Composable
private fun ItemCard(it: DraftItem, modifier: Modifier, onChange: (DraftItem) -> Unit, onRemove: () -> Unit) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    Box(modifier.fillMaxWidth().tokenGlass(tk, PulseShapes.l, null, glow = 0f).padding(PulseSpace.x3)) {
        Column(verticalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PulseSpace.x1)) {
                MtInput(it.name, { n -> onChange(it.copy(name = n.take(80))) }, "Food", Modifier.weight(1f), style = ty.title)
                Box(Modifier.size(PulseSpace.touch).clickable(role = Role.Button, onClickLabel = "Remove ${it.name.ifBlank { "food" }}") { onRemove() }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(32.dp).background(tk.glass.fill(0.07f), PulseShapes.full), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.size(10.dp)) {
                            drawLine(tk.text.secondary, Offset.Zero, Offset(size.width, size.height), 1.6.dp.toPx(), StrokeCap.Round)
                            drawLine(tk.text.secondary, Offset(size.width, 0f), Offset(0f, size.height), 1.6.dp.toPx(), StrokeCap.Round)
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
                MtInput(it.portion.orEmpty(), { s -> onChange(it.copy(portion = s.take(40))) }, "Portion", Modifier.weight(1f), style = ty.bodyS.copy(fontSize = 14.sp, color = tk.text.primary))
                it.confidence?.let { c -> com.deb.pulse.coach.Vision.confidenceWord(c)?.let { w ->
                    Text(w, style = ty.bodyS.copy(color = if (c < 0.45) tk.readable(tk.status.warn) else tk.text.secondary), maxLines = 1, softWrap = false)
                } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2), verticalAlignment = Alignment.CenterVertically) {
                NumCell("kcal", it.kcal, false, Modifier.weight(1.2f)) { v -> onChange(it.copy(kcal = v)) }
                NumCell("Protein", it.proteinG, true, Modifier.weight(1f)) { v -> onChange(it.copy(proteinG = v)) }
                NumCell("Carbs", it.carbsG, true, Modifier.weight(1f)) { v -> onChange(it.copy(carbsG = v)) }
                NumCell("Fat", it.fatG, true, Modifier.weight(1f)) { v -> onChange(it.copy(fatG = v)) }
            }
        }
    }
}

@Composable
private fun NumCell(label: String, v: Double?, decimals: Boolean, modifier: Modifier, onValue: (Double?) -> Unit) {
    val ty = PulseTheme.type
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(PulseSpace.x1)) {
        Text(label, style = ty.bodyS.copy(color = PulseTheme.tokens.text.secondary), maxLines = 1, softWrap = false)
        MtNumField(v?.let { if (decimals) Math.round(it * 10) / 10.0 else Math.round(it).toDouble() }, onValue, decimals, label, Modifier.fillMaxWidth())
    }
}

// ------------------------------------------------------------------------------------------------ token shims
// Private stand-ins for primitives that are not on tokens yet (fx GlassChip / BackPill / SourceChip, train
// TextInput / NumField, LogKit WhenRow / MiniStat). They draw the same recipes as ui/theme (Components, ThemeKit):
// glass fill + hairline, readable accents, ≥ 48 dp touch, sentence case. Swap for the shared versions once
// v10b-foundation lands them; LogSettings uses MtChip too.

/** Small label above a control: 12 sp Medium, secondary, sentence case. */
@Composable
internal fun MtLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, style = PulseTheme.type.labelM.copy(color = PulseTheme.tokens.text.secondary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, modifier = modifier)
}

/** Selectable capsule (meal type, units, provider): 40 dp visual inside a 48 dp target. */
@Composable
internal fun MtChip(text: String, selected: Boolean, a: Atmos, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val shape = PulseShapes.full
    // v1.0.1: light themes get a solid selected fill (the 22 % tint was invisible on Barbie) with AA ink on it
    val solid = if (selected && !tk.dark) tk.readable((tk.look.accent ?: a).glow, ColorMath.AA_UI) else null
    val bg = solid ?: if (selected) a.mid.copy(alpha = if (tk.dark) 0.28f else 0.22f) else tk.glass.fill(0.06f)
    val line = solid ?: if (selected) ColorMath.ensureContrast(a.hi, listOf(tk.surface.page, tk.glass.surfaceUnder), ColorMath.AA_UI) else tk.glass.line(0.22f)
    Box(Modifier.heightIn(min = PulseSpace.touch).semantics { role = Role.RadioButton }.clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        val skin = tk.look.skin
        val face = if (skin != null) Modifier.drawBehind { with(skin) { if (!pill(if (selected) 1f else 0f, true, line)) drawRect(bg) } }
            else Modifier.clip(shape).background(bg).border(1.dp, line, shape)
        Box(Modifier.height(40.dp).then(face).padding(horizontal = PulseSpace.x4), contentAlignment = Alignment.Center) {
            Text(text, style = PulseTheme.type.labelL.copy(color = solid?.let { tk.inkOn(it) } ?: tk.text.primary, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium),
                maxLines = 1, softWrap = false)
        }
    }
}

/** Back capsule with a chevron and the destination's name. */
@Composable
private fun MtBackPill(text: String, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val shape = PulseShapes.full
    Box(Modifier.heightIn(min = PulseSpace.touch).clickable(role = Role.Button, onClickLabel = "Back to $text", onClick = onClick), contentAlignment = Alignment.CenterStart) {
        val skin = tk.look.skin
        val face = if (skin != null) Modifier.drawBehind { with(skin) { if (!pill(0f, true, tk.text.primary)) drawRect(tk.glass.fill(0.10f)) } }
            else Modifier.clip(shape).background(tk.glass.fill(0.10f)).border(1.dp, tk.glass.line(0.2f), shape)
        Row(Modifier.height(36.dp).then(face).padding(start = PulseSpace.x3, end = PulseSpace.x4),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PulseSpace.x1)) {
            Canvas(Modifier.size(12.dp)) {
                val w = 1.8.dp.toPx(); val c = tk.text.primary
                drawLine(c, Offset(size.width * 0.68f, size.height * 0.12f), Offset(size.width * 0.28f, size.height * 0.5f), w, StrokeCap.Round)
                drawLine(c, Offset(size.width * 0.28f, size.height * 0.5f), Offset(size.width * 0.68f, size.height * 0.88f), w, StrokeCap.Round)
            }
            Text(text, style = PulseTheme.type.labelL.copy(color = tk.text.primary), maxLines = 1, softWrap = false)
        }
    }
}

/** Where the entry came from ("AI estimate · medium confidence", "Manual"): glass capsule, 12 sp, optional accent dot. */
@Composable
private fun MtSourceChip(text: String, dot: Color?) {
    val tk = PulseTheme.tokens
    val shape = PulseShapes.full
    Row(Modifier.height(28.dp).clip(shape).background(tk.glass.fill(0.10f)).border(1.dp, tk.glass.line(0.18f), shape).padding(horizontal = PulseSpace.x3),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (dot != null) Box(Modifier.size(6.dp).background(ColorMath.ensureContrast(dot, tk.surface.page, ColorMath.AA_UI), PulseShapes.full))
        Text(text, style = PulseTheme.type.bodyS.copy(color = tk.text.primary), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

/** Glass text field (12 dp radius, ≥ 48 dp tall). */
@Composable
private fun MtInput(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, style: TextStyle? = null, secret: Boolean = false) {
    val tk = PulseTheme.tokens
    val st = (style ?: PulseTheme.type.body).copy(color = tk.text.primary)
    val shape = PulseShapes.s
    Box(modifier.heightIn(min = PulseSpace.touch).clip(shape).background(tk.glass.fill(0.06f)).border(1.dp, tk.glass.line(0.16f), shape)
        .padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3), contentAlignment = Alignment.CenterStart) {
        if (value.isEmpty()) Text(placeholder, style = st.copy(color = tk.text.secondary), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicTextField(value, onChange, singleLine = true, textStyle = st, cursorBrush = SolidColor(tk.readable(tk.meal.hi, ColorMath.AA_UI)),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = if (secret) false else null),
            modifier = Modifier.fillMaxWidth())
    }
}

/** Numeric cell: keeps its own text while typing ("72." stays "72."), resyncs when the value changes from outside. */
@Composable
private fun MtNumField(value: Double?, onValue: (Double?) -> Unit, decimals: Boolean, label: String, modifier: Modifier) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    fun fmt(v: Double?) = when { v == null -> ""; decimals -> com.deb.pulse.train.TrainMath.kg(v); else -> v.toLong().toString() }
    fun parse(s: String): Double? = s.replace(',', '.').toDoubleOrNull()
    var text by remember { mutableStateOf(fmt(value)) }
    LaunchedEffect(value) { if (parse(text) != value) text = fmt(value) }
    val st = ty.mid.copy(color = tk.text.primary, textAlign = TextAlign.Center, fontSize = 17.sp)
    Box(modifier.heightIn(min = 44.dp).clip(PulseShapes.s).background(tk.glass.fill(0.07f)).semantics { contentDescription = label },
        contentAlignment = Alignment.Center) {
        if (text.isEmpty()) Text("—", style = st.copy(color = tk.text.secondary))
        BasicTextField(text, { t ->
            val clean = t.filter { it.isDigit() || (decimals && (it == '.' || it == ',')) }.take(7)
            text = clean; onValue(parse(clean))
        }, singleLine = true, textStyle = st, cursorBrush = SolidColor(tk.readable(tk.meal.hi, ColorMath.AA_UI)),
            keyboardOptions = KeyboardOptions(keyboardType = if (decimals) KeyboardType.Decimal else KeyboardType.Number, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().padding(horizontal = PulseSpace.x1))
    }
}

/** Macro summary under the hero numeral: 12 sp label, value in its chart colour (lifted to AA), lowercase unit. */
@Composable
private fun MtStat(label: String, value: String, unit: String, color: Color?) {
    val tk = PulseTheme.tokens
    val ty = PulseTheme.type
    val a = tk.meal
    val valueInk = if (color == null) tk.heroInk(a) else ColorMath.ensureContrast(color, listOf(a.deep, tk.atmos.sky.meal, tk.surface.page), ColorMath.AA_TEXT)
    Column {
        Text(label, style = ty.bodyS.copy(color = tk.heroInk2(a)), maxLines = 1, softWrap = false)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = ty.mid.copy(color = valueInk), maxLines = 1, softWrap = false)
            Text(" $unit", style = ty.unit.copy(color = tk.heroInk2(a)), maxLines = 1, softWrap = false, modifier = Modifier.padding(bottom = 2.dp))
        }
    }
}

/** "When" row: the entry time with quick nudges (−1 h, −15 min, Now); pills drop to their own row when narrow. */
@Composable
private fun MtWhenRow(ts: Long, now: Long, onTs: (Long) -> Unit) {
    val ty = PulseTheme.type
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        val stacked = LocalDensity.current.fontScale >= 1.2f || maxWidth < 340.dp
        val label: @Composable (Modifier) -> Unit = { m ->
            Column(m) {
                MtLabel("When")
                Text(LogFmt.whenText(ts, now), style = ty.title, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
        val pills: @Composable (Modifier) -> Unit = { m ->
            PulseButton("−1 h", { onTs(ts - 3_600_000L) }, m, kind = ButtonKind.Secondary, height = 36.dp)
            PulseButton("−15 min", { onTs(ts - 15 * 60_000L) }, m, kind = ButtonKind.Secondary, height = 36.dp)
            PulseButton("Now", { onTs(now) }, m, kind = ButtonKind.Secondary, height = 36.dp, enabled = kotlin.math.abs(now - ts) >= 60_000)
        }
        if (stacked) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(PulseSpace.x1)) {
            label(Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) { pills(Modifier.weight(1f)) }
        } else Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(PulseSpace.x2)) {
            label(Modifier.weight(1f))
            pills(Modifier)
        }
    }
}
