package com.deb.pulse.ui.theme

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.fx.ArcSpinner
import com.deb.pulse.ui.fx.Capsule
import com.deb.pulse.ui.fx.SquircleShape
import kotlinx.coroutines.launch

/**
 * v1.0 theme picker for Settings (the integrator places it; it scrolls with its parent, so it is a plain Column):
 * a 2-column grid of preset cards, each a live mini-preview drawn with that theme's own tokens, then the saved
 * custom theme (if any) and "From image". Picking a photo extracts its palette locally and opens an inline editor
 * (preview, accent choice among the image's colours, Auto / Dark / Light base, contrast badge, Apply / Discard).
 * A custom theme can be reset to the preset that was active before it. Every change animates (PulseTheme).
 *
 * [pickImage] is for tests / renders: when set it replaces the system Photo Picker and returns seeds directly.
 */
@Composable
fun ThemePicker(modifier: Modifier = Modifier, pickImage: (() -> CustomTheme?)? = null) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val config = ThemeController.config
    var pending by remember { mutableStateOf<CustomTheme?>(null) }
    var pendingThumb by remember { mutableStateOf<ImageBitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var savedThumb by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(config.imageRef) { savedThumb = ImagePalette.loadThumb(ctx, config.imageRef)?.asImageBitmap() }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; error = null
        scope.launch {
            ImagePalette.extract(ctx, uri).onSuccess { ex ->
                ImagePalette.savePending(ctx, ex.thumbnail)
                pendingThumb = ex.thumbnail.asImageBitmap()
                pending = CustomTheme(ex.seeds)
            }.onFailure { error = "Couldn't read that image. Try another photo." }
            busy = false
        }
    }
    fun startPick() {
        if (pickImage != null) { pending = pickImage(); return }
        runCatching { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            .onFailure { error = "No photo picker on this device." }
    }

    // v1.1 (shell): every theme change crossfades the whole window (no mid-blend flash); tiles stagger in.
    val activity = ctx as? android.app.Activity
    val reduce = com.deb.pulse.ui.LocalReduceMotion.current
    fun switch(change: () -> Unit) = ThemeCrossfade.run(activity, reduce, change)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val cards = Presets.all
        var idx = 0
        cards.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { t ->
                    val sel = config.presetId == t.id
                    ThemeCard(t, selected = sel, modifier = Modifier.weight(1f).staggerReveal(idx++)) { if (!sel) switch { ThemeController.select(t.id) } }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val saved = config.custom
            if (saved != null) {
                val st = remember(saved) { ImageTheme.build(saved) }
                val sel = config.presetId == Presets.CUSTOM
                ThemeCard(st, selected = sel, modifier = Modifier.weight(1f).staggerReveal(idx++), thumb = savedThumb, label = "My image") {
                    if (!sel) switch { ThemeController.selectCustom() }
                }
            }
            // v1.0 wave B: alone (no saved custom theme) it spans the row as a short banner instead of a lone half tile
            FromImageCard(busy, Modifier.weight(1f).staggerReveal(idx++), wide = saved == null) { startPick() }
        }
        error?.let { Text(it, style = type.small.copy(color = tk.readable(tk.status.error)), modifier = Modifier.padding(horizontal = 4.dp)) }
        AnimatedVisibility(pending != null, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            pending?.let { p ->
                CustomEditor(p, pendingThumb, onChange = { pending = it },
                    onApply = {
                        val chosen = p
                        scope.launch {
                            val ref = ImagePalette.commitPending(ctx)
                            switch { ThemeController.applyCustom(chosen, ref ?: config.imageRef) }
                            pending = null; pendingThumb = null
                        }
                    },
                    onDiscard = { scope.launch { ImagePalette.discardPending(ctx) }; pending = null; pendingThumb = null })
            }
        }
        if (config.presetId == Presets.CUSTOM) {
            val base = Presets.byId(config.basePresetId) ?: Presets.PulseDefault
            Text("Reset to ${base.name}", style = type.body.copy(color = tk.readable(tk.brand.glow), fontWeight = FontWeight.Medium),
                modifier = Modifier.clip(Capsule).clickable { switch { ThemeController.resetToPreset() } }.padding(horizontal = 6.dp, vertical = 10.dp)
                    .semantics { role = Role.Button })
        }
    }
}

/** One theme card: live mini-preview in the theme's own tokens, name and Dark / Light, selection ring + check. */
@Composable
fun ThemeCard(theme: PulseTokens, selected: Boolean, modifier: Modifier = Modifier, thumb: ImageBitmap? = null, label: String = theme.name, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val ring = tk.readable(tk.brand.glow, ColorMath.AA_UI)
    val shape = SquircleShape(18.dp)
    Column(
        modifier.clip(SquircleShape(20.dp)).clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
            .semantics(mergeDescendants = true) { role = Role.RadioButton; this.selected = selected; contentDescription = "$label theme" },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.82f)
            .then(if (selected) Modifier.border(2.dp, ring, SquircleShape(20.dp)).padding(4.dp) else Modifier.padding(4.dp))) {
            MiniPreview(theme, Modifier.fillMaxSize().clip(shape))
            if (thumb != null) Image(thumb, null, Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp).clip(CircleShape)
                .border(1.5.dp, theme.text.primary.copy(alpha = 0.6f), CircleShape), contentScale = ContentScale.Crop)
            if (selected) Box(Modifier.align(Alignment.BottomEnd).padding(8.dp).size(22.dp).background(ring, CircleShape), contentAlignment = Alignment.Center) {
                val ink = tk.inkOn(ring)
                Canvas(Modifier.size(12.dp)) {
                    val w = size.width
                    drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(w * 0.12f, w * 0.52f); lineTo(w * 0.40f, w * 0.80f); lineTo(w * 0.90f, w * 0.22f) },
                        ink, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                }
            }
        }
        Column(Modifier.padding(horizontal = 6.dp).padding(bottom = 4.dp)) {
            Text(label, style = type.title, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(if (theme.dark) "Dark" else "Light", style = type.small, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun FromImageCard(busy: Boolean, modifier: Modifier, wide: Boolean = false, onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    Column(modifier.clip(SquircleShape(20.dp)).clickable(remember { MutableInteractionSource() }, indication = null, enabled = !busy, onClick = onClick)
        .semantics(mergeDescendants = true) { role = Role.Button; contentDescription = "Create a theme from an image" },
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(if (wide) 3.4f else 0.82f).padding(4.dp).clip(SquircleShape(18.dp)).background(tk.glass.fill(0.05f))
            .drawBehind {
                val st = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx())))
                drawRoundRect(tk.glass.line(0.35f), cornerRadius = CornerRadius(26.dp.toPx()), style = st)
            }, contentAlignment = Alignment.Center) {
            if (busy) ArcSpinner(color = tk.text.primary, size = 28.dp)
            else Canvas(Modifier.size(44.dp)) {
                // picture glyph: frame, sun, mountains, and a palette dot row
                val w = size.width; val c = tk.text.secondary
                drawRoundRect(c, Offset(w * 0.08f, w * 0.14f), Size(w * 0.84f, w * 0.66f), CornerRadius(w * 0.12f), style = Stroke(1.6.dp.toPx()))
                drawCircle(c, w * 0.07f, Offset(w * 0.66f, w * 0.34f))
                drawPath(androidx.compose.ui.graphics.Path().apply { moveTo(w * 0.16f, w * 0.70f); lineTo(w * 0.40f, w * 0.44f); lineTo(w * 0.56f, w * 0.60f)
                    lineTo(w * 0.66f, w * 0.52f); lineTo(w * 0.84f, w * 0.70f) }, c, style = Stroke(1.6.dp.toPx(), cap = StrokeCap.Round))
                listOf(tk.brand.glow, tk.metric.recovery, tk.metric.sleep).forEachIndexed { i, d -> drawCircle(d, w * 0.06f, Offset(w * (0.36f + i * 0.14f), w * 0.94f)) }
            }
        }
        Column(Modifier.padding(horizontal = 6.dp).padding(bottom = 4.dp)) {
            Text("From image", style = type.title, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Text(if (busy) "Reading colours…" else "Pick a photo", style = type.small, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Preview + tweaks for an extracted image theme, before it is applied. */
@Composable
fun CustomEditor(ct: CustomTheme, thumb: ImageBitmap?, onChange: (CustomTheme) -> Unit, onApply: () -> Unit, onDiscard: () -> Unit, modifier: Modifier = Modifier) {
    val tk = PulseTheme.tokens
    val type = PulseTheme.type
    val derived = remember(ct) { ImageTheme.build(ct) }
    val choices = remember(ct.seeds) { ImageTheme.accentChoices(ct.seeds) }
    val active = ImageTheme.accentIndex(ct)
    val worst = remember(derived) { ContrastAudit.worstText(derived) }
    val pass = remember(derived) { ContrastAudit.failures(derived).isEmpty() }
    TokenGlassBox(tk, modifier.fillMaxWidth(), a = derived.brand, glow = 0.25f, shape = SquircleShape(26.dp), padding = 16.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Your image theme", style = type.title, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                if (thumb != null) Image(thumb, "Picked photo", Modifier.size(36.dp).clip(SquircleShape(10.dp)), contentScale = ContentScale.Crop)
            }
            MiniPreview(derived, Modifier.fillMaxWidth().height(210.dp).clip(SquircleShape(20.dp)), detailed = true)
            Text("ACCENT", style = type.label)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                choices.forEach { i ->
                    val c = ct.seeds[i].color
                    val sel = i == active
                    Box(Modifier.size(34.dp).then(if (sel) Modifier.border(2.dp, tk.text.primary, CircleShape) else Modifier).padding(4.dp)
                        .background(c, CircleShape).border(1.dp, tk.glass.line(0.25f), CircleShape).clip(CircleShape)
                        .clickable { onChange(ct.copy(accentIndex = i)) }
                        .semantics { role = Role.RadioButton; selected = sel; contentDescription = "Accent ${ColorMath.hex(c)}" })
                }
            }
            Text("BASE", style = type.label)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ImageMode.AUTO to "Auto", ImageMode.DARK to "Dark", ImageMode.LIGHT to "Light").forEach { (m, l) ->
                    val sel = ct.mode == m
                    Box(Modifier.heightIn(min = 36.dp).clip(Capsule)
                        .background(if (sel) tk.text.primary else tk.glass.fill(0.07f))
                        .border(1.dp, if (sel) Color.Transparent else tk.glass.line(0.18f), Capsule)
                        .clickable { onChange(ct.copy(mode = m)) }
                        .semantics { role = Role.RadioButton; selected = sel }
                        .padding(horizontal = 16.dp, vertical = 9.dp), contentAlignment = Alignment.Center) {
                        Text(l, style = type.body.copy(color = if (sel) tk.inkOn(tk.text.primary) else tk.text.primary, fontWeight = FontWeight.Medium, fontSize = 13.5.sp), maxLines = 1, softWrap = false)
                    }
                }
            }
            Text("Text contrast ${"%.1f".format(worst)}:1 · ${if (pass) "meets WCAG AA" else "adjusted"}",
                style = type.small, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).height(48.dp).clip(Capsule)
                    .background(derived.brand.glow)
                    .clickable(onClick = onApply).semantics { role = Role.Button }, contentAlignment = Alignment.Center) {
                    Text("Apply theme", style = type.body.copy(color = derived.inkOn(derived.brand.glow), fontWeight = FontWeight.SemiBold), maxLines = 1, softWrap = false)
                }
                Box(Modifier.height(48.dp).clip(Capsule).border(1.dp, tk.glass.line(0.22f), Capsule).clickable(onClick = onDiscard)
                    .semantics { role = Role.Button }.padding(horizontal = 20.dp), contentAlignment = Alignment.Center) {
                    Text("Discard", style = type.body.copy(fontWeight = FontWeight.Medium), maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/**
 * A small live picture of a theme in its own tokens: page, atmospheric hero with a light numeral, two glass tiles
 * with metric glows and a bar, and the dock. [detailed] adds a third tile row (the custom editor's larger preview).
 */
@Composable
fun MiniPreview(t: PulseTokens, modifier: Modifier = Modifier, detailed: Boolean = false) {
    val type = remember(t) { com.deb.pulse.ui.PulseType.of(t) }
    Box(modifier.background(t.surface.page)) {
        Column(Modifier.fillMaxSize()) {
            TokenHero(t, t.brand, Modifier.fillMaxWidth().weight(if (detailed) 0.9f else 1f), sky = t.atmos.sky.recovery, fadeTo = 1f) {
                Column(Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 6.dp)) {
                    Text("RECOVERY", style = type.label.copy(fontSize = 6.5.sp, color = t.text.primary.copy(alpha = 0.8f)), maxLines = 1, softWrap = false)
                    Text("82", style = type.hero.copy(fontSize = 26.sp, lineHeight = 28.sp, letterSpacing = (-0.8).sp), maxLines = 1, softWrap = false)
                }
            }
            Column(Modifier.fillMaxWidth().weight(if (detailed) 1.1f else 1f).padding(horizontal = 7.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                    MiniTile(t, type, t.atmos.strain, "Strain", "12.4", t.metric.strain, 0.62f, Modifier.weight(1f))
                    MiniTile(t, type, t.atmos.sleep, "Sleep", "7h48", t.metric.sleep, 0.84f, Modifier.weight(1f))
                }
                if (detailed) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                    MiniTile(t, type, t.atmos.rest, "Water", "1.4 L", t.metric.water, 0.56f, Modifier.weight(1f))
                    MiniTile(t, type, t.atmos.heart, "Heart", "58", t.metric.hr, 0.4f, Modifier.weight(1f))
                }
                // dock
                Box(Modifier.fillMaxWidth().height(if (detailed) 22.dp else 16.dp).padding(horizontal = 12.dp)
                    .clip(Capsule).background(t.dock.fill).border(0.8.dp, t.dock.borderTop, Capsule).drawBehind {
                        val n = 4; val step = size.width / n
                        for (i in 0 until n) {
                            val cx = step * (i + 0.5f)
                            if (i == 0) drawRoundRect(t.brand.glow.copy(alpha = 0.45f), Offset(cx - step * 0.36f, size.height * 0.16f), Size(step * 0.72f, size.height * 0.68f), CornerRadius(size.height))
                            drawCircle(if (i == 0) t.dock.iconActive else t.dock.iconIdle, size.height * 0.14f, Offset(cx, size.height / 2))
                        }
                    })
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun MiniTile(t: PulseTokens, type: com.deb.pulse.ui.PulseType, a: com.deb.pulse.ui.fx.Atmos, label: String, value: String, accent: Color, f: Float, modifier: Modifier) {
    Box(modifier.fillMaxSize().tokenGlass(t, SquircleShape(11.dp), a, glow = 0.5f).padding(horizontal = 7.dp, vertical = 5.dp)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = type.small.copy(fontSize = 7.sp, lineHeight = 8.sp), maxLines = 1, softWrap = false)
            Text(value, style = type.mid.copy(fontSize = 11.sp, letterSpacing = 0.sp), maxLines = 1, softWrap = false)
            Box(Modifier.fillMaxWidth().height(3.dp).drawBehind { drawTokenMeter(t, f, listOf(accent.copy(alpha = 0.7f), accent)) })
        }
    }
}
