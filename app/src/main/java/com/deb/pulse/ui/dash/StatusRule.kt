package com.deb.pulse.ui.dash

/**
 * v1.0 design review #5 (pill overload): which status words earn a pill on a Today card, and how they are written.
 * Normal / expected states ("Normal", "Stable", "Sufficient", "Moderate", "Light", "Clear", "In range", "New",
 * recovery "Optimal" / "Fair") get no
 * pill: the value already says it. Everything else (out-of-range, notably good, and data states like "No data" or
 * "Calibrating") keeps one pill per card, in sentence case.
 */
object StatusRule {
    private val NORMAL = setOf("normal", "typical", "steady", "stable", "sufficient", "moderate", "light", "clear", "in range", "new", "healthy", "optimal", "fair")

    fun notable(text: String?): Boolean = text != null && text.isNotBlank() && text.trim().lowercase() !in NORMAL

    /** "ALL OUT" -> "All out", "CALIBRATING 3/14" -> "Calibrating 3/14"; already-mixed text ("In range") is kept. */
    fun sentence(text: String): String {
        val t = text.trim()
        if (t.any { it.isLowerCase() }) return t.replaceFirstChar { it.uppercase() }
        return t.lowercase().replaceFirstChar { it.uppercase() }
    }
}
