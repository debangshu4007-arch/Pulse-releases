package com.deb.pulse.ui.onboard

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.Gate
import com.deb.pulse.ui.LocalReduceMotion
import com.deb.pulse.ui.components.ForceMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Scene modes (saved across recreation). */
private object Mode { const val COLD = "cold"; const val FIRST = "first"; const val REPLAY = "replay"; const val DONE = "done" }

/**
 * App content under the onboarding overlay: 0 while the overlay covers it (scaled to 0.96), 1 once it opened (the
 * scene's exit drives it), so Today scales/fades in as the loader opens. Read in a graphicsLayer lambda only.
 */
object OnboardReveal {
    val content = mutableFloatStateOf(0f)
    fun Modifier.revealed(): Modifier = this.graphicsLayer {
        val c = content.floatValue
        if (c < 1f) { val s = 0.96f + 0.04f * c; scaleX = s; scaleY = s }
    }
}

/** What the overlay needs from the app (all plain values; the host passes fresh ones every composition). */
data class OnboardInputs(
    val accountLoaded: Boolean,
    /** No account yet (fresh install): the full flow runs. */
    val needsProfile: Boolean,
    val gate: Gate,
    val profile: UserProfile,
    val accountName: String,
    val bodyweightKg: Double?,
    /** Increments each time the Health Connect permission sheet returned. */
    val permissionResults: Int,
    val refreshDone: Int,
    val refreshing: Boolean,
    val hasScores: Boolean,
    /** Increments when Settings → Developer → Replay onboarding is tapped (devtools builds only). */
    val replayRequests: Int,
)

data class OnboardCallbacks(
    val requestPermissions: () -> Unit,
    val installHealthConnect: () -> Unit,
    val openHealthConnect: () -> Unit,
    val demo: () -> Unit,
    /** Save the about-you answers. [firstRun] = create the local account too. */
    val saveProfile: (name: String, age: Int, sex: Sex, birthDate: java.time.LocalDate?, firstRun: Boolean) -> Unit,
    /** The loader opened into the app (go to Today). */
    val finished: () -> Unit,
)

/**
 * v1.3.3 onboarding host: cold-start loader → (fresh install) welcome → about you → loader → Today; returning users
 * see only the loader until the app is ready; Settings → Developer → Replay onboarding runs welcome → about → loader
 * again with the current profile pre-filled (nothing is wiped).
 */
@Composable
fun OnboardOverlay(inp: OnboardInputs, cb: OnboardCallbacks) {
    var mode by rememberSaveable { mutableStateOf(Mode.COLD) }
    var savedStage by rememberSaveable { mutableStateOf(OnboardStage.LOADING.name) }
    val st = remember { OnboardSceneState(OnboardStage.valueOf(savedStage)) }
    val reduce = LocalReduceMotion.current
    var acted by rememberSaveable { mutableStateOf(false) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var age by rememberSaveable { mutableStateOf("") }
    var birthDateIso by rememberSaveable { mutableStateOf<String?>(null) }
    var sex by rememberSaveable { mutableStateOf(Sex.MALE) }
    var handledReplay by rememberSaveable { mutableIntStateOf(inp.replayRequests) }
    var exiting by remember { mutableStateOf(false) }
    var openReq by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(inp)
    fun setStage(s: OnboardStage) { st.stage = s; savedStage = s.name }
    fun prefill(firstRun: Boolean) {
        val p = OnboardForm.prefill(inp.profile, inp.accountName, firstRun)
        name = p.name; age = p.age; sex = p.sex; birthDateIso = p.birthDate?.toString()
    }

    // replay (devtools): fade the welcome in over Settings
    LaunchedEffect(inp.replayRequests) {
        if (inp.replayRequests > handledReplay) {
            handledReplay = inp.replayRequests
            prefill(firstRun = false); acted = false; failed = false; exiting = false
            st.snap(OnboardStage.WELCOME); savedStage = OnboardStage.WELCOME.name
            st.exit.floatValue = 1f
            mode = Mode.REPLAY
            if (reduce) st.exit.floatValue = 0f
            else withContext(ForceMotion) { animate(1f, 0f, animationSpec = tween(380, easing = OnboardMotionSpec.EmphDecel)) { v, _ -> st.exit.floatValue = v } }
        }
    }
    if (mode == Mode.DONE) { androidx.compose.runtime.SideEffect { OnboardReveal.content.floatValue = 1f }; return }
    androidx.compose.runtime.SideEffect { if (!exiting) OnboardReveal.content.floatValue = 0f }

    suspend fun open() {
        exiting = true
        if (!reduce) withContext(ForceMotion) {
            animate(0f, 1f, animationSpec = tween(OnboardMotionSpec.EXIT_MS, easing = androidx.compose.animation.core.LinearEasing)) { v, _ ->
                st.exit.floatValue = v; OnboardReveal.content.floatValue = OnboardMotionSpec.EmphDecel.transform(v)
            }
        }
        OnboardReveal.content.floatValue = 1f
        val wasFlow = mode != Mode.COLD
        mode = Mode.DONE
        exiting = false; openReq = false
        if (wasFlow) cb.finished()
    }
    // one place runs the exit, so a gate / data change mid-exit can't cancel it
    LaunchedEffect(openReq) { if (openReq) open() }

    // cold start: hold the loader until the account + Health Connect check are known
    LaunchedEffect(mode, inp.accountLoaded, inp.needsProfile, inp.gate) {
        if (mode != Mode.COLD || !inp.accountLoaded || openReq) return@LaunchedEffect
        if (inp.needsProfile) { prefill(firstRun = true); mode = Mode.FIRST; setStage(OnboardStage.WELCOME) }
        else if (inp.gate != Gate.CHECKING) openReq = true
    }
    // welcome → about you once access is granted (or demo chosen) after the person acted
    LaunchedEffect(inp.gate, inp.permissionResults, acted) {
        if ((mode == Mode.FIRST || mode == Mode.REPLAY) && st.stage == OnboardStage.WELCOME && acted && inp.gate == Gate.READY) {
            acted = false; failed = false; setStage(OnboardStage.ABOUT)
        }
    }
    // the sheet came back without access: show the Health Connect helper (after the gate re-check settles)
    LaunchedEffect(inp.permissionResults) {
        if (inp.permissionResults == 0) return@LaunchedEffect
        delay(700)
        if (latest.gate != Gate.READY) failed = true
    }
    // the loader after about you: at least two beats, until the first data load finished (or 7 s)
    LaunchedEffect(st.stage == OnboardStage.LOADING && (mode == Mode.FIRST || mode == Mode.REPLAY)) {
        if (st.stage != OnboardStage.LOADING || (mode != Mode.FIRST && mode != Mode.REPLAY)) return@LaunchedEffect
        val t0 = System.currentTimeMillis(); val r0 = latest.refreshDone
        while (true) {
            val el = System.currentTimeMillis() - t0
            val l = latest
            val ready = l.refreshDone > r0 || (l.hasScores && !l.refreshing) || l.gate != Gate.READY
            if ((el >= OnboardMotionSpec.LOADER_MIN && ready) || el >= OnboardMotionSpec.LOADER_MAX) break
            delay(100)
        }
        openReq = true
    }

    OnboardDriver(st)
    val firstRun = mode == Mode.FIRST
    val birthDate = birthDateIso?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
    OnboardScene(st,
        OnboardUi(inp.gate, permissionFailed = failed && inp.gate == Gate.NEEDS_PERMISSION, canSkip = firstRun, name = name, age = age, birthDate = birthDate, sex = sex),
        OnboardActions(
            onConnect = { acted = true; failed = false; cb.requestPermissions() },
            onInstall = { acted = true; cb.installHealthConnect() },
            onOpenHealthConnect = { acted = true; cb.openHealthConnect() },
            onDemo = { acted = true; cb.demo() },
            onSkip = { failed = false; setStage(OnboardStage.ABOUT) },
            onName = { name = it }, onAge = { age = it },
            onBirthDate = { dob -> birthDateIso = dob.toString(); age = com.deb.pulse.score.UserProfile.computeAge(dob).toString() },
            onSex = { sex = it },
            onContinue = {
                val a = birthDate?.let { com.deb.pulse.score.UserProfile.computeAge(it) } ?: OnboardForm.ageOf(age)
                if (OnboardForm.nameValid(name) && a != null) {
                    cb.saveProfile(name.trim(), a, sex, birthDate, firstRun)
                    setStage(OnboardStage.LOADING)
                }
            },
            onBack = { setStage(OnboardStage.WELCOME) },
        ))
}

/**
 * The welcome alone, inside the Today tab, for someone already onboarded whose Health Connect access is missing
 * (installed later, skipped, or revoked with no data yet). Same art; sits above the dock.
 */
@Composable
fun OnboardWelcomeTab(gate: Gate, permissionResults: Int, onConnect: () -> Unit, onInstall: () -> Unit, onOpenHealthConnect: () -> Unit, onDemo: () -> Unit) {
    val st = remember { OnboardSceneState(OnboardStage.WELCOME) }
    var failed by remember { mutableStateOf(false) }
    val g by rememberUpdatedState(gate)
    val start = remember { permissionResults }
    LaunchedEffect(permissionResults) { if (permissionResults > start) { delay(700); failed = g != Gate.READY } }
    OnboardScene(st, OnboardUi(gate, permissionFailed = failed && gate == Gate.NEEDS_PERMISSION, standalone = true,
        bottomInset = com.deb.pulse.ui.shell.AskFab.ABOVE_DOCK),
        OnboardActions(onConnect = { failed = false; onConnect() }, onInstall = onInstall, onOpenHealthConnect = onOpenHealthConnect, onDemo = onDemo))
}
