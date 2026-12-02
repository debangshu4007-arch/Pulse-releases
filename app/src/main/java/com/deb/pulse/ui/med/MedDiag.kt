package com.deb.pulse.ui.med

import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * v1.0.1: what happened to the voice and sound of the last meditation session and the last background prepare, kept
 * on the phone (private prefs "pulse_med_diag") for Settings › Data check's copyable report. No line text, no keys.
 */
object MedDiag {
    private const val PREFS = "pulse_med_diag"
    private val ts = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun now() = Instant.now().atZone(ZoneId.systemDefault()).format(ts)

    fun session(ctx: Context, lines: List<String>) { runCatching { p(ctx).edit().putString("session", (listOf("at ${now()}") + lines).joinToString("\n")).apply() } }
    fun prefetch(ctx: Context, line: String) { runCatching { p(ctx).edit().putString("prefetch", "${now()} · $line").apply() } }

    fun reportLines(ctx: Context): List<String> = runCatching {
        val s = p(ctx).getString("session", null)
        val f = p(ctx).getString("prefetch", null)
        buildList {
            add("Meditation:")
            if (s == null) add("  last session: none since v1.0.1") else s.lines().forEach { add("  $it") }
            add("  background prepare: ${f ?: "not run yet"}")
        }
    }.getOrDefault(listOf("Meditation: report unavailable"))

    fun clear(ctx: Context) { runCatching { p(ctx).edit().clear().apply() } }
}
