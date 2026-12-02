package com.deb.pulse.med

import com.deb.pulse.coach.Coach
import com.deb.pulse.coach.CoachHttp
import com.deb.pulse.coach.CoachModel
import com.deb.pulse.coach.CoachPlan
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.Redact
import com.deb.pulse.coach.WireFormat
import com.deb.pulse.score.DailyScore
import com.deb.pulse.train.Region
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.roundToInt

/**
 * What the coach may know when it writes today's session: aggregates only (no names, ids or raw samples), the same
 * privacy rule as the daily note. Missing values stay null.
 */
data class MedContext(
    val mode: MedMode,
    val minutes: Int,
    val localTime: LocalTime,
    val date: LocalDate,
    val recovery: Int? = null,
    val strain: Double? = null,
    val sleepScore: Int? = null,
    val sleptMin: Int? = null,
    val sleepDebtMin: Int? = null,
    val hrvVsBaselinePct: Int? = null,
    /** Titles of the last few sessions, so today's doesn't repeat them. */
    val recentTitles: List<String> = emptyList(),
) {
    val dayPart: String get() = when (localTime.hour) {
        in 4..10 -> "morning"; in 11..16 -> "afternoon"; in 17..20 -> "evening"; else -> "night"
    }

    fun toJson(): JSONObject = JSONObject()
        .put("mode", mode.id).put("minutes", minutes).put("time_of_day", dayPart).put("local_time", "%02d:%02d".format(localTime.hour, localTime.minute))
        .put("recovery_pct", recovery ?: JSONObject.NULL).put("strain_0_21", strain?.let { (it * 10).roundToInt() / 10.0 } ?: JSONObject.NULL)
        .put("sleep_score_pct", sleepScore ?: JSONObject.NULL).put("slept_min", sleptMin ?: JSONObject.NULL)
        .put("sleep_debt_min", sleepDebtMin ?: JSONObject.NULL).put("hrv_vs_baseline_pct", hrvVsBaselinePct ?: JSONObject.NULL)
        .put("recent_titles", JSONArray(recentTitles.take(5)))

    companion object {
        /** From the newest scored day (Today's data). */
        fun from(score: DailyScore?, mode: MedMode, minutes: Int, time: LocalTime, date: LocalDate, recent: List<String> = emptyList()): MedContext {
            val r = score?.recovery
            val hrvPct = if (score?.hrvRmssd != null && r?.hrvBaselineMean != null && r.hrvBaselineMean > 0)
                ((score.hrvRmssd / r.hrvBaselineMean - 1) * 100).roundToInt() else null
            val s = score?.sleep
            return MedContext(mode, minutes.coerceIn(MedMode.MIN_MINUTES, MedMode.MAX_MINUTES), time, date, r?.score, score?.strain?.strain,
                s?.score, s?.asleepMin?.takeIf { it > 0 }?.roundToInt(), s?.debtMin?.roundToInt(), hrvPct, recent)
        }
    }
}

/** Which mode to suggest first (pure). Recovery is suggested when recovery is low (< 34, the red band). */
object MedAdvisor {
    fun suggest(recovery: Int?, sleepDebtMin: Int?, time: LocalTime): MedMode = when {
        recovery != null && recovery < 34 -> MedMode.RECOVERY
        time.hour >= 21 || time.hour < 4 -> MedMode.SLEEP
        (sleepDebtMin ?: 0) >= 90 && time.hour >= 17 -> MedMode.SLEEP
        time.hour in 6..14 && (recovery ?: 50) >= 67 -> MedMode.FOCUS
        else -> MedMode.CALM
    }

    /** "Recovery is low today, so this one is exhale-led" style reason, or null. */
    fun reason(mode: MedMode, recovery: Int?, time: LocalTime): String? = when (mode) {
        MedMode.RECOVERY -> if (recovery != null && recovery < 34) "Recovery is low today, so this one leans on long, easy exhales." else null
        MedMode.SLEEP -> if (time.hour >= 21 || time.hour < 4) "It's late, so this one winds you down for sleep." else null
        MedMode.FOCUS -> if (time.hour in 6..14) "A steady session to set up your attention for the day." else null
        else -> null
    }
}

/**
 * The AI-written session: prompt, strict JSON schema, request for both wire formats, and a validating parser. The
 * structure (arrive, settle, practice, return), timing and safety are enforced here and in the timeline builder; the
 * model only writes words and picks from allowed patterns and regions. Anything that doesn't validate falls back to
 * [OfflineScripts].
 */
object ScriptGen {
    const val MAX_TOKENS = 2600
    /** Longer than the note: a whole script, and some providers think first. */
    const val TIMEOUT_MS = 60_000
    const val MAX_LINE = 220
    const val MIN_LINE = 2
    private val BANNED = Regex("""\b(cure[sd]?|diagnos\w*|medicat\w*|prescri\w*|guarantee\w*|disease|treatments?)\b""", RegexOption.IGNORE_CASE)

    val SYSTEM = """
You write guided meditation scripts for Pulse, a personal fitness app. Voice: warm, plain, unhurried; second person; short sentences that can be read aloud. Never make medical claims, never diagnose, never promise outcomes, never mention numbers from the data. No stage directions, no brackets, no emoji, no markdown: every line is read aloud verbatim by a text-to-speech voice. Silence is placed by the app, so don't write "pause" or count seconds. Never ask the listener to hold their breath beyond what the chosen pattern does.
""".trim()

    fun task(ctx: MedContext): String {
        val pace = ctx.mode.pace
        val words = wordBudget(ctx.mode, ctx.minutes)
        val patterns = ctx.mode.patterns.joinToString(", ")
        val scan = if (ctx.mode == MedMode.BODY_SCAN) "\n- Include exactly one block of type \"scan\" with 6-15 regions in head-to-toe order, from: ${ScanOrder.DEFAULT.joinToString(", ") { it.name }}. Each region gets one line that names the area and invites it to soften." else ""
        return """
Write today's ${ctx.mode.label} session of ${ctx.minutes} minutes for this person (context JSON below; let recovery, strain, sleep and time of day shape the tone and the focus, without quoting any numbers).
Rules:
- Blocks in this order: one "talk" block with phase "arrive" (3-6 lines), then one or more practice blocks, then one "talk" block with phase "return" (2-4 lines).
- Practice blocks may be: "talk" (phase "settle" or "practice", 1-5 lines), "breathe" (pattern one of: $patterns; cycles 0 means fill the remaining time, else 3-12), "silence" (seconds 20-600), and for body scan "scan".$scan
- Total spoken words at most $words (about ${pace.wpm} words per minute; most of the session is silence and breathing).
- Title: 2-5 words, fresh, not one of recent_titles. "why": one short sentence (max 18 words) on why this session suits today, or "".
- voice_style: 3-8 words describing delivery (e.g. "soft, slow, warm, close"), constant for the session.
- soundscape: one of ${SoundPreset.entries.joinToString(", ") { it.id }}.
Unused fields: empty string, empty array or 0.
""".trim()
    }

    /** Spoken-word budget for a mode and length. */
    fun wordBudget(mode: MedMode, minutes: Int): Int = (mode.pace.wpm * minutes * mode.pace.speechShareMax).roundToInt().coerceAtLeast(40)

    fun schema(): JSONObject {
        fun str() = JSONObject().put("type", "string")
        fun int() = JSONObject().put("type", "integer")
        fun arr(items: JSONObject) = JSONObject().put("type", "array").put("items", items)
        fun obj(vararg props: Pair<String, JSONObject>): JSONObject {
            val p = JSONObject(); props.forEach { p.put(it.first, it.second) }
            return JSONObject().put("type", "object").put("properties", p).put("required", JSONArray(props.map { it.first })).put("additionalProperties", false)
        }
        val region = obj("region" to JSONObject().put("type", "string").put("enum", JSONArray(ScanOrder.DEFAULT.map { it.name })), "line" to str())
        val block = obj(
            "type" to JSONObject().put("type", "string").put("enum", JSONArray(listOf("talk", "breathe", "silence", "scan"))),
            "phase" to JSONObject().put("type", "string").put("enum", JSONArray(listOf("arrive", "settle", "practice", "return", ""))),
            "lines" to arr(str()), "pattern" to str(), "cycles" to int(), "seconds" to int(), "regions" to arr(region),
        )
        return obj("title" to str(), "why" to str(), "mode" to str(), "minutes" to int(), "voice_style" to str(), "soundscape" to str(), "blocks" to arr(block))
    }

    /** The chat request (same endpoints, headers and format step-down as the coach note). */
    fun request(m: CoachModel, key: String, ctx: MedContext, jsonMode: Int, t: Coach.Target): Coach.Request {
        val user = task(ctx) + "\n\nContext:\n" + ctx.toJson().toString()
        val openAi = t.provider == CoachProvider.OPENAI
        val body = JSONObject().put("model", m.id).put(if (openAi) "max_completion_tokens" else "max_tokens", MAX_TOKENS)
        if (!openAi) body.put("temperature", 0.8)
        when (if (t.provider == CoachProvider.OPENCODE) m.format else WireFormat.OPENAI_CHAT) {
            WireFormat.OPENAI_CHAT -> {
                body.put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", SYSTEM)).put(JSONObject().put("role", "user").put("content", user)))
                when (jsonMode) {
                    2 -> body.put("response_format", JSONObject().put("type", "json_schema")
                        .put("json_schema", JSONObject().put("name", "pulse_med_session").put("strict", true).put("schema", schema())))
                    1 -> body.put("response_format", JSONObject().put("type", "json_object"))
                }
            }
            WireFormat.ANTHROPIC -> {
                body.put("system", SYSTEM + "\n\nReply with a single JSON object only (no prose, no code fence), matching this JSON schema:\n" + schema())
                body.put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", user)))
            }
        }
        return Coach.Request(Coach.chatUrl(m, t), Coach.headers(m, key, t), body.toString())
    }

    /** Cleans one spoken line: strips stage directions, tags, markdown and emoji; null if nothing usable is left. */
    fun cleanLine(raw: String): String? {
        var s = raw.replace(Regex("""\[[^\]]*]|\([^)]*\)|<[^>]*>|\*+|_+|#+|`+"""), " ")
        s = s.replace(Regex("""[\p{So}\p{Cn}]"""), "")
        s = s.replace(Regex("""\s+"""), " ").trim().trim('"', '\'', '“', '”').trim()
        if (s.length < MIN_LINE || s.none { it.isLetter() }) return null
        if (BANNED.containsMatchIn(s)) return null
        if (s.length > MAX_LINE) s = s.take(MAX_LINE).substringBeforeLast(' ').trimEnd(',', ';') + "."
        return s
    }

    /**
     * Validates a model reply into a script for [ctx]. Null when the shape is wrong (the caller falls back). Clamps
     * cycles and silences, keeps only allowed patterns and regions, trims practice lines over the word budget.
     */
    fun parse(text: String, ctx: MedContext, id: String, model: String? = null): MedScript? {
        val o = Coach.extractJson(text) ?: return null
        val arr = o.optJSONArray("blocks") ?: return null
        val blocks = ArrayList<Block>()
        for (i in 0 until arr.length()) {
            val b = arr.optJSONObject(i) ?: continue
            when (b.optString("type").trim().lowercase()) {
                "talk" -> {
                    val lines = b.optJSONArray("lines").strings().mapNotNull(::cleanLine).take(6)
                    if (lines.isEmpty()) continue
                    val phase = when (b.optString("phase").trim().lowercase()) {
                        "arrive" -> Phase.ARRIVE; "settle" -> Phase.SETTLE; "return" -> Phase.RETURN; else -> Phase.PRACTICE
                    }
                    blocks += Block.Talk(lines, phase)
                }
                "breathe" -> {
                    val pid = b.optString("pattern").trim().lowercase()
                    val pid2 = if (pid in ctx.mode.patterns) pid else ctx.mode.patterns.first()
                    val p = BreathLibrary.of(pid2) ?: continue
                    val c = b.optInt("cycles", 0)
                    blocks += Block.Breathe(p.id, if (c <= 0) 0 else c.coerceIn(3, minOf(12, p.maxCycles)))
                }
                "silence" -> blocks += Block.Silence(b.optInt("seconds", 60).coerceIn(20, 600))
                "scan" -> {
                    if (ctx.mode != MedMode.BODY_SCAN) continue
                    val ra = b.optJSONArray("regions") ?: continue
                    val seen = HashSet<Region>()
                    val steps = (0 until ra.length()).mapNotNull { j ->
                        val r = ra.optJSONObject(j) ?: return@mapNotNull null
                        val reg = runCatching { Region.valueOf(r.optString("region").trim().uppercase()) }.getOrNull()
                            ?.takeIf { it in ScanOrder.ALLOWED && seen.add(it) } ?: return@mapNotNull null
                        ScanStep(reg, cleanLine(r.optString("line")) ?: return@mapNotNull null)
                    }.sortedBy { ScanOrder.DEFAULT.indexOf(it.region) }
                    if (steps.size >= 5) blocks += Block.Scan(steps)
                }
            }
        }
        // Shape: arrive first, return last, something in between.
        val first = blocks.firstOrNull() as? Block.Talk ?: return null
        val last = blocks.lastOrNull() as? Block.Talk ?: return null
        if (first.phase != Phase.ARRIVE || last.phase != Phase.RETURN || blocks.size < 3) return null
        if (ctx.mode == MedMode.BODY_SCAN && blocks.none { it is Block.Scan }) return null
        if (ctx.mode in setOf(MedMode.BOX, MedMode.RECOVERY, MedMode.CALM, MedMode.SLEEP, MedMode.FOCUS) && blocks.none { it is Block.Breathe }) {
            // Every breath-led mode keeps at least one paced block: add the default before the return.
            blocks.add(blocks.lastIndex, Block.Breathe(ctx.mode.patterns.first(), 0))
        }
        val trimmed = trimToBudget(blocks, wordBudget(ctx.mode, ctx.minutes))
        val title = cleanLine(o.optString("title"))?.take(40)?.trimEnd('.') ?: ctx.mode.label
        val why = cleanLine(o.optString("why"))?.takeIf { it.split(' ').size <= 24 }
        val style = o.optString("voice_style").replace(Regex("""[^\p{L} ,\-]"""), "").trim().take(60).ifBlank { TtsVoices.defaultStyle(ctx.mode) }
        val sound = SoundPreset.of(o.optString("soundscape")) ?: ctx.mode.sound
        return MedScript(id, ctx.mode, ctx.minutes, title, why, trimmed, sound, style, MedScript.Source.AI, model)
    }

    private fun words(s: String) = s.split(' ').count { it.isNotBlank() }

    /** Drops practice / settle lines from the end until the script is within [budget] words (arrival + return kept). */
    fun trimToBudget(blocks: List<Block>, budget: Int): List<Block> {
        val out = blocks.toMutableList()
        fun total() = out.sumOf { b -> when (b) { is Block.Talk -> b.lines.sumOf(::words); is Block.Scan -> b.steps.sumOf { words(it.line) }; else -> 0 } }
        while (total() > budget) {
            val i = out.indexOfLast { it is Block.Talk && (it.phase == Phase.PRACTICE || it.phase == Phase.SETTLE) }
            if (i < 0) break
            val t = out[i] as Block.Talk
            if (t.lines.size <= 1) out.removeAt(i) else out[i] = t.copy(lines = t.lines.dropLast(1))
        }
        return out
    }

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }
}

/** Result of asking the coach: always a usable script; [error] says why it's the offline one. */
data class ScriptResult(val script: MedScript, val error: String? = null)

/**
 * Asks the user's coach provider for today's session through the coach HTTP seam (fake in tests). Same plan fallback
 * as the coach (OpenCode 402 → other plan) and the same 2 → 1 → 0 response_format step-down. Never throws.
 */
class MedCoach(private val http: CoachHttp, private val userAgent: String = Coach.userAgent(), private val log: (String) -> Unit = {}) {
    fun write(ctx: MedContext, id: String, model: CoachModel?, key: String?, plan: CoachPlan = CoachPlan.DEFAULT,
              provider: CoachProvider = CoachProvider.OPENCODE, base: String? = null): ScriptResult {
        val offline = OfflineScripts.build(ctx, id)
        if (!ctx.mode.voiced) return ScriptResult(offline)
        if (model == null || key.isNullOrBlank() || model.id.isBlank()) return ScriptResult(offline, "no coach key")
        if (provider == CoachProvider.CUSTOM && Coach.normalizeBase(base) == null) return ScriptResult(offline, "no base URL")
        val first = attempt(ctx, id, model, key, Coach.Target(plan, medSession(id), userAgent, provider, base))
        if (first is Res.Ok) return ScriptResult(first.s)
        val f = first as Res.Fail
        if (provider == CoachProvider.OPENCODE && f.code == 402) {
            val second = attempt(ctx, id, model, key, Coach.Target(plan.other, medSession(id), userAgent, provider, base))
            if (second is Res.Ok) return ScriptResult(second.s)
        }
        return ScriptResult(offline, f.msg)
    }

    companion object {
        /** v1.0.1: OpenCode Go rejects (HTTP 400 "Request is missing x-opencode-session") requests without a session id: one per session script. */
        fun medSession(sessionId: String) = "pulse-med-$sessionId"
    }

    private sealed class Res { class Ok(val s: MedScript) : Res(); class Fail(val code: Int, val msg: String) : Res() }

    private fun attempt(ctx: MedContext, id: String, model: CoachModel, key: String, t: Coach.Target): Res {
        val fmt = if (t.provider == CoachProvider.OPENCODE) model.format else WireFormat.OPENAI_CHAT
        var mode = if (fmt == WireFormat.OPENAI_CHAT) 2 else 1
        while (true) {
            val r = ScriptGen.request(model, key, ctx, mode, t)
            log(Redact.scrub("POST ${r.url} med=${ctx.mode.id} min=${ctx.minutes} jsonMode=$mode", key))
            val resp = runCatching { http.post(r.url, r.headers, r.body, ScriptGen.TIMEOUT_MS) }.getOrElse { CoachHttp.Resp(-1, null, it.javaClass.simpleName) }
            log(Redact.scrub("-> ${resp.code}", key))
            if (resp.code == 400 && mode > 0 && fmt == WireFormat.OPENAI_CHAT && resp.body?.contains("response_format", true) != false) { mode--; continue }
            if (resp.code !in 200..299) return Res.Fail(resp.code, Redact.scrub(Coach.errorText(resp.code, resp.body, model.id, resp.headers, t.provider), key))
            val text = Coach.replyText(fmt, resp.body.orEmpty()) ?: return Res.Fail(resp.code, "empty reply")
            val s = ScriptGen.parse(text, ctx, id, model.id) ?: return Res.Fail(resp.code, "reply didn't match the session format")
            return Res.Ok(s)
        }
    }
}

/**
 * Safe offline sessions (no network, no key, or a reply that didn't validate). Hand-written lines, a few variants per
 * section picked by date so consecutive days differ. Same structure the AI must follow.
 */
object OfflineScripts {
    private fun <T> pick(options: List<T>, seed: Int, salt: Int): T = options[Math.floorMod(seed * 31 + salt * 17, options.size)]

    private val ARRIVE = listOf(
        listOf("Welcome. Find a position that feels steady, and let your eyes close or soften.",
            "There's nothing to get right here. Just arrive.",
            "Notice the weight of your body, and let whatever is underneath you take it.",
            "Let your breath be as it is for a moment."),
        listOf("Hi. Settle in wherever you are, and let your gaze drop or your eyes close.",
            "For the next few minutes there's nowhere else to be.",
            "Feel where your body touches the ground, the chair, or the bed.",
            "And let the breath arrive on its own."),
        listOf("Welcome back. Take a moment to get comfortable.",
            "Let your shoulders drop a little, and unclench your jaw.",
            "Notice the sounds around you, near and far, without needing to do anything about them.",
            "Now bring your attention to the breath."),
    )
    private val RETURN = listOf(
        listOf("Begin to let the breath find its own rhythm again.", "Notice how you feel now, without judging it.", "When you're ready, open your eyes, and take this steadiness with you."),
        listOf("Slowly let the practice go.", "Feel your body here, resting and supported.", "In your own time, come back, gently."),
        listOf("Let the guidance fall away now.", "Take one more easy breath, just for you.", "And whenever it feels right, open your eyes."),
    )
    private val RETURN_SLEEP = listOf(
        listOf("There's nothing left to do now.", "Let the breath carry you.", "Sleep well."),
        listOf("You can let go of the guidance completely.", "Let your body grow heavy, and drift."),
    )

    private val BREATH_INTRO = mapOf(
        "calm46" to listOf("We'll breathe in for four, and out a little longer, for six.", "Follow the gentle pulses if your eyes are closed: rising to breathe in, fading to breathe out."),
        "coherent" to listOf("Let's breathe evenly now, in and out at the same easy pace.", "The pulses will guide you; there's no need to count."),
        "sigh" to listOf("We'll use a calming breath: a breath in through the nose, a small extra sip at the top, then a long, slow breath out.", "Let the long exhale do the work."),
        "focus" to listOf("Breathe in, pause briefly at the top, and let the breath out slowly.", "Keep your attention resting on the feeling of the breath."),
        "box4" to listOf("Box breathing has four even sides: in, hold, out, hold.", "Four counts each. The pulses will mark every side."),
        "box5" to listOf("Now we'll lengthen each side to five, if that feels comfortable.", "If it doesn't, simply breathe naturally."),
        "sleep478" to listOf("Breathe in quietly through your nose, hold gently, then breathe out slowly through your mouth.", "Just a few rounds of this. Let it be soft, never strained."),
        "sleepslow" to listOf("Let each breath out become slow and long.", "Like a wave going out."),
    )
    private val PRACTICE = mapOf(
        MedMode.CALM to listOf(
            listOf("Now let the counting go, and simply rest with the breath.", "When the mind wanders, and it will, notice where it went, and come back."),
            listOf("Let the breath breathe itself.", "Each time you notice a thought, let it pass like weather, and return to the breath."),
        ),
        MedMode.FOCUS to listOf(
            listOf("Now choose one point to rest your attention on: the breath at the tip of the nose.", "Each time attention slips, bring it back. That return is the training."),
            listOf("Let attention narrow to a single thing: the sensation of breathing.", "Distractions will come. Notice them, label them as thinking, and return."),
        ),
        MedMode.SLEEP to listOf(
            listOf("Now let the breath be slow and easy, without any effort.", "Let the day go, piece by piece. Nothing needs solving now."),
            listOf("Feel your body becoming heavier, sinking into the bed.", "If thoughts come, let them float past, like distant traffic."),
        ),
        MedMode.RECOVERY to listOf(
            listOf("Your body has been working hard. This is time to let it rest.", "With every breath out, let a little more effort leave the body."),
            listOf("Let this be easy. Rest is part of training.", "Feel the support underneath you, and let the long exhales slow everything down."),
        ),
        MedMode.BOX to listOf(
            listOf("Good. Keep the four sides even.", "If your mind drifts, the next side is always a fresh start."),
        ),
        MedMode.BODY_SCAN to listOf(
            listOf("We'll move slowly through the body, from head to feet.", "At each place, just notice. If it wants to soften, let it."),
        ),
    )
    /** Short check-ins spread through longer sessions (Headspace-style "if you've wandered, come back"). */
    private val REMINDERS = listOf(
        "If you've drifted into thought, that's fine. Gently come back to the breath.",
        "Notice the body resting, and the breath moving on its own.",
        "Let go a little more with the next breath out.",
        "There's nothing to fix. Just this breath, and then the next.",
        "If the mind is busy, let it be busy, and rest underneath it.",
        "Feel the support beneath you, holding all of your weight.",
    )
    private val REMINDERS_SLEEP = listOf(
        "Let the body grow heavier.", "Nothing to do now. Just rest.", "Let each breath be a little slower.", "Sinking, softening, letting go.",
    )
    private val SCAN_LINES = listOf(
        "Bring your attention to %s. Notice what's there, and let it soften.",
        "Move to %s. No need to change anything, just notice.",
        "Now %s. Let any tension there melt a little.",
        "Rest your attention on %s, and breathe into it.",
    )

    fun build(ctx: MedContext, id: String): MedScript {
        val seed = ctx.date.toEpochDay().toInt()
        val mode = ctx.mode
        if (!mode.voiced) {
            return MedScript(id, mode, ctx.minutes, "Open timer", null, listOf(Block.Silence(60)), mode.sound, TtsVoices.defaultStyle(mode), MedScript.Source.TIMER)
        }
        val blocks = ArrayList<Block>()
        blocks += Block.Talk(pick(ARRIVE, seed, 1).let { if (ctx.minutes <= 5) it.take(3) else it }, Phase.ARRIVE)
        val pattern = if (mode == MedMode.SLEEP && ctx.minutes < 8) "sleepslow" else mode.patterns.first()
        when (mode) {
            MedMode.BODY_SCAN -> {
                blocks += Block.Talk(pick(PRACTICE.getValue(mode), seed, 2), Phase.SETTLE)
                if (ctx.minutes > 5) blocks += Block.Breathe("calm46", 4)
                val regions = ScanOrder.forMinutes(ctx.minutes)
                blocks += Block.Scan(regions.mapIndexed { i, r -> ScanStep(r, SCAN_LINES[(i + seed).mod(SCAN_LINES.size)].format(ScanOrder.spoken(r))) })
                blocks += Block.Talk(listOf("Now feel the whole body at once, breathing, resting."), Phase.PRACTICE)
                blocks += Block.Silence(30)
            }
            MedMode.SLEEP -> {
                blocks += Block.Talk(BREATH_INTRO.getValue(pattern), Phase.SETTLE)
                blocks += Block.Breathe(pattern, if (pattern == "sleep478") 4 else 0)
                if (pattern == "sleep478") {
                    blocks += Block.Talk(BREATH_INTRO.getValue("sleepslow"), Phase.SETTLE)
                    blocks += Block.Breathe("sleepslow", 0, spokenCues = 1)
                }
                blocks += Block.Talk(pick(PRACTICE.getValue(mode), seed, 3), Phase.PRACTICE)
                blocks += Block.Silence(60)
            }
            else -> {
                blocks += Block.Talk(BREATH_INTRO.getValue(pattern), Phase.SETTLE)
                blocks += Block.Breathe(pattern, 0)
                blocks += Block.Talk(pick(PRACTICE.getValue(mode), seed, 4), Phase.PRACTICE)
                if (mode != MedMode.BOX) blocks += Block.Silence(30)
            }
        }
        // Longer sessions: a quiet check-in every few minutes so the silence never feels like the app stopped.
        val extra = if (mode == MedMode.BOX) 0 else ((ctx.minutes - 8) / 4).coerceIn(0, 5)
        val pool = if (mode == MedMode.SLEEP) REMINDERS_SLEEP else REMINDERS
        repeat(extra) { k -> blocks += Block.Silence(45); blocks += Block.Talk(listOf(pool[Math.floorMod(seed + k * 5, pool.size)]), Phase.PRACTICE) }
        if (extra > 0) blocks += Block.Silence(30)
        blocks += Block.Talk(pick(if (mode == MedMode.SLEEP) RETURN_SLEEP else RETURN, seed, 5), Phase.RETURN)
        val title = when (mode) {
            MedMode.CALM -> pick(listOf("Settle and soften", "A quiet reset", "Slow breath, still mind"), seed, 6)
            MedMode.FOCUS -> pick(listOf("One point of focus", "Steady attention", "Clear start"), seed, 6)
            MedMode.SLEEP -> pick(listOf("Letting the day go", "Heavy and warm", "Drift to sleep"), seed, 6)
            MedMode.RECOVERY -> pick(listOf("Rest is training", "Long, easy exhales", "Let the body recover"), seed, 6)
            MedMode.BOX -> "Four even sides"
            MedMode.BODY_SCAN -> "Head to toe"
            MedMode.OPEN -> "Open timer"
        }
        val trimmed = ScriptGen.trimToBudget(blocks, ScriptGen.wordBudget(mode, ctx.minutes))
        return MedScript(id, mode, ctx.minutes, title, MedAdvisor.reason(mode, ctx.recovery, ctx.localTime), trimmed, mode.sound, TtsVoices.defaultStyle(mode), MedScript.Source.OFFLINE)
    }
}
