package com.deb.pulse.coach

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** v0.9 meal-vision: multimodal requests per provider and wire format, meal parsing, refusals, cap, capability + probe. */
class VisionTest {
    private val key = "sk-or-v1-0a1b2c3d4e5f60718293a4b5c6d7e8f9"
    private val jpeg = VisionImage("image/jpeg", byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 4, 0xFF.toByte(), 0xD9.toByte()))
    private val b64 = java.util.Base64.getEncoder().encodeToString(jpeg.bytes)

    private val mealJson = """{"items":[{"name":"Masala dosa","portion_text":"1 large","grams":180,"kcal":390,"protein_g":8,"carbs_g":52,"fat_g":16,"fiber_g":4,"sugar_g":3,"sodium_mg":620,"confidence":0.7},{"name":"Coconut chutney","portion_text":"3 tbsp","grams":45,"kcal":110,"protein_g":1.5,"carbs_g":4,"fat_g":10,"fiber_g":null,"sugar_g":null,"sodium_mg":null,"confidence":0.5}],"total":{"kcal":500,"protein_g":9.5,"carbs_g":56,"fat_g":26},"overall_confidence":0.62,"notes":"Oil in the dosa is a guess."}"""

    private fun chat(content: String) = JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("role", "assistant").put("content", content)))).toString()
    private fun anth(content: String) = JSONObject().put("content", org.json.JSONArray().put(JSONObject().put("type", "text").put("text", content))).toString()

    private class MapKv(val m: MutableMap<String, String> = mutableMapOf()) : CoachKv {
        override fun get(k: String) = m[k]
        override fun put(k: String, v: String?) { if (v == null) m.remove(k) else m[k] = v }
    }

    /** Replies from [responses] in order (the last one repeats); records url/headers/body/timeout. */
    private class Rec(vararg val responses: CoachHttp.Resp) : CoachHttp {
        data class Call(val url: String, val headers: Map<String, String>, val body: String, val timeout: Int)
        val calls = mutableListOf<Call>()
        override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): CoachHttp.Resp {
            calls += Call(url, headers, body, timeoutMs); return responses[minOf(calls.size - 1, responses.size - 1)]
        }
        override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean) = CoachHttp.Resp(-1, null)
    }

    private fun base(p: CoachProvider) = if (p == CoachProvider.CUSTOM) "https://llm.example.net/v1" else null
    private fun target(p: CoachProvider) = Coach.Target(provider = p, base = base(p))

    // ------------------------------------------------------------------------------------------------ requests

    @Test fun openAiFormatRequestPerProvider() {
        for (p in CoachProvider.entries) {
            val m = Coach.model(if (p == CoachProvider.CUSTOM) "my-vision-model" else null, p)
            val r = Vision.mealRequest(m, key, listOf(jpeg, jpeg), "dinner, extra ghee", t = target(p))
            val b = JSONObject(r.body)
            val expectedUrl = when (p) {
                CoachProvider.OPENCODE -> CoachPlan.GO.chatUrl
                CoachProvider.CUSTOM -> "https://llm.example.net/v1/chat/completions"
                else -> p.base + "/chat/completions"
            }
            assertEquals(p.name, expectedUrl, r.url)
            assertEquals(p.name, "Bearer $key", r.headers["Authorization"])
            assertEquals(p.name, Coach.defaultModel(p).ifEmpty { "my-vision-model" }, b.getString("model"))
            val msgs = b.getJSONArray("messages")
            assertEquals("system", msgs.getJSONObject(0).getString("role"))
            assertTrue(msgs.getJSONObject(0).getString("content").contains("not medical"))
            val content = msgs.getJSONObject(1).getJSONArray("content")
            assertEquals(3, content.length())
            assertEquals("text", content.getJSONObject(0).getString("type"))            // text first
            assertTrue(content.getJSONObject(0).getString("text").contains("2 photos"))
            assertTrue(content.getJSONObject(0).getString("text").contains("extra ghee"))
            for (i in 1..2) {
                val part = content.getJSONObject(i)
                assertEquals("image_url", part.getString("type"))
                assertEquals("data:image/jpeg;base64,$b64", part.getJSONObject("image_url").getString("url"))
            }
            val rf = b.getJSONObject("response_format")
            assertEquals("json_schema", rf.getString("type"))
            assertEquals("pulse_meal_estimate", rf.getJSONObject("json_schema").getString("name"))
            assertTrue(rf.getJSONObject("json_schema").getBoolean("strict"))
            val schema = rf.getJSONObject("json_schema").getJSONObject("schema")
            assertEquals(listOf("items", "total", "overall_confidence", "notes"), (0 until schema.getJSONArray("required").length()).map { schema.getJSONArray("required").getString(it) })
            assertFalse(b.has("stream"))
            if (p == CoachProvider.OPENAI) { assertTrue(b.has("max_completion_tokens")); assertFalse(b.has("temperature")); assertFalse(b.has("max_tokens")) }
            else { assertEquals(Vision.MAX_TOKENS, b.getInt("max_tokens")); assertTrue(b.has("temperature")) }
            if (p == CoachProvider.OPENROUTER) assertEquals(Coach.OPENROUTER_REFERER, r.headers["HTTP-Referer"])
        }
    }

    @Test fun strictSchemaRequiresEveryPropertyAndForbidsExtras() {
        val s = Vision.mealSchema()
        fun check(o: JSONObject) {
            if (o.optString("type") == "object") {
                assertFalse(o.getBoolean("additionalProperties"))
                val props = o.getJSONObject("properties").keys().asSequence().toSet()
                val req = (0 until o.getJSONArray("required").length()).map { o.getJSONArray("required").getString(it) }.toSet()
                assertEquals(props, req)
                props.forEach { check(o.getJSONObject("properties").getJSONObject(it)) }
            }
            o.optJSONObject("items")?.let(::check)
        }
        check(s)
    }

    @Test fun jsonModeOneAndZero() {
        val m = Coach.model(null, CoachProvider.OPENROUTER)
        val t = target(CoachProvider.OPENROUTER)
        assertEquals("json_object", JSONObject(Vision.mealRequest(m, key, listOf(jpeg), jsonMode = 1, t = t).body).getJSONObject("response_format").getString("type"))
        assertFalse(JSONObject(Vision.mealRequest(m, key, listOf(jpeg), jsonMode = 0, t = t).body).has("response_format"))
    }

    @Test fun anthropicFormatUsesImageBlocksAndSchemaInSystem() {
        val m = CoachModel("claude-like-vision", "x", WireFormat.ANTHROPIC, null, null)
        val r = Vision.mealRequest(m, key, listOf(jpeg), jsonMode = 1, t = Coach.Target(plan = CoachPlan.ZEN))
        assertEquals(CoachPlan.ZEN.anthropicUrl, r.url)
        assertEquals(key, r.headers["x-api-key"])
        assertEquals("2023-06-01", r.headers["anthropic-version"])
        val b = JSONObject(r.body)
        assertFalse(b.has("response_format"))
        assertTrue(b.getString("system").contains("pulse_meal_estimate").not()) // schema itself, not the OpenAI name
        assertTrue(b.getString("system").contains("\"overall_confidence\""))
        val content = b.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
        val img = content.getJSONObject(0)
        assertEquals("image", img.getString("type"))
        val src = img.getJSONObject("source")
        assertEquals("base64", src.getString("type")); assertEquals("image/jpeg", src.getString("media_type")); assertEquals(b64, src.getString("data"))
        assertEquals("text", content.getJSONObject(1).getString("type"))
    }

    @Test fun plainCoachRequestIgnoresPartsAndOldBehaviourIsUnchanged() {
        val m = Coach.DEFAULT
        val withParts = Coach.request(m, key, "s", listOf(Coach.Msg("user", "hi", listOf(MsgPart.Text("hi"), jpeg.part()))), 10, stream = false)
        val without = Coach.request(m, key, "s", listOf(Coach.Msg("user", "hi")), 10, stream = false)
        assertEquals(without.body, withParts.body)
        assertEquals("hi", JSONObject(without.body).getJSONArray("messages").getJSONObject(1).getString("content"))
    }

    // ------------------------------------------------------------------------------------------------ client

    @Test fun estimateStepsDownResponseFormatAndUses60sTimeout() {
        val bad = CoachHttp.Resp(400, """{"error":{"message":"Invalid response_format: json_schema not supported"}}""")
        val http = Rec(bad, bad, CoachHttp.Resp(200, chat(mealJson)))
        val out = VisionClient(http).estimate(Coach.model(null, CoachProvider.GEMINI), key, listOf(jpeg), provider = CoachProvider.GEMINI)
        assertTrue(out.toString(), out is CoachClient.Outcome.Ok)
        assertEquals(3, http.calls.size)
        assertEquals("json_schema", JSONObject(http.calls[0].body).getJSONObject("response_format").getString("type"))
        assertEquals("json_object", JSONObject(http.calls[1].body).getJSONObject("response_format").getString("type"))
        assertFalse(JSONObject(http.calls[2].body).has("response_format"))
        http.calls.forEach { assertEquals(60_000, it.timeout) }
        val e = (out as CoachClient.Outcome.Ok).value
        assertEquals(2, e.items.size); assertEquals(500.0, e.total.kcal!!, 0.001)
    }

    @Test fun imageUnsupportedFailsWithoutStepDownAndCachesNo() {
        val kv = MapKv()
        val http = Rec(CoachHttp.Resp(400, """{"error":{"message":"This model does not support image input"}}"""))
        val out = VisionClient(http, kv = kv).estimate(CoachModel("mystery-1", "x", WireFormat.OPENAI_CHAT, null, null), key, listOf(jpeg), provider = CoachProvider.OPENROUTER)
        assertEquals(1, http.calls.size)
        assertEquals(Vision.MSG_NO_VISION, (out as CoachClient.Outcome.Failed).message)
        assertEquals(false, Vision.cachedProbe(kv, CoachProvider.OPENROUTER, "mystery-1"))
        // Next time it's refused before any call.
        val http2 = Rec(CoachHttp.Resp(200, chat(mealJson)))
        assertTrue(VisionClient(http2, kv = kv).estimate(CoachModel("mystery-1", "x", WireFormat.OPENAI_CHAT, null, null), key, listOf(jpeg), provider = CoachProvider.OPENROUTER) is CoachClient.Outcome.Failed)
        assertEquals(0, http2.calls.size)
        assertTrue(Vision.isImageUnsupported(404, """{"error":{"message":"No endpoints found that support image input"}}"""))
    }

    @Test fun blindReplyIsReportedAsNoVision() {
        val http = Rec(CoachHttp.Resp(200, chat("""{"items":[],"total":{"kcal":null,"protein_g":null,"carbs_g":null,"fat_g":null},"overall_confidence":null,"notes":"I can't see any image in your message."}""")))
        val out = VisionClient(http).estimate(Coach.model(null, CoachProvider.OPENAI), key, listOf(jpeg), provider = CoachProvider.OPENAI)
        assertEquals(Vision.MSG_NO_VISION, (out as CoachClient.Outcome.Failed).message)
    }

    @Test fun anthropicEstimateStartsInJsonModeOne() {
        val http = Rec(CoachHttp.Resp(200, anth("Here you go:\n```json\n$mealJson\n```")))
        val m = Coach.model("vision-claude", WireFormat.ANTHROPIC)
        val out = VisionClient(http).estimate(m, key, listOf(jpeg))
        assertTrue(out is CoachClient.Outcome.Ok)
        assertTrue(http.calls[0].url.endsWith("/anthropic/v1/messages"))
        assertTrue(JSONObject(http.calls[0].body).getString("system").contains("JSON schema"))
    }

    @Test fun openCode402FallsBackToTheOtherPlanOnce() {
        val http = Rec(CoachHttp.Resp(402, """{"error":{"message":"no balance"}}"""), CoachHttp.Resp(200, chat(mealJson)))
        val out = VisionClient(http).estimate(Coach.DEFAULT, key, listOf(jpeg), plan = CoachPlan.GO)
        assertTrue(out is CoachClient.Outcome.Ok)
        out as CoachClient.Outcome.Ok
        assertEquals(CoachPlan.ZEN, out.plan); assertTrue(out.switched)
        assertEquals(CoachPlan.ZEN.chatUrl, http.calls[1].url)
    }

    @Test fun logsNeverCarryKeyOrPhoto() {
        val lines = mutableListOf<String>()
        val http = Rec(CoachHttp.Resp(401, """{"error":{"message":"bad key $key"}}"""))
        val out = VisionClient(http, log = { lines += it }).estimate(Coach.model(null, CoachProvider.OPENROUTER), key, listOf(jpeg), provider = CoachProvider.OPENROUTER)
        assertFalse((out as CoachClient.Outcome.Failed).message.contains(key))
        assertTrue(lines.isNotEmpty())
        lines.forEach { assertFalse(it, it.contains(key)); assertFalse(it, it.contains(b64)); assertFalse(it.contains("base64")) }
    }

    // ------------------------------------------------------------------------------------------------ refusals + cap

    @Test fun freeModelsAreRefusedBeforeAnyCall() {
        for (id in listOf("z-ai/glm-5.3-flash:free", "glm-5.3-flash-free", "big-pickle")) {
            val http = Rec(CoachHttp.Resp(200, chat(mealJson)))
            val out = VisionClient(http).estimate(CoachModel(id, id, WireFormat.OPENAI_CHAT, null, null), key, listOf(jpeg), provider = CoachProvider.OPENROUTER)
            assertEquals(id, Vision.MSG_FREE, (out as CoachClient.Outcome.Failed).message)
            assertEquals(0, http.calls.size)
            assertEquals(Vision.Support.NO, Vision.support(CoachProvider.OPENROUTER, id, MapKv()))
            assertNull(Vision.modelFor(id, CoachProvider.OPENROUTER))
            assertEquals(VisionClient.Probe.NO_VISION, VisionClient(http).probe(CoachModel(id, id, WireFormat.OPENAI_CHAT, null, null), key, provider = CoachProvider.OPENROUTER).result)
            assertEquals(0, http.calls.size)
        }
        try { Vision.mealRequest(CoachModel("x:free", "x", WireFormat.OPENAI_CHAT, null, null), key, listOf(jpeg)); fail() } catch (_: IllegalArgumentException) {}
        assertEquals("z-ai/glm-5.3-flash", Vision.modelFor("z-ai/glm-5.3-flash", CoachProvider.OPENROUTER)?.id)
    }

    @Test fun capIsThreePhotos() {
        val m = Coach.DEFAULT
        val http = Rec(CoachHttp.Resp(200, chat(mealJson)))
        val four = VisionClient(http).estimate(m, key, List(4) { jpeg })
        assertEquals(Vision.MSG_CAP, (four as CoachClient.Outcome.Failed).message)
        val none = VisionClient(http).estimate(m, key, emptyList())
        assertEquals(Vision.MSG_NONE, (none as CoachClient.Outcome.Failed).message)
        assertEquals(0, http.calls.size)
        try { Vision.mealRequest(m, key, List(4) { jpeg }); fail() } catch (_: IllegalArgumentException) {}
        val three = VisionClient(http).estimate(m, key, List(3) { jpeg })
        assertTrue(three is CoachClient.Outcome.Ok)
        assertEquals(4, JSONObject(http.calls.single().body).getJSONArray("messages").getJSONObject(1).getJSONArray("content").length())
        val huge = VisionImage("image/jpeg", ByteArray(Vision.MAX_IMAGE_BYTES + 1))
        assertEquals(Vision.MSG_TOO_BIG, (VisionClient(http).estimate(m, key, listOf(huge)) as CoachClient.Outcome.Failed).message)
    }

    // ------------------------------------------------------------------------------------------------ parsing

    @Test fun parsesCleanReplyAndSumsItems() {
        val e = Vision.parseMeal(mealJson, "glm-5.3-flash")!!
        assertEquals(listOf("Masala dosa", "Coconut chutney"), e.items.map { it.name })
        assertEquals("1 large", e.items[0].portion)
        assertEquals(500.0, e.total.kcal!!, 0.0); assertEquals(26.0, e.total.fatG!!, 0.0); assertEquals(9.5, e.total.proteinG!!, 0.0)
        assertEquals(4.0, e.total.fiberG!!, 0.0)              // only the item that had it
        assertNull(e.items[1].fiberG)
        assertEquals(0.62, e.overallConfidence!!, 1e-9)
        assertEquals("medium", Vision.confidenceWord(e.overallConfidence))
        assertFalse(e.partial); assertEquals("glm-5.3-flash", e.model)
    }

    @Test fun parsesFencedProseAndThinking() {
        assertNotNull(Vision.parseMeal("```json\n$mealJson\n```"))
        assertNotNull(Vision.parseMeal("Sure! Here's the estimate:\n$mealJson\nLet me know if you want changes."))
        assertNotNull(Vision.parseMeal("<think>Looks like a dosa {maybe}</think>\n$mealJson"))
        assertNotNull(Vision.parseMeal("```\n$mealJson"))    // fence never closed
    }

    @Test fun repairsTruncatedReply() {
        val cut = mealJson.substring(0, mealJson.indexOf("\"Coconut chutney\"") + 30)   // stops inside item 2
        val e = Vision.parseMeal(cut)!!
        assertTrue(e.partial)
        assertTrue(e.items.isNotEmpty())
        assertEquals("Masala dosa", e.items[0].name)
        assertEquals(390.0, e.items[0].kcal!!, 0.0)
        val mid = mealJson.substring(0, mealJson.indexOf("\"protein_g\":8") + 12)        // inside item 1
        val e2 = Vision.parseMeal(mid)!!
        assertEquals("Masala dosa", e2.items.single().name); assertTrue(e2.partial)
    }

    @Test fun tolerantKeysStringsAndRanges() {
        val odd = """{"foods":[{"food":"Chicken biryani","portion":"1 plate","weight_g":"350 g","calories":"~620 kcal","protein":"28g","carbohydrates":"75","fat":-3,"confidence":"85%"},{"name":"  ","kcal":10},{"name":"Raita","kcal":99999,"confidence":"high"}],"notes":null}"""
        val e = Vision.parseMeal(odd)!!
        assertEquals(2, e.items.size)                            // blank name dropped
        val b = e.items[0]
        assertEquals(350.0, b.grams!!, 0.0); assertEquals(620.0, b.kcal!!, 0.0); assertEquals(28.0, b.proteinG!!, 0.0); assertEquals(75.0, b.carbsG!!, 0.0)
        assertNull(b.fatG)                                       // negative
        assertEquals(0.85, b.confidence!!, 1e-9)
        assertNull(e.items[1].kcal)                              // absurd
        assertEquals(0.85, e.items[1].confidence!!, 1e-9)
        assertEquals(620.0, e.total.kcal!!, 0.0)
        assertEquals(0.85, e.overallConfidence!!, 1e-9)          // mean of items when overall missing
        // A bare list of items.
        assertEquals(1, Vision.parseMeal("""[{"name":"Apple","kcal":95}]""")!!.items.size)
    }

    @Test fun modelTotalUsedOnlyWhenItemsLackIt() {
        val e = Vision.parseMeal("""{"items":[{"name":"Thali","kcal":null}],"total":{"kcal":850,"protein_g":30,"carbs_g":110,"fat_g":32},"overall_confidence":0.4,"notes":null}""")!!
        assertEquals(850.0, e.total.kcal!!, 0.0); assertEquals(30.0, e.total.proteinG!!, 0.0)
        assertEquals("low", Vision.confidenceWord(0.4)); assertEquals("high", Vision.confidenceWord(0.8)); assertNull(Vision.confidenceWord(null))
    }

    @Test fun rejectsNonJsonAndOtherShapes() {
        assertNull(Vision.parseMeal("I think this is a dosa with about 400 calories."))
        assertNull(Vision.parseMeal(""))
        assertNull(Vision.parseMeal(null))
        assertNull(Vision.parseMeal("""{"today":"Recovery is fine.","bedtime":"22:30"}"""))
        assertNull(Vision.parseMeal("{\"items\": [ {\"name"))     // nothing recoverable
        val empty = Vision.parseMeal("""{"items":[],"total":{},"overall_confidence":null,"notes":"No food is visible in the photo."}""")!!
        assertTrue(empty.items.isEmpty()); assertFalse(Vision.looksBlind(empty))
    }

    // ------------------------------------------------------------------------------------------------ capability + probe

    @Test fun capabilityTableForDefaultsAndKnownTextOnly() {
        for (p in listOf(CoachProvider.OPENCODE, CoachProvider.OPENROUTER, CoachProvider.OPENAI, CoachProvider.GEMINI))
            assertEquals(p.name, Vision.Support.YES, Vision.tableSupport(p, Coach.defaultModel(p)))
        listOf("deepseek-v4.1-flash", "deepseek/deepseek-v4.1-flash", "deepseek-v4.1-flash-1017", "z-ai/glm-5.3-flashx", "google/gemini-3.8-flash",
            "gemini-3.5-flash-lite", "models/gemini-flash-latest", "openai/gpt-6-luna", "gpt-6.1-terra", "gpt-6-sol").forEach {
            assertEquals(it, Vision.Support.YES, Vision.tableSupport(CoachProvider.OPENROUTER, it))
        }
        listOf("glm-5.3", "z-ai/glm-5.2", "glm-5", "glm-5-turbo", "deepseek-v4-pro").forEach { assertEquals(it, Vision.Support.NO, Vision.tableSupport(CoachProvider.OPENROUTER, it)) }
        assertEquals(Vision.Support.UNKNOWN, Vision.tableSupport(CoachProvider.OPENROUTER, "some/new-model"))
        assertEquals(Vision.Support.UNKNOWN, Vision.tableSupport(CoachProvider.OPENROUTER, "deepseek-v4-flash"))
        // Unverified gateways: the model reads images, the gateway is unproven → probe.
        for (p in listOf(CoachProvider.EXPLABS, CoachProvider.COMMANDCODE)) {
            assertEquals(p.name, Vision.Support.LIKELY, Vision.tableSupport(p, Coach.defaultModel(p)))
            assertTrue(Vision.tableSupport(p, Coach.defaultModel(p)).needsProbe)
        }
        assertEquals(Vision.Support.LIKELY, Vision.tableSupport(CoachProvider.CUSTOM, "glm-5.3-flash"))
        assertEquals(Vision.Support.UNKNOWN, Vision.tableSupport(CoachProvider.CUSTOM, ""))
    }

    @Test fun probeCacheOverridesTableAndExpires() {
        val kv = MapKv(); val now = 1_800_000_000_000L
        Vision.rememberProbe(kv, CoachProvider.OPENROUTER, "z-ai/glm-5.3-flash", false, nowMs = now)
        assertEquals("vision_ok_openrouter_z-ai/glm-5.3-flash", kv.m.keys.single())
        assertEquals(Vision.Support.NO, Vision.support(CoachProvider.OPENROUTER, "z-ai/glm-5.3-flash", kv, nowMs = now + 1000))
        assertEquals(Vision.Support.YES, Vision.support(CoachProvider.OPENROUTER, "z-ai/glm-5.3-flash", kv, nowMs = now + Vision.PROBE_TTL_NO_MS + 1)) // expired → table
        Vision.rememberProbe(kv, CoachProvider.EXPLABS, "gpt-6-luna", true, nowMs = now)
        assertEquals(Vision.Support.YES, Vision.support(CoachProvider.EXPLABS, "gpt-6-luna", kv, nowMs = now + 1000))
        assertEquals(Vision.Support.LIKELY, Vision.support(CoachProvider.EXPLABS, "gpt-6-luna", kv, nowMs = now + Vision.PROBE_TTL_OK_MS + 1))
        // Custom keys include the endpoint.
        assertTrue(Vision.probeKey(CoachProvider.CUSTOM, "m", "https://a.example/v1") != Vision.probeKey(CoachProvider.CUSTOM, "m", "https://b.example/v1"))
        assertEquals(Vision.probeKey(CoachProvider.CUSTOM, "m", "https://a.example/v1/"), Vision.probeKey(CoachProvider.CUSTOM, "m", "a.example/v1"))
        Vision.forgetProbe(kv, CoachProvider.EXPLABS, "gpt-6-luna")
        assertNull(Vision.cachedProbe(kv, CoachProvider.EXPLABS, "gpt-6-luna", nowMs = now))
    }

    @Test fun probePngIsAValid32pxSolidImage() {
        val png = Vision.solidPng(32, 32, 230, 20, 20)
        // Decode by hand (android.jar has no ImageIO): signature, IHDR, CRCs, inflated pixels.
        assertArrayEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A), png.copyOfRange(0, 8))
        val buf = java.nio.ByteBuffer.wrap(png); buf.position(8)
        var w = 0; var h = 0; val idat = java.io.ByteArrayOutputStream(); val types = mutableListOf<String>()
        while (buf.hasRemaining()) {
            val len = buf.int; val tb = ByteArray(4).also { buf.get(it) }; val data = ByteArray(len).also { buf.get(it) }; val crc = buf.int
            assertEquals(java.util.zip.CRC32().apply { update(tb); update(data) }.value.toInt(), crc)
            val type = String(tb); types += type
            if (type == "IHDR") { val d = java.nio.ByteBuffer.wrap(data); w = d.int; h = d.int; assertEquals(8, data[8].toInt()); assertEquals(2, data[9].toInt()) }
            if (type == "IDAT") idat.write(data)
        }
        assertEquals(listOf("IHDR", "IDAT", "IEND"), types)
        assertEquals(32, w); assertEquals(32, h)
        val raw = ByteArray(32 * (1 + 96)); val inf = java.util.zip.Inflater().apply { setInput(idat.toByteArray()) }
        assertEquals(raw.size, inf.inflate(raw)); assertTrue(inf.finished())
        for (y in 0 until 32) { assertEquals(0, raw[y * 97].toInt()); for (x in 0 until 32) { val o = y * 97 + 1 + x * 3
            assertEquals(230, raw[o].toInt() and 0xFF); assertEquals(20, raw[o + 1].toInt() and 0xFF); assertEquals(20, raw[o + 2].toInt() and 0xFF) } }
        val r = Vision.probeRequest(Coach.DEFAULT, key, Vision.ProbeColor.RED)
        val content = JSONObject(r.body).getJSONArray("messages").getJSONObject(1).getJSONArray("content")
        assertEquals(Vision.PROBE_TASK, content.getJSONObject(0).getString("text"))
        assertTrue(content.getJSONObject(1).getJSONObject("image_url").getString("url").startsWith("data:image/png;base64,iVBORw0KGgo"))
        assertFalse(JSONObject(r.body).has("response_format"))
    }

    @Test fun probeAnswers() {
        assertTrue(Vision.probeAnswerOk("Red.", Vision.ProbeColor.RED))
        assertTrue(Vision.probeAnswerOk("<think>solid fill</think>The image is crimson", Vision.ProbeColor.RED))
        assertFalse(Vision.probeAnswerOk("Blue", Vision.ProbeColor.RED))
        assertFalse(Vision.probeAnswerOk("Red, green or blue? I can't see an image.", Vision.ProbeColor.RED))
        assertFalse(Vision.probeAnswerOk("I can't see any image.", Vision.ProbeColor.GREEN))
        assertFalse(Vision.probeAnswerOk("predict", Vision.ProbeColor.RED))          // word boundary
    }

    @Test fun probeClientCachesDefiniteResultsOnly() {
        val kv = MapKv()
        val m = Coach.model(null, CoachProvider.EXPLABS)
        val ok = VisionClient(Rec(CoachHttp.Resp(200, chat("Green"))), kv = kv).probe(m, key, provider = CoachProvider.EXPLABS, color = Vision.ProbeColor.GREEN)
        assertEquals(VisionClient.Probe.OK, ok.result)
        assertEquals(true, Vision.cachedProbe(kv, CoachProvider.EXPLABS, m.id))
        val wrong = VisionClient(Rec(CoachHttp.Resp(200, chat("I don't see an image, but I'd guess white."))), kv = kv).probe(m, key, provider = CoachProvider.EXPLABS, color = Vision.ProbeColor.GREEN)
        assertEquals(VisionClient.Probe.WRONG, wrong.result)
        assertEquals(false, Vision.cachedProbe(kv, CoachProvider.EXPLABS, m.id))
        kv.m.clear()
        val err = VisionClient(Rec(CoachHttp.Resp(429, """{"error":{"message":"slow down"}}""")), kv = kv).probe(m, key, provider = CoachProvider.EXPLABS)
        assertEquals(VisionClient.Probe.ERROR, err.result); assertEquals(429, err.code)
        assertTrue(kv.m.isEmpty())
        val empty = VisionClient(Rec(CoachHttp.Resp(200, chat(""))), kv = kv).probe(m, key, provider = CoachProvider.EXPLABS)
        assertEquals(VisionClient.Probe.ERROR, empty.result); assertTrue(kv.m.isEmpty())
        val nv = VisionClient(Rec(CoachHttp.Resp(400, """{"error":{"message":"image_url is not supported for this model"}}""")), kv = kv).probe(m, key, provider = CoachProvider.EXPLABS)
        assertEquals(VisionClient.Probe.NO_VISION, nv.result); assertEquals(false, Vision.cachedProbe(kv, CoachProvider.EXPLABS, m.id))
    }

    @Test fun openRouterModelsListGivesVisionIds() {
        val body = """{"data":[{"id":"z-ai/glm-5.3-flash","architecture":{"input_modalities":["text","image","video"]}},{"id":"z-ai/glm-5.3","architecture":{"input_modalities":["text"]}},{"id":"z-ai/glm-5.3-flash:free","architecture":{"input_modalities":["text","image"]}},{"id":"x/no-arch"}]}"""
        assertEquals(setOf("z-ai/glm-5.3-flash"), Vision.parseVisionModels(body))
        assertTrue(Vision.parseVisionModels("nope").isEmpty())
    }
}
