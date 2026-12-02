package com.deb.pulse.coach

/**
 * v1.0.1: inline Markdown for Ask Pulse replies (Deb: plain bubbles showed raw "**4.0**"). A tiny, pure tokenizer
 * (no library, nothing reflective, so R8 needs no rules) for the subset models actually write inside a line:
 *
 *     **bold** / __bold__      → bold
 *     *italic* / _italic_      → italic   (needs a matching closer on the same line; "2 * 3", "snake_case" stay literal)
 *     `code`                   → code
 *     \* \_ \` \\              → the literal character
 *
 * Block structure (headings, "- " bullets, "1. " steps, cards) is [RichReply.parse]'s job; this only styles runs.
 * Styles never cross a line break. Cut-off or still-streaming text is handled on purpose: an unclosed `**` / `` ` ``
 * hides its marker and styles the rest of the line (so "Aim for **4." shows a bold "4.", never raw asterisks), and
 * while [streaming] a dangling half-marker at the very end ("…strain of *") is dropped until the next token lands.
 */
object ChatMarkdown {

    data class Run(val text: String, val bold: Boolean = false, val italic: Boolean = false, val code: Boolean = false)

    /** Styled runs for [src] (newlines kept as text, adjacent runs with the same style merged). */
    fun inline(src: String, streaming: Boolean = false): List<Run> {
        val text = src.replace("\r\n", "\n")
        val out = mutableListOf<Run>()
        val lines = text.split('\n')
        lines.forEachIndexed { li, line ->
            val last = li == lines.lastIndex
            line(if (streaming && last) trimDangling(line) else line, out)
            if (!last) out += Run("\n")
        }
        return merge(out)
    }

    /** The text without markers (accessibility, copy, tests). */
    fun plain(src: String, streaming: Boolean = false): String = inline(src, streaming).joinToString("") { it.text }

    /** True when [src] has anything this parser would style (cheap pre-check for the plain bubble). */
    fun hasMarkup(src: String): Boolean = src.any { it == '*' || it == '_' || it == '`' || it == '\\' }

    // ------------------------------------------------------------------------------------------------ internals

    private fun line(s: String, out: MutableList<Run>) {
        var bold = false; var italic = false; var code = false
        var italicCh = ' '; var boldCh = ' '
        val buf = StringBuilder()
        fun flush() { if (buf.isNotEmpty()) { out += Run(buf.toString(), bold, italic, code); buf.clear() } }
        var i = 0
        val n = s.length
        while (i < n) {
            val c = s[i]
            val next = if (i + 1 < n) s[i + 1] else '\u0000'
            val prev = if (i > 0) s[i - 1] else ' '
            if (code) {
                if (c == '`') { flush(); code = false } else buf.append(c)
                i++; continue
            }
            if (c == '\\' && next in "*_`\\") { buf.append(next); i += 2; continue }
            if (c == '`') { flush(); code = true; i++; continue }
            if ((c == '*' || c == '_') && next == c) {
                // ** / __
                val after = if (i + 2 < n) s[i + 2] else '\u0000'
                if (bold && c == boldCh && !prev.isWhitespace()) { flush(); bold = false; i += 2; continue }
                val wordGlue = c == '_' && prev.isLetterOrDigit()
                if (!bold && !wordGlue && after != '\u0000' && !after.isWhitespace()) { flush(); bold = true; boldCh = c; i += 2; continue }
                if (!bold && after == '\u0000') { i += 2; continue } // a bare trailing "**" (cut off right after it): drop
                buf.append(c).append(c); i += 2; continue
            }
            if (c == '*' || c == '_') {
                if (italic && c == italicCh && !prev.isWhitespace() && !(c == '_' && next.isLetterOrDigit())) { flush(); italic = false; i++; continue }
                val wordGlue = c == '_' && prev.isLetterOrDigit()
                if (!italic && !wordGlue && next != '\u0000' && !next.isWhitespace() && hasCloser(s, i + 1, c)) { flush(); italic = true; italicCh = c; i++; continue }
                buf.append(c); i++; continue
            }
            buf.append(c); i++
        }
        flush()
    }

    /** A single-marker closer later on the line: same char, not preceded by whitespace, not doubled, not glued to a word for "_". */
    private fun hasCloser(s: String, from: Int, c: Char): Boolean {
        var j = from
        while (j < s.length) {
            if (s[j] == '\\') { j += 2; continue }
            if (s[j] == c) {
                val dbl = (j + 1 < s.length && s[j + 1] == c)
                if (dbl) { j += 2; continue }
                val p = s[j - 1]
                val nx = if (j + 1 < s.length) s[j + 1] else ' '
                if (!p.isWhitespace() && !(c == '_' && nx.isLetterOrDigit())) return true
            }
            j++
        }
        return false
    }

    /** Streaming only: a lone "*" / "_" / "`" at the very end is usually half of a marker still on its way. */
    private fun trimDangling(s: String): String {
        val t = s.trimEnd()
        if (t.isEmpty()) return s
        val last = t.last()
        if (last != '*' && last != '_' && last != '`') return s
        if (t.length >= 2 && t[t.length - 2] == '\\') return s
        // an odd count of that marker on the line = the tail is an opener or half of a "**" closer still arriving
        // ("of *", "**4.0*"): drop the trailing marker run; an even count completes a span ("**4.0**", "*easy*")
        var count = 0; var k = 0
        while (k < t.length) { if (t[k] == '\\') { k += 2; continue }; if (t[k] == last) count++; k++ }
        return if (count % 2 == 1) t.trimEnd(last) else s
    }

    private fun merge(runs: List<Run>): List<Run> {
        val out = mutableListOf<Run>()
        runs.filter { it.text.isNotEmpty() }.forEach { r ->
            val p = out.lastOrNull()
            if (p != null && p.bold == r.bold && p.italic == r.italic && p.code == r.code) out[out.lastIndex] = p.copy(text = p.text + r.text)
            else out += r
        }
        return out
    }
}
