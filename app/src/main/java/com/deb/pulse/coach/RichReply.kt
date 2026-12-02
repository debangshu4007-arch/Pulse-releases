package com.deb.pulse.coach

import org.json.JSONArray
import org.json.JSONObject

/**
 * v1.3.2 (roadmap/v1.3.2/coach.md): Ask Pulse "Visual" replies. The model writes a small Markdown subset plus fenced
 * card blocks, and Pulse renders both natively (ui/screens/RichBlocks.kt) in the theme's own tokens:
 *
 *     ## Heading                 → [Block.Heading]
 *     short paragraph            → [Block.Para]   (**bold** kept as inline markup)
 *     - item / • item            → [Block.Bullets]
 *     1. item                    → [Block.Numbered]
 *     ```pulse {"type":"stat",…}```   → a card ([Block.Stat], [Block.Progress], [Block.Split], [Block.Steps], [Block.Table],
 *                                       [Block.RoutinePlan], [Block.MealPlanCard])
 *
 * The parser is lenient on purpose: fence tags `pulse`, `pulse-card`, `pulse-<type>` and `json` (with a "type") all
 * work, org.json accepts single quotes / unquoted keys, a trailing comma is dropped, and anything it can't use (an
 * unknown type, broken JSON, a card missing its numbers) falls back to the block's raw text as a paragraph, so a reply
 * never disappears. While streaming, an unclosed card fence becomes [Block.Pending] (a "building card" placeholder).
 * Pure Kotlin + org.json: nothing here is reflective, so R8 needs no keep rules.
 */
object RichReply {

    sealed class Block {
        data class Heading(val text: String, val level: Int = 2) : Block()
        data class Para(val text: String) : Block()
        data class Bullets(val items: List<String>) : Block()
        data class Numbered(val items: List<String>) : Block()
        /** Big value + label + optional delta. [tone]: "up" | "down" | "neutral" (colour only, never the meaning). */
        data class Stat(val label: String, val value: String, val unit: String? = null, val delta: String? = null, val tone: String = "neutral") : Block()
        data class Progress(val label: String, val value: Double, val target: Double, val unit: String? = null) : Block() {
            val fraction: Double get() = if (target > 0) (value / target).coerceIn(0.0, 1.0) else 0.0
        }
        data class Slice(val label: String, val value: Double)
        /** Segmented allocation bar + legend rows (calories per meal, time in zones…). */
        data class Split(val title: String?, val items: List<Slice>, val unit: String? = null, val total: Double? = null) : Block() {
            val sum: Double get() = items.sumOf { it.value }
        }
        data class Step(val title: String, val detail: String? = null, val meta: String? = null)
        data class Steps(val title: String?, val items: List<Step>) : Block()
        data class Table(val columns: List<String>, val rows: List<List<String>>) : Block()
        data class Ex(val name: String, val sets: Int, val reps: String, val restSec: Int? = null, val note: String? = null)
        /** A workout the coach built; "Save to routines" turns it into a [com.deb.pulse.train.Routine]. */
        data class RoutinePlan(val name: String, val exercises: List<Ex>, val note: String? = null) : Block()
        /** Daily targets the coach proposes; "Use as my meal plan" saves them (log/MealPlan.kt). */
        data class MealPlanCard(val kcal: Int, val proteinG: Int, val carbsG: Int, val fatG: Int, val meals: Map<String, Int>, val note: String? = null) : Block()
        /** An unclosed card fence while the reply is still streaming. */
        object Pending : Block()
    }

    private val FENCE = Regex("""^\s*(```|~~~)\s*([A-Za-z0-9_\-]*)\s*(.*)$""")
    private val HEADING = Regex("""^\s{0,3}(#{1,4})\s+(.+?)\s*#*\s*$""")
    private val BULLET = Regex("""^\s{0,6}[-*•]\s+(.+)$""")
    private val NUMBER = Regex("""^\s{0,6}(\d{1,2})[.)]\s+(.+)$""")
    private val RULE = Regex("""^\s*([-*_])\s*(\1\s*){2,}$""")

    private val UNIT_GLUE = Regex("""(\d) (%|ms|bpm|kcal|kg|km|min|h|g|sp|rpm)(?![\p{L}\d])""")
    private val NUM_RANGE = Regex("""(?<![\d.\-/:])(\d{1,4})-(\d{1,4})(?![\d.\-/:])""")
    /** v1.3.2 display typography: a number never wraps away from its unit ("47 %" stays on one line, no-break
     *  space) and numeric ranges get an en dash ("10-13" → "10–13"). Dates/times/negatives are left alone. Display
     *  only: the stored text is unchanged. */
    fun typeset(s: String): String = NUM_RANGE.replace(UNIT_GLUE.replace(s) { "${it.groupValues[1]}\u00A0${it.groupValues[2]}" }) { "${it.groupValues[1]}\u2013${it.groupValues[2]}" }

    /** True when [text] has anything beyond plain paragraphs (so the Plain style can keep its single-Text bubble). */
    fun isRich(blocks: List<Block>): Boolean = blocks.any { it !is Block.Para }

    fun parse(text: String, streaming: Boolean = false): List<Block> {
        val out = mutableListOf<Block>()
        val lines = text.replace("\r\n", "\n").split('\n')
        val para = StringBuilder()
        var bullets: MutableList<String>? = null
        var numbers: MutableList<String>? = null
        fun flushPara() { if (para.isNotBlank()) out += Block.Para(para.toString().trim()); para.clear() }
        fun flushLists() {
            bullets?.takeIf { it.isNotEmpty() }?.let { out += Block.Bullets(it.toList()) }; bullets = null
            numbers?.takeIf { it.isNotEmpty() }?.let { out += Block.Numbered(it.toList()) }; numbers = null
        }
        fun flushAll() { flushPara(); flushLists() }
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val f = FENCE.matchEntire(line)
            if (f != null) {
                flushAll()
                val tag = f.groupValues[2].lowercase()
                val sameLine = f.groupValues[3]
                val fence = f.groupValues[1]
                val body = StringBuilder(sameLine.removeSuffix(fence))
                var closed = sameLine.trimEnd().endsWith(fence) && sameLine.isNotBlank()
                var j = i + 1
                while (!closed && j < lines.size) {
                    val l = lines[j]
                    if (l.trim().startsWith(fence)) { closed = true; break }
                    body.append('\n').append(l); j++
                }
                val raw = body.toString().trim()
                if (!closed && streaming && isCardTag(tag, raw)) { out += Block.Pending; return out }
                val card = if (isCardTag(tag, raw)) card(raw, tag.removePrefix("pulse-").removePrefix("pulse").takeIf { it.isNotEmpty() && it != "card" }) else null
                when {
                    card != null -> out += card
                    raw.isNotEmpty() -> out += Block.Para(if (isCardTag(tag, raw)) fallbackText(raw) else raw)
                }
                i = if (closed) j + 1 else j
                continue
            }
            if (line.isBlank()) { flushAll(); i++; continue }
            if (RULE.matches(line)) { flushAll(); i++; continue }
            HEADING.matchEntire(line)?.let { m -> flushAll(); out += Block.Heading(stripInline(m.groupValues[2]), m.groupValues[1].length); i++; return@let } ?: run {
                val b = BULLET.matchEntire(line)
                val n = NUMBER.matchEntire(line)
                when {
                    b != null -> { flushPara(); numbers?.let { flushLists() }; (bullets ?: mutableListOf<String>().also { bullets = it }) += b.groupValues[1].trim() }
                    n != null -> { flushPara(); bullets?.let { flushLists() }; (numbers ?: mutableListOf<String>().also { numbers = it }) += n.groupValues[2].trim() }
                    // a lone "**Title**" line reads as a heading
                    Regex("""^\s*\*\*([^*]{2,60})\*\*:?\s*$""").matches(line) && para.isEmpty() -> { flushLists(); out += Block.Heading(line.trim().trim('*').trimEnd(':').trim(), 3) }
                    (bullets != null || numbers != null) && line.startsWith("  ") -> {
                        // continuation of the last list item
                        val l = bullets ?: numbers!!
                        l[l.lastIndex] = l.last() + " " + line.trim()
                    }
                    else -> { flushLists(); if (para.isNotEmpty()) para.append(' '); para.append(line.trim()) }
                }
                i++
            }
        }
        flushAll()
        return out
    }

    private fun isCardTag(tag: String, raw: String): Boolean =
        tag.startsWith("pulse") || ((tag == "json" || tag.isEmpty()) && raw.trimStart().startsWith("{") && raw.contains("\"type\""))

    /** Removes **bold** / __bold__ / *italic* / `code` markers (headings are drawn bold anyway; table cells). */
    fun stripInline(s: String): String = ChatMarkdown.plain(s).trim() // v1.0.1: also *italic*, unclosed markers

    /** Inline spans for a paragraph / list item: (text, bold) runs. `code` and *italic* markers are dropped. */
    fun spans(s: String): List<Pair<String, Boolean>> {
        val out = mutableListOf<Pair<String, Boolean>>()
        val re = Regex("""\*\*(.+?)\*\*|__(.+?)__""")
        var last = 0
        re.findAll(s).forEach { m ->
            if (m.range.first > last) out += clean(s.substring(last, m.range.first)) to false
            out += clean(m.groupValues[1].ifEmpty { m.groupValues[2] }) to true
            last = m.range.last + 1
        }
        if (last < s.length) out += clean(s.substring(last)) to false
        return out.filter { it.first.isNotEmpty() }
    }

    private fun clean(s: String) = s.replace(Regex("""`([^`]+)`"""), "$1").replace(Regex("""(?<![*\w])\*(?!\s)([^*]+?)\*(?!\w)"""), "$1")

    /** A broken card: say something readable instead of raw JSON. */
    private fun fallbackText(raw: String): String {
        val o = obj(raw)
        val parts = o?.let { j -> listOf("title", "label", "name", "value", "note", "text").mapNotNull { k -> j.optString(k).takeIf { it.isNotBlank() && it != "null" } } }.orEmpty()
        return parts.joinToString(" · ").ifEmpty { raw.replace(Regex("""[{}\[\]"]"""), " ").replace(Regex("""\s+"""), " ").trim() }
    }

    /** org.json is already lenient (single quotes, unquoted keys); trailing commas and smart quotes are fixed first. */
    fun obj(raw: String): JSONObject? {
        val s = raw.indexOf('{'); val e = raw.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        val t = raw.substring(s, e + 1).replace('“', '"').replace('”', '"').replace(Regex(""",\s*([}\]])"""), "$1")
        return runCatching { JSONObject(t) }.getOrNull()
    }

    private fun JSONObject.str(vararg k: String): String? = k.firstNotNullOfOrNull { key -> optString(key).trim().takeIf { it.isNotEmpty() && it != "null" } }
    private fun JSONObject.num(vararg k: String): Double? = k.firstNotNullOfOrNull { key ->
        when (val v = opt(key)) {
            is Number -> v.toDouble()
            is String -> v.replace(",", "").let { Regex("""-?\d+(\.\d+)?""").find(it)?.value?.toDoubleOrNull() }
            else -> null
        }
    }
    private fun JSONObject.arr(vararg k: String): JSONArray? = k.firstNotNullOfOrNull { optJSONArray(it) }

    /** One card from a fence body; null = not usable (the caller falls back to text). */
    fun card(raw: String, tagType: String? = null): Block? {
        val o = obj(raw) ?: return null
        val type = (o.str("type", "kind") ?: tagType ?: return null).lowercase().replace('_', '-')
        return runCatching {
            when (type) {
                "stat", "number", "metric", "big-number" -> {
                    val v = o.str("value") ?: return null
                    Block.Stat(o.str("label", "title") ?: "", v.take(16), o.str("unit")?.take(12), o.str("delta", "change", "sub")?.take(48),
                        (o.str("tone", "trend") ?: "neutral").lowercase().let { if (it in setOf("up", "down")) it else if (it == "good" || it == "positive") "up" else if (it == "bad" || it == "negative") "down" else "neutral" })
                }
                "progress", "target", "goal" -> {
                    val v = o.num("value", "current", "done") ?: return null
                    val t = o.num("target", "goal", "max") ?: return null
                    if (t <= 0) return null
                    Block.Progress(o.str("label", "title") ?: "", v, t, o.str("unit")?.take(12))
                }
                "split", "allocation", "breakdown", "segments" -> {
                    val a = o.arr("items", "segments", "slices", "data") ?: return null
                    val items = (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { s -> val v = s.num("value", "kcal", "min", "amount") ?: return@mapNotNull null; Block.Slice(s.str("label", "name") ?: "—", v) } }
                        .filter { it.value >= 0 }.take(8)
                    if (items.size < 2 || items.sumOf { it.value } <= 0) return null
                    Block.Split(o.str("title", "label"), items, o.str("unit"), o.num("total"))
                }
                "steps", "phases", "plan", "timeline" -> {
                    val a = o.arr("items", "steps", "phases") ?: return null
                    val items = (0 until a.length()).mapNotNull { i ->
                        a.optJSONObject(i)?.let { s -> Block.Step(s.str("title", "name", "label") ?: return@mapNotNull null, s.str("detail", "text", "description"), s.str("meta", "when", "time", "duration")) }
                            ?: a.optString(i).takeIf { it.isNotBlank() }?.let { Block.Step(it) }
                    }.take(10)
                    if (items.isEmpty()) return null
                    Block.Steps(o.str("title"), items)
                }
                "table" -> {
                    val cols = o.arr("columns", "headers", "cols")?.let { c -> (0 until c.length()).map { c.optString(it) } } ?: return null
                    val rowsA = o.arr("rows") ?: return null
                    val rows = (0 until rowsA.length()).mapNotNull { i -> rowsA.optJSONArray(i)?.let { r -> (0 until r.length()).map { r.optString(it) } } }
                    if (cols.isEmpty() || rows.isEmpty()) return null
                    Block.Table(cols.take(4), rows.take(12).map { r -> (r + List(cols.size) { "" }).take(cols.size.coerceAtMost(4)) })
                }
                "routine", "workout", "workout-plan" -> {
                    val a = o.arr("exercises", "items") ?: return null
                    val ex = (0 until a.length()).mapNotNull { i ->
                        val e = a.optJSONObject(i) ?: return@mapNotNull null
                        val name = e.str("name", "exercise") ?: return@mapNotNull null
                        Block.Ex(name.take(60), (e.num("sets")?.toInt() ?: 3).coerceIn(1, 10), (e.str("reps") ?: e.num("reps")?.toInt()?.toString() ?: "8-12").take(12),
                            e.num("rest_sec", "rest", "restSec")?.toInt()?.coerceIn(0, 600), e.str("note")?.take(80))
                    }.take(16)
                    if (ex.isEmpty()) return null
                    Block.RoutinePlan((o.str("name", "title") ?: "Coach plan").take(40), ex, o.str("note")?.take(160))
                }
                "mealplan", "meal-plan", "meals", "nutrition" -> {
                    val kcal = o.num("kcal", "calories")?.toInt() ?: return null
                    if (kcal !in 800..6000) return null
                    val mealsO = o.optJSONObject("meals")
                    val meals = linkedMapOf<String, Int>()
                    if (mealsO != null) listOf("breakfast", "lunch", "dinner", "snacks", "snack").forEach { k -> mealsO.num(k)?.toInt()?.let { meals[if (k == "snack") "snacks" else k] = it } }
                    val p = o.num("protein_g", "protein")?.toInt() ?: 0; val c = o.num("carbs_g", "carbs")?.toInt() ?: 0; val f = o.num("fat_g", "fat")?.toInt() ?: 0
                    Block.MealPlanCard(kcal, p, c, f, meals, o.str("note")?.take(160))
                }
                else -> null
            }
        }.getOrNull()
    }

    // ------------------------------------------------------------------------------------------ prompts

    /** The chat format for the Visual reply style (appended to the system prompt; replaces "no markdown, no lists"). */
    val VISUAL_FORMAT = """
Reply style: VISUAL. The person asked for easy-to-digest replies; the app renders a small Markdown subset and card blocks natively.
- Structure longer answers with "## " headings (2-4 words), short paragraphs (1-2 sentences), "- " bullets and "1. " numbered steps. **bold** for the key number or action. No other Markdown, no emojis, no tables in Markdown.
- Add a card where a number or plan reads better as a visual, as a fenced block tagged pulse holding ONE JSON object:
```pulse
{"type":"stat","label":"Recovery","value":"47","unit":"%","delta":"-12 vs your usual","tone":"down"}
```
Card types (use only these keys):
  stat: label, value (string), unit, delta, tone ("up"|"down"|"neutral")
  progress: label, value (number), target (number), unit
  split: title, unit, items [{label, value (number)}] (2-6 parts of a whole: calories per meal, minutes in zones, time per block)
  steps: title, items [{title, detail, meta}] (numbered phases or a day plan; meta = a time or duration)
  table: columns [..max 4], rows [[..]] (max 8 rows)
- Use 1-4 cards per reply, only with numbers from the context. Keep total text under about 180 words; cards carry the numbers.
""".trim()

    /** Plain style (the default): unchanged prose, but plans still come as cards so the app can save them. */
    val PLAIN_FORMAT = """
Reply style: PLAIN. Short prose paragraphs, no Markdown, no lists, unless you are delivering a workout plan or meal plan (below).
""".trim()

    /**
     * Plans (both styles): the app can save a workout as a routine and targets as the meal plan, so these always come as
     * cards. Offering to build one is welcome when it fits the question.
     */
    val PLAN_FORMAT = """
Plans: you can build the person a custom workout plan or a meal plan, and the app saves them.
- Before building, if the goal, days per week, session length, equipment, or (for meals) goal and diet are unknown, ask at most two short questions first. Use "profile", "nutrition" and "injuries" from the context.
- A workout plan is one or more routine cards (one per training day), each with exercises from "exercise_library" when it is in the context:
```pulse
{"type":"routine","name":"Day A · Upper","exercises":[{"name":"Bench Press (Barbell)","sets":3,"reps":"6-8","rest_sec":150,"note":"RPE 8"}],"note":"Mon and Thu"}
```
- A meal plan is one mealplan card with daily targets (kcal and grams) split across meals (kcal per meal adds up to the total), then 2-4 sentences on how to hit it:
```pulse
{"type":"mealplan","kcal":2200,"protein_g":140,"carbs_g":240,"fat_g":70,"meals":{"breakfast":550,"lunch":750,"dinner":700,"snacks":200},"note":"Maintain"}
```
- Base meal targets on the Mifflin-St Jeor numbers in "nutrition.formula" when present; say briefly if you change them and why.
- Never prescribe through an injury listed in the context; pick the safer variation.
""".trim()

    /** The automatic follow-up after a reply stopped for length. */
    const val CONTINUE_PROMPT = "Your last reply was cut off by the length limit. Continue exactly where it stopped, mid-sentence if needed. Don't repeat anything, don't apologise, don't add a preface."
}
