package com.deb.pulse.coach

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoachMemoryTest {

    private class MemKv : CoachKv {
        val map = mutableMapOf<String, String?>()
        override fun get(k: String): String? = map[k]
        override fun put(k: String, v: String?) {
            if (v == null) map.remove(k) else map[k] = v
        }
    }

    @Test fun rememberDeduplicatesAndCapsAtMaxItems() {
        val kv = MemKv()
        assertNull(CoachMemory.remember(kv, "   "))

        val first = CoachMemory.remember(kv, "Vegetarian diet", nowMs = 100L)!!
        CoachMemory.remember(kv, "Wakes up at 7:00 AM", nowMs = 200L)
        val dup = CoachMemory.remember(kv, "vegetarian diet", nowMs = 300L)!!
        assertEquals(first.id, dup.id)
        val loaded = CoachMemory.load(kv)
        assertEquals(2, loaded.size)
        assertEquals("vegetarian diet", loaded.first().fact)

        for (i in 1..30) {
            CoachMemory.remember(kv, "Fact number $i", nowMs = 1_000L + i)
        }
        val capped = CoachMemory.load(kv)
        assertEquals(CoachMemory.MAX_ITEMS, capped.size)
        assertEquals("Fact number 30", capped.first().fact)
    }

    @Test fun forgetDeleteClearAndToJson() {
        val kv = MemKv()
        val a = CoachMemory.remember(kv, "Left shoulder impingement", nowMs = 10L)!!
        CoachMemory.remember(kv, "Prefers morning workouts", nowMs = 20L)
        CoachMemory.remember(kv, "Lactose intolerant", nowMs = 30L)

        assertEquals(0, CoachMemory.forget(kv, "a")) // too short
        assertEquals(1, CoachMemory.forget(kv, "lactose"))
        assertEquals(2, CoachMemory.load(kv).size)

        val afterDel = CoachMemory.delete(kv, a.id)
        assertEquals(1, afterDel.size)
        assertEquals("Prefers morning workouts", afterDel.single().fact)

        val arr = CoachMemory.toJson(afterDel)
        assertEquals(1, arr.length())
        assertEquals("Prefers morning workouts", arr.getString(0))

        CoachMemory.clear(kv)
        assertTrue(CoachMemory.load(kv).isEmpty())
    }
}
