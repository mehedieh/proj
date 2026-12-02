package com.mehedi.fndrcam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * One multiple-exposure sequence (in-camera double exposure, as on Canon / Sony bodies).
 *
 * Each shot's camera JPEG is kept in the app cache. The first frame defines the geometry: later
 * frames shot with another lens, the front camera, another resolution or with the phone turned
 * are aligned to it once (rotated, centre-cropped and scaled to cover it), so they all share one
 * size and orientation. When the last frame arrives the frames are blended at full resolution
 * in [PhotoProcessor.render] (blend first, then the look, like film) and saved once.
 *
 * Thread-safety: frames arrive on the camera's processing thread; undo / finish / discard come
 * from the UI and run on [worker]. Every state change is @Synchronized.
 */
class MultiExposure(ctx: Context, mode: BlendMode, target: Int) {

    /** Blend mode; may change mid-sequence (the preview and the final blend follow it). */
    @Volatile var mode: BlendMode = mode
        private set
    /** Number of exposures that completes the sequence (2–9). */
    @Volatile var target: Int = target.coerceIn(2, 9)
        private set

    /** frames so far, target, small upright preview of the blend (null when no frames) */
    var onChanged: ((count: Int, target: Int, ghost: Bitmap?) -> Unit)? = null

    private val app = ctx.applicationContext
    private val dir = File(app.cacheDir, "multiexp").apply { mkdirs() }
    private val files = ArrayList<File>()
    private var w0 = 0
    private var h0 = 0
    private var rot0 = 0
    private var firstMeta: PhotoProcessor.Meta? = null
    private var lastSpec: CameraGLView.CaptureSpec? = null
    private val stamp = System.currentTimeMillis()
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile var closed = false
        private set

    /** Frames held. Not synchronized: the UI reads it while a blend may hold the lock for seconds. */
    @Volatile var count: Int = 0
        private set

    class Result(val uri: Uri?, val error: String?)

    companion object {
        fun clearCache(ctx: Context) {
            File(ctx.cacheDir, "multiexp").listFiles()?.forEach { it.delete() }
        }
    }

    /**
     * Adds one camera JPEG. Returns the saved photo when this frame completes the sequence,
     * an empty result (both null) when more frames are expected, or an error.
     */
    @Synchronized
    fun addFrame(bytes: ByteArray, meta: PhotoProcessor.Meta, spec: CameraGLView.CaptureSpec): Result {
        if (closed) return Result(null, "Multiple exposure was closed")
        // a sequence whose blend failed stays full: finish / undo / discard it rather than adding frames
        if (files.size >= target) return Result(null, "Sequence is full: tap the ME badge to finish, undo or discard")
        val rot = ExposureBlend.normRot(PhotoProcessor.exifRotation(bytes))
        val dims = PhotoProcessor.jpegSize(bytes)
        val aligned: ByteArray
        if (files.isEmpty()) {
            w0 = dims[0]; h0 = dims[1]; rot0 = rot
            firstMeta = meta
            aligned = bytes
        } else {
            aligned = if (dims[0] == w0 && dims[1] == h0 && rot == rot0) bytes
                      else align(bytes, rot, dims[0], dims[1])
        }
        if (spec.keepOriginal) {
            // every source frame as shot (Canon: "Save source imgs: All images")
            PhotoProcessor.saveCameraJpeg(app, bytes, meta.copy(look = "ME SOURCE ${files.size + 1}"),
                "ME_${stamp}_${files.size + 1}", PhotoProcessor.ORIGINALS)
        }
        val f = File(dir, "me_${stamp}_${files.size}.jpg")
        f.writeBytes(aligned)
        files.add(f)
        count = files.size
        lastSpec = spec
        if (files.size >= target) return composeAndSave()
        notifyChanged()
        return Result(null, null)
    }

    private fun run(task: () -> Unit) {
        try { worker.execute(task) } catch (e: java.util.concurrent.RejectedExecutionException) { /* already closed */ }
    }

    /** Changes blend mode and frame count; the count never drops to or below the frames already shot. */
    fun configure(newMode: BlendMode, newTarget: Int) = run {
        synchronized(this) {
            if (closed) return@synchronized
            mode = newMode
            target = newTarget.coerceIn(maxOf(2, files.size + 1), 9)
            notifyChanged()
        }
    }

    /** Removes the last frame (the "oops" button). */
    fun undo(done: () -> Unit) = run {
        synchronized(this) {
            if (!closed && files.isNotEmpty()) files.removeAt(files.size - 1).delete()
            count = files.size
            notifyChanged()
        }
        done()
    }

    /** Saves what has been shot so far (needs at least two frames). */
    fun finishNow(done: (Result) -> Unit) = run {
        val r = synchronized(this) {
            if (closed) Result(null, "Multiple exposure was closed")
            else if (files.size < 2) Result(null, "Take at least two exposures first")
            else composeAndSave()
        }
        done(r)
    }

    /** Drops the sequence. Source frames already saved to Originals stay there. */
    fun discard() = run {
        synchronized(this) { close() }
    }

    private fun close() {
        closed = true
        for (f in files) f.delete()
        files.clear()
        count = 0
        onChanged?.invoke(0, target, null)
        worker.shutdown()
    }

    private fun composeAndSave(): Result {
        val spec = lastSpec ?: return Result(null, "Nothing to save")
        val meta0 = firstMeta ?: return Result(null, "Nothing to save")
        return try {
            val frames = files.map { it.readBytes() }
            val lut = spec.lutSource?.let { LutTable.load(app, it) }
            val bmp = PhotoProcessor.render(frames[0], rot0, spec.aspectLong, spec.aspectShort, lut, spec.fx,
                extra = frames.drop(1), blend = mode)
            val meta = meta0.copy(look = "${spec.lookName} · MULTIPLE EXPOSURE ×${frames.size} ${mode.label}")
            val uri = PhotoProcessor.saveJpeg(app, bmp, meta, PhotoProcessor.newBaseName() + "_ME", cameraJpeg = frames[0])
            bmp.recycle()
            close()
            if (uri == null) Result(null, "Could not save the photo") else Result(uri, null)
        } catch (e: OutOfMemoryError) {
            // keep the frames: the user can undo one or lower the resolution and finish later
            notifyChanged()
            Result(null, "Not enough memory to blend ${files.size} frames at this resolution")
        } catch (e: Exception) {
            e.printStackTrace()
            notifyChanged()
            Result(null, "Multiple exposure failed")
        }
    }

    /**
     * Brings a frame shot with a different size or orientation onto the first frame's geometry:
     * upright it, scale it to cover the first frame's upright frame (centre crop), and turn it
     * back into the first frame's sensor orientation. Encoded at JPEG 100.
     */
    private fun align(bytes: ByteArray, rot: Int, sw: Int, sh: Int): ByteArray {
        val turned0 = rot0 == 90 || rot0 == 270
        val uw = if (turned0) h0 else w0          // first frame, upright
        val uh = if (turned0) w0 else h0
        val turned = rot == 90 || rot == 270
        val suw = if (turned) sh else sw          // this frame, upright
        val suh = if (turned) sw else sh
        val cover = maxOf(uw.toFloat() / suw, uh.toFloat() / suh)
        // decode no larger than needed (power-of-two sampling keeps it fast and light)
        var sample = 1
        while (cover * sample * 2 <= 1f) sample *= 2
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 })
            ?: throw IllegalStateException("Could not read an exposure")
        try {
            val bw = src.width
            val bh = src.height
            val m = Matrix()
            quarterTurn(m, rot, bw, bh)                                  // -> upright
            val buw = if (turned) bh else bw
            val buh = if (turned) bw else bh
            val s = maxOf(uw.toFloat() / buw, uh.toFloat() / buh)
            m.postScale(s, s)
            m.postTranslate((uw - buw * s) / 2f, (uh - buh * s) / 2f)    // cover the first frame
            quarterTurn(m, (360 - rot0) % 360, uw, uh)                   // -> first frame's sensor space
            val out = Bitmap.createBitmap(w0, h0, Bitmap.Config.ARGB_8888)
            try {
                Canvas(out).drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG))
                val bos = ByteArrayOutputStream(w0 * h0 / 2)
                out.compress(Bitmap.CompressFormat.JPEG, PhotoProcessor.JPEG_Q, bos)
                return bos.toByteArray()
            } finally {
                out.recycle()
            }
        } finally {
            src.recycle()
        }
    }

    /** Appends a clockwise quarter turn of a [w]×[h] image to [m], keeping it at the origin. */
    private fun quarterTurn(m: Matrix, rot: Int, w: Int, h: Int) {
        when (ExposureBlend.normRot(rot)) {
            90 -> { m.postRotate(90f); m.postTranslate(h.toFloat(), 0f) }
            180 -> { m.postRotate(180f); m.postTranslate(w.toFloat(), h.toFloat()) }
            270 -> { m.postRotate(270f); m.postTranslate(0f, w.toFloat()) }
        }
    }

    /** Small upright blend of the frames so far, for the viewfinder overlay. */
    private fun ghost(): Bitmap? {
        if (files.isEmpty()) return null
        var sample = 1
        while (maxOf(w0, h0) / (sample * 2) >= 1200) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        var gw = 0
        var gh = 0
        val layers = ArrayList<IntArray>()
        for (f in files) {
            val b = BitmapFactory.decodeFile(f.path, opts) ?: continue
            if (layers.isEmpty()) { gw = b.width; gh = b.height }
            val p = IntArray(gw * gh)
            b.getPixels(p, 0, gw, 0, 0, minOf(gw, b.width), minOf(gh, b.height))
            b.recycle()
            layers.add(p)
        }
        if (layers.isEmpty()) return null
        val px = layers[0]
        ExposureBlend.blend(mode, layers, px.size, px)
        val sensor = Bitmap.createBitmap(px, gw, gh, Bitmap.Config.ARGB_8888)
        if (rot0 == 0) return sensor
        val m = Matrix().apply { postRotate(rot0.toFloat()) }
        val up = Bitmap.createBitmap(sensor, 0, 0, gw, gh, m, true)
        if (up !== sensor) sensor.recycle()
        return up
    }

    private fun notifyChanged() {
        val g = try { ghost() } catch (e: Throwable) { e.printStackTrace(); null }
        onChanged?.invoke(files.size, target, g)
    }
}
