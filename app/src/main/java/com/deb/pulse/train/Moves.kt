package com.deb.pulse.train

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * v0.5 procedural exercise animations (pure Kotlin, no Android): a 2D skeleton (head, torso, upper/lower arms and
 * legs, feet) posed by movement-pattern templates, with two-bone IK so planted feet stay on the floor and hands stay
 * on the bar. Every bundled exercise maps to a template + equipment prop + style tweak in [Moves.specFor].
 *
 * Units: figure is ~1 tall, ground at y = 0, y grows downward (canvas convention), +x is the direction the lifter
 * faces in side view. Angles are absolute, in degrees: 0 points down, 90 forward (+x), 180 up, -90 back.
 */
data class V(val x: Float, val y: Float) {
    operator fun plus(o: V) = V(x + o.x, y + o.y)
    operator fun minus(o: V) = V(x - o.x, y - o.y)
    operator fun times(k: Float) = V(x * k, y * k)
    val len get() = sqrt(x * x + y * y)
    fun dot(o: V) = x * o.x + y * o.y
}

private fun rad(a: Float) = a * (PI / 180.0).toFloat()
fun dirOf(a: Float) = V(sin(rad(a)), cos(rad(a)))
fun angleOf(v: V) = (atan2(v.x, v.y) * 180.0 / PI).toFloat()
private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun lerpV(a: V, b: V, t: Float) = V(lerpF(a.x, b.x, t), lerpF(a.y, b.y, t))
/** Shortest-path angle lerp. */
private fun lerpA(a: Float, b: Float, t: Float): Float { var d = (b - a) % 360f; if (d > 180f) d -= 360f; if (d < -180f) d += 360f; return a + d * t }
private fun rot(v: V, a: Float) = V(v.x * cos(a) - v.y * sin(a), v.x * sin(a) + v.y * cos(a))

sealed interface Limb
/** Upper and lower segment angles. */
data class Ang(val a1: Float, val a2: Float) : Limb
/** Reach [target] (world units); the middle joint bends toward [hint]. */
data class Ik(val target: V, val hint: V) : Limb

data class Pose(
    val hip: V, val torso: Float,
    val legN: Limb, val legF: Limb, val armN: Limb, val armF: Limb,
    val head: Float = 0f,
    /** 0..1 shoulder elevation (shrugs). */
    val shrug: Float = 0f,
    /** World toe points (calf raises keep toes planted); null = foot points forward from the ankle. */
    val toeN: V? = null, val toeF: V? = null,
)

data class Skeleton(
    val hip: V, val neck: V, val head: V, val headR: Float,
    val hipN: V, val kneeN: V, val ankleN: V, val toeN: V,
    val hipF: V, val kneeF: V, val ankleF: V, val toeF: V,
    val shN: V, val elbowN: V, val wristN: V,
    val shF: V, val elbowF: V, val wristF: V,
) {
    fun points() = listOf(hip, neck, head, kneeN, ankleN, toeN, kneeF, ankleF, toeF, shN, elbowN, wristN, shF, elbowF, wristF)
}

enum class Move {
    SQUAT, HINGE, BENT_ROW, INVERTED_ROW, BENCH, SEATED_PRESS, OHP, PULLUP, PULLDOWN, SEATED_ROW, FACE_PULL,
    CURL, PUSHDOWN, OVERHEAD_EXT, SKULLCRUSHER, KICKBACK, LUNGE, STEP_UP, RAISE, FLY, ARM_ARC, PUSHUP, DIP,
    PLANK, CRUNCH, LEG_RAISE, HIP_THRUST, GLUTE_KICK, CALF_RAISE, LEG_PRESS, LEG_EXT, LEG_CURL, NORDIC, BACK_EXT,
    RUN, BIKE, ROWER, JUMP, OLY, CARRY, HANG, TWIST, ROLLOUT, NECK,
}

enum class Prop { NONE, BARBELL, DUMBBELL, KETTLEBELL, CABLE, BAND, PLATE, TRAP_BAR }

/** What to draw for one exercise: template, prop, and a style key that tweaks the template (incline, grip…). */
data class MoveSpec(val move: Move, val prop: Prop = Prop.NONE, val style: String = "")

/** Equipment / environment primitives (world units). [dim] = drawn as faint equipment, else as a held prop. */
sealed interface Shape { val dim: Boolean }
data class Seg(val a: V, val b: V, val w: Float, override val dim: Boolean = true, val round: Boolean = true) : Shape
data class Disc(val c: V, val r: Float, val ring: Boolean = false, override val dim: Boolean = false) : Shape

object Rig {
    const val TH = 0.235f; const val SH = 0.235f; const val TO = 0.30f; const val UA = 0.16f; const val FA = 0.15f
    const val HR = 0.058f; const val NECK = 0.03f; const val FOOT = 0.075f; const val AH = 0.03f
    const val SHW = 0.085f; const val HPW = 0.05f
    const val STAND_Y = -(TH + SH + AH)

    fun ik(root: V, target: V, l1: Float, l2: Float, hint: V): Pair<V, V> {
        val d = target - root
        val dist = d.len
        val u = if (dist < 1e-5f) V(0f, 1f) else d * (1f / dist)
        val dd = dist.coerceIn(abs(l1 - l2) + 1e-3f, (l1 + l2) * 0.9995f)
        val c = ((l1 * l1 + dd * dd - l2 * l2) / (2 * l1 * dd)).coerceIn(-1f, 1f)
        val a = acos(c)
        val j1 = root + rot(u, a) * l1
        val j2 = root + rot(u, -a) * l1
        val mid = root + u * (dd / 2)
        val j = if ((j1 - mid).dot(hint) >= (j2 - mid).dot(hint)) j1 else j2
        val end = j + (root + u * dd - j).let { e -> e * (l2 / max(e.len, 1e-5f)) }
        return j to end
    }

    private fun limb(root: V, l: Limb, l1: Float, l2: Float, mirror: Boolean): Pair<V, V> = when (l) {
        is Ang -> { val s = if (mirror) -1f else 1f; val j = root + dirOf(l.a1 * s) * l1; j to (j + dirOf(l.a2 * s) * l2) }
        is Ik -> ik(root, l.target, l1, l2, l.hint)
    }

    fun solve(p: Pose, front: Boolean): Skeleton {
        val neck = p.hip + dirOf(p.torso) * TO
        val head = neck + dirOf(p.torso + p.head) * (NECK + HR)
        val up = dirOf(p.torso) * (0.035f * p.shrug)
        val shN: V; val shF: V; val hipN: V; val hipF: V
        if (front) { shN = neck + V(SHW, 0.02f) + up; shF = neck + V(-SHW, 0.02f) + up; hipN = p.hip + V(HPW, 0f); hipF = p.hip + V(-HPW, 0f) }
        else { shN = neck + up; shF = neck + V(-0.012f, 0.004f) + up; hipN = p.hip; hipF = p.hip + V(-0.01f, 0f) }
        val (kN, aN) = limb(hipN, p.legN, TH, SH, false)
        val (kF, aF) = limb(hipF, p.legF, TH, SH, front)
        val (eN, wN) = limb(shN, p.armN, UA, FA, false)
        val (eF, wF) = limb(shF, p.armF, UA, FA, front)
        fun toe(ankle: V, given: V?, mirror: Boolean): V {
            if (given != null) { val d = given - ankle; val l = d.len; return if (l < 1e-4f) ankle + V(FOOT, 0f) else ankle + d * (FOOT / l) }
            return if (front) ankle + V(if (mirror) -0.02f else 0.02f, 0.012f) else ankle + V(FOOT, 0.018f)
        }
        return Skeleton(p.hip, neck, head, HR, hipN, kN, aN, toe(aN, p.toeN, false), hipF, kF, aF, toe(aF, p.toeF, true), shN, eN, wN, shF, eF, wF)
    }
}

/** Ping-pong ease 0 → 1 → 0 over one cycle (smooth turnarounds). */
fun pingPong(p: Float): Float = 0.5f - 0.5f * cos(2f * PI.toFloat() * p)

private fun mix(a: Pose, b: Pose, t: Float): Pose {
    fun ml(x: Limb, y: Limb): Limb = when {
        x is Ang && y is Ang -> Ang(lerpA(x.a1, y.a1, t), lerpA(x.a2, y.a2, t))
        x is Ik && y is Ik -> Ik(lerpV(x.target, y.target, t), x.hint)
        else -> if (t < 0.5f) x else y
    }
    return Pose(lerpV(a.hip, b.hip, t), lerpA(a.torso, b.torso, t), ml(a.legN, b.legN), ml(a.legF, b.legF), ml(a.armN, b.armN), ml(a.armF, b.armF),
        lerpF(a.head, b.head, t), lerpF(a.shrug, b.shrug, t),
        if (a.toeN != null && b.toeN != null) lerpV(a.toeN, b.toeN, t) else a.toeN ?: b.toeN,
        if (a.toeF != null && b.toeF != null) lerpV(a.toeF, b.toeF, t) else a.toeF ?: b.toeF)
}

/** Piecewise interpolation through [keys] over p in 0..1 (looping back to the first key), smoothstep per span. */
private fun keys(p: Float, vararg k: Pose): Pose {
    val n = k.size
    val x = (p * n) % n
    val i = x.toInt().coerceIn(0, n - 1)
    val f = x - i
    val s = f * f * (3 - 2 * f)
    return mix(k[i], k[(i + 1) % n], s)
}

/** One animated exercise: poses over a phase plus its equipment. */
class Template(val front: Boolean, val ground: Boolean, val period: Float, val pose: (Float, MoveSpec) -> Pose, val env: (Skeleton, MoveSpec, Float) -> List<Shape> = { _, _, _ -> emptyList() })

object Moves {
    private const val AH = Rig.AH
    private val KNEE_FWD = V(1f, -0.1f)
    private val ELB_BACK = V(-1f, 0.15f)
    private val ELB_DOWN = V(0f, 1f)
    private fun feet(nx: Float = 0.035f, fx: Float = -0.035f, ny: Float = -AH, fy: Float = -AH, hint: V = KNEE_FWD) = Ik(V(nx, ny), hint) to Ik(V(fx, fy), hint)
    private fun neckOf(hip: V, torso: Float) = hip + dirOf(torso) * Rig.TO
    private fun armsTo(t: V, hint: V, far: V = V(-0.025f, 0f)) = Ik(t, hint) to Ik(t + far, hint)
    private fun stand(torso: Float = 179f, armN: Limb = Ang(4f, 6f), armF: Limb = Ang(-4f, -2f), hipY: Float = Rig.STAND_Y, hipX: Float = 0f): Pose {
        val (ln, lf) = feet(); return Pose(V(hipX, hipY), torso, ln, lf, armN, armF)
    }
    /** Hip + torso for a straight body line from a planted ankle to a shoulder point (push-ups, planks). */
    private fun line(ankle: V, shoulder: V): Pair<V, Float> {
        val legs = Rig.TH + Rig.SH; val k = legs / (legs + Rig.TO)
        val hip = lerpV(ankle, shoulder, k)
        return hip to angleOf(shoulder - hip)
    }

    // ------------------------------------------------------------------ environment helpers
    private fun benchFlat(x0: Float, x1: Float, top: Float) = listOf(Seg(V(x0, top + 0.02f), V(x1, top + 0.02f), 0.05f), Seg(V(x0 + 0.04f, top + 0.04f), V(x0 + 0.04f, 0f), 0.025f), Seg(V(x1 - 0.04f, top + 0.04f), V(x1 - 0.04f, 0f), 0.025f))
    private fun pad(a: V, b: V) = Seg(a, b, 0.055f)
    private fun floor(x0: Float, x1: Float) = Seg(V(x0, 0.012f), V(x1, 0.012f), 0.01f)
    private fun stack(x: Float) = listOf(Seg(V(x, -1.12f), V(x, 0f), 0.02f), Seg(V(x - 0.05f, -0.12f), V(x + 0.05f, -0.12f), 0.06f))
    private fun pulley(c: V) = Disc(c, 0.022f, ring = true, dim = true)

    // ------------------------------------------------------------------ templates
    val templates: Map<Move, Template> = mapOf(
        Move.SQUAT to Template(false, true, 3.2f, { p, s ->
            val e = pingPong(p)
            val deep = when (s.style) { "wall" -> 0.95f; "hack", "pendulum" -> 1.05f; "half" -> 0.7f; else -> 1f }
            val hip = lerpV(V(-0.01f, Rig.STAND_Y), V(-0.17f * deep, -0.27f - 0.02f * (1 - deep)), if (s.style == "wall") 1f else e)
            val torso = when (s.style) { "front", "goblet", "zercher", "hack", "pendulum", "wall" -> lerpF(178f, 150f, e); else -> lerpF(174f, 136f, e) }.let { if (s.style == "wall") 178f else it }
            val n = neckOf(hip, torso)
            val (ln, lf) = feet()
            val arms = when (s.style) {
                "back", "smith", "hack", "pendulum" -> armsTo(n + V(-0.05f, 0.03f), V(-0.3f, 1f))
                "front" -> armsTo(n + V(0.075f, 0.02f), V(1f, 0.6f), V(-0.01f, 0f))
                "goblet", "zercher" -> armsTo(n + V(0.10f, if (s.style == "zercher") 0.16f else 0.11f), ELB_DOWN, V(-0.005f, 0f))
                else -> Ang(lerpF(70f, 88f, e), lerpF(78f, 90f, e)) to Ang(lerpF(66f, 86f, e), lerpF(74f, 88f, e))
            }
            Pose(hip, torso, ln, lf, arms.first, arms.second, head = lerpF(0f, 12f, e) * if (s.style == "wall") 0f else 1f)
        }, { sk, s, _ ->
            when (s.style) {
                "smith" -> listOf(Seg(V(-0.07f, -1.05f), V(-0.07f, 0f), 0.018f))
                "hack", "pendulum" -> listOf(pad(sk.hip + V(-0.06f, 0.02f), sk.neck + V(-0.06f, 0f)), Seg(V(-0.30f, -0.95f), V(0.15f, 0.0f), 0.02f))
                "wall" -> listOf(Seg(V(-0.27f, -1.1f), V(-0.27f, 0f), 0.03f))
                else -> emptyList()
            }
        }),
        Move.HINGE to Template(false, true, 3.4f, { p, s ->
            val e = pingPong(p)
            val (ln, lf) = feet()
            when (s.style) {
                "swing" -> {
                    val hip = lerpV(V(-0.1f, -0.42f), V(-0.01f, Rig.STAND_Y), e)
                    val torso = lerpF(112f, 179f, e)
                    Pose(hip, torso, ln, lf, Ang(lerpF(-12f, 92f, e), lerpF(-8f, 94f, e)), Ang(lerpF(-14f, 90f, e), lerpF(-10f, 92f, e)))
                }
                "goodmorning" -> {
                    val hip = lerpV(V(-0.01f, Rig.STAND_Y), V(-0.10f, -0.47f), e)
                    val torso = lerpF(178f, 98f, e)
                    val n = neckOf(hip, torso)
                    val (an, af) = armsTo(n + V(-0.05f, 0.03f), V(-0.3f, 1f))
                    Pose(hip, torso, ln, lf, an, af, head = 10f * e)
                }
                else -> {
                    val (bottomHip, bottomTorso, barLow) = when (s.style) {
                        "rdl" -> Triple(V(-0.13f, -0.45f), 98f, -0.24f)
                        "stiff" -> Triple(V(-0.09f, -0.48f), 92f, -0.12f)
                        "rack" -> Triple(V(-0.08f, -0.47f), 140f, -0.33f)
                        "sumo" -> Triple(V(-0.12f, -0.33f), 124f, -0.10f)
                        "trap" -> Triple(V(-0.14f, -0.34f), 125f, -0.12f)
                        else -> Triple(V(-0.15f, -0.36f), 112f, -0.10f)
                    }
                    val hip = lerpV(bottomHip, V(-0.01f, Rig.STAND_Y), e)
                    val torso = lerpF(bottomTorso, 179f, e)
                    val barTop = Rig.STAND_Y + 0.08f
                    val bar = V(lerpF(0.05f, 0.03f, e), lerpF(barLow, barTop, e))
                    val (an, af) = armsTo(bar, ELB_BACK)
                    Pose(hip, torso, ln, lf, an, af, head = lerpF(-14f, 0f, e))
                }
            }
        }),
        Move.BENT_ROW to Template(false, true, 2.6f, { p, s ->
            val e = pingPong(p)
            val (ln, lf) = feet()
            val torso = when (s.style) { "tbar" -> 132f; "meadows" -> 118f; "dumbbell" -> 100f; else -> 112f }
            val hip = V(-0.13f, -0.44f)
            val n = neckOf(hip, torso)
            val hang = n + V(0.02f, 0.30f)
            val pulled = n + V(-0.10f, 0.20f)
            val t = lerpV(hang, pulled, e)
            val (an, af) = armsTo(t, V(-0.6f, -1f))
            if (s.style == "dumbbell") Pose(hip, torso, ln, lf, an, Ik(n + V(0.22f, 0.2f), ELB_DOWN))
            else Pose(hip, torso, ln, lf, an, af, head = -18f)
        }, { sk, s, _ -> if (s.style == "dumbbell") benchFlat(0.12f, 0.55f, -0.36f) else emptyList() }),
        Move.INVERTED_ROW to Template(false, true, 2.6f, { p, _ ->
            val e = pingPong(p)
            val bar = V(0.40f, -0.62f)
            val ankle = V(-0.50f, -AH)
            val sh = lerpV(V(0.34f, -0.33f), V(0.32f, -0.52f), e)
            val (hip, torso) = line(ankle, sh)
            Pose(hip, torso, Ik(ankle, V(0f, -1f)), Ik(ankle + V(0.01f, 0f), V(0f, -1f)), Ik(bar, ELB_DOWN), Ik(bar + V(-0.02f, 0f), ELB_DOWN), head = -6f)
        }, { _, _, _ -> listOf(Seg(V(0.25f, -0.62f), V(0.56f, -0.62f), 0.02f, dim = false), Seg(V(0.5f, -0.62f), V(0.5f, 0f), 0.02f)) }),
        Move.BENCH to Template(false, true, 2.8f, { p, s ->
            val e = pingPong(p)
            val incl = when (s.style) { "incline" -> 32f; "decline" -> -18f; else -> 0f }
            val hip = V(0.02f, -0.36f + if (incl > 0) -0.0f else 0f)
            val torso = -90f - incl
            val n = neckOf(hip, torso)
            // v0.5 critic: bar sits over the upper chest (not the face) so the side-view plate clears the head.
            val sh = if (incl > 0) 0.035f else 0f // incline: keep the plate off the raised head at the bottom
            val top = n + V(0.09f + sh * 0.4f, -0.295f)
            val bottom = n + V(0.12f + sh, -0.075f)
            val t = lerpV(top, bottom, e)
            val hint = if (s.style == "close") V(0.6f, 1f) else V(0.1f, 1f)
            val (an, af) = armsTo(t, hint, V(-0.015f, 0f))
            val feetY = if (incl < 0) -0.5f else -AH
            val fN = Ik(V(0.40f, feetY), V(0f, -1f)); val fF = Ik(V(0.36f, feetY), V(0f, -1f))
            Pose(hip, torso, fN, fF, an, af)
        }, { sk, s, _ ->
            val incl = when (s.style) { "incline" -> 32f; "decline" -> -18f; else -> 0f }
            val base = sk.hip + V(0.08f, 0.045f)
            val back = base + dirOf(-90f - incl) * 0.46f
            val out = mutableListOf<Shape>(pad(base, back), Seg(base + V(-0.03f, 0.03f), V(base.x - 0.03f, 0f), 0.025f), Seg(back + V(0.05f, 0.03f), V(back.x + 0.05f, 0f), 0.025f))
            if (s.style == "smith") out += Seg(V(sk.neck.x + 0.06f, -1.0f), V(sk.neck.x + 0.06f, 0f), 0.018f)
            out
        }),
        Move.SEATED_PRESS to Template(false, true, 2.6f, { p, s ->
            val e = pingPong(p)
            val hip = V(-0.02f, -0.31f)
            val torso = if (s.style == "landmine") 165f else 176f
            val n = neckOf(hip, torso)
            val a = if (s.style == "landmine") n + V(0.06f, 0.05f) else n + V(0.07f, 0.06f)
            val b = if (s.style == "landmine") n + V(0.24f, -0.21f) else n + V(0.31f, 0.02f)
            val t = lerpV(a, b, e)
            val (an, af) = armsTo(t, V(-0.4f, 1f), V(-0.01f, 0.01f))
            if (s.style == "landmine" || s.style == "pallof") {
                val (ln, lf) = feet(0.08f, -0.10f)
                Pose(V(-0.01f, Rig.STAND_Y + 0.02f), torso, ln, lf, an, af)
            } else Pose(hip, torso, Ik(V(0.30f, -AH), KNEE_FWD), Ik(V(0.27f, -AH), KNEE_FWD), an, af)
        }, { sk, s, _ -> if (s.style == "landmine" || s.style == "pallof") emptyList() else listOf(pad(sk.hip + V(-0.08f, 0.05f), sk.hip + V(0.18f, 0.05f)), pad(sk.hip + V(-0.08f, 0.03f), sk.neck + V(-0.08f, -0.02f)), Seg(sk.hip + V(0.04f, 0.08f), V(sk.hip.x + 0.04f, 0f), 0.025f)) }),
        // v0.5 critic: side-view presses read as one vertical line; front view shows the press (elbows out → lockout).
        Move.OHP to Template(true, true, 2.8f, { p, s ->
            val e = pingPong(p)
            val seated = s.style == "seated"
            val dip = if (s.style == "push") (0.035f * sin(PI.toFloat() * (p * 2f).coerceAtMost(1f))) else 0f
            val hip = if (seated) V(0f, -0.465f) else V(0f, Rig.STAND_Y + dip)
            val legs = if (seated) Ang(28f, 4f) to Ang(28f, 4f) else Ang(6f, 3f) to Ang(6f, 3f)
            val arm = Ang(lerpF(84f, 166f, e), lerpF(178f, 176f, e))
            Pose(hip, 180f, legs.first, legs.second, arm, arm)
        }, { sk, s, _ -> if (s.style == "seated") listOf(pad(sk.hip + V(-0.15f, 0.05f), sk.hip + V(0.15f, 0.05f)), Seg(V(0f, sk.hip.y + 0.08f), V(0f, 0f), 0.03f)) else emptyList() }),
        Move.PULLUP to Template(false, false, 3.0f, { p, s ->
            val e = pingPong(p)
            val bar = V(0.02f, -1.02f)
            val reach = Rig.UA + Rig.FA
            val hangHip = V(-0.01f, bar.y + reach * 0.995f + Rig.TO)
            val topHip = V(-0.04f, bar.y + 0.10f + Rig.TO)
            val hip = lerpV(hangHip, topHip, if (s.style == "hang") 0.04f * sin(2f * PI.toFloat() * p) + 0.02f else e)
            val torso = lerpF(180f, 172f, e)
            val legs = Ang(6f, -28f) to Ang(2f, -36f)
            val hint = if (s.style == "chin") V(1f, 1f) else V(0.3f, 1f)
            Pose(hip, torso, legs.first, legs.second, Ik(bar, hint), Ik(bar + V(-0.02f, 0f), hint), head = -6f)
        }, { sk, s, _ ->
            val out = mutableListOf<Shape>(Seg(V(-0.30f, -1.02f), V(0.34f, -1.02f), 0.02f, dim = false), Seg(V(-0.26f, -1.02f), V(-0.26f, 0f), 0.02f))
            if (s.style == "assisted") out += listOf(pad(sk.kneeN + V(-0.07f, 0.02f), sk.kneeN + V(0.07f, 0.02f)), Seg(sk.kneeN + V(0f, 0.03f), V(sk.kneeN.x, 0f), 0.025f))
            out
        }),
        Move.PULLDOWN to Template(false, true, 2.8f, { p, s ->
            val e = pingPong(p)
            val hip = V(-0.03f, -0.31f)
            val torso = lerpF(176f, 163f, e)
            val n = neckOf(hip, torso)
            if (s.style == "straight") {
                val (ln, lf) = feet(); val h2 = V(-0.10f, Rig.STAND_Y + 0.02f); val t2 = 150f
                return@Template Pose(h2, t2, ln, lf, Ang(lerpF(150f, 8f, e), lerpF(150f, 8f, e)), Ang(lerpF(148f, 6f, e), lerpF(148f, 6f, e)))
            }
            val t = lerpV(n + V(0.03f, -0.305f), n + V(0.07f, -0.02f), e)
            val (an, af) = armsTo(t, V(0.2f, 1f), V(-0.01f, 0f))
            Pose(hip, torso, Ang(88f, 4f), Ang(84f, 2f), an, af)
        }, { sk, s, _ ->
            val handle = sk.wristN
            val top = V(0.10f, -1.12f)
            val l = mutableListOf<Shape>(Seg(handle, top, 0.008f, dim = false), pulley(top))
            if (s.style == "straight") l += stack(0.5f) else l += listOf(pad(sk.hip + V(-0.08f, 0.05f), sk.hip + V(0.14f, 0.05f)), pad(sk.kneeN + V(-0.05f, -0.06f), sk.kneeN + V(0.06f, -0.06f)), Seg(sk.hip + V(0.02f, 0.08f), V(sk.hip.x + 0.02f, 0f), 0.025f)) + stack(-0.32f)
            l
        }),
        Move.SEATED_ROW to Template(false, true, 2.6f, { p, s ->
            val e = pingPong(p)
            val machine = s.style == "machine"
            val hip = if (machine) V(-0.02f, -0.31f) else V(-0.02f, -0.20f)
            val torso = if (machine) 176f else lerpF(158f, 186f, e)
            val n = neckOf(hip, torso)
            val t = lerpV(n + V(0.30f, 0.03f), n + V(0.04f, 0.13f), e)
            val (an, af) = armsTo(t, V(-1f, 0.3f), V(-0.01f, 0.01f))
            val legs = if (machine) Ik(V(0.30f, -AH), KNEE_FWD) to Ik(V(0.27f, -AH), KNEE_FWD) else Ik(V(0.44f, -0.12f), V(0f, -1f)) to Ik(V(0.42f, -0.12f), V(0f, -1f))
            Pose(hip, torso, legs.first, legs.second, an, af)
        }, { sk, s, _ ->
            if (s.style == "machine") listOf(pad(sk.hip + V(-0.08f, 0.05f), sk.hip + V(0.14f, 0.05f)), pad(sk.neck + V(0.12f, 0.06f), sk.neck + V(0.12f, 0.24f)), Seg(sk.hip + V(0.02f, 0.08f), V(sk.hip.x + 0.02f, 0f), 0.025f))
            else listOf(Seg(sk.wristN, V(0.62f, -0.16f), 0.008f, dim = false), pulley(V(0.62f, -0.16f)), Seg(V(-0.35f, -0.14f), V(0.5f, -0.14f), 0.05f), Seg(V(0.47f, -0.05f), V(0.47f, -0.24f), 0.03f))
        }),
        Move.FACE_PULL to Template(false, true, 2.4f, { p, _ ->
            val e = pingPong(p)
            val (ln, lf) = feet(0.06f, -0.10f)
            val hip = V(-0.02f, Rig.STAND_Y + 0.01f)
            val n = neckOf(hip, 176f)
            val t = lerpV(n + V(0.30f, -0.04f), n + V(0.06f, -0.09f), e)
            val (an, af) = armsTo(t, V(-0.4f, -1f), V(-0.01f, 0f))
            Pose(hip, 176f, ln, lf, an, af)
        }, { sk, s, _ -> if (s.prop == Prop.BAND) listOf(Seg(sk.wristN, V(0.62f, -0.86f), 0.012f, dim = false)) else listOf(Seg(sk.wristN, V(0.62f, -0.86f), 0.008f, dim = false), pulley(V(0.62f, -0.86f))) + stack(0.66f) }),
        Move.CURL to Template(false, true, 2.4f, { p, s ->
            val e = pingPong(p)
            val (ln, lf) = feet()
            when (s.style) {
                "preacher" -> {
                    val hip = V(-0.04f, -0.31f); val n = neckOf(hip, 165f)
                    Pose(hip, 165f, Ik(V(0.28f, -AH), KNEE_FWD), Ik(V(0.25f, -AH), KNEE_FWD), Ang(42f, lerpF(70f, 168f, e)), Ang(40f, lerpF(68f, 166f, e))).also { n.x }
                }
                "incline" -> { val hip = V(-0.02f, -0.31f); Pose(hip, 205f, Ik(V(0.30f, -AH), KNEE_FWD), Ik(V(0.27f, -AH), KNEE_FWD), Ang(-8f, lerpF(-6f, 132f, e)), Ang(-10f, lerpF(-8f, 130f, e))) }
                "concentration" -> { val hip = V(-0.04f, -0.31f); Pose(hip, 140f, Ik(V(0.30f, -AH), KNEE_FWD), Ik(V(0.27f, -AH), KNEE_FWD), Ang(12f, lerpF(12f, 150f, e)), Ang(40f, 60f)) }
                "spider" -> { val hip = V(-0.15f, -0.50f); Pose(hip, 128f, Ik(V(-0.05f, -AH), KNEE_FWD), Ik(V(-0.08f, -AH), KNEE_FWD), Ang(2f, lerpF(2f, 124f, e)), Ang(0f, lerpF(0f, 122f, e))) }
                "wrist" -> { val hip = V(-0.04f, -0.31f); Pose(hip, 150f, Ik(V(0.30f, -AH), KNEE_FWD), Ik(V(0.27f, -AH), KNEE_FWD), Ang(30f, lerpF(78f, 104f, e)), Ang(28f, lerpF(76f, 102f, e))) }
                "machine" -> { val hip = V(-0.04f, -0.31f); Pose(hip, 168f, Ik(V(0.28f, -AH), KNEE_FWD), Ik(V(0.25f, -AH), KNEE_FWD), Ang(48f, lerpF(74f, 170f, e)), Ang(46f, lerpF(72f, 168f, e))) }
                else -> Pose(V(-0.01f, Rig.STAND_Y), 179f, ln, lf, Ang(lerpF(4f, 12f, e), lerpF(6f, 152f, e)), Ang(lerpF(2f, 10f, e), lerpF(4f, 150f, e)))
            }
        }, { sk, s, _ ->
            when (s.style) {
                "preacher", "machine" -> listOf(pad(sk.elbowN + V(-0.04f, 0.035f), sk.shN + V(0.03f, 0.10f)), pad(sk.hip + V(-0.08f, 0.05f), sk.hip + V(0.12f, 0.05f)), Seg(sk.hip + V(0.02f, 0.08f), V(sk.hip.x + 0.02f, 0f), 0.025f))
                "incline" -> { val b = sk.hip + V(0.05f, 0.05f); listOf(pad(b, b + dirOf(205f) * 0.42f), pad(sk.hip + V(-0.04f, 0.05f), sk.hip + V(0.16f, 0.05f)), Seg(b, V(b.x, 0f), 0.025f)) }
                "concentration", "wrist" -> listOf(pad(sk.hip + V(-0.12f, 0.05f), sk.hip + V(0.12f, 0.05f)), Seg(sk.hip + V(0f, 0.08f), V(sk.hip.x, 0f), 0.025f))
                "spider" -> { val b = V(0.02f, -0.36f); listOf(pad(b, b + dirOf(128f) * 0.40f), Seg(b, V(b.x, 0f), 0.025f)) }
                "cable" -> listOf(Seg(sk.wristN, V(0.18f, -0.02f), 0.008f, dim = false), pulley(V(0.18f, -0.02f)))
                else -> emptyList()
            }
        }),
        Move.PUSHDOWN to Template(false, true, 2.2f, { p, s ->
            val e = pingPong(p)
            val seated = s.style == "machine"
            val hip = if (seated) V(-0.03f, -0.31f) else V(-0.03f, Rig.STAND_Y + 0.01f)
            val torso = if (seated) 176f else 170f
            val (ln, lf) = if (seated) Ik(V(0.30f, -AH), KNEE_FWD) to Ik(V(0.27f, -AH), KNEE_FWD) else feet()
            Pose(hip, torso, ln, lf, Ang(8f, lerpF(138f, 8f, e)), Ang(6f, lerpF(136f, 6f, e)))
        }, { sk, s, _ -> if (s.style == "machine") listOf(pad(sk.hip + V(-0.08f, 0.05f), sk.hip + V(0.14f, 0.05f)), pad(sk.elbowN + V(-0.03f, 0.03f), sk.elbowN + V(0.12f, 0.03f)), Seg(sk.hip + V(0.02f, 0.08f), V(sk.hip.x + 0.02f, 0f), 0.025f))
            else listOf(Seg(sk.wristN, V(0.24f, -1.12f), 0.008f, dim = false), pulley(V(0.24f, -1.12f))) + stack(0.30f) }),
        Move.OVERHEAD_EXT to Template(false, true, 2.4f, { p, _ ->
            val e = pingPong(p)
            val (ln, lf) = feet(0.07f, -0.08f)
            Pose(V(-0.01f, Rig.STAND_Y), 178f, ln, lf, Ang(172f, lerpF(-24f, 176f, e)), Ang(170f, lerpF(-26f, 174f, e)))
        }, { sk, s, _ -> if (s.prop == Prop.CABLE) listOf(Seg(sk.wristN, V(-0.34f, -0.10f), 0.008f, dim = false), pulley(V(-0.34f, -0.10f))) else emptyList() }),
        Move.SKULLCRUSHER to Template(false, true, 2.6f, { p, _ ->
            val e = pingPong(p)
            val hip = V(0.02f, -0.36f)
            Pose(hip, -90f, Ik(V(0.40f, -AH), V(0f, -1f)), Ik(V(0.36f, -AH), V(0f, -1f)), Ang(-172f, lerpF(-176f, -64f, e)), Ang(-170f, lerpF(-174f, -62f, e)))
        }, { sk, _, _ -> val base = sk.hip + V(0.08f, 0.045f); listOf(pad(base, base + V(-0.46f, 0f)), Seg(base + V(-0.03f, 0.03f), V(base.x - 0.03f, 0f), 0.025f), Seg(base + V(-0.41f, 0.03f), V(base.x - 0.41f, 0f), 0.025f)) }),
        Move.KICKBACK to Template(false, true, 2.2f, { p, _ ->
            val e = pingPong(p)
            val (ln, lf) = feet(0.10f, -0.14f)
            val hip = V(-0.08f, -0.46f)
            Pose(hip, 112f, ln, lf, Ang(-64f, lerpF(0f, -66f, e)), Ik(neckOf(hip, 112f) + V(0.18f, 0.24f), ELB_DOWN), head = -16f)
        }, { _, _, _ -> benchFlat(0.18f, 0.55f, -0.40f) }),
        Move.LUNGE to Template(false, true, 3.0f, { p, s ->
            val e = pingPong(p)
            val split = s.style == "split"
            val hip = lerpV(V(0f, -0.47f), V(-0.01f, -0.29f), e)
            val back = if (split) V(-0.36f, -0.36f) else V(-0.22f, lerpF(-0.06f, -0.075f, e))
            val n = neckOf(hip, 178f)
            val arms = when (s.prop) {
                Prop.BARBELL -> armsTo(n + V(-0.05f, 0.03f), V(-0.3f, 1f))
                else -> Ang(4f, 4f) to Ang(-2f, -2f)
            }
            Pose(hip, 178f, Ik(V(0.21f, -AH), KNEE_FWD), Ik(back, V(0.4f, 1f)), arms.first, arms.second, toeF = if (split) null else V(back.x + 0.07f, 0f))
        }, { _, s, _ -> if (s.style == "split") benchFlat(-0.62f, -0.30f, -0.40f) else emptyList() }),
        Move.STEP_UP to Template(false, true, 3.0f, { p, _ ->
            val e = pingPong(p)
            val box = V(0.20f, -0.26f)
            val hip = lerpV(V(-0.02f, -0.44f), V(0.16f, -0.26f - (Rig.TH + Rig.SH) * 0.98f), e)
            val farFoot = lerpV(V(-0.06f, -AH), V(0.12f, -0.30f), e)
            Pose(hip, lerpF(166f, 178f, e), Ik(box + V(0f, -AH), KNEE_FWD), Ik(farFoot, KNEE_FWD), Ang(4f, 4f), Ang(-2f, -2f))
        }, { _, _, _ -> listOf(Seg(V(0.07f, -0.135f), V(0.40f, -0.135f), 0.26f, round = false)) }),
        Move.RAISE to Template(true, true, 2.6f, { p, s ->
            val e = pingPong(p)
            val (ln, lf) = Ang(3f, 2f) to Ang(3f, 2f)
            val hip = V(0f, Rig.STAND_Y)
            when (s.style) {
                "shrug" -> Pose(hip, 180f, ln, lf, Ang(5f, 3f), Ang(5f, 3f), shrug = e)
                "upright" -> Pose(hip, 180f, ln, lf, Ang(lerpF(8f, 100f, e), lerpF(-8f, -150f, e)), Ang(lerpF(8f, 100f, e), lerpF(-8f, -150f, e)))
                "apart", "rear" -> Pose(hip, 180f, ln, lf, Ang(lerpF(30f, 88f, e), lerpF(10f, 90f, e)), Ang(lerpF(30f, 88f, e), lerpF(10f, 90f, e)))
                "jack" -> Pose(V(0f, Rig.STAND_Y - 0.03f * sin(PI.toFloat() * e)), 180f, Ang(lerpF(2f, 18f, e), lerpF(2f, 16f, e)), Ang(lerpF(2f, 18f, e), lerpF(2f, 16f, e)),
                    Ang(lerpF(14f, 168f, e), lerpF(16f, 172f, e)), Ang(lerpF(14f, 168f, e), lerpF(16f, 172f, e)))
                "abduct" -> Pose(V(0f, -0.44f), 180f, Ang(lerpF(10f, 34f, e), lerpF(4f, 30f, e)), Ang(lerpF(10f, 34f, e), lerpF(4f, 30f, e)), Ang(25f, 10f), Ang(25f, 10f))
                "adduct" -> Pose(V(0f, -0.44f), 180f, Ang(lerpF(34f, 8f, e), lerpF(30f, 2f, e)), Ang(lerpF(34f, 8f, e), lerpF(30f, 2f, e)), Ang(25f, 10f), Ang(25f, 10f))
                "one" -> Pose(hip, 180f, ln, lf, Ang(lerpF(10f, 86f, e), lerpF(12f, 90f, e)), Ang(5f, 3f))
                "twist" -> Pose(V(0f, -0.28f), 180f, Ang(70f, 10f), Ang(70f, 10f), Ang(lerpF(20f, -30f, e), lerpF(-40f, -80f, e)), Ang(lerpF(30f, -20f, e), lerpF(-70f, -40f, e)))
                else -> Pose(hip, 180f, ln, lf, Ang(lerpF(12f, 84f, e), lerpF(14f, 88f, e)), Ang(lerpF(12f, 84f, e), lerpF(14f, 88f, e)))
            }
        }, { sk, s, _ ->
            when (s.style) {
                "abduct", "adduct" -> listOf(pad(sk.hip + V(-0.14f, 0.05f), sk.hip + V(0.14f, 0.05f)), Seg(V(0f, sk.hip.y + 0.08f), V(0f, 0f), 0.03f))
                "twist" -> listOf(Seg(V(-0.4f, 0.012f), V(0.4f, 0.012f), 0.01f))
                "upright" -> listOf(Seg(sk.wristN + V(0.06f, 0f), sk.wristF + V(-0.06f, 0f), 0.014f, dim = false))
                else -> if (s.prop == Prop.CABLE) listOf(Seg(sk.wristN, V(-0.30f, -0.02f), 0.008f, dim = false), pulley(V(-0.30f, -0.02f)))
                    else if (s.prop == Prop.BAND) listOf(Seg(sk.wristN, sk.wristF, 0.012f, dim = false)) else emptyList()
            }
        }),
        Move.FLY to Template(true, true, 2.8f, { p, s ->
            val e = pingPong(p)
            val (ln, lf) = Ang(3f, 2f) to Ang(3f, 2f)
            val hip = V(0f, Rig.STAND_Y)
            if (s.style == "deck") Pose(V(0f, -0.44f), 180f, Ang(60f, 6f), Ang(60f, 6f), Ang(lerpF(84f, 46f, e), lerpF(172f, 150f, e)), Ang(lerpF(84f, 46f, e), lerpF(172f, 150f, e)))
            else Pose(hip, 180f, ln, lf, Ang(lerpF(86f, 42f, e), lerpF(96f, -22f, e)), Ang(lerpF(86f, 42f, e), lerpF(96f, -22f, e)))
        }, { sk, s, _ ->
            when {
                s.prop == Prop.CABLE -> { val hi = if (s.style == "low") 0.0f else -1.05f; listOf(Seg(sk.wristN, V(0.55f, hi), 0.008f, dim = false), Seg(sk.wristF, V(-0.55f, hi), 0.008f, dim = false), pulley(V(0.55f, hi)), pulley(V(-0.55f, hi))) }
                s.style == "deck" -> listOf(pad(sk.hip + V(-0.14f, 0.05f), sk.hip + V(0.14f, 0.05f)), Seg(V(0f, sk.hip.y + 0.08f), V(0f, 0f), 0.03f), Seg(V(0f, sk.hip.y), V(0f, sk.neck.y - 0.08f), 0.06f))
                else -> emptyList()
            }
        }),
        Move.ARM_ARC to Template(false, true, 2.8f, { p, s ->
            val e = pingPong(p)
            when (s.style) {
                "pullover" -> Pose(V(0.02f, -0.36f), -90f, Ik(V(0.40f, -AH), V(0f, -1f)), Ik(V(0.36f, -AH), V(0f, -1f)), Ang(lerpF(-176f, -96f, e), lerpF(-176f, -94f, e)), Ang(lerpF(-174f, -94f, e), lerpF(-174f, -92f, e)))
                // v1.0.1 "swing" (racket, bat, stick, club) = the chop arc without the cable
                "chop", "swing" -> { val (ln, lf) = feet(0.08f, -0.12f); Pose(V(-0.02f, Rig.STAND_Y + 0.03f), lerpF(178f, 150f, e), ln, lf, Ang(lerpF(150f, 30f, e), lerpF(152f, 32f, e)), Ang(lerpF(150f, 30f, e), lerpF(152f, 32f, e))) }
                "ropes" -> { val (ln, lf) = feet(0.08f, -0.12f); val w = sin(2f * PI.toFloat() * p * 2f)
                    Pose(V(-0.10f, -0.40f), 150f, ln, lf, Ang(40f + 18f * w, 80f + 20f * w), Ang(40f - 18f * w, 80f - 20f * w)) }
                else -> { val (ln, lf) = feet(); Pose(V(-0.01f, Rig.STAND_Y), 179f, ln, lf, Ang(lerpF(6f, 96f, e), lerpF(8f, 98f, e)), Ang(lerpF(4f, 94f, e), lerpF(6f, 96f, e))) }
            }
        }, { sk, s, _ ->
            when (s.style) {
                "pullover" -> { val base = sk.hip + V(0.08f, 0.045f); listOf(pad(base, base + V(-0.46f, 0f)), Seg(base + V(-0.03f, 0.03f), V(base.x - 0.03f, 0f), 0.025f), Seg(base + V(-0.41f, 0.03f), V(base.x - 0.41f, 0f), 0.025f)) }
                "chop" -> listOf(Seg(sk.wristN, V(-0.40f, -1.08f), 0.008f, dim = false), pulley(V(-0.40f, -1.08f)))
                "ropes" -> listOf(Seg(sk.wristN, V(0.75f, -0.02f), 0.012f, dim = false), Seg(sk.wristF, V(0.75f, -0.02f), 0.012f, dim = false))
                else -> emptyList()
            }
        }),
        Move.PUSHUP to Template(false, true, 2.4f, { p, s ->
            val e = pingPong(p)
            val hands = when (s.style) { "incline" -> V(0.30f, -0.30f); else -> V(0.30f, 0f) }
            val ankle = V(-0.47f, -AH)
            when (s.style) {
                "pike", "hspu" -> {
                    val hip = lerpV(V(-0.06f, -0.56f), V(-0.04f, -0.46f), e)
                    val torso = if (s.style == "hspu") 8f else 52f
                    val hh = if (s.style == "hspu") V(0.02f, 0f) else V(0.30f, 0f)
                    val legs = if (s.style == "hspu") Ang(176f, 178f) to Ang(172f, 176f) else Ik(V(-0.30f, -AH), V(1f, -1f)) to Ik(V(-0.32f, -AH), V(1f, -1f))
                    Pose(if (s.style == "hspu") lerpV(V(0f, -0.62f), V(0f, -0.48f), e) else hip, torso, legs.first, legs.second, Ik(hh, V(-1f, -0.4f)), Ik(hh + V(-0.02f, 0f), V(-1f, -0.4f)), head = 0f)
                }
                "climber" -> {
                    val (hip, torso) = line(ankle, V(0.30f, -0.31f))
                    val ph = sin(2f * PI.toFloat() * p)
                    val kneeIn = V(-0.10f, -0.10f)
                    Pose(hip, torso, Ik(lerpV(ankle, kneeIn, (ph * 0.5f + 0.5f)), V(0f, 1f)), Ik(lerpV(ankle, kneeIn, (-ph * 0.5f + 0.5f)), V(0f, 1f)), Ik(hands, V(-1f, -1f)), Ik(hands + V(-0.02f, 0f), V(-1f, -1f)))
                }
                else -> {
                    val shTop = hands + V(-0.02f, -0.305f)
                    val shBot = hands + V(-0.05f, -0.09f)
                    val (hip, torso) = line(ankle, lerpV(shTop, shBot, e))
                    val hint = if (s.style == "diamond") V(0.2f, -1f) else V(-1f, -1f)
                    Pose(hip, torso, Ik(ankle, V(0f, 1f)), Ik(ankle + V(0.015f, 0f), V(0f, 1f)), Ik(hands, hint), Ik(hands + V(-0.02f, 0f), hint), toeN = V(-0.40f, 0f), toeF = V(-0.39f, 0f))
                }
            }
        }, { _, s, _ -> if (s.style == "incline") benchFlat(0.18f, 0.48f, -0.32f) else listOf(floor(-0.6f, 0.5f)) }),
        Move.DIP to Template(false, false, 2.6f, { p, s ->
            val e = pingPong(p)
            if (s.style == "bench") {
                val hands = V(-0.14f, -0.40f)
                val hip = lerpV(V(-0.10f, -0.40f), V(-0.10f, -0.24f), e)
                Pose(hip, 176f, Ik(V(0.40f, -AH), KNEE_FWD), Ik(V(0.37f, -AH), KNEE_FWD), Ik(hands, V(-1f, 0f)), Ik(hands + V(-0.02f, 0f), V(-1f, 0f)))
            } else {
                val bars = V(0.04f, -0.66f)
                val hip = lerpV(V(-0.01f, bars.y - 0.305f + Rig.TO), V(-0.05f, bars.y - 0.13f + Rig.TO), e)
                Pose(hip, lerpF(176f, 160f, e), Ang(14f, -70f), Ang(8f, -80f), Ik(bars, V(-1f, 0.2f)), Ik(bars + V(-0.02f, 0f), V(-1f, 0.2f)))
            }
        }, { sk, s, _ -> if (s.style == "bench") benchFlat(-0.42f, -0.10f, -0.42f) else listOf(Seg(V(-0.18f, -0.66f), V(0.26f, -0.66f), 0.025f, dim = false), Seg(V(0.2f, -0.66f), V(0.2f, 0f), 0.02f)) }),
        Move.PLANK to Template(false, true, 4.0f, { p, s ->
            val b = 0.006f * sin(2f * PI.toFloat() * p)
            when (s.style) {
                "hollow" -> Pose(V(0f, -0.08f + b), -96f, Ang(98f, 98f), Ang(100f, 100f), Ang(-120f, -125f), Ang(-118f, -123f), head = -20f)
                "deadbug" -> { val e = pingPong(p); Pose(V(0f, -0.06f), -90f, Ang(lerpF(180f, 110f, e), lerpF(90f, 106f, e)), Ang(180f, 90f), Ang(lerpF(178f, -110f, e), lerpF(178f, -112f, e)), Ang(178f, 178f)) }
                else -> {
                    val elbows = V(0.28f, 0f); val ankle = V(-0.50f, -AH)
                    val (hip, torso) = line(ankle, V(0.28f, -0.165f + b))
                    Pose(hip, torso, Ik(ankle, V(0f, 1f)), Ik(ankle + V(0.015f, 0f), V(0f, 1f)), Ang(4f, 90f), Ang(2f, 90f), toeN = V(-0.43f, 0f), toeF = V(-0.42f, 0f)).also { elbows.x }
                }
            }
        }, { _, _, _ -> listOf(floor(-0.65f, 0.5f)) }),
        Move.CRUNCH to Template(false, true, 2.4f, { p, s ->
            val e = pingPong(p)
            when (s.style) {
                "cable" -> { val hip = V(-0.02f, -0.27f); val torso = lerpF(160f, 82f, e)
                    Pose(hip, torso, Ang(-2f, -90f), Ang(-4f, -90f), Ang(torso - 150f, torso - 170f), Ang(torso - 152f, torso - 172f), head = 20f * e) }
                "machine" -> { val hip = V(-0.02f, -0.31f); val torso = lerpF(176f, 128f, e)
                    Pose(hip, torso, Ik(V(0.30f, -AH), KNEE_FWD), Ik(V(0.27f, -AH), KNEE_FWD), Ang(torso - 170f, torso + 10f), Ang(torso - 172f, torso + 8f)) }
                "bicycle" -> { val ph = sin(2f * PI.toFloat() * p); val torso = -112f
                    Pose(V(0f, -0.06f), torso, Ang(150f + 40f * ph, 95f + 10f * ph), Ang(150f - 40f * ph, 95f - 10f * ph), Ang(torso - 150f, torso + 160f), Ang(torso - 150f, torso + 160f), head = -10f) }
                else -> {
                    val top = when (s.style) { "situp" -> -168f; "decline" -> -165f; else -> -124f }
                    val torso = lerpF(-92f, top, e)
                    val hip = if (s.style == "decline") V(0.02f, -0.42f) else V(0f, -0.07f)
                    val feetT = if (s.style == "decline") V(0.44f, -0.62f) else V(0.30f, -AH)
                    Pose(hip, torso, Ik(feetT, V(0f, -1f)), Ik(feetT + V(-0.03f, 0f), V(0f, -1f)), Ang(torso - 155f, torso + 150f), Ang(torso - 157f, torso + 148f), head = lerpF(0f, -16f, e))
                }
            }
        }, { sk, s, _ -> when (s.style) {
            "cable" -> listOf(Seg(sk.wristN, V(0.10f, -1.10f), 0.008f, dim = false), pulley(V(0.10f, -1.10f)), floor(-0.5f, 0.4f))
            "machine" -> listOf(pad(sk.hip + V(-0.08f, 0.05f), sk.hip + V(0.14f, 0.05f)), Seg(sk.hip + V(0.02f, 0.08f), V(sk.hip.x + 0.02f, 0f), 0.025f))
            "decline" -> { val b = sk.hip + V(0.0f, 0.045f); listOf(pad(b + V(-0.36f, 0.12f), b + V(0.42f, -0.18f)), Seg(b, V(b.x, 0f), 0.025f)) }
            else -> listOf(floor(-0.55f, 0.5f))
        } }),
        Move.LEG_RAISE to Template(false, false, 2.8f, { p, s ->
            val e = pingPong(p)
            if (s.style == "lying") Pose(V(0f, -0.06f), -90f, Ang(lerpF(92f, 178f, e), lerpF(92f, 178f, e)), Ang(lerpF(94f, 176f, e), lerpF(94f, 176f, e)), Ang(-6f, -4f), Ang(-8f, -6f))
            else {
                val bar = V(0.02f, -1.02f)
                val hip = V(-0.01f, bar.y + (Rig.UA + Rig.FA) * 0.995f + Rig.TO)
                val legs = if (s.style == "knee") Ang(lerpF(4f, 104f, e), lerpF(-4f, 8f, e)) else Ang(lerpF(4f, 92f, e), lerpF(2f, 92f, e))
                Pose(hip, lerpF(180f, 188f, e), legs, Ang(legs.a1 - 3f, legs.a2 - 3f), Ik(bar, V(0.3f, 1f)), Ik(bar + V(-0.02f, 0f), V(0.3f, 1f)))
            }
        }, { _, s, _ -> if (s.style == "lying") listOf(floor(-0.55f, 0.55f)) else listOf(Seg(V(-0.30f, -1.02f), V(0.34f, -1.02f), 0.02f, dim = false), Seg(V(-0.26f, -1.02f), V(-0.26f, 0f), 0.02f)) }),
        Move.HIP_THRUST to Template(false, true, 2.6f, { p, s ->
            val e = pingPong(p)
            val bridge = s.style == "bridge"
            val sh = if (bridge) V(-0.34f, -0.05f) else V(-0.34f, -0.30f)
            val hip = lerpV(if (bridge) V(-0.03f, -0.06f) else V(-0.05f, -0.13f), if (bridge) V(0f, -0.21f) else V(0f, -0.31f), e)
            val torso = angleOf(sh - hip)
            Pose(hip, torso, Ik(V(0.30f, -AH), V(0f, -1f)), Ik(V(0.27f, -AH), V(0f, -1f)), Ik(hip + V(0.02f, -0.02f), V(0f, -1f)), Ik(hip + V(0.0f, -0.02f), V(0f, -1f)), head = -30f)
        }, { _, s, _ -> if (s.style == "bridge") listOf(floor(-0.55f, 0.45f)) else benchFlat(-0.62f, -0.30f, -0.30f) }),
        Move.GLUTE_KICK to Template(false, true, 2.4f, { p, _ ->
            val e = pingPong(p)
            val hip = V(-0.02f, Rig.STAND_Y + 0.02f)
            Pose(hip, 160f, Ang(lerpF(6f, -48f, e), lerpF(-8f, -40f, e)), Ik(V(-0.02f, -AH), KNEE_FWD), Ang(30f, 40f), Ang(28f, 38f))
        }, { sk, _, _ -> listOf(Seg(sk.ankleN, V(0.45f, -0.03f), 0.008f, dim = false), pulley(V(0.45f, -0.03f))) }),
        Move.CALF_RAISE to Template(false, true, 1.8f, { p, s ->
            val e = pingPong(p)
            val lift = 0.05f * e
            if (s.style == "seated") Pose(V(-0.24f, -0.31f), 176f, Ik(V(0f, -AH - lift), V(0f, -1f)), Ik(V(-0.03f, -AH - lift), V(0f, -1f)), Ang(30f, 70f), Ang(28f, 68f), toeN = V(0.07f, 0f), toeF = V(0.04f, 0f))
            else Pose(V(-0.01f, Rig.STAND_Y - lift), 179f, Ik(V(0.035f, -AH - lift), KNEE_FWD), Ik(V(-0.035f, -AH - lift), KNEE_FWD), Ang(4f, 6f), Ang(-4f, -2f), toeN = V(0.105f, 0f), toeF = V(0.035f, 0f))
        }, { sk, s, _ -> if (s.style == "seated") listOf(pad(sk.hip + V(-0.08f, 0.05f), sk.hip + V(0.14f, 0.05f)), pad(sk.kneeN + V(-0.04f, -0.05f), sk.kneeN + V(0.08f, -0.05f))) else listOf(Seg(V(-0.05f, 0.03f), V(0.16f, 0.03f), 0.05f)) }),
        Move.LEG_PRESS to Template(false, true, 2.8f, { p, s ->
            val e = pingPong(p)
            val hip = V(-0.05f, -0.30f)
            val calf = s.style == "calf"
            val t = if (calf) V(0.37f, -0.70f) + V(0.02f, -0.02f) * e else lerpV(V(0.20f, -0.52f), V(0.36f, -0.72f), e)
            val single = s.style == "single"
            Pose(hip, -132f, Ik(t, V(0f, -1f)), if (single) Ang(150f, 60f) else Ik(t + V(-0.02f, 0.01f), V(0f, -1f)), Ang(10f, 50f), Ang(8f, 48f))
        }, { sk, _, _ ->
            val f = sk.ankleN
            listOf(pad(sk.hip + V(0.10f, 0.05f), sk.hip + V(0.10f, 0.05f) + dirOf(-132f) * 0.48f), Seg(f + V(0.06f, 0.06f), f + V(-0.06f, -0.08f), 0.03f, dim = false), Seg(sk.hip + V(0.05f, 0.08f), V(sk.hip.x + 0.05f, 0f), 0.03f))
        }),
        Move.LEG_EXT to Template(false, true, 2.4f, { p, _ ->
            val e = pingPong(p)
            Pose(V(-0.04f, -0.36f), 172f, Ang(90f, lerpF(6f, 86f, e)), Ang(88f, lerpF(4f, 84f, e)), Ang(8f, 40f), Ang(6f, 38f))
        }, { sk, _, _ -> listOf(pad(sk.hip + V(-0.08f, 0.05f), sk.hip + V(0.22f, 0.05f)), pad(sk.hip + V(-0.08f, 0.03f), sk.neck + V(-0.08f, -0.02f)), Disc(sk.ankleN + V(0f, -0.03f), 0.03f, dim = true), Seg(sk.hip + V(0.04f, 0.08f), V(sk.hip.x + 0.04f, 0f), 0.03f)) }),
        Move.LEG_CURL to Template(false, true, 2.4f, { p, s ->
            val e = pingPong(p)
            if (s.style == "lying") Pose(V(0f, -0.34f), 90f, Ang(-90f, lerpF(-92f, 164f, e)), Ang(-90f, lerpF(-92f, 162f, e)), Ang(176f, 176f).let { Ang(0f, 90f) }, Ang(0f, 88f), head = -10f)
            else Pose(V(-0.04f, -0.36f), 168f, Ang(90f, lerpF(80f, -14f, e)), Ang(88f, lerpF(78f, -16f, e)), Ang(8f, 40f), Ang(6f, 38f))
        }, { sk, s, _ -> if (s.style == "lying") listOf(pad(V(-0.30f, -0.29f), V(0.40f, -0.29f)), Disc(sk.ankleN + V(0f, -0.03f), 0.03f, dim = true), Seg(V(0.05f, -0.26f), V(0.05f, 0f), 0.03f))
            else listOf(pad(sk.hip + V(-0.08f, 0.05f), sk.hip + V(0.22f, 0.05f)), pad(sk.hip + V(-0.08f, 0.03f), sk.neck + V(-0.08f, -0.02f)), Disc(sk.ankleN + V(0.03f, 0f), 0.03f, dim = true), Seg(sk.hip + V(0.04f, 0.08f), V(sk.hip.x + 0.04f, 0f), 0.03f)) }),
        Move.NORDIC to Template(false, true, 3.2f, { p, _ ->
            val e = pingPong(p)
            val knee = V(0f, -0.04f)
            val thigh = lerpF(0f, -62f, e)
            val hip = knee - dirOf(thigh) * Rig.TH
            Pose(hip, thigh + 180f, Ang(thigh, -90f), Ang(thigh, -90f), Ang(thigh + 150f, thigh + 120f), Ang(thigh + 150f, thigh + 120f))
        }, { sk, _, _ -> listOf(floor(-0.4f, 0.6f), pad(sk.ankleN + V(-0.03f, -0.04f), sk.ankleN + V(0.03f, -0.04f))) }),
        Move.BACK_EXT to Template(false, false, 2.8f, { p, s ->
            val e = pingPong(p)
            val hip = V(0f, -0.62f)
            if (s.style == "reverse") Pose(V(0f, -0.62f), 92f, Ang(lerpF(-4f, -88f, e), lerpF(-4f, -88f, e)), Ang(lerpF(-2f, -86f, e), lerpF(-2f, -86f, e)), Ang(-4f, 0f), Ang(-2f, 2f))
            else Pose(hip, lerpF(48f, 132f, e), Ang(-48f, -48f), Ang(-50f, -50f), Ang(lerpF(48f, 132f, e) - 150f, lerpF(48f, 132f, e) + 160f), Ang(lerpF(48f, 132f, e) - 150f, lerpF(48f, 132f, e) + 160f))
        }, { sk, s, _ -> if (s.style == "reverse") listOf(pad(sk.hip + V(-0.0f, 0.045f), sk.hip + V(0.4f, 0.045f)), Seg(V(0.2f, -0.57f), V(0.2f, 0f), 0.03f))
            else listOf(pad(sk.hip + V(0.02f, 0.05f), sk.hip + V(-0.10f, 0.12f)), Seg(V(-0.1f, -0.5f), V(-0.35f, 0f), 0.025f), Disc(sk.ankleN + V(0.03f, -0.03f), 0.03f, dim = true)) }),
        Move.RUN to Template(false, false, 0.75f, { p, s ->
            val walk = s.style == "walk" || s.style == "walk_tm" || s.style == "incline" || s.style == "stairs" || s.style == "elliptical" || s.style == "carry"
            val tw = 2f * PI.toFloat()
            fun leg(ph: Float): Ang {
                val sn = sin(tw * ph)
                val th = (if (walk) 24f else 36f) * sn + (if (s.style == "stairs") 25f else 0f)
                val bend = if (walk) 8f + 22f * (0.5f + 0.5f * cos(tw * ph + 1.6f)) else 20f + 62f * (0.5f + 0.5f * cos(tw * ph + 1.2f))
                return Ang(th, th - bend)
            }
            fun arm(ph: Float): Ang {
                val sn = sin(tw * ph)
                return if (s.style == "carry") Ang(2f, 2f) else if (s.style == "elliptical") Ang(30f + 20f * sn, 80f + 10f * sn)
                    else Ang(-(if (walk) 22f else 38f) * sn, -(if (walk) 22f else 38f) * sn + (if (walk) 25f else 90f))
            }
            val bob = (if (walk) 0.012f else 0.03f) * abs(sin(tw * p))
            val lean = when (s.style) { "sled" -> 128f; "swim" -> 90f; else -> if (walk) 178f else 170f }
            if (s.style == "swim") {
                val a = (p * 360f) % 360f
                Pose(V(0f, -0.30f), 90f, Ang(-90f + 8f * sin(tw * p * 2), -90f + 12f * sin(tw * p * 2)), Ang(-90f - 8f * sin(tw * p * 2), -90f - 12f * sin(tw * p * 2)), Ang(90f - a, 90f - a), Ang(-90f - a, -90f - a), head = -20f)
            } else if (s.style == "sled") {
                Pose(V(-0.12f, -0.40f + bob), lean, leg(p).let { Ang(it.a1 - 30f, it.a2 - 30f) }, leg(p + 0.5f).let { Ang(it.a1 - 30f, it.a2 - 30f) }, Ik(V(0.34f, -0.62f), V(-1f, 0.3f)), Ik(V(0.32f, -0.62f), V(-1f, 0.3f)), head = -10f)
            } else Pose(V(0f, Rig.STAND_Y + 0.01f - bob), lean, leg(p), leg(p + 0.5f), arm(p + 0.5f), arm(p))
        }, { sk, s, p ->
            when (s.style) {
                "treadmill", "walk_tm", "incline" -> run {
                    val y = (sk.ankleN.y.coerceAtLeast(sk.ankleF.y)) + 0.04f
                    val tilt = if (s.style == "incline") -0.06f else 0f
                    listOf(Seg(V(-0.42f, y - tilt), V(0.42f, y + tilt), 0.035f), Seg(V(0.36f, y + tilt), V(0.30f, Rig.STAND_Y - 0.14f), 0.02f), Seg(V(0.30f, Rig.STAND_Y - 0.14f), V(0.18f, Rig.STAND_Y - 0.14f), 0.025f))
                }
                "stairs" -> { val y = sk.ankleN.y.coerceAtLeast(sk.ankleF.y) + 0.02f; val o = (p * 0.16f) % 0.16f
                    (0..3).map { i -> Seg(V(-0.3f + i * 0.16f, y + 0.12f - i * 0.08f + o * 0.5f), V(-0.14f + i * 0.16f, y + 0.12f - i * 0.08f + o * 0.5f), 0.02f) } }
                "sled" -> listOf(Seg(V(0.36f, -0.66f), V(0.36f, -0.05f), 0.03f, dim = false), Seg(V(0.3f, -0.05f), V(0.7f, -0.05f), 0.05f))
                "elliptical" -> listOf(Seg(sk.wristN, V(0.24f, -0.14f), 0.02f), Seg(V(-0.3f, sk.ankleN.y + 0.05f), V(0.3f, sk.ankleN.y + 0.03f), 0.02f))
                else -> emptyList()
            }
        }),
        Move.BIKE to Template(false, false, 1.0f, { p, _ ->
            val crank = V(0.10f, -0.26f); val r = 0.095f
            val a = 2f * PI.toFloat() * p
            val fN = crank + V(cos(a) * r, sin(a) * r)
            val fF = crank + V(cos(a + PI.toFloat()) * r, sin(a + PI.toFloat()) * r)
            Pose(V(-0.10f, -0.66f), 136f, Ik(fN, V(1f, -1f)), Ik(fF, V(1f, -1f)), Ik(V(0.34f, -0.86f), ELB_DOWN), Ik(V(0.32f, -0.86f), ELB_DOWN), head = -12f)
        }, { _, s, p ->
            val crank = V(0.10f, -0.26f)
            val l = mutableListOf<Shape>(Seg(V(-0.16f, -0.64f), V(0.02f, -0.64f), 0.03f), Seg(V(-0.08f, -0.62f), crank, 0.025f), Seg(crank, V(0.32f, -0.80f), 0.025f), Seg(V(0.30f, -0.86f), V(0.38f, -0.86f), 0.025f),
                Disc(crank, 0.03f, ring = true, dim = true))
            if (s.style == "outdoor") { l += Disc(V(-0.32f, -0.18f), 0.18f, ring = true, dim = true); l += Disc(V(0.48f, -0.18f), 0.18f, ring = true, dim = true) }
            else l += listOf(Seg(V(-0.30f, 0f), V(0.48f, 0f), 0.03f), Seg(crank, V(0.0f, 0f), 0.025f))
            l.also { p.hashCode() }
        }),
        Move.ROWER to Template(false, false, 2.2f, { p, _ ->
            val tw = 2f * PI.toFloat()
            // drive (legs → back → arms) then recovery, with staggered easing
            val e = pingPong(p)
            val legs = (e * 1.4f).coerceIn(0f, 1f)
            val back = ((e - 0.25f) * 1.6f).coerceIn(0f, 1f)
            val arms = ((e - 0.55f) * 2.2f).coerceIn(0f, 1f)
            val hip = V(lerpF(0.04f, -0.24f, legs), -0.17f)
            val torso = lerpF(146f, 196f, back)
            val n = neckOf(hip, torso)
            val t = lerpV(n + V(0.29f, 0.05f), n + V(0.06f, 0.14f), arms)
            Pose(hip, torso, Ik(V(0.42f, -0.16f), V(0f, -1f)), Ik(V(0.40f, -0.16f), V(0f, -1f)), Ik(t, ELB_BACK), Ik(t + V(-0.01f, 0.01f), ELB_BACK)).also { tw.hashCode() }
        }, { sk, _, _ -> listOf(Seg(V(-0.45f, -0.10f), V(0.62f, -0.10f), 0.03f), Seg(sk.hip + V(-0.06f, 0.04f), sk.hip + V(0.06f, 0.04f), 0.05f), Seg(V(0.44f, -0.08f), V(0.44f, -0.26f), 0.03f), Seg(sk.wristN, V(0.60f, -0.22f), 0.008f, dim = false), Disc(V(0.62f, -0.22f), 0.06f, ring = true, dim = true)) }),
        Move.JUMP to Template(false, true, 1.6f, { p, s ->
            when (s.style) {
                "rope" -> {
                    val hop = 0.035f * abs(sin(2f * PI.toFloat() * p))
                    Pose(V(0f, Rig.STAND_Y - hop), 179f, Ik(V(0.02f, -AH - hop), KNEE_FWD), Ik(V(-0.02f, -AH - hop), KNEE_FWD), Ang(14f, 64f), Ang(10f, 60f), toeN = V(0.09f, -hop + 0.01f), toeF = V(0.05f, -hop + 0.01f))
                }
                "burpee" -> {
                    val standP = stand(armN = Ang(170f, 172f), armF = Ang(168f, 170f), hipY = Rig.STAND_Y - 0.04f)
                    val squatHip = V(-0.12f, -0.24f)
                    val squat = Pose(squatHip, 150f, Ik(V(0.035f, -AH), KNEE_FWD), Ik(V(-0.035f, -AH), KNEE_FWD), Ik(V(0.22f, 0f), ELB_BACK), Ik(V(0.20f, 0f), ELB_BACK))
                    val ankle = V(-0.47f, -AH); val (hp, tp) = line(ankle, V(0.20f, -0.30f))
                    val plank = Pose(hp, tp, Ik(ankle, V(0f, 1f)), Ik(ankle + V(0.015f, 0f), V(0f, 1f)), Ik(V(0.22f, 0f), ELB_BACK), Ik(V(0.20f, 0f), ELB_BACK))
                    keys(p, standP, squat, plank, squat)
                }
                else -> { // box jump
                    val crouch = Pose(V(-0.14f, -0.30f), 140f, Ik(V(0.03f, -AH), KNEE_FWD), Ik(V(-0.03f, -AH), KNEE_FWD), Ang(-40f, -30f), Ang(-42f, -32f))
                    val air = Pose(V(0.10f, -0.78f), 165f, Ang(70f, -20f), Ang(66f, -24f), Ang(150f, 150f), Ang(148f, 148f))
                    val land = Pose(V(0.22f, -0.30f - 0.32f), 150f, Ik(V(0.34f, -0.32f - AH), KNEE_FWD), Ik(V(0.30f, -0.32f - AH), KNEE_FWD), Ang(60f, 70f), Ang(58f, 68f))
                    val top = Pose(V(0.28f, -0.32f + Rig.STAND_Y), 179f, Ik(V(0.32f, -0.32f - AH), KNEE_FWD), Ik(V(0.26f, -0.32f - AH), KNEE_FWD), Ang(4f, 6f), Ang(-2f, 0f))
                    keys(p, crouch, air, land, top)
                }
            }
        }, { _, s, _ -> if (s.style == "box") listOf(Seg(V(0.14f, -0.16f), V(0.50f, -0.16f), 0.32f, round = false)) else if (s.style == "rope") emptyList() else listOf(floor(-0.6f, 0.5f)) }),
        Move.OLY to Template(false, true, 3.4f, { p, s ->
            val (ln, lf) = feet()
            fun barPose(hip: V, torso: Float, bar: V, hint: V, head: Float = 0f) = armsTo(bar, hint).let { (a, b) -> Pose(hip, torso, ln, lf, a, b, head) }
            val floorP = barPose(V(-0.15f, -0.36f), 112f, V(0.05f, -0.10f), ELB_BACK, -12f)
            val ext = barPose(V(0f, Rig.STAND_Y - 0.01f), 184f, V(0.06f, -0.48f), ELB_BACK)
            val n0 = neckOf(V(-0.1f, -0.33f), 152f)
            val rack = barPose(V(-0.1f, -0.33f), 152f, n0 + V(0.075f, 0.02f), V(1f, 0.6f))
            val nS = neckOf(V(-0.01f, Rig.STAND_Y), 178f)
            val standRack = barPose(V(-0.01f, Rig.STAND_Y), 178f, nS + V(0.075f, 0.02f), V(1f, 0.6f))
            val overhead = barPose(V(-0.01f, Rig.STAND_Y), 178f, nS + V(0f, -0.305f), V(1f, 0.2f))
            val n1 = neckOf(V(-0.14f, -0.30f), 160f)
            val ohSquat = barPose(V(-0.14f, -0.30f), 160f, n1 + V(-0.02f, -0.30f), V(1f, 0.2f))
            when (s.style) {
                "snatch" -> keys(p, floorP, ext, ohSquat, overhead)
                "thruster" -> keys(p, rack, standRack, overhead, standRack)
                "getup" -> {
                    val lie = Pose(V(0f, -0.07f), -90f, Ik(V(0.30f, -AH), V(0f, -1f)), Ang(90f, 90f), Ang(180f, 180f), Ang(-30f, -40f))
                    val sit = Pose(V(0f, -0.08f), -160f, Ik(V(0.30f, -AH), V(0f, -1f)), Ang(90f, 90f), Ang(180f, 180f), Ik(V(-0.25f, 0f), ELB_BACK))
                    val kneel = Pose(V(0f, -0.28f), 180f, Ik(V(0.22f, -AH), KNEE_FWD), Ang(0f, -90f), Ang(180f, 180f), Ang(10f, 10f))
                    val up = Pose(V(0f, Rig.STAND_Y), 179f, Ik(V(0.035f, -AH), KNEE_FWD), Ik(V(-0.035f, -AH), KNEE_FWD), Ang(180f, 180f), Ang(4f, 4f))
                    keys(p, lie, sit, kneel, up)
                }
                else -> keys(p, floorP, ext, rack, standRack)
            }
        }),
        Move.CARRY to Template(false, false, 0.9f, { p, s -> templates.getValue(Move.RUN).pose(p, s.copy(style = "carry")) }),
        Move.HANG to Template(false, false, 4f, { p, s -> templates.getValue(Move.PULLUP).pose(p, s.copy(style = "hang")) },
            { _, _, _ -> listOf(Seg(V(-0.30f, -1.02f), V(0.34f, -1.02f), 0.02f, dim = false), Seg(V(-0.26f, -1.02f), V(-0.26f, 0f), 0.02f)) }),
        Move.TWIST to Template(true, true, 1.6f, { p, s -> templates.getValue(Move.RAISE).pose(p, s.copy(style = "twist")) }),
        Move.ROLLOUT to Template(false, true, 3.0f, { p, _ ->
            val e = pingPong(p)
            val knee = V(-0.20f, -0.04f)
            val thigh = lerpF(-12f, -60f, e)
            val hip = knee - dirOf(thigh) * Rig.TH
            val wheel = V(lerpF(0.12f, 0.46f, e), -0.05f)
            val n = neckOf(hip, lerpF(150f, 104f, e))
            Pose(hip, angleOf(n - hip), Ang(thigh, -90f), Ang(thigh, -90f), Ik(wheel, V(0f, -1f)), Ik(wheel + V(-0.01f, 0f), V(0f, -1f)), head = -10f)
        }, { sk, _, _ -> listOf(Disc(sk.wristN + V(0f, 0.01f), 0.05f, ring = true, dim = false), floor(-0.5f, 0.7f)) }),
        Move.NECK to Template(false, true, 2.2f, { p, _ ->
            val e = pingPong(p)
            Pose(V(0.02f, -0.36f), -90f, Ik(V(0.40f, -AH), V(0f, -1f)), Ik(V(0.36f, -AH), V(0f, -1f)), Ang(-150f, -60f), Ang(-148f, -58f), head = lerpF(30f, -40f, e))
        }, { sk, _, _ -> val base = sk.hip + V(0.08f, 0.045f); listOf(pad(base, base + V(-0.36f, 0f)), Seg(base + V(-0.03f, 0.03f), V(base.x - 0.03f, 0f), 0.025f), Disc(sk.head + V(0f, -0.07f), 0.05f, ring = true, dim = false)) }),
    )

    /** Pose + skeleton + equipment for [spec] at phase p (0..1). */
    fun frame(spec: MoveSpec, p: Float): Pair<Skeleton, List<Shape>> {
        val t = templates.getValue(spec.move)
        val sk = Rig.solve(t.pose(((p % 1f) + 1f) % 1f, spec), t.front)
        return sk to (t.env(sk, spec, p) + held(sk, spec, t.front))
    }

    /** The held implement (bar, dumbbells…) at the hands. */
    private fun held(sk: Skeleton, s: MoveSpec, front: Boolean): List<Shape> {
        val wN = sk.wristN; val wF = sk.wristF
        return when (s.prop) {
            Prop.BARBELL, Prop.TRAP_BAR -> when {
                s.move == Move.HIP_THRUST -> listOf(Disc(sk.hip + V(0.01f, -0.10f), 0.10f, ring = true), Disc(sk.hip + V(0.01f, -0.10f), 0.02f))
                front -> listOf(Seg(wN + V(0.16f, 0f), wF + V(-0.16f, 0f), 0.016f, dim = false), Seg(wN + V(0.13f, -0.09f), wN + V(0.13f, 0.09f), 0.04f, dim = false), Seg(wF + V(-0.13f, -0.09f), wF + V(-0.13f, 0.09f), 0.04f, dim = false))
                else -> { val c = (wN + wF) * 0.5f; listOf(Disc(c, if (s.style == "ez") 0.075f else if (s.move == Move.BENCH) 0.085f else 0.095f, ring = true), Disc(c, 0.022f)) }
            }
            Prop.DUMBBELL -> if (front) listOf(Seg(wN + V(0f, -0.04f), wN + V(0f, 0.04f), 0.035f, dim = false), Seg(wF + V(0f, -0.04f), wF + V(0f, 0.04f), 0.035f, dim = false))
                else listOf(Disc(wN, 0.038f, ring = true), Disc(wF, 0.034f, ring = true))
            Prop.KETTLEBELL -> { val c = (wN + wF) * 0.5f + V(0f, 0.05f); listOf(Disc(c, 0.05f), Disc(c + V(0f, -0.055f), 0.025f, ring = true)) }
            Prop.PLATE -> if (s.move == Move.NECK) emptyList() else listOf(Disc((wN + wF) * 0.5f, 0.07f, ring = true))
            Prop.CABLE -> listOf(Disc(wN, 0.018f))
            Prop.BAND, Prop.NONE -> emptyList()
        }
    }

    // ------------------------------------------------------------------ mapping
    private fun propOf(equipment: String, id: String): Prop = when {
        id.contains("trap_bar") -> Prop.TRAP_BAR
        equipment == "Barbell" || equipment == "EZ Bar" || equipment == "Smith Machine" -> Prop.BARBELL
        equipment == "Dumbbell" -> Prop.DUMBBELL
        equipment == "Kettlebell" -> Prop.KETTLEBELL
        equipment == "Cable" -> Prop.CABLE
        equipment == "Band" -> Prop.BAND
        equipment == "Plate" -> Prop.PLATE
        else -> Prop.NONE
    }

    /** Explicit specs for bundled exercises whose id alone is ambiguous. */
    private val explicit: Map<String, MoveSpec> = mapOf(
        "bench_press_barbell" to MoveSpec(Move.BENCH, Prop.BARBELL), "bench_press_dumbbell" to MoveSpec(Move.BENCH, Prop.DUMBBELL),
        "incline_bench_press_barbell" to MoveSpec(Move.BENCH, Prop.BARBELL, "incline"), "incline_bench_press_dumbbell" to MoveSpec(Move.BENCH, Prop.DUMBBELL, "incline"),
        "decline_bench_press_barbell" to MoveSpec(Move.BENCH, Prop.BARBELL, "decline"),
        "bench_press_smith_machine" to MoveSpec(Move.BENCH, Prop.BARBELL, "smith"),
        "close_grip_bench_press_barbell" to MoveSpec(Move.BENCH, Prop.BARBELL, "close"),
        "chest_press_machine" to MoveSpec(Move.SEATED_PRESS, Prop.NONE, "machine"),
        "incline_chest_press_machine" to MoveSpec(Move.SEATED_PRESS, Prop.NONE, "machine"),
        "pec_deck_machine" to MoveSpec(Move.FLY, Prop.NONE, "deck"),
        "reverse_pec_deck_machine" to MoveSpec(Move.RAISE, Prop.NONE, "rear"),
        "cable_fly_crossover_cable" to MoveSpec(Move.FLY, Prop.CABLE),
        "low_cable_fly_cable" to MoveSpec(Move.FLY, Prop.CABLE, "low"),
        "chest_fly_dumbbell" to MoveSpec(Move.FLY, Prop.DUMBBELL),
        "incline_chest_fly_dumbbell" to MoveSpec(Move.FLY, Prop.DUMBBELL),
        "push_up" to MoveSpec(Move.PUSHUP), "incline_push_up" to MoveSpec(Move.PUSHUP, style = "incline"),
        "diamond_push_up" to MoveSpec(Move.PUSHUP, style = "diamond"), "pike_push_up" to MoveSpec(Move.PUSHUP, style = "pike"),
        "handstand_push_up" to MoveSpec(Move.PUSHUP, style = "hspu"),
        "chest_dip" to MoveSpec(Move.DIP), "triceps_dip" to MoveSpec(Move.DIP), "assisted_dip_machine" to MoveSpec(Move.DIP),
        "bench_dip" to MoveSpec(Move.DIP, style = "bench"),
        "pullover_dumbbell" to MoveSpec(Move.ARM_ARC, Prop.DUMBBELL, "pullover"),
        "overhead_press_barbell" to MoveSpec(Move.OHP, Prop.BARBELL), "push_press_barbell" to MoveSpec(Move.OHP, Prop.BARBELL, "push"),
        "seated_shoulder_press_dumbbell" to MoveSpec(Move.OHP, Prop.DUMBBELL, "seated"), "arnold_press_dumbbell" to MoveSpec(Move.OHP, Prop.DUMBBELL, "seated"),
        "shoulder_press_machine" to MoveSpec(Move.OHP, Prop.NONE, "seated"),
        "lateral_raise_dumbbell" to MoveSpec(Move.RAISE, Prop.DUMBBELL), "lateral_raise_cable" to MoveSpec(Move.RAISE, Prop.CABLE, "one"),
        "lateral_raise_machine" to MoveSpec(Move.RAISE, Prop.NONE), "front_raise_dumbbell" to MoveSpec(Move.ARM_ARC, Prop.DUMBBELL),
        "rear_delt_fly_dumbbell" to MoveSpec(Move.RAISE, Prop.DUMBBELL, "rear"),
        "face_pull_cable" to MoveSpec(Move.FACE_PULL, Prop.CABLE), "banded_face_pull_band" to MoveSpec(Move.FACE_PULL, Prop.BAND),
        "upright_row_barbell" to MoveSpec(Move.RAISE, Prop.NONE, "upright"),
        "shrug_barbell" to MoveSpec(Move.RAISE, Prop.BARBELL, "shrug"), "shrug_dumbbell" to MoveSpec(Move.RAISE, Prop.DUMBBELL, "shrug"),
        "triceps_pushdown_cable" to MoveSpec(Move.PUSHDOWN, Prop.CABLE), "triceps_rope_pushdown_cable" to MoveSpec(Move.PUSHDOWN, Prop.CABLE),
        "overhead_triceps_extension_cable" to MoveSpec(Move.OVERHEAD_EXT, Prop.CABLE), "overhead_triceps_extension_dumbbell" to MoveSpec(Move.OVERHEAD_EXT, Prop.DUMBBELL),
        "skullcrusher_ez_bar" to MoveSpec(Move.SKULLCRUSHER, Prop.BARBELL, "ez"), "skullcrusher_dumbbell" to MoveSpec(Move.SKULLCRUSHER, Prop.DUMBBELL),
        "triceps_kickback_dumbbell" to MoveSpec(Move.KICKBACK, Prop.DUMBBELL), "triceps_extension_machine" to MoveSpec(Move.PUSHDOWN, Prop.NONE, "machine"),
        "bicep_curl_barbell" to MoveSpec(Move.CURL, Prop.BARBELL), "bicep_curl_dumbbell" to MoveSpec(Move.CURL, Prop.DUMBBELL),
        "bicep_curl_ez_bar" to MoveSpec(Move.CURL, Prop.BARBELL, "ez"), "bicep_curl_cable" to MoveSpec(Move.CURL, Prop.CABLE, "cable"),
        "hammer_curl_dumbbell" to MoveSpec(Move.CURL, Prop.DUMBBELL), "rope_hammer_curl_cable" to MoveSpec(Move.CURL, Prop.CABLE, "cable"),
        "incline_curl_dumbbell" to MoveSpec(Move.CURL, Prop.DUMBBELL, "incline"), "preacher_curl_ez_bar" to MoveSpec(Move.CURL, Prop.BARBELL, "preacher"),
        "preacher_curl_machine" to MoveSpec(Move.CURL, Prop.NONE, "machine"), "concentration_curl_dumbbell" to MoveSpec(Move.CURL, Prop.DUMBBELL, "concentration"),
        "spider_curl_dumbbell" to MoveSpec(Move.CURL, Prop.DUMBBELL, "spider"), "reverse_curl_ez_bar" to MoveSpec(Move.CURL, Prop.BARBELL, "ez"),
        "wrist_curl_dumbbell" to MoveSpec(Move.CURL, Prop.DUMBBELL, "wrist"), "reverse_wrist_curl_dumbbell" to MoveSpec(Move.CURL, Prop.DUMBBELL, "wrist"),
        "farmer_s_walk_dumbbell" to MoveSpec(Move.CARRY, Prop.DUMBBELL, "carry"), "dead_hang" to MoveSpec(Move.HANG),
        "deadlift_barbell" to MoveSpec(Move.HINGE, Prop.BARBELL), "sumo_deadlift_barbell" to MoveSpec(Move.HINGE, Prop.BARBELL, "sumo"),
        "romanian_deadlift_barbell" to MoveSpec(Move.HINGE, Prop.BARBELL, "rdl"), "romanian_deadlift_dumbbell" to MoveSpec(Move.HINGE, Prop.DUMBBELL, "rdl"),
        "stiff_leg_deadlift_barbell" to MoveSpec(Move.HINGE, Prop.BARBELL, "stiff"), "trap_bar_deadlift_trap_bar" to MoveSpec(Move.HINGE, Prop.TRAP_BAR, "trap"),
        "rack_pull_barbell" to MoveSpec(Move.HINGE, Prop.BARBELL, "rack"), "good_morning_barbell" to MoveSpec(Move.HINGE, Prop.BARBELL, "goodmorning"),
        "back_extension" to MoveSpec(Move.BACK_EXT), "back_extension_machine" to MoveSpec(Move.BACK_EXT),
        "reverse_hyperextension_machine" to MoveSpec(Move.BACK_EXT, style = "reverse"),
        "pull_up" to MoveSpec(Move.PULLUP), "chin_up" to MoveSpec(Move.PULLUP, style = "chin"), "weighted_pull_up" to MoveSpec(Move.PULLUP),
        "assisted_pull_up_machine" to MoveSpec(Move.PULLUP, style = "assisted"),
        "lat_pulldown_cable" to MoveSpec(Move.PULLDOWN, Prop.CABLE), "close_grip_lat_pulldown_cable" to MoveSpec(Move.PULLDOWN, Prop.CABLE),
        "single_arm_lat_pulldown_cable" to MoveSpec(Move.PULLDOWN, Prop.CABLE), "straight_arm_pulldown_cable" to MoveSpec(Move.PULLDOWN, Prop.CABLE, "straight"),
        "bent_over_row_barbell" to MoveSpec(Move.BENT_ROW, Prop.BARBELL), "pendlay_row_barbell" to MoveSpec(Move.BENT_ROW, Prop.BARBELL),
        "dumbbell_row_dumbbell" to MoveSpec(Move.BENT_ROW, Prop.DUMBBELL, "dumbbell"), "seated_cable_row_cable" to MoveSpec(Move.SEATED_ROW, Prop.CABLE),
        "t_bar_row_barbell" to MoveSpec(Move.BENT_ROW, Prop.BARBELL, "tbar"), "chest_supported_row_machine" to MoveSpec(Move.SEATED_ROW, Prop.NONE, "machine"),
        "seated_row_machine" to MoveSpec(Move.SEATED_ROW, Prop.NONE, "machine"), "inverted_row" to MoveSpec(Move.INVERTED_ROW),
        "meadows_row_barbell" to MoveSpec(Move.BENT_ROW, Prop.BARBELL, "meadows"), "cable_row_single_arm_cable" to MoveSpec(Move.SEATED_ROW, Prop.CABLE),
        "back_squat_barbell" to MoveSpec(Move.SQUAT, Prop.BARBELL, "back"), "front_squat_barbell" to MoveSpec(Move.SQUAT, Prop.BARBELL, "front"),
        "goblet_squat_dumbbell" to MoveSpec(Move.SQUAT, Prop.KETTLEBELL, "goblet"), "squat_smith_machine" to MoveSpec(Move.SQUAT, Prop.BARBELL, "smith"),
        "hack_squat_machine" to MoveSpec(Move.SQUAT, Prop.NONE, "hack"), "pendulum_squat_machine" to MoveSpec(Move.SQUAT, Prop.NONE, "pendulum"),
        "bodyweight_squat" to MoveSpec(Move.SQUAT), "zercher_squat_barbell" to MoveSpec(Move.SQUAT, Prop.BARBELL, "zercher"),
        "kettlebell_goblet_squat_kettlebell" to MoveSpec(Move.SQUAT, Prop.KETTLEBELL, "goblet"), "wall_sit" to MoveSpec(Move.SQUAT, style = "wall"),
        "leg_press_machine" to MoveSpec(Move.LEG_PRESS), "leg_press_single_leg_machine" to MoveSpec(Move.LEG_PRESS, style = "single"),
        "calf_press_on_leg_press_machine" to MoveSpec(Move.LEG_PRESS, style = "calf"),
        "bulgarian_split_squat_dumbbell" to MoveSpec(Move.LUNGE, Prop.DUMBBELL, "split"), "walking_lunge_dumbbell" to MoveSpec(Move.LUNGE, Prop.DUMBBELL),
        "reverse_lunge_dumbbell" to MoveSpec(Move.LUNGE, Prop.DUMBBELL), "lunge_barbell" to MoveSpec(Move.LUNGE, Prop.BARBELL),
        "step_up_dumbbell" to MoveSpec(Move.STEP_UP, Prop.DUMBBELL),
        "leg_extension_machine" to MoveSpec(Move.LEG_EXT), "lying_leg_curl_machine" to MoveSpec(Move.LEG_CURL, style = "lying"),
        "seated_leg_curl_machine" to MoveSpec(Move.LEG_CURL), "nordic_hamstring_curl" to MoveSpec(Move.NORDIC), "glute_ham_raise" to MoveSpec(Move.NORDIC),
        "hip_thrust_barbell" to MoveSpec(Move.HIP_THRUST, Prop.BARBELL), "hip_thrust_machine" to MoveSpec(Move.HIP_THRUST),
        "glute_bridge" to MoveSpec(Move.HIP_THRUST, style = "bridge"), "cable_kickback_cable" to MoveSpec(Move.GLUTE_KICK, Prop.CABLE),
        "hip_abduction_machine" to MoveSpec(Move.RAISE, style = "abduct"), "hip_adduction_machine" to MoveSpec(Move.RAISE, style = "adduct"),
        "standing_calf_raise_machine" to MoveSpec(Move.CALF_RAISE), "seated_calf_raise_machine" to MoveSpec(Move.CALF_RAISE, style = "seated"),
        "calf_raise" to MoveSpec(Move.CALF_RAISE),
        "kettlebell_swing_kettlebell" to MoveSpec(Move.HINGE, Prop.KETTLEBELL, "swing"), "turkish_get_up_kettlebell" to MoveSpec(Move.OLY, Prop.NONE, "getup"),
        "clean_barbell" to MoveSpec(Move.OLY, Prop.BARBELL), "power_clean_barbell" to MoveSpec(Move.OLY, Prop.BARBELL),
        "snatch_barbell" to MoveSpec(Move.OLY, Prop.BARBELL, "snatch"), "thruster_barbell" to MoveSpec(Move.OLY, Prop.BARBELL, "thruster"),
        "burpee" to MoveSpec(Move.JUMP, style = "burpee"),
        "crunch" to MoveSpec(Move.CRUNCH), "cable_crunch_cable" to MoveSpec(Move.CRUNCH, Prop.CABLE, "cable"), "crunch_machine" to MoveSpec(Move.CRUNCH, style = "machine"),
        "hanging_leg_raise" to MoveSpec(Move.LEG_RAISE), "hanging_knee_raise" to MoveSpec(Move.LEG_RAISE, style = "knee"),
        "lying_leg_raise" to MoveSpec(Move.LEG_RAISE, style = "lying"), "sit_up" to MoveSpec(Move.CRUNCH, style = "situp"),
        "decline_sit_up" to MoveSpec(Move.CRUNCH, style = "decline"), "ab_wheel_rollout" to MoveSpec(Move.ROLLOUT),
        "plank" to MoveSpec(Move.PLANK), "side_plank" to MoveSpec(Move.PLANK, style = "side"), "russian_twist" to MoveSpec(Move.TWIST),
        "bicycle_crunch" to MoveSpec(Move.CRUNCH, style = "bicycle"), "mountain_climber" to MoveSpec(Move.PUSHUP, style = "climber"),
        "pallof_press_cable" to MoveSpec(Move.SEATED_PRESS, Prop.CABLE, "pallof"), "woodchopper_cable" to MoveSpec(Move.ARM_ARC, Prop.CABLE, "chop"),
        "dead_bug" to MoveSpec(Move.PLANK, style = "deadbug"), "hollow_body_hold" to MoveSpec(Move.PLANK, style = "hollow"),
        "neck_curl_plate" to MoveSpec(Move.NECK, Prop.PLATE),
        "running" to MoveSpec(Move.RUN), "treadmill_run_machine" to MoveSpec(Move.RUN, style = "treadmill"),
        "treadmill_walk_machine" to MoveSpec(Move.RUN, style = "walk_tm"),
        "incline_walk_machine" to MoveSpec(Move.RUN, style = "incline"), "cycling" to MoveSpec(Move.BIKE, style = "outdoor"),
        "stationary_bike_machine" to MoveSpec(Move.BIKE), "rowing_machine_machine" to MoveSpec(Move.ROWER),
        "elliptical_machine" to MoveSpec(Move.RUN, style = "elliptical"), "stair_climber_machine" to MoveSpec(Move.RUN, style = "stairs"),
        "jump_rope" to MoveSpec(Move.JUMP, style = "rope"), "swimming" to MoveSpec(Move.RUN, style = "swim"),
        "battle_ropes" to MoveSpec(Move.ARM_ARC, style = "ropes"), "sled_push" to MoveSpec(Move.RUN, style = "sled"),
        "box_jump" to MoveSpec(Move.JUMP, style = "box"), "jumping_jack" to MoveSpec(Move.RAISE, style = "jack"),
        "band_pull_apart_band" to MoveSpec(Move.RAISE, Prop.BAND, "apart"),
        "landmine_press_barbell" to MoveSpec(Move.SEATED_PRESS, Prop.BARBELL, "landmine"),
    ) + Activities.specs // v1.0.1 sports & activities reuse these poses

    /** True when [id] has a hand-picked spec (every bundled exercise does; see MovesTest). */
    fun isExplicit(id: String) = id in explicit

    /** Template for any exercise: explicit for the bundled library, keyword + muscle rules for custom ones. */
    fun specFor(id: String, name: String, equipment: String, primary: String): MoveSpec {
        explicit[id]?.let { return it }
        if (primary == Activities.SPORTS) Activities.match(name)?.let { return it.spec } // v1.0.1 custom sports
        val n = (name + " " + id).lowercase()
        val prop = propOf(equipment, id)
        fun has(vararg w: String) = w.any { n.contains(it) }
        return when {
            has("squat") -> MoveSpec(Move.SQUAT, prop, if (prop == Prop.BARBELL) "back" else if (prop != Prop.NONE) "goblet" else "")
            has("deadlift", "rdl") -> MoveSpec(Move.HINGE, prop)
            has("bench", "chest press") -> MoveSpec(Move.BENCH, prop, if (has("incline")) "incline" else if (has("decline")) "decline" else "")
            has("pulldown") -> MoveSpec(Move.PULLDOWN, Prop.CABLE)
            has("pull up", "pull-up", "pullup", "chin") -> MoveSpec(Move.PULLUP)
            has("row") -> if (prop == Prop.CABLE || equipment == "Machine") MoveSpec(Move.SEATED_ROW, prop, if (equipment == "Machine") "machine" else "") else MoveSpec(Move.BENT_ROW, prop)
            has("press") && has("shoulder", "overhead", "military") -> MoveSpec(Move.OHP, prop)
            has("curl") && has("leg", "hamstring") -> MoveSpec(Move.LEG_CURL)
            has("curl") -> MoveSpec(Move.CURL, prop, if (prop == Prop.CABLE) "cable" else "")
            has("pushdown", "push down") -> MoveSpec(Move.PUSHDOWN, Prop.CABLE)
            has("extension") && has("leg") -> MoveSpec(Move.LEG_EXT)
            has("extension", "skull") -> MoveSpec(Move.OVERHEAD_EXT, prop)
            has("lunge", "split") -> MoveSpec(Move.LUNGE, prop)
            has("raise") && has("lateral", "side") -> MoveSpec(Move.RAISE, prop)
            has("raise") && has("calf") -> MoveSpec(Move.CALF_RAISE)
            has("raise") && has("leg", "knee") -> MoveSpec(Move.LEG_RAISE)
            has("fly", "flye", "crossover") -> MoveSpec(Move.FLY, prop)
            has("push up", "push-up", "pushup") -> MoveSpec(Move.PUSHUP)
            has("dip") -> MoveSpec(Move.DIP)
            has("plank") -> MoveSpec(Move.PLANK)
            has("crunch", "sit up", "sit-up") -> MoveSpec(Move.CRUNCH)
            has("thrust", "bridge") -> MoveSpec(Move.HIP_THRUST, prop)
            has("run", "jog", "sprint") -> MoveSpec(Move.RUN)
            has("walk", "hike") -> MoveSpec(Move.RUN, style = "walk")
            has("bike", "cycl", "spin") -> MoveSpec(Move.BIKE)
            has("row") -> MoveSpec(Move.ROWER)
            has("press") -> MoveSpec(Move.SEATED_PRESS, prop, if (equipment == "Machine") "machine" else "")
            else -> byMuscle(primary, prop)
        }
    }

    private fun byMuscle(primary: String, prop: Prop): MoveSpec = when (primary) {
        "Quads", "Glutes", "Adductors", "Abductors" -> MoveSpec(Move.SQUAT, prop, if (prop == Prop.BARBELL) "back" else "")
        "Hamstrings", "Lower Back" -> MoveSpec(Move.HINGE, prop)
        "Chest" -> MoveSpec(Move.BENCH, prop)
        "Shoulders", "Traps", "Neck" -> MoveSpec(Move.OHP, prop)
        "Lats", "Upper Back" -> MoveSpec(Move.BENT_ROW, prop)
        "Biceps", "Forearms" -> MoveSpec(Move.CURL, prop)
        "Triceps" -> MoveSpec(Move.PUSHDOWN, prop)
        "Abs", "Obliques" -> MoveSpec(Move.CRUNCH)
        "Calves" -> MoveSpec(Move.CALF_RAISE)
        "Cardio" -> MoveSpec(Move.RUN)
        Activities.SPORTS -> MoveSpec(Move.ARM_ARC, style = "swing")
        else -> MoveSpec(Move.SQUAT)
    }

    /** Bounding box of a spec over its whole cycle (stable framing, no jitter). */
    fun bounds(spec: MoveSpec, samples: Int = 24): FloatArray {
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (i in 0 until samples) {
            val (sk, shapes) = frame(spec, i / samples.toFloat())
            val pts = sk.points() + listOf(sk.head + V(0f, -sk.headR), sk.head + V(sk.headR, 0f), sk.head + V(-sk.headR, 0f))
            pts.forEach { x0 = minOf(x0, it.x); x1 = maxOf(x1, it.x); y0 = minOf(y0, it.y); y1 = maxOf(y1, it.y) }
            shapes.filter { !it.dim || it is Disc }.forEach { s ->
                when (s) {
                    is Seg -> listOf(s.a, s.b).forEach { x0 = minOf(x0, it.x); x1 = maxOf(x1, it.x); y0 = minOf(y0, it.y); y1 = maxOf(y1, it.y) }
                    is Disc -> { x0 = minOf(x0, s.c.x - s.r); x1 = maxOf(x1, s.c.x + s.r); y0 = minOf(y0, s.c.y - s.r); y1 = maxOf(y1, s.c.y + s.r) }
                }
            }
        }
        y1 = maxOf(y1, 0.02f)
        return floatArrayOf(x0, y0, x1, y1)
    }
}
