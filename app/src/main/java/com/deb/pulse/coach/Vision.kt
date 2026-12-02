package com.deb.pulse.coach

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * One part of a multimodal [Coach.Msg]: text, or an image already prepared by [ImagePrep] (≤ 1024 px JPEG, no EXIF).
 * [Image.base64] is plain base64 (no "data:" prefix); each wire format wraps it its own way.
 */
sealed class MsgPart {
    data class Text(val text: String) : MsgPart()
    data class Image(val mime: String, val base64: String) : MsgPart() {
        val dataUrl: String get() = "data:$mime;base64,$base64"
        override fun toString() = "Image($mime, ${base64.length} b64 chars)" // never dump the photo into a log
    }
}

/** A prepared photo (bytes in memory only; nothing is written to disk). */
class VisionImage(val mime: String, val bytes: ByteArray) {
    val base64: String get() = java.util.Base64.getEncoder().encodeToString(bytes)
    fun part(): MsgPart.Image = MsgPart.Image(mime, base64)
    override fun toString() = "VisionImage($mime, ${bytes.size} B)"
}

/** One food line of an AI meal estimate. Every number may be null (the model couldn't tell). */
data class MealItemEstimate(
    val name: String, val portion: String?, val grams: Double?, val kcal: Double?,
    val proteinG: Double?, val carbsG: Double?, val fatG: Double?,
    val fiberG: Double? = null, val sugarG: Double? = null, val sodiumMg: Double? = null,
    val confidence: Double?,
)

data class MealTotals(val kcal: Double?, val proteinG: Double?, val carbsG: Double?, val fatG: Double?,
                      val fiberG: Double? = null, val sugarG: Double? = null, val sodiumMg: Double? = null)

/**
 * The parsed, validated estimate shown on the review screen (every field editable there; never auto-saved).
 * [total] is the sum of the items wherever an item has the value, else the model's own total.
 * [partial] = the reply was cut off and repaired, so the UI can say "some items may be missing".
 */
data class MealEstimate(
    val items: List<MealItemEstimate>, val total: MealTotals, val overallConfidence: Double?, val notes: String?,
    val partial: Boolean = false, val model: String? = null,
)

/**
 * v0.9 meal photos → AI estimate (pure Kotlin; transport via [CoachHttp]).
 *
 * Wire formats (checked 2026-10-28):
 * - OpenAI chat/completions (OpenCode GLM/DeepSeek, OpenRouter, OpenAI, Gemini AI Studio compat, Exp Labs, Command Code,
 *   Custom): `content: [{type:text}, {type:image_url, image_url:{url:"data:image/jpeg;base64,…"}}×n]`, text first.
 *   https://ai.google.dev/gemini-api/docs/openai (image_url base64 example with gemini-3.8-flash).
 * - Anthropic messages (OpenCode Anthropic-format custom ids): `{type:image, source:{type:base64, media_type, data}}`
 *   blocks, then the text (Anthropic's recommended order).
 * Output: `response_format` json_schema `pulse_meal_estimate` with the coach's 2→1→0 step-down on HTTP 400; Anthropic
 * gets the schema in the system prompt. Non-streaming, 60 s timeout. Free models are always refused. ≤ 3 photos.
 */
object Vision {
    const val MAX_IMAGES = 3
    const val TIMEOUT_MS = 60_000
    /** Room for always-on reasoning (GLM 5.3 Flash, DeepSeek V4.1 Flash) plus ~10 items of JSON. */
    const val MAX_TOKENS = 2048
    const val PROBE_MAX_TOKENS = 256
    /** A prepared photo is ~100-300 KB; anything far above that didn't go through [ImagePrep]. */
    const val MAX_IMAGE_BYTES = 2_000_000
    const val SCHEMA_NAME = "pulse_meal_estimate"

    const val MSG_FREE = "Free models aren't used for meal photos (they may keep or train on what you send). Pick a paid model in Settings → AI coach."
    const val MSG_CAP = "Up to 3 photos per meal."
    const val MSG_NONE = "Add a photo of the meal first."
    const val MSG_NO_VISION = "This model can't read photos. Pick a model that can (for example GLM 5.3 Flash or Gemini 3.8 Flash) in Settings → AI coach."
    const val MSG_TOO_BIG = "That photo is too large to send. Try another one."

    // -------------------------------------------------------------------------------------------- capability

    enum class Support {
        /** Documented for this provider + model. */
        YES,
        /** The model reads images, but this gateway isn't verified to pass them through: run the probe. */
        LIKELY,
        /** Documented text-only, a free model, or a probe/400 said no. */
        NO,
        /** Not in the table: run the probe. */
        UNKNOWN;

        val needsProbe: Boolean get() = this == LIKELY || this == UNKNOWN
    }

    /** "z-ai/glm-5.3-flash" → "glm-5.3-flash"; "models/gemini-3.8-flash" → "gemini-3.8-flash". */
    fun bareId(id: String?): String = id.orEmpty().trim().lowercase().removePrefix("models/").substringAfterLast('/')

    /**
     * Vision support of the ids Pulse suggests, web-checked 2026-10-28 (sources in roadmap/wave1/meal-vision.md).
     * First match wins, so the text-only exact ids sit above the family patterns.
     */
    private val TABLE: List<Pair<Regex, Boolean>> = listOf(
        // Text-only (GLM 5.3 Flash is "the first natively multimodal model in the GLM-5 series"; V4 Pro is text-only).
        Regex("""^glm-5(\.\d)?(-turbo)?$""") to false,
        Regex("""^glm-4\.\d+$""") to false,
        Regex("""^deepseek-v4-pro$""") to false,
        // Vision.
        Regex("""^glm-5\.3-flash(x)?(-.*)?$""") to true,
        Regex("""^glm-(5|4\.\d+)v(-.*)?$""") to true,
        Regex("""^deepseek-v4\.1-flash(-.*)?$""") to true,
        Regex("""^deepseek-flash$""") to true,
        Regex("""^deepseek-v4-flash-vision(-.*)?$""") to true,
        Regex("""^gpt-6(\.\d+)?-.+$""") to true,   // "All latest OpenAI models support text and image input"
        Regex("""^gemini-.+$""") to true,          // "Gemini models are natively multimodal"
    )

    /** Gateways whose pass-through of images for the table's models is documented. The rest get [Support.LIKELY]. */
    private val VERIFIED = setOf(CoachProvider.OPENCODE, CoachProvider.OPENROUTER, CoachProvider.OPENAI, CoachProvider.GEMINI)

    /** Table-only answer (no cache): what the camera button shows before any probe. */
    fun tableSupport(provider: CoachProvider, modelId: String?): Support {
        if (Coach.isFree(modelId) || (!modelId.isNullOrBlank() && !Coach.isChatModel(modelId))) return Support.NO
        val bare = bareId(modelId)
        if (bare.isEmpty()) return Support.UNKNOWN
        val hit = TABLE.firstOrNull { it.first.matches(bare) }?.second ?: return Support.UNKNOWN
        return when {
            !hit -> Support.NO
            provider in VERIFIED -> Support.YES
            else -> Support.LIKELY
        }
    }

    /** Table + the cached probe ([cachedProbe] wins: gateways over- and under-state vision support). */
    fun support(provider: CoachProvider, modelId: String?, kv: CoachKv?, base: String? = null, nowMs: Long = System.currentTimeMillis()): Support {
        if (Coach.isFree(modelId) || (!modelId.isNullOrBlank() && !Coach.isChatModel(modelId))) return Support.NO
        kv?.let { cachedProbe(it, provider, modelId, base, nowMs) }?.let { return if (it) Support.YES else Support.NO }
        return tableSupport(provider, modelId)
    }

    /** OpenRouter-style `GET /models` (`data[].architecture.input_modalities`) → ids that take images. */
    fun parseVisionModels(body: String?): Set<String> {
        val arr = body?.let { runCatching { JSONObject(it).optJSONArray("data") }.getOrNull() } ?: return emptySet()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val mods = o.optJSONObject("architecture")?.optJSONArray("input_modalities") ?: return@mapNotNull null
            o.optString("id").trim().takeIf { id -> id.isNotEmpty() && !Coach.isFree(id) && (0 until mods.length()).any { mods.optString(it) == "image" } }
        }.toSet()
    }

    // -------------------------------------------------------------------------------------------- probe cache

    const val PROBE_TTL_OK_MS = 30L * 24 * 3600_000
    const val PROBE_TTL_NO_MS = 7L * 24 * 3600_000

    /** `vision_ok_<provider>_<model>`; Custom adds a short hash of its base URL (a new endpoint is a new answer). */
    fun probeKey(provider: CoachProvider, modelId: String?, base: String? = null): String {
        val m = modelId.orEmpty().trim()
        val suffix = if (provider == CoachProvider.CUSTOM) "_" + Integer.toHexString((Coach.normalizeBase(base) ?: "").hashCode()) else ""
        return "vision_ok_${provider.id}_$m$suffix"
    }

    fun rememberProbe(kv: CoachKv, provider: CoachProvider, modelId: String?, ok: Boolean, base: String? = null, nowMs: Long = System.currentTimeMillis()) =
        kv.put(probeKey(provider, modelId, base), (if (ok) "1|" else "0|") + nowMs)

    fun forgetProbe(kv: CoachKv, provider: CoachProvider, modelId: String?, base: String? = null) = kv.put(probeKey(provider, modelId, base), null)

    /** true/false from a fresh probe, null when there's none (or it expired: 30 days for yes, 7 for no). */
    fun cachedProbe(kv: CoachKv, provider: CoachProvider, modelId: String?, base: String? = null, nowMs: Long = System.currentTimeMillis()): Boolean? {
        val v = kv.get(probeKey(provider, modelId, base)) ?: return null
        val ok = v.startsWith("1|"); val at = v.substringAfter('|').toLongOrNull() ?: return null
        val ttl = if (ok) PROBE_TTL_OK_MS else PROBE_TTL_NO_MS
        return if (nowMs - at in 0..ttl) ok else null
    }

    // -------------------------------------------------------------------------------------------- refusals

    /**
     * The model for photos: like [Coach.model] but a free id is refused (null) instead of being swapped for the
     * provider default, so the user is told rather than silently billed on another model.
     */
    fun modelFor(id: String?, provider: CoachProvider): CoachModel? = if (Coach.isFree(id)) null else Coach.model(id, provider)

    /** Why a meal request can't go out (checked before any network call), or null. */
    fun refusal(modelId: String?, imageCount: Int, provider: CoachProvider = CoachProvider.OPENCODE, base: String? = null, maxBytes: Int = 0): String? = when {
        Coach.isFree(modelId) -> MSG_FREE
        imageCount <= 0 -> MSG_NONE
        imageCount > MAX_IMAGES -> MSG_CAP
        maxBytes > MAX_IMAGE_BYTES -> MSG_TOO_BIG
        provider == CoachProvider.CUSTOM && Coach.normalizeBase(base) == null -> "Enter the provider's base URL (https://…/v1) first."
        modelId.isNullOrBlank() -> "Enter a model id first."
        else -> null
    }

    // -------------------------------------------------------------------------------------------- prompt + schema

    val SYSTEM = """
You estimate food from meal photos for one person's private fitness log.
Rules:
- List each distinct food or drink you can see, with a plain portion description and an estimated weight in grams.
- Estimate calories and macros per item as served. Use the usual preparation for the dish you recognise, including regional dishes, and count visible oil, butter, ghee, sauces, dressings and drinks.
- Photos give approximate portions: say how sure you are through confidence (0 to 1), never refuse because of uncertainty. Use null for a value you can't estimate.
- Several photos show the same meal: do not count a food twice.
- If no food or drink is visible, return an empty items list and say so in notes.
- This is not medical or diet advice: no judgements about whether the meal is healthy, no names, no emojis.
""".trim()

    fun task(imageCount: Int, hint: String?): String {
        val photos = if (imageCount == 1) "this photo" else "these $imageCount photos of one meal"
        val h = hint?.replace(Regex("\\s+"), " ")?.trim()?.take(200)?.takeIf { it.isNotEmpty() }
        return "Estimate the meal in $photos. Respond with JSON only, matching the schema (items, total, overall_confidence, notes)." +
            (h?.let { "\nThe person adds: \"$it\"" } ?: "")
    }

    private fun num() = JSONObject().put("type", JSONArray(listOf("number", "null")))

    fun mealSchema(): JSONObject {
        val itemProps = linkedMapOf(
            "name" to JSONObject().put("type", "string"), "portion_text" to JSONObject().put("type", "string"),
            "grams" to num(), "kcal" to num(), "protein_g" to num(), "carbs_g" to num(), "fat_g" to num(),
            "fiber_g" to num(), "sugar_g" to num(), "sodium_mg" to num(), "confidence" to num(),
        )
        val item = JSONObject().put("type", "object").put("additionalProperties", false)
            .put("required", JSONArray(itemProps.keys.toList())).put("properties", JSONObject().apply { itemProps.forEach { (k, v) -> put(k, v) } })
        val totalKeys = listOf("kcal", "protein_g", "carbs_g", "fat_g")
        val total = JSONObject().put("type", "object").put("additionalProperties", false).put("required", JSONArray(totalKeys))
            .put("properties", JSONObject().apply { totalKeys.forEach { put(it, num()) } })
        return JSONObject().put("type", "object").put("additionalProperties", false)
            .put("required", JSONArray(listOf("items", "total", "overall_confidence", "notes")))
            .put("properties", JSONObject()
                .put("items", JSONObject().put("type", "array").put("items", item))
                .put("total", total)
                .put("overall_confidence", num())
                .put("notes", JSONObject().put("type", JSONArray(listOf("string", "null")))))
    }

    // -------------------------------------------------------------------------------------------- requests

    fun formatOf(m: CoachModel, t: Coach.Target): WireFormat = if (t.provider == CoachProvider.OPENCODE) m.format else WireFormat.OPENAI_CHAT

    private fun openAiContent(msg: Coach.Msg): Any {
        val parts = msg.parts ?: return msg.content
        val arr = JSONArray()
        parts.filterIsInstance<MsgPart.Text>().forEach { arr.put(JSONObject().put("type", "text").put("text", it.text)) }
        parts.filterIsInstance<MsgPart.Image>().forEach { arr.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", it.dataUrl))) }
        return arr
    }

    private fun anthropicContent(msg: Coach.Msg): Any {
        val parts = msg.parts ?: return msg.content
        val arr = JSONArray()
        parts.filterIsInstance<MsgPart.Image>().forEach {
            arr.put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", it.mime).put("data", it.base64)))
        }
        parts.filterIsInstance<MsgPart.Text>().forEach { arr.put(JSONObject().put("type", "text").put("text", it.text)) }
        return arr
    }

    /**
     * A multimodal request (the twin of [Coach.request], which only sends string content). [jsonMode] 2 = strict
     * json_schema [schemaName], 1 = json_object, 0 = plain; Anthropic gets the schema in the system prompt when > 0.
     */
    fun request(m: CoachModel, key: String, system: String, messages: List<Coach.Msg>, maxTokens: Int, jsonMode: Int,
                schema: JSONObject?, schemaName: String, t: Coach.Target): Coach.Request {
        val openAi = t.provider == CoachProvider.OPENAI
        val body = JSONObject().put("model", m.id).put(if (openAi) "max_completion_tokens" else "max_tokens", maxTokens)
        if (!openAi) body.put("temperature", 0.2)
        when (formatOf(m, t)) {
            WireFormat.OPENAI_CHAT -> {
                val arr = JSONArray().put(JSONObject().put("role", "system").put("content", system))
                messages.forEach { arr.put(JSONObject().put("role", it.role).put("content", openAiContent(it))) }
                body.put("messages", arr)
                when {
                    jsonMode >= 2 && schema != null -> body.put("response_format", JSONObject().put("type", "json_schema")
                        .put("json_schema", JSONObject().put("name", schemaName).put("strict", true).put("schema", schema)))
                    jsonMode >= 1 -> body.put("response_format", JSONObject().put("type", "json_object"))
                }
            }
            WireFormat.ANTHROPIC -> {
                val sys = if (jsonMode > 0 && schema != null) system + "\n\nReply with a single JSON object only (no prose, no code fence), matching this JSON schema:\n" + schema else system
                body.put("system", sys)
                val arr = JSONArray()
                messages.forEach { arr.put(JSONObject().put("role", if (it.role == "assistant") "assistant" else "user").put("content", anthropicContent(it))) }
                body.put("messages", arr)
            }
        }
        return Coach.Request(Coach.chatUrl(m, t), Coach.headers(m, key, t), body.toString())
    }

    /** The meal estimate request: rules, task (+ the person's optional note) and 1-3 prepared photos. */
    fun mealRequest(m: CoachModel, key: String, images: List<VisionImage>, hint: String? = null, jsonMode: Int = 2, t: Coach.Target = Coach.Target()): Coach.Request {
        require(images.size in 1..MAX_IMAGES) { "1-$MAX_IMAGES images, got ${images.size}" }
        require(!Coach.isFree(m.id)) { "free model" }
        val parts = listOf<MsgPart>(MsgPart.Text(task(images.size, hint))) + images.map { it.part() }
        return request(m, key, SYSTEM, listOf(Coach.Msg("user", task(images.size, hint), parts)), MAX_TOKENS, jsonMode, mealSchema(), SCHEMA_NAME, t)
    }

    // -------------------------------------------------------------------------------------------- probe

    /** The probe colours (pure, unambiguous names). A random one per run so a text-only model can't guess "red". */
    enum class ProbeColor(val r: Int, val g: Int, val b: Int, val words: List<String>) {
        RED(230, 20, 20, listOf("red", "crimson", "scarlet")),
        GREEN(20, 170, 40, listOf("green", "lime", "emerald")),
        BLUE(20, 60, 230, listOf("blue", "azure", "cobalt", "navy")),
        YELLOW(250, 220, 0, listOf("yellow", "gold", "lemon")),
    }

    const val PROBE_TASK = "What single colour fills this image? Answer with one word."

    fun probeRequest(m: CoachModel, key: String, color: ProbeColor, t: Coach.Target = Coach.Target()): Coach.Request {
        val img = MsgPart.Image("image/png", java.util.Base64.getEncoder().encodeToString(solidPng(32, 32, color.r, color.g, color.b)))
        return request(m, key, "You describe images briefly.", listOf(Coach.Msg("user", PROBE_TASK, listOf(MsgPart.Text(PROBE_TASK), img))),
            PROBE_MAX_TOKENS, jsonMode = 0, schema = null, schemaName = "", t = t)
    }

    /** True when [reply] names [color] and no other probe colour (a "can't see an image" reply is false). */
    fun probeAnswerOk(reply: String?, color: ProbeColor): Boolean {
        val t = stripThinking(reply.orEmpty()).lowercase()
        fun names(c: ProbeColor) = c.words.any { Regex("\\b$it\\b").containsMatchIn(t) }
        return names(color) && ProbeColor.entries.filter { it != color }.none { names(it) }
    }

    /** A minimal RGB PNG of one colour (no metadata). */
    fun solidPng(w: Int, h: Int, r: Int, g: Int, b: Int): ByteArray {
        val raw = ByteArray(h * (1 + 3 * w))
        var p = 0
        repeat(h) { raw[p++] = 0; repeat(w) { raw[p++] = r.toByte(); raw[p++] = g.toByte(); raw[p++] = b.toByte() } }
        val d = Deflater(9).apply { setInput(raw); finish() }
        val z = ByteArrayOutputStream(); val buf = ByteArray(4096)
        while (!d.finished()) { val n = d.deflate(buf); z.write(buf, 0, n) }
        d.end()
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A))
        fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
        fun chunk(type: String, data: ByteArray) {
            out.write(int(data.size)); val tb = type.toByteArray(Charsets.US_ASCII); out.write(tb); out.write(data)
            val crc = CRC32().apply { update(tb); update(data) }; out.write(int(crc.value.toInt()))
        }
        chunk("IHDR", int(w) + int(h) + byteArrayOf(8, 2, 0, 0, 0))
        chunk("IDAT", z.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    // -------------------------------------------------------------------------------------------- errors

    private val IMAGE_UNSUPPORTED = Regex(
        "(?i)(does not support image|doesn't support image|image input (is )?not supported|images? (are|is) not supported|" +
            "unsupported (content type|image)|image_url[^\"]{0,40}(not supported|unsupported|invalid type)|not a multimodal|" +
            "vision (is )?not supported|no endpoints found that support image|model does not support vision|only text( input)? is supported)")

    /** A 400/404/422 that says the model or gateway can't take images (so stepping down response_format won't help). */
    fun isImageUnsupported(code: Int, body: String?): Boolean = code in setOf(400, 404, 415, 422) && body != null && IMAGE_UNSUPPORTED.containsMatchIn(body)

    /** A 400 the response_format step-down should answer (the coach's rule, widened to schema wording). */
    fun isFormatRejection(code: Int, body: String?): Boolean =
        code == 400 && (body == null || Regex("(?i)(response_format|json_schema|json_object|structured|schema)").containsMatchIn(body))

    // -------------------------------------------------------------------------------------------- parsing

    /** Drops `<think>…</think>` reasoning some gateways inline into content. */
    fun stripThinking(text: String): String = text.replace(Regex("(?is)<think>.*?</think>"), "").replace(Regex("(?is)^.*?</think>"), "")

    /** The JSON-looking part of a reply: inside the first ``` fence if there is one, else the whole text. */
    private fun unfence(text: String): String {
        val m = Regex("(?s)```(?:json|JSON)?\\s*(.*?)(```|$)").find(text) ?: return text
        return m.groupValues[1].takeIf { it.contains('{') } ?: text
    }

    /**
     * The first JSON object in [text], tolerant of fences, prose around it, reasoning tags and a cut-off tail.
     * Returns the object and whether it had to be repaired (truncated).
     */
    fun extractObject(text: String): Pair<JSONObject, Boolean>? {
        val t = unfence(stripThinking(text)).trim()
        // A bare list of items is accepted too.
        val firstObj = t.indexOf('{'); val firstArr = t.indexOf('[')
        if (firstArr in 0 until (if (firstObj < 0) Int.MAX_VALUE else firstObj)) {
            val e = t.lastIndexOf(']')
            if (e > firstArr) runCatching { JSONArray(t.substring(firstArr, e + 1)) }.getOrNull()?.let { return JSONObject().put("items", it) to false }
        }
        if (firstObj < 0) return null
        val e = t.lastIndexOf('}')
        if (e > firstObj) runCatching { JSONObject(t.substring(firstObj, e + 1)) }.getOrNull()?.let { return it to false }
        return repair(t.substring(firstObj))?.let { it to true }
    }

    /** Closes a truncated object at the last point where every open string/array/object can be closed cleanly. */
    internal fun repair(s: String): JSONObject? {
        val stack = ArrayList<Char>()
        var inStr = false; var esc = false
        val cuts = ArrayList<Pair<Int, String>>()
        fun closers() = stack.reversed().joinToString("")
        for (i in s.indices) {
            val c = s[i]
            if (inStr) { if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false; continue }
            when (c) {
                '"' -> inStr = true
                '{' -> stack.add('}')
                '[' -> stack.add(']')
                '}', ']' -> {
                    if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                    if (stack.isEmpty()) return runCatching { JSONObject(s.substring(0, i + 1)) }.getOrNull()
                    cuts += (i + 1) to closers()
                }
                ',' -> cuts += i to closers()
            }
        }
        for ((end, close) in cuts.asReversed().take(80)) {
            runCatching { JSONObject(s.substring(0, end) + close) }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun first(o: JSONObject, vararg keys: String): Any? = keys.firstNotNullOfOrNull { k -> o.opt(k)?.takeIf { it != JSONObject.NULL } }

    /** A non-negative number from a number or a string like "250 g" / "~120 kcal"; null above [max] or when absent. */
    private fun number(v: Any?, max: Double): Double? {
        val d = when (v) {
            is Number -> v.toDouble()
            is String -> Regex("""-?\d+(?:[.,]\d+)?""").find(v)?.value?.replace(',', '.')?.toDoubleOrNull()
            else -> null
        } ?: return null
        if (d.isNaN() || d.isInfinite() || d < 0 || d > max) return null
        return d
    }

    /** 0-1; "85" or "85%" reads as 0.85; words high/medium/low are accepted. */
    private fun confidence(v: Any?): Double? {
        if (v is String) when (v.trim().lowercase()) { "high" -> return 0.85; "medium", "moderate" -> return 0.6; "low" -> return 0.3 }
        val d = number(v, 100.0) ?: return null
        return if (d > 1.0) d / 100.0 else d
    }

    private fun item(o: JSONObject): MealItemEstimate? {
        val name = (first(o, "name", "food", "item", "dish") as? String)?.trim()?.take(80)?.takeIf { it.isNotEmpty() } ?: return null
        return MealItemEstimate(
            name = name,
            portion = first(o, "portion_text", "portion", "serving", "quantity")?.toString()?.trim()?.take(80)?.takeIf { it.isNotEmpty() },
            grams = number(first(o, "grams", "weight_g", "g", "weight"), 3000.0),
            kcal = number(first(o, "kcal", "calories", "energy_kcal", "cal"), 5000.0),
            proteinG = number(first(o, "protein_g", "protein"), 500.0),
            carbsG = number(first(o, "carbs_g", "carbs", "carbohydrates_g", "carbohydrates"), 1000.0),
            fatG = number(first(o, "fat_g", "fat"), 500.0),
            fiberG = number(first(o, "fiber_g", "fibre_g", "fiber"), 200.0),
            sugarG = number(first(o, "sugar_g", "sugar", "sugars_g"), 500.0),
            sodiumMg = number(first(o, "sodium_mg", "sodium"), 20000.0),
            confidence = confidence(first(o, "confidence")),
        )
    }

    private fun sumOf(items: List<MealItemEstimate>, f: (MealItemEstimate) -> Double?): Double? =
        items.mapNotNull(f).takeIf { it.isNotEmpty() }?.sum()

    /**
     * Validates a meal reply. Null when there is no usable JSON, or it has neither items nor a note (e.g. a reply in
     * some other shape). Items without a name are dropped; at most 12 are kept; out-of-range numbers become null.
     */
    fun parseMeal(text: String?, model: String? = null): MealEstimate? {
        val (o, partial) = extractObject(text ?: return null) ?: return null
        val arr = (first(o, "items", "foods", "food_items") as? JSONArray) ?: JSONArray()
        val items = (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::item) }.take(12)
        val notes = (first(o, "notes", "note", "comment") as? String)?.trim()?.take(300)?.takeIf { it.isNotEmpty() }
        val hasShape = o.has("items") || o.has("foods") || o.has("food_items") || o.has("total") || o.has("totals")
        if (items.isEmpty() && (notes == null || !hasShape)) return null
        val mt = (first(o, "total", "totals") as? JSONObject)
        fun modelTotal(vararg k: String, max: Double) = mt?.let { number(first(it, *k), max) }
        val total = MealTotals(
            kcal = sumOf(items) { it.kcal } ?: modelTotal("kcal", "calories", max = 10000.0),
            proteinG = sumOf(items) { it.proteinG } ?: modelTotal("protein_g", "protein", max = 1000.0),
            carbsG = sumOf(items) { it.carbsG } ?: modelTotal("carbs_g", "carbs", "carbohydrates_g", max = 2000.0),
            fatG = sumOf(items) { it.fatG } ?: modelTotal("fat_g", "fat", max = 1000.0),
            fiberG = sumOf(items) { it.fiberG }, sugarG = sumOf(items) { it.sugarG }, sodiumMg = sumOf(items) { it.sodiumMg },
        )
        val overall = confidence(first(o, "overall_confidence", "confidence"))
            ?: items.mapNotNull { it.confidence }.takeIf { it.isNotEmpty() }?.average()
        return MealEstimate(items, total, overall, notes, partial, model)
    }

    /** The review screen shows confidence as a word, not a number. */
    fun confidenceWord(c: Double?): String? = when {
        c == null -> null
        c >= 0.75 -> "high"
        c >= 0.45 -> "medium"
        else -> "low"
    }

    private val CANT_SEE = Regex("(?i)(can(no|')t|cannot|unable to|don't|do not|no) (see|view|access|read|process)[^.]{0,30}(image|photo|picture)|no (image|photo|picture) (was )?(provided|attached|included)")

    /** An empty estimate whose note says there was no image: the gateway dropped the photo. */
    fun looksBlind(e: MealEstimate): Boolean = e.items.isEmpty() && e.notes?.let { CANT_SEE.containsMatchIn(it) } == true
}

/**
 * Meal photo client: refusals first (free model, 0 or > 3 photos, known text-only model), then one non-streaming call
 * with the 2→1→0 response_format step-down, 60 s timeout, OpenCode's one-time 402 plan fallback, and the
 * vision probe. [kv] (CoachPrefs.kv) holds the probe cache; null skips caching. [log] only ever gets redacted
 * metadata (url, model, byte counts), never a body: bodies carry the photos.
 */
class VisionClient(
    private val http: CoachHttp,
    private val userAgent: String = Coach.userAgent(),
    private val kv: CoachKv? = null,
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    private val log: (String) -> Unit = {},
) {

    enum class Probe { OK, WRONG, NO_VISION, ERROR }
    data class ProbeResult(val result: Probe, val code: Int = 200, val message: String? = null)

    private fun target(plan: CoachPlan, session: String?, provider: CoachProvider, base: String?) = Coach.Target(plan, session, userAgent, provider, base)

    private fun send(r: Coach.Request, key: String, images: Int): CoachHttp.Resp {
        log(Redact.scrub("POST ${r.url} model=${JSONObject(r.body).optString("model")} images=$images bytes=${r.body.length}", key))
        val resp = runCatching { http.post(r.url, r.headers, r.body, Vision.TIMEOUT_MS) }.getOrElse { CoachHttp.Resp(-1, null, it.javaClass.simpleName) }
        log(Redact.scrub("-> ${resp.code}${resp.error?.let { " $it" } ?: ""}", key))
        return resp
    }

    private fun fail(r: CoachHttp.Resp, model: CoachModel, key: String, provider: CoachProvider) =
        CoachClient.Outcome.Failed(r.code, Redact.scrub(Coach.errorText(r.code, r.body, model.id, r.headers, provider), key))

    private fun <T> withFallback(plan: CoachPlan, key: String, provider: CoachProvider, call: (CoachPlan) -> CoachClient.Outcome<T>): CoachClient.Outcome<T> {
        val first = call(plan)
        if (provider != CoachProvider.OPENCODE || first !is CoachClient.Outcome.Failed || first.code != 402) return first
        log(Redact.scrub("402 on ${plan.id}, retrying once on ${plan.other.id}", key))
        return when (val second = call(plan.other)) {
            is CoachClient.Outcome.Ok -> second.copy(plan = plan.other, switched = true)
            is CoachClient.Outcome.Failed -> first
        }
    }

    private fun <T> withBusyFallback(model: CoachModel, key: String, provider: CoachProvider, call: (CoachModel) -> CoachClient.Outcome<T>): CoachClient.Outcome<T> {
        val first = call(model)
        if (first !is CoachClient.Outcome.Failed || !Coach.isBusy(first.code, first.message)) return first
        log(Redact.scrub("busy (${first.code}) on ${model.id}, retrying once", key))
        runCatching { pause(Coach.BUSY_RETRY_MS) }
        val second = call(model)
        if (second !is CoachClient.Outcome.Failed || !Coach.isBusy(second.code, second.message)) return second
        for (fb in Coach.busyFallbacks(model, provider).filter { Vision.support(provider, it.id, kv) != Vision.Support.NO }) {
            log(Redact.scrub("still busy on ${model.id}, falling back to ${fb.id}", key))
            val attempt = call(fb)
            if (attempt is CoachClient.Outcome.Ok) return attempt
        }
        return second
    }

    /**
     * Photos → [MealEstimate]. [model] is the user's stored id as given (a free id is refused here, not swapped for
     * the default). The caller wipes the camera temp files when this returns, whatever the outcome
     * ([ImagePrep.wipeTemp]).
     */
    fun estimate(model: CoachModel, key: String, images: List<VisionImage>, hint: String? = null, plan: CoachPlan = CoachPlan.DEFAULT,
                 session: String? = null, provider: CoachProvider = CoachProvider.OPENCODE, base: String? = null): CoachClient.Outcome<MealEstimate> {
        Vision.refusal(model.id, images.size, provider, base, images.maxOfOrNull { it.bytes.size } ?: 0)?.let { return CoachClient.Outcome.Failed(0, it) }
        if (key.isBlank()) return CoachClient.Outcome.Failed(0, "no key")
        if (Vision.support(provider, model.id, kv, base) == Vision.Support.NO) return CoachClient.Outcome.Failed(0, Vision.MSG_NO_VISION)
        return withBusyFallback(model, key, provider) { m ->
            withFallback(plan, key, provider) { p -> estimateOn(m, key, images, hint, target(p, session, provider, base)) }
        }
    }

    private fun estimateOn(model: CoachModel, key: String, images: List<VisionImage>, hint: String?, t: Coach.Target): CoachClient.Outcome<MealEstimate> {
        val fmt = Vision.formatOf(model, t)
        var mode = if (fmt == WireFormat.OPENAI_CHAT) 2 else 1
        while (true) {
            val r = send(Vision.mealRequest(model, key, images, hint, mode, t), key, images.size)
            if (Vision.isImageUnsupported(r.code, r.body)) {
                kv?.let { Vision.rememberProbe(it, t.provider, model.id, false, t.base) }
                return CoachClient.Outcome.Failed(r.code, Vision.MSG_NO_VISION)
            }
            if (fmt == WireFormat.OPENAI_CHAT && mode > 0 && Vision.isFormatRejection(r.code, r.body)) { mode--; continue }
            if (r.code !in 200..299) return fail(r, model, key, t.provider)
            val text = Coach.replyText(fmt, r.body.orEmpty()) ?: return CoachClient.Outcome.Failed(r.code, "empty reply")
            val est = Vision.parseMeal(text, model.id) ?: return CoachClient.Outcome.Failed(r.code, "reply didn't match the meal format")
            if (Vision.looksBlind(est)) return CoachClient.Outcome.Failed(r.code, Vision.MSG_NO_VISION)
            return CoachClient.Outcome.Ok(est, t.plan, model = model.id)
        }
    }

    /**
     * "Test photo": a 32 px solid-colour PNG + "what colour?". OK / WRONG / NO_VISION are cached per provider+model
     * (`vision_ok_…`); ERROR (no connection, key, quota, timeout, empty reply) is not, so it can be retried.
     */
    fun probe(model: CoachModel, key: String, plan: CoachPlan = CoachPlan.DEFAULT, session: String? = null,
              provider: CoachProvider = CoachProvider.OPENCODE, base: String? = null,
              color: Vision.ProbeColor = Vision.ProbeColor.entries.random()): ProbeResult {
        if (Coach.isFree(model.id)) return ProbeResult(Probe.NO_VISION, 0, Vision.MSG_FREE)
        Vision.refusal(model.id, 1, provider, base)?.let { return ProbeResult(Probe.ERROR, 0, it) }
        if (key.isBlank()) return ProbeResult(Probe.ERROR, 0, "no key")
        val out = withFallback(plan, key, provider) { p ->
            val t = target(p, session, provider, base)
            val r = send(Vision.probeRequest(model, key, color, t), key, 1)
            when {
                Vision.isImageUnsupported(r.code, r.body) -> CoachClient.Outcome.Ok(Probe.NO_VISION, p)
                r.code !in 200..299 -> fail(r, model, key, provider)
                else -> {
                    val text = Coach.replyText(Vision.formatOf(model, t), r.body.orEmpty())
                    if (text.isNullOrBlank()) CoachClient.Outcome.Failed(r.code, "empty reply")
                    else CoachClient.Outcome.Ok(if (Vision.probeAnswerOk(text, color)) Probe.OK else Probe.WRONG, p)
                }
            }
        }
        return when (out) {
            is CoachClient.Outcome.Ok -> {
                kv?.let { Vision.rememberProbe(it, provider, model.id, out.value == Probe.OK, base) }
                ProbeResult(out.value, 200, if (out.value == Probe.OK) null else Vision.MSG_NO_VISION)
            }
            is CoachClient.Outcome.Failed -> ProbeResult(Probe.ERROR, out.code, out.message)
        }
    }
}
