package com.mehedi.fndrcam

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs

/**
 * Draws on top of the viewfinder without taking touches: rule-of-thirds grid,
 * a horizon level, and the tap-to-focus box. Uses the same frame maths as the renderer.
 */
class OverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private var aspectShort = 3
    private var aspectLong = 4
    private val frame = RectF()

    var gridOn = false
        set(value) { field = value; invalidate() }

    private var levelDeg = 0f
    private var focusX = -1f
    private var focusY = -1f
    private var focusAlpha = 0f
    private var focusAnim: ValueAnimator? = null

    private val accent = Color.parseColor("#C6F432")
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#55FFFFFF"); strokeWidth = dp(1f)
    }
    private val levelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(1.5f); strokeCap = Paint.Cap.ROUND
    }
    private val focusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = dp(1.5f); color = accent
    }

    fun setAspect(shortSide: Int, longSide: Int) {
        aspectShort = shortSide; aspectLong = longSide; invalidate()
    }

    /** The visible camera frame in this view's coordinates. */
    fun frameRect(): RectF { computeFrame(); return RectF(frame) }

    /** Degrees the phone is tilted away from level (-45..45). */
    fun setLevel(deg: Float) {
        if (abs(deg - levelDeg) > 0.2f) { levelDeg = deg; if (gridOn) invalidate() }
    }

    fun showFocus(x: Float, y: Float) {
        focusX = x; focusY = y
        focusAnim?.cancel()
        // bright, then settle to a dim box that shows focus is locked there
        focusAnim = ValueAnimator.ofFloat(1f, 1f, 0.35f).apply {
            duration = 1600
            addUpdateListener { focusAlpha = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    fun hideFocus() {
        focusAnim?.cancel()
        focusAlpha = 0f
        invalidate()
    }

    private fun computeFrame() {
        if (width == 0 || height == 0) return
        val ra = aspectShort.toFloat() / aspectLong.toFloat()
        var w = width.toFloat()
        var h = w / ra
        if (h > height) { h = height.toFloat(); w = h * ra }
        val l = (width - w) / 2f
        val t = (height - h) / 2f
        frame.set(l, t, l + w, t + h)
    }

    override fun onDraw(canvas: Canvas) {
        computeFrame()
        if (gridOn) {
            val w3 = frame.width() / 3f
            val h3 = frame.height() / 3f
            for (i in 1..2) {
                canvas.drawLine(frame.left + w3 * i, frame.top, frame.left + w3 * i, frame.bottom, gridPaint)
                canvas.drawLine(frame.left, frame.top + h3 * i, frame.right, frame.top + h3 * i, gridPaint)
            }
            // level: two short arms around the centre that rotate with the horizon
            val cx = frame.centerX()
            val cy = frame.centerY()
            val half = frame.width() * 0.16f
            val gap = dp(22f)
            val level = abs(levelDeg) < 1f
            levelPaint.color = if (level) accent else Color.parseColor("#CCFFFFFF")
            canvas.save()
            canvas.rotate(-levelDeg, cx, cy)
            canvas.drawLine(cx - half, cy, cx - gap, cy, levelPaint)
            canvas.drawLine(cx + gap, cy, cx + half, cy, levelPaint)
            canvas.restore()
        }
        if (focusAlpha > 0f && focusX >= 0f) {
            focusPaint.alpha = (focusAlpha * 255).toInt().coerceIn(0, 255)
            val s = dp(34f)
            canvas.drawRect(focusX - s, focusY - s, focusX + s, focusY + s, focusPaint)
        }
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
}
