package com.mehedi.fndrcam

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.exifinterface.media.ExifInterface
import com.mehedi.fndrcam.databinding.ActivityCropBinding
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Crop & rotate with a screen-sized preview, then cut the selected region out of the original
 * file at full resolution. Quarter turns and flips are exact pixel transposes of the decoded
 * region (no resampling); straightening resamples once with bilinear filtering. The saved copy
 * has the transform baked into its pixels and EXIF orientation normal (see
 * [PhotoProcessor.saveCropped], JPEG quality 100, camera metadata carried over).
 */
class CropActivity : AppCompatActivity() {

    private lateinit var b: ActivityCropBinding
    private val io = Executors.newSingleThreadExecutor()
    private var fullW = 0          // upright full-resolution size
    private var fullH = 0
    private var exifNormal = true
    private var originalPreview: Bitmap? = null
    private var shownPreview: Bitmap? = null
    private var geometry = Geometry()
    private var aspect = 0f
    private var updatingSlider = false
    // 4:3 and 3:2 chips are added in code (the layout ships FREE/1:1/4:5/16:9)
    private lateinit var aspect43: TextView
    private lateinit var aspect32: TextView

    companion object {
        /** Crop ratios offered, label to w/h (0 = free). Saved as a separate copy. */
        val RATIOS: List<Pair<String, Float>> = listOf(
            "FREE" to 0f, "1:1" to 1f, "4:5" to 4f / 5f,
            "4:3" to 4f / 3f, "3:2" to 3f / 2f, "16:9" to 16f / 9f,
        )
    }

    private data class Snapshot(val geometry: Geometry, val crop: RectF?, val aspect: Float)
    private val undoStack = ArrayDeque<Snapshot>()
    private var sliderStart: Snapshot? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityCropBinding.inflate(layoutInflater)
        setContentView(b.root)
        SystemBars.fit(this, b.root)

        val u = intent.getStringExtra("uri")?.let { Uri.parse(it) }
        if (u == null) { finish(); return }

        b.aspectFree.setOnClickListener { setAspect(0f) }
        b.aspect11.setOnClickListener { setAspect(1f) }
        b.aspect45.setOnClickListener { setAspect(4f / 5f) }
        b.aspect169.setOnClickListener { setAspect(16f / 9f) }
        aspect43 = ratioChip("4:3", "4 to 3 crop") { setAspect(4f / 3f) }
        aspect32 = ratioChip("3:2", "3 to 2 crop") { setAspect(3f / 2f) }
        // FREE 1:1 4:5 [4:3 3:2] 16:9
        b.aspectBar.addView(aspect43, 3)
        b.aspectBar.addView(aspect32, 4)
        b.rotateRight.setOnClickListener {
            val n = b.cropView.getCropNormalized()
            changeGeometry(geometry.rotateCw(), n?.let { Geometry.rectAfterRotateCw(it.left, it.top, it.right, it.bottom) }, snapshot())
        }
        b.rotateLeft.setOnClickListener {
            val n = b.cropView.getCropNormalized()
            changeGeometry(geometry.rotateCcw(), n?.let { Geometry.rectAfterRotateCcw(it.left, it.top, it.right, it.bottom) }, snapshot())
        }
        b.flipHorizontal.setOnClickListener {
            val n = b.cropView.getCropNormalized()
            changeGeometry(geometry.flipHorizontal(), n?.let { Geometry.rectAfterFlipH(it.left, it.top, it.right, it.bottom) }, snapshot())
        }
        b.flipVertical.setOnClickListener {
            val n = b.cropView.getCropNormalized()
            changeGeometry(geometry.flipVertical(), n?.let { Geometry.rectAfterFlipV(it.left, it.top, it.right, it.bottom) }, snapshot())
        }
        b.undoButton.setOnClickListener { undo() }
        b.resetButton.setOnClickListener { resetAll() }
        b.cancelButton.setOnClickListener { finish() }
        b.saveButton.setOnClickListener { save(u) }
        b.saveButton.isEnabled = false
        setupStraightenSlider()
        refreshControls()

        io.execute {
            val preview = try {
                readFullSize(u)
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, u)) { decoder, info, _ ->
                    val s = max(info.size.width, info.size.height) / 2048f
                    if (s > 1f) decoder.setTargetSize(
                        max(1, (info.size.width / s).roundToInt()),
                        max(1, (info.size.height / s).roundToInt())
                    )
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (preview == null) {
                    Toast.makeText(this, "Could not open image", Toast.LENGTH_SHORT).show()
                    finish()
                } else {
                    originalPreview = preview
                    shownPreview = preview
                    if (fullW <= 0) { fullW = preview.width; fullH = preview.height }
                    b.cropView.setBitmap(preview)
                    b.saveButton.isEnabled = true
                }
            }
        }
    }

    /** A ratio chip matching the layout's AspectChip style. */
    private fun ratioChip(label: String, description: String, onClick: () -> Unit): TextView {
        val density = resources.displayMetrics.density
        return TextView(this, null, 0, R.style.AspectChip).apply {
            text = label
            contentDescription = description
            gravity = Gravity.CENTER
            minHeight = (48 * density).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onClick() }
        }
    }

    /** Upright full size + whether the stored pixels are already upright (EXIF orientation 1). */
    private fun readFullSize(u: Uri) {
        try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(u)?.use { BitmapFactory.decodeStream(it, null, opts) }
            var w = opts.outWidth; var h = opts.outHeight
            val orientation = contentResolver.openInputStream(u)?.use { ins ->
                ExifInterface(ins).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
            exifNormal = orientation == ExifInterface.ORIENTATION_NORMAL ||
                orientation == ExifInterface.ORIENTATION_UNDEFINED
            if (orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
                orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
                orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
                orientation == ExifInterface.ORIENTATION_TRANSVERSE
            ) { val t = w; w = h; h = t }
            if (w > 0 && h > 0) { fullW = w; fullH = h }
            if (fullW <= 0) {
                // BitmapFactory cannot read HEIF/TIFF bounds: ask ImageDecoder for
                // the header size and force the upright-decode save path.
                var iw = 0; var ih = 0
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, u)) { d, info, _ ->
                    iw = info.size.width; ih = info.size.height
                    d.setTargetSize(1, 1)
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                if (iw > 0 && ih > 0) { fullW = iw; fullH = ih; exifNormal = false }
            }
        } catch (e: Exception) {
            // fall back to the preview size; saving still works, just at preview resolution
        }
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    // ---------- editing state ----------

    private fun snapshot() = Snapshot(geometry, b.cropView.getCropNormalized(), aspect)

    private fun pushUndo(s: Snapshot) {
        undoStack.addLast(s)
        while (undoStack.size > 50) undoStack.removeFirst()
        refreshControls()
    }

    private fun setAspect(a: Float) {
        if (a == aspect) return
        pushUndo(snapshot())
        aspect = a
        b.cropView.setAspect(a)
        refreshControls()
    }

    /**
     * Applies [newGeometry] to the preview. [cropAfter] is the crop selection (normalised) in the
     * new orientation; null keeps the current normalised selection. [record] is the pre-change
     * snapshot to make undoable, or null for live slider drags (recorded once on release).
     */
    private fun changeGeometry(newGeometry: Geometry, cropAfter: FloatArray?, record: Snapshot?) {
        val src = originalPreview ?: return
        if (record != null) pushUndo(record)
        val keep = cropAfter?.let { RectF(it[0], it[1], it[2], it[3]) } ?: b.cropView.getCropNormalized()
        geometry = newGeometry
        val shown = transformBitmap(src, geometry)
        val old = shownPreview
        shownPreview = shown
        b.cropView.setBitmap(shown)
        if (keep != null) b.cropView.setCropNormalized(keep)
        if (old != null && old !== src && old !== shown) old.recycle()
        refreshControls()
    }

    private fun undo() {
        val s = undoStack.removeLastOrNull() ?: return
        aspect = s.aspect
        b.cropView.setAspect(aspect)
        changeGeometry(s.geometry, s.crop?.let { floatArrayOf(it.left, it.top, it.right, it.bottom) }, null)
        refreshControls()
    }

    private fun resetAll() {
        if (geometry.isIdentity && aspect == 0f) {
            b.cropView.resetCropSelection()
            return
        }
        pushUndo(snapshot())
        aspect = 0f
        b.cropView.setAspect(0f)
        changeGeometry(Geometry(), null, null)
        b.cropView.resetCropSelection()
        refreshControls()
    }

    private fun setupStraightenSlider() {
        b.straightenSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser || updatingSlider) return
                var deg = (progress - 450) / 10f
                if (abs(deg) <= 0.3f) deg = 0f          // detent at level
                if (deg == geometry.straightenDeg) { refreshControls(); return }
                changeGeometry(geometry.withStraighten(deg), null, null)
            }
            override fun onStartTrackingTouch(bar: SeekBar) { sliderStart = snapshot() }
            override fun onStopTrackingTouch(bar: SeekBar) {
                val start = sliderStart
                sliderStart = null
                // one undo step for the whole drag
                if (start != null && start.geometry != geometry) pushUndo(start)
                refreshControls()
            }
        })
    }

    private fun refreshControls() {
        updatingSlider = true
        b.straightenSlider.progress = (450 + geometry.straightenDeg * 10).roundToInt().coerceIn(0, 900)
        updatingSlider = false
        val deg = geometry.straightenDeg
        b.straightenValue.text = if (deg == 0f) "0.0°" else String.format("%+.1f°", deg)
        b.undoButton.alpha = if (undoStack.isEmpty()) 0.35f else 1f
        val chips = listOf(
            b.aspectFree to 0f, b.aspect11 to 1f, b.aspect45 to 4f / 5f,
            aspect43 to 4f / 3f, aspect32 to 3f / 2f, b.aspect169 to 16f / 9f
        )
        for ((chip, a) in chips) {
            val on = a == aspect
            chip.isSelected = on
            chip.setBackgroundResource(if (on) R.drawable.seg_active else R.drawable.chip_bg)
            chip.setTextColor(if (on) Color.WHITE else Color.rgb(0xC8, 0xC8, 0xC8))
        }
    }

    // ---------- transform ----------

    /** [src] with [g] baked in. Quarter turns/flips are exact (no filtering); straighten is bilinear. */
    private fun transformBitmap(src: Bitmap, g: Geometry): Bitmap {
        if (g.isIdentity) return src
        val (ow, oh) = g.outputSize(src.width, src.height)
        val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply {
            isFilterBitmap = !g.isQuarterOnly
            isAntiAlias = !g.isQuarterOnly
        }
        Canvas(out).drawBitmap(src, matrixFor(g, src.width, src.height), paint)
        return out
    }

    private fun matrixFor(g: Geometry, w: Int, h: Int): Matrix {
        val m = g.affine(w, h)
        return Matrix().apply {
            setValues(floatArrayOf(
                m[0].toFloat(), m[1].toFloat(), m[2].toFloat(),
                m[3].toFloat(), m[4].toFloat(), m[5].toFloat(),
                0f, 0f, 1f
            ))
        }
    }

    // ---------- save ----------

    private fun save(u: Uri) {
        val n = b.cropView.getCropNormalized() ?: return
        if (fullW <= 0 || fullH <= 0) return
        val g = geometry
        b.saveButton.isEnabled = false
        b.saveButton.text = "SAVING…"
        io.execute {
            val saved: Uri? = try {
                val bmp = renderFull(u, g, n)
                val out = PhotoProcessor.saveCropped(this, bmp, u)
                bmp.recycle()
                out
            } catch (e: Throwable) {
                null
            }
            runOnUiThread {
                Toast.makeText(this, if (saved != null) "Saved as separate copy" else "Save failed", Toast.LENGTH_SHORT).show()
                finish()
            }
        }
    }

    /** The cropped, transformed image at full resolution. */
    private fun renderFull(u: Uri, g: Geometry, n: RectF): Bitmap {
        val (ow, oh) = g.outputSize(fullW, fullH)
        val l = (n.left * ow).roundToInt().coerceIn(0, ow - 1)
        val t = (n.top * oh).roundToInt().coerceIn(0, oh - 1)
        val r = (n.right * ow).roundToInt().coerceIn(l + 1, ow)
        val btm = (n.bottom * oh).roundToInt().coerceIn(t + 1, oh)

        if (g.isQuarterOnly && exifNormal) try {
            // exact path: decode only the needed region of the original, transpose its pixels
            val corners = listOf(l to t, r to t, l to btm, r to btm)
                .map { (x, y) -> g.inversePoint(fullW, fullH, x.toDouble(), y.toDouble()) }
            val sl = corners.minOf { it.first }.roundToInt().coerceIn(0, fullW - 1)
            val st = corners.minOf { it.second }.roundToInt().coerceIn(0, fullH - 1)
            val sr = corners.maxOf { it.first }.roundToInt().coerceIn(sl + 1, fullW)
            val sb = corners.maxOf { it.second }.roundToInt().coerceIn(st + 1, fullH)
            val region = contentResolver.openInputStream(u)?.use { ins ->
                @Suppress("DEPRECATION")
                val dec = BitmapRegionDecoder.newInstance(ins, false)
                    ?: throw IllegalStateException("Could not read image")
                try {
                    val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
                    dec.decodeRegion(Rect(sl, st, sr, sb), opts)
                } finally {
                    dec.recycle()
                }
            } ?: throw IllegalStateException("Could not read image")
            try {
                val out = Bitmap.createBitmap(r - l, btm - t, Bitmap.Config.ARGB_8888)
                val m = matrixFor(g, fullW, fullH).apply {
                    preTranslate(sl.toFloat(), st.toFloat())
                    postTranslate(-l.toFloat(), -t.toFloat())
                }
                Canvas(out).drawBitmap(region, m, Paint())   // no filtering: exact transpose
                return out
            } finally {
                region.recycle()
            }
        } catch (e: Exception) {
            // BitmapRegionDecoder cannot read HEIF/TIFF/DNG: fall through to the
            // upright full decode below instead of failing the save.
        }

        // straighten (or a source whose stored pixels aren't upright): decode upright, then draw
        // the transform straight into the crop-sized output so no full-size intermediate is kept
        var limit = 0
        while (true) {
            try {
                val src = decodeUpright(u, limit)
                try {
                    val (dw, dh) = g.outputSize(src.width, src.height)
                    val sx = dw.toFloat() / ow; val sy = dh.toFloat() / oh
                    val cl = (l * sx).roundToInt(); val ct = (t * sy).roundToInt()
                    val cw = max(1, ((r - l) * sx).roundToInt()); val ch = max(1, ((btm - t) * sy).roundToInt())
                    val out = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
                    val m = matrixFor(g, src.width, src.height).apply { postTranslate(-cl.toFloat(), -ct.toFloat()) }
                    val paint = Paint().apply { isFilterBitmap = g.straightenDeg != 0f; isAntiAlias = g.straightenDeg != 0f }
                    Canvas(out).drawBitmap(src, m, paint)
                    return out
                } finally {
                    src.recycle()
                }
            } catch (e: OutOfMemoryError) {
                limit = when (limit) { 0 -> 6000; 6000 -> 4096; else -> throw e }
                System.gc()
            }
        }
    }

    private fun decodeUpright(u: Uri, maxLongSide: Int): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, u)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            if (maxLongSide > 0) {
                val s = max(info.size.width, info.size.height).toFloat() / maxLongSide
                if (s > 1f) d.setTargetSize(
                    max(1, (info.size.width / s).roundToInt()),
                    max(1, (info.size.height / s).roundToInt())
                )
            }
        }
}
