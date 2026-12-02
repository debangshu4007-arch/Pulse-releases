package com.deb.pulse.coach

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class MemoryItem(
    val id: String,
    val fact: String,
    val addedAt: Long,
    val source: String = "live",
)

/**
 * Local-only long-term memory for Pulse Coach & Pulse Live.
 * Stored as JSON in [CoachPrefs] under [KEY], capped at [MAX_ITEMS] concise facts.
 */
object CoachMemory {
    const val KEY = "coach_memories"
    const val MAX_ITEMS = 25
    const val MAX_LEN = 140

    fun load(kv: CoachKv): List<MemoryItem> {
        val raw = kv.get(KEY)?.trim().orEmpty()
        if (raw.isEmpty()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val fact = o.optString("fact").trim()
                if (fact.isEmpty()) return@mapNotNull null
                val id = o.optString("id").trim().ifEmpty { UUID.randomUUID().toString().take(8) }
                val addedAt = o.optLong("added_at", 0L)
                val source = o.optString("source", "live").ifEmpty { "live" }
                MemoryItem(id = id, fact = fact, addedAt = addedAt, source = source)
            }
        }.getOrDefault(emptyList())
    }

    fun save(kv: CoachKv, items: List<MemoryItem>) {
        if (items.isEmpty()) {
            kv.put(KEY, null)
            return
        }
        val arr = JSONArray()
        items.take(MAX_ITEMS).forEach { item ->
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("fact", item.fact)
                    .put("added_at", item.addedAt)
                    .put("source", item.source)
            )
        }
        kv.put(KEY, arr.toString())
    }

    fun remember(
        kv: CoachKv,
        rawFact: String,
        source: String = "live",
        nowMs: Long = System.currentTimeMillis(),
    ): MemoryItem? {
        val cleaned = rawFact.trim().replace(Regex("\\s+"), " ").take(MAX_LEN).trim()
        if (cleaned.isEmpty()) return null
        val existing = load(kv)
        val match = existing.firstOrNull { it.fact.equals(cleaned, ignoreCase = true) }
        val item = MemoryItem(
            id = match?.id ?: UUID.randomUUID().toString().take(8),
            fact = cleaned,
            addedAt = nowMs,
            source = source,
        )
        val updated = (listOf(item) + existing.filterNot { it.id == item.id }).take(MAX_ITEMS)
        save(kv, updated)
        return item
    }

    fun forget(kv: CoachKv, query: String): Int {
        val q = query.trim()
        if (q.length < 2) return 0
        val existing = load(kv)
        val kept = existing.filterNot { it.id == q || it.fact.contains(q, ignoreCase = true) }
        val removed = existing.size - kept.size
        if (removed > 0) save(kv, kept)
        return removed
    }

    fun delete(kv: CoachKv, id: String): List<MemoryItem> {
        val kept = load(kv).filterNot { it.id == id }
        save(kv, kept)
        return kept
    }

    fun clear(kv: CoachKv) {
        kv.put(KEY, null)
    }

    fun toJson(items: List<MemoryItem>): JSONArray = JSONArray().apply {
        items.forEach { put(it.fact) }
    }
}
