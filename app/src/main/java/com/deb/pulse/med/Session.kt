package com.deb.pulse.med

import com.deb.pulse.train.Region

/*
 * v0.9 meditation core (wave 1). Pure Kotlin: the modes, the script a session is made of, and the pacing rules that
 * turn it into a timeline (Timeline.kt). No tracking of any kind (no camera, mic or motion sensors): Deb's decision.
 * Research behind the numbers: roadmap/wave1/med-research.md.
 */

/**
 * How a mode is paced. [wpm] speaking rate the timeline assumes before the real clip length is known; [lineGap] the
 * pause after a spoken line (min..max seconds, the builder stretches toward max when there's time); [blockGap] the pause
 * between sections; [scanGap] per body-scan region; [speechShareMax] cap on the share of the session that is speech;
 * [thinOut] = pauses lengthen across the session (sleep: the voice slowly leaves the room); [endSilenceSec] the quiet
 * after the last line before the closing bowl.
 */
data class Pace(
    val wpm: Int,
    val lineGap: ClosedFloatingPointRange<Double>,
    val blockGap: ClosedFloatingPointRange<Double>,
    val scanGap: ClosedFloatingPointRange<Double>,
    val speechShareMax: Double,
    val thinOut: Double = 0.0,
    val endSilenceSec: Double = 12.0,
)

/**
 * Soundscape presets (Soundscape.kt); [gains] are the starting layer mix the user can change. v1.0.1: the layers play
 * recorded CC0 / public-domain loops (assets/med/amb) with the generative synth as the fallback.
 */
enum class SoundPreset(val id: String, val label: String, val gains: LayerGains) {
    NIGHT_RAIN("night_rain", "Night rain", LayerGains(rain = 0.85, drone = 0.22)),
    SHORELINE("shoreline", "Shoreline", LayerGains(ocean = 0.9, wind = 0.12)),
    HIGH_WIND("high_wind", "High wind", LayerGains(wind = 0.8, drone = 0.18)),
    DEEP_DRONE("deep_drone", "Deep drone", LayerGains(drone = 0.75, bowls = 0.35)),
    BOWLS("bowls", "Singing bowls", LayerGains(bowls = 0.7, drone = 0.2)),
    SOFT_RAIN_SEA("rain_sea", "Rain at sea", LayerGains(rain = 0.45, ocean = 0.6)),
    SILENCE("silence", "Silence", LayerGains());

    companion object { fun of(id: String?): SoundPreset? = entries.firstOrNull { it.id == id?.trim()?.lowercase() } }
}

/** Per-layer gains 0..1 for the soundscape mixer. */
data class LayerGains(
    val rain: Double = 0.0, val ocean: Double = 0.0, val wind: Double = 0.0, val drone: Double = 0.0, val bowls: Double = 0.0,
) {
    fun clamp() = LayerGains(rain.c(), ocean.c(), wind.c(), drone.c(), bowls.c())
    private fun Double.c() = if (isNaN()) 0.0 else coerceIn(0.0, 1.0)
}

/**
 * v1.0.1 (Deb: "not as calming as expected"): every voiced mode got longer pauses between lines and sections (the
 * maxima grew most, so sessions with room breathe more) and a longer closing silence.
 *
 * The seven modes. [patterns] are the breath patterns the mode may use (first = default); [lengths] the lengths
 * offered (3-30 min, PLAN item 5); [voiced] = false for the open timer (bells only).
 */
enum class MedMode(
    val id: String, val label: String, val tagline: String, val defaultMin: Int, val patterns: List<String>,
    val pace: Pace, val sound: SoundPreset, val voiced: Boolean = true,
) {
    CALM("calm", "Calm", "Slow down and settle", 10, listOf("calm46", "sigh", "coherent"),
        Pace(110, 3.5..9.0, 7.0..15.0, 5.5..11.0, 0.38, endSilenceSec = 18.0), SoundPreset.NIGHT_RAIN),
    FOCUS("focus", "Focus", "Clear and steady attention", 8, listOf("focus", "coherent", "box4"),
        Pace(122, 3.0..7.5, 5.5..12.0, 4.5..8.5, 0.42, endSilenceSec = 10.0), SoundPreset.HIGH_WIND),
    SLEEP("sleep", "Sleep wind-down", "Let the day go", 15, listOf("sleep478", "sleepslow", "calm46"),
        Pace(96, 6.5..16.0, 11.0..24.0, 8.5..16.0, 0.26, thinOut = 0.9, endSilenceSec = 32.0), SoundPreset.SOFT_RAIN_SEA),
    RECOVERY("recovery", "Recovery", "For a low-recovery day", 10, listOf("sigh", "coherent", "calm46"),
        Pace(104, 4.5..11.0, 8.5..17.0, 6.5..12.0, 0.34, thinOut = 0.3, endSilenceSec = 20.0), SoundPreset.SHORELINE),
    BOX("box", "Box breathing", "Four sides, even and calm", 5, listOf("box4", "box5"),
        Pace(118, 3.0..6.0, 4.5..9.5, 4.0..7.0, 0.30, endSilenceSec = 10.0), SoundPreset.DEEP_DRONE),
    BODY_SCAN("body_scan", "Body scan", "Muscle by muscle, head to toe", 12, listOf("natural", "calm46"),
        Pace(104, 3.5..8.5, 7.0..14.0, 7.0..16.0, 0.42, thinOut = 0.2, endSilenceSec = 18.0), SoundPreset.BOWLS),
    OPEN("open", "Open timer", "Silence with a bell", 10, listOf("natural"),
        Pace(110, 2.0..4.0, 4.0..8.0, 4.0..6.0, 0.05, endSilenceSec = 0.0), SoundPreset.BOWLS, voiced = false);

    companion object {
        fun of(id: String?): MedMode? = entries.firstOrNull { it.id == id?.trim()?.lowercase() }
        val LENGTHS = listOf(3, 5, 8, 10, 12, 15, 20, 25, 30)
        const val MIN_MINUTES = 3
        const val MAX_MINUTES = 30
    }
}

/** Where a talk block sits in the arc of a session (arrival has more words, the middle more silence). */
enum class Phase { ARRIVE, SETTLE, PRACTICE, RETURN }

/** One body-scan stop: the region the live 3D body highlights and the line spoken there. */
data class ScanStep(val region: Region, val line: String)

/** A session script is a list of blocks; the timeline builder places them and fits the session to its length. */
sealed class Block {
    /** Spoken lines, each followed by a pause from the mode's [Pace]. */
    data class Talk(val lines: List<String>, val phase: Phase) : Block()
    /**
     * Paced breathing. [cycles] = 0 means "fill": the builder gives it whole cycles from the spare time. [spokenCues]
     * = how many leading cycles get the short spoken words ("breathe in", "and out"); haptics carry the rest.
     */
    data class Breathe(val patternId: String, val cycles: Int, val spokenCues: Int = 2) : Block()
    /** Body scan stops, in order. */
    data class Scan(val steps: List<ScanStep>) : Block()
    /** Quiet practice. [flexible] silences absorb the spare time so the session ends exactly on its length. */
    data class Silence(val minSec: Int, val flexible: Boolean = true) : Block()
}

/** A ready script: what the coach wrote (or the offline library), validated. */
data class MedScript(
    val id: String,
    val mode: MedMode,
    val minutes: Int,
    val title: String,
    /** One short line on why this session today ("Recovery is low, so the exhale leads"), or null. */
    val why: String?,
    val blocks: List<Block>,
    val sound: SoundPreset,
    /** Short constant TTS style string (never read aloud). */
    val voiceStyle: String,
    val source: Source,
    val model: String? = null,
) {
    enum class Source { AI, OFFLINE, TIMER }
    val totalMs: Long get() = minutes * 60_000L
    val lines: List<String> get() = blocks.flatMap { b ->
        when (b) { is Block.Talk -> b.lines; is Block.Scan -> b.steps.map { it.line }; else -> emptyList() }
    }
}

/** Body-scan order (head to feet), the regions the live 3D body can highlight. Organs except the lungs are skipped. */
object ScanOrder {
    val DEFAULT: List<Region> = listOf(
        Region.HEAD, Region.NECK, Region.SHOULDERS, Region.UPPER_BACK, Region.CHEST, Region.LUNGS, Region.BICEPS,
        Region.TRICEPS, Region.FOREARMS, Region.CORE, Region.LOWER_BACK, Region.GLUTES, Region.QUADS, Region.HAMSTRINGS,
        Region.CALVES,
    )
    /** A shorter pass for 3-8 minute scans. */
    val SHORT: List<Region> = listOf(Region.HEAD, Region.NECK, Region.SHOULDERS, Region.CHEST, Region.FOREARMS, Region.CORE,
        Region.LOWER_BACK, Region.QUADS, Region.CALVES)
    /** 3-5 minute scans. */
    val MINI: List<Region> = listOf(Region.HEAD, Region.SHOULDERS, Region.CHEST, Region.CORE, Region.QUADS, Region.CALVES)
    val ALLOWED: Set<Region> = DEFAULT.toSet()

    /** What the voice calls each region (the enum labels are anatomy names, not things you feel). */
    fun spoken(r: Region): String = when (r) {
        Region.HEAD -> "your face and forehead"; Region.NECK -> "your neck and throat"; Region.SHOULDERS -> "your shoulders"
        Region.UPPER_BACK -> "your upper back"; Region.CHEST -> "your chest"; Region.LUNGS -> "your breath, filling the lungs"
        Region.BICEPS -> "your upper arms"; Region.TRICEPS -> "the backs of your arms"; Region.FOREARMS -> "your forearms and hands"
        Region.CORE -> "your belly"; Region.LOWER_BACK -> "your lower back"; Region.GLUTES -> "your hips"
        Region.QUADS -> "the fronts of your thighs"; Region.HAMSTRINGS -> "the backs of your legs"; Region.CALVES -> "your calves and feet"
        Region.HEART -> "your heartbeat"
    }

    fun forMinutes(min: Int): List<Region> = when { min <= 5 -> MINI; min <= 8 -> SHORT; else -> DEFAULT }
}
