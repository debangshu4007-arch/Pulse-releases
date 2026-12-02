package com.deb.pulse.coach

/**
 * v1.0.1: which Ask Pulse replies were cut off (and not yet continued), kept across app restarts so the "Continue"
 * button under the last cut-off reply comes back (was in memory only). Stored as a short id list in the coach
 * SharedPreferences, so the chat Room table needs no migration. Pure codec + bookkeeping, unit-tested.
 */
object TruncatedReplies {
    /** Only the newest few matter (Continue shows under the LAST reply); keeps the pref tiny. */
    const val KEEP = 20

    fun decode(s: String?): Set<Long> = s.orEmpty().split(',').mapNotNull { it.trim().toLongOrNull() }.filter { it > 0 }.toSet()

    fun encode(ids: Set<Long>): String = ids.filter { it > 0 }.sorted().takeLast(KEEP).joinToString(",")

    /** [ids] after a reply [id] finished: added when it is still cut off, removed once complete. Negative ids (unsaved rows) are never stored. */
    fun mark(ids: Set<Long>, id: Long, truncated: Boolean): Set<Long> = when {
        id <= 0 -> ids
        truncated -> (ids + id)
        else -> ids - id
    }

    /** Ids still present in the stored chat (drops ids of cleared / deleted rows). */
    fun prune(ids: Set<Long>, present: Collection<Long>): Set<Long> = ids.intersect(present.toSet())
}
