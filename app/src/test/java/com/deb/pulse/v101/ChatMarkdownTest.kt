package com.deb.pulse.v101

import com.deb.pulse.coach.ChatMarkdown
import com.deb.pulse.coach.ChatMarkdown.Run
import com.deb.pulse.coach.RichReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.0.1: Ask Pulse inline Markdown (no raw "**4.0**" in a bubble). */
class ChatMarkdownTest {
    @Test fun boldNumber() {
        assertEquals(listOf(Run("Aim for a strain of "), Run("4.0", bold = true), Run(" today.")), ChatMarkdown.inline("Aim for a strain of **4.0** today."))
        assertEquals(listOf(Run("x "), Run("y", bold = true)), ChatMarkdown.inline("x __y__"))
    }

    @Test fun italicAndCode() {
        assertEquals(listOf(Run("Keep it "), Run("easy", italic = true), Run(", then "), Run("Zone 2", code = true), Run(".")),
            ChatMarkdown.inline("Keep it *easy*, then `Zone 2`."))
        assertEquals(listOf(Run("an "), Run("underscored", italic = true), Run(" word")), ChatMarkdown.inline("an _underscored_ word"))
        assertEquals(listOf(Run("both", bold = true, italic = true)), ChatMarkdown.inline("***both***"))
    }

    @Test fun literalsStayLiteral() {
        assertEquals("2 * 3 = 6", ChatMarkdown.plain("2 * 3 = 6"))
        assertEquals("rest_day_count and hr_max", ChatMarkdown.plain("rest_day_count and hr_max"))
        assertEquals("5*3", ChatMarkdown.plain("5*3"))
        assertEquals("a *literal* star", ChatMarkdown.plain("a \\*literal\\* star"))
        assertEquals(listOf(Run("a *literal* star")), ChatMarkdown.inline("a \\*literal\\* star"))
    }

    @Test fun cutOffReplyNeverShowsRawMarkers() {
        // a reply cut at the length limit inside a bold span
        assertEquals(listOf(Run("Recovery is "), Run("72%, Opti", bold = true)), ChatMarkdown.inline("Recovery is **72%, Opti"))
        assertEquals("Strain target", ChatMarkdown.plain("Strain target **").trimEnd())
        assertFalse(ChatMarkdown.plain("Recovery is **72%, Opti").contains("*"))
    }

    @Test fun streamingHoldsBackHalfMarkers() {
        assertEquals("Aim for a strain of", ChatMarkdown.plain("Aim for a strain of *", streaming = true).trimEnd())
        assertEquals(listOf(Run("Aim for "), Run("4.0", bold = true)), ChatMarkdown.inline("Aim for **4.0*", streaming = true))
        assertEquals(listOf(Run("Aim for "), Run("4.", bold = true)), ChatMarkdown.inline("Aim for **4.", streaming = true))
        assertEquals(listOf(Run("Aim for "), Run("4.0", bold = true)), ChatMarkdown.inline("Aim for **4.0**", streaming = true))
    }

    @Test fun stylesStopAtLineBreaks() {
        assertEquals(listOf(Run("a "), Run("b", bold = true), Run("\nc")), ChatMarkdown.inline("a **b\nc"))
        assertEquals("one\n\ntwo", ChatMarkdown.plain("one\n\ntwo"))
    }

    @Test fun richBlocksUseTheSameStripping() {
        assertEquals("Strain target", RichReply.stripInline("**Strain** `target`"))
        assertEquals("Why it dipped", RichReply.stripInline("*Why* it dipped"))
        assertTrue(ChatMarkdown.hasMarkup("**x**")); assertFalse(ChatMarkdown.hasMarkup("plain words"))
    }
}
