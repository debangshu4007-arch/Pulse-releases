package com.deb.pulse.ui.log

import com.deb.pulse.coach.CoachClient
import com.deb.pulse.coach.CoachHttp
import com.deb.pulse.coach.CoachKv
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.ImagePrep
import com.deb.pulse.coach.MealEstimate
import com.deb.pulse.coach.MealItemEstimate
import com.deb.pulse.coach.MealTotals
import com.deb.pulse.coach.Vision
import com.deb.pulse.coach.VisionClient
import com.deb.pulse.coach.VisionImage
import com.deb.pulse.coach.Coach
import com.deb.pulse.log.MealType
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files

/**
 * v1.0 meal-fix (pure JVM): provider pick (Auto prefers Google AI Studio, never a text-only model), error
 * classification, the estimate run (never sends to a blind model, never deletes photos, every failure specific),
 * Retry state, and the pure ImagePrep pieces (sniff incl. a real HEIC header, capped copy, orientation rule).
 */
class MealFixLogicTest {
    private fun env(
        keys: Set<CoachProvider>, coach: CoachProvider = CoachProvider.OPENCODE, models: Map<CoachProvider, String> = emptyMap(),
        enabled: Boolean = true, base: String? = null, kv: CoachKv? = null,
    ) = MealVisionPick.Env(enabled, coach, { it in keys }, { models[it] ?: Coach.defaultModel(it) }, base,
        { p, m -> Vision.support(p, m, kv, base) })

    // ------------------------------------------------------------------------------------------- provider pick

    @Test fun followsActiveCoachProviderAndFallsBackToGeminiOrOtherVision() {
        // Active AI Coach = Gemini -> uses Gemini and its vision model.
        val g = MealVisionPick.choose("auto", env(setOf(CoachProvider.OPENCODE, CoachProvider.GEMINI), coach = CoachProvider.GEMINI))
        assertTrue(g.ok); assertEquals(CoachProvider.GEMINI, g.provider); assertEquals("gemini-3.8-flash", g.modelId)
        assertEquals("Google AI Studio", g.providerLabel); assertFalse(g.needsProbe)
        // Active AI Coach = OpenAI -> uses OpenAI first even when Gemini also has a key.
        val oai = MealVisionPick.choose("auto", env(setOf(CoachProvider.OPENAI, CoachProvider.GEMINI), coach = CoachProvider.OPENAI))
        assertTrue(oai.ok); assertEquals(CoachProvider.OPENAI, oai.provider); assertEquals("gpt-6-luna", oai.modelId)
        // Saved Gemini model that reads images is kept; a free / Live-only / unknown one falls back to gemini-3.8-flash.
        assertEquals("gemini-3.5-flash-lite", MealVisionPick.choose("", env(setOf(CoachProvider.GEMINI), coach = CoachProvider.GEMINI, models = mapOf(CoachProvider.GEMINI to "gemini-3.5-flash-lite"))).modelId)
        assertEquals("gemini-3.8-flash", MealVisionPick.choose("auto", env(setOf(CoachProvider.GEMINI), coach = CoachProvider.GEMINI, models = mapOf(CoachProvider.GEMINI to "gemma-free"))).modelId)
        assertEquals("gemini-3.8-flash", MealVisionPick.choose("auto", env(setOf(CoachProvider.GEMINI), coach = CoachProvider.GEMINI, models = mapOf(CoachProvider.GEMINI to "gemini-3.8-live"))).modelId)
    }

    @Test fun fallsBackWhenActiveCoachLacksKeyOrVision() {
        // Coach = OpenCode with a key + vision model (glm-5.3-flash) -> uses OpenCode.
        val g = MealVisionPick.choose("auto", env(setOf(CoachProvider.OPENCODE)))
        assertTrue(g.ok); assertEquals(CoachProvider.OPENCODE, g.provider); assertEquals("glm-5.3-flash", g.modelId)
        // Coach = OpenCode on a text-only model, Gemini key saved -> falls back to Google AI Studio.
        val fbGemini = MealVisionPick.choose("auto", env(setOf(CoachProvider.OPENCODE, CoachProvider.GEMINI), models = mapOf(CoachProvider.OPENCODE to "glm-5.3")))
        assertEquals(CoachProvider.GEMINI, fbGemini.provider); assertEquals("gemini-3.8-flash", fbGemini.modelId)
        // Coach = OpenCode on a text-only model, OpenAI key saved -> falls back to OpenAI (gpt-6-luna reads images).
        val g2 = MealVisionPick.choose("auto", env(setOf(CoachProvider.OPENCODE, CoachProvider.OPENAI), models = mapOf(CoachProvider.OPENCODE to "glm-5.3")))
        assertEquals(CoachProvider.OPENAI, g2.provider); assertEquals("gpt-6-luna", g2.modelId)
        // unverified gateways (LIKELY) and unknown models are never picked automatically
        val g3 = MealVisionPick.choose("auto", env(setOf(CoachProvider.EXPLABS), coach = CoachProvider.EXPLABS))
        assertFalse(g3.ok); assertTrue(g3.needsKey)
        // Custom without a base URL is skipped
        assertFalse(MealVisionPick.choose("auto", env(setOf(CoachProvider.CUSTOM), coach = CoachProvider.CUSTOM, models = mapOf(CoachProvider.CUSTOM to "gpt-6-luna"))).ok)
        // a cached "no" probe removes a provider from selection
        val kv = MapKv(); Vision.rememberProbe(kv, CoachProvider.OPENCODE, "glm-5.3-flash", false)
        assertFalse(MealVisionPick.choose("auto", env(setOf(CoachProvider.OPENCODE), kv = kv)).ok)
    }

    @Test fun noVisionModelGivesTheAiStudioCard() {
        val g = MealVisionPick.choose("auto", env(setOf(CoachProvider.OPENCODE), models = mapOf(CoachProvider.OPENCODE to "glm-5.3")))
        assertFalse(g.ok); assertTrue(g.needsKey); assertNull(g.provider)
        assertEquals(VisionGate.msgCoachBlind("glm-5.3"), g.reason)
        assertTrue(g.reason!!.contains("Your coach model (glm-5.3) can't read photos"))
        assertTrue(g.reason!!.contains("Google AI Studio"))
        val none = MealVisionPick.choose("auto", env(emptySet()))
        assertFalse(none.ok); assertTrue(none.needsKey); assertEquals(VisionGate.MSG_NEED_ANY, none.reason)
        assertEquals("https://aistudio.google.com/apikey", VisionGate.AI_STUDIO_URL)
        // free coach model: never sent photos, card shown
        assertFalse(MealVisionPick.choose("auto", env(setOf(CoachProvider.OPENCODE), models = mapOf(CoachProvider.OPENCODE to "glm-5.3-flash-free"))).ok)
        // coach off
        val off = MealVisionPick.choose("auto", env(setOf(CoachProvider.GEMINI), enabled = false))
        assertFalse(off.ok); assertEquals(VisionGate.MSG_OFF, off.reason)
    }

    @Test fun stalePerFeatureSettingDoesNotHijackGlobalCoachProvider() {
        // Even if a stale "opencode" override was previously saved, having AI Coach set to Gemini with a Gemini key uses Gemini.
        val g = MealVisionPick.choose("opencode", env(setOf(CoachProvider.GEMINI), coach = CoachProvider.GEMINI, models = mapOf(CoachProvider.GEMINI to "gemini-4-neon")))
        assertTrue(g.ok); assertEquals(CoachProvider.GEMINI, g.provider); assertEquals("gemini-4-neon", g.modelId)
        // If AI Coach is set to OpenCode without an OpenCode key, it still falls back to Gemini when Gemini's key exists.
        val g2 = MealVisionPick.choose("opencode", env(setOf(CoachProvider.GEMINI), coach = CoachProvider.OPENCODE))
        assertTrue(g2.ok); assertEquals(CoachProvider.GEMINI, g2.provider); assertEquals("gemini-3.8-flash", g2.modelId)
    }

    // ------------------------------------------------------------------------------------------- errors

    @Test fun errorsAreSpecific() {
        fun k(code: Int, msg: String) = MealErrors.classify(code, msg, "OpenCode", "glm-5.3-flash").kind
        assertEquals(MealError.Kind.NETWORK, k(-1, "no connection"))
        assertEquals(MealError.Kind.NETWORK, k(-2, "timed out"))
        assertEquals(MealError.Kind.NETWORK, k(408, "408 · timed out"))
        assertEquals(MealError.Kind.NO_VISION, k(400, Vision.MSG_NO_VISION))
        assertEquals(MealError.Kind.BAD_REPLY, k(200, "empty reply"))
        assertEquals(MealError.Kind.BAD_REPLY, k(200, "reply didn't match the meal format"))
        assertEquals(MealError.Kind.READ_FILE, k(0, ImagePrep.MSG_FORMAT))
        assertEquals(MealError.Kind.READ_FILE, k(0, Vision.MSG_TOO_BIG))
        val p = MealErrors.classify(401, "401 · OpenCode didn't accept this key.", "OpenCode", "glm-5.3-flash")
        assertEquals(MealError.Kind.PROVIDER, p.kind); assertEquals("401 · OpenCode didn't accept this key.", p.body)
        val all = listOf(-1 to "no connection", 400 to Vision.MSG_NO_VISION, 200 to "empty reply", 0 to ImagePrep.MSG_READ, 401 to "x")
            .map { (c, m) -> MealErrors.classify(c, m, "OpenCode", "glm-5.3-flash") }
        assertEquals(all.size, all.map { it.title }.toSet().size) // a different headline for each
        all.forEach { assertFalse(it.body, it.body.contains("deleted")) }
        assertTrue(MealErrors.classify(-1, "no connection", "Google AI Studio", "m").retryable)
        assertFalse(MealErrors.readFile(ImagePrep.MSG_READ).retryable)
    }

    // ------------------------------------------------------------------------------------------- engine

    private class MapKv : CoachKv {
        val m = HashMap<String, String>()
        override fun get(k: String) = m[k]
        override fun put(k: String, v: String?) { if (v == null) m.remove(k) else m[k] = v }
    }

    private class Http(vararg val r: CoachHttp.Resp) : CoachHttp {
        var posts = 0; var imagesSent = 0
        override fun post(url: String, headers: Map<String, String>, body: String, timeoutMs: Int): CoachHttp.Resp {
            imagesSent += Regex("data:image/").findAll(body).count()
            return r[minOf(posts++, r.size - 1)]
        }
        override fun stream(url: String, headers: Map<String, String>, body: String, timeoutMs: Int, onLine: (String) -> Boolean) = CoachHttp.Resp(-1, null)
    }

    private fun chat(content: String) = JSONObject().put("choices", org.json.JSONArray().put(JSONObject().put("message", JSONObject().put("role", "assistant").put("content", content)))).toString()
    private val mealJson = """{"items":[{"name":"Dal","portion":"1 bowl","grams":200,"kcal":230,"protein_g":12,"carbs_g":30,"fat_g":6,"confidence":0.7}],"overall_confidence":0.7,"notes":null}"""

    private val jpeg = VisionImage("image/jpeg", byteArrayOf(-1, -40, -1, -32, 0, 16) + ByteArray(64))
    private fun photos(n: Int = 2): List<File> { val d = Files.createTempDirectory("meal").toFile(); return (1..n).map { File(d, "p$it.jpg").apply { writeBytes(byteArrayOf(-1, -40, -1, 1, 2, 3)) } } }
    private val okPrep: (File) -> ImagePrep.Result = { ImagePrep.Result.Ok(jpeg, 1024, 768) }
    private val gemini = VisionGate(true, providerLabel = "Google AI Studio", modelId = "gemini-3.8-flash", provider = CoachProvider.GEMINI)

    private fun runWith(http: Http, gate: VisionGate = gemini, files: List<File> = photos(), prep: (File) -> ImagePrep.Result = okPrep): MealRun {
        val client = VisionClient(http, kv = MapKv())
        val p = gate.provider ?: CoachProvider.GEMINI
        return MealEngine.run(gate, files, MealType.LUNCH, prep) { imgs -> client.estimate(Coach.model(gate.modelId, p), "AIzaTESTKEY", imgs, null, provider = p) }
    }

    @Test fun blindModelIsNeverSentPhotos() {
        val http = Http(CoachHttp.Resp(200, chat(mealJson)))
        val blind = VisionGate(false, reason = VisionGate.msgCoachBlind("glm-5.3"), needsKey = true)
        val r = runWith(http, blind)
        assertEquals(0, http.posts); assertEquals(0, http.imagesSent)
        assertEquals(MealError.Kind.NO_VISION, (r as MealRun.Failed).error.kind)
        // and VisionClient itself refuses a table-text-only model before any call
        val http2 = Http(CoachHttp.Resp(200, chat(mealJson)))
        val out = VisionClient(http2, kv = MapKv()).estimate(Coach.model("glm-5.3", CoachProvider.OPENCODE), "k", listOf(jpeg), provider = CoachProvider.OPENCODE)
        assertTrue(out is CoachClient.Outcome.Failed); assertEquals(0, http2.posts)
    }

    @Test fun unreadablePhotoStopsBeforeSendingAndKeepsFiles() {
        val http = Http(CoachHttp.Resp(200, chat(mealJson)))
        val files = photos()
        val r = runWith(http, files = files, prep = { ImagePrep.Result.Failed(ImagePrep.MSG_FORMAT) })
        val e = (r as MealRun.Failed).error
        assertEquals(MealError.Kind.READ_FILE, e.kind); assertEquals(ImagePrep.MSG_FORMAT, e.body); assertEquals("Couldn't read the photo", e.title)
        assertEquals(0, http.posts)
        files.forEach { assertTrue("photo kept: $it", it.isFile) }
    }

    @Test fun networkFailureKeepsPhotosAndRetrySucceeds() {
        val files = photos(3)
        val ui0 = MealFlowUi(photos = files.mapIndexed { i, f -> MealPhoto("p$i", null, null, file = f) }, gate = gemini, mealType = MealType.LUNCH)
        val fail = runWith(Http(CoachHttp.Resp(-1, null, "UnknownHostException")), files = files)
        val e = (fail as MealRun.Failed).error
        assertEquals(MealError.Kind.NETWORK, e.kind); assertTrue(e.body.contains("Google AI Studio"))
        val ui1 = MealEngine.after(ui0, fail)
        assertEquals(MealStep.ERROR, ui1.step); assertEquals(3, ui1.photos.size); assertEquals(e, ui1.errorInfo); assertTrue(ui1.gate.ok)
        files.forEach { assertTrue(it.isFile) }
        // Retry with the same (kept) files
        val http = Http(CoachHttp.Resp(200, chat(mealJson)))
        val ok = runWith(http, files = ui1.photos.mapNotNull { it.file })
        assertEquals(3, http.imagesSent)
        val ui2 = MealEngine.after(ui1, ok)
        assertEquals(MealStep.REVIEW, ui2.step); assertNull(ui2.errorInfo); assertEquals(3, ui2.photos.size)
        assertEquals("Dal", ui2.draft!!.items.first().name)
        // timeout
        assertEquals("No answer in time", (runWith(Http(CoachHttp.Resp(-2, null, "timeout"))) as MealRun.Failed).error.title)
    }

    @Test fun providerSaysNoVisionSwitchesGate() {
        val http = Http(CoachHttp.Resp(400, """{"error":{"message":"This model does not support image input"}}"""))
        val oc = VisionGate(true, providerLabel = "OpenCode", modelId = "glm-5.3-flash", provider = CoachProvider.OPENCODE)
        val r = runWith(http, oc)
        assertEquals(MealError.Kind.NO_VISION, (r as MealRun.Failed).error.kind)
        val ui = MealEngine.after(MealFlowUi(photos = listOf(MealPhoto("a", null, null)), gate = oc), r)
        assertFalse(ui.gate.ok); assertTrue(ui.gate.needsKey); assertEquals(1, ui.photos.size)
        val next = MealEngine.after(MealFlowUi(gate = oc), r, nextGate = gemini)
        assertEquals(gemini, next.gate)
        // a "blind" 200 reply (empty items, note says no image) is the same
        val blindReply = """{"items":[],"overall_confidence":0,"notes":"I can't see any image attached."}"""
        assertEquals(MealError.Kind.NO_VISION, (runWith(Http(CoachHttp.Resp(200, chat(blindReply))), oc) as MealRun.Failed).error.kind)
    }

    @Test fun badJsonAndNoFood() {
        assertEquals(MealError.Kind.BAD_REPLY, (runWith(Http(CoachHttp.Resp(200, chat("Sorry, here is a poem instead.")))) as MealRun.Failed).error.kind)
        assertEquals(MealError.Kind.BAD_REPLY, (runWith(Http(CoachHttp.Resp(200, """{"choices":[]}"""))) as MealRun.Failed).error.kind)
        val empty = """{"items":[],"overall_confidence":0.2,"notes":"Only a table is visible."}"""
        assertEquals(MealError.Kind.NO_FOOD, (runWith(Http(CoachHttp.Resp(200, chat(empty)))) as MealRun.Failed).error.kind)
        assertEquals(MealError.Kind.PROVIDER, (runWith(Http(CoachHttp.Resp(401, """{"error":{"message":"API key not valid"}}"""))) as MealRun.Failed).error.kind)
    }

    @Test fun probeNoStopsBeforeEstimate() {
        var estimates = 0
        val g = VisionGate(true, needsProbe = true, providerLabel = "Exp Labs", modelId = "gpt-6-luna", provider = CoachProvider.EXPLABS)
        val r = MealEngine.run(g, photos(1), MealType.DINNER, okPrep, probe = { false }) { estimates++; CoachClient.Outcome.Failed(0, "x") }
        assertEquals(0, estimates); assertEquals(MealError.Kind.NO_VISION, (r as MealRun.Failed).error.kind)
        val est = MealEstimate(listOf(MealItemEstimate("Rice", "1 cup", 180.0, 290.0, 5.0, 58.0, 4.0, confidence = 0.7)), MealTotals(290.0, 5.0, 58.0, 4.0), 0.7, null, false, "gpt-6-luna")
        val ok = MealEngine.run(g, photos(1), MealType.DINNER, okPrep, probe = { null }) { estimates++; CoachClient.Outcome.Ok(est) }
        assertEquals(1, estimates); assertTrue(ok is MealRun.Ok)
        assertTrue(MealEngine.run(gemini, emptyList(), MealType.DINNER, okPrep) { CoachClient.Outcome.Ok(est) } is MealRun.Failed)
    }

    // ------------------------------------------------------------------------------------------- ImagePrep pure

    private fun res(name: String) = javaClass.classLoader!!.getResourceAsStream("mealfix/$name")!!.readBytes()

    @Test fun sniffsRealFiles() {
        assertEquals(ImagePrep.Kind.JPEG, ImagePrep.sniff(res("rb.jpg")))
        assertEquals(ImagePrep.Kind.PNG, ImagePrep.sniff(res("rb.png")))
        assertEquals(ImagePrep.Kind.WEBP, ImagePrep.sniff(res("rb.webp")))
        assertEquals(ImagePrep.Kind.HEIF, ImagePrep.sniff(res("rb.heic")))      // libheif-encoded HEIC (ftyp heic / mif1)
        assertEquals(ImagePrep.Kind.HEIF, ImagePrep.sniff(res("fake.heic")))
        assertEquals(ImagePrep.Kind.UNKNOWN, ImagePrep.sniff(res("random.bin").also { it[0] = 0 }))
        assertEquals(ImagePrep.Kind.UNKNOWN, ImagePrep.sniff(ByteArray(0)))
        assertEquals(ImagePrep.Kind.AVIF, ImagePrep.sniff("\u0000\u0000\u0000\u001cftypavif".toByteArray(Charsets.ISO_8859_1)))
    }

    @Test fun copyCappedStreamsAndRefusesHuge() {
        val d = Files.createTempDirectory("cap").toFile()
        val src = res("huge.jpg")
        val f = File(d, "a")
        assertEquals(src.size.toLong(), ImagePrep.copyCapped(ByteArrayInputStream(src), f))
        assertTrue(f.readBytes().contentEquals(src))
        val g = File(d, "b")
        assertEquals(-1, ImagePrep.copyCapped(ByteArrayInputStream(src), g, max = 1000))
        assertFalse(g.exists())
        assertEquals(0, ImagePrep.copyCapped(ByteArrayInputStream(ByteArray(0)), File(d, "c")))
    }

    @Test fun orientationIsAppliedExactlyOnce() {
        val ID = ImagePrep.Decoder.IMAGE_DECODER; val BF = ImagePrep.Decoder.BITMAP_FACTORY
        // BitmapFactory never rotates
        for (o in 1..8) assertEquals(if (o == 1) 1 else o, ImagePrep.manualOrientation(BF, 35, o, 4000, 3000, 1000, 750))
        // ImageDecoder on a 90° photo: swapped output = already applied; unswapped = apply it ourselves
        assertEquals(1, ImagePrep.manualOrientation(ID, 35, 6, 4000, 3000, 750, 1000))
        assertEquals(6, ImagePrep.manualOrientation(ID, 28, 6, 4000, 3000, 1000, 750))
        assertEquals(1, ImagePrep.manualOrientation(ID, 28, 8, 4000, 3000, 750, 1000))
        // 180° can't be told by size: API 30+ applies it, 28-29 we do
        assertEquals(1, ImagePrep.manualOrientation(ID, 34, 3, 4000, 3000, 1000, 750))
        assertEquals(3, ImagePrep.manualOrientation(ID, 29, 3, 4000, 3000, 1000, 750))
        // unknown raw bounds (HEIC on some versions): API rule
        assertEquals(1, ImagePrep.manualOrientation(ID, 35, 6, -1, -1, 750, 1000))
        assertEquals(1, ImagePrep.manualOrientation(ID, 35, 0, 4000, 3000, 1000, 750))
    }

    @Test fun hugeSensorPhotosSampleDown() {
        // 200 MP Xiaomi sensor (16320×12240): decode at 1/8 → 2040×1530 (~12 MB), never the full 800 MB bitmap
        assertEquals(8, ImagePrep.sampleSize(16320, 12240))
        assertEquals(ImagePrep.Size(1024, 768), ImagePrep.targetSize(16320 / 8, 12240 / 8))
        assertEquals(4, ImagePrep.sampleSize(8000, 6000))
        assertNotNull(ImagePrep.READ_MESSAGES.firstOrNull { it == Vision.MSG_TOO_BIG })
    }
}
