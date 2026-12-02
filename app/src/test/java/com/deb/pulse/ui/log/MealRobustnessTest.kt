package com.deb.pulse.ui.log

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.coach.CoachClient
import com.deb.pulse.coach.CoachProvider
import com.deb.pulse.coach.ImagePrep
import com.deb.pulse.coach.MealEstimate
import com.deb.pulse.coach.MealItemEstimate
import com.deb.pulse.coach.MealTotals
import com.deb.pulse.coach.VisionImage
import com.deb.pulse.log.MealType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

/**
 * v1.0 wave B (v10b-meal) robustness double-check:
 * - photos survive process death ([MealSession] manifest → [MealEngine.restore]); rotation keeps the ViewModel, and the
 *   restored state is the same files, meal type and hint;
 * - Cancel (analysing or consent) keeps every photo and file until the flow is left;
 * - Retry after a network failure resends exactly the same photo bytes (also after a process death in between);
 * - nothing is ever deleted outside `filesDir/logs/tmp` (deleteStaged / deletePhotos / wipeTemp / wipeStale guards,
 *   `..`, absolute paths and symlinks refused).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MealRobustnessTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val dir get() = ImagePrep.tempDir(ctx.filesDir)
    private val gate = VisionGate(true, providerLabel = "Google AI Studio", modelId = "gemini-3.8-flash", provider = CoachProvider.GEMINI)
    // ImageBitmap(w, h) NPEs under Robolectric LEGACY graphics (ColorSpace); a plain Bitmap works on any host.
    private fun bmp(): ImageBitmap = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
    private var ids = 0
    private val newId = { "id${ids++}" }
    private val preview: (File) -> ImageBitmap? = { f -> if (f.length() > 0) bmp() else null }

    @Before fun clean() { dir.deleteRecursively(); dir.mkdirs(); File(ctx.filesDir, "keep").deleteRecursively() }

    private fun photo(name: String, bytes: ByteArray = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, name.length.toByte())) =
        File(dir, name).apply { writeBytes(bytes) }
    private fun ui(vararg files: File, step: MealStep = MealStep.PICK) = MealFlowUi(step = step, gate = gate, mealType = MealType.LUNCH, hint = "2 rotis, ghee & dal = 50%",
        photos = files.mapIndexed { i, f -> MealPhoto("p$i", null, bmp(), file = f) }, ts = 1L)
    private fun keepFile() = File(ctx.filesDir, "keep/records.json").apply { parentFile!!.mkdirs(); writeText("{\"x\":1}") }

    // ------------------------------------------------------------------ process death / rotation

    @Test fun photosSurviveProcessDeath() {
        val a = photo("pick-a.jpg"); val b = photo("meal-b.jpg"); val c = photo("pick-c.heic")
        MealSession.save(dir, ui(a, b, c))
        // process death: the ViewModel and its previews are gone, a new one starts empty
        val fresh = MealFlowUi(gate = gate, mealType = MealType.DINNER, ts = 2L)
        val back = MealEngine.restore(fresh, MealSession.restore(dir), newId, preview)
        assertEquals(listOf(a, b, c), back.photos.map { it.file })
        assertTrue(back.photos.all { it.preview != null })
        assertEquals(MealType.LUNCH, back.mealType)
        assertEquals("2 rotis, ghee & dal = 50%", back.hint)
        assertEquals(MealStep.PICK, back.step)               // never resumes an estimate on its own
        assertTrue(a.exists() && b.exists() && c.exists())
    }

    @Test fun restoreNeverReplacesLivePhotosAndRotationNeedsNothing() {
        val a = photo("pick-a.jpg"); val b = photo("pick-b.jpg")
        MealSession.save(dir, ui(a))
        val live = ui(b)                                      // rotation: the ViewModel kept its state
        assertEquals(live, MealEngine.restore(live, MealSession.restore(dir), newId, preview))
        assertEquals(live, MealEngine.restore(live, null, newId, preview))
    }

    @Test fun sessionRefusesUnsafeOrMissingEntries() {
        val outside = keepFile()
        val ok = photo("pick-ok.jpg")
        photo("empty.jpg", ByteArray(0))
        val link = File(dir, "link.jpg")
        runCatching { Files.createSymbolicLink(link.toPath(), outside.toPath()) }
        File(dir, MealSession.FILE).writeText(listOf("v1", "type=SNACK", "hint=a%26b",
            "photo=../../keep/records.json", "photo=${outside.absolutePath}", "photo=missing.jpg", "photo=empty.jpg",
            "photo=link.jpg", "photo=..", "photo=pick-ok.jpg", "photo=pick-ok.jpg").joinToString("\n"))
        val s = MealSession.restore(dir)!!
        assertEquals(listOf(ok), s.files)
        assertEquals(MealType.SNACK, s.mealType); assertEquals("a&b", s.hint)
        // a broken / foreign manifest restores nothing
        File(dir, MealSession.FILE).writeText("{\"photos\":[\"pick-ok.jpg\"]}")
        assertNull(MealSession.restore(dir))
        // never reads or writes a manifest outside a logs/tmp dir
        MealSession.save(ctx.filesDir, ui(ok))
        assertFalse(File(ctx.filesDir, MealSession.FILE).exists())
        assertNull(MealSession.restore(ctx.filesDir))
        assertTrue(outside.exists())
    }

    @Test fun sessionFollowsTheSlotsAndGoesWithThePhotos() {
        val a = photo("pick-a.jpg"); val b = photo("pick-b.jpg")
        MealSession.save(dir, ui(a, b))
        MealSession.save(dir, ui(b))                          // a removed
        assertEquals(listOf(b), MealSession.restore(dir)!!.files)
        MealSession.save(dir, ui())                           // no photos left: manifest removed
        assertNull(MealSession.restore(dir))
        MealSession.save(dir, ui(a, b))
        assertEquals(3, ImagePrep.wipeTemp(dir))              // leaving the flow: photos + manifest gone
        assertNull(MealSession.restore(dir))
    }

    // ------------------------------------------------------------------ cancel

    @Test fun cancelKeepsPhotosUntilTheFlowIsLeft() {
        val outside = keepFile()
        val a = photo("pick-a.jpg"); val b = photo("pick-b.jpg")
        for (step in listOf(MealStep.ANALYSING, MealStep.CONSENT)) {
            val after = MealEngine.cancel(ui(a, b, step = step))
            assertEquals(MealStep.PICK, after.step)
            assertEquals(listOf(a, b), after.photos.map { it.file })
            assertTrue(a.exists() && b.exists())
        }
        // Cancel on another step changes nothing
        val err = ui(a, step = MealStep.ERROR)
        assertEquals(err, MealEngine.cancel(err))
        // leaving the flow (closeMeal → wipeTemp) deletes them, and only them
        assertEquals(2, ImagePrep.wipeTemp(dir))
        assertFalse(a.exists() || b.exists())
        assertTrue(outside.exists())
    }

    // ------------------------------------------------------------------ retry

    private val est = MealEstimate(listOf(MealItemEstimate("Dal", "1 bowl", 200.0, 230.0, 12.0, 30.0, 6.0, confidence = 0.7)),
        MealTotals(230.0, 12.0, 30.0, 6.0), 0.7, null)

    @Test fun retryAfterNetworkFailureResendsTheSamePhotos() {
        val a = photo("pick-a.jpg", byteArrayOf(1, 2, 3, 4)); val b = photo("pick-b.jpg", byteArrayOf(9, 8, 7))
        val sent = ArrayList<List<ByteArray>>()
        val prepare: (File) -> ImagePrep.Result = { f -> ImagePrep.Result.Ok(image = VisionImage("image/jpeg", f.readBytes()), width = 4, height = 4) }
        var ui = ui(a, b)
        val r1 = MealEngine.run(gate, ui.photos.mapNotNull { it.file }, ui.mealType, prepare) { imgs -> sent += imgs.map { it.bytes }; CoachClient.Outcome.Failed(-1, "no connection") }
        ui = MealEngine.after(ui, r1)
        assertEquals(MealStep.ERROR, ui.step); assertEquals(MealError.Kind.NETWORK, ui.errorInfo!!.kind)
        assertTrue(ui.errorInfo!!.retryable)
        assertEquals(listOf(a, b), ui.photos.map { it.file }); assertTrue(a.exists() && b.exists())
        // process death between the failure and Retry
        MealSession.save(dir, ui)
        ui = MealEngine.restore(MealFlowUi(gate = gate, ts = 3L), MealSession.restore(dir), newId, preview)
        val r2 = MealEngine.run(gate, ui.photos.mapNotNull { it.file }, ui.mealType, prepare) { imgs -> sent += imgs.map { it.bytes }; CoachClient.Outcome.Ok(est) }
        ui = MealEngine.after(ui, r2)
        assertEquals(MealStep.REVIEW, ui.step)
        assertEquals(2, sent.size)
        assertEquals(2, sent[1].size)
        sent[0].indices.forEach { assertArrayEquals(sent[0][it], sent[1][it]) }
    }

    // ------------------------------------------------------------------ deletes stay in logs/tmp

    @Test fun nothingIsDeletedOutsideLogsTmp() {
        val outside = keepFile()
        val inside = photo("pick-a.jpg")
        assertFalse(ImagePrep.deleteStaged(outside, dir))
        assertFalse(ImagePrep.deleteStaged(File(dir, "../../keep/records.json"), dir))
        assertFalse(ImagePrep.deleteStaged(null, dir))
        assertFalse(ImagePrep.deleteStaged(inside, ctx.filesDir))          // wrong dir given: refused, not "close enough"
        assertEquals(0, ImagePrep.deletePhotos(listOf(outside), dir))
        // wipeTemp / wipeStale refuse anything that isn't a logs/tmp dir
        assertEquals(0, ImagePrep.wipeTemp(ctx.filesDir))
        assertEquals(0, ImagePrep.wipeTemp(File(ctx.filesDir, "keep")))
        val fakeTmp = File(ctx.filesDir, "keep/tmp").apply { mkdirs() }; File(fakeTmp, "x.jpg").writeText("x")
        assertEquals(0, ImagePrep.wipeTemp(fakeTmp))
        assertEquals(0, ImagePrep.wipeStale(ctx.filesDir, olderThanMs = -1))
        // a symlink inside tmp pointing out (file and directory) is never followed
        runCatching { Files.createSymbolicLink(File(dir, "evil.jpg").toPath(), outside.toPath()) }
        runCatching { Files.createSymbolicLink(File(dir, "evil-dir").toPath(), outside.parentFile!!.toPath()) }
        assertFalse(ImagePrep.deleteStaged(File(dir, "evil.jpg"), dir))
        assertFalse(ImagePrep.deleteStaged(File(dir, "evil-dir/records.json"), dir))
        ImagePrep.wipeStale(dir, olderThanMs = -1, nowMs = Long.MAX_VALUE)
        ImagePrep.wipeTemp(dir)
        assertTrue(outside.exists()); assertEquals("{\"x\":1}", outside.readText())
        assertTrue(File(fakeTmp, "x.jpg").exists())
        assertFalse(inside.exists())                                         // the real staged photo did go
        assertTrue(ImagePrep.deleteStaged(photo("pick-b.jpg"), dir))
    }
}
