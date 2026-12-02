package com.deb.pulse.ui.med

import com.deb.pulse.med.MedMode
import com.deb.pulse.ui.theme.ColorMath
import com.deb.pulse.ui.theme.Presets
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * v1.0 wave B (v10b-medlog): the meditation player's text reads at WCAG AA (4.5:1) at peak inhale in all 7 mode
 * palettes, in every preset (dark and light). The backdrop model ([MedPlayerLook.backdrops]) is an upper bound on the
 * brightest frame: the atmosphere at its phase alpha showing any palette stop at full strength (the device-measured
 * peak, (73,143,123) for Recovery, sits well inside it), plus the orb's bloom tail behind the breath word, minus only
 * the scrim alpha that is certain at each line. Writes the full table to build/v10b-medlog-contrast.tsv.
 */
class MedContrastTest {
    @Test fun playerTextPassesAaAtPeakInhaleEveryModeEveryTheme() {
        val rows = StringBuilder("theme\tmode\tspot\tink\tworst\n")
        val fails = ArrayList<String>()
        Presets.all.forEach { tk ->
            MedMode.entries.forEach { m ->
                val a = MedTheme.of(tk, m)
                MedPlayerLook.Spot.entries.forEach { spot ->
                    val w = MedPlayerLook.worst(tk, a, m, spot)
                    val ink = MedPlayerLook.ink(tk, a, m, spot)
                    rows.append("${tk.id}\t${m.name}\t${spot.name}\t#%08X\t%.2f\n".format(ink.value.toLong() ushr 32, w))
                    if (w < ColorMath.AA_TEXT) fails += "${tk.id}/${m.name}/${spot.name}=%.2f".format(w)
                }
            }
        }
        runCatching { File("build").mkdirs(); File("build/v10b-medlog-contrast.tsv").writeText(rows.toString()) }
        println(rows)
        assertTrue("AA failures: $fails", fails.isEmpty())
    }

    /** The lift must not turn primary lines into black on a dark theme (that would mean the scrim is too weak). */
    @Test fun darkThemesKeepLightTextOnThePlayer() {
        Presets.all.filter { it.dark }.forEach { tk ->
            MedMode.entries.forEach { m ->
                val a = MedTheme.of(tk, m)
                listOf(MedPlayerLook.Spot.CAPTION, MedPlayerLook.Spot.BREATH, MedPlayerLook.Spot.TITLE, MedPlayerLook.Spot.TIME).forEach { s ->
                    val ink = MedPlayerLook.ink(tk, a, m, s)
                    val l = ColorMath.luminance(ink)
                    if (tk.id == Presets.CYBERPUNK) {
                        // v1.0.1 EVA Console (#050706 black room, approved by Deb) reads in amber by design: the AA lift
                        // settles on darker ambers (e.g. TITLE #DC6B1B, luminance 0.26), never toward black. What must
                        // hold is the polarity (ink brighter than every backdrop behind it) and AA on every backdrop.
                        val bgs = MedPlayerLook.backdrops(tk, a, m, false, s) + MedPlayerLook.backdrops(tk, a, m, true, s)
                        bgs.forEach { bg ->
                            assertTrue("${tk.id}/${m.name}/$s ink not light-on-dark", l > ColorMath.luminance(bg))
                            assertTrue("${tk.id}/${m.name}/$s below AA", ColorMath.contrast(ink, bg) >= ColorMath.AA_TEXT)
                        }
                    } else {
                        assertTrue("${tk.id}/${m.name}/$s ink luminance $l", l > 0.45)
                    }
                }
            }
        }
    }

    /** Light themes: dark text on a light room (never white text on a pale palette). */
    @Test fun lightThemesUseDarkText() {
        Presets.all.filter { !it.dark }.forEach { tk ->
            MedMode.entries.forEach { m ->
                val l = ColorMath.luminance(MedPlayerLook.ink(tk, MedTheme.of(tk, m), m, MedPlayerLook.Spot.CAPTION))
                assertTrue("${tk.id}/${m.name} caption luminance $l", l < 0.2)
            }
        }
    }

    /** The model really is an upper bound of the measured device frame (Recovery, Pulse, v0.9 dim 0.85 → (73,143,123)). */
    @Test fun modelBoundsTheMeasuredPeak() {
        val tk = Presets.PulseDefault
        val a = MedTheme.of(tk, MedMode.RECOVERY)
        val measured = androidx.compose.ui.graphics.Color(73, 143, 123)
        val brightest = listOf(a.hi, a.mid, a.deep, a.glow).map { ColorMath.over(it.copy(alpha = 0.85f), tk.surface.page) }.maxOf { ColorMath.luminance(it) }
        assertTrue(brightest >= ColorMath.luminance(measured))
    }

    /** Mirrors MedPlayerLook.dim's cap condition: primary text ≥ 4.6:1 over every stop at room alpha [d] + bloom tail. */
    private fun roomOk(tk: com.deb.pulse.ui.theme.PulseTokens, a: com.deb.pulse.ui.fx.Atmos, d: Float): Boolean =
        listOf(a.hi, a.mid, a.deep, a.glow).all { st ->
            val bg = ColorMath.over(a.glow.copy(alpha = 0.12f), ColorMath.over(st.copy(alpha = d), tk.surface.page))
            ColorMath.contrast(tk.text.primary, bg) >= 4.6
        }

    /** The AA cap only ever lowers the atmosphere (never brightens a palette), and keeps Pulse's dark palettes visible. */
    @Test fun aaCapOnlyLowersTheRoom() {
        Presets.all.forEach { tk ->
            MedMode.entries.forEach { m ->
                val a = MedTheme.of(tk, m)
                for (p in listOf(false, true)) {
                    val capped = MedPlayerLook.dim(tk, a, m, p)
                    assertTrue(capped <= MedPlayerLook.dim(a, m, p) + 1e-6f)
                    if (tk.id == Presets.CYBERPUNK) {
                        // v1.0.1 EVA Console: a flat black instrument room (brief p6) with amber primary text. Against
                        // bright stops (Recovery/Box mint #42E8BF) the AA cap must go below Pulse's 0.3 floor (≈0.135).
                        // The real rule: the cap lowers the room only as far as AA needs (a slightly brighter room
                        // would fail 4.6:1), and never blacks it out.
                        assertTrue("${tk.id}/${m.name} room blacked out: $capped", capped >= 0.1f)
                        if (capped < MedPlayerLook.dim(a, m, p) - 1e-3f) {
                            assertTrue("${tk.id}/${m.name} room dimmed more than AA needs: $capped", !roomOk(tk, a, capped + 0.01f))
                        }
                    } else {
                        assertTrue("${tk.id}/${m.name} room too dark: $capped", capped >= minOf(0.3f, MedPlayerLook.dim(a, m, p)) - 1e-6f)
                    }
                }
            }
        }
    }
}
