package com.deb.pulse.render

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import com.deb.pulse.coach.ImagePrep
import com.deb.pulse.coach.Vision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * v1.0 meal-fix: real decodes (Robolectric NATIVE graphics = Android's own Skia/hwui codecs, so it runs with the
 * render job under x64: -Ppulse.render). Fixtures in test/resources/mealfix: a 400×200 photo, left half red, right
 * half blue, as JPEG / PNG / WebP / HEIC (libheif), with EXIF orientation 6 / 8 / 3 (+ GPS and camera make), an
 * 8000×6000 JPEG (orientation 6), a transparent PNG, a truncated JPEG, a fake HEIC, an empty file and random bytes.
 * Each output is decoded back and checked for size, which side is red (orientation applied exactly once) and that
 * no EXIF remains. Results are also written to the render dir as mealfix-decode.txt.
 */
@RunWith(RenderRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class MealDecodeTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val dir get() = ImagePrep.tempDir(ctx.filesDir)
    private val report = StringBuilder()

    @Before fun only() { Assume.assumeTrue(System.getProperty("pulse.render") != null); resetFileProviderCache(); ImagePrep.wipeTemp(dir); dir.mkdirs() }


    /** FileProvider caches its path roots statically per authority; Robolectric gives every test a new data dir. */
    private fun resetFileProviderCache() = runCatching {
        val f = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (f.get(null) as MutableMap<*, *>).clear()
    }

    private fun res(name: String) = javaClass.classLoader!!.getResourceAsStream("mealfix/$name")!!.readBytes()
    private fun staged(name: String) = File(dir, "pick-$name").apply { writeBytes(res(name)) }

    private fun log(s: String) {
        report.appendLine(s)
        val out = File(System.getProperty("pulse.renderDir") ?: "build/renders").also { it.mkdirs() }
        File(out, "mealfix-decode.txt").appendText(s + "\n")
    }

    private fun out(name: String): Bitmap {
        val r = ImagePrep.prepare(staged(name))
        assertTrue("$name: $r", r is ImagePrep.Result.Ok)
        r as ImagePrep.Result.Ok
        assertEquals("image/jpeg", r.image.mime)
        assertFalse("$name keeps no EXIF/GPS", ImagePrep.hasMetadata(r.image.bytes))
        val b = BitmapFactory.decodeByteArray(r.image.bytes, 0, r.image.bytes.size)
        assertEquals(r.width, b.width); assertEquals(r.height, b.height)
        log("$name -> ${b.width}x${b.height} bytes=${r.image.bytes.size}")
        return b
    }

    private fun isRed(c: Int) = Color.red(c) > 150 && Color.blue(c) < 100
    private fun isBlue(c: Int) = Color.blue(c) > 150 && Color.red(c) < 100
    private fun isWhite(c: Int) = Color.red(c) > 200 && Color.green(c) > 200 && Color.blue(c) > 200
    private fun Bitmap.at(fx: Float, fy: Float) = getPixel((width * fx).toInt().coerceIn(0, width - 1), (height * fy).toInt().coerceIn(0, height - 1))

    @Test fun jpegPngWebp() {
        for (n in listOf("rb.jpg", "rb.png", "rb.webp")) {
            val b = out(n)
            assertEquals(n, 400, b.width); assertEquals(n, 200, b.height)
            assertTrue(n, isRed(b.at(0.2f, 0.5f))); assertTrue(n, isBlue(b.at(0.8f, 0.5f)))
        }
    }

    @Test fun exifRotations() {
        // 6 = rotate 90° CW: the left (red) half ends on top
        out("rb_o6_gps.jpg").let { assertEquals(200, it.width); assertEquals(400, it.height); assertTrue(isRed(it.at(0.5f, 0.2f))); assertTrue(isBlue(it.at(0.5f, 0.8f))) }
        // 8 = rotate 270° CW: red ends at the bottom
        out("rb_o8.jpg").let { assertEquals(200, it.width); assertEquals(400, it.height); assertTrue(isBlue(it.at(0.5f, 0.2f))); assertTrue(isRed(it.at(0.5f, 0.8f))) }
        // 3 = 180°: red on the right
        out("rb_o3.jpg").let { assertEquals(400, it.width); assertEquals(200, it.height); assertTrue(isBlue(it.at(0.2f, 0.5f))); assertTrue(isRed(it.at(0.8f, 0.5f))) }
    }

    @Test fun heic() {
        val d = ImagePrep.decodeUpright(staged("rb.heic"))
        log("rb.heic decode: $d")
        Assume.assumeTrue("this Robolectric build has no HEIF codec (needs the device's HEVC decoder)", d is ImagePrep.Decoded.Ok)
        out("rb.heic").let { assertEquals(400, it.width); assertTrue(isRed(it.at(0.2f, 0.5f))) }
        out("rb_o6.heic").let { assertEquals(200, it.width); assertEquals(400, it.height); assertTrue(isRed(it.at(0.5f, 0.2f))) }
    }

    @Test fun hugeRotatedPhoto() {
        val t0 = System.currentTimeMillis()
        val b = out("huge.jpg") // 8000×6000, orientation 6
        assertEquals(768, b.width); assertEquals(1024, b.height)
        log("huge.jpg ${System.currentTimeMillis() - t0} ms")
    }

    @Test fun transparentPngGoesWhiteNotBlack() {
        val b = out("alpha.png")
        assertTrue(isRed(b.at(0.2f, 0.5f))); assertTrue("transparent → white", isWhite(b.at(0.8f, 0.5f)))
    }

    @Test fun brokenFilesFailWithSpecificReasons() {
        val trunc = ImagePrep.prepare(staged("truncated.jpg"))
        log("truncated.jpg -> $trunc")
        assertTrue(trunc is ImagePrep.Result.Ok || trunc == ImagePrep.Result.Failed(ImagePrep.MSG_FORMAT))
        assertEquals(ImagePrep.Result.Failed(ImagePrep.MSG_FORMAT), ImagePrep.prepare(staged("fake.heic")))
        assertEquals(ImagePrep.Result.Failed(ImagePrep.MSG_FORMAT), ImagePrep.prepare(staged("random.bin")))
        assertEquals(ImagePrep.Result.Failed(ImagePrep.MSG_EMPTY), ImagePrep.prepare(staged("empty.jpg")))
        assertEquals(ImagePrep.Result.Failed(ImagePrep.MSG_READ), ImagePrep.prepare(File(dir, "missing.jpg")))
        assertEquals(Vision.MSG_TOO_BIG, (ImagePrep.decodeUpright(staged("rb.jpg").also { java.io.RandomAccessFile(it, "rw").use { f -> f.setLength(ImagePrep.MAX_SOURCE_BYTES + 1) } }) as ImagePrep.Decoded.Failed).reason)
    }

    @Test fun previewsAreSmallAndUpright() {
        val p = ImagePrep.preview(staged("huge.jpg"))!!
        assertEquals(288, p.width); assertEquals(384, p.height)
        val q = ImagePrep.preview(staged("rb_o6_gps.jpg"))!!
        assertEquals(192, q.width); assertEquals(384, q.height) // long side capped at 384
        assertTrue(isRed(q.at(0.5f, 0.2f))); assertTrue(isBlue(q.at(0.5f, 0.8f)))
    }

    @Test fun cameraPathEndToEnd() {
        // TakePicture target → FileProvider uri (what MealRoute hands the camera) → stage → prepare
        val shot = File(dir, "meal-cam.jpg").apply { writeBytes(res("rb_o6_gps.jpg")) }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", shot)
        val st = ImagePrep.stage(ctx, uri, dir) as ImagePrep.Staged.Ok
        assertFalse(st.copied)
        val r = ImagePrep.prepare(st.file) as ImagePrep.Result.Ok
        assertEquals(200, r.width); assertEquals(400, r.height)
        // the old v0.9 entry point (uri) now works too: it stages then decodes
        assertTrue(ImagePrep.prepare(ctx, uri) is ImagePrep.Result.Ok)
        assertTrue(ImagePrep.prepare(ctx, Uri.fromFile(shot)) is ImagePrep.Result.Ok)
        assertTrue("camera file kept for Retry", shot.isFile)
    }
}
