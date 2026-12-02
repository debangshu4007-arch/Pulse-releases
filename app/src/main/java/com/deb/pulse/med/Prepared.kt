package com.deb.pulse.med

import com.deb.pulse.train.Region
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate

/*
 * v1.0.1 pre-prepared session (Deb: "downloaded and took time to fire up every time"). A background job
 * (ui/med/MedPrefetch.kt, WorkManager, unmetered network) writes a session for the user's last-used mode / length ahead of
 * time: the script here ([MedScriptJson]) and its voice clips in the normal TTS cache folder for that session id. Tapping
 * Start takes it when it is fresh ([PreparedStore.take]); a stale or mismatched one is deleted.
 */

/** MedScript ⇄ JSON (round-trips every block type). */
object MedScriptJson {
    fun encode(s: MedScript): JSONObject = JSONObject()
        .put("id", s.id).put("mode", s.mode.id).put("minutes", s.minutes).put("title", s.title).put("why", s.why ?: JSONObject.NULL)
        .put("sound", s.sound.id).put("style", s.voiceStyle).put("source", s.source.name).put("model", s.model ?: JSONObject.NULL)
        .put("blocks", JSONArray().apply {
            s.blocks.forEach { b ->
                put(when (b) {
                    is Block.Talk -> JSONObject().put("t", "talk").put("phase", b.phase.name).put("lines", JSONArray(b.lines))
                    is Block.Breathe -> JSONObject().put("t", "breathe").put("pattern", b.patternId).put("cycles", b.cycles).put("cues", b.spokenCues)
                    is Block.Scan -> JSONObject().put("t", "scan").put("steps", JSONArray().apply { b.steps.forEach { st -> put(JSONObject().put("r", st.region.name).put("line", st.line)) } })
                    is Block.Silence -> JSONObject().put("t", "silence").put("min", b.minSec).put("flex", b.flexible)
                })
            }
        })

    fun decode(o: JSONObject): MedScript? = runCatching {
        val mode = MedMode.of(o.getString("mode")) ?: return null
        val arr = o.getJSONArray("blocks")
        val blocks = (0 until arr.length()).map { i ->
            val b = arr.getJSONObject(i)
            when (b.getString("t")) {
                "talk" -> Block.Talk(b.getJSONArray("lines").let { a -> (0 until a.length()).map { a.getString(it) } }, Phase.valueOf(b.getString("phase")))
                "breathe" -> Block.Breathe(b.getString("pattern"), b.getInt("cycles"), b.optInt("cues", 2))
                "scan" -> Block.Scan(b.getJSONArray("steps").let { a -> (0 until a.length()).map { k -> a.getJSONObject(k).let { st -> ScanStep(Region.valueOf(st.getString("r")), st.getString("line")) } } })
                "silence" -> Block.Silence(b.getInt("min"), b.optBoolean("flex", true))
                else -> return null
            }
        }
        MedScript(o.getString("id"), mode, o.getInt("minutes"), o.getString("title"), o.optString("why").takeIf { !o.isNull("why") && it.isNotBlank() },
            blocks, SoundPreset.of(o.optString("sound")) ?: mode.sound, o.optString("style"), MedScript.Source.valueOf(o.optString("source", "OFFLINE")),
            o.optString("model").takeIf { !o.isNull("model") && it.isNotBlank() })
    }.getOrNull()
}

/** A session written ahead of time. [voiceId] = TtsVoice.id it was voiced with (null = no voice). */
data class PreparedSession(
    val id: String, val createdAt: Long, val date: LocalDate, val mode: MedMode, val minutes: Int, val voiceId: String?,
    val script: MedScript, val scriptNote: String?, val voicedLines: Int, val totalLines: Int,
) {
    /**
     * Usable for a request now: same mode and length, same voice, written today and within [MAX_AGE_MS], and every
     * opening line it needs is on disk ([hasClip]). The sound preset doesn't matter (it isn't part of the audio).
     */
    fun freshFor(mode: MedMode, minutes: Int, voiceId: String?, today: LocalDate, now: Long, headKeys: Collection<String>, hasClip: (String) -> Boolean): Boolean =
        this.mode == mode && this.minutes == minutes && this.voiceId == voiceId && date == today && now - createdAt in 0..MAX_AGE_MS &&
            (voiceId == null || headKeys.all(hasClip))

    fun toJson(): JSONObject = JSONObject().put("id", id).put("createdAt", createdAt).put("date", date.toString()).put("mode", mode.id)
        .put("minutes", minutes).put("voiceId", voiceId ?: JSONObject.NULL).put("script", MedScriptJson.encode(script))
        .put("scriptNote", scriptNote ?: JSONObject.NULL).put("voiced", voicedLines).put("lines", totalLines)

    companion object {
        /** A prepared session is "today's" for at most 12 hours (the script is written for the time of day). */
        const val MAX_AGE_MS = 12 * 3_600_000L

        fun fromJson(o: JSONObject): PreparedSession? = runCatching {
            PreparedSession(o.getString("id"), o.getLong("createdAt"), LocalDate.parse(o.getString("date")), MedMode.of(o.getString("mode"))!!,
                o.getInt("minutes"), o.optString("voiceId").takeIf { !o.isNull("voiceId") && it.isNotBlank() },
                MedScriptJson.decode(o.getJSONObject("script"))!!, o.optString("scriptNote").takeIf { !o.isNull("scriptNote") && it.isNotBlank() },
                o.optInt("voiced"), o.optInt("lines"))
        }.getOrNull()
    }
}

/** One prepared session at a time: cacheDir/med/prepared.json (+ its clips in the TTS cache folder s_<id>). */
class PreparedStore(private val cache: TtsCache) {
    private val file = File(cache.root, "prepared.json")

    fun peek(): PreparedSession? = runCatching { if (file.isFile) PreparedSession.fromJson(JSONObject(file.readText())) else null }.getOrNull()

    fun save(p: PreparedSession) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "prepared.json.tmp")
        tmp.writeText(p.toJson().toString())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        cache.sessionDir(p.id).takeIf { it.isDirectory }?.setLastModified(System.currentTimeMillis())
    }

    /** Drops the manifest; [deleteClips] also removes its audio (stale / unused). */
    fun discard(deleteClips: Boolean) {
        val p = peek()
        file.delete()
        if (deleteClips && p != null) cache.sessionDir(p.id).deleteRecursively()
    }

    /** Result of a Start tap: the prepared session when fresh (and it is consumed), else why not. */
    sealed class Take { data class Hit(val p: PreparedSession) : Take(); data class Miss(val why: String) : Take() }

    fun take(mode: MedMode, minutes: Int, voice: TtsVoice?, today: LocalDate, now: Long, headMs: Long = HEAD_MS): Take {
        val p = peek() ?: return Take.Miss("none prepared")
        val t = TimelineBuilder.build(p.script)
        val head = headKeys(t, headMs)
        val ok = p.freshFor(mode, minutes, voice?.id, today, now, head) { k ->
            val text = t.cues()[k] ?: return@freshFor false
            voice != null && cache.file(if (k.startsWith("cue:")) null else p.id, voice, text).let { it.isFile && it.length() > 0 }
        }
        return if (ok) { file.delete(); Take.Hit(p) } else {
            val why = when {
                p.mode != mode || p.minutes != minutes -> "prepared ${p.mode.id} ${p.minutes} min, asked ${mode.id} $minutes min"
                p.voiceId != voice?.id -> "voice changed"
                p.date != today || now - p.createdAt > PreparedSession.MAX_AGE_MS -> "stale (${p.date})"
                else -> "opening lines missing"
            }
            // Stale or for another voice: never useful again. Another mode/length today: keep it for when they pick it.
            if (why.startsWith("stale") || why == "voice changed" || why == "opening lines missing") discard(deleteClips = true)
            Take.Miss(why)
        }
    }

    companion object {
        /** Lines due in the opening window must be voiced before Play (also what a fresh prepared session must hold). */
        const val HEAD_MS = 20_000L

        /** Spoken-line keys due within [headMs] (always at least the first line). Breath words are optional. */
        fun headKeys(t: Timeline, headMs: Long = HEAD_MS): List<String> {
            val speak = t.events.filterIsInstance<Ev.Speak>()
            val within = speak.filter { it.startMs <= headMs }.map { it.key }
            return within.ifEmpty { speak.take(1).map { it.key } }
        }
    }
}
