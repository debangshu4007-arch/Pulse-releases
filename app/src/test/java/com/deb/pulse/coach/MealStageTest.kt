package com.deb.pulse.coach

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileNotFoundException

/**
 * v1.0 meal-fix, real device paths without pixels (legacy graphics, runs in the normal suite):
 * - camera: TakePicture target in filesDir/logs/tmp → the app's single FileProvider (${applicationId}.files,
 *   pulse_file_paths.xml `files-path logs/tmp/`) → staged in place, readable through the provider;
 * - Photo Picker: a content:// uri from another provider is copied byte for byte into logs/tmp on pick;
 * - grant lost / provider gone / empty file → a specific reason, never a crash; nothing half-copied is left.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MealStageTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val dir get() = ImagePrep.tempDir(ctx.filesDir)
    private fun res(name: String) = javaClass.classLoader!!.getResourceAsStream("mealfix/$name")!!.readBytes()

    /** Stand-in for the system Photo Picker provider (content://media/picker/…): serves [served] or fails like it. */
    class PickerProvider : ContentProvider() {
        companion object { var served: File? = null; var mode = "ok" }
        override fun onCreate() = true
        override fun openFile(uri: Uri, m: String): ParcelFileDescriptor = when (mode) {
            "grant-lost" -> throw SecurityException("Permission Denial: reading com.android.providers.media.photopicker uri requires grant")
            "gone" -> throw FileNotFoundException("No item at $uri")
            else -> ParcelFileDescriptor.open(served!!, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        override fun getType(uri: Uri) = "image/*"
        override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }


    /** FileProvider caches its path roots statically per authority; Robolectric gives every test a new data dir. */
    private fun resetFileProviderCache() = runCatching {
        val f = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }
        (f.get(null) as MutableMap<*, *>).clear()
    }

    private val pickerAuthority = "media.picker.test"
    private fun pickerUri(id: Int) = Uri.parse("content://$pickerAuthority/picker/0/com.android.providers.media.photopicker/media/$id")

    @Before fun setUp() {
        resetFileProviderCache()
        ImagePrep.wipeTemp(dir)
        PickerProvider.mode = "ok"
        Robolectric.buildContentProvider(PickerProvider::class.java).create(ProviderInfo().apply { authority = pickerAuthority; grantUriPermissions = true })
    }

    @Test fun cameraShotThroughTheAppFileProvider() {
        val shot = File(dir.also { it.mkdirs() }, "meal-abc.jpg").apply { writeBytes(res("rb_o6_gps.jpg")) }
        val authority = ctx.packageName + ".files"
        assertEquals(authority, com.deb.pulse.data.PulseFiles.authority(ctx))
        val uri = FileProvider.getUriForFile(ctx, authority, shot)
        assertEquals("content", uri.scheme); assertEquals(authority, uri.authority)
        assertEquals(listOf("log_tmp", "meal-abc.jpg"), uri.pathSegments)
        // the camera app writes through this uri; Pulse reads it back through the same provider
        ctx.contentResolver.openOutputStream(uri, "w")!!.use { it.write(res("rb.jpg")) }
        assertTrue(ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }.contentEquals(res("rb.jpg")))
        val st = ImagePrep.stage(ctx, uri, dir)
        assertTrue(st.toString(), st is ImagePrep.Staged.Ok)
        st as ImagePrep.Staged.Ok
        assertFalse("camera file used in place", st.copied)
        assertEquals(shot.canonicalPath, st.file.canonicalPath)
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test fun cancelledCameraLeavesAnEmptyFileThatIsRefused() {
        val shot = File(dir.also { it.mkdirs() }, "meal-empty.jpg").apply { writeBytes(ByteArray(0)) }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", shot)
        assertEquals(ImagePrep.Staged.Failed(ImagePrep.MSG_EMPTY), ImagePrep.stage(ctx, uri, dir))
    }

    @Test fun photoPickerUriIsCopiedOnPick() {
        for ((i, name) in listOf("rb.jpg", "rb.heic", "rb.png", "rb.webp", "huge.jpg").withIndex()) {
            val src = File(ctx.cacheDir, "picker-$name").apply { writeBytes(res(name)) }
            PickerProvider.served = src
            val st = ImagePrep.stage(ctx, pickerUri(1000 + i), dir)
            assertTrue("$name: $st", st is ImagePrep.Staged.Ok)
            st as ImagePrep.Staged.Ok
            assertTrue(st.copied)
            assertTrue(name, st.file.readBytes().contentEquals(res(name)))
            assertEquals(dir.canonicalPath, st.file.parentFile!!.canonicalPath)
            assertEquals(ImagePrep.sniff(res(name)).ext, st.file.extension)
            // the picker grant can go away later; the staged copy doesn't care
            src.delete()
            assertTrue(st.file.isFile)
        }
        assertEquals(5, dir.listFiles()!!.count { it.name.startsWith("pick-") })
        assertEquals(0, dir.listFiles()!!.count { it.name.endsWith(".part") })
    }

    @Test fun lostGrantOrMissingItemGivesReadReason() {
        PickerProvider.mode = "grant-lost"
        assertEquals(ImagePrep.Staged.Failed(ImagePrep.MSG_READ), ImagePrep.stage(ctx, pickerUri(1), dir))
        PickerProvider.mode = "gone"
        assertEquals(ImagePrep.Staged.Failed(ImagePrep.MSG_READ), ImagePrep.stage(ctx, pickerUri(2), dir))
        assertEquals(ImagePrep.Staged.Failed(ImagePrep.MSG_READ), ImagePrep.stage(ctx, Uri.parse("content://no.such.provider/x/1"), dir))
        assertEquals(0, dir.listFiles()?.size ?: 0)
        PickerProvider.mode = "ok"
        PickerProvider.served = File(ctx.cacheDir, "empty").apply { writeBytes(ByteArray(0)) }
        assertEquals(ImagePrep.Staged.Failed(ImagePrep.MSG_EMPTY), ImagePrep.stage(ctx, pickerUri(3), dir))
        assertEquals(0, dir.listFiles()?.size ?: 0)
    }

    @Test fun ownFileNeverEscapesTheTempDir() {
        val outside = File(ctx.filesDir, "secret.jpg").apply { writeBytes(res("rb.jpg")) }
        assertEquals(null, ImagePrep.ownFile(ctx, Uri.fromFile(outside), dir))
        val inside = File(dir.also { it.mkdirs() }, "meal-x.jpg").apply { writeBytes(res("rb.jpg")) }
        assertEquals(inside.canonicalPath, ImagePrep.ownFile(ctx, Uri.fromFile(inside), dir)!!.canonicalPath)
        assertEquals(null, ImagePrep.ownFile(ctx, Uri.parse("content://${ctx.packageName}.files/log_tmp/..%2Fsecret.jpg"), dir))
    }

    @Test fun staleWipeKeepsFreshPhotos() {
        val fresh = File(dir.also { it.mkdirs() }, "pick-fresh.jpg").apply { writeBytes(res("rb.jpg")) }
        val old = File(dir, "pick-old.jpg").apply { writeBytes(res("rb.jpg")); setLastModified(System.currentTimeMillis() - 2 * 3_600_000) }
        assertEquals(1, ImagePrep.wipeStale(dir))
        assertTrue(fresh.isFile); assertFalse(old.exists())
    }
}
