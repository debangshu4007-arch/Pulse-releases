package com.deb.pulse.coach

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream

/**
 * v0.9 meal photos before they leave the phone: decoded with a power-of-two sample size, rotated upright from the EXIF
 * orientation, scaled to ≤ 1024 px on the long side, re-encoded as JPEG q80. Re-encoding drops every metadata block
 * (EXIF, GPS, XMP, maker notes) and [stripMetadata] then removes any APP1/APP13/COM segment that could remain, so no
 * location or camera data is sent. Prepared bytes stay in memory only.
 *
 * v1.0 (meal-fix): every photo is staged as a file in `filesDir/logs/tmp` the moment it is picked ([stage]: Photo
 * Picker uris are copied while the grant is fresh, camera shots via the app's FileProvider are already there), then
 * decoded from that file ([decodeUpright]: ImageDecoder, HEIC ok, BitmapFactory fallback). Photos are kept until the
 * meal is saved or the user leaves the flow (never deleted on a failed estimate, so Retry works); [wipeStale] at
 * app start removes anything older than an hour.
 */
object ImagePrep {
    const val MAX_SIDE = 1024
    const val QUALITY = 80
    const val TMP_DIR = "logs/tmp"
    /** Refuse sources this large before decoding (a 200 MP RAW-ish JPEG would exhaust memory). */
    const val MAX_SOURCE_BYTES = 40L * 1024 * 1024
    const val MIME = "image/jpeg"

    data class Size(val w: Int, val h: Int)

    // -------------------------------------------------------------------------------------------- pure

    /** Long side ≤ [max], aspect kept, never upscaled, never 0. */
    fun targetSize(w: Int, h: Int, max: Int = MAX_SIDE): Size {
        require(w > 0 && h > 0) { "bad size ${w}x$h" }
        val long = maxOf(w, h)
        if (long <= max) return Size(w, h)
        val s = max.toDouble() / long
        return Size(maxOf(1, Math.round(w * s).toInt()), maxOf(1, Math.round(h * s).toInt()))
    }

    /** Largest power-of-two inSampleSize that keeps the decoded long side ≥ [max] (the final scale is exact). */
    fun sampleSize(w: Int, h: Int, max: Int = MAX_SIDE): Int {
        var s = 1
        val long = maxOf(w, h)
        while (long / (s * 2) >= max) s *= 2
        return s
    }

    /** EXIF orientation tag (1-8) → clockwise rotation in degrees and whether to mirror horizontally after rotating. */
    fun rotationFor(orientation: Int): Pair<Int, Boolean> = when (orientation) {
        2 -> 0 to true
        3 -> 180 to false
        4 -> 180 to true
        5 -> 90 to true
        6 -> 90 to false
        7 -> 270 to true
        8 -> 270 to false
        else -> 0 to false
    }

    fun isJpeg(b: ByteArray): Boolean = b.size > 3 && b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte()

    /** Marker bytes of the metadata segments [stripMetadata] removes: APP1 (EXIF/XMP, holds GPS), APP13 (IPTC), COM. */
    private val DROP = setOf(0xE1, 0xED, 0xFE)

    /**
     * Copies a JPEG without APP1/APP13/COM segments (APP0 JFIF, APP2 ICC and APP14 Adobe colour info are kept).
     * Everything from start-of-scan on is copied as is. Null when [jpeg] isn't a well-formed JPEG header.
     */
    fun stripMetadata(jpeg: ByteArray): ByteArray? {
        if (!isJpeg(jpeg)) return null
        val out = ByteArrayOutputStream(jpeg.size)
        out.write(0xFF); out.write(0xD8)
        var i = 2
        while (i + 1 < jpeg.size) {
            if (jpeg[i] != 0xFF.toByte()) return null
            val marker = jpeg[i + 1].toInt() and 0xFF
            if (marker == 0xFF) { i++; continue }                        // fill byte
            if (marker == 0xDA || marker == 0xD9) { out.write(jpeg, i, jpeg.size - i); return out.toByteArray() } // SOS / EOI
            if (marker == 0x01 || marker in 0xD0..0xD7) { out.write(jpeg, i, 2); i += 2; continue } // no length
            if (i + 3 >= jpeg.size) return null
            val len = ((jpeg[i + 2].toInt() and 0xFF) shl 8) or (jpeg[i + 3].toInt() and 0xFF)
            if (len < 2 || i + 2 + len > jpeg.size) return null
            if (marker !in DROP) out.write(jpeg, i, 2 + len)
            i += 2 + len
        }
        return null
    }

    /** True when the JPEG still carries an APP1 segment (EXIF or XMP) before the image data. */
    fun hasMetadata(jpeg: ByteArray): Boolean {
        if (!isJpeg(jpeg)) return false
        var i = 2
        while (i + 3 < jpeg.size && jpeg[i] == 0xFF.toByte()) {
            val m = jpeg[i + 1].toInt() and 0xFF
            if (m == 0xDA || m == 0xD9) return false
            if (m in DROP) return true
            val len = ((jpeg[i + 2].toInt() and 0xFF) shl 8) or (jpeg[i + 3].toInt() and 0xFF)
            if (len < 2) return false
            i += 2 + len
        }
        return false
    }

    fun tempDir(filesDir: File): File = File(filesDir, TMP_DIR)

    /**
     * v1.0 wave B: true when [dir] really is a `…/logs/tmp` scratch dir. Every delete below refuses to run anywhere
     * else, so a wrong path (a bad uri segment, a symlink, a caller passing filesDir) can never wipe real data.
     */
    fun isTmpDir(dir: File): Boolean = runCatching {
        val c = dir.canonicalFile
        c.name == "tmp" && c.parentFile?.name == "logs"
    }.getOrDefault(false)

    /** [f] resolves (symlinks and `..` followed) to a path strictly inside the scratch dir [dir]. */
    fun inTmp(f: File, dir: File): Boolean = runCatching {
        isTmpDir(dir) && f.canonicalPath.startsWith(dir.canonicalPath + File.separator)
    }.getOrDefault(false)

    /** Deletes one staged photo, only if it lives inside [dir] (`filesDir/logs/tmp`). */
    fun deleteStaged(f: File?, dir: File): Boolean = f != null && f.isFile && inTmp(f, dir) && f.delete()

    /** Deletes every file under [dir] (the dir itself stays); a no-op unless [dir] is a logs/tmp dir. Returns how many files were removed. */
    fun wipeTemp(dir: File): Int {
        if (!dir.isDirectory || !isTmpDir(dir)) return 0
        var n = 0
        dir.walkBottomUp().forEach { f ->
            if (f == dir || !inTmp(f, dir)) return@forEach   // a symlink pointing out of tmp is never followed into
            if (f.isFile) { if (f.delete()) n++ } else f.delete()
        }
        return n
    }

    /** Deletes these photo files (a finished meal's camera shots), only those inside [dir]. Returns how many were removed. */
    fun deletePhotos(files: List<File>, dir: File): Int = files.count { deleteStaged(it, dir) }

    /** App-start safety net: removes temp files older than [olderThanMs] (default 1 h) left by a crash mid-flow. */
    fun wipeStale(dir: File, olderThanMs: Long = 3_600_000, nowMs: Long = System.currentTimeMillis()): Int {
        if (!dir.isDirectory || !isTmpDir(dir)) return 0
        return dir.walkBottomUp().filter { it.isFile && inTmp(it, dir) && nowMs - it.lastModified() > olderThanMs }.count { it.delete() }
    }

    // -------------------------------------------------------------------------------------------- formats

    enum class Kind(val ext: String) { JPEG("jpg"), PNG("png"), WEBP("webp"), HEIF("heic"), AVIF("avif"), GIF("gif"), BMP("bmp"), UNKNOWN("img") }

    private val HEIF_BRANDS = setOf("heic", "heix", "hevc", "hevx", "heim", "heis", "mif1", "msf1", "miaf")

    /** File type from the first bytes (camera apps and the Photo Picker don't always give a trustworthy mime type). */
    fun sniff(h: ByteArray): Kind {
        fun at(i: Int) = h.getOrNull(i)?.toInt()?.and(0xFF) ?: -1
        fun str(from: Int, n: Int) = if (h.size >= from + n) String(h, from, n, Charsets.ISO_8859_1) else ""
        return when {
            at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF -> Kind.JPEG
            at(0) == 0x89 && str(1, 3) == "PNG" -> Kind.PNG
            str(0, 4) == "RIFF" && str(8, 4) == "WEBP" -> Kind.WEBP
            str(4, 4) == "ftyp" -> when (str(8, 4).lowercase()) {
                "avif", "avis" -> Kind.AVIF
                in HEIF_BRANDS -> Kind.HEIF
                else -> Kind.UNKNOWN
            }
            str(0, 4) == "GIF8" -> Kind.GIF
            str(0, 2) == "BM" -> Kind.BMP
            else -> Kind.UNKNOWN
        }
    }

    fun sniff(f: File): Kind = runCatching {
        f.inputStream().use { s -> val b = ByteArray(32); var n = 0; while (n < 32) { val r = s.read(b, n, 32 - n); if (r < 0) break; n += r }; sniff(b.copyOf(n)) }
    }.getOrDefault(Kind.UNKNOWN)

    /**
     * Copies [input] to [dest], stopping at [max] bytes. Returns the byte count, or -1 (and [dest] deleted) when the
     * source is larger than [max]. Never reads the whole photo into memory.
     */
    fun copyCapped(input: InputStream, dest: File, max: Long = MAX_SOURCE_BYTES): Long {
        var total = 0L
        dest.outputStream().use { out ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf); if (n < 0) break
                total += n
                if (total > max) { out.close(); dest.delete(); return -1 }
                out.write(buf, 0, n)
            }
        }
        return total
    }

    enum class Decoder { IMAGE_DECODER, BITMAP_FACTORY }

    /**
     * EXIF orientation still to apply by hand after a decode. BitmapFactory never applies it. ImageDecoder applies
     * it on API 30+ (hwui ImageDecoder reads the codec origin); on 28-29 that isn't guaranteed. For the 90°/270°
     * orientations the decoded size tells: if the long side moved compared with the raw (unrotated) bounds, it was
     * applied. Pure, unit-tested.
     */
    fun manualOrientation(decoder: Decoder, api: Int, orientation: Int, rawW: Int, rawH: Int, outW: Int, outH: Int): Int {
        if (orientation !in 2..8) return 1
        if (decoder == Decoder.BITMAP_FACTORY) return orientation
        val swaps = orientation in 5..8
        if (swaps && rawW > 0 && rawH > 0 && rawW != rawH && outW != outH) {
            val applied = (outW > outH) != (rawW > rawH)
            return if (applied) 1 else orientation
        }
        return if (api >= 30) 1 else orientation
    }

    // -------------------------------------------------------------------------------------------- user-facing reasons

    /** The file can't be opened or copied (permission lost, provider gone, cloud photo not downloaded). */
    const val MSG_READ = "Couldn't read that photo from your phone. Pick it again, or choose another one."
    const val MSG_EMPTY = "That photo came through empty. Take it again, or pick another one."
    /** It opened, but no decoder could turn it into pixels. */
    const val MSG_FORMAT = "Pulse couldn't decode that photo's format. Try another photo, or a screenshot of it."
    const val MSG_ENCODE = "Couldn't shrink that photo for sending. Try another one."
    val READ_MESSAGES = setOf(MSG_READ, MSG_EMPTY, MSG_FORMAT, MSG_ENCODE, Vision.MSG_TOO_BIG)

    // -------------------------------------------------------------------------------------------- Android

    sealed class Result {
        data class Ok(val image: VisionImage, val width: Int, val height: Int) : Result()
        data class Failed(val reason: String) : Result()
    }

    sealed class Staged {
        /** [copied] = Pulse made its own copy (Photo Picker / other app); false = it was already Pulse's camera file. */
        data class Ok(val file: File, val copied: Boolean) : Staged()
        data class Failed(val reason: String) : Staged()
    }

    private fun inside(f: File, dir: File): Boolean = runCatching { f.canonicalFile.parentFile == dir.canonicalFile }.getOrDefault(false)

    /** A uri that already points at a file in [dir]: Pulse's own FileProvider (camera shots) or a file:// uri. */
    fun ownFile(ctx: Context, uri: Uri, dir: File): File? = when {
        uri.scheme == "file" -> uri.path?.let(::File)?.takeIf { it.isFile && inside(it, dir) }
        uri.scheme == "content" && uri.authority == ctx.packageName + ".files" ->
            uri.lastPathSegment?.let { File(dir, it) }?.takeIf { it.isFile && inside(it, dir) }
        else -> null
    }

    /**
     * v1.0 fix: called the moment a photo is picked (still inside the picker result, while the read grant is fresh).
     * Copies a Photo Picker / document uri into [dir] (`filesDir/logs/tmp`) so every later step reads a plain file;
     * Pulse's own camera file is used in place. Must run off the main thread.
     */
    fun stage(ctx: Context, uri: Uri, dir: File = tempDir(ctx.filesDir)): Staged {
        dir.mkdirs()
        ownFile(ctx, uri, dir)?.let { return if (it.length() > 0) Staged.Ok(it, copied = false) else Staged.Failed(MSG_EMPTY) }
        val tmp = File(dir, "pick-${java.util.UUID.randomUUID()}.part")
        return try {
            val n = ctx.contentResolver.openInputStream(uri)?.use { copyCapped(it, tmp) } ?: return Staged.Failed(MSG_READ)
            when {
                n < 0 -> Staged.Failed(Vision.MSG_TOO_BIG)
                n == 0L -> { tmp.delete(); Staged.Failed(MSG_EMPTY) }
                else -> {
                    val f = File(dir, tmp.nameWithoutExtension + "." + sniff(tmp).ext)
                    if (tmp.renameTo(f)) Staged.Ok(f, copied = true) else Staged.Ok(tmp, copied = true)
                }
            }
        } catch (e: OutOfMemoryError) { tmp.delete(); Staged.Failed(Vision.MSG_TOO_BIG) }
        catch (e: Exception) { tmp.delete(); Staged.Failed(MSG_READ) } // SecurityException (grant lost), FileNotFound, IO
    }

    sealed class Decoded {
        data class Ok(val bitmap: Bitmap, val decoder: Decoder) : Decoded()
        data class Failed(val reason: String) : Decoded()
    }

    /**
     * Decodes [file] upright with its long side ≤ [maxSide]. ImageDecoder first (JPEG, PNG, WebP, HEIF/HEIC, AVIF on
     * 31+, software allocator so it can be transformed), then BitmapFactory with a power-of-two sample size. An
     * OutOfMemoryError retries BitmapFactory at a coarser sample before giving up.
     */
    fun decodeUpright(file: File, maxSide: Int = MAX_SIDE, api: Int = android.os.Build.VERSION.SDK_INT): Decoded {
        if (!file.isFile || !file.canRead()) return Decoded.Failed(MSG_READ)
        val len = file.length()
        if (len == 0L) return Decoded.Failed(MSG_EMPTY)
        if (len > MAX_SOURCE_BYTES) return Decoded.Failed(Vision.MSG_TOO_BIG)
        val orientation = runCatching {
            android.media.ExifInterface(file.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1)
        }.getOrNull() ?: 1
        val raw = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(file.path, raw) } // fills raw.outWidth/outHeight; the return is always null
        var oom = false
        for (d in Decoder.entries) {
            val bmp = try {
                when (d) {
                    Decoder.IMAGE_DECODER -> viaImageDecoder(file, maxSide)
                    Decoder.BITMAP_FACTORY -> viaBitmapFactory(file, raw.outWidth, raw.outHeight, maxSide)
                }
            } catch (e: OutOfMemoryError) { oom = true; null } catch (e: Exception) { null }
            if (bmp == null || bmp.width <= 0 || bmp.height <= 0) continue
            val o = manualOrientation(d, api, orientation, raw.outWidth, raw.outHeight, bmp.width, bmp.height)
            return try { Decoded.Ok(upright(bmp, o, maxSide), d) } catch (e: OutOfMemoryError) { Decoded.Failed(Vision.MSG_TOO_BIG) }
        }
        return Decoded.Failed(if (oom) Vision.MSG_TOO_BIG else MSG_FORMAT)
    }

    private fun viaImageDecoder(file: File, maxSide: Int): Bitmap? {
        val src = android.graphics.ImageDecoder.createSource(file)
        return android.graphics.ImageDecoder.decodeBitmap(src) { dec, info, _ ->
            dec.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            dec.isMutableRequired = false
            val s = info.size
            if (s.width > 0 && s.height > 0) dec.setTargetSampleSize(sampleSize(s.width, s.height, maxSide))
            dec.setOnPartialImageListener { true } // a truncated file still gives what was decoded
        }
    }

    private fun viaBitmapFactory(file: File, rawW: Int, rawH: Int, maxSide: Int): Bitmap? {
        val start = if (rawW > 0 && rawH > 0) sampleSize(rawW, rawH, maxSide) else 1
        return withOomRetry(start) { s ->
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.ARGB_8888 })
        }
    }

    /**
     * OOM downsample path: calls [decode] with [start], doubling the sample size after each OutOfMemoryError, up to
     * [attempts] tries; rethrows OutOfMemoryError when every try ran out of memory (decodeUpright → MSG_TOO_BIG).
     */
    internal fun <T> withOomRetry(start: Int, attempts: Int = 3, decode: (Int) -> T?): T? {
        var sample = start.coerceAtLeast(1)
        repeat(attempts) {
            try { return decode(sample) } catch (e: OutOfMemoryError) { sample *= 2 }
        }
        throw OutOfMemoryError("decode")
    }

    /** One matrix for mirror + rotation + uniform scale to ≤ [maxSide]; transparent pixels go white (JPEG has no alpha). */
    private fun upright(src: Bitmap, orientation: Int, maxSide: Int): Bitmap {
        val (deg, mirror) = rotationFor(orientation)
        val upW = if (deg % 180 != 0) src.height else src.width
        val upH = if (deg % 180 != 0) src.width else src.height
        val t = targetSize(upW, upH, maxSide)
        val s = maxOf(t.w, t.h).toFloat() / maxOf(upW, upH)
        var out = src
        if (deg != 0 || mirror || s != 1f) {
            // rotate, then mirror (EXIF 5 = rotate 90 + flip = transpose, 7 = rotate 270 + flip = transverse; as Glide does)
            val m = Matrix().apply { postScale(s, s); if (deg != 0) postRotate(deg.toFloat()); if (mirror) postScale(-1f, 1f) }
            out = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
            if (out !== src) src.recycle()
        }
        if (out.hasAlpha()) {
            val flat = Bitmap.createBitmap(out.width, out.height, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(flat).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(out, 0f, 0f, null) }
            out.recycle(); out = flat
        }
        return out
    }

    /** A staged photo file → upright JPEG ≤ 1024 px without metadata, in memory. */
    fun prepare(file: File, api: Int = android.os.Build.VERSION.SDK_INT): Result = when (val d = decodeUpright(file, MAX_SIDE, api)) {
        is Decoded.Failed -> Result.Failed(d.reason)
        is Decoded.Ok -> encode(d.bitmap)
    }

    /** Small upright preview (≤ [maxSide]) for the photo slots; never written to disk. */
    fun preview(file: File, maxSide: Int = 384): Bitmap? = (decodeUpright(file, maxSide) as? Decoded.Ok)?.bitmap

    /** A uri → staged into `filesDir/logs/tmp`, then [prepare]d. The flow stages on pick instead and keeps the file. */
    fun prepare(ctx: Context, uri: Uri): Result = when (val s = stage(ctx, uri)) {
        is Staged.Failed -> Result.Failed(s.reason)
        is Staged.Ok -> prepare(s.file)
    }

    /** Same for bytes already in memory (share intents). */
    fun prepare(bytes: ByteArray): Result = runCatching {
        if (bytes.isEmpty()) return Result.Failed(MSG_EMPTY)
        if (bytes.size > MAX_SOURCE_BYTES) return Result.Failed(Vision.MSG_TOO_BIG)
        val orientation = runCatching { android.media.ExifInterface(bytes.inputStream()).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) }.getOrNull() ?: 1
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return Result.Failed(MSG_FORMAT)
        val opts = BitmapFactory.Options().apply { inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight) }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return Result.Failed(MSG_FORMAT)
        encode(upright(bmp, orientation, MAX_SIDE))
    }.getOrElse { Result.Failed(if (it is OutOfMemoryError) Vision.MSG_TOO_BIG else MSG_FORMAT) }

    private fun encode(out: Bitmap): Result {
        val bos = ByteArrayOutputStream()
        val ok = runCatching { out.compress(Bitmap.CompressFormat.JPEG, QUALITY, bos) }.getOrDefault(false)
        val w = out.width; val h = out.height
        out.recycle()
        if (!ok) return Result.Failed(MSG_ENCODE)
        val clean = stripMetadata(bos.toByteArray()) ?: return Result.Failed(MSG_ENCODE)
        return Result.Ok(VisionImage(MIME, clean), w, h)
    }
}
