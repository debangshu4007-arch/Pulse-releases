package com.deb.pulse.ui.theme

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Local image -> seed colours for [ImageTheme] (no network, nothing uploaded). The picked image is decoded straight
 * from its content URI at ≤ 256 px (ImageDecoder handles JPEG / PNG / WebP / HEIF on API 28+; BitmapFactory is the
 * fallback), quantised with androidx.palette (MMCQ, up to 16 swatches, default filters cleared so the true dominant
 * dark / light colour is kept for the neutrals), and a 160 px thumbnail is written for the picker card. The photo
 * itself is never stored.
 */
object ImagePalette {

    const val THUMB_DIR = "theme"
    const val PENDING = "custom_pending.jpg"
    const val CURRENT = "custom.jpg"

    class Extracted(val seeds: List<Seed>, val thumbnail: Bitmap)

    suspend fun extract(context: Context, uri: Uri): Result<Extracted> = withContext(Dispatchers.IO) {
        runCatching {
            val bmp = decode(context, uri) ?: error("Couldn't read that image")
            val seeds = seedsOf(bmp)
            check(seeds.isNotEmpty()) { "No colours found" }
            val thumb = scaled(bmp, 160)
            if (thumb !== bmp) bmp.recycle()
            Extracted(seeds, thumb)
        }
    }

    fun seedsOf(bmp: Bitmap): List<Seed> {
        val p = Palette.from(bmp).maximumColorCount(16).clearFilters().generate()
        return p.swatches.sortedByDescending { it.population }.map { Seed(Color(it.rgb).copy(alpha = 1f), it.population) }
    }

    private fun decode(context: Context, uri: Uri, target: Int = 256): Bitmap? {
        val viaDecoder = runCatching {
            val src = ImageDecoder.createSource(context.contentResolver, uri)
            ImageDecoder.decodeBitmap(src) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE // Palette reads pixels; hardware bitmaps can't be read
                val s = info.size
                val k = max(s.width, s.height).toFloat() / target
                if (k > 1f) d.setTargetSize((s.width / k).roundToInt().coerceAtLeast(1), (s.height / k).roundToInt().coerceAtLeast(1))
            }
        }.getOrNull()
        if (viaDecoder != null) return viaDecoder
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= target) sample *= 2
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
        }.getOrNull()
    }

    private fun scaled(b: Bitmap, px: Int): Bitmap {
        val k = max(b.width, b.height).toFloat() / px
        if (k <= 1f) return b
        return Bitmap.createScaledBitmap(b, (b.width / k).roundToInt().coerceAtLeast(1), (b.height / k).roundToInt().coerceAtLeast(1), true)
    }

    private fun dir(context: Context) = File(context.filesDir, THUMB_DIR).apply { mkdirs() }

    /** Writes the preview thumbnail (kept only if the user applies the theme). */
    suspend fun savePending(context: Context, thumb: Bitmap) = withContext(Dispatchers.IO) {
        runCatching { File(dir(context), PENDING).outputStream().use { thumb.compress(Bitmap.CompressFormat.JPEG, 88, it) } }
    }

    /** Promotes the pending thumbnail to the applied one; returns its [ThemeConfig.imageRef]. */
    suspend fun commitPending(context: Context): String? = withContext(Dispatchers.IO) {
        val p = File(dir(context), PENDING)
        val c = File(dir(context), CURRENT)
        if (p.exists() && (p.renameTo(c) || runCatching { p.copyTo(c, overwrite = true); p.delete() }.isSuccess)) CURRENT else null
    }

    suspend fun discardPending(context: Context) = withContext(Dispatchers.IO) { File(dir(context), PENDING).delete() }

    suspend fun deleteAll(context: Context) = withContext(Dispatchers.IO) { dir(context).deleteRecursively() }

    suspend fun loadThumb(context: Context, ref: String?): Bitmap? = if (ref == null) null else withContext(Dispatchers.IO) {
        runCatching { BitmapFactory.decodeFile(File(dir(context), ref).path) }.getOrNull()
    }
}
