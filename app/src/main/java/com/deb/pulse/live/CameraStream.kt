package com.deb.pulse.live

import android.content.Context
import android.graphics.Bitmap
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.camera.view.PreviewView
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Camera for Pulse Live: a [Preview] on screen plus an [ImageAnalysis] streaming small JPEGs to the Live
 * session, throttled to [LiveProtocol.VIDEO_FPS] (1 FPS per the Live docs). Downscaled to 768 px / quality 70
 * so the upload stays tiny. Every [ImageProxy] is closed, including throttled ones.
 *
 * Safe against teardown races: once [close] is called, a late analyzer callback can never touch a shut-down
 * executor, and a late [bind] cannot re-attach. A single-camera device that rejects the requested lens falls
 * back to the other one instead of leaving a blank preview.
 */
class CameraStream(
    private val context: Context,
    private val lifecycleOwner: LifecycleOwner,
    private val previewView: PreviewView,
    private val onJpeg: (ByteArray) -> Unit,
) {
    private val baseExecutor = Executors.newSingleThreadExecutor()
    private val analysisExecutor = Executor { r -> if (!closed) runCatching { baseExecutor.execute(r) } }
    @Volatile private var closed = false
    @Volatile private var provider: ProcessCameraProvider? = null
    @Volatile private var previewUseCase: Preview? = null
    @Volatile private var analysisUseCase: ImageAnalysis? = null
    @Volatile private var lastSentAt = 0L

    suspend fun bind(front: Boolean) {
        if (closed) return
        val p = runCatching { ProcessCameraProvider.awaitInstance(context) }.getOrNull() ?: return
        if (closed) return
        provider = p
        withContext(Dispatchers.Main) {
            if (closed) return@withContext
            if (!attach(p, front)) attach(p, !front)
        }
    }

    private fun attach(p: ProcessCameraProvider, front: Boolean): Boolean {
        val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .build()
            .also { it.setAnalyzer(analysisExecutor) { proxy -> analyze(proxy) } }
        val selector = CameraSelector.Builder()
            .requireLensFacing(if (front) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK)
            .build()
        return runCatching {
            unbindInternal()
            p.bindToLifecycle(lifecycleOwner, selector, preview, analysis)
            previewUseCase = preview
            analysisUseCase = analysis
            true
        }.getOrDefault(false)
    }

    private fun analyze(proxy: ImageProxy) {
        try {
            if (closed) return
            val now = System.currentTimeMillis()
            if (now - lastSentAt < 1000L / LiveProtocol.VIDEO_FPS) return
            lastSentAt = now
            val bmp = proxy.toBitmap()
            val scaled = scaleToLongSide(bmp, 768)
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 70, out)
            if (scaled !== bmp) bmp.recycle()
            scaled.recycle()
            onJpeg(out.toByteArray())
        } catch (_: Throwable) {
        } finally {
            proxy.close()
        }
    }

    private fun scaleToLongSide(src: Bitmap, max: Int): Bitmap {
        val longSide = maxOf(src.width, src.height)
        if (longSide <= max) return src
        val k = max.toFloat() / longSide
        val w = (src.width * k).toInt().coerceAtLeast(1)
        val h = (src.height * k).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    private fun unbindInternal() {
        val p = provider ?: return
        previewUseCase?.let { runCatching { p.unbind(it) } }
        analysisUseCase?.let { runCatching { p.unbind(it) } }
        previewUseCase = null
        analysisUseCase = null
    }

    fun unbind() {
        unbindInternal()
    }

    fun close() {
        closed = true
        unbindInternal()
        runCatching { baseExecutor.shutdownNow() }
    }
}
