package com.deb.pulse.ui.onboard

import androidx.compose.animation.core.CubicBezierEasing
import com.deb.pulse.score.Sex
import com.deb.pulse.score.UserProfile
import com.deb.pulse.ui.Gate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow

/** v1.3.3 onboarding stages (Deb's screens 1 / 2 / 3). */
enum class OnboardStage { WELCOME, ABOUT, LOADING }

/** What the welcome button does for a Health Connect gate state. */
enum class WelcomeAction(val label: String) {
    INSTALL("Install Health Connect"),
    UPDATE("Update Health Connect"),
    CONNECT("Connect Health Connect");

    companion object {
        fun of(gate: Gate): WelcomeAction = when (gate) {
            Gate.NO_HEALTH_CONNECT -> INSTALL
            Gate.UPDATE_HEALTH_CONNECT -> UPDATE
            // READY (replay, reinstall with access kept): asking again returns at once, then the flow continues
            Gate.NEEDS_PERMISSION, Gate.CHECKING, Gate.READY -> CONNECT
        }
    }
}

/** About-you form rules (pure; unit-tested in OnboardModelTest). */
object OnboardForm {
    const val AGE_MIN = 13
    const val AGE_MAX = 100
    const val NAME_MAX = 40

    /** Age field input: digits only, at most 3. */
    fun cleanAge(input: String): String = input.filter { it in '0'..'9' }.take(3)

    /** Name field input: one line, at most [NAME_MAX] characters, no leading spaces. */
    fun cleanName(input: String): String = input.replace('\n', ' ').trimStart().take(NAME_MAX)

    fun ageOf(text: String): Int? = text.toIntOrNull()?.takeIf { it in AGE_MIN..AGE_MAX }

    /** Shown under the age field once something is typed that isn't a valid age. */
    fun ageError(text: String): String? = if (text.isEmpty() || ageOf(text) != null) null else "Age must be $AGE_MIN–$AGE_MAX"

    fun nameValid(name: String): Boolean = name.trim().isNotEmpty()

    fun valid(name: String, ageText: String): Boolean = nameValid(name) && ageOf(ageText) != null

    data class Prefill(val name: String, val age: String, val sex: Sex, val birthDate: java.time.LocalDate? = null)

    /**
     * First run: the name the account already has (blank on a fresh install), no age, Male (Deb's mock). Replay: the
     * current profile (display name, age, sex, birthDate) so nothing has to be typed again.
     */
    fun prefill(profile: UserProfile, accountName: String, firstRun: Boolean): Prefill =
        if (firstRun) Prefill(accountName.trim(), "", profile.sex, null)
        else Prefill(profile.displayName(accountName), profile.age.toString(), profile.sex, profile.birthDate)
}

/** Scene timing (ms) and easings. */
object OnboardMotionSpec {
    /** Fields rise: driver length; each item waits FIELD_DELAY + i × STAGGER and moves for FIELD_MS. */
    const val FIELDS_TOTAL = 740 // last item (Continue, i = 5) ends at 80 + 5 × 50 + 400 = 730 ms
    const val FIELD_DELAY = 80
    const val STAGGER = 50
    const val FIELD_MS = 400
    /** 2 → 3: fields fall / letters leave. */
    const val OUT_TOTAL = 560
    const val OUT_STAGGER = 40
    const val OUT_MS = 220
    /** The P starts gliding to the centre this long after Continue (letters and fields are already leaving). */
    const val P_DELAY = 180L
    const val LETTER_STAGGER = 50
    const val LETTER_MS = 300
    /** Loader stays at least this long (two heartbeats), and at most [LOADER_MAX] waiting for data. */
    const val LOADER_MIN = 1_800L
    const val LOADER_MAX = 7_000L
    const val EXIT_MS = 460
    const val BEAT_S = 1.1f

    val EmphDecel = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphAccel = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    val Emph = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    private fun clamp01(x: Float) = x.coerceIn(0f, 1f)
    /** Easing with exact ends (CubicBezierEasing's solver returns 0.9993 at 1). */
    private fun ease(e: CubicBezierEasing, x: Float) = when { x <= 0f -> 0f; x >= 1f -> 1f; else -> e.transform(x) }

    /** Entrance progress (0 hidden → 1 in place) of item [i] for the fields driver [t] (0..1). */
    fun fieldIn(t: Float, i: Int): Float = ease(EmphDecel, (t * FIELDS_TOTAL - FIELD_DELAY - i * STAGGER) / FIELD_MS)

    /** Exit progress (0 in place → 1 gone) of item [i] for the 2 → 3 driver [t]. */
    fun fieldOut(t: Float, i: Int): Float = ease(EmphAccel, (t * OUT_TOTAL - i * OUT_STAGGER) / OUT_MS)

    /** Exit progress of letter U(0) L(1) S(2) E(3). */
    fun letterOut(t: Float, i: Int): Float = ease(EmphAccel, (t * OUT_TOTAL - i * LETTER_STAGGER) / LETTER_MS)
}

/**
 * The loader's heartbeat ("lub-dub" then rest, 1.1 s): P scale 1 → 1.06 → 1, a smaller 1.03 echo, and a soft glow ring
 * that expands and fades with each beat.
 */
object Heartbeat {
    private fun easeOut(x: Float) = 1f - (1f - x).pow(3)
    private fun easeInOut(x: Float) = (0.5f - 0.5f * cos(PI.toFloat() * x))
    fun phase(tSec: Float): Float = ((tSec % OnboardMotionSpec.BEAT_S) + OnboardMotionSpec.BEAT_S) % OnboardMotionSpec.BEAT_S / OnboardMotionSpec.BEAT_S

    fun scale(tSec: Float): Float {
        val u = phase(tSec)
        return when {
            u < 0.10f -> 1f + 0.06f * easeOut(u / 0.10f)
            u < 0.24f -> 1.06f - 0.06f * easeInOut((u - 0.10f) / 0.14f)
            u < 0.31f -> 1f + 0.03f * easeOut((u - 0.24f) / 0.07f)
            u < 0.46f -> 1.03f - 0.03f * easeInOut((u - 0.31f) / 0.15f)
            else -> 1f
        }
    }

    /** Ring radius as a multiple of the P width (0.62 → 1.17) and its alpha (0.34 → 0), over 75 % of the beat. */
    fun ring(tSec: Float): Pair<Float, Float> {
        val v = (phase(tSec) / 0.75f).coerceIn(0f, 1f)
        return (0.62f + 0.55f * easeOut(v)) to 0.34f * (1f - v).pow(1.6f)
    }
}
