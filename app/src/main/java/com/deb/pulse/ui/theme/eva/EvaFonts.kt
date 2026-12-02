package com.deb.pulse.ui.theme.eva

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.deb.pulse.R

/**
 * EVA numeral family: Rajdhani letters + DSEG7 seven-segment digits in one font (built by work/v101eva/make_eva_font.py,
 * OFL; assets/licenses/PulseEVANumeral-NOTE.txt). The numeral text roles also carry words ("Today", "Body scan"), so a
 * pure DSEG7 face would draw letters as segments; this merged face keeps words in Rajdhani and only digits segmented.
 */
object EvaFonts {
    /**
     * Redo 29 Oct: the thin-weight numeral roles (display / hero / num: hero readouts) keep the segmented digits; the
     * card readouts (big, SemiBold) use solid Rajdhani Bold digits, like the target's "82" / "67" / "96.6".
     */
    val Numeral = FontFamily(
        Font(R.font.eva_numeral_bold, FontWeight.ExtraLight),
        Font(R.font.eva_numeral_bold, FontWeight.Light),
        Font(R.font.rajdhani_bold, FontWeight.Normal),
        Font(R.font.rajdhani_bold, FontWeight.Medium),
        Font(R.font.rajdhani_bold, FontWeight.SemiBold),
        Font(R.font.rajdhani_bold, FontWeight.Bold),
    )
    /** Rajdhani Bold alone (card headers, status banners, control labels). */
    val Bold = FontFamily(Font(R.font.rajdhani_bold, FontWeight.Bold), Font(R.font.rajdhani_semibold, FontWeight.SemiBold))
}
