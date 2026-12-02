package com.deb.pulse.coach

import com.deb.pulse.coach.RichReply.Block
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v1.3.2 (coach.md): the lenient Visual-reply parser. Unknown or broken cards fall back to text, never vanish. */
class RichReplyTest {

    private val dayPlan = """
## Today at a glance
Recovery is **47 %**, so keep it moderate.

```pulse
{"type":"stat","label":"Recovery","value":"47","unit":"%","delta":"-12 vs your usual","tone":"down"}
```

```pulse
{"type":"progress","label":"Strain so far","value":3.2,"target":11,"unit":""}
```

## Plan
1. Easy cardio, 30 min
2. Core and glutes

- Skip heavy hinging
- In bed by **23:00**

```pulse
{"type":"steps","title":"Your day","items":[{"title":"Zone 2 ride","detail":"Keep HR under 140","meta":"18:00"},{"title":"Wind down","meta":"22:30"}]}
```
""".trimIndent()

    @Test fun parsesHeadingsListsAndCards() {
        val b = RichReply.parse(dayPlan)
        assertEquals(Block.Heading("Today at a glance", 2), b[0])
        assertTrue(b[1] is Block.Para && (b[1] as Block.Para).text.contains("**47 %**"))
        val stat = b[2] as Block.Stat
        assertEquals("47", stat.value); assertEquals("%", stat.unit); assertEquals("down", stat.tone)
        val pr = b[3] as Block.Progress
        assertEquals(3.2 / 11, pr.fraction, 1e-9)
        assertEquals(Block.Heading("Plan", 2), b[4])
        assertEquals(listOf("Easy cardio, 30 min", "Core and glutes"), (b[5] as Block.Numbered).items)
        assertEquals(2, (b[6] as Block.Bullets).items.size)
        val steps = b[7] as Block.Steps
        assertEquals("18:00", steps.items[0].meta); assertEquals("Wind down", steps.items[1].title)
        assertTrue(RichReply.isRich(b))
    }

    @Test fun plainProseIsNotRich() {
        val b = RichReply.parse("Recovery is 47 %, in the yellow.\n\nKeep strain to 10-13 and be in bed by 23:00.")
        assertEquals(2, b.size)
        assertFalse(RichReply.isRich(b))
    }

    @Test fun lenientJsonAndFenceTags() {
        // single quotes, unquoted keys, trailing comma, pulse-<type> tag, json tag with a type, one-line fence
        val s = """
```pulse-split
{title:'Calories by meal', unit:'kcal', items:[{label:'Breakfast',value:500},{label:'Lunch',value:"700 kcal"},{label:'Dinner',value:650},],}
```
```json
{"type":"table","columns":["Day","Focus"],"rows":[["Mon","Upper"],["Thu","Lower"]]}
```
```pulse {"type":"stat","label":"HRV","value":"86","unit":"ms"}```
""".trimIndent()
        val b = RichReply.parse(s)
        val sp = b[0] as Block.Split
        assertEquals(3, sp.items.size); assertEquals(700.0, sp.items[1].value, 0.0); assertEquals(1850.0, sp.sum, 0.0)
        val t = b[1] as Block.Table
        assertEquals(listOf("Day", "Focus"), t.columns); assertEquals("Upper", t.rows[0][1])
        assertEquals("86", (b[2] as Block.Stat).value)
    }

    @Test fun brokenOrUnknownCardsFallBackToText() {
        val b = RichReply.parse("""
```pulse
{"type":"radar","label":"Mystery","value":"9"}
```
```pulse
{"type":"stat","label":"Recovery", value: 
```
After.
""".trimIndent())
        assertTrue(b.none { it is Block.Stat })
        assertTrue(b[0] is Block.Para && (b[0] as Block.Para).text.contains("Mystery"))
        assertTrue(b.last() is Block.Para && (b.last() as Block.Para).text == "After.")
        // a progress card without a target, or a split with one slice, is not drawn
        assertEquals(null, RichReply.card("""{"type":"progress","label":"x","value":3}"""))
        assertEquals(null, RichReply.card("""{"type":"split","items":[{"label":"a","value":1}]}"""))
    }

    @Test fun unclosedCardWhileStreamingIsPending() {
        val partial = "## Plan\nHere it is.\n\n```pulse\n{\"type\":\"stat\",\"label\":\"Rec"
        val b = RichReply.parse(partial, streaming = true)
        assertEquals(Block.Pending, b.last())
        assertEquals(Block.Heading("Plan", 2), b[0])
        // once streaming ends, an unclosed fence is shown as text instead
        assertFalse(RichReply.parse(partial).contains(Block.Pending))
    }

    @Test fun routineAndMealPlanCards() {
        val b = RichReply.parse("""
```pulse
{"type":"routine","name":"Day A · Upper","exercises":[{"name":"Bench Press (Barbell)","sets":3,"reps":"6-8","rest_sec":150},{"name":"Lat Pulldown (Cable)","sets":"3","reps":10}],"note":"Mon and Thu"}
```
```pulse
{"type":"mealplan","kcal":2200,"protein_g":140,"carbs_g":240,"fat_g":70,"meals":{"breakfast":550,"lunch":750,"dinner":700,"snack":200},"note":"Maintain"}
```
""".trimIndent())
        val r = b[0] as Block.RoutinePlan
        assertEquals(2, r.exercises.size); assertEquals("6-8", r.exercises[0].reps); assertEquals(150, r.exercises[0].restSec)
        assertEquals(3, r.exercises[1].sets); assertEquals("10", r.exercises[1].reps)
        val m = b[1] as Block.MealPlanCard
        assertEquals(2200, m.kcal); assertEquals(200, m.meals["snacks"]); assertEquals("Maintain", m.note)
    }

    @Test fun inlineSpans() {
        assertEquals(listOf("In bed by " to false, "23:00" to true, " tonight." to false), RichReply.spans("In bed by **23:00** tonight."))
        assertEquals("Strain target", RichReply.stripInline("**Strain** `target`"))
    }

    @Test fun boldLineReadsAsHeading() {
        val b = RichReply.parse("**Phase 1: Base**\nTwo easy weeks.")
        assertEquals(Block.Heading("Phase 1: Base", 3), b[0])
        assertNotNull(b.getOrNull(1) as? Block.Para)
    }

    @Test fun typesetGluesUnitsAndDashesRangesOnly() {
        val nb = "\u00A0"; val en = "\u2013"
        assertEquals("Recovery is 47${nb}% and HRV 85${nb}ms, strain 10${en}13, 30${en}40${nb}min",
            RichReply.typeset("Recovery is 47 % and HRV 85 ms, strain 10-13, 30-40 min"))
        // dates, clock ranges, negatives and words that only start like a unit stay as written
        assertEquals("On 2026-11-01 18:00-19:00, -12 vs avg, 3 good days", RichReply.typeset("On 2026-11-01 18:00-19:00, -12 vs avg, 3 good days"))
    }
}
