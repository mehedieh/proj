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
 * Long-exposure stacking accumulation, as a named shortcut over [BlendMode]:
 * [BLUR] averages every frame (motion blur / ICM — moving subjects smear,
 * still ones stay), [TRAILS] keeps the brightest pixel per position
 * (light trails / star trails — bright paths accumulate, dark sky stays dark).
 * Selecting one simply sets the matching blend mode in [MeParams]; all other
 * blend modes remain available for creative multiple exposure.
 */
enum class StackMode(val label: String, val blendMode: BlendMode) {
    BLUR("MOTION BLUR", BlendMode.AVERAGE),
    TRAILS("LIGHT TRAILS", BlendMode.BRIGHT);

    companion object {
        /** The stack mode a blend mode corresponds to, or null for creative blends. */
        fun fromBlendMode(mode: BlendMode): StackMode? = entries.firstOrNull { it.blendMode == mode }
    }
}

/** Progress of a stacking / multiple-exposure sequence, for a progress UI. */
data class StackProgress(
    val count: Int,
    val target: Int,
    /** count / target, 0..1. */
    val fraction: Float,
    /** Milliseconds since the first frame (0 before it). */
    val elapsedMs: Long,
    /** Estimated milliseconds until the last frame, or null when unknown. */
    val etaMs: Long?,
    val stackMode: StackMode?,
)

/**
 * One multiple-exposure sequence (in-camera double exposure, as on Canon / Sony bodies).
 *
 * Each shot's camera JPEG is kept in the app cache. The first frame defines the geometry: later
 * frames shot with another lens, the front camera, another resolution or with the phone turned
 * are aligned to it once (rotated, centre-cropped and scaled to cover it), so they all share one
 * size and orientation.
 *
 * With [review] on (default), the sequence stops at the last frame and waits: the review screen
 * places the second exposure (move / scale / rotate / mirror), picks the blend and its settings,
 * and only then [finishNow] blends at full resolution in [PhotoProcessor.render] (blend first,
 * then the look, like film) and saves once. Nothing is lost while experimenting.
 *
 * Thread-safety: frames arrive on the camera's processing thread; everything else comes from the
 * UI and runs on [worker]. State changes are @Synchronized; [count], [params] and [target] are
 * volatile so the UI can read them while a blend holds the lock.
 */
class MultiExposure(
    ctx: Context,
    params: MeParams,
    target: Int,
    val review: Boolean = true,
    /** Motion-blur / light-trails accumulation; overrides [MeParams.mode] when set. */
    stackMode: StackMode? = null,
    /** Planned sequence duration for progress/ETA display; 0 = derive from frame timing. */
    val plannedDurationMs: Long = 0L,
) {

    @Volatile var params: MeParams =
        if (stackMode != null) params.copy(mode = stackMode.blendMode) else params
        private set
    val mode: BlendMode get() = params.mode

    /** Current stacking accumulation, derived from the blend mode (null = creative blend). */
    @Volatile var stackMode: StackMode? = stackMode ?: StackMode.fromBlendMode(params.mode)
        private set

    /** Number of exposures that completes the sequence (2–9). */
    @Volatile var target: Int = target.coerceIn(2, 9)
        private set

    /** frames so far, target, small upright preview of the blend (null when no frames) */
    var onChanged: ((count: Int, target: Int, ghost: Bitmap?) -> Unit)? = null
    /** the last frame is in and [review] is on: open the review screen */
    var onReady: (() -> Unit)? = null
    /** Fired alongside [onChanged] with count/target/elapsed/ETA for progress UI. */
    var onProgress: ((StackProgress) -> Unit)? = null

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
    /** True after [cancel]: no further frames are accepted and nothing is saved. */
    @Volatile var cancelled = false
        private set
    @Volatile private var firstFrameAtMs = 0L
    @Volatile private var lastFrameAtMs = 0L

    /** Frames held. Not synchronized: the UI reads it while a blend may hold the lock for seconds. */
    @Volatile var count: Int = 0
        private set

    /** All frames are in and the sequence waits for the review screen. */
    val full: Boolean get() = count >= target

    class Result(val uri: Uri?, val error: String?)

    companion object {
        /** [base] params switched to a stacking accumulation mode. */
        fun paramsFor(mode: StackMode, base: MeParams = MeParams()): MeParams =
            base.copy(mode = mode.blendMode)

        fun clearCache(ctx: Context) {
            File(ctx.cacheDir, "multiexp").listFiles()?.forEach { it.delete() }
        }

        /**
         * The user's placement of a later exposure, as a matrix on a [w]×[h] upright image:
         * about the centre, scale (mirrored if asked), rotate, then offset.
         */
        fun userMatrix(t: FillTransform, w: Int, h: Int, into: Matrix = Matrix()): Matrix {
            into.reset()
            into.postTranslate(-w / 2f, -h / 2f)
            into.postScale(if (t.mirror) -t.scale else t.scale, t.scale)
            into.postRotate(t.angle)
            into.postTranslate(w / 2f + t.dx * w, h / 2f + t.dy * h)
            return into
        }
    }

    private fun run(task: () -> Unit) {
        try { worker.execute(task) } catch (e: java.util.concurrent.RejectedExecutionException) { /* already closed */ }
    }

    /**
     * Adds one camera JPEG. Returns the saved photo when this frame completes a sequence without
     * review, an empty result (both null) when the frame was stored, or an error.
     */
    @Synchronized
    fun addFrame(bytes: ByteArray, meta: PhotoProcessor.Meta, spec: CameraGLView.CaptureSpec): Result {
        if (cancelled) return Result(null, "Stacking was cancelled")
        if (closed) return Result(null, "Multiple exposure was closed")
        // a full sequence (in review, or whose blend failed) never grows silently
        if (files.size >= target) return Result(null, "All exposures are in: review and save, or undo one")
        val rot = ExposureBlend.normRot(PhotoProcessor.exifRotation(bytes))
        val dims = PhotoProcessor.jpegSize(bytes)
        val aligned: ByteArray
        if (files.isEmpty()) {
            w0 = dims[0]; h0 = dims[1]; rot0 = rot
            firstMeta = meta
            aligned = bytes
        } else {
            aligned = if (dims[0] == w0 && dims[1] == h0 && rot == rot0) bytes
                      else align(bytes, rot, dims[0], dims[1], null)
        }
        if (spec.keepOriginal) {
            // every source frame as shot (Canon: "Save source imgs: All images")
            PhotoProcessor.saveCameraJpeg(app, bytes, meta.copy(look = "ME SOURCE ${files.size + 1}"),
                "ME_${stamp}_${files.size + 1}", PhotoProcessor.ORIGINALS)
        }
        val f = File(dir, "me_${stamp}_${files.size}_${System.nanoTime() % 100000}.jpg")
        f.writeBytes(aligned)
        files.add(f)
        count = files.size
        val now = System.currentTimeMillis()
        if (firstFrameAtMs == 0L) firstFrameAtMs = now
        lastFrameAtMs = now
        lastSpec = spec
        if (files.size >= target) {
            if (!review) return composeAndSave()
            notifyChanged()
            onReady?.invoke()
            return Result(null, null)
        }
        notifyChanged()
        return Result(null, null)
    }

    private fun adoptParams(p: MeParams) {
        params = p
        stackMode = StackMode.fromBlendMode(p.mode)
    }

    /** Switch accumulation (motion blur / light trails) without touching other settings. */
    fun setStackMode(mode: StackMode) = run {
        synchronized(this) {
            if (closed || cancelled) return@synchronized
            adoptParams(params.copy(mode = mode.blendMode))
            notifyChanged()
        }
    }

    /** New blend settings and frame count; the count never drops below the frames already shot. */
    fun configure(newParams: MeParams, newTarget: Int) = run {
        synchronized(this) {
            if (closed) return@synchronized
            adoptParams(newParams)
            target = newTarget.coerceIn(maxOf(2, files.size), 9)
            notifyChanged()
        }
    }

    /** Settings only (review screen): no ghost rebuild, the review renders its own preview. */
    fun setParams(p: MeParams) { adoptParams(p) }

    /** Removes the last frame (the "oops" button). */
    fun undo(done: () -> Unit) = run {
        synchronized(this) {
            if (!closed && files.isNotEmpty()) files.removeAt(files.size - 1).delete()
            count = files.size
            notifyChanged()
        }
        done()
    }

    /** Swaps the first two frames: which one is the base (the silhouette) and which the fill. */
    fun swapFirstTwo(done: () -> Unit) = run {
        synchronized(this) {
            if (!closed && files.size >= 2) {
                val a = files[0]; files[0] = files[1]; files[1] = a
                notifyChanged()
            }
        }
        done()
    }

    /** Blends and saves what has been shot (at least two frames) with [p]. */
    fun finishNow(p: MeParams = params, done: (Result) -> Unit) = run {
        val r = synchronized(this) {
            adoptParams(p)
            if (cancelled) Result(null, "Stacking was cancelled")
            else if (closed) Result(null, "Multiple exposure was closed")
            else if (files.size < 2) Result(null, "Take at least two exposures first")
            else composeAndSave()
        }
        done(r)
    }

    /** Drops the sequence. Source frames already saved to Originals stay there. */
    fun discard() = run {
        synchronized(this) { close() }
    }

    /**
     * Cancels the sequence immediately: the flag is set synchronously (so a
     * frame or a save already in flight is refused), then the held frames are
     * dropped on the worker. Source frames already saved to Originals stay.
     */
    fun cancel(done: () -> Unit = {}) {
        cancelled = true
        run {
            synchronized(this) { close() }
            done()
        }
    }

    /** Milliseconds since the first frame, 0 before it. */
    val elapsedMs: Long
        get() = if (firstFrameAtMs == 0L) 0L else {
            val end = if (closed || count >= target) lastFrameAtMs
                      else maxOf(lastFrameAtMs, System.currentTimeMillis())
            (end - firstFrameAtMs).coerceAtLeast(0L)
        }

    /** Current progress snapshot (also pushed via [onProgress] on every change). */
    fun progress(): StackProgress {
        val eta: Long? = when {
            count >= target -> 0L
            plannedDurationMs > 0L -> (plannedDurationMs - elapsedMs).coerceAtLeast(0L)
            count >= 2 && lastFrameAtMs > firstFrameAtMs -> {
                val perFrame = (lastFrameAtMs - firstFrameAtMs) / (count - 1)
                perFrame * (target - count)
            }
            else -> null
        }
        return StackProgress(
            count = count,
            target = target,
            fraction = if (target > 0) (count.toFloat() / target).coerceIn(0f, 1f) else 0f,
            elapsedMs = elapsedMs,
            etaMs = eta,
            stackMode = stackMode,
        )
    }

    private fun close() {
        closed = true
        for (f in files) f.delete()
        files.clear()
        count = 0
        onChanged?.invoke(0, target, null)
        onProgress?.invoke(progress())
        worker.shutdown()
    }

    private fun composeAndSave(): Result {
        val spec = lastSpec ?: return Result(null, "Nothing to save")
        val meta0 = firstMeta ?: return Result(null, "Nothing to save")
        val p = params
        return try {
            val frames = files.map { it.readBytes() }
            // the review's placement of the later exposures, baked once at full resolution
            val extra = frames.drop(1).map { if (p.fill.identity) it else align(it, rot0, w0, h0, p.fill) }
            val lut = spec.lutSource?.let { LutTable.load(app, it) }
            val bmp = PhotoProcessor.render(frames[0], rot0, spec.aspectLong, spec.aspectShort, lut, spec.fx,
                extra = extra, me = p)
            if (cancelled) { bmp.recycle(); close(); return Result(null, "Stacking was cancelled") }
            val kind = stackMode?.label ?: "MULTIPLE EXPOSURE"
            val meta = meta0.copy(look = "${spec.lookName} · $kind ×${frames.size} ${p.mode.label}")
            val uri = PhotoProcessor.saveJpeg(app, bmp, meta, PhotoProcessor.newBaseName() + "_ME", cameraJpeg = frames[0])
            bmp.recycle()
            onProgress?.invoke(progress()) // 100% before close() resets the count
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
     * Brings a frame onto the first frame's geometry: upright it, scale it to cover the first
     * frame's upright frame (centre crop), apply the user's placement [user] if any, and turn it
     * back into the first frame's sensor orientation. Encoded at JPEG 100.
     */
    private fun align(bytes: ByteArray, rot: Int, sw: Int, sh: Int, user: FillTransform?): ByteArray {
        val turned0 = rot0 == 90 || rot0 == 270
        val uw = if (turned0) h0 else w0          // first frame, upright
        val uh = if (turned0) w0 else h0
        val turned = rot == 90 || rot == 270
        val suw = if (turned) sh else sw          // this frame, upright
        val suh = if (turned) sw else sh
        val cover = maxOf(uw.toFloat() / suw, uh.toFloat() / suh) * maxOf(1f, user?.scale ?: 1f)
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
            if (user != null && !user.identity) m.postConcat(userMatrix(user, uw, uh))
            quarterTurn(m, (360 - rot0) % 360, uw, uh)                   // -> first frame's sensor space
            val out = Bitmap.createBitmap(w0, h0, Bitmap.Config.ARGB_8888)
            try {
                val c = Canvas(out)
                c.drawColor(0xFF000000.toInt())                          // uncovered edges: black, neutral for every mode
                c.drawBitmap(src, m, Paint(Paint.FILTER_BITMAP_FLAG))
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

    /**
     * Small upright copies of the frames (long side ≤ [maxSide]), without placement: the review
     * screen places and blends them live. Caller owns (and recycles) the bitmaps.
     */
    @Synchronized
    fun uprightLayers(maxSide: Int): List<Bitmap> {
        if (files.isEmpty()) return emptyList()
        var sample = 1
        while (maxOf(w0, h0) / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val out = ArrayList<Bitmap>()
        var w = 0
        var h = 0
        for (f in files) {
            val b = BitmapFactory.decodeFile(f.path, opts) ?: continue
            if (out.isEmpty()) { w = b.width; h = b.height }
            // every frame exactly the first one's size (sampling can round differently)
            val sized = if (b.width == w && b.height == h) b else Bitmap.createScaledBitmap(b, w, h, true).also { b.recycle() }
            val up = if (rot0 == 0) sized else {
                val r = Bitmap.createBitmap(sized, 0, 0, w, h, Matrix().apply { postRotate(rot0.toFloat()) }, true)
                if (r !== sized) sized.recycle()
                r
            }
            out.add(up)
        }
        return out
    }

    /** Small upright blend of the frames so far, for the viewfinder (placement included). */
    private fun ghost(): Bitmap? {
        val layers = uprightLayers(1200)
        if (layers.isEmpty()) return null
        val p = params
        val w = layers[0].width
        val h = layers[0].height
        val px = ArrayList<IntArray>()
        val m = Matrix()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        for ((i, b) in layers.withIndex()) {
            val src = if (i == 0 || p.fill.identity) b else {
                val t = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                Canvas(t).apply { drawColor(0xFF000000.toInt()); drawBitmap(b, userMatrix(p.fill, w, h, m), paint) }
                t
            }
            val a = IntArray(w * h)
            src.getPixels(a, 0, w, 0, 0, w, h)
            if (src !== b) src.recycle()
            b.recycle()
            px.add(a)
        }
        val out = px[0]
        ExposureBlend.blend(p, px, out.size, out)
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun notifyChanged() {
        val g = try { ghost() } catch (e: Throwable) { e.printStackTrace(); null }
        onChanged?.invoke(files.size, target, g)
        onProgress?.invoke(progress())
    }
}
