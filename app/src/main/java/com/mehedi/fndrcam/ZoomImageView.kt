package com.mehedi.fndrcam

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.OverScroller
import kotlin.math.max
import kotlin.math.min

/**
 * ImageView with pinch zoom, one-finger pan (with fling), and double tap to zoom in / back to fit.
 * The image always stays fitted when zoomed out, and can't be dragged past its edges.
 */
class ZoomImageView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : ImageView(ctx, attrs) {

    private val base = Matrix()      // fit-center
    private val user = Matrix()      // zoom + pan on top of fit
    private val draw = Matrix()
    private val rect = RectF()
    private var scale = 1f
    private val maxScale = 8f
    private var anim: ValueAnimator? = null
    private val scroller = OverScroller(ctx)
    private var lastFlingX = 0
    private var lastFlingY = 0

    /**
     * Swipe to the next (+1, swipe left) or previous (-1) photo while not zoomed. Return false if
     * there is no photo that way: the image springs back.
     */
    var onSwipe: ((Int) -> Boolean)? = null
    private var swiping = false
    private var swipeX = 0f
    private var flingDir = 0

    /** True while zoomed in: parents (pagers, sheets) should not steal the gesture. */
    val isZoomed get() = scale > 1.01f

    init {
        scaleType = ScaleType.MATRIX
    }

    private val scaleDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScaleBegin(d: ScaleGestureDetector): Boolean { anim?.cancel(); scroller.forceFinished(true); return true }
        override fun onScale(d: ScaleGestureDetector): Boolean {
            val target = (scale * d.scaleFactor).coerceIn(0.85f, maxScale)
            val f = target / scale
            user.postScale(f, f, d.focusX, d.focusY)
            scale = target
            apply(clamp = false)
            return true
        }
        override fun onScaleEnd(d: ScaleGestureDetector) {
            if (scale < 1f) animateTo(1f, width / 2f, height / 2f) else apply(clamp = true)
        }
    })

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean { scroller.forceFinished(true); swiping = false; swipeX = 0f; flingDir = 0; return true }
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (!isZoomed) {
                // not zoomed: a horizontal drag moves the photo sideways (swipe to change photos)
                if (onSwipe == null || e2.pointerCount > 1) return false
                val tdx = e2.x - (e1?.x ?: e2.x); val tdy = e2.y - (e1?.y ?: e2.y)
                if (!swiping && kotlin.math.abs(tdx) > kotlin.math.abs(tdy) * 1.2f) swiping = true
                if (swiping) { swipeX -= dx; translationX = swipeX; parent?.requestDisallowInterceptTouchEvent(true) }
                return swiping
            }
            user.postTranslate(-dx, -dy)
            apply(clamp = true)
            return true
        }
        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            if (!isZoomed) {
                if (swiping && kotlin.math.abs(vx) > 1200f * resources.displayMetrics.density / 2f) flingDir = if (vx < 0) 1 else -1
                return swiping
            }
            lastFlingX = 0; lastFlingY = 0
            scroller.fling(0, 0, vx.toInt(), vy.toInt(), -100000, 100000, -100000, 100000)
            postInvalidateOnAnimation()
            return true
        }
        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (isZoomed) animateTo(1f, width / 2f, height / 2f) else animateTo(2.5f, e.x, e.y)
            return true
        }
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean = performClick()
    })

    override fun setImageBitmap(bm: android.graphics.Bitmap?) {
        super.setImageBitmap(bm)
        reset()
    }

    fun reset() {
        anim?.cancel()
        user.reset(); scale = 1f
        fit(); apply(clamp = true)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        reset()
    }

    private fun fit() {
        val d = drawable ?: return
        val dw = d.intrinsicWidth.toFloat(); val dh = d.intrinsicHeight.toFloat()
        if (dw <= 0 || dh <= 0 || width == 0 || height == 0) return
        val s = min(width / dw, height / dh)
        base.reset()
        base.postScale(s, s)
        base.postTranslate((width - dw * s) / 2f, (height - dh * s) / 2f)
    }

    private fun apply(clamp: Boolean) {
        val d = drawable ?: return
        draw.set(base); draw.postConcat(user)
        if (clamp) {
            rect.set(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
            draw.mapRect(rect)
            var dx = 0f; var dy = 0f
            // centre the image on an axis where it is smaller than the view; otherwise keep edges in view
            dx = if (rect.width() <= width) width / 2f - rect.centerX()
                 else if (rect.left > 0) -rect.left else if (rect.right < width) width - rect.right else 0f
            dy = if (rect.height() <= height) height / 2f - rect.centerY()
                 else if (rect.top > 0) -rect.top else if (rect.bottom < height) height - rect.bottom else 0f
            if (dx != 0f || dy != 0f) { user.postTranslate(dx, dy); draw.set(base); draw.postConcat(user) }
        }
        imageMatrix = draw
    }

    private fun animateTo(target: Float, fx: Float, fy: Float) {
        anim?.cancel()
        val from = scale
        anim = ValueAnimator.ofFloat(from, target).apply {
            duration = 220
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val s = it.animatedValue as Float
                val f = s / scale
                user.postScale(f, f, fx, fy)
                scale = s
                apply(clamp = true)
            }
            start()
        }
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            val x = scroller.currX; val y = scroller.currY
            user.postTranslate((x - lastFlingX).toFloat(), (y - lastFlingY).toFloat())
            lastFlingX = x; lastFlingY = y
            apply(clamp = true)
            postInvalidateOnAnimation()
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        if (!scaleDetector.isInProgress) gestures.onTouchEvent(e)
        if (scaleDetector.isInProgress && swiping) { swiping = false; springBack() }
        if ((e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) && swiping) {
            swiping = false
            val dir = when {
                flingDir != 0 -> flingDir
                swipeX < -width * 0.22f -> 1
                swipeX > width * 0.22f -> -1
                else -> 0
            }
            if (dir == 0 || onSwipe?.invoke(dir) != true) springBack()
            return true
        }
        // keep the gesture while zoomed or pinching
        if (isZoomed || e.pointerCount > 1) parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    private fun springBack() {
        swipeX = 0f
        animate().translationX(0f).setDuration(180).setInterpolator(DecelerateInterpolator()).start()
    }

    @Suppress("unused")
    private fun clampScale(v: Float) = max(1f, min(maxScale, v))
}
