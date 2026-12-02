package com.deb.pulse.coach

import org.json.JSONArray
import org.json.JSONObject

/**
 * v0.7 AI coach (pure Kotlin, no Android): OpenCode Console models, request builders for the two wire formats it
 * serves (OpenAI chat/completions and Anthropic messages), strict JSON output for the daily note, SSE streaming for
 * Ask Pulse, key redaction, and validation. Scores stay deterministic and local; the model only writes text.
 *
 * v0.7.1: two OpenCode plans with different base URLs (https://opencode.ai/docs/go/, checked 2026-10-27):
 * - OpenCode Go (subscription, the default): POST https://opencode.ai/inference/go/openai/v1/chat/completions
 *   (models: GET https://opencode.ai/inference/go/v1/models). Go asks clients for their own User-Agent and a stable
 *   x-opencode-session per conversation. DeepSeek on Go needs Console → Settings › Privacy › Regions › Global.
 * - Pay-as-you-go (Zen, uses the Console balance): POST https://opencode.ai/inference/openai/v1/chat/completions.
 * glm-5.3-flash and deepseek-v4.1-flash use the OpenAI-compatible chat/completions format on both plans.
 * A 402 on one plan is retried once on the other (see [CoachClient]).
 * - The Anthropic messages format is kept for custom ids of Anthropic-format models (none offered by default).
 * Free-tier models (ids ending in "-free", or the known free ids) are never used: they fall back to the default.
 */
enum class WireFormat { OPENAI_CHAT, ANTHROPIC }

/** Which OpenCode product the key bills against. Stored by [id]; anything unknown (or unset) reads as [GO]. */
enum class CoachPlan(val id: String, val label: String, val short: String, val chatUrl: String, val anthropicUrl: String) {
    GO("go", "OpenCode Go (subscription)", "OpenCode Go",
        "https://opencode.ai/inference/go/openai/v1/chat/completions", "https://opencode.ai/inference/go/anthropic/v1/messages"),
    ZEN("zen", "Pay-as-you-go (Zen balance)", "Pay-as-you-go",
        "https://opencode.ai/inference/openai/v1/chat/completions", "https://opencode.ai/inference/anthropic/v1/messages");

    val other: CoachPlan get() = if (this == GO) ZEN else GO

    companion object {
        val DEFAULT = GO
        fun of(id: String?): CoachPlan = entries.firstOrNull { it.id == id?.trim()?.lowercase() } ?: DEFAULT
    }
}

/**
 * v0.8.0: who serves the AI coach. Every provider speaks OpenAI-compatible `POST {base}/chat/completions` with a Bearer
 * key and SSE streaming; models list is `GET {base}/models`. Stored by [id]; anything unknown (or unset, i.e. an install
 * from before multi-provider) reads as [OPENCODE]. Ids and endpoints checked 2026-10-27 (see AI-COACH.md).
 * [base] is null for OpenCode (its URL comes from the [CoachPlan]) and for Custom (the user types it).
 */
enum class CoachProvider(
    val id: String, val label: String, val short: String, val tagline: String, val base: String?,
    val defaultModel: String, val suggestions: List<String>, val keyHint: String, val keyPrefix: String? = null,
) {
    OPENCODE("opencode", "OpenCode", "OpenCode", "Go or Zen balance", null,
        "glm-5.3-flash", listOf("glm-5.3-flash", "deepseek-v4.1-flash"), "opencode.ai/console → API keys"),
    OPENROUTER("openrouter", "OpenRouter", "OpenRouter", "Hundreds of models", "https://openrouter.ai/api/v1",
        "z-ai/glm-5.3-flash", listOf("z-ai/glm-5.3-flash", "deepseek/deepseek-v4.1-flash", "openai/gpt-6-luna", "google/gemini-3.8-flash"), "openrouter.ai/settings/keys", "sk-or-"),
    OPENAI("openai", "OpenAI", "OpenAI", "GPT models", "https://api.openai.com/v1",
        "gpt-6-luna", listOf("gpt-6-luna", "gpt-6.1-terra", "gpt-6-sol"), "platform.openai.com/api-keys", "sk-"),
    GEMINI("gemini", "Google AI Studio", "Google AI Studio", "Gemini models", "https://generativelanguage.googleapis.com/v1beta/openai",
        "gemini-3.8-flash", listOf("gemini-3.8-flash", "gemini-4-neon", "gemini-4-carbon", "gemini-4-hydrogen", "gemini-4-argon", "gemini-3.5-flash-lite", "gemini-flash-latest"), "aistudio.google.com/apikey", "AIza"),
    EXPLABS("explabs", "Experiential Labs", "Exp Labs", "Keys start xpl_", "https://api.experientiallabs.ai/v1",
        "gpt-6-luna", listOf("gpt-6-luna", "glm-5.3-flash", "gemini-3.8-flash"), "platform.experientiallabs.ai → API keys", "xpl_"),
    COMMANDCODE("commandcode", "Command Code", "Command Code", "Pro plan+", "https://api.commandcode.ai/provider/v1",
        "deepseek/deepseek-v4.1-flash", listOf("deepseek/deepseek-v4.1-flash", "z-ai/glm-5.3-flash", "gpt-6-luna", "google/gemini-3.8-flash"), "commandcode.ai/settings/keys"),
    CUSTOM("custom", "Custom", "Custom", "OpenAI-compatible", null,
        "", emptyList(), "your provider's API key");

    companion object {
        val DEFAULT = OPENCODE
        fun of(id: String?): CoachProvider = entries.firstOrNull { it.id == id?.trim()?.lowercase() } ?: DEFAULT
    }
}

/**
 * Tiny key-value seam over SharedPreferences so the v0.8 migration is unit-tested. [put] with null removes the key.
 */
interface CoachKv {
    fun get(k: String): String?
    fun put(k: String, v: String?)
    fun has(k: String): Boolean = get(k) != null
}

/**
 * Storage layout and migration. Before v0.8.0 (schema 1) there was one OpenCode key (`ct`/`iv` in the vault prefs) and
 * `model`/`custom` in the coach prefs. Schema 2 keeps one Keystore-encrypted key per provider (`ct_<id>`/`iv_<id>`, the
 * same AES-GCM Keystore key, so the old ciphertext is moved as is, never decrypted) and one model id per provider
 * (`model_<id>`). The OpenCode plan (`plan`) is untouched, and the provider defaults to OpenCode.
 */
object CoachStore {
    const val SCHEMA = 2
    fun ct(p: CoachProvider) = "ct_${p.id}"
    fun iv(p: CoachProvider) = "iv_${p.id}"
    fun model(p: CoachProvider) = "model_${p.id}"
    fun models(p: CoachProvider) = "models_${p.id}"
    fun modelsAt(p: CoachProvider) = "models_at_${p.id}"
    const val BASE_CUSTOM = "base_custom"

    fun migrate(prefs: CoachKv, vault: CoachKv) {
        if ((prefs.get("schema")?.toIntOrNull() ?: 1) >= SCHEMA) return
        val o = CoachProvider.OPENCODE
        if (vault.has("ct") && vault.has("iv") && !vault.has(ct(o))) { vault.put(ct(o), vault.get("ct")); vault.put(iv(o), vault.get("iv")) }
        vault.put("ct", null); vault.put("iv", null)
        val legacy = prefs.get("model")?.trim()
        val custom = prefs.get("custom")?.trim().orEmpty()
        val m = if (legacy == "custom") custom.ifEmpty { null } else legacy?.ifEmpty { null }
        if (m != null && prefs.get(model(o)) == null) prefs.put(model(o), m)
        if (prefs.get("provider") == null) prefs.put("provider", o.id)
        prefs.put("schema", SCHEMA.toString())
    }
}

/** Refresh policy for the per-provider `/models` catalog cache (pure, unit-tested). */
object ModelCatalogPolicy {
    const val TTL_MS = 6L * 3600_000L
    const val RETRY_MS = 2L * 60_000L

    fun shouldRefresh(
        hasKey: Boolean,
        hasModelsUrl: Boolean,
        cachedCount: Int,
        fetchedAtMs: Long,
        lastAttemptMs: Long,
        nowMs: Long = System.currentTimeMillis(),
        force: Boolean = false,
    ): Boolean = when {
        !hasKey || !hasModelsUrl -> false
        force -> true
        lastAttemptMs > 0L && nowMs - lastAttemptMs in 0 until RETRY_MS -> false
        cachedCount == 0 || fetchedAtMs <= 0L || nowMs - fetchedAtMs >= TTL_MS -> true
        else -> false
    }
}

data class CoachModel(val id: String, val label: String, val format: WireFormat, val priceIn: Double?, val priceOut: Double?) {
    fun url(plan: CoachPlan = CoachPlan.DEFAULT): String = if (format == WireFormat.ANTHROPIC) plan.anthropicUrl else plan.chatUrl
}

object Coach {
    const val GO_CHAT_URL = "https://opencode.ai/inference/go/openai/v1/chat/completions"
    const val ZEN_CHAT_URL = "https://opencode.ai/inference/openai/v1/chat/completions"
    const val GO_MODELS_URL = "https://opencode.ai/inference/go/v1/models"
    const val APP_VERSION = "1.0.1"
    /** Go asks every client to identify itself instead of a generic HTTP-library name. */
    fun userAgent(version: String = APP_VERSION) = "Pulse/$version (Android)"

    /** Stable x-opencode-session ids: one per Ask Pulse thread (new after Clear), one per day for coach notes. */
    fun chatSession(uuid: String) = "pulse-chat-$uuid"
    fun noteSession(date: String, install: String) = "pulse-note-$date-${install.take(8)}"
    /** v1.0.1: OpenCode Go rejects (400) requests without x-opencode-session; one id per meal-photo flow. */
    fun mealSession(uuid: String) = "pulse-meal-$uuid"
    const val NOTE_MAX_TOKENS = 400
    /**
     * v1.3.2 (coach.md): 600 cut replies off mid-sentence, worst on reasoning models (Claude Haiku 5.5 via OpenCode Go
     * spends part of the budget thinking). Plain replies get 1,600 tokens, Visual (cards) 2,400, and a reply that still
     * stops for length is continued automatically ([CoachClient.chatFull]).
     */
    const val CHAT_MAX_TOKENS = 1600
    const val CHAT_MAX_TOKENS_VISUAL = 2400
    /** Automatic continuations after a length stop before the bubble shows "Continue" instead. */
    const val AUTO_CONTINUES = 1
    const val TIMEOUT_MS = 20_000
    /** v1.3.2: per-read timeout for chat (a thinking model can go quiet for longer than 20 s before its first token). */
    const val CHAT_TIMEOUT_MS = 60_000

    val DEFAULT = CoachModel("glm-5.3-flash", "GLM 5.3 Flash", WireFormat.OPENAI_CHAT, 0.15, 0.50)
    val MODELS = listOf(
        DEFAULT,
        CoachModel("deepseek-v4.1-flash", "DeepSeek V4.1 Flash", WireFormat.OPENAI_CHAT, 0.30, 1.20),
    )

    /** OpenCode's free models (rate-limited, may train on prompts): never used for health data. */
    private val FREE_IDS = setOf("big-pickle", "grok-code", "code-supernova")
    fun isFree(id: String?): Boolean { val t = id?.trim()?.lowercase().orEmpty(); return t.endsWith("-free") || t.endsWith(":free") || t in FREE_IDS }

    /** A custom id uses chat/completions (the format of every OpenCode Console model that isn't Anthropic / Responses). */
    fun model(id: String?, format: WireFormat? = null): CoachModel {
        val t = id?.trim().orEmpty()
        if (t.isEmpty() || isFree(t)) return DEFAULT
        return MODELS.firstOrNull { it.id == t } ?: CoachModel(t, t, format ?: WireFormat.OPENAI_CHAT, null, null)
    }

    /**
     * v0.8.0: the model for a provider. OpenCode keeps its catalogue (prices, Anthropic custom ids); every other provider
     * is OpenAI chat/completions. Blank or free ids ("-free", ":free") fall back to the provider's default; Custom has no
     * default, so a blank id there stays blank (Test key asks for one).
     */
    fun model(id: String?, provider: CoachProvider): CoachModel {
        if (provider == CoachProvider.OPENCODE) return model(id)
        val t = id?.trim().orEmpty()
        val use = if (t.isEmpty() || isFree(t)) provider.defaultModel else t
        return CoachModel(use, use, WireFormat.OPENAI_CHAT, null, null)
    }

    /** Model id to use for [provider] when the stored one is blank. */
    fun defaultModel(provider: CoachProvider): String = if (provider == CoachProvider.OPENCODE) DEFAULT.id else provider.defaultModel

    /**
     * A user-typed base URL: trimmed, no trailing "/" and no pasted "/chat/completions" or "/models". Must be http(s).
     * Returns null when it can't be used.
     */
    fun normalizeBase(raw: String?): String? {
        var t = raw?.trim().orEmpty()
        if (t.isEmpty()) return null
        if (!t.contains("://")) t = "https://$t"
        t = t.trimEnd('/')
        listOf("/chat/completions", "/models").forEach { suf -> if (t.endsWith(suf, ignoreCase = true)) t = t.dropLast(suf.length).trimEnd('/') }
        val ok = Regex("""^https?://[A-Za-z0-9.\-]+(:\d+)?(/[^\s?#]*)?$""").matches(t)
        return if (ok) t else null
    }

    /** The base URL a call goes to for a non-OpenCode provider (Custom = the user's). */
    fun baseOf(t: Target): String? = if (t.provider == CoachProvider.CUSTOM) normalizeBase(t.base) else t.provider.base

    fun chatUrl(m: CoachModel, t: Target): String =
        if (t.provider == CoachProvider.OPENCODE) m.url(t.plan) else (baseOf(t) ?: "") + "/chat/completions"

    /** GET …/models for the provider (OpenCode: only Go publishes one). Null when there is none. */
    fun modelsUrl(t: Target): String? = when (t.provider) {
        CoachProvider.OPENCODE -> if (t.plan == CoachPlan.GO) GO_MODELS_URL else null
        else -> baseOf(t)?.let { "$it/models" }
    }

    /** OpenRouter's app attribution headers (https://openrouter.ai/docs/app-attribution). */
    const val OPENROUTER_REFERER = "android-app://com.deb.pulse"
    const val OPENROUTER_TITLE = "Pulse"

    private val NOT_CHAT = Regex("(?i)(embed|tts|whisper|transcrib|dall-e|imagen|image|moderation|realtime|audio|rerank|:batch|veo|omni-.*video|(?:-|/)live(?=$|[-_/])|^aqa$|lyria)")

    /** True when [id] is a paid text/chat model (not free-tier, embedding, image, audio, or WebSocket-only Live). */
    fun isChatModel(id: String): Boolean = id.isNotBlank() && !isFree(id) && !NOT_CHAT.containsMatchIn(id)

    private val VERSION_TOKEN = Regex("""(?:(?:^|[-_/])v?|(?<=[a-zA-Z]))(\d+(?:[.-]\d+)*)""")

    private data class ModelSortKey(val tier: Int, val family: String, val version: List<Long>, val id: String)

    private fun modelSortKey(id: String, provider: CoachProvider): ModelSortKey {
        val low = id.lowercase()
        val tier = if (provider == CoachProvider.GEMINI && !low.startsWith("gemini-")) 1 else 0
        val start = (low.lastIndexOf('/') + 1).coerceAtLeast(0)
        val m = VERSION_TOKEN.find(low, start)
        val family = if (m != null) low.substring(0, m.range.first) else low
        val version = m?.groupValues?.get(1)?.split('.', '-')?.mapNotNull { it.toLongOrNull() }.orEmpty()
        return ModelSortKey(tier, family, version, low)
    }

    private fun compareVersionDesc(a: List<Long>, b: List<Long>): Int {
        if (a.isEmpty() && b.isEmpty()) return 0
        if (a.isEmpty() != b.isEmpty()) return if (a.isEmpty()) 1 else -1
        val n = maxOf(a.size, b.size)
        for (i in 0 until n) {
            val av = a.getOrElse(i) { 0L }
            val bv = b.getOrElse(i) { 0L }
            if (av != bv) return bv.compareTo(av)
        }
        return 0
    }

    /**
     * Parses one page of a `GET /models` reply (`{data:[{id}]}` or `{models:[{name}]}`; Gemini may prefix "models/";
     * Command Code lists `supported_endpoints` and native Gemini lists `supportedGenerationMethods`). Free, batch,
     * embedding, image and audio models are dropped. Returns `(ids, nextPageToken)`.
     */
    internal fun parseModelsPage(body: String?): Pair<List<String>, String?> {
        val root = body?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return emptyList<String>() to null
        val arr = root.optJSONArray("data") ?: root.optJSONArray("models") ?: return emptyList<String>() to null
        val ids = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = (o.optString("id").ifEmpty { o.optString("name") }).removePrefix("models/").trim()
            val eps = o.optJSONArray("supported_endpoints")
            val chatOk = eps == null || (0 until eps.length()).any { eps.optString(it).contains("chat/completions") }
            val methods = o.optJSONArray("supportedGenerationMethods")
            val genOk = methods == null || (0 until methods.length()).any { methods.optString(it) == "generateContent" }
            id.takeIf { isChatModel(it) && chatOk && genOk }
        }.distinct()
        val next = root.optString("nextPageToken").ifEmpty { root.optString("next_page_token") }.trim().takeIf { it.isNotEmpty() }
        return ids to next
    }

    /**
     * Orders discovered [ids]: provider suggestions first, then remaining models grouped by family prefix ascending with
     * numeric version segments descending (newest versions first; on Gemini, `gemini-*` precedes non-Gemini families),
     * capped at [max].
     */
    fun rankModels(ids: List<String>, provider: CoachProvider, max: Int = 250): List<String> {
        val clean = ids.filter { it.isNotBlank() }.distinct()
        val sugg = (listOf(defaultModel(provider)) + provider.suggestions).distinct().filter { it in clean }
        val rest = (clean - sugg.toSet())
        val keys = rest.associateWith { modelSortKey(it, provider) }
        val sorted = rest.sortedWith { a, b ->
            val ka = keys.getValue(a)
            val kb = keys.getValue(b)
            var c = ka.tier.compareTo(kb.tier)
            if (c == 0) c = ka.family.compareTo(kb.family)
            if (c == 0) c = compareVersionDesc(ka.version, kb.version)
            if (c == 0) c = ka.id.compareTo(kb.id)
            c
        }
        return (sugg + sorted).take(max)
    }

    /**
     * Model ids from a `GET /models` reply, ranked with [rankModels].
     */
    fun parseModels(body: String?, provider: CoachProvider, max: Int = 250): List<String> =
        rankModels(parseModelsPage(body).first, provider, max)

    /** Rough cost of one call in US cents (for the Settings line and AI-COACH.md). */
    fun costCents(m: CoachModel, inTokens: Int, outTokens: Int): Double? {
        val i = m.priceIn ?: return null; val o = m.priceOut ?: return null
        return (inTokens * i + outTokens * o) / 1_000_000.0 * 100
    }

    // -------------------------------------------------------------------------------------------- prompts

    val SYSTEM_RULES = """
You are Pulse's coach inside a personal fitness app for one person. You write short, direct, specific notes in plain English.
Rules:
- Pulse's Recovery, Strain, Sleep and Pulse Age numbers are approximations computed on the phone from a consumer wearable, not Whoop's or any vendor's algorithm and not a diagnosis. The app already says so on every page: don't repeat disclaimers or hedge ("may", "might", "it seems", "it's important to") unless a value is genuinely missing.
- This is not medical advice. Never diagnose. If something looks unusual for several days (for example resting heart rate far above baseline, SpO2 repeatedly under 93 %), suggest checking in with a doctor, calmly, in one short clause.
- Recovery states are Optimal (67 % and up), Fair (34-66 %) and Low (under 34 %), as the app shows them; use those words (the summary's recovery "state"), never "primed" or "moderate" for recovery.
- Use only the numbers in the summary. If a value is missing or null, skip it; never invent, estimate or assume data that isn't there.
- No names, no greetings, no emojis, no markdown, no lists. Use "you". Use concrete numbers with units (ms, bpm, h:mm, %, min) from the summary.
""".trim()

    /**
     * v1.1 (understand.md): every note follows the same shape: what happened, why (named drivers with numbers), one
     * concrete thing to do next; at most 3 short sentences. "factors" in the summary carries the same
     * Poor / Sufficient / Optimal ratings the "Understand your …" sections show, so the note names the same drivers.
     */
    val NOTE_TASK = """
Write today's coach note from the JSON summary. Respond with JSON only, matching the schema.
Every text field uses this shape, at most 3 short sentences (about 45 words), no filler:
  1) What happened: the headline number vs the person's normal or need.
  2) Why: the 1-2 biggest drivers by name, each with its number (use "factors" and "drivers_z"; a factor rated poor is the likely reason).
  3) What to do next: one concrete action with a number or time (a strain range, minutes of activity, a bedtime).
Fields:
- "today": the shape above for the whole day: recovery and its main drivers, then a strain target range on the 0-21 scale and a bedtime as a clock time in the last sentence.
- "strain_target": e.g. "8-11".
- "bedtime": e.g. "22:30".
- "meanings": the shape above, one entry per metric key that has data: recovery, strain, sleep, hr, hrv, rhr, spo2, breathing, debt, bedwake, steps. For strain say where today sits against the target for this recovery (strain grows through the day when day_in_progress is true). Omit keys without data.
""".trim()

    val METRIC_KEYS = listOf("recovery", "strain", "sleep", "hr", "hrv", "rhr", "spo2", "breathing", "debt", "bedwake", "steps")

    fun noteSchema(): JSONObject = JSONObject()
        .put("type", "object")
        .put("additionalProperties", false)
        .put("required", JSONArray(listOf("today", "strain_target", "bedtime", "meanings")))
        .put("properties", JSONObject()
            .put("today", JSONObject().put("type", "string"))
            .put("strain_target", JSONObject().put("type", "string"))
            .put("bedtime", JSONObject().put("type", "string"))
            .put("meanings", JSONObject().put("type", "object").put("additionalProperties", false)
                .put("properties", JSONObject().apply { METRIC_KEYS.forEach { put(it, JSONObject().put("type", "string")) } })))

    // -------------------------------------------------------------------------------------------- requests

    /**
     * One chat turn. v0.9: [parts] is the optional multimodal content (text + images, see [MsgPart]); only
     * [Vision]'s request builders read it. [request] below keeps sending [content] as a plain string.
     */
    data class Msg(val role: String, val content: String, val parts: List<MsgPart>? = null)

    data class Request(val url: String, val headers: Map<String, String>, val body: String)

    /**
     * Where and as whom a call goes: the provider (and for OpenCode the plan's base URL; for Custom the typed [base]),
     * our User-Agent and the conversation's session id (sent to OpenCode only).
     */
    data class Target(
        val plan: CoachPlan = CoachPlan.DEFAULT, val session: String? = null, val userAgent: String = userAgent(),
        val provider: CoachProvider = CoachProvider.OPENCODE, val base: String? = null,
    )

    fun headers(m: CoachModel, key: String, t: Target = Target()): Map<String, String> {
        val format = if (t.provider == CoachProvider.OPENCODE) m.format else WireFormat.OPENAI_CHAT
        val auth = when (format) {
            WireFormat.OPENAI_CHAT -> mapOf("Authorization" to "Bearer $key", "Content-Type" to "application/json", "Accept" to "application/json")
            WireFormat.ANTHROPIC -> mapOf("x-api-key" to key, "anthropic-version" to "2023-06-01", "Content-Type" to "application/json")
        }
        val extra = when (t.provider) {
            CoachProvider.OPENCODE -> t.session?.takeIf { it.isNotBlank() }?.let { mapOf("x-opencode-session" to it) } ?: emptyMap()
            CoachProvider.OPENROUTER -> mapOf("HTTP-Referer" to OPENROUTER_REFERER, "X-Title" to OPENROUTER_TITLE)
            else -> emptyMap()
        }
        return auth + ("User-Agent" to t.userAgent) + extra
    }

    /** Headers for GET …/models (no body, so no Content-Type). */
    fun modelsHeaders(key: String, t: Target): Map<String, String> =
        headers(CoachModel("", "", WireFormat.OPENAI_CHAT, null, null), key, t.copy(session = null)) - "Content-Type"

    /**
     * One request. [jsonMode]: 2 = strict json_schema, 1 = json_object, 0 = plain (the client steps down when a
     * provider rejects response_format with HTTP 400). The Anthropic format has no response_format; the schema goes
     * into the system prompt and the reply is validated the same way.
     */
    fun request(m: CoachModel, key: String, system: String, messages: List<Msg>, maxTokens: Int, stream: Boolean, jsonMode: Int = 0, t: Target = Target()): Request {
        // OpenAI's current models take max_completion_tokens and only their default temperature.
        val openAi = t.provider == CoachProvider.OPENAI
        val body = JSONObject().put("model", m.id).put(if (openAi) "max_completion_tokens" else "max_tokens", maxTokens)
        if (!openAi) body.put("temperature", 0.4)
        if (stream) body.put("stream", true)
        when (if (t.provider == CoachProvider.OPENCODE) m.format else WireFormat.OPENAI_CHAT) {
            WireFormat.OPENAI_CHAT -> {
                val arr = JSONArray().put(JSONObject().put("role", "system").put("content", system))
                messages.forEach { arr.put(JSONObject().put("role", it.role).put("content", it.content)) }
                body.put("messages", arr)
                when (jsonMode) {
                    2 -> body.put("response_format", JSONObject().put("type", "json_schema")
                        .put("json_schema", JSONObject().put("name", "pulse_coach_note").put("strict", true).put("schema", noteSchema())))
                    1 -> body.put("response_format", JSONObject().put("type", "json_object"))
                }
            }
            WireFormat.ANTHROPIC -> {
                val sys = if (jsonMode > 0) system + "\n\nReply with a single JSON object only (no prose, no code fence), matching this JSON schema:\n" + noteSchema().toString() else system
                body.put("system", sys)
                val arr = JSONArray()
                messages.forEach { arr.put(JSONObject().put("role", if (it.role == "assistant") "assistant" else "user").put("content", it.content)) }
                body.put("messages", arr)
            }
        }
        return Request(chatUrl(m, t), headers(m, key, t), body.toString())
    }

    fun noteRequest(m: CoachModel, key: String, summaryJson: String, jsonMode: Int = 2, t: Target = Target()): Request =
        request(m, key, SYSTEM_RULES + injuryRules(), listOf(Msg("user", NOTE_TASK + "\n\nSummary:\n" + summaryJson)), NOTE_MAX_TOKENS, stream = false, jsonMode = jsonMode, t = t)

    /** v1.2 (roadmap/v1.2/hevy.md): the injuries tagged in Settings › Profile, so advice respects them ("" when none). */
    fun injuryRules(injuries: List<com.deb.pulse.train.Injury> = com.deb.pulse.train.Pinboard.injuries.value): String =
        com.deb.pulse.train.InjuryMap.coachContext(injuries)?.let { "\n\n" + it } ?: ""

    /** Tiny call for "Test key" (16 tokens elsewhere: some providers' thinking models reject or empty out at 5). */
    fun testRequest(m: CoachModel, key: String, t: Target = Target()): Request =
        request(m, key, "Reply with the single word OK.", listOf(Msg("user", "ping")), if (t.provider == CoachProvider.OPENCODE) 5 else 16, stream = false, t = t)

    val CHAT_TASK = """
You are answering questions in the Ask Pulse chat. Answer in 2-6 short sentences unless asked for more, grounded only in the context JSON below (the latest day's summary and up to 30 days of daily aggregates). If the context lacks what's needed, say so plainly and suggest what to log or wear. If a "focus" metric is set, the person opened the chat from that metric's page.
""".trim()

    /**
     * v1.1.1 (roadmap/v1.1.1/chat.md): date rules. The phone computes every date; the model must not work out "today"
     * itself, must not call present data missing, and must treat earlier replies as snapshots.
     */
    val CHAT_DATE_RULES = """
Dates and freshness:
- "now" in the context is the current local date, time and timezone on the person's phone. Today is now.local_date. Never guess or assume a different date.
- Every day in the context has its date and a label computed on the phone ("Thu 29 Oct (yesterday)"). Use those labels; never work out "today" or "yesterday" yourself. "date"/"date_label" at the top say which day the summary describes; it can be an earlier day than today.
- "today_status" says whether today's data is complete, partial or missing and when data last synced. Never say data is missing, hasn't synced or isn't available when the context has a value for it. If today_status.state is "missing", say today's data hasn't arrived yet (give the last sync time) and call the latest day by its date, not "today".
- Strain, steps and exercise for today are still growing (day in progress); last night's sleep, recovery, HRV and resting heart rate belong to today's date.
- Messages earlier in this conversation start with a bracketed time. Earlier assistant replies are snapshots of the data at that time and may be outdated; the context is current and always wins. If a number changed, give the current one with its date. Don't apologise for or announce that you are replacing earlier figures.
- When a day could be ambiguous (just after midnight, early morning, or a conversation that spans days), name the date explicitly, for example "Fri 30 Oct".
- Never start your reply with a bracketed timestamp.
""".trim()

    /**
     * Ask Pulse: system = rules + chat task + date rules + optional day-change note + context; then the stored history
     * (already date-prefixed by [ChatTime.history]) and the new question.
     */
    fun chatRequest(m: CoachModel, key: String, contextJson: String, history: List<Msg>, question: String, stream: Boolean, t: Target = Target(),
                    dayNote: String? = null, style: ReplyStyle = ReplyStyle.PLAIN, partial: String? = null): Request {
        // v1.3.2: Visual lifts the note rule "no markdown, no lists" for the chat only; both styles may send plan cards.
        val rules = if (style == ReplyStyle.VISUAL) SYSTEM_RULES.replace("No names, no greetings, no emojis, no markdown, no lists.", "No names, no greetings, no emojis.") else SYSTEM_RULES
        val format = (if (style == ReplyStyle.VISUAL) RichReply.VISUAL_FORMAT else RichReply.PLAIN_FORMAT) + "\n\n" + RichReply.PLAN_FORMAT
        val turns = history.takeLast(16) + Msg("user", question) +
            (partial?.takeIf { it.isNotBlank() }?.let { listOf(Msg("assistant", it), Msg("user", RichReply.CONTINUE_PROMPT)) } ?: emptyList())
        return request(m, key, rules + injuryRules() + "\n\n" + CHAT_TASK + "\n\n" + format + "\n\n" + CHAT_DATE_RULES + (dayNote?.let { "\n\n" + it } ?: "") + "\n\nContext:\n" + contextJson,
            turns, if (style == ReplyStyle.VISUAL) CHAT_MAX_TOKENS_VISUAL else CHAT_MAX_TOKENS, stream = stream, t = t)
    }

    // -------------------------------------------------------------------------------------------- responses

    /** Assistant text of a non-streaming reply in either format, or null. */
    fun replyText(format: WireFormat, body: String): String? = runCatching {
        val o = JSONObject(body)
        when (format) {
            WireFormat.OPENAI_CHAT -> o.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "").ifEmpty { null }
            WireFormat.ANTHROPIC -> o.getJSONArray("content").let { arr ->
                (0 until arr.length()).map { arr.getJSONObject(it) }.filter { it.optString("type") == "text" }.joinToString("") { it.optString("text") }.ifEmpty { null }
            }
        }
    }.getOrNull()

    /**
     * v1.3.2: why a non-streaming reply stopped, normalised: "length" (OpenAI finish_reason length, Anthropic
     * stop_reason max_tokens) or the provider's word ("stop", "end_turn"…); null when the body doesn't say.
     */
    fun replyStop(format: WireFormat, body: String): String? = runCatching {
        val o = JSONObject(body)
        val r = when (format) {
            WireFormat.OPENAI_CHAT -> o.getJSONArray("choices").getJSONObject(0).optString("finish_reason")
            WireFormat.ANTHROPIC -> o.optString("stop_reason")
        }
        Sse.normStop(r)
    }.getOrNull()

    /** The model id a reply says answered (falls back to the requested one). */
    fun replyModel(body: String?): String? = body?.let { runCatching { JSONObject(it).optString("model").trim().ifEmpty { null } }.getOrNull() }

    const val MSG_402 = "Your OpenCode plan has no balance for this. If you use Go, pick Plan: OpenCode Go in Settings → AI coach."
    const val MSG_401 = "Key not accepted. Check or re-paste your OpenCode key in Settings → AI coach."
    const val MSG_403_REGION = "DeepSeek on OpenCode Go needs Console → Settings › Privacy › Regions › Global. Turn that on, or pick GLM 5.3 Flash."
    const val MSG_403 = "This key isn't allowed to use that model on this plan. Pick another model or plan in Settings → AI coach."
    const val MSG_429 = "OpenCode Go usage limit reached."

    /** Codes the user has to fix themselves: no "try again in a moment" for these. */
    fun needsUserAction(code: Int) = code == 401 || code == 402 || code == 403 || code == 429

    /**
     * When a 429 says it resets: Retry-After (seconds or an HTTP date), x-ratelimit-reset* headers, or reset fields in the
     * error body (epoch seconds/ms or ISO-8601). Returns a short "resets in 2 h 10 min" / "resets at 18:30" or null.
     */
    fun resetHint(headers: Map<String, String>, body: String?, nowMs: Long = System.currentTimeMillis(), zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String? {
        val h = headers.mapKeys { it.key.lowercase() }
        fun fromEpoch(ms: Long): String? = if (ms <= nowMs) null else inMs(ms - nowMs, ms, zone)
        fun parseWhen(v: String?): String? {
            val t = v?.trim()?.trim('"')?.takeIf { it.isNotEmpty() } ?: return null
            t.toLongOrNull()?.let { n ->
                return when {
                    n > 1_000_000_000_000L -> fromEpoch(n)
                    n > 1_000_000_000L -> fromEpoch(n * 1000)
                    n > 0 -> inMs(n * 1000, nowMs + n * 1000, zone)
                    else -> null
                }
            }
            t.toDoubleOrNull()?.let { d -> if (d > 0) return inMs((d * 1000).toLong(), nowMs + (d * 1000).toLong(), zone) }
            runCatching { java.time.OffsetDateTime.parse(t).toInstant().toEpochMilli() }.getOrNull()?.let { return fromEpoch(it) }
            runCatching { java.time.Instant.parse(t).toEpochMilli() }.getOrNull()?.let { return fromEpoch(it) }
            runCatching { java.time.ZonedDateTime.parse(t, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()?.let { return fromEpoch(it) }
            return null
        }
        listOf("retry-after", "x-ratelimit-reset", "x-ratelimit-reset-requests", "ratelimit-reset").forEach { k -> parseWhen(h[k])?.let { return it } }
        val o = body?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return null
        val e = o.optJSONObject("error") ?: o
        listOf("reset_at", "resets_at", "resetAt", "reset", "retry_after", "retryAfter").forEach { k -> if (e.has(k)) parseWhen(e.opt(k)?.toString())?.let { return it } }
        return null
    }

    private fun inMs(delta: Long, atMs: Long, zone: java.time.ZoneId): String {
        val min = (delta + 59_999) / 60_000
        return when {
            min < 60 -> "resets in $min min"
            min < 24 * 60 -> "resets in ${min / 60} h${if (min % 60 > 0) " ${min % 60} min" else ""}"
            else -> "resets " + java.time.Instant.ofEpochMilli(atMs).atZone(zone).format(java.time.format.DateTimeFormatter.ofPattern("EEE d MMM, HH:mm", java.util.Locale.ENGLISH))
        }
    }

    /**
     * "402 · Your OpenCode plan has no balance…" style error. 401/402/403/429 get a plain-English fix; the rest keep the
     * provider's message. [modelId] lets a DeepSeek region block point at the Console setting.
     */
    fun errorText(code: Int, body: String?, modelId: String? = null, headers: Map<String, String> = emptyMap(), provider: CoachProvider = CoachProvider.OPENCODE): String {
        if (provider != CoachProvider.OPENCODE) return providerError(provider, code, body, headers)
        val msg = body?.let { runCatching { JSONObject(it).optJSONObject("error")?.optString("message") }.getOrNull() }?.takeIf { it.isNotBlank() }
        val regionBlock = (msg ?: body.orEmpty()).contains("region", ignoreCase = true) ||
            (modelId?.startsWith("deepseek", ignoreCase = true) == true && code == 403)
        val what = when (code) {
            -1 -> "no connection"
            401 -> MSG_401
            402 -> MSG_402
            403 -> if (regionBlock) MSG_403_REGION else MSG_403
            404 -> msg ?: "model not found"
            408, -2 -> "timed out"
            429 -> MSG_429 + (resetHint(headers, body)?.let { " It $it." } ?: " It resets on a rolling 5-hour, weekly and monthly window; see opencode.ai/console.")
            in 500..599 -> msg ?: "provider error"
            else -> msg ?: "HTTP $code"
        }
        // A region block can also come back as 400/451 from the upstream provider.
        val text = if (code !in setOf(401, 402, 403, 429) && regionBlock && modelId?.startsWith("deepseek", true) == true) MSG_403_REGION else what
        return if (code > 0) "$code · $text" else text
    }

    /** The provider's own error message from an OpenAI-style body (`{error:{message}}`, or a list of them as Gemini does). */
    private fun bodyMessage(body: String?): String? = body?.let { b ->
        runCatching {
            val o = if (b.trimStart().startsWith("[")) JSONArray(b).optJSONObject(0) else JSONObject(b)
            o?.optJSONObject("error")?.optString("message")
        }.getOrNull()
    }?.takeIf { it.isNotBlank() }?.take(160)

    /**
     * v0.8.0: plain-English 401/402/403/429 per provider ("401 · OpenRouter didn't accept this key…"). Other codes keep
     * the provider's message. The caller scrubs the result with [Redact] (a body can echo the key).
     */
    fun providerError(p: CoachProvider, code: Int, body: String?, headers: Map<String, String> = emptyMap()): String {
        val msg = bodyMessage(body)
        val name = if (p == CoachProvider.CUSTOM) "The provider" else p.label
        val what = when (code) {
            -1 -> "no connection"
            401 -> when (p) {
                CoachProvider.COMMANDCODE -> MSG_CC_PLAN
                CoachProvider.EXPLABS -> "Experiential Labs didn't accept this key. Re-paste it; Exp Labs keys start with xpl_."
                else -> "$name didn't accept this key. Check or re-paste it in Settings → AI coach (${p.keyHint})."
            }
            402 -> when (p) {
                CoachProvider.OPENROUTER -> "Your OpenRouter credits are used up. Add credits at openrouter.ai/settings/credits or pick a cheaper model."
                CoachProvider.OPENAI -> "Your OpenAI account has no credit for this. Add some at platform.openai.com → Billing."
                CoachProvider.GEMINI -> "This model needs billing on the key's Google Cloud project. Turn billing on in AI Studio, or pick another model."
                CoachProvider.EXPLABS -> "Your Experiential Labs credits are used up. Add credits in platform.experientiallabs.ai → Billing."
                CoachProvider.COMMANDCODE -> "Your Command Code plan credits are used up for now. Check usage in Command Code Studio."
                else -> "The provider says payment is required (no balance or credits on this key)."
            }
            403 -> when (p) {
                CoachProvider.COMMANDCODE -> MSG_CC_PLAN
                CoachProvider.OPENROUTER -> "OpenRouter refused this request: the key's spend limit is reached, or this model isn't allowed for it."
                CoachProvider.OPENAI -> "This OpenAI key can't use that model. Check the project's model access, or pick another model."
                CoachProvider.GEMINI -> "Google AI Studio refused this key: the Gemini API isn't enabled for its project or isn't offered in your region."
                CoachProvider.EXPLABS -> "This Experiential Labs key isn't allowed to use that model. Check the key's model allowlist."
                else -> "The provider refused this key for that model."
            }
            429 -> {
                val reset = resetHint(headers, body)?.let { " It $it." }
                when {
                    p == CoachProvider.OPENAI && (body.orEmpty().contains("insufficient_quota") || msg.orEmpty().contains("quota", true)) ->
                        "Your OpenAI quota is used up. Add credit at platform.openai.com → Billing."
                    p == CoachProvider.GEMINI -> "Google AI Studio rate limit reached for this key (per minute or per day)." + (reset ?: " It clears on its own; a paid tier raises it.")
                    p == CoachProvider.COMMANDCODE -> "Command Code usage limit reached." + (reset ?: " It resets on a rolling 5-hour and weekly window.")
                    p == CoachProvider.OPENROUTER && msg.orEmpty().contains("free", true) -> "OpenRouter rate limit reached." + (reset ?: " Add credits to raise it.")
                    else -> (if (p == CoachProvider.CUSTOM) "Rate limit reached." else "$name rate limit reached.") + (reset ?: " It clears on its own after a short wait.")
                }
            }
            400 -> when {
                p == CoachProvider.GEMINI && body?.let { it.contains("bidiGenerateContent", ignoreCase = true) || it.contains("websocket", ignoreCase = true) } == true ->
                    "This is a Live (voice/WebSocket) model and can't be used for text chat. Pick a standard Gemini model instead."
                else -> msg ?: "HTTP $code"
            }
            404 -> msg ?: if (p == CoachProvider.CUSTOM) "model not found. Check the id and base URL." else "model not found. Check the model id."
            408, -2 -> "timed out"
            503, 529 -> if (p == CoachProvider.GEMINI) "Google AI Studio is temporarily busy right now. Please try again in a moment." else msg ?: "provider error"
            in 500..599 -> msg ?: "provider error"
            else -> msg ?: "HTTP $code"
        }
        return if (code > 0) "$code · $what" else what
    }

    const val BUSY_RETRY_MS = 1_200L
    private val BUSY = Regex("""(?i)(overloaded|high demand|currently busy|temporarily unavailable|try again later|capacity|unavailable)""")

    /** True when an upstream failure means the model is temporarily busy/overloaded and worth retrying or falling back. */
    fun isBusy(code: Int, text: String?): Boolean =
        code == 503 || code == 529 || (code in setOf(500, 502, 504) && text != null && BUSY.containsMatchIn(text))

    /** Ordered fallback chain when a Gemini model stays busy after retry. */
    fun busyFallbacks(model: CoachModel, provider: CoachProvider): List<CoachModel> =
        if (provider == CoachProvider.GEMINI) {
            listOf("gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-flash-latest")
                .filterNot { it.equals(model.id, ignoreCase = true) }
                .map { model(it, provider) }
        } else {
            emptyList()
        }

    /** Fallback model when a non-default Gemini model stays busy after retry (`gemini-3.8-flash`). */
    fun busyFallback(model: CoachModel, provider: CoachProvider): CoachModel? =
        busyFallbacks(model, provider).firstOrNull()

    const val MSG_CC_PLAN = "Command Code's API needs the Pro plan or higher; the Go plan has no API access. Upgrade in Command Code Studio → Billing, or pick another provider."

    /** v1.1.1: the Ask Pulse bubble for any billing / credit error, whatever the provider or status code. */
    const val MSG_NO_CREDIT = "Your AI provider is out of credit. Top up or switch provider in Settings → AI coach."
    private val BILLING = Regex("""(?i)insufficient[\s_-]*(account[\s_-]*)?(funds|credits?|balance|quota)|out of credits?|no (credits?|balance|funds)|(credits?|quota) (are |is )?used up|credit balance|payment required|exceeded your current quota|requires billing|billing (is )?(not )?(enabled|required|inactive)""")
    /** A 402, or an error whose text says the account is out of money/credit (some providers send it as 400/403/429/5xx or in the stream). */
    fun isBilling(code: Int, message: String?): Boolean = code == 402 || (message != null && BILLING.containsMatchIn(message))

    /** The Ask Pulse bubble for a failed answer. v1.1.1: billing / credit errors get one plain message; the rest are unchanged. */
    fun chatFailure(code: Int, message: String): String = when {
        isBilling(code, message) -> MSG_NO_CREDIT
        needsUserAction(code) -> message.substringAfter(" · ", message)
        else -> "Couldn't reach the coach ($message). Your data stays on the phone; try again in a moment."
    }

    /** Pulls the first JSON object out of a reply (models sometimes wrap it in a code fence). */
    fun extractJson(text: String): JSONObject? {
        val s = text.indexOf('{'); val e = text.lastIndexOf('}')
        if (s < 0 || e <= s) return null
        return runCatching { JSONObject(text.substring(s, e + 1)) }.getOrNull()
    }

    /** Validates the daily note: required fields present, sane lengths, only known metric keys kept. */
    fun parseNote(text: String): CoachNote? {
        val o = extractJson(text) ?: return null
        val today = o.optString("today").trim()
        if (today.length < 20 || today.length > 900) return null
        val strain = o.optString("strain_target").trim().take(16)
        val bed = o.optString("bedtime").trim().take(8)
        if (!Regex("""^\d{1,2}[:.]\d{2}$""").matches(bed)) return null
        val mo = o.optJSONObject("meanings") ?: JSONObject()
        val meanings = METRIC_KEYS.mapNotNull { k -> mo.optString(k).trim().takeIf { it.length in 10..600 }?.let { k to it } }.toMap()
        return CoachNote(today, strain, bed.replace('.', ':'), meanings, source = CoachNote.Source.AI)
    }
}

/** The daily coach note shown on Today ([today]) and on each metric page ([meanings]). */
data class CoachNote(
    val today: String,
    val strainTarget: String,
    val bedtime: String,
    val meanings: Map<String, String>,
    val source: Source,
    val model: String? = null,
    /** v1.0.1: the recovery score this note was written for (null = no score then); [basisKnown] false = a note
     *  cached before 1.0.1, whose basis is unknown. See [CoachNoteSync]. */
    val recBasis: Int? = null,
    val basisKnown: Boolean = false,
) {
    enum class Source { AI, RULES }

    fun withBasis(rec: Int?): CoachNote = copy(recBasis = rec, basisKnown = true)

    fun toJson(): String = JSONObject().put("today", today).put("strain_target", strainTarget).put("bedtime", bedtime)
        .put("meanings", JSONObject(meanings)).put("source", source.name).put("model", model ?: JSONObject.NULL)
        .also { if (basisKnown) it.put("rec_basis", recBasis ?: JSONObject.NULL).put("basis_known", true) }.toString()

    companion object {
        fun fromJson(s: String): CoachNote? = runCatching {
            val o = JSONObject(s)
            val m = o.optJSONObject("meanings") ?: JSONObject()
            CoachNote(o.getString("today"), o.optString("strain_target"), o.optString("bedtime"),
                m.keys().asSequence().associateWith { m.getString(it) }, Source.valueOf(o.optString("source", "RULES")),
                o.optString("model").takeIf { it.isNotEmpty() && it != "null" },
                recBasis = if (o.has("rec_basis") && !o.isNull("rec_basis")) o.getInt("rec_basis") else null,
                basisKnown = o.optBoolean("basis_known", false))
        }.getOrNull()
    }
}

/**
 * v1.0.1 (Deb: the Coach card said "No recovery yet today" under a 72 % hero while Today was "Updating"): a note is
 * only shown while it was written for the same recovery the hero shows. The hero reads the last DailyScore; so does
 * this. A stale note (cached all day, or kept through a refresh that has since produced a score) is replaced on the
 * card by the rule-based note for the current scores until a fresh note is made.
 */
object CoachNoteSync {
    private val NO_SCORE = Regex("""(?i)no recovery (score )?yet|still calibrating|recovery is calibrating|no recovery today""")

    fun stale(note: CoachNote, rec: Int?): Boolean =
        if (note.basisKnown) note.recBasis != rec
        else rec != null && NO_SCORE.containsMatchIn(note.today) // pre-1.0.1 cached note: only the obvious mismatch

    /** The note the card shows: [note] when it matches [rec], else [rules] (the rule note for the current scores). */
    fun pick(note: CoachNote?, rec: Int?, rules: () -> CoachNote?): CoachNote? =
        if (note == null || !stale(note, rec)) note else rules() ?: note
}

/** Never let a key reach a log line, an error message or a crash report. */
object Redact {
    fun scrub(text: String, key: String?): String {
        var t = text
        if (!key.isNullOrBlank() && key.length >= 4) t = t.replace(key, "••••")
        // Anything that still looks like a bearer token or an api key.
        t = t.replace(Regex("(?i)(bearer\\s+)[A-Za-z0-9._\\-]{8,}"), "$1••••")
        t = t.replace(Regex("(?i)(x-api-key[\"']?\\s*[:=]\\s*[\"']?)[A-Za-z0-9._\\-]{8,}"), "$1••••")
        t = t.replace(Regex("\\bsk-[A-Za-z0-9._\\-]{6,}"), "sk-••••")
        // v0.8.0 providers: Experiential Labs (xpl_…), Google (AIza…), and any "api_key=…" / "key=…" in a URL or body.
        t = t.replace(Regex("\\bxpl_[A-Za-z0-9]{6,}"), "xpl_••••")
        t = t.replace(Regex("\\bAIza[0-9A-Za-z_\\-]{10,}"), "AIza••••")
        t = t.replace(Regex("(?i)([?&](?:api_?key|key|token)=)[^&\\s\"']{6,}"), "$1••••")
        return t
    }

    /** "sk-…a1b2" for the Settings field. */
    fun mask(key: String?): String = if (key.isNullOrEmpty()) "" else "•••• " + key.takeLast(4)
}

/**
 * Server-sent events from chat/completions (`data: {choices:[{delta:{content}}]}` … `data: [DONE]`) or Anthropic
 * messages (`event: content_block_delta` + `data: {delta:{type:text_delta,text}}`, ends with `message_stop`).
 */
object Sse {
    sealed class Event {
        data class Delta(val text: String) : Event()
        object Done : Event()
        data class Error(val message: String) : Event()
        object Skip : Event()
    }

    /** "length" for every provider's "ran out of tokens" word; other reasons as sent; null for none. */
    fun normStop(r: String?): String? {
        val t = r?.trim()?.lowercase()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        return if (t == "length" || t == "max_tokens" || t == "max_output_tokens" || t == "model_length") "length" else t
    }

    /**
     * v1.3.2: the stop reason a stream line carries, if any: OpenAI `choices[0].finish_reason` (can ride on the same
     * chunk as the last text, which [parse] reports as a Delta), Anthropic `message_delta.delta.stop_reason`.
     */
    fun stopReason(line: String, format: WireFormat): String? {
        val l = line.trimEnd('\r')
        if (!l.startsWith("data:")) return null
        val data = l.removePrefix("data:").trim()
        if (data.isEmpty() || data == "[DONE]") return null
        val o = runCatching { JSONObject(data) }.getOrNull() ?: return null
        return when (format) {
            WireFormat.OPENAI_CHAT -> normStop(o.optJSONArray("choices")?.optJSONObject(0)?.optString("finish_reason"))
            WireFormat.ANTHROPIC -> if (o.optString("type") == "message_delta") normStop(o.optJSONObject("delta")?.optString("stop_reason")) else null
        }
    }

    fun parse(line: String, format: WireFormat): Event {
        val l = line.trimEnd('\r')
        if (!l.startsWith("data:")) return Event.Skip
        val data = l.removePrefix("data:").trim()
        if (data.isEmpty()) return Event.Skip
        if (data == "[DONE]") return Event.Done
        val o = runCatching { JSONObject(data) }.getOrNull() ?: return Event.Skip
        o.optJSONObject("error")?.let { return Event.Error(it.optString("message", "stream error")) }
        return when (format) {
            WireFormat.OPENAI_CHAT -> {
                val ch = o.optJSONArray("choices")?.optJSONObject(0) ?: return Event.Skip
                val t = ch.optJSONObject("delta")?.optString("content", "").orEmpty()
                when {
                    t.isNotEmpty() -> Event.Delta(t)
                    ch.optString("finish_reason").let { it.isNotEmpty() && it != "null" } -> Event.Done
                    else -> Event.Skip
                }
            }
            WireFormat.ANTHROPIC -> when (o.optString("type")) {
                "content_block_delta" -> o.optJSONObject("delta")?.optString("text", "")?.takeIf { it.isNotEmpty() }?.let { Event.Delta(it) } ?: Event.Skip
                "message_stop" -> Event.Done
                "error" -> Event.Error(o.optJSONObject("error")?.optString("message") ?: "stream error")
                else -> Event.Skip
            }
        }
    }
}

/** HTTP seam (fake in tests; HttpURLConnection on the phone). */
interface CoachHttp {
    /** [headers]: only the few response headers the client reads (Retry-After, rate-limit reset), lower-cased. */
    data class Resp(val code: Int, val body: String?, val error: String? = null, val headers: Map<String, String> = emptyMap())
    fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): Resp
    /** Streams the response line by line; returns the status (body only for errors). */
    fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean): Resp
    /** v0.8.0: GET (the models list). Fakes that don't need it get "no connection". */
    fun get(url: String, headers: Map<String, String>, timeoutMs: Int): Resp = Resp(-1, null, "unsupported")
}

/**
 * The coach client: daily note (strict JSON, validated, with format step-down), key test, and chat (streaming
 * with a non-streaming fallback). Every call goes to the [Coach.Target]'s plan; a 402 (no balance on that plan) is
 * retried once on the other plan, and an [Outcome.Ok] says which plan answered so the caller can remember it.
 * [log] receives only redacted text (never headers).
 */
class CoachClient(
    private val http: CoachHttp,
    private val userAgent: String = Coach.userAgent(),
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    private val log: (String) -> Unit = {},
) {
    sealed class Outcome<out T> {
        /** [plan] answered; [switched] = it is not the plan that was asked for (the 402 fallback worked). */
        data class Ok<T>(val value: T, val plan: CoachPlan = CoachPlan.DEFAULT, val switched: Boolean = false, val model: String? = null) : Outcome<T>()
        data class Failed(val code: Int, val message: String) : Outcome<Nothing>()
    }

    private fun target(plan: CoachPlan, session: String?, provider: CoachProvider = CoachProvider.OPENCODE, base: String? = null) =
        Coach.Target(plan, session, userAgent, provider, base)

    /** Custom needs a usable base URL and every provider a model id; checked before any network call. */
    private fun precheck(model: CoachModel, provider: CoachProvider, base: String?): Outcome.Failed? = when {
        provider == CoachProvider.CUSTOM && Coach.normalizeBase(base) == null -> Outcome.Failed(0, "Enter the provider's base URL (https://…/v1) first.")
        model.id.isBlank() -> Outcome.Failed(0, "Enter a model id first.")
        else -> null
    }

    private fun send(r: Coach.Request, key: String): CoachHttp.Resp {
        log(Redact.scrub("POST ${r.url} model=${JSONObject(r.body).optString("model")} bytes=${r.body.length}", key))
        val resp = http.post(r.url, r.headers, r.body, Coach.TIMEOUT_MS)
        log(Redact.scrub("-> ${resp.code}${resp.error?.let { " $it" } ?: ""}", key))
        return resp
    }

    private fun fail(r: CoachHttp.Resp, model: CoachModel, key: String, provider: CoachProvider = CoachProvider.OPENCODE) =
        Outcome.Failed(r.code, Redact.scrub(Coach.errorText(r.code, r.body, model.id, r.headers, provider), key))

    /**
     * Runs [call] on [plan]; on a 402 runs it once more on the other plan. Keeps the first failure if both fail.
     * The plan fallback is OpenCode's only: other providers have one endpoint, so [provider] != OpenCode runs once.
     */
    private fun <T> withFallback(plan: CoachPlan, key: String, provider: CoachProvider = CoachProvider.OPENCODE, call: (CoachPlan) -> Outcome<T>): Outcome<T> {
        val first = call(plan)
        if (provider != CoachProvider.OPENCODE || first !is Outcome.Failed || first.code != 402) return first
        log(Redact.scrub("402 on ${plan.id}, retrying once on ${plan.other.id}", key))
        return when (val second = call(plan.other)) {
            is Outcome.Ok -> second.copy(plan = plan.other, switched = true)
            is Outcome.Failed -> first
        }
    }

    /**
     * When a call fails with a busy/overloaded error ([Coach.isBusy]), pause briefly and retry once on [model];
     * if it is still busy, step through [Coach.busyFallbacks] until one succeeds.
     */
    private fun <T> withBusyFallback(model: CoachModel, key: String, provider: CoachProvider, call: (CoachModel) -> Outcome<T>): Outcome<T> {
        val first = call(model)
        if (first !is Outcome.Failed || !Coach.isBusy(first.code, first.message)) return first
        log(Redact.scrub("busy (${first.code}) on ${model.id}, retrying once", key))
        runCatching { pause(Coach.BUSY_RETRY_MS) }
        val second = call(model)
        if (second !is Outcome.Failed || !Coach.isBusy(second.code, second.message)) return second
        for (fb in Coach.busyFallbacks(model, provider)) {
            log(Redact.scrub("still busy on ${model.id}, falling back to ${fb.id}", key))
            val attempt = call(fb)
            if (attempt is Outcome.Ok) return attempt
        }
        return second
    }

    /** "OK · OpenCode Go · glm-5.3-flash" (OpenCode names the plan) or "OK · OpenRouter · z-ai/glm-5.3-flash". */
    fun testKey(model: CoachModel, key: String, plan: CoachPlan = CoachPlan.DEFAULT, session: String? = null,
                provider: CoachProvider = CoachProvider.OPENCODE, base: String? = null): Outcome<String> {
        if (key.isBlank()) return Outcome.Failed(0, "no key")
        precheck(model, provider, base)?.let { return it }
        return withBusyFallback(model, key, provider) { m ->
            withFallback(plan, key, provider) { p ->
                val r = send(Coach.testRequest(m, key, target(p, session, provider, base)), key)
                if (r.code in 200..299) {
                    val answered = Coach.replyModel(r.body) ?: m.id
                    val who = if (provider == CoachProvider.OPENCODE) p.short else provider.short
                    val fbNote = if (m.id != model.id) " (busy fallback)" else ""
                    Outcome.Ok("OK · $who · $answered$fbNote", p, model = answered)
                } else fail(r, m, key, provider)
            }.let { o -> if (o is Outcome.Ok && o.switched) o.copy(value = o.value + " (switched plan)") else o }
        }
    }

    /** GET {base}/models → ranked chat-capable ids across up to 5 pages. */
    fun models(key: String, provider: CoachProvider, plan: CoachPlan = CoachPlan.DEFAULT, base: String? = null): Outcome<List<String>> {
        if (key.isBlank()) return Outcome.Failed(0, "no key")
        val t = target(plan, null, provider, base)
        val baseUrl = Coach.modelsUrl(t) ?: return Outcome.Failed(0, "no models list for this provider")
        val hdrs = Coach.modelsHeaders(key, t)
        val allIds = ArrayList<String>()
        val seenTokens = HashSet<String>()
        var token: String? = null
        var lastCode = 200
        for (page in 0 until 5) {
            val pageUrl = if (token == null) baseUrl else {
                val sep = if ('?' in baseUrl) '&' else '?'
                "$baseUrl${sep}pageToken=${java.net.URLEncoder.encode(token, "UTF-8")}"
            }
            log(Redact.scrub("GET $pageUrl", key))
            val r = runCatching { http.get(pageUrl, hdrs, Coach.TIMEOUT_MS) }.getOrElse { CoachHttp.Resp(-1, null, it.javaClass.simpleName) }
            log(Redact.scrub("-> ${r.code}", key))
            lastCode = r.code
            if (r.code !in 200..299) {
                if (page == 0 || allIds.isEmpty()) return Outcome.Failed(r.code, Redact.scrub(Coach.errorText(r.code, r.body, null, r.headers, provider), key))
                break
            }
            val (pageIds, next) = Coach.parseModelsPage(r.body)
            allIds += pageIds
            if (next.isNullOrBlank() || !seenTokens.add(next)) break
            token = next
        }
        val ids = Coach.rankModels(allIds.distinct(), provider)
        return if (ids.isEmpty()) Outcome.Failed(lastCode, "no chat models listed") else Outcome.Ok(ids, plan)
    }

    fun dailyNote(model: CoachModel, key: String, summaryJson: String, plan: CoachPlan = CoachPlan.DEFAULT, session: String? = null,
                  provider: CoachProvider = CoachProvider.OPENCODE, base: String? = null): Outcome<CoachNote> {
        precheck(model, provider, base)?.let { return it }
        return withBusyFallback(model, key, provider) { m ->
            withFallback(plan, key, provider) { p -> noteOn(m, key, summaryJson, target(p, session, provider, base)) }
        }
    }

    private fun noteOn(model: CoachModel, key: String, summaryJson: String, t: Coach.Target): Outcome<CoachNote> {
        val fmt = if (t.provider == CoachProvider.OPENCODE) model.format else WireFormat.OPENAI_CHAT
        var mode = if (fmt == WireFormat.OPENAI_CHAT) 2 else 1
        while (true) {
            val r = send(Coach.noteRequest(model, key, summaryJson, mode, t), key)
            if (r.code == 400 && mode > 0 && fmt == WireFormat.OPENAI_CHAT && r.body?.contains("response_format", true) != false) { mode--; continue }
            if (r.code !in 200..299) return fail(r, model, key, t.provider)
            val text = Coach.replyText(fmt, r.body.orEmpty()) ?: return Outcome.Failed(r.code, "empty reply")
            val note = Coach.parseNote(text) ?: return Outcome.Failed(r.code, "reply didn't match the note format")
            return Outcome.Ok(note.copy(model = model.id), t.plan, model = model.id)
        }
    }

    /** Streams an answer; on a stream failure before any text arrives, retries once without streaming. */
    fun chat(model: CoachModel, key: String, contextJson: String, history: List<Coach.Msg>, question: String,
             plan: CoachPlan = CoachPlan.DEFAULT, session: String? = null, provider: CoachProvider = CoachProvider.OPENCODE, base: String? = null,
             dayNote: String? = null, onDelta: (String) -> Unit): Outcome<String> =
        when (val r = chatFull(model, key, contextJson, history, question, plan, session, provider, base, dayNote, onDelta = onDelta)) {
            is Outcome.Ok -> Outcome.Ok(r.value.text, r.plan, r.switched, r.model)
            is Outcome.Failed -> r
        }

    /**
     * v1.3.2 (coach.md): a chat answer that knows whether it is complete. A reply that stops for length (or a stream
     * that breaks after some text) is continued automatically up to [autoContinues] times: the partial answer goes back
     * as an assistant turn followed by [RichReply.CONTINUE_PROMPT], and the continuation is appended (overlap trimmed).
     * If it is still cut, [ChatReply.truncated] is true and the bubble offers "Continue" ([partial] = that text).
     */
    fun chatFull(model: CoachModel, key: String, contextJson: String, history: List<Coach.Msg>, question: String,
                 plan: CoachPlan = CoachPlan.DEFAULT, session: String? = null, provider: CoachProvider = CoachProvider.OPENCODE, base: String? = null,
                 dayNote: String? = null, style: ReplyStyle = ReplyStyle.PLAIN, partial: String? = null, autoContinues: Int = Coach.AUTO_CONTINUES,
                 onDelta: (String) -> Unit): Outcome<ChatReply> {
        precheck(model, provider, base)?.let { return it }
        val start = partial?.takeIf { it.isNotBlank() }?.let { ChatReply.trimForContinue(it) }
        var text = start.orEmpty()
        var rounds = 0
        val first = withBusyFallback(model, key, provider) { m ->
            withFallback(plan, key, provider) { p -> chatOn(m, key, contextJson, history, question, target(p, session, provider, base), dayNote, style, start, onDelta) }
        }
        val okFirst = first as? Outcome.Ok ?: return first as Outcome.Failed
        val activeModel = okFirst.model?.let { Coach.model(it, provider) } ?: model
        var last = okFirst
        text = ChatReply.join(text, okFirst.value.text)
        while (last.value.truncated && rounds < autoContinues) {
            rounds++
            log("length stop, continuing ($rounds)")
            text = ChatReply.trimForContinue(text)
            val next = chatOn(activeModel, key, contextJson, history, question, target(last.plan, session, provider, base), dayNote, style, text) { d -> onDelta(d) }
            if (next !is Outcome.Ok || next.value.text.isBlank()) break
            text = ChatReply.join(text, next.value.text)
            last = next.copy(plan = last.plan, switched = last.switched)
        }
        return okFirst.copy(value = ChatReply(text, last.value.truncated, last.value.stop))
    }

    private fun chatOn(model: CoachModel, key: String, contextJson: String, history: List<Coach.Msg>, question: String, t: Coach.Target, dayNote: String?,
                       style: ReplyStyle, partial: String?, onDelta: (String) -> Unit): Outcome<ChatReply> {
        val fmt = if (t.provider == CoachProvider.OPENCODE) model.format else WireFormat.OPENAI_CHAT
        val sb = StringBuilder()
        var streamErr: String? = null
        var stop: String? = null
        var done = false
        val sr = Coach.chatRequest(model, key, contextJson, history, question, stream = true, t = t, dayNote = dayNote, style = style, partial = partial)
        log(Redact.scrub("STREAM ${sr.url} model=${model.id} turns=${history.size}${if (partial != null) " continue" else ""}", key))
        val resp = runCatching {
            http.stream(sr.url, sr.headers, sr.body, Coach.CHAT_TIMEOUT_MS) { line ->
                Sse.stopReason(line, fmt)?.let { stop = it }
                when (val e = Sse.parse(line, fmt)) {
                    is Sse.Event.Delta -> { sb.append(e.text); onDelta(e.text); true }
                    Sse.Event.Done -> { done = true; false }
                    is Sse.Event.Error -> { streamErr = e.message; false }
                    Sse.Event.Skip -> true
                }
            }
        }.getOrElse { CoachHttp.Resp(-1, null, it.javaClass.simpleName) }
        log(Redact.scrub("-> ${resp.code} streamed=${sb.length} stop=${stop ?: "-"}", key))
        val ok = resp.code in 200..299
        if (ok && sb.isNotEmpty() && streamErr == null) return Outcome.Ok(ChatReply(sb.toString(), stop == "length", stop ?: if (done) "stop" else null), t.plan, model = model.id)
        // Errors the user has to fix (key, balance, region, usage limit) or a wrong model id aren't retried.
        if (Coach.needsUserAction(resp.code) || resp.code == 404) return fail(resp, model, key, t.provider)
        // Busy/overloaded before any text arrived: let withBusyFallback pause, retry once, or fall back.
        if (sb.isEmpty() && Coach.isBusy(resp.code, resp.body)) return fail(resp, model, key, t.provider)
        // A stream that broke after some text: keep it, marked incomplete so it is continued (was silently cut before 1.3.2).
        if (sb.isNotEmpty()) return Outcome.Ok(ChatReply(sb.toString(), truncated = true, stop = stop ?: "broken"), t.plan, model = model.id)
        // v1.1.1: a billing error inside the stream ("insufficient funds") won't be fixed by a non-streaming retry.
        streamErr?.let { e -> if (Coach.isBilling(0, e)) return Outcome.Failed(resp.code, Redact.scrub(e, key)) }
        // Fallback: one non-streaming call.
        val req = Coach.chatRequest(model, key, contextJson, history, question, stream = false, t = t, dayNote = dayNote, style = style, partial = partial)
        log(Redact.scrub("POST ${req.url} model=${model.id} bytes=${req.body.length}", key))
        val r = http.post(req.url, req.headers, req.body, Coach.CHAT_TIMEOUT_MS)
        log(Redact.scrub("-> ${r.code}${r.error?.let { " $it" } ?: ""}", key))
        if (r.code !in 200..299) return fail(r, model, key, t.provider)
        val text = Coach.replyText(fmt, r.body.orEmpty()) ?: return Outcome.Failed(r.code, "empty reply")
        val st = Coach.replyStop(fmt, r.body.orEmpty())
        onDelta(text)
        return Outcome.Ok(ChatReply(text, st == "length", st), t.plan, model = model.id)
    }
}

/** v1.3.2: Ask Pulse reply style (Settings → AI coach → Reply style). Stored by [id]; anything unknown reads as [PLAIN]. */
enum class ReplyStyle(val id: String, val label: String) {
    PLAIN("plain", "Plain"), VISUAL("visual", "Visual");
    companion object { fun of(id: String?) = entries.firstOrNull { it.id == id?.trim()?.lowercase() } ?: PLAIN }
}

/** v1.3.2: one chat answer. [truncated] = it stopped for length (or the stream broke) and wasn't completed. */
data class ChatReply(val text: String, val truncated: Boolean = false, val stop: String? = null) {
    companion object {
        /**
         * A reply cut mid-word ("…your lower back is" or "…an ans") is sent back without its last, maybe partial, word,
         * so the model restarts at a word boundary and [join] can add a plain space. Text ending in whitespace or
         * punctuation (or a single word) is kept as is.
         */
        fun trimForContinue(t: String): String {
            if (t.isEmpty() || !t.last().isLetterOrDigit()) return t
            val i = t.indexOfLast { it.isWhitespace() }
            return if (i <= 0) t else t.substring(0, i).trimEnd()
        }

        /**
         * Appends a continuation to [prev]. A model often repeats the last few words; the longest overlap (up to 80
         * chars) between the end of [prev] and the start of [next] is dropped. A space is added between two words.
         */
        fun join(prev: String, next: String): String {
            if (prev.isEmpty()) return next
            val n = next.trimStart('\n').let { if (prev.last().isWhitespace()) it.trimStart() else it }
            val max = minOf(80, prev.length, n.length)
            var cut = 0
            // the overlap must end on a word boundary in [next] ("back" + "back is" → cut, "an" + "answer" → no)
            for (k in max downTo 4) if (prev.endsWith(n.substring(0, k)) && (k == n.length || !n[k].isLetterOrDigit())) { cut = k; break }
            val rest = n.substring(cut)
            if (rest.isEmpty()) return prev
            val needSpace = !prev.last().isWhitespace() && rest.first().let { it.isLetterOrDigit() || it == '(' } && prev.last().let { it.isLetterOrDigit() || it in ".,;:!?)" }
            return prev + (if (needSpace) " " else "") + rest
        }
    }
}

/** When to call the model for today's note (pure, so the caching rules are unit-tested). */
object CoachPolicy {
    enum class Action { USE_CACHED, RULES, GENERATE }

    fun decide(cached: CoachNote?, aiReady: Boolean, refreshing: Boolean, force: Boolean, msSinceLastAttempt: Long): Action = when {
        force && aiReady -> Action.GENERATE
        cached?.source == CoachNote.Source.AI && !force -> Action.USE_CACHED
        !aiReady -> Action.RULES
        refreshing -> Action.RULES                 // scores aren't final yet
        msSinceLastAttempt < 30 * 60_000 -> Action.RULES
        else -> Action.GENERATE
    }
}
