package com.deb.pulse.coach

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

/** v0.9 meal photo prep (pure parts): sizing, EXIF/GPS strip, orientation, temp-photo wipe. */
class ImagePrepTest {

    private fun seg(marker: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 2
        return byteArrayOf(0xFF.toByte(), marker.toByte(), (len shr 8).toByte(), len.toByte()) + payload
    }

    /**
     * A structurally valid baseline JPEG (SOI, APP0 JFIF, DQT, SOF0 w×h, DHT, SOS + scan bytes, EOI). android.jar has
     * no ImageIO, so the strip test checks segment structure, not pixels; real decoding is covered in device QA.
     */
    private fun jpeg(w: Int = 40, h: Int = 30): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        out.write(seg(0xE0, "JFIF\u0000".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(1, 1, 0, 0, 1, 0, 1, 0, 0)))
        out.write(seg(0xDB, byteArrayOf(0) + ByteArray(64) { 1 }))
        out.write(seg(0xC0, byteArrayOf(8, (h shr 8).toByte(), h.toByte(), (w shr 8).toByte(), w.toByte(), 1, 1, 0x11, 0)))
        out.write(seg(0xC4, byteArrayOf(0) + ByteArray(16).also { it[0] = 1 } + byteArrayOf(0)))
        out.write(seg(0xDA, byteArrayOf(1, 1, 0, 0, 63, 0)))
        out.write(byteArrayOf(0x12, 0x34, 0xFF.toByte(), 0x00, 0x56, 0xFF.toByte(), 0xD9.toByte()))   // scan data (stuffed FF00) + EOI
        return out.toByteArray()
    }

    /** Segment markers before start-of-scan. */
    private fun markers(b: ByteArray): List<Int> {
        val m = mutableListOf<Int>(); var i = 2
        while (i + 3 < b.size && b[i] == 0xFF.toByte()) {
            val k = b[i + 1].toInt() and 0xFF; m += k
            if (k == 0xDA) break
            i += 2 + (((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF))
        }
        return m
    }

    /** A fake APP1 Exif segment carrying a GPS tag string, inserted right after SOI (where cameras put it). */
    private fun withExif(src: ByteArray): ByteArray {
        val payload = "Exif\u0000\u0000GPSLatitude 12.9716N GPSLongitude 77.5946E Pixel 11".toByteArray(Charsets.ISO_8859_1)
        val len = payload.size + 2
        val seg = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), (len shr 8).toByte(), len.toByte()) + payload
        val com = "camera note".toByteArray().let { byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, (it.size + 2).toByte()) + it }
        return src.copyOfRange(0, 2) + seg + com + src.copyOfRange(2, src.size)
    }

    private fun ByteArray.containsAscii(s: String) = String(this, Charsets.ISO_8859_1).contains(s)

    @Test fun targetSizeKeepsAspectAndNeverUpscales() {
        assertEquals(ImagePrep.Size(1024, 768), ImagePrep.targetSize(4032, 3024))
        assertEquals(ImagePrep.Size(768, 1024), ImagePrep.targetSize(3024, 4032))
        assertEquals(ImagePrep.Size(800, 600), ImagePrep.targetSize(800, 600))
        assertEquals(ImagePrep.Size(1024, 1024), ImagePrep.targetSize(1024, 1024))
        assertEquals(ImagePrep.Size(1024, 34), ImagePrep.targetSize(3000, 100))
        assertEquals(ImagePrep.Size(1024, 1), ImagePrep.targetSize(20000, 5))
    }

    @Test fun sampleSizeKeepsDecodedLongSideAtLeastTarget() {
        assertEquals(1, ImagePrep.sampleSize(800, 600))
        assertEquals(2, ImagePrep.sampleSize(2048, 1536))
        assertEquals(2, ImagePrep.sampleSize(4032, 3024))       // 2016 ≥ 1024, 1008 < 1024
        assertEquals(8, ImagePrep.sampleSize(9000, 12000))
        listOf(1500 to 1000, 4000 to 3000, 12000 to 9000).forEach { (w, h) ->
            val s = ImagePrep.sampleSize(w, h); assertTrue(maxOf(w, h) / s >= 1024)
        }
    }

    @Test fun orientationTable() {
        assertEquals(0 to false, ImagePrep.rotationFor(1))
        assertEquals(90 to false, ImagePrep.rotationFor(6))
        assertEquals(180 to false, ImagePrep.rotationFor(3))
        assertEquals(270 to false, ImagePrep.rotationFor(8))
        assertEquals(0 to true, ImagePrep.rotationFor(2))
        assertEquals(0 to false, ImagePrep.rotationFor(0))
    }

    @Test fun stripRemovesExifGpsAndCommentsButKeepsTheImage() {
        val clean = jpeg()
        val dirty = withExif(clean)
        assertTrue(dirty.containsAscii("GPSLatitude")); assertTrue(ImagePrep.hasMetadata(dirty))
        assertEquals(listOf(0xE1, 0xFE, 0xE0, 0xDB, 0xC0, 0xC4, 0xDA), markers(dirty))
        val out = ImagePrep.stripMetadata(dirty)!!
        assertFalse(out.containsAscii("GPSLatitude")); assertFalse(out.containsAscii("Exif")); assertFalse(out.containsAscii("camera note"))
        assertFalse(ImagePrep.hasMetadata(out))
        assertEquals(listOf(0xE0, 0xDB, 0xC0, 0xC4, 0xDA), markers(out))
        assertEquals(0xD9, out.last().toInt() and 0xFF)
        assertArrayEquals(clean, out)                             // exactly the original without the added segments
        assertArrayEquals(clean, ImagePrep.stripMetadata(clean))  // idempotent on a clean file
    }

    @Test fun stripRejectsNonJpegAndBrokenHeaders() {
        assertNull(ImagePrep.stripMetadata(Vision.solidPng(4, 4, 1, 2, 3)))
        assertNull(ImagePrep.stripMetadata(byteArrayOf()))
        assertNull(ImagePrep.stripMetadata(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0x7F, 0x00, 1, 2)))  // length past end
        assertFalse(ImagePrep.isJpeg(Vision.solidPng(4, 4, 1, 2, 3)))
    }

    @Test fun wipeTempDeletesEveryPhoto() {
        val files = Files.createTempDirectory("pulse").toFile()
        val tmp = ImagePrep.tempDir(files).apply { mkdirs() }
        assertEquals(File(files, "logs/tmp"), tmp)
        File(tmp, "meal-1.jpg").writeBytes(jpeg()); File(tmp, "meal-2.jpg").writeBytes(jpeg())
        File(tmp, "sub").mkdirs(); File(tmp, "sub/meal-3.jpg").writeBytes(jpeg())
        val keep = File(files, "logs/keep.json").apply { writeText("{}") }
        assertEquals(3, ImagePrep.wipeTemp(tmp))
        assertTrue(tmp.isDirectory); assertEquals(0, tmp.listFiles()!!.size)
        assertTrue(keep.exists())                                 // only the temp dir is touched
        assertEquals(0, ImagePrep.wipeTemp(tmp))
        assertEquals(0, ImagePrep.wipeTemp(File(files, "missing")))
        files.deleteRecursively()
    }

    @Test fun deletePhotosAndWipeStale() {
        val root = Files.createTempDirectory("pulse-tmp").toFile()
        val tmp = ImagePrep.tempDir(root).apply { mkdirs() }   // v1.0 wave B: deletes only run inside a logs/tmp dir
        val a = File(tmp, "a.jpg").apply { writeBytes(jpeg()) }
        val b = File(tmp, "b.jpg").apply { writeBytes(jpeg()) }
        assertEquals(1, ImagePrep.deletePhotos(listOf(a, File(tmp, "nope.jpg")), tmp))
        assertFalse(a.exists())
        val now = b.lastModified() + 2 * 3_600_000
        val fresh = File(tmp, "c.jpg").apply { writeBytes(jpeg()); setLastModified(now - 60_000) }
        assertEquals(1, ImagePrep.wipeStale(tmp, nowMs = now))
        assertFalse(b.exists()); assertTrue(fresh.exists())
        root.deleteRecursively()
    }
}
