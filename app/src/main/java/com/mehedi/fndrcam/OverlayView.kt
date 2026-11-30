package com.mehedi.fndrcam

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.abs

/**
 * Draws on top of the viewfinder without taking touches: framing grids, a horizon level, the
 * focus ring, and the rounded corners of the frame. Uses the same frame maths as the renderer.
 */
class OverlayView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    companion object {
        const val GRID_OFF = 0
        const val GRID_THIRDS = 1
        const val GRID_QUARTERS = 2
        const val GRID_GOLDEN = 3
        val GRID_NAMES = listOf("OFF", "3×3", "4×4", "GOLDEN")
    }

    private var aspectShort = 3
    private var aspectLong = 4
    private val frame = RectF()
    private val corners = Path()

    var grid = GRID_OFF
        set(value) { field = value; invalidate() }
    var levelOn = true
        set(value) { field = value; invalidate() }
    /** Print border preview (same drawing as the saved photo). */
    var border = Borders.NONE
        set(value) { field = value; invalidate() }

    private var levelDeg = 0f
    private var focusX = -1f
    private var focusY = -1f
    private var focusAlpha = 0f
    private var focusScale = 1f
    private var focusLocked = false
    private var focusAnim: ValueAnimator? = null

    private val accent = Color.parseColor("#FFD23F")
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(80, 255, 255, 255); strokeWidth = dp(0.8f)
    }
    private val levelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(1.5f); strokeCap = Paint.Cap.ROUND
    }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = dp(1.4f); color = Color.WHITE
    }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(150, 255, 255, 255); strokeWidth = dp(1f); strokeCap = Paint.Cap.ROUND
    }

    fun setAspect(shortSide: Int, longSide: Int) {
        aspectShort = shortSide; aspectLong = longSide; invalidate()
    }

    /** The visible camera frame in this view's coordinates. */
    fun frameRect(): RectF { computeFrame(); return RectF(frame) }

    /** Degrees the phone is tilted away from level (-45..45). */
    fun setLevel(deg: Float) {
        if (abs(deg - levelDeg) > 0.2f) { levelDeg = deg; if (levelOn) invalidate() }
    }

    fun showFocus(x: Float, y: Float, locked: Boolean) {
        focusX = x; focusY = y; focusLocked = locked
        focusAnim?.cancel()
        // ring shrinks onto the point, stays bright, then settles dim to show focus is held there
        focusAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1800
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                focusScale = if (t < 0.15f) 1.5f - t / 0.15f * 0.5f else 1f
                focusAlpha = if (t < 0.6f) 1f else 1f - (t - 0.6f) / 0.4f * 0.6f
                invalidate()
            }
            start()
        }
    }

    /** Marks the current focus point as found (solid) or not. */
    fun setFocusLocked(locked: Boolean) {
        if (focusLocked != locked) { focusLocked = locked; invalidate() }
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
        when (grid) {
            GRID_THIRDS -> lines(canvas, floatArrayOf(1 / 3f, 2 / 3f))
            GRID_QUARTERS -> lines(canvas, floatArrayOf(0.25f, 0.5f, 0.75f))
            GRID_GOLDEN -> lines(canvas, floatArrayOf(0.382f, 0.618f))
        }

        val cx = frame.centerX()
        val cy = frame.centerY()
        // centre cross, small
        val c = dp(6f)
        canvas.drawLine(cx - c, cy, cx + c, cy, crossPaint)
        canvas.drawLine(cx, cy - c, cx, cy + c, crossPaint)

        if (levelOn) {
            // level: two arms around the centre that rotate with the horizon, red when level
            val half = frame.width() * 0.17f
            val gap = dp(20f)
            val level = abs(levelDeg) < 1f
            levelPaint.color = if (level) accent else Color.argb(190, 255, 255, 255)
            canvas.save()
            canvas.rotate(-levelDeg, cx, cy)
            canvas.drawLine(cx - half, cy, cx - gap, cy, levelPaint)
            canvas.drawLine(cx + gap, cy, cx + half, cy, levelPaint)
            canvas.restore()
        }

        if (focusAlpha > 0f && focusX >= 0f) {
            val a = (focusAlpha * 255).toInt().coerceIn(0, 255)
            ring.alpha = a
            ring.color = if (focusLocked) accent else Color.WHITE
            ring.alpha = a
            val r = dp(30f) * focusScale
            canvas.drawCircle(focusX, focusY, r, ring)
            dot.alpha = a
            canvas.drawCircle(focusX, focusY, dp(2.5f), dot)
            // four ticks on the ring, like a lens mount
            for (i in 0 until 4) {
                canvas.save()
                canvas.rotate(i * 90f, focusX, focusY)
                canvas.drawLine(focusX, focusY - r - dp(5f), focusX, focusY - r + dp(1f), ring)
                canvas.restore()
            }
        }

        Borders.draw(canvas, frame.left, frame.top, frame.width(), frame.height(), border)

        // rounded corners of the frame
        val rad = dp(18f)
        corners.reset()
        corners.fillType = Path.FillType.EVEN_ODD
        corners.addRect(frame, Path.Direction.CW)
        corners.addRoundRect(frame, rad, rad, Path.Direction.CW)
        canvas.drawPath(corners, mask)
    }

    private fun lines(canvas: Canvas, at: FloatArray) {
        for (f in at) {
            val x = frame.left + frame.width() * f
            val y = frame.top + frame.height() * f
            canvas.drawLine(x, frame.top, x, frame.bottom, gridPaint)
            canvas.drawLine(frame.left, y, frame.right, y, gridPaint)
        }
    }

    private fun dp(v: Float) = v * resources.displayMetrics.density
}
