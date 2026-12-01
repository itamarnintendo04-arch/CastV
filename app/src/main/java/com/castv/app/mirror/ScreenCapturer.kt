package com.castv.app.mirror

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.Display
import com.castv.app.model.MirrorSettings
import java.io.ByteArrayOutputStream

/**
 * Captures the screen through MediaProjection into an ImageReader and emits JPEG frames,
 * throttled to [MirrorSettings.fps]. The newest screen content is always the one encoded.
 */
class ScreenCapturer(
    private val context: Context,
    private val projection: MediaProjection,
    private val settings: MirrorSettings,
    private val onFrame: (ByteArray) -> Unit,
    private val onStopped: () -> Unit,
) {
    private val thread = HandlerThread("castv-capture").apply { start() }
    private val handler = Handler(thread.looper)

    private var reader: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var width = 0
    private var height = 0

    private var buffer: Bitmap? = null   // raw copy (may include row padding)
    private var dirty = false
    private var encodeScheduled = false
    private var lastEncodeAt = 0L
    private val frameIntervalMs = 1000L / settings.fps.coerceIn(1, 60)
    private val out = ByteArrayOutputStream(256 * 1024)
    @Volatile private var released = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            handler.post { releaseInternal() }
            onStopped()
        }
    }

    fun start() {
        projection.registerCallback(projectionCallback, handler)
        handler.post {
            val (w, h, dpi) = computeSize()
            width = w
            height = h
            val r = newReader(w, h)
            reader = r
            display = projection.createVirtualDisplay(
                "CastV", w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                r.surface, null, handler,
            )
        }
    }

    /** Call when the device rotates so the stream follows orientation. */
    fun onConfigurationChanged() {
        handler.post {
            if (released) return@post
            val (w, h, dpi) = computeSize()
            if (w == width && h == height) return@post
            width = w
            height = h
            val old = reader
            val r = newReader(w, h)
            reader = r
            display?.resize(w, h, dpi)
            display?.surface = r.surface
            old?.close()
            buffer = null
        }
    }

    fun stop() {
        handler.post { releaseInternal() }
        runCatching { projection.unregisterCallback(projectionCallback) }
        runCatching { projection.stop() }
    }

    private fun newReader(w: Int, h: Int): ImageReader =
        ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3).apply {
            setOnImageAvailableListener({ onImageAvailable(it) }, handler)
        }

    private fun onImageAvailable(r: ImageReader) {
        if (released || r !== reader) {
            runCatching { r.acquireLatestImage()?.close() }
            return
        }
        val image = runCatching { r.acquireLatestImage() }.getOrNull() ?: return
        try {
            val plane = image.planes[0]
            val pixelStride = plane.pixelStride
            val rowPadding = plane.rowStride - pixelStride * image.width
            val bw = image.width + rowPadding / pixelStride
            var b = buffer
            if (b == null || b.width != bw || b.height != image.height) {
                b?.recycle()
                b = Bitmap.createBitmap(bw, image.height, Bitmap.Config.ARGB_8888)
                buffer = b
            }
            plane.buffer.rewind()
            b!!.copyPixelsFromBuffer(plane.buffer)
            dirty = true
        } catch (_: Exception) {
        } finally {
            image.close()
        }
        scheduleEncode()
    }

    private fun scheduleEncode() {
        if (encodeScheduled) return
        encodeScheduled = true
        val wait = (lastEncodeAt + frameIntervalMs - SystemClock.uptimeMillis()).coerceAtLeast(0)
        handler.postDelayed({ encode() }, wait)
    }

    private fun encode() {
        encodeScheduled = false
        if (released || !dirty) return
        val b = buffer ?: return
        dirty = false
        lastEncodeAt = SystemClock.uptimeMillis()
        val src = if (b.width != width) Bitmap.createBitmap(b, 0, 0, width.coerceAtMost(b.width), b.height) else b
        out.reset()
        out.write(FRAME_VIDEO.toInt()) // packet type prefix, see receiver/index.html
        src.compress(Bitmap.CompressFormat.JPEG, settings.quality.coerceIn(20, 95), out)
        if (src !== b) src.recycle()
        onFrame(out.toByteArray())
    }

    private fun releaseInternal() {
        if (released) return
        released = true
        runCatching { display?.release() }
        runCatching { reader?.close() }
        display = null
        reader = null
        buffer?.recycle()
        buffer = null
        thread.quitSafely()
    }

    private fun computeSize(): Triple<Int, Int, Int> {
        val dm = context.getSystemService(DisplayManager::class.java)
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        dm.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
        val longest = maxOf(metrics.widthPixels, metrics.heightPixels).toFloat()
        val scale = (settings.maxSize / longest).coerceAtMost(1f)
        val w = ((metrics.widthPixels * scale).toInt() / 2) * 2
        val h = ((metrics.heightPixels * scale).toInt() / 2) * 2
        return Triple(w.coerceAtLeast(2), h.coerceAtLeast(2), metrics.densityDpi)
    }

    companion object {
        const val FRAME_VIDEO: Byte = 1
    }
}
