package com.deb.pulse.v101

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import com.deb.pulse.ui.screens.markdownOf
import org.junit.Assert.assertEquals
import org.junit.Test

/** v1.0.1: the AnnotatedString the Ask Pulse bubble draws. */
class MarkdownSpansTest {
    @Test fun spansCarryTheStyles() {
        val s = markdownOf("Aim for **4.0**, keep it *easy*, `Zone 2`.", streaming = false, codeBg = Color.Gray)
        assertEquals("Aim for 4.0, keep it easy, Zone 2.", s.text)
        val st = s.spanStyles
        assertEquals(3, st.size)
        assertEquals(FontWeight.SemiBold, st[0].item.fontWeight); assertEquals("4.0", s.text.substring(st[0].start, st[0].end))
        assertEquals(FontStyle.Italic, st[1].item.fontStyle); assertEquals("easy", s.text.substring(st[1].start, st[1].end))
        assertEquals(FontFamily.Monospace, st[2].item.fontFamily); assertEquals(Color.Gray, st[2].item.background)
    }
}
