package com.mehedi.fndrcam

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** Interactive crop overlay: drag inside to move, drag a corner to resize. */
class CropView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var bitmap: Bitmap? = null
    private val imageRect = RectF()   // where the bitmap is drawn on screen
    private val cropRect = RectF()    // current crop selection, in screen coords

    private var aspect = 0f           // 0 = free, else w/h

    companion object {
        const val ASPECT_FREE = 0f
        const val ASPECT_1_1 = 1f
        const val ASPECT_4_5 = 4f / 5f
        const val ASPECT_4_3 = 4f / 3f
        const val ASPECT_3_2 = 3f / 2f
        const val ASPECT_16_9 = 16f / 9f
    }

    private val dim = Paint().apply { color = Color.parseColor("#AA000000") }
    private val border = Paint().apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = dp(2f); isAntiAlias = true
    }
    private val grid = Paint().apply {
        color = Color.parseColor("#66FFFFFF"); style = Paint.Style.STROKE; strokeWidth = dp(1f)
    }
    private val handle = Paint().apply { color = Color.WHITE; isAntiAlias = true }
    private val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    private val touchSlop = dp(24f)
    private val minSize = dp(60f)
    private var mode = 0 // 0 none, 1 move, 2..5 corners TL,TR,BL,BR
    private var lastX = 0f
    private var lastY = 0f

    fun setBitmap(bmp: Bitmap) {
        bitmap = bmp
        if (width > 0 && height > 0) { computeImageRect(); resetCrop() }
        requestLayout()
        invalidate()
    }

    val currentAspect get() = aspect

    fun setAspect(a: Float) {
        aspect = a
        if (a > 0f && !imageRect.isEmpty) applyAspectToCrop()
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        // keep the user's selection (as fractions of the image) across layout changes
        val keep = getCropNormalized()
        computeImageRect()
        if (keep != null && ow > 0) setCropNormalized(keep) else resetCrop()
    }

    /** Places the crop selection from normalised (0..1) image coordinates. */
    fun setCropNormalized(n: RectF) {
        if (imageRect.isEmpty) computeImageRect()
        if (imageRect.isEmpty) return
        cropRect.set(
            imageRect.left + n.left.coerceIn(0f, 1f) * imageRect.width(),
            imageRect.top + n.top.coerceIn(0f, 1f) * imageRect.height(),
            imageRect.left + n.right.coerceIn(0f, 1f) * imageRect.width(),
            imageRect.top + n.bottom.coerceIn(0f, 1f) * imageRect.height()
        )
        if (aspect > 0f) applyAspectToCrop() else clampToImage()
        invalidate()
    }

    fun resetCropSelection() { resetCrop(); invalidate() }

    private fun computeImageRect() {
        val bmp = bitmap ?: return
        if (width == 0 || height == 0) return
        val vw = width.toFloat(); val vh = height.toFloat()
        val scale = min(vw / bmp.width, vh / bmp.height)
        val dw = bmp.width * scale; val dh = bmp.height * scale
        val left = (vw - dw) / 2f; val top = (vh - dh) / 2f
        imageRect.set(left, top, left + dw, top + dh)
    }

    private fun resetCrop() {
        if (imageRect.isEmpty) return
        val inset = 0.08f
        cropRect.set(
            imageRect.left + imageRect.width() * inset,
            imageRect.top + imageRect.height() * inset,
            imageRect.right - imageRect.width() * inset,
            imageRect.bottom - imageRect.height() * inset
        )
        if (aspect > 0f) applyAspectToCrop()
    }

    private fun applyAspectToCrop() {
        val cx = cropRect.centerX(); val cy = cropRect.centerY()
        var w = cropRect.width(); var h = w / aspect
        if (h > imageRect.height()) { h = imageRect.height(); w = h * aspect }
        if (w > imageRect.width()) { w = imageRect.width(); h = w / aspect }
        cropRect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
        clampToImage()
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = bitmap ?: return
        if (imageRect.isEmpty) computeImageRect()
        canvas.drawBitmap(bmp, null, imageRect, imgPaint)

        // dim outside crop
        canvas.drawRect(imageRect.left, imageRect.top, imageRect.right, cropRect.top, dim)
        canvas.drawRect(imageRect.left, cropRect.bottom, imageRect.right, imageRect.bottom, dim)
        canvas.drawRect(imageRect.left, cropRect.top, cropRect.left, cropRect.bottom, dim)
        canvas.drawRect(cropRect.right, cropRect.top, imageRect.right, cropRect.bottom, dim)

        // thirds grid
        val tw = cropRect.width() / 3f; val th = cropRect.height() / 3f
        canvas.drawLine(cropRect.left + tw, cropRect.top, cropRect.left + tw, cropRect.bottom, grid)
        canvas.drawLine(cropRect.left + 2 * tw, cropRect.top, cropRect.left + 2 * tw, cropRect.bottom, grid)
        canvas.drawLine(cropRect.left, cropRect.top + th, cropRect.right, cropRect.top + th, grid)
        canvas.drawLine(cropRect.left, cropRect.top + 2 * th, cropRect.right, cropRect.top + 2 * th, grid)

        canvas.drawRect(cropRect, border)
        val r = dp(6f)
        for (p in corners()) canvas.drawCircle(p.first, p.second, r, handle)
    }

    private fun corners() = listOf(
        cropRect.left to cropRect.top, cropRect.right to cropRect.top,
        cropRect.left to cropRect.bottom, cropRect.right to cropRect.bottom
    )

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x; val y = event.y
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                mode = hitTest(x, y); lastX = x; lastY = y
                return mode != 0
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - lastX; val dy = y - lastY
                when (mode) {
                    1 -> moveBy(dx, dy)
                    2 -> resize(left = cropRect.left + dx, top = cropRect.top + dy)
                    3 -> resize(right = cropRect.right + dx, top = cropRect.top + dy)
                    4 -> resize(left = cropRect.left + dx, bottom = cropRect.bottom + dy)
                    5 -> resize(right = cropRect.right + dx, bottom = cropRect.bottom + dy)
                }
                lastX = x; lastY = y; invalidate(); return true
            }
        }
        return false
    }

    private fun hitTest(x: Float, y: Float): Int {
        val c = corners()
        for (i in c.indices) {
            if (near(x, y, c[i].first, c[i].second)) return i + 2
        }
        return if (cropRect.contains(x, y)) 1 else 0
    }

    private fun near(x: Float, y: Float, px: Float, py: Float) =
        Math.hypot((x - px).toDouble(), (y - py).toDouble()) < touchSlop

    private fun moveBy(dx: Float, dy: Float) {
        cropRect.offset(dx, dy); clampToImage()
    }

    private fun resize(
        left: Float = cropRect.left, top: Float = cropRect.top,
        right: Float = cropRect.right, bottom: Float = cropRect.bottom
    ) {
        var l = left; var t = top; var r = right; var b = bottom
        if (aspect > 0f) {
            // adjust height from width change about the opposite corner
            val draggingRight = r != cropRect.right
            val draggingBottom = b != cropRect.bottom
            val w = (r - l)
            val h = w / aspect
            if (draggingBottom) b = t + h else t = b - h
            if (!draggingRight) { /* width already set via l */ }
        }
        if (r - l >= minSize) { cropRect.left = l; cropRect.right = r }
        if (b - t >= minSize) { cropRect.top = t; cropRect.bottom = b }
        clampToImage()
    }

    private fun clampToImage() {
        if (cropRect.left < imageRect.left) cropRect.left = imageRect.left
        if (cropRect.top < imageRect.top) cropRect.top = imageRect.top
        if (cropRect.right > imageRect.right) cropRect.right = imageRect.right
        if (cropRect.bottom > imageRect.bottom) cropRect.bottom = imageRect.bottom
    }

    /** The selection as fractions of the image (0..1), for cropping the full-resolution original. */
    fun getCropNormalized(): RectF? {
        if (bitmap == null || imageRect.isEmpty) return null
        return RectF(
            ((cropRect.left - imageRect.left) / imageRect.width()).coerceIn(0f, 1f),
            ((cropRect.top - imageRect.top) / imageRect.height()).coerceIn(0f, 1f),
            ((cropRect.right - imageRect.left) / imageRect.width()).coerceIn(0f, 1f),
            ((cropRect.bottom - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)
        )
    }

    /** Crop the source bitmap using the current selection. */
    fun getCroppedBitmap(): Bitmap? {
        val bmp = bitmap ?: return null
        if (imageRect.isEmpty) return null
        val sx = bmp.width / imageRect.width()
        val sy = bmp.height / imageRect.height()
        val l = ((cropRect.left - imageRect.left) * sx).toInt().coerceIn(0, bmp.width - 1)
        val t = ((cropRect.top - imageRect.top) * sy).toInt().coerceIn(0, bmp.height - 1)
        val r = ((cropRect.right - imageRect.left) * sx).toInt().coerceIn(l + 1, bmp.width)
        val b = ((cropRect.bottom - imageRect.top) * sy).toInt().coerceIn(t + 1, bmp.height)
        val rect = Rect(l, t, r, b)
        return Bitmap.createBitmap(bmp, rect.left, rect.top, rect.width(), rect.height())
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
}
