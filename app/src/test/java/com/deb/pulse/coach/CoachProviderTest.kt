package com.deb.pulse.coach

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v0.8.0 multi-provider AI coach: routing, headers, model defaults, migration, error text, models list, no key leakage. */
class CoachProviderTest {
    private val key = "sk-or-v1-0a1b2c3d4e5f60718293a4b5c6d7e8f9"
    private val others = CoachProvider.entries.filter { it != CoachProvider.OPENCODE }
    private val okBody = """{"choices":[{"message":{"role":"assistant","content":"OK"}}]}"""
    private val note = """{"choices":[{"message":{"role":"assistant","content":"{\"today\":\"Recovery is 62 % thanks to an HRV of 58 ms above your 52 ms baseline. Aim for 10-13.\",\"strain_target\":\"10-13\",\"bedtime\":\"22:45\",\"meanings\":{}}"}}]}"""
    private val sse = listOf("data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}", "data: [DONE]")

    /** Records every call; [code] per call, [getBody] for GET …/models. */
    private class Rec(val code: Int = 200, val body: String = "", val getBody: String = "", val lines: List<String> = emptyList(), val echo: Boolean = false) : CoachHttp {
        val calls = mutableListOf<Triple<String, Map<String, String>, String?>>()
        private fun resp(h: Map<String, String>) = CoachHttp.Resp(code, if (echo) """{"error":{"message":"bad key ${h["Authorization"]}"}}""" else body)
        override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): CoachHttp.Resp { calls += Triple(url, headers, body); return resp(headers) }
        override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean): CoachHttp.Resp {
            calls += Triple(url, headers, body)
            if (code !in 200..299) return resp(headers)
            for (l in lines) if (!onLine(l)) break
            return CoachHttp.Resp(200, null)
        }
        override fun get(url: String, headers: Map<String, String>, timeoutMs: Int): CoachHttp.Resp { calls += Triple(url, headers, null); return if (code in 200..299) CoachHttp.Resp(200, getBody) else resp(headers) }
    }

    private class MapKv(val m: MutableMap<String, String> = mutableMapOf()) : CoachKv {
        override fun get(k: String) = m[k]
        override fun put(k: String, v: String?) { if (v == null) m.remove(k) else m[k] = v }
    }

    private fun base(p: CoachProvider) = if (p == CoachProvider.CUSTOM) "https://llm.example.net/v1" else p.base.orEmpty()

    // ------------------------------------------------------------------------------------------------ routing

    @Test fun eachProviderHasTheDocumentedBaseUrl() {
        assertEquals("https://openrouter.ai/api/v1", CoachProvider.OPENROUTER.base)
        assertEquals("https://api.openai.com/v1", CoachProvider.OPENAI.base)
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai", CoachProvider.GEMINI.base)
        assertEquals("https://api.experientiallabs.ai/v1", CoachProvider.EXPLABS.base)
        assertEquals("https://api.commandcode.ai/provider/v1", CoachProvider.COMMANDCODE.base)
        assertNull(CoachProvider.OPENCODE.base); assertNull(CoachProvider.CUSTOM.base)
        assertEquals(CoachProvider.OPENCODE, CoachProvider.DEFAULT)
        assertEquals(CoachProvider.OPENCODE, CoachProvider.of(null))
        assertEquals(CoachProvider.OPENCODE, CoachProvider.of("nope"))
        CoachProvider.entries.forEach { assertEquals(it, CoachProvider.of(it.id)) }
    }

    @Test fun testNoteAndChatGoToTheProvidersChatCompletions() {
        for (p in others) {
            val b = if (p == CoachProvider.CUSTOM) "https://llm.example.net/v1/" else null // trailing slash is trimmed
            val m = Coach.model(if (p == CoachProvider.CUSTOM) "my-model" else null, p)
            val t = Rec(body = okBody)
            assertTrue(p.name, CoachClient(t).testKey(m, key, provider = p, base = b) is CoachClient.Outcome.Ok)
            val n = Rec(body = note)
            assertTrue(p.name, CoachClient(n).dailyNote(m, key, "{}", provider = p, base = b) is CoachClient.Outcome.Ok)
            val c = Rec(lines = sse)
            assertEquals("Hi", (CoachClient(c).chat(m, key, "{}", emptyList(), "q", provider = p, base = b) {} as CoachClient.Outcome.Ok).value)
            (t.calls + n.calls + c.calls).forEach { assertEquals(p.name, base(p) + "/chat/completions", it.first) }
            (t.calls + n.calls + c.calls).forEach { assertEquals(m.id, JSONObject(it.third!!).getString("model")) }
        }
        // OpenCode keeps its plan URLs.
        val oc = Rec(body = okBody)
        CoachClient(oc).testKey(Coach.DEFAULT, key, CoachPlan.ZEN)
        assertEquals(CoachPlan.ZEN.chatUrl, oc.calls.single().first)
    }

    @Test fun customBaseUrlIsNormalisedAndRequired() {
        assertEquals("https://llm.example.net/v1", Coach.normalizeBase(" https://llm.example.net/v1/ "))
        assertEquals("https://llm.example.net/v1", Coach.normalizeBase("https://llm.example.net/v1/chat/completions"))
        assertEquals("https://llm.example.net/v1", Coach.normalizeBase("llm.example.net/v1"))
        assertEquals("http://192.168.1.20:8000/v1", Coach.normalizeBase("http://192.168.1.20:8000/v1/models"))
        assertNull(Coach.normalizeBase("")); assertNull(Coach.normalizeBase("ftp://x/v1")); assertNull(Coach.normalizeBase("https://a b/v1"))
        val r = Rec(body = okBody)
        val f = CoachClient(r).testKey(Coach.model("m", CoachProvider.CUSTOM), key, provider = CoachProvider.CUSTOM, base = null)
        assertTrue((f as CoachClient.Outcome.Failed).message.contains("base URL")); assertTrue(r.calls.isEmpty())
    }

    @Test fun no402PlanFallbackOutsideOpenCode() {
        for (p in others) {
            val r = Rec(code = 402, body = """{"error":{"message":"Insufficient credits"}}""")
            val o = CoachClient(r).testKey(Coach.model("m", p), key, provider = p, base = base(p))
            assertEquals(402, (o as CoachClient.Outcome.Failed).code); assertEquals(p.name, 1, r.calls.size)
        }
    }

    // ------------------------------------------------------------------------------------------------ headers

    @Test fun openCodeHeadersOnlyToOpenCodeAndOpenRouterAttribution() {
        for (p in CoachProvider.entries) {
            val h = Coach.headers(Coach.model(null, p), key, Coach.Target(session = "pulse-chat-abc", provider = p, base = base(p).takeIf { p == CoachProvider.CUSTOM }))
            assertEquals("Bearer $key", h["Authorization"]); assertEquals("Pulse/1.0.1 (Android)", h["User-Agent"])
            if (p == CoachProvider.OPENCODE) assertEquals("pulse-chat-abc", h["x-opencode-session"])
            else assertTrue(p.name, h.keys.none { it.contains("opencode", ignoreCase = true) })
            if (p == CoachProvider.OPENROUTER) { assertEquals("Pulse", h["X-Title"]); assertEquals(Coach.OPENROUTER_REFERER, h["HTTP-Referer"]) }
            else { assertNull(h["X-Title"]); assertNull(h["HTTP-Referer"]) }
        }
        // Through the client too, across stream + its non-streaming fallback.
        val r = Rec(code = 200, body = okBody, lines = listOf("data: {\"error\":{\"message\":\"x\"}}"))
        CoachClient(r).chat(Coach.model(null, CoachProvider.OPENROUTER), key, "{}", emptyList(), "q", session = "pulse-chat-1", provider = CoachProvider.OPENROUTER) {}
        assertEquals(2, r.calls.size)
        r.calls.forEach { assertNull(it.second["x-opencode-session"]); assertEquals("Pulse", it.second["X-Title"]) }
    }

    @Test fun openAiUsesMaxCompletionTokensAndDefaultTemperature() {
        val b = JSONObject(Coach.noteRequest(Coach.model(null, CoachProvider.OPENAI), key, "{}", t = Coach.Target(provider = CoachProvider.OPENAI)).body)
        assertEquals(400, b.getInt("max_completion_tokens")); assertFalse(b.has("max_tokens")); assertFalse(b.has("temperature"))
        val g = JSONObject(Coach.noteRequest(Coach.model(null, CoachProvider.GEMINI), key, "{}", t = Coach.Target(provider = CoachProvider.GEMINI)).body)
        assertEquals(400, g.getInt("max_tokens")); assertEquals(0.4, g.getDouble("temperature"), 1e-9)
        assertEquals("json_schema", g.getJSONObject("response_format").getString("type"))
    }

    // ------------------------------------------------------------------------------------------------ models

    @Test fun modelDefaultsPerProvider() {
        assertEquals("glm-5.3-flash", Coach.model(null, CoachProvider.OPENCODE).id)
        assertEquals("z-ai/glm-5.3-flash", Coach.model(null, CoachProvider.OPENROUTER).id)
        assertEquals("gpt-6-luna", Coach.model("", CoachProvider.OPENAI).id)
        assertEquals("gemini-3.8-flash", Coach.model(" ", CoachProvider.GEMINI).id)
        assertEquals("gpt-6-luna", Coach.model(null, CoachProvider.EXPLABS).id)
        assertEquals("deepseek/deepseek-v4.1-flash", Coach.model(null, CoachProvider.COMMANDCODE).id)
        assertEquals("", Coach.model(null, CoachProvider.CUSTOM).id)
        // Free ids fall back to the provider default; typed ids are kept as is.
        assertEquals("z-ai/glm-5.3-flash", Coach.model("meta-llama/llama-4:free", CoachProvider.OPENROUTER).id)
        assertEquals("openai/gpt-6.1-terra", Coach.model(" openai/gpt-6.1-terra ", CoachProvider.OPENROUTER).id)
        // Every non-custom provider suggests its default first, and the default is a real id.
        CoachProvider.entries.filter { it != CoachProvider.CUSTOM }.forEach { assertEquals(it.name, Coach.defaultModel(it), it.suggestions.first()); assertFalse(Coach.isFree(it.defaultModel)) }
        // Custom without a model never reaches the network.
        val r = Rec(body = okBody)
        val f = CoachClient(r).testKey(Coach.model(null, CoachProvider.CUSTOM), key, provider = CoachProvider.CUSTOM, base = "https://llm.example.net/v1")
        assertTrue((f as CoachClient.Outcome.Failed).message.contains("model id")); assertTrue(r.calls.isEmpty())
    }

    @Test fun testKeySaysProviderAndModel() {
        assertEquals("OK · OpenRouter · z-ai/glm-5.3-flash", (CoachClient(Rec(body = okBody)).testKey(Coach.model(null, CoachProvider.OPENROUTER), key, provider = CoachProvider.OPENROUTER) as CoachClient.Outcome.Ok).value)
        assertEquals("OK · Google AI Studio · gemini-3.8-flash", (CoachClient(Rec(body = """{"model":"gemini-3.8-flash","choices":[{"message":{"content":"OK"}}]}""")).testKey(Coach.model(null, CoachProvider.GEMINI), key, provider = CoachProvider.GEMINI) as CoachClient.Outcome.Ok).value)
        assertEquals("OK · Exp Labs · gpt-6-luna", (CoachClient(Rec(body = okBody)).testKey(Coach.model(null, CoachProvider.EXPLABS), "xpl_" + "a".repeat(40), provider = CoachProvider.EXPLABS) as CoachClient.Outcome.Ok).value)
        assertEquals("OK · Custom · my-model", (CoachClient(Rec(body = okBody)).testKey(Coach.model("my-model", CoachProvider.CUSTOM), key, provider = CoachProvider.CUSTOM, base = "https://llm.example.net/v1") as CoachClient.Outcome.Ok).value)
        assertEquals("OK · OpenCode Go · glm-5.3-flash", (CoachClient(Rec(body = okBody)).testKey(Coach.DEFAULT, key, CoachPlan.GO) as CoachClient.Outcome.Ok).value)
    }

    @Test fun modelsListIsFetchedFilteredAndOrdered() {
        val body = """{"data":[{"id":"openai/gpt-6.1-terra"},{"id":"z-ai/glm-5.3-flash"},{"id":"x/llama:free"},{"id":"openai/text-embedding-4"},
            {"id":"google/gemini-3.8-flash:batch"},{"id":"deepseek/deepseek-v4.1-flash"},{"id":"anthropic/claude-haiku-5.5"}]}"""
        val r = Rec(getBody = body)
        val o = CoachClient(r).models(key, CoachProvider.OPENROUTER)
        assertEquals(listOf("z-ai/glm-5.3-flash", "deepseek/deepseek-v4.1-flash", "anthropic/claude-haiku-5.5", "openai/gpt-6.1-terra"), (o as CoachClient.Outcome.Ok).value)
        val (url, h, b) = r.calls.single()
        assertEquals("https://openrouter.ai/api/v1/models", url); assertNull(b)
        assertEquals("Bearer $key", h["Authorization"]); assertNull(h["Content-Type"]); assertNull(h["x-opencode-session"])
        // Gemini prefixes "models/"; Command Code lists endpoints and Anthropic-only ones are dropped.
        assertEquals(listOf("gemini-3.8-flash", "gemini-3.5-flash-lite"), Coach.parseModels("""{"data":[{"id":"models/gemini-3.5-flash-lite"},{"id":"models/gemini-3.8-flash"},{"id":"models/gemini-embedding-2"}]}""", CoachProvider.GEMINI))
        assertEquals(listOf("deepseek/deepseek-v4.1-flash"), Coach.parseModels("""{"data":[{"id":"claude-sonnet-5-5","supported_endpoints":["/messages"]},{"id":"deepseek/deepseek-v4.1-flash","supported_endpoints":["/chat/completions","/responses"]}]}""", CoachProvider.COMMANDCODE))
        assertEquals(emptyList<String>(), Coach.parseModels("not json", CoachProvider.OPENAI))
        // URLs: OpenCode Go has a list, Zen doesn't; Custom uses its base.
        assertEquals(Coach.GO_MODELS_URL, Coach.modelsUrl(Coach.Target(CoachPlan.GO)))
        assertNull(Coach.modelsUrl(Coach.Target(CoachPlan.ZEN)))
        assertEquals("https://llm.example.net/v1/models", Coach.modelsUrl(Coach.Target(provider = CoachProvider.CUSTOM, base = "https://llm.example.net/v1/")))
        // A failed list is a friendly error, key scrubbed.
        val f = CoachClient(Rec(code = 401, echo = true)).models(key, CoachProvider.OPENAI)
        assertTrue((f as CoachClient.Outcome.Failed).message.startsWith("401 · OpenAI didn't accept this key")); assertFalse(f.message.contains(key))
    }

    @Test fun modelChipLabelsFitAndStayDistinct() {
        assertEquals(
            listOf("Gemini 3.8 Flash", "Gemini 4 Neon", "Gemini 4 Carbon", "Gemini 4 Hydrogen", "Gemini 4 Argon", "Gemini 3.5 Flash Lite", "Gemini Flash Latest"),
            com.deb.pulse.ui.screens.chipLabels(CoachProvider.GEMINI.suggestions)
        )
        assertEquals(listOf("GPT 6 Luna", "GPT 6.1 Terra", "GPT 6 Sol"), com.deb.pulse.ui.screens.chipLabels(CoachProvider.OPENAI.suggestions))
        assertEquals(listOf("GLM 5.3 Flash", "DeepSeek V4.1 Flash"), com.deb.pulse.ui.screens.chipLabels(CoachProvider.OPENCODE.suggestions))
        assertEquals("DeepSeek V4.1 Flash", com.deb.pulse.ui.screens.modelChipLabel("deepseek/deepseek-v4.1-flash"))
        CoachProvider.entries.forEach { p -> val l = com.deb.pulse.ui.screens.chipLabels(p.suggestions); assertEquals(l.size, l.toSet().size); l.forEach { assertTrue(it, it.length <= 22) } }
    }

    @Test fun geminiRankingPutsNewestVersionsFirstAndKeepsLargeCatalogs() {
        val largeOld = (1..80).map { """{"id":"models/aqa-variant-$it"}""" }
        val payload = """{"data":[${largeOld.joinToString(",")},
            {"id":"models/gemma-3-27b-it"},
            {"id":"models/gemini-1.5-pro"},
            {"id":"models/gemini-2.5-pro"},
            {"id":"models/gemini-4-carbon"},
            {"id":"models/gemini-4-neon"},
            {"id":"models/gemini-4.5-flash"},
            {"id":"models/gemini-5-pro"}
        ]}"""
        val parsed = Coach.parseModels(payload, CoachProvider.GEMINI)
        // Suggested Gemini 4 models sit first, then non-suggested models newest-first, with gemini-* before aqa/gemma.
        assertEquals("gemini-4-neon", parsed[0])
        assertEquals("gemini-4-carbon", parsed[1])
        assertEquals(listOf("gemini-5-pro", "gemini-4.5-flash", "gemini-2.5-pro", "gemini-1.5-pro"), parsed.subList(2, 6))
        assertTrue(parsed.indexOf("gemini-1.5-pro") < parsed.indexOf("aqa-variant-1"))
        assertTrue(parsed.indexOf("gemini-1.5-pro") < parsed.indexOf("gemma-3-27b-it"))
        assertTrue(parsed.size > 60)
    }

    @Test fun supportedGenerationMethodsFiltersToGenerateContent() {
        val body = """{"models":[
            {"name":"models/gemini-4-neon","supportedGenerationMethods":["generateContent","countTokens"]},
            {"name":"models/text-bison-001","supportedGenerationMethods":["generateText"]},
            {"name":"models/gemini-embedding-001","supportedGenerationMethods":["embedContent"]},
            {"name":"models/gemini-live-only","supportedGenerationMethods":["bidiGenerateContent"]}
        ]}"""
        assertEquals(listOf("gemini-4-neon"), Coach.parseModels(body, CoachProvider.GEMINI))
    }

    @Test fun modelsFollowsNextPageTokenUpToFivePages() {
        val pages = mapOf(
            "https://generativelanguage.googleapis.com/v1beta/openai/models" to
                """{"data":[{"id":"models/gemini-1.5-pro"}],"nextPageToken":"p 2"}""",
            "https://generativelanguage.googleapis.com/v1beta/openai/models?pageToken=p+2" to
                """{"data":[{"id":"models/gemini-4-neon"}],"next_page_token":"p3"}""",
            "https://generativelanguage.googleapis.com/v1beta/openai/models?pageToken=p3" to
                """{"data":[{"id":"models/gemini-4-carbon"}]}""",
        )
        val urls = mutableListOf<String>()
        val http = object : CoachHttp {
            override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int) = CoachHttp.Resp(500, null)
            override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean) = CoachHttp.Resp(500, null)
            override fun get(url: String, headers: Map<String, String>, timeoutMs: Int): CoachHttp.Resp {
                urls += url
                return CoachHttp.Resp(200, pages[url])
            }
        }
        val out = CoachClient(http).models(key, CoachProvider.GEMINI) as CoachClient.Outcome.Ok
        assertEquals(listOf("gemini-4-neon", "gemini-4-carbon", "gemini-1.5-pro"), out.value)
        assertEquals(3, urls.size)

        // Repeating token stops instead of looping forever.
        val looping = object : CoachHttp {
            var count = 0
            override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int) = CoachHttp.Resp(500, null)
            override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean) = CoachHttp.Resp(500, null)
            override fun get(url: String, headers: Map<String, String>, timeoutMs: Int): CoachHttp.Resp {
                count++
                return CoachHttp.Resp(200, """{"data":[{"id":"models/gemini-4-neon"}],"nextPageToken":"same"}""")
            }
        }
        val loopOut = CoachClient(looping).models(key, CoachProvider.GEMINI) as CoachClient.Outcome.Ok
        assertEquals(listOf("gemini-4-neon"), loopOut.value)
        assertEquals(2, looping.count)
    }

    @Test fun modelCatalogPolicyRespectsTtlRetryCooldownAndForce() {
        val now = 1_000_000_000L
        val ttl = ModelCatalogPolicy.TTL_MS
        val retry = ModelCatalogPolicy.RETRY_MS

        // No key or no models URL -> never refresh even with force.
        assertFalse(ModelCatalogPolicy.shouldRefresh(hasKey = false, hasModelsUrl = true, cachedCount = 0, fetchedAtMs = 0L, lastAttemptMs = 0L, nowMs = now, force = true))
        assertFalse(ModelCatalogPolicy.shouldRefresh(hasKey = true, hasModelsUrl = false, cachedCount = 0, fetchedAtMs = 0L, lastAttemptMs = 0L, nowMs = now, force = true))

        // Empty cache or unknown fetchedAt -> refresh unless within retry cooldown.
        assertTrue(ModelCatalogPolicy.shouldRefresh(hasKey = true, hasModelsUrl = true, cachedCount = 0, fetchedAtMs = 0L, lastAttemptMs = 0L, nowMs = now))
        assertTrue(ModelCatalogPolicy.shouldRefresh(hasKey = true, hasModelsUrl = true, cachedCount = 5, fetchedAtMs = 0L, lastAttemptMs = 0L, nowMs = now))

        // Fresh cache (< TTL) -> do not refresh unless forced.
        assertFalse(ModelCatalogPolicy.shouldRefresh(hasKey = true, hasModelsUrl = true, cachedCount = 5, fetchedAtMs = now - ttl + 1L, lastAttemptMs = 0L, nowMs = now))
        assertTrue(ModelCatalogPolicy.shouldRefresh(hasKey = true, hasModelsUrl = true, cachedCount = 5, fetchedAtMs = now - ttl + 1L, lastAttemptMs = 0L, nowMs = now, force = true))

        // Stale cache (>= TTL) -> refresh.
        assertTrue(ModelCatalogPolicy.shouldRefresh(hasKey = true, hasModelsUrl = true, cachedCount = 5, fetchedAtMs = now - ttl, lastAttemptMs = 0L, nowMs = now))

        // Recent attempt within retry cooldown -> skip unless forced.
        assertFalse(ModelCatalogPolicy.shouldRefresh(hasKey = true, hasModelsUrl = true, cachedCount = 0, fetchedAtMs = 0L, lastAttemptMs = now - retry + 1L, nowMs = now))
        assertTrue(ModelCatalogPolicy.shouldRefresh(hasKey = true, hasModelsUrl = true, cachedCount = 0, fetchedAtMs = 0L, lastAttemptMs = now - retry + 1L, nowMs = now, force = true))

        // Past retry cooldown -> allowed again.
        assertTrue(ModelCatalogPolicy.shouldRefresh(hasKey = true, hasModelsUrl = true, cachedCount = 0, fetchedAtMs = 0L, lastAttemptMs = now - retry, nowMs = now))
    }

    // ------------------------------------------------------------------------------------------------ migration

    @Test fun migratesTheSingleOpenCodeKeyModelAndPlan() {
        val prefs = MapKv(mutableMapOf("model" to "deepseek-v4.1-flash", "custom" to "", "plan" to "zen", "on" to "true"))
        val vault = MapKv(mutableMapOf("ct" to "CIPHER==", "iv" to "IV=="))
        CoachStore.migrate(prefs, vault)
        assertEquals(mapOf("ct_opencode" to "CIPHER==", "iv_opencode" to "IV=="), vault.m) // moved as is, never decrypted
        assertEquals("deepseek-v4.1-flash", prefs.get("model_opencode"))
        assertEquals("opencode", prefs.get("provider")); assertEquals("zen", prefs.get("plan")); assertEquals("2", prefs.get("schema"))
        assertEquals(CoachProvider.OPENCODE, CoachProvider.of(prefs.get("provider"))); assertEquals(CoachPlan.ZEN, CoachPlan.of(prefs.get("plan")))
        // Idempotent: a second run (or a later key change) is left alone.
        vault.put("ct_opencode", "NEW"); CoachStore.migrate(prefs, vault); assertEquals("NEW", vault.get("ct_opencode"))
        // A custom OpenCode id becomes the OpenCode model; a 0.7.0 install with no plan stays on Go.
        val p2 = MapKv(mutableMapOf("model" to "custom", "custom" to " kimi-k2.6 ")); val v2 = MapKv()
        CoachStore.migrate(p2, v2)
        assertEquals("kimi-k2.6", p2.get("model_opencode")); assertTrue(v2.m.isEmpty()); assertEquals(CoachPlan.GO, CoachPlan.of(p2.get("plan")))
        // Fresh install: only the provider and schema are written.
        val p3 = MapKv(); CoachStore.migrate(p3, MapKv())
        assertEquals(mapOf("provider" to "opencode", "schema" to "2"), p3.m)
        // Keys are stored per provider, so switching keeps each one.
        assertEquals(CoachProvider.entries.size, CoachProvider.entries.map { CoachStore.ct(it) }.toSet().size)
    }

    // ------------------------------------------------------------------------------------------------ errors

    @Test fun friendlyErrorsPerProvider() {
        for (p in others) for (c in listOf(401, 402, 403, 429)) {
            val t = Coach.errorText(c, null, "m", provider = p)
            assertTrue("$p $c: $t", t.startsWith("$c · "))
            assertFalse("$p $c", t.contains("OpenCode"))
            assertFalse("$p $c", Coach.chatFailure(c, t).contains("try again"))
        }
        assertTrue(Coach.errorText(401, null, provider = CoachProvider.OPENROUTER).contains("OpenRouter didn't accept this key"))
        assertTrue(Coach.errorText(402, null, provider = CoachProvider.OPENROUTER).contains("openrouter.ai/settings/credits"))
        assertTrue(Coach.errorText(401, null, provider = CoachProvider.EXPLABS).contains("xpl_"))
        // Command Code: the Go plan has no API access → say so on 401 and 403.
        listOf(401, 403).forEach { c ->
            val t = Coach.errorText(c, """{"error":{"code":"upgrade_required","message":"upgrade_required"}}""", provider = CoachProvider.COMMANDCODE)
            assertEquals("$c · " + Coach.MSG_CC_PLAN, t); assertTrue(t.contains("Pro plan")); assertTrue(t.contains("Go plan has no API access"))
        }
        assertEquals("429 · Your OpenAI quota is used up. Add credit at platform.openai.com → Billing.",
            Coach.errorText(429, """{"error":{"message":"You exceeded your current quota","type":"insufficient_quota"}}""", provider = CoachProvider.OPENAI))
        assertTrue(Coach.errorText(429, null, headers = mapOf("retry-after" to "120"), provider = CoachProvider.OPENAI).endsWith("It resets in 2 min."))
        assertTrue(Coach.errorText(429, """[{"error":{"code":429,"message":"Resource exhausted"}}]""", provider = CoachProvider.GEMINI).contains("Google AI Studio rate limit"))
        assertTrue(Coach.errorText(404, null, provider = CoachProvider.CUSTOM).contains("base URL"))
        assertEquals("500 · upstream down", Coach.errorText(500, """{"error":{"message":"upstream down"}}""", provider = CoachProvider.OPENAI))
        // OpenCode's own messages are unchanged.
        assertEquals("402 · " + Coach.MSG_402, Coach.errorText(402, null))
    }

    @Test fun noKeyLeaksForAnyProvider() {
        val keys = mapOf(
            CoachProvider.OPENROUTER to "sk-or-v1-" + "ab12".repeat(16), CoachProvider.OPENAI to "sk-proj-" + "Zx9".repeat(15),
            CoachProvider.GEMINI to "AIzaSyD" + "q7W".repeat(10), CoachProvider.EXPLABS to "xpl_" + "0f".repeat(20),
            CoachProvider.COMMANDCODE to "cc_live_" + "k3y".repeat(10), CoachProvider.CUSTOM to "custom-" + "s3cr3t".repeat(5),
        )
        for ((p, k) in keys) for (code in listOf(401, 402, 403, 429, 500)) {
            val logs = mutableListOf<String>()
            val cl = CoachClient(Rec(code = code, echo = true)) { logs += it }
            val m = Coach.model("m", p); val b = base(p)
            val outs = listOf(cl.testKey(m, k, provider = p, base = b), cl.dailyNote(m, k, "{}", provider = p, base = b),
                cl.chat(m, k, "{}", emptyList(), "q", provider = p, base = b) {}, cl.models(k, p, base = b))
            outs.forEach { o -> o as CoachClient.Outcome.Failed; assertFalse("$p $code ${o.message}", o.message.contains(k)); assertFalse(o.message.contains(k.takeLast(12))) }
            logs.forEach { assertFalse("$p $it", it.contains(k)); assertFalse(it.contains(k.takeLast(12))) }
        }
        // The redactor also catches keys it wasn't told about.
        assertEquals("xpl_••••", Redact.scrub("xpl_" + "0f".repeat(20), null))
        assertEquals("AIza••••", Redact.scrub("AIzaSyD" + "q7W".repeat(10), null))
        assertEquals("GET https://x/v1/models?key=••••", Redact.scrub("GET https://x/v1/models?key=abcdef123456", null))
        assertEquals("•••• 7e8f", Redact.mask("sk-or-v1-0a1b2c3d4e5f60718293a4b5c6d7e8f"))
    }

    @Test fun liveModelsAreExcludedFromChatCatalogAndExplain400BidiError() {
        val body = """{"data":[
            {"id":"models/gemini-3.8-live"},
            {"id":"models/gemini-2.5-flash-live-001"},
            {"id":"models/aqa"},
            {"id":"models/gemini-4-neon"},
            {"id":"models/gemini-4-carbon"},
            {"id":"models/gemini-3.8-flash"}
        ]}"""
        assertEquals(listOf("gemini-3.8-flash", "gemini-4-neon", "gemini-4-carbon"), Coach.parseModels(body, CoachProvider.GEMINI))
        assertFalse(Coach.isChatModel("gemini-3.8-live"))
        assertFalse(Coach.isChatModel("gemini-2.5-flash-live-001"))
        assertFalse(Coach.isChatModel("aqa"))
        assertTrue(Coach.isChatModel("gemini-4-neon"))

        val err = Coach.errorText(
            400,
            """{"error":{"message":"models/gemini-3.8-live only supports real-time bidirectional streaming via WebSocket (bidiGenerateContent)."}}""",
            provider = CoachProvider.GEMINI,
        )
        assertTrue(err, err.startsWith("400 · ") && err.contains("Live (voice/WebSocket) model"))
    }

    @Test fun busy503RetriesOnceThenFallsBackToGemini38Flash() {
        val geminiKey = "AIzaSyTestBusyFallback1234567890"
        val neon = Coach.model("gemini-4-neon", CoachProvider.GEMINI)
        val noteJson = """{"today":"Recovery is 62 % thanks to an HRV of 58 ms above your 52 ms baseline. Aim for 10-13.","strain_target":"10-13","bedtime":"22:45","meanings":{}}"""

        class BusyHttp(private val mode: String, private val outcomes: MutableList<Pair<Int, String>>) : CoachHttp {
            val modelsCalled = mutableListOf<String>()
            var pauses = 0
            override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): CoachHttp.Resp {
                val m = JSONObject(body).getString("model")
                modelsCalled += m
                val (code, payload) = outcomes.removeAt(0)
                return CoachHttp.Resp(code, payload)
            }
            override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean): CoachHttp.Resp {
                val m = JSONObject(body).getString("model")
                modelsCalled += m
                val (code, payload) = outcomes.removeAt(0)
                if (code !in 200..299) return CoachHttp.Resp(code, payload)
                onLine("""data: {"choices":[{"delta":{"content":"$payload"}}]}""")
                onLine("data: [DONE]")
                return CoachHttp.Resp(200, null)
            }
        }

        // 1) Busy once on gemini-4-neon -> retries once on gemini-4-neon and succeeds without fallback.
        val retryHttp = BusyHttp("test", mutableListOf(
            503 to """{"error":{"message":"Service unavailable"}}""",
            200 to okBody,
        ))
        val retryClient = CoachClient(retryHttp, pause = { retryHttp.pauses++ })
        val retryOut = retryClient.testKey(neon, geminiKey, provider = CoachProvider.GEMINI) as CoachClient.Outcome.Ok
        assertEquals(listOf("gemini-4-neon", "gemini-4-neon"), retryHttp.modelsCalled)
        assertEquals(1, retryHttp.pauses)
        assertEquals("OK · Google AI Studio · gemini-4-neon", retryOut.value)

        // 2) Busy twice on gemini-4-neon -> falls back to gemini-3.8-flash for testKey, dailyNote, and chat.
        val testHttp = BusyHttp("test", mutableListOf(503 to "", 503 to "", 200 to okBody))
        val testOut = CoachClient(testHttp, pause = { testHttp.pauses++ }).testKey(neon, geminiKey, provider = CoachProvider.GEMINI) as CoachClient.Outcome.Ok
        assertEquals(listOf("gemini-4-neon", "gemini-4-neon", "gemini-3.8-flash"), testHttp.modelsCalled)
        assertEquals("gemini-3.8-flash", testOut.model)
        assertTrue(testOut.value.contains("(busy fallback)"))

        val noteOk = JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("content", noteJson)))).toString()
        val noteHttp = BusyHttp("note", mutableListOf(503 to "", 503 to "", 200 to noteOk))
        val noteOut = CoachClient(noteHttp, pause = { noteHttp.pauses++ }).dailyNote(neon, geminiKey, "{}", provider = CoachProvider.GEMINI) as CoachClient.Outcome.Ok
        assertEquals(listOf("gemini-4-neon", "gemini-4-neon", "gemini-3.8-flash"), noteHttp.modelsCalled)
        assertEquals("gemini-3.8-flash", noteOut.model)

        val chatHttp = BusyHttp("chat", mutableListOf(503 to "", 503 to "", 200 to "Ready"))
        val chatOut = CoachClient(chatHttp, pause = { chatHttp.pauses++ }).chat(neon, geminiKey, "{}", emptyList(), "q", provider = CoachProvider.GEMINI) {} as CoachClient.Outcome.Ok
        assertEquals(listOf("gemini-4-neon", "gemini-4-neon", "gemini-3.8-flash"), chatHttp.modelsCalled)
        assertEquals("Ready", chatOut.value)
        assertEquals("gemini-3.8-flash", chatOut.model)

        // 3) gemini-3.8-flash itself is busy -> retries once, falls back through 3.5-flash-lite -> flash-latest.
        val flash = Coach.model("gemini-3.8-flash", CoachProvider.GEMINI)
        val liteOkHttp = BusyHttp("flash-lite", mutableListOf(503 to "", 503 to "", 200 to "Ready on lite"))
        val liteOkOut = CoachClient(liteOkHttp, pause = { liteOkHttp.pauses++ }).chat(flash, geminiKey, "{}", emptyList(), "q", provider = CoachProvider.GEMINI) {} as CoachClient.Outcome.Ok
        assertEquals(listOf("gemini-3.8-flash", "gemini-3.8-flash", "gemini-3.5-flash-lite"), liteOkHttp.modelsCalled)
        assertEquals(1, liteOkHttp.pauses)
        assertEquals("Ready on lite", liteOkOut.value)
        assertEquals("gemini-3.5-flash-lite", liteOkOut.model)

        // 4) All models in the fallback chain are busy -> stops without looping and returns friendly 503.
        val allBusyHttp = BusyHttp("all-busy", mutableListOf(503 to "", 503 to "", 503 to "", 503 to ""))
        val allBusyOut = CoachClient(allBusyHttp, pause = { allBusyHttp.pauses++ }).chat(flash, geminiKey, "{}", emptyList(), "q", provider = CoachProvider.GEMINI) {} as CoachClient.Outcome.Failed
        assertEquals(listOf("gemini-3.8-flash", "gemini-3.8-flash", "gemini-3.5-flash-lite", "gemini-flash-latest"), allBusyHttp.modelsCalled)
        assertEquals(1, allBusyHttp.pauses)
        assertEquals(503, allBusyOut.code)
        assertTrue(allBusyOut.message.contains("temporarily busy"))
        assertFalse(allBusyOut.message.contains("switch to Gemini 3.8 Flash"))
    }
}
