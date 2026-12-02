package com.deb.pulse.ui.live

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cameraswitch
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.deb.pulse.live.CameraStream
import com.deb.pulse.live.LiveViewModel
import com.deb.pulse.live.SessionState
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.PulseTheme
import com.deb.pulse.ui.theme.PulseShapes
import com.deb.pulse.ui.theme.PulseSpace

private val CircleButton = 56.dp
private val EndWidth = 88.dp



/**
 * Pulse Live, full-bleed: the camera fills the screen, a glow rises from the bottom, captions sit above a
 * four-button bar (mic, pause, end, flip). Colours and type come from the active Pulse theme.
 */
@Composable
fun LiveScreen(
    onOpenSetup: () -> Unit,
    onLeave: () -> Unit,
    contextProvider: (suspend () -> com.deb.pulse.live.LiveContext.LiveUserData)? = null,
) {
    val vm: LiveViewModel = viewModel()
    val tk = PulseTheme.tokens
    val accent = tk.active(null)
    val reduce = LocalReduceMotion.current

    val state by vm.state.collectAsStateWithLifecycle()
    val caps by vm.captions.collectAsStateWithLifecycle()
    val toast by vm.toast.collectAsStateWithLifecycle()
    val view = LocalView.current
    val ctx = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = ctx as? Activity

    var muted by remember { mutableStateOf(false) }
    var front by remember { mutableStateOf(false) }
    var camGranted by remember { mutableStateOf(cameraPermissionGranted(ctx)) }

    val previewView = remember {
        PreviewView(ctx).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val camera = remember { CameraStream(ctx, lifecycleOwner, previewView) { vm.sendVideo(it) } }

    fun micGranted() = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    val perms = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        val mic = res[Manifest.permission.RECORD_AUDIO] ?: micGranted()
        camGranted = res[Manifest.permission.CAMERA] ?: cameraPermissionGranted(ctx)
        vm.onPermissionResult(mic)
    }

    fun requestMissing() {
        val missing = listOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA).filter {
            ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) perms.launch(missing.toTypedArray())
    }

    fun allowMic() {
        if (micGranted()) vm.onPermissionResult(true) else requestMissing()
    }

    val latestContextProvider by androidx.compose.runtime.rememberUpdatedState(contextProvider)

    BackHandler { vm.end(); onLeave() }
    LaunchedEffect(Unit) {
        requestMissing()
        vm.beginSession { latestContextProvider?.invoke() ?: com.deb.pulse.live.LiveContext.LiveUserData() }
    }
    DisposableEffect(Unit) { onDispose { if (activity?.isChangingConfigurations != true) vm.end() } }
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_STOP ->
                    if (vm.isActive && activity?.isChangingConfigurations != true) vm.end()
                Lifecycle.Event.ON_RESUME -> {
                    camGranted = cameraPermissionGranted(ctx)
                    if (micGranted() && vm.state.value.state is SessionState.NeedsPermission) vm.onPermissionResult(true)
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(camGranted, front, vm.isActive) {
        if (camGranted && vm.isActive) camera.bind(front) else camera.unbind()
    }
    DisposableEffect(Unit) { onDispose { camera.close() } }

    val st = state.state
    val paused = st is SessionState.Paused
    val live = st is SessionState.Idle || st is SessionState.Listening || st is SessionState.Speaking ||
        paused || st is SessionState.Connecting || st is SessionState.SettingUp ||
        st is SessionState.Ready || st is SessionState.Reconnecting
    val showCamera = camGranted && vm.isActive

    Box(Modifier.fillMaxSize().background(tk.surface.page)) {
        AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
        if (!showCamera) OffStage(camGranted = camGranted, accent = accent.mid, reduce = reduce, onAllow = { requestMissing() })

        RisingGlow(
            modifier = Modifier.align(Alignment.BottomCenter),
            accent = accent.mid,
            glow = accent.glow,
            reduce = reduce
        )

        androidx.compose.animation.AnimatedVisibility(
            visible = live,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = if (reduce) EnterTransition.None else fadeIn() + slideInVertically(initialOffsetY = { it / 4 }),
            exit = if (reduce) ExitTransition.None else fadeOut() + slideOutVertically(targetOffsetY = { it / 4 })
        ) {
            Column(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = PulseSpace.x6),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = toast != null,
                    enter = fadeIn() + slideInVertically(initialOffsetY = { it / 2 }),
                    exit = fadeOut()
                ) {
                    toast?.let { t -> LogToastCard(summary = t.summary, onUndo = { vm.undoLastLog() }) }
                }
                Spacer(Modifier.height(PulseSpace.x3))
                Captions(user = caps.user, pulse = caps.pulse, state = st, reduce = reduce)
                Spacer(Modifier.height(PulseSpace.x6))
                ControlBar(
                    muted = muted,
                    paused = paused,
                    camGranted = camGranted,
                    onMute = { muted = !muted; vm.setMuted(muted) },
                    onPause = { if (paused) vm.resume() else vm.pause() },
                    onEnd = { vm.end(); onLeave() },
                    onFlip = { front = !front }
                )
            }
        }

        when (st) {
            is SessionState.NeedsKey -> StateOverlay(
                title = "Google AI Studio key needed",
                body = "Live talks to Gemini with your own free Google AI Studio key.",
                primary = "Set up key" to onOpenSetup,
                secondary = "Back" to onLeave
            )
            is SessionState.NeedsPermission -> StateOverlay(
                title = "Microphone needed",
                body = "Let Pulse use the mic so it can hear you. Live stays on the phone.",
                primary = "Allow microphone" to { allowMic() },
                secondary = "Back" to onLeave
            )
            is SessionState.Failed -> StateOverlay(
                title = "Couldn't start Live",
                body = st.reason,
                primary = "Try again" to { vm.retry() },
                secondary = "Back" to onLeave
            )
            is SessionState.Ended, is SessionState.Ending -> StateOverlay(
                title = "Session ended",
                body = "Start a new session whenever you're ready.",
                primary = "Start again" to { vm.retry() },
                secondary = "Back" to onLeave
            )
            else -> Unit
        }
    }

}

private fun cameraPermissionGranted(ctx: android.content.Context) =
    ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

/** Glow that rises from the bottom edge and breathes. Reduce-motion holds it at a fixed height. */
@Composable
private fun RisingGlow(modifier: Modifier, accent: Color, glow: Color, reduce: Boolean) {
    // One phase value drives everything: the base wash swells upward and two soft blobs drift side to side.
    // Drawn in the draw phase, so it animates without recomposing the screen.
    val phaseAnim = rememberInfiniteTransition(label = "glow").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(5200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "glowPhase"
    )
    Canvas(modifier.fillMaxWidth().fillMaxHeight(0.62f)) {
        val phase = if (reduce) 0.5f else phaseAnim.value
        val w = size.width
        val h = size.height
        val rise = 0.55f + 0.45f * phase
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, glow.copy(alpha = 0.22f * rise), accent.copy(alpha = 0.55f * rise)),
                startY = h * (1f - rise),
                endY = h
            )
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(accent.copy(alpha = 0.45f), Color.Transparent),
                center = Offset(w * (0.2f + 0.25f * phase), h * (1f - 0.25f * phase)),
                radius = w * 0.9f
            )
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(glow.copy(alpha = 0.40f), Color.Transparent),
                center = Offset(w * (0.85f - 0.3f * phase), h * (0.95f - 0.2f * (1f - phase))),
                radius = w * 0.8f
            )
        )
    }
}

/** Confirmation after a meal is saved, with Undo. */
@Composable
private fun LogToastCard(summary: String, onUndo: () -> Unit) {
    val tk = PulseTheme.tokens
    Row(
        Modifier.fillMaxWidth().padding(horizontal = PulseSpace.x6).clip(PulseShapes.l)
            .background(tk.surface.sheet)
            .padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("Logged to your food log", style = PulseTheme.type.overline.copy(color = tk.text.secondary))
            Text(
                summary,
                style = PulseTheme.type.mid.copy(color = tk.text.primary),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            "Undo",
            style = PulseTheme.type.labelL.copy(color = tk.readable(tk.active(null).mid)),
            modifier = Modifier.clip(PulseShapes.full).clickable(onClick = onUndo)
                .defaultMinSize(minHeight = 48.dp)
                .padding(horizontal = PulseSpace.x3, vertical = PulseSpace.x2)
        )
    }
}

@Composable
private fun OffStage(camGranted: Boolean, accent: Color, reduce: Boolean, onAllow: () -> Unit) {
    val tk = PulseTheme.tokens
    val breath = if (reduce) 1f else rememberInfiniteTransition(label = "breath").animateFloat(
        initialValue = 0.93f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(tween(2600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breathScale"
    ).value
    Box(
        Modifier.fillMaxSize().background(
            Brush.radialGradient(listOf(accent.copy(alpha = 0.18f), tk.surface.page))
        ),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(104.dp * breath).clip(CircleShape).background(accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) { Box(Modifier.size(28.dp).clip(CircleShape).background(accent)) }
            Spacer(Modifier.height(PulseSpace.x4))
            Text(
                if (camGranted) "Camera starting\u2026" else "Camera off \u00B7 voice only",
                style = PulseTheme.type.mid.copy(color = tk.text.secondary)
            )
            if (!camGranted) {
                Spacer(Modifier.height(PulseSpace.x4))
                Text(
                    "Allow camera",
                    style = PulseTheme.type.labelL.copy(color = tk.inkOn(accent)),
                    modifier = Modifier.clip(PulseShapes.full).background(accent)
                        .clickable(onClick = onAllow)
                        .defaultMinSize(minHeight = 48.dp)
                        .padding(horizontal = PulseSpace.x6, vertical = PulseSpace.x3)
                )
            }
        }
    }
}

@Composable
private fun Captions(user: String, pulse: String, state: SessionState, reduce: Boolean) {
    val tk = PulseTheme.tokens
    val hasSpoken = pulse.isNotBlank() || user.isNotBlank()
    Box(
        Modifier.fillMaxWidth().padding(horizontal = PulseSpace.x6),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = hasSpoken,
            transitionSpec = {
                if (reduce) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                else fadeIn(tween(220)) togetherWith fadeOut(tween(420))
            },
            label = "liveCaptions",
        ) { active ->
            if (active) {
                Column(
                    Modifier.fillMaxWidth()
                        .clip(PulseShapes.l)
                        .background(Color.Black.copy(alpha = 0.52f))
                        .border(1.dp, tk.glass.hairline.copy(alpha = 0.25f), PulseShapes.l)
                        .animateContentSize(animationSpec = if (reduce) tween(0) else tween(220))
                        .padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x3),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (pulse.isNotBlank()) {
                        Text(
                            pulse,
                            style = PulseTheme.type.title.copy(
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            textAlign = TextAlign.Center,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (user.isNotBlank()) {
                        if (pulse.isNotBlank()) Spacer(Modifier.height(PulseSpace.x1))
                        Text(
                            user,
                            style = PulseTheme.type.mid.copy(color = Color.White.copy(alpha = 0.78f)),
                            textAlign = TextAlign.Center,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            } else {
                Box(
                    Modifier.clip(PulseShapes.full)
                        .background(Color.Black.copy(alpha = 0.42f))
                        .border(1.dp, tk.glass.hairline.copy(alpha = 0.22f), PulseShapes.full)
                        .padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x2),
                ) {
                    Text(
                        placeholderFor(state),
                        style = PulseTheme.type.bodyS.copy(color = Color.White.copy(alpha = 0.85f)),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

private fun placeholderFor(state: SessionState): String = when (state) {
    is SessionState.Listening -> "Listening\u2026"
    is SessionState.Speaking -> "Pulse is speaking\u2026"
    is SessionState.Paused -> "Paused"
    is SessionState.Reconnecting -> "Reconnecting\u2026"
    else -> "Connecting\u2026"
}

@Composable
private fun ControlBar(
    muted: Boolean,
    paused: Boolean,
    camGranted: Boolean,
    onMute: () -> Unit,
    onPause: () -> Unit,
    onEnd: () -> Unit,
    onFlip: () -> Unit,
) {
    val tk = PulseTheme.tokens
    Row(
        Modifier.fillMaxWidth().padding(horizontal = PulseSpace.x4),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Mic and pause are light "cream" controls (the inverse ink of the theme); flip is the dark glass one.
        RoundControl(
            icon = if (muted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
            description = if (muted) "Unmute" else "Mute",
            onClick = onMute,
            bg = tk.text.primary,
            tint = if (muted) tk.status.error else tk.surface.page
        )
        Spacer(Modifier.width(PulseSpace.x2))
        RoundControl(
            icon = if (paused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
            description = if (paused) "Resume" else "Pause",
            onClick = onPause,
            bg = tk.text.primary,
            tint = tk.surface.page
        )
        Spacer(Modifier.width(PulseSpace.x2))
        EndPill(onClick = onEnd)
        Spacer(Modifier.width(PulseSpace.x2))
        RoundControl(
            icon = Icons.Rounded.Cameraswitch,
            description = "Flip camera",
            onClick = onFlip,
            enabled = camGranted,
            bg = Color(0xFF1E1E26),
            tint = Color.White
        )
    }
}

@Composable
private fun RoundControl(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    bg: Color,
    tint: Color,
    enabled: Boolean = true,
    outlined: Boolean = false,
) {
    val tk = PulseTheme.tokens
    Box(
        Modifier.size(CircleButton).clip(CircleShape)
            .background(bg.copy(alpha = if (enabled) 0.94f else 0.4f))
            .then(if (outlined) Modifier.border(1.dp, tk.glass.hairline.copy(alpha = 0.6f), CircleShape) else Modifier)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(26.dp))
    }
}

@Composable
private fun EndPill(onClick: () -> Unit) {
    val tk = PulseTheme.tokens
    val fill = tk.status.error
    val ink = tk.inkOn(fill)
    Box(
        Modifier.width(EndWidth).height(CircleButton).clip(PulseShapes.full).background(fill)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Rounded.Close, contentDescription = "End session", tint = ink, modifier = Modifier.size(26.dp))
    }
}

@Composable
private fun StateOverlay(
    title: String,
    body: String,
    primary: Pair<String, () -> Unit>,
    secondary: Pair<String, () -> Unit>,
) {
    val tk = PulseTheme.tokens
    val accent = tk.active(null).mid
    val blocker = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize().background(tk.surface.scrim)
            .clickable(interactionSource = blocker, indication = null) { }
            .padding(PulseSpace.edge),
        contentAlignment = Alignment.Center
    ) {
        Column(
            Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                title,
                style = PulseTheme.type.headline.copy(color = tk.text.primary),
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(PulseSpace.x2))
            Text(
                body,
                style = PulseTheme.type.mid.copy(color = tk.text.secondary),
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(PulseSpace.x6))
            Box(
                Modifier.fillMaxWidth().clip(PulseShapes.full).background(accent)
                    .clickable(onClick = primary.second)
                    .padding(vertical = PulseSpace.x4),
                contentAlignment = Alignment.Center
            ) { Text(primary.first, style = PulseTheme.type.button.copy(color = tk.inkOn(accent))) }
            Spacer(Modifier.height(PulseSpace.x2))
            Text(
                secondary.first,
                style = PulseTheme.type.labelL.copy(color = tk.text.secondary),
                modifier = Modifier.clip(PulseShapes.full).clickable(onClick = secondary.second)
                    .defaultMinSize(minHeight = 48.dp)
                    .padding(horizontal = PulseSpace.x4, vertical = PulseSpace.x2)
            )
        }
    }
}
